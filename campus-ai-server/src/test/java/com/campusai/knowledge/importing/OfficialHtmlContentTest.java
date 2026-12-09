package com.campusai.knowledge.importing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(5)
class OfficialHtmlContentTest {
    private OfficialHtmlContent.Result parse(String body) throws Exception {
        return OfficialHtmlContent.extract(("<html><head><meta charset='UTF-8'><title>官网标题</title></head><body>"
                + body + "</body></html>").getBytes(StandardCharsets.UTF_8), "https://jwc.tsguas.edu.cn/info/1/2.htm");
    }

    @Test void nestedCmsBodiesAreReadOnceWithoutSurroundingNews() throws Exception {
        var result = parse("<nav>菜单</nav><div id='vsb_newscontent'><div id='vsb_content'><p>办理时间</p>"
                + "<p>周一至周五</p></div></div><aside>本周活动</aside><footer>版权所有</footer>");
        assertThat(result.title()).isEqualTo("官网标题");
        assertThat(result.content()).isEqualTo("办理时间\n周一至周五");
        assertThat(result.warnings()).isEmpty();
    }
    @Test void detectsOnlyAnExplicitWithdrawalPage() throws Exception {
        assertThatThrownBy(() -> parse("<p>该内容已经被撤销。</p>"))
                .isInstanceOfSatisfying(OfficialSourceWithdrawal.Confirmed.class,
                        failure -> assertThat(failure.notice()).isEqualTo("该内容已经被撤销。"));
        assertThat(parse("<article><p>此前公告已撤销。本公告公布新的办理时间。</p></article>").content())
                .contains("新的办理时间");
    }
    @Test void deeplyNestedCmsNodesDoNotMaterializeQuadraticAncestorLists() throws Exception {
        var result = parse("<div class='v_news_content'>".repeat(15000)
                + "<p>只读一次正文</p>" + "</div>".repeat(15000));
        assertThat(result.content()).isEqualTo("只读一次正文");
    }
    @Test void rotatingRecommendationsDoNotChangeTheArticle() throws Exception {
        String article = "<div id='vsb_content_500'><p>联系电话28776001</p></div>";
        assertThat(parse("<nav>旧菜单</nav>" + article + "<aside>活动A</aside>").content())
                .isEqualTo(parse("<nav>新菜单</nav>" + article + "<aside>活动B</aside>").content());
    }
    @Test void siblingBodiesAndTableRowsAreNotDropped() throws Exception {
        var result = parse("<div id='vsb_content_1'><p>学生材料</p></div><div id='vsb_content_2'>"
                + "<table><tr><th>专业</th><th>最低分</th></tr><tr><td>数控</td><td>477</td></tr></table></div>");
        assertThat(result.content()).contains("学生材料", "专业", "最低分", "数控", "477");
        assertThat(result.content().indexOf("专业")).isLessThan(result.content().indexOf("数控"));
    }
    @Test void semanticArticleRemovesHiddenAndNavigationText() throws Exception {
        var result = parse("<nav>全站菜单</nav><article><nav>文章导航</nav><p>正文<br>第二行</p>"
                + "<span hidden>隐藏文本</span><script>令牌</script><style>样式</style></article><aside>新闻</aside>");
        assertThat(result.content()).isEqualTo("正文\n第二行");
        assertThat(result.warnings()).isEmpty();
    }
    @Test void imagesAndAttachmentsRemainExplicitlyUnverified() throws Exception {
        var result = parse("<div class='v_news_content'><p>附件如下</p><img alt='未核读图片' src='table.jpg'>"
                + "<a href='/system/_content/download.jsp?id=3'>申请表</a></div>");
        assertThat(result.content()).contains("申请表").doesNotContain("未核读图片");
        assertThat(result.warnings()).hasSize(2);
    }
    @Test void imageOnlyCmsDoesNotFallBackToNavigationAsContent() throws Exception {
        var result = parse("<nav>有文字的菜单</nav><div id='vsb_content'><img src='rule.jpg'></div>");
        assertThat(result.content()).isEmpty();
        assertThat(result.warnings()).hasSize(1);
        assertThat(result.unreadResources()).containsExactly("https://jwc.tsguas.edu.cn/info/1/rule.jpg");
    }
    @Test void changingAttachmentOrImageUrlIsVisibleEvenWhenTextDoesNotChange() throws Exception {
        var before = parse("<div id='vsb_content'><p>请读附件</p><img src='old.jpg'></div><a href='/files/old.pdf'>下载</a>");
        var after = parse("<div id='vsb_content'><p>请读附件</p><img src='new.jpg'></div><a href='/files/new.pdf'>下载</a>");
        assertThat(before.content()).isEqualTo(after.content());
        assertThat(before.unreadResources()).isNotEqualTo(after.unreadResources());
        assertThat(after.unreadResources()).contains("https://jwc.tsguas.edu.cn/files/new.pdf");
        assertThat(OfficialHtmlContent.requiresManualReview(after.warnings())).isTrue();
    }
    @Test void embeddedDocumentsRetainOriginalReference() throws Exception {
        var result = parse("<div id='vsb_content'><p>学生制度汇编</p><iframe src='/files/handbook.pdf'></iframe></div>");
        assertThat(result.unreadResources()).containsExactly("https://jwc.tsguas.edu.cn/files/handbook.pdf");
        assertThat(OfficialHtmlContent.requiresManualReview(result.warnings())).isTrue();
        assertThat(OfficialHtmlContent.requiresManualReview(java.util.List.of(OfficialHtmlContent.CONTACTS_ONLY_WARNING))).isFalse();
    }
    @Test void independentCampusDepartmentFooterProvidesContactsWithoutNavigation() throws Exception {
        var result = OfficialHtmlContent.extract("""
                <nav>新闻与推荐栏目</nav>
                <section><p>报名活动的动态列表</p></section>
                <a href="/news/download/handbook.pdf">独立新闻附件</a>
                <div class="footer"><div>示例大学安全工作部</div><div>地址：示例校园1号</div>
                <div>办公室电话：022-12345678</div><div>部门邮箱：office@example.edu</div></div>
                """.getBytes(StandardCharsets.UTF_8), "https://dept.tsguas.edu.cn/");
        assertThat(result.content()).contains("示例大学安全工作部", "办公室电话：022-12345678")
                .doesNotContain("新闻", "报名活动", "独立新闻附件");
        assertThat(result.warnings()).containsExactly(OfficialHtmlContent.CONTACTS_ONLY_WARNING);
        assertThat(result.unreadResources()).isEmpty();
    }
    @Test void admissionsContactTableProvidesDetailsWithoutDecorativeIcons() throws Exception {
        var result = OfficialHtmlContent.extract("""
                <meta charset='UTF-8'><section>每日招生动态</section><footer><table>
                <tr><td><img alt="" src="/decorative.png"></td><td>地址：示例校园1号</td></tr>
                <tr><td><img alt="" src="/phone.png"></td><td>招生咨询电话：本专科—022-12345678</td><td>研究生—022-87654321</td></tr>
                <tr><td></td><td>邮编：300350</td></tr></table><img alt="公众号二维码" src="/qr.png"></footer>
                """.getBytes(StandardCharsets.UTF_8), "https://zs.tsguas.edu.cn/");
        assertThat(result.content()).contains("招生咨询电话", "022-12345678", "022-87654321")
                .doesNotContain("每日招生动态", "公众号");
        assertThat(result.warnings()).containsExactly(OfficialHtmlContent.CONTACTS_ONLY_WARNING);
        assertThat(result.unreadResources()).isEmpty();
    }
    @Test void libraryMailboxReadsOnlyThePublishedIntroductionAndInstructions() throws Exception {
        String html = """
                <meta charset='UTF-8'><nav>导航信息</nav><span class="ttext">　“馆长信箱”是读者留言窗口。</span>
                <table><tr><td class="greentxt"><img src="/bullet.jpg">写信须知：<br>
                <span class="ttext">请说明情况。<br>一般在五个工作日内答复。</span></td></tr></table>
                <form>账户登录</form>
                """;
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        var result = OfficialHtmlContent.extract(bytes, "https://tsg.tsguas.edu.cn/gzxx.htm");
        assertThat(result.content()).contains("读者留言窗口", "写信须知", "五个工作日")
                .doesNotContain("导航信息", "账户登录");
        assertThat(result.warnings()).isEmpty();
        assertThat(OfficialHtmlContent.extract(bytes, "https://tsg.tsguas.edu.cn/other.htm").warnings())
                .contains(OfficialHtmlContent.FALLBACK_WARNING);
    }
    @Test void libraryCatalogueChecksTheEntryWithoutTreatingRecommendationsAsHoldings() throws Exception {
        String catalog = "http://lib.tsguas.edu.cn:8080/opac/search_adv.php#/index";
        byte[] page = ("""
                <meta charset="UTF-8">
                <table><tr><td><a href="%s"><span> &gt; </span><span>&nbsp;书目检索&nbsp;</span></a></td></tr></table>
                <div><a href="/info/new.htm">阅读推荐：合成新书</a></div><nav>学校链接</nav>
                """.formatted(catalog)).getBytes(StandardCharsets.UTF_8);
        var directory = OfficialHtmlContent.extract(page, "https://tsg.tsguas.edu.cn/gzzy.htm");
        assertThat(directory.content()).isEqualTo("书目检索入口\n" + catalog);
        assertThat(directory.warnings()).containsExactly(OfficialHtmlContent.LIBRARY_CATALOG_WARNING);
        assertThat(OfficialHtmlContent.requiresManualReview(directory.warnings())).isTrue();
        assertThat(directory.unreadResources()).isEmpty();
        assertThat(OfficialHtmlContent.extract(page, "https://tsg.tsguas.edu.cn/other.htm").warnings())
                .contains(OfficialHtmlContent.FALLBACK_WARNING);
    }

