# Wireless Distributed Storage — Giai đoạn 9: tích hợp Iroh 1.5.0

Toàn bộ tầng mạng cũ (TLS trên TCP + máy chủ rendezvous + STUN + đục NAT tự viết) được thay bằng **Iroh 1.5.0**
(QUIC, đục NAT, relay), lấy thẳng từ GitHub: `iroh = { git = "https://github.com/n0-computer/iroh", tag = "v1.5.0" }`.

**Chưa biên dịch/chạy** (cả Rust lẫn Kotlin): môi trường viết code không có Rust/NDK/Android SDK. CI sẽ biên dịch lần đầu;
nếu lỗi, gửi log để sửa. API Rust đã đối chiếu với tài liệu docs.rs của Iroh 1.x.

## Kiến trúc
- `iroh-bridge/` (Rust, cdylib `libwds_iroh.so`): cầu JNI **chặn (blocking)** quanh Iroh: khởi động endpoint, nhận/gọi kết nối,
  mở luồng hai chiều, đọc/ghi. Runtime tokio nằm trong thư viện; Kotlin gọi từ luồng IO như với socket cũ.
- `iroh/IrohNative.kt` (khai báo JNI), `IrohLink.kt` (luồng ↔ InputStream/OutputStream), `IrohNode.kt` (endpoint duy nhất:
  nghe + gọi + trạng thái relay).
- `PeerConnection` giờ bọc `IrohLink`; **giao thức khung (JSON + khung nhị phân) giữ nguyên** nên ghép nối, truyền blob,
  điều khiển từ xa không đổi.
- `TlsIdentity` (tên giữ nguyên): danh tính = khóa Ed25519 của Iroh, lưu mã hóa bằng Keystore. `fingerprint` = **EndpointId**
  (64 hex), thay cho dấu vân tay chứng chỉ ở DB, QR, PIN, quyền blob.
- `PeerDialer`: một lần gọi Iroh gom LAN/USB (địa chỉ gợi ý) + tra theo EndpointId + đục NAT + relay. Route hiển thị: LAN/USB/đục NAT/relay.
- NSD quảng bá thêm thuộc tính `eid` (EndpointId) để ghép nối PIN trong LAN; cổng quảng bá là cổng **UDP** của Iroh.
- Đã bỏ: `RendezvousClient`, `StunClient`, ô nhập địa chỉ rendezvous. Thư mục `rendezvous-server/` không còn được dùng (có thể xóa).

## Build
CI (`.github/workflows/build-apk.yml`) cài Rust + `cargo-ndk`, build `.so` cho arm64-v8a, armeabi-v7a, x86_64 vào
`app/src/main/jniLibs/`, rồi `assembleRelease`. Build tay: `cd iroh-bridge && cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release`.

## Lưu ý khi nâng cấp
- **Phải ghép nối lại mọi thiết bị**: danh tính đổi từ chứng chỉ TLS sang EndpointId. Khi ghép lại cùng một thiết bị (cùng id),
  blob đã lưu trên máy lưu trữ được tự chuyển quyền sở hữu sang EndpointId mới (`DeviceRepository.addPaired`).
- Xóa dữ liệu app hoặc mất khóa Keystore = danh tính mới (như trước).
- Relay/tra địa chỉ dùng hạ tầng công cộng của n0 (preset `N0`); tự host relay là việc sau này.
- Một kết nối đóng bị giữ tối đa 3 giây để byte cuối kịp tới nơi (tương tự FIN của TCP).

---

# Device Linking (tên cũ: Liên Kết Thiết Bị, Ổ Rời, Wireless Distributed Storage)

## Bản 1.3: nhắn tin, chọn tệp từ hộp chọn tệp của Android, sửa màn hình đen khi đổi video

**Nhắn tin.** Thẻ thiết bị có ô "Nhắn tin" (kèm số tin chưa đọc). Tin đi trên cùng kết nối đã xác thực với truyền tệp
(LAN, đục NAT hoặc relay). Máy kia offline thì tin nằm ở trạng thái "Đang chờ gửi" và tự gửi khi máy đó online; gửi lại
cùng một tin không bị hiện hai lần (mỗi tin có id riêng). Tin đến khi không mở chat sẽ hiện thông báo; bấm vào thông báo mở
thẳng cuộc trò chuyện. Giao thức: `{"t":"msg","id","text","ts"}` → `{"t":"msg_ok"}`. Máy bản cũ không hiểu `msg` nên tin
sẽ báo "Không gửi được": cần cài bản mới trên cả hai máy.

