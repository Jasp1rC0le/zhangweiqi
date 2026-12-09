package com.campusai.service.impl;

import com.campusai.ai.model.AiModelResult;
import com.campusai.ai.usage.AiQuotaExceededException;
import com.campusai.exception.AiModelBusyException;
import com.campusai.exception.AiModelException;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.KnowledgeFreshness.BusinessStatus;
import com.campusai.knowledge.KnowledgeFreshness.ReviewStatus;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.CetAdmissionNotice;
import com.campusai.search.PublicKnowledgeCoverage;
import com.campusai.search.PublicKnowledgeCoverage.AdmissionScope;
import com.campusai.search.PublicSourceExcerpt;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;

import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

record CampusSourcesReply(AiModelResult result, List<KnowledgeSearchResult> local, List<WebSearchResult> web) {
    private static final int MAX_SOURCES = 3;
    private static final Set<String> RAIL_STUDENT_SOURCES = Set.of(
            "https://kyfw.12306.cn/otn/gonggao/saleTicketMeans.html",
            "https://kyfw.12306.cn/otn/gonggao/student.html",
            "https://www.12306.cn/mormhweb/zxdt/202508/t20250815_44642.html");
    private static final Pattern RAIL_STUDENT_TICKET = Pattern.compile("学生票|学生优惠票|学生优惠资质|学生优惠卡");
    private static final Pattern RAIL_CONTEXT = Pattern.compile("12306|铁路|火车|高铁|动车|车站|车上|联程|充磁");
    private static final Pattern OTHER_TICKET = Pattern.compile("飞机|航班|航空|机票|地铁|公交|影院");
    private static final Pattern RAIL_FARE_ADJUSTMENT = Pattern.compile("补差|补(?:了|收|交)?(?:票价)?(?:差价|差额)|车补车票|退(?:还)?差价");
    private static final String TIANJIN_TEACHER_INTERVIEW = "http://www.zhaokao.net/shks/system/2026/10/20/030010562.shtml";
    private static final Pattern TIANJIN_TEACHER_QUESTION = Pattern.compile(
            "^(?:请问[，,\\s]*)?天津(?:市|考区)?\\s*(?:2026年?)?\\s*(?:下半年)?\\s*(?:全国)?(?:中小学)?"
                    + "(?:教资|教师资格(?:考试)?)[（(]?面试[）)]?\\s*([^，,。！!？?；;\\r\\n]+)[。！!？?]*$");
    private static final List<NoticeField> TIANJIN_TEACHER_FIELDS = List.of(
            new NoticeField(Pattern.compile("准考证(?:打印|下载)?(?:时间|日期|什么时候|何时|哪天|几号)(?:打印|下载)?"), "准考证打印时间"),
            new NoticeField(Pattern.compile("(?:考试)?(?:时间|日期|什么时候|何时|哪天|几号)(?:考(?:试)?)?"), "天津教资面试时间"),
            new NoticeField(Pattern.compile("报名(?:时间|截止(?:时间)?|什么时候截止|结束了吗|现在还可以报吗|还能报名吗)"), "本次网上报名"),
            new NoticeField(Pattern.compile("成绩(?:查询时间|什么时候查询|何时公布|什么时候出)"), "按公告安排"));

    private record NoticeField(Pattern question, String passagePrefix) {}

    static Optional<CampusSourcesReply> tianjinTeacherInterview(String question,
            Function<String, List<KnowledgeSearchResult>> search) {
        var match = TIANJIN_TEACHER_QUESTION.matcher(question.strip());
        if (!match.matches()) return Optional.empty();
        String detail = match.group(1).strip();
        return TIANJIN_TEACHER_FIELDS.stream().filter(field -> field.question().matcher(detail).matches()).findFirst()
                .flatMap(field -> search.apply("天津 2026 下半年 中小学教师资格考试 面试").stream()
                        .filter(source -> TIANJIN_TEACHER_INTERVIEW.equals(source.getSourceUrl()))
                        .filter(CampusSourcesReply::canCite)
                        .filter(CampusSourcesReply::hasPublishedBody)
                        .filter(CampusSourcesReply::isCurrentlyReviewed)
                        .flatMap(source -> source.getContent().lines().map(String::strip)
                                .filter(line -> line.startsWith(field.passagePrefix()))
                                .map(line -> noticeHandoff("2026年下半年天津考区教资面试。 " + line, List.of(source), List.of())))
                        .findFirst());
    }

