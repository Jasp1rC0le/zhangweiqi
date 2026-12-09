package com.campusai.timetable;

import com.campusai.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static com.campusai.timetable.SchoolAcademicClient.invalid;

@Service
public class SchoolAcademicSyncService {
    private final SchoolAcademicClient client;private final CourseScheduleService schedules;private final UserMapper users;private final long school;
    private final SchoolAcademicAttendanceBridge attendance;
    private final SchoolAcademicSyncReceipts receipts;
    @Lazy
    @Autowired(required = false)
    private StudentAcademicRecordsService academicRecords;
    private static final class Job { final String id;final long started=System.currentTimeMillis();volatile String state="RUNNING",phase="LOGIN",message="";volatile int completed,total;Job(String id){this.id=id;} }
    private final Map<Long,Job> jobs=new ConcurrentHashMap<>();
    private final Set<Long> active=ConcurrentHashMap.newKeySet();
    private final Semaphore capacity=new Semaphore(8);
    public SchoolAcademicSyncService(SchoolAcademicClient client,CourseScheduleService schedules,UserMapper users,SchoolAcademicAttendanceBridge attendance,long school){this(client,schedules,users,attendance,null,school);}
    @Autowired public SchoolAcademicSyncService(SchoolAcademicClient client,CourseScheduleService schedules,UserMapper users,SchoolAcademicAttendanceBridge attendance,SchoolAcademicSyncReceipts receipts,@Value("${app.timetable.bell-school-id:1}")long school){this.client=client;this.schedules=schedules;this.users=users;this.attendance=attendance;this.receipts=receipts;this.school=school;}
    public record Profile(String name,String studentNumber,String college,String className){}
    public record Result(CourseScheduleService.Snapshot schedule,Profile profile,int occurrences,int weeks,String firstDate,List<String> warnings,SchoolAcademicAttendanceBridge.Link attendance){}
    public record Status(String requestId,String state,String phase,int completedWeeks,int totalWeeks,String message,SchoolAcademicSyncReceipts.Receipt receipt,CourseScheduleService.Snapshot schedule){}
    private void verify(long owner,BooleanSupplier session){var user=users.findById(owner);if(user==null||user.getStatus()==null||user.getStatus()!=1||!Objects.equals(user.getSchoolId(),school))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"当前账号学校暂不支持此教务连接");if(!session.getAsBoolean())throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"登录已变化，未同步课表");}
    private static void validateCredentials(String username, String password) {
        if (username == null || username.isBlank() || username.length() > 100 || username.chars().anyMatch(c -> c < 32)
                || password == null || password.isEmpty() || password.length() > 128)
            throw invalid("请填写教务账号和密码");
    }

    private long reserve(long owner) {
        if (!active.add(owner)) throw new ResponseStatusException(HttpStatus.CONFLICT, "正在连接教务，请稍候");
        long now = System.currentTimeMillis();
        if (!capacity.tryAcquire()) {
            active.remove(owner);
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "教务连接繁忙，请稍后重试");
        }
        return now;
    }

    private void release(long owner) {
        active.remove(owner);
        capacity.release();
    }

    private record SchoolLogin(JsonNode user, String token, String secret, List<String> programs) {
        Map<String, String> parameters(String program) {
            return Map.of("token", token, "biz_type_id", program);
        }
        @Override public String toString() { return "SchoolLogin[authenticated]"; }
    }
    private record ProgramTerm(String program, SchoolAcademicParser.Semester term) {}
    private record WeekRead(SchoolAcademicParser.Semester term, LocalDate from, LocalDate to,
                            int week, Future<JsonNode> response) {}

    private SchoolLogin authenticate(String username, String password) {
        JsonNode auth = client.login(username.strip(), password);
        String token = SchoolAcademicParser.text(auth, "token");
        String secret = SchoolAcademicParser.text(auth, "secret");
        JsonNode user = auth.get("user_info");
        if (user == null || !user.isObject() || token.isBlank() || secret.isBlank()) throw invalid("教务登录回执不完整");
        JsonNode biz = user.get("biz_type_infos");
        if (biz == null || !biz.isArray() || biz.isEmpty()) throw invalid("此教务账号没有可用的学生业务");
        if (biz.size() > 16) throw invalid("教务返回的专业数量超出支持范围");
        var programs = new LinkedHashSet<String>();
        for (var item : biz) {
            String type = SchoolAcademicParser.text(item, "id");
            if (type.isBlank() || type.length() > 100) throw invalid("教务业务编号不完整");
            programs.add(type);
        }
        return new SchoolLogin(user, token, secret, List.copyOf(programs));
    }

    public void verifyIdentity(long owner, String username, String password, BooleanSupplier session) {
        verify(owner, session);
        validateCredentials(username, password);
        reserve(owner);
        try {
            var login = authenticate(username, password);
            verify(owner, session);
            var profile = readProfile(login, () -> verify(owner, session), new ArrayList<>(), false);
            if (profile.studentNumber().isBlank() || profile.name().isBlank())
                throw invalid("教务未返回本人姓名或学号，请核对教务资料后重试");
            verify(owner, session);
            attendance.verifyIdentity(owner, school, profile, session);
        } finally {
            release(owner);
        }
    }

    public boolean supportsRegistration(long schoolId) {
        return schoolId == school;
    }

    public boolean verifyStudentLogin(long schoolId, String studentNumber, String password) {
        if (!supportsRegistration(schoolId)) return false;
        validateCredentials(studentNumber, password);
        if (!capacity.tryAcquire())
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "教务连接繁忙，请稍后重试");
        try {
            var login = authenticate(studentNumber, password);
            var profile = SchoolAcademicParser.profile(login.user(), null);
            if (!profile.studentNumber().isBlank()) return studentNumber.equals(profile.studentNumber());
            var detail = client.call("/student/user/detail", login.parameters(login.programs().get(0)),
                    login.secret(), login.token());
            return studentNumber.equals(SchoolAcademicParser.profile(login.user(), detail).studentNumber());
        } finally {
            capacity.release();
        }
    }

    public Profile verifyRegistration(long schoolId, String username, String password) {
        if (!supportsRegistration(schoolId)) throw invalid("所选学校暂不支持教务注册");
        validateCredentials(username, password);
        if (!capacity.tryAcquire())
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "教务连接繁忙，请稍后重试");
        try {
            var verified = readProfile(authenticate(username, password), () -> {}, new ArrayList<>(), false);
            if (verified.studentNumber().isBlank() || verified.name().isBlank())
                throw invalid("教务未返回姓名或学号，请核对教务资料");
            return verified;
        } catch (ResponseStatusException failure) {
            if (failure.getStatusCode().value() == 502)
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "教务系统暂时无法连接，请稍后再注册");
            throw failure;
        } finally {
            capacity.release();
        }
    }

    private Profile readProfile(SchoolLogin login, Runnable verifyAccess, List<String> warnings, boolean readDetails) {
        var basic = SchoolAcademicParser.profile(login.user(), null);
        boolean complete = !basic.studentNumber().isBlank() && !basic.name().isBlank()
                && !basic.college().isBlank() && !basic.className().isBlank();
        if (!readDetails && complete && login.programs().size() == 1) return profile(basic);
        var profiles = new LinkedHashSet<Profile>();
        boolean failed = false;
        for (String program : login.programs()) {
            verifyAccess.run();
            try {
                var detail = client.call("/student/user/detail", login.parameters(program), login.secret(), login.token());
                var found = SchoolAcademicParser.profile(login.user(), detail);
                if (!found.name().isBlank() && !found.studentNumber().isBlank()) profiles.add(profile(found));
            } catch (ResponseStatusException unavailable) {
                failed = true;
            }
        }
        if (failed) warnings.add("部分教务基本资料暂未读取");
        if (profiles.isEmpty()) return profile(basic);
        if (profiles.size() == 1) return profiles.iterator().next();
        // A class label can differ between the primary program and a microcredential.
        return attendance.resolveProgramProfile(school, List.copyOf(profiles));
    }

    private static Profile profile(SchoolAcademicParser.Profile source) {
        return new Profile(source.name(), source.studentNumber(), source.college(), source.className());
    }

    public Result sync(long owner,String username,String password,int revision,BooleanSupplier session){
        return sync(owner,username,password,revision,null,session);
    }
    public Status status(long owner,String requestId,BooleanSupplier session){
        verify(owner,session);SchoolAcademicSyncReceipts.validId(requestId);
        if(receipts==null)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"同步回执暂时无法读取，请稍后核对");
        var saved=receipts.find(owner,school,requestId);
        if(saved!=null){var snapshot=schedules.get(owner).schedule();boolean same=receipts.matches(saved,snapshot);verify(owner,session);return new Status(requestId,same?"SAVED":"SUPERSEDED","DONE",saved.weeks(),saved.weeks(),same?"课表已保存":"同步已保存，课表之后又有更新",saved,same?snapshot:null);}
        var job=jobs.get(owner);
        if(job==null||!job.id.equals(requestId))return new Status(requestId,"NOT_SAVED","DONE",0,0,"本次未保存课表，可重新连接",null,null);
        return new Status(requestId,job.state,job.phase,job.completed,job.total,job.message,null,null);
    }
    public Result sync(long owner,String username,String password,int revision,String requestId,BooleanSupplier session){
        verify(owner,session);
        if(requestId!=null){SchoolAcademicSyncReceipts.validId(requestId);if(receipts==null)throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"同步回执服务未就绪，本次未保存");if(receipts.find(owner,school,requestId)!=null)throw new ResponseStatusException(HttpStatus.CONFLICT,"此同步已保存，请读取同步结果");}
        validateCredentials(username,password);
        if(revision<0||revision>1000000)throw invalid("课表版本不正确，请刷新后同步");
        var previous=schedules.get(owner).schedule();if(revision!=(previous==null?0:previous.revision()))throw new ResponseStatusException(HttpStatus.CONFLICT,"课表已更新，请刷新后同步");
        long now=reserve(owner);
        jobs.entrySet().removeIf(e->now-e.getValue().started>3600000&&!active.contains(e.getKey()));
        Job job=requestId==null?null:new Job(requestId);if(job!=null)jobs.put(owner,job);
        try{
            var login=authenticate(username,password);
            verify(owner,session);
            if(job!=null)job.phase="SEMESTER";
            var terms = programTerms(owner, login, session);
            var term = terms.get(0).term();
            var start = terms.stream().map(p -> p.term().start()).min(Comparator.naturalOrder()).orElseThrow();
            var monday = terms.stream().map(p -> p.term().monday()).min(Comparator.naturalOrder()).orElseThrow();
            var end = terms.stream().map(p -> p.term().end()).max(Comparator.naturalOrder()).orElseThrow();
            int weeks = (int) (ChronoUnit.DAYS.between(monday, end) / 7) + 1;
            if (weeks > 30) throw invalid("多个教务专业的课表日期超出支持范围，未覆盖课表");
            if (job != null) { job.phase = "COURSES"; job.total = weeks; }
            var rows = readCourses(owner, login, terms, monday, weeks, session, job, now + 75000);
            if(rows.isEmpty())throw invalid("该学期教务未返回课程，已保存课表不变");
            var courses=SchoolAcademicParser.merge(rows);
            var input=new CourseScheduleService.Input(revision,term.label(),monday,previous==null?7:previous.remindDays(),courses);
            CourseScheduleService.validate(input);
            var warnings=new ArrayList<String>();
            if(job!=null)job.phase="PROFILE";
            var receiptProfile = readProfile(login, () -> verify(owner, session), warnings, true);
            verify(owner,session);
            LocalDate first=rows.stream().flatMap(c->c.weeks().stream().map(w->monday.plusWeeks(w-1).plusDays(c.weekday()-1))).min(Comparator.naturalOrder()).orElseThrow();
            int occurrences=courses.stream().mapToInt(c->c.weeks().size()).sum();
            if(job!=null)job.phase="SAVE";
            var committed = requestId == null ? attendance.commit(owner, input, receiptProfile, school, session)
                    : attendance.commitWithReceipt(owner, input, receiptProfile, school, session, requestId, occurrences, weeks, first.toString());
            SchoolAcademicAttendanceBridge.Link link;
            try {
                link = attendance.reconcile(owner, input, receiptProfile, school, start, end, session);
                if ("UNLINKED".equals(link.state()) && committed.attendanceIssue() != null)
                    link = new SchoolAcademicAttendanceBridge.Link(link.state(), null, committed.attendanceIssue());
            }
            catch(ResponseStatusException unavailable){
                if(unavailable.getStatusCode().value()==401||unavailable.getStatusCode().value()==403)throw unavailable;
                link=new SchoolAcademicAttendanceBridge.Link("UNAVAILABLE",null);
            }catch(org.springframework.dao.DataAccessException unavailable){link=new SchoolAcademicAttendanceBridge.Link("UNAVAILABLE",null);}
            verify(owner,session);
            if (academicRecords != null) {
                try {
                    academicRecords.syncFromAuthenticatedSession(owner, login.token(), login.secret(), login.programs(), session);
                } catch (RuntimeException ignored) {
                    // Best-effort exam/grade capture during timetable sync must never fail timetable persistence.
                }
            }
            if(job!=null){job.state="SAVED";job.phase="DONE";}
            return new Result(committed.state().schedule(),receiptProfile,occurrences,weeks,first.toString(),List.copyOf(warnings),link);
        }catch(ResponseStatusException failure){if(job!=null){job.state="FAILED";job.message=Objects.toString(failure.getReason(),"同步未保存，请重新连接");}throw failure;}
        catch(RuntimeException failure){if(job!=null){job.state="UNCERTAIN";job.message="保存结果暂未确认，请稍后核对";}throw failure;
        }finally{release(owner);}
    }

    /**
     * Best-effort timetable & attendance-identity sync reusing an already-authenticated zdjw session
     * (e.g. triggered during a unified academic records sync so one login hydrates every surface).
     */
    public boolean syncFromAuthenticatedSession(
            long owner,
            JsonNode userInfo,
            String token,
            String secret,
            List<String> programs,
            BooleanSupplier session
    ) {
        if (token == null || token.isBlank() || secret == null || secret.isBlank() || programs == null || programs.isEmpty()) {
            return false;
        }
        verify(owner, session);
        if (!active.add(owner)) return false;
        if (!capacity.tryAcquire()) {
            active.remove(owner);
            return false;
        }
        try {
            long now = System.currentTimeMillis();
            var login = new SchoolLogin(userInfo, token, secret, List.copyOf(programs));
            var previous = schedules.get(owner).schedule();
            int revision = previous == null ? 0 : previous.revision();
            var terms = programTerms(owner, login, session);
            if (terms.isEmpty()) return false;
            var term = terms.get(0).term();
            var start = terms.stream().map(p -> p.term().start()).min(Comparator.naturalOrder()).orElseThrow();
            var monday = terms.stream().map(p -> p.term().monday()).min(Comparator.naturalOrder()).orElseThrow();
            var end = terms.stream().map(p -> p.term().end()).max(Comparator.naturalOrder()).orElseThrow();
            int weeks = (int) (ChronoUnit.DAYS.between(monday, end) / 7) + 1;
            if (weeks <= 0 || weeks > 30) return false;
            var rows = readCourses(owner, login, terms, monday, weeks, session, null, now + 60000);
            if (rows.isEmpty()) return false;
            var courses = SchoolAcademicParser.merge(rows);
            var input = new CourseScheduleService.Input(revision, term.label(), monday, previous == null ? 7 : previous.remindDays(), courses);
            CourseScheduleService.validate(input);
            var warnings = new ArrayList<String>();
            var receiptProfile = readProfile(login, () -> verify(owner, session), warnings, true);
            verify(owner, session);
            attendance.commit(owner, input, receiptProfile, school, session);
            try {
                attendance.reconcile(owner, input, receiptProfile, school, start, end, session);
            } catch (RuntimeException ignored) {}
            return true;
        } finally {
            release(owner);
        }
    }

    private List<ProgramTerm> programTerms(long owner, SchoolLogin login, BooleanSupplier session) {
        var terms = new ArrayList<ProgramTerm>();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        for (String program : login.programs()) {
            verify(owner, session);
            var response = client.call("/common/get-semester", login.parameters(program), login.secret(), login.token());
            terms.add(new ProgramTerm(program, SchoolAcademicParser.semester(response, today)));
        }
        return terms;
    }

    private List<CourseScheduleService.Course> readCourses(long owner, SchoolLogin login, List<ProgramTerm> terms,
            LocalDate monday, int weeks, BooleanSupplier session, Job job, long deadline) {
        var executor = Executors.newFixedThreadPool(2);
        var reads = new ArrayList<WeekRead>();
        var rows = new ArrayList<CourseScheduleService.Course>();
        try {
            for (int week = 0; week < weeks; week++) {
                LocalDate first = monday.plusWeeks(week);
                LocalDate last = first.plusDays(6);
                for (var program : terms) {
                    var term = program.term();
                    if (last.isBefore(term.start()) || first.isAfter(term.end())) continue;
                    LocalDate from = first.isBefore(term.start()) ? term.start() : first;
                    LocalDate to = last.isAfter(term.end()) ? term.end() : last;
                    var params = new HashMap<>(login.parameters(program.program()));
                    params.put("semester_id", term.id());
                    params.put("start_date", from.toString());
                    params.put("end_date", to.toString());
                    var rebased = new SchoolAcademicParser.Semester(term.id(), term.label(), monday, term.start(), term.end());
                    var response = executor.submit(() -> {
                        verify(owner, session);
                        return client.call("/student/course/schedule/get-course-tables", params, login.secret(), login.token());
                    });
                    reads.add(new WeekRead(rebased, from, to, week + 1, response));
                }
            }
            for (int index = 0; index < reads.size(); index++) {
                var read = reads.get(index);
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) throw new TimeoutException();
                verify(owner, session);
                var data = read.response().get(remaining, TimeUnit.MILLISECONDS);
                rows.addAll(SchoolAcademicParser.week(data, read.term(), read.from(), read.to()));
                if (rows.size() > 3600) throw invalid("教务课程数量超出范围，未覆盖课表");
                if (job != null && (index + 1 == reads.size() || reads.get(index + 1).week() > read.week())) {
                    job.completed = read.week();
                }
            }
            return rows;
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof ResponseStatusException rejected) throw rejected;
            throw SchoolAcademicClient.unavailable();
        } catch (TimeoutException failure) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "教务读取超时，本次未保存，请重新连接");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw SchoolAcademicClient.unavailable();
        } finally {
            reads.forEach(read -> read.response().cancel(true));
            executor.shutdownNow();
        }
    }
}
