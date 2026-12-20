//! Cầu nối JNI tối giản: Kotlin gọi các hàm CHẶN (blocking) trên luồng IO của nó, giống cách app
//! từng dùng SSLSocket. Toàn bộ async nằm trong runtime tokio của thư viện này.
//!
//! Mô hình: mỗi kết nối app = một kết nối QUIC Iroh + đúng một luồng hai chiều (bi-stream).
//! Danh tính đối tác = EndpointId (khóa công khai Ed25519, 64 ký tự hex) do Iroh xác thực trong bắt tay.

use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, OnceLock};
use std::time::Duration;

use iroh::endpoint::{presets, Connection, RecvStream, SendStream};
use iroh::{Endpoint, EndpointAddr, EndpointId, SecretKey};
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use tokio::runtime::Runtime;
use tokio::sync::mpsc::{unbounded_channel, UnboundedReceiver};

const ALPN: &[u8] = b"wds/storage/1";
/// Thời gian giữ kết nối sau khi đóng luồng để dữ liệu đã gửi kịp tới nơi (tương tự FIN của TCP).
const LINGER: Duration = Duration::from_secs(3);

// ---------------------------------------------------------------- trạng thái toàn cục

fn rt() -> &'static Runtime {
    static RT: OnceLock<Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(3)
            .thread_name("wds-iroh")
            .enable_all()
            .build()
            .expect("không tạo được runtime tokio")
    })
}

static NEXT: AtomicI64 = AtomicI64::new(1);

thread_local! {
    /// Bộ đệm dùng lại cho mỗi luồng JNI gọi vào: trước đây mỗi lần đọc/ghi cấp phát một vùng 64-128 KiB mới,
    /// ở 60 khung/giây sinh ra rất nhiều rác và làm bộ dọn rác chen vào gây giật khi RAM eo hẹp.
    static SCRATCH: std::cell::RefCell<Vec<u8>> = std::cell::RefCell::new(Vec::with_capacity(160 * 1024));
}

struct Stream {
    send: tokio::sync::Mutex<SendStream>,
    recv: tokio::sync::Mutex<RecvStream>,
}

type Incoming = Arc<tokio::sync::Mutex<UnboundedReceiver<Connection>>>;

fn conns() -> &'static Mutex<HashMap<i64, Connection>> {
    static M: OnceLock<Mutex<HashMap<i64, Connection>>> = OnceLock::new();
    M.get_or_init(|| Mutex::new(HashMap::new()))
}
fn streams() -> &'static Mutex<HashMap<i64, Arc<Stream>>> {
    static M: OnceLock<Mutex<HashMap<i64, Arc<Stream>>>> = OnceLock::new();
    M.get_or_init(|| Mutex::new(HashMap::new()))
}
fn endpoint_slot() -> &'static Mutex<Option<Endpoint>> {
    static M: OnceLock<Mutex<Option<Endpoint>>> = OnceLock::new();
    M.get_or_init(|| Mutex::new(None))
}
fn incoming_slot() -> &'static Mutex<Option<Incoming>> {
    static M: OnceLock<Mutex<Option<Incoming>>> = OnceLock::new();
    M.get_or_init(|| Mutex::new(None))
}

fn endpoint() -> Result<Endpoint, E> {
    endpoint_slot()
        .lock()
        .unwrap()
        .clone()
        .ok_or_else(|| E::Io("Iroh chưa khởi động".into()))
}
fn conn_of(id: i64) -> Result<Connection, E> {
    conns().lock().unwrap().get(&id).cloned().ok_or_else(|| E::Io("kết nối đã đóng".into()))
}
fn stream_of(id: i64) -> Result<Arc<Stream>, E> {
    streams().lock().unwrap().get(&id).cloned().ok_or_else(|| E::Io("luồng đã đóng".into()))
}
fn add_conn(c: Connection) -> i64 {
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    conns().lock().unwrap().insert(id, c);
    id
}
fn add_stream(send: SendStream, recv: RecvStream) -> i64 {
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    let s = Arc::new(Stream { send: tokio::sync::Mutex::new(send), recv: tokio::sync::Mutex::new(recv) });
    streams().lock().unwrap().insert(id, s);
    id
}

// ---------------------------------------------------------------- lỗi và tiện ích JNI

enum E {
    Io(String),
    Timeout,
    Connect(String),
}