    static CampusSourcesReply forUnavailableModel(RuntimeException failure, String question, List<KnowledgeSearchResult> localResults,
                                      List<WebSearchResult> webResults) {
        var seen = new HashSet<String>();
        var local = localResults.stream()
                .filter(CampusSourcesReply::canCite)
                .filter(source -> seen.add(source.getSourceUrl()))
                .limit(MAX_SOURCES - 1)
                .toList();
        var web = webResults.stream()
                .filter(source -> source.evidence() == Evidence.OFFICIAL_ARTICLE
                        || source.evidence() == Evidence.OFFICIAL_INDEX_LINK || source.evidence() == Evidence.OFFICIAL_ATTACHMENT_INDEX)
                .sorted(Comparator.comparing(source -> source.evidence() != Evidence.OFFICIAL_ARTICLE))
                .filter(source -> isLink(source.url()) && seen.add(source.url()))
                .limit(MAX_SOURCES - local.size())
                .toList();
        if (local.isEmpty() && web.isEmpty()) throw failure;
        return format(failure, local, web, excerpt(question, local, web));
    }

    static Optional<CampusSourcesReply> forStudentRailQuestion(RuntimeException failure, String question,
                                                               List<KnowledgeSearchResult> sources) {
        if (!RAIL_STUDENT_TICKET.matcher(question).find() || !RAIL_CONTEXT.matcher(question).find()
                || OTHER_TICKET.matcher(question).find()) return Optional.empty();
        var reviewed = sources.stream().filter(source -> source.getSourceUrl() != null
                        && RAIL_STUDENT_SOURCES.contains(source.getSourceUrl()))
                .filter(CampusSourcesReply::isCurrentlyReviewed).filter(CampusSourcesReply::hasPublishedBody)
                .filter(CampusSourcesReply::canCite).toList();
        String focus = RAIL_FARE_ADJUSTMENT.matcher(question).find()
                ? "学生票车上补差退款 车补车票 退款期限 车站售票窗口" : question;
        return Optional.of(forUnavailableModel(failure, focus, reviewed, List.of()));
    }

    static CampusSourcesReply reviewedExcerpt(RuntimeException failure, String question,
                                               List<KnowledgeSearchResult> sources) {
        var match = sources.stream()
                .filter(CampusSourcesReply::canCite)
                .filter(CampusSourcesReply::isCurrentlyReviewed)
                .map(source -> PublicSourceExcerpt.select(question, source.getTitle(), source.getContent())
                        .map(passage -> new SourcePassage(source, passage)))
                .flatMap(Optional::stream)
                .max(Comparator.comparingInt(source -> source.passage().relevance()))
                .orElseThrow(() -> failure);
        return reviewedExcerpt(failure, match.source(), match.passage());
    }

    static CampusSourcesReply forReferencedSources(RuntimeException failure, PreviousSourceQuestion request,
                                                List<KnowledgeSearchResult> local, List<WebSearchResult> web) {
        if (local.isEmpty() && web.isEmpty()) throw failure;
        var answer = new StringBuilder(failureNotice(failure));
        for (var reference : request.replyOrder()) {
            int index = reference.number() - 1;
            List<String> excerpts;
            if (reference.web()) {
                excerpts = referencedWebPassages(request.focus(), web.get(index));
            } else {
                var source = local.get(index);
                excerpts = PublicSourceExcerpt.passagesForReference(request.focus(), source.getTitle(), source.getContent());
            }
            String citation = reference.label();
            if (excerpts.isEmpty()) {
                answer.append("\n\n").append(citation).append(" 暂未定位到能回答这个问题的段落。");
            } else {
                appendQuotation(answer, reference.web() ? "官网原文节选" : "资料摘录", citation, String.join("\n", excerpts));
            }
        }
        return sourcesOnlyReply(answer.toString(), local, web);
    }

