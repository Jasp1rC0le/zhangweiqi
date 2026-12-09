package com.campusai.timetable;

import com.campusai.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.campusai.timetable.SchoolAcademicClient.invalid;

/**
 * Queries empty classrooms for a date and class-period window by combining:
 * 1. Live zdjw classroom occupancy cache (refreshed on demand or during academic sync)
 * 2. School-wide teaching_lessons + teaching_courses schedules
 * 3. Anonymized room-slot occupancy aggregated from synced student_course_schedules
 */
@Service
public class EmptyClassroomService {
    public static final ZoneId SCHOOL_ZONE = ZoneId.of("Asia/Shanghai");
    private static final Pattern BUILDING_PREFIX = Pattern.compile("^([A-Za-z][0-9]?)");
    private static final String[] WEEKDAY_LABELS = {"", "周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    public record BellSlot(int startPeriod, int endPeriod, LocalTime startTime, LocalTime endTime, String label) {
        public String timeRange() {
            return startTime + "–" + endTime;
        }
    }

    public static final List<BellSlot> BELL_SLOTS = List.of(
            new BellSlot(1, 2, LocalTime.of(8, 30), LocalTime.of(10, 5), "第 1–2 节"),
            new BellSlot(3, 4, LocalTime.of(10, 20), LocalTime.of(11, 55), "第 3–4 节"),
            new BellSlot(5, 6, LocalTime.of(14, 0), LocalTime.of(15, 35), "第 5–6 节"),
            new BellSlot(7, 8, LocalTime.of(15, 50), LocalTime.of(17, 25), "第 7–8 节"),
            new BellSlot(9, 10, LocalTime.of(18, 20), LocalTime.of(19, 55), "第 9–10 节"),
            new BellSlot(11, 12, LocalTime.of(20, 5), LocalTime.of(21, 40), "第 11–12 节")
    );

    public record RoomItem(String room, String building, Integer seats, String detail) {}
    public record BuildingSummary(String name, int freeCount, int totalCount) {}
    public record EmptyRoomResult(
            String date,
            String weekdayLabel,
            int startPeriod,
            int endPeriod,
            String periodLabel,
            String timeRange,
            String building,
            String dataSource,
            String syncedAt,
            String note,
            List<BuildingSummary> buildings,
            List<RoomItem> freeRooms,
            List<RoomItem> occupiedRooms
    ) {}

    public record CachedRoomOccupancy(
            String room,
            String building,
            Integer seats,
            List<Integer> occupiedPeriods
    ) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SchoolAcademicClient client;
    private final UserMapper users;
    private final long academicSchoolId;
    private final Clock clock;
    private final Set<Long> active = ConcurrentHashMap.newKeySet();
    private final Semaphore capacity = new Semaphore(6);
    @Lazy
    @Autowired(required = false)
    private StudentAcademicRecordsService academicRecords;
    @Lazy
    @Autowired(required = false)
    private SchoolAcademicSyncService timetableSync;
    private static final Duration FRESH_CACHE_WINDOW = Duration.ofMinutes(30);

    @Autowired
    public EmptyClassroomService(
            JdbcTemplate jdbc,
            ObjectMapper json,
            SchoolAcademicClient client,
            UserMapper users,
            @Value("${app.timetable.bell-school-id:1}") long academicSchoolId
    ) {
        this(jdbc, json, client, users, academicSchoolId, Clock.system(SCHOOL_ZONE));
    }

    public EmptyClassroomService(
            JdbcTemplate jdbc,
            ObjectMapper json,
            SchoolAcademicClient client,
            UserMapper users,
            long academicSchoolId,
            Clock clock
    ) {
        this.jdbc = jdbc;
        this.json = json;
        this.client = client;
        this.users = users;
        this.academicSchoolId = academicSchoolId;
        this.clock = clock;
    }

    public EmptyRoomResult query(long userId, LocalDate requestedDate, Integer startPeriod, Integer endPeriod, String buildingFilter) {
        long schoolId = resolveUserSchool(userId);
        return queryForSchool(schoolId, requestedDate, startPeriod, endPeriod, buildingFilter);
    }

