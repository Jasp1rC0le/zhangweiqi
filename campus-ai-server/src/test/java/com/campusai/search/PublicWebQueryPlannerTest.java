package com.campusai.search;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class PublicWebQueryPlannerTest {
 private static final String S="天津中德应用技术大学";
 @Test void datesCetQuestionsWithoutOverwritingHistoricalPeriods() {
  var november = java.time.LocalDate.of(2026, 11, 15);
  assertThat(PublicWebQueryPlanner.cetPeriod("这次英语四级口试什么时候打印准考证？", november))
          .isEqualTo(new PublicWebQueryPlanner.CetPeriod("2026", "下半年"));
  assertThat(PublicWebQueryPlanner.cetPeriod("CET-SET4 准考证几号打印？", november.minusMonths(6)))
          .isEqualTo(new PublicWebQueryPlanner.CetPeriod("2026", "上半年"));
  assertThat(PublicWebQueryPlanner.cetPeriod("去年春季四六级准考证打印时间", november))
          .isEqualTo(new PublicWebQueryPlanner.CetPeriod("2025", "上半年"));
  assertThat(PublicWebQueryPlanner.cetPeriod("2026年5月的英语四级口试准考证打印时间", november))
          .isEqualTo(new PublicWebQueryPlanner.CetPeriod("2026", "上半年"));
  assertThat(PublicWebQueryPlanner.cetPeriod("四六级上次什么时候开始打印准考证？", november)).isNull();
  assertThat(PublicWebQueryPlanner.plan("2026年上半年和下半年四六级准考证几号打印？", S).cetPeriod()).isNull();
 }
 @Test void bareCetFollowUpsKeepTheExamModeAndEdition() {
  var written = PublicWebQueryPlanner.plan("那准考证呢？", S,
      "2026年下半年英语四级笔试准考证打印时间", "2026年下半年英语四级准考证打印时间");
  assertThat(written.query()).contains("2026年下半年", "四级 笔试", "准考证").doesNotContain("口试");
  var venue = PublicWebQueryPlanner.plan("那考场呢？", S,
      "2026年下半年英语四级口试准考证什么时候打印", "2026年下半年英语四级考场查哪里");
  assertThat(venue.query()).contains("四级 口试", "考场 座位").doesNotContain("笔试");
  var regional = PublicWebQueryPlanner.plan("那准考证呢？", S,
      "2026年下半年河北英语四级笔试准考证打印时间", "2026年下半年河北英语四级准考证打印时间");
  assertThat(regional.query()).contains("河北", "四级 笔试").doesNotContain(S);
 }
 @Test void officialEntrypointUsesShortObservedKeywordShape(){var p=PublicWebQueryPlanner.plan("请联网查询天津中德应用技术大学奖学金政策的官方入口，列出链接，不要推断个人资格。",S);assertThat(p.query()).isEqualTo(S+" 奖学金 申请 政策");assertThat(p.officialOnly()).isTrue();assertThat(p.query()).doesNotContain("个人资格","列出链接");}
 @Test void requestedYearsAndAwardTypeRemain(){var p=PublicWebQueryPlanner.plan("我校2026国家励志奖学金官网入口",S);assertThat(p.query()).contains("2026","国家励志奖学金");}
 @Test void anotherNamedSchoolIsNotReplacedWithCurrentCampus(){var p=PublicWebQueryPlanner.plan("请查询北京大学奖学金官方入口",S);assertThat(p.query()).contains("北京大学").doesNotContain(S);assertThat(p.accepts("https://www.pku.edu.cn/","北京大学奖学金")).isTrue();}
 @Test void domainBoundaryAndPolicyFacetExcludeMediaAndPersonalLists(){var p=PublicWebQueryPlanner.plan("学校奖学金政策官方入口",S);assertThat(p.accepts("https://xsgz.tsguas.edu.cn/xsgl1/xsjl.htm","学生奖励")).isTrue();for(String u:new String[]{"https://tsguas.edu.cn.evil.test/","https://www.sohu.com/news","http://127.0.0.1/admin"})assertThat(p.accepts(u,"学校奖学金")).isFalse();assertThat(p.accepts("https://xsgz.tsguas.edu.cn/info/1/2.htm","关于助学金评定问题的情况通报")).isFalse();assertThat(p.accepts("https://xsgz.tsguas.edu.cn/info/1/2.htm","国家奖学金推荐名单")).isFalse();}
 @Test void explicitNewsQuestionKeepsGeneralWeb(){var p=PublicWebQueryPlanner.plan("2023天津中德助学金事件有哪些媒体报道",S);assertThat(p.officialOnly()).isFalse();assertThat(p.accepts("https://www.sohu.com/news","媒体报道")).isTrue();}
 @Test void normalizedSensitiveIdentifiersNeverGoToSearch(){for(String q:new String[]{"学校奖学金申请，电话１３８００００００００","学号１２３４５６７８９奖学金","学校账户ｔｏｋｅｎ","奖学金申请 contact@example.com"})assertThat(PublicWebQueryPlanner.plan(q,S).query()).isEmpty();}
 @Test void nationalPolicyDoesNotAcquireAnUnrequestedCampus(){var p=PublicWebQueryPlanner.plan("国家奖学金最新资助标准是什么",S);assertThat(p.query()).doesNotContain(S);assertThat(p.allowedDomains()).containsExactly("gov.cn");}
 @Test void genericCampusPronounUsesVerifiedSchool(){var p=PublicWebQueryPlanner.plan("我们学校的学生证办理流程",S);assertThat(p.query()).startsWith(S);}
 @Test void entrypointKeepsFreshnessAndEducationStage(){var p=PublicWebQueryPlanner.plan("我校今年本科国家奖学金官网入口",S);assertThat(p.query()).contains("今年","本科","国家奖学金");}
 @Test void namedAwardAndPolicyDetailsAreNotReducedToGenericScholarship(){for(String q:new String[]{"我校2026校长奖学金官网入口","我校国家奖学金官网入口以及申请截止日期"}){var p=PublicWebQueryPlanner.plan(q,S);assertThat(p.query()).contains(q.contains("校长")?"校长奖学金":"截止日期");}}
 @Test void vendorOfficialDocsAreNotMistakenForCampusGovernmentPages(){for(String q:new String[]{"Java官方API文档","Campthink官方隐私说明","苹果官方网站入口"})assertThat(PublicWebQueryPlanner.plan(q,S).officialOnly()).isFalse();}
 @Test void campusServicesKeepSchoolContextWithoutForcingEveryLifestyleQueryToGovernment(){var p=PublicWebQueryPlanner.plan("图书馆几点关门",S);assertThat(p.query()).startsWith(S);var food=PublicWebQueryPlanner.plan("学校食堂哪家好吃",S);assertThat(food.query()).startsWith(S);assertThat(food.officialOnly()).isFalse();}
 @Test void technicalExamplesDoNotAcquireAnUnrequestedSchool(){var p=PublicWebQueryPlanner.plan("Java图书馆系统官方API文档",S);assertThat(p.query()).doesNotContain(S);assertThat(p.officialOnly()).isFalse();}

 @Test void campusLendingRulesUseLibraryDomainAndFixedPublicSearch() {
  var plan = PublicWebQueryPlanner.plan("有个网上摘要说本校在职老师只能借10本，帮我联网核一下学校现挂规则，给能看数字的原文。", S);
  assertThat(plan.query()).isEqualTo(S + " 图书馆 文献借阅规则");
  assertThat(plan.allowedDomains()).containsExactly("tsg.tsguas.edu.cn");
  assertThat(plan.restrictProvider()).isTrue();
  assertThat(plan.accepts("https://tsg.tsguas.edu.cn/info/4253/2205.htm", "图书馆文献借阅规则")).isTrue();
  assertThat(plan.accepts("https://jwc.tsguas.edu.cn/", "通知")).isFalse();
  assertThat(plan.accepts("https://tsg.tsguas.edu.cn/info/1/2.htm", "月度获奖名单")).isFalse();
  assertThat(plan.accepts("https://tsg.tsguas.edu.cn/info/5570/8397.htm", "关于2026届毕业生逾期未还图书及罚款催还的通知")).isFalse();
  assertThat(PublicWebQueryPlanner.plan("本校老师最多能借多少本？", S).restrictProvider()).isTrue();
  assertThat(PublicWebQueryPlanner.plan("本校自习室几点关门？", S).restrictProvider()).isFalse();
  assertThat(PublicWebQueryPlanner.plan("本校图书馆借阅证挂失的官方入口", S).restrictProvider()).isFalse();
  assertThat(PublicWebQueryPlanner.plan("北京大学图书馆外借规则", S).query()).doesNotContain(S);
  assertThat(PublicWebQueryPlanner.plan("校内图书馆续借，学号26123456789", S).query()).isEmpty();
 }

 @Test void examTypeDoesNotConfuseATestCityWithTheRecruitingAuthority() {
  var national = PublicWebQueryPlanner.plan("在天津参加2027年国考，笔试准考证去哪打印、几号开始？", S);
  assertThat(national.civilAuthority()).isEqualTo(PublicWebQueryPlanner.CivilServiceAuthority.NATIONAL);
  assertThat(national.query()).contains("2027","中央机关").doesNotContain("天津");
  var city = PublicWebQueryPlanner.plan("2027天津省考准考证几号打印？", S);
  assertThat(city.query()).isEqualTo("天津市2027年度考试录用公务员公告");
  assertThat(city.allowedDomains()).containsExactly("tj.gov.cn");
  var beijing = PublicWebQueryPlanner.plan("2027京考笔试准考证怎么打？", S);
  assertThat(beijing.allowedDomains()).containsExactly("beijing.gov.cn");
 }

 @Test void transferCycleComesFromTheQuestionAndNotAnAdmissionCohort() {
  var plan = PublicWebQueryPlanner.plan("我是2026级，想知道本校2027年转专业什么时候交表？", S);
  assertThat(plan.query()).isEqualTo(S + " 2027年 学生转专业 工作通知");
  assertThat(plan.allowedDomains()).containsExactly("jwc.tsguas.edu.cn");
  assertThat(plan.accepts("https://jwc.tsguas.edu.cn/info/1887/12345.htm", "2027年学生转专业通知")).isTrue();
  assertThat(plan.accepts("https://jwc.tsguas.edu.cn/info/1887/12345.htm", "2026年学生转专业通知（2027年入学说明）")).isFalse();
  assertThat(plan.accepts("https://jwc.tsguas.edu.cn/info/1887/12345.htm", "2027年学生转专业拟录取名单公示")).isFalse();
  assertThat(plan.accepts("https://news.example.edu/notice", "2027年学生转专业通知")).isFalse();
  assertThat(PublicWebQueryPlanner.plan("天津大学2027年转专业通知在哪？", S).transferNotice()).isFalse();
  assertThat(PublicWebQueryPlanner.plan("本校2026级转专业怎么办？", S).query()).doesNotContain("2026");
 }

 @Test void aPublicTransferFollowUpUsesOnlyConfirmedTopicAndUserSuppliedYear() {
  var plans = PublicWebQueryPlanner.transferPlans("那2027年哪天交表？", S, "2026年转专业什么时候办理？",
          "本校2026级学生2027年转专业哪天交表，旁及2026年");
  assertThat(plans).extracting(PublicWebQueryPlanner.Plan::query)
          .containsExactly(S + " 2027年 学生转专业 工作通知");
  var inherited = PublicWebQueryPlanner.transferPlans("那材料怎么交？", S, "本校2026年转专业截止时间",
          "2026级2027年转专业材料怎么交？");
  assertThat(inherited).extracting(PublicWebQueryPlanner.Plan::query)
          .containsExactly(S + " 2026年 学生转专业 工作通知");
  assertThat(PublicWebQueryPlanner.transferPlans("那2027年哪天交表？", S, "研究生报名",
          "2027年转专业哪天交表？")).isEmpty();
  assertThat(PublicWebQueryPlanner.plan("转专业我通过了吗？", S).query()).isEmpty();
 }

 @Test void annualComparisonKeepsSeparateOfficialNotices() {
  var plans = PublicWebQueryPlanner.plans("比较本校2025年和2026年转专业公告", S, null, null);
  assertThat(plans).extracting(PublicWebQueryPlanner.Plan::query).containsExactly(
          S + " 2025年 学生转专业 工作通知", S + " 2026年 学生转专业 工作通知");
 }

 @Test void comparisonBuildsSeparateOfficialSearchesAndKeepsDifferentRecruitmentAndCalendarYears() {
  var plans = PublicWebQueryPlanner.plans("2027年度国考和天津市考各自2026年哪天考？", S, null, null);
  assertThat(plans).extracting(PublicWebQueryPlanner.Plan::recruitmentYear).containsExactly("2027","2027");
  assertThat(plans).extracting(PublicWebQueryPlanner.Plan::civilAuthority)
          .containsExactly(PublicWebQueryPlanner.CivilServiceAuthority.NATIONAL, PublicWebQueryPlanner.CivilServiceAuthority.TIANJIN);
  var empty = PublicWebQueryPlanner.plans("2027国考和天津市考会用到我的身份证号码吗？", S, null, null);
  assertThat(empty).singleElement().satisfies(plan -> assertThat(plan.query()).isEmpty());
 }
}
