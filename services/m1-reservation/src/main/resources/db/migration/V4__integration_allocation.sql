-- M1 迭代四：跨模块占用（M2 整教室 BLOCK/RELEASE、M3 维修下架）
-- 权威粒度 = 教室×日期×小时段（A03 回复已定：座位明细仅审计快照，冲突裁决只看教室级事实）

-- 教室级占用事实表（当前权威状态，一教室一时段一行）
-- version：BLOCK=1 / RELEASE=2（首版固定）
-- TODO(A04/A06，待契约快照评审后扩展)：请求字段 allocationRef/desiredVersion/validBefore
--   落地后 version 改为请求驱动、支持 STALE 语义与 tombstone 生命周期（占用+30 天）
CREATE TABLE room_allocation_fact
(
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    allocation_ref VARCHAR(64) NOT NULL COMMENT 'M2 申请归属（现从 refId 解析，TODO(A04) 改显式字段）',
    room_id        BIGINT      NOT NULL,
    date           DATE        NOT NULL,
    hour_slot      TINYINT     NOT NULL,
    state          VARCHAR(16) NOT NULL COMMENT 'BLOCKED/RELEASED（RELEASED 即 tombstone，防迟到 BLOCK 复活）',
    version        TINYINT     NOT NULL DEFAULT 1,
    updated_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    created_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_alloc_slot (room_id, date, hour_slot),
    KEY idx_alloc_ref (allocation_ref)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- 占用命令流水（幂等去重 + 追溯；refId 唯一，重复请求返回首次结果）
CREATE TABLE room_allocation_command
(
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    ref_id         VARCHAR(64) NOT NULL COMMENT '幂等键',
    allocation_ref VARCHAR(64) NOT NULL,
    room_id        BIGINT      NOT NULL,
    date           DATE        NOT NULL,
    hour_slots     JSON        NOT NULL,
    action         VARCHAR(8)  NOT NULL COMMENT 'BLOCK/RELEASE',
    payload        JSON        NOT NULL COMMENT '原始请求快照',
    result         VARCHAR(32) NOT NULL COMMENT 'APPLIED/ALREADY_APPLIED/STALE/REJECTED',
    error_code     INT         NULL COMMENT 'result=REJECTED 时的业务码（A08）',
    created_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_alloc_cmd_ref (ref_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- BLOCK 时点座位明细快照（仅审计/对账，不参与冲突裁决——A03）
CREATE TABLE room_block_seat_snapshot
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    ref_id     VARCHAR(64) NOT NULL,
    room_id    BIGINT      NOT NULL,
    date       DATE        NOT NULL,
    hour_slot  TINYINT     NOT NULL,
    seat_id    BIGINT      NOT NULL,
    created_at DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_snapshot_ref (ref_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;

-- M3 维修下架（RX-02：房间级状态，work_order_id 幂等）
-- TODO(A05，待 M3 回复)：维修遇已确认占用的覆盖政策——M1 首版=返回冲突不自动取消；
--   若任务书要求"维修自动挤占"，三组重议补偿/通知方案
CREATE TABLE repair_off_shelf
(
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_id       BIGINT      NOT NULL,
    work_order_id VARCHAR(64) NOT NULL,
    state         TINYINT     NOT NULL DEFAULT 0 COMMENT '0=OFF_SHELF 生效中，1=RESTORED',
    created_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_repair_work_order (work_order_id),
    KEY idx_repair_room (room_id, state)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;
