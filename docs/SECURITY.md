# Mô hình đe dọa và rà soát bảo mật (Giai đoạn 8)

## Tài sản cần bảo vệ
1. Nội dung tệp (bí mật). 2. Toàn vẹn tệp (không bị sửa ngầm). 3. Khóa: DEK từng tệp, khóa chủ Keystore, khóa danh tính TLS.
4. Quyền truy cập blob trên máy lưu trữ. 5. Dung lượng và pin của máy lưu trữ (chống lạm dụng). 6. Siêu dữ liệu (tên tệp, ai nối với ai).

## Kẻ tấn công và biện pháp
| Kẻ tấn công | Biện pháp đã có | Rủi ro còn lại |
|---|---|---|
| Người lạ trong LAN/Wi-Fi công cộng | TLS 1.3/1.2 tương hỗ; server chỉ phục vụ chứng chỉ có dấu vân tay đã ghép nối, kiểm tra lại ở **mỗi** yêu cầu; kết nối chưa ghép nối chỉ được phép làm ghép nối; giới hạn 16 bắt tay và 48 kết nối đồng thời; timeout bắt tay 20 giây, rỗi 60 giây; khung tin ≤ 64 KiB | Một kẻ lạ vẫn mở được vài kết nối bắt tay (tốn CPU nhỏ); không có chống brute-force theo IP ở tầng TCP |
| Kẻ chen giữa (MITM) khi ghép nối | QR: mã mang dấu vân tay chứng chỉ + bí mật 128 bit dùng một lần, TTL 120 giây, HMAC. PIN: cam kết–tiết lộ + so khớp số, kẻ chen giữa không đoán trước được mã | Quét QR trước mặt người lạ lộ bí mật trong 120 giây; màn hình ghép nối đã chặn chụp/ghi màn hình (FLAG_SECURE) |
| Thiết bị đã ghép nối nhưng độc hại | Phân quyền theo blob (chỉ owner; ủy quyền chỉ stat+ghi một blob và tự hết); blob chỉ nhận UUID (chống path traversal); dung lượng giữ chỗ bị chặn bởi hạn mức | Nó có thể chiếm hết hạn mức bạn cấp và làm đầy đĩa của máy lưu trữ; chưa có hạn mức riêng cho từng thiết bị đối tác |
| Máy lưu trữ độc hại / bị chiếm | Dữ liệu mã hóa AES-256-GCM trước khi gửi; khóa không rời máy owner; sửa/hoán đổi/thừa đoạn đều bị GCM phát hiện; SHA-256 hai tầng | Máy đó thấy kích thước blob và thời điểm; có thể xóa hoặc từ chối trả dữ liệu (không có dự phòng nếu chỉ một bản sao) |
| Vận hành máy chủ rendezvous / kẻ nghe trên đường | TLS ghim chứng chỉ tới máy chủ; TLS tương hỗ ghim giữa hai điện thoại chạy bên trong relay/đục NAT; AES-GCM bên trong nữa | Thấy siêu dữ liệu: ID, IP, ai nối ai, lượng byte. Có thể từ chối dịch vụ. Lần đầu thấy một ID là TOFU |
| Mất/bị đánh cắp điện thoại owner | Khóa nằm trong Android Keystore (không xuất được); DEK được bọc; có thể bỏ ghép nối thiết bị ở máy khác; nhận lại quyền sở hữu blob bằng bản sao lưu khóa để loại danh tính cũ | Khóa Keystore **không** gắn với khóa màn hình/sinh trắc học: ai mở được máy và app thì tải được tệp. Chưa dùng StrongBox/`setUserAuthenticationRequired` |
| App khác trên cùng máy | `allowBackup=false`, dữ liệu trong vùng riêng của app, các thành phần không xuất (trừ BootReceiver chỉ nhận BOOT_COMPLETED) | Máy root hoặc có malware đặc quyền thì ngoài phạm vi |
| Bản sao lưu khóa `.wdskeys` bị lấy | PBKDF2-HMAC-SHA256 600.000 vòng, salt ngẫu nhiên, AES-GCM, passphrase ≥ 12 ký tự | Passphrase yếu bị dò offline; không có cách khôi phục passphrase |

## Lỗi tìm thấy và đã sửa trong Giai đoạn 8
1. **Máy chủ rendezvous sập bởi một gói tin chưa xác thực.** Khung JSON `null` (hoặc số, mảng) gây `TypeError` chưa bắt trong luồng đọc,
   hạ cả tiến trình. Tìm ra bằng `test/security-load.test.js`. Sửa: chỉ nhận đối tượng JSON thuần, bọc xử lý từng kết nối trong try/catch,
   thêm lưới an toàn `uncaughtException`.
