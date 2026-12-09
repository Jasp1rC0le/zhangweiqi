package com.campusai.controller;

import com.campusai.teaching.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import com.campusai.ai.client.AiModelClient;
import com.campusai.ai.model.AiModelResult;
import com.campusai.ai.usage.AiUsageRecorder;
import com.campusai.mapper.UserMapper;
import com.campusai.user.entity.User;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@Timeout(40)
class DayLeaveWorkflowTest {
    TeachingAnalyticsHttpTest f;DayLeaveService service;
    @BeforeEach void setup()throws Exception{
        f=new TeachingAnalyticsHttpTest();f.setup();
        f.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN leave_type VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED'");
        f.db.execute("ALTER TABLE teaching_attendance_requests ADD COLUMN parent_leave_id VARCHAR(36)");
        f.db.execute("ALTER TABLE teaching_attendance ADD COLUMN absence_periods INT");
        for(String file:List.of("2026-11-13-day-leave-applications.sql","2026-11-13-roll-call-segments.sql"))
            for(String sql:Files.readString(Path.of("../deploy/migrations/"+file)).split(";"))if(!sql.isBlank())f.db.execute(sql);
        service=f.context.getBean(DayLeaveService.class);
    }
    @AfterEach void close()throws Exception{if(f!=null)f.close();}
    String uuid(){return UUID.randomUUID().toString();}
    DayLeaveService.Application apply(String from,String to){
        var a=LocalDate.parse(from);var b=LocalDate.parse(to);var p=service.preview(4,a,b);
        return service.submit(4,new DayLeaveService.Draft(uuid(),a,b,"SICK","合成病假",p.fingerprint()),LeaveEvidenceFixtures.files());
    }
    int status(Runnable action){return assertThrows(ResponseStatusException.class,action::run).getStatusCode().value();}
    String attendance(String lesson){return f.db.queryForObject("SELECT status FROM teaching_attendance WHERE lesson_id=? AND student_id=?",String.class,lesson,f.own);}
    void moveApplicantAndGrantReview(String role, String scope) {
        f.db.update("INSERT INTO teaching_identities VALUES(?,?,?,?,?,0,'合成审批授权',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                uuid(),1,8,role,"APPROVED");
        f.db.update("INSERT INTO teaching_grants VALUES(1,8,?,?)",role,scope);
        f.db.update("UPDATE teaching_students SET class_id=? WHERE id=?",f.classB,f.own);
    }
    @Test void transferredApplicantUsesTheCurrentCounselorForReviewAndEvidence() {
        var request=apply("2026-11-11","2026-11-11");
        var evidence=service.listAttachments(6,"COUNSELOR",request.id()).get(0);
        moveApplicantAndGrantReview("COUNSELOR",f.classB);

        assertEquals(0,service.page(6,"COUNSELOR","PENDING",0).total());
        assertEquals(404,status(()->service.downloadAttachment(6,"COUNSELOR",request.id(),evidence.id())));
        assertEquals("合成乙班",service.page(8,"COUNSELOR","PENDING",0).items().get(0).className());
        assertEquals(evidence.id(),service.listAttachments(8,"COUNSELOR",request.id()).get(0).id());
        assertEquals("合成甲班",service.receipt(4,"STUDENT",request.id()).className());
        var decision=new DayLeaveService.Decision(0,true,"现主专业审批","COUNSELOR");
        assertEquals(404,status(()->service.review(6,request.id(),decision)));
        var approved=service.review(8,request.id(),decision);
        assertEquals("APPROVED",approved.status());
        assertEquals(1,approved.synchronizedLessons());
        assertEquals("EXCUSED",attendance(f.future));
        assertEquals(f.classA,f.db.queryForObject("SELECT admin_class_id FROM teaching_attendance_scopes WHERE lesson_id=? AND student_id=?",
                String.class,f.future,f.own));
        assertEquals(f.classA,f.db.queryForObject("SELECT class_id FROM teaching_day_leave_applications WHERE id=?",String.class,request.id()));
    }
    @Test void longLeaveFollowsTheCurrentCollegeAndKeepsTheOriginalApprovalRole() {
        var request=apply("2026-11-08","2026-11-11");
        moveApplicantAndGrantReview("SECRETARY","合成乙学院");
        var decision=new DayLeaveService.Decision(0,true,"现学院审批","SECRETARY");
        assertEquals(404,status(()->service.review(7,request.id(),decision)));
        assertEquals("SECRETARY",service.receipt(8,"SECRETARY",request.id()).approvalRole());
        assertEquals("APPROVED",service.review(8,request.id(),decision).status());
        assertEquals("EXCUSED",attendance(f.future));
    }
    @Test void transferredDateLeaveCoversNewCoursesAndUsesTheCurrentScopeInTheRegister() {
        var request=apply("2026-11-05","2026-11-05");
        moveApplicantAndGrantReview("COUNSELOR",f.classB);
        LocalDate date=LocalDate.parse("2026-11-05");
        var register=new AttendanceRegisterService(f.db,f.teaching,f.clock);
        var filter=new AttendanceRegisterService.Filter("COUNSELOR",date,date,null,"","",List.of(),"ALL","ALL","",true);
        assertEquals(0,register.leaveRequests(6,filter,"PENDING").get("rowTotal"));
        assertEquals(1,register.leaveRequests(8,filter,"PENDING").get("rowTotal"));

        String course=uuid();
        f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classB,2L,
                "合成转入后发布课程","合成学期",LocalDate.of(2026,9,7),4,"08:30","10:05",List.of(9),"合成教室"),
                "合成乙班选课",List.of(f.own)));
        String published=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,course);
        assertEquals(1,service.receipt(8,"COUNSELOR",request.id()).lessons());
        assertEquals("UNKNOWN",attendance(published));
        assertEquals(0,register.leaveRequests(6,filter,"PENDING").get("rowTotal"));
        assertEquals(1,register.leaveRequests(8,filter,"PENDING").get("rowTotal"));
        assertEquals("APPROVED",service.review(8,request.id(),new DayLeaveService.Decision(0,true,"统一审批","COUNSELOR")).status());
        assertEquals("EXCUSED",attendance(published));
    }
    @Test void pendingOldRosterDoesNotBlockApprovalOrCancellationAfterATransfer() {
        var request=apply("2026-11-11","2026-11-11");
        moveApplicantAndGrantReview("COUNSELOR",f.classB);
        f.db.update("UPDATE teaching_attendance_scopes SET withdrawn=TRUE WHERE lesson_id=? AND student_id=?",f.future,f.own);

        assertTrue(service.receipt(8,"COUNSELOR",request.id()).canApprove());
        var decision=new DayLeaveService.Decision(0,true,"同意转班后的请假","COUNSELOR");
        var approved=service.review(8,request.id(),decision);
        assertEquals(1,approved.closedLessons());
        assertEquals(0,approved.synchronizedLessons());
        assertEquals("UNKNOWN",attendance(f.future));

        String course=uuid();
        f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classB,2L,
                "合成转班后课程","合成学期",LocalDate.of(2026,9,7),3,"10:20","11:55",List.of(10),"合成教室"),
                "合成乙班",List.of(f.own)));
        String published=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,course);
        assertEquals("EXCUSED",attendance(published));
        assertEquals(1,service.receipt(8,"COUNSELOR",request.id()).synchronizedLessons());
        var cancellation=service.cancel(4,request.id(),new DayLeaveService.Cancel(uuid(),"正常返校"));
        assertEquals(1,cancellation.lessons());
        assertEquals("APPROVED",service.review(8,cancellation.id(),
                new DayLeaveService.Decision(0,true,"同意销假","COUNSELOR")).status());
        assertEquals("CANCELLED",service.receipt(4,"STUDENT",request.id()).status());
        assertEquals("UNKNOWN",attendance(published));
    }
    @Test void multipartDayLeaveRequiresEvidenceAndOnlyItsReviewerCanReadIt() throws Exception {
        var date=LocalDate.parse("2026-11-11");
        var preview=service.preview(4,date,date);
        var input=new DayLeaveService.Draft(uuid(),date,date,"SICK","合成材料",preview.fingerprint());
        assertEquals(400,status(()->service.submit(4,input)));
        assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_applications",Integer.class));
        String endpoint="/api/teaching/leave-applications";
        String application=f.json.writeValueAsString(input);
        var created=f.send(4,multipart(endpoint).file(LeaveEvidenceFixtures.png()).param("application",application),200);
        assertEquals(input.requestId(),created.get("id").asText());
        assertEquals(input.requestId(),service.submit(4,input,LeaveEvidenceFixtures.files()).id());
        var changed=new org.springframework.mock.web.MockMultipartFile("files","另一文件.png","image/png",LeaveEvidenceFixtures.png().getBytes());
        assertEquals(409,status(()->service.submit(4,input,List.of(changed))));
        var file=service.listAttachments(6,"COUNSELOR",input.requestId()).get(0);
        assertEquals("合成证明.png",file.name());
        assertEquals(1,service.listAttachments(4,"STUDENT",input.requestId()).size());
        assertArrayEquals(LeaveEvidenceFixtures.png().getBytes(),service.downloadAttachment(6,"COUNSELOR",input.requestId(),file.id()).content());
        assertEquals(404,status(()->service.listAttachments(7,"SECRETARY",input.requestId())));
        assertEquals(404,status(()->service.listAttachments(5,"STUDENT",input.requestId())));
        assertEquals(403,status(()->service.listAttachments(2,"TEACHER",input.requestId())));
        assertEquals(403,status(()->service.listAttachments(1,"ADMIN",input.requestId())));
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_leave_attachments",Integer.class));
    }
    @Test void threeInclusiveDaysGoToCounselorAndTeacherSeesLockedApprovedLeave()throws Exception{
        var item=apply("2026-11-09","2026-11-11");assertEquals(3,item.days());assertEquals("COUNSELOR",item.approvalRole());
        assertEquals(403,status(()->service.review(7,item.id(),new DayLeaveService.Decision(0,true,"同意","SECRETARY"))));
        assertEquals(403,status(()->service.review(2,item.id(),new DayLeaveService.Decision(0,true,"同意","TEACHER"))));
        assertEquals(1,service.page(6,"COUNSELOR","PENDING",0).total());
        var approved=f.send(6,post("/api/teaching/leave-applications/{id}/review",item.id()).header("Origin","http://localhost:5173").contentType("application/json")
                .content(f.json.writeValueAsString(new DayLeaveService.Decision(0,true,"同意","COUNSELOR"))),200);
        assertEquals("APPROVED",approved.get("status").asText());assertEquals("EXCUSED",attendance(f.future));
        assertEquals("",service.receipt(2,"TEACHER",item.id()).reason());
        assertTrue(f.teaching.detailPage(2,"TEACHER",f.future,0,50,"").detail().entries().stream().filter(r->r.studentId().equals(f.own)).findFirst().orElseThrow().leaveApproved());
        f.now.set(Instant.parse("2026-11-11T01:00:00Z"));
        int revision=f.teaching.detailPage(2,"TEACHER",f.future,0,50,"").detail().lesson().revision();
        assertEquals(409,status(()->f.teaching.mark(2,f.future,new TeachingService.RollCall(revision,List.of(new TeachingService.Mark(f.own,"ABSENT")),"合成更正",false))));
    }
    @Test void fourDaysRequireSecretaryAndIdempotentSubmissionDoesNotDuplicate(){
        var p=service.preview(4,LocalDate.parse("2026-11-08"),LocalDate.parse("2026-11-11"));
        var input=new DayLeaveService.Draft(uuid(),p.from(),p.to(),"PERSONAL","合成事假",p.fingerprint());
        var item=service.submit(4,input,LeaveEvidenceFixtures.files());assertEquals(item.id(),service.submit(4,input,LeaveEvidenceFixtures.files()).id());
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_applications",Integer.class));
        assertEquals(403,status(()->service.review(6,item.id(),new DayLeaveService.Decision(0,true,"同意","COUNSELOR"))));
        assertEquals(0,service.page(6,"COUNSELOR","PENDING",0).total());assertEquals(1,service.page(7,"SECRETARY","PENDING",0).total());
        var decision=new DayLeaveService.Decision(0,true,"同意","SECRETARY");
        assertEquals("APPROVED",service.review(7,item.id(),decision).status());service.review(7,item.id(),decision);
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE student_id=? AND new_status='EXCUSED'",Integer.class,f.own));
        assertEquals(404,status(()->service.receipt(5,"STUDENT",item.id())));assertEquals(404,status(()->service.receipt(9,"ADMIN",item.id())));
    }
    @Test void endedLessonCannotBeChangedByTeacherOrRetroactiveApprovalButAdminHasAuditedCorrection(){
        var item=apply("2026-11-04","2026-11-04");f.now.set(Instant.parse("2026-11-04T02:05:00Z"));
        var detail=f.teaching.detailPage(2,"TEACHER",f.lesson,0,50,"").detail();assertFalse(detail.canMark());assertFalse(service.receipt(6,"COUNSELOR",item.id()).canApprove());
        assertEquals(409,status(()->f.teaching.mark(2,f.lesson,new TeachingService.RollCall(detail.lesson().revision(),List.of(new TeachingService.Mark(f.own,"ABSENT")),"迟记",false))));
        assertEquals(409,status(()->service.review(6,item.id(),new DayLeaveService.Decision(0,true,"补批","COUNSELOR"))));
        assertEquals("PENDING",service.receipt(4,"STUDENT",item.id()).status());assertEquals("ON_TIME",attendance(f.lesson));
        var admin=f.context.getBean(TeachingAdminCorrectionService.class);
        admin.correct(1,f.lesson,new TeachingAdminCorrectionService.Correction(f.own,detail.lesson().revision(),"ON_TIME","LATE","合成管理员核实补录",uuid()));
        assertEquals("LATE",attendance(f.lesson));
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE lesson_id=? AND actor_id=1 AND new_status='LATE'",Integer.class,f.lesson));
    }
    @Test void individualLessonLeaveRemainsCounselorOnly(){
        var legacy=f.context.getBean(AttendanceCorrectionService.class);
        int revision=f.teaching.detail(4,"STUDENT",f.future).lesson().revision();
        var item=legacy.request(4,f.future,new AttendanceCorrectionService.Request(uuid(),revision,"EXCUSED","合成单次课程事假","LEAVE","PERSONAL"),LeaveEvidenceFixtures.files());
        assertEquals(403,status(()->legacy.review(7,f.future,item.id(),new AttendanceCorrectionService.Review(revision,true,"同意","SECRETARY"))));
        assertEquals(403,status(()->legacy.review(2,f.future,item.id(),new AttendanceCorrectionService.Review(revision,true,"同意","TEACHER"))));
        legacy.review(6,f.future,item.id(),new AttendanceCorrectionService.Review(revision,true,"同意","COUNSELOR"));
        assertEquals("EXCUSED",attendance(f.future));assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_applications",Integer.class));
    }
    @Test void withdrawAndSecretaryCancellationRetainOriginalAudit(){
        var item=apply("2026-11-08","2026-11-11");assertEquals("WITHDRAWN",service.withdraw(4,item.id()).status());
        item=apply("2026-11-08","2026-11-11");service.review(7,item.id(),new DayLeaveService.Decision(0,true,"同意请假","SECRETARY"));
        var cancel=service.cancel(4,item.id(),new DayLeaveService.Cancel(uuid(),"合成已返校"));
        assertEquals("SECRETARY",cancel.approvalRole());assertEquals("EXCUSED",attendance(f.future));
        assertEquals(403,status(()->service.review(6,cancel.id(),new DayLeaveService.Decision(0,true,"同意销假","COUNSELOR"))));
        service.review(7,cancel.id(),new DayLeaveService.Decision(0,true,"同意销假","SECRETARY"));
        assertEquals("UNKNOWN",attendance(f.future));assertEquals("CANCELLED",service.receipt(4,"STUDENT",item.id()).status());
    }
    @Test void fourPeriodCourseCreatesTwoIndependentRollCallsAndOneDayApplicationCoversBoth(){
        String course=uuid();f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classA,2L,"合成四节课","合成学期",LocalDate.of(2026,9,7),4,"08:30","11:55",List.of(9),"合成教室"),"合成甲班",List.of(f.own)));
        var lessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course);assertEquals(2,lessons.size());
        var item=apply("2026-11-05","2026-11-05");assertEquals(2,item.lessons());
        service.review(6,item.id(),new DayLeaveService.Decision(0,true,"同意","COUNSELOR"));
        for(String id:lessons){assertEquals("EXCUSED",attendance(id));assertEquals(2,f.teaching.detailPage(2,"TEACHER",id,0,50,"").detail().plannedPeriods());}
    }
    String addThursdayCourse(){
        String course=uuid();f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classA,2L,"合成后发布课程","合成学期",LocalDate.of(2026,9,7),4,"08:30","11:55",List.of(9),"合成教室"),"合成甲班",List.of(f.own)));return course;
    }
    @Test void approvedDayLeaveAutomaticallyCoversLaterPublishedCourseWithoutAnotherApproval(){
        var item=apply("2026-11-05","2026-11-05");assertEquals(0,item.lessons());
        service.review(6,item.id(),new DayLeaveService.Decision(0,true,"同意","COUNSELOR"));
        String course=addThursdayCourse();
        var rows=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course);
        assertEquals(2,rows.size());for(String lesson:rows){assertEquals("EXCUSED",attendance(lesson));assertTrue(f.teaching.detail(2,"TEACHER",lesson).entries().get(0).leaveApproved());}
        var receipt=service.receipt(4,"STUDENT",item.id());assertEquals(2,receipt.synchronizedLessons());
        assertEquals(2,f.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE actor_id=6 AND new_status='EXCUSED'",Integer.class));
    }
    @Test void pendingCancellationCoversEveryLaterPublishedRollCall() {
        var leave=apply("2026-11-05","2026-11-05");
        service.review(6,leave.id(),new DayLeaveService.Decision(0,true,"同意请假","COUNSELOR"));
        var cancellation=service.cancel(4,leave.id(),new DayLeaveService.Cancel(uuid(),"已返校上课"));
        assertEquals(0,cancellation.lessons());

        String course=addThursdayCourse();
        var lessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course);
        var preview=service.receipt(6,"COUNSELOR",cancellation.id());
        assertEquals(2,preview.lessons());
        for(String lesson:lessons)assertEquals("EXCUSED",attendance(lesson));
        var decision=new DayLeaveService.Decision(preview.revision(),true,"同意销假","COUNSELOR");
        assertEquals(2,service.review(6,cancellation.id(),decision).synchronizedLessons());
        assertEquals(2,service.review(6,cancellation.id(),decision).synchronizedLessons());
        for(String lesson:lessons)assertEquals("UNKNOWN",attendance(lesson));
        assertEquals("CANCELLED",service.receipt(4,"STUDENT",leave.id()).status());
        assertEquals(2,f.db.queryForObject("SELECT COUNT(*) FROM teaching_attendance_audit WHERE student_id=? AND old_status='EXCUSED' AND new_status='UNKNOWN'",
                Integer.class,f.own));
    }
    @Test void olderCancellationCanRecoverAnUnlinkedOpenLessonAfterTheFirstLessonEnds() {
        var leave=apply("2026-11-11","2026-11-11");
        service.review(6,leave.id(),new DayLeaveService.Decision(0,true,"同意请假","COUNSELOR"));
        var cancellation=service.cancel(4,leave.id(),new DayLeaveService.Cancel(uuid(),"已返校上课"));
        assertEquals(1,cancellation.lessons());
        String course=uuid();
        f.teaching.createRosterCourse(1,new TeachingService.RosterCourseInput(new TeachingService.CourseInput(course,f.classA,2L,
                "合成后发布单节","合成学期",LocalDate.of(2026,9,7),3,"10:20","11:55",List.of(10),"合成教室"),
                "合成甲班",List.of(f.own)));
        String added=f.db.queryForObject("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,course);
        // Restore the synthetic state left by a schedule published on the previous release.
        var missing=f.db.queryForList("SELECT request_id FROM teaching_day_leave_lessons WHERE application_id=? AND lesson_id=?",
                String.class,cancellation.id(),added);
        f.db.update("DELETE FROM teaching_day_leave_lessons WHERE application_id=? AND lesson_id=?",cancellation.id(),added);
        for(String request:missing)f.db.update("DELETE FROM teaching_attendance_requests WHERE id=?",request);
        f.now.set(Instant.parse("2026-11-11T02:08:00Z"));

        var preview=service.receipt(6,"COUNSELOR",cancellation.id());
        assertTrue(preview.canApprove());
        assertEquals(2,preview.lessons());
        var approved=service.review(6,cancellation.id(),new DayLeaveService.Decision(preview.revision(),true,"只同步仍开放课次","COUNSELOR"));
        assertEquals(1,approved.synchronizedLessons());
        assertEquals(1,approved.closedLessons());
        assertEquals("EXCUSED",attendance(f.future));
        assertEquals("UNKNOWN",attendance(added));
        assertEquals("CANCELLED",service.receipt(4,"STUDENT",leave.id()).status());
    }
    @Test void rejectedCancellationKeepsLaterPublishedLeaveAvailableForANewCancellation() {
        var leave=apply("2026-11-05","2026-11-05");
        service.review(6,leave.id(),new DayLeaveService.Decision(0,true,"同意请假","COUNSELOR"));
        var first=service.cancel(4,leave.id(),new DayLeaveService.Cancel(uuid(),"首次申请"));
        String course=addThursdayCourse();
        var lessons=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=?",String.class,course);
        assertEquals("REJECTED",service.review(6,first.id(),
                new DayLeaveService.Decision(first.revision(),false,"请补充情况","COUNSELOR")).status());
        for(String lesson:lessons)assertEquals("EXCUSED",attendance(lesson));
        var second=service.cancel(4,leave.id(),new DayLeaveService.Cancel(uuid(),"补充后再次申请"));
        assertEquals(2,second.lessons());
        assertEquals(2,service.review(6,second.id(),
                new DayLeaveService.Decision(second.revision(),true,"同意销假","COUNSELOR")).synchronizedLessons());
        for(String lesson:lessons)assertEquals("UNKNOWN",attendance(lesson));
    }
    @Test void aiQueryIncludesDateApplicationEvenBeforeCoursesArePublished(){
        var item=apply("2026-11-05","2026-11-05");var register=new AttendanceRegisterService(f.db,f.teaching,f.clock);
        var from=LocalDate.of(2026,11,5);var to=from;
        for(var pair:List.of(new Object[]{4L,"STUDENT"},new Object[]{6L,"COUNSELOR"},new Object[]{7L,"SECRETARY"})){
            var data=register.leaveRequests((long)pair[0],new AttendanceRegisterService.Filter((String)pair[1],from,to,null,"","",List.of(),"ALL","ALL","",true),"PENDING");
            assertEquals(1,data.get("studentsTotal"));var row=(Map<?,?>)((List<?>)data.get("rows")).get(0);assertEquals(item.id(),row.get("application_id"));assertEquals(pair[1].equals("COUNSELOR"),row.get("can_review"));
        }
        for(var pair:List.of(new Object[]{5L,"STUDENT"},new Object[]{2L,"TEACHER"},new Object[]{9L,"ADMIN"})){
            var data=register.leaveRequests((long)pair[0],new AttendanceRegisterService.Filter((String)pair[1],from,to,null,"","",List.of(),"ALL","ALL","",true),"PENDING");assertEquals(0,data.get("studentsTotal"));
        }
    }
    private AttendanceAnswerService answerService(long actor,String timeMode) {
        var users=mock(UserMapper.class);
        var user=new User();user.setId(actor);user.setSchoolId(1L);user.setStatus(1);user.setRole("STUDENT");
        when(users.findById(actor)).thenReturn(user);
        var model=mock(AiModelClient.class);
        if(timeMode==null)doThrow(new IllegalStateException("合成 AI 服务暂不可用")).when(model).chatStructured(anyList(),any());
        else when(model.chatStructured(anyList(),any())).thenReturn(new AiModelResult("fixture","fixture","""
                {"domain":"ATTENDANCE","view":"COUNSELOR","className":"","student":"","teacher":"","course":"",
                "grouping":"SUMMARY","metric":"EXCUSED","leaveType":"SICK","records":"LEAVE_REQUESTS","requestState":"PENDING",
                "hourCriteria":null,"time":{"mode":"%s"},
                "options":{"metrics":["EXCUSED"],"ranked":false,"ascending":false,"limit":20,"countPeople":false}}
                """.formatted(timeMode),10,10,20));
        return new AttendanceAnswerService(f.teaching,f.context.getBean(TeachingAnalyticsService.class),users,model,id->{},
                mock(AiUsageRecorder.class),f.json,new AttendanceRegisterService(f.db,f.teaching,f.clock));
    }
    @Test void aiTermLookupSeesTransferredStudentsBeforeTheNewClassHasPublishedCourses() {
        var request=apply("2026-11-11","2026-11-11");
        String newClass=uuid();
        f.teaching.createClass(1,new TeachingService.ClassInput(newClass,"合成现学院","合成现主专业班",
                List.of(new TeachingService.Member("TEST-NEW","合成同班",null))));
        moveApplicantAndGrantReview("COUNSELOR",newClass);
        f.db.update("UPDATE teaching_students SET class_id=? WHERE id=?",newClass,f.own);
        var result=answerService(8,"CURRENT").ask(8,new AttendanceAnswerService.Request(
                "查本学期我负责班级的病假待办",null,null,null,null,"READ"),null);
        assertEquals("合成学期",result.facts().get("semester"));
        assertEquals(1,result.facts().get("applicationsTotal"));
        var rows=(List<?>)result.facts().get("rows");
        assertEquals(request.id(),((Map<?,?>)rows.get(0)).get("application_id"));
        assertEquals("PENDING",service.receipt(4,"STUDENT",request.id()).status());
    }
    @Test void localApprovalLookupCountsAGroupedApplicationOnceAndUsesTheActualApprovalRole() {
        addThursdayCourse();
        var shortLeave=apply("2026-11-05","2026-11-05");
        var longLeave=apply("2026-11-08","2026-11-11");
        var result=answerService(6,null).ask(6,new AttendanceAnswerService.Request(
                "审批本学期的病假",null,null,null,null,"REVIEW"),null);
        assertEquals("facts",result.mode(),result.answer());
        assertEquals("PENDING",result.query().requestState());
        assertEquals(1,result.facts().get("applicationsTotal"));
        assertEquals(2,result.facts().get("rowTotal"));
        assertEquals("1 份待审批病假申请",result.facts().get("headline"));
        for(var row:(List<?>)result.facts().get("rows"))
            assertEquals(shortLeave.id(),((Map<?,?>)row).get("application_id"));
        assertEquals("PENDING",service.receipt(4,"STUDENT",longLeave.id()).status());
        assertEquals("PENDING",service.receipt(4,"STUDENT",shortLeave.id()).status());

        var original=apply("2026-11-06","2026-11-06");
        service.review(6,original.id(),new DayLeaveService.Decision(0,true,"同意请假","COUNSELOR"));
        var cancellation=service.cancel(4,original.id(),new DayLeaveService.Cancel(uuid(),"合成销假"));
        var cancelResult=answerService(6,null).ask(6,new AttendanceAnswerService.Request(
                "审批本学期的销假",null,null,null,null,"REVIEW_CANCEL"),null);
        assertEquals("facts",cancelResult.mode(),cancelResult.answer());
        assertEquals("LEAVE_CANCEL_REQUESTS",cancelResult.query().records());
        assertEquals(1,cancelResult.facts().get("applicationsTotal"));
        assertEquals(cancellation.id(),((Map<?,?>)((List<?>)cancelResult.facts().get("rows")).get(0)).get("application_id"));
    }
    @Test void theAiReportsAnExistingDateApplicationWhenThereIsNoPublishedLesson() {
        apply("2026-11-05","2026-11-05");
        LocalDate date=LocalDate.of(2026,11,5);
        var answer=answerService(6,"REQUEST").ask(6,new AttendanceAnswerService.Request(
                "11月5日有多少人提交了病假申请",date,date,null),null);
        assertEquals(0,answer.facts().get("scheduledLessons"));
        assertEquals(1,answer.facts().get("rowTotal"));
        assertTrue(answer.answer().contains("1 人提交了病假申请"),answer.answer());
        assertEquals("1 份病假申请",answer.facts().get("headline"));
    }
    @Test void pendingDayLeaveCoversNewLessonsAndDoesNotCreateAttendanceBeforeApproval(){
        var item=apply("2026-11-05","2026-11-05");String course=addThursdayCourse();
        var rows=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course);
        for(String lesson:rows)assertEquals("UNKNOWN",attendance(lesson));
        service.review(6,item.id(),new DayLeaveService.Decision(0,true,"同意","COUNSELOR"));for(String lesson:rows)assertEquals("EXCUSED",attendance(lesson));
    }
    @Test void firstSegmentLocksAtEndWhileSecondRemainsIndependent(){
        String course=addThursdayCourse();var rows=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course);
        f.now.set(Instant.parse("2026-11-05T00:30:00Z"));
        assertEquals(400,status(()->f.teaching.mark(2,rows.get(0),new TeachingService.RollCall(0,List.of(new TeachingService.Mark(f.own,"ABSENT",1)),"",false))));
        f.teaching.mark(2,rows.get(0),new TeachingService.RollCall(0,List.of(new TeachingService.Mark(f.own,"ABSENT")),"",true));
        f.now.set(Instant.parse("2026-11-05T02:05:00Z"));
        assertFalse(f.teaching.detail(2,"TEACHER",rows.get(0)).canMark());assertFalse(f.teaching.detail(2,"TEACHER",rows.get(1)).canMark());
        f.now.set(Instant.parse("2026-11-05T02:20:00Z"));
        assertTrue(f.teaching.detail(2,"TEACHER",rows.get(1)).canMark());f.teaching.mark(2,rows.get(1),new TeachingService.RollCall(0,List.of(new TeachingService.Mark(f.own,"LATE")),"",true));
        assertEquals("ABSENT",attendance(rows.get(0)));assertEquals("LATE",attendance(rows.get(1)));
    }
    @Test void partialDayApprovalClosesEndedSegmentWithoutOverwritingIt(){
        String course=addThursdayCourse();var rows=f.db.queryForList("SELECT id FROM teaching_lessons WHERE course_id=? ORDER BY starts_at",String.class,course);
        var item=apply("2026-11-05","2026-11-05");f.now.set(Instant.parse("2026-11-05T02:05:00Z"));
        var receipt=service.review(6,item.id(),new DayLeaveService.Decision(0,true,"同意剩余课程","COUNSELOR"));
        assertEquals(1,receipt.synchronizedLessons());assertEquals(1,receipt.closedLessons());assertEquals("UNKNOWN",attendance(rows.get(0)));assertEquals("EXCUSED",attendance(rows.get(1)));
        assertEquals(409,status(()->f.context.getBean(AttendanceCorrectionService.class).review(6,rows.get(1),f.db.queryForObject("SELECT request_id FROM teaching_day_leave_lessons WHERE application_id=? AND lesson_id=?",String.class,item.id(),rows.get(1)),new AttendanceCorrectionService.Review(1,true,"绕过","COUNSELOR"))));
    }
    @Test void overlapAndChangedPreviewRejectWithoutPartialWrites(){
        var p=service.preview(4,LocalDate.parse("2026-11-11"),LocalDate.parse("2026-11-11"));
        f.db.update("UPDATE teaching_lessons SET revision=revision+1 WHERE id=?",f.future);
        assertEquals(409,status(()->service.submit(4,new DayLeaveService.Draft(uuid(),p.from(),p.to(),"SICK","合成原因",p.fingerprint()))));
        assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_applications",Integer.class));
        apply("2026-11-11","2026-11-11");assertEquals(409,status(()->apply("2026-11-10","2026-11-12")));
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_day_leave_applications",Integer.class));
    }
}
