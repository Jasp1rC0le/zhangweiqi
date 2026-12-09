package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import org.springframework.jdbc.core.JdbcTemplate;

/** Review applies only to the current teacher-recorded leave, scoped to one attendance row. */
final class OfflineLeaveState {
    private static final Map<JdbcTemplate, Boolean> READY = Collections.synchronizedMap(new WeakHashMap<>());

    private OfflineLeaveState() {}

    static boolean ready(JdbcTemplate db) {
        return READY.computeIfAbsent(db, source -> DatabaseTables.hasColumn(source,
                "teaching_attendance", "offline_leave_state"));
    }

    static String projection(JdbcTemplate db) {
        return (ready(db) ? "CASE WHEN a.status='EXCUSED' THEN a.offline_leave_state END" : "NULL")
                + " AS offline_leave_state";
    }

    static String clear(JdbcTemplate db) {
        return ready(db) ? ",offline_leave_state=NULL" : "";
    }
}
