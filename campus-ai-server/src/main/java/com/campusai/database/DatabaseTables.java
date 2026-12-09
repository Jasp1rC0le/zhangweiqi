package com.campusai.database;

import java.util.Locale;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** Check optional additive modules without hiding connection or SQL failures. */
public final class DatabaseTables {
    private DatabaseTables() {}

    public static boolean exists(JdbcTemplate jdbc, String table) {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            for (String name : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
                try (var matches = connection.getMetaData().getTables(
                        connection.getCatalog(), connection.getSchema(), name, null)) {
                    while (matches.next()) {
                        if (table.equalsIgnoreCase(matches.getString("TABLE_NAME"))) return true;
                    }
                }
            }
            return false;
        }));
    }

    public static boolean hasColumn(JdbcTemplate jdbc, String table, String column) {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            for (String name : new String[]{table, table.toUpperCase(Locale.ROOT)}) {
                try (var matches = connection.getMetaData().getColumns(
                        connection.getCatalog(), connection.getSchema(), name, "%")) {
                    while (matches.next()) {
                        if (table.equalsIgnoreCase(matches.getString("TABLE_NAME"))
                                && column.equalsIgnoreCase(matches.getString("COLUMN_NAME"))) return true;
                    }
                }
            }
            return false;
        }));
    }
}
