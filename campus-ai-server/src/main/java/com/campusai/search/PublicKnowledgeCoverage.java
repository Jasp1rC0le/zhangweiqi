package com.campusai.search;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.search.model.WebSearchResult;
import java.util.List;
import java.time.LocalDate;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
/** Explainable supplement trigger; not an answer-correctness classifier. */
public final class PublicKnowledgeCoverage {
 private PublicKnowledgeCoverage() {}
 private static final List<List<String>> TOPICS=List.of(
  List.of("奖学金","奖助学金"),List.of("助学金","学生资助"),
  List.of("助学贷款","生源地贷款","免息及本金延期","免息和本金延期","免息与本金延期"),
  List.of("勤工助学"),List.of("医保","医疗保险"),List.of("入伍","征兵","服兵役"),List.of("就业","校招","招聘"),
  List.of("报修","维修"),List.of("保卫处","保卫部门","报警"),List.of("转专业"),List.of("学生证"),
  List.of("图书馆","借阅","荐购","座位预约","书目检索","索书号","纸质馆藏","纸本馆藏"),
  List.of("校园卡","一卡通"),List.of("发票","开票","税号"),
  List.of("户口","户籍"),List.of("毕业证明","在读证明"),List.of("考研","研究生招生"),List.of("四六级","英语四级","英语六级"),List.of("招生","录取"),
  List.of("毕业照","学历照片","图像校对","毕业图像"),List.of("实验室安全","实验室准入","实训室准入","准入考核"),
  List.of("校外访问","外网访问","远程访问"),List.of("中德检索"),List.of("知网","CNKI"),List.of("读秀"),List.of("百链"),List.of("IOP","CARSI"));
 private static final Pattern PINNED=Pattern.compile("这份|这条|已收录|历史|当年|原文");
 private static final Pattern DATED_REFERENCE=Pattern.compile("(?:根据|依据|参照|按照|按)[^。！？?\\n]{0,24}(?:20\\d{2}|往年|历年)[^。！？?\\n]{0,32}(?:统计表|资料|通知|规定|公告|报告)");
 private static final Pattern CURRENT=Pattern.compile("今年|本年度|本学年|本学期|这学期|这个学期|这学年|现在|目前|最新|现行|还有效|有没有更新|是否更新");
 private static final Pattern YEAR_BOUND_QUESTION=Pattern.compile("(?:报名|申请|申报).*(?:时间|什么时候|哪天|截止|期限|日期)|(?:时间|什么时候|哪天|截止|期限|日期).*(?:报名|申请|申报)|名额|名单|录取分数|招生计划|考试安排");
 private static final Pattern DURABLE_RULE=Pattern.compile("规定|办法|制度|服务指南|常规|长期|自[^。\\n]{0,24}(?:起|施行|执行)");
 private static final Pattern CLOCK_QUESTION=Pattern.compile("几点|开放时间|开馆时间|闭馆时间|营业时间|什么时候.*(?:开门|关门|开馆|闭馆|放号)");
 private static final Pattern CLOCK_EVIDENCE=Pattern.compile("(?:[01]?\\d|2[0-3])[:：][0-5]\\d|(?:上午|下午|晚上|早上|中午|凌晨|每日|每天)?[零一二三四五六七八九十两0-9]{1,3}[点时](?:半|整|[0-9]{1,2}分)?");
 private static final Pattern CONTACT_QUESTION=Pattern.compile("电话|联系方式|联系谁|找谁|咨询谁|打给谁|邮箱|邮件地址");
 private static final Pattern CONTACT_EVIDENCE=Pattern.compile("(?:0\\d{2,3}[-— ]?)?\\d{7,8}|1[3-9]\\d{9}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}|(?:联系|咨询|办理|负责)[：:]?[\\p{IsHan}]{2,16}(?:处|部|中心|办公室|辅导员|老师)");
 private static final Pattern LOCATION_QUESTION=Pattern.compile("在哪|哪里|去哪|地址|怎么走|位置|哪栋|哪个楼|哪层");
 private static final Pattern LOCATION_EVIDENCE=Pattern.compile("(?:地址|地点|位置|位于|前往|到达|办理地点)[：:]?[^。\\n]{2,60}|[A-Za-z0-9一二三四五六七八九十]{1,8}(?:楼|层|室|馆|校区)|https?://");
 private static final Pattern LOCAL_ONLY=Pattern.compile("只按|仅按|只根据|仅根据|只参考|仅参考|(?:只用|仅用)(?:这份|这条|那份|该份|该条|所给|提供的|已有|已收录|本地|知识库)");
 private static final Pattern NEGATED_ONLY=Pattern.compile("(?:不要|不能|别|不必|不用|不应|不)(?:只用|仅用|只按|仅按|只根据|仅根据|只参考|仅参考)");
 private static final Pattern YEAR=Pattern.compile("(?<!\\d)(20\\d{2})(?!\\d)");
 private static final Pattern MONEY=Pattern.compile("\\d[\\d,.]*\\s*(?:万)?元");
 private static final Pattern DATE=Pattern.compile("\\d{1,2}月\\d{1,2}日|20\\d{2}[-/]\\d{1,2}[-/]\\d{1,2}");
 private static final Pattern TIMING_QUESTION=Pattern.compile("什么时候|啥时候|何时|哪天|几号|截止日期|申请期限");
 private static final Pattern UPGRADE_ADMISSION=Pattern.compile("专升本|高职.{0,8}升(?:普通)?本科");
 private static final Pattern ADMISSION_YEAR=Pattern.compile("(?<!\\d)(20\\d{2})(?![\\d级届]|年级)");
 private static final String GRADUATE_SUBJECT="(?:考研|研考|硕士(?:研究生)?招生(?:考试)?|研究生(?:招生)?考试)";
 private static final String GRADUATE_YEAR=ADMISSION_YEAR.pattern()+"(?:年度|年)?\\s*(12\\s*月|年底)?";
 private static final Pattern GRADUATE_TOPIC=Pattern.compile(GRADUATE_SUBJECT);
 private static final Pattern GRADUATE_YEAR_BEFORE=Pattern.compile(GRADUATE_YEAR
    + "\\s*(?:的)?\\s*(?:(?:天津)?中德(?:应用技术大学|应大)?\\s*)?(?:1250(?:报考点)?\\s*)?(?:全国)?"+GRADUATE_SUBJECT);
 private static final Pattern GRADUATE_YEAR_AFTER=Pattern.compile(GRADUATE_SUBJECT+"\\s*"+GRADUATE_YEAR);
 private static final Pattern RELATIVE_YEAR=Pattern.compile("[今明去]年");
 private static final Pattern PERSONAL_ADMISSION_LIST=Pattern.compile("名单|成绩公示|现场确认名单");
 private static final Pattern MONTH_WINDOW=Pattern.compile("\\d{1,2}月(?:初|末|上旬|中旬|下旬)");
 private static final Pattern ADMISSION_TIMING=Pattern.compile(TIMING_QUESTION.pattern()
    + "|几点|(?:报名|报考|填报|确认|打印|下载|考试|查分|成绩查询).{0,12}(?:时间|日期|截止)");
 private static final Pattern RETIRED_ADMISSION=Pattern.compile("退役|退伍");
 private static final Pattern ORDINARY_ADMISSION=Pattern.compile("普通(?:类|批|考生|报考|的)|普通(?=\\s*(?:[和与、及或/]|分别|两[类种]|专升本|高职升本科))|非退役|非退伍");
 private static final Pattern NOT_RETIRED=Pattern.compile("(?:非|不是|不含|不包括)退[役伍]");
 private static final Pattern ADMISSION_YEAR_TOKEN=Pattern.compile(ADMISSION_YEAR.pattern()+"|"+RELATIVE_YEAR.pattern());
 private static final Pattern AUDIENCE_AFTER_YEAR=Pattern.compile("^年?\\s*的?\\s*(?:普通|非退[役伍]|退[役伍])");
 private static final Pattern ADMISSION_GUIDE=Pattern.compile("考生须知|招生章程|报考指南|招生简章");
 private static final Pattern ADMISSION_DATE=Pattern.compile("\\d{1,2}\\s*月\\s*\\d{1,2}\\s*日|20\\d{2}[-/]\\d{1,2}[-/]\\d{1,2}");
 private static final Pattern ADMISSION_CLAUSE=Pattern.compile("[。！？；;\\r\\n]+");
 private static final Pattern NOTICE_PUBLICATION=Pattern.compile("发布(?:日期|时间)|(?:通知|方案|公告).{0,16}(?:发布|公布)|(?:发布|公布).{0,12}(?:通知|方案|公告)");
 private static final Pattern ASK_DEADLINE=Pattern.compile("截止|最晚|到(?:哪天|几号|什么时候)");
 private static final Pattern DEADLINE_DETAIL=Pattern.compile("截止|截至|最晚|结束|之前|\\d\\s*日\\s*前|至|[—–~～]");

