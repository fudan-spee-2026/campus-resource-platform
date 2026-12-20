ALTER TABLE work_order
    ADD COLUMN escalated_at DATETIME(3),
    ADD COLUMN rating TINYINT,
    ADD COLUMN comment VARCHAR(500),
    ADD COLUMN shelf_action VARCHAR(16),
    ADD COLUMN shelf_retry_at DATETIME(3),
    ADD INDEX due_work(status,deadline_at),
    ADD INDEX due_shelf(shelf_action,shelf_retry_at);
ALTER TABLE notification_intent ADD COLUMN queued BOOLEAN NOT NULL DEFAULT false;
CREATE TABLE campus_mail (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    source VARCHAR(16) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    recipient_id VARCHAR(64) NOT NULL,
    subject VARCHAR(128) NOT NULL,
    body VARCHAR(2000) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    retry_at DATETIME NOT NULL,
    sent_at DATETIME,
    UNIQUE KEY event_delivery(source,event_id,recipient_id),
    KEY due_mail(sent_at,retry_at)
);
