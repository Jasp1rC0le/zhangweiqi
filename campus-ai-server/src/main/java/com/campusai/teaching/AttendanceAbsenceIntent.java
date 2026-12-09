package com.campusai.teaching;

import java.util.regex.Pattern;

/** Numeric thresholds are taken from the question, independently of the model's choice of scope. */
final class AttendanceAbsenceIntent {
    private static final Pattern TOPIC = Pattern.compile("旷课|缺课|缺勤|缺席|旷了|缺了|翘课|翘了|逃课|逃了|没来上课|没去上课");
    private static final Pattern LEAVE = Pattern.compile("请假|请的假|病假|事假|公假");
    private static final String NUMBER = "[0-9]{1,5}|[一二两三四五六七八九十百零]+";
    private static final String COLLOQUIAL = "[旷缺翘逃]了";
    private static final Pattern HOURS = Pattern.compile(
            "(超过|大于|多于|超|>=|>|达到|至少|满|不低于|不少于|≥|"+COLLOQUIAL+")?([0-9]{1,5}|[一二两三四五六七八九十百零]+)(?:课时|学时)(及以上|以上|起)?");
    private static final Pattern RATIO = Pattern.compile(
            "(超过|大于|多于|超|>=|>|达到|至少|不低于|不少于|≥)?"
            +"(?:(?:课程|该课(?:程)?)?总课时(?:的)?)?(?:([0-9]{1,5})[/⁄]([0-9]{1,5})(?![0-9./])|("+NUMBER+")分之("+NUMBER+")|([0-9]{1,3}(?:\\.[0-9]{1,2})?)%)");
    private static final Pattern STRICT = Pattern.compile("超过|大于|多于|超|>");
    private static final Pattern ALTERNATIVE = Pattern.compile("或者|或|任一条件");

    private AttendanceAbsenceIntent() {}

    static boolean aboutAbsence(String question) {
        return TOPIC.matcher(question).find();
    }

    static boolean aboutLeave(String question) { return LEAVE.matcher(question).find(); }

    static String withoutRatio(String question) {
        return RATIO.matcher(question).replaceAll("");
    }

    static AttendanceRegisterService.AbsenceCriteria criteria(String question, boolean absenceContext) {
        if (!absenceContext && !aboutAbsence(question) && !aboutLeave(question)) return null;
        var ratio = RATIO.matcher(question);
        Integer numerator = null, denominator = null;
        boolean inclusiveRatio = false;
        if (ratio.find()) {
            inclusiveRatio = ratio.group(1) == null || !STRICT.matcher(ratio.group(1)).matches();
            if (ratio.group(6) != null) {
                var percentage = new java.math.BigDecimal(ratio.group(6));
                numerator = percentage.unscaledValue().intValueExact();
                denominator = 100 * (int)Math.pow(10, percentage.scale());
            } else if (ratio.group(2) != null) {
                numerator = number(ratio.group(2)); denominator = number(ratio.group(3));
            } else {
                numerator = number(ratio.group(5)); denominator = number(ratio.group(4));
            }
            // Reduce equivalent percentages/fractions before storing conversational conditions.
            int a = numerator, b = denominator;
            while (b != 0) { int remainder = a % b; a = b; b = remainder; }
            if (a > 0) { numerator /= a; denominator /= a; }
        }
        Integer minimum = null;
        var hours = HOURS.matcher(question);
        while (hours.find()) {
            String prefix = hours.group(1);
            if (prefix == null && hours.group(3) == null) continue;
            int value = number(hours.group(2));
            minimum = prefix != null && STRICT.matcher(prefix).matches() ? value + 1 : value;
            break;
        }
        if (minimum == null && denominator == null) return null;
        return new AttendanceRegisterService.AbsenceCriteria(minimum, denominator, ALTERNATIVE.matcher(question).find(), inclusiveRatio, numerator);
    }

    static int number(String value) {
        if (Character.isDigit(value.charAt(0))) return Integer.parseInt(value);
        int result = 0, digit = 0;
        for (char unit : value.toCharArray()) {
            if (unit == '百' || unit == '十') {
                result += (digit == 0 ? 1 : digit) * (unit == '百' ? 100 : 10);
                digit = 0;
            } else {
                digit = unit == '两' ? 2 : "零一二三四五六七八九".indexOf(unit);
            }
        }
        return result + digit;
    }
}
