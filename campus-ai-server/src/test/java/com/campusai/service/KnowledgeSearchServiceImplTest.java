package com.campusai.service;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.knowledge.semantic.KnowledgeSemanticService;
import com.campusai.mapper.KnowledgeChunkMapper;
import com.campusai.service.impl.KnowledgeSearchServiceImpl;
import com.campusai.search.PublicKnowledgeCoverage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

@Timeout(10)
class KnowledgeSearchServiceImplTest {

    @Test
    void publicServiceQuestionsDoNotFillRemainingSlotsWithUnrelatedNotices() {
        List<String> questions=List.of("图书馆没有需要的书，怎样推荐采购", "教学区公共设施坏了找谁报修", "保卫处联系电话和办事入口");
        for (int i=0;i<questions.size();i++) {
            var candidates=List.of(
                    publicResult(135,"读者荐购", "图书馆没有需要的书，可通过微信公众号读者荐购推荐采购。", "图书馆",0.2),
                    publicResult(89,"后勤联系我们", "教学区公共设施报修电话022-28771116。", "后勤基建处",0.1),
                    publicResult(132,"安全工作部办事指南", "保卫处办公室联系电话022-28776060，办事入口见官网。", "安全工作部",0.1),
                    publicResult(12,"财务报销指南", "采购报销需要发票，填写联系电话，经所在部门审核办理。", "财务处",9999),
                    publicResult(70,"全国大学英语四六级考试报名", "教学安排：学生需要填写联系电话，登录教务系统入口。", "教务处",999),
                    publicResult(35,"课堂教学管理", "公共课程教学安排需要遵守课堂纪律。", "教务处",888));
            assertEquals(Set.of(List.of(135L,89L,132L).get(i)),documentIds(retrieve(questions.get(i),candidates)),questions.get(i));
        }
    }

    @Test
    void parallelTopicsKeepRelevantSourcesFromBothWithoutRaisingTheThreshold() {
        var candidates=List.of(
                publicResult(1,"图书馆联系方式","读者咨询电话022-11111111。","图书馆",0.1),
                publicResult(2,"安全工作部联系方式","保卫处办公室电话022-22222222。","安全工作部",0.1),
                publicResult(3,"图书馆服务台","借阅台联系方式见本馆页面。","图书馆",0.01),
                publicResult(4,"学生证补办","办事电话022-33333333。","教务处",1000));
        assertEquals(Set.of(1L,2L,3L),documentIds(retrieve("图书馆和保卫处怎么联系",candidates)));
    }

    @Test
    void topicCoverageRetainsBothSourcesAndReturnsTheHigherScoredOneFirst() {
        var library = publicResult(1, "图书馆联系地址", "读者联系服务台。", "图书馆", 0.01);
        var security = publicResult(2, "保卫处办公室电话", "保卫处办公室电话见本校官网。", "安全工作部", 100_000);
        var results = retrieve("想了解图书馆，保卫处办公室电话是多少？", List.of(library, security));

        assertEquals(List.of(2L, 1L), results.stream().map(KnowledgeSearchResult::getDocumentId).toList());
        assertTrue(results.get(0).getScore() > results.get(1).getScore());
    }

    @Test
    void aKnownTopicDoesNotEraseAnUnknownTopicInALaterClause() {
        var candidates=List.of(
                publicResult(1,"图书馆开放时间","图书馆开放至22点。","图书馆",1),
                publicResult(2,"便民辅具","拐杖可登记借用。","服务中心",0.01),
                publicResult(3,"仪器借用","设备需要填写借用登记表。","实验中心",100));
        assertEquals(Set.of(1L,2L),documentIds(retrieve("图书馆几点关门？还有拐杖可以借用吗？",candidates)));
    }

    @Test
    void campusAliasesWorkInEitherDirection() {
        List<String> questions=List.of("寝室入住规定", "一卡通丢了怎么办", "校招岗位去哪看", "安全工作部电话", "驿站在哪");
        List<String> titles=List.of("学生公寓入住规定","校园卡遗失补办","就业招聘通知","保卫处联系电话","校园快递服务");
        for(int i=0;i<questions.size();i++) {
            var relevant=publicResult(10,titles.get(i),"办理信息见本页。","相关部门",0.01);
            var unrelated=publicResult(20,"考试安排","请按规定登录系统，联系电话见学院通知。","教务处",100);
            assertEquals(Set.of(10L),documentIds(retrieve(questions.get(i),List.of(unrelated,relevant))),questions.get(i));
        }
    }

