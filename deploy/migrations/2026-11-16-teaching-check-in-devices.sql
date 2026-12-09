CREATE TABLE IF NOT EXISTS teaching_check_in_devices (
 school_id BIGINT NOT NULL,
 device_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 student_id VARCHAR(36) NOT NULL,
 bound_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY (school_id, device_digest),
 CONSTRAINT fk_check_in_device_student FOREIGN KEY (student_id) REFERENCES teaching_students(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
