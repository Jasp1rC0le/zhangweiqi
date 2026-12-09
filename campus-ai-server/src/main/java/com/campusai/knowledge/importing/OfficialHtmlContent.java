package com.campusai.knowledge.importing;

import com.campusai.knowledge.EmploymentDirectory;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Extracts school CMS bodies without navigation and rotating recommendation lists. */
final class OfficialHtmlContent {
    static final String CONTACTS_ONLY_WARNING = "首页仅核对官方联系信息，不含新闻与轮播内容";
    static final String FALLBACK_WARNING = "未定位独立正文，当前为页面文字预览；不能据此判断官网正文更新";
    static final String IMAGE_CONTENT_WARNING = "正文含图片，文字预览不包含图片里的表格或说明，请核读原图";
    static final String LIBRARY_CATALOG_WARNING = "馆藏资源页只提供书目检索入口，具体馆藏及流通状态需查目录实时结果";
    private static final String CMS_BODY = "#vsb_newscontent, [id^=vsb_content], .v_news_content";
    private static final Pattern ADDRESS = Pattern.compile("地址[：:]\\s*[^\\s：:]{4,}");
    private static final Pattern PHONE = Pattern.compile("电话[：:][^0-9]{0,12}(?:[0-9]{3,4}[-－ ]?)?[0-9]{7,11}");
    private static final Pattern POSTCODE = Pattern.compile("邮编[：:]\\s*[0-9]{6}\\b");
    private static final Pattern EMAIL = Pattern.compile("邮箱[：:]\\s*[\\w.+-]+@[\\w.-]+\\.[a-zA-Z]{2,}");

    record Result(String title, String content, List<String> warnings, List<String> unreadResources) {}

    static Result extract(byte[] bytes, String baseUrl) throws IOException {
        // Null charset honors the page's declared encoding; this parser never fetches resources.
        Document page = Jsoup.parse(new ByteArrayInputStream(bytes), null, baseUrl == null ? "" : baseUrl);
        String title = page.title();
        page.select("script, style, link, noscript, template").remove();
        OfficialSourceWithdrawal.requireAvailable(page);
        if (baseUrl != null && EmploymentDirectory.isHome(URI.create(baseUrl))) {
            return employmentDirectory(page);
        }
        var catalog = libraryCatalogLink(page, baseUrl);
        if (catalog != null) {
            return new Result(title, "书目检索入口\n" + catalog, List.of(LIBRARY_CATALOG_WARNING), List.of());
        }
        List<Element> roots = new ArrayList<>();
        var candidates = page.select(CMS_BODY);
        var selected = new HashSet<>(candidates);
        for (Element element : candidates) {
            // Do not allocate every ancestor for every nested CMS div (quadratic on hostile HTML).
            boolean nested = false;
            for (Element parent = element.parent(); parent != null; parent = parent.parent()) {
                if (selected.contains(parent)) { nested = true; break; }
            }
            if (!nested) roots.add(element);
        }
        if (roots.isEmpty()) {
            Element semantic = page.selectFirst("article, main, [role=main]");
            if (semantic != null) roots.add(semantic);
        }
        if (roots.isEmpty()) roots.addAll(libraryMailbox(page, baseUrl));
        boolean contactsOnly = false;
        if (roots.isEmpty() && homepage(baseUrl)) {
            Element contacts = homepageContacts(page);
            if (contacts != null) {
                roots.add(contacts);
                contactsOnly = true;
            }
        }
        boolean fallback = roots.isEmpty();
        if (fallback) roots.add(page.body());
        List<String> warnings = new ArrayList<>();
        var unreadResources = new TreeSet<String>();
        if (fallback) warnings.add(FALLBACK_WARNING);
        if (contactsOnly) warnings.add(CONTACTS_ONLY_WARNING);
        // The school CMS often renders its attachment list after, not inside, the article div.
        String downloadLinks = "a[href*=download], a[href~=(?i)\\.(pdf|docx?|xlsx?|pptx?|zip|rar)(?:[?#].*)?$]";
        var attachments = contactsOnly ? roots.get(0).select(downloadLinks) : page.select(downloadLinks);
        if (!attachments.isEmpty()) {
            warnings.add("页面有下载附件，需另行核读；文字预览不等于附件已解析");
            attachments.forEach(link -> addResource(unreadResources, link, "href"));
        }
        StringBuilder body = new StringBuilder();
        for (Element root : roots) {
            root.select("nav, header, footer, aside, [aria-hidden=true], [hidden]").remove();
            if (!root.select("img").isEmpty()) warnings.add(IMAGE_CONTENT_WARNING);
            if (!root.select("iframe, object, embed").isEmpty()) {
                warnings.add("正文有嵌入文件，需另行核读；文字预览不等于文件已解析");
            }
            if (!root.select("video, audio, source").isEmpty()) {
                warnings.add("正文含音视频或媒体资源，文字预览不包含其中的内容，请核读原件");
            }
            for (Element resource : root.select("img, iframe, object, embed, video, audio, source")) {
                for (String attribute : List.of("src", "data-src", "data")) addResource(unreadResources, resource, attribute);
                if (resource.hasAttr("srcset")) unreadResources.add("srcset: " + resource.attr("srcset"));
            }
            appendText(root, body);
            body.append('\n');
        }
        String content = body.toString().replace('\u00a0', ' ')
                .replaceAll("[\\t \\x0B\\f]+", " ")
                .replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n").strip();
        return new Result(title, content, warnings.stream().distinct().toList(), List.copyOf(unreadResources));
    }

