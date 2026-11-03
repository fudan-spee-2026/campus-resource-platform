-- M1 迭代三：预约核心 + 签到 + 违约 + 提醒发件箱 + 系统参数
-- 设计正本：local/m1-architecture.md（个人稿）+《M1 对 M2 协作确认清单的回复》
-- 未定项以 TODO 注释标注，落定后出迁移补齐

-- TODO(C08，待 M2 权威院系代码清单)：room.department 文本 → departmentCode 迁移；
--   空串→NULL=全校，非空文本按代码表改写，种子同步更新。当前仍用文本字段。

-- 预约单（R1-02/R1-05/R1-06）
CREATE TABLE booking
(
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id       VARCHAR(64) NOT NULL COMMENT 'M2 用户 ID（透传存储）',
    seat_id       BIGINT      NOT NULL,
    room_id       BIGINT      NOT NULL COMMENT '冗余，供统计/整室清退',
    date          DATE        NOT NULL,
    start_hour    TINYINT     NOT NULL COMMENT '整点，0-23，左闭',
    end_hour      TINYINT     NOT NULL COMMENT '0-24，右开；24=次日 00:00（A02）',
    status        TINYINT     NOT NULL COMMENT '0待签到 1已签到 2已完成 3已取消',
    checkin_time  DATETIME    NULL,
    cancel_reason VARCHAR(32) NULL COMMENT 'USER/NOSHOW/REPAIR/ROOM_DISABLED/SEAT_DISABLED',
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_booking_user (user_id, date),
    KEY idx_booking_room (room_id, date),
    KEY idx_booking_status (status)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- 座位小时格占用（个人预约防超卖兜底；UNIQUE 为最终裁决层）
-- TODO(A03 已定)：整教室占用权威在 room_allocation_fact（V4，教室级），本表只记 SELF；
--   M3 维修为房间级状态（repair_off_shelf），不写本表；source 保留 M2_APPROVAL/M3_REPAIR 备扩展
CREATE TABLE seat_occupation
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    seat_id    BIGINT      NOT NULL,
    room_id    BIGINT      NOT NULL,
    date       DATE        NOT NULL,
    hour_slot  TINYINT     NOT NULL,
    source     VARCHAR(16) NOT NULL DEFAULT 'SELF' COMMENT 'SELF/M2_APPROVAL/M3_REPAIR（RX-03 溯源）',
    booking_id BIGINT      NULL COMMENT 'source=SELF 时非空',
    ref_id     VARCHAR(64) NULL COMMENT 'source=M2/M3 时 = 幂等键（预留）',
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_occupation_slot (seat_id, date, hour_slot),
    KEY idx_occupation_room (room_id, date)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- 违约记录（R1-05）
CREATE TABLE violation
(
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id       VARCHAR(64) NOT NULL,
    booking_id    BIGINT      NOT NULL,
    reason        VARCHAR(32) NOT NULL DEFAULT 'NO_SHOW',
    occurred_date DATE        NOT NULL,
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_violation_user (user_id, occurred_date)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- 动态签到码（R1-03：与教室关联、轮换；Web 端录码）
CREATE TABLE checkin_code
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_id    BIGINT      NOT NULL,
    code       VARCHAR(8)  NOT NULL,
    valid_from DATETIME    NOT NULL,
    valid_to   DATETIME    NOT NULL,
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_checkin_code_room (room_id, valid_to)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- 通知发件箱（R1-04；M1→M3 出站，重试安全）
-- TODO(B01，待 M3 通知契约)：payload 字段结构按 M3 契约冻结后调整；
--   投递调度（fixedDelay 30s + 指数退避）随 V5 实现
CREATE TABLE notification_outbox
(
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    notify_type       VARCHAR(32)  NOT NULL COMMENT 'REMIND_BEFORE_START/REMIND_AFTER_START/NOSHOW_CANCELLED/ROOM_REPAIR_CANCELLED/ROOM_DISABLED_CANCELLED',
    booking_id        BIGINT       NOT NULL,
    recipient_user_id VARCHAR(64)  NOT NULL,
    payload           JSON         NOT NULL COMMENT 'M3 通知入参快照',
    status            TINYINT      NOT NULL DEFAULT 0 COMMENT '0待发 1已发 2失败',
    retry_count       INT          NOT NULL DEFAULT 0,
    next_retry_at     DATETIME     NULL,
    created_at        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at           DATETIME     NULL,
    UNIQUE KEY uk_outbox_dedup (notify_type, booking_id),
    KEY idx_outbox_status (status, next_retry_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- 系统参数（任务书：单次≤4h 等"参数可调"）
CREATE TABLE system_config
(
    config_key   VARCHAR(64)  NOT NULL,
    config_value VARCHAR(255) NOT NULL,
    description  VARCHAR(255) NOT NULL DEFAULT '',
    updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (config_key)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;
