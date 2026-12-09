package com.campusai.knowledge;

import com.campusai.message.entity.AiMessage;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** A public question about dates printed on the school calendar. */
public record AcademicCalendarQuery(String text, Set<Milestone> milestones, LocalDate askedOn) {
    public enum Milestone { EXAM_WEEK, WINTER_BREAK, SUMMER_BREAK, REGISTRATION, CLASS_START }

    private static final Pattern EXAM = Pattern.compile("复习考试周|期末(?:考试)?周|期末考试(?:在|是)?第几周");
    private static final Pattern WHEN = Pattern.compile("几号|几月|哪[几一]?天|什么时候|啥时候|何时|第几周|哪[一几]?周|时间|日期|日程|安排|几周|放多久|\\d{1,2}月");
    private static final String QUANTITY = "(?:几天|多少天|几周|多少周|多久)";
    private static final String UNTIL = "还(?:有|要等)" + QUANTITY;
    private static final String OPENING = "(?:报到|返校|开学|正式上课|开始上课)";
    private static final String DATE_QUESTION = "(?:几号|哪天|什么时候|啥时候|何时)";
    private static final Pattern BREAK_COUNTDOWN = Pattern.compile(
            "(?:(?:距离|离|距)放?(?:寒假|暑假)(?:开始)?" + UNTIL
                    + "|" + UNTIL + "才?(?:放(?:寒假|暑假)|(?:寒假|暑假)开始))");
    private static final Pattern BREAK_DURATION = Pattern.compile(
            "(?:寒假|暑假)(?:一共|总共|共|放(?:了)?|有)*" + QUANTITY
                    + "|(?:一共|总共|共|放(?:了)?|持续)" + QUANTITY);
    private static final String UNDERGRADUATE = "(?:大[一二三四五1-5](?:学生)?|本科生?|高职生?|专科生?)";
    private static final String STUDENT_GROUP = "(?:(?:[硕博]士)?研究生|" + UNDERGRADUATE + ")";
    private static final String GROUP_PREFIX = "(?:我(?:是)?)?";
    private static final Pattern STUDENT_GROUP_PATTERN = Pattern.compile(STUDENT_GROUP);
    private static final Pattern BREAK_STUDENT_GROUP = Pattern.compile(UNDERGRADUATE);
    private static final Pattern BREAK_APPLICABILITY = Pattern.compile(
            "(?:寒假|暑假)时间(?:一样吗|为什么一样)$");
    private static final String RELATIVE_YEAR_WORD = "前年|去年|今年|明年|后年";
    private static final Pattern RELATIVE_YEAR = Pattern.compile(RELATIVE_YEAR_WORD);
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "(?:那(?:么)?|所以)?(?:(?<duration>(?:一共|总共|共)?(?:放(?:了)?|有)?" + QUANTITY + ")"
                    + "|(?<countdown>" + UNTIL + "(?:才?放假)?)"
                    + "|(?:" + GROUP_PREFIX + "(?<openingGroup>" + STUDENT_GROUP + ")(?:的)?)?"
                    + "(?<opening>" + DATE_QUESTION + OPENING + "|" + OPENING + DATE_QUESTION + "|" + OPENING + "呢)"
                    + "|" + GROUP_PREFIX + "(?<audience>" + STUDENT_GROUP + ")(?:的)?(?:也(?:是|一样)吗|呢|怎么安排)"
                    + "|(?<why>为什么|为啥)"
                    + "|(?<year>20\\d{2}年|" + RELATIVE_YEAR_WORD + ")(?:的)?呢)(?:呢|呀|啊|吗)?");
    private static final Pattern EXAM_FOLLOW_UP = Pattern.compile(
            "(?:那(?:么)?|再看)?(?:(?<term>第[一二12]学期|春季学期|秋季学期|(?:本|这|上|下)学期)(?:的)?呢"
                    + "|(?:是|在)?(?:第几周|哪几天|哪几号|哪一天开始|什么时候结束)(?:呢|吗)?)");
    private static final Pattern YEAR_SCOPE = Pattern.compile("(?<!\\d)20\\d{2}(?:[—–－-]20\\d{2}学年|年)");
    private static final Pattern CALENDAR = Pattern.compile("校历|寒假|暑假|学期|春季|秋季|学年|学校|本校|中德");
    private static final Pattern OTHER_TOPIC = Pattern.compile("外校|别的学校|其他学校|高考|考研|四六级|四级|六级|招生|新生|转专业"
            + "|缓考|补考|考场|考了|成绩|科目|我的课表|第一节课|首节课|哪门课|哪节课"
            + "|图书馆|宿舍|寝室|门禁|延迟返校|提前返校|留校|离校|请假|订票|火车|车票|教室");

    public AcademicCalendarQuery(String text, Set<Milestone> milestones) {
        this(text, milestones, null);
    }

    public static Optional<AcademicCalendarQuery> parse(String question) {
        if (question == null || question.length() > 180) return Optional.empty();
        String text = normalize(question);
        String scope = text.replace("天津中德应用技术大学", "");
        if (text.contains("://") || text.contains("《") || !asksForDatesOrDuration(text)
                || OTHER_TOPIC.matcher(scope).find() || scope.matches(".*(?:大学|学院|高校|中学|小学).*"))
            return Optional.empty();

        var milestones = EnumSet.noneOf(Milestone.class);
        if (EXAM.matcher(text).find()) milestones.add(Milestone.EXAM_WEEK);
        String holidayQuestion=text.replaceAll("(?:寒假|暑假)(?:结束)?(?:之后|后)","");
        if (holidayQuestion.contains("寒假")) milestones.add(Milestone.WINTER_BREAK);
        if (holidayQuestion.contains("暑假")) milestones.add(Milestone.SUMMER_BREAK);
        if (CALENDAR.matcher(text).find() || STUDENT_GROUP_PATTERN.matcher(text).find()) {
            if (text.contains("报到") || text.contains("返校")) milestones.add(Milestone.REGISTRATION);
            if (text.contains("正式上课") || text.contains("开始上课")) milestones.add(Milestone.CLASS_START);
            if (text.contains("开学") && !milestones.contains(Milestone.REGISTRATION) && !milestones.contains(Milestone.CLASS_START)) {
                milestones.add(Milestone.REGISTRATION);
                milestones.add(Milestone.CLASS_START);
            }
        }
        return milestones.isEmpty() ? Optional.empty()
                : Optional.of(new AcademicCalendarQuery(text, Collections.unmodifiableSet(milestones)));
    }

    public static Optional<AcademicCalendarQuery> parse(String question, List<AiMessage> history) {
        return parse(question, history, KnowledgeFreshness.now().toLocalDate());
    }

    public static Optional<AcademicCalendarQuery> parse(String question, List<AiMessage> history, LocalDate today) {
        var direct = parse(question).map(query -> query.resolveYears(today));
        String normalized = normalize(question);
        if (!FOLLOW_UP.matcher(normalized).matches()
                && !EXAM_FOLLOW_UP.matcher(normalized).matches()) return direct;
        AcademicCalendarQuery context = null;
        for (int index = 0; index < history.size(); index++) {
            var turn = history.get(index);
            if (!"user".equals(turn.getRole())) continue;
            if (index + 1 == history.size() || !"assistant".equals(history.get(index + 1).getRole())
                    || history.get(index + 1).getId() == null) {
                context = null;
                continue;
            }
            LocalDate turnDate = turn.getCreatedAt() == null ? today : turn.getCreatedAt().toLocalDate();
            context = continueQuestion(turn.getContent(), context).or(() -> parse(turn.getContent())).orElse(null);
            if (context != null) context = context.resolveYears(turnDate);
        }
        return continueQuestion(question, context).map(query -> query.resolveYears(today)).or(() -> direct);
    }

    public AcademicCalendarQuery resolveYears(LocalDate date) {
        String resolved = resolveRelativeYears(text, date);
        var anchor = askedOn == null ? date : askedOn;
        return resolved.equals(text) && anchor.equals(askedOn) ? this : new AcademicCalendarQuery(resolved, milestones, anchor);
    }

    public static String resolveRelativeYears(String text, LocalDate date) {
        // Resolve a relative year against the message that introduced it.
        return RELATIVE_YEAR.matcher(text).replaceAll(match -> (date.getYear() + switch (match.group()) {
            case "前年" -> -2;
            case "去年" -> -1;
            case "明年" -> 1;
            case "后年" -> 2;
            default -> 0;
        }) + "年");
    }

    private static Optional<AcademicCalendarQuery> continueQuestion(String question, AcademicCalendarQuery previous) {
        if (previous == null) return Optional.empty();
        String text = normalize(question);
        if (previous.milestones.equals(Set.of(Milestone.EXAM_WEEK))) {
            var exam = EXAM_FOLLOW_UP.matcher(text);
            if (exam.matches()) {
                var term = exam.group("term");
                if (term == null) return Optional.of(previous);
                if (term.matches("(?:本|这|上|下)学期")) return parse(term + "复习考试周时间");
                var year = examAcademicYear(previous.examScope());
                if (year == null) return Optional.empty();
                return parse(year + term + "复习考试周时间")
                        .map(query -> new AcademicCalendarQuery(query.text(), query.milestones(), previous.askedOn()));
            }
        }
        var match = FOLLOW_UP.matcher(text);
        if (!match.matches()) return Optional.empty();
        var years = YEAR_SCOPE.matcher(previous.text).results().map(result -> result.group()).distinct().toList();
        if (years.size() > 1) return Optional.empty();
        String year = match.group("year") != null ? match.group("year") : years.isEmpty() ? "" : years.get(0);
        boolean winter = previous.milestones.contains(Milestone.WINTER_BREAK);
        boolean summer = previous.milestones.contains(Milestone.SUMMER_BREAK);
        if (winter && summer) return Optional.empty();
        String opening = match.group("opening");
        boolean springOpening = (previous.milestones.contains(Milestone.REGISTRATION) || previous.milestones.contains(Milestone.CLASS_START))
                && !previous.openingScope().matches(".*(?:秋季|暑假|第[一1]学期).*");
        String audience = match.group("audience");
        String priorGroup = previous.studentGroup().orElse("");
        if (opening != null) {
            if (summer || !winter && !springOpening) return Optional.empty();
            String group = match.group("openingGroup");
            return parse(year + (group == null ? priorGroup : group) + "寒假后" + opening.replaceFirst("呢$", "时间"));
        }
        if (!winter && !summer) {
            if (!springOpening || audience == null && match.group("year") == null
                    && (match.group("why") == null || priorGroup.isEmpty())) return Optional.empty();
            String milestone = previous.milestones.contains(Milestone.REGISTRATION)
                    ? previous.milestones.contains(Milestone.CLASS_START) ? "开学" : "报到" : "正式上课";
            return parse(year + (audience == null ? priorGroup : audience) + "寒假后" + milestone + "时间");
        }
        String name = winter ? "寒假" : "暑假";
        if (match.group("why") != null) {
            if (priorGroup.contains("研究生")) return parse(year + priorGroup + name + "为什么另定时间");
            String group = previous.breakStudentGroup();
            if (group == null) return Optional.empty();
            return parse(year + group + name + "时间为什么一样");
        }
        if (audience != null && BREAK_STUDENT_GROUP.matcher(audience).matches()) {
            return parse(year + audience + name + "时间一样吗");
        }
        if (audience == null) audience = priorGroup;
        String subject = year + audience;
        if (match.group("countdown") != null) return parse(subject + "离放" + name + "还有几天");
        return parse(subject + name + (match.group("duration") != null ? "放几天" : "什么时候"));
    }

    private static String examAcademicYear(String formerExamQuestion) {
        var year = YEAR_SCOPE.matcher(formerExamQuestion);
        if (!year.find()) {
            return formerExamQuestion.matches(".*(?:上|下)(?:一)?(?:个)?学期.*") ? null : "";
        }
        String explicit = year.group();
        if (year.find()) return null;
        if (explicit.endsWith("学年")) return explicit;
        int firstYear = Integer.parseInt(explicit.substring(0, 4));
        boolean autumn = formerExamQuestion.matches(".*(?:秋季|第[一1]学期).*");
        boolean spring = formerExamQuestion.matches(".*(?:春季|第[二2]学期).*");
        if (autumn == spring) return null;
        if (spring) firstYear--;
        return firstYear + "—" + (firstYear + 1) + "学年";
    }

    private static boolean asksForDatesOrDuration(String question) {
        return WHEN.matcher(question).find() || BREAK_COUNTDOWN.matcher(question).find() || BREAK_DURATION.matcher(question).find();
    }

    private static String normalize(String value) {
        return value == null || value.length() > 180 ? ""
                : Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("\\s+", "")
                        .replaceFirst("^[?？！!。]+", "").replaceFirst("[?？！!。]+$", "");
    }

    public String breakStudentGroup() {
        if (!BREAK_APPLICABILITY.matcher(text).find()) return null;
        return BREAK_STUDENT_GROUP.matcher(text).results().findFirst().map(result -> result.group()).orElse(null);
    }

    public Optional<String> studentGroup() {
        var groups = STUDENT_GROUP_PATTERN.matcher(text).results().map(result -> result.group()).distinct().limit(2).toList();
        return groups.size() == 1 ? Optional.of(groups.get(0)) : Optional.empty();
    }

    public boolean asksWhyBreakApplies() {
        return text.endsWith("时间为什么一样");
    }

    public boolean asksForBreakCountdown() {
        return BREAK_COUNTDOWN.matcher(text).find();
    }

    public boolean asksForBreakDuration() {
        return !asksForBreakCountdown() && BREAK_DURATION.matcher(text).find();
    }

    public String examScope() {
        return Arrays.stream(clauses())
                .filter(clause -> EXAM.matcher(clause).find()).findFirst().orElse(text);
    }

    public String openingScope() {
        return Arrays.stream(clauses())
                .filter(clause->clause.matches(".*(?:报到|返校|开学|上课).*"))
                .findFirst().orElse(text);
    }

    private String[] clauses() {
        return text.split("[，,。！？?!、；;]|以及|和");
    }
}
