#!/usr/bin/env sh
# 启动 nginx 前检查 TLS 证书（仓库不提交私钥）
# 默认只检查不生成：App 固定信任随包证书，自动新生成一套会导致全站 HTTPS/WSS 校验失败
# 确需生成新证书: ./init-certs.sh --force [SAN]
set -eu
cd "$(dirname "$0")"
if [ -f certs/zchat.crt ] && [ -f certs/zchat.key ]; then
  echo "certs/zchat.crt 和 certs/zchat.key 已存在"
  exit 0
fi
if [ "${1:-}" != "--force" ]; then
  echo "缺少 certs/zchat.key 或 certs/zchat.crt：请从部署机拷贝 certs/zchat.key 与 certs/zchat.crt（私钥不要提交到仓库）" >&2
  echo "直接新生成一套自签证书会导致 App 内置 CA 不匹配、HTTPS/WSS 全部失败；确需新证书请加 --force 并同步内置 CA 重新打包客户端" >&2
  exit 1
fi
SAN="${2:-DNS:localhost,IP:127.0.0.1}"
mkdir -p certs
if ! command -v openssl >/dev/null 2>&1; then
  echo "缺少 openssl：请安装后重试" >&2
  exit 1
fi
openssl req -x509 -nodes -newkey rsa:2048 -days 3650 \
  -keyout certs/zchat.key -out certs/zchat.crt \
  -subj "/CN=zchat" -addext "subjectAltName=$SAN"
echo "已强制生成自签证书 certs/zchat.crt / certs/zchat.key"
echo "换 IP/域名需同步前端内置 CA（lib/assets/certs/zchat_ca.pem 与 android/app/src/main/res/raw/zchat_ca.crt）并重新打包客户端"
