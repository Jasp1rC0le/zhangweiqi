package com.campusai.search;

import com.campusai.search.model.WebSearchResult;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Known school and exam authority indexes can recover notices omitted by the search provider. */
final class CampusExamNoticeSource {
    private static final long INDEX_AGE_NANOS = Duration.ofMinutes(10).toNanos();
    private final OfficialWebArticleReader reader;
    private Index campusIndex;
    private Index nationalIndex;

    CampusExamNoticeSource(OfficialWebArticleReader reader) {
        this.reader = reader;
    }

    List<WebSearchResult> candidates(PublicWebQueryPlanner.Plan plan, boolean campus) {
        var period = plan.cetPeriod();
        if (period == null || (campus ? !plan.usesFixedCetIndexes() || !PublicWebQueryPlanner.refersToCampusCet(plan.query())
                                      : !plan.allowedDomains().contains("neea.edu.cn") || plan.requiresCampusCetNotice())) {
            return List.of();
        }
        return notices(campus).stream()
                .filter(notice -> PublicWebQueryPlanner.cetNotice(notice.title()) && period.matches(notice.title(), ""))
                .sorted(java.util.Comparator.comparing(notice -> !notice.title().contains("报名")))
                .toList();
    }

    Optional<CetScoreNotice.Release> scoreNotice(PublicWebQueryPlanner.CetPeriod period, LocalDate today) {
        return notices(false).stream()
                .filter(notice -> CetScoreNotice.matches(notice.title()) && period.matches(notice.title(), ""))
                .limit(2)
                .flatMap(notice -> reader.readReferenced(notice.url()).flatMap(
                        article -> CetScoreNotice.parse(article, notice.url(), period, today)).stream())
                .findFirst();
    }

    private synchronized List<WebSearchResult> notices(boolean campus) {
        long now = System.nanoTime();
        var index = campus ? campusIndex : nationalIndex;
        if (index != null && now - index.loadedAt() < INDEX_AGE_NANOS) return index.notices();
        var page = campus ? reader.readAcademicNoticeIndex() : reader.readCetNoticeIndex();
        if (page.isEmpty()) return List.of();
        var notices = page.get().select("a[href][title]").stream()
                .filter(link -> PublicWebQueryPlanner.cetNotice(link.attr("title"))
                        || !campus && CetScoreNotice.matches(link.attr("title")))
                .map(link -> new WebSearchResult(link.attr("title"),
                        OfficialWebArticleReader.cetPublicationUrl(link.absUrl("href")), "", ""))
                .filter(row -> OfficialWebArticleReader.supports(row.url()) && noticeOrigin(row.url(), campus))
                .distinct().limit(30).toList();
        if (campus) campusIndex = new Index(now, notices);
        else nationalIndex = new Index(now, notices);
        return notices;
    }

    private static boolean noticeOrigin(String url, boolean campus) {
        String address = url.toLowerCase(Locale.ROOT);
        return campus ? address.startsWith("https://jwc.tsguas.edu.cn/info/")
                : address.startsWith("https://cet.neea.edu.cn/html1/report/")
                    || address.startsWith("https://www.neea.edu.cn/html1/report/");
    }

    private record Index(long loadedAt, List<WebSearchResult> notices) {}
}
