package com.campusai.knowledge;

import com.campusai.ai.client.AiModelClient;
import com.campusai.ai.model.*;
import com.campusai.ai.usage.*;
import com.campusai.dto.WebSourceResponse;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.service.KnowledgeSearchService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class KnowledgeConversationSearchTest {
    final KnowledgeSearchService search = mock(KnowledgeSearchService.class);
    final AiModelClient model = mock(AiModelClient.class);
    final AiCallAdmission admission = mock(AiCallAdmission.class);
    final AiUsageRecorder usage = mock(AiUsageRecorder.class);
    final AiCallAdmission.Reservation reservation = new AiCallAdmission.Reservation(LocalDate.of(2026,11,13),1000,"test");
    final KnowledgeConversationSearch service = new KnowledgeConversationSearch(search,model,admission,usage,true);

    KnowledgeConversationSearchTest() {
        when(admission.reserveTokens(eq(3L),anyInt())).thenReturn(reservation);
    }

    @Test void followUpUsesAuthorizedHistoryButSelectsOnlyRelevantSources() {
        var hours = row(14,"图书馆开放时间","周末自习区07:30–21:00，书库不开放");
        var seats = row(43,"图书馆座位预约","座位预约规则");
        when(search.search(7L,"图书馆几点关门")).thenReturn(List.of(seats,hours));
        answer("{\"campus\":true,\"question\":\"图书馆周末几点关门\",\"ids\":[14],\"retry\":\"\"}");
        var result=service.resolve(3L,7L,"那周末呢",List.of(message("user","图书馆几点关门"),message("assistant","工作日到22点")),List.of());
        assertThat(result.sources()).containsExactly(hours);
        assertThat(result.requiresCampusEvidence()).isTrue();
        verify(search).search(7L,"图书馆几点关门");
        verify(search,never()).search(eq(1L),anyString());
        verify(admission).settle(3L,reservation,19);
        verify(usage).record(eq(3L),isNull(),any());
        verify(model).chatStructured(argThat(m->m.get(1).content().contains("那周末呢")&&m.get(1).content().contains("图书馆几点关门")),eq(AiModelProfile.STANDARD));
    }

    @Test void sameDepartmentDoesNotForceUnrelatedEvidenceAndTopicCanChange() {
        var book=row(9,"借阅","学生10册");
        when(search.search(7L,"能借几本书")).thenReturn(List.of(book));
        answer("{\"campus\":false,\"question\":\"二叉树是什么\",\"ids\":[],\"retry\":\"\"}");
        var result=service.resolve(3L,7L,"二叉树是什么",List.of(message("user","能借几本书")),List.of(book));
        assertThat(result.sources()).isEmpty();
        assertThat(result.requiresCampusEvidence()).isFalse();
        assertThat(result.assessed()).isTrue();
    }

    @Test void transferDateComparisonKeepsItsSelectedArchiveWhenThereIsNoNoticeForTheUpcomingCycle() {
        var archive = row(9, "2026年学生转专业历史通知", "2026年9月7日中午结束，只适用于当轮。");
        archive.setSourceUrl("https://jwc.tsguas.edu.cn/info/1887/5264.htm");
        var other = row(10, "2026年办事材料", "同年但不涉及转专业。");
        when(search.search(7L, "2027 转专业 申请日期")).thenReturn(List.of(other));
        when(model.chatStructured(any(), any())).thenReturn(
                result("{\"campus\":true,\"question\":\"本校2027年转专业何时开始，能否沿用往年日期？\",\"ids\":[9],\"retry\":\"2027 转专业 申请日期\"}"),
                result("{\"campus\":true,\"question\":\"本校2027年转专业何时开始，能否沿用今年日期？\",\"ids\":[],\"retry\":\"\"}"));
        var resolved = service.resolve(3L, 7L, "明年呢，能照这个日期吗？", List.of(), List.of(archive));
        assertThat(resolved.sources()).containsExactly(archive);
        assertThat(resolved.question()).contains("2027年");
    }

    @Test void aPublicFollowUpSelectsOnlyAnExistingSourceAndDoesNotSendItsUrlToTheSelector() {
        var source = new WebSourceResponse("2027年度国考公告", "https://shanghai.chinatax.gov.cn/notice", "2026-10-14");
        when(model.chatStructured(any(), any())).thenAnswer(call -> {
            List<AiChatMessage> prompt = call.getArgument(0);
            assertThat(prompt.get(1).content()).contains("previousWebSources", source.getTitle())
                    .doesNotContain(source.getUrl());
            return result("{\"campus\":true,\"question\":\"国考报名确认如何办理\",\"ids\":[],\"retry\":\"\",\"webId\":1}");
        });
        var history = List.of(message("user", "2027国考什么时候打印？"), message("assistant", "11月23日起。"));
        assertThat(service.resolve(3L, 7L, "那先做什么", history, List.of(), List.of(source)).previousWebSource()).isSameAs(source);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "2", "\"https://example.org\""})
    void sourceSelectionCannotOpenAnUnknownAddress(String selectedId) {
        var source = new WebSourceResponse("原通知", "https://jwc.tsguas.edu.cn/info/1887/5350.htm", "2026-09-09");
        answer("{\"campus\":true,\"question\":\"另一个考期\",\"ids\":[],\"retry\":\"\",\"webId\":" + selectedId + "}");
        var result = service.resolve(3L, 7L, "那明年呢", List.of(), List.of(), List.of(source));
        assertThat(result.previousWebSource()).isNull();
        assertThat(result.assessed()).isEqualTo("0".equals(selectedId));
    }

    @Test void selectorReceivesPublicationApplicabilityAndReviewAsSeparateEvidence() throws Exception {
        var row=row(9,"服务咨询会通知","现场在A101办理");
        row.setDocumentId(41L);
        row.setCategory("校园办事");
        row.setPublishedAt(LocalDateTime.of(2024,10,30,9,0));
        row.setEffectiveAt(LocalDateTime.of(2024,11,1,0,0));
        row.setExpiresAt(LocalDateTime.of(2024,11,16,0,0));
        row.setReviewedAt(LocalDateTime.of(2026,10,30,9,0));
        row.setReviewAfter(LocalDateTime.of(2026,11,1,0,0));
        row.setDocumentStatus("PUBLISHED");
        answer("{\"campus\":true,\"question\":\"2024年咨询会在哪里\",\"ids\":[9],\"retry\":\"\"}");
        var before=KnowledgeFreshness.now();
        service.resolve(3L,7L,"2024年咨询会在哪里",List.of(),List.of(row));
        var after=KnowledgeFreshness.now();
        var capture=org.mockito.ArgumentCaptor.forClass(List.class);
        verify(model).chatStructured(capture.capture(),any());
        var payload=new com.fasterxml.jackson.databind.ObjectMapper().readTree(((AiChatMessage)capture.getValue().get(1)).content());
        assertThat(payload.path("timeZone").asText()).isEqualTo("Asia/Shanghai");
        assertThat(LocalDateTime.parse(payload.path("asOf").asText())).isBetween(before,after);
        var item=payload.path("candidates").get(0);
        assertThat(item.path("documentId").asLong()).isEqualTo(41L);
        assertThat(item.path("category").asText()).isEqualTo("校园办事");
        assertThat(item.path("publishedAt").asText()).isEqualTo("2024-10-30T09:00");
        assertThat(item.path("effectiveAt").asText()).isEqualTo("2024-11-01T00:00");
        assertThat(item.path("expiresAt").asText()).isEqualTo("2024-11-16T00:00");
        assertThat(item.path("reviewedAt").asText()).isEqualTo("2026-10-30T09:00");
        assertThat(item.path("reviewAfter").asText()).isEqualTo("2026-11-01T00:00");
        assertThat(item.path("businessStatus").asText()).isEqualTo("EXPIRED");
        assertThat(item.path("reviewStatus").asText()).isEqualTo("DUE");
        assertThat(item.path("documentStatus").asText()).isEqualTo("PUBLISHED");
    }

    @Test void unknownDatesAndOverdueReviewDoNotMakeAnOldLongTermRuleDisappear() {
        var row=row(9,"图书馆借阅规则","学生10册");
        row.setPublishedAt(LocalDateTime.of(2015,1,1,0,0));
        row.setReviewedAt(LocalDateTime.of(2020,1,1,0,0));
        row.setReviewAfter(LocalDateTime.of(2020,2,1,0,0));
        when(model.chatStructured(any(),any())).thenAnswer(c->{
            List<AiChatMessage> messages=c.getArgument(0);
            var item=new com.fasterxml.jackson.databind.ObjectMapper().readTree(messages.get(1).content()).path("candidates").get(0);
            assertThat(item.path("businessStatus").asText()).isEqualTo("ACTIVE");
            assertThat(item.path("reviewStatus").asText()).isEqualTo("DUE");
            assertThat(item.path("expiresAt").asText()).isEmpty();
            return result("{\"campus\":true,\"question\":\"借几本\",\"ids\":[9],\"retry\":\"\"}");
        });
        assertThat(service.resolve(3L,7L,"借几本",List.of(),List.of(row)).sources()).containsExactly(row);
    }

    @Test void emptyFirstTurnCanBeRewrittenAndRetriedExactlyOnce() {
        var borrowing=row(9,"图书馆借阅规则","学生借10册30天");
        when(search.search(7L,"图书馆 借阅 册数 期限")).thenReturn(List.of(borrowing));
        when(model.chatStructured(any(),any())).thenReturn(result("{\"campus\":true,\"question\":\"图书馆能借多少本多久还\",\"ids\":[],\"retry\":\"图书馆 借阅 册数 期限\"}"),
                result("{\"campus\":true,\"question\":\"图书馆能借多少本多久还\",\"ids\":[9],\"retry\":\"还想再搜索\"}"));
        var found=service.resolve(3L,7L,"书能拿几本多久得还",List.of(),List.of());
        assertThat(found.sources()).containsExactly(borrowing);
        verify(search,times(1)).search(anyLong(),anyString());
        verify(model,times(2)).chatStructured(any(),any());
        verify(admission,times(2)).settle(3L,reservation,19);
        var calls=org.mockito.ArgumentCaptor.forClass(List.class);
        verify(model,times(2)).chatStructured(calls.capture(),any());
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        try {
            var first=mapper.readTree(((AiChatMessage)calls.getAllValues().get(0).get(1)).content());
            var second=mapper.readTree(((AiChatMessage)calls.getAllValues().get(1).get(1)).content());
            assertThat(first.path("asOf").asText()).isNotBlank().isEqualTo(second.path("asOf").asText());
        } catch(com.fasterxml.jackson.core.JsonProcessingException invalid) {throw new AssertionError(invalid);}
    }

    @Test void unchangedRetryPoolAvoidsAnotherModelCall() {
        var row=row(9,"图书馆借阅规则","学生10册");
        when(search.search(7L,"借书数量")).thenReturn(List.of(row));
        answer("{\"campus\":true,\"question\":\"借几本\",\"ids\":[9],\"retry\":\"借书数量\"}");
        assertThat(service.resolve(3L,7L,"借几本",List.of(),List.of(row)).sources()).containsExactly(row);
        verify(model,times(1)).chatStructured(any(),any());
    }

    @Test void supplementaryLookupPromotesAResultOmittedFromTheFirstModelInput() {
        var college = row(1, "软通学院第二课堂活动中心", "权益部收取活动学分和工时补录材料");
        var platform = row(9, "到梦空间第二课堂成绩单", "平台记录活动报名、签到和学分");
        var documents = new ArrayList<KnowledgeSearchResult>();
        for (int i = 2; i <= 8; i++) {
            var other = row(i, "其他学生事务资料 " + i, "待核对事项".repeat(280));
            other.setReviewNote("资料核读说明".repeat(120));
            documents.add(other);
        }
        var current = new ArrayList<>(List.of(college));
        current.addAll(documents.subList(0, 4));
        var previous = new ArrayList<>(documents.subList(4, documents.size()));
        previous.add(platform);
        String retry = "到梦空间 第二课堂 成绩单";
        when(search.search(7L, "学校二课怎么记分？")).thenReturn(previous);
        when(search.search(7L, retry)).thenReturn(List.of(platform));
        when(model.chatStructured(any(), any())).thenAnswer(call -> {
            List<AiChatMessage> messages = call.getArgument(0);
            var payload = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(messages.get(1).content());
            var ids = payload.path("candidates").findValuesAsText("id");
            if (payload.path("finalPass").asBoolean()) {
                assertThat(ids).contains("1", "9");
                return result("""
                        {"campus":true,"question":"二课工时找谁补录，成绩记录在哪看","ids":[1,9],"retry":""}
                        """);
            }
            assertThat(ids).contains("1").doesNotContain("9");
            return result("""
                    {"campus":true,"question":"二课工时找谁补录，成绩记录在哪看","ids":[1],"retry":"到梦空间 第二课堂 成绩单"}
                    """);
        });

        var found = service.resolve(3L, 7L, "那工时没记上找谁，补了去哪看？",
                List.of(message("user", "学校二课怎么记分？")), current);

        assertThat(found.sources()).containsExactly(college, platform);
        verify(model, times(2)).chatStructured(any(), any());
        verify(search).search(7L, retry);
    }

    @Test void mixedCampusAndExternalRulesCanFindTheMissingAuthority() {
        var campus = row(9, "校内学生证服务", "带学生证到校内服务中心办理充磁");
        var rail = row(14, "铁路12306学生优惠资质核验", "本学年已通过铁路线上核验的旅客按优惠区间和剩余次数购票");
        String followup = "铁路12306 学生优惠资质核验 充磁";
        when(search.search(7L, followup)).thenReturn(List.of(rail));
        when(model.chatStructured(any(), any())).thenReturn(result("""
                {"campus":true,"question":"线上通过12306核验是否还要返校充磁","ids":[9],"retry":"铁路12306 学生优惠资质核验 充磁"}
                """), result("""
                {"campus":true,"question":"线上通过12306核验是否还要返校充磁","ids":[14,9],"retry":""}
                """));

        var found = service.resolve(3L, 7L, "线上核验已经通过，还要回学校充磁才能买学生票吗？",
                List.of(), List.of(campus));

        assertThat(found.sources()).containsExactly(rail, campus);
        verify(search).search(7L, followup);
        verifyNoMoreInteractions(search);
        verify(model, times(2)).chatStructured(argThat(messages -> messages.get(0).content()
                .contains("校内手续和校外服务规则分别找各自负责单位的资料")), any());
    }

    @Test void failedRetryKeepsFirstValidatedEvidence() {
        var book=row(9,"借阅","学生10册");var hours=row(14,"开放","到21点");
        when(search.search(7L,"开放时间")).thenReturn(List.of(hours));
        when(model.chatStructured(any(),any())).thenReturn(result("{\"campus\":true,\"question\":\"借书和开放时间\",\"ids\":[9],\"retry\":\"开放时间\"}"))
                .thenThrow(new IllegalStateException("timeout"));
        assertThat(service.resolve(3L,7L,"借书和开放时间",List.of(),List.of(book)).sources()).containsExactly(book);
        verify(admission).release(3L,reservation);
        verify(admission).settle(3L,reservation,19);
    }

    @Test void failedSupplementaryLookupDoesNotRestorePreviouslyRejectedSources() {
        var book=row(9,"借阅","学生10册");var seats=row(43,"座位","座位预约");
        when(search.search(7L,"开放时间")).thenThrow(new IllegalStateException("database timeout"));
        answer("{\"campus\":true,\"question\":\"借书和开放时间\",\"ids\":[9],\"retry\":\"开放时间\"}");
        var found=service.resolve(3L,7L,"借书和开放时间",List.of(),List.of(book,seats));
        assertThat(found.sources()).containsExactly(book);assertThat(found.assessed()).isTrue();
        verify(model,times(1)).chatStructured(any(),any());
    }

    @Test void unavailableHistoryLookupKeepsCurrentAndOtherHistoryEvidence() {
        var hours = row(14,"图书馆开放","周末自习到21点");
        var returns = row(17,"图书归还","二楼自助归还");
        var seats = row(43,"座位预约","预约后签到");
        when(search.search(7L,"能预约座位吗")).thenThrow(new IllegalStateException("timeout"));
        when(search.search(7L,"还书去哪里")).thenReturn(List.of(returns));
        answer("{\"campus\":true,\"question\":\"周末开放时间和归还地点\",\"ids\":[14,17],\"retry\":\"\"}");

        var found = service.resolve(3L,7L,"那周末几点关，书放哪？",
                List.of(message("user","再早的问题"),message("user","还书去哪里"),message("user","能预约座位吗")),
                List.of(hours,seats));

        assertThat(found.assessed()).isTrue();
        assertThat(found.sources()).containsExactly(hours,returns);
        verify(search,times(2)).search(eq(7L),anyString());
        verify(model).chatStructured(any(),any());
    }

    @ParameterizedTest @ValueSource(strings={
        "not json",
        "{\"campus\":true,\"question\":\"x\",\"ids\":[9999],\"retry\":\"\"}",
        "{\"campus\":true,\"question\":\"x\",\"ids\":[9,9],\"retry\":\"\"}",
        "{\"campus\":false,\"question\":\"x\",\"ids\":[9999],\"retry\":\"\"}",
        "{\"campus\":true,\"question\":\"x\",\"ids\":[9.1],\"retry\":\"\"}",
        "{\"campus\":true,\"question\":\"x\",\"ids\":[],\"retry\":\"\",\"sql\":\"select *\"}",
        "{\"campus\":true,\"question\":\"x\",\"ids\":[9],\"retry\":\"\"} {}",
        "{\"campus\":true,\"question\":\"x\",\"ids\":[9],\"ids\":[],\"retry\":\"\"}"
    }) void malformedOrUnauthorizedSelectionCannotInjectSources(String invalid) {
        var row=row(9,"借阅","学生10册");answer(invalid);
        var found=service.resolve(3L,7L,"借几本",List.of(),List.of(row));
        assertThat(found.sources()).containsExactly(row);
        assertThat(found.assessed()).isFalse();
        verifyNoInteractions(search);
        verify(admission).settle(3L,reservation,19);
    }

    @Test void oversizeOutputAndMissingFieldsFallBack() {
        answer("x".repeat(4001));
        assertThat(service.resolve(3L,7L,"借几本",List.of(),List.of()).assessed()).isFalse();
        answer("{}");
        assertThat(service.resolve(3L,7L,"借几本",List.of(),List.of()).assessed()).isFalse();
    }

    @Test void canonicalNumericStringIdsFromActualProviderAreAccepted() {
        var book=row(9,"借阅","学生10册");var seats=row(43,"座位","座位预约");
        answer("{\"campus\":true,\"question\":\"借阅\",\"ids\":[\"9\"],\"retry\":\"\"}");
        var found=service.resolve(3L,7L,"借几本",List.of(),List.of(book,seats));
        assertThat(found.assessed()).isTrue();assertThat(found.sources()).containsExactly(book);
    }

    @Test void aValidatedPublicSourceIsKeptWhenTheModelMislabelsAnExamQuestion() {
        var notice = row(9, "六级口语考生须知", "每位考生自我介绍20秒");
        var unrelated = row(43, "招生介绍", "招生办联系方式");
        answer("""
                {"campus":false,"question":"六级口语自我介绍多久","ids":[9],"retry":""}
                """);

        var result = service.resolve(3L, 7L, "自我介绍给几秒？", List.of(message("user", "我报了六级口语")),
                List.of(notice, unrelated));

        assertThat(result.assessed()).isTrue();
        assertThat(result.requiresCampusEvidence()).isTrue();
        assertThat(result.sources()).containsExactly(notice);
    }

    @Test void aMislabeledRetryRunsOnlyInTheSameSchoolAndDropsUnselectedSources() {
        var otherYear = row(9, "上一次考试通知", "2026年11月22日");
        when(search.search(7L, "2027下半年六级口试 官方日期")).thenReturn(List.of(otherYear));
        answer("""
                {"campus":false,"question":"2027下半年六级口试定了吗","ids":[],"retry":"2027下半年六级口试 官方日期"}
                """);

        var result = service.resolve(3L, 7L, "那明年下半年呢？", List.of(), List.of(otherYear));

        assertThat(result.assessed()).isTrue();
        assertThat(result.requiresCampusEvidence()).isTrue();
        assertThat(result.sources()).isEmpty();
        verify(search).search(7L, "2027下半年六级口试 官方日期");
        verify(model).chatStructured(any(), any());
    }

    @ParameterizedTest @ValueSource(strings={"\"09\"","\"9.0\"","\"+9\"","\"9223372036854775808\"","9,\"9\""})
    void ambiguousOverflowOrDuplicateNumericStringIdsAreRejected(String ids) {
        answer("{\"campus\":true,\"question\":\"借阅\",\"ids\":["+ids+"],\"retry\":\"\"}");
        assertThat(service.resolve(3L,7L,"借几本",List.of(),List.of(row(9,"借阅","学生10册"))).assessed()).isFalse();
    }

    @Test void timeoutDoesNotLeaveReservationOrSemaphoreBusy() {
        when(model.chatStructured(any(),any())).thenThrow(new IllegalStateException("timeout"));
        for(int i=0;i<4;i++) assertThat(service.resolve(3L,7L,"借几本",List.of(),List.of()).assessed()).isFalse();
        verify(admission,times(4)).release(3L,reservation);
        verifyNoInteractions(usage);
    }

    @Test void exceededQuotaSkipsSelectorAndNeverCallsProvider() {
        when(admission.reserveTokens(eq(3L),anyInt())).thenThrow(new IllegalStateException("quota"));
        var row=row(9,"借阅","学生10册");
        assertThat(service.resolve(3L,7L,"借几本",List.of(),List.of(row)).sources()).containsExactly(row);
        verifyNoInteractions(model,usage);
    }

    @Test void disabledMissingSchoolAndLongMessagesUseExistingRetrieval() {
        var row=row(9,"借阅","学生10册");
        var disabled=new KnowledgeConversationSearch(search,model,admission,usage,false);
        assertThat(disabled.resolve(3L,7L,"借书",List.of(),List.of(row)).sources()).containsExactly(row);
        assertThat(service.resolve(3L,null,"借书",List.of(),List.of(row)).sources()).containsExactly(row);
        assertThat(service.resolve(3L,7L,"x".repeat(2001),List.of(),List.of(row)).sources()).containsExactly(row);
        verifyNoInteractions(model,search,admission,usage);
    }

    @Test void historyAndCandidatesAreBoundedAndInvalidHistoryEntriesDoNotHideRecentUserTurn() {
        var row=row(9,"借阅","x".repeat(10000));row.setReviewNote("教职工和学生期限不同");
        var history=new ArrayList<AiMessage>();history.add(message("user","之前的问题"));
        for(int i=0;i<8;i++)history.add(message("tool","不可作为聊天"));
        history.add(null);
        answer("{\"campus\":true,\"question\":\"借书\",\"ids\":[9],\"retry\":\"\"}");
        assertThat(service.resolve(3L,7L,"那我呢",history,List.of(row)).sources().get(0).getContent()).hasSize(10000);
        verify(search).search(7L,"之前的问题");
        verify(model).chatStructured(argThat(m->{var p=m.get(1).content();return p.contains("之前的问题")&&p.contains("教职工和学生期限不同")&&p.contains("\"truncated\":true")&&!p.contains("不可作为聊天")&&p.length()<2500;}),any());
    }

    @Test void concurrentSelectionHasTwoSlotsAndSaturatedRequestsFallBackWithoutWaiting() throws Exception {
        var started=new CountDownLatch(2);var release=new CountDownLatch(1);var count=new AtomicInteger();
        when(model.chatStructured(any(),any())).thenAnswer(c->{count.incrementAndGet();started.countDown();assertThat(release.await(3,TimeUnit.SECONDS)).isTrue();return result("{\"campus\":false,\"question\":\"你好\",\"ids\":[],\"retry\":\"\"}");});
        var executor=Executors.newFixedThreadPool(2);
        try {
            var a=executor.submit(()->service.resolve(3L,7L,"你好",List.of(),List.of()));
            var b=executor.submit(()->service.resolve(3L,7L,"你好",List.of(),List.of()));
            assertThat(started.await(2,TimeUnit.SECONDS)).isTrue();
            assertThat(service.resolve(3L,7L,"你好",List.of(),List.of()).assessed()).isFalse();
            assertThat(count).hasValue(2);release.countDown();
            assertThat(a.get(3,TimeUnit.SECONDS).assessed()).isTrue();assertThat(b.get(3,TimeUnit.SECONDS).assessed()).isTrue();
        } finally { release.countDown();executor.shutdownNow(); }
    }

    @Test void largeChineseContextFitsProviderInputCapAndUnshownIdsAreRejected() {
        var rows=new ArrayList<KnowledgeSearchResult>();
        for(int i=1;i<=5;i++){var r=row(i,"借阅".repeat(90),"借".repeat(10000));r.setReviewNote("核读".repeat(350));rows.add(r);}
        var previous=new ArrayList<KnowledgeSearchResult>();
        for(int i=6;i<=10;i++){var r=row(i,"开放".repeat(90),"馆".repeat(10000));r.setReviewNote("核读".repeat(350));previous.add(r);}
        when(search.search(eq(7L),anyString())).thenReturn(previous);
        var history=List.of(message("user","甲".repeat(700)),message("assistant","乙".repeat(700)),message("user","丙".repeat(700)),message("assistant","丁".repeat(700)));
        when(model.chatStructured(any(),any())).thenAnswer(c->{
            List<AiChatMessage> m=c.getArgument(0);
            assertThat(m.stream().mapToInt(v->v.content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length).sum()).isLessThanOrEqualTo(36000);
            var payload=new com.fasterxml.jackson.databind.ObjectMapper().readTree(m.get(1).content());
            assertThat(payload.path("omittedCandidates").asInt()).isPositive();
            assertThat(payload.path("candidates").toString()).doesNotContain("\"id\":9");
            return result("{\"campus\":true,\"question\":\"借阅\",\"ids\":[9],\"retry\":\"\"}");
        });
        var found=service.resolve(3L,7L,"借".repeat(2000),history,rows);
        assertThat(found.assessed()).isFalse();assertThat(found.sources()).containsExactlyElementsOf(rows);
    }

    private void answer(String json) {when(model.chatStructured(any(),any())).thenReturn(result(json));}
    static AiModelResult result(String json) {return new AiModelResult("synthetic","selector",json,10,9,19);}
    static AiMessage message(String role,String content) {var m=new AiMessage();m.setRole(role);m.setContent(content);return m;}
    static KnowledgeSearchResult row(long id,String title,String content) {var r=new KnowledgeSearchResult();r.setChunkId(id);r.setDocumentId(id);r.setTitle(title);r.setContent(content);return r;}
}