    @Test
    void shortUnlistedTermsAndWeakButSpecificMatchesRemainSearchable() {
        for(String topic:List.of("拐杖","VPN","打印")) {
            var relevant=publicResult(1,"便民服务","本页说明"+topic+"服务的办理方式。","服务中心",0.001);
            var unrelated=publicResult(2,"学校通知","学生办理业务需先联系相关部门。","学校",10000);
            assertEquals(Set.of(1L),documentIds(retrieve(topic,List.of(unrelated,relevant))),topic);
        }
        var relevant=publicResult(3,"辅助用品","拐杖在服务台登记借用。","服务中心",0.001);
        var actionOnly=publicResult(4,"仪器借用流程","设备借用需要提供登记信息。","实验中心",10000);
        assertEquals(Set.of(3L),documentIds(retrieve("拐杖可以借用吗",List.of(actionOnly,relevant))));
    }

    @Test
    void aNamedDepartmentCanSupplyContextForAShortContactDocument() {
        var result=publicResult(1,"联系方式","办公室电话022-22222222。","安全工作部",0.01);
        assertEquals(Set.of(1L),documentIds(retrieve("保卫处电话",List.of(result))));
    }

    @Test
    void incidentalYearsAndServiceWordsDoNotHideMissingPublicInformation() {
        var unrelated=publicResult(70,"2026年四六级报名","联系电话和办事入口见官网，需要提供报名信息。","教务处",500);
        String question="2026年保卫处联系方式";
        var results=retrieve(question,List.of(unrelated));
        assertTrue(results.isEmpty());
        assertTrue(PublicKnowledgeCoverage.needsSupplement(question,results));
    }

    @Test
    void genuineSemanticParaphraseIsNotForcedToShareLexicalTerms() {
        var mapper=mock(KnowledgeChunkMapper.class);
        var semantic=mock(KnowledgeSemanticService.class);
        var result=publicResult(90,"学生证遗失补发","办理学生身份凭证重新申领。","教务处",2.8);
        String question="弄丢证明身份的小卡片怎么恢复";
        when(semantic.search(1L,question)).thenReturn(List.of(result));
        var service=new KnowledgeSearchServiceImpl(mapper,semantic);
        assertEquals(Set.of(90L),documentIds(service.search(1L,question)));
    }

    @Test
    void unknownCompoundSubjectsAreNotDestroyedByRemovingContextWords() {
        for(String subject:List.of("校园网","学生会")) {
            var relevant=publicResult(1,subject+"服务指南","办理步骤见本页。","服务中心",0.001);
            var contextOnly=publicResult(2,"校园学生安全说明","学校师生需要填写信息后办理业务。","学校",100);
            assertEquals(Set.of(1L),documentIds(retrieve(subject+(subject.equals("校园网")?"怎么开通":"怎么加入"),
                    List.of(contextOnly,relevant))),subject);
        }
    }

    @Test
    void academicCalendarSurvivesConversationalTimingQuestions() {
        var calendar = publicResult(1, "学年校历",
                "寒假从1月25日开始。2月26日报到。第20周为复习考试周。暑假从7月12日开始。", "教务处", 0.01);
        var unrelated = publicResult(2, "公共课程教学安排",
                "教务系统公布具体考试时间，详见学校通知。", "教务处", 100);
        for (var entry : List.of(
                List.of("咱学校寒假几号放到几号，一共几周？", "寒假"),
                List.of("春季开学报到上课日期", "报到"),
                List.of("想先看看这学期的复习考试周是哪几天", "复习考试周"),
                List.of("明年啥时候开始放暑假", "暑假"))) {
            String question = entry.get(0);
            assertTrue(capturedTerms(question).contains(entry.get(1)), question);
            assertEquals(Set.of(1L), documentIds(retrieve(question, List.of(unrelated, calendar))), question);
        }
    }

    @Test
    void genericNounsInsideAnUnlistedDepartmentNameAreNotDiscarded() {
        var relevant=publicResult(200,"信息中心联系方式","办公室电话022-11111111。","信息中心",0.001);
        var unrelated=publicResult(201,"艺术中心联系方式","办公室电话022-22222222。","艺术中心",1000);
        assertEquals(Set.of(200L),documentIds(retrieve("信息中心电话",List.of(unrelated,relevant))));
    }

