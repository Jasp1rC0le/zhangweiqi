package com.campusai.search;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Reads admission clauses from the exam board's versioned CET notices. */
public final class CetAdmissionNotice {
    private static final Pattern URL = Pattern.compile(
            "https://resource[.]neea[.]edu[.]cn/project/CET/News/CandidateNotice-CET-SET[.]pdf[?]v=[0-9]{1,6}(?:[.][0-9]{1,4})?");
    private static final Pattern WRITTEN_URL = Pattern.compile(
            "https://resource[.]neea[.]edu[.]cn/project/CET/News/CandidateNotice-CET[.]pdf[?]v=[0-9]{1,6}(?:[.][0-9]{1,4})?");
    private static final Pattern OTHER_EXAM = Pattern.compile("考研|复试|研究生|高考|公务员|[国省市]考|教师资格|教资|期中|期末|补考");
    private static final Pattern CYCLE_CHANGE = Pattern.compile(
            "(?<!\\d)20\\d{2}(?!\\d)|[上下]半年|[上下]学期|春季|秋季|[今去明]年|[上下](?:一)?次|往年|历年");
    private static final Pattern PDF_TITLE = Pattern.compile(
            "^20[0-9]{2}年(?:上半年|下半年)全国大学英语四[、，,]?六级考试口语考试\\h*[（(]CET-SET[）)]\\h*考生须知");
    private static final Pattern WRITTEN_PDF_TITLE = Pattern.compile(
            "^20[0-9]{2}年?(?:上半年|下半年)全国大学英语四[、，,]?六级考试[（(]CET[）)]考生须知");
    private static final Pattern DATE = Pattern.compile("[0-9]{1,2}\\h*月\\h*[0-9]{1,2}\\h*日");
    private static final Pattern EXAM_DAY = Pattern.compile("进(?:入)?考场|入场|报到|到场|到达考场|指定考场|最晚.{0,8}到");
    private static final Pattern PROHIBITED = Pattern.compile("禁止|严禁|不得|不能|不允许");
    private static final Pattern PUBLIC_ID_REQUIREMENT = Pattern.compile(
            "(?:携带|带(?:上)?|拿(?:上)?|出示)(?:本人(?:的)?|有效|纸质){0,3}身份证(?:件)?(?:原件)?"
                    + "(?=\\h*(?:[吗么呢和与或的、，,。!?？！]|$))");
    private static final Pattern WRITTEN_PERSONAL = Pattern.compile(
            "身份证(?:件)?号|准考证号|学号|密码|验证码|手机号|邮箱|[0-9]{8,}|"
                    + "(?:我|本人).{0,14}(?:在哪个|是哪个|考场是|准考证发我)");
    private static final Pattern LISTENING_EQUIPMENT = Pattern.compile(
            "调频|试音|收听频率|听力(?:频率|设备)|(?<!智能)(?<!蓝牙)耳机");
    private static final Pattern SMART_WEARABLE = Pattern.compile("智能|蓝牙|手表|手环|穿戴|指环|眼镜");
    private static final Pattern TICKET_FORMAT = Pattern.compile(
            "准考证.{0,14}(?:纸质|电子(?:版)?|截图|手机|必须打印|一定要打印|需要打印|要不要打印|不打印)"
                    + "|(?:纸质|电子版|电子|截图|手机).{0,8}准考证");
    private static final Pattern ENTRY_CUTOFF = Pattern.compile(
            "最晚.{0,8}(?:到|进|入场)|几点(?:前|以后|后).{0,8}(?:到|进|入场)"
                    + "|(?:几点|何时|什么时候)(?:停止|禁止|不能|不让).{0,4}(?:入场|进场|进考场)"
                    + "|(?:入场|进场)(?:截止|时间)|(?:几点|何时|什么时候)(?:到考场|进(?:入)?考场|入场|进场)");
    private static final String CLOCK_TIME = "(?<!\\d)(?:[01]?\\d|2[0-3])(?::[0-5]\\d|时(?:[0-5]?\\d分)?)";
    private static final Pattern STATED_CUTOFF = Pattern.compile(
            "(?:入场|进场)截止(?:时间)?\\h*(?:为|是|至|[:：])?\\h*" + CLOCK_TIME
                    + "|" + CLOCK_TIME + "\\h*(?:起|后)?\\h*(?:停止|截止|禁止|不再允许)\\h*(?:入场|进场)");
    private final PublicWebQueryPlanner.CetPeriod period;
    private final EnumSet<Clause> requested;
    private final boolean written;

    private CetAdmissionNotice(PublicWebQueryPlanner.CetPeriod period, EnumSet<Clause> requested, boolean written) {
        this.period = period;
        this.requested = requested;
        this.written = written;
    }

    public static Optional<CetAdmissionNotice> forQuestion(String question, LocalDate today) {
        if (question == null || question.length() > 500 || !PublicWebQueryPlanner.isCetOralTopic(question))
            return Optional.empty();
        var period = PublicWebQueryPlanner.cetCycle(question, today);
        if (period == null) return Optional.empty();
        var requested = requestedClauses(question);
        if (requested.isEmpty()) return Optional.empty();
        return Optional.of(new CetAdmissionNotice(period, requested, false));
    }

