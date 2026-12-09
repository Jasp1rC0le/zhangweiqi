package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.OfficialWebDestination;
import com.campusai.search.PublicSourceExcerpt;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class CourseExamProcedure {
    private static final Pattern OTHER_SCOPE = Pattern.compile(
            "外校|其他学校|别的学校|高校|大学|学院|研究生|招生|专升本专业课|四级|六级|四六级|"
                    + "高考|考研|国考|市考|驾照|缺课|旷课|劳动|请假审批|学位授予|学号|准考证号|身份证号|名单|密码|验证码");
    private static final Pattern DATE_SCOPE = Pattern.compile("本轮|这次|今年|去年|明年|这学期|本学期|下学期|上学期|20\\d{2}");
    private static final Pattern EXAM_SLOT = Pattern.compile("几号|哪天|几点|考场|具体日期|考试时间|考试地点|什么时候考");
    private static final Pattern PROCEDURE = Pattern.compile("申请|办理|手续|表|证明|材料|去哪|哪里|找谁|能不能|可以吗");
    private static final Pattern CASE_STATUS = Pattern.compile("批了吗|过了吗|审批(?:结果|进度|状态)|申请(?:结果|进度|状态)");

    private CourseExamProcedure() {}

    /** Recognizes school-exam questions that belong to the campus assistant rather than attendance queries. */
    public static boolean matchesSchoolExam(String question) {
        return match(question).isPresent();
    }

    static Optional<Request> match(String input) {
        String question = Normalizer.normalize(input, Normalizer.Form.NFKC).replaceAll("\\s+", "");
        String scope = question.replace("天津中德应用技术大学", "").replace("中德应大", "")
                .replaceAll("所在学院|学院教学办公室|学院教学办|学院教务|学院审批|学院批准", "");
        if (question.length() > 120 || OTHER_SCOPE.matcher(scope).find()
                || question.matches(".*(?:和|与|对比|比较)(?:别|其他|外校).*")) return Optional.empty();
        if (CourseExamSources.isPersonalExamQuestion(question)
                || (question.contains("缓考") || question.contains("补考")) && CASE_STATUS.matcher(question).find()) {
            return Optional.of(new Request(null, List.of()));
        }
        Topic topic = topic(question);
        if (topic == null) return Optional.empty();
        boolean bachelor = question.contains("本科") || question.contains("专升本");
        boolean vocational = question.contains("高职") || question.contains("专科");
        if (question.contains("高职升本科")) vocational = false;
        List<Level> levels = bachelor == vocational ? List.of(Level.BACHELOR, Level.VOCATIONAL)
                : List.of(bachelor ? Level.BACHELOR : Level.VOCATIONAL);
        return Optional.of(new Request(topic, levels));
    }

    private static Topic topic(String question) {
        if (EXAM_SLOT.matcher(question).find() && !PROCEDURE.matcher(question).find()) return null;
        if (question.matches(".*(?:成绩|查分).*(?:复核|复查|有异议).*") || question.matches(".*(?:复核|复查).*成绩.*"))
            return Topic.REVIEW;
        if (question.matches(".*(?:成绩|出分).*(?:公布|发布|出分|多久|几天|什么时候出).*")) return Topic.RELEASE;
        if (!question.matches(".*(?:补考|缓考|期末.*缺考|期末.*没去|期末.*没参加).*")) return null;
        if (question.matches(".*缓考.*(?:不及格|没过|缺考|没去|没参加|未通过|考砸).*")) return Topic.DEFER_FAILED;
        if (question.matches(".*(?:补考.*(?:不及格|没过|挂(了|科)|未通过|不过)|重考还是重修).*")) return Topic.REPEAT;
        if (question.matches(".*(?:公共选修|公选课).*缓考.*")) return Topic.ELECTIVE_DEFER;
        if (question.matches(".*(?:公共选修|公选课).*补考.*")) return Topic.ELECTIVE;
        if (question.matches(".*补考.{0,15}(?:能|可|允许|申请|再).{0,10}缓考.*")) return Topic.DEFER_LIMIT;
        if (question.contains("缓考")) {
            if (DATE_SCOPE.matcher(question).find() && !PROCEDURE.matcher(question).find()) return null;
            return PROCEDURE.matcher(question).find() || question.matches(".*缓考(?:怎么办|怎么弄|怎么请|如何请)[？?。]*$")
                    ? Topic.DEFER : null;
        }
        if (question.matches(".*(?:缺考|没去|没参加|不去|取消考核资格).*")) return Topic.MISSED;
        if (question.matches(".*补考.*(?:分数|成绩|计分|平时分|过程成绩|算多少|算分).*")) return Topic.MARK;
        if (DATE_SCOPE.matcher(question).find() || question.matches(".*(?:什么时候|啥时候|何时|日期|安排).*")) return null;
        return question.matches(".*(?:挂科|不及格|不合格|没过|机会|能不能|能.{0,4}补考|可以|有.{0,4}补考).*")
                ? Topic.MAKEUP : null;
    }

    enum Level {
        BACHELOR("本科", "全日制本科期末缓考"),
        VOCATIONAL("高职", "高职期末缺考");

        final String label;
        final String titlePrefix;
        Level(String label, String titlePrefix) {
            this.label = label;
            this.titlePrefix = titlePrefix;
        }
    }

    enum Topic {
        DEFER("缓考申请表 考核前 学院教学办 批准", "缓考申请表"),
        DEFER_LIMIT("补考不能缓考 公共选修课", "补考(?:不可以|不能|不允许|不得|及已经安排的缓考均不可)"),
        DEFER_FAILED("缓考不及格或缓考缺考 不再安排补考", "缓考(?:不及格|不合格|缺考).{0,45}不再安排补考"),
        MISSED("直接缺考 取消考核资格 没有补考资格 重修 重考", "缺考.{0,50}(?:无补考资格|没有补考资格)"),
        REPEAT("补考仍不合格 重修 重考", "补考(?:后|仍|不|没).{0,50}(?:(?:须|应|需)申请重修|统一组织.{0,12}重考)"),
        ELECTIVE("公共选修课 重新选修 不安排补考", "公共选修课.{0,40}重新选修"),
        ELECTIVE_DEFER("公共选修课 不能申请缓考", "公共选修课.{0,40}(?:不能|不得|不可).{0,8}申请缓考"),
        MARK("补考成绩 70分 过程考核 实际分数", "补考.{0,35}70\\s*分"),
        MAKEUP("课程不合格 下一学期初 一次补考", "(?:不合格|不及格).{0,50}下一学期初.{0,20}一次补考"),
        RELEASE("结课考核后 成绩 工作日 录入 发布", "结课考核后.{0,28}工作日.{0,26}录入和发布"),
        REVIEW("公布后 成绩复核 工作日 提出申请", "成绩(?:公布|发布)后.{0,22}工作日.{0,28}(?:提出|申请|复核)");

        final String focus;
        final Pattern clause;
        Topic(String focus, String clause) {
            this.focus = focus;
            this.clause = Pattern.compile(clause);
        }
    }

    record Request(Topic topic, List<Level> levels) {
        boolean personal() { return topic == null; }

        String searchText(Level level) { return "天津中德 " + level.titlePrefix + " " + topic.focus; }

        CampusSourcesReply answer(List<KnowledgeSearchResult> candidates) {
            if (personal()) return CampusSourcesReply.noticeHandoff(
                    "本人考场、考试安排、成绩或缓考审批结果，请从教务处进入教务管理平台核对。",
                    List.of(), List.of(OfficialWebDestination.ACADEMIC_OFFICE.link()));
            List<KnowledgeSearchResult> selected = new ArrayList<>();
            List<String> rows = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            var reviewed = CourseExamSources.reviewedSchoolSources(candidates);
            for (Level level : levels) {
                var evidence = reviewed.stream()
                        .filter(source -> Objects.toString(source.getTitle(), "").startsWith(level.titlePrefix))
                        .flatMap(source -> excerpt(source).map(passage -> new Match(source, passage)).stream())
                        .findFirst();
                if (evidence.isEmpty()) {
                    missing.add(level.label);
                    continue;
                }
                selected.add(evidence.get().source());
                rows.add(level.label + " · " + evidence.get().passage().text().strip() + " [资料" + selected.size() + "]");
            }
            if (!missing.isEmpty()) rows.add(String.join("、", missing) + "适用的这项规定请向所在学院教学办核对。 [网络1]");
            return CampusSourcesReply.sourcesOnlyReply(String.join("\n\n", rows), List.copyOf(selected),
                    missing.isEmpty() ? List.of() : List.of(OfficialWebDestination.ACADEMIC_OFFICE.link()));
        }

        private Optional<PublicSourceExcerpt> excerpt(KnowledgeSearchResult source) {
            String clauses = Objects.toString(source.getContent(), "").lines()
                    .flatMap(line -> Arrays.stream(line.split("(?<=。)")))
                    .filter(sentence -> topic.clause.matcher(sentence).find())
                    .collect(Collectors.joining("\n"));
            return PublicSourceExcerpt.select(topic.focus, "", clauses);
        }
    }

    private record Match(KnowledgeSearchResult source, PublicSourceExcerpt passage) {}
}
