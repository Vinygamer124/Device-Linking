#!/usr/bin/env bash
# Theo dõi ổn định dài hạn của app trên điện thoại qua adb: RAM, số thread, số file descriptor, pin, mỗi phút một dòng CSV.
# Dùng: scripts/soak-monitor.sh [serial] [phút=120] > soak.csv
# Dấu hiệu rò rỉ: fd/thread/RAM chỉ tăng theo thời gian dù không có giao dịch (xem docs/TESTING.md).
set -u
SERIAL="${1:-}"; MINUTES="${2:-120}"
ADB=(adb); [ -n "$SERIAL" ] && ADB=(adb -s "$SERIAL")
PKG=com.wds.storage
echo "time,pid,pss_mb,java_heap_mb,native_heap_mb,threads,fds,battery_pct,temp_c"
for ((i=0; i<MINUTES; i++)); do
  PID=$("${ADB[@]}" shell pidof "$PKG" | tr -d '\r')
  TS=$(date +%H:%M:%S)
  if [ -z "$PID" ]; then echo "$TS,DEAD,,,,,,,"; sleep 60; continue; fi
  MEM=$("${ADB[@]}" shell dumpsys meminfo "$PID" 2>/dev/null)
  PSS=$(echo "$MEM" | awk '/TOTAL PSS:/ {print $3; exit} /^ *TOTAL / {print $2; exit}')
  JAVA=$(echo "$MEM" | awk '/Java Heap:/ {print $3; exit}')
  NAT=$(echo "$MEM" | awk '/Native Heap:/ {print $3; exit}')
  THR=$("${ADB[@]}" shell "ls /proc/$PID/task 2>/dev/null | wc -l" | tr -d '\r')
  FDS=$("${ADB[@]}" shell "ls /proc/$PID/fd 2>/dev/null | wc -l" | tr -d '\r')
  BAT=$("${ADB[@]}" shell dumpsys battery | awk '/level:/ {print $2}' | tr -d '\r')
  TMP=$("${ADB[@]}" shell dumpsys battery | awk '/temperature:/ {printf "%.1f", $2/10}' | tr -d '\r')
  echo "$TS,$PID,$(awk "BEGIN{printf \"%.1f\", ${PSS:-0}/1024}"),$(awk "BEGIN{printf \"%.1f\", ${JAVA:-0}/1024}"),$(awk "BEGIN{printf \"%.1f\", ${NAT:-0}/1024}"),$THR,$FDS,$BAT,$TMP"
  sleep 60
done
