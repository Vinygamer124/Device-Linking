#!/bin/sh
# Tạo chứng chỉ tự ký (EC P-256, 10 năm) và in ra dấu vân tay để dán vào app.
set -e
DIR="${1:-./data}"
mkdir -p "$DIR"
if [ ! -f "$DIR/key.pem" ]; then
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
    -keyout "$DIR/key.pem" -out "$DIR/cert.pem" -days 3650 -subj "/CN=wds-rendezvous"
  chmod 600 "$DIR/key.pem"
fi
echo "SHA-256 chứng chỉ: $(openssl x509 -in "$DIR/cert.pem" -outform der | sha256sum | cut -d' ' -f1)"
