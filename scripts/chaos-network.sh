#!/usr/bin/env bash
# Phá mạng có kiểm soát trên một điện thoại qua adb để thử khả năng tự phục hồi (cần máy cho phép svc wifi/data; không cần root).
# Dùng: scripts/chaos-network.sh [serial] [vòng=10]   (chạy trong lúc đang truyền tệp lớn; mỗi vòng cắt 5–25 giây)
set -u
SERIAL="${1:-}"; ROUNDS="${2:-10}"
ADB=(adb); [ -n "$SERIAL" ] && ADB=(adb -s "$SERIAL")
for ((i=1; i<=ROUNDS; i++)); do
  GAP=$((5 + RANDOM % 21))
  case $((RANDOM % 3)) in
    0) echo "[$i] tắt Wi-Fi ${GAP}s";          "${ADB[@]}" shell svc wifi disable; sleep "$GAP"; "${ADB[@]}" shell svc wifi enable ;;
    1) echo "[$i] bật chế độ máy bay ${GAP}s";  "${ADB[@]}" shell cmd connectivity airplane-mode enable; sleep "$GAP"; "${ADB[@]}" shell cmd connectivity airplane-mode disable ;;
    2) echo "[$i] tắt dữ liệu di động ${GAP}s";  "${ADB[@]}" shell svc data disable; sleep "$GAP"; "${ADB[@]}" shell svc data enable ;;
  esac
  sleep $((20 + RANDOM % 40))
done
echo "xong. Kiểm tra: mọi giao dịch về Hoàn tất, SHA-256 tệp tải về khớp tệp gốc."
