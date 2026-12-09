package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class GraduateExamSourcesTest {
    private static final LocalDate REVIEW_DAY = LocalDate.of(2026, 11, 22);
    private static final String PORTAL = "https://yz.chsi.com.cn/yzwb/";

    @ParameterizedTest
    @CsvSource({
            "今年考研初试哪天,2026年12月19日至20日",
            "2026年12月考研初试科目时间,12月20日14时",
            "2027年全国硕士研究生招生考试准考证什么时候打印,初试前约10天",
            "2027研考准考证12月9日能打印吗,初试前约10天",
            "2027考研准考证开了吗,初试前约10天",
            "不联网，2027考研现在还能补报吗,逾期不能补报",
            "2027考研报名审核通过了吗,查看本人的报考点审核结果",
            "2027考研我的考场在哪,本人准考证",
    })
    void answersFromTheCorrectFieldAndSource(String question, String expected) {
        var portal = source(PORTAL);
        var reply = GraduateExamSources.answer(question, REVIEW_DAY, query -> List.of(portal)).orElseThrow();
        assertTrue(reply.result().content().contains(expected), reply.result().content());
        assertTrue(reply.result().content().endsWith("[资料1]"));
        assertEquals(List.of(portal), reply.local());
        assertEquals(List.of(), reply.web());
        if (question.contains("12月9日")) assertFalse(reply.result().content().contains("12月9日"));
    }

    @Test void usesTheLocalNoticeOnlyWhenTheQuestionIdentifiesThe1250Site() {
        var site = source("https://kjc.tsguas.edu.cn/info/1096/1769.htm");
        site.setContent("按1250公告，考前3天可登录天津招考资讯网查询座位号。");
        var reply = GraduateExamSources.answer("中德1250考研座位号怎么查", REVIEW_DAY,
                query -> List.of(source(PORTAL), site)).orElseThrow();
        assertTrue(reply.result().content().contains("考前3天"));
        assertEquals(List.of(site), reply.local());
        assertTrue(GraduateExamSources.answer("天津某报考点考研座位号怎么查", REVIEW_DAY,
                query -> fail("An unidentified site must not use the 1250 notice")).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026年考研准考证什么时候打印", "2028年考研初试哪天", "2027年高考准考证什么时候打印",
            "2027考研复试时间", "2027考研初试哪天，四级呢"})
    void leavesOtherCyclesAndTopicsToTheirOwnSources(String question) {
        assertTrue(GraduateExamSources.answer(question, REVIEW_DAY,
                query -> fail("An unrelated question must not look up this notice")).isEmpty());
    }

    @Test void rejectsStaleSourcesAndDoesNotAssumeTheCycleAfterItEnds() {
        var due = source(PORTAL);
        due.setReviewAfter(KnowledgeFreshness.now().minusHours(1));
        var wrongUrl = source("https://www.moe.gov.cn/jyb_xwfb/gzdt_gzdt/moe_1485/202611/t20261113_1458104.html");
        var archived = source(PORTAL);
        archived.setDocumentStatus("ARCHIVED");
        assertTrue(GraduateExamSources.answer("今年考研初试哪天", REVIEW_DAY,
                query -> List.of(due, wrongUrl, archived)).isEmpty());
        assertTrue(GraduateExamSources.answer("考研什么时候", REVIEW_DAY.plusMonths(2),
                query -> fail("An unqualified question after the exam has no current cycle")).isEmpty());
    }

    @Test void resolvesShortQuestionsAndCarriesTheMostRecentFieldAcrossAdmissionYears() {
        assertEquals("2027年考研准考证什么时候下载", continuation("准考证呢", "2027考研初试哪天"));
        assertEquals("2028年考研准考证什么时候下载", continuation("那 2028 年呢", "2027考研初试哪天", "准考证呢"));
        assertEquals("2027年考研准考证什么时候下载", continuation("那2027年呢",
                "2027考研初试哪天", "准考证呢", "那2028年呢"));
        assertEquals("2028年考研初试哪天", continuation("下一届呢", "2027考研初试哪天"));
    }

    @Test void keepsTheIntakeYearDistinctFromTheDecemberExamYear() {
        assertEquals("2027年考研准考证什么时候下载", continuation("准考证呢", "2026年12月考研初试哪天"));
        assertEquals("2026年考研准考证什么时候下载", continuation("准考证呢", "2026年考研初试哪天"));
    }

    @Test void keepsTheExplicitSiteForSeatNumbersWithoutAssigningItToUnspecifiedCandidates() {
        assertEquals("2027年中德1250考研座位号怎么查", continuation("座位号呢", "中德1250考研初试哪天"));
        assertNull(continuation("座位号呢", "2027考研初试哪天"));
    }

    @Test void inheritsTheUsersLocalOnlyPreferenceAndAllowsANewExplicitQuestion() {
        assertEquals("不联网，2028年考研初试哪天", continuation("那2028年呢", "不联网，2027考研初试哪天"));
        assertNull(continuation("查一下官网那2028年呢", "不联网，2027考研初试哪天"));
    }

    @Test void ignoresAssistantClaimsAndStopsAfterATopicChangeOrUnansweredTurn() {
        assertNull(continuation("准考证呢"));
        assertNull(continuation("准考证呢", "2027考研初试哪天", "校园卡丢了怎么办"));
        var history = completed("2027考研初试哪天");
        var waiting = new AiMessage();
        waiting.setRole("user");
        waiting.setContent("高校图书馆几点关");
        history.add(waiting);
        assertTrue(GraduateExamSources.followUpQuestion("准考证呢", history, REVIEW_DAY).isEmpty());
    }

    private static String continuation(String question, String... completedQuestions) {
        return GraduateExamSources.followUpQuestion(question, completed(completedQuestions), REVIEW_DAY).orElse(null);
    }

    private static List<AiMessage> completed(String... questions) {
        var history = new ArrayList<AiMessage>();
        for (String text : questions) {
            var user = new AiMessage();
            user.setRole("user");
            user.setContent(text);
            var assistant = new AiMessage();
            assistant.setId(history.size() + 1L);
            assistant.setRole("assistant");
            assistant.setContent("合成旧回复提及了2025考研。 [资料1]");
            history.add(user);
            history.add(assistant);
        }
        return history;
    }

    private static KnowledgeSearchResult source(String url) {
        var value = new KnowledgeSearchResult();
        var now = KnowledgeFreshness.now();
        value.setChunkId(42L);
        value.setTitle("2027考研初试、准考证与报名审核");
        value.setDocumentStatus("PUBLISHED");
        value.setSourceUrl(url);
        value.setReviewedAt(now.minusDays(2));
        value.setReviewAfter(now.plusDays(2));
        value.setContent("""
                初试日期 · 2026年12月19日至20日（北京时间）。
                初试时段 · 12月20日14时开始业务课（二）。
                准考证下载 · 初试前约10天登录研招网下载，以研招网开通时间为准。
                报名状态 · 统考网报已结束，逾期不能补报。
                报名审核 · 登录研招网查看本人的报考点审核结果。
                本人考试安排 · 考场地点以本人准考证为准。
                """);
        return value;
    }
}
