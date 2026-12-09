package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.model.WebSearchResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CourseApplicationSourcesTest {
    private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 16);
    private static final String GUIDE = "https://jwc.tsguas.edu.cn/info/1887/5349.htm";
    private static final String FALL = """
            2026—2027学年第一学期安排
            2026-09-07至2027-01-24。

            选课与教学申请
            免修、重修（重考）、补修及体育课免高强度运动申请向所在学院教学办提交，截止为第2周周五前。
            """;

    @ParameterizedTest
    @ValueSource(strings = {"这学期重修什么时候截止，去哪办？", "现在体育课免高强度还能交吗？"})
    void exactNoticeAnswersBeforeTheModelNeedsQuota(String question) {
        var request = CourseApplicationSources.match(question, List.of(), NOVEMBER).orElseThrow();
        var source = local(FALL);
        var reply = request.reviewed(List.of(source), NOVEMBER).orElseThrow();

        assertThat(reply.result().content()).contains("集中申请已截止", "第2周周五（9月18日）前",
                "所在学院教学办", "[资料1]");
        assertThat(reply.local()).containsExactly(source);
        assertThat(reply.web()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"想申请体育课上低强度一点，该去找谁？", "2026年秋季重考申请当时交到哪儿？"})
    void officeQuestionShowsTheOfficeFirst(String question) {
        var request = CourseApplicationSources.match(question, List.of(), NOVEMBER).orElseThrow();
        var reply = request.reviewed(List.of(local(FALL)), NOVEMBER).orElseThrow();
        assertThat(reply.result().content()).startsWith("这轮申请交所在学院教学办。")
                .contains("集中申请已截止", "[资料1]").doesNotContain("9月18日");
    }

    @Test
    void doesNotBorrowLastSemestersDeadlineForAnUpcomingApplication() {
        var request = CourseApplicationSources.match("下学期补修什么时候申请？", List.of(), NOVEMBER).orElseThrow();
        assertThat(request.reviewed(List.of(local(FALL)), NOVEMBER)).isEmpty();
        var reply = request.unavailable(false);
        assertThat(reply.result().content()).contains("2027年春季学期", "还没查到")
                .doesNotContain("9月18日", "第2周", "还没发布");
        assertThat(reply.web()).extracting(WebSearchResult::url)
                .containsExactly("https://jwc.tsguas.edu.cn/index/tzgg.htm");
        assertThat(request.unavailable(true).web()).isEmpty();
    }

    @Test
    void acceptsAnOfficialOriginalWithTheRequestedTermAndNeverAProviderSummary() {
        var request = CourseApplicationSources.match("下学期补修什么时候申请？", List.of(), NOVEMBER).orElseThrow();
        String spring = """
                一、教学安排
                2027年3月1日至2027年7月11日。
                五、课程补修申请办理
                截止为第 2 周周五前。
                向所在学院教学办提交申请。
                六、本科其他安排
                """;
        assertThat(request.live(List.of(new WebSearchResult("合成春季通知", GUIDE, spring, "")), NOVEMBER)).isEmpty();
        var original = new WebSearchResult("合成春季通知", GUIDE, spring, "", WebSearchResult.Evidence.OFFICIAL_ARTICLE);
        var reply = request.live(List.of(original), NOVEMBER).orElseThrow();
        assertThat(reply.result().content()).contains("2027年春季学期", "第2周周五（3月12日）前", "[网络1]");
        assertThat(reply.web()).containsExactly(original);
    }

    @Test
    void briefFollowUpKeepsSpringAndDoesNotSkipAChangedSubject() {
        var previous = user("下学期补修什么时候申请？");
        var followUp = CourseApplicationSources.match("那我去哪交？", List.of(previous), NOVEMBER).orElseThrow();
        assertThat(followUp.focus()).contains("2027年春季学期", "补修");
        assertThat(followUp.unavailable(false).result().content()).contains("交件地点");
        assertThat(CourseApplicationSources.match("那我去哪交？",
                List.of(previous, user("今天食堂有什么？")), NOVEMBER)).isEmpty();
    }

    @Test
    void privateDecisionUsesTheOfficeAndDoesNotPretendToVerifyApproval() {
        var request = CourseApplicationSources.match("我交的免修审批通过了吗？", List.of(), NOVEMBER).orElseThrow();
        assertThat(request.personalResult()).isTrue();
        assertThat(request.status().result().content()).contains("查不到个人审批结果", "教学办");
        assertThat(request.status().web()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"北京大学下学期什么时候申请重修？", "北京大学体育课免高强度去哪里办？", "高职期末没去还能补考吗？",
            "转专业后补修什么时候申请？", "体育课免修需要什么材料？", "下学期补修和上学期重修分别哪天截止？"})
    void complexPolicyAndOtherSchoolsUseTheirExistingFlow(String question) {
        assertThat(CourseApplicationSources.match(question, List.of(), NOVEMBER)).isEmpty();
    }

    @Test
    void unpublishedOrOverdueReviewCannotSupportAGuideAnswer() {
        var request = CourseApplicationSources.match("本学期重修在哪办理？", List.of(), NOVEMBER).orElseThrow();
        var archived = local(FALL);
        archived.setDocumentStatus("ARCHIVED");
        var stale = local(FALL);
        stale.setReviewedAt(KnowledgeFreshness.now().minusDays(8));
        stale.setReviewAfter(KnowledgeFreshness.now().minusDays(1));
        assertThat(request.reviewed(List.of(archived, stale), NOVEMBER)).isEmpty();
    }

    private static KnowledgeSearchResult local(String body) {
        var source = new KnowledgeSearchResult();
        source.setChunkId(25L);
        source.setDocumentStatus("PUBLISHED");
        source.setTitle("2026秋季开学指南");
        source.setSourceUrl(GUIDE);
        source.setContent(body);
        source.setReviewedAt(KnowledgeFreshness.now().minusDays(1));
        source.setReviewAfter(KnowledgeFreshness.now().plusDays(1));
        return source;
    }

    private static AiMessage user(String content) {
        var message = new AiMessage();
        message.setRole("user");
        message.setContent(content);
        return message;
    }
}
