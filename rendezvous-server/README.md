# Máy chủ rendezvous + relay + STUN

Một tệp Node.js (>= 18), không phụ thuộc gói ngoài. Đã kiểm thử đầu-cuối thật: `npm test` (xác thực ECDSA, chặn chiếm ID,
chặn kẻ lạ vào relay, relay 8 MiB qua TLS tương hỗ lồng bên trong, hết hạn phiên, STUN).

## Chạy
```sh
./gen-cert.sh ./data            # tạo chứng chỉ tự ký, in dấu vân tay
node server.js --data=./data --port=7443 --stun-port=3478 [--relay-max-gb=50]
```
Mở trên tường lửa: TCP 7443 và UDP 3478, 3479. Máy chủ in ra dòng `wdsr://<địa-chỉ>:7443?fp=…`: thay `<địa-chỉ>` bằng IP/tên miền
công khai rồi dán vào Cài đặt → Kết nối khác mạng ở mọi điện thoại. Không đặt sau reverse proxy HTTP (cần TLS thô).
Nên chạy bằng systemd và giữ `data/devices.json` (khóa công khai đã đăng ký; mất tệp này thì ai đến trước chiếm lại được ID
của máy đang offline, nhưng vẫn không qua được xác thực TLS giữa hai điện thoại).

## Mô hình tin cậy
- Máy chủ không tin cậy về nội dung: TLS tương hỗ ghim chứng chỉ giữa hai điện thoại chạy bên trong relay/kênh đục NAT, và tệp còn
  được mã hóa AES-256-GCM từ trước. Máy chủ thấy: ID thiết bị, IP, ai kết nối với ai, thời điểm và số byte.
- Điện thoại xác thực với máy chủ bằng chữ ký ECDSA từ khóa Keystore (lần đầu thấy thì lưu khóa công khai, TOFU).
- Giới hạn: 30 yêu cầu kết nối/phút/thiết bị, 4 phiên đồng thời/thiết bị, 500 phiên tổng, 50 GiB/phiên, relay rỗi 120 giây thì cắt.
