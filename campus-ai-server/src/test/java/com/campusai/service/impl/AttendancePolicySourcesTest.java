package com.campusai.service.impl;

import com.campusai.message.entity.AiMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AttendancePolicySourcesTest {
    @Test
    void keepsTheApplicableSchoolLevelAndLinksToTheExactClausesAcrossFollowUps() {
        var initial = turn("缺课超过三分之一是不是不能考试了？");
        var result = AttendancePolicySources.answer(initial.getContent(), List.of(), () -> true);
        assertThat(result.result().content()).contains("本科和高职", "超过", "及以上", "学校正式通知", "没有补考资格");
        assertThat(result.web()).extracting(source -> source.url().replaceAll("^.*#", ""))
                .containsExactly("page=77", "page=54");

        var followUp = AttendancePolicySources.answer("那高职呢？", List.of(initial), () -> true);
        assertThat(followUp.web()).singleElement().satisfies(source -> assertThat(source.url()).endsWith("#page=54"));
        var boundary = AttendancePolicySources.answer("那刚好三分之一呢？", List.of(initial, turn("那高职呢？")), () -> true);
        assertThat(boundary.result().content()).contains("刚好是三分之一", "学院教学办");
        assertThat(boundary.web()).singleElement().satisfies(source -> assertThat(source.url()).endsWith("#page=54"));
        assertThat(AttendancePolicySources.answer("那高职呢？", List.of(initial, turn("图书馆在哪？")), () -> true)).isNull();
        assertThat(AttendancePolicySources.answer("北京大学旷课三分之一还能考吗？", List.of(), () -> true)).isNull();
        assertThat(AttendancePolicySources.answer(initial.getContent(), List.of(), () -> false)).isNull();
    }

    @Test
    void givesThePublishedDisciplineBandAndDoesNotGuessTheConflictingFiftiethHour() {
        var question = turn("旷课二十课时会被处分吗？");
        var band = AttendancePolicySources.answer(question.getContent(), List.of(), () -> true);
        assertThat(band.result().content()).contains("20 学时", "**警告**", "学校正式决定").doesNotContain("严重警告");
        var fifty = AttendancePolicySources.answer("那恰好50学时呢？", List.of(question), () -> true);
        assertThat(fifty.result().content()).contains("41–50", "50 学时以上", "向学院核对");
        assertThat(fifty.web()).singleElement().satisfies(source -> assertThat(source.url()).endsWith("#page=178"));
        var year = AttendancePolicySources.answer("那一学年累计六十一学时呢？", List.of(question), () -> true);
        assertThat(year.result().content()).contains("61 学时", "60 学时以上", "达到原文所列学年门槛");
        assertThat(year.web()).singleElement().satisfies(source -> assertThat(source.url()).endsWith("#page=178"));
        var approximate = AttendancePolicySources.answer("旷课二十学时左右会被处分吗？", List.of(), () -> true);
        assertThat(approximate.result().content()).contains("11–20", "21–30", "41–50");
        assertThat(approximate.web()).extracting(source -> source.url().replaceAll("^.*#", ""))
                .containsExactly("page=177", "page=178");
    }

    @Test
    void usesTheOfficialClassroomRuleAndTheActualInAppApprovalAndReminderSettings() {
        var school = AttendancePolicySources.answer("学校规定上课请假要办什么手续？", List.of(), () -> true);
        assertThat(school.result().content()).contains("提前办理书面请假", "上课前把假条交给任课老师");
        assertThat(school.web()).singleElement().satisfies(source -> assertThat(source.url()).endsWith("#page=96"));
        var leaveTurn = turn("我请三天假找谁批？");
        var leave = AttendancePolicySources.answer(leaveTurn.getContent(), List.of(), () -> true);
        assertThat(leave.result().content()).contains("按天请 **3 天**由**辅导员**审批", "佐证材料", "申请进度");
        assertThat(leave.web()).isEmpty();
        var longer = AttendancePolicySources.answer("那四天呢？", List.of(leaveTurn), () -> true);
        assertThat(longer.result().content()).contains("按天请 **4 天**由**书记**审批", "尚未结束");
        assertThat(AttendancePolicySources.answer("那四天呢？", List.of(), () -> true)).isNull();
        var app = AttendancePolicySources.answer("在 Campthink 怎么申请病假？", List.of(), () -> true);
        assertThat(app.result().content()).contains("单节请假和 **3 天以内**", "超过 3 天由书记");
        var tooLong = AttendancePolicySources.answer("请三百六十七天假谁批？", List.of(), () -> true);
        assertThat(tooLong.result().content()).contains("一次最多 **366 天**");
        var warnings = AttendancePolicySources.answer("旷课提醒怎么算？", List.of(), () -> true);
        assertThat(warnings.result().content()).contains("10、20、30、40、50", "1/5、1/4、1/3", "严格超过");
        assertThat(warnings.web()).isEmpty();
        assertThat(AttendancePolicySources.answer("我请假批了吗？", List.of(), () -> true)).isNull();
        assertThat(AttendancePolicySources.answer("我的旷课提醒到哪一档了？", List.of(), () -> true)).isNull();
        assertThat(AttendancePolicySources.answer("我旷课还差多少课时才达到提醒？", List.of(), () -> true)).isNull();
        assertThat(AttendancePolicySources.answer("谁旷课超过三分之一会取消考试资格？", List.of(), () -> true)).isNull();
    }

    private static AiMessage turn(String text) {
        var message = new AiMessage();
        message.setRole("user");
        message.setContent(text);
        return message;
    }
}
