package com.campusai.service.impl;

import com.campusai.message.entity.AiMessage;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.OfficialWebDestination;

import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Public school test sessions, with the test year and graduating cohort kept separate. */
final class FitnessNoticeSources {
    private static final Pattern TOPIC = Pattern.compile("体测|体质健康测试");
    private static final Pattern TASK = Pattern.compile("什么时候|啥时候|哪天|几号|几点|时间|安排|日期|哪里|去哪|在哪|哪儿|地点|场地"
            + "|报名|对象|参加|测试项目|测什么|带什么|身份证|免测|缓测|补测|没测|缺测|个人成绩|我.{0,10}成绩"
            + "|审核结果|审批结果|名单|下一(次|批|轮)|还有吗|有吗");
    private static final Pattern FOLLOW_UP = Pattern.compile("(?:那|那么|然后|所以)?(?:补测|免测|缓测|带什么|在哪里|在哪|什么时候|几号|下半年|秋季)"
            + "(?:.{0,12})");
    private static final Pattern OUTSIDE = Pattern.compile("外校|其他学校|别的学校|全国(?:大学生|高校学生|学生)?(?:体测|体质健康测试)"
            + "|(?:大学|学院|高校|职院)\\s*(?:的|今年|明年|20\\d{2}年)?\\s*(?:体测|体质健康测试)");
    private static final Pattern THIS_SCHOOL = Pattern.compile("(?:天津)?中德(?:应用技术大学|应大)?|我们大学|我们学院|所在学院");
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(20\\d{2})(?:年(?!级)|(?=体测|体质健康测试))");
    private static final Pattern COHORT = Pattern.compile("(?<!\\d)(20\\d{2})届");
    private static final Pattern GRADE = Pattern.compile("(?<!\\d)(20\\d{2})级");
    private static final Pattern MONTH = Pattern.compile("(?<!\\d)(1[0-2]|[1-9])月");
    private static final Pattern MAKEUP = Pattern.compile("补测|没测|缺测|缓测");
    private static final Pattern FUTURE = Pattern.compile("还有|最近|这次|下次|下一(?:次|批|轮)|本周|下周|这个月|下个月|最新");
    private static final Pattern PERSONAL = Pattern.compile("名单|成绩(是|多少|查|怎么查|公布|有吗)|多少分|得了几分|个人成绩"
            + "|(?:免测|缓测|申请).{0,8}(?:审核结果|审批结果|通过了|批了吗)");
    private static final Pattern ARTICLE = Pattern.compile("https://tyjxb\\.tsguas\\.edu\\.cn/info/\\d+/\\d+\\.htm");
    private static final String INDEX = "体育教学部体质测试栏目";

    private enum Kind {
        REGULAR("集中体测"), MAKEUP("普通补测"), GRADUATE("毕业生补测");
        final String label;
        Kind(String label) { this.label = label; }
    }

    private record Notice(KnowledgeSearchResult source, Kind kind, Integer cohort, LocalDate from, LocalDate to,
                          String audience, String location, String details, String exemption) {}

    private record Window(LocalDate from, LocalDate to) {
        boolean overlaps(Notice notice) {
            return !notice.to().isBefore(from) && !notice.from().isAfter(to);
        }
    }

    private FitnessNoticeSources() {}

