package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.OfficialWebDestination;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FitnessNoticeSourcesTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
    private final KnowledgeSearchResult regular = notice("关于开展2026年学生体质健康测试工作的通知", 1253,
            "集中", "2026-05-18", "2026-05-20", "本科2023级、2024级、2025级", "田径场");
    private final KnowledgeSearchResult graduate = notice("关于组织2026届毕业生体测补测的通知", 1252,
            "毕业生补测", "2026-04-24", "2026-04-24", "2026届毕业生", "体育馆");
    private final KnowledgeSearchResult archived = notice("关于开展我校2025年体测补测的通知", 1251,
            "普通补测", "2025-11-28", "2025-11-28", "2025年初测缺席的学生", "篮球场");

    @Test
    void pastRegularDatesStayLabeledAndApplicableToTheRequestedGrade() {
        var reply = answer("天津中德应用技术大学2026年2025级体测安排在哪？", List.of());
        assertThat(reply.result().content()).contains("2026年5月18日", "2026年5月20日", "这批已结束", "田径场");
        assertThat(reply.local()).containsExactly(regular);
        assertThat(answer("2026级下半年体测什么时候？", List.of()).local()).isEmpty();
        assertThat(answer("今天体测在哪儿？", List.of()).local()).isEmpty();
    }

    @Test
    void currentMakeupNeverReturnsAnotherYearOrASeparateGraduateCohort() {
        var current = answer("今年下半年普通体测补测什么时候？", List.of());
        assertThat(current.result().content()).contains("暂未核实", "2026年下半年普通补测")
                .doesNotContain("11月28日", "4月24日");
        assertThat(current.local()).isEmpty();
        assertThat(current.web().get(0).url()).isEqualTo(OfficialWebDestination.FITNESS_NOTICES.url());
        assertThat(answer("2025年普通体测补测哪天？", List.of()).local()).containsExactly(archived);
        assertThat(answer("2026届毕业生体测补测哪天？", List.of()).local()).containsExactly(graduate);
        assertThat(answer("2027届毕业生体测补测哪天？", List.of()).local()).isEmpty();
    }

    @Test
    void graduatingCohortDoesNotForceTheCalendarYear() {
        var future = notice("关于组织2027届毕业生体测补测的通知", 2222,
                "毕业生补测", "2026-12-12", "2026-12-12", "2027届毕业生", "体育馆");
        var reply = FitnessNoticeSources.answer("2027届毕业生下次体测补测在哪？", List.of(), TODAY, false,
                () -> true, query -> List.of(graduate, future));
        assertThat(reply.local()).containsExactly(future);
        assertThat(reply.result().content()).contains("2027届", "2026年12月12日");
    }

    @Test
    void keepsTheImmediatelyPrecedingPublicTopicForExemptionButDoesNotReadPersonalResults() {
        var prior = new AiMessage();
        prior.setRole("user");
        prior.setContent("2026年体测安排是什么？");
        var reply = answer("那免测需要什么材料？", List.of(prior));
        assertThat(reply.result().content()).contains("免测申请表", "这批已结束");
        var privateResult = FitnessNoticeSources.answer("我体测成绩是多少？", List.of(), TODAY, false,
                () -> true, query -> { throw new AssertionError("should not search on a personal result request"); });
        assertThat(privateResult.result().content()).contains("向学院或体育教学部核对");
    }

    @Test
    void unrelatedSchoolsAndUnreviewedOrInactiveNoticesCannotSupplyDates() {
        assertThat(answer("清华大学2026年体测时间？", List.of())).isNull();
        assertThat(answer("全国大学生体质健康测试时间？", List.of())).isNull();
        assertThat(answer("体育课申请免高强度运动去哪办？", List.of())).isNull();
        regular.setReviewedAt(null);
        assertThat(answer("2026年体测在几号？", List.of()).local()).isEmpty();
    }

    private CampusSourcesReply answer(String question, List<AiMessage> history) {
        return FitnessNoticeSources.answer(question, history, TODAY, false, () -> true,
                query -> List.of(graduate, archived, regular));
    }

    private static KnowledgeSearchResult notice(String title, int id, String kind, String from, String to,
                                                  String audience, String location) {
        var source = new KnowledgeSearchResult();
        source.setChunkId((long) id);
        source.setTitle(title);
        source.setContent("体测批次｜" + kind + "\n测试日期｜" + from + "至" + to
                + "\n适用范围｜" + audience + "\n测试地点｜" + location + "\n免测说明｜须带免测申请表。");
        source.setSourceDepartment("体育教学部");
        source.setSourceUrl("https://tyjxb.tsguas.edu.cn/info/1164/" + id + ".htm");
        source.setDocumentStatus("PUBLISHED");
        source.setReviewedAt(KnowledgeFreshness.now().minusHours(1));
        return source;
    }
}
