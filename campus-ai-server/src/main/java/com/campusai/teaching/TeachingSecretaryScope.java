package com.campusai.teaching;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

/** A class grant cannot be mistaken for a college-wide grant, even if a college has that name. */
final class TeachingSecretaryScope {
    static final String PREFIX = "CLASS:";
    private TeachingSecretaryScope() {}

    static boolean isClass(String key) { return key != null && key.regionMatches(true, 0, PREFIX, 0, PREFIX.length()); }

    static String classId(String key) {
        try {
            String id = key.substring(PREFIX.length());
            if (!key.startsWith(PREFIX) || !UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException();
            return id;
        } catch (RuntimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "书记班级范围无效");
        }
    }

    /** Only fixed internal column names are passed here; never request values. */
    static String matches(String collegeColumn, String classColumn) {
        return "((g.scope_key=" + collegeColumn + " AND UPPER(g.scope_key) NOT LIKE 'CLASS:%')"
                + " OR g.scope_key=CONCAT('CLASS:'," + classColumn + "))";
    }
}
