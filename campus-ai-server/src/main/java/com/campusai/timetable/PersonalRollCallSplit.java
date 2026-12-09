package com.campusai.timetable;

import com.campusai.teaching.RollCallSegments;
import com.campusai.teaching.TeachingService;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

/** Reconcile imported long blocks with the authorized two-period attendance records. */
final class PersonalRollCallSplit {
    private PersonalRollCallSplit() {}

    record Expansion(List<UnifiedTimetableService.Entry> entries, int duplicates) {}
    private record Time(Instant start, Instant end) {}
    record Slot(Instant start, Instant end, String name, String room) {
        Slot {
            name = TimetableMatchKey.name(name);
            room = TimetableMatchKey.room(room);
        }

        Slot(LocalDate date, String start, String end, String name, String room) {
            this(instant(date, start), instant(date, end), name, room);
        }

        Slot during(RollCallSegments.Span span) {
            return new Slot(start.atZone(TeachingService.ZONE).toLocalDate(), span.start(), span.end(), name, room);
        }

        List<RollCallSegments.Span> segments(long school) {
            var first = start.atZone(TeachingService.ZONE);
            var last = end.atZone(TeachingService.ZONE);
            if (!first.toLocalDate().equals(last.toLocalDate())) return List.of();
            return RollCallSegments.split(school, first.toLocalTime().toString(), last.toLocalTime().toString());
        }
    }

    record FormalSlot(String id, String classId, String className, long teacherId, String teacher) {
        boolean sameOffering(FormalSlot other) {
            return classId != null && classId.equals(other.classId)
                    && Objects.equals(className, other.className)
                    && teacherId == other.teacherId && teacher.equals(other.teacher);
        }
    }

    static Expansion expand(Collection<UnifiedTimetableService.Entry> copies, List<TeachingService.RollCallWindow> windows,
                            JdbcTemplate db, TeachingService.LessonRelation relation, boolean useBell) {
        if (copies.isEmpty() || !useBell) return new Expansion(new ArrayList<>(copies), 0);
        var groups = new LinkedHashMap<String, List<TeachingService.RollCallWindow>>();
        windows.forEach(window -> groups.computeIfAbsent(window.parentId(), ignored -> new ArrayList<>()).add(window));
        var planned = new LinkedHashMap<UnifiedTimetableService.Entry, List<RollCallSegments.Span>>();
        var unlinked = new LinkedHashMap<UnifiedTimetableService.Entry, List<RollCallSegments.Span>>();
        for (var entry : copies) {
            if (entry.startTime() == null || entry.endTime() == null) continue;
            var spans = RollCallSegments.split(1, entry.startTime(), entry.endTime());
            if (spans.size() < 2) continue;
            long confirmed = groups.values().stream().filter(group -> matchesGroup(entry, spans, group)).limit(2).count();
            if (confirmed == 1) planned.put(entry, spans);
            else if (confirmed == 0) unlinked.put(entry, spans);
        }
        var formal = readFormalSlots(unlinked, db, relation);
        unlinked.forEach((entry, spans) -> {
            var whole = new Slot(entry.date(), entry.startTime(), entry.endTime(), entry.name(), entry.room());
            if (!legacyParts(whole, entry.teacher().strip(), spans, formal).isEmpty()) planned.put(entry, spans);
        });
        var result = new LinkedHashMap<List<Object>, UnifiedTimetableService.Entry>();
        int duplicates = 0;
        for (var entry : copies) {
            var spans = planned.get(entry);
            var rows = spans == null ? List.of(entry) : spans.stream().map(span -> slice(entry, span)).toList();
            for (var row : rows) {
                List<Object> key = Arrays.asList(row.date(), TimetableMatchKey.name(row.name()), TimetableMatchKey.room(row.room()),
                        row.teacher().strip(), row.startTime(), row.endTime(), row.startPeriod(), row.endPeriod(), row.cancelled());
                var previous = result.putIfAbsent(key, row);
                if (previous == null) continue;
                var origins = new LinkedHashSet<>(previous.originIds());
                origins.addAll(row.originIds());
                result.put(key, copy(previous, previous.id(), previous.startTime(), previous.endTime(),
                        previous.startPeriod(), previous.endPeriod(), previous.timeLabel(), List.copyOf(origins)));
                duplicates++;
            }
        }
        return new Expansion(new ArrayList<>(result.values()), duplicates);
    }

