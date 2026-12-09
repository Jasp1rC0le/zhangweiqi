package com.campusai.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;
import com.campusai.teaching.AttendanceCorrectionService;
import com.campusai.teaching.AttendanceRegisterService;
import com.campusai.teaching.TeachingService;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@Timeout(30)
class AttendanceLeaveLifecycleTest {
    private TeachingAnalyticsHttpTest fixture;
    private AttendanceCorrectionService service;

    @BeforeEach void setup() throws Exception {
        fixture=new TeachingAnalyticsHttpTest();
        fixture.setup();
        fixture.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN leave_type VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED'");
        fixture.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN parent_leave_id VARCHAR(36)");
        service=fixture.context.getBean(AttendanceCorrectionService.class);
    }

    @AfterEach void close() throws Exception {
        if(fixture!=null)fixture.close();
    }

    private String id(){return UUID.randomUUID().toString();}
    private int revision(String lesson){return fixture.teaching.detailPage(2,"TEACHER",lesson,0,50,"").detail().lesson().revision();}
    private TeachingService.Entry entry(String lesson){
        return fixture.teaching.detailPage(2,"TEACHER",lesson,0,50,"").detail().entries().stream()
                .filter(row->row.studentId().equals(fixture.own)).findFirst().orElseThrow();
    }
    private AttendanceCorrectionService.Item apply(String lesson){
        return service.request(4,lesson,new AttendanceCorrectionService.Request(id(),revision(lesson),"EXCUSED","合成请假","LEAVE","SICK"),LeaveEvidenceFixtures.files());
    }
    private MockHttpServletRequestBuilder postAction(String lesson,String id,String operation){
        return post("/api/teaching/lessons/{lesson}/corrections/{id}/{operation}",lesson,id,operation).header("Origin","http://localhost:5173");
    }

