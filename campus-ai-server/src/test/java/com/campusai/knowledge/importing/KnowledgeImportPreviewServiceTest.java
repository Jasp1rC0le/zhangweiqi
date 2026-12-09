package com.campusai.knowledge.importing;

import com.campusai.mapper.KnowledgeDocumentMapper;
import com.campusai.mapper.SchoolMapper;
import com.campusai.school.entity.School;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import com.campusai.dto.KnowledgeImportPreview;
import org.springframework.web.server.ResponseStatusException;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnowledgeImportPreviewServiceTest {
    private final KnowledgeImportPreviewService service = new KnowledgeImportPreviewService(
            mock(KnowledgeDocumentMapper.class), "tsguas.edu.cn");

    @Test
    void shouldPreviewWordWithoutPublishing() throws Exception {
        byte[] bytes;
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.createParagraph().createRun().setText("图书馆工作日开放时间以官网通知为准");
            document.write(output);
            bytes = output.toByteArray();
        }
        var file = new MockMultipartFile("files", "图书馆通知.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes);
        var preview = service.files(1L, new MockMultipartFile[]{file}).get(0);
        assertThat(preview.title()).isEqualTo("图书馆通知");
        assertThat(preview.content()).contains("以官网通知为准");
        assertThat(preview.duplicateDocumentId()).isNull();
    }

    @Test
    void shouldPreviewPdfText() throws Exception {
        byte[] bytes;
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(40, 700);
                content.showText("Library opens at 08:00");
                content.endText();
            }
            document.save(output);
            bytes = output.toByteArray();
        }
        var file = new MockMultipartFile("files", "library.pdf", "application/pdf", bytes);
        assertThat(service.files(1L, new MockMultipartFile[]{file}).get(0).content())
                .contains("Library opens at 08:00");
    }

    @Test
    void shouldRejectInternalAndUntrustedUrlsBeforeFetching() {
        assertThatThrownBy(() -> service.url(1L, "http://localhost/secret"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.url(1L, "https://127.0.0.1/secret"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.url(1L, "https://tsguas.edu.cn.evil.test/page"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void refreshAllowsTheTwoVersionedExamBoardPdfsAndKeepsGeneralImportScoped() {
        String oral = "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET-SET.pdf?v=262.2";
        String written = "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=262.2";
        assertThat(service.allowsRefreshSourceUrl(1L, oral)).isTrue();
        assertThat(service.allowsRefreshSourceUrl(1L, written)).isTrue();
        assertThat(service.allowsRefreshSourceUrl(1L, "https://jwc.tsguas.edu.cn/info/1887/5350.htm")).isTrue();
        assertThat(service.allowsRefreshSourceUrl(1L, written + "&other=1")).isFalse();
        assertThat(service.allowsRefreshSourceUrl(1L, written + "#page=1")).isFalse();
        assertThat(service.allowsRefreshSourceUrl(1L, written.replace("resource.neea.edu.cn", "resource.example.edu"))).isFalse();
        assertThat(service.allowsRefreshSourceUrl(1L, written.replace("CandidateNotice-CET.pdf", "Other.pdf"))).isFalse();
        assertThatThrownBy(() -> service.url(1L, oral)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.site(1L, oral, 2, 1, true)).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void refreshesEmploymentDirectoryForTheSchoolWithoutImportingRotatingListings() {
        var schools = mock(SchoolMapper.class);
        var zhongde = new School();
        zhongde.setCode("TSGUAS");
        var other = new School();
        other.setCode("OTHER");
        when(schools.findActiveById(1L)).thenReturn(zhongde);
        when(schools.findActiveById(2L)).thenReturn(other);
        String html = """
                <!doctype html><html><head><meta charset="UTF-8"><title>天津中德应用技术大学就业信息网</title></head>
                <body><nav>
                  <a href="/module/onlines?menu_id=28875">在线招聘</a>
                  <a href="/module/careers?menu_id=28875">校内宣讲会</a>
                  <a href="/module/careers?type=outer&amp;menu_id=28875">校外宣讲会</a>
                  <a href="/module/jobfairs?type=2&amp;menu_id=28875">双选会</a>
                  <a href="/module/news?type_id=13345&amp;menu_id=28872">就业公告</a>
                </nav><main><h2>轮播中的临时岗位</h2></main></body></html>
                """;
        var served = new java.util.concurrent.atomic.AtomicReference<>(html);
        var calls = new AtomicInteger();
        var fixture = new KnowledgeImportPreviewService(mock(KnowledgeDocumentMapper.class), schools, "tsguas.edu.cn") {
            @Override FetchedPage fetch(URI uri, KnowledgeCrawlBudget budget) {
                calls.incrementAndGet();
                return new FetchedPage(served.get().getBytes(StandardCharsets.UTF_8), "text/html; charset=UTF-8");
            }
        };
        String portal = "https://tsguas.bysjy.com.cn";
        for (String home : List.of(portal, portal + "/", portal + "/index")) {
            assertThat(fixture.allowsRefreshSourceUrl(1L, home)).isTrue();
            assertThat(fixture.allowsRefreshSourceUrl(2L, home)).isFalse();
        }
        assertThat(fixture.allowsRefreshSourceUrl(3L, portal)).isFalse();
        assertThat(fixture.allowsRefreshSourceUrl(1L, portal + "/user/login")).isFalse();
        assertThat(fixture.allowsRefreshSourceUrl(1L, portal + "/index?menu_id=28875")).isFalse();
        assertThat(fixture.allowsRefreshSourceUrl(1L, "https://another.bysjy.com.cn/")).isFalse();
        assertThatThrownBy(() -> fixture.url(1L, portal)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> fixture.site(1L, portal, 2, 1, true)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> fixture.refresh(2L, portal)).isInstanceOf(ResponseStatusException.class);
        assertThat(calls).hasValue(0);

        var preview = fixture.refresh(1L, portal + "/");
        assertThat(calls).hasValue(1);
        assertThat(preview.title()).isEqualTo("天津中德应用技术大学就业信息网");
        assertThat(preview.content()).contains(portal + "/module/onlines?menu_id=28875",
                        portal + "/module/careers?menu_id=28875", portal + "/module/jobfairs?type=2&menu_id=28875")
                .doesNotContain("轮播中的临时岗位");
        assertThat(preview.warnings()).isEmpty();
        assertThat(preview.unreadResources()).isEmpty();
        served.set(html.replace("轮播中的临时岗位", "另一批动态岗位"));
        assertThat(fixture.refresh(1L, portal + "/").content()).isEqualTo(preview.content());
        served.set(html.replace("/module/jobfairs?type=2&amp;menu_id=28875", "/index"));
        assertThatThrownBy(() -> fixture.refresh(1L, portal + "/")).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("双选会");
    }

    @Test
    void cannotTreatAnExamBoardVerificationPageAsANotice() {
        var fixture = new KnowledgeImportPreviewService(mock(KnowledgeDocumentMapper.class), "tsguas.edu.cn") {
            @Override
            FetchedPage fetch(URI uri, KnowledgeCrawlBudget budget) {
                return new FetchedPage("<html>请验证访问</html>".getBytes(StandardCharsets.UTF_8), "text/html");
            }
        };
        String url = "https://resource.neea.edu.cn/project/CET/News/CandidateNotice-CET.pdf?v=262.2";
        assertThatThrownBy(() -> fixture.refresh(1L, url)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("未返回PDF");
    }

    @Test
    void alreadyPublishedImageSourcesProduceReviewEvidenceAndDetectReplacementAtTheSameUrl() throws Exception {
        var image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        var output = new ByteArrayOutputStream();
        assertThat(ImageIO.write(image, "png", output)).isTrue();
        byte[][] bytes = {output.toByteArray()};
        var checked = new java.util.ArrayList<URI>();
        var fixture = new KnowledgeImportPreviewService(mock(KnowledgeDocumentMapper.class), "tsguas.edu.cn") {
            @Override FetchedPage fetch(URI uri, KnowledgeCrawlBudget budget) {
                return new FetchedPage("""
                        <!doctype html><html><head><title>校历</title></head><body><article>
                        <img src="/semester.png"><img src="https://tsg.tsguas.edu.cn/other.png">
                        </article></body></html>
                        """.getBytes(StandardCharsets.UTF_8), "text/html");
            }
            @Override FetchedPage fetchImage(URI uri, KnowledgeCrawlBudget budget, String imageType, int remainingBytes) {
                checked.add(uri);
                assertThat(budget).isNotNull();
                assertThat(imageType).isEqualTo("image/png");
                assertThat(remainingBytes).isGreaterThan(bytes[0].length);
                return new FetchedPage(bytes[0], imageType);
            }
        };
        String host = "https://www.tsguas.edu.cn";
        var direct = fixture.refresh(1L, host + "/semester.png");
        var article = fixture.refresh(1L, host + "/calendar.htm");
        assertThat(direct.sourceType()).isEqualTo("IMAGE");
        assertThat(direct.content()).startsWith("原图指纹 SHA-256 ");
        assertThat(article.content()).isEqualTo(direct.content());
        assertThat(OfficialHtmlContent.requiresManualReview(direct.warnings())).isTrue();
        assertThat(article.unreadResources()).contains(host + "/semester.png");
        assertThat(checked).containsExactly(URI.create(host + "/semester.png"), URI.create(host + "/semester.png"));
        assertThat(fixture.url(1L, host + "/calendar.htm").content()).isEmpty();

        image.setRGB(3, 4, java.awt.Color.BLUE.getRGB());
        output.reset();
        ImageIO.write(image, "png", output);
        bytes[0] = output.toByteArray();
        assertThat(fixture.refresh(1L, host + "/calendar.htm").content()).isNotEqualTo(article.content());
        bytes[0] = "<html>改版提示</html>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> fixture.refresh(1L, host + "/semester.png"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("原图格式与地址不符");
    }

    @Test
    void imageResponseHeadersAcceptRasterOrBoundedBinaryOnlyOnTheImageRead() throws Exception {
        String exactType = "image/png";
        var handler = service.responseBodyHandler(null, exactType, 128);
        for (String type : List.of(exactType, "application/octet-stream")) {
            var subscriber = handler.apply(responseInfo(200, type, "8"));
            subscriber.onSubscribe(mock(Flow.Subscription.class));
            subscriber.onNext(List.of(ByteBuffer.wrap(new byte[]{1, 2, 3})));
            subscriber.onComplete();
            assertThat(subscriber.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS))
                    .containsExactly((byte) 1, (byte) 2, (byte) 3);
        }
        var invalid = handler.apply(responseInfo(200, "text/html", "8"));
        invalid.onSubscribe(mock(Flow.Subscription.class));
        assertThatThrownBy(() -> invalid.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldRejectDisguisedFile() {
        var file = new MockMultipartFile("files", "fake.pdf", "application/pdf",
                "not really a PDF".getBytes());
        assertThatThrownBy(() -> service.files(1L, new MockMultipartFile[]{file}))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("格式与扩展名不符");
    }

    @Test
    void shouldExtractAndNormalizeCrawlLinks() {
        byte[] html = """
                <a href="notice/one.html">One</a>
                <a href='../two.html#details'>Two</a>
                <a href="https://www.tsguas.edu.cn/list.html?a=1&amp;b=2">List</a>
                <a href="mailto:test@example.com">Mail</a>
                <a href="javascript:void(0)">Script</a>
                """.getBytes(StandardCharsets.UTF_8);

        assertThat(service.extractLinks(URI.create("https://www.tsguas.edu.cn/news/index.html"), html))
                .containsExactly(
                        URI.create("https://www.tsguas.edu.cn/news/notice/one.html"),
                        URI.create("https://www.tsguas.edu.cn/two.html"),
                        URI.create("https://www.tsguas.edu.cn/list.html?a=1&b=2"));
    }

    @Test
    void shouldUseHtmlMetadataTitleInsteadOfNumericUrlFilename() {
        byte[] html = """
                <!doctype html><html><head><meta charset="utf-8">
                <title>新生户口常见问题及解答</title></head>
                <body><h1>新生户口常见问题及解答</h1><p>迁户自愿，请遵守年度办理时限</p></body></html>
                """.getBytes(StandardCharsets.UTF_8);
        KnowledgeImportPreview preview = ReflectionTestUtils.invokeMethod(service, "parse",
                1L, html, "1720.htm", "https://aqbw.tsguas.edu.cn/info/1008/1720.htm", "URL");
        assertThat(preview.title()).isEqualTo("新生户口常见问题及解答");
        assertThat(preview.content()).contains("迁户自愿");
        assertThat(preview.warnings()).contains(OfficialHtmlContent.FALLBACK_WARNING);
    }

    @Test
    void shouldPreviewCmsBodyAndWarnAboutUnreadImagesWithoutPublishing() {
        byte[] html = """
                <!doctype html><html><head><meta charset="utf-8"><title>分数统计</title></head>
                <body><nav>招生首页</nav><div id="vsb_newscontent"><div id="vsb_content">
                <table><tr><th>专业</th><th>最低分</th></tr><tr><td>数控</td><td>477</td></tr></table>
                <img src="supplement.jpg"></div></div><aside>变化的推荐新闻</aside></body></html>
                """.getBytes(StandardCharsets.UTF_8);
        KnowledgeImportPreview preview = ReflectionTestUtils.invokeMethod(service, "parse",
                1L, html, "1832.htm", "https://zs.tsguas.edu.cn/info/1015/1832.htm", "URL");
        assertThat(preview.content()).contains("专业 最低分", "数控 477")
                .doesNotContain("招生首页", "推荐新闻");
        assertThat(preview.warnings()).hasSize(1).doesNotContain(OfficialHtmlContent.FALLBACK_WARNING);
    }

    @Test
    void imageOnlyOfficialPageRetainsIncompleteEvidenceInsteadOfPretendingToReadIt() {
        byte[] html = "<html><head><meta charset='utf-8'><title>借阅规则</title></head><body><div id='vsb_content'><img src='/rules.jpg'></div></body></html>"
                .getBytes(StandardCharsets.UTF_8);
        KnowledgeImportPreview preview = ReflectionTestUtils.invokeMethod(service, "parse",
                1L, html, "rules.htm", "https://tsg.tsguas.edu.cn/rules.htm", "URL");
        assertThat(preview.content()).isEmpty();
        assertThat(preview.unreadResources()).containsExactly("https://tsg.tsguas.edu.cn/rules.jpg");
        assertThat(OfficialHtmlContent.requiresManualReview(preview.warnings())).isTrue();
    }

    @Test
    void shouldUseWordDocumentTitleWhenProvided() throws Exception {
        byte[] bytes;
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.getProperties().getCoreProperties().setTitle("学生服务办理指南");
            document.createParagraph().createRun().setText("按学院审核流程办理");
            document.write(output);
            bytes = output.toByteArray();
        }
        var file = new MockMultipartFile("files", "attachment-1.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes);
        assertThat(service.files(1L, new MockMultipartFile[]{file}).get(0).title())
                .isEqualTo("学生服务办理指南");
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void responseHeaderGuardsCancelBeforeReading() {
        for (var info : List.of(
                responseInfo(302, "text/html", "100"),
                responseInfo(200, "image/png", "100"),
                responseInfo(200, "application/pdf", "8388609"))) {
            var subscriber = service.responseBodyHandler().apply(info);
            AtomicInteger requested = new AtomicInteger();
            AtomicInteger cancelled = new AtomicInteger();
            subscriber.onSubscribe(new Flow.Subscription() {
                public void request(long n) { requested.incrementAndGet(); }
                public void cancel() { cancelled.incrementAndGet(); }
            });
            assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture()
                    .get(1, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class);
            assertThat(requested.get()).isZero();
            assertThat(cancelled.get()).isEqualTo(1);
        }
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void upstreamErrorsDistinguishTemporaryOutagesRateLimitsAndMissingPages() {
        var codes = Map.of(404, 400, 403, 400, 429, 429, 500, 503, 503, 503, 504, 503);
        codes.forEach((upstream, expected) -> {
            var subscriber = service.responseBodyHandler().apply(responseInfo(upstream, "text/html", "100"));
            var subscription = mock(Flow.Subscription.class);
            subscriber.onSubscribe(subscription);
            var error = assertThrows(ExecutionException.class,
                    () -> subscriber.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS));
            assertThat(error.getCause()).isInstanceOfSatisfying(ResponseStatusException.class, rejection -> {
                assertThat(rejection.getStatusCode().value()).isEqualTo(expected);
                assertThat(rejection.getReason()).isEqualTo("网页返回状态 " + upstream);
            });
            org.mockito.Mockito.verify(subscription).cancel();
            org.mockito.Mockito.verifyNoMoreInteractions(subscription);
        });
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void allowedBodyWithoutContentLengthRemainsBounded() {
        var subscriber = service.responseBodyHandler().apply(responseInfo(200, "text/html", null));
        AtomicInteger cancelled = new AtomicInteger();
        subscriber.onSubscribe(new Flow.Subscription() {
            public void request(long n) { }
            public void cancel() { cancelled.incrementAndGet(); }
        });
        subscriber.onNext(List.of(ByteBuffer.allocate(8 * 1024 * 1024), ByteBuffer.wrap(new byte[]{1})));
        assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(BoundedKnowledgeBodySubscriber.BodyLimitException.class);
        assertThat(cancelled.get()).isEqualTo(1);
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void scanResponseBodyUsesRemainingBudgetInsteadOfAnotherTwelveSeconds() {
        AtomicLong nanos = new AtomicLong();
        var budget = new KnowledgeCrawlBudget(Duration.ofMillis(200), nanos::get);
        nanos.set(Duration.ofMillis(180).toNanos());
        var subscriber = service.responseBodyHandler(budget).apply(responseInfo(200, "text/html", null));
        AtomicInteger cancelled = new AtomicInteger();
        subscriber.onSubscribe(new Flow.Subscription() {
            public void request(long n) { }
            public void cancel() { cancelled.incrementAndGet(); }
        });
        assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(java.util.concurrent.TimeoutException.class);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(1))
                .untilAsserted(() -> assertThat(cancelled.get()).isEqualTo(1));
    }

    @Test
    @org.junit.jupiter.api.Timeout(10)
    void scanDeadlineBeforeResponseHeadersCancelsWithoutRequestingBody() {
        AtomicLong nanos = new AtomicLong();
        var budget = new KnowledgeCrawlBudget(Duration.ofSeconds(20), nanos::get);
        nanos.set(Duration.ofSeconds(20).toNanos());
        var subscriber = service.responseBodyHandler(budget).apply(responseInfo(200, "text/html", null));
        AtomicInteger requested = new AtomicInteger(), cancelled = new AtomicInteger();
        subscriber.onSubscribe(new Flow.Subscription() {
            public void request(long n) { requested.incrementAndGet(); }
            public void cancel() { cancelled.incrementAndGet(); }
        });
        assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get(1, TimeUnit.SECONDS))
                .hasCauseInstanceOf(KnowledgeCrawlBudget.Exhausted.class);
        assertThat(requested.get()).isZero();
        assertThat(cancelled.get()).isEqualTo(1);
    }

    private HttpResponse.ResponseInfo responseInfo(int status, String type, String length) {
        HttpHeaders headers = HttpHeaders.of(length == null ? Map.of("content-type", List.of(type))
                : Map.of("content-type", List.of(type), "content-length", List.of(length)), (k, v) -> true);
        return new HttpResponse.ResponseInfo() {
            public int statusCode() { return status; }
            public HttpHeaders headers() { return headers; }
            public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        };
    }
}