**Chọn tệp từ máy kia.** Device Linking giờ là một nguồn trong hộp chọn tệp của Android (`WdsDocumentsProvider`). Ở app nào
có nút tải lên/đính kèm: mở hộp chọn tệp → chọn "Device Linking" → chọn máy đang lưu tệp → chọn tệp. Chỉ thấy các tệp
đã nằm trong kho của app (tab Tệp). Tệp được giải mã về bộ nhớ đệm rồi mới trao cho app kia nên tệp lớn phải chờ tải xong và
máy lưu tệp phải đang online. Chỉ đọc: app khác không ghi/xoá được tệp trong kho.

**Sửa lỗi video.**
 - Màn hình đen cho tới khi chạm lại khi chuyển video: (1) khung chính tới trước khi bộ giải mã cấp bộ đệm thì trước đây bị bỏ và
   phải xin lại, mà màn hình tĩnh thì máy kia không có khung mới để gửi; nay khung được giữ lại và nạp ngay khi có bộ đệm,
   (2) cấu hình hình y hệt thì không dựng lại bộ giải mã, (3) máy bị điều khiển tự "đẩy" một khung (ngắt rồi gắn lại đầu ra
   VirtualDisplay) nếu bộ mã hoá im quá 1,2 giây trong lúc người xem đang chờ khung chính.
 - Bỏ lớp "Đang nhận hình…" vốn chỉ nháy lên trong tích tắc mỗi lần đổi hình.

## Bản 1.2: điều khiển từ xa mượt hơn (H.264 phần cứng), chọn chất lượng, truyền âm thanh

**Chưa biên dịch/chạy** (môi trường soạn không có Android SDK): để GitHub Actions build, gửi lại lỗi nếu có. Cần cài bản mới lên CẢ HAI máy
(giao thức hình đổi từ JPEG sang H.264, bản cũ và mới không nói chuyện được với nhau).

- **Nguyên nhân giật khi máy bị điều khiển thoát app**: cách cũ nén JPEG từng khung bằng CPU (có khi nén 3-4 lần/khung), khi app ra nền hệ thống
  hạ ưu tiên CPU nên máy ghi lag và khung bên xem lag cho tới khi mở lại app. Nay mã hoá bằng `MediaCodec` H.264 phần cứng nhập qua Surface
  (`remote/ScreenCapture.kt`): không sao chép điểm ảnh, không tốn CPU app, chạy ngoài tiến trình nên ra nền vẫn mượt. Thêm: luồng mã hoá/gửi ưu tiên
  cao, giữ `PARTIAL_WAKE_LOCK` + WifiLock độ trễ thấp trong lúc chia sẻ.
- **Xử lý độ trễ thông minh**: hàng đợi gửi đếm số byte chưa gửi; dồn quá ~250 ms → bỏ khung phụ, chờ khung chính kế tiếp (xin ngay), hạ băng thông 30%;
  êm 5 giây → tăng lại 12%/2,5 giây tới trần của mức chất lượng. Chỉ mã hoá khi có người xem; người vào sau luôn nhận cấu hình + khung chính trước.
  Xoay màn hình/đổi chất lượng: dựng lại bộ mã hoá, gắn vào cùng VirtualDisplay.
- **Chống dồn trễ sau vài phút** (sửa lần 2): bên xem gửi `ack` (tổng byte đã nhận) mỗi ~100 ms; máy ghi đo tuổi của gói cũ nhất chưa được báo nhận = độ trễ mạng thật
  (gồm cả bộ đệm TCP của hệ điều hành mà hàng đợi trong app không thấy). Trễ > 500 ms hoặc hàng đợi > 300 ms → bỏ khung phụ, chờ khung chính. Khung chính
  không còn bị tính là "nghẽn" (trước đây khung chính lớn gây vòng xin khung chính liên tục). Nhớ mức đã làm nghẽn, 30 giây không thử vượt; khung chính mỗi 4 giây;
  bộ đệm gửi TCP giới hạn 256 KB. Bên xem không còn vẽ lại cả màn hình mỗi khung.
- **Chọn chất lượng** (bên xem: thanh công cụ → Chất lượng, nhớ cho lần sau): Tự động / Thấp (cạnh dài 854) / Cân bằng (1280) / Cao (1920) / Rất nét (2560, 60 fps).
  Đổi tức thì, không cần kết nối lại. Giải mã phía xem cũng bằng phần cứng, vẽ thẳng lên `SurfaceView` (`remote/RcPlayer.kt`).
- **Âm thanh**: máy bị điều khiển bắt âm thanh đang phát (`AudioPlaybackCapture`, Android 10+, cần quyền Ghi âm — app hỏi khi bấm "Bật ghi màn hình"),
  nén AAC-LC 96 kbps (`remote/PlaybackAudio.kt`), bên xem phát bằng `AudioTrack` độ trễ thấp, hàng đợi giới hạn để không dồn trễ. Âm thanh lấy từ luồng phát của
  app trước khâu loa/âm lượng nên bạn tắt tiếng máy bị điều khiển, bên xem vẫn nghe (chưa kiểm chứng trên máy thật; app đặt cờ chặn bắt âm thanh thì im lặng).
  Bên xem có nút Âm thanh bật/tắt; tắt thì máy kia ngừng gửi tiếng luôn.
