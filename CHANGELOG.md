# Changelog

## 1.7.1
**Tiếng Việt**

- Gửi tệp từ menu Chia sẻ của app khác vào thư mục Download máy kia (máy nhận cần bật cho phép xem bộ nhớ).
- Trang Mạng gom hotspot, phát lại Wi-Fi, Bluetooth, đường dự phòng, kết nối từ xa và chẩn đoán (trước ở Cài đặt nâng cao).
- Tìm điện thoại: làm máy kia đổ chuông to, kể cả khi im lặng.
- Chế độ khung dây cập nhật nhanh hơn: đọc lại ngay khi giao diện máy kia đổi.
- Gỡ toàn bộ tính năng USB (kết nối qua cáp, gửi tệp qua cáp, trang kiểm tra USB) vì hoạt động không ổn định.

**English**

- Send files from any app's Share menu to the other phone's Download folder (the receiver must allow storage access).
- The Network page now holds hotspot, Wi-Fi repeater, Bluetooth, backup links, remote connection and diagnostics (moved from Advanced).
- Find my phone: ring the other phone loudly, even when silenced.
- Wireframe mode updates faster: it re-reads as soon as the other screen changes.
- Removed all USB features (cable link, sending files over the cable, the USB check page) because they were unreliable.

## 1.7.0
**Tiếng Việt**

*USB*
- Trang Hướng dẫn và kiểm tra USB; dò máy kia qua cáp tốt hơn.
- Gửi tệp thẳng qua cáp, không cần mạng.
- Device Linking xuất hiện trong bảng chọn ứng dụng khi cắm thiết bị USB.

*Hotspot và phát lại Wi-Fi*
- Hotspot nội bộ, vào bằng mã QR; công tắc cho máy chưa cài app.
- Phát lại Wi-Fi qua proxy (máy kia đặt proxy thủ công): mã QR, tên và mật khẩu, băng tần, giới hạn số máy, tự tắt.
- Xem thiết bị và dung lượng đã dùng.

*Cập nhật*
- Mục Cập nhật hiện luôn nội dung thay đổi.

**English**

*USB*
- USB guide and check page; better discovery over cable.
- Send files directly over the cable, no network needed.
- Device Linking appears in the USB app chooser.

*Hotspot and Wi-Fi repeater*
- Local hotspot with QR joining; switch for phones without the app.
- Wi-Fi repeater through a proxy (set manually on the client): QR, name and password, band, device limit, auto off.
- Connected devices and data usage.

*Updates*
- The Update section now shows what changed.

## 1.6.2
**Tiếng Việt**

*Truyền tệp giữa hai máy (giao thức riêng của Device Linking)*
- Tab Tệp có mục Bộ nhớ trong: xem máy này và máy đã ghép. Mỗi máy phải tự bật quyền cho máy kia (mặc định tắt).
- Sao chép, di chuyển, dán giữa hai máy; đổi tên, xoá, tạo thư mục.
- Ảnh thu nhỏ, tìm kiếm, mở tệp trực tiếp, chọn nhiều mục.
- Chép chạy nền, có thông báo tiến độ; hàng đợi được lưu để chép tiếp khi app chạy lại.

*Quyền*
- Trang Cài đặt → Cấp quyền: xem quyền nào còn thiếu và cấp từng quyền.

*Giao diện*
- Thêm công tắc tắt hẳn Liquid Glass (làm mờ thường, giữ hiệu ứng đàn hồi) cho máy bị giật.

*Lưu ý*
- Cần cập nhật cả hai máy.

**English**

