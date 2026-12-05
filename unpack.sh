#!/usr/bin/env bash
# unpack.sh — đặt ở THƯ MỤC GỐC của repo.
# Xóa toàn bộ file trong repo (trừ .git, file zip, chính script này và workflow unpack.yml),
# giải nén file zip vào gốc repo rồi xóa file zip.
#
# Dùng:  bash unpack.sh [ten-file.zip]
#   - Không truyền tên: tự lấy file .zip duy nhất ở thư mục gốc.
#   - UPDATE_WORKFLOWS=1 : ghi đè cả .github/workflows bằng bản trong zip (cần PAT có quyền "workflow" khi push).
#     Mặc định 0: giữ nguyên .github/workflows hiện có; bản mới trong zip được lưu ở _workflows_from_zip/.
set -euo pipefail
shopt -s dotglob nullglob

cd "$(dirname "${BASH_SOURCE[0]}")"

SELF="unpack.sh"
KEEP_WF="unpack.yml"
TMP=".unpack_tmp"
UPDATE_WORKFLOWS="${UPDATE_WORKFLOWS:-0}"

# ---- 1. Chọn file zip
ZIP="${1:-}"
if [ -z "$ZIP" ]; then
  zips=(./*.zip)
  if [ "${#zips[@]}" -eq 0 ]; then echo "Không thấy file .zip ở thư mục gốc." >&2; exit 1; fi
  if [ "${#zips[@]}" -gt 1 ]; then
    echo "Có nhiều file .zip, hãy chỉ rõ tên: bash $SELF ten-file.zip" >&2
    printf '  %s\n' "${zips[@]#./}" >&2
    exit 1
  fi
  ZIP="${zips[0]#./}"
fi
[ -f "$ZIP" ] || { echo "Không có file: $ZIP" >&2; exit 1; }
case "$ZIP" in */*) echo "Tên zip phải nằm ở thư mục gốc, không có dấu /" >&2; exit 1;; esac

# ---- 2. Giải nén ra thư mục tạm TRƯỚC khi xóa gì (zip hỏng thì repo còn nguyên)
command -v unzip >/dev/null || { echo "Thiếu lệnh unzip (apt-get install -y unzip)." >&2; exit 1; }
unzip -tq "$ZIP" >/dev/null || { echo "File zip bị lỗi: $ZIP" >&2; exit 1; }
rm -rf "$TMP"
mkdir "$TMP"
unzip -q "$ZIP" -d "$TMP"
rm -rf "$TMP/__MACOSX"

# Nếu zip chỉ có đúng một thư mục gói ngoài (vd Portable-hard-drive-main/) thì lấy nội dung bên trong.
SRC="$TMP"
entries=("$TMP"/*)
if [ "${#entries[@]}" -eq 1 ] && [ -d "${entries[0]}" ]; then SRC="${entries[0]}"; fi
[ -n "$(ls -A "$SRC")" ] || { echo "Zip rỗng." >&2; rm -rf "$TMP"; exit 1; }
echo "Nguồn: $SRC"

# ---- 3. Xóa mọi thứ ở gốc, trừ phần giữ lại
for f in ./*; do
  name="${f#./}"
  case "$name" in
    .git|.github|"$ZIP"|"$SELF"|"$TMP") continue ;;
  esac
  rm -rf -- "$f"
done

if [ -d .github ]; then
  find .github -mindepth 1 -maxdepth 1 ! -name workflows -exec rm -rf {} +
  if [ "$UPDATE_WORKFLOWS" = "1" ] && [ -d .github/workflows ]; then
    find .github/workflows -mindepth 1 -maxdepth 1 ! -name "$KEEP_WF" -exec rm -rf {} +
  fi
fi

# ---- 4. Chép nội dung zip vào gốc (tar giữ cả file ẩn và quyền)
EXCLUDES=(--exclude=./.git --exclude="./$SELF" --exclude="./.github/workflows/$KEEP_WF")
if [ "$UPDATE_WORKFLOWS" != "1" ]; then
  EXCLUDES+=(--exclude=./.github/workflows)
  if [ -d "$SRC/.github/workflows" ]; then
    mkdir -p _workflows_from_zip
    cp -a "$SRC/.github/workflows/." _workflows_from_zip/
    rm -f "_workflows_from_zip/$KEEP_WF"
    echo "CẢNH BÁO: .github/workflows giữ nguyên. Bản mới trong zip lưu ở _workflows_from_zip/ — hãy chép thủ công nếu cần."
  fi
fi
( cd "$SRC" && tar cf - "${EXCLUDES[@]}" . ) | tar xf -

# ---- 5. Dọn
rm -rf "$TMP"
rm -f -- "$ZIP"
echo "Xong: đã giải nén $ZIP vào thư mục gốc và xóa file zip."
