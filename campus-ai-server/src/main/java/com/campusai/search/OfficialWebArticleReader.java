package com.campusai.search;

import com.campusai.knowledge.importing.BoundedKnowledgeBodySubscriber;
import com.campusai.knowledge.importing.OfficialSourceWithdrawal;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.regex.MatchResult;

/** Reads public HTML from known notice routes. Search hits are never an unrestricted URL fetch. */
final class OfficialWebArticleReader {
    private static final Duration TIMEOUT = Duration.ofMillis(2100);
    private static final Duration REFERENCE_TIMEOUT = Duration.ofSeconds(4);
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_EXCERPT = 3200;
    private static final String ACADEMIC_NOTICE_INDEX = "https://jwc.tsguas.edu.cn/index/tzgg.htm";
    private static final String ADMISSION_NOTICE_INDEX = "https://zs.tsguas.edu.cn/";
    private static final String ADMISSION_2026_INDEX = ADMISSION_NOTICE_INDEX + "zskx/27.htm";
    private static final String CET_NOTICE_INDEX = "https://www.neea.edu.cn/html1/category/16093/1124-1.htm";
    private static final String CET_PROJECT_NOTICE_INDEX = "https://cet.neea.edu.cn/html1/category/16093/1124-1.htm";
    static final String CET_PROJECT_ALIAS = "cet.neea.cn";
    static final String EXAM_SITE_ALIAS = "www.neea.cn";
    private static final Pattern EXAM_REPORT_PATH = Pattern.compile("/html1/report/[0-9]{4}/[0-9-]{1,24}[.]htm");
    private static final Map<String, String> OFFICIAL_PUBLICATION_COPIES = Map.of(
            "https://www.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202410/t20241029_1159726.html",
            "https://hudong.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202410/t20241029_1159726.html",
            "https://www.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202411/t20241104_1160686.html",
            "https://m.mof.gov.cn/zcfb/202411/t20241104_3946847.htm");
    private static final Pattern PARAGRAPH = Pattern.compile("(?<=[。！？；])|\\R+");
    private static final Pattern EXAM_TICKET = Pattern.compile("准考证|打印时间|报名网站|打印网址");
    private static final Pattern INSURANCE_TERMS = Pattern.compile("在校学生|集中参保|缴费期|低档|高档|个人缴费|报销");
    private static final Pattern PUBLISHED_DATE = Pattern.compile("(?<!\\d)20\\d{2}-\\d{2}-\\d{2}(?!\\d)");
    private static final Pattern ATTACHMENT_NAME = Pattern.compile("[\\p{L}\\p{N}\\p{Zs}（）()，、·_—–－-]{1,135}\\.(?i:pdf|docx?|xlsx?|zip)");
    private static final String ATTACHMENT_PATH = "/system/_content/download.jsp?";
    private static final Pattern ATTACHMENT_OWNER = Pattern.compile("owner=[0-9]{1,20}");
    private static final Pattern ATTACHMENT_FILE = Pattern.compile("wbfileid=[0-9]{1,20}");
    private static final Pattern WORD = Pattern.compile("[\\p{IsHan}]+|[A-Za-z0-9]{2,}");
    private static final Pattern URL = Pattern.compile("https?://");
    private static final Pattern CIVIL_SUBSECTION = Pattern.compile("[（(][一二三四五六七八九十]+[）)]");
    private static final Pattern CIVIL_SECTION = Pattern.compile("(?<![\\p{IsHan}])[一二三四五六七八九十]+、");
    private static final Pattern CIVIL_SUBHEADING = Pattern.compile("^(?:[（(][一二三四五六七八九十]+[）)]|[一二三四五六七八九十]+、)\\s*([^。；\\n]{2,25})");
    private static final Pattern PLATFORM_LINK = Pattern.compile("https?://[A-Za-z0-9.-]+(?::[0-9]{2,5})?(?:/[A-Za-z0-9/._~-]*)?");
    private final Semaphore active = new Semaphore(4);
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(REFERENCE_TIMEOUT)
            .build();

    record Article(String title, String text, String publishedDate) {}
    record AttachmentIndex(String title, String publishedDate, List<String> names, Map<String, String> links) {
        AttachmentIndex(String title, String publishedDate, List<String> names) {
            this(title, publishedDate, names, Map.of());
        }
    }

