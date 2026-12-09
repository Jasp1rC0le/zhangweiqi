package com.campusai.knowledge;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Pattern;

/** A standalone question about the school's published teaching week. */
public record AcademicWeekQuery(String date) {
    private static final String FULL_DATE = "20\\d{2}(?:年\\d{1,2}月\\d{1,2}[日号]|-\\d{1,2}-\\d{1,2})";
    private static final String RELATIVE = "今天|今日|昨天|昨日|明天|明日|现在|当前|目前|本周|这周|上周|下周|本学期|这学期";
    private static final String SCHOOL = "天津中德(?:应用技术大学)?|中德|我们学校|我们|本校|学校";
    private static final Pattern QUESTION = Pattern.compile(
            "(?:请问)?(?:按校历)?(?:(?<school>" + SCHOOL + ")(?:的)?)?"
                    + "(?<date>" + FULL_DATE + "|" + RELATIVE + ")?(?:是|到了?|在)?"
                    + "(?:第几(?:个)?(?:教学|学)?周(?:次)?|教学周(?:是)?第几周)(?:了)?(?:呢|呀|啊|吗)?");

    public static Optional<AcademicWeekQuery> parse(String question) {
        if (question == null || question.length() > 100) return Optional.empty();
        String text = Normalizer.normalize(question, Normalizer.Form.NFKC)
                .replaceAll("\\s+", "").replaceFirst("[?？！!。]+$", "");
        var match = QUESTION.matcher(text);
        if (!match.matches() || match.group("date") == null && match.group("school") == null
                && !text.contains("学周") && !text.contains("校历")) return Optional.empty();
        return Optional.of(new AcademicWeekQuery(match.group("date")));
    }

    public LocalDate resolve(LocalDate today) {
        if (date == null) return today;
        return switch (date) {
            case "上周" -> today.minusWeeks(1);
            case "下周" -> today.plusWeeks(1);
            case "昨天", "昨日" -> today.minusDays(1);
            case "明天", "明日" -> today.plusDays(1);
            default -> Character.isDigit(date.charAt(0)) ? explicitDate() : today;
        };
    }

    private LocalDate explicitDate() {
        String[] parts = date.split("[-年月日号]");
        return LocalDate.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
    }
}
