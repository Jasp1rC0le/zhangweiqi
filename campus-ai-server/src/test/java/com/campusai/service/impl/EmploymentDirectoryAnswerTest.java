package com.campusai.service.impl;

import com.campusai.knowledge.EmploymentDirectory;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class EmploymentDirectoryAnswerTest {
    @Test
    void aFollowUpCanRepeatTheTalkNameWithoutLosingTheSchoolDirectory() {
        var talks = question("学校的招聘实习、宣讲会和双选会去哪看？");
        var followUp = EmploymentDirectoryAnswer.match("那校外的宣讲会呢？", List.of(talks));
        assertThat(followUp.sections()).containsExactly(EmploymentDirectory.OFF_CAMPUS_TALKS);
        assertThat(EmploymentDirectoryAnswer.match("那校内宣讲会呢？", List.of(talks)).sections())
                .containsExactly(EmploymentDirectory.CAMPUS_TALKS);
        assertThat(EmploymentDirectoryAnswer.match("那校外的宣讲会呢？", List.of(question("图书馆几点开门？")))).isNull();
    }

    @Test
    void routesRelevantQuestionsAndOnlyCarriesOverTheLatestTalkTopic() {
        String talks = "学校宣讲会去哪看？";
        var direct = EmploymentDirectoryAnswer.match("学校招聘会在哪看？", List.of());
        assertThat(direct.sections()).containsExactly(EmploymentDirectory.JOB_FAIRS);
        var followUp = EmploymentDirectoryAnswer.match("那校外的呢？", List.of(question(talks)));
        assertThat(followUp.sections()).containsExactly(EmploymentDirectory.OFF_CAMPUS_TALKS);
        assertThat(EmploymentDirectoryAnswer.match("那校外的呢？", List.of(question(talks), question("图书馆几点开门")))).isNull();
        for (String question : List.of("南开大学的宣讲会在哪看", "学校的实习证明去哪里盖章", "帮我写实习报告",
                "2026年春季学校双选会现场来了多少企业", "哪里查金融行业实习")) {
            assertThat(EmploymentDirectoryAnswer.match(question, List.of())).isNull();
        }
    }

    @Test
    void usesOnlyMatchingReviewedDirectoryLinesAndDistinguishesLiveSchedule() {
        var source = new KnowledgeSearchResult();
        source.setDocumentId(86L);
        source.setChunkId(1L);
        source.setSourceUrl("https://tsguas.bysjy.com.cn/");
        source.setDocumentStatus("PUBLISHED");
        source.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        source.setReviewAfter(KnowledgeFreshness.now().plusDays(20));
        source.setContent(Arrays.stream(EmploymentDirectory.values()).map(EmploymentDirectory::sourceLine)
                .collect(Collectors.joining("\n")));
        var request = EmploymentDirectoryAnswer.match("本周学校有哪些双选会？", List.of());
        var answer = EmploymentDirectoryAnswer.answer(request, List.of(source));
        assertThat(answer.local()).containsExactly(source);
        assertThat(answer.web()).isEmpty();
        assertThat(answer.result().content()).contains("还没核实", "[双选会](" + EmploymentDirectory.JOB_FAIRS.url() + ")", "[资料1]")
                .doesNotContain(EmploymentDirectory.RECRUITING.url());
        source.setReviewAfter(KnowledgeFreshness.now().minusMinutes(2));
        assertThat(EmploymentDirectoryAnswer.answer(request, List.of(source))).isNull();
        source.setReviewAfter(KnowledgeFreshness.now().plusDays(20));
        source.setContent("双选会在就业信息网查看。");
        assertThat(EmploymentDirectoryAnswer.answer(request, List.of(source))).isNull();
    }

    private static AiMessage question(String text) {
        var result = new AiMessage();
        result.setRole("user");
        result.setContent(text);
        return result;
    }
}