*File transfer between phones (Device Linking's own protocol)*
- Internal Storage in the Files tab: browse this phone and paired phones. Each phone must allow the other (off by default).
- Copy, move and paste across phones; rename, delete, new folder.
- Thumbnails, search, open files, multi-select.
- Background transfers with progress notification; the queue is saved and resumes when the app runs again.

*Permissions*
- New Settings → Permissions page showing what is missing, with one tap to grant each.

*Interface*
- New switch to turn Liquid Glass off completely (plain blur, same elastic motion) on laggy phones.

*Note*
- Update both phones.

## 1.6.0
**Tiếng Việt**

*Giao diện*
- Biểu tượng mới kiểu kính lỏng; đổi giữa Xanh (mặc định), Tối và Kính trong ở Cài đặt → Giao diện.
- Widget màn hình chính có nền kính lỏng trong mờ, viền sáng (sáng và tối).
- Trang Giao diện mới: Sáng/Tối/Tự động, Liquid Glass, cỡ chữ, chữ đậm, thu phóng màn hình, giảm chuyển động.
- Trình xem ảnh/video: vuốt trái phải để chuyển tệp, bỏ nút chuyển; ảnh dùng chung thanh trên kính lỏng với video.
- Tệp: hiệu ứng đóng nhóm thiết bị; nút tìm kiếm chảy dài thành ô nhập; nút tải lên đổi mượt thành X.
- Kính lỏng liên kết tối đa 3 mảnh lân cận; sửa giọt nước ở ô chọn và thanh tab trong giao diện sáng.

*Bảo mật và quyền riêng tư*
- Ghép nối bằng PIN yêu cầu chủ máy nhập mã hiện trên máy xin ghép, chặn app giả mạo trong cùng mạng tự ghép. Cần cập nhật cả hai máy.
- Cấp quyền phải qua khoá màn hình; tắt thông báo thì không ai xem được; nhắc hằng ngày máy nào đang có quyền; bấm nút nguồn để mở khoá cảm ứng.
- Quyền xem vị trí tách khỏi quyền điều khiển (cần cấp lại). Khởi động lại máy thì tắt chia sẻ vị trí. Huỷ ghép nối xoá tin nhắn.
- Thêm khoá ứng dụng bằng vân tay / khoá màn hình.
- Thêm giới hạn dung lượng cho mỗi máy đã ghép (mặc định không giới hạn).
- Không còn đồng bộ danh sách tệp giữa các máy; mục Dữ liệu chỉ xoá được dữ liệu của máy đã huỷ ghép nối.

*Sửa lỗi*
- Quay bằng Shizuku (Android 13+): tắt loa máy bị điều khiển không còn làm mất tiếng bên xem.
- Sửa app thoát khi chuyển tab trên Android 13 trở lên, và khi để trống PIN rồi bấm xoá.
- Bản release bật R8 và lược tài nguyên thừa.

**English**

*Interface*
- New liquid glass app icon; switch between Blue (default), Dark and Clear in Settings → Appearance.
- Home screen widgets now have a translucent glass background with a bright rim (light and dark).
- New Appearance page: Light/Dark/Automatic, Liquid Glass, text size, bold text, display zoom, reduce motion.
- Photo/video viewer: swipe left or right to change files; photos share the glass top bar with videos.
- Files: collapsing animation for device groups; the search button stretches into a field; the upload button morphs into an X.
- Liquid glass can link up to 3 nearby pieces; fixed the droplet in selectors and the tab bar in light mode.

*Security and privacy*
- PIN pairing now asks the owner to type the code shown on the requesting device, so a fake app on the same network cannot pair itself. Update both devices.
- Granting access requires the screen lock; nobody can view while notifications are off; a daily reminder lists devices with access; the power button releases the touch lock.
- Location access is separate from control access (grant it again). Location sharing turns off after a reboot. Unpairing deletes messages.
- New app lock with fingerprint / screen lock.
- New storage limit per paired device (unlimited by default).
- File lists are no longer synced between devices; the Data screen only deletes data of unpaired devices.

*Fixes*
- Shizuku screen sharing (Android 13+): muting the shared device no longer silences the viewer.
- Fixed crashes when switching tabs on Android 13+ and when deleting with an empty PIN.
- Release builds use R8 and resource shrinking.

## 1.5.1
- Bỏ cổ giọt nước giả và nút "Liên kết giọt nước"; thêm tuỳ chọn nâng cao.
- Video: thanh tua kính, xoay ngang, không tự ẩn khi đang chạm.
- Nút tải lên dùng Liquid Glass; sửa lớp trắng và phần xanh của thanh kéo.

## 1.5.0
**Bản phát hành chính thức**
- Liquid Glass là giao diện mặc định; bỏ "Làm mờ trực tiếp" và chế độ tắt kính.
- Trang Liquid Glass mới trong Cài đặt: xem trước, chỉnh độ đục, tiết kiệm hiệu năng, đổi màu chữ theo nền, liên kết giọt nước.
- Giọt nước thanh tab nằm trong thanh, phóng to và đổi màu icon bên trong.
- Sửa hình lỗi khi giữ/kéo giọt nước và khi mở menu.
- Kéo giọt nước tạo liên kết lỏng với nút bên cạnh.

## 1.5.0-beta
**Bản thử nghiệm**
- Thanh tab, thanh mini, ô tìm kiếm và nút tròn nổi dùng thư viện liquidglass (bộ dựng OpenGL).
- Tắt được trong Cài đặt > Giao diện > Liquid Glass (beta).
- Sửa: nền sáng làm thanh tab, nút tròn nổi bị đen (nguồn kính không có nền đục nên bị làm mờ thành màu đen); nay nguồn vẽ nền và vệt màu của màn hình.
- Menu 3 gạch / menu hàng tệp có kính ở cả bản beta (liquidglass) lẫn làm mờ trực tiếp, kể cả menu mở từ thân màn hình.
- Công tắc và thanh kéo (độ trong suốt) kiểu iOS 26: viên trượt hoá kính khúc xạ khi giữ, ở cả hai chế độ.
- Thanh tab: chữ dùng SF Pro Display, chữ nằm sau viên kính, chữ/icon chuyển xanh ngay khi viên kính chạm tới.
- Thanh tab bản beta dùng thẳng LiquidGlassNavigationBar của thư viện: giữ để viên kính phình, kéo thì giãn theo tốc độ, thả ra mới chuyển tab.
- Công tắc, thanh kéo, menu kính và viền nút nay gọi thẳng thư viện liquidglass (components/); chạy tools/sync-to-app.sh của thư viện để đồng bộ.
- Nút (chính, tinted, ô thao tác, nút tròn đặc, viên segmented) có chất liệu kính: vệt sáng và viền phản quang.

## 1.4.1
### Build 11

**Giao diện kiểu iOS**
- Bảng màu mới đồng bộ cho chế độ sáng và tối; ô icon, nút chính và tab đang chọn không còn bị làm tối.
- Kính lỏng gọn hơn với viền phản quang; bỏ vệt sáng chéo. Nền chuyển màu nhẹ, thẻ hơi trong.
- Thanh tab và nút cao hơn, icon tab to hơn.
- Cài đặt mới "Làm mờ trực tiếp" (Android 13+, mặc định tắt).

- Sửa: chữ phía sau lộ qua thanh tiêu đề và thanh tab trên Android 12; tiêu đề lớn và nhỏ hiện chồng nhau.

- Kính khúc xạ (Android 13+, khi bật làm mờ trực tiếp), dựa trên dự án MIT liquid-glass của Archis Vaze.

**Nhắn tin**
- Thiết kế lại: avatar và tên ở giữa, bong bóng có đuôi, mốc thời gian, ô nhập dạng viên thuốc.
- Tin nhắn thoại, tối đa 25 giây.
- Tạo avatar bằng emoji và màu; máy kia nhận cùng tin nhắn tiếp theo.
- Lưu ý: cả hai máy cần bản này để dùng tin thoại.

**English**
- iOS-style refresh: unified light/dark palette, cleaner glass, optional live blur (Android 13+).
- Redesigned chat with voice messages (up to 25 s) and emoji avatars. Both phones need this build for voice messages.

## 1.4.0
### Build 10

### Tính năng mới: nhiều đường truyền dự phòng song song
- Ngoài Wi-Fi/Iroh (đường chính) và Bluetooth, thêm các đường TCP mã hoá chạy song song: mỗi mạng hai máy cùng có (cùng Wi-Fi, cáp USB tethering, hotspot, Ethernet) là một đường riêng. Máy bị điều khiển chọn đường còn sống tốt nhất (cáp USB > LAN/hotspot > Bluetooth), nhảy lên đường tốt hơn khi có, và về đường chính khi nó ổn định 4 giây. Đường TCP giữ chất lượng đã chọn và vẫn có tiếng; đường rớt được nối lại tự động.
- Bảo mật: mỗi kết nối có khoá riêng dẫn xuất từ khoá phiên và hai nonce ngẫu nhiên (không phát lại được), phải chứng minh khoá trong 5 giây; cổng chỉ mở trong lúc có phiên điều khiển.
- Cài đặt mới "Đường dự phòng LAN / USB" (mặc định bật, bật ở cả hai máy).

### English
- Parallel backup links: besides the main Wi-Fi/Iroh stream and Bluetooth, one encrypted TCP link per shared network (LAN, USB tethering, hotspot, Ethernet). Failover/failback picks the best live link (USB > LAN > Bluetooth), TCP links keep the chosen quality and audio, dropped links are re-dialed. Per-connection keys (HMAC of session key + two nonces) prevent replay. New setting "LAN / USB backup links" (default on, enable on both phones).

### Sửa lỗi (độ mượt điều khiển từ xa)
- Hình lúc mượt lúc giật dù đứng cạnh modem, giải phóng RAM thì đỡ rồi lại lag: giảm mạnh việc cấp phát bộ nhớ trên đường nhận/gửi (cầu nối Rust không còn tạo vùng đệm 64–128 KiB mới cho mỗi lần đọc/ghi; máy xem ghép khung bằng bộ đệm dùng lại thay vì ByteArrayOutputStream), nên bộ dọn rác ít chen vào hơn.
- Bộ điều tiết bitrate bớt nhạy: ngưỡng nghẽn nới (320→450 ms, 180→260 ms), chỉ hạ bitrate khi nghẽn kéo dài, hạ nhẹ hơn (−15% thay vì −25%) và tăng lại chậm hơn, nên hình không còn đổi nét/mờ liên tục.
- Bộ giải mã máy xem chịu được cụm khung đến dồn (15→30 khung chờ) thay vì bỏ sạch rồi chờ khung chính.
- Runtime Rust dùng 3 luồng thay vì 2.

### English
- Smoothness: much less allocation on the send/receive path (Rust bridge reuses a per-thread scratch buffer; viewer assembles frames into a reusable buffer), gentler bitrate governor (wider congestion limits, needs sustained congestion, -15% steps, slower ramp-up), and a larger decoder backlog before dropping to the next key frame.

### Mới
- Bluetooth chạy song song với Wi-Fi khi điều khiển từ xa (tuỳ chọn, bật ở CẢ HAI máy trong Cài đặt; hai máy cần ghép đôi một lần trong cài đặt Bluetooth của Android). Khi Wi-Fi đứng hơn 1,5 giây, hình ảnh (chất lượng thấp, không tiếng) và thao tác chạm tiếp tục qua Bluetooth rồi tự quay lại Wi-Fi khi ổn định 4 giây. Đường Bluetooth được mã hoá AES-256-GCM bằng khoá một lần lấy từ phiên Wi-Fi đã xác thực.
- Quay màn hình tự động bằng Shizuku, KHÔNG hộp thoại hệ thống: chỉ quay trong lúc có thiết bị được phép đang điều khiển, hết phiên là tắt hẳn (công tắc riêng, mặc định tắt, trong mục Shizuku). Vẫn có thông báo + báo nổi + rung mỗi lần. Chưa có âm thanh ở chế độ này.
- Tự tạm dừng quay thông minh (cả quay thủ công lẫn tự động): không có thao tác chạm quá 30 giây–10 phút (chọn được; mặc định 1 phút; 15 giây nếu màn hình đang tắt) hoặc máy ngủ thì nhả bộ mã hoá cho máy nguội, kết nối vẫn giữ; chạm là quay tiếp. Hết phiên thì quay thủ công cũng tạm dừng thay vì mã hoá vô ích.

### English
- New: optional Bluetooth side link that runs in parallel with Wi-Fi during remote control (enable on BOTH phones; pair them once in Android Bluetooth settings). If Wi-Fi stalls for 1.5 s, the picture (low quality, no audio) and touches continue over Bluetooth, then return to Wi-Fi after 4 s of stable Wi-Fi. Bluetooth traffic is AES-256-GCM encrypted with a one-time key delivered inside the already-authenticated Wi-Fi session.
- New: Shizuku auto-recording with no system prompt, only while a permitted device is controlling (separate switch, off by default; video only). Smart auto-pause of recording when no touch arrives or the phone sleeps (applies to manual recording too); touching resumes it.

### Các thay đổi trước đó của 1.4.0
### Mới
- Tắt màn hình từ thẻ thiết bị không cần trợ năng hay Shizuku: chỉ cần bật quyền khoá màn hình một lần (mục Điều khiển từ xa).

### Sửa lỗi
- Máy xem xoay theo máy được xem, không còn tự xoay theo cảm biến.
- Thẻ "Đang được xem" tự thu thành chấm đỏ sau 4 giây, không che nội dung.
- Khoá cảm ứng (Shizuku): sửa lỗi báo không tìm thấy thiết bị trong /dev/input.
- Hình bị vỡ khối rồi không tự nét lại khi mạng trễ; sửa khả năng rơi khung hình hoặc thao tác chạm.
- Ghim màn hình tự ghim lại sau khi mở khoá, cho đến khi bấm Thoát.

### English
- New: turn a device's screen off without Accessibility or Shizuku (one-time screen lock permission).
- Fixed: viewer rotation, the "being viewed" badge covering content, touch lock not finding the touchscreen, blocky video on slow links, screen pinning lost after unlock.

### Also since 1.3.1
- The app is now available in English (default) and Vietnamese; choose it in Settings → Language.
- Update check: runs about hourly (was every 6 hours) and when the app is opened; "Check now" shows the installed version and
  the latest release tag; the request bypasses HTTP caches.
- README and documentation rewritten in English.
- Release signing key moved out of the repository into GitHub Actions secrets (see docs/signing.md).

## 1.3.1
- Device card: a normal screen-off switch (locks the device) through accessibility, no Shizuku needed; Shizuku is only the fallback.
- Map: dropped the CARTO basemap (requires an API key); now Esri Street (light), inverted OSM (dark), Esri satellite.
- Chat: fixed the input box being pushed to the middle of the screen when the keyboard opens on some devices (adjustResize).
- Since 1.3: new device cards, touch lock, host speaker mute, lower video/audio latency, GitHub update check.

- Beta: thanh tab — giọt nước giờ khúc xạ chính thanh tab (nền + icon + chữ) thay vì nhìn xuyên xuống trang; menu 3 gạch giữ kính trong khung nên không còn bị cắt góc; nút tải lên luôn đặc.
- Beta: gỡ nguồn kính riêng của thanh tab (làm mất nội dung trang); giọt nước làm mờ + phủ trắng để không còn nhìn xuyên rõ chữ phía sau.
- Tự xuất log giao diện (UiLog): sau mỗi lần đổi tab/chế độ kính ghi cấu hình, trạng thái từng LiquidGlassState, cây View và cây semantics vào files/ui.log và Download/wds-ui-latest.txt (Android 10+).
- Beta: nền riêng của giọt nước thanh tab không còn vẽ lên màn hình (trước đây thành hình chữ nhật trắng); nguồn kính cấp ứng dụng có nền đặc.
