package com.campusai.search;

import com.campusai.search.model.WebSearchResult;

import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Optional;
import java.util.regex.Pattern;

/** Actual release times come from the matching national CET announcement. */
final class CetScoreNotice {
    private static final Pattern TITLE = Pattern.compile("成绩查询(?:有关)?(?:安排|通知|公告)|开通成绩查询");
    private static final String SECTION = "(?m)^\\h*(?:[一二三四五六七八九十0-9]+[、.]\\h*)?";
    private static final String DATE = "(?:(?<year>20\\d{2})\\h*年\\h*)?(?<month>\\d{1,2})\\h*月\\h*(?<day>\\d{1,2})\\h*[日号]"
            + "(?:\\h*\\([^()\\r\\n]{1,12}\\))?";
    private static final String CLOCK = "(?:\\h*(?<part>上午|中午|下午|晚上)?\\h*(?<hour>\\d{1,2})"
            + "(?:[:：](?<colon>\\d{2})|[时点](?:(?<minute>\\d{1,2})分)?))?";
    private static final Pattern SCORES = Pattern.compile(SECTION + "(?:开通时间|查询时间|成绩发布时间)\\h*[:：]?\\s*" + DATE + CLOCK);
    private static final Pattern REPORTS = Pattern.compile(SECTION + "电子成绩报告单\\h*[:：]?\\s*"
            + "(?:考生可(?:于|从)|自|从)?\\h*" + DATE + CLOCK);

    record Time(LocalDate date, LocalTime clock) {}
    record Release(WebSearchResult source, Time scores, Time reports) {}

    private CetScoreNotice() {}

    static boolean matches(String title) {
        return title != null && PublicWebQueryPlanner.isCetTopic(title) && TITLE.matcher(title).find();
    }

    static Optional<Release> parse(OfficialWebArticleReader.Article article, String url,
                                   PublicWebQueryPlanner.CetPeriod period, LocalDate today) {
        if (!matches(article.title()) || !period.matches(article.title(), article.text())) return Optional.empty();
        try {
            LocalDate published = LocalDate.parse(article.publishedDate());
            if (published.isAfter(today)) return Optional.empty();
            String text = Normalizer.normalize(article.text(), Normalizer.Form.NFKC);
            LocalDate firstExamMonth = LocalDate.of(Integer.parseInt(period.year()),
                    period.half().equals("下半年") ? 12 : 6, 1);
            Time scores = time(SCORES, text, published);
            if (scores == null || scores.date().isBefore(firstExamMonth)) return Optional.empty();
            Time reports = time(REPORTS, text, scores.date());
            var source = new WebSearchResult(article.title(), url, "", article.publishedDate(), WebSearchResult.Evidence.OFFICIAL_ARTICLE);
            return Optional.of(new Release(source, scores, reports));
        } catch (DateTimeException invalid) {
            return Optional.empty();
        }
    }

    private static Time time(Pattern section, String text, LocalDate onOrAfter) {
        var match = section.matcher(text);
        if (!match.find()) return null;
        String year = match.group("year"), minute = match.group("colon");
        LocalDate date = LocalDate.of(year == null ? onOrAfter.getYear() : Integer.parseInt(year),
                Integer.parseInt(match.group("month")), Integer.parseInt(match.group("day")));
        if (date.isBefore(onOrAfter)) {
            if (year == null && onOrAfter.getMonthValue() == 12 && date.getMonthValue() == 1) date = date.plusYears(1);
            else return null;
        }
        String hour = match.group("hour");
        if (hour == null) return new Time(date, null);
        String part = match.group("part");
        int clockHour = Integer.parseInt(hour);
        if (("下午".equals(part) || "晚上".equals(part)) && clockHour < 12) clockHour += 12;
        if (minute == null) minute = match.group("minute");
        return new Time(date, LocalTime.of(clockHour, minute == null ? 0 : Integer.parseInt(minute)));
    }
}
