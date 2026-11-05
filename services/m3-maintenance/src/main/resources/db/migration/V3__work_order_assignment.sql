-- R3-02: assignment timestamps, append-only business history and durable notification preparation.
-- Additive upgrade: do not infer assignment facts for historical rows that have no such evidence.
ALTER TABLE work_order
    ADD COLUMN first_assigned_at DATETIME(3) NULL COMMENT 'UTC; fixed on first assignment',
    ADD COLUMN deadline_at DATETIME(3) NULL COMMENT 'UTC; SLA snapshot, not reset on reassignment',
    ADD CONSTRAINT ck_work_order_assignment_times CHECK
        ((first_assigned_at IS NULL AND deadline_at IS NULL)
         OR (first_assigned_at IS NOT NULL AND deadline_at IS NOT NULL AND deadline_at > first_assigned_at));

ALTER TABLE work_order_history
    ADD COLUMN from_status VARCHAR(32) NULL,
    ADD COLUMN from_assignee_id VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN to_assignee_id VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN reason VARCHAR(500) NULL,
    ADD COLUMN resulting_version BIGINT NULL,
    ADD CONSTRAINT ck_history_version CHECK (resulting_version IS NULL OR resulting_version >= 0);

-- These are local preparation facts. No email address, SMTP delivery status or M2 API is implied.
CREATE TABLE notification_intent
(
    id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
    work_order_id        BIGINT NOT NULL,
    work_order_version   BIGINT NOT NULL,
    event_type           VARCHAR(32) NOT NULL,
    previous_assignee_id VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NULL,
    assignee_id          VARCHAR(19) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    occurred_at          DATETIME(3) NOT NULL COMMENT 'UTC',
    UNIQUE KEY uk_notification_intent_version (work_order_id, work_order_version),
    CONSTRAINT fk_intent_work_order FOREIGN KEY (work_order_id) REFERENCES work_order (id),
    CONSTRAINT ck_intent_version CHECK (work_order_version > 0),
    CONSTRAINT ck_intent_assignment_type CHECK (event_type IN ('ASSIGNED', 'REASSIGNED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
