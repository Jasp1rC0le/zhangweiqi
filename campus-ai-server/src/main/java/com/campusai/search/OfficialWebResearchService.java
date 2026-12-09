package com.campusai.search;

import com.campusai.dto.WebSourceResponse;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.mapper.SchoolMapper;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Service
public class OfficialWebResearchService {
    private static final int MAX_SOURCES = 5;
    private static final int MAX_ORIGINAL_READS = 3;
    private final WebSearchService web;
    private final SchoolMapper schools;
    private final OfficialWebArticleReader articles;
    private final CampusExamNoticeSource campusExam;

    @Autowired
    public OfficialWebResearchService(WebSearchService web, SchoolMapper schools) {
        this(web, schools, new OfficialWebArticleReader());
    }

    OfficialWebResearchService(WebSearchService web, SchoolMapper schools, OfficialWebArticleReader articles) {
        this(web, schools, articles, new CampusExamNoticeSource(articles));
    }

    private OfficialWebResearchService(WebSearchService web, SchoolMapper schools, OfficialWebArticleReader articles,
                                       CampusExamNoticeSource campusExam) {
        this.web = web;
        this.schools = schools;
        this.articles = articles;
        this.campusExam = campusExam;
    }

    public OfficialWebResearchService observingSearches(Consumer<WebSearchOutcome.State> observer) {
        return new OfficialWebResearchService(WebSearchOutcome.observe(web, observer), schools, articles, campusExam);
    }
    public String knowledgeQuery(Long schoolId,String question) {
        if(PublicKnowledgeCoverage.requiresLocalOnly(question))return question;
        var plan=plan(schoolId,question);
        return plan.officialOnly() && !plan.restrictProvider() && !plan.query().isEmpty() ? plan.query() : question;
    }
    public List<WebSearchResult> search(Long schoolId,String question) {
        return search(schoolId, question, null, null);
    }

    static boolean supportsProvidedNotice(String url) {
        String publication = OfficialWebArticleReader.cetPublicationUrl(url);
        return CetAdmissionNotice.acceptsUrl(publication)
                || OfficialWebArticleReader.supports(publication) && !publication.endsWith("/");
    }

    public WebSearchOutcome readProvidedNotices(ProvidedOfficialNotice request) {
        // The notice reader supplies its existing exact path allowlist, byte cap, TLS and no-redirect policy.
        var results = request.urls().stream().map(OfficialWebArticleReader::cetPublicationUrl)
                .filter(OfficialWebResearchService::supportsProvidedNotice).distinct().limit(MAX_ORIGINAL_READS)
                .map(url -> readProvidedNotice(url, request.focus())).flatMap(Optional::stream).toList();
        var state = results.isEmpty() ? WebSearchOutcome.State.UNAVAILABLE
                : results.size() < request.linkCount() ? WebSearchOutcome.State.PARTIAL : WebSearchOutcome.State.COMPLETED;
        return new WebSearchOutcome(state, results);
    }

    private Optional<WebSearchResult> readProvidedNotice(String url, String question) {
        if (CetAdmissionNotice.acceptsUrl(url)) {
            return articles.readCetAdmissionNotice(url).map(article -> articleResult(article, url, question));
        }
        var read = articles.inspectReferenced(url);
        return read.article().map(article -> articleResult(article, url, question))
                .or(() -> read.attachments().map(index -> attachmentResult(index, url)));
    }

    public boolean canReopen(String url) {
        String publication = OfficialWebArticleReader.publicationUrl(url);
        return OfficialWebArticleReader.supports(publication) && !publication.endsWith("/");
    }

    public Optional<WebSearchResult> readCetAdmissionNotice(String url, CetAdmissionNotice notice) {
        return articles.readCetAdmissionNotice(url)
                .filter(article -> notice.matchesNotice(article.title()))
                .flatMap(article -> notice.excerpt(article.text()).map(excerpt -> new WebSearchResult(
                        article.title(), url, excerpt.text(), article.publishedDate(), Evidence.OFFICIAL_ARTICLE)));
    }

    Optional<CetScoreNotice.Release> findCetScoreNotice(PublicWebQueryPlanner.CetPeriod period, LocalDate today) {
        return campusExam.scoreNotice(period, today);
    }