    @Test
    void fiveResultBudgetReservesASourceForAWeakerSecondRequestedTopic() {
        var candidates=new java.util.ArrayList<KnowledgeSearchResult>();
        for(long id=1;id<=6;id++)candidates.add(publicResult(id,"图书馆联系指南"+id,
                "图书馆读者服务台联系方式见本页。","图书馆",1000-id));
        candidates.add(publicResult(7,"安全工作部联系方式","保卫处办公室联系电话022-22222222。","安全工作部",0.001));
        var results=retrieve("图书馆和保卫处怎么联系",candidates);
        assertEquals(5,results.size());
        assertTrue(documentIds(results).contains(7L));
        assertEquals(4,results.stream().filter(row->row.getDocumentId()!=7L).count());
    }

    @Test
    void fiveResultBudgetAlsoPreservesAnUnlistedSecondSubject() {
        var candidates=new java.util.ArrayList<KnowledgeSearchResult>();
        for(long id=1;id<=6;id++)candidates.add(publicResult(id,"图书馆借阅指南"+id,
                "图书馆借书规则见本页。","图书馆",1000-id));
        candidates.add(publicResult(7,"便民辅具","拐杖可在服务台登记借用。","服务中心",0.001));
        var results=retrieve("图书馆和拐杖可以借用吗",candidates);
        assertEquals(5,results.size());
        assertTrue(documentIds(results).contains(7L));
        assertEquals(4,results.stream().filter(row->row.getDocumentId()!=7L).count());
    }

    @Test
    void semanticRecallIsNotSilentlyReclassifiedAsLexicallyValidated() {
        // Explicit boundary: semantic precision is a separate evaluation. Its existing
        // cosine gate may still admit a result without any lexical topic evidence.
        var mapper=mock(KnowledgeChunkMapper.class);var semantic=mock(KnowledgeSemanticService.class);
        String question="保卫处电话";
        var broad=publicResult(70,"四六级报名","联系电话见报名系统。","教务处",2.7);
        when(mapper.searchPublished(eq(1L),eq(question),eq(24))).thenReturn(List.of(broad));
        when(semantic.search(1L,question)).thenReturn(List.of(broad));
        assertEquals(Set.of(70L),documentIds(new KnowledgeSearchServiceImpl(mapper,semantic).search(1L,question)));
        assertTrue(retrieve(question,List.of(publicResult(70,"四六级报名","联系电话见报名系统。","教务处",2.7))).isEmpty());
    }

    private List<KnowledgeSearchResult> retrieve(String question,List<KnowledgeSearchResult> candidates) {
        var mapper=mock(KnowledgeChunkMapper.class);
        when(mapper.searchPublished(eq(1L),org.mockito.ArgumentMatchers.anyString(),eq(24))).thenReturn(candidates);
        return new KnowledgeSearchServiceImpl(mapper).search(1L,question);
    }

    private Set<Long> documentIds(List<KnowledgeSearchResult> rows) {
        return rows.stream().map(KnowledgeSearchResult::getDocumentId).collect(Collectors.toSet());
    }

    private KnowledgeSearchResult publicResult(long id,String title,String body,String department,double score) {
        var result=result(id,id,title,body,score);result.setSourceDepartment(department);
        result.setCategory("校园办事");result.setSourceUrl("https://example.tsguas.edu.cn/public-notice");return result;
    }

    @Test
    void shouldPrioritizeTopicsAfterAnIntroductoryYearInLongQuestions() {
        List<String> terms = capturedTerms("我是2023级学生，也要参加实验室安全线上学习和准入考核吗？"
                + "9月21日是不是所有学生考试截止日？实验指导书应有哪些安全内容？");
        assertTrue(terms.containsAll(List.of("实验室", "安全", "准入", "考核", "指导书")));
        assertTrue(terms.size() <= 16);
        assertEquals(terms.size(), terms.stream().distinct().count());
    }

    @Test
    void shouldKeepBothVenuesInAMixedQuestion() {
        List<String> terms = capturedTerms("图书馆座位什么时候能预约？暂离35分钟回来怎么办？"
                + "这套时间能用于体育馆抢场吗？");
        assertTrue(terms.containsAll(List.of("图书馆", "体育馆", "借阅")));
        assertTrue(terms.size() <= 16);
    }

    @Test
    void shouldKeepLaterClausesForTopicsOutsideTheLexicon() {
        List<String> terms = capturedTerms("最近事情很多忙着整理笔记还有很多事情想了解一下，请问拐杖可以借用吗？");
        assertTrue(terms.contains("拐杖"));
        assertTrue(terms.size() <= 16);
    }

