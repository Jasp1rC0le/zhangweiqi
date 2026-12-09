package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class GraduateSyllabusSourcesTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 24);
    private static final String NOTICE = "https://kjc.tsguas.edu.cn/info/1096/1758.htm";
    private static final String DETAIL = "不联网，天津中德2027考研803机械原理与机械设计参考书和题型是什么？";

    @Test
    void answersFromTheSyllabusNoticeRatherThanTheCompetingEnrollmentDirectory() {
        var directory = source();
        directory.setSourceUrl("https://kjc.tsguas.edu.cn/info/1096/1768.htm");
        directory.setContent("拟招8人。初试第四科803机械原理与机械设计。");
        var answer = GraduateSyllabusSources.answer(DETAIL, List.of(), DATE, () -> true,
                query -> List.of(directory, source())).orElseThrow();
        assertThat(answer.result().content()).contains("803机械原理与机械设计2027年考试大纲.pdf", "附件正文暂未核实")
                .doesNotContain("拟招8人", "801电工学");
        assertThat(answer.local()).extracting(KnowledgeSearchResult::getSourceUrl).containsExactly(NOTICE);
    }

    @Test
    void shortFollowupUsesTheSubjectFromTheImmediatelyPrecedingCompletedTurn() {
        var history = List.of(message(1L, "user", DETAIL), message(2L, "assistant", "资料入口"));
        var answer = GraduateSyllabusSources.answer("那参考书和题型呢？", history, DATE, () -> true,
                query -> List.of(source())).orElseThrow();
        assertThat(answer.result().content()).contains("803机械原理与机械设计2027年考试大纲.pdf", "附件正文暂未核实")
                .doesNotContain("801电工学");
        assertThat(GraduateSyllabusSources.answer("那参考书和题型呢？", List.of(message(1L, "user", DETAIL)),
                DATE, () -> true, query -> List.of(source()))).isEmpty();
    }

    @Test
    void respectsTheAdmissionCycleSchoolReviewAndExactSubjectCode() {
        for (String question : List.of("天津中德2026年考研801电工学大纲在哪里",
                "天津中德2027考研复试科目的参考书", "外校2027考研803大纲", "天津中德2027考研810考试大纲",
                "天津中德考研1801考试大纲")) {
            assertThat(GraduateSyllabusSources.answer(question, List.of(), DATE, () -> true,
                    query -> List.of(source()))).isEmpty();
        }
        assertThat(GraduateSyllabusSources.answer(DETAIL, List.of(), DATE, () -> false,
                query -> { throw new AssertionError("No search outside this school"); })).isEmpty();
        var unreviewed = source();
        unreviewed.setReviewedAt(null);
        assertThat(GraduateSyllabusSources.answer(DETAIL, List.of(), DATE, () -> true,
                query -> List.of(unreviewed))).isEmpty();
        assertThat(GraduateSyllabusSources.answer("天津中德考研大纲在哪", List.of(), LocalDate.of(2027, 2, 1),
                () -> true, query -> List.of(source()))).isEmpty();
    }

    private static KnowledgeSearchResult source() {
        var result = new KnowledgeSearchResult();
        result.setDocumentStatus("PUBLISHED");
        result.setChunkId(1L);
        result.setSourceUrl(NOTICE);
        result.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        result.setReviewAfter(KnowledgeFreshness.now().plusDays(5));
        result.setContent("附件区列有801电工学2027年考试大纲.pdf、803机械原理与机械设计2027年考试大纲.pdf。附件正文暂未核实。");
        return result;
    }

    private static AiMessage message(long id, String role, String text) {
        var message = new AiMessage();
        message.setId(id);
        message.setRole(role);
        message.setContent(text);
        return message;
    }
}