 private enum AdmissionAudience {
  ORDINARY, RETIRED, BOTH;

  static AdmissionAudience from(String text) {
   String audience = NOT_RETIRED.matcher(text).replaceAll("普通考生");
   if (!RETIRED_ADMISSION.matcher(audience).find()) return ORDINARY;
   return ORDINARY_ADMISSION.matcher(audience).find() ? BOTH : RETIRED;
  }

  boolean accepts(String title) {
   var offered = from(title);
   return this == BOTH || offered == BOTH || this == offered;
  }
 }

 public record AdmissionScope(String year, boolean retired) {
  public boolean matchesTitle(String question, String title) {
   return matchesUpgradeAdmissionYear(Set.of(year), title)
     && audience().accepts(title) && compatibleAdmissionDetail(question, title);
  }

  public String label() {
   return year + " 年" + (retired ? "退役大学生" : "普通考生");
  }

  private AdmissionAudience audience() {
   return retired ? AdmissionAudience.RETIRED : AdmissionAudience.ORDINARY;
  }
 }

 private enum AdmissionDetail {
  SCORE("成绩查询", "成绩查询|查分|查成绩|成绩复核|成绩.{0,6}(?:公布|查询)", "成绩|查分|复核"),
  TICKET("准考证", "准考证|打印考证", "准考证|打印(?:时间|考试凭证)"),
  OUTLINE("考试大纲", "大纲|考什么|考试科目|考试范围|考试内容|参考书", "考试大纲|考试科目|考试范围|参考书"),
  CONFIRMATION("报名确认", "现场确认|网上确认|报名确认|资格确认|确认时间", "确认"),
  REGISTRATION("报名通知", "报名|报考|填报志愿|志愿填报", "报名(?!确认)|报考|填报"),
  EXAM("考试安排", "考试时间|考试安排|考试地点|考试实施|何时考|什么时候考|哪天考|几号考|几点考|考试.{0,4}(?:几号|哪天)",
    "开考|笔试|考场|考试(?!\\s*(?:报名|成绩|确认|大纲|科目|范围|准考证|通知))"),
  OVERVIEW("招生考试", "(?!)", "报名|报考|考试|准考证|成绩");

