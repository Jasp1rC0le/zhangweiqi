package com.campusai.search;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.model.WebSearchResult;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
class PublicKnowledgeCoverageTest {
 List<KnowledgeSearchResult> text(String b){var r=new KnowledgeSearchResult();r.setTitle("学校已收资料");r.setContent(b);r.setReviewedAt(java.time.LocalDateTime.of(2026,11,1,0,0));r.setReviewAfter(java.time.LocalDateTime.of(2099,1,1,0,0));return List.of(r);}
 @Test void currentCetTicketQuestionNeedsTheCurrentBatchEvenWhenAnOlderDocumentWasRecentlyReviewed(){
  var now=java.time.LocalDate.of(2026,11,15);
  var previous=text("2026年上半年四六级考生须知。5月19日9时开始打印口试准考证。").get(0);
  var current=text("2026年下半年四六级考生须知。11月17日9时开始打印口试准考证。").get(0);
  String question="这次英语四级口试什么时候打印准考证？";
  assertThat(PublicKnowledgeCoverage.needsSupplement(question,List.of(previous),now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement(question,List.of(previous,current),now)).isFalse();
  assertThat(PublicKnowledgeCoverage.applicableCetSources("2026年下半年四六级口试准考证打印时间",List.of(previous,current)))
          .containsExactly(current);
  assertThat(PublicKnowledgeCoverage.applicableCetSources("2026年上半年四六级口试准考证打印时间",List.of(previous,current)))
          .containsExactly(previous);
  assertThat(PublicKnowledgeCoverage.applicableCetSources("那六级口试准考证什么时候打印？",
          "2026年上半年英语六级口试准考证打印时间",List.of(previous,current))).containsExactly(previous);
  assertThat(PublicKnowledgeCoverage.needsSupplement("只用知识库查"+question,List.of(previous),now)).isFalse();
 }
 @Test void unrelatedHitsDoNotSuppressScholarships(){assertThat(PublicKnowledgeCoverage.needsSupplement("学校奖学金怎么申请",text("校园卡充值步骤"))).isTrue();}
 @Test void civilServiceNoticesMatchTheRecruitingAuthorityAndIntakeYear() {
  var national=text("2026年11月29日举行2027年度公共科目笔试。").get(0);
  national.setTitle("中央机关及其直属机构2027年度考试录用公务员公告");
  var tianjin=text("2026年12月6日举行2027年度公共科目笔试。").get(0);
  tianjin.setTitle("天津市2027年度考试录用公务员公告");
  var previous=text("上一年度的公告。").get(0);
  previous.setTitle("天津市2026年度考试录用公务员公告");
  var choices=List.of(tianjin,national,previous);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2027年国考天津考区的准考证怎么打",null,choices)).containsExactly(national);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2027年国考北京市考点在哪里",null,choices)).containsExactly(national);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2027年度天津市考的笔试时间",null,choices)).containsExactly(tianjin);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2026年度天津市考的笔试时间",null,choices)).containsExactly(previous);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2027年度国考和天津市考准考证各自打印时间",null,choices))
    .containsExactly(tianjin,national);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("那2028年呢","2027年天津市考笔试时间",choices)).isEmpty();
 }
 @Test void graduateExamEvidenceUsesTheIntakeYearInsteadOfTheCalendarYearInTheBody() {
  var previous=text("2025年12月举行初试。").get(0);
  previous.setTitle("2026年全国硕士研究生招生考试公告");
  var current=text("2026年12月19日举行初试。2028招生年度安排另看公告。").get(0);
  current.setTitle("2027考研初试和准考证");
  var choices=List.of(previous,current);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2026年考研准考证怎么打印",null,choices)).containsExactly(previous);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2026年12月考研初试哪天",null,choices)).containsExactly(current);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("研考2027年初试哪天",null,choices)).containsExactly(current);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2028年考研初试哪天",null,choices)).isEmpty();
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("那2028年呢","2027考研初试哪天",choices)).isEmpty();
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("2026年和2027年考研时间对比",null,choices)).containsExactlyElementsOf(choices);
 }

 @Test void graduateExamWebResultsUseTheYearInTheHeadingOrVerifiedArticle() {
  var evidence=WebSearchResult.Evidence.OFFICIAL_ARTICLE;
  var titled=new WebSearchResult("2026年全国硕士研究生招生考试公告",
    "https://official.example/previous","2027年招生安排另见公告。",null,evidence);
  var portal=new WebSearchResult("全国硕士研究生招生考试网上报名",
    "https://official.example/current","2027年全国硕士研究生招生考试\n报名已结束。",null,evidence);
  var unknownYear=new WebSearchResult("全国硕士研究生招生考试网上报名",
    "https://official.example/unverified","2027年全国硕士研究生招生考试",null);
  assertThat(PublicKnowledgeCoverage.applicableGraduateWebSources("2027考研何时打印准考证",null,
    List.of(titled,portal,unknownYear))).containsExactly(portal);
 }
 @Test void upgradeAdmissionsRequireTheCycleInTheHeadingAndAnActualDate() {
  var now = java.time.LocalDate.of(2026, 11, 17);
  var previous = text("这是2026年报名资料，2027年安排另行通知。报名截止12月20日。").get(0);
  previous.setTitle("2026年高职升本科报名安排");
  previous.setSourceUrl("https://zs.tsguas.edu.cn/info/1008/1001.htm");
  var next = text("具体报名时间见后续通知。").get(0);
  next.setTitle("2027年高职升本科报名安排");
  next.setSourceUrl("https://zs.tsguas.edu.cn/info/1008/1002.htm");
  String question = "2027年专升本几号报名";

  assertThat(PublicKnowledgeCoverage.admissionYears("明年专升本，2025级毕业", now)).containsExactly("2027");
  assertThat(PublicKnowledgeCoverage.hasRequestedAdmissionDetail(question, next.getContent())).isFalse();
  assertThat(PublicKnowledgeCoverage.hasRequestedAdmissionDetail("2027年专升本的录取分数", "合成录取分数200")).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement(question, List.of(previous, next), now)).isTrue();
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources(question, null, List.of(previous, next))).containsExactly(next);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("那2028年呢", question, List.of(previous, next))).isEmpty();
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("那报名材料呢", question, List.of(previous, next))).containsExactly(next);
  assertThat(PublicKnowledgeCoverage.applicableNoticeSources("天津大学" + question, null, List.of(previous, next))).isEmpty();
  next.setContent("合成资料：2027年1月10日开始报名。");
  assertThat(PublicKnowledgeCoverage.needsSupplement(question, List.of(previous, next), now)).isFalse();
 }
 @Test void catalogueIsNotApplicationInstructions(){assertThat(PublicKnowledgeCoverage.needsSupplement("奖学金需要什么材料",text("学校设有国家奖学金、市政府奖学金"))).isTrue();}
 @Test void admissionCategoryAndActionMustBothMatchTheRequestedDates() {
  String ordinary = "2026年专升本几号报名";
  String retired = "2026年退役大学生专升本几号报名";
  String retiredTitle = "2026年高职升本科退役大学生专业课考试报名、确认及考试实施方案";
  String ticket = "2026年高职升本科专业课考试准考证下载及考生须知";
  assertThat(PublicKnowledgeCoverage.matchesUpgradeAdmission(ordinary, retiredTitle)).isFalse();
  assertThat(PublicKnowledgeCoverage.matchesUpgradeAdmission(retired, retiredTitle)).isTrue();
  assertThat(PublicKnowledgeCoverage.matchesUpgradeAdmission(ordinary, ticket)).isFalse();
  assertThat(PublicKnowledgeCoverage.canContinueAdmissionNotice("那普通考生呢", retiredTitle)).isFalse();
  assertThat(PublicKnowledgeCoverage.upgradeAdmissionQuestion("那退役考生呢", ordinary))
    .contains("退役", "2026", "报名");
  assertThat(PublicKnowledgeCoverage.hasRequestedAdmissionDetail(ordinary,
    "报名方案于12月17日发布。报名时间另行通知。专业课考试时间为1月10日。")).isFalse();
  assertThat(PublicKnowledgeCoverage.hasRequestedAdmissionDetail("2026年专升本考试时间",
    "考试报名时间为12月20日。")).isFalse();
  assertThat(PublicKnowledgeCoverage.hasRequestedAdmissionDetail(retired, "网上报名时间：\n3 月 31 日起。")).isTrue();
 }
 @Test void admissionComparisonKeepsExplicitPairsAndLooksUpAnyMissingScope() {
  var now = java.time.LocalDate.of(2026, 11, 21);
  var ordinary = text("网上报名截止12月20日。").get(0);
  ordinary.setTitle("2026年高职升本科普通考生报名说明");
  String categories = "2026年普通和退役专升本报名截止时间";
  String paired = "2026年普通考生和2027年退役大学生专升本什么时候报名";
  assertThat(PublicKnowledgeCoverage.admissionScopes(categories)).containsExactly(
    new PublicKnowledgeCoverage.AdmissionScope("2026", false), new PublicKnowledgeCoverage.AdmissionScope("2026", true));
  assertThat(PublicKnowledgeCoverage.admissionScopes(paired)).containsExactly(
    new PublicKnowledgeCoverage.AdmissionScope("2026", false), new PublicKnowledgeCoverage.AdmissionScope("2027", true));
  assertThat(PublicKnowledgeCoverage.needsSupplement(categories, List.of(ordinary), now)).isTrue();
  assertThat(PublicKnowledgeCoverage.canContinueAdmissionNotice("那普通和退役报名时间呢", ordinary.getTitle())).isFalse();
  var retired = new PublicKnowledgeCoverage.AdmissionScope("2026", true);
  assertThat(PublicKnowledgeCoverage.admissionTimingPassage(categories, retired,
    "2026年高职升本科普通和退役考生报名通知", "普通考生报名截止12月20日。")).isEmpty();
  assertThat(PublicKnowledgeCoverage.admissionTimingPassage(categories, retired,
    "2026年高职升本科普通和退役考生报名通知", "退役考生报名开始3月1日。退役考生报名截止3月11日。"))
    .contains("退役考生报名截止3月11日");
 }
 @Test void pinnedOriginalStaysLocal(){assertThat(PublicKnowledgeCoverage.needsSupplement("只按这份奖学金原文解释申请条件",text("旧资料"))).isFalse();}
 @Test void yearAndAmountNeedEvidence(){assertThat(PublicKnowledgeCoverage.needsSupplement("2026年奖学金多少钱",text("2025年奖学金8000元"))).isTrue();assertThat(PublicKnowledgeCoverage.needsSupplement("奖学金多少钱",text("奖学金标准另见通知"))).isTrue();}
 @Test void completeLocalAnswerDoesNotRequireSearch(){assertThat(PublicKnowledgeCoverage.needsSupplement("2026奖学金怎么申请",text("2026奖学金申请条件：二年级以上；提交申请材料至学院。"))).isFalse();}
 @Test void ordinaryWritingIsNotForcedOnline(){assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("帮我优化实验报告的结构")).isFalse();}
 @Test void studentLoanReliefTitlesAreRecognizedWithoutRepeatingStudentLoan(){
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("国开行的2025年免息和本金延期规定适用哪一年？")).isTrue();
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("2025年免息及本金延期偿还通知")).isTrue();
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("国开行企业贷款延期怎么申请？")).isFalse();
 }
 @Test void graduationPhotosAndLabAdmissionArePublicStudentProcedures(){
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("图像校对里能下载毕业照吗")).isTrue();
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("实验室安全网课的准入考核去哪做")).isTrue();
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("Python相机怎样采集图像")).isFalse();
  assertThat(PublicKnowledgeCoverage.needsSupplement("学信档案的毕业照下载入口在哪",text("学历证书备案报告怎么下载"))).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("实验室准入在哪里做",text("实训室准入考核由各学院组织，入口 https://example.edu/lab"))).isFalse();
 }
 @Test void borrowingRulesCannotAnswerOpeningHours(){
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆几点关门",text("图书馆文献借阅规则：最多借10册。"))).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆几点关门",text("图书馆开放时间：08:00—22:00。"))).isFalse();
 }
 @Test void catalogQuestionsDoNotRequireTheLibraryName(){
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("校外打不开书目检索怎么查学校馆藏？")).isTrue();
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("知道索书号怎么找书？")).isTrue();
  assertThat(PublicKnowledgeCoverage.isPublicStudentTopic("纸质馆藏怎么查？")).isTrue();
 }
 @Test void locationsAndContactsNeedActualEvidence(){
  assertThat(PublicKnowledgeCoverage.needsSupplement("校园卡去哪补办",text("校园卡补办，请遵守规定。"))).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆在哪层",text("图书馆借阅规则。"))).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("招生电话是多少",text("招生工作依规开展。"))).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("招生电话是多少",text("招生咨询：022-28776099。"))).isFalse();
 }
 @Test void relativeCurrentYearAndLatestDoNotUseOldMonetaryMatch(){
  var now=java.time.LocalDate.of(2026,11,13);
  assertThat(PublicKnowledgeCoverage.needsSupplement("今年奖学金多少钱",text("2023年国家奖学金8000元"),now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("按学校最新规定奖学金怎么申请",text("提交申请材料"),now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("这份奖学金原文现在还有效吗",text("2026年奖学金规定"),now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("只按这份奖学金原文解释今年的额度",text("已有资料"),now)).isFalse();
 }
 @Test void anExplicitDatedDocumentStaysLocalButGeneralSchoolWordingDoesNotPinSearch(){
  var now=java.time.LocalDate.of(2026,11,13);
  for(String question:List.of("根据2026统计表比较历年招生结果。","根据学校2025年奖学金通知解释金额。","参照历年招生统计表比较录取情况。"))
   assertThat(PublicKnowledgeCoverage.needsSupplement(question,text("已有资料"),now)).as(question).isFalse();
  assertThat(PublicKnowledgeCoverage.needsSupplement("按学校奖学金规定需要什么材料",text("学校设有奖学金"),now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("根据2026统计表核对最新招生结果",text("2026年招生统计表"),now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("根据2025年奖学金通知核对今年额度",text("2025年奖学金8000元"),now)).isTrue();
 }
 @Test void multilineOralQuestionStillNeedsTheRequestedFact(){
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆\n几点开门",text("图书馆文献借阅规则"))).isTrue();
 }
 @Test void unrelatedOfficeTimeCannotSupplyLibraryHours(){
  var rows=new java.util.ArrayList<>(text("图书馆文献借阅规则"));
  rows.addAll(text("招生办公室时间：09:00—17:00"));
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆几点开门",rows)).isTrue();
 }
 @Test void reviewDeadlineDoesNotTurnADurableRuleIntoAnInvalidPolicyButRequiresSupplement(){
  var now=java.time.LocalDate.of(2026,11,13);
  var rows=text("国家奖学金办法：自2024年起，本专科生标准10000元。");
  rows.get(0).setPublishedAt(java.time.LocalDateTime.of(2024,9,26,0,0));
  assertThat(PublicKnowledgeCoverage.needsSupplement("今年奖学金多少钱",rows,now)).isFalse();
  assertThat(PublicKnowledgeCoverage.needsSupplement("2026年奖学金多少钱",rows,now)).isFalse();
  rows.get(0).setReviewAfter(now.atStartOfDay());
  assertThat(PublicKnowledgeCoverage.needsSupplement("今年奖学金多少钱",rows,now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("解释奖学金办法",rows,now)).isFalse();
 }
 @Test void freshReviewCannotConvertLastYearsApplicationWindowIntoThisYearsDeadline(){
  var now=java.time.LocalDate.of(2026,11,13);
  var rows=text("奖学金申请办法：2025年10月1日截止，每人10000元。");
  assertThat(PublicKnowledgeCoverage.needsSupplement("今年奖学金什么时候申请",rows,now)).isTrue();
 }
 @Test void completeButUnreviewedHoursAndContactsNeedRechecking(){
  var now=java.time.LocalDate.of(2026,11,13);
  var rows=text("图书馆开放时间08:00—22:00，咨询电话022-28776099。");
  rows.get(0).setReviewedAt(null);
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆几点关门",rows,now)).isTrue();
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆找谁咨询",rows,now)).isTrue();
 }
 @Test void freshUnrelatedRecordCannotMaskUnreviewedRelevantEvidence(){
  var rows=new java.util.ArrayList<>(text("图书馆开放时间08:00—22:00。"));
  rows.get(0).setReviewedAt(null);
  rows.addAll(text("招生办公室办公时间09:00—17:00。"));
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆几点开门",rows,java.time.LocalDate.of(2026,11,13))).isTrue();
 }
 @Test void reviewEvidenceDoesNotExtendActualBusinessExpiry(){
  var rows=text("图书馆开放时间08:00—22:00。" );
  rows.get(0).setExpiresAt(java.time.LocalDateTime.of(2026,11,12,0,0));
  assertThat(PublicKnowledgeCoverage.needsSupplement("图书馆几点关门",rows,java.time.LocalDate.of(2026,11,13))).isTrue();
 }
 @Test void freshCurrentYearScholarshipCannotValidateOldGrantAmountInMixedQuestion(){
  var rows=new java.util.ArrayList<>(text("2026年奖学金申请办法：标准10000元。"));
  rows.addAll(text("2025年助学金资助金额：3300元。"));
  assertThat(PublicKnowledgeCoverage.needsSupplement("今年奖学金和助学金分别多少钱",rows,java.time.LocalDate.of(2026,11,13))).isTrue();
 }
 @Test void oralSemesterStillNeedsCurrentCampaignEvidence(){
  assertThat(PublicKnowledgeCoverage.needsSupplement("这学期奖学金申请截止是哪天",text("奖学金申请办法：2025年10月1日截止。"),java.time.LocalDate.of(2026,11,13))).isTrue();
 }
}
