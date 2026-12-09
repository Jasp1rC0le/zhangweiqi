package com.campusai.security;

import com.campusai.exception.UnauthorizedException;

import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.async.CallableProcessingInterceptor;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.DeferredResultProcessingInterceptor;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.LongSupplier;

/** Bounded local admission after JWT validation; not an authorization substitute. */
@Component
public class TeachingRequestGate implements HandlerInterceptor {
    public static final String ADMISSION_HEADER = "X-Campthink-Teaching-Admission";
    public static final String CHECK_IN_SCAN_HEADER = "X-Campthink-Check-In-Scan";
    public static final String CHECK_IN_SCAN_ARRIVED_AT = "com.campusai.security.TeachingRequestGate.scanArrivedAt";
    private static final String LEASE=TeachingRequestGate.class.getName()+".lease";
    private static final Set<String> READ_POSTS = Set.of(
            "/api/teaching/attendance/ask/stream",
            "/api/teaching/register/page", "/api/teaching/register/lessons", "/api/teaching/register/export",
            "/api/teaching/register/absences", "/api/teaching/register/absences/records",
            "/api/teaching/governance/export",
            "/api/timetable/unified/ask", "/api/timetable/unified/ask/stream",
            "/api/timetable/exports/prepare", "/api/timetable/exports/download");
    private static final long MINUTE=TimeUnit.MINUTES.toNanos(1), IDLE=TimeUnit.MINUTES.toNanos(10);
    private static final long CHECK_IN_QUEUE_WAIT_MS = 320;
    private static final long CHECK_IN_SUBMISSION_WAIT_MS = 1000;
    private static final int TEACHER_CHECK_IN_RESERVATION = 2;
    private static final Set<String> STUDENT_SUBMISSION_ROUTES = Set.of(
            "/api/teaching/check-in/student/{lessonId}",
            "/api/teaching/check-in/student/{lessonId}/position",
            "/api/teaching/check-in/student/{lessonId}/scan",
            "/api/teaching/check-in/student/night-roll-call/{roundId}");
    private static final String TEACHER_ROUND_ROUTE = "/api/teaching/check-in/teacher/{lessonId}";
    private static final String TEACHER_ROUND_CLOSE_ROUTE = TEACHER_ROUND_ROUTE + "/{roundId}";
    private static final String NIGHT_STAFF_ROUTE = "/api/teaching/night-roll-call/staff";
    private static final String NIGHT_CLASS_ROUTE = NIGHT_STAFF_ROUTE + "/classes/{classId}";
    private static final String CLASS_REVIEWS_ROUTE = TEACHER_ROUND_ROUTE + "/device-reviews";
    private static final String NIGHT_REVIEWS_ROUTE = NIGHT_STAFF_ROUTE + "/rounds/{roundId}/device-reviews";
    private static final String BULK_ROUTE = "/api/teaching/lessons/{id}/attendance/bulk";
    private static final Set<String> DEVICE_REVIEW_LOOKUP_ROUTES = Set.of(
            CLASS_REVIEWS_ROUTE + "/lookup", NIGHT_REVIEWS_ROUTE + "/lookup");
    private static final Set<String> TEACHER_CHECK_IN_READ_ROUTES = Set.of(
            TEACHER_ROUND_ROUTE, TEACHER_ROUND_ROUTE + "/status", TEACHER_ROUND_ROUTE + "/progress");
    private static final Set<String> ATTENDANCE_REVIEW_READ_ROUTES = Set.of(
            NIGHT_STAFF_ROUTE, NIGHT_CLASS_ROUTE,
            CLASS_REVIEWS_ROUTE, CLASS_REVIEWS_ROUTE + "/{requestId}/receipt",
            NIGHT_REVIEWS_ROUTE, NIGHT_REVIEWS_ROUTE + "/{requestId}/receipt",
            BULK_ROUTE, BULK_ROUTE + "/{requestId}");
    private static final Set<String> ATTENDANCE_CONTROL_WRITE_ROUTES = Set.of(
            TEACHER_ROUND_ROUTE, NIGHT_CLASS_ROUTE, CLASS_REVIEWS_ROUTE + "/{requestId}",
            NIGHT_REVIEWS_ROUTE + "/{requestId}", BULK_ROUTE);
    private final boolean enabled;
    private final Semaphore slots;
    private final Semaphore checkInWaiters;
    private final Semaphore checkInSubmissionWaiters;
    private final Semaphore checkInSubmissions;
    private final Semaphore checkInTeacherRequests;
    private final Semaphore checkInTeacherWaiters;
    private final int maxUsers,readBurst,writeBurst,readsPerMinute,writesPerMinute;
    private final LongSupplier time;
    private final ConcurrentHashMap<Long,Bucket> users=new ConcurrentHashMap<>();
    private final AtomicLong nextSweep=new AtomicLong();
    @Autowired public TeachingRequestGate(@Value("${app.teaching.requests.enabled:true}") boolean enabled,
            @Value("${app.teaching.requests.max-in-flight:16}") int concurrent,
            @Value("${server.tomcat.threads.max:200}") int servletThreads,
            @Value("${app.teaching.requests.max-tracked-users:20000}") int maxUsers,
            @Value("${app.teaching.requests.read-burst:30}") int readBurst,
            @Value("${app.teaching.requests.write-burst:10}") int writeBurst,
            @Value("${app.teaching.requests.reads-per-minute:120}") int reads,
            @Value("${app.teaching.requests.writes-per-minute:30}") int writes) {
        this(enabled,concurrent,servletThreads,maxUsers,readBurst,writeBurst,reads,writes,System::nanoTime);
    }
    public TeachingRequestGate(boolean enabled,int concurrent,int maxUsers,int readBurst,int writeBurst,int reads,int writes,LongSupplier time) {
        this(enabled,concurrent,200,maxUsers,readBurst,writeBurst,reads,writes,time);
    }
    TeachingRequestGate(boolean enabled,int concurrent,int servletThreads,int maxUsers,int readBurst,int writeBurst,int reads,int writes,LongSupplier time) {
        if(concurrent<1 || concurrent>256 || servletThreads<1 || maxUsers<1 || maxUsers>100000 || readBurst<1 || writeBurst<1 || reads<1 || writes<1)throw new IllegalArgumentException("教学请求上限配置无效");
        this.enabled=enabled;this.maxUsers=maxUsers;this.readBurst=readBurst;this.writeBurst=writeBurst;readsPerMinute=reads;writesPerMinute=writes;this.time=time;
        int teacherSlots = Math.min(TEACHER_CHECK_IN_RESERVATION, concurrent / 4);
        slots = new Semaphore(concurrent - teacherSlots, true);
        checkInTeacherRequests = teacherSlots == 0 ? null : new Semaphore(teacherSlots, true);
        // Waiting requests keep a servlet thread. Reserve room for work outside the teaching gate.
        int spareThreads = Math.max(0, servletThreads - concurrent);
        int waitingBudget = Math.max(0, spareThreads - Math.max(1, servletThreads / 8));
        int sharedWaiters = Math.min(Math.min(40, concurrent * 3), Math.min(spareThreads / 4, waitingBudget));
        int teacherWaiters = teacherSlots == 0 ? 0 : Math.min(4, waitingBudget - sharedWaiters);
        checkInWaiters = new Semaphore(sharedWaiters);
        checkInTeacherWaiters = new Semaphore(teacherWaiters);
        checkInSubmissionWaiters = new Semaphore(Math.min(120, waitingBudget - sharedWaiters - teacherWaiters));
        // All attendance submissions can wait on a lesson lock.
        checkInSubmissions = new Semaphore(Math.max(1, Math.min(6, concurrent / 3)), true);
        nextSweep.set(time.getAsLong());
    }
    private final class Bucket {
        double read=readBurst,write=writeBurst;
        long updated,seen;
        Bucket(long now){updated=seen=now;}
        synchronized boolean take(boolean mutation,long now) {
            double elapsed=Math.max(0,now-updated)/(double)MINUTE;
            read=Math.min(readBurst,read+elapsed*readsPerMinute);write=Math.min(writeBurst,write+elapsed*writesPerMinute);updated=seen=now;
            if(mutation){if(write<1)return false;write--;}
            else {if(read<1)return false;read--;}
            return true;
        }
        synchronized boolean expired(long now){return now-seen>=IDLE;}
    }
    private record Lease(Semaphore slots, Semaphore submissions, AtomicBoolean released)
            implements CallableProcessingInterceptor, DeferredResultProcessingInterceptor {
        void release() {
            if (!released.compareAndSet(false, true)) return;
            slots.release();
            if (submissions != null) submissions.release();
        }

        @Override public <T> void afterCompletion(NativeWebRequest request, Callable<T> task) {
            release();
        }

        @Override public <T> void afterCompletion(NativeWebRequest request, DeferredResult<T> result) {
            release();
        }
    }
    private void reject(HttpServletResponse response,int code,String message,int retryAfterSeconds) {
        response.setIntHeader("Retry-After", retryAfterSeconds);
        if (code == 503) response.setHeader(ADMISSION_HEADER, "rejected");
        response.setHeader("Cache-Control","no-store");
        throw new ResponseStatusException(HttpStatus.valueOf(code),message);
    }
    private static boolean acquireWithinCheckInQueue(Semaphore permits, Semaphore waiters, long waitMillis) {
        try {
            // Even an immediate classroom request respects requests already in the queue.
            if (permits.tryAcquire(0, TimeUnit.MILLISECONDS)) return true;
            if (!waiters.tryAcquire()) return false;
            try {
                return permits.tryAcquire(waitMillis, TimeUnit.MILLISECONDS);
            } finally {
                waiters.release();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
    private boolean borrowIdleTeacherPermit() {
        try {
            // Borrow only when both reservations are available and no one is waiting.
            // Keep one permit free for ending or checking an existing round.
            if (!checkInTeacherRequests.tryAcquire(TEACHER_CHECK_IN_RESERVATION, 0, TimeUnit.MILLISECONDS))
                return false;
            checkInTeacherRequests.release(TEACHER_CHECK_IN_RESERVATION - 1);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
        if(!enabled || "OPTIONS".equals(request.getMethod()))return true;
        if(!(request.getAttribute("currentUserId") instanceof Long user) || user<1)throw new UnauthorizedException("需要有效登录会话");
        if(request.getAttribute(LEASE) instanceof Lease old && !old.released.get())return true;
        String path=request.getRequestURI().substring(request.getContextPath().length());
        String method = request.getMethod();
        // The entire scanned code is already in this GET's headers before queueing.
        if ("GET".equals(method) && "/api/teaching/check-in/student".equals(path)
                && request.getHeader(CHECK_IN_SCAN_HEADER) != null
                && request.getAttribute(CHECK_IN_SCAN_ARRIVED_AT) == null) {
            request.setAttribute(CHECK_IN_SCAN_ARRIVED_AT, Instant.now());
        }
        String route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) instanceof String matched ? matched : "";
        boolean read = "GET".equals(method) || "HEAD".equals(method);
        boolean post = "POST".equals(method);
        boolean reviewLookup = post && DEVICE_REVIEW_LOOKUP_ROUTES.contains(route);
        boolean attendanceControl = (read && ATTENDANCE_REVIEW_READ_ROUTES.contains(route))
                || (post && ATTENDANCE_CONTROL_WRITE_ROUTES.contains(route));
        boolean checkIn = path.startsWith("/api/teaching/check-in/") || reviewLookup || attendanceControl;
        boolean teacherRead = checkInTeacherRequests != null && (reviewLookup || (read && TEACHER_CHECK_IN_READ_ROUTES.contains(route)));
        boolean teacherClose = checkInTeacherRequests != null && "DELETE".equals(method)
                && TEACHER_ROUND_CLOSE_ROUTE.equals(route);
        boolean mayBorrow = checkInTeacherRequests != null && attendanceControl;
        Semaphore requestSlots = teacherRead ? checkInTeacherRequests : slots;
        Semaphore submissions = post && STUDENT_SUBMISSION_ROUTES.contains(route) ? checkInSubmissions : null;
        // Queue recording requests before acquiring a shared permit so progress reads can continue.
        if (submissions != null && !acquireWithinCheckInQueue(submissions, checkInSubmissionWaiters, CHECK_IN_SUBMISSION_WAIT_MS)) {
            reject(response,503,"签到请求较多，请稍后重试",1);
        }
        boolean admitted = false;
        boolean accepted=false;
        try {
            if (teacherClose || mayBorrow) {
                // Use a shared permit first whenever there is one available.
                admitted = acquireWithinCheckInQueue(slots, checkInWaiters, 0);
                if (!admitted && teacherClose) requestSlots = checkInTeacherRequests;
                if (!admitted && mayBorrow && borrowIdleTeacherPermit()) {
                    requestSlots = checkInTeacherRequests;
                    admitted = true;
                }
            }
            if (!admitted) {
                admitted = checkIn ? acquireWithinCheckInQueue(requestSlots,
                        requestSlots == checkInTeacherRequests ? checkInTeacherWaiters : checkInWaiters,
                        CHECK_IN_QUEUE_WAIT_MS) : requestSlots.tryAcquire();
            }
            if (!admitted) {
                reject(response,503,checkIn ? "签到请求较多，请稍后重试" : "当前课表请求较多，请稍后重试；未覆盖已有数据",
                        checkIn ? 1 : 2);
            }
            long now=time.getAsLong(),due=nextSweep.get();
            if(now-due>=0 && nextSweep.compareAndSet(due,now+MINUTE))users.entrySet().removeIf(e->e.getValue().expired(now));
            Bucket bucket=users.get(user);
            if(bucket==null) {
                // Serialize only first-visitor allocation, keeping the cap exact under contention.
                synchronized(users) {
                    bucket=users.get(user);
                    if(bucket==null) {
                        if(users.size()>=maxUsers)reject(response,503,"课表服务繁忙，请稍后重试",2);
                        bucket=new Bucket(now);users.put(user,bucket);
                    }
                }
            }
            boolean mutation = !read && !reviewLookup && !(post && READ_POSTS.contains(path));
            if(!bucket.take(mutation,now))reject(response,429,"操作过于频繁，请稍后重试；填写内容不会自动覆盖",2);
            var lease = new Lease(requestSlots, submissions, new AtomicBoolean());
            // Container completion also runs when authentication prevents a final MVC dispatch.
            var async = WebAsyncUtils.getAsyncManager(request);
            async.registerCallableInterceptor(LEASE, lease);
            async.registerDeferredResultInterceptor(LEASE, lease);
            request.setAttribute(LEASE, lease);
            accepted = true;
            return true;
        } finally {
            if (!accepted) {
                if (admitted) requestSlots.release();
                if (submissions != null) submissions.release();
            }
        }
    }
    @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception exception) {
        if(request.getAttribute(LEASE) instanceof Lease lease)lease.release();
    }
    int available(){return slots.availablePermits() + (checkInTeacherRequests == null ? 0 : checkInTeacherRequests.availablePermits());}
    int tracked(){return users.size();}
}