    record Inspection(Optional<Article> article, boolean withdrawn, Optional<AttachmentIndex> attachments) {
        Inspection(Optional<Article> article, boolean withdrawn) {
            this(article, withdrawn, Optional.empty());
        }
        private static final Inspection UNAVAILABLE = new Inspection(Optional.empty(), false);
        private static final Inspection WITHDRAWN = new Inspection(Optional.empty(), true);
    }

    static String excerpt(Article article, String query) {
        if (article.text().length() <= MAX_EXCERPT) return article.text();
        Pattern focus = query.contains("准考证") ? EXAM_TICKET : INSURANCE_TERMS;
        var terms = excerptTerms(query);
        boolean wantsLink = query.contains("入口") || query.contains("官网") || query.contains("网址") || query.contains("链接");
        var paragraphs = PARAGRAPH.splitAsStream(article.text()).map(String::strip).filter(s -> !s.isEmpty()).toList();
        var selected = new ArrayList<String>();
        record Passage(String text, int score) {}
        var relevant = paragraphs.stream().map(part -> {
            int score = (int) focus.matcher(part).results().count();
            String lower = part.toLowerCase(Locale.ROOT);
            for (String term : terms) if (lower.contains(term)) score += term.length() == 2 ? 1 : 3;
            if (wantsLink && URL.matcher(part).find()) score += 30;
            return new Passage(part, score);
        }).filter(part -> part.score() > 0).sorted(Comparator.comparingInt(Passage::score).reversed()).toList();
        int used = 0;
        for (var part : relevant) {
            int remaining = MAX_EXCERPT - used - 1;
            if (remaining < 200) break;
            String passage = part.text().substring(0, Math.min(part.text().length(), Math.min(remaining, 600)));
            selected.add(passage);
            used += passage.length() + 1;
        }
        if (selected.isEmpty()) return article.text().substring(0, MAX_EXCERPT);
        return String.join("\n", selected);
    }

    static String civilNoticeExcerpt(Article article, String question) {
        // Keep subsections together so a standard deadline cannot lose its audience qualifier.
        String structured = CIVIL_SUBSECTION.matcher(article.text()).replaceAll("\n$0");
        structured = CIVIL_SECTION.matcher(structured).replaceAll("\n$0");
        boolean ticket = question.contains("准考证") || question.contains("打印");
        boolean fee = question.contains("缴费") || question.contains("交费") || question.contains("考试费");
        boolean written = question.contains("考试日期") || question.contains("考试时间") || question.contains("什么时候考")
                || question.contains("哪天考") || question.contains("几号考") || !ticket && !fee && question.contains("笔试");
        if (!ticket && !fee && !written) return excerpt(article, question);
        var sections = Arrays.stream(structured.split("\\R+")).map(String::strip).filter(part -> !part.isEmpty()).toList();
        var evidence = new ArrayList<String>();
        for (String section : sections) {
            var heading = CIVIL_SUBHEADING.matcher(section);
            if (!heading.find()) continue;
            String name = heading.group(1);
            boolean feeSection = fee && (name.startsWith("缴费") || name.startsWith("网上缴费") || name.startsWith("报名确认"));
            if (ticket && name.contains("准考证") || feeSection || written && name.startsWith("笔试")) {
                String text = section;
                if (feeSection && !question.contains("改报") && !question.contains("取消") && !question.contains("补缴")) {
                    int positions = text.indexOf("报名缴费结束后");
                    if (positions >= 0) text = text.substring(0, positions);
                }
                if (written && name.startsWith("笔试")) {
                    evidence.add(excerpt(new Article(article.title(), text, article.publishedDate()), question));
                } else evidence.add(text.substring(0, Math.min(text.length(), 2100)).strip());
            }
        }
        if (evidence.isEmpty()) return excerpt(article, question);
        if (PublicWebQueryPlanner.isCivilServiceEntryQuestion(question)) {
            sections.stream().flatMap(section -> PARAGRAPH.splitAsStream(section))
                    .filter(part -> part.contains("专题网站") || part.contains("服务平台") || part.contains("人事考试通用平台"))
                    .flatMap(part -> PLATFORM_LINK.matcher(part).results().map(MatchResult::group))
                    .map(link -> link.replaceAll("[.]$", ""))
                    .filter(BochaWebSearchService::safeLink)
                    .findFirst().ifPresent(link -> evidence.add("公告载明的平台网址：" + link));
        }
        int sectionLimit = (MAX_EXCERPT - 2 * (evidence.size() - 1)) / evidence.size();
        return evidence.stream().map(part -> part.substring(0, Math.min(part.length(), sectionLimit)))
                .collect(java.util.stream.Collectors.joining("\n\n"));
    }

