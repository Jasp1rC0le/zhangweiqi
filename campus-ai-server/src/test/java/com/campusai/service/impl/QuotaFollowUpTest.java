package com.campusai.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class QuotaFollowUpTest {
    @Test
    void acceptsOrderedUniqueProseCitationsBesideOfficialLinks() {
        assertThat(QuotaFollowUp.citedIndexes("返校见[学校校历](https://school.example/calendar)。[资料2][资料1] [资料2]"))
                .containsExactly(2, 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"`[资料1]`", "~~~txt\n[资料1]\n~~~", "    [资料1]", "<code>[资料1]</code>",
            "[资料1](https://school.example/other)", "![资料1]", "\\[资料1]",
            "[资料1][example]", "[资料1]: https://school.example/example", "https://school.example/?p=[资料1]"})
    void ignoresLiteralOrExternallyLinkedSourceMarkers(String content) {
        assertThat(QuotaFollowUp.citedIndexes(content)).isEmpty();
    }

    @Test
    void onlyCarriesExamScopeForTheRequestedShortDetail() {
        assertThat(QuotaFollowUp.carriesCourseExamSubject("哪天呢？", "这学期期末复习考试周是哪周？")).isTrue();
        assertThat(QuotaFollowUp.carriesCourseExamSubject("那去哪办？", "本科缓考怎么申请？")).isTrue();
        assertThat(QuotaFollowUp.carriesCourseExamSubject("那去哪办？", "学校寒假啥时候？")).isFalse();
        assertThat(QuotaFollowUp.carriesCourseExamSubject("那换个话题，校园怎么走？", "本科缓考怎么申请？")).isFalse();
    }
}
