package com.campusai.controller;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

final class LeaveEvidenceFixtures {
    private LeaveEvidenceFixtures() {}

    static void install(JdbcTemplate db) throws Exception {
        for (String migration : List.of("2026-11-13-day-leave-applications.sql", "2026-11-17-teaching-leave-attachments.sql")) {
            for (String sql : Files.readString(Path.of("../deploy/migrations/" + migration)).split(";")) {
                if (!sql.isBlank()) db.execute(sql);
            }
        }
    }

    static MockMultipartFile png() {
        byte[] content = Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/P4sAAAAASUVORK5CYII=");
        return new MockMultipartFile("files", "合成证明.png", "image/png", content);
    }

    static List<MultipartFile> files() {
        return List.of(png());
    }
}
