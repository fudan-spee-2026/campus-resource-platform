CREATE TABLE space_directory (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(64) NOT NULL UNIQUE,
    building VARCHAR(64) NOT NULL,
    department VARCHAR(64) NOT NULL,
    open_time TIME NOT NULL,
    close_time TIME NOT NULL,
    status TINYINT NOT NULL,
    version BIGINT NOT NULL DEFAULT 1
);
CREATE TABLE directory_state (id INT PRIMARY KEY, initialized BOOLEAN NOT NULL);
INSERT INTO directory_state VALUES (1, false);
CREATE TABLE space_template LIKE space_directory;
