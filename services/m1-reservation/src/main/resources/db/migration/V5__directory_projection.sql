ALTER TABLE room ADD COLUMN directory_version BIGINT NOT NULL DEFAULT 0 COMMENT '公共目录版本，0 表示旧库待导入';
CREATE TABLE demo_seat (room_name VARCHAR(64), seat_no VARCHAR(16), has_power BOOLEAN, PRIMARY KEY(room_name,seat_no));
CREATE TABLE projection_state(id INT PRIMARY KEY, initialized BOOLEAN NOT NULL);
INSERT INTO projection_state VALUES (1, false);
ALTER TABLE violation ADD UNIQUE KEY uk_violation_booking(booking_id);
ALTER TABLE booking ADD KEY idx_booking_scan(status,date,start_hour);