  private final String searchTerm;
  private final Pattern request;
  private final Pattern evidence;

  AdmissionDetail(String searchTerm, String request, String evidence) {
   this.searchTerm = searchTerm;
   this.request = Pattern.compile(request);
   this.evidence = Pattern.compile(evidence);
  }

  static AdmissionDetail from(String text) {
   for (var detail : values()) if (detail.request.matcher(text).find()) return detail;
   return OVERVIEW;
  }
 }

 public static boolean isDatedUpgradeAdmission(String question) {
  return upgradeAdmissionQuestion(question, null) != null;
 }

 public static String upgradeAdmissionQuestion(String question, String resolved) {
  LocalDate today = KnowledgeFreshness.now().toLocalDate();
  String text = Objects.toString(question, "");
  if (UPGRADE_ADMISSION.matcher(text).find() && !admissionYears(text, today).isEmpty()) return text;
  if (resolved == null || !UPGRADE_ADMISSION.matcher(resolved).find() || admissionYears(resolved, today).isEmpty()) return null;
  var years = admissionYears(text, today);
  boolean audienceChanged = specifiesAdmissionAudience(text) && AdmissionAudience.from(text) != AdmissionAudience.from(resolved);
  if (!years.isEmpty()) return text + " 高职升本科";
  if (!audienceChanged) return resolved;
  var scope = String.join(" ", admissionYears(resolved, today));
  String timing = ADMISSION_TIMING.matcher(resolved).find() ? " 具体时间" : "";
  return text + " " + scope + " 高职升本科 " + AdmissionDetail.from(resolved).searchTerm + timing;
 }