fn throw(env: &mut JNIEnv, e: E) {
    let _ = match e {
        E::Io(m) => env.throw_new("java/io/IOException", m),
        E::Timeout => env.throw_new("java/net/SocketTimeoutException", "hết thời gian chờ"),
        E::Connect(m) => env.throw_new("java/net/ConnectException", m),
    };
}

/// Chạy thân hàm, đổi lỗi/panic thành ngoại lệ Java (panic xuyên ranh giới JNI sẽ làm app sập).
fn run<'a, T>(env: &mut JNIEnv<'a>, default: T, f: impl FnOnce(&mut JNIEnv<'a>) -> Result<T, E>) -> T {
    let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(env)));
    match r {
        Ok(Ok(v)) => v,
        Ok(Err(e)) => {
            throw(env, e);
            default
        }
        Err(_) => {
            throw(env, E::Io("lỗi nội bộ trong thư viện Iroh".into()));
            default
        }
    }
}

fn hex(b: &[u8]) -> String {
    const H: &[u8; 16] = b"0123456789abcdef";
    let mut s = String::with_capacity(b.len() * 2);
    for x in b {
        s.push(H[(x >> 4) as usize] as char);
        s.push(H[(x & 15) as usize] as char);
    }
    s
}

fn unhex32(s: &str) -> Option<[u8; 32]> {
    let b = s.as_bytes();
    if b.len() != 64 {
        return None;
    }
    let mut out = [0u8; 32];
    for i in 0..32 {
        let hi = (b[2 * i] as char).to_digit(16)?;
        let lo = (b[2 * i + 1] as char).to_digit(16)?;
        out[i] = (hi * 16 + lo) as u8;
    }
    Some(out)
}

fn parse_id(s: &str) -> Result<EndpointId, E> {
    let bytes = unhex32(s).ok_or_else(|| E::Io("EndpointId không hợp lệ".into()))?;
    EndpointId::from_bytes(&bytes).map_err(|e| E::Io(format!("EndpointId không hợp lệ: {e}")))
}

fn secret_from(env: &JNIEnv, arr: &JByteArray) -> Result<SecretKey, E> {
    let v = env.convert_byte_array(arr).map_err(|e| E::Io(format!("{e}")))?;
    let a: [u8; 32] = v.try_into().map_err(|_| E::Io("khóa bí mật phải dài 32 byte".into()))?;
    Ok(SecretKey::from_bytes(&a))
}

fn get_string(env: &mut JNIEnv, s: &JString) -> Result<String, E> {
    env.get_string(s).map(|j| j.into()).map_err(|e| E::Io(format!("{e}")))
}

fn ms(v: jint) -> Duration {
    if v <= 0 {
        Duration::from_secs(24 * 3600)
    } else {
        Duration::from_millis(v as u64)
    }
}

// ---------------------------------------------------------------- khởi động / dừng

#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeIdFromSecret<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    secret: JByteArray<'a>,
) -> jstring {
    run(&mut env, std::ptr::null_mut(), |env| {
        let sk = secret_from(env, &secret)?;
        let id = hex(sk.public().as_bytes());
        env.new_string(id).map(|s| s.into_raw()).map_err(|e| E::Io(format!("{e}")))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeStart<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    secret: JByteArray<'a>,
    port: jint,
) -> jstring {
    run(&mut env, std::ptr::null_mut(), |env| {
        let sk = secret_from(env, &secret)?;
        let id = hex(sk.public().as_bytes());
        stop_endpoint();

        let ep = rt().block_on(async {
            let mut b = Endpoint::builder(presets::N0).secret_key(sk).alpns(vec![ALPN.to_vec()]);
            if port > 0 {
                let addr = format!("0.0.0.0:{port}");
                b = b.bind_addr(addr.as_str()).map_err(|e| E::Io(format!("địa chỉ bind lỗi: {e}")))?;
            }
            b.bind().await.map_err(|e| E::Io(format!("không mở được cổng Iroh: {e}")))
        })?;

        // Nhận kết nối: bắt tay song song để một đối tác chậm không chặn các đối tác khác.
        let (tx, rx) = unbounded_channel::<Connection>();
        *incoming_slot().lock().unwrap() = Some(Arc::new(tokio::sync::Mutex::new(rx)));
        let ep2 = ep.clone();
        rt().spawn(async move {
            loop {
                let Some(incoming) = ep2.accept().await else { break };
                let tx = tx.clone();
                tokio::spawn(async move {
                    if let Ok(Ok(conn)) = tokio::time::timeout(Duration::from_secs(15), async { incoming.await }).await {
                        let _ = tx.send(conn);
                    }
                });
            }
        });

        *endpoint_slot().lock().unwrap() = Some(ep);
        env.new_string(id).map(|s| s.into_raw()).map_err(|e| E::Io(format!("{e}")))
    })
}

fn stop_endpoint() {
    let ep = endpoint_slot().lock().unwrap().take();
    *incoming_slot().lock().unwrap() = None;
    conns().lock().unwrap().clear();
    streams().lock().unwrap().clear();
    if let Some(ep) = ep {
        let _ = rt().block_on(async { tokio::time::timeout(Duration::from_secs(3), ep.close()).await });
    }
}

#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeShutdown<'a>(_env: JNIEnv<'a>, _c: JClass<'a>) {
    let _ = std::panic::catch_unwind(stop_endpoint);
}

/// true khi đã nối được relay chủ (có thể được gọi tới bằng EndpointId từ xa).
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeWaitOnline<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    timeout_ms: jint,
) -> jboolean {
    run(&mut env, JNI_FALSE, |_| {
        let ep = endpoint()?;
        let ok = rt().block_on(async { tokio::time::timeout(ms(timeout_ms), ep.online()).await.is_ok() });
        Ok(if ok { JNI_TRUE } else { JNI_FALSE })
    })
}

