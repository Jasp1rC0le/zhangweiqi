package com.campusai.teaching;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

final class AttendancePeriods {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Map<JdbcTemplate, Boolean> READY = Collections.synchronizedMap(new WeakHashMap<>());

    private AttendancePeriods() {}

    static Integer scheduled(long school, Instant startsAt, Instant endsAt) {
        return scheduled(null, school, startsAt, endsAt);
    }

    static Integer scheduled(JdbcTemplate db, long school, Instant startsAt, Instant endsAt) {
        if (!isZhongdeSchool(db, school)) return null;
        var start = startsAt.atZone(ZONE);
        var end = endsAt.atZone(ZONE);
        if (!start.toLocalDate().equals(end.toLocalDate())) return null;
        return ZhongdeBellSchedule.periods(start.toLocalTime(), end.toLocalTime());
    }

    static boolean isZhongdeSchool(JdbcTemplate db, long school) {
        if (db != null) {
            try {
                var codes = db.queryForList("SELECT code FROM schools WHERE id=?", String.class, school);
                if (!codes.isEmpty()) return NightRollCallBoundary.SCHOOL_CODE.equals(codes.get(0));
            } catch (RuntimeException ignored) { /* Fall back to default school id in isolated unit tests. */ }
        }
        return school == 1;
    }

    static boolean ready(JdbcTemplate db) {
        return READY.computeIfAbsent(db, key -> Boolean.TRUE.equals(key.execute((ConnectionCallback<Boolean>) connection -> {
            for (String table : List.of("teaching_attendance", "TEACHING_ATTENDANCE")) {
                try (var columns = connection.getMetaData().getColumns(connection.getCatalog(), null, table, "absence_periods")) {
                    if (columns.next()) return true;
                }
                try (var columns = connection.getMetaData().getColumns(connection.getCatalog(), null, table, "ABSENCE_PERIODS")) {
                    if (columns.next()) return true;
                }
            }
            return false;
        })));
    }

    static String projection(boolean ready) {
        return (ready ? "a.absence_periods" : "NULL") + " AS recorded_absence_periods";
    }

    static Integer read(ResultSet row) throws SQLException {
        int value = row.getInt("recorded_absence_periods");
        return row.wasNull() ? null : value;
    }

    static String clear(JdbcTemplate db) {
        return ready(db) ? ",absence_periods=NULL" : "";
    }
}
