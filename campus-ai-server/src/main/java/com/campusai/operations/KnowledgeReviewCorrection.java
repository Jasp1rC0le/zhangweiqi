package com.campusai.operations;

import com.campusai.jobs.BackgroundJobRepository;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.entity.KnowledgeDocument;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.*;

/** Explicit, bounded SSH operation. No web endpoint, user lookup, impersonation or automatic runner. */
public final class KnowledgeReviewCorrection {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<Long, String> SOURCES = Map.of(
            135L, "https://tsg.tsguas.edu.cn/info/5817/8373.htm",
            89L, "https://hqjj.tsguas.edu.cn/lxwm.htm",
            132L, "https://aqbw.tsguas.edu.cn/",
            27L, "https://xsgz.tsguas.edu.cn/info/1013/2629.htm",
            43L, "https://tsg.tsguas.edu.cn/info/5829/8398.htm",
            9L, "https://tsg.tsguas.edu.cn/info/4253/2205.htm",
            14L, "https://tsg.tsguas.edu.cn/info/5756/7893.htm",
            126L, "https://jwc.tsguas.edu.cn/info/1887/5349.htm");
    private static final String CACHED_EVIDENCE = "官网公开缓存核读；原站返回403，未取得原站当前字节。";
    private static final String CACHE_KIND = "OFFICIAL_CACHE_ORIGIN_403";
    private static final String PDF_KIND = "ORIGIN_PDF_200";
    private static final String IMAGE_KIND = "ORIGIN_IMAGE_200";
    private static final String HTML_KIND = "ORIGIN_HTML_200";
    private static final String SEMESTER_CACHE_KIND = "OFFICIAL_CACHE_ORIGIN_TIMEOUT";
    private static final String SEMESTER_BODY_SHA = "a1ab49625f79c887598e379a345a89fd15db20a7d8b2f9ddc04878218053fd2e";
    private static final String SEMESTER_CACHE_NOTE = "核读了教务处原文的公开索引正文；原站请求超时，未取得当前网页字节或校历图片。";
    private record PublicService(String url, String evidenceUrl, String bodySha, int expiryDay,
                                 String note, String originSha) {
        PublicService(String url, String evidenceUrl, String bodySha, int expiryDay, String note) {
            this(url, evidenceUrl, bodySha, expiryDay, note, null);
        }

        String evidenceKind() {
            return originSha == null ? SEMESTER_CACHE_KIND : HTML_KIND;
        }
    }
    private static final Map<Long, PublicService> PUBLIC_SERVICES = Map.of(
            36L, new PublicService("https://zhda.tsguas.edu.cn/fwly/fwly.htm", "https://zhda.tsguas.edu.cn/fwly/fwly.htm",
                    "29c0e7afd8ced29aad9defabc2706860bff7179ff983ddd90c2e5a9977affbba", 10,
                    "核对档案馆官网公开索引中的毕业生成绩单办理方式、地点和办公时间。原站访问超时，未核对申请表原件或现场开放情况。"),
            59L, new PublicService("https://zs.tsguas.edu.cn/", "https://zs.tsguas.edu.cn/",
                    "46f24c0bed9a67b8b56669c6ff4bc696738dfb2d6bb2c595040914a01ea5ee16", 10,
                    "核对招生网公开索引中的本专科和研究生咨询号码及校址。原站访问超时，采用招生部门专门网站的联系方式，未实测接听时间。"),
            68L, new PublicService("https://zs.tsguas.edu.cn/info/1006/1847.htm", "https://zs.tsguas.edu.cn/info/1006/1847.htm",
                    "511848b7e209969760a35bfc8b9941cd09a317333344f0341d54d31e26c2fd93", 11,
                    "核对招生网公开索引中的2026级住宿指南。原站访问超时，未实测缴费页面、补租、收费或现场时段。原定空调租赁窗口截至2026年9月30日，后续以社区服务中心答复为准。"),
            71L, new PublicService("https://cwsj.tsguas.edu.cn/info/1036/1808.htm", "https://cwsj.tsguas.edu.cn/info/1036/1808.htm",
                    "536f8d346fefcd73041bba90d05049748dc3c2651e7af40c40f32591327fb51e", 9,
                    "核对财务处公开索引中的校园卡挂失和补办说明。原站访问超时，具体工本费和窗口现行安排以财务处为准。"),
            86L, new PublicService("https://tsguas.bysjy.com.cn/", "https://tsguas.bysjy.com.cn/",
                    "6699263e15b9c8bda5f2ccb948f9a2fa708bf2fc7bc735a319657dc937e4629e", 5,
                    "学校就业信息网公开HTTPS GET 200，已核读在线招聘、校内宣讲会和双选会入口。未登录、投递或核实具体岗位仍在招聘。",
                    "5e25a0c9ebc44d29f5b522c34316fdfe6966b9faf266d904ed62fb6bf484e0b9"),
            120L, new PublicService("https://jwc.tsguas.edu.cn/bu_men_jian_j.htm", "https://jwc.tsguas.edu.cn/bu_men_jian_j.htm",
                    "9b6532f40bb4965e171cf70d8d72c4f00a0ae1834c75aea99dd47927df0f674c", 13,
                    "核对教务处部门简介公开索引中的电话和职责。原站请求超时；课程资源链接另与2026-10-13归档的教务处原页对照，未核实当前登录、具体通知或办理时限。"),
            137L, new PublicService("https://tsg.tsguas.edu.cn/gzxx.htm", "https://tsg.tsguas.edu.cn/gzxx.htm",
                    "b1356912771b3787fb855c00435b24cb75cfaa7199d6e80ababa717d8db09d02", 13,
                    "核对馆长信箱公开索引正文的四楼实体信箱、一般5个工作日与最长10个工作日。原站请求超时，未核实线上提交、现场开放或具体答复时点。"),
            170L, new PublicService("https://cwsj.tsguas.edu.cn/bmjj/lxwm.htm", "https://cwsj.tsguas.edu.cn/bmjj/lxwm.htm",
                    "de43d3bf7b91f57a995d0767175659f8ddf312974706595f2e5d4a62c442ecbb", 10,
                    "核对财务处官网公开索引中的咨询邮箱、办公电话和校址。原站访问超时，未核实接听、退款、支付状态或现场时段。"),
            194L, new PublicService("https://www.tsguas.edu.cn/info/1158/2542.htm", "https://www.tsguas.edu.cn/xsgz/yzssq.htm",
                    "fc6a258da65ec658ce3d9938de1c32b2dcd816f37dd4211b70a4a1369eae7729", 10,
                    "学校一站式社区公开栏目仍列出该服务指南及失物招领。原文访问超时，历史金额、表单和窗口实时状态仍需向学校核实。"));
    record OriginPdf(String url, String sha256, String notePrefix) {}
    private static final Map<Long, OriginPdf> ORIGIN_PDFS = Map.of(
            27L, new OriginPdf("https://xsgz.tsguas.edu.cn/__local/5/5B/29/FFA266AA8175242C2F0B0E5FE8A_253DA1B3_431056.pdf",
                    "99aaa65f59271333c5b4ba3dc44934539df0b8928be8543e34cc56db0ab7350c",
                    "官网公开原PDF正常GET 200，完整字节与已归档原件一致。资料为2025年9月制度汇编；保留各章节原年份和适用边界，不保证2026全部制度、年度金额或办理日历没有后续修订。"),
            43L, new OriginPdf("https://tsg.tsguas.edu.cn/__local/7/49/29/8A9E0201B410031839BF8DCA354_70E6A2E6_977C5.pdf",
                    "efa306d3c21c3ae499e3278d65d61045796056a9df2e86317c075a0eee249299",
                    "官网公开原PDF正常GET 200，完整字节与已归档原件一致。已核读2026-04-13座位预约流程；未登录预约平台或核实实时余座，后续临时通知优先。"));
    record OriginImage(String url, String sha256, String notePrefix) {}
    private static final Map<Long, OriginImage> ORIGIN_IMAGES = Map.of(
            9L, new OriginImage("https://tsg.tsguas.edu.cn/__local/C/C9/35/E7C7470F4C3F46DCFF0B9AE147E_F1368D55_496B16.jpg",
                    "c5737e5f8385beec16ff1d6caa78437142a00c89c4e6173404edf4468c108dbc",
                    "官网公开原图正常GET 200，完整字节与已归档原件一致。已核读借阅规则：教职工额度仅适用于在校教职员工，外聘教师及外来进修人员仅限馆内阅览；未核实个人借阅资格和欠费，临时通知优先。"),
            14L, new OriginImage("https://tsg.tsguas.edu.cn/__local/D/54/5C/F3700A5AAD50435B4EEBA41B3B5_6CD905DE_3D2FD.jpg",
                    "c6c4fbd6eaa2649a56170a8e66820238110a7c5b68e86819842cfa8efff0e95d",
                    "官网公开原图正常GET 200，完整字节与已归档原件一致。已核读当前官网展示的分区开放时间；保留2025-03-18官方发布日期，未核实现场是否开放及临时停开，不能承诺全年开放。"));