- Giao thức mới: xem `remote/RemoteProtocol.kt` (gói `VCONFIG`/`VIDEO` chia phần/`ACONFIG`/`AUDIO`; tin `quality`, `idr`, `audio`).

---


## Bản 1.1: đổi tên, gọn giao diện, bật không hạn chế một chạm, kết nối bền hơn, tải nhiều tệp

**Chưa biên dịch/chạy** (môi trường soạn không có Android SDK): hãy để GitHub Actions build và sửa lỗi cú pháp nếu có.
`applicationId` vẫn là `com.wds.storage` nên cài đè lên bản cũ giữ nguyên dữ liệu và khóa (nếu chữ ký APK khác thì Android
đòi gỡ bản cũ: khi đó hãy xuất sao lưu khóa ở bản cũ trước, vì gỡ app là mất khóa mã hóa).

- **Tên app**: một chuỗi duy nhất `app_name` trong `app/src/main/res/values/strings.xml` (launcher + thông báo). Đổi tên khác chỉ sửa ở đó.
- **Giao diện**: bỏ tab "Tổng quan" (dung lượng nay là thẻ đầu tiên của tab Thiết bị); thẻ thiết bị bỏ IP:cổng; thẻ tệp bỏ dòng SHA-256;
  Cài đặt chia "Cơ bản" (tên, Bật không hạn chế, giới hạn dung lượng) / "Bảo mật" (xác nhận ghép nối, PIN, sao lưu khóa) và
  "Cài đặt nâng cao" thu gọn mặc định (tự kết nối lại, USB, rendezvous, chẩn đoán, tự xóa tệp gốc, dữ liệu).
