package com.campusai.security;

import com.campusai.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.context.request.async.DeferredResult;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Timeout(10)
class TeachingRequestGateTest {
    final AtomicLong nanos=new AtomicLong();
    TeachingRequestGate gate(int slots,int users,int burst){return new TeachingRequestGate(true,slots,users,burst,burst,60,30,nanos::get);}
    MockHttpServletRequest request(long user,String method){var r=new MockHttpServletRequest(method,"/api/timetable/unified/page");r.setAttribute("currentUserId",user);return r;}
    @Test void concurrentCapIsFailFastAndEveryRequestReleasesOnlyItsOwnPermitOnce() {
        var gate=gate(2,100,10);var response=new MockHttpServletResponse();var a=request(1,"GET");var b=request(2,"GET");var c=request(3,"GET");
        assertTrue(gate.preHandle(a,response,null));assertTrue(gate.preHandle(a,response,null));assertTrue(gate.preHandle(b,response,null));
        var error=assertThrows(ResponseStatusException.class,()->gate.preHandle(c,response,null));assertEquals(503,error.getStatusCode().value());assertEquals("2",response.getHeader("Retry-After"));
        gate.afterCompletion(a,response,null,new IllegalStateException());gate.afterCompletion(a,response,null,null);assertEquals(1,gate.available());assertTrue(gate.preHandle(c,response,null));gate.afterCompletion(b,response,null,null);gate.afterCompletion(c,response,null,null);assertEquals(2,gate.available());
    }
    @Test void classroomCongestionRetriesEarlierWithoutIncreasingTheUserLimit() {
        var gate = gate(1, 20, 1);
        var response = new MockHttpServletResponse();
        var inFlight = request(1, "GET");
        var checkIn = request(2, "POST");
        checkIn.setRequestURI("/api/teaching/check-in/student/fixture");
        assertTrue(gate.preHandle(inFlight, response, null));
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(checkIn, response, null)).getStatusCode().value());
        assertEquals("1", response.getHeader("Retry-After"));
        assertEquals("rejected", response.getHeader(TeachingRequestGate.ADMISSION_HEADER));
        gate.afterCompletion(inFlight, response, null, null);
        assertTrue(gate.preHandle(checkIn, response, null));
        gate.afterCompletion(checkIn, response, null, null);
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(checkIn, response, null)).getStatusCode().value());
        assertEquals("2", response.getHeader("Retry-After"));
        assertEquals(1, gate.available());
    }
    @Test void queuedCheckInCanUseTheSamePermitWhenItBecomesFree() throws Exception {
        var gate = gate(1, 20, 10);
        var held = request(1, "GET");
        var checkIn = spy(request(2, "GET"));
        checkIn.setRequestURI("/api/teaching/check-in/student");
        checkIn.addHeader(TeachingRequestGate.CHECK_IN_SCAN_HEADER, "fixture-classroom-scan");
        var arrived = new AtomicReference<Instant>();
        var stamped = new CountDownLatch(1);
        doAnswer(call -> {
            call.callRealMethod();
            arrived.set(call.getArgument(1));
            stamped.countDown();
            return null;
        }).when(checkIn).setAttribute(eq(TeachingRequestGate.CHECK_IN_SCAN_ARRIVED_AT), any(Instant.class));
        assertTrue(gate.preHandle(held, new MockHttpServletResponse(), null));
        assertNull(held.getAttribute(TeachingRequestGate.CHECK_IN_SCAN_ARRIVED_AT));
        var executor = Executors.newSingleThreadExecutor();
        var waiting = new CountDownLatch(1);
        try {
            var next = executor.submit(() -> {
                waiting.countDown();
                return gate.preHandle(checkIn, new MockHttpServletResponse(), null);
            });
            assertTrue(waiting.await(1, TimeUnit.SECONDS));
            assertTrue(stamped.await(1, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> next.get(20, TimeUnit.MILLISECONDS));
            gate.afterCompletion(held, new MockHttpServletResponse(), null, null);
            assertTrue(next.get(1, TimeUnit.SECONDS));
            assertEquals(arrived.get(), checkIn.getAttribute(TeachingRequestGate.CHECK_IN_SCAN_ARRIVED_AT));
            assertEquals(0, gate.available());
            gate.afterCompletion(checkIn, new MockHttpServletResponse(), null, null);
            assertEquals(1, gate.available());
        } finally {
            executor.shutdownNow();
        }
    }
    MockHttpServletRequest submission(long user, String suffix) {
        String base = "/api/teaching/check-in/student/";
        var request = request(user, "POST");
        request.setRequestURI(base + "00000000-0000-4000-8000-000000000001" + suffix);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, base + "{lessonId}" + suffix);
        return request;
    }
    @Test void allStudentRecordingRoutesShareTheirOwnCapacity() {
        var gate = gate(6, 100, 10);
        var response = new MockHttpServletResponse();
        var first = submission(1, "/position");
        var second = submission(2, "");
        var late = submission(3, "/scan");
        var admission = submission(3, "/qr-location");
        var direct = submission(4, "");
        assertTrue(gate.preHandle(first, response, null));
        assertTrue(gate.preHandle(second, response, null));
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(late, response, null)).getStatusCode().value());
        assertEquals("1", response.getHeader("Retry-After"));
        assertEquals(4, gate.available());
        assertTrue(gate.preHandle(admission, response, null));
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(direct, response, null)).getStatusCode().value());
        gate.afterCompletion(first, response, null, null);
        gate.afterCompletion(first, response, null, null);
        assertTrue(gate.preHandle(late, response, null));
        for (var open : List.of(second,late,admission)) gate.afterCompletion(open, response, null, null);
        assertEquals(6, gate.available());
    }
    @Test void queuedStudentRecordingLeavesSharedPermitsAvailableForTeacherProgress() throws Exception {
        var gate = gate(6, 100, 10);
        var response = new MockHttpServletResponse();
        var first = submission(1, "");
        var second = submission(2, "/scan");
        var waiting = submission(3, "/position");
        var progress = request(4, "GET");
        progress.setRequestURI("/api/teaching/check-in/teacher/00000000-0000-4000-8000-000000000001/progress");
        assertTrue(gate.preHandle(first, response, null));
        assertTrue(gate.preHandle(second, response, null));
        var started = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var pending = executor.submit(() -> {
                started.countDown();
                return gate.preHandle(waiting, new MockHttpServletResponse(), null);
            });
            assertTrue(started.await(1, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> pending.get(20, TimeUnit.MILLISECONDS));
            assertEquals(4, gate.available());
            assertTrue(gate.preHandle(progress, response, null));
            gate.afterCompletion(progress, response, null, null);
            gate.afterCompletion(first, response, null, null);
            assertTrue(pending.get(1, TimeUnit.SECONDS));
            gate.afterCompletion(waiting, response, null, null);
            gate.afterCompletion(second, response, null, null);
            assertEquals(6, gate.available());
        } finally {
            executor.shutdownNow();
        }
    }
    @Test void queuedSubmissionsCannotFillTheTeachersSharedWaitQueue() throws Exception {
        var gate = new TeachingRequestGate(true, 3, 7, 100, 10, 10, 60, 30, nanos::get);
        var response = new MockHttpServletResponse();
        var admitted = submission(1, "");
        var roster = request(2, "GET");
        var timetable = request(3, "GET");
        for (var held : List.of(admitted, roster, timetable)) assertTrue(gate.preHandle(held, response, null));

        var workers = Executors.newFixedThreadPool(3);
        var waiting = new CountDownLatch(2);
        var recording = new ArrayList<Future<Boolean>>();
        try {
            for (int user : List.of(4, 5)) {
                recording.add(workers.submit(() -> {
                    var write = submission(user, "/scan");
                    var reply = new MockHttpServletResponse();
                    waiting.countDown();
                    try {
                        return gate.preHandle(write, reply, null);
                    } finally {
                        gate.afterCompletion(write, reply, null, null);
                    }
                }));
            }
            assertTrue(waiting.await(1, TimeUnit.SECONDS));
            for (var write : recording) assertThrows(TimeoutException.class, () -> write.get(35, TimeUnit.MILLISECONDS));
            var rejected = new MockHttpServletResponse();
            assertEquals(503, assertThrows(ResponseStatusException.class,
                    () -> gate.preHandle(submission(6, "/position"), rejected, null)).getStatusCode().value());
            assertEquals("rejected", rejected.getHeader(TeachingRequestGate.ADMISSION_HEADER));

            var progress = request(7, "GET");
            progress.setRequestURI("/api/teaching/check-in/teacher/00000000-0000-4000-8000-000000000001/progress");
            var reading = workers.submit(() -> gate.preHandle(progress, new MockHttpServletResponse(), null));
            assertThrows(TimeoutException.class, () -> reading.get(30, TimeUnit.MILLISECONDS));
            gate.afterCompletion(roster, response, null, null);
            assertTrue(reading.get(1, TimeUnit.SECONDS));
            gate.afterCompletion(progress, response, null, null);
            gate.afterCompletion(admitted, response, null, null);
            for (var write : recording) assertTrue(write.get(1, TimeUnit.SECONDS));
            gate.afterCompletion(timetable, response, null, null);
            assertEquals(3, gate.available());
        } finally {
            workers.shutdownNow();
        }
    }
    @Test void teacherRoundReadsAndClosingKeepTheirPermitDuringSharedSaturation() {
        var gate = gate(4, 20, 10);
        var response = new MockHttpServletResponse();
        var shared = List.of(request(1, "GET"), request(2, "GET"), request(3, "GET"));
        for (var held : shared) assertTrue(gate.preHandle(held, response, null));

        String teacherRoute = "/api/teaching/check-in/teacher/{lessonId}";
        String teacherLesson = teacherRoute.replace("{lessonId}", "00000000-0000-4000-8000-000000000001");
        for (String suffix : List.of("", "/status", "/progress")) {
            var read = request(4, "GET");
            read.setRequestURI(teacherLesson + suffix);
            read.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, teacherRoute + suffix);
            assertTrue(gate.preHandle(read, response, null));
            assertEquals(0, gate.available());
            gate.afterCompletion(read, response, null, null);
        }

        var close = request(4, "DELETE");
        close.setRequestURI(teacherLesson + "/00000000-0000-4000-8000-000000000002");
        close.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, teacherRoute + "/{roundId}");
        assertTrue(gate.preHandle(close, response, null));
        assertEquals(0, gate.available());
        gate.afterCompletion(close, response, null, null);

        var start = request(4, "POST");
        start.setRequestURI(teacherLesson);
        start.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, teacherRoute);
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(start, response, null)).getStatusCode().value());
        assertEquals(1, gate.available());
        for (var held : shared) gate.afterCompletion(held, response, null, null);

        var projection = request(4, "GET");
        projection.setRequestURI(teacherLesson + "/progress");
        projection.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, teacherRoute + "/progress");
        assertTrue(gate.preHandle(projection, response, null));
        assertTrue(gate.preHandle(close, response, null));
        assertEquals(2, gate.available());
        gate.afterCompletion(close, response, null, null);
        gate.afterCompletion(projection, response, null, null);
        assertEquals(4, gate.available());
    }
    @Test void teacherStartUsesAnIdleReservationAndLeavesTheOtherPermitForClosing() {
        var gate = gate(8, 20, 10);
        var response = new MockHttpServletResponse();
        var shared = List.of(request(1, "GET"), request(2, "GET"), request(3, "GET"),
                request(4, "GET"), request(5, "GET"), request(6, "GET"));
        for (var held : shared) assertTrue(gate.preHandle(held, response, null));
        assertEquals(2, gate.available());

        String route = "/api/teaching/check-in/teacher/{lessonId}";
        String lesson = route.replace("{lessonId}", "00000000-0000-4000-8000-000000000001");
        var start = request(7, "POST");
        var otherStart = request(8, "POST");
        for (var opening : List.of(start, otherStart)) {
            opening.setRequestURI(lesson);
            opening.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, route);
        }
        assertTrue(gate.preHandle(start, response, null));
        assertEquals(1, gate.available());
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(otherStart, response, null)).getStatusCode().value());
        assertEquals(1, gate.available());

        var close = request(9, "DELETE");
        close.setRequestURI(lesson + "/00000000-0000-4000-8000-000000000002");
        close.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, route + "/{roundId}");
        assertTrue(gate.preHandle(close, response, null));
        assertEquals(0, gate.available());
        gate.afterCompletion(start, response, null, null);
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(otherStart, response, null)).getStatusCode().value());
        gate.afterCompletion(close, response, null, null);
        assertTrue(gate.preHandle(otherStart, response, null));
        gate.afterCompletion(otherStart, response, null, null);
        for (var held : shared) gate.afterCompletion(held, response, null, null);
        assertEquals(8, gate.available());
    }
    @Test void liveAttendanceWorkCanBorrowOneIdleReservationUnderPressure() {
        var gate = gate(8, 100, 30);
        var response = new MockHttpServletResponse();
        var shared = List.of(request(1, "GET"), request(2, "GET"), request(3, "GET"),
                request(4, "GET"), request(5, "GET"), request(6, "GET"));
        for (var held : shared) assertTrue(gate.preHandle(held, response, null));
        String classroom = "/api/teaching/check-in/teacher/{lessonId}";
        String night = "/api/teaching/night-roll-call/staff";
        String nightClass = night + "/classes/{classId}";
        String nightReviews = night + "/rounds/{roundId}/device-reviews";
        String classReviews = classroom + "/device-reviews";
        String bulk = "/api/teaching/lessons/{id}/attendance/bulk";
        var ordinary = request(20, "GET");
        assertEquals(503, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(ordinary, response, null)).getStatusCode().value());

        for (String method : List.of("GET", "HEAD")) {
            for (String route : List.of(night, nightClass, nightReviews, nightReviews + "/{requestId}/receipt",
                    classReviews, classReviews + "/{requestId}/receipt", bulk, bulk + "/{requestId}")) {
                var read = resolvedRequest(7, method, route);
                assertTrue(gate.preHandle(read, response, null), route);
                assertEquals(1, gate.available());
                gate.afterCompletion(read, response, null, null);
            }
        }
        for (String route : List.of(classroom, nightClass, classReviews + "/{requestId}",
                nightReviews + "/{requestId}", bulk)) {
            var write = resolvedRequest(8, "POST", route);
            assertTrue(gate.preHandle(write, response, null), route);
            assertEquals(1, gate.available());
            var next = resolvedRequest(9, "GET", night);
            assertEquals(503, assertThrows(ResponseStatusException.class,
                    () -> gate.preHandle(next, response, null)).getStatusCode().value());
            assertEquals("1", response.getHeader("Retry-After"));
            var close = resolvedRequest(10, "DELETE", classroom + "/{roundId}");
            assertTrue(gate.preHandle(close, response, null));
            assertEquals(0, gate.available());
            gate.afterCompletion(close, response, null, null);
            gate.afterCompletion(write, response, null, null);
        }
        for (var held : shared) gate.afterCompletion(held, response, null, null);
        assertEquals(8, gate.available());
    }

    @Test void supplementaryAttendanceReadsUseSharedCapacityWhenItIsAvailable() {
        var gate = gate(8, 100, 30);
        var response = new MockHttpServletResponse();
        var reads = new ArrayList<MockHttpServletRequest>();
        for (long user = 1; user <= 6; user++) {
            var read = resolvedRequest(user, "GET", "/api/teaching/night-roll-call/staff");
            assertTrue(gate.preHandle(read, response, null));
            reads.add(read);
        }
        var firstProgress = resolvedRequest(10, "GET", "/api/teaching/check-in/teacher/{lessonId}/progress");
        var nextProgress = resolvedRequest(11, "GET", "/api/teaching/check-in/teacher/{lessonId}/progress");
        assertTrue(gate.preHandle(firstProgress, response, null));
        assertTrue(gate.preHandle(nextProgress, response, null));
        assertEquals(0, gate.available());
        for (var held : reads) gate.afterCompletion(held, response, null, null);
        gate.afterCompletion(firstProgress, response, null, null);
        gate.afterCompletion(nextProgress, response, null, null);
        assertEquals(8, gate.available());
    }

    private MockHttpServletRequest resolvedRequest(long user, String method, String route) {
        var request = request(user, method);
        request.setRequestURI(route.replaceAll("\\{[^}]+}", "00000000-0000-4000-8000-000000000001"));
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, route);
        return request;
    }
    @Test void userReadAndWriteBucketsAreIndependentAndRefillWithoutGrowingTheVisitorMap() {
        var gate=gate(2,2,1);var response=new MockHttpServletResponse();
        for(String method:List.of("GET","POST")){var r=request(1,method);gate.preHandle(r,response,null);gate.afterCompletion(r,response,null,null);assertEquals(429,assertThrows(ResponseStatusException.class,()->gate.preHandle(request(1,method),response,null)).getStatusCode().value());assertEquals(2,gate.available());}
        nanos.set(TimeUnit.SECONDS.toNanos(2));var next=request(1,"POST");assertTrue(gate.preHandle(next,response,null));gate.afterCompletion(next,response,null,null);assertEquals(1,gate.tracked());
        var b=request(2,"GET");gate.preHandle(b,response,null);gate.afterCompletion(b,response,null,null);assertEquals(503,assertThrows(ResponseStatusException.class,()->gate.preHandle(request(3,"GET"),response,null)).getStatusCode().value());
        nanos.set(TimeUnit.MINUTES.toNanos(11));var c=request(3,"GET");gate.preHandle(c,response,null);gate.afterCompletion(c,response,null,null);assertEquals(1,gate.tracked());
    }
    @Test void readOnlyPostUsesTheReadBucketAndLeavesRollCallWriteAvailable() {
        var gate=gate(2,20,1);
        var response=new MockHttpServletResponse();
        var read=request(1,"POST");
        read.setRequestURI("/api/teaching/register/page");
        assertTrue(gate.preHandle(read,response,null));
        gate.afterCompletion(read,response,null,null);
        var export=request(1,"POST");
        export.setRequestURI("/api/teaching/register/export");
        assertEquals(429,assertThrows(ResponseStatusException.class,()->gate.preHandle(export,response,null)).getStatusCode().value());
        var mark=request(1,"PUT");
        mark.setRequestURI("/api/teaching/lessons/fixture/attendance");
        assertTrue(gate.preHandle(mark,response,null));
        gate.afterCompletion(mark,response,null,null);
    }
    @Test void deviceReviewLookupPreservesTheTeachersWriteAllowance() {
        var gate = new TeachingRequestGate(true, 8, 20, 2, 1, 60, 30, nanos::get);
        var response = new MockHttpServletResponse();
        String uri = "/api/teaching/check-in/teacher/00000000-0000-4000-8000-000000000001/device-reviews/";
        String route = "/api/teaching/check-in/teacher/{lessonId}/device-reviews/";
        var lookup = request(1, "POST");
        lookup.setRequestURI(uri + "lookup");
        lookup.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, route + "lookup");
        for (int read = 0; read < 2; read++) {
            assertTrue(gate.preHandle(lookup, response, null));
            gate.afterCompletion(lookup, response, null, null);
        }
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(lookup, response, null)).getStatusCode().value());
        var approval = request(1, "POST");
        approval.setRequestURI(uri + "00000000-0000-4000-8000-000000000002");
        approval.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, route + "{requestId}");
        assertTrue(gate.preHandle(approval, response, null));
        gate.afterCompletion(approval, response, null, null);
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> gate.preHandle(approval, response, null)).getStatusCode().value());
        assertEquals(8, gate.available());
    }
    @Test void anonymousAndPreflightCannotOccupySlotsOrAllocateUserBuckets() {
        var gate=gate(2,20,10);var response=new MockHttpServletResponse();assertThrows(com.campusai.exception.UnauthorizedException.class,()->gate.preHandle(new MockHttpServletRequest("GET","/api/timetable/unified/page"),response,null));
        assertTrue(gate.preHandle(new MockHttpServletRequest("OPTIONS","/api/timetable/unified/page"),response,null));assertEquals(2,gate.available());assertEquals(0,gate.tracked());
    }
    @Test void simultaneousNewVisitorsRespectExactMemoryCap() throws Exception {
        var gate=gate(16,2,10);var pool=Executors.newFixedThreadPool(8);var start=new CyclicBarrier(8);List<Future<Boolean>> jobs=new ArrayList<>();
        try {for(int i=1;i<=8;i++){long user=i;jobs.add(pool.submit(()->{start.await(3,TimeUnit.SECONDS);var r=request(user,"GET");var response=new MockHttpServletResponse();try{return gate.preHandle(r,response,null);}catch(ResponseStatusException e){return false;}finally{gate.afterCompletion(r,response,null,null);}}));}for(var job:jobs)job.get(3,TimeUnit.SECONDS);assertEquals(2,gate.tracked());assertEquals(16,gate.available());}
        finally {pool.shutdownNow();assertTrue(pool.awaitTermination(2,TimeUnit.SECONDS));}
    }
    @RestController static class Controller {
        @GetMapping("/api/timetable/test") Map<String,Boolean> read(){return Map.of("ok",true);}
        @GetMapping("/api/admin/teaching/test") void admin(){}
        @GetMapping("/api/timetable/callable") Callable<Map<String,Boolean>> callable() {
            return () -> Map.of("ok", true);
        }
        @GetMapping("/api/timetable/deferred") DeferredResult<Map<String,Boolean>> deferred() {
            var result = new DeferredResult<Map<String,Boolean>>();
            result.setResult(Map.of("ok", true));
            return result;
        }
    }
    @Test void realMvcRunsAuthenticationBeforeAdmissionAndExceptionsDoNotLeakPermits() throws Exception {
        var gate=gate(2,20,1);var jwt=mock(JwtService.class);var sessions=mock(AuthSessionService.class);var claims=mock(io.jsonwebtoken.Claims.class);
        when(jwt.parseToken("synthetic")).thenReturn(claims);when(claims.getSubject()).thenReturn("1");when(claims.get("role",String.class)).thenReturn("STUDENT");when(claims.get("sid",String.class)).thenReturn("mock-session");when(sessions.active("mock-session",1L,"STUDENT")).thenReturn(true);
        var mvc=MockMvcBuilders.standaloneSetup(new Controller()).setControllerAdvice(new GlobalExceptionHandler()).addInterceptors(new JwtInterceptor(jwt,sessions),gate).build();
        mvc.perform(get("/api/timetable/test")).andExpect(status().isUnauthorized());assertEquals(0,gate.tracked());
        mvc.perform(get("/api/admin/teaching/test").header("Authorization","Bearer synthetic")).andExpect(status().isForbidden());assertEquals(0,gate.tracked());
        mvc.perform(get("/api/timetable/test").header("Authorization","Bearer synthetic")).andExpect(status().isOk());assertEquals(2,gate.available());
        mvc.perform(get("/api/timetable/test").header("Authorization","Bearer synthetic")).andExpect(status().isTooManyRequests()).andExpect(header().string("Cache-Control","no-store"));assertEquals(2,gate.available());
    }

    @Test void asyncCompletionReturnsThePermitEvenWhenTheSessionEndsBeforeRedispatch() throws Exception {
        var gate = gate(1, 20, 10);
        var jwt = mock(JwtService.class);
        var sessions = mock(AuthSessionService.class);
        var claims = mock(io.jsonwebtoken.Claims.class);
        var active = new AtomicBoolean(true);
        when(jwt.parseToken("synthetic")).thenReturn(claims);
        when(claims.getSubject()).thenReturn("1");
        when(claims.get("role", String.class)).thenReturn("STUDENT");
        when(claims.get("sid", String.class)).thenReturn("mock-session");
        when(sessions.active("mock-session", 1L, "STUDENT")).thenAnswer(ignored -> active.get());
        var mvc = MockMvcBuilders.standaloneSetup(new Controller()).setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(new JwtInterceptor(jwt, sessions), gate).build();
        for (String handler : List.of("callable", "deferred")) {
            active.set(true);
            var started = mvc.perform(get("/api/timetable/" + handler).header("Authorization", "Bearer synthetic"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
            assertEquals(Map.of("ok", true), started.getAsyncResult(1500));
            var async = started.getRequest().getAsyncContext();
            assertEquals(0, gate.available(), "An unfinished request must retain its permit");
            active.set(false);
            mvc.perform(asyncDispatch(started)).andExpect(status().isUnauthorized());
            async.complete();
            assertEquals(1, gate.available(), handler);
        }
    }
}
