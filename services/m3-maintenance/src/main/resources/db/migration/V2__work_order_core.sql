-- R3-01: only the report/query slice. No cross-database foreign keys or shadow user accounts.
CREATE TABLE work_order
(
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    room_id           BIGINT       NOT NULL,
    room_name         VARCHAR(100) NOT NULL,
    reporter_id       VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reporter_name     VARCHAR(100) NULL,
    assignee_id       VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NULL,
    description       VARCHAR(2000) NOT NULL,
    client_request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash      CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status            VARCHAR(32)  NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 0,
    created_at        DATETIME(3)  NOT NULL COMMENT 'UTC; assigned explicitly by the application',
    UNIQUE KEY uk_work_order_request (reporter_id, client_request_id),
    KEY idx_work_order_reporter (reporter_id, created_at, id),
    KEY idx_work_order_assignee (assignee_id, created_at, id),
    KEY idx_work_order_room_status (room_id, status),
    CONSTRAINT ck_work_order_room CHECK (room_id > 0),
    CONSTRAINT ck_work_order_version CHECK (version >= 0),
    CONSTRAINT ck_work_order_status CHECK
        (status IN ('REPORTED', 'ASSIGNED', 'IN_PROGRESS', 'PENDING_ACCEPTANCE', 'ACCEPTED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE work_order_history
(
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    work_order_id BIGINT      NOT NULL,
    action        VARCHAR(64) NOT NULL,
    operator_id   VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    to_status     VARCHAR(32) NOT NULL,
    occurred_at   DATETIME(3) NOT NULL COMMENT 'UTC',
    KEY idx_work_order_history (work_order_id, occurred_at, id),
    CONSTRAINT fk_history_work_order FOREIGN KEY (work_order_id) REFERENCES work_order (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
