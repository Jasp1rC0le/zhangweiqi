package com.campusai.service.impl;

import com.campusai.ai.usage.AiQuotaExceededException;
import com.campusai.knowledge.AcademicCalendarQuery;
import com.campusai.knowledge.AcademicWeekQuery;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.OfficialWebDestination;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CourseExamSourcesTest {
    private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 15);
    private static final AiQuotaExceededException LIMIT = new AiQuotaExceededException(AiQuotaExceededException.Scope.SITE_DAY);
    private static final String CALENDAR = """
            秋季学期2026年9月7日—2027年1月24日，共20周。第20周为复习考试周，即2027年1月18日—24日。个人考试时间、场次和考场看教务系统，校历无法确定个人离校日期。
            寒假为2027年1月25日—2月28日，共5周。研究生放假时间由导师按培养安排另定。2027年2月26日学生报到，3月1日正式上课。
            春季学期2027年3月1日—7月11日，共19周。第19周为复习考试周，即7月5日—11日。暑假为7月12日—8月29日，共7周。法定节假日按后续正式通知。
            """;

    @ParameterizedTest
    @CsvSource({
            "我们学校现在是第几周了？,第 11 教学周（11月16日—22日）",
            "下周第几教学周呀？,第 12 教学周（11月23日—29日）",
            "上周是第几周？,第 10 教学周（11月9日—15日）",
            "2026年9月7日是第几教学周？,第 1 教学周（9月7日—13日）",
            "2027-01-01第几教学周？,第 17 教学周（2026年12月28日—2027年1月3日）",
            "2027年1月24日第几周？,第 20 周（1月18日—24日），也是复习考试周",
            "2027年1月25日第几周？,寒假（1月25日—2月28日）",
            "2027-03-01是第几周？,第 1 教学周（3月1日—7日）",
            "2027-07-12第几周？,暑假（7月12日—8月29日）"
    })
    void calculatesTheRequestedDateFromTheSchoolCalendar(String question, String expected) {
        var source = calendar();
        var date = AcademicWeekQuery.parse(question).orElseThrow().resolve(LocalDate.of(2026, 11, 17));
        var reply = CourseExamSources.teachingWeek(date, List.of(source));
        assertThat(reply.local()).containsExactly(source);
        assertThat(reply.result().content()).contains(expected, "[资料1]");
        assertThat(reply.result().totalTokens()).isZero();
    }

    @Test
    void neverAssignsAWeekFromAnUnreviewedUnrelatedOrInconsistentCalendar() {
        var overdue = calendar();
        overdue.setReviewAfter(KnowledgeFreshness.now().minusMinutes(1));
        var unofficial = reviewed("第三方2026—2027学年校历", "https://example.org/notice", CALENDAR);
        var broken = reviewed("本校2026—2027学年校历", "https://jwc.tsguas.edu.cn/calendar",
                CALENDAR.replace("共20周", "共19周"));
        for (var sources : List.of(List.of(overdue, unofficial, broken), List.of(calendar()))) {
            var date = sources.size() == 1 ? LocalDate.of(2028, 1, 5) : NOVEMBER;
            var reply = CourseExamSources.teachingWeek(date, sources);
            assertThat(reply.local()).isEmpty();
            assertThat(reply.result().content()).contains("还没核实").doesNotContain("教学周");
            assertThat(reply.web()).extracting(source -> source.url()).containsExactly(OfficialWebDestination.ACADEMIC_NOTICES.url());
        }
    }

    @Test
    void keepsMixedPrivateAndNaturalWeekQuestionsOutOfTheExactLookup() {
        for (String question : List.of("第几周？", "我的课第几周结束？", "本周是今年第几自然周？",
                "清华大学本周是第几周？", "现在第几教学周？顺便查我的课表", "今天第几教学周，请查班里的考勤")) {
            assertThat(AcademicWeekQuery.parse(question)).as(question).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "期末复习考试周啥时候？,1月18日—24日",
            "寒假啥时候放，几号返校？,2月26日学生报到",
            "下学期复习考试周啥时候？,7月5日—11日",
            "2027年7月期末复习考试周？,7月5日—11日"
    })
    void usesTheRequestedCalendarPeriod(String question, String date) {
        var source = calendar();
        var reply = CourseExamSources.reply(LIMIT, question, List.of(source), NOVEMBER).orElseThrow();
        assertThat(reply.local()).containsExactly(source);
        assertThat(reply.result().content()).contains(date, "[资料1]");
    }

    @Test
    void previousSemesterUsesTheArchivedSpringAndNeverSubstitutesThisAutumn() {
        var request = AcademicCalendarQuery.parse("上学期期末考试周是哪几天？", List.of(), NOVEMBER).orElseThrow();
        var previous = spring2026();
        var reply = CourseExamSources.calendarAnswer(request, List.of(calendar(), previous), NOVEMBER);
        assertThat(reply.local()).containsExactly(previous);
        assertThat(reply.result().content()).contains("2025—2026学年第二学期", "第 19 周", "2026年7月13日—19日", "[资料1]")
                .doesNotContain("1月18日");
        var missing = CourseExamSources.calendarAnswer(request, List.of(calendar()), NOVEMBER);
        assertThat(missing.local()).isEmpty();
        assertThat(missing.result().content()).contains("暂未核实到所问学期").doesNotContain("1月18日");
        assertThat(missing.web()).extracting(source -> source.url()).containsExactly(OfficialWebDestination.ACADEMIC_NOTICES.url());
    }

    @Test
    void retrievesAnAdjacentSemesterEvenWhenOnlyTheCurrentCalendarRanksInitially() {
        var request = AcademicCalendarQuery.parse("上学期期末考试周是哪几天？", List.of(), NOVEMBER).orElseThrow();
        var queried = new ArrayList<String>();
        var previous = spring2026();
        var retrieved = CourseExamSources.retrieveCalendar(request, text -> {
            queried.add(text);
            return text.contains("2025—2026学年第二学期") ? List.of(previous) : List.of(calendar());
        });
        assertThat(queried).containsExactly("天津中德 校历 上学期期末考试周是哪几天", "天津中德 2025—2026学年第二学期 校历 复习考试周");
        assertThat(CourseExamSources.calendarAnswer(request, retrieved, NOVEMBER).local()).containsExactly(previous);
    }

    @Test
    void anchorsTheExamFollowUpToTheQuestionAndKeepsAnExplicitAcademicYear() {
        var initial = message(1L, "user", "本学期的复习考试周是哪几天？");
        initial.setCreatedAt(NOVEMBER.atTime(20, 0));
        var answer = message(2L, "assistant", "已核对两学期的校历。");
        var later = LocalDate.of(2027, 3, 12);
        var same = AcademicCalendarQuery.parse("那第几周？", List.of(initial, answer), later).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(same, List.of(calendar()), later).result().content())
                .contains("第 20 周", "2027年1月18日—24日").doesNotContain("7月5日");
        var explicit = message(3L, "user", "2026—2027学年第一学期复习考试周是哪几天？");
        var second = AcademicCalendarQuery.parse("那第二学期呢？", List.of(explicit, answer), later).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(second, List.of(calendar()), later).result().content())
                .contains("2026—2027学年第二学期", "第 19 周", "2027年7月5日—11日");
        var nextFall = AcademicCalendarQuery.parse("下学期复习考试周啥时候？", List.of(), later).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(nextFall, List.of(calendar(), spring2026()), later).local()).isEmpty();
    }

    @Test
    void refusesAmbiguousSemestersAndInconsistentStatedExamWeeks() {
        var ambiguous = AcademicCalendarQuery.parse("2026—2027学年期末考试周是什么时候？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(ambiguous, List.of(calendar()), NOVEMBER).result().content())
                .contains("请补充要查哪一学期");
        var broken = calendar();
        broken.setContent(CALENDAR.replace("2027年1月18日—24日", "2027年1月18日—25日"));
        var exact = AcademicCalendarQuery.parse("2026—2027学年第一学期期末考试周是第几周？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(exact, List.of(broken), NOVEMBER).local()).isEmpty();
        var alternative = calendar();
        alternative.setContent(CALENDAR.replace("第20周为复习考试周，即2027年1月18日—24日", "第19周为复习考试周，即2027年1月11日—17日"));
        assertThat(CourseExamSources.calendarAnswer(exact, List.of(calendar(), alternative), NOVEMBER).result().content())
                .contains("有出入");
    }

    @Test
    void aSpringCalendarAloneProvesItsOwnTeachingWeekAndSummerBreak() {
        var previous = spring2026();
        assertThat(CourseExamSources.teachingWeek(LocalDate.of(2026, 7, 14), List.of(previous)).result().content())
                .contains("第 19 周", "复习考试周");
        var summer = AcademicCalendarQuery.parse("2026年暑假什么时候放？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(summer, List.of(previous), NOVEMBER).result().content())
                .contains("2026年7月20日—9月6日");
        var opening = AcademicCalendarQuery.parse("2026年春季学期几号报到、几号正式上课？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(opening, List.of(previous), NOVEMBER).result().content())
                .contains("2026年3月6日学生报到", "2026年3月9日正式上课");
        var winter = AcademicCalendarQuery.parse("2026年什么时候放寒假？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(winter, List.of(previous), NOVEMBER).local()).isEmpty();
    }

    @Test
    void aCrossYearExamWeekMatchesTheRequestedYearAndMonthTogether() {
        var source = calendar();
        source.setContent(CALENDAR.replace("2026年9月7日—2027年1月24日", "2026年8月17日—2027年1月3日")
                .replace("2027年1月18日—24日", "2026年12月28日—2027年1月3日"));
        var january = AcademicCalendarQuery.parse("2027年1月复习考试周是哪几天？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(january, List.of(source), NOVEMBER).result().content())
                .contains("2026年12月28日—2027年1月3日");
        var december = AcademicCalendarQuery.parse("2027年12月复习考试周是哪几天？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(december, List.of(source), NOVEMBER).local()).isEmpty();
    }

    @Test
    void unknownYearLinksNoticesWithoutRelabelingAnOldDate() {
        var reply = CourseExamSources.reply(LIMIT, "学校2028年1月哪天开始放寒假？", List.of(calendar()), NOVEMBER).orElseThrow();
        assertThat(reply.local()).isEmpty();
        assertThat(reply.result().content()).doesNotContain("1月25日");
        assertThat(reply.web()).extracting(source -> source.url()).containsExactly(OfficialWebDestination.ACADEMIC_NOTICES.url());
    }

    @Test
    void matchesRelativeCalendarYearsAgainstTheActualArchive() {
        var previous = reviewed("天津中德2024—2025学年校历",
                "https://www.tsguas.edu.cn/__local/8/07/07/C25222EB0C4F894EC33FD583075_597CD6A5_6436C5.pdf", """
                秋季学期2024年8月26日—2025年1月12日，共20周。
                寒假为2025年1月13日—2月16日，共5周。
                春季学期2025年2月17日—7月6日，共20周。
                """);
        var current = calendar();
        var candidates = List.of(current, previous);
        var last = CourseExamSources.reply(LIMIT, "去年寒假什么时候放？", candidates, NOVEMBER).orElseThrow();
        assertThat(last.local()).containsExactly(previous);
        assertThat(last.result().content()).contains("2025年1月13日—2月16日", "[资料1]");
        assertThat(CourseExamSources.reply(LIMIT, "今年寒假什么时候放？", candidates, NOVEMBER).orElseThrow().local()).isEmpty();
        assertThat(CourseExamSources.reply(LIMIT, "明年寒假什么时候放？", candidates, NOVEMBER).orElseThrow().local()).containsExactly(current);
        assertThat(CourseExamSources.reply(LIMIT, "有后年的校历吗？", candidates, NOVEMBER).orElseThrow().local()).isEmpty();
    }

    @Test
    void keepsTheRelativeYearFromTheOriginalMessageAcrossNewYear() {
        var initial = message(1L, "user", "明年什么时候放寒假？");
        initial.setCreatedAt(java.time.LocalDateTime.of(2026, 12, 31, 23, 59));
        var history = List.of(initial, message(2L, "assistant", "已查询。"));
        LocalDate newYear = LocalDate.of(2027, 1, 1);
        var duration = AcademicCalendarQuery.parse("那一共放了多少天？", history, newYear).orElseThrow();
        assertThat(duration.text()).contains("2027年");
        assertThat(CourseExamSources.calendarAnswer(duration, List.of(calendar()), newYear).result().content())
                .contains("35 天", "2027年1月25日");
        var changed = AcademicCalendarQuery.parse("那明年的呢？", history, newYear).orElseThrow();
        assertThat(changed.text()).contains("2028年");
        assertThat(CourseExamSources.calendarAnswer(changed, List.of(calendar()), newYear).local()).isEmpty();
    }

    @Test
    void combinesTheRequestedMilestonesAndKeepsTheExamInItsOwnTerm() {
        var source = calendar();
        var reply = CourseExamSources.reply(LIMIT,
                "本学期期末考试周、寒假、下学期返校和正式上课分别是哪几天？", List.of(source), NOVEMBER).orElseThrow();
        assertThat(reply.local()).containsExactly(source);
        assertThat(reply.result().content()).contains("1月18日—24日","1月25日—2月28日",
                "2月26日学生报到","3月1日正式上课","[资料1]").doesNotContain("7月5日");
    }

    @Test
    void answersStandaloneSpringRegistrationAndClassStartSeparately() {
        var reply = CourseExamSources.reply(LIMIT,
                "下学期几号报到，几号正式上课？", List.of(calendar()), NOVEMBER).orElseThrow();
        assertThat(reply.result().content()).contains("2月26日学生报到","3月1日正式上课")
                .doesNotContain("7月5日","1月18日");
    }

    @Test
    void graduateOpeningFollowupRetainsItsAudienceAndUsesTheExplicitAllStudentNotice() {
        var clarified = calendar();
        clarified.setContent(CALENDAR.replace("2027年2月26日学生报到", "2027年2月26日全体学生报到"));
        var history = List.of(
                message(1L, "user", "2027年什么时候放寒假？"), message(2L, "assistant", "已核对校历。"),
                message(3L, "user", "那硕士研究生呢？"), message(4L, "assistant", "研究生寒假经导师安排。"));
        var opening = AcademicCalendarQuery.parse("那开学呢？", history, NOVEMBER).orElseThrow();
        assertThat(opening.studentGroup()).contains("硕士研究生");
        assertThat(opening.text()).contains("2027年");
        assertThat(opening.milestones()).containsExactlyInAnyOrder(
                AcademicCalendarQuery.Milestone.REGISTRATION, AcademicCalendarQuery.Milestone.CLASS_START);
        var reply = CourseExamSources.calendarAnswer(opening, List.of(clarified), NOVEMBER);
        assertThat(reply.local()).containsExactly(clarified);
        assertThat(reply.result().content()).contains("2月26日学生报到", "3月1日正式上课", "全体学生",
                "研究生的寒假时间由导师按培养安排确定", "[资料1]").doesNotContain("1月25日");
        assertThat(CourseExamSources.calendarAnswer(opening, List.of(calendar()), NOVEMBER).local()).isEmpty();
        var why = AcademicCalendarQuery.parse("为什么？", history, NOVEMBER).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(why, List.of(clarified), NOVEMBER).result().content())
                .contains("研究生寒假时间由导师").doesNotContain("2月26日");
    }

    @Test
    void undergraduateCohortCanAskForAnOpeningDateDirectlyOrThroughAnEarlierOpeningQuestion() {
        var clarified = calendar();
        clarified.setContent(CALENDAR.replace("2027年2月26日学生报到", "2027年2月26日全体学生报到"));
        var direct = AcademicCalendarQuery.parse("我大二几号返校？", List.of(), NOVEMBER).orElseThrow();
        assertThat(direct.studentGroup()).contains("大二");
        assertThat(CourseExamSources.calendarAnswer(direct, List.of(clarified), NOVEMBER).result().content())
                .contains("2月26日学生报到", "全体学生").doesNotContain("3月1日", "导师");
        var prior = List.of(message(1L, "user", "2027年寒假后什么时候开学？"), message(2L, "assistant", "校历列有日期。"));
        var same = AcademicCalendarQuery.parse("那我大２呢？", prior, NOVEMBER).orElseThrow();
        assertThat(same.studentGroup()).contains("大2");
        assertThat(same.text()).contains("2027年");
        assertThat(CourseExamSources.calendarAnswer(same, List.of(clarified), NOVEMBER).result().content())
                .contains("2月26日学生报到", "3月1日正式上课", "全体学生");
        var different = AcademicCalendarQuery.parse("那2028年呢？", prior, NOVEMBER).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(different, List.of(clarified), NOVEMBER).local()).isEmpty();
        var fall = AcademicCalendarQuery.parse("2026-2027学年第一学期大二几号返校？").orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(fall, List.of(clarified), NOVEMBER).local()).isEmpty();
    }

    @Test
    void followsOneVerifiedSchoolBreakThroughDurationCountdownAndReturn() {
        var initial = message(1L, "user", "2027年什么时候放寒假？");
        var answer = message(2L, "assistant", "上一条回复中的材料还有2026年和2028年。");
        var length = message(3L, "user", "那一共放多少天？");
        var context = List.of(initial, answer, length, message(4L, "assistant", "共三十五天。"));
        var duration = AcademicCalendarQuery.parse(length.getContent(), List.of(initial, answer)).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(duration, List.of(calendar()), NOVEMBER).result().content())
                .contains("2027年1月25日—2月28日", "35 天（含首尾）", "[资料1]");
        var countdown = AcademicCalendarQuery.parse("那还有几天？", context).orElseThrow();
        for (var date : List.of(LocalDate.of(2027, 1, 24), LocalDate.of(2027, 1, 25), LocalDate.of(2027, 1, 26))) {
            assertThat(CourseExamSources.calendarAnswer(countdown, List.of(calendar()), date).result().content())
                    .contains(date.getDayOfMonth() == 24 ? "还有 1 天" : date.getDayOfMonth() == 25 ? "今天开始" : "已开始");
        }
        var registration = AcademicCalendarQuery.parse("几号报到？", context).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(registration, List.of(calendar()), NOVEMBER).result().content())
                .contains("2月26日学生报到").doesNotContain("3月1日", "1月25日");
    }

    @Test
    void onlyCompletedAndUnambiguousCalendarTurnsContributeContext() {
        var answer = message(2L, "assistant", "已查看校历。");
        var winter = message(1L, "user", "2028年什么时候放寒假？");
        var unknown = AcademicCalendarQuery.parse("放几天？", List.of(winter, answer)).orElseThrow();
        assertThat(CourseExamSources.calendarAnswer(unknown, List.of(calendar()), NOVEMBER).local()).isEmpty();
        assertThat(AcademicCalendarQuery.parse("放几天？", List.of(winter))).isEmpty();
        assertThat(AcademicCalendarQuery.parse("放几天？", List.of(winter, answer,
                message(3L, "user", "图书馆开到几点？"), message(4L, "assistant", "请看开馆时间。")))).isEmpty();
        assertThat(AcademicCalendarQuery.parse("一共放几天？", List.of(
                message(1L, "user", "寒假和暑假什么时候放？"), answer))).isEmpty();
        assertThat(AcademicCalendarQuery.parse("几号正式上课？", List.of(
                message(1L, "user", "暑假后什么时候开学？"), answer))).isEmpty();
    }

    @Test
    void graduateBreakNeedsEvidenceForTheTermRequested() {
        var text = "研究生暑假什么时候放？";
        var old = CourseExamSources.reply(LIMIT, text, List.of(calendar()), NOVEMBER).orElseThrow();
        assertThat(old.local()).isEmpty();
        assertThat(old.result().content()).doesNotContain("7月12日");
        var updated = calendar();
        updated.setContent(CALENDAR.replace("共7周。", "共7周。研究生暑假时间由导师结合培养安排确定。"));
        var redo = CourseExamSources.reply(LIMIT, text, List.of(updated), NOVEMBER).orElseThrow();
        assertThat(redo.local()).containsExactly(updated);
        assertThat(redo.result().content()).contains("研究生暑假时间由导师").doesNotContain("7月12日", "49 天");
    }

    private static AiMessage message(long id, String role, String content) {
        var turn = new AiMessage();
        turn.setId(id);
        turn.setRole(role);
        turn.setContent(content);
        return turn;
    }

    @Test
    void wholeCalendarRequestsAlsoNeedTheirRequestedYear() {
        var reply = CourseExamSources.reply(LIMIT, "有2028年校历吗？", List.of(calendar()), NOVEMBER).orElseThrow();
        assertThat(reply.local()).isEmpty();
        assertThat(reply.web()).extracting(source -> source.url()).containsExactly(OfficialWebDestination.ACADEMIC_NOTICES.url());
    }

    @Test
    void personalExamGivesOnlyTheOfficialEntryAndOtherSchoolsUseNormalHandling() {
        var local = List.of(calendar());
        var reply = CourseExamSources.reply(LIMIT, "我这门课的期末考场在哪间教室？", local, NOVEMBER).orElseThrow();
        assertThat(reply.local()).isEmpty();
        assertThat(reply.web()).extracting(source -> source.url()).containsExactly(OfficialWebDestination.ACADEMIC_OFFICE.url());
        assertThat(CourseExamSources.reply(LIMIT, "清华大学寒假啥时候放？", local, NOVEMBER)).isEmpty();
        assertThat(CourseExamSources.isPersonalExamQuestion("本科期末成绩一般多久公布？")).isFalse();
        assertThat(CourseExamSources.isPersonalExamQuestion("我这门课考了多少分？")).isTrue();
    }

    @Test
    void picksTheVocationalRuleEvenWhenAnUndergraduateRuleRanksHigherInSearch() {
        var bachelor = reviewed("全日制本科期末缓考、缺考重修", "https://xsgz.tsguas.edu.cn/bachelor", "本科期末直接缺考须申请重修。");
        var vocational = reviewed("高职期末缺考、补考计分、重考与缓考", "https://jwc.tsguas.edu.cn/vocational",
                "期末直接缺考或被取消考核资格，没有补考资格，可参加重考。");
        var reply = CourseExamSources.reply(LIMIT, "高职期末直接没去还能补考吗？", List.of(bachelor, vocational), NOVEMBER)
                .orElseThrow();
        assertThat(reply.local()).containsExactly(vocational);
        assertThat(reply.result().content()).contains("可参加重考").doesNotContain("须申请重修");
    }

    @ParameterizedTest
    @CsvSource({"本科期末要缓考，考前怎么申请？,缓考申请表", "本科期末成绩一般多久公布？,结课考核后5个工作日"})
    void usesTheRequestedRuleWhenTheSourceAlsoDescribesGradeReview(String question, String expected) {
        var rules = reviewed("全日制本科期末缓考、缺考重修与成绩发布和复核", "https://xsgz.tsguas.edu.cn/rules", """
                成绩复核：成绩公布后10个工作日内提出申请，从公布后算，从考试结束算的5个工作日是发布要求。可先联系学院教学办。
                成绩什么时候公布、多久能查（本科）：任课教师在本课程结课考核后5个工作日内完成成绩录入和发布。
                因病等不能参加结课考核，须在考试前带学生缓考申请表和相关证明到所在学院教学办公室，经学院和教务处批准后方可缓考。
                """);
        var reply = CourseExamSources.reply(LIMIT, question, List.of(rules), NOVEMBER).orElseThrow();
        assertThat(reply.local()).containsExactly(rules);
        assertThat(reply.result().content()).contains(expected).doesNotContain("10个工作日内提出申请");
    }

    private static KnowledgeSearchResult calendar() {
        return reviewed("天津中德2026—2027学年校历", "https://znzz.tsguas.edu.cn/info/1091/3622.htm", CALENDAR);
    }

    private static KnowledgeSearchResult spring2026() {
        return reviewed("天津中德应用技术大学2025—2026学年第二学期校历",
                "https://www.tsguas.edu.cn/__local/E/D3/31/D87E1105C0E387676FDC61A668A_1ACCF7A6_200B5.jpg",
                "春季学期2026年3月9日—2026年7月19日，共19周。第19周为复习考试周，即2026年7月13日—19日。"
                        + "2026年3月6日学生报到，3月9日正式上课。暑假为2026年7月20日—2026年9月6日，共7周。");
    }

    private static KnowledgeSearchResult reviewed(String title, String url, String content) {
        var source = new KnowledgeSearchResult();
        source.setChunkId(1L);
        source.setTitle(title);
        source.setSourceUrl(url);
        source.setContent(content);
        source.setDocumentStatus("PUBLISHED");
        source.setReviewedAt(KnowledgeFreshness.now().minusHours(1));
        return source;
    }
}
