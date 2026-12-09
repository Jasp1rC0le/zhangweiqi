package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import org.springframework.jdbc.core.JdbcTemplate;

/** Clears bulk write ownership whenever a non-bulk attendance write or undo mutates a row. */
final class BulkWriteToken {
    private static final Map<JdbcTemplate, Boolean> READY = Collections.synchronizedMap(new WeakHashMap<>());

    private BulkWriteToken() {}

    static boolean ready(JdbcTemplate db) {
        return READY.computeIfAbsent(db, source -> DatabaseTables.hasColumn(source,
                "teaching_attendance", "bulk_write_token"));
    }

    static String clear(JdbcTemplate db) {
        return ready(db) ? ",bulk_write_token=NULL" : "";
    }
}