    @Test void aPendingOrdinaryLeaveCanBeConvertedOnceUsingTheSamePrivateEvidence() {
        String lesson=fixture.lesson;
        var original=apply(lesson);
        var accepted=new AttendanceCorrectionService.ConvertToAppeal(id(),revision(lesson));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.convertToAppeal(4,lesson,original.id(),accepted)).getStatusCode().value());
        var end=fixture.teaching.detailPage(2,"TEACHER",lesson,0,50,"").detail().lesson().endsAt();
        fixture.now.set(end);
        fixture.set(lesson,fixture.own,"ABSENT");
        var offered=service.inbox(4,"STUDENT","PENDING",0,20).items().get(0);
        assertTrue(offered.expiredOrdinaryLeave());assertTrue(offered.canConvertToAppeal());
        var counselorRow=service.inbox(6,"COUNSELOR","PENDING",0,20).items().get(0);
        assertFalse(counselorRow.canConvertToAppeal());
        assertFalse(counselorRow.canReview());assertTrue(counselorRow.canReject());
        assertThrows(ResponseStatusException.class,()->service.convertToAppeal(5,lesson,original.id(),accepted));
        var stale=new AttendanceCorrectionService.ConvertToAppeal(id(),revision(lesson)+1);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.convertToAppeal(4,lesson,original.id(),stale)).getStatusCode().value());
        assertEquals("PENDING",service.receipt(4,lesson,"STUDENT",original.id()).status());
        var appeal=service.convertToAppeal(4,lesson,original.id(),accepted);
        assertEquals(original.id(),appeal.appealFrom());assertNull(appeal.cancellationParent());
        assertEquals("ABSENT",appeal.oldStatus());assertEquals("ABSENT",entry(lesson).status());
        assertEquals(appeal.id(),service.convertToAppeal(4,lesson,original.id(),accepted).id());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.convertToAppeal(4,lesson,original.id(),
                new AttendanceCorrectionService.ConvertToAppeal(id(),revision(lesson)))).getStatusCode().value());
        assertEquals("WITHDRAWN",service.receipt(4,lesson,"STUDENT",original.id()).status());
        assertEquals(1,service.inbox(4,"STUDENT","PENDING",0,20).pendingTotal());
        var files=service.listAttachments(4,lesson,"STUDENT",original.id());
        assertFalse(files.isEmpty());assertEquals(files,service.listAttachments(6,lesson,"COUNSELOR",appeal.id()));
        assertArrayEquals(service.downloadAttachment(4,lesson,"STUDENT",original.id(),files.get(0).id()).content(),
                service.downloadAttachment(6,lesson,"COUNSELOR",appeal.id(),files.get(0).id()).content());
        assertThrows(ResponseStatusException.class,()->service.listAttachments(2,lesson,"TEACHER",appeal.id()));
        assertTrue(service.reviewPreview(6,lesson,"COUNSELOR",appeal.id()).canReview());
        var approved=service.review(6,lesson,appeal.id(),new AttendanceCorrectionService.Review(revision(lesson),true,"核对原件","COUNSELOR"));
        assertEquals("APPROVED",approved.status());assertTrue(entry(lesson).leaveApproved());
        assertEquals("APPROVED",service.convertToAppeal(4,lesson,original.id(),accepted).status());
    }

    @Test void conversionRollsBackTheOriginalIfTheNewAppealCannotBeSaved() {
        String lesson=fixture.lesson;var original=apply(lesson);
        fixture.now.set(fixture.teaching.detailPage(2,"TEACHER",lesson,0,50,"").detail().lesson().endsAt());
        var attempt=new AttendanceCorrectionService.ConvertToAppeal(id(),revision(lesson));
        fixture.db.execute("ALTER TABLE teaching_attendance_requests ADD CONSTRAINT fixture_failure CHECK(id<>'"+attempt.requestId()+"')");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                ()->service.convertToAppeal(4,lesson,original.id(),attempt));
        assertEquals("PENDING",service.receipt(4,lesson,"STUDENT",original.id()).status());
        assertEquals(1,service.inbox(4,"STUDENT","PENDING",0,20).pendingTotal());
        assertEquals(0,fixture.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_requests WHERE id=?",Integer.class,attempt.requestId()));
    }

    @Test void aClosedCourseAppealIsEvidenceBackedAndOnlyTheAssignedCounselorCanApprove() {
        String lesson=fixture.lesson;
        fixture.now.set(fixture.teaching.detailPage(2,"TEACHER",lesson,0,50,"").detail().lesson().endsAt().plusSeconds(1));
        fixture.set(lesson,fixture.own,"ABSENT");
        var request=new AttendanceCorrectionService.Request(id(),revision(lesson),"EXCUSED","补交事假证明","LEAVE_APPEAL","PERSONAL");
        assertEquals(400,assertThrows(ResponseStatusException.class,()->service.request(4,lesson,request)).getStatusCode().value());
        var pending=service.request(4,lesson,request,LeaveEvidenceFixtures.files());
        assertEquals("ABSENT",entry(lesson).status());
        assertEquals(pending.id(),service.request(4,lesson,request,LeaveEvidenceFixtures.files()).id());
        assertTrue(service.reviewPreview(6,lesson,"COUNSELOR",pending.id()).canReview());
        assertTrue(service.inbox(6,"COUNSELOR","PENDING",0,20,"PERSONAL","LEAVE",null,null,"").items().stream()
                .anyMatch(item->item.request().id().equals(pending.id())&&item.canReview()));
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.review(2,lesson,pending.id(),
                new AttendanceCorrectionService.Review(revision(lesson),true,"教师","TEACHER"))).getStatusCode().value());
        var decision=new AttendanceCorrectionService.Review(revision(lesson),true,"证明已核对","COUNSELOR");
        assertEquals("APPROVED",service.review(6,lesson,pending.id(),decision).status());
        assertEquals("APPROVED",service.review(6,lesson,pending.id(),decision).status());
        assertTrue(entry(lesson).leaveApproved());
        assertEquals("EXCUSED",entry(lesson).status());
        assertEquals("",service.receipt(2,lesson,"TEACHER",pending.id()).reason());
        assertEquals(1,fixture.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND student_id=? AND old_status='ABSENT' AND new_status='EXCUSED'",Integer.class,lesson,fixture.own));
    }

    @Test void anAppealDoesNotOverrideAChangedMarkAndRejectionPreservesTheLatestRecord() {
        String lesson=fixture.lesson;
        fixture.now.set(fixture.teaching.detailPage(2,"TEACHER",lesson,0,50,"").detail().lesson().endsAt());
        fixture.set(lesson,fixture.own,"ABSENT");
        var request=new AttendanceCorrectionService.Request(id(),revision(lesson),"EXCUSED","补交病假证明","LEAVE_APPEAL","SICK");
        var pending=service.request(4,lesson,request,LeaveEvidenceFixtures.files());
        fixture.set(lesson,fixture.own,"LATE");
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.review(6,lesson,pending.id(),
                new AttendanceCorrectionService.Review(revision(lesson),true,"状态已变","COUNSELOR"))).getStatusCode().value());
        assertEquals("REJECTED",service.review(6,lesson,pending.id(),new AttendanceCorrectionService.Review(
                revision(lesson),false,"请按最新记录核对","COUNSELOR")).status());
        assertEquals("LATE",entry(lesson).status());
    }

    @Test void studentWithdrawsOnlyOwnPendingLeaveAndCanSubmitAgain() throws Exception {
        String lesson=fixture.future;
        var applied=apply(lesson);
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.withdraw(2,lesson,applied.id())).getStatusCode().value());
        assertThrows(ResponseStatusException.class,()->service.withdraw(5,lesson,applied.id()));
        var withdrawn=fixture.send(4,postAction(lesson,applied.id(),"withdraw"),200);
        assertEquals("WITHDRAWN",withdrawn.get("status").asText());
        assertEquals("WITHDRAWN",service.withdraw(4,lesson,applied.id()).status());
        assertEquals("UNKNOWN",entry(lesson).status());
        assertEquals("PENDING",apply(lesson).status());
        assertEquals(1,service.inbox(6,"COUNSELOR","PENDING",0,20,"ALL","LEAVE",null,null,"").pendingTotal());
    }

    @Test void approvedCancellationReopensOnlyThisStudentAndKeepsBothDecisions() throws Exception {
        String lesson=fixture.lesson;
        var original=apply(lesson);
        service.review(6,lesson,original.id(),new AttendanceCorrectionService.Review(revision(lesson),true,"同意请假","COUNSELOR"));
        assertTrue(entry(lesson).leaveApproved());
        assertEquals("EXCUSED",entry(lesson).status());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.withdraw(4,lesson,original.id())).getStatusCode().value());
        var payload=new AttendanceCorrectionService.CancelLeave(id(),"可以按时到课");
        var response=fixture.send(4,postAction(lesson,original.id(),"cancel-leave").contentType("application/json")
                .content(fixture.json.writeValueAsString(payload)),200);
        assertEquals(original.id(),response.get("parentLeaveId").asText());
        assertEquals("PENDING",response.get("status").asText());
        assertEquals(payload.requestId(),service.cancelLeave(4,lesson,original.id(),payload).id());
        assertTrue(entry(lesson).leaveApproved());
        assertFalse(service.inbox(2,"TEACHER","ALL",0,20,"ALL","LEAVE_CANCEL",null,null,"").items().get(0).canReview());
        var queue=service.inbox(6,"COUNSELOR","PENDING",0,20,"SICK","LEAVE_CANCEL",
                LocalDate.of(2026,11,4),LocalDate.of(2026,11,4),"合成甲");
        assertEquals(1,queue.total());
        assertTrue(queue.items().get(0).canReview());
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.review(2,lesson,payload.requestId(),
                new AttendanceCorrectionService.Review(revision(lesson),true,"代销假","TEACHER"))).getStatusCode().value());

        fixture.db.update("UPDATE teaching_lessons SET finalized=TRUE WHERE id=?",lesson);
        int current=revision(lesson);
        var review=new AttendanceCorrectionService.Review(current,true,"同意销假","COUNSELOR");
        var finished=service.review(6,lesson,payload.requestId(),review);
        assertEquals("APPROVED",finished.status());
        assertEquals("CANCELLED",service.receipt(4,lesson,"STUDENT",original.id()).status());
        assertEquals("同意请假",service.receipt(4,lesson,"STUDENT",original.id()).response());
        assertEquals("UNKNOWN",entry(lesson).status());
        assertFalse(entry(lesson).leaveApproved());
        assertFalse(fixture.teaching.detailPage(2,"TEACHER",lesson,0,50,"").detail().lesson().finalized());
        assertEquals(finished,service.review(6,lesson,payload.requestId(),review));
        assertEquals(current+1,revision(lesson));
        assertEquals(1,fixture.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND student_id=? AND old_status='EXCUSED' AND new_status='UNKNOWN'",
                Integer.class,lesson,fixture.own));
        var register=new AttendanceRegisterService(fixture.db,fixture.teaching,fixture.clock);
        var day=LocalDate.of(2026,11,4);
        var filters=new AttendanceRegisterService.Filter("STUDENT",day,day,"","","",List.of(),"ALL","ALL","",true);
        assertEquals(0,register.leaveRequests(4,filters,"ALL").get("rowTotal"));
    }

    @Test void staleReviewAndRejectionLeaveOriginalApprovalIntact(){
        String lesson=fixture.future;
        var original=apply(lesson);
        service.review(6,lesson,original.id(),new AttendanceCorrectionService.Review(revision(lesson),true,"同意请假","COUNSELOR"));
        var request=service.cancelLeave(4,lesson,original.id(),new AttendanceCorrectionService.CancelLeave(id(),"想撤销已获批请假"));
        assertEquals(409,assertThrows(ResponseStatusException.class,()->service.review(6,lesson,request.id(),
                new AttendanceCorrectionService.Review(revision(lesson)-1,true,"旧课次","COUNSELOR"))).getStatusCode().value());
        service.review(6,lesson,request.id(),new AttendanceCorrectionService.Review(revision(lesson),false,"先核实","COUNSELOR"));
        assertEquals("APPROVED",service.receipt(4,lesson,"STUDENT",original.id()).status());
        assertTrue(entry(lesson).leaveApproved());
        assertEquals("PENDING",service.cancelLeave(4,lesson,original.id(),new AttendanceCorrectionService.CancelLeave(id(),"已核实可到课")).status());
    }

    @Test void crossProgramLeaveFollowsCurrentMainClassThroughInboxEvidenceAndApproval(){
        String lesson=fixture.future;
        fixture.db.update("UPDATE teaching_identities SET requested_role='COUNSELOR',status='APPROVED' WHERE user_id=8");
        fixture.db.update("INSERT INTO teaching_grants VALUES(1,8,'COUNSELOR',?)",fixture.classB);
        fixture.db.update("UPDATE teaching_attendance_scopes SET admin_class_id=? WHERE lesson_id=? AND student_id=?",
                fixture.classB,lesson,fixture.own);

        var submitted=apply(lesson);
        assertEquals(submitted.id(),service.inbox(6,"COUNSELOR","PENDING",0,20).items().get(0).request().id());
        assertEquals("合成甲班",service.reviewPreview(6,lesson,"COUNSELOR",submitted.id()).className());
        assertEquals(1,service.listAttachments(6,lesson,"COUNSELOR",submitted.id()).size());
        assertEquals(1,service.page(6,lesson,"COUNSELOR","PENDING",0,20).total());
        assertEquals(0,service.inbox(8,"COUNSELOR","PENDING",0,20).total());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->service.review(8,lesson,submitted.id(),
                new AttendanceCorrectionService.Review(revision(lesson),true,"错误辅导员","COUNSELOR"))).getStatusCode().value());

        fixture.db.update("UPDATE teaching_students SET class_id=? WHERE id=?",fixture.classB,fixture.own);
        fixture.db.update("UPDATE teaching_attendance_scopes SET admin_class_id=? WHERE lesson_id=? AND student_id=?",
                fixture.classA,lesson,fixture.own);
        assertEquals(0,service.inbox(6,"COUNSELOR","PENDING",0,20).total());
        assertEquals(404,assertThrows(ResponseStatusException.class,()->service.listAttachments(6,lesson,"COUNSELOR",submitted.id())).getStatusCode().value());
        assertEquals("合成乙班",service.reviewPreview(8,lesson,"COUNSELOR",submitted.id()).className());
        assertEquals("APPROVED",service.review(8,lesson,submitted.id(),
                new AttendanceCorrectionService.Review(revision(lesson),true,"当前辅导员审批","COUNSELOR")).status());
        assertEquals("EXCUSED",entry(lesson).status());
        assertEquals(fixture.classA,fixture.db.queryForObject("SELECT admin_class_id FROM teaching_attendance_scopes WHERE lesson_id=? AND student_id=?",
                String.class,lesson,fixture.own));
    }
}