    @Configuration(proxyBeanMethods = false)
    @Profile("knowledge-review-cli")
    @EnableAutoConfiguration
    public static class CliConfiguration {}

    record Entry(long documentId, String sourceUrl, String expectedRevisionTag, String content,
                 String contentSha256, LocalDateTime expectedExpiresAt, LocalDateTime reviewedAt,
                 LocalDateTime reviewAfter, String reviewNote, String evidenceSha256,
                 String evidenceKind, String originAssetUrl) {}
    record Plan(String operationId, String operatorRef, String authorizationRef, String manifestSha256,
                List<Entry> documents) {}

    public static void main(String[] args) throws Exception {
        if (args.length != 4 || !List.of("--check", "--apply").contains(args[0]))
            throw new IllegalArgumentException("Use --check|--apply manifest.json expected-sha256 new-receipt.json");
        boolean apply = "--apply".equals(args[0]);
        Path manifest = Path.of(args[1]);
        if (Files.isSymbolicLink(manifest) || !Files.isRegularFile(manifest) || Files.size(manifest) > 1_000_000)
            throw new IllegalArgumentException("Invalid bounded manifest file");
        byte[] bytes = Files.readAllBytes(manifest);
        if (!sha(bytes).equals(args[2])) throw new IllegalArgumentException("Manifest fingerprint changed");
        Plan plan = readPlan(JSON.readTree(bytes), args[2], manifest.toRealPath().getParent(), apply);
        Path receipt = Path.of(args[3]).toAbsolutePath();
        if (Files.exists(receipt)) throw new IllegalArgumentException("Receipt already exists; do not overwrite evidence");
        try (var context = new SpringApplicationBuilder(CliConfiguration.class)
                .profiles("prod", "knowledge-review-cli").web(WebApplicationType.NONE)
                .run("--spring.sql.init.mode=never", "--spring.main.banner-mode=off",
                        "--spring.datasource.hikari.maximum-pool-size=2")) {
            var jdbc = context.getBean(JdbcTemplate.class);
            var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
            transaction.setTimeout(15);
            transaction.setReadOnly(!apply);
            Map<String, Object> result = transaction.execute(status -> execute(plan, jdbc, apply));
            Files.writeString(receipt, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result) + "\n",
                    StandardOpenOption.CREATE_NEW);
            System.out.println("Knowledge maintenance receipt saved: " + receipt + "; mode=" + result.get("mode"));
        }
    }

    static Plan readPlan(JsonNode root, String fingerprint, Path directory, boolean apply) throws Exception {
        directory = directory.toRealPath();
        fields(root, Set.of("version", "schoolId", "operationId", "operatorRef", "authorizationRef", "documents"));
        if (root.path("version").asInt() != 1 || root.path("schoolId").asLong() != 1
                || !root.path("documents").isArray() || root.path("documents").isEmpty()
                || root.path("documents").size() > 3)
            throw new IllegalArgumentException("Only the reviewed school 1 document set is allowed");
        var entries = new ArrayList<Entry>();
        for (var row : root.path("documents")) {
            fields(row, Set.of("documentId", "sourceUrl", "expectedRevisionTag", "content", "contentSha256",
                    "expectedExpiresAt", "expiresAt", "reviewedAt", "reviewAfter", "reviewNote", "evidenceKind",
                    "originHttpStatus", "originBytesVerified", "originPdfUrl", "originImageUrl", "evidenceFile", "evidenceSha256"));
            if (!row.has("expiresAt") || !row.get("expiresAt").isNull())
                throw new IllegalArgumentException("Only evidenced review-deadline correction is allowed");
            long id = row.path("documentId").asLong();
            String kind = text(row, "evidenceKind", 40);
            String evidenceHash = text(row, "evidenceSha256", 64);
            String prefix;
            String pdfUrl = null;
            PublicService service = PUBLIC_SERVICES.get(id);
            if (PDF_KIND.equals(kind)) {
                OriginPdf approved = ORIGIN_PDFS.get(id);
                if (approved == null) throw new IllegalArgumentException("Unapproved origin PDF document");
                verifyOriginPdf(row, directory, evidenceHash, approved);
                prefix = approved.notePrefix(); pdfUrl = approved.url();
            } else if (IMAGE_KIND.equals(kind)) {
                OriginImage approved = ORIGIN_IMAGES.get(id);
                if (approved == null) throw new IllegalArgumentException("Unapproved origin image document");
                verifyOriginImage(row, directory, evidenceHash, approved);
                prefix = approved.notePrefix(); pdfUrl = approved.url();
            } else if (id == 126L && SEMESTER_CACHE_KIND.equals(kind)) {
                verifySemesterCache(row, directory, evidenceHash);
                prefix = SEMESTER_CACHE_NOTE;
            } else if (service != null && service.evidenceKind().equals(kind)) {
                verifyPublicService(row, directory, evidenceHash, service);
                prefix = service.note();
            } else if (CACHE_KIND.equals(kind) && !ORIGIN_PDFS.containsKey(id) && !ORIGIN_IMAGES.containsKey(id)) {
                if (row.path("originHttpStatus").asInt() != 403
                        || !row.path("originBytesVerified").isBoolean() || row.get("originBytesVerified").asBoolean()
                        || row.has("originPdfUrl") || row.has("originImageUrl"))
                    throw new IllegalArgumentException("Only evidenced review-deadline correction is allowed");
                readEvidence(row, directory, evidenceHash, 1_000_000);
                prefix = CACHED_EVIDENCE;
            } else throw new IllegalArgumentException("Unapproved evidence kind for document");
            String tag = row.path("expectedRevisionTag").isNull() ? null : row.path("expectedRevisionTag").asText(null);
            entries.add(new Entry(id, text(row, "sourceUrl", 300), tag,
                    text(row, "content", 100_000), text(row, "contentSha256", 64),
                    date(row, "expectedExpiresAt"), date(row, "reviewedAt"), date(row, "reviewAfter"),
                    prefix + text(row, "reviewNote", 900), evidenceHash, kind, pdfUrl));
        }
        Plan plan = new Plan(text(root, "operationId", 100), text(root, "operatorRef", 120),
                text(root, "authorizationRef", 500), fingerprint, List.copyOf(entries));
        validate(plan, apply);
        return plan;
    }

    private static LocalDateTime legacyExpiry(long id) {
        if (id == 126L) return LocalDateTime.of(2026, 11, 11, 0, 0);
        if (PUBLIC_SERVICES.containsKey(id)) return LocalDateTime.of(2026, 11, PUBLIC_SERVICES.get(id).expiryDay(), 0, 0);
        return LocalDateTime.of(2026, 11, id == 135 || ORIGIN_IMAGES.containsKey(id) ? 9 : ORIGIN_PDFS.containsKey(id) ? 10 : 5, 0, 0);
    }

    private static void verifyPublicService(JsonNode row, Path directory, String evidenceHash, PublicService service) throws Exception {
        if (service.originSha() != null) {
            if (row.path("originHttpStatus").asInt() != 200 || !row.path("originBytesVerified").isBoolean()
                    || !row.get("originBytesVerified").asBoolean() || row.has("originPdfUrl") || row.has("originImageUrl")
                    || !service.originSha().equals(evidenceHash))
                throw new IllegalArgumentException("Unapproved public service HTML evidence");
            readEvidence(row, directory, evidenceHash, 500_000);
            return;
        }
        if (row.has("originHttpStatus") || !row.path("originBytesVerified").isBoolean()
                || row.get("originBytesVerified").asBoolean() || row.has("originPdfUrl") || row.has("originImageUrl"))
            throw new IllegalArgumentException("Unverified public service origin claim");
        var evidence = JSON.readTree(readEvidence(row, directory, evidenceHash, 64_000));
        fields(evidence, Set.of("sourceUrl", "evidenceUrl", "originResult", "reviewedClaims"));
        if (!service.url().equals(evidence.path("sourceUrl").asText())
                || !service.evidenceUrl().equals(evidence.path("evidenceUrl").asText())
                || !"TIMEOUT".equals(evidence.path("originResult").asText()))
            throw new IllegalArgumentException("Unapproved public service source evidence");
        text(evidence, "reviewedClaims", 4000);
    }

    private static void verifySemesterCache(JsonNode row, Path directory, String evidenceHash) throws Exception {
        if (row.has("originHttpStatus") || !row.path("originBytesVerified").isBoolean()
                || row.get("originBytesVerified").asBoolean() || row.has("originPdfUrl") || row.has("originImageUrl"))
            throw new IllegalArgumentException("Unverified semester origin claim");
        var evidence = JSON.readTree(readEvidence(row, directory, evidenceHash, 64_000));
        fields(evidence, Set.of("sourceUrl", "publishedAt", "originResult", "reviewedClaims"));
        if (!SOURCES.get(126L).equals(evidence.path("sourceUrl").asText())
                || !"2026-09-03T16:27".equals(evidence.path("publishedAt").asText())
                || !"TIMEOUT".equals(evidence.path("originResult").asText())
                || !"2026-09-07至2027-01-24，共20周，第20周为复习考试周。".equals(evidence.path("reviewedClaims").asText()))
            throw new IllegalArgumentException("Unapproved semester source evidence");
    }

    static void verifyOriginPdf(JsonNode row, Path directory, String evidenceHash, OriginPdf approved) throws Exception {
        if (row.path("originHttpStatus").asInt() != 200 || !row.path("originBytesVerified").isBoolean()
                || !row.path("originBytesVerified").asBoolean()
                || !approved.url().equals(row.path("originPdfUrl").asText())
                || !approved.sha256().equals(evidenceHash) || row.has("originImageUrl"))
            throw new IllegalArgumentException("Unapproved PDF source, origin claim or fingerprint");
        byte[] bytes = readEvidence(row, directory, evidenceHash, 6 * 1024 * 1024);
        if (bytes.length < 5 || !"%PDF-".equals(new String(bytes, 0, 5, StandardCharsets.US_ASCII)))
            throw new IllegalArgumentException("Evidence is not a PDF");
    }

    static void verifyOriginImage(JsonNode row, Path directory, String evidenceHash, OriginImage approved) throws Exception {
        if (row.path("originHttpStatus").asInt() != 200 || !row.path("originBytesVerified").isBoolean()
                || !row.path("originBytesVerified").asBoolean()
                || !approved.url().equals(row.path("originImageUrl").asText())
                || !approved.sha256().equals(evidenceHash) || row.has("originPdfUrl"))
            throw new IllegalArgumentException("Unapproved image source, origin claim or fingerprint");
        byte[] bytes = readEvidence(row, directory, evidenceHash, 6 * 1024 * 1024);
        if (bytes.length < 4 || (bytes[0] & 0xff) != 0xff || (bytes[1] & 0xff) != 0xd8
                || (bytes[bytes.length - 2] & 0xff) != 0xff || (bytes[bytes.length - 1] & 0xff) != 0xd9)
            throw new IllegalArgumentException("Evidence is not a complete JPEG");
    }

    private static byte[] readEvidence(JsonNode row, Path directory, String expectedHash, int maximum) throws Exception {
        Path evidence = directory.resolve(text(row, "evidenceFile", 300)).normalize();
        if (Files.isSymbolicLink(evidence) || !Files.isRegularFile(evidence)
                || !evidence.toRealPath().startsWith(directory.toRealPath()) || Files.size(evidence) > maximum)
            throw new IllegalArgumentException("Evidence file fingerprint or location changed");
        try (var input = Files.newInputStream(evidence, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(maximum + 1);
            if (bytes.length > maximum || !sha(bytes).equals(expectedHash))
                throw new IllegalArgumentException("Evidence file fingerprint or location changed");
            return bytes;
        }
    }

    private static void validate(Plan plan, boolean apply) {
        if (plan == null || !plan.operationId().matches("[A-Za-z0-9][A-Za-z0-9._-]{7,99}")
                || plan.operatorRef().isBlank() || plan.operatorRef().length() > 120
                || plan.authorizationRef().isBlank() || plan.authorizationRef().length() > 500
                || !hash(plan.manifestSha256()) || plan.documents().isEmpty() || plan.documents().size() > 3)
            throw new IllegalArgumentException("Invalid bounded maintenance plan");
        Set<Long> ids = new HashSet<>();
        LocalDateTime now = KnowledgeFreshness.now();
        for (var entry : plan.documents()) {
            OriginPdf pdf = ORIGIN_PDFS.get(entry.documentId());
            OriginImage image = ORIGIN_IMAGES.get(entry.documentId());
            PublicService service = PUBLIC_SERVICES.get(entry.documentId());
            String source = service == null ? SOURCES.get(entry.documentId()) : service.url();
            String requiredPrefix = entry.documentId() == 126L ? SEMESTER_CACHE_NOTE
                    : pdf != null ? pdf.notePrefix() : image != null ? image.notePrefix()
                    : service != null ? service.note() : CACHED_EVIDENCE;
            if (!ids.add(entry.documentId()) || !Objects.equals(source, entry.sourceUrl())
                    || !legacyExpiry(entry.documentId()).equals(entry.expectedExpiresAt())
                    || !hash(entry.contentSha256()) || !hash(entry.evidenceSha256())
                    || !sha(entry.content().getBytes(StandardCharsets.UTF_8)).equals(entry.contentSha256())
                    || (entry.expectedRevisionTag() != null && !hash(entry.expectedRevisionTag()))
                    || (apply && entry.expectedRevisionTag() == null))
                throw new IllegalArgumentException("Unapproved document, body, date or revision fingerprint");
            boolean evidenceMatches = entry.documentId() == 126L
                    ? SEMESTER_CACHE_KIND.equals(entry.evidenceKind()) && entry.originAssetUrl() == null
                        && SEMESTER_BODY_SHA.equals(entry.contentSha256())
                    : service != null
                    ? service.evidenceKind().equals(entry.evidenceKind()) && entry.originAssetUrl() == null
                        && service.bodySha().equals(entry.contentSha256())
                        && (service.originSha() == null || service.originSha().equals(entry.evidenceSha256()))
                    : pdf != null
                    ? PDF_KIND.equals(entry.evidenceKind()) && pdf.url().equals(entry.originAssetUrl()) && pdf.sha256().equals(entry.evidenceSha256())
                    : image != null
                    ? IMAGE_KIND.equals(entry.evidenceKind()) && image.url().equals(entry.originAssetUrl()) && image.sha256().equals(entry.evidenceSha256())
                    : CACHE_KIND.equals(entry.evidenceKind()) && entry.originAssetUrl() == null;
            if (!evidenceMatches)
                throw new IllegalArgumentException("Unapproved evidence kind or PDF fingerprint");
            if (entry.reviewedAt() == null || entry.reviewedAt().isAfter(now)
                    || entry.reviewAfter() == null || !entry.reviewAfter().isAfter(entry.reviewedAt())
                    || entry.reviewedAt().getNano() != 0 || entry.reviewAfter().getNano() != 0
                    || entry.reviewNote() == null || !entry.reviewNote().startsWith(requiredPrefix)
                    || entry.reviewNote().length() <= requiredPrefix.length() || entry.reviewNote().length() > 1000)
                throw new IllegalArgumentException("Actual review date and explicit source evidence are required");
        }
    }

    static Map<String, Object> execute(Plan plan, JdbcTemplate jdbc, boolean apply) {
        validate(plan, apply);
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A transaction is required");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM schools WHERE id=1 AND name=? AND status=1", Integer.class,
                "天津中德应用技术大学") != 1) throw new IllegalStateException("Reviewed school identity changed");
        var entries = plan.documents().stream().sorted(Comparator.comparingLong(Entry::documentId)).toList();
        var current = new LinkedHashMap<Long, KnowledgeDocument>();
        for (var entry : entries) current.put(entry.documentId(), read(jdbc, entry.documentId(), apply));
        var prior = jdbc.query("SELECT manifest_sha256, after_state, receipt_details FROM knowledge_maintenance_events WHERE operation_id=?"
                + (apply ? " FOR UPDATE" : ""), (rs, row) -> Map.of("manifest_sha256", rs.getString(1),
                        "after_state", rs.getString(2), "receipt_details", rs.getString(3)), plan.operationId());
        if (!prior.isEmpty()) {
            var stored = prior.get(0);
            if (!plan.manifestSha256().equals(stored.get("manifest_sha256")))
                throw new IllegalStateException("Operation ID already belongs to another manifest");
            if (!json(snapshots(current.values())).equals(stored.get("after_state")))
                throw new IllegalStateException("Previously applied records have changed; inspect instead of replaying");
            try {
                var original = JSON.readValue(stored.get("receipt_details"), new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {});
                original.put("mode", "ALREADY_APPLIED"); original.put("verifiedAt", OffsetDateTime.now().toString());
                return original;
            } catch (Exception error) { throw new IllegalStateException("Stored maintenance receipt is invalid", error); }
        }
        for (var entry : entries) {
            var document = current.get(entry.documentId());
            if (!"PUBLISHED".equals(document.getStatus()) || Boolean.TRUE.equals(document.getHasSuccessor())
                    || !entry.sourceUrl().equals(document.getSourceUrl())
                    || !entry.content().equals(document.getRawContent())
                    || !entry.contentSha256().equals(document.getContentHash())
                    || !entry.expectedExpiresAt().equals(document.getExpiresAt())
                    || (entry.expectedRevisionTag() != null && !entry.expectedRevisionTag().equals(document.getRevisionTag())))
                throw new IllegalStateException("Document changed since review: " + entry.documentId());
        }
        if (!apply) return receipt(plan, "CHECKED_READ_ONLY", current.values(), List.of());
        var updated = new ArrayList<KnowledgeDocument>();
        for (var entry : entries) {
            // The row was locked and its complete revision verified before this four-field-only update.
            if (jdbc.update("UPDATE knowledge_documents SET expires_at=NULL, reviewed_at=?, review_after=?, review_note=? "
                            + "WHERE id=? AND school_id=1 AND status='PUBLISHED' AND content_hash=? AND expires_at=? "
                            + "AND NOT EXISTS (SELECT 1 FROM knowledge_document_versions WHERE supersedes_document_id=?)",
                    entry.reviewedAt(), entry.reviewAfter(), entry.reviewNote(), entry.documentId(),
                    entry.contentSha256(), entry.expectedExpiresAt(), entry.documentId()) != 1)
                throw new IllegalStateException("Metadata correction conflicted: " + entry.documentId());
            KnowledgeDocument after = read(jdbc, entry.documentId(), false);
            if (!preserved(current.get(entry.documentId())).equals(preserved(after)))
                throw new IllegalStateException("Non-review fields changed; rollback required");
            if (after.getExpiresAt() != null || !entry.reviewedAt().equals(after.getReviewedAt())
                    || !entry.reviewAfter().equals(after.getReviewAfter()) || !entry.reviewNote().equals(after.getReviewNote()))
                throw new IllegalStateException("Review metadata readback differs; rollback required");
            new BackgroundJobRepository(jdbc).enqueueKnowledgeIndex(1L, entry.documentId(), after.getRevisionTag());
            updated.add(after);
        }
        var result = receipt(plan, "APPLIED", current.values(), updated);
        if (jdbc.update("INSERT INTO knowledge_maintenance_events (operation_id,school_id,operator_kind,operator_ref,authorization_ref,manifest_sha256,before_state,after_state,receipt_details) "
                        + "VALUES (?,1,'SSH_OPERATOR',?,?,?,?,?,?)", plan.operationId(), plan.operatorRef(), plan.authorizationRef(),
                plan.manifestSha256(), json(snapshots(current.values())), json(snapshots(updated)), json(result)) != 1)
            throw new IllegalStateException("Maintenance audit was not saved");
        return result;
    }

    private static KnowledgeDocument read(JdbcTemplate jdbc, long id, boolean lock) {
        var rows = jdbc.query("SELECT d.*, COALESCE((SELECT v.version_number FROM knowledge_document_versions v WHERE v.document_id=d.id),1) AS version_number, "
                        + "EXISTS(SELECT 1 FROM knowledge_document_versions v WHERE v.supersedes_document_id=d.id) AS has_successor "
                        + "FROM knowledge_documents d WHERE d.id=? AND d.school_id=1" + (lock ? " FOR UPDATE" : ""),
                new BeanPropertyRowMapper<>(KnowledgeDocument.class), id);
        if (rows.size() != 1) throw new IllegalStateException("Reviewed public document missing: " + id);
        return rows.get(0);
    }

    private static Map<String, Object> preserved(KnowledgeDocument d) {
        var map = new LinkedHashMap<String, Object>();
        map.put("documentId", d.getId()); map.put("schoolId", d.getSchoolId());
        map.put("title", d.getTitle()); map.put("category", d.getCategory());
        map.put("sourceDepartment", d.getSourceDepartment()); map.put("sourceUrl", d.getSourceUrl());
        map.put("publishedAt", str(d.getPublishedAt())); map.put("effectiveAt", str(d.getEffectiveAt()));
        map.put("contentSha256", d.getContentHash()); map.put("rawBodySha256", sha(d.getRawContent().getBytes(StandardCharsets.UTF_8)));
        map.put("status", d.getStatus()); map.put("versionNumber", d.getVersionNumber());
        map.put("hasSuccessor", d.getHasSuccessor()); map.put("createdAt", str(d.getCreatedAt()));
        return map;
    }

    private static List<Map<String, Object>> snapshots(Collection<KnowledgeDocument> documents) {
        return documents.stream().sorted(Comparator.comparing(KnowledgeDocument::getId)).map(d -> {
            var map = new LinkedHashMap<>(preserved(d));
            map.put("expiresAt", str(d.getExpiresAt())); map.put("reviewedAt", str(d.getReviewedAt()));
            map.put("reviewAfter", str(d.getReviewAfter())); map.put("reviewNote", d.getReviewNote());
            map.put("revisionTag", d.getRevisionTag()); return (Map<String, Object>) map;
        }).toList();
    }

    private static Map<String, Object> receipt(Plan plan, String mode, Collection<KnowledgeDocument> before,
                                                Collection<KnowledgeDocument> after) {
        var result = new LinkedHashMap<String, Object>();
        result.put("at", OffsetDateTime.now().toString()); result.put("operationId", plan.operationId());
        result.put("mode", mode); result.put("schoolId", 1); result.put("operatorKind", "SSH_OPERATOR");
        result.put("operatorRef", plan.operatorRef()); result.put("authorizationRef", plan.authorizationRef());
        result.put("manifestSha256", plan.manifestSha256()); result.put("before", snapshots(before));
        result.put("after", snapshots(after)); result.put("humanAccountUsed", false);
        result.put("proposedReview", plan.documents().stream().map(entry -> {
            var fields = new LinkedHashMap<String, Object>();
            fields.put("documentId", entry.documentId()); fields.put("expiresAt", null);
            fields.put("reviewedAt", str(entry.reviewedAt())); fields.put("reviewAfter", str(entry.reviewAfter()));
            fields.put("reviewNote", entry.reviewNote()); return fields;
        }).toList());
        result.put("evidence", plan.documents().stream().map(e -> {
            var evidence = new LinkedHashMap<String, Object>();
            evidence.put("documentId", e.documentId()); evidence.put("sha256", e.evidenceSha256());
            evidence.put("kind", e.evidenceKind());
            evidence.put("originBytesVerified", Set.of(PDF_KIND, IMAGE_KIND, HTML_KIND).contains(e.evidenceKind()));
            if (HTML_KIND.equals(e.evidenceKind())) evidence.put("originHtmlUrl", e.sourceUrl());
            if (e.originAssetUrl() != null) evidence.put(IMAGE_KIND.equals(e.evidenceKind()) ? "originImageUrl" : "originPdfUrl", e.originAssetUrl());
            return evidence;
        }).toList());
        return result;
    }

    private static String text(JsonNode node, String field, int limit) {
        if (!node.path(field).isTextual()) throw new IllegalArgumentException("Missing text: " + field);
        String value = node.path(field).asText();
        if (value.isBlank() || value.length() > limit || value.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Invalid text: " + field);
        return value;
    }
    private static void fields(JsonNode node, Set<String> allowed) {
        if (!node.isObject()) throw new IllegalArgumentException("Expected an object");
        node.fieldNames().forEachRemaining(field -> {
            if (!allowed.contains(field)) throw new IllegalArgumentException("Unsupported manifest field: " + field);
        });
    }
    private static LocalDateTime date(JsonNode node, String field) { return LocalDateTime.parse(text(node, field, 30)); }
    private static boolean hash(String value) { return value != null && value.matches("[a-f0-9]{64}"); }
    private static String str(Object value) { return Objects.toString(value, null); }
    private static String json(Object value) {
        try { return JSON.writeValueAsString(value); }
        catch (Exception error) { throw new IllegalStateException("Cannot serialize maintenance receipt", error); }
    }
    static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception error) { throw new IllegalStateException(error); }
    }
}
