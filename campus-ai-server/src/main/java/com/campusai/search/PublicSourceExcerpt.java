package com.campusai.search;

import java.text.BreakIterator;
import java.text.Normalizer;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/** A short, unaltered passage suitable for display as a Markdown quotation. */
public record PublicSourceExcerpt(String text, int relevance) {
    private static final int MAX_LENGTH = 160;
    private static final int MIN_RELEVANCE = 2;
    private static final int MAX_DEADLINE_PASSAGES = 3;
    private static final Pattern SENTENCE_END = Pattern.compile("(?:[。！？!?]|(?<![.0-9])[.])[\"'”’」』）)]*$");
    private static final Pattern UNSUITABLE = Pattern.compile(
            "[\\p{Cc}\\p{Cf}\\[\\]<>@\\x60*_~\\\\|&]|(?i)(?:https?://|\\bwww\\.)"
                    + "|^(?:[-+#]|\\d+[.)])\\s|\\b\\d{10,18}[Xx]?\\b");
    private static final Pattern EDITOR_GUIDANCE = Pattern.compile(
            "不能答成|不要答成|不得答成|不由\\h*(?:AI|模型|助手)\\h*(?:承诺|代办|裁定)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_SOURCE_LINK = Pattern.compile("[\\h：:]*(?i:https?://)\\S+\\h*$");
    private static final Pattern LATIN_WORD = Pattern.compile("[\\p{IsLatin}0-9]+(?:[.’'-][\\p{IsLatin}0-9]+)*");
    private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:[.][0-9]+)?");
    private static final Pattern COMPARISON = Pattern.compile("分别|各自|对比|比较|区别|相比");
    private static final Pattern CALENDAR_DAY = Pattern.compile(
            "(?<!\\d)(?:(20\\d{2})\\h*年\\h*)?(0?[1-9]|1[0-2])\\h*月\\h*(0?[1-9]|[12]\\d|3[01])\\h*[日号]");
    private static final Pattern ISO_DAY = Pattern.compile(
            "(?<!\\d)(20\\d{2})-(0?[1-9]|1[0-2])-(0?[1-9]|[12]\\d|3[01])(?!\\d)");
    private static final Pattern DEADLINE_OVERVIEW = Pattern.compile(
            "(?:请\\h*)?(?:分别|各自)?(?:说说|看看|列出|整理)?(?:原文|通知|资料)?(?:里|中)?"
                    + "(?:分别|各自)?(?:有哪些|有什么)?"
                    + "(?:截止(?:时间|日期|期限)|(?:何时|什么时候|哪天|几点)截止|最晚什么时候)"
                    + "(?:是什么时候|是什么|呢)?[？?。]*");
    private static final String CLOCK_TIME = "(?:[01]?\\d|2[0-3])(?:[:：][0-5]\\d|[时点](?:\\h*[0-5]?\\d分)?)";
    private static final String DEADLINE_TIME = "(?:" + CALENDAR_DAY.pattern() + "|" + ISO_DAY.pattern()
            + "|第\\h*[1-9]\\d?\\h*周(?:\\h*(?:周|星期)[一二三四五六日天])?)"
            + "(?:\\h*[（(](?:周|星期)[一二三四五六日天][）)])?"
            + "(?:\\h*(?:上午|中午|下午|晚上)?\\h*(?:" + CLOCK_TIME + "|下班))?";
    private static final Pattern DEADLINE_BOUNDARY = Pattern.compile(
            "(?:" + DEADLINE_TIME + "|" + CLOCK_TIME + ")\\h*(?:以?前(?!后|往|期|景|提)|为止|截止)"
                    + "|(?:截至|截止(?:时间|日期|日)?[为于至到]?)\\h*[：:]?\\h*(?:" + DEADLINE_TIME + "|" + CLOCK_TIME + ")"
                    + "|(?:申请|报名|受理|提交|缴费|确认)(?:时间)?[\\h：:为]*"
                    + DEADLINE_TIME + "\\h*[—–－~～至到-]\\h*" + DEADLINE_TIME);
    private static final Pattern TIME_BOUNDARY = Pattern.compile(DEADLINE_BOUNDARY.pattern()
            + "|(?:" + DEADLINE_TIME + "|" + CLOCK_TIME + ")\\h*(?:起(?!初|因|伏|码)|开始|以后|之后|结束)"
            + "|(?:从|自|即日起至)\\h*" + DEADLINE_TIME);
    private static final Pattern TIME_QUESTION = Pattern.compile(
            "什么时候|何时|哪[天日]|几[号点]|时间|日期|截止|期限|最[早晚]|最后一天|起止|还来得及");
    private static final Pattern HEADING = Pattern.compile("[\\p{L}\\p{N}（）()、·— \\-]{2,32}");
    private static final Pattern DATE_LOOKUP = Pattern.compile(
            "^\\h*(?:那(?:么)?[，,]?\\h*|刚才(?:说的)?\\h*)?(?<day>(?:"
                    + CALENDAR_DAY.pattern() + "|" + ISO_DAY.pattern() + "))"
                    + "\\h*(?:这(?:一天|天|个日期|个时间))?\\h*"
                    + "(?:(?:是)?给谁(?:的)?|谁(?:来)?(?:负责|办理|能办)|(?:是)?(?:做|干)什么的|要做什么|"
                    + "是什么意思|是什么(?:时间|安排|日子)|指(?:的)?什么|有什么用|呢)?[？?。]*\\h*$");
    private static final Pattern BOUNDARY_LOOKUP = Pattern.compile(
            "^\\h*(?:(?:那(?:么)?|所以|刚才(?:说的)?)[，,]?\\h*)?(?<day>(?:"
                    + CALENDAR_DAY.pattern() + "|" + ISO_DAY.pattern() + "))"
                    + "(?<focus>[^\\r\\n，,；;。!！?？]{1,64})[？?。]*\\h*$");
    private static final Pattern BOUNDARY_FOCUS = Pattern.compile(
            "截止|期限|最后一天|最[早晚]|到期|当天|当日|之前|之后|开始|结束|还来得及");
    private static final Pattern ADDITIONAL_REQUEST = Pattern.compile(
            "还要(?:做|交|准备|带)什么|另外|顺便|以及|还有|怎么办|在哪|哪里|怎么查|怎么报|怎么交");
    private static final Pattern DURATION_QUESTION = Pattern.compile(
            "多久|多长时间|多少时间|(?:几|多少)(?:个)?(?:工作日|小时|钟头|分钟|秒|天|周|星期|月)");
    private static final Pattern DURATION = Pattern.compile(
            "(?:\\d+(?:[.]\\d+)?|[零一二两三四五六七八九十百半]+)\\h*(?:工作日|小时|钟头|分钟|秒|天|周|星期|个\\h*(?:月|小时|星期|工作日))");

    public static Optional<PublicSourceExcerpt> select(String question, String title, String content) {
        if (content == null || content.isBlank()) return Optional.empty();
        var lines = content.lines().map(String::strip).toList();
        var sentencesByLine = lines.stream().map(line -> sentences(line).toList()).toList();
        var queryTerms = OfficialWebArticleReader.excerptTerms(question);
        var terms = focusedTerms(queryTerms, title, sentencesByLine);
        if (terms.isEmpty()) return Optional.empty();
        var paragraphs = IntStream.range(0, lines.size())
                .mapToObj(index -> scoreLine(lines.get(index), sentencesByLine.get(index), terms))
                .toList();
        var individual = paragraphs.stream().flatMap(List::stream);
        boolean comparison = COMPARISON.matcher(question).find();
        var related = IntStream.range(1, lines.size())
                .mapToObj(index -> relatedPair(lines, paragraphs, index, terms, comparison))
                .flatMap(Optional::stream);
        var passages = Stream.concat(individual, related);
        var requestedDays = calendarDays(question);
        if (!requestedDays.isEmpty() || DURATION_QUESTION.matcher(question).find()) {
            // A relevant time fact outranks topic matches alone, including a paired-clause bonus.
            int priority = queryTerms.stream().mapToInt(PublicSourceExcerpt::termWeight).sum() + 2;
            var timeContext = OfficialWebArticleReader.excerptTerms(CALENDAR_DAY.matcher(question).replaceAll(" "));
            passages = passages.map(passage -> prioritizeTime(passage, timeContext, requestedDays, priority));
        }
        return passages
                .filter(passage -> passage.relevance() >= MIN_RELEVANCE)
                .max(Comparator.comparingInt(PublicSourceExcerpt::relevance));
    }

    public static Optional<PublicSourceExcerpt> selectFromReferencedSource(String question, String title, String content) {
        var selected = select(question, title, content);
        var dates = calendarDays(question);
        if (content == null || dates.size() != 1) return selected;
        var day = dates.get(0);
        if (selected.filter(passage -> mentionsDate(passage.text(), day)).isPresent()) return selected;

        return uniqueDatePassage(content, day);
    }

    public static List<String> passagesForReference(String question, String title, String content) {
        return passagesForReference(question, title, content, false);
    }

    public static List<String> passagesForOfficialReference(String question, String title, String content) {
        return passagesForReference(question, title, content, true);
    }

    private static List<String> passagesForReference(String question, String title, String content, boolean official) {
        if (content == null) return List.of();
        if (DEADLINE_OVERVIEW.matcher(question.replaceAll("\\h+", "")).matches()) {
            var deadlines = timePassages(content, official, DEADLINE_BOUNDARY).distinct().limit(MAX_DEADLINE_PASSAGES).toList();
            if (!deadlines.isEmpty()) return deadlines;
        }
        return selectFromReferencedSource(question, title, content).map(PublicSourceExcerpt::text).stream().toList();
    }

    /** Bounded original time statements for the answer model, drawn from evidence it already has. */
    public static List<String> timeEvidence(String question, String context, String content, boolean official) {
        if (content == null || content.isBlank()) return List.of();
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC);
        var days = literalDates(normalized).filter(CalendarDay::valid).distinct().toList();
        if (days.isEmpty() && !TIME_QUESTION.matcher(normalized).find()) return List.of();
        var terms = OfficialWebArticleReader.excerptTerms(normalized + " " + Objects.toString(context, ""));
        return timePassages(content, official, TIME_BOUNDARY)
                .filter(passage -> days.isEmpty() ? relevance(terms, passage) >= MIN_RELEVANCE
                        : literalDates(passage).anyMatch(day -> days.stream().anyMatch(query -> query.matches(day))))
                .distinct()
                .sorted(Comparator.comparingInt((String passage) -> relevance(terms, passage)).reversed())
                .limit(2)
                .toList();
    }

