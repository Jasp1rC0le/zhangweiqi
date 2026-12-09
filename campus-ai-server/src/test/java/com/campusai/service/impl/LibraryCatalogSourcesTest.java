package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LibraryCatalogSourcesTest {
    @Test void followsTheLatestCatalogueQuestionWithoutTakingOverUnrelatedTopics() {
        var original = question("学校图书馆里有没有《高等数学》纸质书？");
        assertThat(LibraryCatalogSources.matches(original.getContent(), List.of())).isTrue();
        assertThat(LibraryCatalogSources.matches("那还能借到吗？", List.of(original))).isTrue();
        assertThat(LibraryCatalogSources.matches("在哪一层呢", List.of(original, question("那还能借到吗？")))).isTrue();
        assertThat(LibraryCatalogSources.matches("那还能借到吗？", List.of(original, question("今天天气怎么样")))).isFalse();
        for (String text : List.of("学校图书馆几点关门", "纸质馆藏借几本", "学校没有书如何荐购",
                "天津市图书馆书目检索", "写代码实现书目检索")) {
            assertThat(LibraryCatalogSources.matches(text, List.of(original))).isFalse();
        }
    }

    @Test void onlyReviewedGuideCanSupplyInstructionsAndNeverASpecificShelfOrLoanStatus() {
        var source = new KnowledgeSearchResult();
        source.setTitle("图书馆书目检索与纸质馆藏查询");
        source.setDocumentId(293L);
        source.setChunkId(400L);
        source.setSourceUrl(LibraryCatalogSources.SOURCE);
        source.setDocumentStatus("PUBLISHED");
        source.setReviewedAt(KnowledgeFreshness.now().minusDays(2));
        source.setReviewAfter(KnowledgeFreshness.now().plusDays(2));
        source.setContent("书目检索显示馆藏地点和索书号，可用书名、作者、ISBN查询。");
        var answer = LibraryCatalogSources.answer(List.of(source));
        assertThat(answer.local()).containsExactly(source);
        assertThat(answer.result().content()).contains("实时流通状态", "馆藏地点和索书号", "[资料1]")
                .doesNotContain("在架", "保证可借", "五楼", "六楼");
        source.setReviewAfter(KnowledgeFreshness.now().minusDays(1));
        var handoff = LibraryCatalogSources.answer(List.of(source));
        assertThat(handoff.local()).isEmpty();
        assertThat(handoff.web()).singleElement().satisfies(link -> assertThat(link.url()).isEqualTo(LibraryCatalogSources.SOURCE));
        assertThat(handoff.result().content()).contains("核对书目检索入口", "[网络1]").doesNotContain("[资料1]");
    }

    private AiMessage question(String text) {
        var message = new AiMessage();
        message.setRole("user");
        message.setContent(text);
        return message;
    }
}
