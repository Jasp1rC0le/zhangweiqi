package com.campusai.search;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class CetAdmissionNoticeTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);
    private static final String ORIGINAL_TITLE = "2026年下半年全国大学英语四、六级口试考生须知";
    private static final String URL = "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET-SET.pdf?v=262.2";
    private static final String PRINT = "准考证从11月17日9:00起在报名网站下载打印。";
    private static final String ADMISSION = "口试当天带准考证和与准考证信息一致的身份证件，按准考证要求的时间到场。";

    @Test
    void suppliesBothPrintingTimeAndWhatToBring() {
        var notice = CetAdmissionNotice.forQuestion("大学英语四级口试什么时候打印，进考场要拿什么？", TODAY).orElseThrow();
        assertThat(notice.matchesNotice(ORIGINAL_TITLE)).isTrue();
        assertThat(notice.excerpt(PRINT + "\n" + ADMISSION)).get().extracting(PublicSourceExcerpt::text)
                .isEqualTo(PRINT + "\n" + ADMISSION);
        assertThat(notice.excerpt(PRINT)).isEmpty();
    }

    @Test
    void verifiesThePeriodBeforeUsingTheOriginalAndKeepsClausesAcrossPdfLineBreaks() {
        var article = CetAdmissionNotice.parseFirstPages("""
                2026 年下半年全国大学英语四、六级考试口语考试
                （CET-SET）考 生 须 知
                报名相关事项
                ⚫ 报名成功的考生可于 11月 17日 9时起下载和打印准考证。
                考试当日
                ⚫ 考生须按准考证上规定时间到达考场，入场时必须携带准考证和与准考证上一致的身份证件；禁止
                将手机带入考场。

                ⚫ 考生未在规定时间内入场，按弃考处理。
                """).orElseThrow();
        var notice = CetAdmissionNotice.forQuestion("这次四六级口试迟到还能进考场吗，手机能带吗？", TODAY).orElseThrow();

        assertThat(notice.matchesNotice(article.title())).isTrue();
        assertThat(notice.matchesNotice(article.title().replace("下半年", "上半年"))).isFalse();
        assertThat(notice.excerpt(article.text())).get().extracting(PublicSourceExcerpt::text)
                .isEqualTo("考生须按准考证上规定时间到达考场，入场时必须携带准考证和与准考证上一致的身份证件；禁止将手机带入考场。"
                        + "\n考生未在规定时间内入场，按弃考处理。");
    }

    @Test
    void usesOnlyTheExactOfficialPdfPathAndVersionParameter() {
        assertThat(CetAdmissionNotice.acceptsUrl(URL)).isTrue();
        assertThat(CetAdmissionNotice.acceptsUrl(URL.replace("resource.neea.edu.cn", "resource.neea.edu.cn.example.com"))).isFalse();
        assertThat(CetAdmissionNotice.acceptsUrl(URL + "&next=https://example.com")).isFalse();
        assertThat(CetAdmissionNotice.acceptsUrl(URL.replace("https:", "http:"))).isFalse();
        assertThat(CetAdmissionNotice.parseFirstPages("2026 年下半年考试通知")).isEmpty();
    }

    @Test
    void keepsWrittenExamPersonalVenueAndAnotherCycleOutOfTheAdmissionPassage() {
        assertThat(CetAdmissionNotice.forQuestion("这次四级笔试准考证什么时候打印？", TODAY)).isEmpty();
        assertThat(CetAdmissionNotice.forQuestion("我这次六级口试在哪个考点，具体几点入场？", TODAY)).isEmpty();
        assertThat(CetAdmissionNotice.forQuestion("CET-SET4入场要带啥？", TODAY)).isPresent();
        var past = CetAdmissionNotice.forQuestion("2025年下半年英语四级口试要带什么？", TODAY).orElseThrow();
        assertThat(past.matchesNotice(ORIGINAL_TITLE)).isFalse();
    }

    @Test
    void matchesOnlyASeparateWrittenNoticeWhenTheQuestionChangesExamMode() {
        String written = URL.replace("CandidateNotice-CET-SET", "CandidateNotice-CET");
        assertThat(CetAdmissionNotice.asksWrittenContinuation("那笔试能带手机吗？")).isTrue();
        assertThat(CetAdmissionNotice.asksWrittenContinuation("那考研笔试能带手机吗？")).isFalse();
        assertThat(CetAdmissionNotice.matchesWrittenNotice("2026下半年英语四六级笔试考生须知", written, "2026年下半年")).isTrue();
        assertThat(CetAdmissionNotice.matchesWrittenNotice(ORIGINAL_TITLE, URL, "2026年下半年")).isFalse();
        assertThat(CetAdmissionNotice.writtenExcerpt("那笔试准考证什么时候打印？", PRINT)).isPresent();
        assertThat(CetAdmissionNotice.writtenExcerpt("那笔试能带手机吗？", PRINT)).isEmpty();
    }

    @Test
    void onlyTreatsTheIdentityDocumentAsPublicWhenAskedAboutAnExamRequirement() {
        assertThat(CetAdmissionNotice.withoutPublicIdRequirement("四级口试需要带本人身份证吗？")).doesNotContain("身份证");
        assertThat(CetAdmissionNotice.withoutPublicIdRequirement("四级口试需要带身份证号码吗？")).contains("身份证");
        assertThat(CetAdmissionNotice.withoutPublicIdRequirement("四级口试前要带身份证吗？我的身份证号是多少？"))
                .contains("我的身份证号");
    }

    @Test
    void writtenRequirementsCheckTheBodyEditionEvenWithTheSameOfficialLink() {
        String writtenUrl = URL.replace("CandidateNotice-CET-SET", "CandidateNotice-CET");
        String title = "2026年下半年四六级笔试考生须知";
        var request = CetAdmissionNotice.forWrittenQuestion("2026年下半年四级笔试要带身份证原件吗？", TODAY).orElseThrow();
        String body = "适用2026年下半年大学英语四、六级笔试。\n"
                + "现场证件：到准考证指定考场时携带相应准考证和报名使用的身份证件。";
        assertThat(request.matchesWrittenDocument(title, writtenUrl, body)).isTrue();
        assertThat(request.matchesWrittenDocument(title, writtenUrl, body.replace("下半年", "上半年"))).isFalse();
        assertThat(request.matchesWrittenDocument(title, writtenUrl + "&x=1", body)).isFalse();
        assertThat(request.excerpt(body)).isPresent();
        assertThat(CetAdmissionNotice.withoutPublicIdRequirement("四级笔试要带本人身份证原件吗"))
                .doesNotContain("身份证");
        assertThat(CetAdmissionNotice.forWrittenQuestion("四级笔试带证件时要填我的身份证号码吗", TODAY)).isEmpty();
        assertThat(CetAdmissionNotice.forWrittenQuestion("四级笔试我在哪个考场入场", TODAY)).isEmpty();
    }

    @Test
    void writtenListeningAdviceDoesNotReuseTheSmartWearableBan() {
        String text = "智能手表、智能耳机等智能穿戴设备禁止带入考场。\n"
                + "作答准备：黑色签字笔、HB-2B铅笔和橡皮。";
        assertThat(CetAdmissionNotice.forWrittenQuestion("本次四级笔试听力用什么耳机？", TODAY)
                .orElseThrow().excerpt(text)).isEmpty();
        assertThat(CetAdmissionNotice.forWrittenQuestion("本次四级笔试能戴智能手表吗？", TODAY)
                .orElseThrow().excerpt(text)).isPresent();
        assertThat(CetAdmissionNotice.forWrittenQuestion("本次四级笔试用哪些文具？", TODAY)
                .orElseThrow().excerpt(text)).isPresent();
        assertThat(CetAdmissionNotice.forWrittenQuestion("2026年下半年四级笔试准考证何时打印？", TODAY)).isEmpty();
    }

    @Test
    void writtenCoverageKeepsPrintingAndDocumentsWhenTheEntryTimeNeedsTheCenterNotice() {
        var request = CetAdmissionNotice.forWrittenQuestion(
                "2026年下半年四级笔试准考证什么时候打印、要带哪些证件，最晚几点进考场？", TODAY).orElseThrow();
        var result = request.writtenCoverage("""
                适用2026年下半年全国大学英语四、六级笔试。
                准考证于12月1日9:00起登录报名网 https://cet-bm.neea.edu.cn/ 下载打印。
                到准考证指定考场时携带准考证和报名时使用的身份证件。
                四级9:00开考，入场截止时间以本次考点通知为准。
                """);
        assertThat(result.passages()).hasSize(2).anyMatch(line -> line.contains("报名时使用的身份证件"));
        assertThat(result.passages()).anyMatch(line -> line.contains("[四六级报名网站](https://cet-bm.neea.edu.cn/)"));
        assertThat(result.needsCenterNotice()).containsExactly("入场时刻");
        assertThat(result.passages()).noneMatch(line -> line.contains("9:00开考"));
        assertThat(request.writtenCoverage("请于8:45停止入场。").passages())
                .hasSize(1).anyMatch(line -> line.contains("8:45停止入场"));
    }

    @Test
    void printedTicketQuestionFindsThePrintInstructionWithoutInferringPhonePermission() {
        String question = "这次四级笔试准考证可以用手机上的电子版吗？";
        var notice = CetAdmissionNotice.forWrittenQuestion(question, TODAY).orElseThrow();
        var result = notice.writtenCoverage("报名成功的考生可在12月1日9:00后下载并打印准考证。");
        assertThat(result.passages()).hasSize(1).anyMatch(line -> line.contains("打印准考证"));
        assertThat(result.needsCenterNotice()).containsExactly("手机使用要求");
        assertThat(CetPublicSchedule.isExplicitRequest(question)).isFalse();
        assertThat(CetAdmissionNotice.forWrittenQuestion("四级笔试准考证号和我的身份证号码是多少？", TODAY)).isEmpty();
        assertThat(CetAdmissionNotice.forWrittenQuestion("四级口试准考证能用截图吗？", TODAY)).isEmpty();
    }
}