    private static List<String> referencedWebPassages(String question, WebSearchResult source) {
        if (!source.hasOfficialBody()) return List.of();
        if (CetAdmissionNotice.acceptsUrl(source.url())) {
            var recorded = CetAdmissionNotice.oralNoticeCycle(source.title())
                    .flatMap(cycle -> CetAdmissionNotice.forQuestion(cycle + " 全国大学英语四六级口试 " + question,
                            KnowledgeFreshness.now().toLocalDate()))
                    .flatMap(notice -> notice.excerpt(source.content()));
            if (recorded.isPresent()) return recorded.get().text().lines().toList();
        }
        return PublicSourceExcerpt.passagesForOfficialReference(question, source.title(), source.content());
    }

    static Optional<CampusSourcesReply> forDateLookup(String question, List<KnowledgeSearchResult> sources) {
        return forDateLookup(question, sources, List.of());
    }

    static Optional<CampusSourcesReply> forDateLookup(String question, List<KnowledgeSearchResult> local,
                                                     List<WebSearchResult> web) {
        if (local.size() + web.size() != 1) return Optional.empty();
        if (local.isEmpty() ? !web.get(0).hasOfficialBody() : !hasPublishedBody(local.get(0)))
            return Optional.empty();
        String text = local.isEmpty() ? web.get(0).content() : local.get(0).getContent();
        String citation = local.isEmpty() ? webReference(0) : localReference(0);
        return PublicSourceExcerpt.dateLookup(question, text).map(passage -> {
            var result = new AiModelResult("campus-sources", "referenced-date",
                    passage.text() + " " + citation, 0, 0, 0);
            return new CampusSourcesReply(result, local, web);
        });
    }

    static CampusSourcesReply forDateFollowUp(String focus, List<KnowledgeSearchResult> local,
                                              List<WebSearchResult> web, boolean incomplete, boolean localOnly) {
        var matchedWeb = web.stream().filter(WebSearchResult::hasOfficialBody)
                .filter(source -> !PublicSourceExcerpt.matchingDateText(focus, source.content()).isBlank()).toList();
        var webUrls = matchedWeb.stream().map(WebSearchResult::url).toList();
        var matchedLocal = local.stream().filter(CampusSourcesReply::hasPublishedBody)
                .filter(source -> !webUrls.contains(source.getSourceUrl()))
                .filter(source -> !PublicSourceExcerpt.matchingDateText(focus, source.getContent()).isBlank()).toList();
        var match = forDateLookup(focus, matchedLocal, matchedWeb);
        if (match.isPresent()) {
            var reply = match.get();
            return incomplete && !localOnly
                    ? sourcesOnlyReply(reply.result().content() + "\n\n上一条还有来源暂时无法核对。", reply.local(), reply.web())
                    : reply;
        }
        if (matchedLocal.isEmpty() && matchedWeb.isEmpty()) {
            String message = localOnly ? "这次只核对校内资料，暂时没找到对应安排。"
                    : incomplete ? "上一条有来源暂时读不到，这个日期还核对不了。"
                    : "上一条引用里暂时没找到这个日期对应的安排。你指哪份通知？";
            return sourcesOnlyReply(message, List.of(), List.of());
        }
        String references = Stream.concat(IntStream.range(0, matchedLocal.size()).mapToObj(CampusSourcesReply::localReference),
                IntStream.range(0, matchedWeb.size()).mapToObj(CampusSourcesReply::webReference))
                .collect(java.util.stream.Collectors.joining(" "));
        return sourcesOnlyReply("上一条引用里不止一处提到这个日期。你想问哪项安排？ " + references, matchedLocal, matchedWeb);
    }

