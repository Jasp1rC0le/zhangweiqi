package com.campusai.teaching;

import com.campusai.security.AuthSessionService;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeacherAttendanceWrite {
    private final AuthSessionService sessions;

    public TeacherAttendanceWrite(AuthSessionService sessions) {
        this.sessions = sessions;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public <T> T execute(long user, String sessionId, Supplier<T> operation) {
        T result = operation.get();
        // Business writes retain their existing roster locks and share this transaction.
        // A logout completed while the operation was waiting makes the whole write roll back.
        sessions.requireActiveForWrite(sessionId, user);
        return result;
    }
}