    private static Stream<String> timePassages(String content, boolean official, Pattern boundary) {
        var lines = content.lines().map(String::strip).toList();
        return IntStream.range(0, lines.size()).boxed().flatMap(index -> {
            String line = lines.get(index);
            // An official HTML paragraph can end without a full stop or with a trailing form link.
            String clause = official ? TRAILING_SOURCE_LINK.matcher(line).replaceFirst("") : line;
            var passages = official && displayableContent(clause) ? Stream.of(clause) : displayableParts(line);
            var matches = passages.filter(passage -> boundary.matcher(passage).find());
            if (index == 0) return matches;
            String heading = lines.get(index - 1);
            return HEADING.matcher(heading).matches() && !EDITOR_GUIDANCE.matcher(heading).find()
                    ? matches.map(passage -> heading + "\n" + passage)
                    : matches;
        });
    }

    public static boolean isDateLookup(String question) {
        return lookupDay(question).isPresent();
    }

    /** Lookup of an already selected date, with the source's wording and time qualifiers intact. */
    public static Optional<PublicSourceExcerpt> dateLookup(String question, String content) {
        if (content == null) return Optional.empty();
        return lookupDay(question).flatMap(day -> uniqueDatePassage(content, day));
    }

    public static String matchingDateText(String question, String content) {
        if (content == null) return "";
        return lookupDay(question).map(day -> String.join("\n", matchingDatePassages(content, day))).orElse("");
    }

