package com.campusai.search;
import com.campusai.dto.WebSourceResponse;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.mapper.SchoolMapper;
import com.campusai.school.entity.School;
import com.campusai.search.model.WebSearchResult;
import com.campusai.search.model.WebSearchResult.Evidence;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class OfficialWebResearchServiceTest {
 @Test void cetReleaseUsesTheSameCycleOfficialBodyAndItsSeparateReportOpening() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String older = "https://www.neea.edu.cn/html1/report/2608/6-1.htm";
  String release = "https://cet.neea.edu.cn/html1/report/2702/1-1.htm";
  String title = "2026年下半年全国大学英语四、六级考试（CET）成绩查询有关安排";
  when(reader.readCetNoticeIndex()).thenReturn(Optional.of(Jsoup.parse("""
          <a href="%s" title="2026年上半年全国大学英语四、六级考试成绩查询有关安排">旧考次</a>
          <a href="%s" title="%s">合成同考次公告</a>
          """.formatted(older, release, title))));
  when(reader.readReferenced(release)).thenReturn(Optional.of(new OfficialWebArticleReader.Article(title, """
          一、开通时间
          2027年2月26日 上午6时
          二、查询内容
          2026年下半年全国大学英语四、六级考试成绩
          四、电子成绩报告单
          3月5日（周五）9时起，考生可登录中国教育考试网。
          """, "2027-02-23")));

  var period = new PublicWebQueryPlanner.CetPeriod("2026", "下半年");
  var now = LocalDateTime.of(2027, 2, 25, 10, 0);
  var notice = service.findCetScoreNotice(period, now.toLocalDate()).orElseThrow();
  assertThat(notice.scores()).isEqualTo(new CetScoreNotice.Time(LocalDate.of(2027, 2, 26), LocalTime.of(6, 0)));
  assertThat(notice.reports()).isEqualTo(new CetScoreNotice.Time(LocalDate.of(2027, 3, 5), LocalTime.of(9, 0)));
  var reply = CetPublicSchedule.answer("英语四级查分时间和电子成绩报告单怎么下载？", List.of(), now,
      () -> true, service, false).orElseThrow();
  assertThat(reply.text()).contains("将于 2027 年 2 月 26 日 06:00", "将于 2027 年 3 月 5 日 09:00")
      .doesNotContain("预计", "计划", "准考证", "10 个工作日");
  assertThat(reply.sources()).extracting(WebSearchResult::url).contains(release).doesNotContain(older);
  assertThat(service.findCetScoreNotice(period, now.toLocalDate().minusDays(3))).isEmpty();
  verify(reader, never()).readReferenced(older);
  verifyNoInteractions(web);
 }

 @Test void fixedCetIndexStillWorksWhenTheSearchProviderHasNoKey() {
  var web = mock(WebSearchService.WithOutcome.class);
  var reader = mock(OfficialWebArticleReader.class);
  when(web.permitsOfficialReads()).thenReturn(true);
  when(web.lookup(anyString(), anyList())).thenReturn(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of()));
  var observed = new ArrayList<WebSearchOutcome.State>();
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader).observingSearches(observed::add);
  String url = "https://www.neea.edu.cn/html1/report/2609/1-1.htm";
  String title = "2026年下半年全国大学英语四、六级考试报名工作启动";
  when(reader.readCetNoticeIndex()).thenReturn(Optional.of(Jsoup.parse(
          "<a href='" + url + "' title='" + title + "'>本次通知</a>")));
  var article = new OfficialWebArticleReader.Article(title, "本轮四、六级笔试于12月12日举行。", "2026-09-02");
  when(reader.inspect(url)).thenReturn(readable(article));
  assertThat(service.search(null, "2026年下半年四六级笔试什么时候考？")).containsExactly(
          new WebSearchResult(title, url, article.text(), article.publishedDate(), Evidence.OFFICIAL_ARTICLE));
  assertThat(observed).containsExactly(WebSearchOutcome.State.UNAVAILABLE);
  verify(reader, never()).readAcademicNoticeIndex();
 }

 @Test void campusRegistrationUsesTheCampusIndexEvenWhenTheQuestionUsesAShortName() {
  var web = mock(WebSearchService.WithOutcome.class);
  var reader = mock(OfficialWebArticleReader.class);
  when(web.permitsOfficialReads()).thenReturn(true);
  when(web.lookup(anyString(), anyList())).thenReturn(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of()));
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String url = "https://jwc.tsguas.edu.cn/info/1887/5350.htm";
  String title = "天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知";
  when(reader.readAcademicNoticeIndex()).thenReturn(Optional.of(Jsoup.parse(
          "<a href='" + url + "' title='" + title + "'>本校通知</a>")));
  when(reader.inspect(url)).thenReturn(readable(new OfficialWebArticleReader.Article(
          title, "本校9月28日17时截止报名，12月1日9时起打印笔试准考证。", "2026-09-09")));
  assertThat(service.search(null, "中德2026年下半年四六级报名截止和笔试准考证打印时间？"))
          .singleElement().satisfies(hit -> {
           assertThat(hit.url()).isEqualTo(url);
           assertThat(hit.content()).contains("9月28日17时", "12月1日9时");
          });
  verify(reader, never()).readCetNoticeIndex();
 }

 @Test void withdrawnFirstCampusIndexEntryDoesNotHideTheNextSameCycleOriginal() {
  var web = mock(WebSearchService.WithOutcome.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  when(web.permitsOfficialReads()).thenReturn(true);
  when(web.lookup(anyString(), anyList())).thenReturn(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of()));
  String first = "https://jwc.tsguas.edu.cn/info/1887/5351.htm";
  String second = "https://jwc.tsguas.edu.cn/info/1887/5350.htm";
  String title = "天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知";
  when(reader.readAcademicNoticeIndex()).thenReturn(Optional.of(Jsoup.parse(
          "<a href='" + first + "' title='" + title + "'>旧目录项</a>"
                  + "<a href='" + second + "' title='" + title + "'>更新后的本校通知</a>")));
  when(reader.inspect(first)).thenReturn(withdrawnPage());
  when(reader.inspect(second)).thenReturn(readable(new OfficialWebArticleReader.Article(
          title, "本校报名9月28日17时截止。", "2026-09-09")));
  assertThat(service.search(null, "本校2026年下半年四六级报名几点截止？"))
          .extracting(WebSearchResult::url).containsExactly(second);
  verify(reader).inspect(first);
  verify(reader).inspect(second);
  verify(reader).readAcademicNoticeIndex();
  verify(reader, never()).readCetNoticeIndex();
 }

 @Test void failedProviderHitsLeaveRoomForTwoSameCycleIndexOriginals() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String root = "https://www.neea.edu.cn/html1/report/2609/";
  String providerFirst = root + "6-1.htm", providerSecond = root + "7-1.htm";
  String unavailable = root + "8-1.htm", verified = root + "1-1.htm";
  String title = "2026年下半年全国大学英语四、六级考试报名工作启动";
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString(), anyList())).thenReturn(List.of(
          new WebSearchResult(title, providerFirst, "合成旧索引", ""),
          new WebSearchResult(title, providerSecond, "合成另一个索引", "")));
  when(reader.inspect(providerFirst)).thenReturn(withdrawnPage());
  when(reader.readCetNoticeIndex()).thenReturn(Optional.of(Jsoup.parse(
          "<a href='" + unavailable + "' title='" + title + "'>暂时不可访问</a>"
                  + "<a href='" + verified + "' title='" + title + "'>本次通知</a>")));
  when(reader.inspect(unavailable)).thenReturn(new OfficialWebArticleReader.Inspection(Optional.empty(), false));
  when(reader.inspect(verified)).thenReturn(readable(new OfficialWebArticleReader.Article(
          title, "本轮四、六级笔试于12月12日举行。", "2026-09-02")));
  assertThat(service.search(null, "2026年下半年四六级笔试什么时候考试？"))
          .filteredOn(WebSearchResult::hasOfficialBody).extracting(WebSearchResult::url).containsExactly(verified);
  verify(reader, never()).inspect(providerSecond);
  verify(reader, times(3)).inspect(anyString());
 }

 @Test void campusIndexRecoveryStopsAfterThreeOriginalsAndStaysWithinSchoolScope() {
  var web = mock(WebSearchService.WithOutcome.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  when(web.permitsOfficialReads()).thenReturn(true);
  when(web.lookup(anyString(), anyList())).thenReturn(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of()));
  String title = "天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知";
  String root = "https://jwc.tsguas.edu.cn/info/1887/";
  String links = java.util.stream.IntStream.range(5351,5355)
          .mapToObj(id -> "<a href='" + root + id + ".htm' title='" + title + "'>本校通知</a>")
          .collect(java.util.stream.Collectors.joining());
  when(reader.readAcademicNoticeIndex()).thenReturn(Optional.of(Jsoup.parse(links)));
  when(reader.inspect(anyString())).thenReturn(new OfficialWebArticleReader.Inspection(Optional.empty(), false));
  assertThat(service.search(null, "本校2026年下半年四六级报名几点截止？")).isEmpty();
  verify(reader, times(3)).inspect(anyString());
  verify(reader, never()).inspect(root + "5354.htm");
  verify(reader).readAcademicNoticeIndex();
  verify(reader, never()).readCetNoticeIndex();
 }

 @Test void aMissingCampusRuleDoesNotFallBackToNationalInstructionsAndDisabledWebDoesNotRead() {
  var web = mock(WebSearchService.WithOutcome.class);
  var reader = mock(OfficialWebArticleReader.class);
  when(web.permitsOfficialReads()).thenReturn(true);
  when(web.lookup(anyString(), anyList())).thenReturn(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of()));
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  when(reader.readAcademicNoticeIndex()).thenReturn(Optional.empty());
  assertThat(service.search(null, "本校2026年下半年四六级报名几点截止？")).isEmpty();
  verify(reader).readAcademicNoticeIndex();
  verify(reader, never()).readCetNoticeIndex();
  var disabledReader = mock(OfficialWebArticleReader.class);
  when(web.permitsOfficialReads()).thenReturn(false);
  var disabled = new OfficialWebResearchService(web, mock(SchoolMapper.class), disabledReader);
  assertThat(disabled.search(null, "2026年下半年四六级笔试什么时候考？")).isEmpty();
  verifyNoInteractions(disabledReader);
 }

 @Test void providedNoticesPreserveOrderAndOnlyUseTheExactReadPages() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String first = "https://jwc.tsguas.edu.cn/info/1887/5349.htm";
  String second = "https://zs.tsguas.edu.cn/info/1008/1911.htm";
  String unrelated = "https://example.org/other";
  var request = ProvidedOfficialNotice.parse("对照[" + "开学通知](" + first + ")、" + second + "。还有 " + unrelated).orElseThrow();
  assertThat(request.linkCount()).isEqualTo(3);
  assertThat(request.urls()).containsExactly(first, second);
  assertThat(request.focus()).contains("开学通知").doesNotContain("https://");
  var article = new OfficialWebArticleReader.Article("合成开学通知", "第一、二周安排补考。", "2026-09-03");
  var attachments = new OfficialWebArticleReader.AttachmentIndex("合成招生附件", "2026-10-21", List.of("考试大纲.pdf"));
  when(reader.inspectReferenced(first)).thenReturn(new OfficialWebArticleReader.Inspection(Optional.of(article), false));
  when(reader.inspectReferenced(second)).thenReturn(new OfficialWebArticleReader.Inspection(Optional.empty(), false, Optional.of(attachments)));

  var result = service.readProvidedNotices(request);

  assertThat(result.state()).isEqualTo(WebSearchOutcome.State.PARTIAL);
  assertThat(result.sources()).containsExactly(
          new WebSearchResult(article.title(), first, article.text(), article.publishedDate(), Evidence.OFFICIAL_ARTICLE),
          new WebSearchResult(attachments.title(), second, "考试大纲.pdf", attachments.publishedDate(), Evidence.OFFICIAL_ATTACHMENT_INDEX));
  verify(reader).inspectReferenced(first);
  verify(reader).inspectReferenced(second);
  verifyNoMoreInteractions(reader);
  verifyNoInteractions(web);
 }

 @Test void shortEducationExamLinksUseOneVerifiedPublication() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String path = "/html1/report/2609/1-1.htm";
  String canonical = "https://www.neea.edu.cn" + path;
  var request = ProvidedOfficialNotice.parse("口试和笔试准考证分别何时打印？ https://cet.neea.cn" + path
          + " https://www.neea.cn" + path + " " + canonical).orElseThrow();
  assertThat(request.urls()).containsExactly(canonical);
  assertThat(request.linkCount()).isEqualTo(1);
  var article = new OfficialWebArticleReader.Article("2026年下半年全国大学英语四、六级考试报名工作启动",
          "口试准考证11月17日9时起打印，笔试准考证12月1日9时起打印。", "2026-09-02");
  when(reader.inspectReferenced(canonical)).thenReturn(readable(article));
  var outcome = service.readProvidedNotices(request);
  assertThat(outcome.state()).isEqualTo(WebSearchOutcome.State.COMPLETED);
  assertThat(outcome.sources()).containsExactly(
          new WebSearchResult(article.title(), canonical, article.text(), article.publishedDate(), Evidence.OFFICIAL_ARTICLE));
  verify(reader).inspectReferenced(canonical);
  verifyNoMoreInteractions(reader);
  verifyNoInteractions(web);
 }

 @Test void aliasedSearchHitsAreDeduplicatedWithoutReplacingTheSchoolNotice() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String path = "/html1/report/2609/1-1.htm";
  String canonical = "https://www.neea.edu.cn" + path;
  String campus = "https://jwc.tsguas.edu.cn/info/1887/5350.htm";
  String nationalTitle = "2026年下半年全国大学英语四、六级考试报名工作启动";
  String schoolTitle = "天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知";
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString(), anyList())).thenReturn(List.of(
          new WebSearchResult(nationalTitle, "https://cet.neea.cn" + path, "各校报名时间不同", ""),
          new WebSearchResult(nationalTitle, "https://www.neea.cn" + path, "各校报名时间不同", ""),
          new WebSearchResult(schoolTitle, campus, "本校报名截止时间", "")));
  when(reader.inspect(canonical)).thenReturn(readable(new OfficialWebArticleReader.Article(nationalTitle,
          "笔试为12月12日，各考点按本校安排接受报名。", "2026-09-02")));
  when(reader.inspect(campus)).thenReturn(readable(new OfficialWebArticleReader.Article(schoolTitle,
          "本校9月28日17时结束报名，笔试为12月12日。", "2026-09-09")));
  assertThat(service.search(null, "天津中德2026年下半年四六级报名截止和考试是几号？"))
          .extracting(WebSearchResult::url).containsExactly(campus, canonical);
  verify(reader).inspect(canonical);
 }

 @Test void capturesOnlyExactSameSiteDownloadOptionsFromTheVisibleNoticeList() {
  String notice = "https://zs.tsguas.edu.cn/info/1008/1911.htm";
  String path = "/system/_content/download.jsp?urltype=news.DownloadAttachUrl&owner=100&wbfileid=200";
  String html = """
          <base href="https://example.org/">
          <div class="main">
            <h3 class="newsTitle3">2027年考生须知</h3><h4 class="newsTitle4">2026-10-21</h4>
            <div id="vsb_content">见附件。</div>
            <ul>
              <li>附件【<a href="%s">考生须知.pdf</a>】</li>
              <li>附件【<a href="%s">合成专业大纲.pdf</a>】</li>
              <li>附件【<a href="%s&amp;extra=1">合成专业大纲.pdf</a>】</li>
              <li>附件【<a href="/system/_content/download.jsp?wbfileid=200">参数缺少.pdf</a>】</li>
            </ul>
          </div>
          """.formatted(path, path, path);
  var index = OfficialWebArticleReader.inspectPage(Jsoup.parse(html, notice)).attachments().orElseThrow();
  assertThat(index.names()).containsExactly("考生须知.pdf", "合成专业大纲.pdf", "参数缺少.pdf");
  assertThat(index.links()).containsOnly(entry("考生须知.pdf", "https://zs.tsguas.edu.cn" + path));
 }

 @Test void attachmentLinksDoNotChooseBetweenDuplicateFilesOrFollowInjectedTargets() {
  String notice = "https://zs.tsguas.edu.cn/info/1008/1911.htm";
  String valid = "/system/_content/download.jsp?wbfileid=200&amp;owner=100&amp;urltype=news.DownloadAttachUrl";
  String html = """
          <div class="main">
            <h3 class="newsTitle3">2027年考试安排</h3><h4 class="newsTitle4">2026-10-21</h4>
            <div id="vsb_content">见附件。</div><ul>
              <li>附件【<a href="%s">顺序不同.pdf</a>】</li>
              <li>附件【<a href="%s">同名.pdf</a>】</li>
              <li>附件【<a href="/system/_content/download.jsp?wbfileid=201&amp;owner=100&amp;urltype=news.DownloadAttachUrl">同名.pdf</a>】</li>
              <li>附件【<a href="/system/_content/download.jsp?wbfileid=200&amp;owner=100&amp;urltype=news.DownloadAttachUrl&amp;next=https://example.org">外跳参数.pdf</a>】</li>
              <li>附件【<a href="https://example.org/file.pdf">外站.pdf</a>】</li>
              <li>附件【<a href="//example.org/system/_content/download.jsp?wbfileid=200">协议相对.pdf</a>】</li>
              <li>附件【<a href="/system/_content/download.jsp?wbfileid=200&amp;owner=1%%0a&amp;urltype=news.DownloadAttachUrl">编码控制符.pdf</a>】</li>
            </ul>
          </div>
          """.formatted(valid, valid);
  var index = OfficialWebArticleReader.inspectPage(Jsoup.parse(html, notice)).attachments().orElseThrow();
  assertThat(index.links()).containsOnly(entry("顺序不同.pdf", "https://zs.tsguas.edu.cn" + valid.replace("&amp;", "&")));
  assertThat(index.names()).contains("同名.pdf", "外跳参数.pdf", "编码控制符.pdf").doesNotContain("外站.pdf", "协议相对.pdf");
 }

 @Test void aWithdrawnDirectNoticeYieldsNoEvidenceAndNoReplacementSearch() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String url = "https://jwc.tsguas.edu.cn/info/1887/5349.htm";
  when(reader.inspectReferenced(url)).thenReturn(new OfficialWebArticleReader.Inspection(Optional.empty(), true));

  assertThat(ProvidedOfficialNotice.parse(url + "?preview=1")).isEmpty();
  assertThat(ProvidedOfficialNotice.parse("https://jwc.tsguas.edu.cn/")).isEmpty();
  assertThat(service.readProvidedNotices(ProvidedOfficialNotice.parse(url + "。").orElseThrow()))
          .isEqualTo(new WebSearchOutcome(WebSearchOutcome.State.UNAVAILABLE, List.of()));
  verify(reader).inspectReferenced(url);
  verifyNoMoreInteractions(reader);
  verifyNoInteractions(web);
 }

 @Test void selectsDatePassagesFromTheWholeVerifiedArticleEvenWhenTheTopicExcerptWouldBeTooShort() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String url = "https://jwc.tsguas.edu.cn/info/1887/5285.htm";
  String opening = "图书馆准考证打印、打印日期、报名网站。".repeat(230);
  String passage = "9月24日前向课程负责人推送线上资料。";
  var previous = new WebSourceResponse("合成实验室通知", url, "2026-09-16", Evidence.OFFICIAL_ARTICLE.name());
  when(reader.readReferenced(url)).thenReturn(Optional.of(new OfficialWebArticleReader.Article(
          previous.getTitle(), opening + "\n" + passage, previous.getPublishedDate())));
  assertThat(service.readReferencedDate(previous, "那9月24日是给谁的？"))
          .get().extracting(WebSearchResult::content).isEqualTo(passage);
  assertThat(service.readReferencedDate(previous, "那2027年9月24日呢？"))
          .get().extracting(WebSearchResult::content).isEqualTo("");
  verifyNoInteractions(web);
 }

 @Test void reopensAnExplicitReferenceOnlyWhenTheOfficialArticleStillMatchesItsIdentity() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String url = "https://jwc.tsguas.edu.cn/info/1887/5285.htm";
  var previous = new WebSourceResponse("合成实验室通知", url, "2026-09-16", Evidence.OFFICIAL_ARTICLE.name());
  var original = new OfficialWebArticleReader.Article("合成实验室通知", "9月24日前向负责教师推送资料。", "2026-09-16");
  when(reader.readReferenced(url)).thenReturn(Optional.of(original));
  assertThat(service.readReferencedOriginal(previous, "9月24日给谁？")).contains(
          new WebSearchResult(original.title(), url, original.text(), original.publishedDate(), Evidence.OFFICIAL_ARTICLE));
  assertThat(service.readReferencedOriginal(new WebSourceResponse(previous.getTitle(), url, "2025-09-16",
          Evidence.OFFICIAL_ARTICLE.name()), "几号？")).isEmpty();
  assertThat(service.readReferencedOriginal(new WebSourceResponse(previous.getTitle(), "https://jwc.tsguas.edu.cn/", "",
          Evidence.OFFICIAL_INDEX_LINK.name()), "几号？")).isEmpty();
  verify(reader, times(2)).readReferenced(url);
  verifyNoInteractions(web);
 }

 @Test void currentSchoolPolicyReceivesOnlyOfficialRelevantSources(){var web=mock(WebSearchService.class);var schools=mock(SchoolMapper.class);var school=new School();school.setName("天津中德应用技术大学");when(schools.findActiveById(1L)).thenReturn(school);
  String q="天津中德应用技术大学 奖学金 申请 政策";
  var official=new WebSearchResult("截止日期已定的奖学金申请通知","https://xsgz.tsguas.edu.cn/xsgl1/xsjl.htm","搜索错误地把目录当作通知","2026-01-01");
  var insecureAlias=new WebSearchResult(official.title(),official.url().replace("https://","http://"),official.content(),"");
  var gov=new WebSearchResult("国家资助政策","https://www.mof.gov.cn/aid","合成国家政策摘要","2024-10-29");
  when(web.search(q)).thenReturn(List.of(new WebSearchResult("2023事件评论","https://www.toutiao.com/comment","旧媒体内容","2023"),gov,insecureAlias,official,official,new WebSearchResult("国家奖学金推荐名单","https://xsgz.tsguas.edu.cn/names","不应转写名单","2026")));
  assertThat(new OfficialWebResearchService(web,schools).search(1L,"请联网查询天津中德应用技术大学奖学金政策的官方入口，列出链接，不要推断个人资格。")).containsExactly(OfficialWebDestination.STUDENT_AWARDS.link(),indexed(gov));verify(web).search(q);
 }
 @Test void nonPolicyQuestionDoesNotLoseOrdinaryWebSources(){var web=mock(WebSearchService.class);var schools=mock(SchoolMapper.class);var row=new WebSearchResult("技术资料","https://example.org/guide","公开摘要","");when(web.search("Java异常如何排查")).thenReturn(List.of(row));assertThat(new OfficialWebResearchService(web,schools).search(null,"Java异常如何排查")).containsExactly(row);}

 @Test void insistsOnTheRequestedUpgradeAdmissionCycleInTheOfficialOriginal() {
  var web = mock(WebSearchService.class);
  var schools = mock(SchoolMapper.class);
  var school = new School();
  school.setName("天津中德应用技术大学");
  when(schools.findActiveById(1L)).thenReturn(school);
  when(web.isAvailable()).thenReturn(true);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, schools, reader);
  String question = "中德2027年专升本几号报名";
  String url = "https://zs.tsguas.edu.cn/info/1008/1002.htm";
  String title = "2027年高职升本科招生考试报名通知";
  var old = new WebSearchResult("2026年高职升本科报名通知", "https://zs.tsguas.edu.cn/info/1008/1001.htm",
          "2027年以新通知为准。", "");
  var current = new WebSearchResult(title, url.replace("https:", "http:"), "缓存声称1月4日", "");
  when(web.search(anyString(), eq(List.of("zs.tsguas.edu.cn")))).thenReturn(List.of(old, current));
  when(reader.inspect(url)).thenReturn(OfficialWebArticleReader.inspectPage(Jsoup.parse("<title>访问超时</title>")));

  assertThat(service.search(1L, question)).containsExactly(new WebSearchResult(title, url, "", "", Evidence.OFFICIAL_INDEX_LINK));
  when(reader.inspect(url)).thenReturn(new OfficialWebArticleReader.Inspection(Optional.of(
          new OfficialWebArticleReader.Article(old.title(), "这是另一个招生年度。", "")), false));
  assertThat(service.search(1L, question)).containsExactly(OfficialWebDestination.SCHOOL_ADMISSIONS.link());

  when(reader.inspect(url)).thenReturn(new OfficialWebArticleReader.Inspection(Optional.of(
          new OfficialWebArticleReader.Article(title, "合成招生安排：1月10日开始网上报名。", "2026-10-21")), false));
  assertThat(service.search(1L, question)).containsExactly(
          new WebSearchResult(title, url, "合成招生安排：1月10日开始网上报名。", "2026-10-21", Evidence.OFFICIAL_ARTICLE));
  verify(reader, never()).inspect(old.url());
  assertThat(service.planPublicScope(1L, "天津大学2027年专升本报名")).doesNotContain("zs.tsguas.edu.cn");
 }

 @Test void readsAnOfficialAttachmentIndexWhenSearchHasOnlyLastYearsNotice() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String origin = "https://zs.tsguas.edu.cn/";
  String url = origin + "info/1008/1911.htm";
  String title = "天津中德应用技术大学2027年高职升本科招生考试考生须知";
  String file = "5-物流管理专业-2027年高职升本科专业基础考试大纲.pdf";
  String html = """
          <div class="main">
            <h3 class="newsTitle3">%s</h3><h4 class="newsTitle4">2026-10-21</h4>
            <div class="TRS_Editor"><div id="vsb_content">考试要求见附件。</div></div>
            <ul><li>附件【<a href="/system/_content/download.jsp?wbfileid=123">%s</a>】</li></ul>
          </div>
          """.formatted(title, file);
  when(web.isAvailable()).thenReturn(true);
  String url2026 = origin + "info/1008/1001.htm";
  when(web.search(anyString(), eq(List.of("zs.tsguas.edu.cn")))).thenReturn(List.of(
          new WebSearchResult("2026年高职升本科考生须知", url2026, "往年报名时间", "")));
  when(reader.readAdmissionNoticeIndex(List.of("2027"))).thenReturn(Optional.of(Jsoup.parse("""
          <a href="info/1008/1001.htm"><h3>2026年高职升本科考试须知</h3></a>
          <a href="info/1008/1911.htm"><h3>%s</h3></a>
          """.formatted(title), origin)));
  var index = OfficialWebArticleReader.inspectPage(Jsoup.parse(html, url));
  when(reader.inspect(url)).thenReturn(index);
  assertThat(index.article()).isEmpty();
  assertThat(OfficialWebArticleReader.inspectPage(Jsoup.parse(html, "https://example.org")).attachments()).isEmpty();
  var evidence = new WebSearchResult(title, url, file, "2026-10-21", Evidence.OFFICIAL_ATTACHMENT_INDEX);
  assertThat(service.search(null, "天津中德2027年专升本几号报名")).containsExactly(evidence);
  verify(reader, never()).inspect(url2026);

  when(reader.inspectReferenced(url)).thenReturn(index);
  assertThat(service.readReferencedOriginal(WebSourceResponse.from(evidence), "大纲在哪里？")).contains(evidence);
  assertThat(service.readReferencedDate(WebSourceResponse.from(evidence), "10月21日是报名吗")).isEmpty();
  var otherYear = new WebSourceResponse(title, url, "2025-10-21", Evidence.OFFICIAL_ATTACHMENT_INDEX.name());
  assertThat(service.readReferencedOriginal(otherYear, "大纲在哪里？")).isEmpty();
 }

 @Test void admissionIndexHasRoomForTwoAlternativesAfterAStaleProviderResult() {
  var web = mock(WebSearchService.WithOutcome.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String origin = "https://zs.tsguas.edu.cn/";
  String prefix = origin + "info/1008/";
  String withdrawn = prefix + "2200.htm", unavailable = prefix + "2201.htm", correct = prefix + "2202.htm";
  String retired = prefix + "2203.htm", ticket = prefix + "2204.htm", older = prefix + "2205.htm";
  String title = "2027年高职升本科专业课考试报名通知";
  String question = "天津中德2027年专升本几号报名";
  when(web.permitsOfficialReads()).thenReturn(true);
  when(web.lookup(anyString(), eq(List.of("zs.tsguas.edu.cn")))).thenReturn(new WebSearchOutcome(
          WebSearchOutcome.State.PARTIAL, List.of(new WebSearchResult(title, withdrawn, "缓存报名日期", ""))));
  when(reader.inspect(withdrawn)).thenReturn(withdrawnPage());
  when(reader.inspect(unavailable)).thenReturn(OfficialWebArticleReader.inspectPage(Jsoup.parse("<title>访问超时</title>")));
  when(reader.inspect(correct)).thenReturn(readable(new OfficialWebArticleReader.Article(title, "网上报名时间：1月10日。", "2026-11-21")));
  when(reader.readAdmissionNoticeIndex(List.of("2027"))).thenReturn(Optional.of(Jsoup.parse("""
          <a href="%s"><h3>2027年高职升本科退役大学生专业课考试报名通知</h3></a>
          <a href="%s"><h3>2027年高职升本科专业课考试准考证下载及考生须知</h3></a>
          <a href="%s"><h3>2026年高职升本科专业课考试报名通知</h3></a>
          <a href="%s"><h3>%s</h3></a>
          <a href="%s"><h3>%s</h3></a>
          """.formatted(retired, ticket, older, unavailable, title, correct, title), origin)));
  assertThat(service.observingSearches(ignored -> {}).search(null, question)).extracting(WebSearchResult::url)
          .containsExactly(correct, unavailable);
  verify(reader, times(3)).inspect(anyString());
  verify(reader, never()).inspect(retired);
  verify(reader, never()).inspect(ticket);
  verify(reader, never()).inspect(older);
 }

 @Test void keylessAdmissionLookupUsesTheRequestedCandidateCategoryOnTheOfficialIndex() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String origin = "https://zs.tsguas.edu.cn/";
  String retired = origin + "info/1008/1822.htm";
  String ordinary = origin + "info/1008/1812.htm";
  String title = "2026年高职升本科退役大学生专业课考试报名、确认及考试实施方案";
  when(web.permitsOfficialReads()).thenReturn(true);
  when(reader.readAdmissionNoticeIndex(List.of("2026"))).thenReturn(Optional.of(Jsoup.parse("""
          <a href="%s"><h3>2026年高职升本科专业课报名通知</h3></a>
          <a href="%s"><h3>%s</h3></a>
          """.formatted(ordinary, retired, title), origin)));
  var index = new OfficialWebArticleReader.AttachmentIndex(title, "2026-03-30", List.of(title + ".pdf"));
  when(reader.inspect(retired)).thenReturn(new OfficialWebArticleReader.Inspection(Optional.empty(), false, Optional.of(index)));
  String question = "天津中德2026年退役大学生专升本什么时候报名";
  assertThat(service.search(null, question)).extracting(WebSearchResult::url).containsExactly(retired);
  verify(web).search(contains("退役大学生 报名通知"), eq(List.of("zs.tsguas.edu.cn")));
  verify(reader, never()).inspect(ordinary);
 }

 @Test void crossYearAdmissionComparisonReadsTheArchiveAndCurrentIndexWithFairCoverage() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String origin = "https://zs.tsguas.edu.cn/";
  String ordinary = origin + "info/1008/1812.htm", guide = origin + "info/1008/1811.htm";
  String retired = origin + "info/1008/1822.htm", next = origin + "info/1008/1911.htm";
  String oldTitle = "2026年高职升本科普通考生报名通知";
  String retiredTitle = "2026年高职升本科退役大学生报名通知";
  String nextTitle = "2027年高职升本科招生考试考生须知";
  when(web.permitsOfficialReads()).thenReturn(true);
  when(reader.readAdmissionNoticeIndex(List.of("2026","2027"))).thenReturn(Optional.of(Jsoup.parse(
          "<a href='" + next + "'><h3>" + nextTitle + "</h3></a>", origin)));
  when(reader.readAdmissionNoticeIndex(List.of("2026"))).thenReturn(Optional.of(Jsoup.parse("""
          <a href="%s"><h3>%s</h3></a>
          <a href="%s"><h3>2026年高职升本科补充报名通知</h3></a>
          <a href="%s"><h3>%s</h3></a>
          """.formatted(ordinary, oldTitle, guide, retired, retiredTitle), origin)));
  for (var entry : Map.of(ordinary, oldTitle, retired, retiredTitle, next, nextTitle).entrySet()) {
   var index = new OfficialWebArticleReader.AttachmentIndex(entry.getValue(), "2026-10-21", List.of(entry.getValue()+".pdf"));
   when(reader.inspect(entry.getKey())).thenReturn(new OfficialWebArticleReader.Inspection(Optional.empty(), false, Optional.of(index)));
  }
  when(reader.inspect(guide)).thenReturn(withdrawnPage());
  var compared = service.search(null, "天津中德2026、2027年普通和退役考生专升本报名时间");
  assertThat(compared).extracting(WebSearchResult::url).containsExactlyInAnyOrder(ordinary, retired, next);
  var readOrder = inOrder(reader);
  readOrder.verify(reader).inspect(ordinary);
  readOrder.verify(reader).inspect(retired);
  readOrder.verify(reader).inspect(next);
  readOrder.verify(reader).inspect(guide);
  assertThat(service.search(null, "天津中德2026年普通考生和2027年退役大学生专升本报名时间"))
          .extracting(WebSearchResult::url).containsExactly(ordinary);
 }

 @Test void localFundingQuestionsSkipInternationalAwardsAndKeepTheSchoolEntry() {
  var web = mock(WebSearchService.class);
  var schools = mock(SchoolMapper.class);
  var school = new School();
  school.setName("天津中德应用技术大学");
  when(schools.findActiveById(1L)).thenReturn(school);
  var service = new OfficialWebResearchService(web, schools, mock(OfficialWebArticleReader.class));
  var foreignAward = new WebSearchResult("奖学金申请办法", "https://gjzs.tsguas.edu.cn/lxsq.htm",
          "每年6月30日前提交", "");
  var titledForeignAward = new WebSearchResult("外国留学生政府奖学金申请办法", "https://yywy.tsguas.edu.cn/info/1127/2658.htm", "", "");
  var pastWinners = new WebSearchResult("2025-2026学年优秀学生奖学金评选结果公示",
          "https://xsgz.tsguas.edu.cn/info/1029/2550.htm", "", "");
  when(web.search(anyString())).thenReturn(List.of(foreignAward, titledForeignAward, pastWinners));

  assertThat(service.search(1L, "本学年本科生奖学金啥时候申请")).containsExactly(OfficialWebDestination.STUDENT_AWARDS.link());
  assertThat(service.search(1L, "我校来华留学生奖学金如何申请")).containsExactly(indexed(foreignAward), indexed(titledForeignAward));
  when(web.search(anyString())).thenReturn(List.of());
  assertThat(service.search(1L, "助学金去哪申请")).containsExactly(OfficialWebDestination.STUDENT_AID.link());
  assertThat(service.search(1L, "本校奖助学金要交什么材料"))
          .containsExactly(OfficialWebDestination.STUDENT_AWARDS.link(), OfficialWebDestination.STUDENT_AID.link());
  assertThat(service.search(1L, "全国国家奖学金最新资助标准是什么")).isEmpty();
  assertThat(service.search(1L, "北京大学奖学金入口在哪")).isEmpty();
 }

 @Test void aSuccessfulReadOfOneOfficialNoticeDoesNotLeaveWithdrawnNeighboursInTheEvidence() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String currentUrl = "https://jwc.tsguas.edu.cn/info/2035/5299.htm";
  String withdrawnUrl = "https://jwc.tsguas.edu.cn/info/2035/5252.htm";
  String maskedUrl = "https://jwc.tsguas.edu.cn/info/2035/5221.htm";
  String unknownUrl = "https://jwc.tsguas.edu.cn/info/2035/5280.htm";
  String currentTitle = "合成学校学士学位授予工作实施细则";
  var current = new WebSearchResult("搜索收录的标题", currentUrl, "搜索收录的旧正文", "2025-01-01");
  var old = new WebSearchResult("以前的学士学位授予工作实施细则", withdrawnUrl, "不应再用的摘要", "2025-11-18");
  var tombstone = new WebSearchResult("已撤销的内容", maskedUrl, "该内容已经被撤销。", "");
  var unknown = new WebSearchResult("暂未核验的学士学位通知", unknownUrl, "只作为查询线索的摘要", "");
  var original = new OfficialWebArticleReader.Article(currentTitle, "实时读取的合成学校正文。", "2026-10-23");
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString())).thenReturn(List.of(current, old, tombstone, unknown));
  when(reader.inspect(currentUrl)).thenReturn(readable(original));
  when(reader.inspect(withdrawnUrl)).thenReturn(withdrawnPage());
  when(reader.inspect(unknownUrl)).thenReturn(OfficialWebArticleReader.inspectPage(Jsoup.parse("<title>服务暂不可用</title>")));

  var sources = service.search(null, "请联网核对天津中德学士学位授予工作实施细则的官网原文");
  assertThat(sources).containsExactly(new WebSearchResult(currentTitle, currentUrl, original.text(), "2026-10-23",
          Evidence.OFFICIAL_ARTICLE), indexed(unknown));
  assertThat(sources.get(1).content()).isEmpty();
  verify(reader, never()).inspect(maskedUrl);
 }

 @Test void onlyAnExplicitWithdrawalPageIsTreatedAsWithdrawn() {
  assertThat(withdrawnPage().withdrawn()).isTrue();
  assertThat(withdrawnPage().article()).isEmpty();
  var article = OfficialWebArticleReader.inspectPage(Jsoup.parse("""
          <title>合成新闻 - 学校官网</title>
          <table><tr><td class="titlestyle123">合成考试更正公告</td></tr></table>
          <span class="timestyle123">2026-09-09 16:28</span>
          <article>此前发布的原通知已经撤销。本次考试安排以本公告后续章节所列的项目、时间、适用范围为准。
          考生可在报名系统核对各场次地点、时间和允许携带的材料。获得批准的考生方可进入对应考点。</article>
          """));
  assertThat(article.withdrawn()).isFalse();
  assertThat(article.article()).hasValueSatisfying(value -> {
   assertThat(value.title()).isEqualTo("合成考试更正公告");
   assertThat(value.publishedDate()).isEqualTo("2026-09-09");
  });
  var unavailable = OfficialWebArticleReader.inspectPage(Jsoup.parse("<title>请稍后重试</title><p>页面暂时无法打开</p>"));
  assertThat(unavailable.withdrawn()).isFalse();
  assertThat(unavailable.article()).isEmpty();
 }

 @Test void aWithdrawnCivilServiceNoticeCannotReturnAsADeadlineSnippet() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String oldUrl = "https://www.tj.gov.cn/zwgk/zfxxgkzl/fdzdgknr/zkly/zk/202611/t20261103_9999991.html";
  String replaced = oldUrl.replace("9999991", "9999992");
  String title = "天津市2027年度考试录用公务员公告";
  var old = new WebSearchResult(title, oldUrl, "合成过期准考证日期", "");
  var staleReplacement = new WebSearchResult(title, replaced, "同一标题的旧搜索摘要", "");
  when(web.isAvailable()).thenReturn(true);
  when(web.search(eq(title), eq(List.of("tj.gov.cn")))).thenReturn(List.of(old, staleReplacement));
  when(reader.inspect(oldUrl)).thenReturn(withdrawnPage());
  when(reader.inspect(replaced)).thenReturn(readable(new OfficialWebArticleReader.Article(
          "天津市2026年度考试录用公务员公告", "实际读取到的是不同年度的公告。", "2025-11-03")));

  assertThat(service.search(null, "2027天津市考笔试准考证什么时候打印")).isEmpty();
 }

 private static OfficialWebArticleReader.Inspection readable(OfficialWebArticleReader.Article article) {
  return new OfficialWebArticleReader.Inspection(Optional.of(article), false);
 }

 private static WebSearchResult indexed(WebSearchResult hit) {
  return new WebSearchResult(hit.title(), hit.url(), "", "", Evidence.OFFICIAL_INDEX_LINK);
 }

 private static OfficialWebArticleReader.Inspection withdrawnPage() {
  return OfficialWebArticleReader.inspectPage(Jsoup.parse(
          "<html><head><title>已撤销的内容</title></head><body>该内容已经被撤销。</body></html>"));
 }
 @Test void normalizedIdentifiersRejectBeforeAnyProviderRequest(){var web=mock(WebSearchService.class);var service=new OfficialWebResearchService(web,mock(SchoolMapper.class));assertThat(service.search(null,"手机号１３８００００００００奖学金怎么申请")).isEmpty();verifyNoInteractions(web);}
 @Test void libraryAccessUsesSchoolNoticesAndOnlyPublicTermsForAFollowUp() {
  var web = mock(WebSearchService.class);
  var schools = mock(SchoolMapper.class);
  var school = new School();
  school.setName("天津中德应用技术大学");
  when(schools.findActiveById(1L)).thenReturn(school);
  var service = new OfficialWebResearchService(web, schools, mock(OfficialWebArticleReader.class));
  var domains = List.of("tsg.tsguas.edu.cn");
  String prefix = school.getName() + " 图书馆 ";
  var schoolNotice = new WebSearchResult("寒假期间暂停图书馆服务器外网访问权限", "https://tsg.tsguas.edu.cn/info/5570/8000.htm",
          "合成通知，仅校验来源范围。", "2026-01-16");
  var otherSchool = new WebSearchResult(schoolNotice.title(), "https://lib.other.edu.cn/notice", "", "2026-01-17");
  var irrelevant = new WebSearchResult("图书馆读书节获奖名单", "https://tsg.tsguas.edu.cn/info/5570/8400.htm", "", "2026-01-17");
  String direct = "图书馆2026年1月暂停外网访问的通知现在还适用吗？";
  when(web.search(prefix + "2026年 1月 校外访问 外网访问 暂停 通知", domains))
          .thenReturn(List.of(otherSchool, irrelevant, schoolNotice));
  assertThat(service.search(1L, direct)).containsExactly(indexed(schoolNotice));

  String previous = "我是合成班的学生。放假回家没连校园网，中德学生能用知网下载论文吗？";
  String followUp = "那本学期有新通知吗？";
  String resolved = "天津中德图书馆知网校外访问，本学期新通知以及上一轮的合成班别名";
  when(web.search(prefix + "校外访问 外网访问 通知", domains)).thenReturn(List.of(otherSchool));
  assertThat(service.searchLibraryAccessUpdate(1L, followUp, previous, resolved)).contains(List.of());
  assertThat(service.searchLibraryAccessUpdate(1L, followUp, "转专业什么时候开始？", resolved)).isEmpty();
  assertThat(service.searchLibraryAccessUpdate(1L, followUp + "只用知识库。", previous, resolved)).isEmpty();
  assertThat(service.searchLibraryAccessUpdate(1L, followUp, previous + "学号１２３４５６７８９", resolved)).isEmpty();
  assertThat(service.searchLibraryAccessUpdate(1L, "北京大学图书馆校外访问有新通知吗？", previous, resolved)).isEmpty();
  verify(web).search(prefix + "2026年 1月 校外访问 外网访问 暂停 通知", domains);
  verify(web).search(prefix + "校外访问 外网访问 通知", domains);
  verify(web, times(2)).isAvailable();
  verifyNoMoreInteractions(web);
 }
 @Test void examYearAndExactAuthorityDomainsAreCheckedBeforeTheAnswerLimit() {
  var web = mock(WebSearchService.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class));
  String question = "2027国考笔试准考证什么时候能打印？";
  var plan = PublicWebQueryPlanner.plan(question, null);
  var old = new WebSearchResult("中央机关及其直属机构2025年度考试录用公务员公告",
          "https://bm.scs.gov.cn/2025", "往年安排", "2024-10-14");
  var current = new WebSearchResult("中央机关及其直属机构2027年度考试录用公务员公告",
          "https://shanghai.chinatax.gov.cn/2027", "本年度公开安排", "2026-10-15");
  var impersonator = new WebSearchResult(current.title(), "https://scs.gov.cn.example.org/2027", current.content(), "");
  when(web.search(plan.query(), List.of("scs.gov.cn", "chinatax.gov.cn", "gov.cn")))
          .thenReturn(List.of(old, impersonator, current, current));
  assertThat(service.search(null, question)).containsExactly(indexed(current));
 }

 @Test void explicitFollowUpSearchOnlySendsPublicExamTerms() {
  var web = mock(WebSearchService.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class));
  String current = "那口试呢？也请联网核对。";
  String previous = "2026年下半年天津中德四六级笔试准考证什么时候打印？之前的私人备注";
  String resolved = "天津中德2026年下半年四六级口试准考证打印时间，其他历史细节";
  service.search(null, current, previous, resolved);
  verify(web).search("2026年下半年 全国大学英语 四六级 口试 准考证 打印",
          List.of("tsguas.edu.cn", "neea.edu.cn", "cet.neea.cn", "www.neea.cn"));
  service.search(null, current, previous + " 学号１２３４５６７８９", resolved);
  verify(web).search("那口试呢");
  verify(web).isAvailable();
  verify(web).permitsOfficialReads();
  verifyNoMoreInteractions(web);
 }

 @Test void discoversTheMatchingSchoolNoticeWhenAProviderHitHasBeenWithdrawn() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String question = "请联网查天津中德2026年下半年四六级笔试准考证什么时候打印，给学校官网";
  String url = "https://jwc.tsguas.edu.cn/info/1887/5350.htm";
  String withdrawn = "https://jwc.tsguas.edu.cn/info/1887/5351.htm";
  String title = "天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知";
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString(), anyList())).thenReturn(List.of(new WebSearchResult(title, withdrawn, "旧搜索摘要", "2026-09-09")));
  when(reader.inspect(withdrawn)).thenReturn(withdrawnPage());
  when(reader.readAcademicNoticeIndex()).thenReturn(Optional.of(Jsoup.parse("""
          <a href="info/1887/5347.htm" title="2026年上半年全国大学英语四六级考试报名通知">旧通知</a>
          <a href="https://example.org/news.htm" title="2026年下半年全国大学英语四六级考试报名通知">其他站点</a>
          <a href="info/1887/5351.htm" title="天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知">旧索引</a>
          <a href="info/1887/5350.htm" title="天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知">本期通知</a>
          """, "https://jwc.tsguas.edu.cn/")));
  when(reader.inspect(url)).thenReturn(readable(new OfficialWebArticleReader.Article(title,
          "报名成功的考生12月1日9时起可打印笔试准考证。11月17日9时起可打印口试准考证。", "2026-09-09")));
  assertThat(service.search(null, question)).singleElement().satisfies(hit -> {
   assertThat(hit.url()).isEqualTo(url);
   assertThat(hit.evidence()).isEqualTo(Evidence.OFFICIAL_ARTICLE);
   assertThat(hit.content()).contains("12月1日9时");
   assertThat(hit.publishedDate()).isEqualTo("2026-09-09");
  });
  verify(web).search("2026年下半年 全国大学英语 四六级 笔试 准考证 打印",
          List.of("tsguas.edu.cn", "neea.edu.cn", "cet.neea.cn", "www.neea.cn"));
  verify(reader).inspect(url);
 }

 @Test void officialArticleReadsStayWithinKnownNoticeRoutes() {
  assertThat(OfficialWebArticleReader.supports("https://www.neea.edu.cn/html1/report/2609/1-1.htm")).isTrue();
  assertThat(OfficialWebArticleReader.supports("https://shanghai.chinatax.gov.cn/xxgk/rsxx/202610/t481763.html")).isTrue();
  assertThat(OfficialWebArticleReader.supports("https://tsg.tsguas.edu.cn/info/5601/8362.htm")).isTrue();
  assertThat(OfficialWebArticleReader.supports("https://ylbz.tj.gov.cn/YBJSY/gabsycs/tzgggh/202609/t20260907_7368768.html")).isTrue();
  for (String url : List.of("https://jwc.tsguas.edu.cn/other", "http://jwc.tsguas.edu.cn/info/1887/5350.htm",
          "https://jwc.tsguas.edu.cn:8443/info/1887/5350.htm", "https://other.tsguas.edu.cn/info/1887/5350.htm",
          "https://jwc.tsguas.edu.cn/info/1887/5350.htm?some=parameter")) {
   assertThat(OfficialWebArticleReader.supports(url)).isFalse();
  }
  String report = "/html1/report/2609/1-1.htm";
  var plan = PublicWebQueryPlanner.plan("2026年下半年四六级何时考试？", null);
  assertThat(plan.accepts("https://cet.neea.cn" + report, "2026年下半年全国大学英语四六级报名通知")).isTrue();
  for (String unapproved : List.of("https://cet.neea.cn/other", "http://cet.neea.cn" + report,
          "https://www.neea.cn" + report + "?unapproved=1", "https://other.cet.neea.cn" + report,
          "https://www.neea.cn.example.org" + report)) {
   assertThat(OfficialWebArticleReader.cetPublicationUrl(unapproved)).isEqualTo(unapproved);
   assertThat(plan.accepts(unapproved, "2026年下半年全国大学英语四六级报名通知")).isFalse();
  }
 }

 @Test void staleCetSearchHitsDoNotHideTheCurrentOfficialBatch() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  var now = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
  String half = now.getMonthValue() <= 6 ? "上半年" : "下半年";
  String period = now.getYear() + "年" + half;
  String current = period + "全国大学英语四、六级考试报名工作启动";
  String previous = current.replace(half, half.equals("下半年") ? "上半年" : "下半年");
  String currentUrl = "https://www.neea.edu.cn/html1/report/2609/1-1.htm";
  String previousUrl = "https://www.neea.edu.cn/html1/report/2603/2-1.htm";
  String mislabeledUrl = "https://www.neea.edu.cn/html1/report/2603/3-1.htm";
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString(), anyList())).thenReturn(List.of(
          new WebSearchResult(previous, previousUrl, "另一批次的打印时间", ""),
          new WebSearchResult(current, mislabeledUrl, "索引标题与原文冲突", "")));
  when(reader.inspect(mislabeledUrl)).thenReturn(readable(new OfficialWebArticleReader.Article(previous,
          "另一批次的打印时间，以准考证为准。", "")));
  when(reader.readCetNoticeIndex()).thenReturn(Optional.of(Jsoup.parse(("""
          <a href="/html1/report/2603/2-1.htm" title="%s">另一批次</a>
          <a href="https://www.neea.edu.cn.example.org/html1/report/2609/1-1.htm" title="%s">其他域名</a>
          <a href="https://cet.neea.cn/html1/report/2609/1-1.htm" title="%s">本次通知</a>
          """).formatted(previous, current, current), "https://www.neea.edu.cn/html1/category/16093/1124-1.htm")));
  when(reader.inspect(currentUrl)).thenReturn(readable(new OfficialWebArticleReader.Article(current,
          "本批次打印时间，以公告注明的考期为准。", "2026-09-02")));
  assertThat(service.search(null, "这次英语四级口试什么时候打印准考证？")).singleElement()
          .satisfies(hit -> {
           assertThat(hit.url()).isEqualTo(currentUrl);
           assertThat(hit.evidence()).isEqualTo(Evidence.OFFICIAL_ARTICLE);
          });
  verify(web).search(period + " 全国大学英语 四级 口试 准考证 打印",
          List.of("tsguas.edu.cn", "neea.edu.cn", "cet.neea.cn", "www.neea.cn"));
  verify(reader, never()).inspect(previousUrl);
  verify(reader).inspect(currentUrl);
 }

 @Test void extractsTheExamAuthoritysVisibleHeadingAndPublicationDate() {
  var page = Jsoup.parse("""
          <title>考试报名工作启动 - 中国教育考试网</title>
          <h1><span id="ReportIDname">2026年下半年全国大学英语四、六级考试报名工作启动</span></h1>
          <div>发布时间：<span id="ReportIDIssueTime">2026-09-02</span></div>
          <div id="ReportIDtext"><p>考生在各考点规定的报名时间内完成资格审核并缴费。考生应仔细阅读考试要求，以准考证上的具体时间和地点为准。完成口试报名并缴费的考生，可从11月17日9时起下载并打印准考证。</p></div>
          """);
  assertThat(OfficialWebArticleReader.article(page)).hasValueSatisfying(article -> {
   assertThat(article.title()).startsWith("2026年下半年");
   assertThat(article.publishedDate()).isEqualTo("2026-09-02");
   assertThat(article.text()).contains("11月17日9时");
  });
 }

 @Test void usesOneReadableOriginalForDifferentLinksToTheSameGrantNotice() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String oldUrl = "http://www.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202410/t20241029_1159726.html";
  String original = "https://hudong.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202410/t20241029_1159726.html";
  String title = "国家奖助学金政策调整通知";
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString())).thenReturn(List.of(
          new WebSearchResult(title, oldUrl, "旧搜索缓存。", ""),
          new WebSearchResult(title, original, "重复搜索结果。", "")));
  when(reader.inspect(original)).thenReturn(readable(new OfficialWebArticleReader.Article(
          title, "全国本科专科助学金平均每年3700元，学校确定具体档次。", "2024-10-29")));

  assertThat(service.search(null, "请核对全国国家助学金的官方政策")).containsExactly(
          new WebSearchResult(title, original, "全国本科专科助学金平均每年3700元，学校确定具体档次。",
                  "2024-10-29", Evidence.OFFICIAL_ARTICLE));
  verify(reader).inspect(original);
  verifyNoMoreInteractions(reader);
 }

 @Test void savedLoanSourceReopensAtItsVerifiedCoIssuerAndKeepsQuestionScope() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String oldUrl = "https://www.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202411/t20241104_1160686.html";
  String original = "https://m.mof.gov.cn/zcfb/202411/t20241104_3946847.htm";
  String title = "关于调整完善国家助学贷款有关政策的通知";
  String content = "全日制普通本专科学生贷款上限为20000元，研究生为25000元。";
  var saved = new WebSourceResponse(title, oldUrl, "2024-11-04");
  when(web.isAvailable()).thenReturn(true);
  when(reader.read(original)).thenReturn(Optional.of(new OfficialWebArticleReader.Article(title, content, "")));

  assertThat(service.reopen(null, "那研究生呢？", "国家助学贷款官方额度", saved))
          .hasValue(new WebSearchResult(title, original, content, "", Evidence.OFFICIAL_ARTICLE));
  assertThat(service.reopen(null, "那缴费呢？", "天津居民医保缴费官方政策", saved)).isEmpty();
  verify(reader).read(original);
  verifyNoMoreInteractions(reader);
 }

 @Test void unreadablePublicationCopyKeepsOnlyAnEntryLink() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String oldUrl = "https://www.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202411/t20241104_1160686.html";
  String original = "https://m.mof.gov.cn/zcfb/202411/t20241104_3946847.htm";
  String title = "关于调整完善国家助学贷款有关政策的通知";
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString())).thenReturn(List.of(new WebSearchResult(title, oldUrl, "模糊摘要", "2024-11-04")));
  when(reader.inspect(original)).thenReturn(OfficialWebArticleReader.inspectPage(Jsoup.parse("<title>暂不可用</title>")));

  assertThat(service.search(null, "国家助学贷款额度的官网政策"))
          .containsExactly(new WebSearchResult(title, original, "", "", Evidence.OFFICIAL_INDEX_LINK));
  verify(reader).inspect(original);
 }

 @Test void educationAndFinanceOriginalsKeepTheSameStrictPathChecks() {
  String grants = "https://hudong.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202410/t20241029_1159726.html";
  String loans = "https://m.mof.gov.cn/zcfb/202411/t20241104_3946847.htm";
  String recognition = "https://www.tj.gov.cn/zwgk/zfxxgkzl/fdzdgknr/zdmsxx220316/jy_157357/zcwj_157369/202507/t20250721_7095850.html";
  assertThat(List.of(grants, loans, recognition)).allMatch(OfficialWebArticleReader::supports);
  for (String url : List.of(grants + "?from=search", loans + "#toc", "https://m.mof.gov.cn/zcfb/",
          "https://hudong.moe.gov.cn/", "https://www.tj.gov.cn/zwgk/")) {
   assertThat(OfficialWebArticleReader.supports(url)).isFalse();
  }
  String unregistered = "http://www.moe.gov.cn/jyb_xxgk/moe_1777/moe_1779/202411/t20241105_1234567.html";
  assertThat(OfficialWebArticleReader.publicationUrl(unregistered)).isEqualTo(unregistered);
  assertThat(OfficialWebArticleReader.supports(unregistered)).isFalse();
 }

 @Test void transferFollowUpSearchesTheCorrectYearWhenLocalArchiveIsFromThePreviousCycle() {
  var web = mock(WebSearchService.class);
  var schools = mock(SchoolMapper.class);
  var school = new School();
  school.setName("天津中德应用技术大学");
  when(schools.findActiveById(1L)).thenReturn(school);
  var service = new OfficialWebResearchService(web, schools);
  var archive = new KnowledgeSearchResult();
  archive.setTitle("2026年转专业申请条件、材料和已结束的办理窗口");
  archive.setSourceUrl("https://jwc.tsguas.edu.cn/info/1887/5264.htm");
  archive.setContent("往年已结束，2027年以新通知为准。");
  var old = new WebSearchResult("2026年学生转专业的通知", archive.getSourceUrl(), "提到了2027", "");
  var notice = new WebSearchResult("2027年学生转专业的通知", "https://jwc.tsguas.edu.cn/info/1887/7123.htm", "模拟公告正文", "");
  String query = "天津中德应用技术大学 2027年 学生转专业 工作通知";
  var domains = List.of("jwc.tsguas.edu.cn");
  when(web.search(query, domains)).thenReturn(List.of(old, notice));
  assertThat(service.searchTransferNotices(1L, "那2027年提交什么材料？", "说下本校2026年转专业日期",
          "2026级学生询问2027年校内转专业提交什么材料", List.of(archive), false))
          .contains(List.of(indexed(notice)));
  verify(web).search(query, domains);
  assertThat(service.searchTransferNotices(1L, "本校2026年转专业什么时候截止？", null, null, List.of(archive), false))
          .contains(List.of());
  verify(web, never()).search("天津中德应用技术大学 2026年 学生转专业 工作通知", domains);
  assertThat(service.searchTransferNotices(1L, "请只用知识库看本校2027年转专业", null, null, List.of(), true))
          .contains(List.of());
  verify(web, times(1)).search(anyString(), anyList());
 }

 @Test void readsTheRelevantParagraphBeyondASearchSummary() {
  String answer = "报名确认成功的报考者于2026年11月23日0:00至11月29日15:00登录专题网站打印准考证。";
  var article = new OfficialWebArticleReader.Article("中央机关公告", "其他报考要求。".repeat(600) + answer, "");
  assertThat(OfficialWebArticleReader.excerpt(article, "打印准考证")).contains(answer).hasSizeLessThanOrEqualTo(3200);
 }

 @Test void reopensOnlyTheSelectedOfficialNoticeAndRejectsOtherExamPeriods() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String title = "天津中德应用技术大学2026年下半年四六级报名通知";
  var previous = new WebSourceResponse(title, "https://jwc.tsguas.edu.cn/info/1887/5350.htm", "");
  when(web.isAvailable()).thenReturn(true);
  when(reader.read(previous.getUrl())).thenReturn(Optional.of(new OfficialWebArticleReader.Article(title,
          "11月17日9时开始打印口试准考证。", "2026-09-09")));
  assertThat(service.reopen(1L, "那口试呢", "天津中德2026年下半年四六级口试准考证打印时间", previous))
          .hasValueSatisfying(row -> assertThat(row.content()).contains("11月17日9时"));
  assertThat(service.reopen(1L, "那2027年呢", "天津中德2027年下半年四六级口试准考证打印时间", previous)).isEmpty();
  assertThat(service.reopen(1L, "那上半年呢", "天津中德2026年上半年四六级口试准考证打印时间", previous)).isEmpty();
  var unrelated = new WebSourceResponse(title, "https://example.org/notice", "");
  assertThat(service.reopen(1L, "那口试呢", "天津中德2026年下半年四六级口试准考证打印时间", unrelated)).isEmpty();
  verify(reader).read(previous.getUrl());
  verifyNoMoreInteractions(reader);
  verify(web, never()).search(anyString());
  verify(web, never()).search(anyString(), anyList());
 }

 @Test void extractsActualEntryPointEvenWhenTheOriginalQuestionWasAboutDates() {
  String entry = "中央机关及其直属机构2027年度考试录用公务员专题网站（http://bm.scs.gov.cn/kl2027）。";
  var article = new OfficialWebArticleReader.Article("国考公告", "有关录用要求。".repeat(600) + entry, "");
  assertThat(OfficialWebArticleReader.excerpt(article, "2027年度国考的准考证打印官网入口"))
          .contains(entry).hasSizeLessThanOrEqualTo(3200);
 }

 @Test void resolvesADifferentPartOfTheSameExamNoticeWithoutTheModelSelectingItsId() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String url = "https://jwc.tsguas.edu.cn/info/1887/5350.htm";
  String title = "天津中德应用技术大学2026年下半年全国大学英语四、六级考试报名通知";
  when(web.isAvailable()).thenReturn(true);
  when(reader.read(url)).thenReturn(Optional.of(new OfficialWebArticleReader.Article(title,
          "2026年11月21日四级口语考试，11月22日六级口语考试。", "2026-09-09")));
  var older = new WebSourceResponse(title.replace("2026","2025"), "https://jwc.tsguas.edu.cn/info/1887/5000.htm", "");
  var unrelated = new WebSourceResponse("天津中德2026年下半年研究生报名通知",
          "https://jwc.tsguas.edu.cn/info/1887/5400.htm", "");
  assertThat(service.reopenForResolvedTopic(1L, "那考试是几号", "天津中德2026年下半年四六级口试考试日期",
          List.of(older, unrelated, new WebSourceResponse(title, url, ""))))
          .hasValueSatisfying(row -> assertThat(row.url()).isEqualTo(url));
  verify(reader).read(url);
  verifyNoMoreInteractions(reader);
  verify(web, never()).search(anyString());
 }

 @Test void datedTicketQuestionDoesNotTreatTheEvergreenLoginPageAsEvidence() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  when(web.isAvailable()).thenReturn(true);
  when(web.search(anyString(), anyList())).thenReturn(List.of(
          new WebSearchResult("全国大学英语四、六级考试报名网", "https://cet-bm.neea.edu.cn/Home/QuickPrintTestTicket",
                  "选择省份，输入证件号码", "2022-03-01"),
          new WebSearchResult("2026年下半年全国大学英语四六级考试报名通知", "https://jwc.tsguas.edu.cn/info/1887/5350.htm",
                  "2026年11月17日打印", "2026-09-09")));
  when(reader.readAcademicNoticeIndex()).thenReturn(Optional.empty());
  assertThat(service.search(null, "2027年下半年天津中德四六级口试准考证什么时间打印？")).isEmpty();
  verify(reader, never()).read(anyString());
 }

 @Test void comparisonRetrievesOneVerifiedAnnouncementForEachExam() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  when(web.isAvailable()).thenReturn(true);
  String nationalUrl = "https://shanghai.chinatax.gov.cn/xxgk/rsxx/202610/t481763.html";
  String tianjinUrl = "https://www.tj.gov.cn/zwgk/zfxxgkzl/fdzdgknr/zkly/zk/202611/t20261103_7649185.html";
  String nationalTitle = "中央机关及其直属机构2027年度考试录用公务员公告";
  String tianjinTitle = "天津市2027年度考试录用公务员公告";
  var national = new WebSearchResult(nationalTitle, nationalUrl, "国考公告", "2026-10-15");
  var city = new WebSearchResult("招考_天津政务网", tianjinUrl, "市考公告", "2026-11-03");
  when(web.search("2027 中央机关及其直属机构 考试录用公务员 公告 笔试准考证打印", List.of("scs.gov.cn","chinatax.gov.cn","gov.cn")))
          .thenReturn(List.of(city, national));
  when(web.search(tianjinTitle, List.of("tj.gov.cn"))).thenReturn(List.of(
          new WebSearchResult("天津市公务员考试录用服务平台", "https://gklx.hrss.tj.gov.cn/", "已有账号登录", ""), city));
  when(reader.inspect(nationalUrl)).thenReturn(readable(new OfficialWebArticleReader.Article(nationalTitle,"11月23日0时打印。","2026-10-15")));
  when(reader.inspect(tianjinUrl)).thenReturn(readable(new OfficialWebArticleReader.Article(tianjinTitle,"11月28日8:30起打印。","2026-11-03")));
  assertThat(service.search(null, "2027国考和天津市考准考证分别几号能打？"))
          .extracting(WebSearchResult::url).containsExactly(nationalUrl, tianjinUrl);
  assertThat(service.search(null, "在天津参加2027国考，准考证从哪儿打印？"))
          .extracting(WebSearchResult::url).containsExactly(nationalUrl);
 }

 @Test void genericGovernmentPageTitleYieldsTheActualNoticeHeading() {
  var page = Jsoup.parse("""
          <title>招考_天津政务网</title>
          <div class="qt-title_block"><div class="qt-title">天津市2027年度考试录用公务员公告</div></div>
          <div class="xw-xtitle"><span class="p-title">发布时间：2026-11-03 16:11</span></div>
          <div class="TRS_UEDITOR"><p>天津市公务员局组织实施2027年度公务员招录工作。通过资格审查的报考人员按本公告规定缴费。报考人员完成缴费后，自11月28日8:30起，可登录服务平台下载打印笔试准考证。请核对适用范围。</p></div>
          """);
  assertThat(OfficialWebArticleReader.article(page)).hasValueSatisfying(article -> {
   assertThat(article.title()).isEqualTo("天津市2027年度考试录用公务员公告");
   assertThat(article.publishedDate()).isEqualTo("2026-11-03");
   assertThat(article.text()).contains("11月28日8:30");
  });
 }

 @Test void keepsOrdinaryPaymentAndTicketInstructionsIndependentOfReapplicationDates() {
  var article = new OfficialWebArticleReader.Article("天津市2027年度考试录用公务员公告", """
          （一）职位查询 可登录天津市公务员考试录用服务平台，网址：https://gklx.hrss.tj.gov.cn。
          （二）网上报名 网上提交报名。
          （三）缴费确认 通过资格审查的报考人员于11月3日8:30至11月11日16:00缴纳笔试费用。免考务费人员无需缴费。
          报名缴费结束后，部分职位取消。取消职位报考人员可于11月13日18:00前改报并缴费。
          （四）下载打印笔试准考证 报考人员完成缴费后，自11月28日8:30起登录平台下载打印。
          三、考试科目和时间 （一）笔试 12月6日进行公共科目考试。
          """.replace("\n", " "), "2026-11-03");
  assertThat(OfficialWebArticleReader.civilNoticeExcerpt(article, "普通考生最晚几点交费？"))
          .contains("11月11日16:00", "免考务费").doesNotContain("11月13日", "11月28日");
  assertThat(OfficialWebArticleReader.civilNoticeExcerpt(article, "职位取消的能改报，什么时间缴费？"))
          .contains("部分职位取消", "11月13日18:00");
  assertThat(OfficialWebArticleReader.civilNoticeExcerpt(article, "准考证几号打印、入口在哪？"))
          .contains("11月28日8:30", "公告载明的平台网址：https://gklx.hrss.tj.gov.cn")
          .doesNotContain("11月13日");
  assertThat(OfficialWebArticleReader.civilNoticeExcerpt(article, "几号打印准考证、笔试哪天考？"))
          .contains("11月28日8:30", "12月6日");
 }

 @Test void aFreshFollowUpProjectsOnlyTheVerifiedAuthorityAndCycle() {
  var web = mock(WebSearchService.class);
  var reader = mock(OfficialWebArticleReader.class);
  var service = new OfficialWebResearchService(web, mock(SchoolMapper.class), reader);
  String tianjinTitle = "天津市2027年度考试录用公务员公告";
  var notice = new WebSourceResponse(tianjinTitle,
          "https://www.tj.gov.cn/zwgk/zfxxgkzl/fdzdgknr/zkly/zk/202611/t20261103_7649185.html", "2026-11-03");
  service.retryCivilServiceTopic(null, "有没有新通知？",
          "2027天津市考打印准考证的公告有没有更新？上下文附带的其他内容", List.of(notice));
  verify(web).search(tianjinTitle, List.of("tj.gov.cn"));
  service.retryCivilServiceTopic(null, "有没有新通知？", "2028天津市考打印准考证公告有没有更新？", List.of(notice));
  service.retryCivilServiceTopic(null, "有没有新通知？", "2027国考打印准考证公告有没有更新？", List.of(notice));
  verify(web, times(1)).search(anyString(), anyList());
  verify(web, never()).search(anyString());
 }
}
