package com.campusai.teaching;

import com.campusai.teaching.AttendanceAnswerService.Period;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.regex.Pattern;

/** Resolves only explicit time expressions when the semantic planner is unavailable. */
final class AttendanceReadPeriod {
    private static final String SEMESTER = "20\\d{2}[-—–至]20\\d{2}(?:学年)?(?:[·・])?第?[一二12]学期";
    private static final String TERM = "本学期|这(?:个|一)?学期|当前学期|整个学期|上(?:个|一(?:个)?)?学期|最近(?:一个|的)?学期";
    private static final Pattern ISO_DAY = Pattern.compile("(20\\d{2})[-/](\\d{1,2})[-/](\\d{1,2})(?!\\d)");
    private static final Pattern MONTH_DAY = Pattern.compile("(?:(20\\d{2})年)?(\\d{1,2})月(\\d{1,2})[日号]?(?!\\d)");
    private static final Pattern CALENDAR_MONTH = Pattern.compile("(?:(20\\d{2})年)?(\\d{1,2})月(?!\\d)");
    private static final Pattern WEEK = Pattern.compile(
            "([本这上下])(?:周|星期|礼拜)([一二三四五六日天])?|(?:周|星期|礼拜)([一二三四五六日天])");
    private static final String MONTH = "[本上下](?:个)?月|这个月";
    private static final String DAY = "今[天日儿]|明[天日儿]|昨天|昨日|前天|后天";
    private static final Pattern DATE = Pattern.compile(String.join("|", SEMESTER, TERM,
            ISO_DAY.pattern(), MONTH_DAY.pattern(), CALENDAR_MONTH.pattern(), WEEK.pattern(), MONTH, DAY));
    private static final String CUTOFF_PREFIX = "(?:截至|截止(?:到|至)?|(?:只)?(?:算|统计)到)";
    private static final Pattern CUTOFF = Pattern.compile(CUTOFF_PREFIX + "(?<day>" + DATE.pattern() + ")(?:为止)?");
    private static final Pattern CUTOFF_WORD = Pattern.compile(CUTOFF_PREFIX);
    private static final Pattern RANGE_SEPARATOR = Pattern.compile("到|至|[-—–－~～]");
    private static final Pattern PARTIAL_END = Pattern.compile("^(?:到|至|[-—–－~～、和或])\\d");

    private AttendanceReadPeriod() {}

    static String withoutDates(String text) {
        return DATE.matcher(text).replaceAll("");
    }

    record Cutoff(LocalDate day, String remainingText) {}

    static String withoutCutoff(String text) {
        return CUTOFF.matcher(text).replaceAll("");
    }

    static Cutoff cutoff(String text, LocalDate today) {
        var match = CUTOFF.matcher(text);
        if (!match.find()) {
            if (CUTOFF_WORD.matcher(text).find()) throw invalid();
            return null;
        }
        String raw = match.group("day");
        String remaining = text.substring(0, match.start()) + text.substring(match.end());
        if (CUTOFF_WORD.matcher(remaining).find()) throw invalid();
        Period resolved = explicit(raw, today);
        if (resolved == null || resolved.to() == null) throw invalid();
        return new Cutoff(resolved.to(), remaining);
    }

    static boolean isDateChoice(String text) {
        var date = DATE.matcher(text);
        return date.lookingAt() && text.substring(date.end()).matches("[呢吗]?");
    }

    static Period explicit(String text, LocalDate today) {
        var matcher = DATE.matcher(text);
        if (!matcher.find()) return null;
        try {
            var first = period(matcher.group(), today, null);
            int end = matcher.end();
            if (!matcher.find()) {
                if (PARTIAL_END.matcher(text.substring(end)).find()) throw invalid();
                return first;
            }
            int start = matcher.start();
            if (first.from() == null || !RANGE_SEPARATOR.matcher(text.substring(end, start)).matches()) throw invalid();
            var second = period(matcher.group(), today, first.from());
            int secondEnd = matcher.end();
            if (matcher.find() || PARTIAL_END.matcher(text.substring(secondEnd)).find() || second.to() == null
                    || second.to().isBefore(first.from()) || second.to().isAfter(first.from().plusDays(365))) {
                throw invalid();
            }
            return new Period(first.from(), second.to(), "");
        } catch (DateTimeException failure) {
            throw invalid();
        }
    }

    private static Period period(String token, LocalDate today, LocalDate rangeStart) {
        var iso = ISO_DAY.matcher(token);
        if (iso.matches()) return day(LocalDate.of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)), Integer.parseInt(iso.group(3))));
        var monthDay = MONTH_DAY.matcher(token);
        if (monthDay.matches()) {
            int month = Integer.parseInt(monthDay.group(2));
            return day(LocalDate.of(year(monthDay.group(1), month, today, rangeStart),
                    month, Integer.parseInt(monthDay.group(3))));
        }
        var calendarMonth = CALENDAR_MONTH.matcher(token);
        if (calendarMonth.matches()) {
            int month = Integer.parseInt(calendarMonth.group(2));
            var selected = YearMonth.of(year(calendarMonth.group(1), month, today, rangeStart), month);
            return new Period(selected.atDay(1), selected.atEndOfMonth(), "");
        }
        if (token.endsWith("学期")) {
            String semester = Character.isDigit(token.charAt(0)) ? token : switch (token.charAt(0)) {
                case '上' -> "PREVIOUS";
                case '最' -> "RECENT";
                default -> "CURRENT";
            };
            return new Period(null, null, semester);
        }
        var week = WEEK.matcher(token);
        if (week.matches()) {
            boolean inherited = week.group(1) == null && rangeStart != null;
            var anchor = inherited ? rangeStart : today;
            var monday = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(offset(token));
            String weekday = week.group(2) == null ? week.group(3) : week.group(2);
            if (weekday == null) return new Period(monday, monday.plusDays(6), "");
            int index = "一二三四五六日天".indexOf(weekday);
            var selected = monday.plusDays(Math.min(index, 6));
            return day(inherited && selected.isBefore(rangeStart) ? selected.plusWeeks(1) : selected);
        }
        if (token.endsWith("月")) {
            var month = YearMonth.from(today).plusMonths(offset(token));
            return new Period(month.atDay(1), month.atEndOfMonth(), "");
        }
        return day(today.plusDays(switch (token.charAt(0)) {
            case '前' -> -2;
            case '昨' -> -1;
            case '明' -> 1;
            case '后' -> 2;
            default -> 0;
        }));
    }

    private static int year(String explicit, int month, LocalDate today, LocalDate rangeStart) {
        if (explicit != null) return Integer.parseInt(explicit);
        if (rangeStart == null) return today.getYear();
        // An abbreviated endpoint belongs to the first date's year; a lower month crosses New Year.
        return rangeStart.getYear() + (month < rangeStart.getMonthValue() ? 1 : 0);
    }

    private static int offset(String token) {
        return token.startsWith("上") ? -1 : token.startsWith("下") ? 1 : 0;
    }

    private static Period day(LocalDate day) {
        return new Period(day, day, "");
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "这个日期范围暂时无法确认，请说出完整日期或一个学期。");
    }
}