// ---------------------------------------------------------------- kết nối

/// Chặn tới khi có kết nối đến. Trả -1 khi endpoint đã đóng.
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeAccept<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
) -> jlong {
    run(&mut env, -1, |_| {
        let rx = incoming_slot().lock().unwrap().clone();
        let Some(rx) = rx else { return Ok(-1) };
        let conn = rt().block_on(async { rx.lock().await.recv().await });
        Ok(match conn {
            Some(c) => add_conn(c),
            None => -1,
        })
    })
}

/// `hint`: các địa chỉ IP:cổng gợi ý (LAN/USB), cách nhau bởi dấu phẩy; rỗng = chỉ dùng EndpointId
/// (Iroh tự tra địa chỉ, đục NAT, hoặc đi qua relay).
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeConnect<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    id: JString<'a>,
    hint: JString<'a>,
    timeout_ms: jint,
) -> jlong {
    run(&mut env, -1, |env| {
        let id = parse_id(&get_string(env, &id)?)?;
        let hint = get_string(env, &hint)?;
        let mut addr = EndpointAddr::new(id);
        for part in hint.split(',') {
            if let Ok(sa) = part.trim().parse::<SocketAddr>() {
                addr = addr.with_ip_addr(sa);
            }
        }
        let ep = endpoint()?;
        let res = rt().block_on(async { tokio::time::timeout(ms(timeout_ms), ep.connect(addr, ALPN)).await });
        match res {
            Err(_) => Err(E::Connect("hết thời gian chờ kết nối".into())),
            Ok(Err(e)) => Err(E::Connect(format!("{e}"))),
            Ok(Ok(c)) => Ok(add_conn(c)),
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeRemoteId<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    conn: jlong,
) -> jstring {
    run(&mut env, std::ptr::null_mut(), |env| {
        let c = conn_of(conn)?;
        let id = hex(c.remote_id().as_bytes());
        env.new_string(id).map(|s| s.into_raw()).map_err(|e| E::Io(format!("{e}")))
    })
}

/// true nếu có đường IP trực tiếp (LAN hoặc đục NAT thành công); false nếu chỉ còn relay.
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeHasIpPath<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    conn: jlong,
) -> jboolean {
    run(&mut env, JNI_FALSE, |_| {
        let c = conn_of(conn)?;
        let any_ip = c.paths().iter().any(|p| p.is_ip());
        Ok(if any_ip { JNI_TRUE } else { JNI_FALSE })
    })
}

/// Đóng kết nối có trễ: đã `finish` luồng thì chờ đối tác đóng (tối đa LINGER) rồi mới đóng hẳn,
/// để byte cuối không bị cắt.
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeCloseConn<'a>(
    _env: JNIEnv<'a>,
    _c: JClass<'a>,
    conn: jlong,
) {
    let c = conns().lock().unwrap().remove(&conn);
    if let Some(c) = c {
        rt().spawn(async move {
            let _ = tokio::time::timeout(LINGER, c.closed()).await;
            c.close(0u32.into(), b"bye");
        });
    }
}

// ---------------------------------------------------------------- luồng

/// Phía gọi: mở luồng. Luồng chỉ xuất hiện ở đối tác khi ta gửi byte đầu tiên (app luôn gửi trước).
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeOpenBi<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    conn: jlong,
) -> jlong {
    run(&mut env, -1, |_| {
        let c = conn_of(conn)?;
        let (s, r) = rt()
            .block_on(async { tokio::time::timeout(Duration::from_secs(10), c.open_bi()).await })
            .map_err(|_| E::Timeout)?
            .map_err(|e| E::Io(format!("mở luồng lỗi: {e}")))?;
        Ok(add_stream(s, r))
    })
}