    public Optional<WebSearchResult> readReferencedOriginal(WebSourceResponse source, String question) {
        if (source.getEvidence() == Evidence.OFFICIAL_ATTACHMENT_INDEX && canReopen(source.getUrl())) {
            String url = source.getUrl();
            var read = articles.inspectReferenced(url);
            return read.article().filter(article -> samePublication(source, article.title(), article.publishedDate()))
                    .map(article -> articleResult(article, url, question))
                    .or(() -> read.attachments().filter(index -> samePublication(source, index.title(), index.publishedDate()))
                            .map(index -> attachmentResult(index, url)));
        }
        return verifiedReference(source).map(article -> articleResult(article,
                OfficialWebArticleReader.cetPublicationUrl(source.getUrl()), question));
    }

    public Optional<WebSearchResult> readReferencedDate(WebSourceResponse source, String question) {
        return verifiedReference(source).map(article -> new WebSearchResult(article.title(),
                OfficialWebArticleReader.cetPublicationUrl(source.getUrl()),
                PublicSourceExcerpt.matchingDateText(question, article.text()), article.publishedDate(), Evidence.OFFICIAL_ARTICLE));
    }

    private Optional<OfficialWebArticleReader.Article> verifiedReference(WebSourceResponse source) {
        if (source.getEvidence() != Evidence.OFFICIAL_ARTICLE && source.getEvidence() != Evidence.OFFICIAL_INDEX_LINK)
            return Optional.empty();
        String url = OfficialWebArticleReader.cetPublicationUrl(source.getUrl());
        Optional<OfficialWebArticleReader.Article> original;
        if (CetAdmissionNotice.acceptsUrl(url)) {
            original = articles.readCetAdmissionNotice(url);
        } else if (OfficialWebArticleReader.supports(url) && !url.endsWith("/")) {
            original = articles.readReferenced(url);
        } else {
            return Optional.empty();
        }
        return original.filter(article -> samePublication(source, article.title(), article.publishedDate()));
    }

    private static boolean samePublication(WebSourceResponse source, String title, String publishedDate) {
        return comparableTitle(source.getTitle()).equals(comparableTitle(title))
                && (source.getPublishedDate() == null || source.getPublishedDate().isBlank()
                || source.getPublishedDate().equals(publishedDate));
    }

    private static String comparableTitle(String title) {
        return Normalizer.normalize(Objects.toString(title, ""), Normalizer.Form.NFKC).replaceAll("[\\s\\p{Z}]+", "");
    }

    public List<String> planPublicScope(Long schoolId, String question) {
        return plan(schoolId, question).allowedDomains();
    }

    public Optional<List<WebSearchResult>> searchLibraryAccessUpdate(Long schoolId, String question,
            String previousUserQuestion, String resolvedQuestion) {
        return PublicWebQueryPlanner.libraryDigitalPlan(question, schoolName(schoolId), previousUserQuestion, resolvedQuestion)
                .map(plan -> search(plan, question, question));
    }

    public boolean usesZhongdeAcademicNotices(Long schoolId) {
        return PublicWebQueryPlanner.SCHOOL.equals(schoolName(schoolId));
    }

    public List<WebSearchResult> searchCourseApplicationNotice(String focus) {
        var plan = new PublicWebQueryPlanner.Plan(PublicWebQueryPlanner.SCHOOL + " " + focus,
                List.of("jwc.tsguas.edu.cn"), true, false, true);
        return search(plan, focus, focus);
    }

    public Optional<List<WebSearchResult>> searchUpgradeAdmissionFollowUp(Long schoolId, String focus) {
        var plan = plan(schoolId, focus);
        return plan.upgradeAdmission() ? Optional.of(search(plan, focus, focus)) : Optional.empty();
    }

    public Optional<List<WebSearchResult>> searchTransferNotices(Long schoolId, String question,
            String previousUserQuestion, String resolvedQuestion, List<KnowledgeSearchResult> local, boolean refresh) {
        var plans = PublicWebQueryPlanner.transferPlans(question, schoolName(schoolId), previousUserQuestion, resolvedQuestion);
        if (plans.isEmpty()) return Optional.empty();
        // Evidence about a past application or a student's cohort cannot confirm a different application year.
        return Optional.of(plans.stream()
                .filter(plan -> refresh || local.stream().noneMatch(row -> plan.acceptsTransferArchive(row.getSourceUrl(), row.getTitle())))
                .flatMap(plan -> search(plan, question, question).stream().limit(1))
                .toList());
    }

