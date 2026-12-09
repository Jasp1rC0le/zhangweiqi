package com.campusai.search;

import com.campusai.search.model.WebSearchResult;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** School-specific registration answers drawn from the reviewed summary for one exam sitting. */
public final class CetRegistrationRules {
    public static final String SCHOOL_NOTICE = "https://jwc.tsguas.edu.cn/info/1887/5350.htm";
    private static final PublicWebQueryPlanner.CetPeriod SITTING = new PublicWebQueryPlanner.CetPeriod("2026", "下半年");
    private static final LocalDateTime PUBLISHED = LocalDateTime.of(2026, 9, 9, 16, 28);
    private static final LocalDateTime CLOSED = LocalDateTime.of(2026, 9, 28, 17, 0);
    private static final Pattern GRADE = Pattern.compile("(?<!\\d)(20\\d{2})级");
    private static final Pattern GRADES_IN_NOTICE = Pattern.compile("((?:20\\d{2}[、,]){1,6}20\\d{2})级全日制本科、专科在校生");
    private static final Pattern ABSENCE = Pattern.compile("缺考|弃考|没去考|违纪");
    private static final Pattern QUALIFICATION = Pattern.compile("报名资格|报考资格|报名条件|报考条件|有资格|能否报|能报|可以报"
            + "|可不可以报|报得了|报不了|能参加|报名要求|报考要求|多少分.{0,8}报|分够不够|够分|需.{0,5}425");
    private static final Pattern LATE = Pattern.compile("补报名|补报|报名.{0,6}错过|错过.{0,6}报名");
    private static final Pattern OTHER = Pattern.compile("高考|考研|中考|教资|教师资格|雅思|托福|计算机|专升本|日语|德语|俄语|法语|"
            + "退费|考试作弊技巧|外校|其他学校|别的学校|全国统一|全国都|全国的|https?://|代考");
    private static final Pattern CONTINUATION = Pattern.compile("^(?:那|那么)?(?:我是?|本次|这次)?(?:20\\d{2}级(?:本专科生|新生)?)?"
            + "(?:缺考|上次缺考|能报|可以报|报考资格|报名资格|口试资格|口语资格|补报|有资格|六级要多少分|425)"
            + ".{0,22}$");
    private static final Pattern TARGET_SIX = Pattern.compile("(?:报(?:考|名)?|参加)(?:英语)?(?:六级|CET6)");
    private static final Pattern FOUR_SCORE = Pattern.compile("(?:四级|CET4)(?:考试)?(?:成绩|考了|只考了|有|是)?(\\d{2,3})分(?!\\d)");
    private static final Pattern SHORT_LEVEL = Pattern.compile("^(?:那)?(?:四级|六级|CET4|CET6)(?:呢|吗)?[？?。]?$");

    public enum Topic { WRITTEN, ORAL, ABSENCE, LATE }

    public record Request(Topic topic, Integer grade, boolean graduate, String level, Integer fourScore) {
        public String search() {
            String subject = switch (topic) {
                case ABSENCE -> "缺考 违纪 下次报名资格";
                case ORAL -> "口试 报考资格 相应级别笔试";
                case LATE -> "报名截止 补报名";
                case WRITTEN -> "资格 年级 2023级 2026级 425分";
            };
            return "天津中德 2026下半年 四六级 " + subject;
        }

        public Optional<String> fromReviewedSummary(String evidence, LocalDateTime now) {
            String body = compact(evidence);
            return switch (topic) {
                case ABSENCE -> body.contains("上次考试不得有缺考、违纪记录")
                        && body.contains("本次缺考或违纪将取消下次考试报名资格")
                        ? Optional.of("按天津中德考点 2026 年下半年通知，上一次四六级缺考或违纪，会影响这一次的报名资格。"
                                + "已报名本次考试又缺考或违纪，会被取消下一次考试报名资格。") : Optional.empty();
                case LATE -> !now.isBefore(CLOSED) && body.contains("截止后不接受任何理由的补报名")
                        ? Optional.of("天津中德考点 2026 年下半年四六级已于 9 月 28 日 17:00 截止。学校通知明确规定，截止后不接受补报名。")
                        : Optional.empty();
                case ORAL -> body.contains("对应口试仅接受完成当次相应级别笔试报考")
                        ? Optional.of("天津中德考点 2026 年下半年口试报名，需要先完成同一考次、同一级别的笔试报考。"
                                + "例如，报英语六级口试要先完成本次英语六级笔试报名。" + closedNote(now)) : Optional.empty();
                case WRITTEN -> written(body, now);
            };
        }

        private Optional<String> written(String body, LocalDateTime now) {
            var grades = GRADES_IN_NOTICE.matcher(body);
            if (!grades.find() || !body.contains("在籍研究生") || !body.contains("CET4须修完大学英语四级课程")
                    || !body.contains("CET6须修完大学英语六级课程且CET4达到425分(含425)")
                    || !body.contains("上次考试不得有缺考、违纪记录")) return Optional.empty();
            var eligible = List.of(grades.group(1).split("[、,]"));
            String audience = "天津中德考点 2026 年下半年通知";
            String lead;
            if (graduate) lead = audience + "列明在籍研究生可以报考，仍需同时满足对应级别的条件。";
            else if (grade != null && !eligible.contains(Integer.toString(grade))) {
                lead = audience + "未将 " + grade + " 级本专科生列入本期报考范围。";
            } else lead = audience + "面向 " + String.join("、", eligible)
                    + " 级全日制在校本专科生（含高职扩招学生）和在籍研究生。";
            String exams = switch (level) {
                case "六级" -> "报六级须修完大学英语六级课程，且四级成绩达到 425 分（含 425 分）。";
                case "四级" -> "报四级须修完大学英语四级课程。";
                default -> "报四级须修完四级课程。报六级须修完六级课程，且四级达到 425 分（含 425 分）。";
            };
            String score = (fourScore == null || !"六级".equals(level)) ? ""
                    : fourScore < 425 ? fourScore + " 分低于六级报名要求的四级分数门槛。"
                    : fourScore + " 分达到六级报名要求的四级分数门槛。";
            return Optional.of((score.isEmpty() ? lead : score + lead) + exams + "上一考次须无缺考或违纪记录。" + closedNote(now));
        }
    }

