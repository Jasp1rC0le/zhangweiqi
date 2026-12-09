package com.campusai.jobs;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@Timeout(10)
class BackgroundJobRepositoryTest {
    private JdbcTemplate jdbc;
    private BackgroundJobRepository jobs;

    @BeforeEach void setup() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:jobs" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE background_jobs (id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                + "school_id BIGINT NOT NULL, job_type VARCHAR(50) NOT NULL, ref_id BIGINT, "
                + "dedupe_key VARCHAR(191) NOT NULL, status VARCHAR(20) DEFAULT 'PENDING', "
                + "attempt_count INT DEFAULT 0, max_attempts INT DEFAULT 5, "
                + "available_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, locked_at TIMESTAMP, last_error VARCHAR(500), "
                + "UNIQUE(job_type, dedupe_key))");
        jdbc.execute("CREATE TABLE knowledge_documents (id BIGINT, school_id BIGINT, status VARCHAR(20), PRIMARY KEY (id,school_id))");
        jdbc.update("INSERT INTO knowledge_documents VALUES (19,1,'PUBLISHED'),(19,2,'PUBLISHED')");
        jobs = new BackgroundJobRepository(jdbc);
    }

    @Test void newIndexIsPendingAndSeparatedBySchool() {
        jobs.enqueueKnowledgeIndex(1L, 19L);
        jobs.enqueueKnowledgeIndex(2L, 19L);
        assertThat(count()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT status FROM background_jobs", String.class))
                .containsOnly("PENDING");
        assertThat(jdbc.queryForList("SELECT attempt_count FROM background_jobs", Integer.class))
                .containsOnly(0);
    }

    @Test void failedIndexRequeueResetsAttemptsAvailabilityAndError() {
        jobs.enqueueKnowledgeIndex(1L, 19L);
        jdbc.update("UPDATE background_jobs SET status='FAILED', attempt_count=5, "
                + "available_at='2099-01-01 00:00:00', last_error='synthetic failure' WHERE school_id=1");
        jobs.enqueueKnowledgeIndex(1L, 19L);
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM background_jobs", String.class)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM background_jobs", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT last_error FROM background_jobs", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT available_at FROM background_jobs", LocalDateTime.class))
                .isBefore(LocalDateTime.of(2099, 1, 1, 0, 0));
    }

    @Test void activeAndCompletedIndexDuplicatesDoNotResetOrRestart() {
        for (String status : new String[]{"PENDING", "RUNNING", "DONE"}) {
            long document = switch (status) { case "PENDING" -> 19; case "RUNNING" -> 20; default -> 21; };
            jobs.enqueueKnowledgeIndex(1L, document);
            jdbc.update("UPDATE background_jobs SET status=?, attempt_count=3, "
                            + "available_at='2099-01-01 00:00:00', last_error='retained' WHERE ref_id=?",
                    status, document);
            jobs.enqueueKnowledgeIndex(1L, document);
            assertThat(jdbc.queryForObject("SELECT status FROM background_jobs WHERE ref_id=?", String.class, document))
                    .isEqualTo(status);
            assertThat(jdbc.queryForObject("SELECT attempt_count FROM background_jobs WHERE ref_id=?", Integer.class, document))
                    .isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT last_error FROM background_jobs WHERE ref_id=?", String.class, document))
                    .isEqualTo("retained");
        }
        assertThat(count()).isEqualTo(3);
    }

    @Test void conditionalResetsPrecedeStatusAssignmentForMysqlLeftToRightEvaluation() {
        JdbcTemplate captured = mock(JdbcTemplate.class);
        new BackgroundJobRepository(captured).enqueueKnowledgeIndex(1L, 19L);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(captured).update(sql.capture(), eq(1L), eq(19L), eq("1:19"));
        String update = sql.getValue().split("ON DUPLICATE KEY UPDATE", 2)[1];
        int status = assignment(update, "status");
        assertThat(assignment(update, "attempt_count")).isLessThan(status);
        assertThat(assignment(update, "available_at")).isLessThan(status);
        assertThat(assignment(update, "last_error")).isLessThan(status);
    }

    @Test void dailyRefreshDoesNotReopenAnExhaustedJobOrDuplicateItsSchoolKey() {
        jobs.enqueueKnowledgeRefresh(1L, 19L);
        jdbc.update("UPDATE background_jobs SET status='FAILED', attempt_count=5, last_error='retained'");
        jobs.enqueueKnowledgeRefresh(1L, 19L);
        jobs.enqueueKnowledgeRefresh(2L, 19L);
        assertThat(count()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM background_jobs WHERE school_id=1", String.class))
                .isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM background_jobs WHERE school_id=1", Integer.class))
                .isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT max_attempts FROM background_jobs", Integer.class)).containsOnly(2);
        assertThat(jdbc.queryForObject("SELECT dedupe_key FROM background_jobs WHERE school_id=1", String.class))
                .isEqualTo("1:19:" + LocalDate.now(ZoneId.of("Asia/Shanghai")));
    }

    @Test void explicitManualRequestsReuseAnActiveJobAndKeepDistinctCompletedAttempts() {
        var receipt = jobs.enqueueKnowledgeRefreshNow(1L, 19L);
        assertThat(jobs.enqueueKnowledgeRefreshNow(1L, 19L)).isEqualTo(receipt);
        jobs.enqueueKnowledgeRefresh(1L, 19L);
        assertThat(count()).isOne();
        jdbc.update("UPDATE background_jobs SET status='DONE' WHERE id=?", receipt);
        assertThat(jobs.enqueueKnowledgeRefreshNow(1L, 19L)).isNotEqualTo(receipt);
        var keys = jdbc.queryForList("SELECT dedupe_key FROM background_jobs", String.class);
        assertThat(keys).hasSize(2).doesNotHaveDuplicates();
        for (String key : keys) {
            assertThat(key).startsWith("1:19:manual:");
            assertThat(UUID.fromString(key.substring("1:19:manual:".length())).version()).isEqualTo(4);
        }
    }

    @Test void manualRequestCanReuseAWaitingScheduledSourceCheck() {
        jobs.enqueueKnowledgeRefresh(1L, 19L);
        long queued = jdbc.queryForObject("SELECT id FROM background_jobs", Long.class);
        assertThat(jobs.enqueueKnowledgeRefreshNow(1L,19L)).isEqualTo(queued);
        assertThat(count()).isOne();
    }

    @Test void aManualCheckCanResumeAPostponedJobWithTheSameReceipt() {
        jobs.enqueueKnowledgeRefresh(1L, 19L);
        Long id = jdbc.queryForObject("SELECT id FROM background_jobs", Long.class);
        jdbc.update("UPDATE background_jobs SET attempt_count=1, available_at='2099-01-01 00:00:00', last_error=?",
                "同一官网近期多次读取失败，已安排稍后重试");

        assertThat(jobs.enqueueKnowledgeRefreshNow(1L, 19L)).isEqualTo(id);

        assertThat(count()).isOne();
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM background_jobs", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT max_attempts FROM background_jobs", Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT last_error FROM background_jobs", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT available_at FROM background_jobs", LocalDateTime.class))
                .isBefore(LocalDateTime.of(2099, 1, 1, 0, 0));
    }

    @Test void withdrawnSourceCanBeCheckedManuallyWithoutReturningToTheScheduledQueue() {
        jdbc.update("UPDATE knowledge_documents SET status='SOURCE_WITHDRAWN' WHERE school_id=1 AND id=19");

        jobs.enqueueKnowledgeRefresh(1L, 19L);
        assertThat(count()).isZero();

        var receipt = jobs.enqueueKnowledgeRefreshNow(1L, 19L);
        assertThat(jobs.enqueueKnowledgeRefreshNow(1L, 19L)).isEqualTo(receipt);
        assertThat(count()).isOne();
        assertThat(jobs.claim().id()).isEqualTo(receipt);
        assertThat(jdbc.queryForObject("SELECT status FROM knowledge_documents WHERE school_id=1 AND id=19",
                String.class)).isEqualTo("SOURCE_WITHDRAWN");
    }

    @Test void manualRefreshStillRejectsArchivedOrOtherSchoolSources() {
        jdbc.update("INSERT INTO knowledge_documents VALUES (20,1,'ARCHIVED')");

        assertThatThrownBy(() -> jobs.enqueueKnowledgeRefreshNow(1L, 20L)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> jobs.enqueueKnowledgeRefreshNow(2L, 20L)).isInstanceOf(ResponseStatusException.class);
        assertThat(count()).isZero();
    }

    @Test void nonRetryableFailureReleasesTheRunningLeaseAndKeepsAttemptCount() {
        jobs.enqueueKnowledgeRefresh(1L, 19L);
        Long id = jdbc.queryForObject("SELECT id FROM background_jobs", Long.class);
        jobs.failWithoutRetry(id, "not claimed");
        assertThat(jdbc.queryForObject("SELECT status FROM background_jobs", String.class)).isEqualTo("PENDING");
        jdbc.update("UPDATE background_jobs SET status = 'RUNNING', attempt_count = 1, locked_at = CURRENT_TIMESTAMP");

        jobs.failWithoutRetry(id, "官网读取失败：网页返回状态 404");

        assertThat(jdbc.queryForObject("SELECT status FROM background_jobs", String.class)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM background_jobs", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT locked_at FROM background_jobs", LocalDateTime.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT last_error FROM background_jobs", String.class))
                .isEqualTo("官网读取失败：网页返回状态 404");
    }

    @Test void scheduledSourceTimeoutSpreadsTheSecondAttemptBeyondABriefOutage() {
        JdbcTemplate captured = mock(JdbcTemplate.class);
        BackgroundJobRepository repository = new BackgroundJobRepository(captured);
        String error = BackgroundJobRepository.TEMPORARY_SOURCE_ERROR_PREFIX + "官网响应超时，未取得网页内容";

        repository.fail(new BackgroundJob(8L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 2), error);
        repository.fail(new BackgroundJob(9L, 1L, "KNOWLEDGE_REFRESH", 20L, 1, 5), error);
        repository.fail(new BackgroundJob(10L, 1L, "KNOWLEDGE_REFRESH", 20L, 2, 2), error);

        verify(captured).update(contains("available_at"), eq("PENDING"), eq(error), eq(3600), eq(8L));
        verify(captured).update(contains("available_at"), eq("PENDING"), eq(error), eq(10), eq(9L));
        verify(captured).update(contains("available_at"), eq("FAILED"), eq(error), eq(20), eq(10L));
    }

    private int count() { return jdbc.queryForObject("SELECT COUNT(*) FROM background_jobs", Integer.class); }
    private int assignment(String sql, String column) {
        var match = Pattern.compile("(?:^|,)\\s*" + column + "\\s*=\\s*(?:IF\\(|CASE\\b)").matcher(sql);
        assertThat(match.find()).as("Conditional assignment for %s", column).isTrue();
        return match.start();
    }
    @Test void cancellationOnlyChangesAnOwnedRunningTaskAndKeepsHistory() {
        jobs.enqueueKnowledgeRefreshNow(1L,19L);Long id=jdbc.queryForObject("SELECT id FROM background_jobs",Long.class);
        jobs.cancel(id,"合成停止原因");assertThat(jdbc.queryForObject("SELECT status FROM background_jobs",String.class)).isEqualTo("PENDING");
        jdbc.update("UPDATE background_jobs SET status='RUNNING',attempt_count=2,locked_at=CURRENT_TIMESTAMP");
        jobs.cancel(id,"合成停止原因");assertThat(jdbc.queryForObject("SELECT status FROM background_jobs",String.class)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM background_jobs",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT last_error FROM background_jobs",String.class)).isEqualTo("合成停止原因");
        assertThat(count()).isEqualTo(1);
    }
}