    public Optional<WebSearchResult> reopenForResolvedTopic(Long schoolId, String question, String context,
                                                           List<WebSourceResponse> previousSources) {
        if (context == null || previousSources.isEmpty()) return Optional.empty();
        var scope = plan(schoolId, context);
        if (!scope.restrictProvider()) return Optional.empty();
        var period = scope.cetPeriod();
        return previousSources.stream()
                .filter(source -> scope.accepts(source.getUrl(), source.getTitle()))
                .filter(source -> period == null || period.matches(source.getTitle(), ""))
                .filter(source -> PublicWebQueryPlanner.noticeMatchesCycle(context, source.getTitle())
                        && PublicWebQueryPlanner.noticeMatchesCycle(question, source.getTitle()))
                .filter(source -> {
                    var notice = PublicWebQueryPlanner.plan(source.getTitle(), null);
                    return notice.restrictProvider() && notice.allowedDomains().equals(scope.allowedDomains());
                })
                .findFirst().flatMap(source -> reopen(schoolId, question, context, source));
    }

    public Optional<WebSearchResult> reopen(Long schoolId, String question, String context, WebSourceResponse source) {
        if (!web.isAvailable() || !canReopen(source.getUrl())) return Optional.empty();
        String publication = OfficialWebArticleReader.publicationUrl(source.getUrl());
        String school = schoolName(schoolId);
        var requested = PublicWebQueryPlanner.plan(question, school);
        var resolved = context == null ? requested : PublicWebQueryPlanner.plan(context, school);
        // Context is usable for tailoring a local excerpt, never as a provider request or a new URL.
        if (requested.query().isEmpty() || resolved.query().isEmpty()
                || !requested.accepts(source.getUrl(), source.getTitle())
                || !resolved.accepts(source.getUrl(), source.getTitle())
                || !requested.accepts(publication, source.getTitle())
                || !resolved.accepts(publication, source.getTitle())
                || resolved.cetExam() && !PublicWebQueryPlanner.cetNotice(source.getTitle())
                || resolved.civilAuthority() != null && !resolved.civilAuthority().matchesNotice(source.getTitle())
                || (requested.requiresCetNotice() && !PublicWebQueryPlanner.noticeMatchesCycle(requested.query(), source.getTitle()))
                || (resolved.requiresCetNotice() && !PublicWebQueryPlanner.noticeMatchesCycle(resolved.query(), source.getTitle()))
                || !PublicWebQueryPlanner.noticeMatchesCycle(question, source.getTitle())
                || !PublicWebQueryPlanner.noticeMatchesCycle(context, source.getTitle())) return Optional.empty();
        return articles.read(publication)
                .filter(article -> requested.accepts(publication, article.title())
                        && resolved.accepts(publication, article.title())
                        && verifiedCivilNotice(resolved, article)
                        && (!resolved.cetExam() || PublicWebQueryPlanner.cetNotice(article.title()))
                        && (!requested.requiresCetNotice() || cetNoticeEvidence(requested, article.title(), article.text(),
                                PublicWebQueryPlanner.explicitYears(requested.query())))
                        && (!resolved.requiresCetNotice() || cetNoticeEvidence(resolved, article.title(), article.text(),
                                PublicWebQueryPlanner.explicitYears(resolved.query())))
                        && PublicWebQueryPlanner.noticeMatchesCycle(question, article.title())
                        && PublicWebQueryPlanner.noticeMatchesCycle(context, article.title()))
                .map(article -> resolved.civilAuthority() == null
                        ? articleResult(article, publication, context == null ? question : context)
                        : civilArticleResult(article, publication, context == null ? question : context));
    }

    public List<WebSearchResult> search(Long schoolId, String question, String previousPublicQuestion, String resolvedFollowUp) {
        var plans = PublicWebQueryPlanner.plans(question, schoolName(schoolId), previousPublicQuestion, resolvedFollowUp);
        String evidenceQuestion = resolvedFollowUp == null ? question : resolvedFollowUp;
        if (plans.size() == 1) return search(plans.get(0), question, evidenceQuestion);
        // One result per authority keeps a comparison from exhausting its source budget on the first exam.
        return plans.stream().flatMap(plan -> search(plan, question, evidenceQuestion).stream().limit(1)).toList();
    }

