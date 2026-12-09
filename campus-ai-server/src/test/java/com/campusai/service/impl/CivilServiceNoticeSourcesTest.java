package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CivilServiceNoticeSourcesTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 22);
    private static final String NATIONAL = "https://shanghai.chinatax.gov.cn/xxgk/rsxx/202610/t481763.html";
    private static final String TIANJIN = "https://www.tj.gov.cn/zwgk/zfxxgkzl/fdzdgknr/zkly/zk/202611/t20261103_7649185.html";

    @Test void nationalExamInTianjinKeepsItsOwnTicketSource() {
        var national = notice(NATIONAL);
        var result = CivilServiceNoticeSources.answer("2027年国考天津考区笔试准考证从哪儿打印？",
                TODAY, query -> List.of(notice(TIANJIN), national)).orElseThrow();
        assertEquals(List.of(national), result.local());
        assertTrue(result.result().content().contains("11月23日"));
        assertFalse(result.result().content().contains("11月28日"));
    }

    @Test void separatesBothTicketWindowsAndCitations() {
        var national = notice(NATIONAL);
        var tianjin = notice(TIANJIN);
        var result = CivilServiceNoticeSources.answer("2027年度国考和天津市考，准考证分别哪天打印？",
                TODAY, query -> List.of(tianjin, national)).orElseThrow();
        assertEquals(List.of(national, tianjin), result.local());
        assertTrue(result.result().content().matches("(?s).*国考.*11月23日.*\\[资料1\\].*天津市考.*11月28日.*\\[资料2\\]"));
    }

    @Test void keepsPublicAndProfessionalExamsDistinctWhenBothWereRequested() {
        var result = CivilServiceNoticeSources.answer("2027天津市考公共科目和专业科目的笔试时间",
                TODAY, query -> List.of(notice(TIANJIN))).orElseThrow();
        assertTrue(result.result().content().contains("公共科目笔试 · 12月6日"));
        assertTrue(result.result().content().contains("专业科目笔试 · 12月5日"));
        assertFalse(result.result().content().contains("准考证打印 ·"));
    }

    @Test void scoreAnnouncementKeepsThePrecisionOfEachSource() {
        var result = CivilServiceNoticeSources.answer("2027年度国考和天津市考分别什么时候查笔试成绩？",
                TODAY, query -> List.of(notice(TIANJIN), notice(NATIONAL))).orElseThrow();
        assertTrue(result.result().content().matches("(?s).*国考.*2027年1月另行通知.*\\[资料1\\].*天津市考.*2027年1月29日.*\\[资料2\\]"));
        assertTrue(CivilServiceNoticeSources.asksPublicScoreSchedule("2027国考哪天出分"));
        assertFalse(CivilServiceNoticeSources.asksPublicScoreSchedule("我2027年国考笔试成绩是多少"));
        assertTrue(CivilServiceNoticeSources.answer("我2027年国考笔试成绩是多少", TODAY,
                query -> fail("A personal result must not use the published schedule")).isEmpty());
    }

    @Test void unavailableOrWrongYearSourcesStayOnTheirOwnRoutes() {
        assertTrue(CivilServiceNoticeSources.answer("2026年国考准考证哪天打印？", TODAY,
                query -> fail("This cycle must not read the 2027 notice")).isEmpty());
        assertTrue(CivilServiceNoticeSources.answer("2027北京公务员考试准考证入口", TODAY,
                query -> fail("A different recruiting authority must not use the local notice")).isEmpty());
        var due = notice(NATIONAL);
        due.setReviewAfter(KnowledgeFreshness.now().minusDays(1));
        assertTrue(CivilServiceNoticeSources.answer("2027国考准考证什么时候打印", TODAY,
                query -> List.of(due)).isEmpty());
    }

    private static KnowledgeSearchResult notice(String url) {
        var source = new KnowledgeSearchResult();
        source.setChunkId(url.equals(NATIONAL) ? 11L : 12L);
        source.setSourceUrl(url);
        source.setDocumentStatus("PUBLISHED");
        source.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        source.setReviewAfter(KnowledgeFreshness.now().plusDays(1));
        if (url.equals(NATIONAL)) {
            source.setTitle("中央机关及其直属机构2027年度考试录用公务员公告");
            source.setContent("""
                    准考证打印 · 11月23日至29日。
                    公共科目笔试 · 11月29日。
                    专业科目笔试 · 11月28日。
                    成绩查询 · 2027年1月另行通知。
                    """);
        } else {
            source.setTitle("天津市2027年度考试录用公务员公告");
            source.setContent("""
                    准考证打印 · 11月28日8时30分起。
                    公共科目笔试 · 12月6日。
                    专业科目笔试 · 12月5日。
                    成绩查询 · 2027年1月29日。
                    """);
        }
        return source;
    }
}
