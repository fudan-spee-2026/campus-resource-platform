-- MySQL 首次初始化（compose 挂载到 /docker-entrypoint-initdb.d 自动执行）：
-- 三服务独占数据库（campus_m1/m2/m3），跨模块禁止跨库直连，只走 HTTP API
CREATE DATABASE IF NOT EXISTS campus_m1 DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS campus_m2 DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS campus_m3 DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- 应用账号：application.yml 默认 MYSQL_USER/MYSQL_PASSWORD 与此一致
CREATE USER IF NOT EXISTS 'campus'@'%' IDENTIFIED BY 'campus123';
GRANT ALL PRIVILEGES ON campus_m1.* TO 'campus'@'%';
GRANT ALL PRIVILEGES ON campus_m2.* TO 'campus'@'%';
GRANT ALL PRIVILEGES ON campus_m3.* TO 'campus'@'%';
FLUSH PRIVILEGES;