    public List<WebSearchResult> retryCivilServiceTopic(Long schoolId, String question, String context,
                                                       List<WebSourceResponse> previousSources) {
        if (context == null || previousSources.isEmpty()) return List.of();
        var resolved = plan(schoolId, context);
        if (resolved.civilAuthority() == null || resolved.recruitmentYear() == null) return List.of();
        boolean verifiedCycle = previousSources.stream().anyMatch(source ->
                resolved.accepts(source.getUrl(), source.getTitle())
                        && resolved.civilAuthority().matchesNotice(source.getTitle())
                        && matchesRecruitmentYear(resolved, source.getTitle(), ""));
        if (!verifiedCycle) return List.of();
        // The generated question stays in the reader. It can recover an authority and year already verified here.
        return search(resolved, question, context);
    }

    private List<WebSearchResult> search(PublicWebQueryPlanner.Plan plan, String question, String evidenceQuestion) {
        if(plan.query().isEmpty())return List.of();
        String query = plan.cetTicket() && plan.restrictProvider()
                ? PublicWebQueryPlanner.cetAuthorityQuery(plan.query()) : plan.query();
        var rows = plan.restrictProvider() ? web.search(query, plan.allowedDomains()) : web.search(query);
        if (rows == null) rows = List.of();
        if (plan.civilAuthority() != null) {
            // The latest user's time/action wins. A short ellipsis can use the locally resolved intent.
            String focus = PublicWebQueryPlanner.isCivilServiceQuestion(question) ? question : evidenceQuestion;
            return civilServiceEvidence(plan, focus, rows);
        }
        var years = plan.restrictProvider() ? PublicWebQueryPlanner.explicitYears(plan.query()) : List.<String>of();
        var seen=new HashSet<String>();
        var ranked = rows.stream().filter(OfficialWebResearchService::usableSearchResult)
                .filter(r -> r.url() != null && plan.accepts(r.url(), r.title()))
                .map(r -> readablePublication(plan, r))
                .filter(r -> seen.add(OfficialWebDestination.find(r.url()).map(OfficialWebDestination::url).orElse(r.url())))
                .filter(r -> !plan.requiresCetNotice() || cetNoticeEvidence(plan, r.title(), r.content(), years))
                .sorted(Comparator.comparingInt((WebSearchResult r) -> yearRank(r, years))
                        .thenComparingInt(r -> sourceRank(r.url(), plan)))
                .toList();
        // Check supported originals even when a conversational question used general search.
        // A dedicated public notice index remains available when the general search provider is down.
        boolean canReadOriginals = ((plan.restrictProvider() || ranked.stream().anyMatch(hit -> canReopen(hit.url())))
                && web.isAvailable())
                || ((plan.usesFixedCetIndexes() || plan.upgradeAdmission()) && web.permitsOfficialReads());
        var sources = ranked;
        if (canReadOriginals) {
            if (plan.upgradeAdmission()) {
                String focus = PublicKnowledgeCoverage.upgradeAdmissionQuestion(question, evidenceQuestion);
                sources = readAdmissionEvidence(plan, ranked, years, Objects.requireNonNullElse(focus, question));
            } else {
                sources = readOfficialEvidence(plan, ranked, years);
            }
        }
        var links = sources.stream().limit(MAX_SOURCES).map(hit -> webEvidence(plan, hit)).toList();
        if (plan.upgradeAdmission() && links.isEmpty()) return List.of(OfficialWebDestination.SCHOOL_ADMISSIONS.link());
        return addCampusFundingEntries(links, plan.campusFundingEntries());
    }

    private static WebSearchResult readablePublication(PublicWebQueryPlanner.Plan plan, WebSearchResult hit) {
        String url = OfficialWebArticleReader.publicationUrl(hit.url());
        if (url.equals(hit.url()) || !plan.accepts(url, hit.title())) return hit;
        return new WebSearchResult(hit.title(), url, hit.content(), hit.publishedDate(), hit.evidence());
    }