2. **Hai bên ghi cùng một blob cùng lúc** (chủ thử lại khi kết nối cũ còn treo): có thể cắt và ghi chồng lên nhau. Hash bắt được nhưng làm hỏng
   cả lần truyền. Sửa: mỗi blob chỉ một bên ghi, bên mới thay thế bên cũ (`superseded`). Có test `newWriterSupersedesOldWriter`.
3. Không giới hạn kết nối: thêm giới hạn bắt tay/đồng thời ở app; giới hạn kết nối chưa xác thực theo IP, tổng kết nối, timeout ở máy chủ.
4. Màn hình QR/PIN chụp được màn hình: thêm `FLAG_SECURE`.

## Hành vi cần biết (không phải lỗi, đã khóa bằng test)
- Cắt cụt container đúng ở ranh giới đoạn **không** làm decoder ném lỗi. Bị chặn bởi kiểm tra số byte nhận == `blobSize` và SHA-256 plaintext
  ở `TransferEngine` (cả hai phải có). `AesGcmCodecTest.truncationYieldsShortOutput…` ghi lại điều này.
- Máy lưu trữ không xác minh được plaintext: nó chỉ xác minh SHA-256 container. Chỉ owner phát hiện được nội dung sai (GCM + SHA-256 plaintext).

## Khuyến nghị chưa làm
- Bật StrongBox khi có, và tùy chọn gắn khóa chủ với xác thực người dùng (đánh đổi: không giải mã được khi chạy nền mà chưa mở khóa).
- Hạn mức dung lượng riêng cho từng thiết bị đối tác; giới hạn tốc độ ghép nối theo IP.
- Xoay vòng/thu hồi chứng chỉ danh tính (hiện chỉ có bỏ ghép nối rồi ghép lại).
- Kiểm thử xâm nhập độc lập và đánh giá mật mã bởi bên thứ ba trước khi dùng cho dữ liệu nhạy cảm thật.

## Danh sách kiểm tra rà soát (tick khi test trên máy thật)
- [ ] `scripts/rogue-peer.py <ip> <cổng>`: ĐẠT, app không crash, không blob/dung lượng bị giữ chỗ.
- [ ] Dựng một máy chủ TLS giả với chứng chỉ khác, chặn đường tới thiết bị đã ghép nối (DNS/ARP hoặc hotspot riêng): app **từ chối** (lỗi chứng chỉ không khớp), không gửi byte dữ liệu nào.
- [ ] `adb shell run-as com.wds.storage ls -R files/` không có tên tệp gốc nào; blob là UUID.
- [ ] Mở `.blob` bằng `xxd`: 32 byte header rồi dữ liệu ngẫu nhiên.
- [ ] Sửa 1 byte trong blob: tải xuống báo lỗi giải mã, không trả dữ liệu sai.
- [ ] `adb logcat -d | grep -iE "dek|secret|passphrase|sha256:"` không lộ khóa/bí mật.
- [ ] Màn hình ghép nối: chụp màn hình trả ảnh đen/bị chặn; Recents hiện trống.
- [ ] Bỏ ghép nối trên A: B không còn phục vụ A (not_paired) ngay ở yêu cầu kế tiếp.


## Điều khiển từ xa (Giai đoạn 9)
- Rủi ro mới: một thiết bị đã ghép nối vốn chỉ được lưu blob mờ, nay có thể xem và chạm vào toàn bộ màn hình. Vì vậy ghép nối
  KHÔNG tự cấp quyền này: cần chủ máy bật công tắc từng thiết bị (danh sách theo dấu vân tay chứng chỉ, mặc định rỗng).
- Điều kiện cứng: chủ máy tự bật trợ năng và tự đồng ý hộp thoại ghi màn hình của hệ thống; không có đường nào bật từ xa.
- Thông báo thường trực hiện tên thiết bị đang điều khiển, có nút Dừng; một người điều khiển mỗi lần; thu quyền/tắt chia sẻ ngắt ngay.
- Chưa có xác nhận từng phiên trên máy B (vì B có thể không ai cầm). Nếu cần, thêm hộp thoại "Cho phép A điều khiển?" ở `RemoteControlHost.serve`.
- Khung gửi đi nằm trong TLS hai chiều ghim chứng chỉ như mọi yêu cầu khác; relay chỉ thấy bản mã.
