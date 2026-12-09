package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/** Private evidence is committed in the same transaction as its leave request. */
public final class LeaveAttachments {
    private static final int MIB = 1024 * 1024;
    private static final int MAX_FILES = 3;
    private static final int MAX_FILE_BYTES = 8 * MIB;
    private static final int MAX_TOTAL_BYTES = 10 * MIB;
    private static final long BACKUP_HEADROOM = 2L * 1024 * MIB + 64L * MIB;
    private static final String TABLE = "teaching_leave_attachments";
    private static final String INFO = "id,name,byte_size,sha256";
    private static final Set<String> HEIF_BRANDS = Set.of("heic", "heix", "hevc", "hevx", "mif1", "msf1");
    private final JdbcTemplate db;

    LeaveAttachments(JdbcTemplate db) {
        this.db = db;
    }

    enum Parent {
        DAY("day_application_id"),
        LESSON("lesson_request_id");

        final String column;

        Parent(String column) {
            this.column = column;
        }
    }

    public record Info(String id, String name, int bytes, String sha256) {}
    public record Download(String name, byte[] content) {}
    record File(String name, byte[] content, String sha256) {}

    static List<File> read(List<MultipartFile> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            throw error(HttpStatus.BAD_REQUEST, "请至少添加一份请假佐证材料");
        }
        if (incoming.size() > MAX_FILES) {
            throw error(HttpStatus.BAD_REQUEST, "每次最多添加 3 份材料");
        }
        var files = new ArrayList<File>();
        long total = 0;
        for (var part : incoming) {
            if (part.isEmpty()) throw error(HttpStatus.BAD_REQUEST, "附件为空，请重新选择");
            total += part.getSize();
            if (part.getSize() > MAX_FILE_BYTES || total > MAX_TOTAL_BYTES) {
                throw error(HttpStatus.PAYLOAD_TOO_LARGE, "单份附件限 8 MB，合计限 10 MB");
            }
            String name = filename(part.getOriginalFilename());
            try (var stream = part.getInputStream()) {
                byte[] content = stream.readNBytes((int) part.getSize() + 1);
                if (content.length != part.getSize() || !matchesFormat(name, content)) {
                    throw error(HttpStatus.BAD_REQUEST, "请添加有效的图片、PDF 或 Word（.docx）");
                }
                files.add(new File(name, content, digest(content)));
            } catch (IOException failure) {
                throw error(HttpStatus.BAD_REQUEST, "附件读取失败，请重新选择");
            }
        }
        return List.copyOf(files);
    }

    void requireSame(Parent parent, String id, List<MultipartFile> incoming) {
        if (incoming == null || incoming.isEmpty()) return;
        var files = read(incoming);
        var saved = list(parent, id);
        if (files.size() != saved.size()) throw changed();
        for (int i = 0; i < files.size(); i++) {
            if (!files.get(i).name().equals(saved.get(i).name()) || !files.get(i).sha256().equals(saved.get(i).sha256())) {
                throw changed();
            }
        }
    }

    void insert(Parent parent, String id, long owner, List<File> files) {
        if (!DatabaseTables.exists(db, TABLE)) {
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "请假材料正在更新，请稍后重试");
        }
        long size = files.stream().mapToLong(file -> file.content().length).sum();
        try {
            if (Files.getFileStore(Path.of(System.getProperty("java.io.tmpdir"))).getUsableSpace() < BACKUP_HEADROOM + 3 * size) {
                throw error(HttpStatus.SERVICE_UNAVAILABLE, "请假材料空间不足，申请尚未保存，请联系学校");
            }
        } catch (IOException failure) {
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "请假材料暂时无法保存，请稍后重试");
        }
        for (int i = 0; i < files.size(); i++) {
            var file = files.get(i);
            db.update("INSERT INTO " + TABLE + " (id,owner_id," + parent.column + ",sort_index,name,byte_size,sha256,content)"
                            + " VALUES (?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), owner, id, i, file.name(), file.content().length, file.sha256(), file.content());
        }
    }

    List<Info> list(Parent parent, String id) {
        if (!DatabaseTables.exists(db, TABLE)) return List.of();
        return db.query("SELECT " + INFO + " FROM " + TABLE + " WHERE " + parent.column + "=? ORDER BY sort_index",
                (row, number) -> new Info(row.getString(1), row.getString(2), row.getInt(3), row.getString(4)), id);
    }

    Download download(Parent parent, String id, String fileId) {
        if (fileId == null || !fileId.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw error(HttpStatus.BAD_REQUEST, "附件编号无效");
        }
        if (!DatabaseTables.exists(db, TABLE)) throw missing();
        var data = db.query("SELECT name, byte_size, sha256, content FROM " + TABLE + " WHERE " + parent.column + "=? AND id=?",
                (row, number) -> {
                    byte[] content = row.getBytes(4);
                    if (content.length != row.getInt(2) || !digest(content).equals(row.getString(3))) {
                        throw error(HttpStatus.SERVICE_UNAVAILABLE, "附件校验失败，请联系学校");
                    }
                    return new Download(row.getString(1), content);
                }, id, fileId);
        if (data.isEmpty()) throw missing();
        return data.get(0);
    }

    private static String filename(String original) {
        String name = Objects.toString(original, "").replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).strip();
        if (name.isBlank() || name.length() > 180
                || name.codePoints().anyMatch(cp -> Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT)) {
            throw error(HttpStatus.BAD_REQUEST, "请使用 180 字以内、不含特殊控制字符的文件名");
        }
        return name;
    }

    private static boolean matchesFormat(String name, byte[] data) throws IOException {
        int dot = name.lastIndexOf('.');
        if (dot < 1) return false;
        return switch (name.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "jpg", "jpeg" -> data.length > 3 && (data[0] & 255) == 255 && (data[1] & 255) == 216 && (data[2] & 255) == 255;
            case "png" -> data.length >= 24 && (data[0] & 255) == 137 && ascii(data, 1, "PNG\r\n\u001a\n") && ascii(data, 12, "IHDR");
            case "webp" -> ascii(data, 0, "RIFF") && ascii(data, 8, "WEBP");
            case "heic", "heif" -> data.length >= 16 && ascii(data, 4, "ftyp")
                    && HEIF_BRANDS.contains(new String(data, 8, 4, StandardCharsets.US_ASCII));
            case "pdf" -> ascii(data, 0, "%PDF-") && data.length > 8;
            case "docx" -> isWordDocument(data);
            default -> false;
        };
    }

    private static boolean isWordDocument(byte[] data) throws IOException {
        if (!ascii(data, 0, "PK\u0003\u0004")) return false;
        Path temp = Files.createTempFile("campthink-word-", ".tmp");
        try {
            Files.write(temp, data);
            // Inspect the central directory without opening or extracting any members.
            try (ZipFile zip = new ZipFile(temp.toFile())) {
                return zip.getEntry("[Content_Types].xml") != null && zip.getEntry("word/document.xml") != null
                        && zip.stream().noneMatch(entry -> entry.getName().toLowerCase(Locale.ROOT).endsWith("/vbaproject.bin"));
            } catch (ZipException invalid) {
                return false;
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static boolean ascii(byte[] data, int offset, String text) {
        return data.length >= offset + text.length() && text.equals(new String(data, offset, text.length(), StandardCharsets.US_ASCII));
    }

    private static String digest(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static ResponseStatusException changed() {
        return error(HttpStatus.CONFLICT, "申请已保存，材料有变化，请先查看原申请");
    }

    private static ResponseStatusException missing() {
        return error(HttpStatus.NOT_FOUND, "未找到此申请的附件");
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
