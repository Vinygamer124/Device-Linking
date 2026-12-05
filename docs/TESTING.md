# Kiểm thử hiệu năng, bảo mật và ổn định (Giai đoạn 8)

## 1. Bộ kiểm thử tự động
| Bộ | Chạy | Đã chạy thật? |
|---|---|---|
| Máy chủ rendezvous: chức năng đầu-cuối (9 nhóm) và bảo mật/tải (8 nhóm) | `cd rendezvous-server && npm test` | **Có**, trong môi trường soạn thảo, đều PASS |
| Container AES-GCM (round-trip, sửa/hoán đổi/thừa/sai khóa, resume), STUN parser, cấu hình rendezvous | `./gradlew testDebugUnitTest` | Chưa (chưa biên dịch Kotlin) |
| BlobStore trên thiết bị (Room thật): phân quyền, hash, path traversal, resume, thay thế bên ghi, ủy quyền, claim, verify sâu | `./gradlew connectedDebugAndroidTest` (cắm một điện thoại) | Chưa |
| Kẻ tấn công trong LAN | `scripts/rogue-peer.py <ip> <cổng>` | Chỉ tự kiểm tra cơ chế với máy chủ giả (`--selftest`); chưa chạy với điện thoại |

Chưa có test tự động cho: TransferEngine, PairingManager, đục NAT, UI, di trú Room 1→5 (schema chưa export). Hai thứ cuối kiểm bằng tay (bên dưới).
Di trú DB: cài bản Giai đoạn 4 → upload vài tệp → cài đè bản này → mọi tệp còn, mỗi tệp có đúng 1 bản sao ở màn "Vị trí".

### Số đo thật đã có (máy chủ, loopback, môi trường soạn thảo)
- Fuzz 120 gói rác trước xác thực + 13 thông điệp bất thường sau xác thực: không sập (sau khi sửa lỗi số 1 trong SECURITY.md; **trước khi sửa thì sập ngay**).
- 20 phiên relay đồng thời × 4 MiB: toàn bộ hash khớp; không rò rỉ phiên hay thiết bị online ma sau khi đóng; một bên thả giữa chừng thì phiên đóng cả hai.
- Tổng ~35–40 MiB/s trên loopback, nhưng con số này bị chi phối bởi phía máy kiểm thử (TLS hai lớp trong cùng tiến trình Node), nên là cận dưới của
  harness chứ **không phải** công suất máy chủ. Đo công suất thật bằng hai máy ngoài.

## 2. Hiệu năng (trên điện thoại thật)
Công cụ: Cài đặt → Chẩn đoán hiệu năng. (a) trần mã hóa/băm của máy; (b) thông lượng mạng tới một thiết bị đã ghép nối qua đúng đường đang dùng.
Tốc độ truyền tệp thực tế ≈ min(AES-GCM, SHA-256, mạng, ghi đĩa phía nhận).

Quy trình: hai máy cùng Wi-Fi 5 GHz, sạc đầy, tắt tiết kiệm pin, màn hình bật. Tệp thử 100 MB, 1 GB, 4 GB (ngẫu nhiên, không nén được).
Ghi lại cho mỗi cỡ: thời gian upload, tải xuống, tốc độ trung bình (tab Truyền), số đo Chẩn đoán trước đó, PSS cuối (`dumpsys meminfo`).
Làm thêm: LAN so với đục NAT so với relay (máy B chuyển sang dữ liệu di động).

Mục tiêu đề ra (chưa đo, đây là tiêu chí đạt/không đạt chứ không phải kết quả):
- Upload ≥ 60% giá trị mạng của Chẩn đoán (nếu thấp hơn nhiều: nút thắt ở đĩa nhận hoặc mã hóa).
- RAM (PSS) khi truyền 4 GB không tăng theo kích thước tệp (stream, không giữ cả tệp): dưới ~150 MB và phẳng.
- Không OOM, không ANR (UI vẫn cuộn mượt khi đang truyền 2 tệp song song).
- Hai giao dịch song song không chậm hơn một nửa so với một.

Đặc tính cần biết, không phải lỗi: **resume tốn CPU tỉ lệ với phần đã gửi.** Để băm liền mạch, upload nạp lại phần đã gửi (mã hóa lại phần đầu để lấy SHA-256
container, đọc lại plaintext để lấy SHA-256 plaintext). Resume ở 4 GB có thể mất vài chục giây tới vài phút trên máy yếu trước khi byte mới được gửi.
Đo bằng: tạm dừng giao dịch ở ~90% rồi bấm tiếp tục, ghi thời gian tới khi tốc độ khác 0.

## 3. Ổn định
Theo dõi dài hạn: `scripts/soak-monitor.sh <serial> 240 > soak.csv` (RAM, thread, file descriptor, pin mỗi phút).
Phá mạng: `scripts/chaos-network.sh <serial> 15` trong lúc đang truyền tệp 1–4 GB.

| # | Kịch bản | Đạt khi |
|---|---|---|
| S1 | Soak 4 giờ, Chạy nền bật, 2 máy ghép nối, mỗi 10 phút một tệp 100 MB | fd và thread phẳng (±10%); PSS không tăng đều; không crash; pin hao hợp lý |
| S2 | Chaos mạng 15 vòng khi truyền 2 GB | mọi giao dịch về Hoàn tất; SHA-256 tệp tải về khớp gốc |
| S3 | Kill app (`am kill`) giữa chừng, mở lại | giao dịch tự tiếp tục từ chỗ dừng; hash đúng |
| S4 | Rút pin/khởi động lại máy lưu trữ giữa chừng (blob dở) | sau khi lên lại: giao dịch tiếp tục hoặc chờ; blob dở tự dọn sau 24 giờ nếu bỏ |
| S5 | Đầy bộ nhớ máy lưu trữ | báo "Thiết bị đích không đủ dung lượng", không làm hỏng blob khác |
| S6 | Hai giao dịch cùng một tệp (thử lại nhanh) | không hỏng dữ liệu (bên ghi mới thay bên cũ), hash cuối đúng |
| S7 | Tắt/bật Wi-Fi 20 lần liên tiếp | không crash, không rò rỉ kết nối (fd ổn định), thiết bị về online |
| S8 | Xoay màn hình, thu nhỏ app, đổi ngôn ngữ trong lúc truyền | giao dịch không ngắt |
| S9 | Android 8, 10, 13, 14, 15 mỗi bản một máy | chạy nền, thông báo, quyền, truyền đều chạy |
| S10 | Doze: tắt màn hình 30 phút, không sạc, Chạy nền bật | A vẫn thấy B online và truyền tiếp được. Nếu không: ghi lại hãng/phiên bản và dùng danh sách miễn tối ưu pin |
| S11 | Rendezvous sập 5 phút giữa lúc truyền relay | "Chờ kết nối lại", tự chạy tiếp khi máy chủ lên |

Công cụ chẩn đoán hữu ích: `adb logcat -s TransferEngine PeerServer ConnectionSupervisor RendezvousClient`,
`adb shell dumpsys batterystats --charged com.wds.storage`, `adb shell dumpsys meminfo com.wds.storage`.

## 4. Quy tắc báo cáo
Mỗi lần chạy ghi: model máy, phiên bản Android, mạng, kích thước tệp, thời gian, tốc độ, PSS, kết quả hash. Không công bố con số tốc độ nào chưa đo trên máy thật.