    private static boolean matchesGroup(UnifiedTimetableService.Entry entry, List<RollCallSegments.Span> spans,
                                        List<TeachingService.RollCallWindow> group) {
        var whole = time(entry.date(), entry.startTime(), entry.endTime());
        var first = group.get(0);
        return first.originalStart().equals(whole.start) && first.originalEnd().equals(whole.end)
                && sameSubject(entry, first.name(), first.room()) && sameTeacher(entry, first.teacher())
                && spans.stream().map(span -> time(entry.date(), span.start(), span.end())).toList()
                .equals(group.stream().map(window -> new Time(window.start(), window.end())).toList());
    }

    private static Map<Slot, List<FormalSlot>> readFormalSlots(
            Map<UnifiedTimetableService.Entry, List<RollCallSegments.Span>> imports, JdbcTemplate db, TeachingService.LessonRelation relation) {
        if (imports.isEmpty()) return Map.of();
        var wanted = new LinkedHashSet<Time>();
        imports.forEach((entry, spans) -> {
            wanted.add(time(entry.date(), entry.startTime(), entry.endTime()));
            spans.forEach(span -> wanted.add(time(entry.date(), span.start(), span.end())));
        });
        var args = new ArrayList<>(relation.args());
        for (Time time : wanted) Collections.addAll(args, Timestamp.from(time.start), Timestamp.from(time.end));
        var result = new HashMap<Slot, List<FormalSlot>>();
        db.query("SELECT f.starts_at,f.ends_at,f.course_name,f.room,f.id,f.class_id,f.class_name,f.teacher_id,f.teacher_name FROM ("
                + relation.sql() + ") f WHERE (f.starts_at,f.ends_at) IN ("
                + String.join(",", Collections.nCopies(wanted.size(), "(?,?)")) + ")", row -> {
            var slot = new Slot(row.getTimestamp(1).toInstant(), row.getTimestamp(2).toInstant(),
                    row.getString(3), row.getString(4));
            result.computeIfAbsent(slot, key -> new ArrayList<>())
                    .add(new FormalSlot(row.getString(5), row.getString(6), row.getString(7), row.getLong(8), row.getString(9).strip()));
        }, args.toArray());
        return result;
    }

    static List<FormalSlot> legacyParts(Slot whole, String teacher, List<RollCallSegments.Span> spans,
                                        Map<Slot, List<FormalSlot>> formal) {
        if (spans.size() < 2 || formal.containsKey(whole)) return List.of();
        var parts = new ArrayList<FormalSlot>();
        for (var span : spans) {
            var candidates = formal.getOrDefault(whole.during(span), List.of());
            if (candidates.size() != 1) return List.of();
            var slot = candidates.get(0);
            if ((!teacher.isEmpty() && !teacher.equals(slot.teacher()))
                    || (!parts.isEmpty() && !parts.get(0).sameOffering(slot))) return List.of();
            parts.add(slot);
        }
        return parts;
    }

    private static boolean sameSubject(UnifiedTimetableService.Entry entry, String name, String room) {
        return TimetableMatchKey.name(entry.name()).equals(TimetableMatchKey.name(name))
                && TimetableMatchKey.room(entry.room()).equals(TimetableMatchKey.room(room));
    }

    private static boolean sameTeacher(UnifiedTimetableService.Entry entry, String teacher) {
        return entry.teacher().isBlank() || entry.teacher().strip().equals(teacher.strip());
    }

    private static Time time(LocalDate date, String start, String end) {
        return new Time(instant(date, start), instant(date, end));
    }

    private static Instant instant(LocalDate date, String time) {
        return date.atTime(LocalTime.parse(time)).atZone(TeachingService.ZONE).toInstant();
    }

    private static UnifiedTimetableService.Entry slice(UnifiedTimetableService.Entry entry, RollCallSegments.Span span) {
        String id = UUID.nameUUIDFromBytes((entry.id() + ":roll-call:" + span.start()).getBytes(StandardCharsets.UTF_8)).toString();
        var slot = CampusBellSchedule.exact(span.start(), span.end());
        return copy(entry, id, span.start(), span.end(), slot == null ? null : slot.startPeriod(),
                slot == null ? null : slot.endPeriod(), span.start() + "—" + span.end(), entry.originIds());
    }

    private static UnifiedTimetableService.Entry copy(UnifiedTimetableService.Entry entry, String id, String start, String end,
            Integer firstPeriod, Integer lastPeriod, String label, List<String> origins) {
        return new UnifiedTimetableService.Entry(id, null, entry.date(), entry.weekday(), entry.name(), entry.room(), entry.teacher(),
                entry.className(), start, end, firstPeriod, lastPeriod, label, entry.sources(), origins,
                entry.cancelled(), false, false, null, null);
    }
}
