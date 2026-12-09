package com.campusai.database;

import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Normalize UNION result text without changing stored values, scope predicates or nontext types. */
public final class UnionTextProjection {
    private static final Map<JdbcTemplate,Boolean> MYSQL=Collections.synchronizedMap(new WeakHashMap<>());
    private UnionTextProjection() {}

    public static String select(JdbcTemplate db,String sql,List<String> columns,Set<String> textColumns) {
        boolean mysql=MYSQL.computeIfAbsent(db,key->Boolean.TRUE.equals(key.execute((ConnectionCallback<Boolean>)connection->
                "MySQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName()))));
        if(!mysql)return sql;
        // JDBC parameters use the connection collation, while legacy columns can use another one.
        // Explicitly normalizing both sides prevents error 1271 even for empty branches.
        String projection=columns.stream().map(column->textColumns.contains(column)
                ?"CONVERT(union_input."+column+" USING utf8mb4) COLLATE utf8mb4_unicode_ci AS "+column
                :"union_input."+column).collect(java.util.stream.Collectors.joining(","));
        return "SELECT "+projection+" FROM ("+sql+") union_input";
    }
}
