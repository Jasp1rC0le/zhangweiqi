package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NationalHolidaySourcesTest {
    private static final LocalDate TODAY = LocalDate.parse("2026-11-22");
    private final List<KnowledgeSearchResult> published = new ArrayList<>();

    @BeforeEach
    void readReviewedSchedules() throws Exception {
        var data = new ObjectMapper().readTree(Files.readString(Path.of("../tools/research/national-holiday-sources.json")));
        for (var document : data.path("documents")) {
            var lines = new ArrayList<String>();
            for (var day : document.path("days")) {
                var fields = new ArrayList<String>();
                for (var field : day) fields.add(field.asText());
                lines.add(String.join(" | ", fields));
            }
            long year = document.path("year").asLong();
            var source = new KnowledgeSearchResult();
            source.setChunkId(year);
            source.setDocumentId(year);
            source.setTitle(document.path("title").asText());
            source.setSourceUrl(document.path("sourceUrl").asText());
            source.setSourceDepartment("国务院办公厅");
            source.setDocumentStatus("PUBLISHED");
            source.setPublishedAt(LocalDateTime.parse(document.path("publishedAt").asText()));
            source.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
            source.setReviewAfter(KnowledgeFreshness.now().plusDays(30));
            source.setContent(String.join("\n", lines));
            published.add(source);
        }
    }

    private CampusSourcesReply answer(String question) {
        return answer(question, TODAY, List.of());
    }

    private CampusSourcesReply answer(String question, LocalDate today, List<AiMessage> history) {
        return NationalHolidaySources.answer(question, history, today, ignored -> published, () -> true);
    }

    private static List<AiMessage> exchange(String question, LocalDate askedOn) {
        var user = new AiMessage();
        user.setRole("user");
        user.setContent(question);
        user.setCreatedAt(askedOn.atStartOfDay());
        var assistant = new AiMessage();
        assistant.setRole("assistant");
        assistant.setId(1L);
        assistant.setContent("上一条回复");
        return List.of(user, assistant);
    }

    @Test
    void answersTheNextOccurrenceAndTheExplicitHistoricalYear() {
        var next = answer("元旦放几天假，补班吗");
        assertTrue(next.result().content().contains("2027年全国元旦 1月1日至1月3日"));
        assertTrue(next.result().content().contains("通知未列补班日期"));
        assertEquals(2027L, next.local().get(0).getDocumentId());
        var past = answer("2026元旦放假怎么安排");
        assertTrue(past.result().content().contains("1月4日补班"));
        assertEquals(2026L, past.local().get(0).getDocumentId());
    }

    @Test
    void namesBothSpringFestivalWorkdaysAndUsesTheSameNoticeForTheAnnualCalendar() {
        String answer = answer("明年春节放假和补班是哪几天").result().content();
        assertTrue(answer.contains("2月5日至2月13日放假，共9天"));
        assertTrue(answer.contains("1月31日、2月14日补班"));
        assertEquals(7L, answer("2027年全年节假日安排").result().content().lines().filter(line -> line.startsWith("- ")).count());
    }

    @Test
    void campusQuestionsKeepNationalDatesExplicitlySeparate() {
        var school = answer("我们学校明年元旦要补课吗");
        assertTrue(school.result().content().startsWith("校内2027年元旦停课、补课安排请核对"));
        assertTrue(school.result().content().contains("2027年全国元旦"));
        assertEquals(1, school.local().size());
    }

    @Test
    void followsTheSameHolidayBetweenSchoolAndNationalArrangements() {
        var history = new ArrayList<>(exchange("2027年元旦放几天？", TODAY));
        var school = answer("那天还上课吗？", TODAY, history);
        assertTrue(school.result().content().contains("校内2027年元旦停课、补课安排"));
        assertTrue(school.result().content().contains("暂未核实到对应的校方通知"));
        assertEquals(2027L, school.local().get(0).getDocumentId());

        history.addAll(exchange("那天还上课吗？", TODAY));
        var national = answer("那要补班吗？", TODAY, history);
        assertTrue(national.result().content().contains("2027年全国元旦"));
        assertTrue(national.result().content().contains("通知未列补班日期"));
        assertFalse(national.result().content().contains("校内"));
        assertTrue(answer("那学校呢？", TODAY, history).result().content().startsWith("校内2027年元旦"));
    }

    @Test
    void keepsTheOriginalYearAcrossNewYearAndAllowsAnExplicitYearChange() {
        var history = new ArrayList<>(exchange("明年元旦哪几天放假？", TODAY));
        var afterNewYear = LocalDate.of(2027, 1, 4);
        var same = answer("那要补班吗？", afterNewYear, history);
        assertEquals(2027L, same.local().get(0).getDocumentId());
        assertEquals(2027L, answer("那天还上课吗？", afterNewYear,
                exchange("元旦放几天？", TODAY)).local().get(0).getDocumentId());

        var earlier = answer("那2026年呢？", afterNewYear, history);
        assertTrue(earlier.result().content().contains("1月4日补班"));
        assertEquals(2026L, earlier.local().get(0).getDocumentId());
        history.addAll(exchange("那2026年呢？", afterNewYear));
        assertEquals(2026L, answer("那要补班吗？", afterNewYear, history).local().get(0).getDocumentId());

        var future = answer("那明年呢？", afterNewYear, history);
        assertEquals("暂未核实到2028年元旦的全国放假调休公告。", future.result().content());
        assertTrue(future.local().isEmpty());
    }

    @Test
    void doesNotBorrowAFormerTopicForPrivateUnrelatedOrUnansweredQuestions() {
        var holiday = exchange("2027年元旦放几天？", TODAY);
        assertNull(answer("那我那天有课吗？", TODAY, holiday));
        assertNull(answer("那学校图书馆那天开门吗？", TODAY, holiday));
        assertNull(answer("那南开大学呢？", TODAY, holiday));
        assertNull(answer("那天还上课吗？", TODAY, exchange("南开大学元旦怎么放假？", TODAY)));
        assertNull(answer("那天还上课吗？", TODAY, holiday.subList(0, 1)));
        var changedTopic = new ArrayList<>(holiday);
        changedTopic.addAll(exchange("那寒假什么时候开始？", TODAY));
        assertNull(answer("那天还上课吗？", TODAY, changedTopic));
        var annual = answer("那天还上课吗？", TODAY, exchange("2027年全年节假日放假安排", TODAY));
        assertTrue(annual.result().content().contains("哪个节假日"));
        assertTrue(annual.local().isEmpty());
    }

    private KnowledgeSearchResult schoolNotice(String title, String url, String content) {
        var source = new KnowledgeSearchResult();
        source.setChunkId(91L);
        source.setDocumentId(91L);
        source.setTitle(title);
        source.setSourceUrl(url);
        source.setDocumentStatus("PUBLISHED");
        source.setPublishedAt(LocalDateTime.of(2026, 11, 21, 10, 0));
        source.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        source.setReviewAfter(KnowledgeFreshness.now().plusDays(30));
        source.setContent(content);
        published.add(source);
        return source;
    }

    @Test
    void keepsFacilityHoursOutOfSchoolTeachingAnswers() {
        schoolNotice("关于2027年元旦放假期间图书馆服务安排的通知", "https://tsg.tsguas.edu.cn/info/123/1.htm",
                "元旦放假安排公布。1月1日至1月3日图书馆闭馆。");
        var question = answer("那天还上课吗？", TODAY, exchange("2027年元旦放几天？", TODAY));
        assertEquals(2027L, question.local().get(0).getDocumentId());
        assertFalse(question.result().content().contains("闭馆"));
    }

    @Test
    void citesSchoolNoticeButRequiresExplicitClassArrangementForMakeupQuestions() {
        var notice = schoolNotice("天津中德应用技术大学关于2027年元旦放假安排的通知",
                "https://qcgd.tsguas.edu.cn/info/123/1.htm", "现将元旦放假安排通知如下。1月4日上班。");
        var history = exchange("2027年元旦放几天？", TODAY);
        var administrative = answer("那1月4日要补课吗？", TODAY, history);
        assertEquals(91L, administrative.local().get(0).getDocumentId());
        assertTrue(administrative.result().content().contains("本人课表"));
        assertFalse(administrative.result().content().contains("1月4日上班"));

        notice.setContent("现将元旦放假安排通知如下。1月4日补课，按1月1日课程安排上课。");
        var academic = answer("那1月4日要补课吗？", TODAY, history);
        assertEquals(91L, academic.local().get(0).getDocumentId());
        assertTrue(academic.result().content().contains("1月4日补课"), academic.result().content());
    }

    @Test
    void declinesUnverifiedFutureAndOtherKindsOfSchedules() {
        var unknown = answer("2028年元旦怎么放假");
        assertEquals("暂未核实到2028年元旦的全国放假调休公告。", unknown.result().content());
        assertTrue(unknown.local().isEmpty());
        assertNull(answer("2027年寒假放假安排"));
        assertNull(answer("元旦图书馆放假几点开"));
        assertNull(answer("南开大学2027年元旦怎么放假"));
        assertNull(answer("春节放假有哪些习俗"));
    }

    @Test
    void ignoresUnreviewedOrIncompleteSources() {
        var source = published.get(1);
        source.setContent("元旦 | 2027-01-01 | 2027-01-03 | 无");
        assertTrue(answer("明年元旦放假").local().isEmpty());
        source.setReviewedAt(null);
        assertTrue(answer("明年元旦放假").local().isEmpty());
    }

    @Test
    void looksUpNamedAndDatedHolidaysFromTheSameReviewedCalendar() {
        var period = NationalHolidaySources.namedHoliday("元旦", null, TODAY, ignored -> published).orElseThrow();
        assertEquals(LocalDate.of(2027, 1, 1), period.from());
        assertEquals(LocalDate.of(2027, 1, 3), period.to());
        assertEquals(period, NationalHolidaySources.holidayOn(LocalDate.of(2027, 1, 1), ignored -> published).orElseThrow());
        assertTrue(NationalHolidaySources.holidayOn(LocalDate.of(2027, 1, 4), ignored -> published).isEmpty());
        assertTrue(NationalHolidaySources.namedHoliday("元旦", 2028, TODAY, ignored -> published).isEmpty());
    }
}
