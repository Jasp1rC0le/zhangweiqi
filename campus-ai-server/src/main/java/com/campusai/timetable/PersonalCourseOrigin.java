package com.campusai.timetable;

import com.campusai.teaching.RollCallSegments;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Resolve a calendar occurrence against the same account's saved terms, before roll-call splitting. */
final class PersonalCourseOrigin {
    private PersonalCourseOrigin() {}

    record Slot(String startTime, String endTime, Integer startPeriod, Integer endPeriod) {}
    record Match(String originId, LocalDate firstMonday, int revision, CourseScheduleService.Course course,
                 Slot whole, List<Slot> parts) {}

    static String id(long owner, int revision, LocalDate date, CourseScheduleService.Course course) {
        String key = owner + ":" + revision + ":" + date + ":" + course;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    static List<Match> resolve(long owner, LocalDate date, String rawIds, List<CourseScheduleService.Snapshot> terms,
                               boolean hasHistory, boolean useBell) {
        if (date == null || date.getYear()<2000 || date.getYear()>2100 || rawIds==null || rawIds.isBlank() || rawIds.length()>120*37)
            throw invalid();
        var ids = new HashSet<String>();
        for (String value : rawIds.split(",",-1)) {
            try {
                if (!UUID.fromString(value).toString().equals(value)) throw invalid();
            } catch (IllegalArgumentException badId) { throw invalid(); }
            ids.add(value);
        }
        if (terms.isEmpty()) return List.of();
        LocalDate monday = date.minusDays(date.getDayOfWeek().getValue()-1);
        var visible = hasHistory ? CourseScheduleService.savedWeek(terms,monday).schedule() : terms.get(0);
        if (visible==null) return List.of();
        var matches = new ArrayList<Match>();
        for (var term : terms) {
            long week = Math.floorDiv(ChronoUnit.DAYS.between(term.firstMonday(),date),7)+1;
            if (week<1 || week>30) continue;
            for (var course : term.courses()) {
                if (course.weekday()!=date.getDayOfWeek().getValue() || !course.weeks().contains((int)week)) continue;
                String id = id(owner,visible.revision(),date,hasHistory ? CourseScheduleService.calendarCourse(course) : course);
                if (!ids.contains(id)) continue;
                var bell = useBell ? CampusBellSchedule.span(course.startPeriod(),course.endPeriod()) : null;
                var whole = new Slot(bell==null ? course.startTime() : bell.start(),
                        bell==null ? course.endTime() : bell.end(),course.startPeriod(),course.endPeriod());
                matches.add(new Match(id,term.firstMonday(),term.revision(),course,whole,parts(whole,useBell)));
            }
        }
        return List.copyOf(matches);
    }

    private static List<Slot> parts(Slot whole, boolean useBell) {
        if (!useBell || whole.startTime()==null || whole.endTime()==null) return List.of();
        // PersonalRollCallSplit uses this same school bell segmentation when it expands a personal block.
        var spans = RollCallSegments.split(1,whole.startTime(),whole.endTime());
        if (spans.size()<2) return List.of();
        var slots = new ArrayList<Slot>();
        for (var span : spans) {
            var bell = CampusBellSchedule.exact(span.start(),span.end());
            slots.add(new Slot(span.start(),span.end(),bell==null?null:bell.startPeriod(),bell==null?null:bell.endPeriod()));
        }
        return List.copyOf(slots);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"个人课表来源或日期无效，请从本人的课表打开课程");
    }
}