    public EmptyRoomResult queryForSchool(long schoolId, LocalDate requestedDate, Integer startPeriod, Integer endPeriod, String buildingFilter) {
        ZonedDateTime now = clock.instant().atZone(SCHOOL_ZONE);
        LocalDate date = requestedDate != null ? requestedDate : now.toLocalDate();
        BellSlot slot = resolveSlot(startPeriod, endPeriod, date.equals(now.toLocalDate()) ? now.toLocalTime() : null);
        String cleanBuilding = normalizeBuildingFilter(buildingFilter);

        // 1. Collect known classrooms & occupancy
        Map<String, RoomMeta> catalog = new TreeMap<>(Comparator.naturalOrder());
        Map<String, String> occupied = new LinkedHashMap<>();
        String dataSource = "CAMPUS_SCHEDULE";
        String syncedAt = null;

        // 1a. Cached live zdjw snapshot for this date
        var cached = readCachedSnapshot(schoolId, date);
        if (cached != null && !cached.rooms().isEmpty()) {
            dataSource = "ZDJW_LIVE";
            syncedAt = cached.syncedAt();
            for (var item : cached.rooms()) {
                String room = normalizeRoom(item.room());
                if (room.isEmpty()) continue;
                String bld = normalizeBuilding(item.building(), room);
                catalog.put(room, new RoomMeta(room, bld, item.seats()));
                if (item.occupiedPeriods() != null && overlapsPeriod(item.occupiedPeriods(), slot.startPeriod(), slot.endPeriod())) {
                    occupied.put(room, "教务排课占用");
                }
            }
        }

        // 1b. Local teaching_courses + teaching_lessons (authoritative live school classes)
        Instant slotStart = date.atTime(slot.startTime()).atZone(SCHOOL_ZONE).toInstant();
        Instant slotEnd = date.atTime(slot.endTime()).atZone(SCHOOL_ZONE).toInstant();
        loadTeachingRoomsAndOccupancy(schoolId, slotStart, slotEnd, catalog, occupied);

        // 1c. Anonymized room slots from student_course_schedules (same school only, never returns student PII)
        loadAggregatedScheduleRooms(schoolId, date, slot, catalog, occupied);

        // 2. Partition into free vs occupied & building stats
        Map<String, int[]> buildingStats = new TreeMap<>(EmptyClassroomService::compareBuilding);
        List<RoomItem> freeRooms = new ArrayList<>();
        List<RoomItem> occupiedRooms = new ArrayList<>();

        for (var meta : catalog.values()) {
            boolean isOccupied = occupied.containsKey(meta.room());
            int[] stats = buildingStats.computeIfAbsent(meta.building(), k -> new int[2]);
            stats[1]++;
            if (!isOccupied) stats[0]++;

            if (!cleanBuilding.isEmpty() && !meta.building().equalsIgnoreCase(cleanBuilding)) {
                continue;
            }
            if (isOccupied) {
                occupiedRooms.add(new RoomItem(meta.room(), meta.building(), meta.seats(), occupied.get(meta.room())));
            } else {
                freeRooms.add(new RoomItem(meta.room(), meta.building(), meta.seats(), "空闲"));
            }
        }

        freeRooms.sort(Comparator.comparing(RoomItem::building, EmptyClassroomService::compareBuilding)
                .thenComparing(RoomItem::room));
        occupiedRooms.sort(Comparator.comparing(RoomItem::building, EmptyClassroomService::compareBuilding)
                .thenComparing(RoomItem::room));

        List<BuildingSummary> buildings = buildingStats.entrySet().stream()
                .map(e -> new BuildingSummary(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .toList();

        String note = "ZDJW_LIVE".equals(dataSource)
                ? "已同步教务实时教室占用数据（同校共享，无需重复登录）"
                : catalog.isEmpty()
                    ? "暂无教室排课数据，在课表或考勤页同步一次教务后即可自动展示"
                    : "基于校内已同步排课数据自动推算，无需重复登录教务";

        String weekday = WEEKDAY_LABELS[date.getDayOfWeek().getValue()];
        return new EmptyRoomResult(
                date.toString(),
                weekday,
                slot.startPeriod(),
                slot.endPeriod(),
                slot.label(),
                slot.timeRange(),
                cleanBuilding,
                dataSource,
                syncedAt,
                note,
                buildings,
                freeRooms,
                occupiedRooms
        );
    }

    public EmptyRoomResult syncFromAcademicPortal(
            long userId,
            String username,
            String password,
            LocalDate requestedDate,
            Integer startPeriod,
            Integer endPeriod,
            String buildingFilter,
            BooleanSupplier sessionActive
    ) {
        long schoolId = resolveUserSchool(userId);
        if (schoolId != academicSchoolId) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前账号学校暂不支持直连教务空教室");
        }
        if (!sessionActive.getAsBoolean()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "登录已变化，请重新登录");
        }
        if (username == null || username.isBlank() || username.length() > 100
                || password == null || password.isEmpty() || password.length() > 128) {
            throw invalid("请填写教务账号和密码");
        }
        if (!active.add(userId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "正在查询教务空教室，请稍候");
        }
        if (!capacity.tryAcquire()) {
            active.remove(userId);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "教务连接繁忙，请稍后重试");
        }
        try {
            JsonNode auth = client.login(username.strip(), password);
            String token = SchoolAcademicParser.text(auth, "token");
            String secret = SchoolAcademicParser.text(auth, "secret");
            JsonNode user = auth.get("user_info");
            if (user == null || !user.isObject() || token.isBlank() || secret.isBlank()) {
                throw invalid("教务登录回执不完整");
            }
            List<String> programs = allPrograms(user);
            String program = programs.isEmpty() ? "" : programs.get(0);
            LocalDate date = requestedDate != null ? requestedDate : clock.instant().atZone(SCHOOL_ZONE).toLocalDate();
            syncFromAuthenticatedSession(schoolId, token, secret, program, date);
            // Opportunistically pre-warm next 2 days, personal academic records & timetable on the same login
            try {
                syncWindowFromAuthenticatedSession(schoolId, token, secret, program, date.plusDays(1), 2);
            } catch (RuntimeException ignored) {}
            if (academicRecords != null && !programs.isEmpty()) {
                try {
                    academicRecords.syncFromAuthenticatedSession(userId, token, secret, programs, sessionActive);
                } catch (RuntimeException ignored) {}
            }
            if (timetableSync != null && !programs.isEmpty()) {
                try {
                    timetableSync.syncFromAuthenticatedSession(userId, user, token, secret, programs, sessionActive);
                } catch (RuntimeException ignored) {}
            }
            return queryForSchool(schoolId, date, startPeriod, endPeriod, buildingFilter);
        } finally {
            active.remove(userId);
            capacity.release();
        }
    }

    /**
     * Best-effort multi-day opportunistic refresh (e.g. today + next 2 days) using an already-authenticated zdjw session.
     * Skips days that already have a fresh snapshot within {@link #FRESH_CACHE_WINDOW}.
     */
    public void syncWindowFromAuthenticatedSession(long schoolId, String token, String secret, String program, LocalDate startDate, int days) {
        if (token == null || token.isBlank() || secret == null || secret.isBlank() || startDate == null || days <= 0) return;
        int bounded = Math.min(days, 7);
        Instant freshCutoff = clock.instant().minus(FRESH_CACHE_WINDOW);
        for (int i = 0; i < bounded; i++) {
            LocalDate target = startDate.plusDays(i);
            var existing = readCachedSnapshot(schoolId, target);
            if (existing != null && !existing.rooms().isEmpty() && isFresh(existing.syncedAt(), freshCutoff)) {
                continue;
            }
            syncFromAuthenticatedSession(schoolId, token, secret, program, target);
        }
    }

    private static boolean isFresh(String syncedAtIso, Instant cutoff) {
        if (syncedAtIso == null || syncedAtIso.isBlank()) return false;
        try {
            return Instant.parse(syncedAtIso).isAfter(cutoff);
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Best-effort opportunistic refresh using an already-authenticated zdjw session (e.g. during student sync).
     */
    public void syncFromAuthenticatedSession(long schoolId, String token, String secret, String program, LocalDate date) {
        if (token == null || token.isBlank() || secret == null || secret.isBlank() || date == null) return;
        Map<String, String> baseParams = new LinkedHashMap<>();
        baseParams.put("token", token);
        if (program != null && !program.isBlank()) baseParams.put("biz_type_id", program);

        List<BuildingEntry> buildings = fetchBuildings(baseParams, secret, token);
        List<CachedRoomOccupancy> collected = new ArrayList<>();
        Set<String> seenRooms = new HashSet<>();

        if (!buildings.isEmpty()) {
            for (var building : buildings) {
                try {
                    Map<String, String> params = new LinkedHashMap<>(baseParams);
                    params.put("date", date.toString());
                    params.put("start_date", date.toString());
                    params.put("end_date", date.toString());
                    if (!building.id().isBlank()) params.put("building_id", building.id());
                    if (!building.campusId().isBlank()) params.put("campus_id", building.campusId());
                    JsonNode resp = client.call("/room/borrow/occupancy/search", params, secret, token);
                    parseOccupancyResponse(resp, building.name(), collected, seenRooms);
                } catch (RuntimeException ignored) {
                    // Continue remaining buildings on partial failure
                }
            }
        } else {
            try {
                Map<String, String> params = new LinkedHashMap<>(baseParams);
                params.put("date", date.toString());
                params.put("start_date", date.toString());
                params.put("end_date", date.toString());
                JsonNode resp = client.call("/room/borrow/occupancy/search", params, secret, token);
                parseOccupancyResponse(resp, "", collected, seenRooms);
            } catch (RuntimeException ignored) {
            }
        }

        if (!collected.isEmpty()) {
            saveCachedSnapshot(schoolId, date, collected);
        }
    }

    private record BuildingEntry(String id, String name, String campusId) {}

    private List<BuildingEntry> fetchBuildings(Map<String, String> baseParams, String secret, String token) {
        List<BuildingEntry> out = new ArrayList<>();
        try {
            JsonNode resp = client.call("/room/borrow/campus/building/search", baseParams, secret, token);
            JsonNode root = SchoolAcademicParser.data(resp);
            collectBuildingsRecursive(root, "", out);
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    private void collectBuildingsRecursive(JsonNode node, String parentCampusId, List<BuildingEntry> out) {
        if (node == null || node.isNull()) return;
        if (node.isArray()) {
            for (var item : node) collectBuildingsRecursive(item, parentCampusId, out);
            return;
        }
        if (!node.isObject()) return;
        JsonNode children = firstArray(node, "buildings", "building_list", "buildingList", "children", "list", "rows");
        if (children != null) {
            String campusId = firstText(node, "campus_id", "campusId", "id");
            for (var child : children) {
                if (child.isObject()) {
                    String id = firstText(child, "id", "building_id", "buildingId", "code");
                    String name = firstText(child, "name", "building_name", "buildingName", "label");
                    if (!id.isBlank() || !name.isBlank()) {
                        out.add(new BuildingEntry(id, name, campusId.isBlank() ? parentCampusId : campusId));
                    }
                }
            }
            return;
        }
        String id = firstText(node, "building_id", "buildingId", "id");
        String name = firstText(node, "building_name", "buildingName", "name");
        if (!id.isBlank() && !name.isBlank()) {
            out.add(new BuildingEntry(id, name, firstText(node, "campus_id", "campusId")));
        }
    }

    static void parseOccupancyResponse(JsonNode resp, String fallbackBuilding, List<CachedRoomOccupancy> out, Set<String> seen) {
        JsonNode root = SchoolAcademicParser.data(resp);
        JsonNode list = root != null && root.isArray() ? root : firstArray(root, "rooms", "room_list", "roomList", "list", "rows", "items", "records");
        if (list == null) return;
        for (var item : list) {
            if (!item.isObject()) continue;
            String rawRoom = firstText(item, "room_name", "roomName", "name", "classroom_name", "classroomName", "room", "code");
            String room = normalizeRoom(rawRoom);
            if (room.isEmpty() || !seen.add(room)) continue;
            String building = firstText(item, "building_name", "buildingName", "building");
            if (building.isBlank()) building = fallbackBuilding;
            Integer seats = firstInt(item, "seats", "seat_count", "seatCount", "capacity", "seatsForLesson");
            List<Integer> occupiedPeriods = extractOccupiedPeriods(item);
            out.add(new CachedRoomOccupancy(room, normalizeBuilding(building, room), seats, occupiedPeriods));
        }
    }

    private static List<Integer> extractOccupiedPeriods(JsonNode item) {
        Set<Integer> periods = new TreeSet<>();
        for (String key : List.of("occupied_units", "occupiedUnits", "occupy_units", "occupyUnits", "busy_units", "busyUnits", "units", "occupancies", "activities")) {
            JsonNode node = item.get(key);
            if (node == null || node.isNull()) continue;
            if (node.isArray()) {
                for (var entry : node) {
                    if (entry.isInt() || entry.isLong()) {
                        int u = entry.asInt();
                        if (u >= 1 && u <= 16) periods.add(u);
                    } else if (entry.isObject()) {
                        boolean free = entry.path("free").asBoolean(false) || "FREE".equalsIgnoreCase(entry.path("status").asText(""));
                        if (free) continue;
                        int start = firstIntOrDefault(entry, 0, "start_unit", "startUnit", "unit", "index", "period");
                        int end = firstIntOrDefault(entry, start, "end_unit", "endUnit");
                        if (start >= 1 && start <= 16) {
                            for (int u = start; u <= Math.min(16, Math.max(start, end)); u++) periods.add(u);
                        }
                    }
                }
            } else if (node.isTextual()) {
                String txt = node.asText().trim();
                if (txt.matches("[01]{4,16}")) {
                    for (int i = 0; i < txt.length(); i++) {
                        if (txt.charAt(i) == '1') periods.add(i + 1);
                    }
                }
            }
        }
        if (item.has("is_free") && !item.path("is_free").asBoolean(true) && periods.isEmpty()) {
            for (int i = 1; i <= 12; i++) periods.add(i);
        }
        return List.copyOf(periods);
    }

    private void loadTeachingRoomsAndOccupancy(
            long schoolId,
            Instant slotStart,
            Instant slotEnd,
            Map<String, RoomMeta> catalog,
            Map<String, String> occupied
    ) {
        try {
            var rooms = jdbc.queryForList(
                    "SELECT DISTINCT TRIM(room) AS room FROM teaching_courses WHERE school_id = ? AND TRIM(COALESCE(room, '')) <> ''",
                    String.class,
                    schoolId
            );
            for (String raw : rooms) {
                String room = normalizeRoom(raw);
                if (!room.isEmpty()) {
                    catalog.putIfAbsent(room, new RoomMeta(room, normalizeBuilding("", room), null));
                }
            }
            var busyRows = jdbc.queryForList("""
                    SELECT DISTINCT TRIM(c.room) AS room, c.name AS course_name
                    FROM teaching_lessons l
                    JOIN teaching_courses c ON c.id = l.course_id AND c.school_id = l.school_id
                    WHERE l.school_id = ?
                      AND l.cancelled = FALSE
                      AND TRIM(COALESCE(c.room, '')) <> ''
                      AND l.starts_at < ?
                      AND l.ends_at > ?
                    """, schoolId, Timestamp.from(slotEnd), Timestamp.from(slotStart));
            for (var row : busyRows) {
                String room = normalizeRoom(Objects.toString(row.get("room"), ""));
                String course = Objects.toString(row.get("course_name"), "有课");
                if (!room.isEmpty()) {
                    catalog.putIfAbsent(room, new RoomMeta(room, normalizeBuilding("", room), null));
                    occupied.putIfAbsent(room, course.isBlank() ? "有课" : course);
                }
            }
        } catch (DataAccessException ignored) {
        }
    }

    private void loadAggregatedScheduleRooms(
            long schoolId,
            LocalDate date,
            BellSlot slot,
            Map<String, RoomMeta> catalog,
            Map<String, String> occupied
    ) {
        try {
            int weekday = date.getDayOfWeek().getValue();
            var rows = jdbc.queryForList("""
                    SELECT s.first_monday, s.courses_json
                    FROM student_course_schedules s
                    JOIN users u ON u.id = s.user_id
                    WHERE u.school_id = ? AND u.status = 1
                    LIMIT 400
                    """, schoolId);
            for (var row : rows) {
                Date firstMondaySql = row.get("first_monday") instanceof Date d ? d : null;
                String rawJson = Objects.toString(row.get("courses_json"), "");
                if (firstMondaySql == null || rawJson.isBlank()) continue;
                LocalDate firstMonday = firstMondaySql.toLocalDate();
                long daysBetween = ChronoUnit.DAYS.between(firstMonday, date);
                int weekNo = daysBetween >= 0 ? (int) (daysBetween / 7) + 1 : -1;

                JsonNode courses;
                try {
                    courses = json.readTree(rawJson);
                } catch (Exception ignored) {
                    continue;
                }
                if (courses == null || !courses.isArray()) continue;
                for (var course : courses) {
                    String room = normalizeRoom(firstText(course, "location", "room", "classroom"));
                    if (room.isEmpty()) continue;
                    catalog.putIfAbsent(room, new RoomMeta(room, normalizeBuilding("", room), null));

                    if (weekNo < 1 || weekNo > 30) continue;
                    int cDay = course.path("weekday").asInt(0);
                    if (cDay != weekday) continue;
                    if (!containsWeek(course.get("weeks"), weekNo)) continue;
                    int cs = course.path("startPeriod").asInt(0);
                    int ce = course.path("endPeriod").asInt(0);
                    if (cs > 0 && ce >= cs) {
                        if (cs <= slot.endPeriod() && ce >= slot.startPeriod()) {
                            String name = firstText(course, "name", "courseName");
                            occupied.putIfAbsent(room, name.isBlank() ? "课表占用" : name);
                        }
                    }
                }
            }
        } catch (DataAccessException ignored) {
        }
    }

    private static boolean containsWeek(JsonNode weeks, int target) {
        if (weeks == null || !weeks.isArray()) return false;
        for (var w : weeks) {
            if (w.asInt(-1) == target) return true;
        }
        return false;
    }

    private record CachedSnapshot(List<CachedRoomOccupancy> rooms, String syncedAt) {}

    private CachedSnapshot readCachedSnapshot(long schoolId, LocalDate date) {
        try {
            var rows = jdbc.query(
                    "SELECT snapshot_json, synced_at FROM school_empty_room_snapshots WHERE school_id = ? AND target_date = ?",
                    (rs, n) -> {
                        String raw = rs.getString("snapshot_json");
                        Timestamp ts = rs.getTimestamp("synced_at");
                        List<CachedRoomOccupancy> rooms;
                        try {
                            rooms = json.readValue(raw, new TypeReference<List<CachedRoomOccupancy>>() {});
                        } catch (Exception ignored) {
                            rooms = List.of();
                        }
                        return new CachedSnapshot(rooms == null ? List.of() : rooms, ts == null ? null : ts.toInstant().toString());
                    },
                    schoolId, Date.valueOf(date)
            );
            return rows.isEmpty() ? null : rows.get(0);
        } catch (DataAccessException ignored) {
            return null;
        }
    }

    private void saveCachedSnapshot(long schoolId, LocalDate date, List<CachedRoomOccupancy> rooms) {
        try {
            String payload = json.writeValueAsString(rooms);
            jdbc.update("""
                    INSERT INTO school_empty_room_snapshots (school_id, target_date, snapshot_json, synced_at, updated_at)
                    VALUES (?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE
                        snapshot_json = VALUES(snapshot_json),
                        synced_at = CURRENT_TIMESTAMP(6),
                        updated_at = CURRENT_TIMESTAMP(6)
                    """, schoolId, Date.valueOf(date), payload);
        } catch (Exception ignored) {
        }
    }

    private long resolveUserSchool(long userId) {
        var user = users.findById(userId);
        if (user == null || user.getStatus() == null || user.getStatus() != 1 || user.getSchoolId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "账号状态异常，请重新登录");
        }
        return user.getSchoolId();
    }

    private static List<String> allPrograms(JsonNode user) {
        var list = new ArrayList<String>();
        JsonNode biz = user.get("biz_type_infos");
        if (biz != null && biz.isArray()) {
            for (var item : biz) {
                String id = SchoolAcademicParser.text(item, "id");
                if (!id.isBlank() && id.length() <= 100 && !list.contains(id)) list.add(id);
            }
        }
        return list;
    }

    public static BellSlot resolveSlot(Integer startPeriod, Integer endPeriod, LocalTime currentTime) {
        if (startPeriod != null && startPeriod >= 1 && startPeriod <= 12) {
            int s = startPeriod;
            int e = endPeriod != null && endPeriod >= s && endPeriod <= 12 ? endPeriod : Math.min(12, s + 1);
            for (var slot : BELL_SLOTS) {
                if (slot.startPeriod() == s && slot.endPeriod() == e) return slot;
            }
            BellSlot first = slotForPeriod(s);
            BellSlot last = slotForPeriod(e);
            return new BellSlot(s, e, first.startTime(), last.endTime(), s == e ? "第 " + s + " 节" : "第 " + s + "–" + e + " 节");
        }
        if (currentTime != null) {
            for (var slot : BELL_SLOTS) {
                if (!currentTime.isAfter(slot.endTime())) {
                    return slot;
                }
            }
        }
        return BELL_SLOTS.get(0);
    }

    private static BellSlot slotForPeriod(int p) {
        for (var slot : BELL_SLOTS) {
            if (p >= slot.startPeriod() && p <= slot.endPeriod()) return slot;
        }
        return BELL_SLOTS.get(0);
    }

    private static boolean overlapsPeriod(List<Integer> occupiedPeriods, int start, int end) {
        for (Integer p : occupiedPeriods) {
            if (p != null && p >= start && p <= end) return true;
        }
        return false;
    }

    public static String normalizeRoom(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim()
                .replace("（本校区）", "")
                .replace("(本校区)", "")
                .replace("（主校区）", "")
                .replace("(主校区)", "")
                .trim();
        if (cleaned.length() > 60) cleaned = cleaned.substring(0, 60);
        return cleaned;
    }

    public static String normalizeBuilding(String explicitBuilding, String normalizedRoom) {
        if (explicitBuilding != null && !explicitBuilding.isBlank()) {
            String b = explicitBuilding.trim();
            if (b.length() <= 20) return b;
        }
        if (normalizedRoom == null || normalizedRoom.isBlank()) return "其他";
        if (normalizedRoom.startsWith("G座") || normalizedRoom.startsWith("g座")) return "G座";
        if (normalizedRoom.contains("羽毛球") || normalizedRoom.contains("体育") || normalizedRoom.contains("操场") || normalizedRoom.contains("田径") || normalizedRoom.contains("网球") || normalizedRoom.contains("篮球")) {
            return "体育场馆";
        }
        Matcher m = BUILDING_PREFIX.matcher(normalizedRoom);
        if (m.find()) {
            String prefix = m.group(1).toUpperCase(Locale.ROOT);
            if (prefix.length() == 1) return prefix + "座";
            return prefix + "楼";
        }
        return "其他";
    }

    private static String normalizeBuildingFilter(String raw) {
        if (raw == null || raw.isBlank() || "ALL".equalsIgnoreCase(raw.trim()) || "全部".equals(raw.trim())) return "";
        return raw.trim();
    }

    private static int compareBuilding(String a, String b) {
        if (Objects.equals(a, b)) return 0;
        if ("其他".equals(a)) return 1;
        if ("其他".equals(b)) return -1;
        if ("体育场馆".equals(a)) return 1;
        if ("体育场馆".equals(b)) return -1;
        return a.compareTo(b);
    }

    private record RoomMeta(String room, String building, Integer seats) {}

    private static JsonNode firstArray(JsonNode node, String... keys) {
        if (node == null || !node.isObject()) return null;
        for (String key : keys) {
            JsonNode child = node.get(key);
            if (child != null && child.isArray()) return child;
        }
        return null;
    }

    private static String firstText(JsonNode node, String... keys) {
        if (node == null || !node.isObject()) return "";
        for (String key : keys) {
            String v = SchoolAcademicParser.text(node, key);
            if (!v.isBlank()) return v;
        }
        return "";
    }

    private static Integer firstInt(JsonNode node, String... keys) {
        if (node == null || !node.isObject()) return null;
        for (String key : keys) {
            JsonNode c = node.get(key);
            if (c != null && c.isNumber()) return c.asInt();
            if (c != null && c.isTextual() && c.asText().trim().matches("\\d+")) return Integer.parseInt(c.asText().trim());
        }
        return null;
    }

    private static int firstIntOrDefault(JsonNode node, int fallback, String... keys) {
        Integer v = firstInt(node, keys);
        return v == null ? fallback : v;
    }
}
