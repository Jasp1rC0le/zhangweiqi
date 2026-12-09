package com.campusai.service.impl;

import com.campusai.search.WebSearchOutcome;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WebLookupAnswerTest {
    private static final String SEARCHED = "这次搜索没找到可用的网页资料。";

    @ParameterizedTest
    @ValueSource(strings = {"我不能替你联网，", "我无法联网核对，", "我这边没法直接上网查证。",
            "**作为AI助手，我无法直接浏览外部网页**。", "我现在没有使用网页搜索的能力。"})
    void replacesAFalseOpeningAcrossSplitDeltasAndKeepsTheSourcedAnswer(String opening) {
        var strokes = new StringBuilder();
        var gate = new WebLookupAnswer.OpeningStream(strokes::append, SEARCHED);
        String facts = "2023 年学校公布的是旧版要求。[资料1]";
        String original = opening + facts;
        original.chars().forEach(code -> gate.accept(String.valueOf((char) code)));
        gate.finish();

        assertThat(WebLookupAnswer.correctOpening(original, SEARCHED)).isEqualTo(SEARCHED + "\n\n" + facts);
        assertThat(strokes.toString()).isEqualTo(SEARCHED + "\n\n" + facts);
    }

    @Test
    void keepsTheWholeOpeningUntilTheModelProvidesItsDelimiter() {
        var deltas = new StringBuilder();
        var gate = new WebLookupAnswer.OpeningStream(deltas::append, SEARCHED);
        gate.accept("我无法联网核对");
        assertThat(deltas).isEmpty();
        gate.accept("，");
        assertThat(deltas.toString()).isEqualTo(SEARCHED + "\n\n");
        gate.accept("已核对的旧版仍可查阅。[资料1]");
        gate.finish();
        assertThat(deltas.toString()).endsWith("已核对的旧版仍可查阅。[资料1]");
    }

    @Test
    void ordinaryFirstDeltaPassesThroughAndQuotedStatementsStayIntact() {
        var deltas = new StringBuilder();
        var gate = new WebLookupAnswer.OpeningStream(deltas::append, SEARCHED);
        gate.accept("按学校资料，");
        assertThat(deltas.toString()).isEqualTo("按学校资料，");
        String quoted = "“我无法联网”是页面上的提示，具体原因请向主管部门核对。";
        assertThat(WebLookupAnswer.correctOpening(quoted, SEARCHED)).isEqualTo(quoted);
        assertThat(WebLookupAnswer.correctOpening("我无法联网确认附件当前是否有效。", SEARCHED))
                .isEqualTo("我无法联网确认附件当前是否有效。");
    }

    @Test
    void unavailableAndPartialLookupsDoNotUseTheCompletedMessage() {
        var complete = WebSearchOutcome.State.COMPLETED;
        var unavailable = WebSearchOutcome.State.UNAVAILABLE;
        assertThat(WebLookupAnswer.status(new WebSearchOutcome(unavailable, List.of())))
                .isEqualTo("本轮网页搜索暂不可用。");
        assertThat(WebLookupAnswer.status(new WebSearchOutcome(complete.combine(unavailable), List.of())))
                .isEqualTo("本轮部分网页检索未完成。");
        assertThat(WebLookupAnswer.status(WebSearchOutcome.notRun())).isEmpty();
    }

    @Test
    void directOfficialReadsAndFallbackLinksDescribeOnlyTheEvidenceTheyProvide() {
        var original = new WebSearchResult("官网公告", "https://example.edu/notice",
                "本轮读到的正文", "", Evidence.OFFICIAL_ARTICLE);
        var portal = new WebSearchResult("学生助困", "https://example.edu/aid",
                "", "", Evidence.OFFICIAL_INDEX_LINK);
        assertThat(WebLookupAnswer.status(new WebSearchOutcome(WebSearchOutcome.State.NOT_RUN, List.of(original))))
                .isEqualTo("这次已核对公开网页原文。");
        assertThat(WebLookupAnswer.status(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of(original))))
                .isEqualTo("这次已直接核对官网原文。");
        assertThat(WebLookupAnswer.status(new WebSearchOutcome(WebSearchOutcome.State.PARTIAL, List.of(original))))
                .isEqualTo("已核对部分官网原文，另有网页未读到。");
        assertThat(WebLookupAnswer.status(new WebSearchOutcome(WebSearchOutcome.State.COMPLETED, List.of(portal))))
                .isEqualTo("目前有可参考的网页入口，原文还需核对。");
    }

    @Test
    void blankOfficialArticleIsTreatedAsAReferenceLink() {
        var empty = new WebSearchResult("官网公告", "https://example.edu/notice",
                "  ", "2026-11-15", Evidence.OFFICIAL_ARTICLE);
        assertThat(WebLookupAnswer.status(new WebSearchOutcome(WebSearchOutcome.State.COMPLETED, List.of(empty))))
                .isEqualTo("目前有可参考的网页入口，原文还需核对。");
    }

    @Test
    void dateFollowUpUsesOnlyAnOfficialBodyThatActuallyMentionsTheDate() {
        var lead = new WebSearchResult("合成搜索摘要", "https://example.edu/lead",
                "11月22日安排教务核对。", "", Evidence.SEARCH_SUMMARY);
        var other = new WebSearchResult("合成的另一份公告", "https://example.edu/other",
                "12月12日安排四六级笔试。", "", Evidence.OFFICIAL_ARTICLE);
        var original = new WebSearchResult("合成口语安排", "https://example.edu/original",
                "11月22日为英语六级口语考试。", "", Evidence.OFFICIAL_ARTICLE);
        String focus = "11月22日是什么安排？";
        assertThat(CampusSourcesReply.forDateLookup(focus, List.of(), List.of(lead))).isEmpty();
        var answer = CampusSourcesReply.forDateFollowUp(focus, List.of(), List.of(lead, other, original), false, false);
        assertThat(answer.result().content()).contains("11月22日为英语六级口语考试", "[网络1]")
                .doesNotContain("不止一处", "教务核对");
        assertThat(answer.web()).containsExactly(original);
    }
}