    static CampusSourcesReply reviewedExcerpt(RuntimeException failure, KnowledgeSearchResult source,
                                               PublicSourceExcerpt passage) {
        var quote = new CitedExcerpt(passage, "资料摘录", localReference(0));
        return format(failure, List.of(source), List.of(), Optional.of(quote));
    }

    static CampusSourcesReply officialExcerpt(RuntimeException failure, WebSearchResult source) {
        var quote = new CitedExcerpt(new PublicSourceExcerpt(source.content(), 0), "官网原文节选", webReference(0));
        return format(failure, List.of(), List.of(source), Optional.of(quote));
    }

    static CampusSourcesReply sourceLinks(RuntimeException failure, List<KnowledgeSearchResult> sources) {
        return format(failure, sources, List.of(), Optional.empty());
    }

    static CampusSourcesReply noticeHandoff(String message, List<KnowledgeSearchResult> local, List<WebSearchResult> web) {
        String reference = local.isEmpty() ? web.isEmpty() ? "" : " " + webReference(0) : " " + localReference(0);
        return sourcesOnlyReply(message + reference, local, web);
    }

    static CampusSourcesReply attachmentIndex(String question, WebSearchResult notice) {
        return noticeHandoff(attachmentNoticeMessage(question, notice), List.of(), List.of(notice));
    }

    private static String attachmentNoticeMessage(String question, WebSearchResult notice) {
        String answer = "具体安排还需核对附件，下载入口在官网通知里。";
        var files = notice.content().lines().toList();
        if (question.matches("(?s).*(?:发布时间|发布日期|什么时候发的|哪天发的|哪天发布的).*")) {
            var date = LocalDate.parse(notice.publishedDate());
            answer = "这份通知发布于" + date.format(DateTimeFormatter.ofPattern("uuuu年M月d日")) + "。";
        } else if (question.contains("大纲")) {
            var outlines = files.stream().filter(name -> name.contains("考试大纲")).toList();
            var major = outlines.stream().map(name -> name.replaceFirst("^\\d+[-—–－]\\s*", ""))
                    .filter(name -> name.indexOf("专业") > 0).map(name -> name.substring(0, name.indexOf("专业")))
                    .filter(question::contains).distinct().toList();
            if (major.size() == 1) {
                var subject = major.get(0);
                var matching = outlines.stream().filter(name -> name.contains(subject + "专业")).toList();
                var link = attachmentLink(notice, matching, "打开" + subject + "考试大纲");
                answer = link.isEmpty() ? subject + "的考试大纲在这份官网通知的附件列表里。" : "大纲正文还需核对。" + link;
            } else if (!outlines.isEmpty()) {
                answer = "官网通知列出了" + outlines.size() + "份考试大纲，点开可查看下载入口。";
            }
        } else {
            var mainFile = files.stream().filter(name -> name.replaceAll("\\s+", "")
                    .equals(notice.title().replaceAll("\\s+", "") + ".pdf")).toList();
            boolean registration = notice.title().contains("报名") && !mainFile.isEmpty();
            if (mainFile.isEmpty()) mainFile = files.stream().filter(name -> name.contains("考生须知")).toList();
            var link = attachmentLink(notice, mainFile, registration ? "打开官网报名方案" : "打开官网考生须知");
            if (!link.isEmpty()) answer = "具体安排还需核对附件。" + link;
        }
        return answer;
    }