    public static Optional<String> soleDateMention(String text) {
        var dates = literalDates(text).filter(CalendarDay::valid).distinct().limit(2).toList();
        if (dates.size() != 1) return Optional.empty();
        var day = dates.get(0);
        return Optional.of((day.year() == null ? "" : day.year() + "年") + day.month() + "月" + day.day() + "日");
    }

    private static Optional<CalendarDay> lookupDay(String question) {
        if (question.length() > 85) return Optional.empty();
        String normalized = Normalizer.normalize(question, Normalizer.Form.NFKC);
        var shortLookup = DATE_LOOKUP.matcher(normalized);
        if (shortLookup.matches()) return literalDates(shortLookup.group("day")).filter(CalendarDay::valid).findFirst();

        var boundary = BOUNDARY_LOOKUP.matcher(normalized);
        if (!boundary.matches()) return Optional.empty();
        String focus = boundary.group("focus");
        if (!BOUNDARY_FOCUS.matcher(focus).find() || ADDITIONAL_REQUEST.matcher(focus).find()
                || literalDates(focus).findAny().isPresent()) return Optional.empty();
        return literalDates(boundary.group("day")).filter(CalendarDay::valid).findFirst();
    }

    private static Optional<PublicSourceExcerpt> uniqueDatePassage(String content, CalendarDay day) {
        var matching = matchingDatePassages(content, day);
        if (matching.size() != 1) return Optional.empty();
        String passage = matching.get(0);
        return literalDates(passage).filter(day::matches).limit(2).count() == 1
                ? Optional.of(new PublicSourceExcerpt(passage, MIN_RELEVANCE)) : Optional.empty();
    }

