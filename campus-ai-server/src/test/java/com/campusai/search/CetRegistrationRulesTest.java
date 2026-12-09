package com.campusai.search;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CetRegistrationRulesTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 29, 15, 30);
    private static final String REVIEWED = """
            该轮资格列2023、2024、2025级全日制本科、专科在校生（含高职扩招学生）及在籍研究生。
            CET4须修完大学英语四级课程。CET6须修完大学英语六级课程且CET4达到425分（含425）。
            上次考试不得有缺考、违纪记录。本次缺考或违纪将取消下次考试报名资格。
            对应口试仅接受完成当次相应级别笔试报考的考生。
            原文明确截止后不接受任何理由的补报名。
            """;

    @Test void adviceUsesTheApplicantsScopeAndTheInclusiveScoreThreshold() {
        assertThat(answer("2026级新生能报英语四级吗？")).contains("2026 级本专科生", "未将", "9 月 28 日 17:00");
        assertThat(answer("我是2026级在籍研究生，可以报英语四级吗？"))
                .contains("列明在籍研究生可以报考", "修完大学英语四级课程").doesNotContain("未将");
        assertThat(answer("四级考了424分能报六级吗？")).contains("424 分低于", "修完大学英语六级课程", "425 分");
        assertThat(answer("四级425分能报六级吗？")).contains("425 分达到", "修完大学英语六级课程", "上一考次");
    }

    @Test void absenceAndOralFollowUpsRemainInTheSameSchoolAndSitting() {
        var history = List.of(asked("我们学校这次英语六级能报吗？"));
        assertThat(answer("那缺考呢？", history)).contains("影响这一次", "取消下一次").doesNotContain("全国");
        assertThat(answer("那口试呢？", history)).contains("同一考次、同一级别的笔试报考", "六级笔试");
        assertThat(answer("这次四六级缺考，下次能报吗？")).contains("取消下一次考试报名资格");
        assertThat(answer("这次四六级错过报名还能补报吗？")).contains("不接受补报名");
    }

    @Test void publicClaimsDoNotCrossInstitutionOrCycleAndRequireEvidence() {
        assertThat(CetRegistrationRules.parse("天津大学2026年下半年英语四级报名条件？", List.of(), NOW, () -> true)).isEmpty();
        assertThat(CetRegistrationRules.parse("全国统一四级缺考影响下次吗？", List.of(), NOW, () -> true)).isEmpty();
        assertThat(CetRegistrationRules.parse("2027年上半年英语六级报名资格？", List.of(), NOW, () -> true)).isEmpty();
        assertThat(CetRegistrationRules.parse("那缺考呢？", List.of(asked("2025年下半年四级笔试什么时候？")), NOW, () -> true)).isEmpty();
        assertThat(CetRegistrationRules.parse("四级缺考影响下次吗？", List.of(), NOW, () -> false)).isEmpty();
        assertThat(CetRegistrationRules.parse("四级425分能报六级吗？", List.of(), NOW, () -> true)
                .orElseThrow().fromReviewedSummary("本校四级报名通知，未见详细要求。", NOW)).isEmpty();
    }

    private static String answer(String question) {
        return answer(question, List.of());
    }

    private static String answer(String question, List<CetPublicSchedule.Asked> history) {
        return CetRegistrationRules.parse(question, history, NOW, () -> true)
                .orElseThrow().fromReviewedSummary(REVIEWED, NOW).orElseThrow();
    }

    private static CetPublicSchedule.Asked asked(String text) {
        return new CetPublicSchedule.Asked(text, NOW.toLocalDate());
    }
}
