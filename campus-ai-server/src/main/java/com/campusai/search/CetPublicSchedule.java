package com.campusai.search;

import com.campusai.search.model.WebSearchResult;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

/** Versioned public CET dates. Other exam cycles continue through the official-source search. */
public final class CetPublicSchedule {
    private static final PublicWebQueryPlanner.CetPeriod EDITION = new PublicWebQueryPlanner.CetPeriod("2026", "下半年");
    private static final LocalDateTime PUBLISHED = LocalDate.of(2026, 9, 2).atStartOfDay();
    private static final LocalDateTime SCHOOL_PUBLISHED = LocalDateTime.of(2026, 9, 9, 16, 28);
    private static final LocalDateTime SCHOOL_REGISTRATION_START = LocalDateTime.of(2026, 9, 18, 12, 0);
    private static final LocalDateTime SCHOOL_REGISTRATION_END = LocalDateTime.of(2026, 9, 28, 17, 0);
    private static final LocalDateTime WRITTEN_TICKET = LocalDateTime.of(2026, 12, 1, 9, 0);
    private static final LocalDateTime ORAL_TICKET = LocalDateTime.of(2026, 11, 17, 9, 0);
    private static final LocalDate WRITTEN_DAY = LocalDate.of(2026, 12, 12);
    private static final LocalDateTime WRITTEN_END = WRITTEN_DAY.atTime(17, 25);
    private static final LocalDate SCORE_PLAN_END = LocalDate.of(2027, 2, 28);
    private static final LocalDate ORAL_FOUR_DAY = LocalDate.of(2026, 11, 21);
    private static final LocalDate ORAL_SIX_DAY = LocalDate.of(2026, 11, 22);
    private static final WebSearchResult NATIONAL = source("教育部教育考试院 · 2026年下半年四六级考试公告",
            "https://www.neea.edu.cn/html1/report/2609/1-1.htm", "2026-09-02");
    private static final WebSearchResult SCHOOL = source("天津中德应用技术大学教务处 · 本期四六级通知",
            "https://jwc.tsguas.edu.cn/info/1887/5350.htm", "2026-09-09");
    private static final WebSearchResult WRITTEN_RULES = source("教育部教育考试院 · 本期笔试考生须知",
            "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=261.1", "");
    private static final WebSearchResult ORAL_RULES = source("教育部教育考试院 · 本期口试考生须知",
            "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET-SET.pdf?v=262.2", "");
    private static final WebSearchResult PORTAL = new WebSearchResult("全国大学英语四、六级考试官方报名网",
            "https://cet-bm.neea.edu.cn/", "", "", WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    private static final WebSearchResult SCORE_PORTAL = new WebSearchResult("中国教育考试网 · 四六级成绩查询",
            "https://cjcx.neea.edu.cn/xhtml1/folder/21033/653-1.htm", "", "", WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    private static final WebSearchResult REPORT_PORTAL = new WebSearchResult("中国教育考试网 · 四六级电子成绩报告单下载",
            "https://cjcx.neea.edu.cn/html1/folder/21094/9512-1.htm", "", "", WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA);
    private static final DateTimeFormatter FULL_DATE = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日", Locale.CHINA);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA);
    private static final Pattern TICKET = Pattern.compile("准考证|打印|下载");
    private static final Pattern VENUE = Pattern.compile("考场|考点|座位|考试地点|在哪(?:里|儿)?考");
    private static final Pattern REGISTRATION = Pattern.compile("报名|报考|缴费");
    private static final Pattern TIMING = Pattern.compile("几号|几点|哪[天日]|何时|什么时候|啥时候|时间|日期|安排|开考");
    private static final Pattern LEVEL = Pattern.compile("[四六46]级|CET(?:-?SET)?[46]", Pattern.CASE_INSENSITIVE);
    private static final Pattern ORAL = Pattern.compile("口试|口语|CET-?SET", Pattern.CASE_INSENSITIVE);
    private static final Pattern CET_ABBREVIATION = Pattern.compile("(?<![A-Z0-9])CET(?:-?SET)?(?![A-Z0-9])", Pattern.CASE_INSENSITIVE);
    private static final String REPORT_NAME = "电子成绩报告单|电子成绩单|成绩报告单|成绩单|电子报告单";
    private static final Pattern REPORT = Pattern.compile(REPORT_NAME);
    private static final Pattern SCORE = Pattern.compile("查分|出分|出成绩|(?:公布|发布)成绩|成绩(?![单报]).{0,8}"
            + "(?:查询|能查|可查|何时|什么时候|啥时候|几号|哪天|几点|公布|发布|时间|入口|在哪|怎么查)");
    private static final Pattern PRIVATE_RESULTS = Pattern.compile("(?:学校系统|教务系统|数据库).{0,18}(?:成绩|分数)");
    private static final Pattern REGION = Pattern.compile("北京|天津|上海|重庆|河北|山西|内蒙古|辽宁|吉林|黑龙江|江苏|浙江|安徽|福建|江西|山东|"
            + "河南|湖北|湖南|广东|广西|海南|四川|贵州|云南|西藏|陕西|甘肃|青海|宁夏|新疆|香港|澳门|台湾");
    private static final Pattern UNSUPPORTED = Pattern.compile("考研|高考|期末|期中|补考|专升本|专四|专八|教资|教师资格|[国省市]考|公务员|"
            + "雅思|托福|驾照|普通话|计算机|分数线|多少分|几分|及格|合格|成绩核查|成绩复核|复核|成绩异议|缺考|违纪|违规|0分|零分|"
            + "作文|听力|耳机|试音|考纲|题型|复习|入场|进(?:入)?考场|迟到|文具|怎么带|带什么|能带|"
            + "身份证|准考证号|手机号|学号|密码|验证码|[0-9]{8,}|资格|报名成功了?吗|报名结果|是否已报|退费|报名费|"
            + "外校|别的学校|其他学校|境外|https?://|[\\w.+-]+@[\\w.-]+", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:那|那么|那个|然后|再问下)?(?:我(?:的)?|这次|这场|本次)?(?:[四六46]级|四六级|笔试|口试|口语(?:考试)?){0,2}"
                    + "(?:(?:准考证|考场|考点|座位(?:号)?|考试地点|报名|报考|缴费|考试|开考)(?:在哪(?:里|儿)?(?:看|查|考|打印|下载)?|"
                    + "哪[天日]|几号|几点|时间|何时|什么时候|怎么(?:看|查|打印|下载|报名)|截止(?:了)?|现在(?:能|可以)(?:看|查|打印|下载)?|还能(?:报|打印|下载))?"
                    + "|(?:现在|今天|还能|还可以|能|可以){0,3}(?:打印|下载|报名)(?:准考证)?|在哪(?:里|儿)?(?:看|查|考|打印|下载))?(?:了|了吗|吗|呢|么)?$");
    private static final Pattern RESULT_FOLLOW_UP = Pattern.compile(
            "^(?:那|那么|那个|然后|再问下)?(?:我(?:的)?|这次|这场|本次)?(?:[四六46]级|四六级|笔试|口试|口语(?:考试)?){0,2}"
                    + "(?:成绩|查分|出分|出成绩|" + REPORT_NAME + ")"
                    + "(?:(?:何时|什么时候|啥时候|哪天|几号|几点|现在)(?:能|可以|才)?(?:查|看|下载|公布|发|出来?|出分)?"
                    + "|在哪(?:里|儿)?(?:查|看|下载|打印)?|怎么(?:查|看|下载|打印)|入口|公布|出来?|发布|开放)?(?:了|了吗|吗|呢|么)?$");

    private enum Topic { EXAM, TICKET, VENUE, REGISTRATION, SCORE, REPORT }
    private enum Session { WRITTEN, ORAL, BOTH }
    private enum Scope { ACCOUNT, ZHONGDE, NATIONAL, REGIONAL }
    private record Request(PublicWebQueryPlanner.CetPeriod period, Session session, String level,
                           EnumSet<Topic> topics, Scope scope) {}
    public record Asked(String text, LocalDate date) {}
    public record Reply(String text, List<WebSearchResult> sources) {}

    private CetPublicSchedule() {}

    static WebSearchResult schoolNotice() { return SCHOOL; }

    static WebSearchResult registrationPortal() { return PORTAL; }

    public static boolean isExplicitRequest(String question) {
        String text = compact(question);
        return supported(text) && cetMention(text) && !topics(text).isEmpty();
    }

    public static boolean asksAboutResults(String question) {
        String text = compact(question);
        return supported(text) && (SCORE.matcher(text).find() || REPORT.matcher(text).find());
    }

    public static Optional<Reply> answer(String question, List<Asked> history, LocalDateTime now, BooleanSupplier schoolAccount) {
        return answer(question, history, now, schoolAccount, null, false);
    }

    public static Optional<Reply> answer(String question, List<Asked> history, LocalDateTime now, BooleanSupplier schoolAccount,
                                         OfficialWebResearchService research, boolean refreshResults) {
        String text = compact(question);
        if (!supported(text) || (!isExplicitRequest(text) && !shortFollowUp(text))) return Optional.empty();
        Request prior = null;
        for (int i = Math.max(0, history.size() - 8); i < history.size(); i++) {
            var item = history.get(i);
            String previous = compact(item.text());
            if (i == history.size() - 1 && previous.equals(text)) break;
            prior = parseTurn(previous, prior, item.date() == null ? now.toLocalDate() : item.date());
        }
        Request request = parseTurn(text, prior, now.toLocalDate());
        if (request == null) return Optional.empty();
        boolean currentEdition = EDITION.equals(request.period());
        boolean resultOnly = resultOnly(request.topics());
        if (currentEdition ? now.isBefore(PUBLISHED) : !resultOnly) return Optional.empty();
        if (request.scope() == Scope.REGIONAL && request.topics().contains(Topic.REGISTRATION)) return Optional.empty();
        boolean useSchool = !resultOnly && !now.isBefore(SCHOOL_PUBLISHED) && (request.scope() == Scope.ZHONGDE
                || request.scope() == Scope.ACCOUNT && schoolAccount.getAsBoolean());
        var release = research != null && hasResults(request.topics())
                && (refreshResults || !currentEdition || !now.isBefore(WRITTEN_END))
                ? research.findCetScoreNotice(request.period(), now.toLocalDate()).orElse(null) : null;
        return Optional.of(reply(request, now, useSchool, release));
    }

    private static Request parseTurn(String text, Request prior, LocalDate today) {
        if (!supported(text)) return null;
        boolean direct = cetMention(text);
        boolean back = prior != null && shortFollowUp(text) && (!direct || text.startsWith("那") || text.endsWith("呢"));
        if (!direct && !back) return null;
        if (!direct && CetAdmissionNotice.changesCycle(text)) return null;
        var period = back && !CetAdmissionNotice.changesCycle(text) ? prior.period()
                : PublicWebQueryPlanner.cetCycle(text.replaceFirst("^那(?:么)?", ""), today);
        var topics = topics(text);
        if (topics.isEmpty() && back && RESULT_FOLLOW_UP.matcher(text).matches()) topics.add(Topic.SCORE);
        if (topics.isEmpty() && back) topics = prior.topics();
        if (period != null && resultOnly(topics) && !back && !CetAdmissionNotice.changesCycle(text) && today.getMonthValue() < 6) {
            // Before the next June sitting, an unqualified result question refers to the preceding December cycle.
            period = new PublicWebQueryPlanner.CetPeriod(Integer.toString(today.getYear() - 1), "下半年");
        }
        if (period == null || topics.isEmpty()) return null;
        boolean oral = ORAL.matcher(text).find(), written = text.contains("笔试");
        Session session = oral && written ? Session.BOTH : oral ? Session.ORAL : written ? Session.WRITTEN
                : back ? prior.session() : Session.WRITTEN;
        String level = LEVEL.matcher(text).find() || text.contains("四六级") ? PublicWebQueryPlanner.cetLevel(text)
                : back ? prior.level() : "四六级";
        Scope scope = text.matches(".*(?:全国统一|全国安排|全国的|只看全国).*") ? Scope.NATIONAL
                : !namedRegion(text).isEmpty() ? Scope.REGIONAL : text.contains("中德") ? Scope.ZHONGDE
                : back ? prior.scope() : Scope.ACCOUNT;
        return new Request(period, session, level, topics, scope);
    }

    static String namedRegion(String text) {
        var region = REGION.matcher(text.replace("天津中德", "中德"));
        return region.find() ? region.group() : "";
    }

    private static boolean supported(String text) {
        return !text.isEmpty() && text.length() <= 180 && !UNSUPPORTED.matcher(text).find()
                && !(PublicWebQueryPlanner.isCetWrittenTopic(text) && CetAdmissionNotice.asksPrintedTicketFormat(text))
                && !PRIVATE_RESULTS.matcher(text).find()
                && !text.matches("^(?:帮我|请)?(?:写|起草|翻译|制作|生成).*")
                && !PublicWebQueryPlanner.namesAnotherSchool(text);
    }

    static boolean cetMention(String text) {
        return PublicWebQueryPlanner.isCetTopic(text) || LEVEL.matcher(text).find() || CET_ABBREVIATION.matcher(text).find();
    }

    private static boolean shortFollowUp(String text) {
        if (text.length() > 35) return false;
        if (RESULT_FOLLOW_UP.matcher(text).matches()) return true;
        return FOLLOW_UP.matcher(text).matches()
                && (!topics(text).isEmpty() || LEVEL.matcher(text).find() || ORAL.matcher(text).find()
                    || text.contains("笔试") || text.matches(".*在哪(?:里|儿)?(?:看|查)$"));
    }

    private static EnumSet<Topic> topics(String text) {
        var topics = EnumSet.noneOf(Topic.class);
        boolean score = SCORE.matcher(text).find();
        boolean report = REPORT.matcher(text).find();
        boolean venue = VENUE.matcher(text).find();
        boolean registration = REGISTRATION.matcher(text).find()
                && (TIMING.matcher(text).find() || text.matches(".*(?:截止|结束|还能|报名呢|报名吗).*") || text.matches("^(?:那)?(?:报名|报考|缴费)$"));
        boolean ticket = text.contains("准考证") || !score && !report && TICKET.matcher(text).find();
        if (score) topics.add(Topic.SCORE);
        if (report) topics.add(Topic.REPORT);
        if (ticket) topics.add(Topic.TICKET);
        if (venue) topics.add(Topic.VENUE);
        if (registration) topics.add(Topic.REGISTRATION);
        if (!score && !report && !ticket && !venue && !registration && TIMING.matcher(text).find()
                || text.matches(".*(?:考试|笔试|口试|开考)(?:是)?(?:在)?(?:几号|哪天|几点|什么时候|时间|安排).*") && !text.contains("准考证"))
            topics.add(Topic.EXAM);
        return topics;
    }

    private static boolean hasResults(EnumSet<Topic> topics) {
        return topics.contains(Topic.SCORE) || topics.contains(Topic.REPORT);
    }

    private static boolean resultOnly(EnumSet<Topic> topics) {
        return hasResults(topics) && topics.stream().allMatch(topic -> topic == Topic.SCORE || topic == Topic.REPORT);
    }

    private static Reply reply(Request request, LocalDateTime now, boolean school, CetScoreNotice.Release release) {
        var sources = new ArrayList<WebSearchResult>();
        if (!resultOnly(request.topics())) sources.add(NATIONAL);
        if (school) sources.add(SCHOOL);
        var lines = new ArrayList<String>();
        if (request.topics().contains(Topic.REGISTRATION)) {
            if (school) {
                String interval = DATE_TIME.format(SCHOOL_REGISTRATION_START) + " 至 " + DATE_TIME.format(SCHOOL_REGISTRATION_END);
                lines.add("中德考点本期报名时间为 " + interval + (now.isBefore(SCHOOL_REGISTRATION_END) ? "。" : "，本期报名已截止。") + " [网络2]");
            } else lines.add("各考点报名时间由所在学校公布。 [网络1]");
        }
        if (request.session() != Session.ORAL) appendSession(lines, request, now, false);
        if (request.session() != Session.WRITTEN) appendSession(lines, request, now, true);
        if (request.topics().contains(Topic.VENUE)) {
            if (request.session() != Session.ORAL) {
                sources.add(WRITTEN_RULES);
                lines.add("笔试考点、考场和入座安排请查看本人准考证。 [网络" + sources.size() + "]");
            }
            if (request.session() != Session.WRITTEN) {
                sources.add(ORAL_RULES);
                lines.add("口试具体场次及地点请查看本人准考证。 [网络" + sources.size() + "]");
            }
        }
        if (request.topics().contains(Topic.TICKET) || request.topics().contains(Topic.VENUE)) {
            sources.add(PORTAL);
            lines.add("在开放期间，登录官方报名网，从个人中心查看并下载准考证。 [网络" + sources.size() + "]");
        }
        if (hasResults(request.topics())) appendResults(lines, sources, request, now, release);
        return new Reply(request.period().label() + "大学英语四、六级考试（北京时间）\n\n" + String.join("\n\n", lines), List.copyOf(sources));
    }

    private static void appendResults(List<String> lines, List<WebSearchResult> sources, Request request, LocalDateTime now,
                                      CetScoreNotice.Release release) {
        boolean score = request.topics().contains(Topic.SCORE);
        boolean report = request.topics().contains(Topic.REPORT);
        boolean current = EDITION.equals(request.period());
        if (release != null && score) {
            lines.add(resultOpening("成绩查询", release.scores(), now) + cite(sources, release.source()));
        } else if (release == null && current) {
            String plan = now.toLocalDate().isAfter(SCORE_PLAN_END) ? "原计划" : "计划";
            lines.add("本期考生须知" + plan + "于 2027 年 2 月底发布成绩，具体开通时间以考试院正式公告为准。" + cite(sources, WRITTEN_RULES));
        } else if (release == null && score) {
            lines.add("查分时间以该考次的教育部教育考试院公告为准。");
        }
        if (score) lines.add("从中国教育考试网的四六级成绩查询入口，选择对应考次查询。" + cite(sources, SCORE_PORTAL));
        if (!report) return;
        if (release != null && release.reports() != null) {
            lines.add(resultOpening("电子成绩报告单下载", release.reports(), now) + cite(sources, release.source()));
        } else if (current) {
            lines.add("按本期考生须知，成绩发布 10 个工作日后可查看和下载电子成绩报告单，实际下载时间以正式公告为准。"
                    + cite(sources, WRITTEN_RULES));
        }
        lines.add("登录中国教育考试网的电子成绩报告单入口，选择对应考次下载。" + cite(sources, REPORT_PORTAL));
    }

    private static String resultOpening(String label, CetScoreNotice.Time time, LocalDateTime now) {
        String day = FULL_DATE.format(time.date());
        if (time.clock() == null) return "官方公告的" + label + "日期是 " + day + "。";
        String prefix = now.isBefore(time.date().atTime(time.clock())) ? "按公告，将于 " : "按公告，";
        return prefix + day + " " + CLOCK.format(time.clock()) + " 起开放" + label + "。";
    }

    private static String cite(List<WebSearchResult> sources, WebSearchResult source) {
        int index = sources.indexOf(source);
        if (index < 0) {
            index = sources.size();
            sources.add(source);
        }
        return " [网络" + (index + 1) + "]";
    }

    private static void appendSession(List<String> lines, Request request, LocalDateTime now, boolean oral) {
        LocalDate lastDay = oral ? (request.level().equals("四级") ? ORAL_FOUR_DAY : ORAL_SIX_DAY) : WRITTEN_DAY;
        boolean passed = oral ? now.toLocalDate().isAfter(lastDay)
                : !now.isBefore(request.level().equals("四级") ? WRITTEN_DAY.atTime(11, 20) : WRITTEN_END);
        String label = oral ? "口试" : "笔试";
        if (request.topics().contains(Topic.EXAM)) {
            var times = new ArrayList<String>();
            if (!request.level().equals("六级")) times.add(oral ? "四级 " + DATE.format(ORAL_FOUR_DAY) : "四级 12月12日 09:00–11:20");
            if (!request.level().equals("四级")) times.add(oral ? "六级 " + DATE.format(ORAL_SIX_DAY) : "六级 12月12日 15:00–17:25");
            lines.add(label + (passed ? "已结束。原安排为 " : "安排为 ") + String.join("，", times)
                    + (oral ? "。具体场次以准考证为准。" : "。") + " [网络1]");
        }
        if (request.topics().contains(Topic.TICKET) || request.topics().contains(Topic.VENUE)) {
            LocalDateTime opens = oral ? ORAL_TICKET : WRITTEN_TICKET;
            String availability = passed ? "该场已结束，公告中的打印起始时间为 " : now.isBefore(opens)
                    ? "按公告，尚未到打印时间，开放时间为 " : "公告中的打印起始时间为 ";
            lines.add(label + "准考证。" + availability + DATE_TIME.format(opens) + "，适用于已报名并缴费的考生。 [网络1]");
        }
    }

    private static WebSearchResult source(String title, String url, String date) {
        return new WebSearchResult(title, url, "", date, WebSearchResult.Evidence.OFFICIAL_ARTICLE);
    }

    private static String compact(String text) {
        return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC).replaceAll("[\\s\\p{Z}?？!！。,，、]+", "");
    }
}