    private static Result employmentDirectory(Document page) {
        if (!EmploymentDirectory.TITLE.equals(page.title())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "就业信息网首页名称已变化，请核对官网入口");
        }
        // The directory is durable evidence. The homepage also rotates individual vacancies and news.
        var anchors = page.select("a[href]");
        var content = new StringBuilder("从天津中德应用技术大学就业信息网查招聘、实习和校园招聘活动。");
        for (var section : EmploymentDirectory.values()) {
            if (anchors.stream().noneMatch(link -> section.label().equals(link.text())
                    && section.url().equals(link.absUrl("href")))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "就业信息网的「" + section.label() + "」入口已变化，请核对官网导航");
            }
            content.append('\n').append(section.sourceLine());
        }
        content.append("\n实习岗位可在在线招聘栏目核对岗位性质。岗位状态、报名截止时间和宣讲安排以各栏目当前页面为准。");
        return new Result(EmploymentDirectory.TITLE, content.toString(), List.of(), List.of());
    }

    private static String libraryCatalogLink(Document page, String baseUrl) {
        if (!"https://tsg.tsguas.edu.cn/gzzy.htm".equals(baseUrl)) return null;
        var links = page.select("a[href]").stream()
                .filter(link -> link.text().replaceFirst("^\\s*[>＞]\\s*", "").strip().equals("书目检索"))
                .map(link -> link.absUrl("href"))
                .filter(OfficialHtmlContent::isCatalogLink)
                .distinct().limit(2).toList();
        // Record the public directory's link. The refresh never opens the catalogue or inspects reader data.
        return links.size() == 1 ? links.get(0) : null;
    }

    private static boolean isCatalogLink(String value) {
        try {
            var uri = URI.create(value);
            return uri.getRawUserInfo() == null && "lib.tsguas.edu.cn".equalsIgnoreCase(uri.getHost())
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getPath().startsWith("/opac/");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static Element homepageContacts(Document page) {
        // Select the smallest block containing complete contact details, excluding news and promotions.
        var candidates = page.select(".address, footer address, footer .contact, footer table, [id*=footer], [class*=footer]");
        if (candidates.size() > 50) return null;
        Element best = null;
        int shortest = Integer.MAX_VALUE;
        for (Element candidate : candidates) {
            String text = candidate.text();
            if (text.length() < 30 || text.length() > 1200 || text.length() >= shortest) continue;
            boolean labelled = text.contains("联系我们") || text.contains("联系方式");
            boolean corroborated = EMAIL.matcher(text).find() || POSTCODE.matcher(text).find();
            if ((labelled || corroborated) && ADDRESS.matcher(text).find() && PHONE.matcher(text).find()) {
                best = candidate;
                shortest = text.length();
            }
        }
        if (best == null) return null;
        Element block = best.clone();
        // A blank-alt icon in the label column of a contact table carries no contact details.
        block.select("td:first-child > img[alt='']").remove();
        return block;
    }

    private static List<Element> libraryMailbox(Document page, String baseUrl) {
        URI url;
        try {
            url = URI.create(baseUrl == null ? "" : baseUrl);
        } catch (IllegalArgumentException invalidUrl) {
            return List.of();
        }
        if (!"tsg.tsguas.edu.cn".equalsIgnoreCase(url.getHost()) || !"/gzxx.htm".equals(url.getPath())) return List.of();
        var rules = page.select("td.greentxt > span.ttext");
        if (rules.size() != 1 || !rules.first().parent().ownText().contains("写信须知")) return List.of();
        return page.select("span.ttext").stream()
                .filter(section -> section.text().strip().startsWith("“馆长信箱”是"))
                .findFirst()
                .map(introduction -> List.of(introduction, new Element("p").text("写信须知"), rules.first()))
                .orElseGet(List::of);
    }

    private static void addResource(java.util.Set<String> resources, Element element, String attribute) {
        if (!element.hasAttr(attribute)) return;
        String value = element.absUrl(attribute);
        if (value.startsWith("https://") || value.startsWith("http://")) resources.add(value);
    }

    static boolean requiresManualReview(List<String> warnings) {
        // Unknown future warnings are conservative too; only the explicit contacts-only scope is complete.
        return warnings != null && warnings.stream().anyMatch(warning -> !CONTACTS_ONLY_WARNING.equals(warning));
    }

    private static boolean homepage(String url) {
        try {
            String path = URI.create(url == null ? "" : url).getPath();
            return path != null && (path.isEmpty() || path.equals("/")
                    || path.equals("/index.htm") || path.equals("/index.html"));
        } catch (IllegalArgumentException ignored) { return false; }
    }

    private static void appendText(Element root, StringBuilder output) {
        NodeTraversor.traverse(new NodeVisitor() {
            @Override public void head(Node node, int depth) {
                if (node instanceof TextNode text) output.append(text.getWholeText());
                else if (node instanceof Element element && element.normalName().equals("br")) output.append('\n');
            }
            @Override public void tail(Node node, int depth) {
                if (node instanceof Element element) {
                    if (element.normalName().equals("td") || element.normalName().equals("th")) output.append('\t');
                    else if (element.isBlock() && !element.normalName().equals("br")) output.append('\n');
                }
            }
        }, root);
    }
}
