# Shizuku: cảm ứng (bước 1) và tắt màn hình (bước 2)

Lớp đặc quyền **tuỳ chọn** trên máy BỊ điều khiển. Trợ năng và MediaProjection vẫn là đường mặc định.

## Cái gì thay đổi
- `priv/PrivService` chạy trong tiến trình uid shell do Shizuku dựng (UserService). Chèn `MotionEvent` đa ngón thật
  và phím BACK/HOME/APP_SWITCH qua InputManager ẩn (cùng cách scrcpy / `adb shell input`).
- `priv/ShizukuGate` quản lý trạng thái (chưa cài / chưa chạy / chưa cấp quyền / sẵn sàng) và bind dịch vụ.
- `RemoteControlHost` ưu tiên đường Shizuku cho `touch` và `key`; lỗi hoặc không có thì rơi về `RemoteAccessibilityService`.
  Văn bản (`text`) và cây khung dây vẫn dùng trợ năng.
- Màn hình “Cho phép điều khiển từ xa” có thêm thẻ “Nâng cao: cảm ứng bằng Shizuku”.

## Đồng thuận
- Công tắc `SettingsStore.privTouch` mặc định TẮT, chỉ đổi được từ UI trên chính máy này. Không có tin nhắn giao thức nào bật nó.
- `ShizukuGate.input()` kiểm tra công tắc ở MỖI sự kiện: tắt công tắc là ngắt ngay; `unbind()` luôn gửi `cancelAll()` trước.
- Vẫn cần thiết bị trong `remoteAllowed` và đang ghi màn hình; thông báo + rung khi có thiết bị kết nối không đổi.
- Chưa có trợ năng thì nhãn đỏ nổi (vẽ bởi dịch vụ trợ năng) không hiện; thông báo vẫn có.

## Cần kiểm tra trên máy thật
- `PrivService.probe()` trả 0 trên Android 8 → 16 (InputManagerGlobal từ Android 14).
- Tiến trình app_process không bị chặn hidden API (như scrcpy). Nếu máy nào chặn, `probe()` trả 1–3 và UI hiện lỗi.
- Xoay màn hình giữa phiên: kích thước được đọc lại ở mỗi lần đặt ngón đầu tiên.
- Dừng Shizuku giữa phiên: Host tự rơi về trợ năng ở sự kiện kế tiếp.

## Tắt màn hình (bước 2)
- Bên điều khiển bấm ô "Màn hình máy kia" (nhóm Hình & âm thanh) → gửi `{"t":"screen","off":true|false}`.
- Máy bị điều khiển chỉ tắt khi công tắc riêng `privScreenOff` đang bật và Shizuku sẵn sàng; không thì trả `screen:denied`.
  Kết quả báo về qua gói mới `PKT_NOTE` (`screen:off|on|denied|error`), xếp hàng trong `RemoteControlHost.notes` vì chỉ luồng ghi được ghi socket.
- `PrivService.setScreenOff` gọi `SurfaceControl.setDisplayPowerMode` (Android 10-13) hoặc `DisplayControl` nạp từ
  `/system/framework/services.jar` (Android 14+), đúng cách scrcpy `--turn-screen-off`. Máy vẫn thức nên không khoá.
- An toàn: giữ `SCREEN_DIM_WAKE_LOCK` khi tắt; rung 1 lần; **lease 15 giây** (app gia hạn mỗi 5 giây, hết hạn thì dịch vụ tự bật lại);
  tự bật lại khi hết phiên (`finally` trong `serve()`), khi gỡ dịch vụ (`destroy()`), khi tắt công tắc, khi Shizuku chết.
  Lối thoát cuối cùng: bấm nút nguồn. Nếu tiến trình shell bị kill đột ngột thì không có gì tự bật lại được ngoài nút nguồn.
- Chỉ ở chế độ ghi màn hình (video); chế độ khung dây bỏ qua lệnh này.

## Cần kiểm tra thêm trên máy thật (bước 2)
- Hình ghi có đứng khi màn hình vật lý tắt không (MediaProjection khác với VirtualDisplay riêng của scrcpy).
- Android 14/15/16: nạp `DisplayControl` có thể khác theo hãng (scrcpy có ngoại lệ cho Honor Android 14).
- Hết thời gian chờ màn hình vẫn không làm máy ngủ nhờ wake lock.

## Chưa làm
Ghi hình không hộp thoại (VirtualDisplay qua Surface), khoá cảm ứng vật lý (EVIOCGRAB), âm thanh REMOTE_SUBMIX.

## Khoá cảm ứng vật lý (chống loạn cảm ứng)
Công tắc riêng "Cho thiết bị được phép khoá cảm ứng vật lý máy này" (Điều khiển từ xa → Nâng cao: Shizuku), mặc định tắt.
Khi bên điều khiển bấm "Khoá cảm ứng", `PrivService` mở các thiết bị cảm ứng trong `/dev/input` (tìm trong `/proc/bus/input/devices`,
thiết bị có INPUT_PROP_DIRECT) và `ioctl(EVIOCGRAB)` để giữ độc quyền: hệ thống không nhận chạm thật nữa, còn chạm do app chèn
(`InputManager.injectInputEvent`, không đi qua `/dev/input`) vẫn chạy. Mở khoá = đóng fd. An toàn: hết phiên tự mở; mất heartbeat 20 giây
tự mở; tiến trình dịch vụ chết thì kernel tự nhả. Mã lỗi: 7 không thấy màn hình cảm ứng, 8 ioctl/SELinux chặn, 9 không mở được `/dev/input`.
**Chưa thử trên máy thật** — nếu một ROM trả mã 8, gửi lại tên máy + bản Android.