    private static List<String> matchingDatePassages(String content, CalendarDay day) {
        return displayablePassages(content).filter(line -> literalDates(line).anyMatch(day::matches))
                .distinct().limit(2).toList();
    }

    static Stream<String> displayablePassages(String content) {
        return content.lines().map(String::strip).flatMap(PublicSourceExcerpt::displayableParts);
    }

    private static Stream<String> displayableParts(String line) {
        return displayable(line) ? Stream.of(line) : sentences(line).filter(PublicSourceExcerpt::displayable);
    }

    private static boolean mentionsDate(String text, CalendarDay day) {
        return calendarDays(text).stream().anyMatch(day::matches);
    }

    private static Set<String> focusedTerms(Set<String> terms, String title, List<List<String>> sentencesByLine) {
        String normalizedTitle = Objects.toString(title, "").toLowerCase(Locale.ROOT);
        var sentences = sentencesByLine.stream().flatMap(List::stream).map(text -> text.toLowerCase(Locale.ROOT)).toList();
        // Shared topic words locate the document. Distinct mentions still help choose a specific sentence.
        var topic = terms.stream().filter(term -> term.length() >= 3 && normalizedTitle.contains(term))
                .filter(term -> sentences.stream().filter(text -> text.contains(term)).limit(2).count() == 2)
                .toList();
        return terms.stream().filter(term -> topic.stream().noneMatch(phrase -> phrase.contains(term)))
                .collect(Collectors.toSet());
    }

    private static List<PublicSourceExcerpt> scoreLine(String line, List<String> sentences, Set<String> terms) {
        var scored = sentences.stream().filter(PublicSourceExcerpt::displayable)
                .map(text -> new PublicSourceExcerpt(text, relevance(terms, text))).toList();
        // Keep scope and qualifications from a short original paragraph, but score its sentences independently.
        return displayable(line)
                ? List.of(new PublicSourceExcerpt(line, scored.stream().mapToInt(PublicSourceExcerpt::relevance).max().orElse(0)))
                : scored;
    }

    private static PublicSourceExcerpt prioritizeTime(PublicSourceExcerpt passage, Set<String> terms,
                                                      List<CalendarDay> requestedDays, int priority) {
        String text = passage.text();
        boolean asksDuration = requestedDays.isEmpty();
        boolean containsTime = asksDuration
                ? DURATION.matcher(text).find()
                : calendarDays(text).stream().anyMatch(day -> requestedDays.stream().anyMatch(query -> query.matches(day)));
        // The exact day is already a strong match. One additional term is enough for a brief follow-up.
        if (!containsTime || relevance(terms, text) < (asksDuration ? MIN_RELEVANCE : 1)) return passage;
        return new PublicSourceExcerpt(text, passage.relevance() + priority);
    }

