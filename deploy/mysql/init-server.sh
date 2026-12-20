#!/usr/bin/env bash
# 仅供 mysql:8.4 的空卷初始化。业务表交由各服务 Flyway 管理。
set -euo pipefail
for module in m1 m2 m3; do
    var="${module^^}_DB_PASSWORD"
    password=${!var}
    # 只接受随机十六进制，避免向 SQL 插入任意字符。
    [[ $password =~ ^[0-9a-fA-F]{64}$ ]] || { echo "Invalid $var" >&2; exit 1; }
    MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE DATABASE IF NOT EXISTS campus_$module CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'campus_$module'@'%' IDENTIFIED BY '$password';
GRANT ALL PRIVILEGES ON \`campus\_$module\`.* TO 'campus_$module'@'%';
SQL
done