    static LinkedHashSet<String> excerptTerms(String query) {
        var terms = new LinkedHashSet<String>();
        for (String word : WORD.matcher(query.toLowerCase(Locale.ROOT)).results().map(MatchResult::group).toList()) {
            if (word.length() < 2) continue;
            if (word.length() <= 6) terms.add(word);
            if (!Character.isIdeographic(word.charAt(0))) continue;
            for (int index = 0; index + 2 <= word.length(); index++) {
                terms.add(word.substring(index, index + 2));
                if (index + 3 <= word.length()) terms.add(word.substring(index, index + 3));
            }
        }
        return terms;
    }

    Optional<Article> read(String url) {
        return inspect(url).article();
    }

    Optional<Article> readReferenced(String url) {
        return inspectReferenced(url).article();
    }

    Inspection inspectReferenced(String url) {
        return fetch(url, REFERENCE_TIMEOUT).map(page -> inspectPage(page, true)).orElse(Inspection.UNAVAILABLE);
    }

    Inspection inspect(String url) {
        return fetch(url).map(page -> inspectPage(page, url.startsWith(ADMISSION_NOTICE_INDEX))).orElse(Inspection.UNAVAILABLE);
    }

    static Inspection inspectPage(Document page) {
        return inspectPage(page, false);
    }

    private static Inspection inspectPage(Document page, boolean preserveParagraphs) {
        if (isWithdrawalMessage(page.title()) || isWithdrawalMessage(page.body().text())) return Inspection.WITHDRAWN;
        var inspected = article(page, preserveParagraphs);
        if (inspected.isPresent()) return new Inspection(inspected, false);
        return attachmentIndex(page)
                .map(index -> new Inspection(Optional.empty(), false, Optional.of(index))).orElse(Inspection.UNAVAILABLE);
    }

    private static Optional<AttachmentIndex> attachmentIndex(Document page) {
        String url = page.location();
        if (!url.startsWith(ADMISSION_NOTICE_INDEX) || !supports(url)) return Optional.empty();
        var main = page.selectFirst(".main");
        if (main == null) return Optional.empty();
        var heading = main.selectFirst("h3.newsTitle3");
        var timestamp = main.selectFirst("h4.newsTitle4");
        var body = main.selectFirst("#vsb_content");
        if (heading == null || timestamp == null || body == null || !body.text().contains("见附件")) return Optional.empty();
        String title = heading.text().strip();
        var date = PUBLISHED_DATE.matcher(timestamp.text());
        if (title.isEmpty() || title.length() > 200 || !date.find()) return Optional.empty();
        String published;
        try {
            published = LocalDate.parse(date.group()).toString();
        } catch (java.time.DateTimeException invalid) {
            return Optional.empty();
        }
        var visible = main.select("li > a[href^='" + ATTACHMENT_PATH + "']").stream()
                .filter(link -> link.parent().ownText().startsWith("附件"))
                .filter(link -> ATTACHMENT_NAME.matcher(link.text().strip()).matches()).toList();
        var names = visible.stream().map(link -> link.text().strip()).distinct().limit(12).toList();
        if (names.isEmpty()) return Optional.empty();
        var links = new LinkedHashMap<String, String>();
        for (String name : names) {
            var paths = visible.stream().filter(link -> link.text().strip().equals(name))
                    .map(link -> link.attr("href")).distinct().limit(2).toList();
            if (paths.size() == 1 && isAdmissionDownload(paths.get(0))) {
                links.put(name, ADMISSION_NOTICE_INDEX.substring(0, ADMISSION_NOTICE_INDEX.length() - 1) + paths.get(0));
            }
        }
        return Optional.of(new AttachmentIndex(title, published, names, Map.copyOf(links)));
    }

    private static boolean isAdmissionDownload(String path) {
        if (!path.startsWith(ATTACHMENT_PATH)) return false;
        var parts = path.substring(ATTACHMENT_PATH.length()).split("&", -1);
        if (parts.length != 3) return false;
        Arrays.sort(parts);
        return ATTACHMENT_OWNER.matcher(parts[0]).matches() && parts[1].equals("urltype=news.DownloadAttachUrl")
                && ATTACHMENT_FILE.matcher(parts[2]).matches();
    }

    static boolean isWithdrawalMessage(String text) {
        return OfficialSourceWithdrawal.isNotice(text);
    }

    static Optional<Article> article(Document page) {
        return article(page, false);
    }

