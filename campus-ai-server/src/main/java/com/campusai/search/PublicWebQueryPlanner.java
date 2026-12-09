package com.campusai.search;

import java.net.URI;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/** Public policy questions use short keywords and verified source boundaries, not chat instructions. */
public final class PublicWebQueryPlanner {
    private PublicWebQueryPlanner() {}
    static final String SCHOOL = "天津中德应用技术大学";
    private static final String DOMAIN = "tsguas.edu.cn";
    private static final Pattern OFFICIAL=Pattern.compile("官方|官网|校方|政策|管理办法|管理规定|实施细则|申请条件|申请流程|办理流程|资助标准");
    private static final Pattern STUDENT_POLICY=Pattern.compile("奖学金|奖助学金|助学金|学生资助|助学贷款|生源地贷款|学籍|转专业|校园卡|学生证|户籍|开票|学费|收费|住宿费");
    private static final Pattern AWARD = Pattern.compile("奖学金|奖助学金");
    private static final Pattern AID = Pattern.compile("助学金|学生资助|助学贷款|生源地贷款");
    private static final Pattern INTERNATIONAL_STUDENTS = Pattern.compile("留学生|来华留学|出国留学|留学奖学金|外国学生|国际学生|国际生");
    private static final Pattern NEWS=Pattern.compile("事件|新闻|争议|报道|舆情|网友|吐槽");
    private static final Pattern CAMPUS=Pattern.compile("我校|本校|学校|校内|我们大学|这所大学|图书馆|校园卡|学生证|转专业|户籍|开票|学费|收费|住宿费|宿舍|食堂|快递");
    private static final Pattern LIBRARY_LENDING_RULE = Pattern.compile(
            "借阅规则|借阅规定|借阅权限|外借|限借|续借|借\\s*(?:[0-9]{1,3}|[一二两三四五六七八九十百几]{1,4}|多少)\\s*[册本]");
    private static final Pattern LIBRARY_POLICY_TITLE = Pattern.compile(
            "借阅.{0,4}(?:规则|规定|须知|管理办法|权限)|馆藏文献.{0,12}逾期.{0,4}管理办法");
    private static final String LIBRARY_LENDING_QUERY = SCHOOL + " 图书馆 文献借阅规则";
    private static final List<String> LIBRARY_PLATFORMS = List.of("中德检索", "知网", "读秀", "百链", "IOP", "CARSI");
    private static final Pattern LIBRARY_ACCESS = Pattern.compile(
            "校外(?:访问|使用|登录|下载)|外网访问|远程访问|(?:校外|在家|离校|校园网).{0,12}(?:查|下载|打开|访问|登录)");
    private static final Pattern LIBRARY_ACCESS_CONTEXT = Pattern.compile("图书馆|校园网|校内|校外|学校|本校|我校|中德|在家|离校");
    private static final Pattern LIBRARY_DIGITAL_TOPIC = Pattern.compile("数字资源|电子资源|电子期刊|文献数据库|文献传递|图书馆服务器");
    private static final Pattern LIBRARY_UPDATE = Pattern.compile(
            "换(?:个|一条)(?:官网|官方)来源|(?:再查|查一下|查下|核对).{0,12}(?:官网|官方)|查(?:一下)?(?:官网|官方网站)|新(?:的)?(?:通知|公告)|有没有更新|还适用|恢复");
    private static final Pattern LIBRARY_UPDATE_FOLLOW_UP = Pattern.compile(
            "(?:(?:那|现在|目前|本学期|这学期|这个学期|这次)\\s*){0,3}(?:还|也)?(?:有新(?:的)?(?:通知|公告)(?:了吗|吗|没)?|有没有更新|恢复了吗)");
    private static final Pattern MONTH = Pattern.compile("(?<!\\d)(1[0-2]|0?[1-9])月");
    private static final String LIBRARY_DOMAIN = "tsg." + DOMAIN;
    private static final String ACADEMIC_DOMAIN = "jwc." + DOMAIN;
    private static final String ADMISSIONS_DOMAIN = "zs." + DOMAIN;
    private static final Pattern TRANSFER_TOPIC = Pattern.compile("转专业|转[入出]专业|专业互转|(?:申请|办理)(?:换|改)专业");
    private static final Pattern TRANSFER_NOTICE = Pattern.compile("(?:转专业.{0,14}(?:通知|公告)|(?:通知|公告).{0,14}转专业)");
    private static final Pattern TRANSFER_POLICY = Pattern.compile("转专业(?:管理)?(?:办法|规定|实施细则)");
    private static final Pattern TRANSFER_RESULTS = Pattern.compile("名单|公示|录取结果|审核结果");
    private static final Pattern TRANSFER_YEAR = Pattern.compile("(?<![\\d-])((?:20)\\d{2})(?!\\d)\\s*(?:年(?:度)?(?!级)|(?=那[次轮批]|这[次轮批]|学生转专业|转专业))");
    private static final Pattern TRANSFER_DETAIL = Pattern.compile("哪天|几号|什么时候|啥时候|开始|截止|材料|审批表|怎么交|补报|名额|签字|打印|通知|结果|通过|过没过|互转|条件");
    private static final Pattern PERSONAL_TRANSFER_RESULT = Pattern.compile(
            "(?:我|本人|室友|同学|学生).{0,20}(?:通过了[吗没]|通过没有|过没过|有没有通过|审批到哪|(?:查|看|核实|确认).{0,8}(?:个人|本人|我的|他的)?(?:审批|申请|录取)(?:结果|进度))");
    private static final Pattern TECHNICAL=Pattern.compile("java|python|vue|react|spring|javascript|typescript|sdk|\\bapi\\b|代码|编程|算法|系统设计",Pattern.CASE_INSENSITIVE);
    private static final Pattern NAMED_SCHOOL=Pattern.compile("[\\p{IsHan}]{2,20}(?:大学|学院)");
    private static final Pattern YEAR=Pattern.compile("(?<!\\d)20\\d{2}(?!\\d)");
    private static final Pattern IDENTIFIER=Pattern.compile("\\d{8,}|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern SECRET=Pattern.compile("密码|验证码|身份证|手机号|手机号码|学号|登录令牌|token",Pattern.CASE_INSENSITIVE);
    private static final Pattern PRIVATE_LIST=Pattern.compile("获奖名单|推荐名单|公示名单|评审结果|评选结果");
    private static final Pattern INCIDENT=Pattern.compile("评定问题|情况通报|事件|舆情|调查内幕");
    private static final Pattern CET = Pattern.compile("四[、，,和及]?六级|英语[四六46]级|[四六46]级\\s*(?:笔试|口试|口语|准考证)|\\bCET(?:-?SET[46]?|[46])?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CET_SET = Pattern.compile("(?<![A-Z0-9])CET\\h*-?\\h*SET[46]?(?![A-Z0-9])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CET_DETAIL = Pattern.compile("准考证|口试|口语|笔试|报名|考期|考前|考试(?:时间|日期|安排)");
    private static final Pattern CET_TIMING = Pattern.compile("开考|考期|(?:口试|口语|笔试|报名|缴费|考试|准考证).{0,12}(?:时间|日期|安排|何时|什么时候|啥时候|哪天|几号|几点|截止|开始)|准考证\\s*(?:打印|下载)|(?:打印|下载|何时|什么时候|哪天|几号).{0,10}准考证|(?:何时|什么时候|啥时候|哪天|几号).{0,6}(?:考|报名|缴费)");
    private static final Pattern CET_CAMPUS_DETAILS = Pattern.compile("报名|缴费|报考资格|耳机|试音|考场|地点|校内材料");
    private static final Pattern NATIONAL_SERVICE_EXAM = Pattern.compile(
            "国考|中央机关.{0,16}考试录用公务员|国家公务员(?:考试|考录|招录)");
    private static final String LOCAL_EXAM_NAME = "(?:省考|市考|公考)(?!区|点|场)";
    private static final Pattern TIANJIN_SERVICE_EXAM = Pattern.compile(
            "(?<!天)津考(?!区|点|场)|天津.{0,12}(?:" + LOCAL_EXAM_NAME + "|(?:考试)?录用公务员|公务员(?:考试|招考|招录))");
    private static final Pattern BEIJING_SERVICE_EXAM = Pattern.compile(
            "(?<!北)京考(?!区|点|场)|北京.{0,12}(?:" + LOCAL_EXAM_NAME + "|(?:考试)?录用公务员|公务员(?:考试|招考|招录))");
    private static final Pattern LOCAL_SERVICE_EXAM = Pattern.compile("(?:省考|市考)(?!区|点|场)|地方公务员");
    private static final Pattern COMPARISON = Pattern.compile("分别|对比|区别|各自|两场|两种|与|和|以及|还是|都");
    private static final Pattern CIVIL_DETAIL = Pattern.compile("准考证|打印|笔试|面试|成绩|查分|出分|缴费|交费|截止|报名|公告|入口|官网|职位|考点|考场|什么时候|哪天|几号|几点");
    private static final Pattern RECRUITMENT_YEAR = Pattern.compile("(?<!\\d)(20\\d{2})\\s*(?:年度|届)");
    private static final Pattern RESIDENT_INSURANCE = Pattern.compile("居民医保|居民基本医疗保险|大学生医保|学生医保|在校生医保");
    private static final Pattern CYCLE = Pattern.compile("上半年|下半年|春季|秋季|第[一二12]次");
    private static final Pattern CET_PUBLISHED_PERIOD = Pattern.compile("(?<!\\d)(20\\d{2})\\s*年?\\s*(" + CYCLE.pattern() + ")");
    private static final Pattern CET_OTHER_PERIOD = Pattern.compile("往年|历年|往届|(?:上|下)(?:一)?次|每年|通常|一般|对比");
    private static final Pattern CET_CURRENT_PERIOD = Pattern.compile("这次|本次|本轮|本周|这周|本学期|现在");
    private static final Pattern CET_FOLLOW_UP = Pattern.compile(
            "(?:那|那次|这次|本次)?(?:四级|六级)?(?:(?:口试|口语(?:考试)?|笔试)(?:准考证)?|准考证|考场|考点|座位号)"
                    + "(?:呢|(?:何时|什么时候|啥时|哪天|几号|怎么|在哪)(?:打印|打|下载|开考|考|查|看)(?:的|呢)?)?[?？。！!]*");
    private static final List<String> CET_DOMAINS = List.of(DOMAIN, "neea.edu.cn",
            OfficialWebArticleReader.CET_PROJECT_ALIAS, OfficialWebArticleReader.EXAM_SITE_ALIAS);
    private static final List<String> OTHER_SCHOOL_CET_DOMAINS = List.of("edu.cn", "gov.cn");
    private static final List<String> TIANJIN_INSURANCE_DOMAINS = List.of("tj.gov.cn", "tianjin.chinatax.gov.cn");

    public enum CivilServiceAuthority {
        NATIONAL(NATIONAL_SERVICE_EXAM, "中央机关及其直属机构", List.of("scs.gov.cn", "chinatax.gov.cn", "gov.cn")),
        TIANJIN(TIANJIN_SERVICE_EXAM, "天津市", List.of("tj.gov.cn")),
        BEIJING(BEIJING_SERVICE_EXAM, "北京市", List.of("beijing.gov.cn"));

        final Pattern topic;
        final String name;
        final List<String> domains;
        CivilServiceAuthority(Pattern topic, String name, List<String> domains) {
            this.topic = topic;
            this.name = name;
            this.domains = domains;
        }

        boolean matchesNotice(String text) {
            return topic.matcher(text).find()
                    && !text.contains("公开遴选") && !text.contains("公开选调")
                    && (text.contains("考试录用公务员") || text.contains("招考公务员") || text.contains("公务员招考"));
        }
    }

    public record Plan(String query, List<String> allowedDomains, boolean officialOnly, boolean policyOnly,
                       boolean restrictProvider, CivilServiceAuthority civilAuthority, String recruitmentYear) {
        public Plan(String query, List<String> allowedDomains, boolean officialOnly, boolean policyOnly, boolean restrictProvider) {
            this(query, allowedDomains, officialOnly, policyOnly, restrictProvider, null, null);
        }

        boolean cetExam() {
            return officialOnly && CET.matcher(query).find()
                    && (allowedDomains.equals(CET_DOMAINS) || allowedDomains.equals(OTHER_SCHOOL_CET_DOMAINS));
        }

        boolean cetTicket() {
            return cetExam() && query.contains("准考证");
        }

        boolean requiresCetNotice() {
            return cetExam() && (query.contains("准考证") || CET_TIMING.matcher(query).find());
        }

        boolean usesFixedCetIndexes() {
            return allowedDomains.equals(CET_DOMAINS) && cetPeriod() != null;
        }

        boolean requiresCampusCetNotice() {
            return usesFixedCetIndexes() && refersToCampusCet(query) && CET_CAMPUS_DETAILS.matcher(query).find();
        }

        CetPeriod cetPeriod() {
            if (!requiresCetNotice() || explicitYears(query).size() != 1
                    || CYCLE.matcher(query).results().map(match -> cetHalf(match.group())).distinct().count() != 1) return null;
            return publishedCetPeriod(query);
        }

        boolean transferNotice() {
            return restrictProvider && allowedDomains.equals(List.of(ACADEMIC_DOMAIN));
        }

        boolean upgradeAdmission() {
            return restrictProvider && allowedDomains.equals(List.of(ADMISSIONS_DOMAIN));
        }

        boolean matchesTransferYear(String title) {
            var years = transferYears(query);
            var noticeYears = transferYears(normalized(title));
            return years.isEmpty() || !noticeYears.isEmpty() && noticeYears.get(0).equals(years.get(0));
        }

        boolean acceptsTransferArchive(String url, String title) {
            return OfficialWebArticleReader.supports(url) && matchesDomain(url, ACADEMIC_DOMAIN)
                    && hasTransferTopic(title) && !TRANSFER_RESULTS.matcher(normalized(title)).find() && matchesTransferYear(title);
        }

        List<OfficialWebDestination> campusFundingEntries() {
            if (!policyOnly || !allowedDomains.contains(DOMAIN) || INTERNATIONAL_STUDENTS.matcher(query).find()
                    || PRIVATE_LIST.matcher(query).find() || INCIDENT.matcher(query).find()) return List.of();
            var entries = new ArrayList<OfficialWebDestination>(2);
            if (AWARD.matcher(query).find()) entries.add(OfficialWebDestination.STUDENT_AWARDS);
            if (AID.matcher(query).find()) entries.add(OfficialWebDestination.STUDENT_AID);
            return List.copyOf(entries);
        }

        public boolean accepts(String url,String title) {
            if(!BochaWebSearchService.safeLink(url))return false;
            if(!officialOnly)return true;
            if(allowedDomains.stream().noneMatch(domain -> matchesDomain(url, domain)))return false;
            if ((matchesDomain(url, OfficialWebArticleReader.CET_PROJECT_ALIAS)
                    || matchesDomain(url, OfficialWebArticleReader.EXAM_SITE_ALIAS))
                    && OfficialWebArticleReader.cetPublicationUrl(url).equals(url)) return false;
            if (allowedDomains.equals(List.of(LIBRARY_DOMAIN))) {
                String heading = normalized(title);
                if (query.equals(LIBRARY_LENDING_QUERY)) {
                    if (!LIBRARY_POLICY_TITLE.matcher(heading).find()) return false;
                } else if (!LIBRARY_ACCESS.matcher(heading).find() && !LIBRARY_DIGITAL_TOPIC.matcher(heading).find()
                        && libraryPlatforms(heading).isEmpty() && !heading.startsWith("通知公告")) return false;
            }
            if (transferNotice()) {
                String heading = normalized(title);
                boolean relevant = TRANSFER_NOTICE.matcher(heading).find()
                        || transferYears(query).isEmpty() && TRANSFER_POLICY.matcher(heading).find();
                return OfficialWebArticleReader.supports(url) && relevant
                        && !TRANSFER_RESULTS.matcher(heading).find() && matchesTransferYear(heading);
            }
            if (upgradeAdmission()) {
                return OfficialWebArticleReader.supports(OfficialWebArticleReader.publicationUrl(url))
                        && PublicKnowledgeCoverage.matchesUpgradeAdmission(query, title);
            }
            if (!policyOnly) return true;
            String heading = normalized(title);
            if (PRIVATE_LIST.matcher(heading).find() || INCIDENT.matcher(heading).find()) return false;
            return campusFundingEntries().isEmpty() || (!INTERNATIONAL_STUDENTS.matcher(heading).find()
                    && !matchesDomain(url, "gjzs." + DOMAIN) && !matchesDomain(url, "engjzs." + DOMAIN));
        }
    }

    static boolean matchesDomain(String url, String domain) {
        String host = URI.create(url).getHost().toLowerCase(Locale.ROOT).replaceAll("\\.$", "");
        return host.equals(domain) || host.endsWith("." + domain);
    }

    public static boolean namesAnotherSchool(String question) {
        String text = normalized(question).replace(SCHOOL, "")
                .replaceAll("大学生|大学英语|我们大学|这所大学", "");
        return NAMED_SCHOOL.matcher(text).find();
    }

    static boolean isZhongdeSource(String url) {
        return BochaWebSearchService.safeLink(url) && matchesDomain(url, DOMAIN);
    }

    public static Plan plan(String question,String currentSchool) {
        return plan(question, currentSchool, null, null);
    }

    static List<Plan> plans(String question, String currentSchool, String previousQuestion, String resolvedQuestion) {
        var civil = civilServicePlans(normalized(question), resolvedQuestion);
        if (!civil.isEmpty()) return civil;
        var transfer = transferPlans(question, currentSchool, previousQuestion, resolvedQuestion);
        return transfer.isEmpty() ? List.of(plan(question, currentSchool, previousQuestion, resolvedQuestion)) : transfer;
    }

    public static boolean hasTransferTopic(String text) {
        return TRANSFER_TOPIC.matcher(normalized(text)).find();
    }

    public static boolean asksPersonalApprovalResult(String text) {
        return PERSONAL_TRANSFER_RESULT.matcher(normalized(text)).find();
    }

    public static boolean isCivilServiceQuestion(String question) {
        String q = normalized(question);
        return !TECHNICAL.matcher(q).find() && CIVIL_DETAIL.matcher(q).find() && (LOCAL_SERVICE_EXAM.matcher(q).find()
                || Arrays.stream(CivilServiceAuthority.values()).anyMatch(authority -> authority.topic.matcher(q).find()));
    }

    public static boolean isCivilServiceComparison(String question) {
        return civilServicePlans(normalized(question), null).size() > 1;
    }

    public static List<Plan> plansForCivilService(String question, String resolvedQuestion) {
        return civilServicePlans(normalized(question), resolvedQuestion);
    }

    static boolean isCivilServiceEntryQuestion(String question) {
        String q = normalized(question);
        return (q.contains("准考证") || q.contains("打印"))
                && (q.contains("从哪") || q.contains("去哪") || q.contains("哪打印") || q.contains("哪里打印")
                    || q.contains("入口") || q.contains("官网") || q.contains("平台") || q.contains("网址"));
    }

    static Plan plan(String question, String currentSchool, String previousPublicQuestion, String resolvedFollowUp) {
        String q = normalized(question);
        if(q.isEmpty()||q.length()>500||IDENTIFIER.matcher(q).find()||SECRET.matcher(q).find())return new Plan("",List.of(),false,false,false);
        var civil = civilServicePlans(q, resolvedFollowUp);
        if (!civil.isEmpty()) return civil.get(0);
        var transfer = transferPlans(q, currentSchool, previousPublicQuestion, resolvedFollowUp);
        if (!transfer.isEmpty()) return transfer.get(0);
        boolean news=NEWS.matcher(q).find();
        boolean explicitCampus=explicitlyRefersToCampus(q);
        boolean technical=TECHNICAL.matcher(q).find()&&!explicitCampus;
        boolean campusContext=STUDENT_POLICY.matcher(q).find()||CAMPUS.matcher(q).find()
                ||q.contains(SCHOOL)||NAMED_SCHOOL.matcher(q.replace("大学生","")).find();
        boolean official=campusContext&&!technical&&(OFFICIAL.matcher(q).find()||(!news&&STUDENT_POLICY.matcher(q).find()));
        String target=q.contains(SCHOOL)||q.contains("天津中德")?SCHOOL:null;
        boolean namesNationalAuthority = q.contains("国家") || q.contains("全国") || q.contains("教育部") || q.contains("财政部");
        boolean ownCampusFunding = SCHOOL.equals(currentSchool) && !namesNationalAuthority && !news
                && (AWARD.matcher(q).find() || AID.matcher(q).find()) && !INTERNATIONAL_STUDENTS.matcher(q).find();
        if(target==null&&!technical&&currentSchool!=null&&(q.contains(currentSchool)||CAMPUS.matcher(q).find()||ownCampusFunding))target=currentSchool;
        boolean otherSchool=namesAnotherSchool(target==null?q:q.replace(target,""));
        if(otherSchool)target=null;
        if (!otherSchool && !technical && !news && (SCHOOL.equals(target) || SCHOOL.equals(currentSchool))
                && PublicKnowledgeCoverage.isDatedUpgradeAdmission(q)) {
            var years = PublicKnowledgeCoverage.admissionYears(q, LocalDate.now(ZoneId.of("Asia/Shanghai")));
            return new Plan(SCHOOL + " " + String.join(" ", years) + " 高职升本科 " + PublicKnowledgeCoverage.upgradeAdmissionSearchTerms(q),
                    List.of(ADMISSIONS_DOMAIN), true, false, true);
        }
        if (!otherSchool && !TECHNICAL.matcher(q).find() && !news && SCHOOL.equals(target)
                && LIBRARY_LENDING_RULE.matcher(q).find()
                && (q.contains("图书馆") || explicitCampus)) {
            // Public lending policy is the library's domain. Do not send a personal account or book record.
            return new Plan(LIBRARY_LENDING_QUERY, List.of(LIBRARY_DOMAIN), true, true, true);
        }
        var library = libraryDigitalPlan(q, currentSchool, null, null);
        if (library.isPresent()) return library.get();
        boolean national=target==null&&!otherSchool&&namesNationalAuthority;
        List<String> domains=!official?List.of():SCHOOL.equals(target)?List.of(DOMAIN,"gov.cn"):
                national?List.of("gov.cn"):List.of("edu.cn","gov.cn","edu","ac.uk","edu.hk","edu.tw");
        String compact=compact(q);
        if (!news && !technical) {
            if (RESIDENT_INSURANCE.matcher(q).find() && q.contains("天津")) {
                return new Plan(compact, TIANJIN_INSURANCE_DOMAINS, true, true, true);
            }
            if (CET.matcher(q).find() && (CET_DETAIL.matcher(q).find() || CET_TIMING.matcher(q).find() || OFFICIAL.matcher(q).find())) {
                var authorities = otherSchool ? OTHER_SCHOOL_CET_DOMAINS : CET_DOMAINS;
                var period = cetPeriod(q, LocalDate.now(ZoneId.of("Asia/Shanghai")));
                var scope = period != null && publishedCetPeriod(q) == null ? period.label() + " " : "";
                String search = otherSchool ? scope + compact : cetSearch(scope + q, scope + compact, refersToCampusCet(q));
                return new Plan(search, authorities, true, true, !otherSchool);
            }
            var followUp = cetFollowUp(compact, previousPublicQuestion, resolvedFollowUp);
            if (followUp != null) return followUp;
        }
        // Only the simple entrypoint request is shortened; named awards and policy facets stay intact.
        var qualifiers=new LinkedHashSet<String>();var years=YEAR.matcher(q);while(years.find())qualifiers.add(years.group());
        for(String term:List.of("最新","今年","本年度","本学年","本学期","本专科","本科","高职","专科","硕士研究生","博士研究生","研究生","硕士","博士","预科"))if(q.contains(term))qualifiers.add(term);
        String simple=compact.replace(SCHOOL,"").replaceAll("我校|本校|我们学校|学校|我们大学|\\s","");
        for(String value:qualifiers)simple=simple.replace(value,"");
        boolean entrypoint=simple.matches("的?(?:国家励志奖学金|国家奖学金|奖学金|奖助学金)的?(?:申请)?(?:政策)?的?(?:官方|官网)?(?:入口|官网|官方网站|网页)(?:在哪|在哪里|是什么|链接|地址|是哪个)?");
        if(official&&SCHOOL.equals(target)&&entrypoint) {
            String topic=q.contains("国家励志奖学金")?"国家励志奖学金":q.contains("国家奖学金")?"国家奖学金":"奖学金";
            compact=SCHOOL+" "+topic+" 申请 政策";
            if(!qualifiers.isEmpty())compact+=" "+String.join(" ",qualifiers);
        } else if(target!=null&&!compact.contains(target))compact=target+" "+compact;
        return new Plan(compact,domains,official,official&&!news,false);
    }

    public static boolean asksForLibraryAccessUpdate(String question) {
        String q = normalized(question);
        return LIBRARY_UPDATE.matcher(q).find()
                || LIBRARY_UPDATE_FOLLOW_UP.matcher(q.replaceAll("[\\p{P}]", "").strip()).matches();
    }

    static Optional<Plan> libraryDigitalPlan(String question, String school, String previous, String resolved) {
        String q = normalized(question);
        if (!schoolLibraryScope(q, school) || !publicLibraryQuestion(q)) return Optional.empty();
        boolean direct = libraryDigitalTopic(q);
        String prior = normalized(previous);
        String context = normalized(resolved);
        boolean scopedUpdate = asksForLibraryAccessUpdate(q) && LIBRARY_ACCESS.matcher(q).find();
        boolean ellipticalUpdate = LIBRARY_UPDATE_FOLLOW_UP.matcher(q.replaceAll("[\\p{P}]", "").strip()).matches()
                && libraryDigitalTopic(context) && schoolLibraryScope(context, school) && publicLibraryQuestion(context);
        boolean inherited = !direct && (scopedUpdate || ellipticalUpdate)
                && libraryDigitalTopic(prior) && schoolLibraryScope(prior, school) && publicLibraryQuestion(prior);
        if (!direct && !inherited) return Optional.empty();

        var terms = new LinkedHashSet<String>();
        terms.add(SCHOOL);
        terms.add("图书馆");
        YEAR.matcher(q).results().limit(2).map(MatchResult::group).map(year -> year + "年").forEach(terms::add);
        MONTH.matcher(q).results().limit(1).map(MatchResult::group).forEach(terms::add);
        if (inherited || LIBRARY_ACCESS.matcher(q).find()
                || LIBRARY_ACCESS_CONTEXT.matcher(q).find() && (q.contains("下载") || q.contains("校园网"))) {
            terms.add("校外访问");
            terms.add("外网访问");
        }
        terms.addAll(libraryPlatforms(q));
        if (q.contains("暂停")) terms.add("暂停");
        if (q.contains("恢复")) terms.add("恢复");
        if (q.contains("试用")) terms.add("试用");
        if (q.contains("文献传递")) terms.add("文献传递");
        if (asksForLibraryAccessUpdate(q) || q.contains("通知")) terms.add("通知");
        if (terms.size() == 2) terms.add("数字资源");
        // Model output and prior turns only qualify the topic. Provider queries contain fixed public terms.
        return Optional.of(new Plan(String.join(" ", terms), List.of(LIBRARY_DOMAIN), true, true, true));
    }

    private static boolean schoolLibraryScope(String q, String school) {
        if (!SCHOOL.equals(school) && !q.contains("天津中德") && !q.contains("中德检索")) return false;
        String rest = q.replace(SCHOOL, "").replaceAll("天津中德|大学生|我们大学|这所大学|校外读者", "");
        return !NAMED_SCHOOL.matcher(rest).find();
    }

    private static boolean publicLibraryQuestion(String question) {
        return !question.isEmpty() && question.length() <= 500 && !SECRET.matcher(question).find()
                && !IDENTIFIER.matcher(question).find() && !TECHNICAL.matcher(question).find()
                && !PublicKnowledgeCoverage.requiresLocalOnly(question);
    }

    private static boolean libraryDigitalTopic(String question) {
        if (question.contains("中德检索")) return true;
        boolean campus = LIBRARY_ACCESS_CONTEXT.matcher(question).find();
        return campus && (LIBRARY_DIGITAL_TOPIC.matcher(question).find() || !libraryPlatforms(question).isEmpty()
                || question.contains("图书馆") && LIBRARY_ACCESS.matcher(question).find());
    }

    private static List<String> libraryPlatforms(String question) {
        String upper = question.toUpperCase(Locale.ROOT);
        return LIBRARY_PLATFORMS.stream().filter(platform -> upper.contains(platform)
                || platform.equals("知网") && upper.contains("CNKI")).toList();
    }

    static List<Plan> transferPlans(String question, String school, String previous, String resolvedQuestion) {
        String q = normalized(question);
        boolean direct = hasTransferTopic(q);
        boolean followUp = !direct && hasTransferTopic(previous) && hasTransferTopic(resolvedQuestion)
                && TRANSFER_DETAIL.matcher(q).find();
        if ((!direct && !followUp) || q.length() > 500 || !isSchoolTransfer(q, school)
                || TECHNICAL.matcher(q).find() || IDENTIFIER.matcher(q).find() || SECRET.matcher(q).find()) {
            return List.of();
        }
        if (followUp && (!isSchoolTransfer(normalized(previous), school) || !isSchoolTransfer(normalized(resolvedQuestion), school))) {
            return List.of();
        }
        if (asksPersonalApprovalResult(q) || PublicKnowledgeCoverage.requiresLocalOnly(q))
            return List.of(new Plan("", List.of(ACADEMIC_DOMAIN), true, true, true));

        var years = new LinkedHashSet<>(transferYears(q));
        int currentYear = LocalDate.now(ZoneId.of("Asia/Shanghai")).getYear();
        if (q.contains("明年") || q.contains("下一年")) years.add(Integer.toString(currentYear + 1));
        if (q.contains("后年") && !q.contains("明后年")) years.add(Integer.toString(currentYear + 2));
        if (q.contains("今年") || q.contains("本年度")) years.add(Integer.toString(currentYear));
        if (q.contains("去年")) years.add(Integer.toString(currentYear - 1));
        if (years.isEmpty() && followUp) {
            // Inherit only a year actually supplied by the user on the same topic.
            var historyYears = transferYears(normalized(previous));
            if (historyYears.size() == 1) years.add(historyYears.get(0));
        }
        if (years.isEmpty() && q.matches("(?s).*(?:本学期|这学期|当前|现在|最新|来得及).*")) {
            years.add(Integer.toString(currentYear));
        }
        if (years.isEmpty()) return List.of(transferPlan(""));
        return years.stream().limit(2).map(PublicWebQueryPlanner::transferPlan).toList();
    }

    private static Plan transferPlan(String year) {
        String cycle = year.isEmpty() ? "" : year + "年 ";
        return new Plan(SCHOOL + " " + cycle + "学生转专业 工作通知", List.of(ACADEMIC_DOMAIN), true, true, true);
    }

    private static boolean isSchoolTransfer(String question, String school) {
        if (!SCHOOL.equals(school) && !question.contains("天津中德")) return false;
        String withoutCampus = question.replace(SCHOOL, "").replace("天津中德", "")
                .replaceAll("大学生|普通高校|原学院|原来学院|现所在学院|所在学院|现学院|本学院|接收学院|转[入出]学院|哪个学院|我们大学|这所大学", "");
        return !NAMED_SCHOOL.matcher(withoutCampus).find();
    }

    private static List<String> transferYears(String text) {
        return TRANSFER_YEAR.matcher(text).results().map(match -> match.group(1)).distinct().toList();
    }

    private static List<Plan> civilServicePlans(String question, String resolvedQuestion) {
        if (question.isEmpty() || question.length() > 500 || IDENTIFIER.matcher(question).find()
                || SECRET.matcher(question).find() || NEWS.matcher(question).find()
                || TECHNICAL.matcher(question).find()) return List.of();
        var authorities = Arrays.stream(CivilServiceAuthority.values())
                .filter(authority -> authority.topic.matcher(question).find()).toList();
        if (authorities.isEmpty() || authorities.size() > 1 && !COMPARISON.matcher(question).find()
                || authorities.size() == 1 && authorities.contains(CivilServiceAuthority.NATIONAL)
                    && LOCAL_SERVICE_EXAM.matcher(question).find()) return List.of();
        var years = recruitmentYears(question);
        String inheritedYear = null;
        if (years.isEmpty() && resolvedQuestion != null) {
            // Only a year attached to the same authority can be inherited. No generated text is sent to search.
            String resolved = normalized(resolvedQuestion);
            int year = LocalDate.now(ZoneId.of("Asia/Shanghai")).getYear();
            var resolvedYears = recruitmentYears(resolved);
            if (resolvedYears.size() == 1 && Math.abs(Integer.parseInt(resolvedYears.get(0)) - year) <= 3
                    && authorities.stream().allMatch(authority -> authority.topic.matcher(resolved).find())) {
                inheritedYear = resolvedYears.get(0);
            }
        }
        String period = years.size() == 1 ? years.get(0) : inheritedYear;
        return authorities.stream().map(authority -> {
            String query = authority == CivilServiceAuthority.NATIONAL
                    ? (period == null ? "" : period + " ") + authority.name + " 考试录用公务员 公告"
                    : authority.name + (period == null ? "" : period + "年度") + "考试录用公务员公告";
            if (authority == CivilServiceAuthority.NATIONAL && question.contains("准考证")) query += " 笔试准考证打印";
            if (period == null && years.size() > 1) query += " " + String.join(" ", years);
            return new Plan(query, authority.domains, true, true, true, authority, period);
        }).toList();
    }

    static List<String> recruitmentYears(String question) {
        var cycles = RECRUITMENT_YEAR.matcher(question).results().map(m -> m.group(1)).distinct().toList();
        return cycles.isEmpty() ? explicitYears(question) : cycles;
    }

    private static String cetSearch(String question, String compact, boolean campus) {
        var years = explicitYears(question);
        var cycles = CYCLE.matcher(question).results().map(MatchResult::group).distinct().toList();
        boolean simpleTicket = years.size() == 1 && cycles.size() == 1 && question.contains("准考证")
                && question.matches("(?s).*(?:何时|什么时候|哪天|几号|啥时|几点|时间|打印|下载).*")
                && !question.matches("(?s).*(?:补打|补印|丢失|忘记|没报|资格|证件|材料|报到|费用|推迟|延迟|变更|[及和与]报名).*")
                && !(campus && CET_CAMPUS_DETAILS.matcher(question).find());
        if (!simpleTicket) return compact.contains("大学英语") ? compact : "全国大学英语 " + compact;
        String exam = cetLevel(question);
        String mode = question.contains("口试") || question.contains("口语") ? " 口试"
                : question.contains("笔试") ? " 笔试" : "";
        String prefix = campus ? SCHOOL + " " : "";
        return prefix + years.get(0) + "年" + cycles.get(0) + " 全国大学英语 " + exam + mode + " 准考证 打印";
    }

    static boolean explicitlyRefersToCampus(String text) {
        return text.contains(SCHOOL) || text.contains("天津中德")
                || text.matches(".*(?:我校|本校|我们学校|校内).*?");
    }

    static boolean refersToCampusCet(String text) {
        return explicitlyRefersToCampus(text) || text.contains("中德");
    }

    static String cetAuthorityQuery(String query) {
        return query.replace(SCHOOL, "").replace("天津中德", "")
                .replaceAll("我校|本校|我们学校|校方|校内", "").replaceAll("\\s+", " ").strip();
    }

    static boolean cetNotice(String title) {
        return title != null && CET.matcher(title).find()
                && title.matches("(?s).*(?:报名|准考证|考试(?:须知|安排|时间|日期|提示)|考前|考生须知).*");
    }

    public static boolean isCetTimingQuestion(String question) {
        String q = normalized(question);
        return CET.matcher(q).find() && CET_TIMING.matcher(q).find();
    }

    static boolean isCetTopic(String question) {
        return CET.matcher(normalized(question)).find();
    }

    static CetPeriod cetPeriod(String question, LocalDate today) {
        String q = normalized(question);
        return isCetTimingQuestion(q) ? cetCycle(q, today) : null;
    }

    static boolean isCetOralTopic(String question) {
        String q = normalized(question);
        return CET_SET.matcher(q).find() || CET.matcher(q).find() && (q.contains("口试") || q.contains("口语"));
    }

    static boolean isCetWrittenTopic(String question) {
        String q = normalized(question);
        return q.contains("笔试") && CET.matcher(q).find() && !isCetOralTopic(q);
    }

    static CetPeriod cetCycle(String question, LocalDate today) {
        String q = normalized(question);
        var halves = CYCLE.matcher(q).results().map(match -> cetHalf(match.group())).distinct().toList();
        var years = explicitYears(q);
        if (halves.isEmpty()) {
            halves = MONTH.matcher(q).results()
                    .map(match -> Integer.parseInt(match.group(1)) <= 6 ? "上半年" : "下半年").distinct().toList();
        }
        if (halves.size() > 1 || years.size() > 1) return null;
        if (halves.size() == 1 && years.size() == 1) return new CetPeriod(years.get(0), halves.get(0));
        if (CET_OTHER_PERIOD.matcher(q).find()) return null;
        int offset = q.contains("前年") ? -2 : q.contains("去年") ? -1 : q.contains("明年") ? 1 : q.contains("后年") ? 2 : 0;
        String year = years.isEmpty() ? Integer.toString(today.getYear() + offset) : years.get(0);
        if (halves.size() == 1) return new CetPeriod(year, halves.get(0));
        boolean explicitlyCurrent = CET_CURRENT_PERIOD.matcher(q).find();
        if (offset != 0 || (!years.isEmpty() || q.startsWith("那")) && !explicitlyCurrent) return null;
        if (!year.equals(Integer.toString(today.getYear()))) return null;
        return new CetPeriod(year, today.getMonthValue() <= 6 ? "上半年" : "下半年");
    }

    private static String cetHalf(String text) {
        return switch (text) {
            case "上半年", "春季", "第一次", "第1次" -> "上半年";
            default -> "下半年";
        };
    }

    private static List<CetPeriod> publishedCetPeriods(String text) {
        return CET_PUBLISHED_PERIOD.matcher(normalized(text)).results()
                .map(match -> new CetPeriod(match.group(1), cetHalf(match.group(2)))).distinct().toList();
    }

    static CetPeriod publishedCetPeriod(String text) {
        var periods = publishedCetPeriods(text);
        return periods.size() == 1 ? periods.get(0) : null;
    }

    record CetPeriod(String year, String half) {
        String label() {
            return year + "年" + half;
        }

        boolean matches(String title, String content) {
            var heading = publishedCetPeriods(title);
            if (!heading.isEmpty()) return heading.size() == 1 && equals(heading.get(0));
            String text = normalized(content);
            return noticeMatchesCycle(label(), title) && equals(publishedCetPeriod(text.substring(0, Math.min(360, text.length()))));
        }

        boolean includes(LocalDate date) {
            return year.equals(Integer.toString(date.getYear()))
                    && half.equals(date.getMonthValue() <= 6 ? "上半年" : "下半年");
        }
    }

    static String cetLevel(String question) {
        if (question.contains("四六级") || question.contains("四、六级")
                || question.contains("四级") && question.contains("六级")) return "四六级";
        if (question.matches("(?is).*(?:六级|6级|CET[- ]?6|CET-SET6).*")) return "六级";
        return question.matches("(?is).*(?:四级|4级|CET[- ]?4|CET-SET4).*") ? "四级" : "四六级";
    }

    private static Plan cetFollowUp(String compact, String previousQuestion, String resolvedQuestion) {
        if (previousQuestion == null || resolvedQuestion == null || !CET_FOLLOW_UP.matcher(compact.replace(" ", "")).matches()) return null;
        String previous = normalized(previousQuestion);
        if (previous.length() > 500 || IDENTIFIER.matcher(previous).find() || SECRET.matcher(previous).find()
                || namesAnotherSchool(previous) || !CET.matcher(previous).find() || !CET.matcher(resolvedQuestion).find()) return null;
        var period = cetPeriod(previous, LocalDate.now(ZoneId.of("Asia/Shanghai")));
        if (period == null) return null;
        String facet = compact.matches(".*(?:考场|考点|座位号).*") ? "准考证 考场 座位" : compact.contains("准考证") || compact.matches(".*(?:打印|下载|啥时打)$")
                ? "准考证 打印" : cetFacet(resolvedQuestion, previous);
        if (facet == null) return null;
        String exam = cetLevel(compact);
        if (exam.equals("四六级")) exam = cetLevel(previous);
        String mode = compact.contains("笔试") ? "笔试"
                : compact.contains("口试") || compact.contains("口语") || isCetOralTopic(previous) ? "口试" : "笔试";
        String region = CetPublicSchedule.namedRegion(previous);
        String campus = !region.isEmpty() ? region + " " : previous.contains(SCHOOL) || previous.contains("天津中德") ? SCHOOL + " " : "";
        // Only the verified topic and resolved cycle leave the app.
        return new Plan(campus + period.label() + " 全国大学英语 " + exam + " " + mode + " " + facet,
                region.isEmpty() ? CET_DOMAINS : OTHER_SCHOOL_CET_DOMAINS, true, true, region.isEmpty());
    }

    private static String cetFacet(String resolved, String previous) {
        if (resolved.contains("准考证") && previous.contains("准考证")) return "准考证 打印";
        if (resolved.contains("报名") && previous.contains("报名")) return "报名";
        if (resolved.matches("(?s).*考试(?:日期|时间|安排).*") && previous.matches("(?s).*考试(?:日期|时间|安排).*")) return "考试时间";
        return null;
    }

    static List<String> explicitYears(String question) {
        return YEAR.matcher(question).results().map(MatchResult::group).distinct().toList();
    }

    static boolean noticeMatchesCycle(String question, String title) {
        if (question == null) return true;
        String requested = normalized(question), notice = normalized(title);
        var requestedYears = explicitYears(requested);
        var noticeYears = explicitYears(notice);
        if (requestedYears.size() == 1 && !noticeYears.isEmpty() && !noticeYears.contains(requestedYears.get(0))) return false;
        return !(requested.contains("上半年") && !requested.contains("下半年") && notice.contains("下半年")
                || requested.contains("下半年") && !requested.contains("上半年") && notice.contains("上半年"));
    }

    private static String normalized(String question) {
        return Normalizer.normalize(Objects.toString(question, ""), Normalizer.Form.NFKC)
                .replaceAll("[\\u200B-\\u200D\\uFEFF]", "").strip();
    }

    private static String compact(String question) {
        return question.replaceAll("(?:也请|也|请|帮我)?(?:联网|上网)(?:查询|搜索|检索|查|核对)?","")
                .replaceAll("请(?:查询|搜索|检索)|帮我查|列出链接|给我链接","")
                .replaceAll("(?:请)?给(?:出|我)?(?:学校|校方|主管部门|官方)?(?:官网|原文)(?:链接|地址)?","")
                .replaceAll("(?:不要|无需|不必)(?:推断|判断|评估)(?:任何)?个人资格","")
                .replaceAll("[，,。！？?!；;]+"," ").replaceAll("\\s+"," ").strip();
    }
}
