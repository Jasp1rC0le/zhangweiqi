package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import org.springframework.jdbc.core.JdbcTemplate;

final class AttendanceCheckInOrigin {
    private static final Map<JdbcTemplate, Boolean> READY = Collections.synchronizedMap(new WeakHashMap<>());

    private AttendanceCheckInOrigin() {}

    static boolean ready(JdbcTemplate db) {
        return READY.computeIfAbsent(db, source -> DatabaseTables.hasColumn(source,
                "teaching_attendance", "current_check_in_audit_id"));
    }

    static String clear(JdbcTemplate db) {
        return ready(db) ? ",current_check_in_audit_id=''" : "";
    }
}
