package com.campusai.controller;

import com.campusai.jobs.BackgroundJobRepository;
import com.campusai.service.UserService;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminBackgroundJobControllerTest {
    private final com.campusai.knowledge.importing.KnowledgeImportPreviewService previews = mock(com.campusai.knowledge.importing.KnowledgeImportPreviewService.class);
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final BackgroundJobRepository jobs = mock(BackgroundJobRepository.class);
    final UserService users = mock(UserService.class);

    private void administrator() {
        User user = new User();
        user.setRole("ADMIN"); user.setStatus(1); user.setSchoolId(7L);
        when(users.getById(1L)).thenReturn(user);
    }

    @Test void exposesOnlyAuthorizedNonCachedConfiguration() {
        administrator();
        var controller = new AdminBackgroundJobController(jdbc, jobs, users, previews, false);
        var response = controller.runtime(1L, "ADMIN");
        assertThat(response.getBody()).isEqualTo(new AdminBackgroundJobController.RuntimeState(false));
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        verifyNoInteractions(jdbc, jobs);
    }

    @Test void pausedRetryNeverMutatesQueue() {
        administrator();
        var controller = new AdminBackgroundJobController(jdbc, jobs, users, previews, false);
        assertThatThrownBy(() -> controller.retry(1L, "ADMIN", 99L))
                .isInstanceOfSatisfying(ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode().value()).isEqualTo(503);
                    assertThat(error.getReason()).contains("未重新排队");
                });
        verifyNoInteractions(jdbc, jobs);
    }

    @Test void rejectsUnprivilegedAndRevokedAccountsBeforeReadingRuntimeOrWritingQueue() {
        var controller = new AdminBackgroundJobController(jdbc, jobs, users, previews, false);
        assertThatThrownBy(() -> controller.runtime(1L, "STUDENT"))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(users);
        User revoked = new User(); revoked.setRole("STUDENT"); revoked.setStatus(1);
        when(users.getById(1L)).thenReturn(revoked);
        assertThatThrownBy(() -> controller.runtime(1L, "ADMIN"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.retry(1L, "ADMIN", 99L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        verifyNoInteractions(jdbc, jobs);
    }

    @Test void enabledRetryStillUsesCurrentDatabaseSchoolAndRepositoryConflictCheck() {
        administrator();
        var controller = new AdminBackgroundJobController(jdbc, jobs, users, previews, true);
        when(jobs.retryFailed(7L, 99L)).thenReturn(true);
        controller.retry(1L, "ADMIN", 99L);
        verify(jobs).retryFailed(7L, 99L);
        assertThatThrownBy(() -> controller.retry(1L, "ADMIN", 100L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
    }

    @Test void failureHistoryReadsExactSameSchoolAttemptOutsideTheGlobalDoneWindow() {
        administrator();
        var dataSource = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                "jdbc:h2:mem:source-attempt-history;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        var database = new JdbcTemplate(dataSource);
        database.execute("""
                CREATE TABLE background_jobs (
                    id BIGINT PRIMARY KEY, school_id BIGINT, job_type VARCHAR(50), ref_id BIGINT,
                    status VARCHAR(20), attempt_count INT DEFAULT 1, max_attempts INT DEFAULT 3,
                    available_at TIMESTAMP, last_error VARCHAR(500), created_at TIMESTAMP, updated_at TIMESTAMP
                )
                """);
        database.execute("CREATE TABLE knowledge_documents (id BIGINT PRIMARY KEY, school_id BIGINT, status VARCHAR(20), updated_at TIMESTAMP)");
        database.update("INSERT INTO knowledge_documents VALUES (11, 7, 'PUBLISHED', '2026-11-18 07:59:00')");
        insertAttempt(database, 1, 7, 11, "FAILED", "2026-11-18T08:00:00");
        insertAttempt(database, 2, 7, 11, "DONE", "2026-11-18T09:00:00");
        insertAttempt(database, 3, 7, 12, "FAILED", "2026-11-18T08:00:00");
        insertAttempt(database, 4, 7, 12, "RUNNING", "2026-11-20T08:00:00");
        insertAttempt(database, 5, 8, 12, "DONE", "2026-11-20T09:00:00");
        for (int index = 0; index < 101; index++) {
            insertAttempt(database, 100 + index, 7, 1000 + index, "DONE", "2026-11-19T08:00:00");
        }
        var controller = new AdminBackgroundJobController(database, jobs, users, previews, true);
        assertThat(controller.list(1L, "ADMIN", "DONE")).noneMatch(job -> job.refId().equals(11L));
        var history = controller.list(1L, "ADMIN", "FAILED");
        assertThat(history).hasSize(2);
        var completed = history.stream().filter(job -> job.refId().equals(11L)).findFirst().orElseThrow();
        var active = history.stream().filter(job -> job.refId().equals(12L)).findFirst().orElseThrow();
        assertThat(completed.latestAttempt().id()).isEqualTo(2L);
        assertThat(completed.latestAttempt().status()).isEqualTo("DONE");
        assertThat(completed.referenceStatus()).isEqualTo("PUBLISHED");
        assertThat(completed.referenceUpdatedAt()).isEqualTo(java.time.LocalDateTime.parse("2026-11-18T07:59:00"));
        assertThat(active.latestAttempt().id()).isEqualTo(4L);
        assertThat(active.latestAttempt().status()).isEqualTo("RUNNING");
    }

    @Test void dismissAndClearResolvedRequireAdminAndDelegateToRepository() {
        administrator();
        var controller = new AdminBackgroundJobController(jdbc, jobs, users, previews, true);
        when(jobs.dismissFailureGroup(7L, 55L)).thenReturn(3);
        when(jobs.clearResolvedFailures(7L)).thenReturn(12);
        assertThat(controller.dismiss(1L, "ADMIN", 55L).getBody()).containsEntry("dismissed", 3);
        assertThat(controller.clearResolved(1L, "ADMIN").getBody()).containsEntry("cleared", 12);
        when(jobs.dismissFailureGroup(7L, 56L)).thenReturn(0);
        assertThatThrownBy(() -> controller.dismiss(1L, "ADMIN", 56L))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
        assertThatThrownBy(() -> controller.clearResolved(1L, "STUDENT"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(403));
    }

    private static void insertAttempt(JdbcTemplate database, long id, long school, long reference, String status, String time) {
        var timestamp = java.time.LocalDateTime.parse(time);
        database.update("""
                INSERT INTO background_jobs (id, school_id, job_type, ref_id, status, created_at, updated_at)
                VALUES (?, ?, 'KNOWLEDGE_REFRESH', ?, ?, ?, ?)
                """, id, school, reference, status, timestamp, timestamp);
    }
}