/// Phía nhận: chờ đối tác gửi dữ liệu đầu tiên.
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeAcceptBi<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    conn: jlong,
    timeout_ms: jint,
) -> jlong {
    run(&mut env, -1, |_| {
        let c = conn_of(conn)?;
        let (s, r) = rt()
            .block_on(async { tokio::time::timeout(ms(timeout_ms), c.accept_bi()).await })
            .map_err(|_| E::Timeout)?
            .map_err(|e| E::Io(format!("nhận luồng lỗi: {e}")))?;
        Ok(add_stream(s, r))
    })
}

/// Trả số byte đọc được, hoặc -1 khi đối tác đã kết thúc luồng (EOF).
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeRead<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    stream: jlong,
    buf: JByteArray<'a>,
    off: jint,
    len: jint,
    timeout_ms: jint,
) -> jint {
    run(&mut env, -1, |env| {
        if len <= 0 {
            return Ok(0);
        }
        let st = stream_of(stream)?;
        SCRATCH.with(|cell| {
            let mut tmp = cell.borrow_mut();
            if tmp.len() < len as usize {
                tmp.resize(len as usize, 0);
            }
            let res = rt().block_on(async {
                tokio::time::timeout(ms(timeout_ms), async { st.recv.lock().await.read(&mut tmp[..len as usize]).await }).await
            });
            match res {
                Err(_) => Err(E::Timeout),
                Ok(Err(e)) => Err(E::Io(format!("đọc lỗi: {e}"))),
                Ok(Ok(None)) => Ok(-1),
                Ok(Ok(Some(n))) => {
                    let sl = unsafe { std::slice::from_raw_parts(tmp.as_ptr() as *const i8, n) };
                    env.set_byte_array_region(&buf, off, sl).map_err(|e| E::Io(format!("{e}")))?;
                    Ok(n as jint)
                }
            }
        })
    })
}

/// Ghi toàn bộ; chặn khi cửa sổ điều khiển luồng của QUIC đầy (như TCP).
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeWrite<'a>(
    mut env: JNIEnv<'a>,
    _c: JClass<'a>,
    stream: jlong,
    buf: JByteArray<'a>,
    off: jint,
    len: jint,
) {
    run(&mut env, (), |env| {
        if len <= 0 {
            return Ok(());
        }
        let st = stream_of(stream)?;
        SCRATCH.with(|cell| {
            let mut tmp = cell.borrow_mut();
            if tmp.len() < len as usize {
                tmp.resize(len as usize, 0);
            }
            let dst = unsafe { std::slice::from_raw_parts_mut(tmp.as_mut_ptr() as *mut i8, len as usize) };
            env.get_byte_array_region(&buf, off, dst).map_err(|e| E::Io(format!("{e}")))?;
            rt().block_on(async { st.send.lock().await.write_all(&tmp[..len as usize]).await })
                .map_err(|e| E::Io(format!("ghi lỗi: {e}")))
        })
    })
}

/// Kết thúc chiều gửi (đối tác đọc được EOF sau khi nhận hết) rồi bỏ luồng.
#[no_mangle]
pub extern "system" fn Java_com_wds_storage_iroh_IrohNative_nativeCloseStream<'a>(
    _env: JNIEnv<'a>,
    _c: JClass<'a>,
    stream: jlong,
) {
    let st = streams().lock().unwrap().remove(&stream);
    if let Some(st) = st {
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            rt().block_on(async {
                let mut s = st.send.lock().await;
                let _ = s.finish();
            })
        }));
    }
}
