package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Carries a dated application onto newly published lessons, inside the schedule transaction. */
final class DayLeaveProjection {
    private DayLeaveProjection() {}
    record Cancellation(String applicationId,long schoolId,String studentId,long requesterId,String reason,String leaveType) {
        static Cancellation from(Map<String,Object> row) {
            return new Cancellation((String)row.get("id"),((Number)row.get("school_id")).longValue(),
                    (String)row.get("student_id"),((Number)row.get("requester_id")).longValue(),
                    (String)row.get("reason"),(String)row.get("leave_type"));
        }
    }

    private static String requestId(String application,String lesson) {
        return UUID.nameUUIDFromBytes((application+":"+lesson).getBytes(StandardCharsets.UTF_8)).toString();
    }

    static void linkCancellation(JdbcTemplate db,Cancellation cancellation,String lesson,String approvedRequest,
                                 int revision,Instant now) {
        if(db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests WHERE school_id=? AND lesson_id=? AND student_id=? AND pending_slot=1",
                Integer.class,cancellation.schoolId(),lesson,cancellation.studentId())>0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"覆盖课程已有待处理申请，请先核对");
        String request=requestId(cancellation.applicationId(),lesson);
        db.update("""
                INSERT INTO teaching_attendance_requests(id,school_id,lesson_id,student_id,requester_id,observed_revision,
                    old_status,requested_status,reason,created_at,request_kind,leave_type,parent_leave_id)
                VALUES(?,?,?,?,?,?,'EXCUSED','UNKNOWN',?,?,'LEAVE_CANCEL',?,?)
                """,request,cancellation.schoolId(),lesson,cancellation.studentId(),cancellation.requesterId(),
                revision,cancellation.reason(),Timestamp.from(now),cancellation.leaveType(),approvedRequest);
        db.update("INSERT INTO teaching_day_leave_lessons(application_id,lesson_id,request_id) VALUES(?,?,?)",
                cancellation.applicationId(),lesson,request);
    }

    private static Cancellation pendingCancellation(JdbcTemplate db,long school,String student,Map<String,Object> original) {
        var rows=db.queryForList("""
                SELECT id,school_id,student_id,requester_id,reason,leave_type
                  FROM teaching_day_leave_applications
                 WHERE school_id=? AND student_id=? AND parent_id=? AND requester_id=?
                   AND request_kind='LEAVE_CANCEL' AND status='PENDING'
                 LIMIT 2 FOR UPDATE
                """,school,student,original.get("id"),original.get("requester_id"));
        if(rows.size()>1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"同一请假有多份待审批销假，请先核对");
        return rows.isEmpty()?null:Cancellation.from(rows.get(0));
    }

    static void sync(JdbcTemplate db,Clock clock,long school,String course){
        if(!DatabaseTables.exists(db,"teaching_day_leave_applications")||!DatabaseTables.exists(db,"teaching_attendance_scopes"))return;
        Timestamp now = Timestamp.from(clock.instant());
        var rows = db.queryForList("""
                SELECT d.id,d.student_id,d.from_date,d.to_date,l.id AS lesson_id,l.starts_at,
                       closed_request.id AS closed_request_id
                  FROM teaching_day_leave_applications d
                  JOIN teaching_attendance a ON a.student_id=d.student_id
                  JOIN teaching_lessons l ON l.id=a.lesson_id AND l.school_id=d.school_id
                  JOIN teaching_attendance_scopes s
                    ON s.lesson_id=l.id AND s.student_id=d.student_id AND s.school_id=d.school_id AND s.withdrawn=FALSE
                  LEFT JOIN teaching_day_leave_lessons x ON x.application_id=d.id AND x.lesson_id=l.id
                  LEFT JOIN teaching_attendance_requests closed_request
                    ON closed_request.id=x.request_id AND closed_request.school_id=d.school_id
                       AND closed_request.lesson_id=l.id AND closed_request.student_id=d.student_id
                       AND closed_request.request_kind='LEAVE' AND closed_request.status='CLOSED'
                 WHERE d.school_id=? AND l.course_id=? AND d.request_kind='LEAVE' AND d.status IN ('PENDING','APPROVED')
                   AND l.cancelled=FALSE AND l.ends_at>?
                   AND (x.request_id IS NULL OR (closed_request.id IS NOT NULL AND l.starts_at>?))
                 ORDER BY d.id,l.id
                """, school, course, now, now);
        for (var row : rows) {
            var date = ((Timestamp) row.get("starts_at")).toInstant().atZone(TeachingService.ZONE).toLocalDate();
            if (date.isBefore(((java.sql.Date) row.get("from_date")).toLocalDate())
                    || date.isAfter(((java.sql.Date) row.get("to_date")).toLocalDate())) continue;

            String application = (String) row.get("id");
            String lesson = (String) row.get("lesson_id");
            String student = (String) row.get("student_id");
            var master = db.queryForMap("SELECT * FROM teaching_day_leave_applications WHERE id=? FOR UPDATE",application);
            if (!Set.of("PENDING","APPROVED").contains(master.get("status"))) continue;

            var current = db.queryForMap("""
                    SELECT l.revision,a.status FROM teaching_lessons l
                    JOIN teaching_attendance a ON a.lesson_id=l.id
                    WHERE l.id=? AND a.student_id=? FOR UPDATE
                    """, lesson, student);
            if (!"UNKNOWN".equals(current.get("status")) || db.queryForObject("""
                    SELECT COUNT(*) FROM teaching_attendance_requests
                    WHERE lesson_id=? AND student_id=? AND (pending_slot=1 OR (request_kind IN ('LEAVE','LEAVE_APPEAL') AND status='APPROVED'))
                    """, Integer.class, lesson, student) > 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT,"新课程与已有请假或考勤冲突，请先核对；本次排课未保存");

            int revision = ((Number) current.get("revision")).intValue();
            boolean approved = "APPROVED".equals(master.get("status"));
            String status = approved ? "APPROVED" : "PENDING";
            Integer pendingSlot = approved ? null : 1;
            Object reviewer = approved ? master.get("reviewer_id") : null;
            Object response = approved ? master.get("response") : "";
            Timestamp projectedAt = Timestamp.from(clock.instant());
            Timestamp reviewedAt = approved ? projectedAt : null;
            String request = (String) row.get("closed_request_id");
            boolean rejoined = request != null;
            if (rejoined) {
                // The date-range application remains active after the roster exit closes this lesson.
                int restored = db.update("""
                        UPDATE teaching_attendance_requests
                           SET observed_revision=?,old_status='UNKNOWN',status=?,pending_slot=?,
                               reviewer_id=?,response=?,reviewed_at=?
                         WHERE id=? AND status='CLOSED'
                        """, revision, status, pendingSlot, reviewer, response, reviewedAt, request);
                if (restored != 1)
                    throw new ResponseStatusException(HttpStatus.CONFLICT,"请假记录已更新，请刷新后重试");
            } else {
                request = requestId(application,lesson);
                db.update("""
                        INSERT INTO teaching_attendance_requests(id,school_id,lesson_id,student_id,requester_id,observed_revision,
                            old_status,requested_status,reason,created_at,request_kind,leave_type,status,pending_slot,
                            reviewer_id,response,reviewed_at)
                        VALUES(?,?,?,?,?,?,'UNKNOWN','EXCUSED',?,?,'LEAVE',?,?,?,?,?,?)
                        """, request, school, lesson, student, master.get("requester_id"), revision, master.get("reason"),
                        projectedAt, master.get("leave_type"), status, pendingSlot, reviewer, response, reviewedAt);
                db.update("INSERT INTO teaching_day_leave_lessons(application_id,lesson_id,request_id) VALUES(?,?,?)",
                        application, lesson, request);
            }
            if (!approved) continue;

            db.update("UPDATE teaching_attendance SET status='EXCUSED'"+AttendancePeriods.clear(db)
                    +AttendanceCheckInOrigin.clear(db)+OfflineLeaveState.clear(db)+BulkWriteToken.clear(db)+" WHERE lesson_id=? AND student_id=?", lesson, student);
            String audit = rejoined ? "日期请假自动同步恢复选课" : "日期请假自动同步新增课程";
            db.update("INSERT INTO teaching_attendance_audit VALUES(?,?,?,?,?,'UNKNOWN','EXCUSED',?,?)",
                    UUID.randomUUID().toString(), school, lesson, student, reviewer, audit+" · "+application, projectedAt);
            db.update("UPDATE teaching_lessons SET revision=revision+1,finalized=FALSE WHERE id=?",lesson);
            CheckInRoundStore.closeIfNoPending(db, school, lesson, true, projectedAt.toInstant());
            var cancellation = pendingCancellation(db,school,student,master);
            if (cancellation != null) linkCancellation(db,cancellation,lesson,request,revision+1,projectedAt.toInstant());
        }
    }
}