    private static Optional<Article> article(Document page, boolean preserveParagraphs) {
        String published = page.select("meta[name=PubDate], meta[name=publishdate], meta[property=article:published_time], "
                + "#ReportIDIssueTime, time[datetime], .article_head .time, .article_head .date, .xw-xtitle .p-title, span[class^=timestyle], h4.newsTitle4").stream()
                .map(element -> element.hasAttr("content") ? element.attr("content")
                        : element.hasAttr("datetime") ? element.attr("datetime") : element.text())
                .flatMap(value -> PUBLISHED_DATE.matcher(value).results())
                .map(MatchResult::group).findFirst().orElse("");
        page.select("script, style, nav, header, footer, aside, iframe, [hidden], [aria-hidden=true]").remove();
        var body = page.selectFirst("#vsb_newscontent, .v_news_content, #ReportIDtext, #ivs_content, "
                + ".detail-article, .TRS_Editor, .TRS_UEDITOR, #mainText, article");
        if (body == null) return Optional.empty();
        var heading = page.selectFirst(".qt-title_block .qt-title, meta[name=ArticleTitle], meta[property=og:title], h1 #ReportIDname, td[class^=titlestyle], h3.newsTitle3");
        String title = heading == null ? page.title().strip()
                : heading.hasAttr("content") ? heading.attr("content").strip() : heading.text().strip();
        String text = preserveParagraphs ? paragraphText(body) : body.text().strip();
        return title.isBlank() || text.length() < 80 ? Optional.empty() : Optional.of(new Article(title, text, published));
    }

