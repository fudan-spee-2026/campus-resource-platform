-- M2-private storage; V2/V3 integration order must be reviewed before deployment (ADR-007).
CREATE TABLE integration_outbox
(
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    application_id    BIGINT NOT NULL,
    event_type        VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    command_id        VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    aggregate_version BIGINT NOT NULL,
    payload           JSON NOT NULL,
    payload_hash      BINARY(32) NOT NULL,
    status            VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    attempts          INT NOT NULL DEFAULT 0,
    next_retry_at     DATETIME(6) NULL,
    lease_until       DATETIME(6) NULL,
    lease_token       CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    attention_required BOOLEAN NOT NULL DEFAULT FALSE,
    last_error        VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at        DATETIME(6) NOT NULL,
    updated_at        DATETIME(6) NOT NULL,
    UNIQUE KEY uk_outbox_command (command_id),
    KEY idx_outbox_due (next_retry_at, id),
    KEY idx_outbox_application (application_id, aggregate_version),
    CONSTRAINT chk_outbox_reference CHECK (application_id > 0 AND aggregate_version >= 0 AND attempts >= 0),
    CONSTRAINT chk_outbox_status CHECK (status IN ('READY', 'IN_FLIGHT', 'SUCCEEDED', 'CANCELLED')),
    CONSTRAINT chk_outbox_attention CHECK (attention_required IN (0, 1)),
    CONSTRAINT chk_outbox_error CHECK (last_error IS NULL OR last_error IN
        ('TRANSPORT', 'REMOTE_UNAVAILABLE', 'THROTTLED', 'AUTHENTICATION', 'UNKNOWN')),
    CONSTRAINT chk_outbox_lease CHECK (
        (status = 'IN_FLIGHT' AND attempts > 0 AND lease_token IS NOT NULL AND lease_until IS NOT NULL
            AND next_retry_at IS NOT NULL AND next_retry_at = lease_until)
        OR (status = 'READY' AND lease_token IS NULL AND lease_until IS NULL AND next_retry_at IS NOT NULL)
        OR (status IN ('SUCCEEDED', 'CANCELLED') AND lease_token IS NULL AND lease_until IS NULL AND next_retry_at IS NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