    private static List<WebSearchResult> addCampusFundingEntries(List<WebSearchResult> links,
                                                                List<OfficialWebDestination> entries) {
        if (entries.isEmpty()) return links;
        var entryUrls = entries.stream().map(OfficialWebDestination::url).toList();
        var found = links.stream().map(WebSearchResult::url).toList();
        var missing = entries.stream().filter(entry -> !found.contains(entry.url()))
                .map(OfficialWebDestination::link);
        return Stream.concat(links.stream(), missing)
                .sorted(Comparator.comparingInt(source -> source.evidence() == Evidence.OFFICIAL_ARTICLE
                        ? 0 : entryUrls.contains(source.url()) ? 1 : 2))
                .limit(MAX_SOURCES).toList();
    }

    private static boolean usableSearchResult(WebSearchResult result) {
        return result != null && !OfficialWebArticleReader.isWithdrawalMessage(result.title())
                && !OfficialWebArticleReader.isWithdrawalMessage(result.content());
    }

    private List<WebSearchResult> civilServiceEvidence(PublicWebQueryPlanner.Plan plan, String question,
                                                      List<WebSearchResult> rows) {
        var candidates = rows.stream().filter(OfficialWebResearchService::usableSearchResult)
                .filter(row -> row.url() != null && plan.accepts(row.url(), row.title()))
                .filter(row -> eligibleCivilCandidate(plan, row))
                .sorted(Comparator.comparingInt((WebSearchResult row) -> yearRank(row,
                                plan.recruitmentYear() == null ? List.of() : List.of(plan.recruitmentYear())))
                        .thenComparingInt(row -> sourceRank(row.url(), plan)))
                .toList();
        var rejected = new HashSet<String>();
        if (web.isAvailable()) {
            var urls = candidates.stream().map(WebSearchResult::url).distinct()
                    .filter(this::canReopen).limit(MAX_ORIGINAL_READS).toList();
            for (String url : urls) {
                var checked = articles.inspect(url);
                if (checked.withdrawn()) rejected.add(url);
                if (checked.article().isEmpty()) continue;
                var article = checked.article().get();
                if (verifiedCivilNotice(plan, article)) return List.of(civilArticleResult(article, url, question));
                rejected.add(url);
            }
        }
        // Only a correctly named recruitment notice with a matching cycle may support a fallback answer.
        return candidates.stream().filter(row -> !rejected.contains(row.url()))
                .filter(row -> plan.civilAuthority().matchesNotice(row.title())
                && matchesRecruitmentYear(plan, row.title(), row.content()))
                .limit(1).map(OfficialWebResearchService::officialIndexLink).toList();
    }

    private WebSearchResult webEvidence(PublicWebQueryPlanner.Plan plan, WebSearchResult hit) {
        if (hit.evidence() == Evidence.OFFICIAL_ARTICLE || hit.evidence() == Evidence.OFFICIAL_ATTACHMENT_INDEX) return hit;
        return plan.officialOnly() || canReopen(hit.url()) || PublicWebQueryPlanner.matchesDomain(hit.url(), "tsguas.edu.cn")
                ? officialIndexLink(hit) : hit;
    }

    private static WebSearchResult officialIndexLink(WebSearchResult hit) {
        // Keep navigable evidence when the original is unavailable without sending cached claims to the answer model.
        return OfficialWebDestination.find(hit.url()).map(OfficialWebDestination::link)
                .orElseGet(() -> new WebSearchResult(hit.title(), hit.url(), "", "", Evidence.OFFICIAL_INDEX_LINK));
    }

    private static boolean eligibleCivilCandidate(PublicWebQueryPlanner.Plan plan, WebSearchResult row) {
        if (row.title() == null || !PublicWebQueryPlanner.noticeMatchesCycle(plan.query(), row.title())) return false;
        if (plan.civilAuthority().matchesNotice(row.title())) return true;
        if (!OfficialWebArticleReader.supports(row.url())) return false;
        if (plan.civilAuthority().matchesNotice(Objects.toString(row.content(), ""))) return true;
        // This portal indexes its category title. The original heading determines the authority and year.
        return plan.civilAuthority() == PublicWebQueryPlanner.CivilServiceAuthority.TIANJIN
                && row.url().startsWith("https://www.tj.gov.cn/") && row.title().startsWith("招考");
    }

    private static boolean verifiedCivilNotice(PublicWebQueryPlanner.Plan plan, OfficialWebArticleReader.Article article) {
        return plan.civilAuthority() == null || plan.civilAuthority().matchesNotice(article.title())
                && matchesRecruitmentYear(plan, article.title(), article.text());
    }