    private static String paragraphText(Element body) {
        var text = new StringBuilder();
        NodeTraversor.traverse(new NodeVisitor() {
            @Override
            public void head(Node node, int depth) {
                if (node instanceof TextNode word) text.append(word.getWholeText().replaceAll("[\\s\\p{Z}]+", " "));
                if (node instanceof Element element && (element.isBlock() || element.normalName().equals("br"))) text.append('\n');
            }

            @Override
            public void tail(Node node, int depth) {
                if (node instanceof Element element && element.isBlock()) text.append('\n');
            }
        }, body);
        return text.toString().lines().map(String::strip).filter(line -> !line.isEmpty())
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    Optional<Document> readAcademicNoticeIndex() {
        return fetch(ACADEMIC_NOTICE_INDEX)
                .filter(page -> !page.select("a[href][title]").isEmpty())
                .or(() -> fetch("https://jwc.tsguas.edu.cn/"));
    }

    Optional<Document> readCetNoticeIndex() {
        return fetch(CET_PROJECT_NOTICE_INDEX).or(() -> fetch(CET_NOTICE_INDEX));
    }

    Optional<Document> readAdmissionNoticeIndex(List<String> years) {
        // The 2026 ordinary and retired-student notices share this public archive page.
        return fetch(years.equals(List.of("2026")) ? ADMISSION_2026_INDEX : ADMISSION_NOTICE_INDEX);
    }

    Optional<Article> readCetAdmissionNotice(String url) {
        if (!CetAdmissionNotice.acceptsUrl(url) || !active.tryAcquire()) return Optional.empty();
        try {
            var bytes = download(url, "application/pdf", TIMEOUT);
            return bytes == null ? Optional.empty() : CetAdmissionNotice.parse(bytes);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException | IllegalArgumentException unavailable) {
            return Optional.empty();
        } finally {
            active.release();
        }
    }

    static String publicationUrl(String url) {
        if (url == null) return null;
        String cetPublication = cetPublicationUrl(url);
        if (!cetPublication.equals(url)) return cetPublication;
        // Confirmed publications of the same notices, including older HTTP search results.
        String https = url.startsWith("http://") ? "https://" + url.substring("http://".length()) : url;
        String publication = OFFICIAL_PUBLICATION_COPIES.getOrDefault(https, url);
        return https.startsWith("https://zs.tsguas.edu.cn/") && supports(https) ? https : publication;
    }

    static String cetPublicationUrl(String url) {
        URI uri = httpsArticleUri(url);
        if (uri == null || !EXAM_REPORT_PATH.matcher(uri.getRawPath()).matches()) return url;
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (!host.equals(CET_PROJECT_ALIAS) && !host.equals(EXAM_SITE_ALIAS)) return url;
        return "https://www.neea.edu.cn" + uri.getRawPath();
    }

    private static URI httpsArticleUri(String url) {
        if (url == null) return null;
        try {
            URI uri = URI.create(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getPort() == -1 && uri.getRawQuery() == null && uri.getRawFragment() == null ? uri : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    static boolean supports(String url) {
        URI uri = httpsArticleUri(url);
        if (uri == null) return false;
        String path = uri.getRawPath();
        return switch (uri.getHost().toLowerCase(Locale.ROOT)) {
            case "jwc.tsguas.edu.cn" -> path.equals("/") || path.matches("/info/[0-9]{1,8}/[0-9]{1,10}[.]htm");
            case "zs.tsguas.edu.cn" -> path.matches("/info/[0-9]{1,8}/[0-9]{1,10}[.]htm");
            case "tsg.tsguas.edu.cn" -> path.matches("/info/(?:4253|5570|5601|5602)/[0-9]{1,10}[.]htm");
            case "www.neea.edu.cn", "cet.neea.edu.cn", "zikao.neea.edu.cn" ->
                    EXAM_REPORT_PATH.matcher(path).matches();
            case "www.moe.gov.cn", "hudong.moe.gov.cn" ->
                    path.matches("/jyb_xxgk/moe_1777/moe_1779/[0-9]{6}/t[0-9]{8}_[0-9]{1,12}[.]html");
            case "m.mof.gov.cn" ->
                    path.matches("/zcfb/[0-9]{6}/t[0-9]{8}_[0-9]{1,12}[.]htm");
            case "shanghai.chinatax.gov.cn" ->
                    path.matches("/(?:tax/)?xxgk/rsxx/[0-9]{6}/t[0-9]{1,12}[.]html");
            case "www.tj.gov.cn" ->
                    path.matches("/zwgk/zfxxgkzl/fdzdgknr/(?:zkly/zk|zdmsxx[0-9]{6}/jy_[0-9]{6}/zcwj_[0-9]{6})/"
                            + "[0-9]{6}/t[0-9]{8}_[0-9]{1,12}[.]html");
            case "www.beijing.gov.cn" ->
                    path.matches("/gongkai/rsxx/gwyzk/[0-9]{6}/t[0-9]{8}_[0-9]{1,12}[.]html");
            case "tianjin.chinatax.gov.cn" ->
                    path.matches("/11200000000/(?:[0-9]{6}/){2,4}p?[0-9]{10,20}[.]shtml");
            case "ylbz.tj.gov.cn" ->
                    path.matches("/(?:[A-Za-z]{1,24}/){2,5}[0-9]{6}/t[0-9]{8}_[0-9]{1,12}[.]html");
            default -> false;
        };
    }

    private Optional<Document> fetch(String url) {
        return fetch(url, TIMEOUT);
    }

    private Optional<Document> fetch(String url, Duration timeout) {
        if ((!supports(url) && !ACADEMIC_NOTICE_INDEX.equals(url) && !CET_NOTICE_INDEX.equals(url)
                && !CET_PROJECT_NOTICE_INDEX.equals(url)
                && !ADMISSION_NOTICE_INDEX.equals(url) && !ADMISSION_2026_INDEX.equals(url))
                || !active.tryAcquire()) return Optional.empty();
        try {
            var bytes = download(url, "text/html", timeout);
            return bytes == null ? Optional.empty() : Optional.of(Jsoup.parse(new ByteArrayInputStream(bytes), null, url));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException | IllegalArgumentException unavailable) {
            return Optional.empty();
        } finally {
            active.release();
        }
    }

    private byte[] download(String url, String mediaType, Duration timeout) throws IOException, InterruptedException {
        URI uri = URI.create(url);
        if (Arrays.stream(InetAddress.getAllByName(uri.getHost())).anyMatch(OfficialWebArticleReader::nonPublic)) return null;
        var request = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Accept", mediaType).header("User-Agent", "Campthink-PublicNotice/1.0").GET().build();
        return http.send(request, response -> {
            String contentType = response.headers().firstValue("content-type").orElse("").split(";", 2)[0].strip();
            boolean supported = response.statusCode() == 200 && mediaType.equalsIgnoreCase(contentType)
                    && response.headers().firstValueAsLong("content-length").orElse(0) <= MAX_BYTES;
            return new BoundedKnowledgeBodySubscriber(MAX_BYTES, timeout,
                    supported ? null : new IOException("Official document unavailable"));
        }).body();
    }

    private static boolean nonPublic(InetAddress address) {
        byte[] raw = address.getAddress();
        return address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()
                || raw.length == 16 && (raw[0] & 0xfe) == 0xfc
                || raw.length == 4 && raw[0] == 100 && (raw[1] & 0xc0) == 0x40;
    }
}