    private static List<CalendarDay> calendarDays(String text) {
        return CALENDAR_DAY.matcher(text).results()
                .map(date -> new CalendarDay(date.group(1), Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3))))
                .toList();
    }

    private static Stream<CalendarDay> literalDates(String text) {
        return Stream.concat(calendarDays(text).stream(), ISO_DAY.matcher(text).results()
                .map(date -> new CalendarDay(date.group(1), Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3)))));
    }

    private record CalendarDay(String year, int month, int day) {
        boolean valid() {
            return day <= YearMonth.of(year == null ? 2000 : Integer.parseInt(year), month).lengthOfMonth();
        }

        boolean matches(CalendarDay other) {
            return month == other.month && day == other.day && (year == null || year.equals(other.year));
        }
    }

    private static Stream<String> sentences(String line) {
        // Keep each original line separate. A retrieved fragment may be cut off mid-sentence.
        BreakIterator boundaries = BreakIterator.getSentenceInstance(Locale.SIMPLIFIED_CHINESE);
        boundaries.setText(line);
        var sentences = new ArrayList<String>();
        for (int start = boundaries.first(), end = boundaries.next(); end != BreakIterator.DONE;
                start = end, end = boundaries.next()) {
            sentences.add(line.substring(start, end).strip());
        }
        return sentences.stream();
    }

    private static Optional<PublicSourceExcerpt> relatedPair(List<String> lines, List<List<PublicSourceExcerpt>> paragraphs,
                                                             int index, Set<String> terms, boolean comparison) {
        String earlier = lines.get(index - 1), later = lines.get(index);
        String pair = earlier + "\n" + later;
        if (pair.length() > MAX_LENGTH || !displayable(earlier) || !displayable(later)
                || LATIN_WORD.matcher(pair).results().limit(26).count() > 25) return Optional.empty();
        int earlierScore = paragraphs.get(index - 1).get(0).relevance();
        int laterScore = paragraphs.get(index).get(0).relevance();
        int best = Math.max(earlierScore, laterScore);
        if (best == 0 || !comparison && Math.min(earlierScore, laterScore) < MIN_RELEVANCE) return Optional.empty();

        String first = NUMBER.matcher(earlier).replaceAll("#"), second = NUMBER.matcher(later).replaceAll("#");
        int shared = sharedSuffix(first, second);
        // Parallel clauses may specify different limits for different groups. Keep their original labels.
        int firstLabel = first.length() - shared, secondLabel = second.length() - shared;
        if (shared < 16 || firstLabel < 2 || secondLabel < 2 || first.indexOf('#', firstLabel) < 0)
            return Optional.empty();
        if (!comparison && relevance(terms, first.substring(0, firstLabel))
                != relevance(terms, second.substring(0, secondLabel))) return Optional.empty();
        return Optional.of(new PublicSourceExcerpt(pair, best + 1));
    }

    private static int sharedSuffix(String first, String second) {
        int shared = 0;
        while (shared < Math.min(first.length(), second.length())
                && first.charAt(first.length() - shared - 1) == second.charAt(second.length() - shared - 1)) {
            shared++;
        }
        return shared;
    }

    private static boolean displayable(String text) {
        return SENTENCE_END.matcher(text).find() && displayableContent(text);
    }

    private static boolean displayableContent(String text) {
        return text.length() <= MAX_LENGTH && !UNSUITABLE.matcher(text).find()
                && !EDITOR_GUIDANCE.matcher(text).find()
                && LATIN_WORD.matcher(text).results().limit(26).count() <= 25;
    }

    private static int relevance(Set<String> terms, String passage) {
        String normalized = passage.toLowerCase(Locale.ROOT);
        return terms.stream().filter(normalized::contains).mapToInt(PublicSourceExcerpt::termWeight).sum();
    }

    private static int termWeight(String term) {
        return term.length() == 2 ? 1 : 3;
    }
}