    private static boolean matchesRecruitmentYear(PublicWebQueryPlanner.Plan plan, String title, String content) {
        if (plan.recruitmentYear() == null) return true;
        return PublicWebQueryPlanner.explicitYears(title).contains(plan.recruitmentYear())
                || PublicWebQueryPlanner.explicitYears(title).isEmpty()
                && Objects.toString(content, "").contains(plan.recruitmentYear() + "年度考试录用公务员");
    }

    private List<WebSearchResult> readOfficialEvidence(PublicWebQueryPlanner.Plan plan, List<WebSearchResult> ranked, List<String> years) {
        var sources = new ArrayList<WebSearchResult>();
        var inspected = new HashSet<String>();
        boolean fixedCet = plan.usesFixedCetIndexes();
        boolean campusCet = fixedCet && PublicWebQueryPlanner.refersToCampusCet(plan.query());
        boolean campusFirst = campusCet && ranked.stream().noneMatch(hit -> yearRank(hit, years) <= 1
                && canReopen(hit.url()) && PublicWebQueryPlanner.matchesDomain(hit.url(), "jwc.tsguas.edu.cn"));
        var earlyCampusCandidates = campusFirst ? campusExam.candidates(plan, true) : List.<WebSearchResult>of();
        if (campusFirst) addCetIndexEvidence(plan, years, sources, inspected, earlyCampusCandidates, 1);
        // Until we have the requested evidence, keep part of the same read budget for the official index.
        int beforeCetFallback = Math.min(MAX_ORIGINAL_READS - 1, inspected.size() + 1);
        for (var hit : ranked) {
            if (sources.size() == MAX_SOURCES) break;
            if (inspected.contains(hit.url())) continue;
            boolean needsCetFallback = fixedCet && (campusCet ? !hasCampusCetArticle(sources)
                    : sources.stream().noneMatch(WebSearchResult::hasOfficialBody));
            int readLimit = needsCetFallback ? beforeCetFallback : MAX_ORIGINAL_READS;
            if (inspected.size() >= readLimit || yearRank(hit, years) > 1 || !canReopen(hit.url())) {
                sources.add(hit);
                continue;
            }
            inspected.add(hit.url());
            var checked = articles.inspect(hit.url());
            if (checked.withdrawn()) continue;
            if (checked.attachments().isPresent()) {
                var index = checked.attachments().get();
                if (plan.accepts(hit.url(), index.title())) sources.add(attachmentResult(index, hit.url()));
            } else if (checked.article().isEmpty()) sources.add(hit);
            else verifiedArticle(hit.url(), checked.article().get(), plan, years).ifPresent(sources::add);
        }
        if (campusCet && !hasCampusCetArticle(sources)) {
            int campusLimit = plan.requiresCampusCetNotice() || sources.stream().anyMatch(WebSearchResult::hasOfficialBody)
                    ? MAX_ORIGINAL_READS : MAX_ORIGINAL_READS - 1;
            if (inspected.size() < campusLimit) {
                var candidates = campusFirst ? earlyCampusCandidates : campusExam.candidates(plan, true);
                addCetIndexEvidence(plan, years, sources, inspected, candidates, campusLimit);
            }
        }
        if (fixedCet && inspected.size() < MAX_ORIGINAL_READS
                && sources.stream().noneMatch(WebSearchResult::hasOfficialBody)) {
            addCetIndexEvidence(plan, years, sources, inspected, campusExam.candidates(plan, false), MAX_ORIGINAL_READS);
        }
        return sources.stream().limit(MAX_SOURCES).toList();
    }

    private static boolean hasCampusCetArticle(List<WebSearchResult> sources) {
        return sources.stream().anyMatch(hit -> hit.hasOfficialBody()
                && PublicWebQueryPlanner.matchesDomain(hit.url(), "jwc.tsguas.edu.cn"));
    }

