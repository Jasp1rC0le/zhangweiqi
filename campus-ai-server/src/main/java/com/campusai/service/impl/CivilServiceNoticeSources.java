package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.PublicWebQueryPlanner;
import com.campusai.search.PublicWebQueryPlanner.CivilServiceAuthority;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Common requests answered from the reviewed notice for each recruitment authority. */
final class CivilServiceNoticeSources {
    private static final String YEAR = "2027";
    private static final Pattern ANY_YEAR = Pattern.compile("(?<!\\d)20\\d{2}(?!\\d)");
    private static final Pattern OTHER_QUESTIONS = Pattern.compile(
            "截至目前|推迟|延期|取消|有变化|最新|丢失|补打|忘记|退费|报名时间|缴费时间|资格条件|分数线|面试|年龄|职位表|电话");
    private static final Pattern EXAM_TIME = Pattern.compile("笔试|什么时候考|哪天考|几号考|几点开考|考试时间");
    private static final Pattern VENUE_QUERY = Pattern.compile(
            "(?:考点|考场|考试地点)(?:具体)?(?:在哪|哪里|怎么查|怎么找|如何查|是哪里)|(?:查询|查看)(?:本人|我的)?(?:考点|考场|考试地点)");
    private static final String SCORE_TOPIC = "(?:成绩|出分|查分)";
    private static final String SCORE_NOTICE_DETAIL = "(?:何时|什么时候|啥时|哪天|几号|几点|时间|日期|发布|公布|从哪|到哪|在哪|哪里|入口|平台|怎么查|如何查)";
    private static final String SAME_CLAUSE = "[^，。！？?\\r\\n]{0,10}";
    private static final Pattern SCORE_NOTICE = Pattern.compile(SCORE_TOPIC + SAME_CLAUSE + SCORE_NOTICE_DETAIL
            + "|" + SCORE_NOTICE_DETAIL + SAME_CLAUSE + SCORE_TOPIC);
    private static final Pattern ENTRY = Pattern.compile("入口|官网|网址|哪个平台");
    private static final Map<CivilServiceAuthority, Notice> NOTICES = Map.of(
            CivilServiceAuthority.NATIONAL, new Notice("国考", "2027 国考 中央机关及其直属机构 考试录用公务员 公开公告",
                    "https://shanghai.chinatax.gov.cn/xxgk/rsxx/202610/t481763.html"),
            CivilServiceAuthority.TIANJIN, new Notice("天津市考", "天津市2027年度考试录用公务员公告 2027天津市考",
                    "https://www.tj.gov.cn/zwgk/zfxxgkzl/fdzdgknr/zkly/zk/202611/t20261103_7649185.html"));

    private enum Field {
        TICKET("准考证打印"), PUBLIC_EXAM("公共科目笔试"), PROFESSIONAL_EXAM("专业科目笔试"),
        SCORE("成绩查询"), VENUE("个人考点"), ENTRY("办理入口");

        private final String prefix;

        Field(String label) {
            this.prefix = label + " · ";
        }
    }

    private record Notice(String name, String query, String url) {}
    private record Section(Notice notice, KnowledgeSearchResult source, List<String> lines) {}

    private CivilServiceNoticeSources() {}

    static boolean asksPublicScoreSchedule(String question) {
        return PublicWebQueryPlanner.isCivilServiceQuestion(question) && SCORE_NOTICE.matcher(question).find();
    }

    static Optional<CampusSourcesReply> answer(String question, LocalDate today,
                                                Function<String, List<KnowledgeSearchResult>> search) {
        if (question.length() > 140 || OTHER_QUESTIONS.matcher(question).find()
                || !PublicWebQueryPlanner.isCivilServiceQuestion(question)) return Optional.empty();
        var plans = PublicWebQueryPlanner.plansForCivilService(question, null);
        if (plans.isEmpty() || plans.stream().anyMatch(plan -> !NOTICES.containsKey(plan.civilAuthority())
                || !matchesCycle(plan, question, today))) return Optional.empty();
        var fields = requestedFields(question);
        if (fields.isEmpty()) return Optional.empty();

        var sections = new ArrayList<Section>(plans.size());
        for (var plan : plans) {
            Notice notice = NOTICES.get(plan.civilAuthority());
            var section = section(notice, fields, search.apply(notice.query()));
            if (section.isEmpty()) return Optional.empty();
            sections.add(section.get());
        }
        var answer = new ArrayList<String>(sections.size());
        for (int index = 0; index < sections.size(); index++) {
            Section section = sections.get(index);
            answer.add(YEAR + "年度" + section.notice().name() + "\n"
                    + String.join("\n", section.lines()) + " [资料" + (index + 1) + "]");
        }
        return Optional.of(CampusSourcesReply.sourcesOnlyReply(String.join("\n\n", answer),
                sections.stream().map(Section::source).toList(), List.of()));
    }

    private static boolean matchesCycle(PublicWebQueryPlanner.Plan plan, String question, LocalDate today) {
        if (plan.recruitmentYear() != null) return YEAR.equals(plan.recruitmentYear());
        return !ANY_YEAR.matcher(question).find() && !today.isBefore(LocalDate.of(2026, 10, 15))
                && !today.isAfter(LocalDate.of(2027, 1, 31));
    }

    private static EnumSet<Field> requestedFields(String question) {
        var fields = EnumSet.noneOf(Field.class);
        if (question.contains("准考证") || question.contains("打印证")) fields.add(Field.TICKET);
        if (asksPublicScoreSchedule(question)) fields.add(Field.SCORE);
        if (VENUE_QUERY.matcher(question).find()) fields.add(Field.VENUE);
        boolean professional = question.contains("专业科目") || question.contains("外语水平测试");
        boolean common = question.contains("公共科目");
        if (professional) fields.add(Field.PROFESSIONAL_EXAM);
        if (common) fields.add(Field.PUBLIC_EXAM);
        if (!professional && !common) {
            String title = question.replace("笔试准考证", "准考证").replace("笔试成绩", "成绩");
            if (EXAM_TIME.matcher(title).find()) {
                fields.add(Field.PUBLIC_EXAM);
                fields.add(Field.PROFESSIONAL_EXAM);
            }
        }
        if (fields.isEmpty() && ENTRY.matcher(question).find()) fields.add(Field.ENTRY);
        return fields;
    }

    private static Optional<Section> section(Notice notice, EnumSet<Field> fields, List<KnowledgeSearchResult> results) {
        return results.stream().filter(source -> notice.url().equals(source.getSourceUrl()))
                .filter(CampusSourcesReply::canCite).filter(CampusSourcesReply::hasPublishedBody)
                .filter(CampusSourcesReply::isCurrentlyReviewed)
                .filter(source -> source.getTitle() != null && source.getTitle().contains(YEAR + "年度"))
                .map(source -> new Section(notice, source, fields.stream()
                        .flatMap(field -> source.getContent().lines().map(String::strip)
                                .filter(line -> line.startsWith(field.prefix) && line.length() > field.prefix.length())
                                .findFirst().stream()).toList()))
                .filter(section -> section.lines().size() == fields.size())
                .findFirst();
    }
}
