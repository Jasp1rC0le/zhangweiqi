package com.campusai.search;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PublicSourceExcerptTest {
    @Test
    void officialDeadlineRowsKeepTheirCompleteWordingWithoutLeakingATrailingLink() {
        String content = "（1）9月21日前：各学院指定课程负责人并填写信息表：https://school.example/form\n"
                + "（2）9月24日前：教务处向课程负责人推送资料。\n"
                + "申请时间：2026年9月3日—9月7日12:00";
        assertThat(PublicSourceExcerpt.passagesForOfficialReference("原文有哪些截止时间？", "", content))
                .containsExactly("（1）9月21日前：各学院指定课程负责人并填写信息表",
                        "（2）9月24日前：教务处向课程负责人推送资料。",
                        "申请时间：2026年9月3日—9月7日12:00");
    }

    private static final String TITLE = "图书馆学生能借几本书借多久怎样续借";
    private static final String STAFF = "在校教职工每人最多外借20册，借期180天。图书无人预约可续借一次，从原应还日延长90天。";
    private static final String STUDENT = "在校学生每人最多外借10册，借期30天。图书无人预约可续借一次，从原应还日延长15天。";
    private static final String FEES = "逾期按每日每册0.1元计费，50元封顶。原公告未说明封顶的范围。"
            + "欠费可到图书馆流通服务台咨询。公开资料无法核对个人续借结果。";
    private static final String RULES = "图书馆文献借阅规则。\n" + STAFF + "\n" + STUDENT + "\n" + FEES;

    @ParameterizedTest
    @ValueSource(strings = {"图书馆续借能延长多少天？", "图书馆老师和学生分别能借多久，有多少本？"})
    void keepsParallelNumericalRulesTogetherWhenTheQuestionHasMultipleScopes(String question) {
        assertThat(PublicSourceExcerpt.select(question, TITLE, RULES).orElseThrow().text())
                .isEqualTo(STAFF + "\n" + STUDENT);
    }

    @Test
    void explicitAudienceKeepsItsOwnRuleAndConditions() {
        assertThat(PublicSourceExcerpt.select("在校学生在图书馆能借多久和如何续借？", TITLE, RULES)
                .orElseThrow().text()).isEqualTo(STUDENT);
    }

    @Test
    void passingMentionsInDifferentSentencesDoNotResolveAnOnlinePath() {
        assertThat(PublicSourceExcerpt.select("图书馆在线续借的网址是什么？", TITLE, RULES)).isEmpty();
    }

    @Test
    void completeParagraphKeepsItsFeeQualification() {
        assertThat(PublicSourceExcerpt.select("图书馆逾期50元封顶是每册分别算吗？", TITLE, RULES)
                .orElseThrow().text()).isEqualTo(FEES);
    }

    @Test
    void uniqueTitlePhraseCanPointToASpecificStatement() {
        var body = "学生证损坏。补办学生证时，应出示本人的有效身份证件。";
        assertThat(PublicSourceExcerpt.select("怎么补办学生证？", "补办学生证", body).orElseThrow().text())
                .isEqualTo(body);
    }

    @Test
    void leavesEditorialInstructionsOutOfAnOtherwiseUsefulParagraph() {
        String notice = "重修申请交所在学院教学办，截止时间为第2周周五前。";
        String summary = notice + "该窗口已结束，不能答成今天还能申请。能否补办不由AI承诺批准。";
        assertThat(PublicSourceExcerpt.select("重修申请截止时间，交给谁？",
                "开学教学通知", summary).orElseThrow().text()).isEqualTo(notice);
    }

    @Test
    void dateQuestionKeepsTheDatedActionAndItsQualificationTogether() {
        String title = "天津中德2026年秋季实验室安全网课与准入考核，哪些年级要学";
        String overview = "实验室安全网课和准入考核由各学院组织。天津中德2026年9月16日教务处通知面向2023—2026级在校生。"
                + "学生先向本学院课程负责人或任课教师确认安全网课入口、学习任务、考核和准入要求。"
                + "具体考核截止日、合格分数、补考安排和个人通过情况要以学院实际安排为准，通知正文没有统一规定。";
        String dates = "9月21日前指定负责人并报课程资源，9月24日前由教务处向课程负责人推送资料。"
                + "这两个日期对应学院筹备环节，学生的完成日期看本学院通知。";
        assertThat(PublicSourceExcerpt.select("学校实验室安全网课通知里，9月24号是学生必须考完的截止吗？",
                title, overview + "\n" + dates).orElseThrow().text()).isEqualTo(dates);
    }

    @Test
    void dateQuestionWithAYearDoesNotPreferAnOlderNoticeForTheSameDay() {
        String older = "实验室安全网课考核于2025年9月24日结束，学生须按学院要求完成学习。";
        String current = "2026年9月24日，教务处向课程负责人推送资料。学生的完成日期看本学院通知。";
        assertThat(PublicSourceExcerpt.select("实验室安全网课通知里2026年9月24号是学生考核截止吗？",
                "历年实验室安全网课通知", older + "\n" + current).orElseThrow().text()).isEqualTo(current);
    }

    @Test
    void anExactDateInAReferencedNoticeNeedsNoExtraTopicWord() {
        String clause = "9月21日前指定负责人并报课程资源，9月24日前由教务处向课程负责人推送资料。"
                + "这两个日期对应学院筹备环节，学生的完成日期看本学院通知。";
        assertThat(PublicSourceExcerpt.selectFromReferencedSource("9月24日是给谁的？",
                "实验室安全教育通知", clause).orElseThrow().text()).isEqualTo(clause);
    }

    @Test
    void shortDateLookupKeepsTheOriginalDayHourAndStartOrDeadline() {
        String push = "9月24日前由教务处向课程负责人推送资料。学生的完成日期看本学院通知。";
        String printing = "完成口试报名的考生从2026-11-17 09:00起打印准考证。";
        assertThat(PublicSourceExcerpt.dateLookup("那9月24日是给谁的？",
                push).orElseThrow().text()).isEqualTo(push);
        assertThat(PublicSourceExcerpt.dateLookup("2026年11月17日这天要做什么？",
                printing).orElseThrow().text()).isEqualTo(printing);
        assertThat(PublicSourceExcerpt.dateLookup("2026-11-17是什么意思？",
                printing).orElseThrow().text()).isEqualTo(printing);
    }

    @ParameterizedTest
    @ValueSource(strings = {"那9月24日是不是我必须做完考核的最后一天？", "所以９月２４日是截止吗？",
            "那9月24号当天还能提交吗？", "刚才说的9月24日之前就要完成吗？"})
    void checkingABoundaryReturnsTheDatedActionWithItsOriginalQualifier(String question) {
        String original = "（2）9月24日前：教务处为课程负责人推送线上课程资源。";
        assertThat(PublicSourceExcerpt.dateLookup(question, original).orElseThrow().text()).isEqualTo(original);
    }

    @Test
    void timeEvidencePreservesOriginalStartRangeAndOfficeClose() {
        String oral = "完成口试报名并缴费的考生从11月17日9时起可打印口试准考证。";
        String application = "转专业申请时间：2026年9月3日—9月7日12:00";
        String exceptions = "特殊情况请于5月20日（周三）下午下班前与教务处沟通。";
        String dateOnly = "11月17日发布其他通知。";
        String content = String.join("\n", oral, application, exceptions, dateOnly);

        assertThat(PublicSourceExcerpt.timeEvidence("11月17日口试准考证什么时候能打？", null, content, true))
                .containsExactly(oral);
        assertThat(PublicSourceExcerpt.timeEvidence("转专业什么时候截止？", null, content, true))
                .containsExactly(application);
        assertThat(PublicSourceExcerpt.timeEvidence("5月20日最晚什么时候沟通？", null, content, true))
                .containsExactly(exceptions);
        assertThat(PublicSourceExcerpt.timeEvidence("转专业交在哪里？", null, content, true)).isEmpty();
    }

    @Test
    void directDateLookupLeavesAmbiguityAndCompoundQuestionsToTheAnswerFlow() {
        String one = "4月8日17:00前向学院反馈。";
        String another = "4月8日14:00开始专项培训。";
        assertThat(PublicSourceExcerpt.dateLookup("4月8日是干什么的？", one + "\n" + another)).isEmpty();
        assertThat(PublicSourceExcerpt.dateLookup("4月8日要做什么？", one + " " + another)).isEmpty();
        assertThat(PublicSourceExcerpt.dateLookup("4月8日要做什么，还需要交什么材料？", one)).isEmpty();
        assertThat(PublicSourceExcerpt.dateLookup("4月8日是截止日期吗？还有入口在哪里？", one)).isEmpty();
        assertThat(PublicSourceExcerpt.dateLookup("4月8日是开始还是4月9日才开始？", one)).isEmpty();
        assertThat(PublicSourceExcerpt.dateLookup("4月8日截止时间以及申请材料是什么？", one)).isEmpty();
        assertThat(PublicSourceExcerpt.dateLookup("2027年2月29日呢？", "2027年2月29日开放查询。")).isEmpty();
    }

    @Test
    void anAmbiguousDateOrDifferentYearInAReferencedNoticeIsLeftForTheReader() {
        String older = "2025年9月24日为游戏活动的截止日期。";
        String newer = "2026年9月24日前由教务处向课程负责人推送资料。";
        String archive = older + "\n" + newer;
        assertThat(PublicSourceExcerpt.selectFromReferencedSource("9月24日是给谁的？", "历年公告", archive)).isEmpty();
        assertThat(PublicSourceExcerpt.selectFromReferencedSource("2027年9月24日是给谁的？", "历年公告", archive)).isEmpty();
    }

    @Test
    void deadlineOverviewQuotesActualCutoffsAndCompleteApplicationWindows() {
        String preparation = "9月24日前由教务处向课程负责人推送资料。学生任务由所在学院安排。";
        String application = "重修申请截止时间为第2周周五前，向学院教学办提交。";
        String appliesTo = "2026转专业（历史窗口）";
        String transfer = "申请2026年9月3日至9月7日12:00，成绩单需在9月3日至7日打印。";
        String body = String.join("\n", "9月1日09:00起开放下载。", preparation, application, appliesTo, transfer,
                "9月24日前后公布审核进度。", preparation);

        assertThat(PublicSourceExcerpt.passagesForReference("分别说说原文有哪些截止时间？", "教学通知", body))
                .containsExactly(preparation, application, appliesTo + "\n" + transfer);
    }

    @Test
    void namedActivityDoesNotPickAnUnrelatedDeadlineFromThatDocument() {
        String body = "9月24日前由教务处向课程负责人推送资料。";

        assertThat(PublicSourceExcerpt.passagesForReference("助学贷款申请什么时候截止？", "实训安排", body))
                .isEmpty();
    }

    @Test
    void syncDurationOutranksAnAnswerAboutDownloadingTheSamePhoto() {
        String question = "我在学信网校对了毕业照，老师后台还没看到，通常隔多久能同步？";
        String download = "学信档案的「毕业证书图像校对」用于核对学历照片，页面不提供毕业照或学历照片原图的下载。";
        String sync = "毕业证书图像校对提交后，院校后台不会立即更新。"
                + "学信网帮助中心说明，校对信息一般在提交后24小时内反馈给就读院校学籍管理部门。";
        var downloadExcerpt = PublicSourceExcerpt.select(question,
                "学信网毕业照、学历照片原图可以下载吗，图像校对入口", download).orElseThrow();
        var syncExcerpt = PublicSourceExcerpt.select(question,
                "学信网毕业照图像校对后学校多久收到，老师还说没有同步", sync).orElseThrow();
        assertThat(syncExcerpt.text()).isEqualTo(sync);
        assertThat(syncExcerpt.relevance()).isGreaterThan(downloadExcerpt.relevance());
    }
}
