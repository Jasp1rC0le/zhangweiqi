package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.OfficialWebDestination;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CourseExamProcedureTest {
    private static final String UNDERGRAD = "全日制本科期末缓考、缺考重修与成绩发布和复核";
    private static final String VOCATIONAL = "高职期末缺考、补考计分、重考与缓考";
    private static final String BACHELOR_URL = "https://xsgz.tsguas.edu.cn/undergraduate";
    private static final String VOCATIONAL_URL = "https://jwc.tsguas.edu.cn/vocational";

    @Test
    void comparesRepeatOptionsWithTheMatchingCitationForEachLevel() {
        var bachelor = source(UNDERGRAD, BACHELOR_URL, "本科普通课程补考仍不合格，应申请重修。");
        var vocational = source(VOCATIONAL, VOCATIONAL_URL, "普通课程补考后仍不合格，可参加学校统一组织的一次重考。");
        var reply = answer("补考没过怎么办？", vocational, bachelor);

        assertThat(reply.local()).containsExactly(bachelor, vocational);
        assertThat(reply.result().content()).contains("申请重修。 [资料1]", "一次重考。 [资料2]");
        assertThat(answer("我是高职，补考没过怎么办？", bachelor, vocational).local()).containsExactly(vocational);
    }

    @Test
    void treatsAnEnrolledTopUpStudentAsUndergraduateAndDoesNotUseAnExpiredReview() {
        var bachelor = source(UNDERGRAD, BACHELOR_URL, "本科普通课程补考仍不合格，应申请重修。");
        bachelor.setReviewAfter(KnowledgeFreshness.now().minusMinutes(1));
        var vocational = source(VOCATIONAL, VOCATIONAL_URL, "普通课程补考后仍不合格，可参加学校统一组织的一次重考。");
        var reply = answer("我是高职升本科在读，补考没过怎么办？", vocational, bachelor);
        assertThat(reply.local()).isEmpty();
        assertThat(reply.result().content()).contains("本科", "教学办").doesNotContain("一次重考");
    }

    @Test
    void distinguishesAnUnrecordedPrivateResultFromPublicProcedure() {
        var reply = answer("我的缓考申请审批结果出来了吗？");
        assertThat(reply.local()).isEmpty();
        assertThat(reply.web()).extracting(item -> item.url()).containsExactly(OfficialWebDestination.ACADEMIC_OFFICE.url());
        for (String question : List.of("清华大学缓考怎么申请？", "十二月补考在哪天考？", "下学期什么时候安排补考？",
                "我能带手机参加英语四级考试吗？", "旷课超过三分之一还有补考资格吗？")) {
            assertThat(CourseExamProcedure.match(question)).isEmpty();
        }
    }

    @Test
    void distinguishesGradePublicationFromReviewAndDoesNotInferTheVocationalDeadline() {
        var bachelor = source(UNDERGRAD, BACHELOR_URL, """
                任课教师在本课程结课考核后5个工作日内完成成绩录入和发布。
                成绩复核：成绩公布后10个工作日内提出申请。
                """);
        var vocational = source(VOCATIONAL, VOCATIONAL_URL, "成绩有疑问时及时向本学院教学办确认高职适用的复核期限和入口。");
        var review = answer("成绩公布后想复核怎么申请？", bachelor, vocational);
        assertThat(review.local()).containsExactly(bachelor);
        assertThat(review.result().content()).contains("10个工作日", "高职适用", "教学办").doesNotContain("5个工作日");
        assertThat(answer("本科期末成绩什么时候公布？", bachelor).result().content()).contains("5个工作日").doesNotContain("10个工作日");
    }

    private static CampusSourcesReply answer(String question, KnowledgeSearchResult... sources) {
        return CourseExamProcedure.match(question).orElseThrow().answer(List.of(sources));
    }

    private static KnowledgeSearchResult source(String title, String url, String content) {
        var result = new KnowledgeSearchResult();
        result.setChunkId(1L);
        result.setTitle(title);
        result.setSourceUrl(url);
        result.setContent(content.strip());
        result.setDocumentStatus("PUBLISHED");
        result.setReviewedAt(KnowledgeFreshness.now().minusHours(1));
        return result;
    }
}
