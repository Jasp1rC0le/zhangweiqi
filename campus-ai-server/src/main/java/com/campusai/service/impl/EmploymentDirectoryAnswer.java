package com.campusai.service.impl;

import com.campusai.knowledge.EmploymentDirectory;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.PublicWebQueryPlanner;

import java.net.URI;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class EmploymentDirectoryAnswer {
    static final String SEARCH = "就业信息网 招聘 实习 宣讲会 双选会 就业公告";
    private static final Pattern WHERE = Pattern.compile("在哪|哪里|去哪|哪个(?:网站|平台|栏目)|怎么(?:查|看|找)|如何(?:查询|查看|查找)|入口|官网|网址|链接");
    private static final Pattern RECENT = Pattern.compile("本周|这周|下周|今天|明天|最近|近期|现在|当前");
    private static final Pattern WHEN = Pattern.compile("有哪|有无|有没有|还有|几场|几号|哪天|什么时候|几点|场次|安排");
    private static final Pattern SCHOOL = Pattern.compile("本校|学校|咱们校|天津中德|中德应大|就业(?:信息)?网|校园招聘");
    private static final Pattern RECRUITING = Pattern.compile("招聘|实习|校招|求职|岗位");
    private static final Pattern OTHER = Pattern.compile("别的学校|其他学校|外校|面试题|写简历|改简历|实习证明|实习报告|实习学分|校外实习审批|帮我投");
    private static final Pattern TALK_FOLLOW_UP = Pattern.compile("^(?:那|那么)?(?:校内|校外)(?:的)?(?:宣讲会)?(?:呢|去哪看|怎么查|在哪看)$");

    private EmploymentDirectoryAnswer() {}

    record Request(Set<EmploymentDirectory> sections, boolean schedule) {}

    static Request match(String question, List<AiMessage> history) {
        String text = normalize(question);
        var request = direct(text);
        if (request != null || !TALK_FOLLOW_UP.matcher(text).matches()) return request;
        for (int index = history.size() - 1; index >= 0; index--) {
            var message = history.get(index);
            if (!"user".equals(message.getRole())) continue;
            var previous = direct(normalize(message.getContent()));
            if (previous == null || previous.sections().stream().noneMatch(section ->
                    section == EmploymentDirectory.CAMPUS_TALKS || section == EmploymentDirectory.OFF_CAMPUS_TALKS)) return null;
            var section = text.contains("校外") ? EmploymentDirectory.OFF_CAMPUS_TALKS : EmploymentDirectory.CAMPUS_TALKS;
            return new Request(Set.of(section), previous.schedule());
        }
        return null;
    }

    private static Request direct(String text) {
        if (text.length() > 220 || OTHER.matcher(text).find()
                || PublicWebQueryPlanner.namesAnotherSchool(text)) return null;
        boolean schedule = RECENT.matcher(text).find() && WHEN.matcher(text).find();
        if (!schedule && !WHERE.matcher(text).find()) return null;
        var sections = EnumSet.noneOf(EmploymentDirectory.class);
        boolean talks = text.contains("宣讲会");
        boolean fairs = text.contains("双选会") || text.contains("招聘会");
        boolean announcements = text.contains("就业公告");
        boolean recruiting = RECRUITING.matcher(text.replace("招聘会", "")).find();
        if (!talks && !fairs && !announcements && !SCHOOL.matcher(text).find()) return null;
        if (recruiting) sections.add(EmploymentDirectory.RECRUITING);
        if (talks) {
            if (!text.contains("校外") || text.contains("校内")) sections.add(EmploymentDirectory.CAMPUS_TALKS);
            if (!text.contains("校内") || text.contains("校外")) sections.add(EmploymentDirectory.OFF_CAMPUS_TALKS);
        }
        if (fairs) sections.add(EmploymentDirectory.JOB_FAIRS);
        if (announcements) sections.add(EmploymentDirectory.ANNOUNCEMENTS);
        if (sections.isEmpty() && (text.contains("就业网") || text.contains("就业信息网"))) {
            sections = EnumSet.allOf(EmploymentDirectory.class);
        }
        return sections.isEmpty() ? null : new Request(sections, schedule);
    }

    static CampusSourcesReply answer(Request request, List<KnowledgeSearchResult> results) {
        var guide = results.stream().filter(EmploymentDirectoryAnswer::isDirectory)
                .filter(CampusSourcesReply::canCite)
                .filter(CampusSourcesReply::hasPublishedBody)
                .filter(CampusSourcesReply::isCurrentlyReviewed)
                .filter(source -> request.sections().stream().allMatch(section ->
                        source.getContent().lines().anyMatch(section.sourceLine()::equals)))
                .max(Comparator.comparing(KnowledgeSearchResult::getReviewedAt)).orElse(null);
        if (guide == null) return null;

        String links = request.sections().stream().sorted()
                .map(section -> "- [" + section.label() + "](" + section.url() + ")")
                .collect(Collectors.joining("\n"));
        String summary = request.schedule()
                ? "具体场次和岗位状态还没核实到，可以从以下官方栏目查看最新安排。[资料1]"
                : "从学校就业信息网打开以下栏目。[资料1]";
        String timing = request.schedule() ? "" : "\n\n岗位状态、场次和报名截止时间以栏目当前页面为准。";
        return CampusSourcesReply.sourcesOnlyReply(summary + "\n\n" + links + timing, List.of(guide), List.of());
    }

    private static boolean isDirectory(KnowledgeSearchResult source) {
        try {
            return source.getSourceUrl() != null && EmploymentDirectory.isHome(URI.create(source.getSourceUrl()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static String normalize(String question) {
        return Normalizer.normalize(Objects.toString(question, ""), Normalizer.Form.NFKC)
                .replaceAll("[\\s，,。！？?!]+", "");
    }
}
