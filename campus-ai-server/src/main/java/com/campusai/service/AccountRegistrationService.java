package com.campusai.service;

import com.campusai.dto.CreateUserRequest;
import com.campusai.dto.UserResponse;
import com.campusai.security.AccountPasswordPolicy;
import com.campusai.security.AccountRecoveryService;
import com.campusai.security.PrivacyPolicyVersion;
import com.campusai.timetable.SchoolAcademicAttendanceBridge;
import com.campusai.timetable.SchoolAcademicSyncService;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountRegistrationService {
    private final UserService users;
    private final SchoolAcademicSyncService academic;
    private final SchoolAcademicAttendanceBridge attendance;
    private final AccountRecoveryService recovery;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public AccountRegistrationService(UserService users, SchoolAcademicSyncService academic,
            SchoolAcademicAttendanceBridge attendance, AccountRecoveryService recovery, JdbcTemplate jdbc,
            PlatformTransactionManager manager) {
        this.users = users;
        this.academic = academic;
        this.attendance = attendance;
        this.recovery = recovery;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public record Result(UserResponse user, boolean academicLinked, String emailVerification) {}

    public Result register(CreateUserRequest account, String schoolUsername, String schoolPassword, String recoveryEmail) {
        AccountPasswordPolicy.validateNew(account.getPassword());
        if (!PrivacyPolicyVersion.CURRENT.equals(account.getPolicyVersion()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "隐私说明已更新，请刷新后重新阅读");
        if (account.getStudentNumber() != null || account.getStudentName() != null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请通过教务账号核验学籍");
        long schoolId = account.getSchoolId();
        if (account.getTeachingIdentity() != null && !"STUDENT".equals(account.getTeachingIdentity()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "教学账号由管理员签发");
        if (!academic.supportsRegistration(schoolId))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前学校暂未开放学生注册");
        // School credentials are used before any database writes and never stored.
        var profile = academic.verifyRegistration(schoolId, schoolUsername, schoolPassword);
        var user = transaction.execute(status -> {
            // Match the lock order of the existing academic and roster services.
            jdbc.queryForList("SELECT id FROM users WHERE school_id=? AND role='ADMIN' ORDER BY id FOR UPDATE", schoolId);
            var created = users.register(account);
            attendance.verifyIdentity(created.getId(), schoolId, profile, () -> true);
            return created;
        });

        String emailStatus = "SKIPPED";
        if (recoveryEmail != null && !recoveryEmail.isBlank()) {
            try {
                recovery.requestNewAccountEmailVerification(user.getId(), recoveryEmail);
                emailStatus = "REQUESTED";
            } catch (ResponseStatusException | DataAccessException unavailable) {
                // Email delivery is independent of the committed account and academic identity.
                emailStatus = "RETRY";
            }
        }
        return new Result(UserResponse.from(user), true, emailStatus);
    }
}
