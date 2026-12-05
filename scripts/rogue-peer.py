#!/usr/bin/env python3
"""Kiểm thử bảo mật từ phía kẻ tấn công trong LAN: một "thiết bị lạ" (chứng chỉ chưa ghép nối) gọi thẳng vào cổng của điện thoại.
Dùng: scripts/rogue-peer.py <ip> <cổng>      (IP và cổng: xem Cài đặt/Thiết bị hoặc `adb logcat -s PeerServer`; cổng NSD ngẫu nhiên)
      scripts/rogue-peer.py --selftest        (tự kiểm tra script với máy chủ giả, không cần điện thoại)
Mong đợi trên điện thoại thật: MỌI yêu cầu dữ liệu đều trả error/not_paired rồi đóng kết nối; không có blob nào được tạo,
không có dung lượng nào bị giữ chỗ; gói rác không làm app crash. Script thoát mã 1 nếu có yêu cầu nào được phục vụ.
"""
import json, os, socket, ssl, struct, subprocess, sys, tempfile, threading, uuid

def frame(obj):
    b = json.dumps(obj).encode()
    return struct.pack(">I", len(b)) + b

def recv_frame(s):
    h = b""
    while len(h) < 4:
        c = s.recv(4 - len(h))
        if not c: return None
        h += c
    n = struct.unpack(">I", h)[0]
    if n < 1 or n > 65536: return {"t": "?", "reason": f"bad_len_{n}"}
    d = b""
    while len(d) < n:
        c = s.recv(n - len(d))
        if not c: return None
        d += c
    return json.loads(d)

def mkcert(d):
    key, crt = os.path.join(d, "k.pem"), os.path.join(d, "c.pem")
    subprocess.run(["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
                    "-keyout", key, "-out", crt, "-days", "2", "-subj", "/CN=rogue"], check=True, capture_output=True)
    return crt, key

def connect(host, port, crt, key):
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    ctx.load_cert_chain(crt, key)
    s = ctx.wrap_socket(socket.create_connection((host, port), timeout=8), server_hostname=host)
    s.settimeout(8)
    return s

def run(host, port):
    d = tempfile.mkdtemp()
    crt, key = mkcert(d)
    bid = str(uuid.uuid4())
    probes = [
        {"t": "status"},
        {"t": "blob_stat", "blobId": bid},
        {"t": "blob_put", "blobId": bid, "size": 1 << 30, "offset": 0, "claim": None},   # thử giữ chỗ 1 GiB
        {"t": "blob_get", "blobId": bid, "offset": 0},
        {"t": "blob_delete", "blobId": bid},
        {"t": "blob_grant", "blobId": bid, "size": 10, "sha256": "", "claim": None, "delegate": "a" * 64},
        {"t": "blob_claim", "blobId": bid, "secret": "AAAA"},
        {"t": "blob_push", "blobId": bid, "target": str(uuid.uuid4())},
        {"t": "speed_test", "dir": "down", "bytes": 1 << 28},
        {"t": "blob_stat", "blobId": "../../etc/passwd"},
    ]
    served = 0
    for p in probes:
        try:
            s = connect(host, port, crt, key)
            s.sendall(frame(p))
            r = recv_frame(s)
            s.close()
        except Exception as e:
            print(f"  {p['t']:<12} -> kết nối bị đóng ({type(e).__name__}) : OK"); continue
        ok = r is not None and r.get("t") == "error"
        served += 0 if ok else 1
        print(f"  {p['t']:<12} -> {r}  {'OK' if ok else 'BỊ PHỤC VỤ!'}")
    # gói rác
    for g in (b"\x00" * 10, os.urandom(300), b"\xff\xff\xff\xff" + os.urandom(20), frame({"t": None}), b"GET / HTTP/1.1\r\n\r\n"):
        try:
            s = connect(host, port, crt, key); s.sendall(g); s.settimeout(2)
            try: s.recv(1)
            except Exception: pass
            s.close()
        except Exception: pass
    # app còn sống?
    try:
        s = connect(host, port, crt, key); s.sendall(frame({"t": "status"})); r = recv_frame(s); s.close()
        print("  sau gói rác, app vẫn phản hồi:", r)
    except Exception as e:
        print("  SAU GÓI RÁC APP KHÔNG PHẢN HỒI:", e); served += 1
    print("KẾT QUẢ:", "ĐẠT (không yêu cầu nào được phục vụ)" if served == 0 else f"KHÔNG ĐẠT ({served} vấn đề)")
    return 0 if served == 0 else 1

def selftest():
    d = tempfile.mkdtemp()
    crt, key = mkcert(d)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); ctx.load_cert_chain(crt, key)
    ls = socket.socket(); ls.bind(("127.0.0.1", 0)); ls.listen(20)
    port = ls.getsockname()[1]
    def serve():
        while True:
            try:
                c, _ = ls.accept(); t = ctx.wrap_socket(c, server_side=True); t.settimeout(2)
                m = recv_frame(t)
                if m is not None: t.sendall(frame({"t": "error", "reason": "not_paired"}))
                t.close()
            except Exception: pass
    threading.Thread(target=serve, daemon=True).start()
    return run("127.0.0.1", port)

if __name__ == "__main__":
    if len(sys.argv) == 2 and sys.argv[1] == "--selftest": sys.exit(selftest())
    if len(sys.argv) != 3: print(__doc__); sys.exit(2)
    sys.exit(run(sys.argv[1], int(sys.argv[2])))