- **Bật không hạn chế**: một công tắc (`ui/common/Unrestricted.kt`) làm cả chuỗi: bật chạy nền, xin quyền thông báo, rồi hộp thoại hệ thống
  "Cho phép luôn chạy nền" (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`). Ở tab Thiết bị thẻ này tự ẩn khi đã bật xong. Quyền này Google Play
  hạn chế; app phát hành bằng APK nên chấp nhận. Trình tiết kiệm pin riêng của hãng (Samsung "Ứng dụng ngủ", Xiaomi...) vẫn có thể cần chỉnh tay.
- **Máy báo offline dù đang bật** (các sửa, chưa kiểm chứng trên máy thật):
  1. Máy chủ TLS nhớ và dùng lại cổng cũ (trước đây cổng ngẫu nhiên mỗi lần chạy, mDNS không báo kịp thì địa chỉ đã lưu thành sai).
  2. NSD thử lại resolve (tối đa 4 lần) và đăng ký dịch vụ (tối đa 4 lần) thay vì bỏ cuộc sau một lỗi; quét lại mỗi 90 giây khi còn máy offline.
  3. Máy A hỏi trạng thái máy B kèm cổng của A; B biết A đang bật và ở đâu, cập nhật địa chỉ và gọi ngược lại ngay nếu đang coi A là offline
     (cứu trường hợp mDNS chỉ chạy một chiều). Có chặn vòng lặp gọi qua lại.
  4. Máy đang online mà một lần hỏi lỗi thì thử lại 2 lần (1,5 s, 3 s) trước khi báo offline; backoff khi offline tối đa 1 phút (trước là 5 phút).
- **Tải nhiều tệp**: nút Tải lên chọn được nhiều tệp, chọn thiết bị đích một lần, mỗi tệp thành một giao dịch (hàng đợi tự giới hạn số tệp chạy song song).

---
## Điều khiển từ xa bằng cảm ứng (thêm vào bản 1.1)

Điều khiển từ xa bằng cảm ứng: máy A xem màn hình máy B toàn màn hình và chạm/vuốt/gõ chữ như đang cầm máy B.
Đi qua cùng kênh TLS đã ghép nối nên chạy được cả LAN, đục NAT và relay. Không đổi schema DB.
**Mã Kotlin chưa từng được biên dịch** (môi trường soạn không có Android SDK); máy trạng thái chèn cử chỉ đã được mô phỏng
lại bằng Python (20.000 chuỗi ngẫu nhiên, không kẹt ngón). Hãy để CI build và thử trên 2 điện thoại.

## Cách dùng
Trên máy BỊ điều khiển (B): Cài đặt → "Điều khiển từ xa":
1. Bật trợ năng "Device Linking - điều khiển từ xa" (Android 13+ cài ngoài cửa hàng: Thông tin ứng dụng → ⋮ → Cho phép cài đặt bị hạn chế).
2. Bật ghi màn hình, chọn chia sẻ toàn màn hình (Android 14+: mỗi lần dừng phải bật lại).
3. Bật công tắc cho thiết bị A trong danh sách được phép (mặc định không ai được phép).
Trên máy điều khiển (A): Thiết bị → chọn B (online) → "Điều khiển từ xa". Nút Back của A mở/đóng thanh công cụ bên phải
(Quay lại, Home, Đa nhiệm, Thông báo, Nhập chữ, Xóa lùi, Thoát).

## Thiết kế
- `remote/RemoteControlHost` (B) chỉ phục vụ khi: thiết bị gọi nằm trong danh sách cho phép + đang ghi màn hình + trợ năng đang chạy;
  một người điều khiển tại một thời điểm; tắt chia sẻ / thu quyền / tắt trợ năng thì phiên dừng ngay. Gỡ ghép nối thu quyền.
- `remote/ScreenCapture`: MediaProjection → ImageReader → JPEG (cạnh dài ≤ 1280, tối đa ~12 khung/giây, chất lượng tự chỉnh
  để mỗi khung ≤ 120 KB). Chỉ nén khi có người xem. Kênh khung chỉ giữ khung mới nhất nên độ trễ không tích luỹ.
- `remote/ScreenCaptureService`: foreground service loại `mediaProjection` (bắt buộc từ Android 14), thông báo có nút Dừng.
- `remote/RemoteAccessibilityService` + `TouchInjector`: cử chỉ liên tục bằng chuỗi nét nối (`willContinue`/`continueStroke`),
  gộp move, xếp hàng lần chạm chồng nhau để không kẹt ngón.
- Giao thức: xem `remote/RemoteProtocol.kt`. B→A là khung nhị phân (JPEG/ping/kết thúc), A→B là JSON (touch/key/text/ping).
- `ui/remote/RemoteControlActivity`: toàn màn hình, ẩn thanh hệ thống, giữ sáng, xoay được.

## Giới hạn (nói thẳng)
- Chỉ một ngón; chưa có thu phóng hai ngón.
- JPEG từng khung, không phải H.264: tốn băng thông hơn, nhưng đơn giản và ít lỗi. Qua relay/4G sẽ giật hơn LAN.
- Không mở khoá/đánh thức máy B được; màn hình khoá hoặc cửa sổ đặt cờ chặn chụp màn hình (app ngân hàng, nhập mật khẩu ở một số app) hiện màn đen.
- Cử chỉ vuốt từ mép của hệ thống trên máy A (back gesture) có thể tranh với vuốt mép; dùng nút Quay lại trong thanh công cụ.
- Dịch vụ trợ năng bị hãng máy/tối ưu pin giết thì phải bật lại. Không thể bật trợ năng hay đồng ý ghi màn hình từ xa: bắt buộc có người thao tác trên máy B.

---

# Wireless Distributed Storage — Giai đoạn 8

Kiểm thử hiệu năng, bảo mật, ổn định. Xem `docs/SECURITY.md` (mô hình đe dọa, lỗi đã sửa, danh sách rà soát) và `docs/TESTING.md`
(bộ test tự động, quy trình đo hiệu năng, 11 kịch bản ổn định). Công cụ: `scripts/soak-monitor.sh`, `scripts/chaos-network.sh`,
`scripts/rogue-peer.py`; trong app: Cài đặt → Chẩn đoán hiệu năng (đo AES-GCM/SHA-256 và thông lượng mạng tới thiết bị đã ghép nối).

Đã chạy thật: `cd rendezvous-server && npm test` (17 nhóm kiểm thử, PASS). **Chưa biên dịch/chạy**: toàn bộ Kotlin, gồm
`./gradlew testDebugUnitTest` và `connectedDebugAndroidTest`; chưa đo hiệu năng trên điện thoại.

Sửa trong giai đoạn này: máy chủ rendezvous sập vì một khung JSON `null` chưa xác thực; hai bên ghi cùng một blob chồng nhau;
thêm giới hạn kết nối (app và máy chủ); chặn chụp màn hình ở màn QR/PIN.

---

# (Giai đoạn 7)

Kết nối khác mạng: máy chủ rendezvous nhỏ + STUN, đục NAT TCP, relay dự phòng. minSdk 26, targetSdk 35.
Không đổi schema DB. **Máy chủ (thư mục `rendezvous-server/`) đã được chạy và kiểm thử thật. Phần Kotlin trên Android
chưa từng được biên dịch hay chạy.**

## Cách hoạt động
Thứ tự thử cho mọi kết nối tới thiết bị đã ghép nối (`PeerDialer`): LAN (địa chỉ NSD/QR, 2,5 giây) → đục NAT → relay.
Mọi nơi trước đây tự mở socket (trạng thái thiết bị, truyền tệp, đẩy blob giữa hai máy lưu trữ, ghép nối QR) đều đi qua `PeerDialer`.
- `RendezvousClient`: giữ một kênh điều khiển TLS (ghim dấu vân tay chứng chỉ máy chủ) tới rendezvous, xác thực bằng chữ ký ECDSA
  của khóa Keystore, ping mỗi 25 giây, tự kết nối lại (backoff 2 giây → 60 giây) và kết nối lại ngay khi đổi mạng.
- `StunClient`: Binding Request UDP (RFC 5389) tới 2 máy chủ Google và 2 cổng STUN của chính rendezvous, từ cùng một socket.
  Cổng công khai giống nhau = NAT ánh xạ độc lập ("eim", có cơ hội đục); khác nhau = đối xứng ("sym") → bỏ qua đục NAT, đi relay ngay.
- Đục NAT TCP: máy chủ cho mỗi bên biết địa chỉ công khai mà nó quan sát được của kênh điều khiển bên kia. Hai bên đồng thời mở
  TCP tới nhau từ chính cổng nguồn của kênh điều khiển (SO_REUSEADDR), tối đa 8 giây. Rồi bắt tay TLS tương hỗ ghim chứng chỉ
  (bên yêu cầu làm client). Bắt tay lỗi hoặc hết 8 giây thì cả hai bên chuyển sang relay theo cùng quy tắc.
- Relay: mỗi bên mở kết nối TLS mới tới máy chủ, gửi `relay_join` có chữ ký; đủ hai bên thì máy chủ chuyển tiếp byte thô.
  TLS tương hỗ giữa hai điện thoại chạy bên trong nên máy chủ chỉ thấy bản mã.
- Thiết bị online ở đường từ xa được kiểm tra mỗi phút bằng `presence` (rẻ), mở phiên đầy đủ mỗi 5 phút để cập nhật dung lượng.
- Ghép nối khác mạng: chỉ bằng QR (mã QR có dấu vân tay + bí mật một lần nên không cần tin máy chủ). Quét QR mà LAN không tới
  được thì tự đi qua rendezvous. Ghép bằng PIN vẫn chỉ trong LAN (cần tìm thiết bị qua NSD).
- Cài đặt → Kết nối khác mạng: dán `wdsr://host:7443?fp=…`, xem trạng thái, NAT, địa chỉ công khai và đường đang dùng của từng máy.
- Hàng đợi truyền: mất đường (kể cả rendezvous) thì giao dịch vào "Chờ kết nối lại" như Giai đoạn 6.

## Kiểm thử
Chuẩn bị: một VPS có IP công khai chạy `rendezvous-server` (xem README trong đó). Máy chủ tự kiểm thử: `cd rendezvous-server && npm test`.
Trên 2 điện thoại A và B:
1. Cả hai dán cùng địa chỉ rendezvous. Trạng thái phải thành "đã kết nối" và hiện địa chỉ công khai + loại NAT. Log máy chủ có `online <id>`.
2. Ghép nối khi cùng Wi-Fi (QR). Tắt Wi-Fi B, bật dữ liệu di động. Sau ≤ 1 phút A thấy B online; Cài đặt ghi đường "đục NAT" hoặc "relay".
3. Upload 100 MB từ A lên B qua đường đó; hash tải về đúng. Log máy chủ có `relay … start` nếu đi relay.
4. Ghép nối từ xa: xóa B khỏi A (và ngược lại), để A và B ở hai mạng khác nhau, B hiện QR, A quét: ghép nối thành công qua rendezvous.
5. Tắt máy chủ rendezvous giữa lúc đang truyền qua relay: giao dịch báo "Chờ kết nối lại"; bật lại máy chủ: tự chạy tiếp.
6. Đưa A và B về cùng Wi-Fi: đường chuyển về "LAN" (dùng nút Kết nối ở màn Thiết bị nếu chưa tự chuyển).
7. Chặn UDP ra ngoài trên mạng A (hoặc mạng 4G của nhà mạng dùng CGNAT): NAT báo "unknown"/"sym", vẫn dùng được qua relay.
8. Sai dấu vân tay trong địa chỉ: trạng thái "Không xác thực được máy chủ"; không có dữ liệu nào gửi đi.
9. Kiểm tra máy chủ không đọc được nội dung: `tcpdump`/log máy chủ chỉ thấy byte mờ; thử chuyển tệp văn bản chứa chuỗi dễ nhận ra, không thấy chuỗi đó trong gói.
10. Cài lại app trên A với rendezvous bật: máy chủ trả `id_taken` hoặc phiên mới (xem giới hạn bên dưới).

## Giới hạn hiện tại (nói thẳng)
- Tỉ lệ đục NAT TCP thấp hơn UDP; mạng di động (CGNAT) thường là NAT đối xứng nên chủ yếu sẽ đi relay. Phân loại NAT dựa trên UDP chỉ là ước lượng cho TCP.
- Chỉ IPv4. Máy chủ rendezvous chỉ cần IPv4 công khai.
- Relay tốn băng thông máy chủ của bạn và chậm hơn; máy chủ là điểm đơn lẻ (sập thì mất đường khác mạng, LAN vẫn chạy).
- Máy chủ thấy siêu dữ liệu (ID, IP, ai nối với ai, lượng byte), không thấy nội dung.
- ID thiết bị gắn với khóa Keystore ở lần đầu thấy. Cài lại app sinh ID mới nên không đụng; nhưng khôi phục cùng ID với khóa mới thì bị
  `id_taken` (xóa mục đó trong `devices.json`).
- Kênh điều khiển giữ kết nối mỗi 25 giây: tốn pin và chỉ sống khi tiến trình app còn sống (bật Chạy nền ở Giai đoạn 6).
- Wi-Fi Direct chưa làm. Chưa có kiểm thử tự động phía Android; đục NAT thật chỉ kiểm chứng được trên mạng thật.

---

# (Giai đoạn 6)

Chạy nền bằng Foreground Service, tự kết nối lại, giao dịch "chờ kết nối" tự chạy tiếp khi thiết bị online trở lại.
minSdk 26, targetSdk 35. Không đổi schema DB (thêm trạng thái `WAITING`). **Mã Kotlin chưa từng được biên dịch.**
Các phần Giai đoạn 5 và trước giữ nguyên, xem bên dưới.

## Thiết kế
- `StorageService` (foreground, loại `connectedDevice` = "giao tiếp với thiết bị khác qua kết nối mạng"):
  giữ tiến trình sống để máy chủ TLS tiếp tục phục vụ khi tắt màn hình. Loại này không có giới hạn thời gian
  như `dataSync` (Android 15 giới hạn 6 giờ/ngày). Rủi ro: chính sách Google Play về loại FGS; nếu bị từ chối thì
  đổi sang `specialUse` kèm giải trình (chỉ sửa manifest và một hằng số).
- `ServiceController`: bật service khi bật "Chạy nền" HOẶC có giao dịch RUNNING/QUEUED/WAITING; tắt (trễ 3 giây) khi hết cả hai.
- Khóa hệ thống chỉ giữ khi cần: MulticastLock suốt thời gian service chạy (mDNS khi màn hình tắt); WakeLock có thời hạn
  2 phút (gia hạn mỗi giây) và WifiLock chỉ khi có giao dịch đang chạy, nhả ngay khi rảnh.
- `ConnectionSupervisor`:
  - đổi mạng: đăng ký/quét NSD lại (IP đổi), thử kết nối mọi thiết bị song song, chạy lại giao dịch đang chờ;
  - mất mạng: đánh dấu mọi thiết bị offline ngay;
  - định kỳ: thiết bị offline thử lại với backoff 10 giây → 5 phút; thiết bị online kiểm tra mỗi 60 giây;
  - tôn trọng cài đặt "Tự động kết nối lại".
- Giao dịch lỗi mạng (đứt socket, timeout, chưa biết địa chỉ, nguồn không tới được đích) sau 3 lần thử nhanh chuyển
  sang `WAITING` thay vì FAILED, tự chạy tiếp khi mọi thiết bị liên quan online (cách nhau ≥ 20 giây), tối đa 24 giờ kể từ lúc
  tạo. Lỗi dữ liệu/quyền/hash vẫn FAILED ngay. Tải xuống đổi sang bản sao khác nếu bản đang dùng offline.
- Thông báo: số thiết bị online, giao dịch đang chạy, tốc độ, thanh tiến trình; nút "Dừng" = tắt Chạy nền + tạm dừng mọi giao dịch.
- `BootReceiver`: sau khi khởi động máy, nếu bật Chạy nền thì bật lại service.
- Không dùng WorkManager (cố ý): app ở nền không được bật FGS từ worker, chu kỳ tối thiểu 15 phút và thêm dependency.
  Thay vào đó: service `START_STICKY` (hệ thống khởi động lại sau khi giết), `recover()` khi tiến trình khởi động,
  và BootReceiver.
- Cài đặt: quyền thông báo (Android 13+), trạng thái tối ưu pin kèm nút mở màn hình cài đặt (không dùng
  `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` vì bị Google Play hạn chế).

## Kiểm thử trên 2 điện thoại (A và B đã ghép nối, B lưu trữ)
1. Bật Chạy nền trên B, cấp quyền thông báo: thông báo "Device Linking đang chạy" xuất hiện. Thoát app (vuốt khỏi recent) rồi
   mở lại: thông báo vẫn còn (service sống).
2. Tắt màn hình B 10 phút (không sạc). Từ A upload 200 MB lên B: phải chạy được. Nếu A không thấy B (offline), xem mục
   "Giới hạn" về Doze và tối ưu pin.
3. Giữa lúc truyền, tắt Wi-Fi A 30 giây rồi bật: giao dịch chuyển "Chờ kết nối lại", rồi tự chạy tiếp, hash cuối cùng đúng.
4. Đổi mạng: chuyển hai máy sang cùng hotspot khác. Trong ~10–30 giây B hiện lại online trên A không cần thao tác.
5. Tắt B hẳn 2 phút rồi bật lại (mở khóa máy nếu cần): A tự thấy B online (backoff tối đa 5 phút). Giao dịch đang chờ tự chạy.
6. Hạ B bằng nút "Dừng" trên thông báo: Chạy nền tắt, giao dịch tạm dừng, thông báo biến mất sau ~3 giây.
7. Kill app: `adb shell am force-stop com.wds.storage` khi bật Chạy nền: service không tự sống lại sau force-stop (hành vi của Android),
   nhưng `adb shell am kill com.wds.storage` (hoặc hệ thống giải phóng RAM) thì service sticky khởi động lại.
8. Khởi động lại B với Chạy nền bật: sau khi mở khóa, thông báo xuất hiện lại.
9. Tắt tùy chọn Chạy nền trong khi không có giao dịch: service dừng. Bắt đầu một upload: service tự bật rồi tự tắt khi xong.
10. Chặn thông báo (Cài đặt hệ thống): service vẫn chạy, Cài đặt báo "Chưa cấp quyền thông báo".

## Giới hạn hiện tại (nói thẳng)
- Chưa có bảo đảm nào khi hãng máy dùng trình tiết kiệm pin riêng (Xiaomi, Oppo, Vivo, Huawei, Samsung…): có thể giết service.
  Cần người dùng cho "chạy nền không giới hạn".
- Doze: foreground service được ưu tiên hơn app thường nhưng hành vi mạng khi tắt màn hình lâu, không sạc, khác nhau theo hãng và
  phiên bản Android. Cần kiểm thử thực tế (bước 2); nếu B bị cô lập thì thêm app vào danh sách miễn tối ưu pin.
- Force-stop từ người dùng dừng mọi thứ cho tới khi app được mở lại: không có cách hợp lệ nào vượt qua.
- Từ Android 12, app ở nền không bật được FGS; giao dịch luôn tạo từ UI nên ổn, nhưng nếu tiến trình bị hồi sinh ở nền
  mà không có service thì chỉ chạy tới khi tiến trình bị dọn.
- Heartbeat/backoff chạy khi tiến trình còn sống (không có service thì chỉ khi app mở hoặc tiến trình chưa bị dọn).
- Vẫn chỉ trong cùng mạng LAN (Giai đoạn 7 giải quyết khác mạng).

---

# (Giai đoạn 5)

Quản lý tệp phân tán: mỗi tệp có thể có nhiều bản sao trên nhiều thiết bị; sao chép / di chuyển giữa các thiết bị;
xem vị trí chính xác; kiểm tra sức khỏe từng bản sao. minSdk 26, targetSdk 35. DB tự migrate 4 → 5.
**Mã Kotlin chưa từng được biên dịch** (môi trường soạn thảo không có Android SDK). Hãy build và sửa lỗi cú pháp nếu có.

## Thiết kế
- Bảng `file_replicas(fileId, deviceId, state)`: STORED / PENDING / MISSING. `FileEntity.storageDeviceId` là bản chính.
  Dung lượng đã dùng trên mỗi thiết bị tính theo bản sao thực tế.
- Chủ sở hữu (A) chỉ điều phối. Hai trường hợp:
  1. Nguồn hoặc đích là máy A: `BlobCopier` stream blob mờ qua A (một chặng mạng), resume theo byte đích đang có.
  2. Nguồn B, đích C đều là máy khác (phương án 2): A gọi `blob_grant` ở C (giữ chỗ blob, ghi SHA-256 mong đợi,
     chỉ định B là bên ghi được ủy quyền), rồi gọi `blob_push` ở B. B tự kết nối TLS tới C bằng ghép nối của chính B
     và đẩy blob; A chỉ nhận tiến trình. Dữ liệu không đi qua A, DEK không rời A.
- Bên được ủy quyền chỉ được `stat` và ghi đúng blob đó; C từ chối chốt nếu SHA-256 thực tế khác SHA-256 mong đợi
  do A cấp, nên B không thể ghi dữ liệu khác. Ủy quyền tự hết khi blob hoàn tất.
- Di chuyển = sao chép xong → cập nhật bản chính → xóa ở nguồn. Nếu xóa nguồn lỗi, giao dịch FAILED và "Tiếp tục"
  sẽ thử xóa lại; lúc đó tệp vẫn có đủ bản sao, không mất dữ liệu.
- Tải xuống chọn bản sao STORED đang online (ưu tiên máy này, rồi bản chính); lỗi mạng thì lần thử sau đổi sang bản khác.
- Xóa tệp xóa trên mọi bản sao; thiết bị nào offline thì báo tên và giữ metadata để thử lại.
- Kiểm tra nhanh: hỏi blob còn, đủ kích thước. Kiểm tra sâu: máy lưu trữ băm lại toàn bộ blob trên đĩa. Bản hỏng/mất
  được đánh dấu "Mất/hỏng".
- Sao lưu khóa `.wdskeys` giờ chứa cả danh sách bản sao; nhận lại quyền (`claimAll`) chạy trên mọi bản sao.

## Kiểm thử (cần 3 điện thoại: A chủ sở hữu, B nguồn, C đích; B và C phải ghép nối với nhau)
Chuẩn bị: ghép A–B, A–C và B–C (mở Thiết bị trên B hoặc C và ghép nối như bình thường). Cả ba cùng Wi-Fi.
1. Upload tệp ~200 MB từ A lên B. Mở "Vị trí": một bản ở B (bản chính).
2. Sao chép B → C: tab Truyền hiện "Sao chép" chạy tiến trình. Xong thì "Vị trí" có 2 bản STORED; danh sách ghi "+1 bản sao".
   Kiểm tra dữ liệu đi thẳng B→C: tắt Wi-Fi trên A giữa chừng (A mất liên lạc, B→C vẫn chạy tới khi B không còn báo được cho A;
   khi A có lại mạng, bấm "Tiếp tục" để hoàn tất).
3. Hash đích: `adb -s <C> shell run-as com.wds.storage sha256sum files/blobs/<uuid>.blob` trùng với B.
4. Tải xuống: tắt B, tải trên A: lấy từ C và hash plaintext đúng. Bật B lại.
5. Kiểm tra nhanh/sâu: bấm cả hai ở "Vị trí": cả hai bản "Toàn vẹn". Sửa 1 byte blob ở C bằng `dd conv=notrunc`, kiểm tra sâu:
   C báo "SHA-256 trên đĩa không khớp", trạng thái "Mất/hỏng". Tải xuống vẫn thành công từ B.
6. Di chuyển B → máy A: bản chính chuyển sang A, blob ở B bị xóa (`ls files/blobs` trên B), danh sách còn đúng 2 bản (A, C).
7. Xóa bản sao ở C: còn bản ở A. Thử xóa bản duy nhất: bị từ chối.
8. Chưa ghép B–C: sao chép B → C báo "Hai máy lưu trữ chưa được ghép nối với nhau". Giao dịch FAILED, không có blob mồ côi ở C
   (hủy giao dịch sẽ dọn).
9. Hủy giữa chừng: bấm Hủy khi đang sao chép: blob dở ở đích bị xóa, bản nguồn nguyên vẹn.
10. Xóa tệp khi một bản sao offline: báo tên thiết bị chưa xóa được; bật lại và xóa lần nữa.

## Giới hạn hiện tại (nói thẳng)
- Chưa đồng bộ danh mục tệp trực tiếp giữa nhiều máy của cùng một người (cần danh tính chủ chung). Hiện khôi phục qua
  sao lưu khóa + nhận lại quyền.
- Kiểm tra sâu blob rất lớn có thể vượt thời gian chờ 120 giây của kết nối.
- Sao chép giữa hai máy lưu trữ đòi hỏi hai máy đã ghép nối với nhau và cùng mạng (khác mạng: Giai đoạn 7).
- Truyền khi app ở nền chưa được bảo đảm (Giai đoạn 6).
- Cần build thật và chạy thử trên máy: chưa có kiểm thử tự động.

## Widget màn hình chính

Giữ lâu màn hình chính → Widget → Device Linking. Có hai widget: **Dung lượng** (2x2, vòng tròn dung lượng đã dùng của máy này và các máy đang online) và **Thiết bị** (4x2, kéo giãn được: chấm online, tên, dung lượng trống, pin; kéo cao hơn thì hiện thêm dòng). Bấm vào widget để mở app. Dữ liệu tự cập nhật khi thông tin thiết bị đổi (tối đa 3 giây một lần) và 30 phút một lần theo chu kỳ của hệ thống. Mã nguồn: `app/src/main/java/com/wds/storage/widget/WdsWidgets.kt`.
