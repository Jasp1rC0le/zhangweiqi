package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.LibraryOpeningQuestion;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class LibraryOpeningHoursTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 19, 21, 10);
    private static final String OPENING_TABLE = """
            图书馆开放时间（官网2025-03-18页面中的时间表，2026-10-09人工读取图片）
            B座二、三楼自主学习空间：周一至周五07:30—22:00；周六日及法定节假日07:30—21:00；考试季6月、12月07:30—22:30。
            B座四楼文社馆、五楼专业馆、六楼科技馆的阅览区和书库：周一至周五08:30—21:00；周六日及法定节假日不开放。
            耕读天地B201、B202、B301—B304、B401—B403：周一至周五08:30—21:00；周六日及法定节假日不开放。
            闭馆前15分钟开始清场提示。节假日及临时公告可能调整。
            """;
    private static final String SEAT_RULES = """
            2026年11月22日图书馆公告和配套附件的座位预约规则。
            开放范围 · 平日07:30–20:30开放预约。区域为二楼后大厅，及耕读天地二楼八、九室、三楼一至四室、四楼五至七室。周六和周日的预约时段仍为07:30–20:30，耕读天地暂时关闭。
            怎么约 · 可用学习通APP，或到图书馆二楼电梯对面用AI互动屏预约。附件列出的可约窗口从所选日期的前两日到当日。时间按半小时选，每笔最多3小时，每人一天最多预约2次。
            怎么签到或暂离 · 预约开始前20分钟至开始后20分钟，扫桌面二维码签到。超时座位会释放并记违约。临时离席先点暂离，30分钟内回来扫码。未按时签到或暂离超时会记违约，30天内累计3次违约会暂停预约7天。
            临时就座 · 空着且无人预约时可临时坐，遇有预约者请让座。
            考试季11月至次年1月，馆方每月最后一个周五清理预约区违规占座的物品。
            余座和个人预约记录以学习通及馆内预约屏显示为准。
            """;
    private static final LocalDateTime SEAT_NOW = LocalDateTime.of(2026, 11, 27, 19, 30);

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "周六晚上九点整到图书馆二楼还能进去自习吗？|21:00 已到闭馆时间|二楼自主学习空间开放 07:30–21:00",
            "周六晚上九点多还能去图书馆自习吗？|21:00–21:59 已到闭馆时间|二、三楼自主学习空间",
            "周六晚上八点半可以去图书馆二、三楼自习吗？|20:30 在开放时段|二、三楼自主学习空间",
            "星期六20:44图书馆二楼还开吗？|20:44 在开放时段|20:45 起提示清场",
            "礼拜六20:45进图书馆三楼还来得及吗？|20:45 已开始清场提示|三楼自主学习空间",
            "周六早上七点三十分可以进图书馆吗？|07:30 在开放时段|07:30–21:00",
            "周六7:29的图书馆还能进吗？|07:29 还未到开放时间|07:30–21:00",
            "周六21:01图书馆二楼还开放吗？|21:01 已过闭馆时间|20:45 起提示清场",
            "周六晚上九点以后图书馆二楼还开吗？|21:00以后 已到闭馆时间|二楼自主学习空间",
            "周一晚上九点十分，图书馆二楼自习区还开吗？|21:10 在开放时段|21:45 起提示清场",
            "周末图书馆六楼书库开门吗？|六楼阅览区和书库按常规安排不开放|馆方公告",
            "法定节假日耕读天地开门吗？|法定节假日耕读天地按常规安排不开放|馆方公告",
            "周一耕读天地 B401 营业到几点？|B401 耕读天地开放 08:30–21:00|20:45 起提示清场",
            "12月12日晚上十点十分还可以去图书馆二楼自习吗？|22:10 在开放时段|07:30–22:30",
            "2026-12-12 22:30图书馆二楼还能进去吗？|22:30 已到闭馆时间|22:15 起提示清场",
            "周六图书馆九点能进去吗？|09:00 在开放时段|21:00 已到闭馆时间",
            "现在图书馆二楼还开吗？|今天 21:10 在开放时段|07:30–22:00",
            "周六图书馆关门前什么时候清场？|20:45 起提示清场|四至六楼阅览区和书库 不开放",
    })
    void decidesTheCorrectBoundaryAndAreaFromThePublishedWindow(String question, String expected, String context) {
        var result = reply(question, List.of(), null);
        assertThat(result.result().content()).contains(expected, context, "按图书馆官网公布的常规表", "[资料1]");
        assertThat(result.result().totalTokens()).isZero();
        assertThat(result.local()).extracting(KnowledgeSearchResult::getSourceUrl).containsExactly(LibraryOpeningHours.SOURCE);
    }

    @Test
    void consecutiveFollowUpsRetainTheDayAndTimeButNeverInventSixthFloorStudyHours() {
        var preceding = user("周六晚上九点多还能去图书馆自习吗？");
        var otherFloor = reply("那六楼呢？", List.of(preceding), null);
        assertThat(otherFloor.result().content()).contains("无法确认六楼这项服务的开放时间");
        var bookRoom = reply("那四楼书库呢？", List.of(preceding, user("那六楼呢？")), null);
        assertThat(bookRoom.result().content()).contains("周六四楼阅览区和书库按常规安排不开放");
        var mondays = reply("那周一呢？", List.of(preceding, user("那四楼书库呢？")), null);
        assertThat(mondays.result().content()).contains("21:00–21:59 已到闭馆时间", "周一四楼阅览区和书库");
        var last = reply("那四楼书库几点关？", List.of(user("周一晚上九点十分，图书馆二楼自习区还开吗？")), null);
        assertThat(last.result().content()).contains("周一四楼阅览区和书库开放 08:30–21:00").doesNotContain("21:10");
    }

    @Test
    void distinguishesARegularSaturdayFromTheNextSaturdayAcrossAnExamMonthBoundary() {
        var sunday = LocalDateTime.of(2026, 11, 29, 14, 0);
        var next = LibraryOpeningQuestion.parse("周六图书馆二楼自习几点关门？", List.of(), null, sunday).orElseThrow();
        var regular = LibraryOpeningQuestion.parse("通常周六图书馆二楼自习几点关门？", List.of(), null, sunday).orElseThrow();
        assertThat(LibraryOpeningHours.answer(next, List.of(source(OPENING_TABLE))).orElseThrow().result().content())
                .contains("07:30–22:30", "2026年12月5日", "表内考试季时段");
        assertThat(LibraryOpeningHours.answer(regular, List.of(source(OPENING_TABLE))).orElseThrow().result().content())
                .contains("常规周六", "07:30–21:00").doesNotContain("12月5日", "22:30");
    }

    @Test
    void paraphrasingMayClarifyIntentWithoutReplacingTheUserClock() {
        var result = reply("周六21:00图书馆二楼呢？", List.of(),
                "周六晚上八点半图书馆二楼还开放吗？");
        assertThat(result.result().content()).contains("21:00 已到闭馆时间").doesNotContain("20:30");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "天津大学的图书馆周六九点还能进去吗", "天津图书馆周六几点关门",
            "图书馆的座位预约九点开始吗", "图书馆九点还能还书吗", "图书馆国庆当天怎么开放",
            "图书馆11月31日21:00还开吗", "图书馆周六21:80能去吗", "图书馆周六八点到九点都可以去吗",
            "把图书馆九点开门翻译成英文", "那宿舍呢", "那体育馆九点呢", "那法定节假日怎么放假"
    })
    void otherFacilitiesServicesAndSpecialDatesContinueThroughOrdinaryResearch(String question) {
        assertThat(LibraryOpeningQuestion.parse(question, List.of(user("图书馆几点开门？")), null, NOW)).isEmpty();
    }

    @Test
    void holidayFollowUpCarriesTheAreaAndLeavesExactAvailabilityToTheLibraryNotice() {
        var prior = user("图书馆二楼自主学习空间晚上九点还能进去吗？");
        var question = LibraryOpeningQuestion.parse("明年元旦呢？", List.of(prior), null, NOW).orElseThrow();
        assertThat(question.day().holiday()).isEqualTo(new LibraryOpeningQuestion.NamedHoliday("元旦", 2027));
        assertThat(question.space()).isEqualTo(LibraryOpeningQuestion.Space.STUDY);
        assertThat(question.floor()).isEqualTo("二楼");
        assertThat(LibraryOpeningHours.answer(question, List.of(source(OPENING_TABLE)))).isEmpty();

        var national = source("国务院放假安排");
        var period = new NationalHolidaySources.HolidayPeriod("元旦", LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 3), national);
        var noNotice = LibraryOpeningHours.holidayAnswer(question, period,
                query -> LibraryOpeningHours.SOURCE_QUERY.equals(query) ? List.of(source(OPENING_TABLE)) : List.of());
        assertThat(noNotice.result().content()).contains("2027年1月1日至1月3日 [资料1]",
                "未核实到馆方", "常规节假日时段供参考 [资料2]", "07:30–21:00")
                .doesNotContain("09:00", "已到闭馆时间", "22:00");
        assertThat(noNotice.web()).extracting(item -> item.url()).containsExactly("https://tsg.tsguas.edu.cn/xwzx/tzgg.htm");

        var notice = source("馆方公告测试文本");
        notice.setTitle("图书馆2027年元旦开放时间调整通知");
        notice.setSourceUrl("https://tsg.tsguas.edu.cn/info/5570/9999.htm");
        var withNotice = LibraryOpeningHours.holidayAnswer(question, period, query -> List.of(notice));
        assertThat(withNotice.result().content()).contains("馆方已公布该假期", "[资料2]").doesNotContain("供参考");
        assertThat(withNotice.local()).containsExactly(national, notice);
        assertThat(LibraryOpeningQuestion.parse("图书馆元旦后几点关门？", List.of(), null, NOW)).isEmpty();
    }

    @Test
    void anInterveningTopicOrAnotherSchoolBreaksTheFollowUp() {
        for (String intervening : List.of("考试成绩去哪查？", "天津大学图书馆晚上几点闭馆？")) {
            assertThat(LibraryOpeningQuestion.parse("那六楼呢？",
                    List.of(user("周六晚上九点多还能去图书馆自习吗？"), user(intervening)),
                    "本校图书馆周六六楼开放吗？", NOW)).isEmpty();
        }
    }

    @Test
    void requiresThePublishedReviewedOfficialTableAndDoesNotTreatEditorialReviewAsRepeal() {
        var question = LibraryOpeningQuestion.parse("周六21:00图书馆几点关门", List.of(), null, NOW).orElseThrow();
        var record = source(OPENING_TABLE);
        record.setReviewAfter(KnowledgeFreshness.now().minusDays(1));
        assertThat(LibraryOpeningHours.answer(question, List.of(record))).isPresent();
        record.setReviewedAt(null);
        assertThat(LibraryOpeningHours.answer(question, List.of(record))).isEmpty();
        record.setReviewedAt(KnowledgeFreshness.now().minusDays(2));
        record.setSourceUrl("https://example.edu/library-hours");
        assertThat(LibraryOpeningHours.answer(question, List.of(record))).isEmpty();
        record.setSourceUrl(LibraryOpeningHours.SOURCE);
        record.setDocumentStatus("DRAFT");
        assertThat(LibraryOpeningHours.answer(question, List.of(record))).isEmpty();
        record.setDocumentStatus("PUBLISHED");
        record.setExpiresAt(KnowledgeFreshness.now().minusDays(1));
        assertThat(LibraryOpeningHours.answer(question, List.of(record))).isEmpty();
        assertThat(LibraryOpeningHours.answer(question, List.of(source("图书馆周六全天开放")))).isEmpty();
    }

    @Test
    void changedHoursInTheVerifiedTableMoveTheCutoff() {
        var question = LibraryOpeningQuestion.parse("周六21:00到图书馆二楼还开吗", List.of(), null, NOW).orElseThrow();
        var amendedTable = OPENING_TABLE.replace("07:30—21:00；考试季", "07:30—21:15；考试季");
        assertThat(LibraryOpeningHours.answer(question, List.of(source(amendedTable))).orElseThrow().result().content())
                .contains("21:00 已开始清场提示", "07:30–21:15").doesNotContain("已到闭馆时间");
    }

    @Test
    void givesSeparatePhysicalHoursAndSeatingHoursForTheSameArea() {
        var notice = seatSource();
        var prior = user("周日晚上九点耕读天地可以预约座位吗？");
        var room = LibraryOpeningQuestion.parseSeatReservation(prior.getContent(), List.of(), SEAT_NOW).orElseThrow();
        assertThat(LibrarySeatReservation.answer(room, List.of(notice), SEAT_NOW.toLocalDate())
                .orElseThrow().result().content()).contains("耕读天地暂停开放");
        var hall = LibraryOpeningQuestion.parseSeatReservation("那二楼后大厅呢？", List.of(prior), SEAT_NOW).orElseThrow();
        assertThat(LibrarySeatReservation.answer(hall, List.of(notice), SEAT_NOW.toLocalDate())
                .orElseThrow().result().content()).contains("周日二楼后大厅的座位预约时段", "07:30–20:30", "21:00 超出");
        var physical = LibraryOpeningQuestion.parse("那几点关门？", List.of(prior, user("那二楼后大厅呢？")), null, SEAT_NOW)
                .orElseThrow();
        assertThat(LibraryOpeningHours.answer(physical, List.of(source(OPENING_TABLE))).orElseThrow().result().content())
                .contains("二、三楼自习区", "07:30–21:00").doesNotContain("20:30");
        var old = LibraryOpeningQuestion.parseSeatReservation("11月21日耕读天地几点可以预约座位？", List.of(), SEAT_NOW)
                .orElseThrow();
        assertThat(LibrarySeatReservation.answer(old, List.of(notice), SEAT_NOW.toLocalDate())).isEmpty();
        notice.setReviewedAt(null);
        assertThat(LibrarySeatReservation.answer(hall, List.of(notice), SEAT_NOW.toLocalDate())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "图书馆怎么预约座位？|学习通预约|每天最多 2 次",
            "图书馆预约座位怎么签到？|扫桌面二维码|开始后 20 分钟",
            "图书馆座位可以暂离多久？|「暂离」|30 分钟内",
            "图书馆座位违约了会怎样？|累计 3 次|暂停预约 7 天",
            "图书馆二楼后大厅还有空位吗？|实时余座|学习通",
            "图书馆座位没预约可以坐吗？|无人预约|可以临时使用",
    })
    void answersPublicSeatRulesFromTheVerifiedNotice(String question, String first, String second) {
        var request = LibraryOpeningQuestion.parseSeatReservation(question, List.of(), SEAT_NOW).orElseThrow();
        var reply = LibrarySeatReservation.answer(request, List.of(seatSource()), SEAT_NOW.toLocalDate()).orElseThrow();
        assertThat(reply.result().content()).contains(first, second, "[资料1]");
        assertThat(reply.local()).extracting(KnowledgeSearchResult::getSourceUrl).containsExactly(LibrarySeatReservation.SOURCE);
    }

    @Test
    void reservationContextDoesNotCrossOtherTopicsOrInventRoomNames() {
        var old = user("图书馆座位怎么预约？");
        assertThat(LibraryOpeningQuestion.parseSeatReservation("怎么签到？", List.of(old), SEAT_NOW).orElseThrow().topics())
                .contains(LibraryOpeningQuestion.SeatTopic.CHECK_IN);
        assertThat(LibraryOpeningQuestion.parseSeatReservation("那周日呢？", List.of(old, user("食堂几点关门？")), SEAT_NOW))
                .isEmpty();
        assertThat(LibraryOpeningQuestion.parseSeatReservation("天津大学图书馆怎么预约座位？", List.of(old), SEAT_NOW))
                .isEmpty();
        var room = LibraryOpeningQuestion.parseSeatReservation("图书馆 B201 周日几点可以预约座位？", List.of(), SEAT_NOW)
                .orElseThrow();
        assertThat(LibrarySeatReservation.answer(room, List.of(seatSource()), SEAT_NOW.toLocalDate()).orElseThrow().result().content())
                .contains("按学习通中的区域名称核对").doesNotContain("B201耕读天地");
    }

    @Test
    void derivesCleanupDatesFromThePublishedSeasonAndRetainsMonthlyFollowUps() {
        var notice = seatSource();
        var nextDay = SEAT_NOW.plusDays(1);
        var initial = user("图书馆什么时候清理占座物品？");
        var plan = LibraryOpeningQuestion.parseSeatReservation(initial.getContent(), List.of(), nextDay).orElseThrow();
        var next = LibrarySeatReservation.answer(plan, List.of(notice), nextDay.toLocalDate()).orElseThrow();
        assertThat(next.result().content()).contains("下一次例行清理是 2026年12月25日（周五）", "预约区违规占座的物品", "[资料1]")
                .doesNotContain("20:30");
        assertThat(next.local()).containsExactly(notice);

        var december = user("那十二月呢？");
        var explicit = LibraryOpeningQuestion.parseSeatReservation(december.getContent(), List.of(initial), nextDay).orElseThrow();
        assertThat(LibrarySeatReservation.answer(explicit, List.of(notice), nextDay.toLocalDate()).orElseThrow().result().content())
                .contains("当月清理日为 2026年12月25日");
        var hour = LibraryOpeningQuestion.parseSeatReservation("那几点清理？", List.of(initial, december), nextDay).orElseThrow();
        assertThat(LibrarySeatReservation.answer(hour, List.of(notice), nextDay.toLocalDate()).orElseThrow().result().content())
                .contains("12月25日", "具体执行时刻以馆方当期通知为准").doesNotContain("20:30");
        var january = LibraryOpeningQuestion.parseSeatReservation("那1月呢？", List.of(initial, december), nextDay).orElseThrow();
        assertThat(LibrarySeatReservation.answer(january, List.of(notice), nextDay.toLocalDate()).orElseThrow().result().content())
                .contains("2027年1月29日").doesNotContain("2026年1月");
        var later = LibraryOpeningQuestion.parseSeatReservation("那明年12月呢？", List.of(initial), nextDay).orElseThrow();
        assertThat(LibrarySeatReservation.answer(later, List.of(notice), nextDay.toLocalDate()).orElseThrow().result().content())
                .contains("所问月份的安排请以馆方当期通知为准").doesNotContain("12月25日");
        assertThat(LibraryOpeningQuestion.parseSeatReservation("那十二月呢？",
                List.of(initial, user("食堂几点关门？")), nextDay)).isEmpty();
    }

    @Test
    void acceptsTheOfficialNoticeWordingAndLimitsProjectionsAfterTheSeason() {
        var notice = seatSource();
        notice.setContent("""
                一、预约座位区域：二楼后大厅、耕读天地。
                二、预约时段：周一至周五（07：30-20：30）全部区域开放，周六、周日（07：30-20：30）“耕读天地”暂不开放。
                单次最多预约时长为3小时，每人每天最多可预约2次。
                考试季期间（11月至次年1月），图书馆于每月最后一个周五，对违规占用预约区座位的物品进行清理。
                """);
        var plan = LibraryOpeningQuestion.parseSeatReservation("图书馆这个月什么时候清座？", List.of(), SEAT_NOW).orElseThrow();
        assertThat(LibrarySeatReservation.answer(plan, List.of(notice), SEAT_NOW.toLocalDate()).orElseThrow().result().content())
                .contains("2026年11月27日（周五）");
        var later = LocalDateTime.of(2027, 2, 1, 10, 0);
        var next = LibraryOpeningQuestion.parseSeatReservation("图书馆下一次什么时候清理占座物品？", List.of(), later).orElseThrow();
        assertThat(LibrarySeatReservation.answer(next, List.of(notice), later.toLocalDate()).orElseThrow().result().content())
                .contains("下一次安排请查看馆方公告").doesNotContain("2月26日");
        var seats = LibraryOpeningQuestion.parseSeatReservation("周日二楼后大厅几点可以预约座位？", List.of(), SEAT_NOW).orElseThrow();
        assertThat(LibrarySeatReservation.answer(seats, List.of(notice), SEAT_NOW.toLocalDate()).orElseThrow().result().content())
                .contains("周日二楼后大厅的座位预约时段", "07:30–20:30");
    }

    @Test
    void parsesTheReviewedCopyUsedByThePublicKnowledgeBase() {
        var question = LibraryOpeningQuestion.parse("周六21:00图书馆二楼还开吗", List.of(), null, NOW).orElseThrow();
        var publishedText = """
                二、三楼自主学习空间：平日7:30至22:00，周六、周日及法定节假日7:30至21:00。时间表另列6月、12月考试季7:30至22:30。
                四楼文社馆、五楼专业馆、六楼科技馆的阅览区和书库：工作日8:30至21:00，周末及法定节假日不开放。
                耕读天地B201、B202、B301至B304、B401至B403：工作日8:30至21:00，周末及法定节假日不开放。
                闭馆前15分钟开始清场提示。
                """;
        assertThat(LibraryOpeningHours.answer(question, List.of(source(publishedText))).orElseThrow().result().content())
                .contains("21:00 已到闭馆时间", "20:45 起提示清场", "[资料1]");
    }

    @Test
    void approximateArrivalsKeepTheBoundaryWithoutClaimingAnExactStatus() {
        for (String question : List.of("周六晚上快九点到图书馆二楼能进吗？", "周一晚上九点半左右图书馆四楼还开吗？")) {
            assertThat(reply(question, List.of(), null).result().content())
                    .contains("20:45 起提示清场", "建议在清场提示前到馆")
                    .doesNotContain("在开放时段", "已到闭馆时间", "已过闭馆时间");
        }
    }

    private static CampusSourcesReply reply(String question, List<AiMessage> history, String resolved) {
        var parsed = LibraryOpeningQuestion.parse(question, history, resolved, NOW).orElseThrow();
        return LibraryOpeningHours.answer(parsed, List.of(source(OPENING_TABLE))).orElseThrow();
    }

    private static KnowledgeSearchResult source(String table) {
        var source = new KnowledgeSearchResult();
        source.setDocumentId(14L);
        source.setChunkId(42L);
        source.setSourceUrl(LibraryOpeningHours.SOURCE);
        source.setDocumentStatus("PUBLISHED");
        source.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        source.setContent(table);
        return source;
    }

    private static KnowledgeSearchResult seatSource() {
        var record = source(SEAT_RULES);
        record.setSourceUrl(LibrarySeatReservation.SOURCE);
        record.setPublishedAt(LocalDateTime.of(2026, 11, 22, 16, 0));
        return record;
    }

    private static AiMessage user(String message) {
        var turn = new AiMessage();
        turn.setRole("user");
        turn.setContent(message);
        return turn;
    }
}