    public static Optional<CetAdmissionNotice> forWrittenQuestion(String question, LocalDate today) {
        if (question == null || question.length() > 500 || !PublicWebQueryPlanner.isCetWrittenTopic(question)
                || OTHER_EXAM.matcher(question).find() || WRITTEN_PERSONAL.matcher(question).find())
            return Optional.empty();
        var requested = writtenClauses(question);
        if (requested.isEmpty() || requested.equals(EnumSet.of(Clause.PRINT)) && !asksPrintedTicketFormat(question))
            return Optional.empty();
        return Optional.ofNullable(PublicWebQueryPlanner.cetCycle(question, today))
                .map(period -> new CetAdmissionNotice(period, requested, true));
    }

    private static EnumSet<Clause> requestedClauses(String question) {
        var requested = EnumSet.noneOf(Clause.class);
        for (var clause : Clause.values()) {
            if (clause != Clause.SUPPLIES && clause != Clause.LISTENING && clause != Clause.ENTRY_TIME
                    && clause.question.matcher(question).find()) {
                requested.add(clause);
            }
        }
        return requested;
    }

    private static EnumSet<Clause> writtenClauses(String question) {
        var requested = requestedClauses(question);
        if (asksPrintedTicketFormat(question)) requested.add(Clause.PRINT);
        if (ENTRY_CUTOFF.matcher(question).find()) {
            requested.add(Clause.ENTRY_TIME);
            if (!question.matches(".*(?:证件|身份证|带什么|带哪些|入场须知).*")) requested.remove(Clause.DOCUMENTS);
        }
        if (Clause.SUPPLIES.question.matcher(question).find()) requested.add(Clause.SUPPLIES);
        if (LISTENING_EQUIPMENT.matcher(question).find()) {
            if (!SMART_WEARABLE.matcher(question).find()) requested.remove(Clause.WEARABLE);
            requested.add(Clause.LISTENING);
        }
        return requested;
    }

    static boolean asksPrintedTicketFormat(String question) {
        return TICKET_FORMAT.matcher(question).find();
    }

    public static boolean asksAdmissionRule(String question) {
        return !requestedClauses(question).isEmpty();
    }

    public static boolean acceptsUrl(String url) {
        return url != null && URL.matcher(url).matches();
    }

    public static boolean isExamBoardNoticeUrl(String url) {
        return url != null && (URL.matcher(url).matches() || WRITTEN_URL.matcher(url).matches());
    }

    public static boolean matchesExamBoardEdition(String url, String storedTitle, String extractedContent) {
        if (!isExamBoardNoticeUrl(url) || extractedContent == null) return false;
        var expected = PublicWebQueryPlanner.publishedCetPeriod(storedTitle);
        if (expected == null) return false;
        String beginning = extractedContent.substring(0, Math.min(extractedContent.length(), 220))
                .replaceAll("[\\s\\p{Z}]+", "");
        var heading = (acceptsUrl(url) ? PDF_TITLE : WRITTEN_PDF_TITLE).matcher(beginning);
        return heading.find() && expected.equals(PublicWebQueryPlanner.publishedCetPeriod(heading.group()));
    }

    public static Optional<String> oralNoticeCycle(String title) {
        if (!PublicWebQueryPlanner.isCetOralTopic(title)) return Optional.empty();
        return Optional.ofNullable(PublicWebQueryPlanner.publishedCetPeriod(title)).map(PublicWebQueryPlanner.CetPeriod::label);
    }

    public static boolean matchesWrittenNotice(String title, String url, String cycle) {
        if (url == null || !WRITTEN_URL.matcher(url).matches() || PublicWebQueryPlanner.isCetOralTopic(title)) return false;
        var published = PublicWebQueryPlanner.publishedCetPeriod(title);
        return published != null && published.label().equals(cycle);
    }

    public static boolean switchesExam(String question) {
        return OTHER_EXAM.matcher(question).find() || question.contains("笔试");
    }

    public static boolean asksWrittenContinuation(String question) {
        return question.contains("笔试") && !PublicWebQueryPlanner.isCetOralTopic(question) && !OTHER_EXAM.matcher(question).find();
    }

    public static boolean changesCycle(String question) {
        return CYCLE_CHANGE.matcher(question).find();
    }

    public static String withoutPublicIdRequirement(String question) {
        return PublicWebQueryPlanner.isCetOralTopic(question) || PublicWebQueryPlanner.isCetWrittenTopic(question)
                ? PUBLIC_ID_REQUIREMENT.matcher(question).replaceAll("") : question;
    }

    public boolean matchesNotice(String title) {
        return PublicWebQueryPlanner.isCetOralTopic(title) && period.matches(title, "");
    }

    public boolean matchesWrittenDocument(String title, String url, String content) {
        if (!written || content == null || !matchesWrittenNotice(title, url, period.label())) return false;
        String heading = content.lines().map(String::strip).filter(line -> !line.isEmpty()).findFirst().orElse("");
        return period.equals(PublicWebQueryPlanner.publishedCetPeriod(heading));
    }

