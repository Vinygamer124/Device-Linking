# Changelog

## Unreleased

## 1.4.0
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