    @Test
    void preservesSpecificActionsInLongerQuestionsAboutKnownSubjects() {
        List<String> terms = capturedTerms("我今天才发现校园卡丢了要去哪挂失，补卡要带什么？");
        assertTrue(terms.containsAll(List.of("校园卡", "挂失", "补卡")), terms.toString());
        assertTrue(terms.size() <= 16);
    }

    @Test
    void anInstitutionNameDoesNotCrowdOutTheSpecificFieldInAnAdmissionsSearch() {
        for (String question : List.of(
                "天津中德应用技术大学 中德2027的全日制专业硕士读几年 一年学费多少",
                "天津中德应用技术大学2027年全日制专业硕士学制及学费标准")) {
            var terms = capturedTerms(question);
            assertTrue(terms.contains("学费"), terms.toString());
            assertTrue(terms.contains("硕士"), terms.toString());
            assertTrue(terms.size() <= 16, terms.toString());
        }
    }

    @Test
    void shouldRankSafetyTopicAboveAMatchingYearInUnrelatedCourseRules() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(mapper);
        String query = "我是2023级学生 实验室安全线上学习和准入考核怎么安排 指导书要有哪些安全内容";
        KnowledgeSearchResult unrelated = result(1L, 132L, "2023课程考试规范",
                "2023级学生考试截止日与成绩复核", 20.0);
        KnowledgeSearchResult safety = result(2L, 142L, "实验室安全线上学习 准入考核与指导书",
                "2023至2026级学生应按学院安排完成实验室安全学习和准入考核", 1.0);
        when(mapper.searchPublished(eq(1L), eq(query), eq(24))).thenReturn(List.of(unrelated));
        when(mapper.searchPublishedByTerms(eq(1L), eq(query), anyList(), eq(24)))
                .thenReturn(List.of(unrelated, safety));
        assertEquals(142L, service.search(1L, query).get(0).getDocumentId());
    }

    private List<String> capturedTerms(String query) {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        var service = new KnowledgeSearchServiceImpl(mapper);
        service.search(7L, query);
        ArgumentCaptor<List<String>> terms = ArgumentCaptor.forClass(List.class);
        verify(mapper).searchPublishedByTerms(eq(7L), org.mockito.ArgumentMatchers.anyString(), terms.capture(), eq(24));
        return terms.getValue();
    }

    @Test
    void combinesSemanticOnlyCandidateWithKeywordCandidates() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        KnowledgeSemanticService semantic = mock(KnowledgeSemanticService.class);
        KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(mapper, semantic);
        KnowledgeSearchResult semanticOnly = result(9L, 90L, "借书时段", "图书馆借阅安排", 2.5);
        when(mapper.searchPublished(eq(1L), eq("图书馆几点关门"), eq(24)))
                .thenReturn(List.of());
        when(mapper.searchPublishedByTerms(eq(1L), eq("图书馆几点关门"), anyList(), eq(24)))
                .thenReturn(List.of());
        when(semantic.search(1L, "图书馆几点关门")).thenReturn(List.of(semanticOnly));

        assertEquals(90L, service.search(1L, "图书馆几点关门").get(0).getDocumentId());
        verify(semantic).rerank(eq("图书馆几点关门"), org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void shouldMergeFallbackCandidatesAndPreferExactTitleMatch() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(mapper);

        KnowledgeSearchResult broadFullText = result(
                1L,
                1L,
                "校园场馆说明",
                "图书馆为校内学习场馆",
                8.0
        );
        KnowledgeSearchResult exactFallback = result(
                2L,
                2L,
                "图书馆工作日开放时间",
                "工作日开放至二十二点",
                3.0
        );

        when(mapper.searchPublished(eq(1L), eq("图书馆工作日几点关门"), eq(24)))
                .thenReturn(List.of(broadFullText));
        when(mapper.searchPublishedByTerms(
                eq(1L),
                eq("图书馆工作日几点关门"),
                anyList(),
                eq(24)
        )).thenReturn(List.of(exactFallback, broadFullText));

        List<KnowledgeSearchResult> results =
                service.search(1L, "图书馆工作日几点关门？");

        assertEquals(2, results.size());
        assertEquals(2L, results.get(0).getChunkId());
        assertTrue(results.get(0).getScore() > results.get(1).getScore());
    }

    @Test
    void shouldLimitRepeatedChunksFromTheSameDocument() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(mapper);

        List<KnowledgeSearchResult> candidates = List.of(
                result(1L, 10L, "校园卡补办", "校园卡补办地点一", 10.0),
                result(2L, 10L, "校园卡补办", "校园卡补办地点二", 9.0),
                result(3L, 10L, "校园卡补办", "校园卡补办地点三", 8.0),
                result(4L, 11L, "校园卡充值", "校园卡充值说明", 7.0)
        );

        when(mapper.searchPublished(eq(1L), eq("校园卡补办"), eq(24)))
                .thenReturn(candidates);
        when(mapper.searchPublishedByTerms(eq(1L), eq("校园卡补办"), anyList(), eq(24)))
                .thenReturn(List.of());

        List<KnowledgeSearchResult> results = service.search(1L, "校园卡补办");

        assertEquals(3, results.size());
        assertEquals(2, results.stream().filter(item -> item.getDocumentId() == 10L).count());
    }

    @Test
    void shouldSkipDatabaseForBlankQuery() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(mapper);

        assertTrue(service.search(1L, "  ").isEmpty());
        verify(mapper, never()).searchPublished(eq(1L), eq(""), eq(24));
        verify(mapper, never()).searchPublishedByTerms(eq(1L), eq(""), anyList(), eq(24));
    }

    @Test
    void expandsCommonCampusSynonyms() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(mapper);
        when(mapper.searchPublished(eq(1L), eq("学校附近饭店"), eq(24))).thenReturn(List.of());
        when(mapper.searchPublishedByTerms(eq(1L), eq("学校附近饭店"), anyList(), eq(24)))
                .thenReturn(List.of());

        service.search(1L, "学校附近饭店");

        ArgumentCaptor<List<String>> terms = ArgumentCaptor.forClass(List.class);
        verify(mapper).searchPublishedByTerms(eq(1L), eq("学校附近饭店"), terms.capture(), eq(24));
        assertTrue(terms.getValue().contains("食堂"));
        assertTrue(terms.getValue().contains("餐厅"));
    }

    @Test
    void enrichesTopResultsWithNeighborChunksAndExpandsExtendedColloquialSynonyms() {
        KnowledgeChunkMapper mapper = mock(KnowledgeChunkMapper.class);
        KnowledgeSearchServiceImpl service = new KnowledgeSearchServiceImpl(mapper);

        KnowledgeSearchResult hit = publicResult(50, "校园作息时间表", "第1-2节 08:30-10:05；第3-4节 10:25-12:00。", "教务处", 5.0);
        hit.setChunkIndex(1);

        var prev = new com.campusai.knowledge.entity.KnowledgeChunk();
        prev.setDocumentId(50L);
        prev.setChunkIndex(0);
        prev.setContent("天津中德应用技术大学全日制本科与高职教学统一作息安排如下，请提前10分钟到教室。");
        var next = new com.campusai.knowledge.entity.KnowledgeChunk();
        next.setDocumentId(50L);
        next.setChunkIndex(2);
        next.setContent("【校园作息时间表】\n第5-6节 14:00-15:35；第7-8节 15:50-17:25；第9-10节 18:30-20:05。");

        when(mapper.searchPublished(eq(1L), org.mockito.ArgumentMatchers.anyString(), eq(24)))
                .thenReturn(List.of(hit));
        when(mapper.findNeighborChunks(50L, 0, 2)).thenReturn(List.of(prev, next));

        List<KnowledgeSearchResult> results = service.search(1L, "上下课时间怎么安排");
        assertEquals(1, results.size());
        assertTrue(results.get(0).getContent().contains("08:30-10:05"));
        assertTrue(results.get(0).getContent().contains("14:00-15:35"));
        assertTrue(results.get(0).getContent().contains("提前10分钟"));
    }

    private KnowledgeSearchResult result(
            Long chunkId,
            Long documentId,
            String title,
            String content,
            Double score) {

        KnowledgeSearchResult result = new KnowledgeSearchResult();
        result.setChunkId(chunkId);
        result.setDocumentId(documentId);
        result.setTitle(title);
        result.setCategory("校园生活");
        result.setSourceDepartment("图书馆");
        result.setSourceUrl("https://example.edu.cn/source");
        result.setPublishedAt(LocalDateTime.now().minusDays(10));
        result.setContent(content);
        result.setScore(score);
        return result;
    }
}