    private List<WebSearchResult> readAdmissionEvidence(PublicWebQueryPlanner.Plan plan, List<WebSearchResult> ranked,
                                                        List<String> years, String focus) {
        var order = Comparator.comparingInt((WebSearchResult row) -> PublicKnowledgeCoverage.admissionNoticeRank(plan.query(), row.title()));
        var scopes = PublicKnowledgeCoverage.admissionScopes(focus);
        var provider = ranked.stream().filter(row -> appliesToAdmissionScope(focus, scopes, row.title())).sorted(order).toList();
        var inspected = new HashSet<String>();
        var sources = new ArrayList<WebSearchResult>();
        boolean comparison = scopes.size() > 1;
        if (!comparison && !provider.isEmpty() && inspectAdmission(plan, focus, provider.get(0), inspected, sources)) {
            return sources;
        }
        // The index gets a chance even when the provider has several stale copies of a notice.
        var indexes = articles.readAdmissionNoticeIndex(years).stream();
        if (years.size() > 1 && years.contains("2026")) {
            indexes = Stream.concat(indexes, articles.readAdmissionNoticeIndex(List.of("2026")).stream());
        }
        var indexed = indexes
                .flatMap(page -> page.select("a[href]:has(h3)").stream())
                .map(link -> new WebSearchResult(link.select("h3").text(), link.absUrl("href"), "", "", Evidence.OFFICIAL_INDEX_LINK))
                .filter(row -> plan.accepts(row.url(), row.title()))
                .filter(row -> appliesToAdmissionScope(focus, scopes, row.title()))
                .map(row -> readablePublication(plan, row))
                .sorted(order).toList();
        var candidates = Stream.concat(indexed.stream(), provider.stream()).toList();
        int readLimit = Math.min(MAX_SOURCES, Math.max(MAX_ORIGINAL_READS, scopes.size()));
        if (comparison) {
            // Give each requested year and candidate category a chance before reading alternatives.
            var preferred = candidates.stream().sorted(order).toList();
            for (var scope : scopes) {
                if (inspected.size() >= readLimit) break;
                if (sources.stream().anyMatch(row -> scope.matchesTitle(focus, row.title()) && admissionEvidenceRank(row, focus) < 3))
                    continue;
                preferred.stream().filter(row -> !inspected.contains(row.url()) && scope.matchesTitle(focus, row.title()))
                        .findFirst().ifPresent(row -> inspectAdmission(plan, focus, row, inspected, sources));
            }
        }
        for (var row : candidates) {
            if (inspected.size() >= readLimit) break;
            if (comparison && scopes.stream().filter(scope -> scope.matchesTitle(focus, row.title())).allMatch(scope ->
                    sources.stream().anyMatch(source -> source.hasOfficialBody() && PublicKnowledgeCoverage.hasAdmissionScopeDetail(
                            focus, scope, source.title(), source.content())))) continue;
            if (inspectAdmission(plan, focus, row, inspected, sources) && !comparison) break;
        }
        return sources.stream().sorted(Comparator.comparingInt((WebSearchResult row) -> admissionEvidenceRank(row, focus))
                .thenComparing(order)).toList();
    }

    private static boolean appliesToAdmissionScope(String question, List<PublicKnowledgeCoverage.AdmissionScope> scopes, String title) {
        return scopes.isEmpty() || scopes.stream().anyMatch(scope -> scope.matchesTitle(question, title));
    }

    private boolean inspectAdmission(PublicWebQueryPlanner.Plan plan, String focus, WebSearchResult row,
                                     Set<String> inspected, List<WebSearchResult> sources) {
        String url = row.url();
        if (!inspected.add(url)) return false;
        var checked = articles.inspect(url);
        if (checked.withdrawn()) return false;
        if (checked.article().isPresent()) {
            var original = checked.article().get();
            if (!plan.accepts(url, original.title()) || !PublicKnowledgeCoverage.matchesUpgradeAdmission(focus, original.title())) return false;
            var verified = articleResult(original, url, focus);
            sources.add(verified);
            return PublicKnowledgeCoverage.hasRequestedAdmissionDetail(focus, verified.content());
        }
        if (checked.attachments().isPresent()) {
            var index = checked.attachments().get();
            if (plan.accepts(url, index.title()) && PublicKnowledgeCoverage.matchesUpgradeAdmission(focus, index.title()))
                sources.add(attachmentResult(index, url));
        } else {
            sources.add(officialIndexLink(row));
        }
        return false;
    }

