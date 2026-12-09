package com.campusai.timetable;

import java.text.Normalizer;
import java.util.Objects;
import java.util.regex.Pattern;

/** Class labels only. Equivalent text still requires one unique active class in the school catalog. */
public final class AcademicClassNames {
    private AcademicClassNames() {}
    private static final Pattern GROUP = Pattern.compile("^(.*?)([0-9]{1,2}|[一二三四五六七八九十]{1,3})班$");
    private static final Pattern YEAR = Pattern.compile("^(20[0-9]{2}|[0-9]{2})(?:级)?(.+)$");
    private static final Pattern LEVEL = Pattern.compile("\\((本科|本|专科|专)\\)");
    private record Parts(String major, int group, Integer year, String level) {}

    private static String normalized(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFKC).codePoints()
                .filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c))
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    static boolean sameMeaning(String first, String second) {
        String a = normalized(first), b = normalized(second);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        Parts left = parts(a), right = parts(b);
        return left != null && right != null && left.major.equals(right.major) && left.group == right.group
                && (left.year == null || right.year == null || Objects.equals(left.year, right.year))
                && (left.level == null || right.level == null || left.level.equals(right.level));
    }

    public static String majorName(String className) {
        Parts parsed = parts(normalized(className));
        if (parsed == null) return "";
        return parsed.major + (parsed.level == null ? "" : "（" + (parsed.level.equals("本") ? "本科" : "专科") + "）");
    }

    private static Parts parts(String value) {
        var group = GROUP.matcher(value);
        if (!group.matches()) return null;
        String major = group.group(1);
        int number = groupNumber(group.group(2));
        if (number < 1 || number > 99 || major.isEmpty() || Character.isDigit(major.charAt(major.length() - 1))) return null;
        Integer year = null;
        var cohort = YEAR.matcher(major);
        if (cohort.matches()) {
            year = Integer.parseInt(cohort.group(1)) % 100;
            major = cohort.group(2);
        }
        String level = null;
        var degree = LEVEL.matcher(major);
        if (degree.find()) {
            level = degree.group(1).startsWith("本") ? "本" : "专";
            major = degree.replaceFirst("");
            if (LEVEL.matcher(major).find()) return null;
        }
        if (major.isEmpty() || major.codePoints().noneMatch(Character::isLetter)) return null;
        return new Parts(major, number, year, level);
    }

    private static int groupNumber(String value) {
        if (value.matches("[0-9]{1,2}")) return Integer.parseInt(value);
        String digits = "一二三四五六七八九";
        if (value.length() == 1) return value.equals("十") ? 10 : digits.indexOf(value) + 1;
        if (!value.matches("[一二三四五六七八九]?十[一二三四五六七八九]?")) return -1;
        int split = value.indexOf('十');
        int tens = split == 0 ? 1 : digits.indexOf(value.charAt(0)) + 1;
        int units = split == value.length() - 1 ? 0 : digits.indexOf(value.charAt(split + 1)) + 1;
        return tens * 10 + units;
    }
}
