package com.wds.storage.priv;

import android.os.ParcelFileDescriptor;
import android.view.Surface;

/**
 * Giao diện giữa app và PrivService (chạy trong tiến trình uid shell do Shizuku khởi tạo).
 * Mọi method phải có mã giao dịch tường minh (AIDL không cho trộn). destroy() = 16777114 là mã bắt buộc của Shizuku.
 * Các lệnh chạm là oneway: Binder xếp hàng đúng thứ tự gọi, không chặn luồng đọc mạng của Host.
 */
interface IPrivService {
    void destroy() = 16777114;

    int getUid() = 1;
    int getSdk() = 2;

    /** 0 = sẵn sàng chèn cảm ứng. 1 = không có InputManager, 2 = không có injectInputEvent, 3 = không đọc được cỡ màn hình. */
    int probe() = 3;

    /**
     * Tắt (off = true) hoặc bật lại màn hình vật lý mà máy vẫn "thức" (như scrcpy --turn-screen-off), nên không khoá,
     * vẫn ghi hình và nhận cảm ứng. Trả 0 nếu được; 4 = không lấy được màn hình, 5 = thiếu setDisplayPowerMode, 6 = gọi lỗi.
     * Khi tắt, dịch vụ tự bật lại nếu quá 15 giây không có [screenLease] (rớt mạng, app chết).
     */
    int setScreenOff(boolean off) = 4;

    /**
     * Khoá (on = true) hoặc mở khoá cảm ứng VẬT LÝ của máy này: giữ độc quyền (EVIOCGRAB) các thiết bị màn hình cảm ứng
     * trong /dev/input nên hệ thống không nhận được chạm thật (hết loạn cảm ứng), còn cảm ứng chèn qua [touch] vẫn chạy.
     * Trả 0 nếu được; 7 = không thấy màn hình cảm ứng, 8 = không khoá được (SELinux/kernel/ioctl bị chặn), 9 = không mở được /dev/input.
     * Khi khoá, dịch vụ tự mở khoá nếu quá 20 giây không có [touchLockLease]; tiến trình chết thì kernel tự nhả khoá.
     */
    int setTouchLock(boolean on) = 5;

    /** action: 0 down, 1 move, 2 up, 3 cancel. slot 0..5. nx, ny: toạ độ chuẩn hoá 0..1 theo toàn màn hình. */
    oneway void touch(int action, int slot, float nx, float ny) = 10;

    /** Nhả mọi ngón đang chạm (gửi ACTION_CANCEL). */
    oneway void cancelAll() = 11;

    /** Chỉ nhận KEYCODE_BACK (4), KEYCODE_HOME (3), KEYCODE_APP_SWITCH (187); mã khác bị bỏ. */
    oneway void key(int keyCode) = 12;

    /** Gia hạn thêm 15 giây cho trạng thái tắt màn hình (app gọi mỗi 5 giây). Không làm gì nếu màn hình đang bật. */
    oneway void screenLease() = 14;

    /** Gia hạn thêm 20 giây cho trạng thái khoá cảm ứng (app gọi mỗi 5 giây). Không làm gì nếu đang không khoá. */
    oneway void touchLockLease() = 15;

    /**
     * Bắt đầu "gương" màn hình chính vào [surface] (đầu vào của bộ mã hoá bên app) mà KHÔNG cần hộp thoại MediaProjection,
     * giống scrcpy: tiến trình shell tự tạo màn hình ảo (DisplayManager.createVirtualDisplay, hoặc SurfaceControl trên Android <= 13).
     * outW/outH = cỡ hình ra, dpi = mật độ. Trả 0 nếu được; 10 = không tạo được bằng cách nào, 11 = tham số sai.
     * Dịch vụ tự dừng gương nếu quá 15 giây không có [mirrorLease].
     */
    int startMirror(in Surface surface, int outW, int outH, int dpi) = 6;

    /** Đổi Surface và/hoặc cỡ hình của gương đang chạy (outW <= 0: giữ cỡ cũ; surface null: ngắt đầu ra tạm thời). 12 = chưa có gương. */
    int updateMirror(in Surface surface, int outW, int outH, int dpi) = 7;

    /** Dừng gương và giải phóng màn hình ảo. */
    void stopMirror() = 8;

    /** Gia hạn thêm 15 giây cho gương (app gọi mỗi 5 giây). Không làm gì nếu gương đang tắt. */
    oneway void mirrorLease() = 16;

    /**
     * Thu tiếng hệ thống KHÔNG cần MediaProjection: tiến trình shell mở AudioRecord nguồn REMOTE_SUBMIX (như scrcpy) rồi ghi
     * PCM 16-bit stereo 48 kHz vào đầu ghi của đường ống [sink]; app đọc đầu kia. Trả 0 nếu được; 13 = không tạo được AudioRecord
     * (máy chặn REMOTE_SUBMIX hoặc Android quá cũ), 14 = AudioRecord không khởi tạo được, 15 = tham số sai.
     * Tự dừng nếu app đóng đường ống hoặc quá 15 giây không có [mirrorLease].
     */
    int startAudio(in ParcelFileDescriptor sink) = 17;

    /** Dừng thu tiếng và đóng đầu ghi. */
    void stopAudio() = 18;
}
