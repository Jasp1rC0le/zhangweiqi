package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Direct answers for the current graduate admission cycle, using only reviewed notice fields. */
final class GraduateExamSources {
    private static final String NATIONAL_URL = "https://yz.chsi.com.cn/yzwb/";
    private static final String ZHONGDE_URL = "https://kjc.tsguas.edu.cn/info/1096/1769.htm";
    private static final int REVIEWED_YEAR = 2027;
    private static final LocalDate EXAM_END = LocalDate.of(2026, 12, 20);
    private static final String LOCAL_ONLY = "不联网|别联网|只用站内资料";
    private static final Pattern LOCAL_REQUEST = Pattern.compile(LOCAL_ONLY);
    private static final Pattern QUESTION = Pattern.compile(
            "^(?:(?:请问|" + LOCAL_ONLY + ")[，,：:\\s]*)*"
                    + "(?<cycle>20\\d{2}\\s*(?:年度|年)?(?:\\s*12月)?|今年(?:12月)?|这次|本次)?\\s*"
                    + "(?<site>(?:天津)?中德(?:应用技术大学|应大)?\\s*1250(?:报考点)?|1250报考点)?\\s*"
                    + "(?:全国)?(?:考研|研考|硕士(?:研究生)?招生考试|研究生考试)\\s*"
                    + "(?<detail>[^，,。！!？?；;\\r\\n]+)[。！!？?]*$");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:(?:" + LOCAL_ONLY + ")[，,：:\\s]*)?(?<linked>那(?:么)?[，,、\\s]*)?"
                    + "(?:(?<year>20\\d{2}|下一届)\\s*(?:年度|年)?\\s*的?\\s*)?"
                    + "(?<detail>[^，,。！!？?；;\\r\\n]*?)(?<particle>[呢呀啊])?[。！!？?]*$");
    private static final String ASK_DATE = "(?:时间|日期|哪天|几号|何时|什么时候)";
    private static final Field EXAM = field("(?:初试|笔试|考试)?" + ASK_DATE + "(?:考(?:试)?|举行)?", "初试日期", "初试哪天");
    private static final Field SESSIONS = field("(?:初试|笔试)(?:具体时间|科目时间|各科时间|时段|科目安排)", "初试时段", "初试科目时间");
    private static final Field TICKET = field("准考证(?:打印|下载)?" + ASK_DATE + "(?:打印|下载|开通)?"
                    + "|准考证(?:怎么|如何|在哪)(?:打印|下载)"
                    + "|准考证(?:现在|今天|[0-9]{1,2}月[0-9]{1,2}[日号])?(?:(?:能|可以)(?:下载|打印)(?:了)?吗|(?:下载|打印)开放了吗|开(?:通)?了吗)",
                    "准考证下载", "准考证什么时候下载");
    private static final Field REGISTRATION = field("报名(?:时间|截止(?:时间|日期)?|什么时候截止|结束了吗|还能报名吗|还能补报吗)"
                    + "|(?:现在)?还(?:能|可以)(?:报名|补报)吗", "报名状态", "报名时间");
    private static final Field REVIEW = field("(?:我的)?(?:报名)?审核(?:怎么查|在哪看|结果怎么查|结果在哪看|通过了吗)",
            "报名审核", "报名审核怎么查");
    private static final Field VENUE = field("(?:我的)?(?:考点|考场|考试地点)(?:在哪(?:里)?|是哪里|怎么查|什么时候能查)",
            "本人考试安排", "考场在哪");
    private static final Field SEAT = field("(?:考试)?(?:考场)?座位号(?:什么时候查|哪天查|几号查|怎么查|在哪查|查询时间)",
            "座位号", "座位号怎么查");
    private static final List<Field> FIELDS = List.of(EXAM, SESSIONS, TICKET, REGISTRATION, REVIEW, VENUE, SEAT);

    private GraduateExamSources() {}

    private record Field(Pattern pattern, String label, String question) {}

    private record Request(int year, boolean site, Field field, boolean localOnly) {
        String question() {
            return (localOnly ? "不联网，" : "") + year + "年" + (site ? "中德1250" : "") + "考研" + field.question();
        }
    }

    private static Field field(String pattern, String label, String question) {
        return new Field(Pattern.compile(pattern), label + " · ", question);
    }

    static Optional<CampusSourcesReply> answer(String question, LocalDate today,
                                                Function<String, List<KnowledgeSearchResult>> search) {
        var request = request(question, today);
        if (request == null || request.year() != REVIEWED_YEAR) return Optional.empty();
        var field = request.field();
        if (field == SEAT) return zhongdeSeat(search);
        return sources(search, "2027考研初试日期 准考证 报名审核 研招网", NATIONAL_URL).stream()
                .flatMap(source -> source.getContent().lines().map(String::strip)
                        .filter(line -> line.startsWith(field.label()) && line.length() > field.label().length())
                        .map(line -> CampusSourcesReply.noticeHandoff(
                                "2027年全国硕士研考。" + line.substring(field.label().length()),
                                List.of(source), List.of())))
                .findFirst();
    }

    static Optional<String> followUpQuestion(String question, List<AiMessage> history, LocalDate today) {
        if (question.length() > 120 || !FOLLOW_UP.matcher(question.strip()).matches()) return Optional.empty();
        Request context = null;
        for (int index = 0; index < history.size(); index++) {
            var message = history.get(index);
            if (!"user".equals(message.getRole())) continue;
            // Only the user's completed turns establish the topic. Assistant prose may contain older dates.
            if (index + 1 >= history.size() || !"assistant".equals(history.get(index + 1).getRole())
                    || history.get(index + 1).getId() == null) {
                context = null;
                continue;
            }
            String text = message.getContent();
            var explicit = request(text, today);
            context = explicit != null ? explicit : followUp(text, context);
        }
        return Optional.ofNullable(followUp(question, context)).map(Request::question);
    }

    private static Request request(String text, LocalDate today) {
        if (text == null || text.length() > 120) return null;
        var match = QUESTION.matcher(text.strip());
        if (!match.matches()) return null;
        String cycle = match.group("cycle");
        boolean explicit = cycle != null && Character.isDigit(cycle.charAt(0));
        if (!explicit && (today.getYear() != EXAM_END.getYear() || today.isAfter(EXAM_END))) return null;
        int year = explicit ? Integer.parseInt(cycle.substring(0, 4)) + (cycle.endsWith("12月") ? 1 : 0) : REVIEWED_YEAR;
        boolean site = match.group("site") != null;
        var field = matchingField(match.group("detail").strip());
        return field == null || field == SEAT && !site ? null : new Request(year, site, field, LOCAL_REQUEST.matcher(text).find());
    }

    private static Request followUp(String text, Request previous) {
        if (previous == null || text == null || text.length() > 120) return null;
        var match = FOLLOW_UP.matcher(text.strip());
        if (!match.matches()) return null;
        String yearText = match.group("year");
        String detail = match.group("detail").strip();
        if (detail.isEmpty() && (yearText == null || match.group("linked") == null && match.group("particle") == null)) return null;
        int year = yearText == null ? previous.year()
                : "下一届".equals(yearText) ? previous.year() + 1 : Integer.parseInt(yearText);
        var field = switch (detail) {
            case "" -> previous.field();
            case "初试", "笔试" -> EXAM;
            case "准考证", "准考证下载", "准考证打印", "打印时间" -> TICKET;
            case "报名", "网报" -> REGISTRATION;
            case "审核", "报名审核", "审核结果" -> REVIEW;
            case "考点", "考场", "我的考场", "考试地点" -> VENUE;
            case "座位号", "考场座位号" -> SEAT;
            default -> matchingField(detail);
        };
        if (year > 2099 || field == null || field == SEAT && !previous.site()) return null;
        return new Request(year, previous.site(), field, previous.localOnly() || LOCAL_REQUEST.matcher(text).find());
    }

    private static Field matchingField(String detail) {
        return FIELDS.stream().filter(field -> field.pattern().matcher(detail).matches()).findFirst().orElse(null);
    }

    private static Optional<CampusSourcesReply> zhongdeSeat(Function<String, List<KnowledgeSearchResult>> search) {
        return sources(search, "2027研考 中德1250报考点 考场座位号", ZHONGDE_URL).stream()
                .filter(source -> source.getContent().contains("考前3天可登录天津招考资讯网"))
                .findFirst().map(source -> CampusSourcesReply.noticeHandoff(
                        "中德1250报考点公告安排在考前3天到天津招考资讯网查询座位号。考试地点请查看本人准考证及报考点通知。",
                        List.of(source), List.of()));
    }

    private static List<KnowledgeSearchResult> sources(Function<String, List<KnowledgeSearchResult>> search,
                                                        String query, String sourceUrl) {
        return search.apply(query).stream().filter(source -> sourceUrl.equals(source.getSourceUrl()))
                .filter(CampusSourcesReply::canCite)
                .filter(CampusSourcesReply::hasPublishedBody)
                .filter(CampusSourcesReply::isCurrentlyReviewed)
                .filter(source -> source.getTitle() != null && source.getTitle().startsWith("2027"))
                .toList();
    }
}