    @Test void missingOrAmbiguousCatalogueEntryStillRequiresVerification() throws Exception {
        for (String html : java.util.List.of("<div>仅有推荐书单</div>",
                "<a href='https://lib.tsguas.edu.cn/opac/new'>书目检索</a>"
                        + "<a href='https://lib.tsguas.edu.cn/opac/old'>书目检索</a>")) {
            assertThat(OfficialHtmlContent.extract(html.getBytes(StandardCharsets.UTF_8),
                    "https://tsg.tsguas.edu.cn/gzzy.htm").warnings()).contains(OfficialHtmlContent.FALLBACK_WARNING);
        }
    }

    @Test void audioAndVideoRequireReviewWithDirectOrNestedSources() throws Exception {
        for (String media : java.util.List.of("<video src='/guide.mp4'></video>",
                "<video><source src='/guide.mp4'></video>", "<audio src='/guide.mp3'></audio>",
                "<audio><source src='/guide.mp3'></audio>")) {
            var result = parse("<article><p>请核读媒体说明</p>" + media + "</article>");
            assertThat(result.content()).isEqualTo("请核读媒体说明");
            assertThat(result.warnings()).anyMatch(warning -> warning.contains("音视频"));
            assertThat(OfficialHtmlContent.requiresManualReview(result.warnings())).isTrue();
            assertThat(result.unreadResources()).containsExactly("https://jwc.tsguas.edu.cn/guide."
                    + (media.contains("mp4") ? "mp4" : "mp3"));
        }
    }
    @Test void attachmentsOutsideTheCmsBodyStillRequireReview() throws Exception {
        var result = parse("<div id='vsb_content'><p>请阅读办理要求</p></div>"
                + "<div><a href='/system/_content/download.jsp?id=5'>手册附件</a></div>");
        assertThat(result.content()).isEqualTo("请阅读办理要求");
        assertThat(result.warnings()).hasSize(1).allMatch(warning -> warning.contains("页面有下载附件"));
    }
    @Test void unknownLayoutIsMarkedAsPagePreviewNotATrustedSourceSnapshot() throws Exception {
        var result = parse("<nav>导航</nav><div><p>未知布局正文</p></div>");
        assertThat(result.content()).isEqualTo("未知布局正文");
        assertThat(result.warnings()).containsExactly(OfficialHtmlContent.FALLBACK_WARNING);
    }
    @org.junit.jupiter.api.Test
    void homepageContactsExcludeRotatingNewsAndCopyright() throws Exception {
        String html="<title>合成学校</title><nav>导航</nav><div>每天变化的新闻</div><div class='footer'><div class='address'><p>联系我们</p><p>地址：合成校区2号<br>电话：022-12345678<br>招生咨询电话：022-23456789</p></div><p>动态版权和推荐内容</p></div>";
        var result=OfficialHtmlContent.extract(html.getBytes(java.nio.charset.StandardCharsets.UTF_8),"https://school.example/");
        org.assertj.core.api.Assertions.assertThat(result.content()).contains("合成校区2号","022-12345678").doesNotContain("导航","新闻","版权");
        org.assertj.core.api.Assertions.assertThat(result.warnings()).doesNotContain(OfficialHtmlContent.FALLBACK_WARNING);
    }
    @org.junit.jupiter.api.Test
    void contactLikeUnstructuredContentAndNonHomePagesRemainUnconfirmed() throws Exception {
        String incomplete="<div class='address'>联系我们 地址：合成校区2号 但没有完整联系方式</div>";
        var result=OfficialHtmlContent.extract(incomplete.getBytes(java.nio.charset.StandardCharsets.UTF_8),"https://school.example/");
        org.assertj.core.api.Assertions.assertThat(result.warnings()).contains(OfficialHtmlContent.FALLBACK_WARNING);
        String footer="<div class='address'>联系我们 地址：合成校区2号 电话：022-12345678 邮编：300350</div>";
        var article=OfficialHtmlContent.extract(footer.getBytes(java.nio.charset.StandardCharsets.UTF_8),"https://school.example/article/notice.html");
        org.assertj.core.api.Assertions.assertThat(article.warnings()).contains(OfficialHtmlContent.FALLBACK_WARNING);
    }
}
