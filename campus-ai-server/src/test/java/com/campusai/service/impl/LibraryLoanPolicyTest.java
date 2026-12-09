package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LibraryLoanPolicyTest {
    private static final String RULES = """
            在校教职工每人最多外借20册，借期180天。图书无人预约可续借一次，从原应还日延长90天。
            在校学生每人最多外借10册，借期30天。图书无人预约可续借一次，从原应还日延长15天。
            外聘教师及外来进修人员只可在馆内阅览。馆内一次可取阅5册，这个数字是取阅上限。
            用开通权限的本人校园一卡通到相应楼层服务台借书，不可代借或借用他人证件。
            官网借阅规则原图 https://tsg.tsguas.edu.cn/__local/L/01/fixture.jpg 。
            """;
    private static final String FIRST = "本校图书馆在校学生能借几本、借多久、续借几次？";

    @Test
    void distinguishesExternalLoanFromInLibraryUseAndInheritsReaderAndQuestion() {
        var evidence = source(RULES);
        var first = LibraryLoanPolicy.match(FIRST, List.of()).answer(List.of(evidence));
        assertThat(first.result().content()).contains("在校学生最多外借 10 册", "借期 30 天", "续借一次", "原应还日起延长 15 天", "馆内单次取阅上限为 5 册")
                .doesNotContain("教职工");
        assertThat(first.local()).containsExactly(evidence);
        assertThat(first.web().get(0).url()).endsWith("/fixture.jpg");

        var teacher = LibraryLoanPolicy.match("那老师呢？", List.of(user(FIRST))).answer(List.of(evidence));
        assertThat(teacher.result().content()).contains("在校教职工最多外借 20 册", "借期 180 天", "原应还日起延长 90 天");
        var reservation = LibraryLoanPolicy.match("有人预约的话还能续借吗？", List.of(user(FIRST), user("那老师呢？"))).answer(List.of(evidence));
        assertThat(reservation.result().content()).startsWith("已有预约的图书无法续借。").contains("延长 90 天").doesNotContain("延长 15 天");
        var guest = LibraryLoanPolicy.match("那外聘老师呢？", List.of(user(FIRST), user("那老师呢？"))).answer(List.of(evidence));
        assertThat(guest.result().content()).contains("外聘教师和外来进修人员仅限馆内阅览").doesNotContain("外借 20 册", "延长 90 天");
        var comparison = LibraryLoanPolicy.match("图书馆学生到底是5本还是10本？", List.of()).answer(List.of(evidence));
        assertThat(comparison.result().content()).contains("最多外借 10 册", "馆内单次取阅上限为 5 册");
    }

    @Test
    void handlesOwnBalanceWithoutApplyingAPublicQuotaAsAPersonalResult() {
        var reply = LibraryLoanPolicy.match("那我现在借了几本？", List.of(user(FIRST))).answer(List.of(source(RULES)));
        assertThat(reply.result().content()).contains("需要查本人借阅账户", "流通服务台").doesNotContain("10 册", "20 册");
        assertThat(reply.local()).isEmpty();
        assertThat(LibraryLoanPolicy.match("那老师呢？", List.of(user(FIRST), user("帮我查今天的课表")))).isNull();
        assertThat(LibraryLoanPolicy.match("天津大学图书馆老师能借几本？", List.of(user(FIRST)))).isNull();
        assertThat(LibraryLoanPolicy.match("图书馆坐哪层、何时闭馆？", List.of(user(FIRST)))).isNull();
        assertThat(LibraryLoanPolicy.match("本校图书馆借书逾期罚款怎么计算？", List.of(user(FIRST)))).isNull();
        assertThat(LibraryLoanPolicy.match("本校图书馆超期了还能续借吗？", List.of(user(FIRST)))).isNull();
    }

    @Test
    void ignoresOtherSourcesAndWithholdsClaimsForExpiredOrUnreviewedEvidence() {
        var question = LibraryLoanPolicy.match(FIRST, List.of());
        var old = source(RULES);
        old.setReviewAfter(KnowledgeFreshness.now().minusDays(1));
        var other = source(RULES.replace("外借10册", "外借99册"));
        other.setSourceUrl("https://tsg.tsguas.edu.cn/info/4253/2000.htm");
        var expired = source(RULES);
        expired.setExpiresAt(KnowledgeFreshness.now().minusDays(1));
        var incomplete = source("官网借阅规则原图 https://tsg.tsguas.edu.cn/__local/L/01/fixture.jpg 。");
        for (var evidence : List.of(List.of(old, other), List.of(expired), List.of(incomplete))) {
            var response = question.answer(evidence);
            assertThat(response.local()).isEmpty();
            assertThat(response.result().content()).contains("暂未核对").doesNotContain("99 册", "10 册");
        }
    }

    private static AiMessage user(String content) {
        var message = new AiMessage();
        message.setRole("user");
        message.setContent(content);
        return message;
    }

    private static KnowledgeSearchResult source(String content) {
        var source = new KnowledgeSearchResult();
        source.setChunkId(7L);
        source.setDocumentId(9L);
        source.setTitle("图书馆文献借阅规则");
        source.setSourceUrl(LibraryLoanPolicy.SOURCE);
        source.setDocumentStatus("PUBLISHED");
        source.setReviewedAt(KnowledgeFreshness.now().minusDays(2));
        source.setReviewAfter(KnowledgeFreshness.now().plusDays(2));
        source.setContent(content);
        return source;
    }
}
