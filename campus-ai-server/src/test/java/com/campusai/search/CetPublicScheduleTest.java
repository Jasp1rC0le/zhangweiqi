package com.campusai.search;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CetPublicScheduleTest {
    private static final LocalDateTime NOVEMBER = LocalDateTime.of(2026, 11, 27, 20, 0);

    @Test void resultQuestionsUseTheAnnouncedPlanAndOfficialScoreEntry() {
        var answer = CetPublicSchedule.answer("英语四级什么时候出成绩？", List.of(), NOVEMBER, () -> true).orElseThrow();
        assertThat(answer.text()).contains("2026年下半年", "计划", "2027 年 2 月底").doesNotContain("准考证", "已经开通");
        assertThat(answer.sources()).anyMatch(source -> source.url().endsWith("CandidateNotice-CET.pdf?v=261.1"));
        assertThat(answer.sources()).anyMatch(source -> source.url().equals("https://cjcx.neea.edu.cn/xhtml1/folder/21033/653-1.htm"));
        assertThat(answer.sources()).noneMatch(source -> source.url().contains("tsguas.edu.cn"));
    }

    @Test void reportDownloadsInheritTheExamAndStayDistinctFromAdmissionTickets() {
        var history = List.of(asked("这次四级笔试几号考？"), asked("那成绩什么时候出来？"));
        var result = CetPublicSchedule.answer("那电子成绩报告单怎么下载？", history,
                LocalDateTime.of(2027, 1, 3, 12, 0), () -> true).orElseThrow();
        assertThat(result.text()).contains("2026年下半年", "10 个工作日", "电子成绩报告单").doesNotContain("准考证", "12月1日");
        assertThat(result.sources()).anyMatch(source -> source.url().equals("https://cjcx.neea.edu.cn/html1/folder/21094/9512-1.htm"));
    }

    @Test void resultsStayOnTheDecemberCycleInJanuaryAndDoNotBorrowItsPlanForAnotherCycle() {
        var january = LocalDateTime.of(2027, 1, 12, 9, 0);
        assertThat(CetPublicSchedule.answer("四级查分入口在哪？", List.of(), january, () -> true).orElseThrow().text())
                .contains("2026年下半年", "2027 年 2 月底");
        assertThat(CetPublicSchedule.answer("那四级2027年上半年的成绩什么时候出？",
                List.of(asked("四级笔试什么时候考？")), january, () -> true).orElseThrow().text())
                .contains("2027年上半年").doesNotContain("2027 年 2 月底");
        assertThat(CetPublicSchedule.answer("四级成绩什么时候出？", List.of(), january.plusMonths(2), () -> true).orElseThrow().text())
                .contains("原计划").doesNotContain("已经发布");
        assertThat(CetPublicSchedule.answer("计算机四级成绩呢？", List.of(), january, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("英语四级成绩怎么复核？", List.of(), january, () -> true)).isEmpty();
    }

    @Test void ticketAndVenueStayOnThePreviousWrittenExam() {
        var history = List.of(asked("中德这次英语四级笔试几点考？"));
        var ticket = CetPublicSchedule.answer("那，准考证呢？", history, NOVEMBER, () -> true).orElseThrow();
        assertThat(ticket.text()).contains("笔试准考证", "12月1日 09:00", "尚未到打印时间").doesNotContain("11月17日");
        assertThat(ticket.sources()).anyMatch(source -> source.url().equals("https://cet-bm.neea.edu.cn/"));
        var venue = CetPublicSchedule.answer("那我的考场在哪看？",
                List.of(history.get(0), asked("那准考证呢？")), NOVEMBER, () -> true).orElseThrow();
        assertThat(venue.text()).contains("笔试考点、考场和入座安排请查看本人准考证").doesNotContain("口试");
        assertThat(venue.sources()).anyMatch(source -> source.url().endsWith("CandidateNotice-CET.pdf?v=261.1"));
    }

    @Test void anExplicitSessionSwitchUsesTheOralDatesAndOriginalOralNotice() {
        var history = List.of(asked("这次四级笔试准考证什么时候能打印？"));
        var oral = CetPublicSchedule.answer("那口试呢？", history, NOVEMBER, () -> false).orElseThrow();
        assertThat(oral.text()).contains("口试准考证", "11月17日 09:00", "已结束").doesNotContain("12月1日");
        var venue = CetPublicSchedule.answer("那考场呢？", List.of(history.get(0), asked("那口试呢？")), NOVEMBER, () -> false).orElseThrow();
        assertThat(venue.text()).contains("口试具体场次及地点").doesNotContain("入座安排");
        assertThat(venue.sources()).anyMatch(source -> source.url().endsWith("CandidateNotice-CET-SET.pdf?v=262.2"));
    }

    @Test void printStatusUsesThePublishedShanghaiOpeningTime() {
        String question = "四级笔试准考证现在能打印了吗？";
        var opens = LocalDateTime.of(2026, 12, 1, 9, 0);
        assertThat(CetPublicSchedule.answer(question, List.of(), opens.minusMinutes(1), () -> true).orElseThrow().text())
                .contains("尚未到打印时间", "12月1日 09:00");
        assertThat(CetPublicSchedule.answer(question, List.of(), opens, () -> true).orElseThrow().text())
                .contains("12月1日 09:00").doesNotContain("尚未");
        assertThat(CetPublicSchedule.answer(question, List.of(), opens.plusDays(13), () -> true).orElseThrow().text())
                .contains("该场已结束");
    }

    @Test void schoolRegistrationDatesStayWithinSchoolScope() {
        var campus = CetPublicSchedule.answer("我们学校四六级报名截止了吗？", List.of(), NOVEMBER, () -> true).orElseThrow();
        assertThat(campus.text()).contains("中德考点", "9月28日 17:00", "报名已截止");
        var national = CetPublicSchedule.answer("四六级报名时间是几号？", List.of(), NOVEMBER, () -> false).orElseThrow();
        assertThat(national.text()).contains("各考点报名时间").doesNotContain("9月28日", "中德");
        assertThat(CetPublicSchedule.answer("全国统一的四六级报名时间是几号？", List.of(), NOVEMBER, () -> true).orElseThrow().text())
                .doesNotContain("中德");
        assertThat(CetPublicSchedule.answer("天津大学四六级报名截止几号？", List.of(), NOVEMBER, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("天津四六级报名截止几号？", List.of(), NOVEMBER, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("那报名呢？", List.of(asked("河北四级笔试什么时候考？")), NOVEMBER, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("河北四级笔试什么时候考？", List.of(), NOVEMBER, () -> true).orElseThrow().sources())
                .noneMatch(source -> source.url().contains("tsguas.edu.cn"));
    }

    @Test void otherPeriodsAndOtherTopicsKeepTheirOwnRouting() {
        assertThat(CetPublicSchedule.answer("2027年上半年四级笔试准考证什么时候打印？", List.of(), NOVEMBER, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("下次四级笔试什么时候考？", List.of(), NOVEMBER, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("那准考证呢？", List.of(asked("2025年下半年四级笔试几点考？")), NOVEMBER, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("那准考证呢？", List.of(asked("四级笔试几号考？"), asked("2027年考研准考证发了吗？")), NOVEMBER, () -> true)).isEmpty();
        assertThat(CetPublicSchedule.answer("四级笔试准考证下来以后要带身份证吗？", List.of(), NOVEMBER, () -> true)).isEmpty();
    }

    private static CetPublicSchedule.Asked asked(String text) {
        return new CetPublicSchedule.Asked(text, NOVEMBER.toLocalDate());
    }
}