 public static Set<String> admissionYears(String question) {
  return admissionYears(question, KnowledgeFreshness.now().toLocalDate());
 }

 static Set<String> admissionYears(String text, LocalDate today) {
  String normalized = Normalizer.normalize(Objects.toString(text, ""), Normalizer.Form.NFKC);
  var years = new LinkedHashSet<String>();
  ADMISSION_YEAR.matcher(normalized).results().forEach(year -> years.add(year.group(1)));
  RELATIVE_YEAR.matcher(normalized).results().forEach(year -> {
   int offset = switch (year.group()) {
    case "明年" -> 1;
    case "去年" -> -1;
    default -> 0;
   };
   years.add(Integer.toString(today.getYear()+offset));
  });
  return years;
 }

 public static boolean matchesUpgradeAdmission(String question, String title) {
  return admissionScopes(question).stream().anyMatch(scope -> scope.matchesTitle(question, title));
 }

 public static List<AdmissionScope> admissionScopes(String question) {
  return admissionScopes(question, KnowledgeFreshness.now().toLocalDate());
 }

 private static List<AdmissionScope> admissionScopes(String question, LocalDate today) {
  String normalized = Normalizer.normalize(Objects.toString(question, ""), Normalizer.Form.NFKC);
  var years = admissionYears(normalized, today);
  var audience = AdmissionAudience.from(normalized);
  if (years.size() > 1 && audience == AdmissionAudience.BOTH) {
   var tokens = ADMISSION_YEAR_TOKEN.matcher(normalized).results().toList();
   var paired = new ArrayList<AdmissionScope>();
   for (int i = 0; i < tokens.size(); i++) {
    var token = tokens.get(i);
    String detail = normalized.substring(token.end(), i + 1 < tokens.size() ? tokens.get(i + 1).start() : normalized.length());
    if (!AUDIENCE_AFTER_YEAR.matcher(detail).find()) {
     paired.clear();
     break;
    }
    String year = admissionYears(token.group(), today).iterator().next();
    expandAdmissionScope(year, AdmissionAudience.from(detail)).forEach(paired::add);
   }
   if (!paired.isEmpty()) return paired.stream().distinct().toList();
  }
  return years.stream().flatMap(year -> expandAdmissionScope(year, audience)).toList();
 }

 private static Stream<AdmissionScope> expandAdmissionScope(String year, AdmissionAudience audience) {
  return switch (audience) {
   case ORDINARY -> Stream.of(new AdmissionScope(year, false));
   case RETIRED -> Stream.of(new AdmissionScope(year, true));
   case BOTH -> Stream.of(new AdmissionScope(year, false), new AdmissionScope(year, true));
  };
 }

