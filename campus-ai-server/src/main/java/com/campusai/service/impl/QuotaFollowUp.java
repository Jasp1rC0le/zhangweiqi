package com.campusai.service.impl;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

final class QuotaFollowUp {
    private static final Pattern LINKED_QUESTION = Pattern.compile("^(?:那|所以|刚才)");
    private static final Pattern BRIEF_DATE = Pattern.compile(
            "^(?:那(?:么)?[，、 ]*)?(?:几号|哪天|什么时候)(?:开始|结束|考试|上课)?[呢呀啊吗]?[？?。]*$");
    private static final Pattern BRIEF_OFFICE = Pattern.compile(
            "^(?:那(?:么)?[，、 ]*)?(?:去哪里?|在哪(?:里|儿)?|找谁)(?:办(?:理)?|申请|交材料)?[呢呀啊吗]?[？?。]*$");
    private static final Pattern DATE_RESPONSIBILITY = Pattern.compile(
            "^(?:那(?:么)?[，, ]*)?(?:这(?:个|一步|一项|件事|条安排))[，, ]*(?:是)?"
                    + "(?:谁(?:来)?(?:负责|办理?|做)(?:的)?|学生(?:来)?(?:负责|办理?|做)(?:的)?[吗么])[呢呀啊]?[？?。]*$");
    private static final Pattern UNSUPPORTED_MARKUP = Pattern.compile("[`<]|(?m)^(?:[ \\t]*~~~| {4,}\\S|\\t\\S)");
    private static final Pattern INLINE_LINK = Pattern.compile("!?\\[[^\\[\\]\\r\\n]*\\]\\([^\\s()\\r\\n]*\\)");
    private static final Pattern RAW_URL = Pattern.compile("https?://\\S+");
    private static final Pattern CITATION = Pattern.compile("\\[(资料|网络)\\h*([1-5])\\h*\\]");

    private QuotaFollowUp() {}

    static boolean refersBack(String question) {
        return LINKED_QUESTION.matcher(question).find()
                || BRIEF_DATE.matcher(question).matches() || BRIEF_OFFICE.matcher(question).matches();
    }

    static boolean carriesCourseExamSubject(String question, String precedingQuestion) {
        return BRIEF_DATE.matcher(question).matches() && CourseExamSources.isCalendarQuestion(precedingQuestion)
                || BRIEF_OFFICE.matcher(question).matches() && precedingQuestion.contains("缓考");
    }

    static boolean asksResponsibilityForPreviousArrangement(String question) {
        return DATE_RESPONSIBILITY.matcher(question).matches();
    }

    static List<Integer> citedIndexes(String reply) {
        return citedIndexes(reply, "资料");
    }

    static List<Integer> citedWebIndexes(String reply) {
        return citedIndexes(reply, "网络");
    }

    static String citedProse(String reply) {
        if (reply == null || reply.length() > 24_000 || UNSUPPORTED_MARKUP.matcher(reply).find()) return "";
        String prose = RAW_URL.matcher(INLINE_LINK.matcher(reply).replaceAll(" ")).replaceAll(" ");
        return prose.contains("](") ? "" : prose;
    }

    private static List<Integer> citedIndexes(String reply, String kind) {
        String prose = citedProse(reply);
        var indexes = new LinkedHashSet<Integer>();
        var matcher = CITATION.matcher(prose);
        while (matcher.find()) {
            if (!kind.equals(matcher.group(1))) continue;
            int from = matcher.start(), end = matcher.end();
            if (from > 0 && "!\\[“‘\"'".indexOf(prose.charAt(from - 1)) >= 0) continue;
            if (end < prose.length() && (prose.charAt(end) == ':'
                    || prose.charAt(end) == '[' && !CITATION.matcher(prose).region(end, prose.length()).lookingAt())) continue;
            indexes.add(Integer.parseInt(matcher.group(2)));
        }
        return List.copyOf(indexes);
    }
}
