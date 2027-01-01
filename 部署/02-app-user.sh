#!/bin/sh
# 空数据卷初始化后收紧应用账号权限（MySQL 镜像默认会给 MYSQL_USER 授予 ALL）
set -eu
APP_USER="${MYSQL_USER:-zchat}"
APP_PASSWORD="${MYSQL_PASSWORD:?MYSQL_PASSWORD is required}"

escape_sql() {
  printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e "s/'/''/g"
}
USER_SQL=$(escape_sql "$APP_USER")
PASS_SQL=$(escape_sql "$APP_PASSWORD")

MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot <<SQL
CREATE USER IF NOT EXISTS '${USER_SQL}'@'%' IDENTIFIED BY '${PASS_SQL}';
ALTER USER '${USER_SQL}'@'%' IDENTIFIED BY '${PASS_SQL}';
REVOKE ALL PRIVILEGES, GRANT OPTION FROM '${USER_SQL}'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON zchat.* TO '${USER_SQL}'@'%';
FLUSH PRIVILEGES;
SQL