    static CampusSourcesReply answer(String input, List<AiMessage> history, LocalDate today, boolean privateInput,
                                     BooleanSupplier school, Function<String,List<KnowledgeSearchResult>> search) {
        String question = normalize(input);
        if (question.length() > 250 || !TASK.matcher(question).find() && !FOLLOW_UP.matcher(question).matches()) return null;
        String previous = history.stream().filter(message -> "user".equals(message.getRole()))
                .reduce((first, last) -> last).map(message -> normalize(message.getContent())).orElse("");
        boolean direct = TOPIC.matcher(question).find();
        if (!direct && (!FOLLOW_UP.matcher(question).matches() || !TOPIC.matcher(previous).find())) return null;
        String focus = direct ? question : question + " " + previous;
        if (OUTSIDE.matcher(THIS_SCHOOL.matcher(focus).replaceAll("")).find() || !school.getAsBoolean()) return null;
        if (privateInput || PERSONAL.matcher(question).find() || question.matches(".*(?:我的|本人).*(?:体测|体质健康测试).*(?:成绩|结果|分数).*")) {
            return index("个人体测成绩、入选补测名单和免测审批结果，请向学院或体育教学部核对。");
        }

        Integer cohort = first(COHORT, focus);
        boolean makeup = MAKEUP.matcher(focus).find() || cohort != null;
        boolean graduates = cohort != null || focus.contains("毕业生") || focus.contains("毕业年级");
        if (makeup && graduates && cohort == null) return index("请告诉我是哪一届毕业生，学校会按届另发补测通知。");
        Kind kind = makeup ? (graduates ? Kind.GRADUATE : Kind.MAKEUP) : Kind.REGULAR;
        Integer explicitYear = first(YEAR, question);
        if (explicitYear == null && !direct) explicitYear = first(YEAR, previous);
        Window window = requestedWindow(question, today);
        Integer year = explicitYear;
        if (year == null) {
            if (question.contains("明年")) year = today.getYear() + 1;
            else if (question.contains("去年")) year = today.getYear() - 1;
            else if (question.contains("今年")) year = today.getYear();
            else if (cohort == null) year = window == null ? today.getYear() : window.from().getYear();
        }
        Integer grade = first(GRADE, focus), month = first(MONTH, question);
        boolean lowerHalf = question.contains("下半年") || question.contains("秋季");
        boolean future = FUTURE.matcher(question).find();
        boolean exemption = question.contains("免测") || question.contains("缓测");
        Integer targetYear = year;
        String scope = cohort == null ? year + "年" : cohort + "届";
        var matches = search.apply("天津中德 体育教学部 " + scope + " " + kind.label + " 体质健康测试")
                .stream().map(FitnessNoticeSources::read).flatMap(Optional::stream)
                .filter(notice -> notice.kind() == kind && (targetYear == null || notice.from().getYear() == targetYear)
                        && Objects.equals(notice.cohort(), cohort)
                        && (grade == null || notice.audience().contains(grade + "级"))
                        && (month == null || notice.from().getMonthValue() <= month && notice.to().getMonthValue() >= month)
                        && (!lowerHalf || notice.from().getMonthValue() >= 7)
                        && (window == null || window.overlaps(notice))
                        && (!future || !notice.to().isBefore(today))).toList();
        if (matches.isEmpty()) {
            String subject = scope + (lowerHalf ? "下半年" : "") + kind.label;
            return index("暂未核实到适用于你所问范围的" + subject + (exemption ? "免测办理通知" : "具体安排") + "。");
        }
        if (matches.stream().map(notice -> notice.source().getSourceUrl()).distinct().count() > 1)
            return index("这一年有多份符合范围的通知。可以补充月份，或在体育教学部栏目核对具体批次。");
        var notice = matches.get(0);
        String heading = scope + kind.label;
        boolean past = notice.to().isBefore(today);
        var reply = new StringBuilder(heading + "安排在" + format(notice.from()));
        if (!notice.from().equals(notice.to())) reply.append("至").append(format(notice.to()));
        reply.append(past ? "，这批已结束。 [资料1]" : "。 [资料1]");
        if (exemption) {
            if (!notice.exemption().isBlank()) reply.append("\n\n").append(notice.exemption());
            else reply.append("\n\n本批公开通知暂未核实到免测材料或受理时间。");
        } else {
            reply.append("\n\n- 参加范围 ").append(notice.audience()).append("\n- 地点 ").append(notice.location());
            if (!notice.details().isBlank()) reply.append("\n\n").append(notice.details());
        }
        if (past) reply.append("\n\n后续补测或免测受理时间请核对").append(INDEX).append("。 [网络1]");
        return CampusSourcesReply.sourcesOnlyReply(reply.toString(), List.of(notice.source()),
                past ? List.of(OfficialWebDestination.FITNESS_NOTICES.link()) : List.of());
    }

    private static Optional<Notice> read(KnowledgeSearchResult source) {
        if (!CampusSourcesReply.canCite(source) || !CampusSourcesReply.isCurrentlyReviewed(source)
                || !CampusSourcesReply.hasPublishedBody(source) || !"体育教学部".equals(source.getSourceDepartment())
                || !ARTICLE.matcher(source.getSourceUrl()).matches() || source.getTitle() == null
                || !TOPIC.matcher(source.getTitle()).find()) return Optional.empty();
        var fields = new HashMap<String, String>();
        for (String line : source.getContent().lines().toList()) {
            var pair = line.split("｜", 2);
            if (pair.length == 2) fields.putIfAbsent(pair[0].strip(), pair[1].strip());
        }
        Kind kind = switch (fields.getOrDefault("体测批次", "")) {
            case "集中" -> Kind.REGULAR;
            case "普通补测" -> Kind.MAKEUP;
            case "毕业生补测" -> Kind.GRADUATE;
            default -> null;
        };
        if (kind == null) return Optional.empty();
        Integer cohort = first(COHORT, source.getTitle());
        if ((kind == Kind.GRADUATE) != (cohort != null)) return Optional.empty();
        String[] dates = fields.getOrDefault("测试日期", "").split("至", 2);
        String audience = fields.getOrDefault("适用范围", ""), location = fields.getOrDefault("测试地点", "");
        if (dates.length != 2 || audience.isBlank() || location.isBlank()) return Optional.empty();
        try {
            var from = LocalDate.parse(dates[0]);
            var to = LocalDate.parse(dates[1]);
            if (to.isBefore(from) || from.getYear() != to.getYear()) return Optional.empty();
            return Optional.of(new Notice(source, kind, cohort, from, to, audience, location,
                    fields.getOrDefault("安排说明", ""), fields.getOrDefault("免测说明", "")));
        } catch (DateTimeException invalid) {
            return Optional.empty();
        }
    }

    private static String normalize(String text) {
        return Normalizer.normalize(Objects.toString(text, ""), Normalizer.Form.NFKC).strip();
    }

    private static Window requestedWindow(String question, LocalDate today) {
        if (question.contains("今天")) return new Window(today, today);
        if (question.contains("明天")) {
            var tomorrow = today.plusDays(1);
            return new Window(tomorrow, tomorrow);
        }
        if (question.contains("本周") || question.contains("这周") || question.contains("下周")) {
            var monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            if (question.contains("下周")) monday = monday.plusWeeks(1);
            return new Window(monday, monday.plusDays(6));
        }
        return null;
    }

    private static Integer first(Pattern pattern, String text) {
        var match = pattern.matcher(text);
        return match.find() ? Integer.valueOf(match.group(1)) : null;
    }

    private static String format(LocalDate date) {
        return date.getYear() + "年" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
    }

    private static CampusSourcesReply index(String answer) {
        return CampusSourcesReply.noticeHandoff(answer + " 请查看" + INDEX + "或咨询学院。", List.of(),
                List.of(OfficialWebDestination.FITNESS_NOTICES.link()));
    }
}
