# Kiểm tra bản cập nhật bằng GitHub Releases API

App hỏi GitHub xem có bản phát hành mới hơn bản đang cài không. Có bản mới thì hiện **thông báo hệ thống** và một **thẻ nhắc**
ở tab Thiết bị; bấm vào sẽ mở thẳng trang **Release** trên github.com (app không tự tải/cài APK).

## 1. API
Không cần token với kho công khai:

```
GET https://api.github.com/repos/{owner}/{repo}/releases/latest
Accept: application/vnd.github+json
User-Agent: bất-kỳ        (bắt buộc, thiếu là GitHub từ chối)
```

Thử nhanh: `curl -H "User-Agent: test" https://api.github.com/repos/OWNER/REPO/releases/latest`

Các trường app dùng: `tag_name` (để so phiên bản), `name` (tiêu đề), `html_url` (trang Release để mở), `body` (ghi chú).
`/latest` chỉ trả release mới nhất không phải nháp/pre-release. Mã lỗi: `404` = kho chưa có release (hoặc kho riêng tư),
`403/429` = vượt giới hạn **60 yêu cầu/giờ/IP** khi không đăng nhập (app chỉ hỏi mỗi 6 giờ nên rất xa mức này).
Kho **riêng tư** cần token (header `Authorization: Bearer ...`) — không nên nhúng token vào APK, hãy để kho công khai.

## 2. Cách app biết "mới hơn"
Workflow `build-apk.yml` tạo mỗi lần build một release với tag `build-<số lần chạy>`; số này cũng là `versionCode` của APK.
App so số trong tag với `versionCode` đang cài (`build-58` > 57 → có bản mới). Tag dạng `v1.4` cũng được hiểu (so với `versionName`).
Tag không nhận ra (vd. `latest`) thì không bao giờ báo bản mới — vì vậy đã bỏ tag cố định `latest` trong workflow.

## 3. Cấu hình kho
- Build trên GitHub Actions: tự lấy từ `GITHUB_REPOSITORY`, không cần làm gì.
- Build cục bộ: thêm vào `gradle.properties` dòng `wds.updateRepo=OWNER/REPO`. Để trống thì tính năng tắt.

## 4. Bấm thông báo
Thông báo mở `html_url` bằng `Intent.ACTION_VIEW` (chỉ nhận địa chỉ bắt đầu bằng `https://github.com/`). Android 13+ cần cấp quyền
Thông báo (thẻ "không hạn chế" ở tab Thiết bị đã có nút xin quyền); không có quyền thì thẻ nhắc trong app vẫn hiện.
Cài đặt → Cập nhật có nút "Kiểm tra ngay".