 static String upgradeAdmissionSearchTerms(String question) {
  String audience = switch (AdmissionAudience.from(question)) {
   case ORDINARY -> "";
   case RETIRED -> "退役大学生 ";
   case BOTH -> "普通考生 退役大学生 ";
  };
  return audience + AdmissionDetail.from(question).searchTerm;
 }

 static int admissionNoticeRank(String question, String title) {
  var requested = AdmissionDetail.from(question);
  if (requested != AdmissionDetail.OVERVIEW && requested.request.matcher(title).find()) return 0;
  var offered = AdmissionDetail.from(title);
  if (offered == AdmissionDetail.TICKET || offered == AdmissionDetail.SCORE) return 3;
  return ADMISSION_GUIDE.matcher(title).find() ? 1 : 2;
 }

 public static boolean canContinueAdmissionNotice(String question, String title) {
  var years = admissionYears(question);
  if (years.size() > 1 || AdmissionAudience.from(question) == AdmissionAudience.BOTH) return false;
  return (years.isEmpty() || matchesUpgradeAdmissionYear(years, title))
    && title != null && (!specifiesAdmissionAudience(question) || AdmissionAudience.from(question).accepts(title))
    && compatibleAdmissionDetail(question, title);
 }

 private static boolean specifiesAdmissionAudience(String text) {
  return RETIRED_ADMISSION.matcher(text).find() || ORDINARY_ADMISSION.matcher(text).find();
 }

 public static boolean hasRequestedAdmissionDetail(String question, String content) {
  return !asksAdmissionTiming(question) || admissionDateClauses(question, content).findAny().isPresent();
 }

 public static boolean asksAdmissionTiming(String question) {
  return ADMISSION_TIMING.matcher(question).find();
 }

 public static boolean hasAdmissionScopeDetail(String question, AdmissionScope scope, String title, String content) {
  if (!scope.matchesTitle(question, title) || content == null || content.isBlank()) return false;
  return !asksAdmissionTiming(question) || scopedAdmissionDateClauses(question, scope, title, content).findAny().isPresent();
 }

 public static Optional<String> admissionTimingPassage(String question, AdmissionScope scope, String title, String body) {
  if (!asksAdmissionTiming(question) || !scope.matchesTitle(question, title)) return Optional.empty();
  String passage = scopedAdmissionDateClauses(question, scope, title, body)
    .filter(clause -> clause.length() <= 260).limit(2).collect(Collectors.joining("。"));
  return passage.isEmpty() ? Optional.empty() : Optional.of(passage);
 }

 private static Stream<String> scopedAdmissionDateClauses(String question, AdmissionScope scope, String title, String body) {
  boolean sharedAudience = AdmissionAudience.from(title) == AdmissionAudience.BOTH;
  boolean sharedYears = admissionYears(title).size() > 1;
  return admissionDateClauses(question, body).map(String::strip)
    .filter(clause -> !sharedAudience || specifiesAdmissionAudience(clause) && AdmissionAudience.from(clause) == scope.audience())
    .filter(clause -> !sharedYears || admissionYears(clause).contains(scope.year()));
 }

 private static Stream<String> admissionDateClauses(String question, String content) {
  var detail = AdmissionDetail.from(question);
  boolean deadline = ASK_DEADLINE.matcher(question).find() && !question.contains("开始");
  String body = Normalizer.normalize(Objects.toString(content, ""), Normalizer.Form.NFKC).replaceAll("[:：]\\h*\\R(?=\\h*\\d)", ": ");
  return ADMISSION_CLAUSE.splitAsStream(body)
    .filter(clause -> detail.evidence.matcher(clause).find() && !NOTICE_PUBLICATION.matcher(clause).find())
    .filter(clause -> !deadline || DEADLINE_DETAIL.matcher(clause).find())
    .filter(clause -> ADMISSION_DATE.matcher(clause).find() || MONTH_WINDOW.matcher(clause).find());
 }

