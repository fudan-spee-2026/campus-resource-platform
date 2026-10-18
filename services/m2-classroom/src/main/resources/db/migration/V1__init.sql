-- M2 初始 schema：公共审计表（RD-07）；用户/角色/权限与申请审批表随需求实现按版本追加
CREATE TABLE audit_log
(
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    operator_id   VARCHAR(64)  NOT NULL,
    action        VARCHAR(64)  NOT NULL,
    resource_type VARCHAR(64)  NOT NULL DEFAULT '',
    detail        JSON         NULL,
    KEY idx_audit_operator (operator_id),
    KEY idx_audit_action (action)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;