    private static int admissionEvidenceRank(WebSearchResult row, String focus) {
        if (row.hasOfficialBody() && PublicKnowledgeCoverage.hasRequestedAdmissionDetail(focus, row.content())) return 0;
        if (row.evidence() == Evidence.OFFICIAL_ATTACHMENT_INDEX) return 1;
        return row.hasOfficialBody() ? 2 : 3;
    }

    private void addCetIndexEvidence(PublicWebQueryPlanner.Plan plan, List<String> years,
                                    List<WebSearchResult> sources, Set<String> inspected,
                                    List<WebSearchResult> candidates, int readLimit) {
        for (var candidate : candidates) {
            if (inspected.size() >= readLimit) return;
            String url = candidate.url();
            if (!inspected.add(url)) continue;
            var original = articles.inspect(url);
            if (original.withdrawn()) {
                sources.removeIf(hit -> hit.url().equals(url));
                continue;
            }
            var verified = original.article().flatMap(article -> verifiedArticle(url, article, plan, years));
            if (verified.isPresent()) {
                sources.removeIf(hit -> hit.url().equals(url));
                sources.add(0, verified.get());
                return;
            }
        }
    }

    private static Optional<WebSearchResult> verifiedArticle(String url, OfficialWebArticleReader.Article article,
                                                              PublicWebQueryPlanner.Plan plan, List<String> years) {
        if (!plan.accepts(url, article.title())
                || plan.requiresCetNotice() && !cetNoticeEvidence(plan, article.title(), article.text(), years)) return Optional.empty();
        return Optional.of(articleResult(article, url, plan.query()));
    }

    private static boolean cetNoticeEvidence(PublicWebQueryPlanner.Plan plan, String title, String content, List<String> years) {
        if (!PublicWebQueryPlanner.cetNotice(title) || !PublicWebQueryPlanner.noticeMatchesCycle(plan.query(), title)) return false;
        var period = plan.cetPeriod();
        if (period != null) return period.matches(title, content);
        return years.size() != 1 || PublicWebQueryPlanner.explicitYears(title).contains(years.get(0))
                || PublicWebQueryPlanner.explicitYears(Objects.toString(content, "")).contains(years.get(0));
    }

    private static WebSearchResult articleResult(OfficialWebArticleReader.Article article, String url, String query) {
        return new WebSearchResult(article.title(), url, OfficialWebArticleReader.excerpt(article, query),
                article.publishedDate(), Evidence.OFFICIAL_ARTICLE);
    }

    private static WebSearchResult attachmentResult(OfficialWebArticleReader.AttachmentIndex index, String url) {
        return new WebSearchResult(index.title(), url, String.join("\n", index.names()),
                index.publishedDate(), Evidence.OFFICIAL_ATTACHMENT_INDEX, index.links());
    }

    private static WebSearchResult civilArticleResult(OfficialWebArticleReader.Article article, String url, String focus) {
        return new WebSearchResult(article.title(), url,
                OfficialWebArticleReader.civilNoticeExcerpt(article, focus), article.publishedDate(), Evidence.OFFICIAL_ARTICLE);
    }
    private PublicWebQueryPlanner.Plan plan(Long schoolId,String question) {
        return PublicWebQueryPlanner.plan(question, schoolName(schoolId));
    }

    private String schoolName(Long schoolId) {
        var school = schoolId == null ? null : schools.findActiveById(schoolId);
        return school == null ? null : school.getName();
    }
    private static int yearRank(WebSearchResult result, List<String> years) {
        if (years.size() != 1) return 0;
        String year = years.get(0);
        if (PublicWebQueryPlanner.explicitYears(Objects.toString(result.title(), "")).contains(year)) return 0;
        if (PublicWebQueryPlanner.explicitYears(Objects.toString(result.content(), "")).contains(year)) return 1;
        return 2;
    }

    private static int sourceRank(String url,PublicWebQueryPlanner.Plan plan) {
        if (plan.restrictProvider()) {
            for (int index = 0; index < plan.allowedDomains().size(); index++)
                if (PublicWebQueryPlanner.matchesDomain(url, plan.allowedDomains().get(index))) return index;
        }
        if (plan.allowedDomains().contains("tsguas.edu.cn") && PublicWebQueryPlanner.matchesDomain(url, "tsguas.edu.cn")) return 0;
        return PublicWebQueryPlanner.matchesDomain(url, "gov.cn") ? 1 : 2;
    }
}
