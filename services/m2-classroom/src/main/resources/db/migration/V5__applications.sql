CREATE TABLE room_application (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 applicant_id BIGINT NOT NULL, department VARCHAR(64) NOT NULL,
 room_id BIGINT NOT NULL, room_name VARCHAR(64) NOT NULL,
 date DATE NOT NULL, start_hour INT NOT NULL, end_hour INT NOT NULL,
 purpose VARCHAR(500) NOT NULL, status VARCHAR(32) NOT NULL,
 version BIGINT NOT NULL DEFAULT 0, first_approver BIGINT,
 expires_at DATETIME(6) NOT NULL, request_id VARBINARY(512) NOT NULL, fingerprint CHAR(64) NOT NULL,
 UNIQUE KEY uk_application(applicant_id, request_id), KEY due(status,expires_at),
 FOREIGN KEY(room_id) REFERENCES space_directory(id)
);
CREATE TABLE application_history (
 application_id BIGINT NOT NULL, version BIGINT NOT NULL, event_type VARCHAR(64) NOT NULL,
 operator_id VARCHAR(64) NOT NULL, comment VARCHAR(500), created_at DATETIME(6) NOT NULL,
 PRIMARY KEY(application_id, version), FOREIGN KEY(application_id) REFERENCES room_application(id)
);