 private static boolean compatibleAdmissionDetail(String question, String title) {
  if (title == null) return false;
  var requested = AdmissionDetail.from(question);
  var offered = AdmissionDetail.from(title);
  if (requested == AdmissionDetail.OVERVIEW || offered == requested) return true;
  // Ticket collections and score releases have their own dates even when the heading says 考生须知.
  return offered != AdmissionDetail.SCORE && offered != AdmissionDetail.TICKET;
 }

 private static boolean matchesUpgradeAdmissionYear(Set<String> years, String title) {
  if (title == null || !UPGRADE_ADMISSION.matcher(title).find() || PERSONAL_ADMISSION_LIST.matcher(title).find()) return false;
  String normalized = Normalizer.normalize(title, Normalizer.Form.NFKC);
  return ADMISSION_YEAR.matcher(normalized).results().anyMatch(year -> years.contains(year.group(1)));
 }

 public static boolean isPublicStudentTopic(String q){
  return PublicWebQueryPlanner.isCetTimingQuestion(q) || isDatedUpgradeAdmission(q)
    || TOPICS.stream().anyMatch(g->g.stream().anyMatch(q::contains));
 }

 public static List<KnowledgeSearchResult> applicableNoticeSources(String question, String context,
                                                                   List<KnowledgeSearchResult> local) {
  String admission = upgradeAdmissionQuestion(question, context);
  if (admission == null) {
   var graduateYear=graduateAdmissionYear(question,context);
   if(graduateYear.isPresent())return local.stream()
     .filter(row->namedGraduateYear(row.getTitle()).equals(graduateYear)).toList();
   String civil=PublicWebQueryPlanner.isCivilServiceQuestion(question)?question
     : !PublicWebQueryPlanner.isCetTimingQuestion(question)&&PublicWebQueryPlanner.isCivilServiceQuestion(context)?context:null;
   if(civil!=null)return applicableCivilServiceSources(question,civil,local);
   return applicableCetSources(question, context, local);
  }
  var scopes = admissionScopes(admission);
  boolean anotherSchool = PublicWebQueryPlanner.namesAnotherSchool(admission);
  return local.stream().filter(row -> scopes.stream().anyMatch(scope -> scope.matchesTitle(admission, row.getTitle())))
    .filter(row -> !anotherSchool || !PublicWebQueryPlanner.isZhongdeSource(row.getSourceUrl())).toList();
 }

 private static List<KnowledgeSearchResult> applicableCivilServiceSources(String question,String civil,
                                                                          List<KnowledgeSearchResult> local){
  var plans=PublicWebQueryPlanner.plansForCivilService(civil,null);
  var requestedYears=PublicWebQueryPlanner.recruitmentYears(normalized(question));
  return local.stream().filter(row->{
   String title=normalized(row.getTitle());
   var noticeYears=PublicWebQueryPlanner.recruitmentYears(title);
   if(!requestedYears.isEmpty()&&noticeYears.stream().noneMatch(requestedYears::contains))return false;
   return plans.stream().anyMatch(plan->plan.civilAuthority().matchesNotice(title)
       && (!requestedYears.isEmpty()||plan.recruitmentYear()==null||noticeYears.contains(plan.recruitmentYear())));
  }).toList();
 }

 /** Admission years identify the intake, while an explicit December date identifies the exam year. */
 public static Optional<String> graduateAdmissionYear(String question,String context){
  String text=normalized(question);
  if(ADMISSION_YEAR.matcher(text).results().map(year->year.group(1)).distinct().count()>1)return Optional.empty();
  var own=namedGraduateYear(text);
  if(own.isPresent()||context==null||!text.stripLeading().startsWith("那")
    ||!GRADUATE_TOPIC.matcher(context).find())return own;
  // A year the student states in a continuation takes precedence over the resolved history.
  var year=ADMISSION_YEAR.matcher(text);
  return year.find()?Optional.of(year.group(1)):namedGraduateYear(context);
 }

