-- Repair only pending requests whose original lesson or enrollment is already inactive.
START TRANSACTION;
UPDATE teaching_attendance_requests req
JOIN teaching_lessons lesson ON lesson.id=req.lesson_id AND lesson.school_id=req.school_id
LEFT JOIN teaching_attendance_scopes member ON member.lesson_id=req.lesson_id
    AND member.school_id=req.school_id AND member.student_id=req.student_id
SET req.status='CLOSED',req.pending_slot=NULL,req.reviewed_at=CURRENT_TIMESTAMP,
    req.response=CASE WHEN lesson.cancelled=TRUE
        THEN '原课程已取消或调课，申请已关闭。请核对最新课表。'
        ELSE '已退出本课程，原申请已关闭。' END
WHERE req.status='PENDING' AND (lesson.cancelled=TRUE OR member.withdrawn=TRUE);
COMMIT;
