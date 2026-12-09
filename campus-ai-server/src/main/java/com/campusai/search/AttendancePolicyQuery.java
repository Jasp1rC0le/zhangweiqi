package com.campusai.search;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Recognizes questions about rules without taking over queries for actual attendance or approval records. */
public enum AttendancePolicyQuery {
    COURSE_ASSESSMENT, DISCIPLINE, SCHOOL_LEAVE, APP_LEAVE, APP_REMINDERS;

    private static final Pattern ABSENCE = Pattern.compile("旷课|旷了|缺课|缺了|缺勤|翘课|翘了|逃课|没(?:去|来)上课");
    private static final Pattern LEAVE = Pattern.compile("请[^,，。！？;；]{0,10}假|事假|病假|公假");
    private static final Pattern COURSE_OUTCOME = Pattern.compile("考核资格|考试资格|取消资格|禁考|补考资格|能[^,，。]{0,8}(?:考试|考(?:吗|么|了|$)|参加.{0,5}考核|补考|上考场)|[可行准]不[可以行准].{0,6}考");
    private static final Pattern DISCIPLINE_OUTCOME = Pattern.compile("处分|纪律警告|警告吗|警告么|被警告|被记过|通报批评|留校察看|开除学籍|记过吗");
    private static final Pattern LEAVE_PROCESS = Pattern.compile("谁[审批]|找谁|归谁|哪个.{0,6}批|辅导员.{0,6}批|书记.{0,6}批|怎么[办请交]|怎么.{0,5}申请|如何[办请交申]|流程|手续|请假条|要.{0,8}(?:材料|附件|证明)|能.{0,5}补请|批了以后.{0,5}[做交]");
    private static final Pattern REMINDER = Pattern.compile("提醒|预警|提示");
    private static final Pattern REMINDER_RULE = Pattern.compile("怎么算|怎么计|怎么分档|口径|规则|标准|门槛|阈值|几档|哪几档|(?:多少|几)(?:课时|学时)|(?:会|才).{0,5}(?:提醒|预警|提示)");
    private static final Pattern SCHOOL_RULE = Pattern.compile("学校.{0,12}(?:规定|要求|流程)|校规|学校里怎么|课堂行为规范|书面请假");
    private static final Pattern PRIVATE_RECORD_REQUEST = Pattern.compile(
            "名单|名册|[0-9]{7,}|[\\w.+-]+@[\\w.-]+|(?:有没有|有谁|哪些人|哪些同学|哪些学生|谁|多少人|几个人).{0,10}(?:旷课|缺课|缺勤|请假|迟到|早退)"
                    + "|(?:旷课|缺课|缺勤|请假|迟到|早退).{0,10}(?:的人|学生有谁|几个人|多少人|几名|几位)"
                    + "|(?:查|列出|汇总|统计|导出).{0,18}(?:明细|记录|名单|已获批|待审批|几节|课时数)"
                    + "|(?:我|刚才|这位|那个).{0,20}(?:旷了|缺了|请了)(?:多少|几)(?:学时|课时|节|天|次)"
                    + "|(?:我|本人).{0,28}(?:还差|离下一档|到哪一档)"
                    + "|批了[吗没]|有没有批|批下来了没|批没批|审核(?:状态|结果)|审批(?:状态|结果)|申请(?:状态|进度|结果)"
                    + "|(?:我|已经).{0,10}(?:收[到过]|触发了).{0,8}(?:提醒|通知|预警)");
    private static final Pattern QUOTED_OR_EXTERNAL = Pattern.compile("https?://|\\[(?:资料|网络)[0-9]+\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern WRITING_REQUEST = Pattern.compile("^(?:帮我|请|给我|麻烦)?(?:写|起草|拟一份|翻译|润色|生成|制作)");
    private static final Pattern COURSE_FOLLOW_UP = Pattern.compile(
            "^(?:那|那如果|如果)?(?:(?:我是)?(?:本科|高职|专科|大专)(?:学生|生)?|(?:刚好|恰好|正好|等于)?(?:三分之一|3分之一|1/3)|(?:那?我)?(?:获批请假|请过假|请了假|请假))"
                    + "(?:也算[吗么]?|算缺课吗|怎么算|还能考(?:试)?吗|呢|吗)?$");
    private static final Pattern PERSONAL_COURSE_OUTCOME = Pattern.compile(
            "^(?:(?:那|那么)[,，、]?)?(?:现在|目前)?(?:我|本人)?(?:这门课|那门课|刚才那门课|这几门课|这课)?(?:现在|目前)?(?:还|仍)?"
                    + "(?:(?:能(?:不能)?|可不可以|可以)(?:参加|去|继续参加)?(?:期末(?:考试|考核|考)|考试|考核|补考|考)"
                    + "|有(?:没有|无)?(?:考试|考核|补考)资格)(?:了吗|了|吗|么|呢)?$");
    private static final String AMOUNT = "[0-9零〇一二三四五六七八九十百两]{1,5}";
    private static final Pattern DISCIPLINE_FOLLOW_UP = Pattern.compile(
            "^(?:那(?:如果)?|如果)?(?:刚好|恰好|正好|等于)?(?:一?学[期年](?:累计)?)?" + AMOUNT + "(?:课时|学时)(?:呢|吗|怎么算|会怎样)?$");
    private static final Pattern LEAVE_FOLLOW_UP = Pattern.compile(
            "^(?:那(?:如果)?|如果)(?:请)?" + AMOUNT + "天(?:病假|事假|公假|假)?(?:呢|找谁|找谁批|谁批)?$");

    public static Optional<AttendancePolicyQuery> parse(String question) {
        String text = normalize(question);
        if (text.length() > 180 || WRITING_REQUEST.matcher(text).find() || PRIVATE_RECORD_REQUEST.matcher(text).find()
                || QUOTED_OR_EXTERNAL.matcher(text).find()) return Optional.empty();
        boolean absence = ABSENCE.matcher(text).find(), leave = LEAVE.matcher(text).find();
        if ((absence || leave) && COURSE_OUTCOME.matcher(text).find()) return Optional.of(COURSE_ASSESSMENT);
        if (absence && DISCIPLINE_OUTCOME.matcher(text).find()) return Optional.of(DISCIPLINE);
        if (absence && REMINDER.matcher(text).find() && REMINDER_RULE.matcher(text).find()) {
            return Optional.of(APP_REMINDERS);
        }
        if (leave && LEAVE_PROCESS.matcher(text).find()) {
            return Optional.of(SCHOOL_RULE.matcher(text).find() ? SCHOOL_LEAVE : APP_LEAVE);
        }
        return Optional.empty();
    }

    public static Optional<AttendancePolicyQuery> followUp(String question) {
        String text = normalize(question);
        if (COURSE_FOLLOW_UP.matcher(text).matches()) return Optional.of(COURSE_ASSESSMENT);
        if (DISCIPLINE_FOLLOW_UP.matcher(text).matches()) return Optional.of(DISCIPLINE);
        if (LEAVE_FOLLOW_UP.matcher(text).matches()) return Optional.of(APP_LEAVE);
        return Optional.empty();
    }

    public static boolean personalCourseAssessment(String question, boolean namedCourse, boolean previousCourse) {
        String text = normalize(question);
        if (text.length() > 180 || QUOTED_OR_EXTERNAL.matcher(text).find() || WRITING_REQUEST.matcher(text).find()
                || SCHOOL_RULE.matcher(text).find() || PRIVATE_RECORD_REQUEST.matcher(text).find() || !isZhongdeQuestion(text)
                || text.matches(".*(?:如果|假如|四六级|四级|六级|考研|专升本|普通话|教资|报名|准考证|座位号|留学生|同桌|室友|同学|全班|他们|她们).*"))
            return false;
        String withoutTitle = namedCourse ? text.replaceAll("《[^》]+》", "").replace("我的", "我") : text;
        return namedCourse && (COURSE_OUTCOME.matcher(text).find() || PERSONAL_COURSE_OUTCOME.matcher(withoutTitle).matches())
                || previousCourse && PERSONAL_COURSE_OUTCOME.matcher(text).matches();
    }

    public static boolean isZhongdeQuestion(String question) {
        String text = normalize(question);
        return !PublicWebQueryPlanner.namesAnotherSchool(text.replaceAll("本学院|我们学院|所在学院|各学院", ""))
                && !text.matches(".*(?:外校|其他学校|别的学校|另一所学校|教育部|全国高校|所有大学|研究生|硕士|博士).*");
    }

    private static String normalize(String question) {
        return Normalizer.normalize(question == null ? "" : question, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[\\s\\p{Z}?？!！。]+", "");
    }
}
