#!/usr/bin/env sh
# 启动 nginx 前检查/生成 TLS 证书（仓库不提交私钥）
# 用法: ./init-certs.sh [SAN]，例如 ./init-certs.sh "IP:192.168.1.10,DNS:zchat.local"
set -eu
cd "$(dirname "$0")"
SAN="${1:-DNS:localhost,IP:127.0.0.1}"
if [ -f certs/zchat.crt ] && [ -f certs/zchat.key ]; then
  echo "certs/zchat.crt 和 certs/zchat.key 已存在"
  exit 0
fi
mkdir -p certs
if ! command -v openssl >/dev/null 2>&1; then
  echo "缺少 openssl：请安装后重试，或从部署机复制 certs/zchat.key 与 certs/zchat.crt（私钥不要提交到仓库）" >&2
  exit 1
fi
openssl req -x509 -nodes -newkey rsa:2048 -days 3650 \
  -keyout certs/zchat.key -out certs/zchat.crt \
  -subj "/CN=zchat" -addext "subjectAltName=$SAN"
echo "已生成自签证书 certs/zchat.crt / certs/zchat.key"
echo "换 IP/域名需重新签发，并同步前端内置 CA（lib/assets/certs/zchat_ca.pem 与 android/app/src/main/res/raw/zchat_ca.crt）"