 public static List<WebSearchResult> applicableGraduateWebSources(String question,String context,List<WebSearchResult> web){
  var year=graduateAdmissionYear(question,context);
  if(year.isEmpty())return web;
  return web.stream().filter(source->{
   var titleYear=namedGraduateYear(source.title());
   if(titleYear.isPresent())return titleYear.equals(year);
   if(!source.hasOfficialBody())return false;
   String header=source.content().substring(0,Math.min(500,source.content().length()));
   return namedGraduateYear(header).equals(year);
  }).toList();
 }

 private static Optional<String> namedGraduateYear(String text){
  String value=normalized(text);
  var match=GRADUATE_YEAR_BEFORE.matcher(value);
  if(!match.find()){
   match=GRADUATE_YEAR_AFTER.matcher(value);
   if(!match.find())return Optional.empty();
  }
  int year=Integer.parseInt(match.group(1));
  return Optional.of(Integer.toString(match.group(2)==null?year:year+1));
 }

 private static String normalized(String text){return Normalizer.normalize(Objects.toString(text,""),Normalizer.Form.NFKC);}


 public static List<KnowledgeSearchResult> applicableCetSources(String q,List<KnowledgeSearchResult> local){
  return applicableCetSources(q,null,local);
 }
 public static List<KnowledgeSearchResult> applicableCetSources(String q,String context,List<KnowledgeSearchResult> local){
  var today=KnowledgeFreshness.now().toLocalDate();
  var period=PublicWebQueryPlanner.cetPeriod(q,today);
  if(period==null && context!=null && (!PublicWebQueryPlanner.isCetTimingQuestion(q) || q.stripLeading().startsWith("那")))
   period=PublicWebQueryPlanner.cetPeriod(context,today);
  return period==null?local:cetSources(period,local);
 }
 private static List<KnowledgeSearchResult> cetSources(PublicWebQueryPlanner.CetPeriod period,List<KnowledgeSearchResult> local){
  return local.stream().filter(row->period.matches(row.getTitle(),row.getContent())).toList();
 }
 public static boolean requiresLocalOnly(String q){return LOCAL_ONLY.matcher(NEGATED_ONLY.matcher(q).replaceAll("")).find();}
 public static boolean needsSupplement(String q,List<KnowledgeSearchResult> local){
  return needsSupplement(q,local,KnowledgeFreshness.now());
 }
 static boolean needsSupplement(String q,List<KnowledgeSearchResult> local,LocalDate today){
  return needsSupplement(q,local,today.atStartOfDay());
 }
 private static boolean needsSupplement(String q,List<KnowledgeSearchResult> local,java.time.LocalDateTime now){
  if(requiresLocalOnly(q))return false;
  var admissionYears = admissionYears(q, now.toLocalDate());
  if (!admissionYears.isEmpty() && UPGRADE_ADMISSION.matcher(q).find()) {
   boolean current = CURRENT.matcher(q).find();
   return admissionScopes(q, now.toLocalDate()).stream().anyMatch(scope -> needsTopicSupplement(q,
        local.stream().filter(row -> hasAdmissionScopeDetail(q, scope, row.getTitle(), row.getContent())).toList(), now, current));
  }
  var cetPeriod=PublicWebQueryPlanner.cetPeriod(q,now.toLocalDate());
  if(cetPeriod!=null) return NEGATED_ONLY.matcher(q).find()
      || needsTopicSupplement(q,cetSources(cetPeriod,local),now,cetPeriod.includes(now.toLocalDate())||CURRENT.matcher(q).find());
  var groups=TOPICS.stream().filter(g->g.stream().anyMatch(q::contains)).toList();if(groups.isEmpty())return false;
  if(NEGATED_ONLY.matcher(q).find())return true;
  boolean current=CURRENT.matcher(q).find();
  if(!current&&(PINNED.matcher(q).find()||DATED_REFERENCE.matcher(q).find()))return false;
  return groups.stream().anyMatch(group->needsTopicSupplement(q,local.stream()
    .filter(r->group.stream().anyMatch(body(r)::contains)).toList(),now,current));
 }
 private static boolean needsTopicSupplement(String q,List<KnowledgeSearchResult> relevant,java.time.LocalDateTime now,boolean current){
  LocalDate today=now.toLocalDate();
  boolean explicitHistoricalYear=YEAR.matcher(q).results().allMatch(m->Integer.parseInt(m.group(1))<today.getYear())
    && YEAR.matcher(q).find() && !current;
  boolean timeSensitive=!explicitHistoricalYear && (current || CLOCK_QUESTION.matcher(q).find() || TIMING_QUESTION.matcher(q).find()
    || CONTACT_QUESTION.matcher(q).find() || LOCATION_QUESTION.matcher(q).find()
    || q.matches("(?s).*(?:多少钱|金额|额度|什么时候|哪天|截止|期限|怎么申请|如何申请|申请条件|需要什么材料).*"));
  // A fresh unrelated notice cannot validate old opening hours or a different department's contact.
  var usable=timeSensitive?relevant.stream().filter(r->
    KnowledgeFreshness.reviewStatus(r.getReviewedAt(),r.getReviewAfter(),now)==KnowledgeFreshness.ReviewStatus.CURRENT
    && KnowledgeFreshness.businessStatus(r.getEffectiveAt(),r.getExpiresAt(),r.getReviewedAt(),now)==KnowledgeFreshness.BusinessStatus.ACTIVE
    && (r.getDocumentStatus()==null || "PUBLISHED".equals(r.getDocumentStatus()))).toList():relevant;
  String text=usable.stream().map(PublicKnowledgeCoverage::body).reduce("",(a,b)->a+"\n"+b);
  if(text.isBlank())return true;
  boolean durable=usable.stream().anyMatch(r->DURABLE_RULE.matcher(body(r)).find()
    && KnowledgeFreshness.reviewStatus(r.getReviewedAt(),r.getReviewAfter(),now)==KnowledgeFreshness.ReviewStatus.CURRENT
    && KnowledgeFreshness.businessStatus(r.getEffectiveAt(),r.getExpiresAt(),r.getReviewedAt(),now)==KnowledgeFreshness.BusinessStatus.ACTIVE);
  boolean annualWindow=YEAR_BOUND_QUESTION.matcher(q).find();
  var years=YEAR.matcher(q);while(years.find()) {
   if(!text.contains(years.group(1)) && !(Integer.parseInt(years.group(1))==today.getYear() && durable && !annualWindow))return true;
  }
  if(current){
   if(q.matches("(?s).*(?:最新|现行|还有效|有没有更新|是否更新).*"))return true;
   if(q.matches("(?s).*(?:今年|本年度|本学年|本学期|这学期|这个学期|这学年).*") && !text.contains(Integer.toString(today.getYear()))
       && (!durable || annualWindow))return true;
  }
  if(CLOCK_QUESTION.matcher(q).find()&&!CLOCK_EVIDENCE.matcher(text).find())return true;
  if(CONTACT_QUESTION.matcher(q).find()&&!CONTACT_EVIDENCE.matcher(text).find())return true;
  if(LOCATION_QUESTION.matcher(q).find()&&!LOCATION_EVIDENCE.matcher(text).find())return true;
  if(q.matches("(?s).*(?:多少钱|金额|额度).*?")&&!MONEY.matcher(text).find())return true;
  if(TIMING_QUESTION.matcher(q).find()
    &&!DATE.matcher(text).find()&&!CLOCK_EVIDENCE.matcher(text).find())return true;
  return q.matches("(?s).*(?:怎么申请|如何申请|申请条件|需要什么材料).*?")&&!text.matches("(?s).*(?:申请条件|提交|申报|办理|申请材料).*?");
 }
 private static String body(KnowledgeSearchResult r){return String.valueOf(r.getTitle())+"\n"+String.valueOf(r.getContent());}
}
