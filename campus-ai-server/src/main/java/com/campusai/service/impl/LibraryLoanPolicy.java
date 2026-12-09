package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.PublicWebQueryPlanner;
import com.campusai.search.model.WebSearchResult;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Answers paper-book lending questions from the reviewed policy, with the reader's role kept across turns. */
final class LibraryLoanPolicy {
    static final String SOURCE = "https://tsg.tsguas.edu.cn/info/4253/2205.htm";
    static final String SEARCH = "图书馆 文献借阅规则 在校学生 教职工 外聘教师 续借";
    private static final WebSearchResult RULE_PAGE = new WebSearchResult("图书馆文献借阅规则", SOURCE, "", "",
            WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    private static final WebSearchResult CONTACT = new WebSearchResult("图书馆联系方式",
            "https://tsg.tsguas.edu.cn/dzfw1/lxwm.htm", "", "", WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    private static final Pattern CAMPUS = Pattern.compile("图书馆|(?:本校|我校|我们学校|咱们学校|天津中德|中德).{0,18}(?:借书|借阅|外借|续借|借.{0,8}(?:本书|册书))");
    private static final Pattern OTHER_TOPIC = Pattern.compile("外校图书馆|其他学校|别的学校|市图书馆|区图书馆|馆际互借|电子书|数字资源|数据库|"
            + "文献传递|借阅系统设计|写代码|推荐书|找一本|有没有这本书|荐购|座位|开馆|闭馆|开门|关门|营业时间|哪层|几楼|放假|往年|以前|"
            + "借钱|借款|贷款|租借|充电宝|翻译");
    private static final Pattern FEES = Pattern.compile("罚款|逾期|超期|欠费|滞纳金|收费|费用|赔偿|丢书|解冻|冻结");
    private static final Pattern PRIVATE = Pattern.compile(
            "(?:我的|本人)(?:个人)?(?:图书馆)?(?:借阅记录|借书记录|借阅明细|借阅余额|应还日期|还书记录|借书欠费|借阅欠费|借阅账户)"
                    + "|我(?:(?:现在|目前|已经|一共)?借了(?:几|多少|哪几|哪些)|还(?:能|可以)借(?:几|多少))"
                    + "|我(?:借的|这)本.{0,22}(?:什么时候还|几号还|哪天还|何时到期|还了没|续借成功|有没有人预约)"
                    + "|我.{0,10}(?:借的书|的借阅|的图书馆账户).{0,18}(?:到期|应还|还了没|续借成功|欠费|还剩)");
    private static final String GUEST = "外聘(?:教师|老师)|外来(?:进修|培训)(?:人员|教师|老师)?";
    private static final String STAFF = "(?:在校|本校)?(?:教职员工|教职工|老师|教师)";
    private static final String STUDENT = "(?:在校|本校)?(?:大学生|学生|同学|本科生|专科生|高职生|研究生)";
    private static final Pattern GUEST_ROLE = Pattern.compile(GUEST);
    private static final Pattern STAFF_ROLE = Pattern.compile(STAFF);
    private static final Pattern STUDENT_ROLE = Pattern.compile(STUDENT);
    private static final Pattern ROLE_ONLY = Pattern.compile("^(?:那|那么|如果是|那如果是|换成|那换成)?(?:是)?(?:" + GUEST + "|" + STAFF + "|" + STUDENT + ")(?:呢|吗|怎么样)?$");
    private static final Pattern FOLLOW_UP = Pattern.compile("^(?:那|那么|还有|另外|请问|可是|借|续借|续期|外借|馆内|如果|有人预约|无人预约|没有人预约|"
            + "怎么续|如何续|多久|能借|最多借|一次能借|可以借|借多久|从哪天算|几天|能拿|我).*");
    private static final Pattern LIMIT = Pattern.compile("限借|借阅额度|借阅上限|借阅权限|借.{0,10}(?:几[本册]|多少[本册]|[0-9]{1,3}[本册])|(?:几|多少)(?:本|册).{0,4}(?:能|可)?外借");
    private static final Pattern PERIOD = Pattern.compile("借期|借阅期限|借阅时长|借多久|借多长|借多少天|借几天|能借.{0,4}多久");
    private static final Pattern RENEW = Pattern.compile("续(?:借|期|几次|多久|吗)|怎么续|如何续|预约.{0,12}(?:能|可|再|还|能不能)?续|(?:应还|还书).{0,4}日.{0,12}(?:延长|起算|开始算)");
    private static final Pattern RESERVED = Pattern.compile("(?<!没)(?<!没有)有人预约|已有预约|被(?:别人|他人|其他读者)?预约");
    private static final Pattern RENEW_CHANNEL = Pattern.compile("怎么续|如何续|在哪.{0,4}续|哪里.{0,4}续|预约支持|线上|网上|微信|续借.{0,6}(?:入口|办理)");
    private static final Pattern READING = Pattern.compile("取阅|馆内.{0,10}(?:几[本册]|多少[本册]|拿|限|看书)");
    private static final Pattern LIMIT_COMPARISON = Pattern.compile("(?:5[本册].{0,8}(?:10|20)[本册]|(?:10|20)[本册].{0,8}5[本册])");
    private static final Pattern CHECKOUT = Pattern.compile("(?:怎么|如何|怎样|在哪|哪里).{0,6}(?:借书|外借|借图书)|借书.{0,10}(?:去哪里|去哪|怎么办|一卡通)");
    private static final Pattern POLICY = Pattern.compile("借阅规则|借阅规定|借阅政策|借阅办法|能外借|可以外借|能不能借|可以借书|能否借阅|只能馆内");

    private static final String ROLE_TERMS = "每人最多外借([1-9][0-9]{0,2})册，借期([1-9][0-9]{0,2})天。"
            + "图书无人预约可续借(一次|两次|[1-9]次)，从原应还日延长([1-9][0-9]{0,2})天。";
    private static final Pattern STAFF_TERMS = Pattern.compile("在校教职工" + ROLE_TERMS);
    private static final Pattern STUDENT_TERMS = Pattern.compile("在校学生" + ROLE_TERMS);
    private static final Pattern READING_LIMIT = Pattern.compile("馆内一次可取阅([1-9][0-9]{0,2})册");
    private static final Pattern ORIGINAL = Pattern.compile(
            "官网借阅规则原图[^\\r\\n]{0,35}(https://tsg\\.tsguas\\.edu\\.cn/__local/[a-zA-Z0-9/_-]+\\.(?:jpg|jpeg|png|webp))(?=[\\s。]|$)");

    private LibraryLoanPolicy() {}

    private enum Reader { ALL, STUDENT, STAFF, GUEST }
    private enum Topic { LIMIT, PERIOD, RENEW, RESERVED, RENEW_CHANNEL, READING, CHECKOUT, PERSONAL }

    static Question match(String question, List<AiMessage> history) {
        String text = normalize(question);
        var direct = readQuestion(text, null);
        if (direct != null || !isFollowUp(text)) return direct;
        Question context = null;
        for (var message : history) {
            if ("user".equals(message.getRole())) context = readQuestion(normalize(message.getContent()), context);
        }
        return readQuestion(text, context);
    }

    static boolean asksPersonalRecord(String question) {
        String text = normalize(question);
        return CAMPUS.matcher(text).find() && PRIVATE.matcher(text).find() && !PublicWebQueryPlanner.namesAnotherSchool(text);
    }

    private static String normalize(String text) {
        return Normalizer.normalize(Objects.toString(text, ""), Normalizer.Form.NFKC)
                .replaceAll("[\\s，,。！？?!]+", "");
    }

    private static boolean isFollowUp(String text) {
        return text.length() <= 300 && (FOLLOW_UP.matcher(text).matches() || ROLE_ONLY.matcher(text).matches());
    }

    private static Question readQuestion(String text, Question previous) {
        if (text.length() > 300 || OTHER_TOPIC.matcher(text).find() || PublicWebQueryPlanner.namesAnotherSchool(text)) return null;
        boolean explicit = CAMPUS.matcher(text).find();
        if (!explicit && (previous == null || !isFollowUp(text))) return null;
        if (PRIVATE.matcher(text).find()) return new Question(Reader.ALL, EnumSet.of(Topic.PERSONAL));
        if (FEES.matcher(text).find()) return null;

        var topics = EnumSet.noneOf(Topic.class);
        if (LIMIT.matcher(text).find()) topics.add(Topic.LIMIT);
        if (PERIOD.matcher(text).find()) topics.add(Topic.PERIOD);
        if (RENEW.matcher(text).find()) {
            topics.add(Topic.RENEW);
            if (RESERVED.matcher(text).find()) topics.add(Topic.RESERVED);
            if (RENEW_CHANNEL.matcher(text).find()) topics.add(Topic.RENEW_CHANNEL);
        }
        if (READING.matcher(text).find()) topics.add(Topic.READING);
        if (LIMIT_COMPARISON.matcher(text).find()) topics.addAll(EnumSet.of(Topic.LIMIT, Topic.READING));
        if (CHECKOUT.matcher(text).find()) topics.add(Topic.CHECKOUT);
        if (topics.isEmpty() && POLICY.matcher(text).find()) topics.addAll(EnumSet.of(Topic.LIMIT, Topic.PERIOD, Topic.RENEW));
        Reader reader = reader(text);
        if (topics.isEmpty() && previous != null && !previous.personal()) {
            if (ROLE_ONLY.matcher(text).matches()) {
                topics.addAll(previous.topics);
                topics.remove(Topic.RESERVED);
            }
            else if (text.matches("^(?:那)?(?:多久|几天|多少天)(?:呢|吗)?$"))
                topics.add(previous.topics.contains(Topic.RENEW) && !previous.topics.contains(Topic.PERIOD) ? Topic.RENEW : Topic.PERIOD);
        }
        if (topics.isEmpty()) return null;
        return new Question(reader != null ? reader : !explicit && previous != null ? previous.reader : Reader.ALL, topics);
    }

    private static Reader reader(String text) {
        boolean guest = GUEST_ROLE.matcher(text).find();
        boolean staff = STAFF_ROLE.matcher(GUEST_ROLE.matcher(text).replaceAll("")).find();
        boolean student = STUDENT_ROLE.matcher(text).find();
        if (staff && student || guest && (staff || student)) return Reader.ALL;
        return guest ? Reader.GUEST : staff ? Reader.STAFF : student ? Reader.STUDENT : null;
    }

    record Question(Reader reader, EnumSet<Topic> topics) {
        boolean personal() { return topics.contains(Topic.PERSONAL); }

        CampusSourcesReply answer(List<KnowledgeSearchResult> candidates) {
            if (personal()) return CampusSourcesReply.noticeHandoff(
                    "个人在借册数、应还日期和续借结果需要查本人借阅账户。可带本人校园一卡通到 B 座图书馆流通服务台核对。",
                    List.of(), List.of(CONTACT));
            var source = candidates.stream().filter(candidate -> SOURCE.equals(candidate.getSourceUrl()))
                    .filter(CampusSourcesReply::canCite).filter(CampusSourcesReply::hasPublishedBody)
                    .filter(CampusSourcesReply::isCurrentlyReviewed)
                    .max(Comparator.comparing(KnowledgeSearchResult::getReviewedAt)).orElse(null);
            var answer = source == null ? null : describe(source.getContent());
            if (answer == null) return CampusSourcesReply.noticeHandoff(
                    "这次暂未核对到能确认所问条款的馆方资料。可以查看馆方规则或联系图书馆服务台。", List.of(), List.of(RULE_PAGE, CONTACT));
            var image = ORIGINAL.matcher(source.getContent());
            if (!image.find()) return CampusSourcesReply.noticeHandoff(answer, List.of(source), List.of());
            var original = new WebSearchResult("馆方借阅规则原图", image.group(1), "", "", WebSearchResult.Evidence.OFFICIAL_ATTACHMENT_INDEX);
            return CampusSourcesReply.sourcesOnlyReply(answer + " [资料1]\n\n馆方规则原图 [网络1]", List.of(source), List.of(original));
        }

        private String describe(String content) {
            var paragraphs = new ArrayList<String>();
            if (topics.contains(Topic.RESERVED) && reader != Reader.GUEST) paragraphs.add("已有预约的图书无法续借。");
            if (topics.contains(Topic.LIMIT) || topics.contains(Topic.PERIOD) || topics.contains(Topic.RENEW)) {
                if ((reader == Reader.ALL || reader == Reader.STUDENT) && !addTerms(paragraphs, "在校学生", STUDENT_TERMS, content)) return null;
                if ((reader == Reader.ALL || reader == Reader.STAFF) && !addTerms(paragraphs, "在校教职工", STAFF_TERMS, content)) return null;
                if (reader == Reader.ALL || reader == Reader.GUEST) {
                    if (!content.contains("外聘教师及外来进修人员只可在馆内阅览")) return null;
                    paragraphs.add("外聘教师和外来进修人员仅限馆内阅览。");
                }
            }
            if (topics.contains(Topic.READING) || topics.contains(Topic.LIMIT)) {
                var reading = READING_LIMIT.matcher(content);
                if (!reading.find()) return null;
                paragraphs.add("馆内单次取阅上限为 " + reading.group(1) + " 册。");
            }
            if (topics.contains(Topic.CHECKOUT) && reader != Reader.GUEST) {
                if (!content.contains("本人校园一卡通到相应楼层服务台借书")) return null;
                paragraphs.add("办外借时，带已开通借阅权限的本人校园一卡通，到图书所在楼层的流通服务台办理。");
            }
            if (topics.contains(Topic.RENEW_CHANNEL) && reader != Reader.GUEST) {
                paragraphs.add("线上续借入口和单本书的预约状态可向 B 座图书馆流通服务台核对。");
            }
            if (paragraphs.isEmpty() && reader == Reader.GUEST && content.contains("外聘教师及外来进修人员只可在馆内阅览"))
                paragraphs.add("外聘教师和外来进修人员限馆内阅览。");
            return paragraphs.isEmpty() ? null : String.join("\n\n", paragraphs);
        }

        private boolean addTerms(List<String> paragraphs, String label, Pattern pattern, String content) {
            var rule = pattern.matcher(content);
            if (!rule.find()) return false;
            var details = new ArrayList<String>();
            if (topics.contains(Topic.LIMIT)) details.add("最多外借 " + rule.group(1) + " 册");
            if (topics.contains(Topic.PERIOD)) details.add("借期 " + rule.group(2) + " 天");
            if (topics.contains(Topic.RENEW)) {
                details.add("可在图书无人预约时续借" + rule.group(3) + "，从原应还日起延长 " + rule.group(4) + " 天");
            }
            paragraphs.add(label + String.join("，", details) + "。");
            return true;
        }
    }
}
