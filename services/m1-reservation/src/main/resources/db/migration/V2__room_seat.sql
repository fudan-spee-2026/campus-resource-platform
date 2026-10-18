-- M1 迭代二：教室与座位主数据（RD-01 / RD-02）
-- 种子数据见 R__seed.sql（幂等，与结构分离）
CREATE TABLE room
(
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(64) NOT NULL COMMENT '教室名（唯一），如 HGX204',
    building    VARCHAR(64) NOT NULL COMMENT '楼栋/区域',
    department  VARCHAR(64) NOT NULL DEFAULT '' COMMENT '所属院系；空=全校开放',
    open_time   TIME        NOT NULL DEFAULT '08:00:00',
    close_time  TIME        NOT NULL DEFAULT '22:00:00',
    status      TINYINT     NOT NULL DEFAULT 1 COMMENT '0=停用 1=启用',
    created_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_room_name (name)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

CREATE TABLE seat
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_id    BIGINT      NOT NULL,
    seat_no    VARCHAR(16) NOT NULL COMMENT '座位编号，教室内唯一',
    has_power  TINYINT     NOT NULL DEFAULT 0 COMMENT '插座标记（R1-01 筛选条件）',
    status     TINYINT     NOT NULL DEFAULT 1 COMMENT '0=停用 1=启用',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_seat_room_no (room_id, seat_no),
    KEY idx_seat_room (room_id),
    CONSTRAINT fk_seat_room FOREIGN KEY (room_id) REFERENCES room (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;