    private CetRegistrationRules() {}

    public static boolean isExplicitSchoolRuleQuestion(String question) {
        String text = compact(question);
        return supported(text) && CetPublicSchedule.cetMention(GRADE.matcher(text).replaceAll("")) && topic(text) != null;
    }

    public static Optional<Request> parse(String question, List<CetPublicSchedule.Asked> history, LocalDateTime now,
                                          BooleanSupplier schoolAccount) {
        String text = compact(question);
        if (!supported(text) || now.isBefore(PUBLISHED)) return Optional.empty();
        Topic topic = topic(text);
        boolean oral = text.contains("口试") || text.contains("口语") || PublicWebQueryPlanner.isCetOralTopic(text);
        boolean levelOnly = SHORT_LEVEL.matcher(text).matches();
        if (topic == null && !oral && !levelOnly) return Optional.empty();
        String examText = GRADE.matcher(text).replaceAll("");
        boolean direct = CetPublicSchedule.cetMention(examText);
        int last = history.size() - 1;
        if (last >= 0 && compact(history.get(last).text()).equals(text)) last--;
        var previous = last < 0 ? null : history.get(last);
        String prior = previous == null ? "" : compact(previous.text());
        boolean shortQuestion = CONTINUATION.matcher(text).matches() || levelOnly
                || text.matches("^(?:那)?(?:口试|口语)(?:报考|报名)?(?:呢|吗)?[？?。]?$");
        boolean back = (!direct || text.startsWith("那") || levelOnly) && shortQuestion
                && supported(prior) && CetPublicSchedule.cetMention(GRADE.matcher(prior).replaceAll(""));
        if (!direct && !back) return Optional.empty();
        String scope = back ? prior : text;
        if (!scope.contains("中德") && !text.contains("中德") && !schoolAccount.getAsBoolean()) return Optional.empty();
        if (back && !scope.contains("中德") && (scope.contains("全国") || !CetPublicSchedule.namedRegion(scope).isEmpty())) return Optional.empty();
        LocalDate date = back && previous.date() != null ? previous.date() : now.toLocalDate();
        String cycle = scope;
        if (back && CetAdmissionNotice.changesCycle(text) && !ABSENCE.matcher(text).find()) cycle = text;
        if (ABSENCE.matcher(text).find()) cycle = cycle.replaceAll("(?:上|下)(?:一)?次", "");
        cycle = GRADE.matcher(cycle).replaceAll("");
        if (!SITTING.equals(PublicWebQueryPlanner.cetCycle(cycle.replaceFirst("^那(?:么)?", ""), date))) return Optional.empty();
        if (topic == null) {
            if (!back || topic(prior) != Topic.WRITTEN && topic(prior) != Topic.ORAL) return Optional.empty();
            topic = oral ? Topic.ORAL : Topic.WRITTEN;
        }
        String audience = back && levelOnly ? prior : text;
        var grade = GRADE.matcher(audience);
        Integer year = grade.find() ? Integer.valueOf(grade.group(1)) : null;
        String levelText = direct ? examText : GRADE.matcher(scope).replaceAll("");
        String level = TARGET_SIX.matcher(text).find() ? "六级" : PublicWebQueryPlanner.cetLevel(levelText);
        boolean graduate = audience.contains("研究生") || audience.contains("硕士") || audience.contains("博士");
        var reported = FOUR_SCORE.matcher(text);
        Integer score = reported.find() ? Integer.valueOf(reported.group(1)) : null;
        return Optional.of(new Request(topic, year, graduate, level, score));
    }

    public static List<WebSearchResult> officialLinks() {
        return List.of(CetPublicSchedule.schoolNotice(), CetPublicSchedule.registrationPortal());
    }

    private static Topic topic(String text) {
        if (ABSENCE.matcher(text).find()) return Topic.ABSENCE;
        if (LATE.matcher(text).find()) return Topic.LATE;
        if (QUALIFICATION.matcher(text).find()) {
            return text.contains("口试") || text.contains("口语") || text.contains("CET-SET") ? Topic.ORAL : Topic.WRITTEN;
        }
        return null;
    }

    private static boolean supported(String text) {
        return !text.isEmpty() && text.length() <= 160 && !OTHER.matcher(text).find()
                && (text.contains("中德") || CetPublicSchedule.namedRegion(text).isEmpty())
                && !PublicWebQueryPlanner.namesAnotherSchool(text)
                && !text.matches("^(?:请|帮我)?(?:写|翻译|模拟|创作).*");
    }

    private static String closedNote(LocalDateTime now) {
        return now.isBefore(CLOSED) ? "" : "本期报名已于 9 月 28 日 17:00 截止。";
    }

    private static String compact(String text) {
        return Normalizer.normalize(Objects.toString(text, ""), Normalizer.Form.NFKC).replaceAll("\\s+", "");
    }
}
