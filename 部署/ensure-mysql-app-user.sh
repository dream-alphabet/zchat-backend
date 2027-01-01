#!/bin/sh
# 为已有 MySQL 数据卷幂等创建/更新应用账号（Compose 的 MYSQL_USER 只在空数据目录初始化时生效）
set -eu
cd "$(dirname "$0")"
if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi
: "${MYSQL_ROOT_PASSWORD:?set MYSQL_ROOT_PASSWORD in .env}"
: "${MYSQL_APP_PASSWORD:?set MYSQL_APP_PASSWORD in .env}"
APP_USER="${MYSQL_APP_USER:-zchat}"

escape_sql() {
  printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e "s/'/''/g"
}
USER_SQL=$(escape_sql "$APP_USER")
PASS_SQL=$(escape_sql "$MYSQL_APP_PASSWORD")

docker compose exec -T -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql mysql -uroot <<SQL
CREATE USER IF NOT EXISTS '${USER_SQL}'@'%' IDENTIFIED BY '${PASS_SQL}';
ALTER USER '${USER_SQL}'@'%' IDENTIFIED BY '${PASS_SQL}';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM '${USER_SQL}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON zchat.* TO '${USER_SQL}'@'%';
FLUSH PRIVILEGES;
SQL