    static CampusSourcesReply admissionComparison(String question, List<AdmissionScope> scopes,
                                                    List<KnowledgeSearchResult> local, List<WebSearchResult> web) {
        var reviewed = local.stream().filter(CampusSourcesReply::canCite).filter(CampusSourcesReply::isCurrentlyReviewed).toList();
        var official = web.stream().filter(source -> source.evidence() == Evidence.OFFICIAL_ARTICLE
                || source.evidence() == Evidence.OFFICIAL_ATTACHMENT_INDEX || source.evidence() == Evidence.OFFICIAL_INDEX_LINK).toList();
        var citedLocal = new ArrayList<KnowledgeSearchResult>();
        var citedWeb = new ArrayList<WebSearchResult>();
        var lines = new ArrayList<String>();
        boolean allVerified = true;
        for (var scope : scopes) {
            var sources = official.stream().filter(source -> scope.matchesTitle(question, source.title())).toList();
            var article = sources.stream().filter(WebSearchResult::hasOfficialBody)
                    .filter(source -> PublicKnowledgeCoverage.hasAdmissionScopeDetail(question, scope, source.title(), source.content()))
                    .findFirst().orElse(null);
            var saved = reviewed.stream().filter(source -> PublicKnowledgeCoverage.hasAdmissionScopeDetail(
                    question, scope, source.getTitle(), source.getContent())).findFirst().orElse(null);
            String line = "- **" + scope.label() + "** ";
            if (article != null) {
                line += admissionComparisonExcerpt(question, scope, article.title(), article.content())
                        + " " + webReference(citeOnce(citedWeb, article));
            } else if (saved != null) {
                line += admissionComparisonExcerpt(question, scope, saved.getTitle(), saved.getContent())
                        + " " + localReference(citeOnce(citedLocal, saved));
            } else {
                allVerified = false;
                var attachment = sources.stream().filter(source -> source.evidence() == Evidence.OFFICIAL_ATTACHMENT_INDEX).findFirst();
                var lead = attachment.orElseGet(() -> sources.stream().findFirst().orElse(null));
                if (lead == null) line += "暂未核实到对应公告。";
                else line += (attachment.isPresent() ? attachmentNoticeMessage(question, lead) : "已找到官网公告，具体安排待核实。")
                        + " " + webReference(citeOnce(citedWeb, lead));
            }
            lines.add(line);
        }
        return allVerified && !PublicKnowledgeCoverage.asksAdmissionTiming(question)
                ? null : sourcesOnlyReply(String.join("\n", lines), List.copyOf(citedLocal), List.copyOf(citedWeb));
    }

    private static String admissionComparisonExcerpt(String question, AdmissionScope scope, String title, String content) {
        return PublicKnowledgeCoverage.admissionTimingPassage(question, scope, title, content)
                .map(passage -> passage + "。").orElse("已核对公告正文。");
    }

    private static <T> int citeOnce(List<T> citations, T source) {
        int existing = citations.indexOf(source);
        if (existing >= 0) return existing;
        citations.add(source);
        return citations.size() - 1;
    }

    private static String attachmentLink(WebSearchResult notice, List<String> matchingNames, String label) {
        if (matchingNames.size() != 1) return "";
        String url = notice.attachmentLinks().get(matchingNames.get(0));
        return url == null ? "" : "[" + label + "](" + url + ")，按官网提示下载。";
    }

    private static CampusSourcesReply format(RuntimeException failure, List<KnowledgeSearchResult> local,
                                             List<WebSearchResult> web, Optional<CitedExcerpt> quote) {
        boolean onlyWebEntries = local.isEmpty()
                && web.stream().noneMatch(source -> source.evidence() == Evidence.OFFICIAL_ARTICLE);
        var answer = new StringBuilder(failureNotice(failure));
        if (quote.isPresent()) {
            var excerpt = quote.get();
            appendQuotation(answer, excerpt.label(), excerpt.citation(), excerpt.passage().text());
        } else {
            answer.append(onlyWebEntries ? "可以先从官网入口核对。" : "可以先看已找到的公开资料。");
        }
        String quotedReference = quote.map(CitedExcerpt::citation).orElse("");
        var otherReferences = Stream.concat(IntStream.range(0, local.size()).mapToObj(CampusSourcesReply::localReference),
                        IntStream.range(0, web.size()).mapToObj(CampusSourcesReply::webReference))
                .filter(reference -> !quotedReference.equals(reference))
                .toList();
        if (!otherReferences.isEmpty()) {
            answer.append(quote.isPresent() ? "\n\n" : " ").append(String.join(" ", otherReferences));
        }
        return sourcesOnlyReply(answer.toString(), local, web);
    }

