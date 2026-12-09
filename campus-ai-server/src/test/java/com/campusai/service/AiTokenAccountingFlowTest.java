package com.campusai.service;

import com.campusai.ai.client.AiModelClient;
import com.campusai.ai.model.AiChatMessage;
import com.campusai.ai.model.AiModelResult;
import com.campusai.ai.usage.AiDailyQuotaService;
import com.campusai.ai.usage.AiQuotaExceededException;
import com.campusai.ai.usage.AiQuotaExceededException.Scope;
import com.campusai.conversation.entity.AiConversation;
import com.campusai.dto.CreateMessageRequest;
import com.campusai.dto.WebSourceResponse;
import com.campusai.exception.AiModelBusyException;
import com.campusai.exception.AiModelException;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.mapper.*;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.CetAdmissionNotice;
import com.campusai.search.OfficialWebResearchService;
import com.campusai.search.WebSearchOutcome;
import com.campusai.search.WebSearchService;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;
import com.campusai.service.impl.AiMessageServiceImpl;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.*;
import java.time.LocalDateTime;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real JDBC quota accounting with deterministic model responses; no paid API calls. */
class AiTokenAccountingFlowTest {
    private final AiMessageMapper messages = mock(AiMessageMapper.class);
    private final AiModelClient model = mock(AiModelClient.class);
    private final KnowledgeSearchService knowledge = mock(KnowledgeSearchService.class);
    private final WebSearchService web = mock(WebSearchService.class);
    private final AiMessageCitationMapper citations = mock(AiMessageCitationMapper.class);
    private final AiConversationMapper conversations = mock(AiConversationMapper.class);
    private final UserMapper users = mock(UserMapper.class);
    private static final String ORAL_PDF = "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET-SET.pdf?v=262.2";
    private AiDailyQuotaService quota;
    private AiMessageServiceImpl service;
    private CreateMessageRequest request;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,role VARCHAR(20),status INT)");
        jdbc.execute("INSERT INTO users VALUES(3,'STUDENT',1)");
        jdbc.execute("CREATE TABLE ai_daily_token_quota (user_id BIGINT, usage_date DATE, used_tokens INT, PRIMARY KEY(user_id, usage_date))");
        jdbc.execute("CREATE TABLE ai_token_reservations(id VARCHAR(36) PRIMARY KEY,user_id BIGINT,usage_date DATE,reserved_tokens INT,actual_tokens INT,state VARCHAR(16),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        quota = new AiDailyQuotaService(jdbc, 60000);
        var conversation = new AiConversation();
        conversation.setId(9L);
        conversation.setUserId(3L);
        when(conversations.findByIdAndUserId(9L, 3L)).thenReturn(conversation);
        var user = new User();
        user.setId(3L);
        user.setRole("STUDENT");
        user.setSchoolId(1L);
        when(users.findById(3L)).thenReturn(user);
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of());
        var stored = new HashMap<Long, AiMessage>();
        var ids = new AtomicLong();
        when(messages.insert(any())).thenAnswer(call -> {
            AiMessage message = call.getArgument(0);
            message.setId(ids.incrementAndGet());
            stored.put(message.getId(), message);
            return 1;
        });
        when(messages.findById(anyLong())).thenAnswer(call -> stored.get(call.getArgument(0)));
        when(citations.insert(anyLong(), anyLong(), anyInt())).thenReturn(1);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge,
                web, (userId, messageId, result) -> {}, quota);
        request = new CreateMessageRequest();
        request.setModel("kimi");
        request.setContent("帮我整理一个研究提纲");
    }

    @Test
    void streamsAndSettlesActualUsageRatherThanRequestCount() {
        when(model.streamChat(anyList(), any(), any())).thenAnswer(call -> {
            assertThat(quota.status(3L).used()).isGreaterThanOrEqualTo(6000);
            Consumer<String> delta = call.getArgument(2);
            delta.accept("研究提纲");
            return new AiModelResult("kimi", "test-model", "研究提纲", 300, 120, 420);
        });
        var output = new StringBuilder();
        var result = service.streamChat(3L, 9L, request, output::append);
        assertThat(result).isNotNull();
        assertThat(output).hasToString("研究提纲");
        assertThat(quota.status(3L).used()).isEqualTo(420);
        assertThat(quota.status(3L).remaining()).isEqualTo(59580);
        assertThat(quota.status(3L).unit()).isEqualTo("tokens");
    }

    @Test void streamsTheCurrentCetResultPlanWithItsOfficialSourcesWithoutCallingTheModel() {
        request.setModel("standard");
        request.setContent("英语四级什么时候出成绩？");
        try (var clock = mockStatic(KnowledgeFreshness.class, CALLS_REAL_METHODS)) {
            clock.when(KnowledgeFreshness::now).thenReturn(LocalDateTime.of(2026, 11, 29, 14, 0));
            var output = new StringBuilder();
            var reply = service.streamChat(3L, 9L, request, output::append);
            assertThat(output.toString()).contains("计划", "2027 年 2 月底").doesNotContain("准考证");
            assertThat(reply.getAssistantMessage().getContent()).isEqualTo(output.toString());
            assertThat(reply.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(
                    "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=261.1",
                    "https://cjcx.neea.edu.cn/xhtml1/folder/21033/653-1.htm");
        }
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model, web);
    }

    @Test
    void answersAProvidedNoticeFromItsOriginalWithNoSearchOrPriorAnswerInThePrompt() {
        var official = mock(OfficialWebResearchService.class);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        String url = "https://jwc.tsguas.edu.cn/info/1887/5349.htm";
        String focus = "按这份公告回答，第20周安排什么？";
        String fact = "第20周为复习考试周。";
        var original = new WebSearchResult("合成教学事务指南", url, fact, "2026-09-03", Evidence.OFFICIAL_ARTICLE);
        var previous = previousSourcesReply();
        previous.setContent("前一轮误把复习考试周写成第19周。");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));
        when(official.readProvidedNotices(argThat(selected ->
                selected.urls().equals(List.of(url)) && selected.focus().equals(focus))))
                .thenReturn(new WebSearchOutcome(WebSearchOutcome.State.COMPLETED, List.of(original)));
        request.setModel("standard");
        request.setContent(focus + " <" + url + ">");
        when(model.streamChat(anyList(), any(), any())).thenAnswer(call -> {
            List<AiChatMessage> inputs = call.getArgument(0);
            assertThat(inputs).hasSize(2);
            assertThat(inputs.get(0).content()).contains(fact, url, "本轮只据用户给出的链接").doesNotContain("第19周");
            assertThat(inputs.get(1).content()).isEqualTo(focus);
            Consumer<String> delta = call.getArgument(2);
            delta.accept(fact + " [网络1]");
            return new AiModelResult("test", "official-notice", fact + " [网络1]", 12, 5, 17);
        });

        var streamed = new StringBuilder();
        var answer = service.streamChat(3L, 9L, request, streamed::append);
        assertThat(streamed).hasToString(fact + " [网络1]");
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(url);
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getEvidence).containsExactly(Evidence.OFFICIAL_ARTICLE);
        assertThat(quota.status(3L).used()).isEqualTo(17);
        verifyNoInteractions(knowledge, web, citations);
    }

    @Test
    void usesVerifiedSchoolCalendarForBundledDatesWithoutCallingTheModel() {
        var official=mock(OfficialWebResearchService.class);
        when(official.usesZhongdeAcademicNotices(1L)).thenReturn(true);
        service=new AiMessageServiceImpl(conversations,messages,citations,
                mock(AiMessageFeedbackMapper.class),users,model,knowledge,web,(userId,messageId,result)->{},quota,null,official);
        var calendar=reviewedSource(96L,"https://znzz.tsguas.edu.cn/info/1091/3622.htm","""
                秋季学期2026年9月7日—2027年1月24日，共20周。第20周为复习考试周，即2027年1月18日—24日。
                寒假为2027年1月25日—2月28日，共5周。2027年2月26日学生报到，3月1日正式上课。
                春季学期2027年3月1日—7月11日，共19周。第19周为复习考试周，即7月5日—11日。
                """);
        calendar.setTitle("天津中德2026—2027学年校历");
        when(knowledge.search(eq(1L),contains("校历"))).thenReturn(List.of(calendar));
        request.setModel("standard");
        request.setContent("2026—2027学年秋季期末考试周、寒假、春季报到和正式上课分别是哪几天？");
        var deltas=new StringBuilder();
        var answer=service.streamChat(3L,9L,request,deltas::append);
        assertThat(deltas.toString()).contains("1月18日—24日","1月25日—2月28日",
                "2月26日学生报到","3月1日正式上课","[资料1]");
        assertThat(answer.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model,web);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027年1月1日21:00图书馆二楼还开吗？", "那2027年元旦呢？"})
    void libraryHolidayReplyUsesBothReviewedSourcesAndKeepsTheArea(String question) {
        var official = mock(OfficialWebResearchService.class);
        when(official.usesZhongdeAcademicNotices(1L)).thenReturn(true);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        var national = reviewedSource(97L, "https://www.gov.cn/zhengce/content/202611/content_7085101.htm", """
                元旦 | 2027-01-01 | 2027-01-03 | 无
                春节 | 2027-02-05 | 2027-02-13 | 2027-01-31,2027-02-14
                清明节 | 2027-04-03 | 2027-04-05 | 无
                劳动节 | 2027-05-01 | 2027-05-05 | 2027-05-08
                端午节 | 2027-06-09 | 2027-06-09 | 无
                中秋节 | 2027-09-15 | 2027-09-15 | 无
                国庆节 | 2027-10-01 | 2027-10-07 | 2027-09-26,2027-10-09
                """);
        national.setTitle("国务院办公厅关于2027年部分节假日安排的通知");
        national.setSourceDepartment("国务院办公厅");
        var opening = reviewedSource(98L, "https://tsg.tsguas.edu.cn/info/5756/7893.htm", """
                二、三楼自主学习空间：平日7:30至22:00，周六、周日及法定节假日7:30至21:00。时间表另列6月、12月考试季7:30至22:30。
                四楼文社馆、五楼专业馆、六楼科技馆的阅览区和书库：工作日8:30至21:00，周末及法定节假日不开放。
                耕读天地B201、B202、B301至B304、B401至B403：工作日8:30至21:00，周末及法定节假日不开放。
                闭馆前15分钟开始清场提示。
                """);
        opening.setTitle("图书馆开馆时间");
        when(knowledge.search(1L, "2027年 国务院办公厅 全国 部分节假日安排 放假调休")).thenReturn(List.of(national));
        when(knowledge.search(1L, "图书馆开馆时间 自主学习空间 耕读天地")).thenReturn(List.of(opening));
        var previous = new AiMessage();
        previous.setRole("user");
        previous.setContent("图书馆二楼自主学习空间开放到几点？");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));

        request.setModel("standard");
        request.setContent(question);
        var deltas = new StringBuilder();
        var answer = service.streamChat(3L, 9L, request, deltas::append);
        assertThat(deltas.toString()).contains("2027年1月1日至1月3日 [资料1]", "馆方", "二楼自主学习空间",
                "07:30–21:00", "[资料2]", "[网络1]").doesNotContain("22:00", "21:00 在开放时段");
        assertThat(answer.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(answer.getUserMessage().getContent()).isEqualTo(question);
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl)
                .containsExactly("https://tsg.tsguas.edu.cn/xwzx/tzgg.htm");
        assertThat(quota.status(3L).used()).isZero();
        verify(citations).insert(anyLong(), eq(97L), eq(1));
        verify(citations).insert(anyLong(), eq(98L), eq(2));
        verifyNoInteractions(model, web);
    }

    @Test
    void reservationFollowUpStreamsTheExactAreaWithoutConfusingOpeningTime() {
        var official = mock(OfficialWebResearchService.class);
        when(official.usesZhongdeAcademicNotices(1L)).thenReturn(true);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        var notice = reviewedSource(99L, "https://tsg.tsguas.edu.cn/info/5570/8480.htm",
                "平日07:30–20:30开放预约。区域为二楼后大厅，及耕读天地指定区域。周六和周日的预约时段仍为07:30–20:30，耕读天地暂时关闭。"
                        + "\n预约开始前20分钟至开始后20分钟，扫桌面二维码签到。");
        notice.setTitle("关于图书馆加强预约座位管理的通知");
        notice.setPublishedAt(java.time.LocalDateTime.of(2026, 11, 22, 8, 0));
        when(knowledge.search(eq(1L), contains("座位预约 管理 通知"))).thenReturn(List.of(notice));
        var previous = new AiMessage();
        previous.setRole("user");
        previous.setContent("周日晚上九点耕读天地可以预约座位吗？");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));
        request.setModel("standard");
        request.setContent("那二楼后大厅呢？");

        var output = new StringBuilder();
        var result = service.streamChat(3L, 9L, request, output::append);
        assertThat(output.toString()).contains("周日二楼后大厅的座位预约时段", "07:30–20:30", "21:00 超出", "[资料1]")
                .doesNotContain("闭馆时间");
        assertThat(result.getUserMessage().getContent()).isEqualTo("那二楼后大厅呢？");
        assertThat(result.getAssistantMessage().isSourcesOnly()).isTrue();
        request.setContent("怎么签到？");
        var arrival = service.chat(3L, 9L, request);
        assertThat(arrival.getAssistantMessage().getContent()).contains("扫桌面二维码签到", "开始后 20 分钟")
                .doesNotContain("课堂签到");
        verify(citations, times(2)).insert(anyLong(), eq(99L), eq(1));
        verifyNoInteractions(model, web);
    }

    @Test
    void anUnreadableProvidedNoticeDoesNotSearchForAReplacementOrCallTheModel() {
        var official = mock(OfficialWebResearchService.class);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        request.setModel("standard");
        request.setContent("请按 https://jwc.tsguas.edu.cn/info/1887/5349.htm 核对安排");
        when(official.readProvidedNotices(any())).thenReturn(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of()));

        var reply = service.chat(3L, 9L, request);

        assertThat(reply.getAssistantMessage().getContent()).contains("没读到你发来的公告正文");
        assertThat(reply.getWebSources()).isEmpty();
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model, knowledge, web, citations);
    }

    @Test
    void campusDeadlineWithOnlyUnopenedSourcesReturnsLinksWithoutModelClaims() {
        String question = "联网查一下学校今年助学金申请什么时候截止？";
        request.setModel("standard");
        request.setContent(question);
        var hit = new WebSearchResult("合成助学金检索结果", "https://example.edu/notice",
                "未经核对的摘要说11月29日截止。", "", Evidence.SEARCH_SUMMARY);
        when(web.search(question)).thenReturn(List.of(hit));
        when(model.chat(anyList(), any())).thenReturn(new AiModelResult("test", "unverified", "11月29日截止", 1, 1, 2));

        var answer = service.chat(3L, 9L, request);

        assertThat(answer.getAssistantMessage().getContent()).contains("找到了相关网页入口")
                .doesNotContain("11月29日");
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(hit.url());
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getEvidence).containsExactly(Evidence.SEARCH_SUMMARY);
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model);
    }

    @Test
    void verifiedCampusAnswerCanUseOfficialBodyWithoutFeedingContradictorySummariesToTheModel() {
        String question = "联网核对学校2026年下半年英语六级口语是哪天？";
        request.setModel("standard");
        request.setContent(question);
        String knownDate = "2026年下半年英语六级口语考试日期为11月22日，具体场次以准考证为准。";
        var original = new WebSearchResult("2026年下半年大学英语四、六级考试报名通知",
                "https://jwc.tsguas.edu.cn/info/1887/5350.htm", knownDate, "2026-09-09", Evidence.OFFICIAL_ARTICLE);
        var lead = new WebSearchResult("2026年下半年六级口语11月29日举行",
                "https://example.edu/untested", "摘要给出未核验日期11月29日。", "", Evidence.SEARCH_SUMMARY);
        when(web.search(question)).thenReturn(List.of(original, lead));
        when(model.streamChat(anyList(), any(), any())).thenAnswer(call -> {
            List<AiChatMessage> inputs = call.getArgument(0);
            assertThat(inputs.get(0).content()).contains(knownDate, original.url())
                    .doesNotContain(lead.title(), "摘要给出未核验日期");
            Consumer<String> delta = call.getArgument(2);
            delta.accept(knownDate + " [网络1]");
            return new AiModelResult("test", "official-notice", knownDate + " [网络1]", 12, 5, 17);
        });

        var output = new StringBuilder();
        var answer = service.streamChat(3L, 9L, request, output::append);
        assertThat(output).hasToString(knownDate + " [网络1]");
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(original.url(), lead.url());
        assertThat(quota.status(3L).used()).isEqualTo(17);
    }

    @Test
    void aPastUpgradeAdmissionsNoticeCannotAnswerTheRequestedYear() {
        String question = "2027年专升本几号报名？";
        request.setModel("standard");
        request.setContent(question);
        var previous = source(221L, "https://zs.tsguas.edu.cn/info/1008/1001.htm");
        previous.setTitle("2026年高职升本科招生考试报名通知");
        previous.setContent("合成旧通知：报名截止为12月20日，下一年度具体安排以新通知为准。");
        when(knowledge.search(1L, question)).thenReturn(List.of(previous));
        when(web.search(question)).thenReturn(List.of(new WebSearchResult("2027年高职升本科招生入口",
                "https://zs.tsguas.edu.cn/", "", "", Evidence.OFFICIAL_INDEX_LINK)));
        when(model.chat(anyList(), any())).thenReturn(new AiModelResult("test", "unverified", "12月20日截止", 1, 1, 2));

        var answer = service.chat(3L, 9L, request);

        assertThat(answer.getAssistantMessage().getContent()).contains("还没核实", "2027").doesNotContain("12月20日");
        assertThat(answer.getSources()).isEmpty();
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly("https://zs.tsguas.edu.cn/");
        verifyNoInteractions(model);
    }

    @Test
    void theOfficialAttachmentIndexPreservesTheExactNoticeWithoutGuessingAMissingDate() {
        request.setModel("standard");
        String url = "https://zs.tsguas.edu.cn/info/1008/1911.htm";
        var notice = new WebSearchResult("2027年高职升本科招生考试考生须知", url,
                "5-物流管理专业-2027年高职升本科专业基础考试大纲.pdf",
                "2026-10-21", Evidence.OFFICIAL_ATTACHMENT_INDEX);
        when(web.search(anyString())).thenReturn(List.of(notice));
        request.setContent("2027年专升本几号报名？");
        var output = new StringBuilder();
        var stream = service.streamChat(3L, 9L, request, output::append);
        assertThat(output.toString()).contains("官网通知", "核对附件", "[网络1]").doesNotContain("10月21日");
        assertThat(stream.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(url);
        assertThat(stream.getWebSources()).extracting(WebSourceResponse::getEvidence)
                .containsExactly(Evidence.OFFICIAL_ATTACHMENT_INDEX);

        request.setContent("2027年专升本物流管理考试大纲在哪里？");
        var outline = service.chat(3L, 9L, request);
        assertThat(outline.getAssistantMessage().getContent()).contains("物流管理的考试大纲", "[网络1]");
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model);
    }

    @Test
    void admissionsApplicationLinksTheMatchingPlanWithoutUsingAPublicationDateAsEvidence() {
        request.setModel("standard");
        request.setContent("2026年退役大学生专升本几号报名？");
        String title = "2026年高职升本科退役大学生专业课考试报名、确认及考试实施方案";
        String primary = title + ".pdf";
        String generic = "附件1-学信网报告获取步骤.pdf";
        String url = "https://zs.tsguas.edu.cn/info/1008/1822.htm";
        String download = "https://zs.tsguas.edu.cn/system/_content/download.jsp?owner=100&urltype=news.DownloadAttachUrl&wbfileid=";
        var attachment = new WebSearchResult(title, url, generic + "\n" + primary, "2026-03-30",
                Evidence.OFFICIAL_ATTACHMENT_INDEX, Map.of(primary, download + "301", generic, download + "302"));
        when(web.search(anyString())).thenReturn(List.of(attachment));

        var reply = service.chat(3L, 9L, request);
        assertThat(reply.getAssistantMessage().getContent()).contains("[打开官网报名方案](" + download + "301)")
                .doesNotContain("3月30日", download + "302");
        assertThat(reply.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(url);
        verifyNoInteractions(model);
    }

    @Test
    void comparesBothAdmissionAttachmentIndexesWithoutUsingPublicationDates() {
        String question = "2026年普通和退役专升本的报名时间分别是什么时候？";
        request.setModel("standard");
        request.setContent(question);
        String normal = "https://zs.tsguas.edu.cn/info/1008/1812.htm";
        String retired = "https://zs.tsguas.edu.cn/info/1008/1822.htm";
        when(web.search(anyString())).thenReturn(List.of(
                new WebSearchResult("2026年高职升本科退役大学生专业课报名通知", retired,
                        "退役大学生报名方案.pdf", "2026-03-30", Evidence.OFFICIAL_ATTACHMENT_INDEX),
                new WebSearchResult("2026年高职升本科专业课报名通知", normal,
                        "普通考生报名方案.pdf", "2025-12-17", Evidence.OFFICIAL_ATTACHMENT_INDEX)));

        var output = new StringBuilder();
        var reply = service.streamChat(3L, 9L, request, output::append);
        assertThat(output.toString()).contains("2026 年普通考生", "2026 年退役大学生", "[网络1]", "[网络2]")
                .doesNotContain("3月30日", "12月17日");
        assertThat(reply.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(normal, retired);
        verifyNoInteractions(model);
    }

    @Test
    void separatesAnArchivedVerifiedDeadlineFromANewerAttachmentOnlyNotice() {
        String question = "2026年和2027年专升本报名截止时间对比";
        request.setModel("standard");
        request.setContent(question);
        var archived = source(222L, "https://zs.tsguas.edu.cn/info/1008/1812.htm");
        archived.setTitle("2026年高职升本科报名通知");
        archived.setContent("合成报名开始12月11日。合成报名截止12月20日。");
        archived.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        String next = "https://zs.tsguas.edu.cn/info/1008/1911.htm";
        when(knowledge.search(1L, question)).thenReturn(List.of(archived));
        when(web.search(anyString())).thenReturn(List.of(new WebSearchResult("2027年高职升本科招生考试考生须知",
                next, "2027年考生须知.pdf", "2026-10-21", Evidence.OFFICIAL_ATTACHMENT_INDEX)));

        var reply = service.chat(3L, 9L, request);
        assertThat(reply.getAssistantMessage().getContent()).contains(
                "2026 年普通考生", "合成报名截止12月20日", "[资料1]", "2027 年普通考生", "核对附件", "[网络1]")
                .doesNotContain("12月11日", "10月21日");
        assertThat(reply.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(next);
        verifyNoInteractions(model);
    }

    @Test
    void comparisonMarksTheMissingCandidateCategoryInsteadOfReusingAnOrdinaryNotice() {
        request.setModel("standard");
        request.setContent("2027年普通与退役两类专升本什么时候报名？");
        String url = "https://zs.tsguas.edu.cn/info/1008/1911.htm";
        when(web.search(anyString())).thenReturn(List.of(new WebSearchResult("2027年高职升本科普通考生报名通知",
                url, "合成报名时间为1月10日。", "2026-10-21", Evidence.OFFICIAL_ARTICLE)));

        var answer = service.chat(3L, 9L, request);
        assertThat(answer.getAssistantMessage().getContent())
                .contains("2027 年普通考生** 合成报名时间为1月10日。 [网络1]", "2027 年退役大学生** 暂未核实到对应公告。");
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(url);
        verifyNoInteractions(model);
    }

    @Test
    void aProvidedAdmissionNoticeLinksTheRightAttachmentWithoutClaimingItWasRead() {
        var official = mock(OfficialWebResearchService.class);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        String url = "https://zs.tsguas.edu.cn/info/1008/1911.htm";
        String download = "https://zs.tsguas.edu.cn/system/_content/download.jsp?owner=100&urltype=news.DownloadAttachUrl&wbfileid=";
        String guide = "2027年高职升本科考试考生须知.pdf";
        String outline = "5-物流管理专业-考试大纲.pdf";
        var evidence = new WebSearchResult("2027年高职升本科考试考生须知", url, guide + "\n" + outline,
                "2026-10-21", Evidence.OFFICIAL_ATTACHMENT_INDEX, Map.of(guide, download + "200", outline, download + "201"));
        when(official.readProvidedNotices(any())).thenReturn(new WebSearchOutcome(WebSearchOutcome.State.COMPLETED, List.of(evidence)));
        request.setModel("standard");
        request.setContent("这份通知说什么时候报名？ " + url);
        var timing = service.chat(3L, 9L, request);
        assertThat(timing.getAssistantMessage().getContent()).contains("还需核对附件", "[打开官网考生须知](" + download + "200)")
                .doesNotContain("10月21日", download + "201");
        assertThat(timing.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(url);

        request.setContent("物流管理的大纲在哪？ " + url);
        var syllabus = service.chat(3L, 9L, request);
        assertThat(syllabus.getAssistantMessage().getContent()).contains("大纲正文还需核对", "[打开物流管理考试大纲](" + download + "201)")
                .doesNotContain(download + "200");
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model, knowledge, web, citations);
    }

    @Test
    void aShortFollowUpKeepsTheLastVerifiedAttachmentIndexWithoutCallingAModel() {
        var official = mock(OfficialWebResearchService.class);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        String question = "那物流管理的大纲在哪？";
        request.setModel("standard");
        request.setContent(question);
        var notice = new WebSearchResult("2027年高职升本科招生考试考生须知",
                "https://zs.tsguas.edu.cn/info/1008/1911.htm", "5-物流管理专业-考试大纲.pdf",
                "2026-10-21", Evidence.OFFICIAL_ATTACHMENT_INDEX);
        var previous = previousSourcesReply();
        previous.setContent("具体安排需要核对附件。[网络1]");
        previous.setWebSourcesJson(WebSourceResponse.snapshot(List.of(notice), true));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));
        when(official.planPublicScope(eq(1L), contains(notice.title()))).thenReturn(List.of("zs.tsguas.edu.cn"));
        when(official.readReferencedOriginal(argThat(source -> source.getUrl().equals(notice.url())), eq(question)))
                .thenReturn(Optional.of(notice));

        var answer = service.chat(3L, 9L, request);
        assertThat(answer.getAssistantMessage().getContent()).contains("物流管理的考试大纲", "[网络1]");
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(notice.url());
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model, web);
    }

    @Test
    void synchronousReplyAlsoSettlesActualTokens() {
        when(model.chat(anyList(), any())).thenReturn(new AiModelResult("kimi", "test", "提纲", 200, 50, 250));
        service.chat(3L, 9L, request);
        assertThat(quota.status(3L).used()).isEqualTo(250);
    }

    @Test
    void usesReportedInputAndOutputWhenProviderOmitsTotal() {
        when(model.chat(anyList(), any())).thenReturn(new AiModelResult("kimi", "test", "提纲", 300, 80, null));
        service.chat(3L, 9L, request);
        assertThat(quota.status(3L).used()).isEqualTo(380);
    }

    @Test
    void fallsBackToTextEstimateWhenProviderOmitsUsage() {
        when(model.chat(anyList(), any())).thenReturn(new AiModelResult("kimi", "test", "提纲", null, null, null));
        service.chat(3L, 9L, request);
        assertThat(quota.status(3L).used()).isBetween(1, 5999);
    }

    @Test
    void settlementAcrossMidnightUsesOriginalReservationDay() {
        var yesterday = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(1);
        jdbc.update("INSERT INTO ai_daily_token_quota VALUES (?, ?, ?)", 3L, java.sql.Date.valueOf(yesterday), 6000);
        String reservationId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO ai_token_reservations(id,user_id,usage_date,reserved_tokens,state) VALUES (?,?,?,?,?)",
                reservationId, 3L, java.sql.Date.valueOf(yesterday), 6000, "RESERVED");
        quota.settle(3L, new com.campusai.ai.usage.AiCallAdmission.Reservation(yesterday, 6000, reservationId), 420);
        assertThat(quota.status(3L).used()).isZero();
        assertThat(jdbc.queryForObject("SELECT used_tokens FROM ai_daily_token_quota WHERE usage_date=?",
                Integer.class, java.sql.Date.valueOf(yesterday))).isEqualTo(420);
    }

    @Test
    void failuresReleaseReservation() {
        when(model.streamChat(anyList(), any(), any())).thenThrow(new IllegalStateException("provider unavailable"));
        assertThatThrownBy(() -> service.streamChat(3L, 9L, request, text -> {})).hasMessage("provider unavailable");
        assertThat(quota.status(3L).used()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "true, true"})
    void knownModelOutageAnswersFromReviewedSourcesAndReleasesTheReservation(boolean streaming, boolean busy) {
        String question = "只用知识库，学校奖学金的申请流程在哪？";
        request.setModel("standard");
        request.setContent(question);
        var current = reviewedSource(17L, "https://school.example.edu/awards",
                "学校奖学金申请先在学生服务大厅提交。仅限本次评选范围内的在校生。");
        when(knowledge.search(1L, question)).thenReturn(List.of(current));
        RuntimeException outage = busy ? new AiModelBusyException()
                : new AiModelException("合成上游错误详情");
        if (streaming) when(model.streamChat(anyList(), any(), any())).thenThrow(outage);
        else when(model.chat(anyList(), any())).thenThrow(outage);

        var deltas = new ArrayList<String>();
        var reply = streaming ? service.streamChat(3L, 9L, request, deltas::add) : service.chat(3L, 9L, request);
        String answer = reply.getAssistantMessage().getContent();
        assertThat(answer).startsWith(busy ? "模型服务暂时繁忙。" : "模型服务暂时不可用。")
                .contains("学生服务大厅", "[资料1]").doesNotContain("合成上游错误详情", "额度暂时不足");
        assertThat(reply.getAssistantMessage().isSourcesOnly()).isTrue();
        if (streaming) assertThat(deltas).containsExactly(answer);
        assertThat(reply.getSources()).singleElement().satisfies(source ->
                assertThat(source.getSourceUrl()).isEqualTo(current.getSourceUrl()));
        assertThat(quota.status(3L).used()).isZero();
        assertThat(quota.activity(3L)).extracting(AiDailyQuotaService.Activity::state).containsExactly("RELEASED");
        verify(citations).insert(2L, 17L, 1);
        verifyNoInteractions(web);
    }

    @Test
    void anInterruptedAnswerIsNeverReplacedBySourceTextAfterAnAlreadyVisibleDelta() {
        String question = "只用知识库，学校奖学金的申请流程在哪？";
        request.setModel("standard");
        request.setContent(question);
        when(knowledge.search(1L, question)).thenReturn(List.of(reviewedSource(17L, "https://school.example.edu/awards",
                "学校奖学金申请先在学生服务大厅提交。")));
        var failure = new AiModelException("合成回答中断");
        String fragment = "模型输出的合成开头。\n\n";
        when(model.streamChat(anyList(), any(), any())).thenAnswer(call -> {
            Consumer<String> delta = call.getArgument(2);
            delta.accept(fragment);
            throw failure;
        });

        var deltas = new StringBuilder();
        assertThatThrownBy(() -> service.streamChat(3L, 9L, request, deltas::append)).isSameAs(failure);
        assertThat(deltas).hasToString(fragment);
        assertThat(quota.status(3L).used()).isZero();
        verify(messages, times(1)).insert(any());
        verifyNoInteractions(citations);
    }

    @Test
    void modelOutageWithoutUsableSourcesKeepsTheOriginalFailure() {
        var failure = new AiModelException("合成模型暂不可用");
        when(model.chat(anyList(), any())).thenThrow(failure);
        assertThatThrownBy(() -> service.chat(3L, 9L, request)).isSameAs(failure);
        assertThat(quota.status(3L).used()).isZero();
        verify(messages, times(1)).insert(any());
        verifyNoInteractions(citations);
    }

    @Test
    void administratorStreamsPastDailyLimitAndRecordsActualUsage() {
        jdbc.update("UPDATE users SET role='ADMIN' WHERE id=3");
        quota.settle(3L, quota.reserveTokens(3L, 60001), 60001);
        when(model.streamChat(anyList(), any(), any())).thenReturn(
                new AiModelResult("kimi", "test-model", "测试回答", 300, 120, 420));
        service.streamChat(3L, 9L, request, text -> {});
        assertThat(quota.status(3L).used()).isEqualTo(60421);
        assertThat(quota.status(3L).unlimited()).isTrue();
        assertThat(quota.activity(3L)).hasSize(2);
    }

    @Test
    void administratorStillReachesProviderSpendGuardAndFailureReleasesOnlyNewReservation() {
        jdbc.update("UPDATE users SET role='ADMIN' WHERE id=3");
        quota.settle(3L, quota.reserveTokens(3L, 60001), 60001);
        var guard=mock(com.campusai.ai.usage.AiSpendGuard.class);
        var provider=mock(AiModelClient.class);
        when(guard.reserve(anyString(),anyString(),anyList(),anyInt())).thenThrow(
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS,"全站预算已达上限"));
        var metered=new com.campusai.ai.client.MeteredAiModelClient(provider,guard,"kimi","test-model",6000,"test-only");
        when(model.streamChat(anyList(),any(),any())).thenAnswer(call ->
                metered.streamChat(call.getArgument(0),call.getArgument(1),call.getArgument(2)));
        assertThatThrownBy(()->service.streamChat(3L,9L,request,text->{})).hasMessageContaining("全站预算已达上限");
        verify(guard).reserve(anyString(),anyString(),anyList(),anyInt());
        verifyNoInteractions(provider);
        assertThat(quota.status(3L).used()).isEqualTo(60001);
        assertThat(quota.activity(3L)).extracting(AiDailyQuotaService.Activity::state).contains("RELEASED");
    }

    @Test
    void failedMessageSaveReleasesReservationBeforeModelCall() {
        doThrow(new IllegalStateException("write failed")).when(messages).insert(any());
        assertThatThrownBy(() -> service.streamChat(3L, 9L, request, text -> {})).hasMessage("write failed");
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model);
    }

    @Test
    void fullHistoryIsBudgetedBeforeSavingOrCallingModel() {
        var history = new AiMessage();
        history.setRole("assistant");
        history.setContent("长文".repeat(60000));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(history));
        assertThatThrownBy(() -> service.streamChat(3L, 9L, request, text -> {})).hasMessageContaining("429");
        verify(messages, never()).insert(any());
        verifyNoInteractions(model);
    }

    @Test
    void localClockDoesNotConsumeModelTokens() {
        request.setContent("现在几点了");
        service.streamChat(3L, 9L, request, text -> {});
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void accountLimitPublishesOnlyClickableLocalReferencesWithoutNewUsage(boolean streaming) {
        String question = "只用知识库，学校奖学金的申请流程在哪？";
        request.setModel("standard");
        request.setContent(question);
        var published = source(11L, "https://school.example.edu/awards");
        published.setContent("申请学校奖学金时，请先核对本学期的奖学金申请流程。");
        var draft = source(12L, "https://school.example.edu/draft");
        draft.setDocumentStatus("DRAFT");
        when(knowledge.search(1L, question)).thenReturn(List.of(published, draft, source(13L, published.getSourceUrl())));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var deltas = new StringBuilder();
        var response = streaming ? service.streamChat(3L, 9L, request, deltas::append) : service.chat(3L, 9L, request);

        assertThat(response.getAssistantMessage().getContent())
                .isEqualTo("你今天的 AI 额度暂时不足。可以先看已找到的公开资料。 [资料1]");
        assertThat(response.getAssistantMessage().isSourcesOnly()).isTrue();
        if (streaming) assertThat(deltas).hasToString(response.getAssistantMessage().getContent());
        assertThat(response.getSources()).singleElement().satisfies(item ->
                assertThat(item.getSourceUrl()).isEqualTo(published.getSourceUrl()));
        assertThat(quota.status(3L).used()).isEqualTo(59990);
        assertThat(quota.activity(3L)).hasSize(1);
        verify(citations).insert(2L, 11L, 1);
        verifyNoInteractions(model, web);
    }

    @Test
    void accountLimitQuotesOneCurrentlyReviewedPassageWithItsOwnCitation() {
        String question = "只用知识库，学校奖学金的申请流程在哪？";
        String passage = "学校奖学金申请先在学生服务大厅提交。仅限本次评选范围内的在校生。";
        request.setModel("standard");
        request.setContent(question);
        var stale = source(11L, "https://school.example.edu/older-award");
        stale.setContent("学校奖学金的申请流程是先交纸质材料。");
        stale.setReviewedAt(KnowledgeFreshness.now().minusDays(2));
        stale.setReviewAfter(KnowledgeFreshness.now().minusDays(1));
        var reviewed = source(12L, "https://school.example.edu/current-award");
        reviewed.setContent("奖学金申请流程更新，尚未汇总\n" + passage);
        reviewed.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        when(knowledge.search(1L, question)).thenReturn(List.of(stale, reviewed));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var deltas = new StringBuilder();
        var response = service.streamChat(3L, 9L, request, deltas::append);
        String answer = "你今天的 AI 额度暂时不足。\n\n> **资料摘录** [资料2]\n>\n> " + passage + "\n\n[资料1]";
        assertThat(response.getAssistantMessage().getContent()).isEqualTo(answer);
        assertThat(deltas).hasToString(answer);
        assertThat(response.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(quota.status(3L).used()).isEqualTo(59990);
        verifyNoInteractions(model, web);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void accountLimitAnswersOralAdmissionOnlyFromReviewedMaterialWhenWebIsOff(boolean due) {
        var now = KnowledgeFreshness.now();
        String half = now.getMonthValue() <= 6 ? "上半年" : "下半年";
        String question = "只用知识库，" + now.getYear() + "年" + half + "四级口试要带身份证吗，准考证什么时候打印？";
        request.setModel("standard");
        request.setContent(question);
        var notice = source(93L, "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET-SET.pdf?v=262.2");
        String print = "已报名考生可在10月1日9时起下载和打印准考证。";
        String admission = "口试当天带准考证和与准考证信息一致的身份证件，按准考证要求的时间到场。";
        notice.setTitle(now.getYear() + "年" + half + "全国大学英语四、六级口试须知");
        notice.setContent(print + "\n" + admission);
        notice.setReviewedAt(now.minusDays(2));
        notice.setReviewAfter(due ? now.minusDays(1) : now.plusDays(1));
        var schoolCalendar = source(95L, "https://jwc.tsguas.edu.cn/info/1887/5350.htm");
        schoolCalendar.setTitle(now.getYear() + "年" + half + "全国大学英语四六级口试报名通知");
        when(knowledge.search(1L, question)).thenReturn(List.of(schoolCalendar));
        when(knowledge.search(eq(1L), contains("口试 考生须知"))).thenReturn(List.of(notice));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var deltas = new StringBuilder();
        var response = service.streamChat(3L, 9L, request, deltas::append);
        String answer = response.getAssistantMessage().getContent();
        if (due) assertThat(answer).contains("[资料1]").doesNotContain(print, admission, "官网原文");
        else assertThat(answer).containsSubsequence("资料摘录", "[资料1]", print, admission);
        assertThat(response.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(deltas).hasToString(answer);
        assertThat(response.getSources()).singleElement().satisfies(item ->
                assertThat(item.getSourceUrl()).isEqualTo(notice.getSourceUrl()));
        assertThat(quota.status(3L).used()).isEqualTo(59990);
        verifyNoInteractions(model, web);
    }

    @Test
    void accountLimitAnswersAnExplicitFollowUpFromThePreviousReviewedCitation() {
        String question = "那9月24日是学生必须考完的截止吗？";
        request.setModel("standard");
        request.setContent(question);
        var reviewed = source(81L, "https://school.example.edu/lab");
        reviewed.setContent("实验室安全网课由学院组织，学生考核截止日由学院通知。\n"
                + "9月24日前由教务处向课程负责人推送资料。学生的完成日期以本学院通知为准。");
        reviewed.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1))).thenReturn(List.of(reviewed));
        when(knowledge.search(1L, question)).thenReturn(List.of(source(82L, "https://school.example.edu/unrelated")));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previousSourcesReply()));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var deltas = new StringBuilder();
        var response = service.streamChat(3L, 9L, request, deltas::append);

        assertThat(response.getAssistantMessage().getContent())
                .contains("9月24日前由教务处向课程负责人推送资料。", "学生的完成日期以本学院通知为准。");
        assertThat(deltas).hasToString(response.getAssistantMessage().getContent());
        assertThat(response.getSources()).extracting(item -> item.getSourceUrl()).containsExactly(reviewed.getSourceUrl());
        verify(citations).insert(2L, 81L, 1);
        verifyNoInteractions(model);
    }

    @Test
    void accountLimitContinuesTheCitedOralExamEvenWhenTheUserOnlyAsksAboutBeingLate() {
        request.setModel("standard");
        request.setContent("那迟到还能进吗？");
        var earlier = previousSourcesReply();
        earlier.setContent("这里是这次的四级口试须知。[资料1]");
        var notice = source(94L, ORAL_PDF);
        notice.setTitle("2026年下半年全国大学英语四、六级口试须知");
        notice.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        String passage = "考生未在规定时间内入场，按弃考处理。";
        notice.setContent(passage);
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(earlier));
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1))).thenReturn(List.of(notice));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var deltas = new StringBuilder();
        var answer = service.streamChat(3L, 9L, request, deltas::append);
        assertThat(answer.getAssistantMessage().getContent()).containsSubsequence("[资料1]", passage);
        assertThat(deltas).hasToString(answer.getAssistantMessage().getContent());
        assertThat(answer.getSources()).extracting(source -> source.getSourceUrl()).containsExactly(ORAL_PDF);
        verifyNoInteractions(model, web, knowledge);
    }

    @Test
    void quotaFollowUpReopensTheExactCitedOfficialPdfAndKeepsItsExamCycle() {
        request.setModel("standard");
        request.setContent("那迟到还能进吗？");
        var previous = previousSourcesReply();
        String title = "2025年下半年全国大学英语四、六级口试须知";
        var original = new WebSearchResult(title, ORAL_PDF,
                "考生未在规定时间内入场，按弃考处理。", "", Evidence.OFFICIAL_ARTICLE);
        previous.setContent("这是当时的口试须知。[网络2]");
        previous.setWebSourcesJson(WebSourceResponse.snapshot(List.of(
                new WebSearchResult("非本题来源", "https://example.org/other", "", ""), original), true));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));
        var official = mock(OfficialWebResearchService.class);
        when(official.readCetAdmissionNotice(eq(ORAL_PDF), any(CetAdmissionNotice.class))).thenAnswer(call -> {
            CetAdmissionNotice scoped = call.getArgument(1);
            assertThat(scoped.matchesNotice(title)).isTrue();
            assertThat(scoped.matchesNotice(title.replace("2025", "2026"))).isFalse();
            return Optional.of(original);
        });
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge,
                web, (userId, messageId, result) -> {}, quota, null, official);
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var answer = service.chat(3L, 9L, request);
        assertThat(answer.getAssistantMessage().getContent()).containsSubsequence("官网原文节选", "[网络1]", "按弃考处理");
        assertThat(answer.getSources()).isEmpty();
        assertThat(answer.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(ORAL_PDF);
        verify(official, times(1)).readCetAdmissionNotice(eq(ORAL_PDF), any(CetAdmissionNotice.class));
        verifyNoInteractions(model, web, knowledge, citations);
    }

    @Test
    void quotaReplyKeepsTheRequestedOrderAcrossAWebOriginalAndAReviewedLocalCitation() {
        request.setModel("standard");
        request.setContent("只按上一条的网络1和资料1，分别说说原文有哪些截止时间？");
        var previous = previousSourcesReply();
        previous.setContent("开学指南在[资料1]，实验室通知在[网络1]。");
        String noticeUrl = "https://jwc.tsguas.edu.cn/info/1887/5285.htm";
        String labPassage = "9月24日前，由教务处向课程负责人推送线上课程资源。";
        var notice = new WebSearchResult("实验室通知", noticeUrl, labPassage, "2026-09-16", Evidence.OFFICIAL_ARTICLE);
        previous.setWebSourcesJson(WebSourceResponse.snapshot(List.of(notice), false));
        var guide = source(97L, "https://jwc.tsguas.edu.cn/info/1887/5349.htm");
        String guidePassage = "重修申请须在第2周周五前向所在学院教学办提交。";
        guide.setTitle("开学指南");
        guide.setContent(guidePassage);
        guide.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1))).thenReturn(List.of(guide));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));
        var official = mock(OfficialWebResearchService.class);
        when(official.readReferencedOriginal(any(WebSourceResponse.class), anyString())).thenReturn(Optional.of(notice));
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge,
                web, (userId, messageId, result) -> {}, quota, null, official);
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var deltas = new StringBuilder();
        var response = service.streamChat(3L, 9L, request, deltas::append);
        assertThat(response.getAssistantMessage().getContent()).containsSubsequence(
                "官网原文节选", "[网络1]", labPassage, "资料摘录", "[资料1]", guidePassage);
        assertThat(deltas).hasToString(response.getAssistantMessage().getContent());
        assertThat(response.getSources()).extracting(source -> source.getSourceUrl()).containsExactly(guide.getSourceUrl());
        assertThat(response.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(noticeUrl);
        verifyNoInteractions(model, web, knowledge);
    }

    @Test
    void expiredCitationCannotGroundAQuotaFollowUp() {
        request.setModel("standard");
        request.setContent("那9月24日是学生必须考完的截止吗？");
        var previous = source(81L, "https://school.example.edu/lab");
        previous.setContent("学生的考核截止日是9月24日。");
        previous.setReviewedAt(KnowledgeFreshness.now().minusDays(2));
        previous.setExpiresAt(KnowledgeFreshness.now().minusDays(1));
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1))).thenReturn(List.of(previous));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previousSourcesReply()));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        assertThatThrownBy(() -> service.chat(3L, 9L, request)).isInstanceOf(AiQuotaExceededException.class);
        verify(citations, never()).insert(anyLong(), anyLong(), anyInt());
        verifyNoInteractions(model);
    }

    @ParameterizedTest
    @ValueSource(strings = {"那我通过了吗？", "那有没有更新的通知？", "那联网查最新版？"})
    void quotaFollowUpDoesNotReusePriorCitationsForPersonalResultsOrFreshSearch(String question) {
        request.setModel("standard");
        request.setContent(question);
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previousSourcesReply()));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        assertThatThrownBy(() -> service.chat(3L, 9L, request)).isInstanceOf(AiQuotaExceededException.class);
        verifyNoInteractions(citations, model);
    }

    @Test
    void quotaFollowUpUsesTheExactReferenceFromANormalAssistantReply() {
        String question = "那什么时候正式上课？";
        request.setModel("standard");
        request.setContent(question);
        var earlier = previousSourcesReply();
        earlier.setContent("学生2月26日报到，详见学校校历。[资料2]");
        earlier.setWebSourcesJson(null);
        var calendar = source(82L, "https://school.example.edu/calendar");
        calendar.setTitle("本校校历");
        calendar.setContent("学生在2月26日报到，3月1日正式上课。");
        calendar.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(earlier));
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(2))).thenReturn(List.of(calendar));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var response = service.streamChat(3L, 9L, request, text -> {});

        assertThat(response.getAssistantMessage().getContent()).contains("3月1日正式上课");
        assertThat(response.getSources()).extracting(source -> source.getSourceUrl()).containsExactly(calendar.getSourceUrl());
        verify(citations).findPublishedByMessageAndSchool(76L, 1L, List.of(2));
        verifyNoInteractions(model);
    }

    @Test
    void pinsThePreviousSourcesInRequestOrderForTheAnswerModel() {
        request.setModel("standard");
        request.setContent("只按上一条的资料2和资料1，分别什么时候截止？");
        var older = previousSourcesReply();
        older.setContent("看开学指南[资料1]，另有实训通知[资料2]。");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(older));
        var guide = reviewedSource(81L, "https://school.example.edu/guide", "开学指南中免修申请截止至第2周。");
        var lab = reviewedSource(82L, "https://school.example.edu/lab", "实训通知规定9月24日推送资料。");
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1, 2))).thenReturn(List.of(guide, lab));
        when(model.chat(anyList(), any())).thenAnswer(call -> {
            List<com.campusai.ai.model.AiChatMessage> prompts = call.getArgument(0);
            assertThat(prompts.get(0).content()).containsSubsequence(
                    "上一条的资料2对应本轮[资料1]", "上一条的资料1对应本轮[资料2]");
            assertThat(prompts).hasSize(2);
            assertThat(prompts.get(1).content()).contains("请按[资料1]、[资料2]回答");
            return new AiModelResult("test", "model", "见两份通知。[资料1][资料2]", 50, 20, 70);
        });

        var result = service.chat(3L, 9L, request);

        assertThat(result.getSources()).extracting(source -> source.getSourceUrl())
                .containsExactly(lab.getSourceUrl(), guide.getSourceUrl());
        verify(citations).insert(2L, 82L, 1);
        verify(citations).insert(2L, 81L, 2);
        verifyNoInteractions(knowledge, web);
    }

    @Test
    void keepsAllSelectedReferencesWhenModelQuotaIsExhausted() {
        request.setModel("standard");
        request.setContent("按上一条的资料3、资料1和资料2，哪个是9月24日截止？");
        var older = previousSourcesReply();
        older.setContent("见学校三份通知。[资料1][资料2][资料3]");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(older));
        var first = reviewedSource(81L, "https://school.example.edu/one", "学校的第一份事项公告。");
        var second = reviewedSource(82L, "https://school.example.edu/two", "学校的第二份事项公告。");
        var third = reviewedSource(83L, "https://school.example.edu/three", "9月24日前提交实验室安全课程材料。");
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1, 2, 3))).thenReturn(List.of(first, second, third));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var answer = service.chat(3L, 9L, request);

        assertThat(answer.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(answer.getAssistantMessage().getContent()).containsSubsequence(
                "**资料摘录** [资料1]", "9月24日前提交实验室安全课程材料。",
                "[资料2] 暂未定位到能回答这个问题的段落。",
                "[资料3] 暂未定位到能回答这个问题的段落。");
        assertThat(answer.getSources()).extracting(source -> source.getSourceUrl())
                .containsExactly(third.getSourceUrl(), first.getSourceUrl(), second.getSourceUrl());
        verifyNoInteractions(model, knowledge, web);
    }

    @Test
    void streamsTheCutoffOfEachSelectedSourceInRequestOrderWhenQuotaIsExhausted() {
        request.setModel("standard");
        request.setContent("按上一条的资料2和资料1，分别说说原文有哪些截止时间？");
        var earlier = previousSourcesReply();
        earlier.setContent("开学申请见[资料1]，实验室通知见[资料2]。");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(earlier));
        String prepare = "9月21日前各学院指定课程负责人，9月24日前由教务处向课程负责人推送资料。";
        String apply = "重修申请截止时间为第2周周五前。";
        var guide = reviewedSource(81L, "https://school.example.edu/guide", apply);
        var lab = reviewedSource(82L, "https://school.example.edu/lab", prepare);
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1, 2))).thenReturn(List.of(guide, lab));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);
        var stream = new StringBuilder();

        var result = service.streamChat(3L, 9L, request, stream::append);

        String content = result.getAssistantMessage().getContent();
        assertThat(content).containsSubsequence("**资料摘录** [资料1]", prepare, "**资料摘录** [资料2]", apply);
        assertThat(stream).hasToString(content);
        assertThat(result.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(result.getSources()).extracting(source -> source.getSourceUrl())
                .containsExactly(lab.getSourceUrl(), guide.getSourceUrl());
        verify(citations).insert(2L, 82L, 1);
        verify(citations).insert(2L, 81L, 2);
        assertThat(quota.status(3L).used()).isEqualTo(59990);
        verifyNoInteractions(model, knowledge, web);
    }

    @Test
    void doesNotSubstituteAnotherDocumentForAMissingPreviousIndex() {
        request.setModel("standard");
        request.setContent("只看刚才的资料3，在哪里申请？");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previousSourcesReply()));

        var result = service.chat(3L, 9L, request);

        assertThat(result.getAssistantMessage().getContent()).isEqualTo("上一条回答里的资料3现在无法核对。");
        assertThat(result.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(result.getSources()).isEmpty();
        assertThat(result.getWebSources()).isEmpty();
        verifyNoInteractions(model, knowledge, web, citations);
    }

    private static KnowledgeSearchResult reviewedSource(long id, String url, String content) {
        var row = source(id, url);
        row.setContent(content);
        row.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        return row;
    }

    @ParameterizedTest
    @ValueSource(strings = {"只看上一条的资料2，9月24日是给谁的？", "那9月24日是给谁的？",
            "那9月24日是不是我必须做完考核的最后一天？"})
    void dateLookupKeepsBeforeAndTheAudienceWithoutSpendingModelQuota(String question) {
        request.setModel("standard");
        request.setContent(question);
        var older = previousSourcesReply();
        older.setContent("分清筹备环节和个人任务。见[资料2]。");
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(older));
        String passage = "9月24日前由教务处向课程负责人推送资料。学生的完成日期看本学院通知。";
        var source = reviewedSource(82L, "https://school.example.edu/notice", passage);
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(2))).thenReturn(List.of(source));

        var stream = new StringBuilder();
        var result = service.streamChat(3L, 9L, request, stream::append);

        assertThat(result.getAssistantMessage().getContent()).isEqualTo(passage + " [资料1]");
        assertThat(stream).hasToString(result.getAssistantMessage().getContent());
        assertThat(result.getAssistantMessage().isSourcesOnly()).isTrue();
        assertThat(result.getSources()).extracting(item -> item.getSourceUrl()).containsExactly(source.getSourceUrl());
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(model, knowledge, web);
    }

    @ParameterizedTest
    @ValueSource(strings = {"那9月24日是给谁的？", "这个是学生办的吗？",
            "那9月24日是不是学生必须做完的截止？"})
    void implicitDateFollowUpReopensOnlyTheCitedOfficialOriginal(String question) {
        var official = mock(OfficialWebResearchService.class);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        request.setModel("standard");
        request.setContent(question);
        var previous = previousSourcesReply();
        previous.setContent("前一轮说的是9月24日推送资料。[网络2]");
        var unrelated = new WebSearchResult("未援引的通知", "https://school.example.edu/other",
                "", "", Evidence.OFFICIAL_ARTICLE);
        var original = new WebSearchResult("实验室安全教育", "https://school.example.edu/safety",
                "9月24日前由教务处向课程负责人推送资料。", "2026-09-16", Evidence.OFFICIAL_ARTICLE);
        previous.setWebSourcesJson(WebSourceResponse.snapshot(List.of(unrelated, original), false));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));
        when(official.readReferencedDate(argThat(source -> source.getUrl().equals(original.url())), anyString()))
                .thenReturn(Optional.of(original));
        quota.settle(3L, quota.reserveTokens(3L, 59990), 59990);

        var stream = new StringBuilder();
        var reply = service.streamChat(3L, 9L, request, stream::append);

        assertThat(reply.getAssistantMessage().getContent()).isEqualTo(original.content() + " [网络1]");
        assertThat(stream).hasToString(reply.getAssistantMessage().getContent());
        assertThat(reply.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(original.url());
        assertThat(reply.getSources()).isEmpty();
        assertThat(quota.status(3L).used()).isEqualTo(59990);
        verify(official).readReferencedDate(argThat(source -> source.getUrl().equals(original.url())), anyString());
        verifyNoMoreInteractions(official);
        verifyNoInteractions(model, knowledge, web, citations);
    }

    @ParameterizedTest
    @CsvSource({"那9月7日是给谁的？, false", "不要联网，那9月7日是给谁的？, true"})
    void dateFollowUpKeepsASeparateCitedArrangementOrAnExplicitLocalScope(String question, boolean localOnly) {
        var official = mock(OfficialWebResearchService.class);
        service = new AiMessageServiceImpl(conversations, messages, citations,
                mock(AiMessageFeedbackMapper.class), users, model, knowledge, web,
                (userId, messageId, result) -> {}, quota, null, official);
        request.setModel("standard");
        request.setContent(question);
        var local = reviewedSource(82L, "https://school.example.edu/term", "学校自9月7日起正式上课。");
        var original = new WebSearchResult("转专业通知", "https://school.example.edu/transfer",
                "转专业申请须于9月7日12:00前提交。", "2026-05-25", Evidence.OFFICIAL_ARTICLE);
        var previous = previousSourcesReply();
        previous.setContent("上一轮查到开学安排。[资料1] 还有转专业通知。[网络1]");
        previous.setWebSourcesJson(WebSourceResponse.snapshot(List.of(original), false));
        when(messages.findRecentByConversationId(anyLong(), anyInt())).thenReturn(List.of(previous));
        when(citations.findPublishedByMessageAndSchool(76L, 1L, List.of(1))).thenReturn(List.of(local));
        if (!localOnly) when(official.readReferencedDate(any(), anyString())).thenReturn(Optional.of(original));

        var reply = service.chat(3L, 9L, request);

        assertThat(reply.getSources()).extracting(item -> item.getSourceUrl()).containsExactly(local.getSourceUrl());
        if (localOnly) {
            assertThat(reply.getAssistantMessage().getContent()).isEqualTo(local.getContent() + " [资料1]");
            assertThat(reply.getWebSources()).isEmpty();
            verifyNoInteractions(official);
        } else {
            assertThat(reply.getAssistantMessage().getContent()).contains("你想问哪项安排？", "[资料1]", "[网络1]");
            assertThat(reply.getWebSources()).extracting(WebSourceResponse::getUrl).containsExactly(original.url());
        }
        verifyNoInteractions(model, knowledge, web);
    }

    private static AiMessage previousSourcesReply() {
        var assistant = new AiMessage();
        assistant.setId(76L);
        assistant.setRole("assistant");
        assistant.setContent("可查看实验室安全网课通知。[资料1]");
        assistant.setWebSourcesJson(WebSourceResponse.snapshot(List.of(), true));
        return assistant;
    }

    @Test
    void providerLimitQuotesTheVerifiedOriginalAndSkipsUnsafeOrUnverifiedText() {
        String question = "请联网核对学校图书馆的开放时间";
        String passage = "学校图书馆的开放时间为每周二至周日 09:30—18:00，考试周以当周公告为准。";
        request.setModel("standard");
        request.setContent(question);
        var entry = new WebSearchResult("官网入口", "https://school.example.edu/library",
                "请联网核对学校图书馆的开放时间为全天。", "", Evidence.OFFICIAL_INDEX_LINK);
        var article = new WebSearchResult("开放公告", "https://school.example.edu/notice",
                "[网络1]学校图书馆的开放时间为全天。\n" + passage
                        + "\n学校图书馆的开放时间为每周二至", "2026-11-01", Evidence.OFFICIAL_ARTICLE);
        var search = new WebSearchResult("搜索摘要", "https://example.org/snippet", question + "为全天。", "");
        when(web.search(question)).thenReturn(List.of(entry, search, article));
        when(model.chat(anyList(), any())).thenThrow(new AiQuotaExceededException(Scope.SITE_DAY));

        var response = service.chat(3L, 9L, request);
        assertThat(response.getAssistantMessage().getContent()).isEqualTo(
                "今天的 AI 服务额度暂时不足。\n\n> **官网原文节选** [网络1]\n>\n> " + passage + "\n\n[网络2]");
        assertThat(response.getWebSources()).extracting(item -> item.getUrl()).containsExactly(article.url(), entry.url());
        assertThat(quota.status(3L).used()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"SITE_DAY,true,今天", "SITE_MONTH,false,本月"})
    void providerBudgetReturnsOfficialSourcesAndReleasesAccountReservation(Scope scope, boolean streaming, String period) {
        String question = "请联网核对学校图书馆的开放时间";
        request.setModel("standard");
        request.setContent(question);
        var entry = new WebSearchResult("官网入口", "https://school.example.edu/library", "", "", Evidence.OFFICIAL_INDEX_LINK);
        var article = new WebSearchResult("开放公告", "https://school.example.edu/notice", "学校公告", "", Evidence.OFFICIAL_ARTICLE);
        var snippet = new WebSearchResult("搜索摘要", "https://example.org/snippet", "未经核对", "");
        when(web.search(question)).thenReturn(List.of(entry, snippet, article));
        var exhausted = new AiQuotaExceededException(scope);
        when(model.chat(anyList(), any())).thenThrow(exhausted);
        when(model.streamChat(anyList(), any(), any())).thenThrow(exhausted);

        var deltas = new StringBuilder();
        var response = streaming ? service.streamChat(3L, 9L, request, deltas::append) : service.chat(3L, 9L, request);

        assertThat(response.getAssistantMessage().getContent())
                .isEqualTo(period + "的 AI 服务额度暂时不足。可以先看已找到的公开资料。 [网络1] [网络2]");
        assertThat(response.getAssistantMessage().isSourcesOnly()).isTrue();
        if (streaming) assertThat(deltas).hasToString(response.getAssistantMessage().getContent());
        assertThat(response.getWebSources()).extracting(item -> item.getUrl()).containsExactly(article.url(), entry.url());
        assertThat(quota.status(3L).used()).isZero();
        assertThat(quota.activity(3L)).extracting(AiDailyQuotaService.Activity::state).containsExactly("RELEASED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"联网查一下学校发的我的助学金申请审核结果", "联网查学校系统里的我的四级成绩"})
    void privateQuestionsDoNotBecomeSourcesOnlyAnswers(String question) {
        request.setModel("standard");
        request.setContent(question);
        when(knowledge.search(1L, question)).thenReturn(List.of(source(11L, "https://school.example.edu/source")));
        var exhausted = new AiQuotaExceededException(Scope.SITE_DAY);
        when(model.chat(anyList(), any())).thenThrow(exhausted);

        assertThatThrownBy(() -> service.chat(3L, 9L, request)).isSameAs(exhausted);
        verifyNoInteractions(web, citations);
    }

    @Test
    void anAlreadyStartedStreamIsNeverReplacedWithAQuotaMessage() {
        String question = "学校图书馆几点闭馆？";
        request.setModel("standard");
        request.setContent(question);
        when(knowledge.search(1L, question)).thenReturn(List.of(source(11L, "https://school.example.edu/library")));
        var exhausted = new AiQuotaExceededException(Scope.SITE_DAY);
        when(model.streamChat(anyList(), any(), any())).thenAnswer(call -> {
            Consumer<String> delta = call.getArgument(2);
            delta.accept("已输出内容");
            throw exhausted;
        });

        var deltas = new StringBuilder();
        assertThatThrownBy(() -> service.streamChat(3L, 9L, request, deltas::append)).isSameAs(exhausted);
        assertThat(deltas).hasToString("已输出内容");
        verify(messages, times(1)).insert(any());
        verifyNoInteractions(citations);
    }

    @Test
    void unrelatedRateLimitsRemainErrorsEvenWithPublicSources() {
        String question = "只用知识库，学校图书馆几点闭馆？";
        request.setModel("standard");
        request.setContent(question);
        when(knowledge.search(1L, question)).thenReturn(List.of(source(11L, "https://school.example.edu/library")));
        var busy = new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "当前请求较多");
        when(model.chat(anyList(), any())).thenThrow(busy);
        assertThatThrownBy(() -> service.chat(3L, 9L, request)).isSameAs(busy);
        assertThat(quota.status(3L).used()).isZero();
        verifyNoInteractions(citations);
    }

    private static KnowledgeSearchResult source(long id, String url) {
        var source = new KnowledgeSearchResult();
        source.setChunkId(id);
        source.setDocumentId(id);
        source.setTitle("公开资料 " + id);
        source.setContent("请按校方发布的信息办理。");
        source.setDocumentStatus("PUBLISHED");
        source.setSourceUrl(url);
        return source;
    }

    @Test
    void concurrentReservationsCannotExceedLimit() throws Exception {
        quota.reserveTokens(3L, 1);
        var executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> calls = new ArrayList<>();
            for (int i = 0; i < 12; i++) calls.add(() -> {
                try { quota.reserveTokens(3L, 10000); return true; }
                catch (org.springframework.web.server.ResponseStatusException exhausted) { return false; }
            });
            int accepted = 0;
            for (var future : executor.invokeAll(calls)) if (future.get()) accepted++;
            assertThat(accepted).isEqualTo(5);
            assertThat(quota.status(3L).used()).isEqualTo(50001);
        } finally { executor.shutdownNow(); }
    }
}
