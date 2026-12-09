package com.campusai.service.impl;

import com.campusai.ai.model.AiModelResult;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.OfficialWebDestination;
import com.campusai.search.model.WebSearchResult;

import java.net.URI;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CourseApplicationSources {
    private static final Pattern SUBJECT = Pattern.compile("免修|重修|重考|补修|体育课[^。！？]{0,12}(?:免高强度|低强度)");
    private static final Pattern TIME_QUESTION = Pattern.compile("截止|什么时候|啥时候|哪天|几号|来得及|还能|逾期|错过");
    private static final Pattern OFFICE_QUESTION = Pattern.compile("去哪|在哪|到哪|从哪|哪里|哪儿|找谁|交到");
    private static final Pattern WINDOW_QUESTION = Pattern.compile(
            TIME_QUESTION.pattern() + "|" + OFFICE_QUESTION.pattern() + "|怎么(?:申请|交|办)|如何(?:申请|办)");
    private static final Pattern PERSONAL_RESULT = Pattern.compile("通过了吗|过了[吗没]|批了[吗没]|审批(?:结果|进度|状态)|申请(?:结果|进度|状态)");
    private static final Pattern OTHER_PURPOSE = Pattern.compile(
            "其他学校|别的学校|外校|研究生|留级|转专业|转学|复学|免考|缓考|补考|适用条件|需要什么|什么材料|病历|诊断|流程|之外|分别|对比");
    private static final Pattern FOLLOW_UP = Pattern.compile(
            "^(?:那[，、 ]*)?(?:我)?(?:从哪|去哪(?:里|儿)?|到哪(?:里|儿)?)(?:交|办(?:理)?|申请)[呢啊吗]?[？?。]*$"
                    + "|^(?:那[，、 ]*)?(?:几号|哪天|什么时候|啥时候)(?:截止|交|申请)?[呢啊吗]?[？?。]*$");
    private static final Pattern ACADEMIC_YEAR = Pattern.compile("(20\\d{2})\\s*[-—－–]\\s*(20\\d{2})学年\\s*第([一二12])学期");
    private static final Pattern NAMED_TERM = Pattern.compile("(20\\d{2})\\s*年?\\s*([春秋])(?:季|季学期|学期)?");
    private static final Pattern YEAR = Pattern.compile("20\\d{2}(?!\\d)");
    private static final String FULL_DATE = "(20\\d{2})[-年](\\d{1,2})[-月](\\d{1,2})日?";
    private static final Pattern TERM_RANGE = Pattern.compile(FULL_DATE + "\\s*(?:至|到|—|～)\\s*" + FULL_DATE);
    private static final Pattern DEADLINE = Pattern.compile("第\\s*([1-9]\\d?)\\s*周\\s*(?:周|星期)\\s*([一二三四五六日])\\s*前");
    private static final Pattern APPLICATION_CLAUSE = Pattern.compile(
            "(?:免修|重修|重考|补修|体育课免高强度)[^\\n。]{0,170}(?:申请办理|截止|提交|教学办)");
    private static final Pattern NEXT_SECTION = Pattern.compile("(?:^|\\n)\\s*(?:[一二三四五六七八九十]+、|20\\d{2}转专业|本次核对)");
    private static final Pattern OFFICE = Pattern.compile("(?:向|交至|交到)\\s*(?:本人)?(?:所在|各)学院教学办(?:公室)?");
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("M月d日");

    private CourseApplicationSources() {}

    static Optional<Request> match(String question, List<AiMessage> history, LocalDate today) {
        if (question.length() > 160) return Optional.empty();
        if (FOLLOW_UP.matcher(question).matches()) {
            for (int index = history.size() - 1; index >= 0; index--) {
                var turn = history.get(index);
                if (!"user".equals(turn.getRole()) || turn.getContent() == null) continue;
                String previous = turn.getContent().trim();
                if (FOLLOW_UP.matcher(previous).matches()) continue;
                return namedRequest(previous, today).filter(request -> !request.personalResult())
                        .map(request -> new Request(request.subjects(), request.term(), false, previous, asksOfficeOnly(question)));
            }
            return Optional.empty();
        }
        return namedRequest(question, today);
    }

    private static Optional<Request> namedRequest(String question, LocalDate today) {
        if (question.length() > 160 || OTHER_PURPOSE.matcher(question).find()
                || question.replace("天津中德应用技术大学", "").contains("大学")) return Optional.empty();
        var subjects = SUBJECT.matcher(question).results()
                .map(MatchResult::group).map(text -> text.startsWith("体育课") ? "体育课免高强度运动" : text)
                .distinct().toList();
        if (subjects.isEmpty()) return Optional.empty();
        if (subjects.contains("免修") && question.contains("体育课")
                && !subjects.contains("体育课免高强度运动")) return Optional.empty();
        boolean personalResult = PERSONAL_RESULT.matcher(question).find();
        if (!personalResult && !WINDOW_QUESTION.matcher(question).find()) return Optional.empty();
        var target = Term.requested(question, today);
        if (target.isEmpty()) return Optional.empty();
        return Optional.of(new Request(subjects, target.get(), personalResult, question, asksOfficeOnly(question)));
    }

    private static boolean asksOfficeOnly(String question) {
        return OFFICE_QUESTION.matcher(question).find() && !TIME_QUESTION.matcher(question).find();
    }

    record Request(List<String> subjects, Term term, boolean personalResult, String sourceQuestion, boolean officeOnly) {
        String focus() {
            return term.label() + " " + String.join(" ", subjects) + " 申请办理 教学办";
        }

        Optional<CampusSourcesReply> reviewed(List<KnowledgeSearchResult> local, LocalDate today) {
            return local.stream().filter(CampusSourcesReply::canCite).filter(CampusSourcesReply::isCurrentlyReviewed)
                    .filter(source -> official(source.getSourceUrl()))
                    .sorted(Comparator.comparing(KnowledgeSearchResult::getPublishedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                    .flatMap(source -> notice(source.getContent()).map(value ->
                            respond(value, today, List.of(source), List.of(), "[资料1]")).stream())
                    .findFirst();
        }

        Optional<CampusSourcesReply> live(List<WebSearchResult> web, LocalDate today) {
            return web.stream().filter(source -> source.evidence() == WebSearchResult.Evidence.OFFICIAL_ARTICLE)
                    .filter(source -> official(source.url()))
                    .flatMap(source -> notice(source.content()).map(value ->
                            respond(value, today, List.of(), List.of(source), "[网络1]")).stream())
                    .findFirst();
        }

        private Optional<Notice> notice(String content) {
            String body = Objects.toString(content, "");
            var range = TERM_RANGE.matcher(body);
            if (!range.find()) return Optional.empty();
            try {
                LocalDate start = date(range, 1), end = date(range, 4);
                if (!term.equals(Term.at(start)) || !end.isAfter(start) || end.isAfter(start.plusMonths(6)))
                    return Optional.empty();
                var application = APPLICATION_CLAUSE.matcher(body);
                while (application.find()) {
                    int limit = Math.min(body.length(), application.start() + 350);
                    var nextHeading = NEXT_SECTION.matcher(body).region(application.end(), limit);
                    String section = body.substring(application.start(), nextHeading.find() ? nextHeading.start() : limit);
                    if (!subjects.stream().allMatch(section::contains) || !OFFICE.matcher(section).find()) continue;
                    var deadline = DEADLINE.matcher(section);
                    if (!deadline.find()) continue;
                    int week = Integer.parseInt(deadline.group(1));
                    int weekday = "一二三四五六日".indexOf(deadline.group(2));
                    LocalDate day = start.minusDays(start.getDayOfWeek().getValue() - 1).plusWeeks(week - 1).plusDays(weekday);
                    if (day.isBefore(start) || day.isAfter(end)) continue;
                    return Optional.of(new Notice(day, "第" + week + "周周" + deadline.group(2)));
                }
            } catch (DateTimeException ignored) {
                return Optional.empty();
            }
            return Optional.empty();
        }

        private CampusSourcesReply respond(Notice notice, LocalDate today, List<KnowledgeSearchResult> local,
                                           List<WebSearchResult> web, String reference) {
            String subject = String.join("、", subjects);
            String end = notice.deadlineText() + "（" + MONTH_DAY.format(notice.day()) + "）前";
            boolean closed = today.isAfter(notice.day());
            String answer;
            if (officeOnly) {
                answer = closed
                        ? "这轮申请交所在学院教学办。" + term.label() + "的" + subject + "集中申请已截止。"
                        : "交所在学院教学办。具体受理时间按" + term.label() + "通知。";
            } else {
                answer = closed
                        ? term.label() + "的" + subject + "集中申请已截止。当时要求在" + end + "向所在学院教学办提交。"
                        : term.label() + "的" + subject + "申请交所在学院教学办，通知要求在" + end + "提交。";
            }
            return reply(answer + reference, local, web);
        }

        CampusSourcesReply fromArchive(CampusSourcesReply reviewed) {
            return reply("这次未核实到更新。按已收录的教务处通知，" + reviewed.result().content(), reviewed.local(),
                    reviewed.web());
        }

        CampusSourcesReply unavailable(boolean localOnly) {
            String answer = (localOnly ? "知识库里暂未找到" : "我还没查到")
                    + "能确认" + term.label() + String.join("、", subjects)
                    + (officeOnly ? "交件地点的通知。" : "办理安排的通知。");
            return localOnly ? reply(answer, List.of(), List.of())
                    : reply(answer + "可在教务处通知公告核对。[网络1]",
                    List.of(), List.of(OfficialWebDestination.ACADEMIC_NOTICES.link()));
        }

        CampusSourcesReply status() {
            return reply("我这里查不到个人审批结果。请向提交申请的学院教学办核对。",
                    List.of(), List.of());
        }
    }

    record Term(int year, boolean autumn) {
        static Term at(LocalDate date) {
            int month = date.getMonthValue();
            return month == 1 ? new Term(date.getYear() - 1, true) : new Term(date.getYear(), month >= 8);
        }

        static Optional<Term> requested(String question, LocalDate today) {
            var yearPair = ACADEMIC_YEAR.matcher(question);
            if (yearPair.find()) {
                int first = Integer.parseInt(yearPair.group(1)), second = Integer.parseInt(yearPair.group(2));
                if (second != first + 1) return Optional.empty();
                boolean fall = "一1".contains(yearPair.group(3));
                return Optional.of(new Term(fall ? first : second, fall));
            }
            var named = NAMED_TERM.matcher(question);
            if (named.find()) return Optional.of(new Term(Integer.parseInt(named.group(1)), named.group(2).equals("秋")));
            if (YEAR.matcher(question).find() || question.contains("历年") || question.contains("往年")
                    || question.contains("每学期")) return Optional.empty();
            var current = at(today);
            if (question.contains("下学期") || question.contains("下个学期"))
                return Optional.of(new Term(current.autumn ? current.year + 1 : current.year, !current.autumn));
            if (question.contains("上学期") || question.contains("上个学期"))
                return Optional.of(new Term(current.autumn ? current.year : current.year - 1, !current.autumn));
            return Optional.of(current);
        }

        String label() {
            return year + "年" + (autumn ? "秋季学期" : "春季学期");
        }
    }

    private record Notice(LocalDate day, String deadlineText) {}

    private static LocalDate date(Matcher matcher, int first) {
        return LocalDate.of(Integer.parseInt(matcher.group(first)),
                Integer.parseInt(matcher.group(first + 1)), Integer.parseInt(matcher.group(first + 2)));
    }

    private static boolean official(String value) {
        try {
            URI uri = URI.create(value);
            return "https".equals(uri.getScheme()) && "jwc.tsguas.edu.cn".equals(uri.getHost())
                    && uri.getRawUserInfo() == null && uri.getPath().startsWith("/info/");
        } catch (IllegalArgumentException | NullPointerException ignored) {
            return false;
        }
    }

    private static CampusSourcesReply reply(String answer, List<KnowledgeSearchResult> local, List<WebSearchResult> web) {
        return new CampusSourcesReply(new AiModelResult("campus-verified-notice", "course-application", answer, 0, 0, 0),
                local, web);
    }
}