    public String knowledgeLookup() {
        return period.label() + (written
                ? " 全国大学英语四六级笔试 考生须知 准考证 证件 作答 CET"
                : " 全国大学英语四六级口试 考生须知 证件 迟到 CET-SET");
    }

    public String cycleLabel() {
        return period.label();
    }

    public Optional<PublicSourceExcerpt> excerpt(String content) {
        return excerpt(content, requested);
    }

    public static Optional<PublicSourceExcerpt> writtenExcerpt(String question, String content) {
        return excerpt(content, writtenClauses(question));
    }

    public record WrittenCoverage(List<String> passages, List<String> needsCenterNotice) {}

    public WrittenCoverage writtenCoverage(String content) {
        String registrationUrl = CetPublicSchedule.registrationPortal().url();
        // Keep the verified instruction as plain text and render the known portal separately.
        var passages = PublicSourceExcerpt.displayablePassages(content.replace(" " + registrationUrl + " ", " ")).toList();
        var matched = new LinkedHashSet<String>();
        var remaining = new ArrayList<String>();
        for (var clause : requested) {
            var passage = passages.stream().filter(clause.evidence).findFirst();
            if (passage.isPresent()) {
                matched.add(clause == Clause.PRINT
                        ? passage.get() + " [四六级报名网站](" + registrationUrl + ")" : passage.get());
            } else remaining.add(clause.label);
        }
        return new WrittenCoverage(List.copyOf(matched), List.copyOf(remaining));
    }

    private static Optional<PublicSourceExcerpt> excerpt(String content, EnumSet<Clause> requested) {
        if (content == null || requested.isEmpty()) return Optional.empty();
        var shortPassages = PublicSourceExcerpt.displayablePassages(content).toList();
        var selected = new LinkedHashSet<String>();
        for (var clause : requested) {
            var match = shortPassages.stream().filter(clause.evidence).findFirst();
            if (match.isEmpty()) return Optional.empty();
            selected.add(match.get());
        }
        return Optional.of(new PublicSourceExcerpt(String.join("\n", selected), requested.size()));
    }

    static Optional<OfficialWebArticleReader.Article> parse(byte[] bytes) throws IOException {
        try (var document = Loader.loadPDF(bytes)) {
            if (document.isEncrypted() || document.getNumberOfPages() > 8) return Optional.empty();
            var stripper = new PDFTextStripper();
            stripper.setEndPage(2);
            return parseFirstPages(stripper.getText(document));
        }
    }

    static Optional<OfficialWebArticleReader.Article> parseFirstPages(String text) {
        var paragraphs = new ArrayList<String>();
        for (String section : text.split("⚫|\\R\\h*(?:考试当日|报名相关事项)\\h*\\R")) {
            String line = section.strip().replaceAll("\\s+", " ")
                    .replaceAll("(?<=[\\p{IsHan}0-9]) (?=[\\p{IsHan}0-9])", "");
            if (!line.isEmpty()) paragraphs.add(line);
        }
        if (paragraphs.isEmpty()) return Optional.empty();
        var heading = PDF_TITLE.matcher(paragraphs.get(0));
        if (!heading.find()) return Optional.empty();
        return Optional.of(new OfficialWebArticleReader.Article(
                heading.group(), String.join("\n", paragraphs.subList(1, paragraphs.size())), ""));
    }

    private enum Clause {
        PRINT("准考证打印", "打印|下载", line -> line.contains("准考证") && line.contains("打印") && DATE.matcher(line).find()),
        DOCUMENTS("入场证件", "证件|身份证|(?:带|拿)(?:什么|啥|哪[些几])|进(?:入)?考场|入场须知|最晚.{0,8}(?:到|入场)|几点前.{0,6}(?:到|入场)",
                line -> line.contains("准考证") && line.contains("身份证") && EXAM_DAY.matcher(line).find()),
        LATE("迟到处理", "迟到|晚到|赶不[上及]|错过.{0,8}入场",
                line -> line.contains("弃考") && line.contains("入场") && line.contains("时间")),
        ENTRY_TIME("入场时刻", ENTRY_CUTOFF.pattern(), line -> STATED_CUTOFF.matcher(line).find()),
        PHONE("手机使用要求", "手机|通讯设备|通信设备",
                line -> line.contains("手机") && PROHIBITED.matcher(line).find()),
        WEARABLE("智能穿戴设备要求", "耳机|手表|手环|穿戴|智能眼镜|智能指环",
                line -> line.contains("穿戴") && PROHIBITED.matcher(line).find()),
        SUPPLIES("答题文具", "文具|答题工具|签字笔|铅笔|橡皮",
                line -> line.contains("签字笔") && line.contains("铅笔")),
        LISTENING("听力设备和频率", "听力设备|耳机|调频",
                line -> line.contains("调频") && line.contains("考点")
                        && (line.contains("频率") || line.contains("耳机")));

        final String label;
        final Pattern question;
        final Predicate<String> evidence;

        Clause(String label, String question, Predicate<String> evidence) {
            this.label = label;
            this.question = Pattern.compile(question);
            this.evidence = evidence;
        }
    }
}
