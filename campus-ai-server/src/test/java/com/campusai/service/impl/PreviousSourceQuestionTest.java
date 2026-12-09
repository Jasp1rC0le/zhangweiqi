package com.campusai.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PreviousSourceQuestionTest {
    @Test
    void bindsNaturalFullWidthReferenceToThePrecedingReply() {
        var request = PreviousSourceQuestion.parse("请只按上一条回复里的【资料２】，9月24日给谁？").orElseThrow();
        assertThat(request.positions()).containsExactly(2);
        assertThat(request.only()).isTrue();
        assertThat(request.focus()).isEqualTo("9月24日给谁?");
        assertThat(request.scopeInstruction()).contains("上一条的资料2对应本轮[资料1]");
    }

    @Test
    void preservesRequestedOrderAndDeduplicatesRepeatedPositions() {
        var request = PreviousSourceQuestion.parse("根据你刚才引用的资料二、资料1和资料2，说说办理时间").orElseThrow();
        assertThat(request.positions()).containsExactly(2, 1);
        assertThat(request.only()).isFalse();
        assertThat(request.focus()).isEqualTo("说说办理时间");
        assertThat(request.scopeInstruction()).containsSubsequence("资料2对应本轮[资料1]", "资料1对应本轮[资料2]");
    }

    @Test
    void keepsWebAndKnowledgeNumbersSeparateInTheRequestedOrder() {
        var request = PreviousSourceQuestion.parse("就按上一条的网络２、资料1和网络1，分别说说办理时间").orElseThrow();
        assertThat(request.positions()).containsExactly(1);
        assertThat(request.webPositions()).containsExactly(2, 1);
        assertThat(request.only()).isTrue();
        assertThat(request.modelQuestion()).contains("[网络1]、[资料1]、[网络2]");
        assertThat(request.scopeInstruction()).containsSubsequence("网络2对应本轮[网络1]",
                "资料1对应本轮[资料1]", "网络1对应本轮[网络2]");
        assertThat(PreviousSourceQuestion.parse("不要联网，只看上一条的网络1，几号截止？"))
                .hasValueSatisfying(value -> assertThat(value.webPositions()).containsExactly(1));
    }

    @Test
    void nonexistentIndexIsNotPartiallyParsedAsAnAvailableNumber() {
        var request = PreviousSourceQuestion.parse("只看上一条的资料15，几号截止？").orElseThrow();
        assertThat(request.positions()).containsExactly(15);
        assertThat(request.unavailableMessage()).contains("资料15");
    }

    @ParameterizedTest
    @ValueSource(strings = {"根据资料2总结一下", "我上传的资料2里有什么？", "下面是一道题：[资料2]怎么算",
            "不要只按刚才的资料2，请联网查找", "引用语法示例：“只按上条资料2”", "那几号截止？"})
    void doesNotBindStandaloneMaterialsOrAnExampleMention(String question) {
        assertThat(PreviousSourceQuestion.parse(question)).isEmpty();
    }
}