    private static void appendQuotation(StringBuilder answer, String label, String citation, String passage) {
        answer.append("\n\n> **").append(label).append("** ").append(citation)
                .append("\n>\n> ").append(passage.replace("\n", "\n>\n> "));
    }

    static CampusSourcesReply sourcesOnlyReply(String answer, List<KnowledgeSearchResult> local,
                                                       List<WebSearchResult> web) {
        return new CampusSourcesReply(new AiModelResult("campus-sources", "sources-only", answer, 0, 0, 0), local, web);
    }

    private static String failureNotice(RuntimeException failure) {
        if (failure instanceof AiModelException) return "模型服务暂时不可用。";
        if (failure instanceof AiModelBusyException) return "模型服务暂时繁忙。";
        if (!(failure instanceof AiQuotaExceededException quota)) throw failure;
        return switch (quota.scope()) {
            case ACCOUNT_DAY -> "你今天的 AI 额度暂时不足。";
            case SITE_DAY -> "今天的 AI 服务额度暂时不足。";
            case SITE_MONTH -> "本月的 AI 服务额度暂时不足。";
        };
    }

    private record CitedExcerpt(PublicSourceExcerpt passage, String label, String citation) {}
    private record SourcePassage(KnowledgeSearchResult source, PublicSourceExcerpt passage) {}

    private static Optional<CitedExcerpt> excerpt(String question, List<KnowledgeSearchResult> local,
                                                  List<WebSearchResult> web) {
        var reviewed = IntStream.range(0, local.size())
                .filter(index -> isCurrentlyReviewed(local.get(index)))
                .mapToObj(index -> PublicSourceExcerpt.select(question, local.get(index).getTitle(), local.get(index).getContent())
                        .map(passage -> new CitedExcerpt(passage, "资料摘录", localReference(index))))
                .flatMap(Optional::stream);
        var official = IntStream.range(0, web.size())
                .filter(index -> web.get(index).evidence() == Evidence.OFFICIAL_ARTICLE)
                .mapToObj(index -> PublicSourceExcerpt.select(question, web.get(index).title(), web.get(index).content())
                        .map(passage -> new CitedExcerpt(passage, "官网原文节选", webReference(index))))
                .flatMap(Optional::stream);
        return Stream.concat(reviewed, official)
                .max(Comparator.comparingInt(source -> source.passage().relevance()));
    }

    private static String localReference(int index) {
        return "[资料" + (index + 1) + "]";
    }

    private static String webReference(int index) {
        return "[网络" + (index + 1) + "]";
    }

    static boolean canCite(KnowledgeSearchResult source) {
        return "PUBLISHED".equals(source.getDocumentStatus()) && source.getChunkId() != null && isLink(source.getSourceUrl());
    }

    static boolean hasPublishedBody(KnowledgeSearchResult source) {
        return "PUBLISHED".equals(source.getDocumentStatus()) && source.getContent() != null
                && !source.getContent().isBlank();
    }

    static boolean hasActivePublishedBody(KnowledgeSearchResult source) {
        return hasPublishedBody(source) && source.getBusinessStatus() == BusinessStatus.ACTIVE;
    }

    static boolean isCurrentlyReviewed(KnowledgeSearchResult source) {
        return source.getBusinessStatus() == BusinessStatus.ACTIVE && source.getReviewStatus() == ReviewStatus.CURRENT;
    }

    private static boolean isLink(String value) {
        if (value == null) return false;
        try {
            var uri = URI.create(value);
            return uri.getHost() != null && uri.getRawUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
