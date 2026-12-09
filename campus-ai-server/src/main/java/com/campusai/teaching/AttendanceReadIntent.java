package com.campusai.teaching;

import com.campusai.search.PublicKnowledgeCoverage;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** A bounded plan for common reads. Unknown words may be names, so they never broaden a local query. */
final class AttendanceReadIntent {
    private static final Pattern OWN = Pattern.compile(
            "(?:我(?:的|本人(?:的)?|自己(?:的)?|个人(?:的)?)?"
                    + "|^(?:那|请问)?(?:请|麻烦)?(?:帮我|给我|我想|想)?"
                    + "(?:查询|查(?:一下|下|查)?|看(?:一下|下|看)?|核对)?本人(?:的)?)"
                    + "(?:哪(?:一)?门课)?(?:有没有|是否有|有)?"
                    + "(?:考勤|出勤|旷了|翘了|逃了|没去上课|迟到|缺了|缺勤|缺课|旷课|早退|请的假|请假)");
    private static final Pattern TEACHER = Pattern.compile("我(?:的任课|任教(?:的)?|教的|教这|带的课|上课的班|授课(?:的)?|所教|所授|的课(?:上|里|中)?(?:有人|有谁|有没有人|谁))");
    private static final Pattern COUNSELOR = Pattern.compile("我(?:带的班|所带(?:的)?班|(?:负责|管理|分管)(?:的)?班)");
    private static final Pattern COLLEGE = Pattern.compile("我(?:们(?:的)?|所|(?:负责|管理|分管)(?:的)?)学院|全院|整个学院");
    private static final Pattern SCHOOL = Pattern.compile("全校|整个学校|全学校");
    private static final Pattern COURSE = Pattern.compile("《([^《》]{1,100})》");
    private static final Pattern NUMBER = Pattern.compile("学号[:：]?([A-Za-z0-9][A-Za-z0-9-]{1,31})");
    private static final Pattern COLLOQUIAL = Pattern.compile("旷了|翘[了课]|逃[了课]|没来上课|没去上课|没到课|晚到|提前走|没签到|请的假|批了没|批没批|批了吗");
    private static final Pattern LEAVE = Pattern.compile("请假|请的假|病假|事假|公假|销假");
    private static final Pattern PENDING = Pattern.compile("待审批|待审核|待批|还没批|没批的|没审|未审批");
    private static final Pattern APPROVED = Pattern.compile("已(?:经)?(?:获批|批准|通过|批了)|获批|批下来(?:的|了)?");
    private static final Pattern REJECTED = Pattern.compile("被驳回|已驳回|被拒了");
    private static final Pattern REVIEW_STATE = Pattern.compile("批了没|批了吗|批没批|批准了吗|是否批准|通过了吗|审批状态|审批结果|审核结果|申请记录|"
        +PENDING.pattern()+"|"+APPROVED.pattern()+"|"+REJECTED.pattern());
    private static final Pattern RANKING = Pattern.compile("最多|最少|最高|最低|排名|排行|从高到低|从低到高|从多到少|从少到多|降序|升序|前(?:[0-9]{1,2}|[一二两三四五六七八九十]{1,3})(?:名|个|位)");
    private static final Pattern TOP = Pattern.compile("前([0-9]{1,2}|[一二两三四五六七八九十]{1,3})(?:名|个|位)");
    private static final Pattern STUDENT_DETAIL_FOLLOWUP = Pattern.compile("^(?:那|再看)?(?:(?:他们|她们|这些人|那些人|这几个人|这几个学生|这些学生|那些学生)(?:都是谁|是谁|都有谁|的?(?:名字|姓名|名单))|(?:具体)?(?:是)?哪些(?:学生|同学|人))(?:呢|吗)?$");
    private static final Pattern METRIC_FOLLOWUP = Pattern.compile("^(?:那)?(?:旷课|缺勤|缺课|迟到|早退|请假|病假|事假|公假|按时|未点名|待点名)(?:的)?(?:呢|怎么样)$");
    private static final Pattern BROAD_SCOPE = Pattern.compile("全院|整个学院|全部班级|所有班级|全校|整个学校");
    private static final Pattern SUMMARY = Pattern.compile("考勤|出勤|到课|点名|签到");
    private static final Pattern ATTENDANCE_RATE = Pattern.compile("旷课率|缺勤率|缺席率");
    private static final Pattern ABSENT = Pattern.compile("旷课|旷了|缺勤|缺课|缺席|缺了|翘课|翘了|逃课|逃了|没来(?:上课)?|没去上课|没到课|没到|未到课");
    private static final Pattern LATE = Pattern.compile("迟到|晚到|迟了");
    private static final Pattern EARLY = Pattern.compile("早退|提前走");
    private static final Pattern UNMARKED = Pattern.compile("还没点名|未点名|没点名|未登记|待点名|没签到|没签名");
    private static final Pattern ON_TIME = Pattern.compile("按时|准时|全勤");
    private static final Pattern CALENDAR = Pattern.compile("课表|课程表|课程安排|教学安排|(?:有|上|教|授)(?:什么|哪些|啥)课(?:程)?|(?:上|教)啥(?=$|呢|吗)|上课时间|教室|在哪上课|上了几节课|有几节课");
    private static final Pattern DIRECTORY = Pattern.compile("人数|多少人(?!次)|几位|几名|几个人|几人(?!次)|名单|名册|课程目录|任课档案|教师档案|有哪些(?:学生|老师|教师|课程|班级)");
    private static final Pattern PROTECTED_DIRECTORY = Pattern.compile("(?:学生|教师|老师|任课|班级)的?(?:名单|名册|档案|记录)");
    private static final Pattern PERSONAL_CALENDAR = Pattern.compile(
            "我的(?:课表|课程表|课程安排)|本人(?:的)?(?:课表|课程表)|(?:今天|明天|后天|昨天)(?:还有|有没有|有)课"
                    + "|我(?:今天|明天|后天|昨天|本周|这周)?(?:上什么课|上啥课|有哪些课)|下一节课");
    private static final Pattern PUBLIC_PLACE = Pattern.compile("校医务室|校医院|耕读天地|校车|校园网|快递点");
    private static final Pattern PUBLIC_NOTICE = Pattern.compile(
            "(?:学校|校方|本校|教务处|后勤(?:基建|管理)?处)[^，,；;]{0,20}(?:通知|公告|须知)"
                    + "|(?:这|那|上述)(?:份|条|个)(?:官网)?(?:通知|公告|须知)");
    private static final Pattern PUBLIC_DETAIL = Pattern.compile(
            "几点|几号|几天|几次|几本|哪天|哪里|哪儿|在哪|去哪|什么时间|什么时候|何时|多久|多少|怎么|怎么办|"
                    + "开门|关门|开放|闭馆|发布|公布|规定|要求|条件|流程|电话|地址|入口|链接");
    private static final Pattern PERSONAL_OR_ACTION = Pattern.compile(
            "我的|本人|我室友|我同桌|我同学|我们班|本班|全班|隔壁班|我负责的|给我查我|帮我查我|"
                    + "第[0-9一二三四五六七八九十两]+节|这节课|下节课|"
                    + "打卡|学号|身份证|手机号|密码|验证码|报名状态|参保状态|缴费记录|预约记录|"
                    + "查(?:个人|我的|本人)记录|(?:替我|代我|帮我)(?:提交|申请|缴费|预约|报修)");
    private static final Pattern METRIC_SLOTS = Pattern.compile(
        "我(?:自己|本人|个人)?|自己|本人|我的|我教的|我带的|我任教的|我负责的|我管理的|我分管的|我所教的"
        + "|最近一个学期|最近的学期|最近学期|上一个学期|上学期|本学期|这学期|这个学期|当前学期|整个学期|学期"
        + "|今天|明天|后天|昨天|前天|今儿|明儿|上礼拜|这礼拜|下礼拜|上星期|这星期|下星期|今天|昨日|今日|本周|这周|上周|下周|本月|上个月|上月|下月|这个月"
        + "|(?:20\\d{2}年)?\\d{1,2}月(?:\\d{1,2}[日号]?)?|20\\d{2}[-/]\\d{1,2}[-/]\\d{1,2}|周[一二三四五六日天]"
        + "|一共|总共|总计|累计|目前|最近|这段时间|过去|截至|到现在|本次|这次|这节课|这一节课|这门课|那门课"
        + "|你能|麻烦|帮我|能不能|能否|请问|给我|看看|看一下|看下|查一下|查下|查查|查询|查|看|一下|说说|告诉|列出来|列出|列一下|汇总|统计|整理|算一下"
        + "|多少人次|几人次|多少次|多少课时|多少学时|多少节|多少堂|多少人|多少|几个人|几人|几节课|几节|几次|几门|几个|几位|哪几节|哪几次"
        + "|全部班级|所有班级|每个班级|每个班|每一班|每班|各班级|各班|哪个班级|哪个班|哪班|班级|班上|班里|班|全班|我们班|本班"
        + "|每个学生|学生|同学|名单|人员|哪些人|哪些|谁|人数|人次|个|人|位"
        + "|每位教师|每位老师|各位老师|各教师|各老师|哪位教师|哪位老师|任课教师|任课老师|教师|老师"
        + "|每门课程|每门课|各门课|哪门课|哪一门课|课次|课程|上课|课|教学班|学院|全院|整个学院|全校|整个学校|本校"
        + "|分别|明细|记录|情况|结果|趋势|变化|每天|每日|对比|比较|放一起|并排|并列|排一下|排|排序|按|分|第一"
        + "|课时|学时|以上|及以上|达到|至少|超过|大于|多于|不低于|不少于|总课时|计划课时|满"
        + "|时|到|至|的是|的|了|都|有没有|有|是否|过|并且|且|和|以及|与|或|或者|还|也|呢|吗|啊|呀|那|再|只|换成|换到|换|改查|名");

    private AttendanceReadIntent() {}

    record Preferences(List<String> metrics, boolean ranked, boolean ascending, int limit, boolean people) {
        boolean combined() { return metrics.size() > 1; }
    }

    static String withoutTitles(String question) {
        return COURSE.matcher(question).replaceAll("");
    }

    /** A complete public service or notice question can use the ordinary campus answer path directly. */
    static boolean explicitPublicQuestion(String question) {
        if (question.length() > 500 || COURSE.matcher(question).find() || mentionsProtectedRecords(question)
                || REVIEW_STATE.matcher(question).find() || PERSONAL_OR_ACTION.matcher(question).find()) return false;
        return PUBLIC_DETAIL.matcher(question).find() && (PublicKnowledgeCoverage.isPublicStudentTopic(question)
                || PUBLIC_PLACE.matcher(question).find() || PUBLIC_NOTICE.matcher(question).find());
    }

    static boolean mentionsProtectedRecords(String text) {
        return CALENDAR.matcher(text).find() || mentionsPersonalCalendar(text) || mentionsNonCalendarRecords(text);
    }

    static boolean mentionsNonCalendarRecords(String text) {
        return SUMMARY.matcher(text).find() || LEAVE.matcher(text).find()
            || ABSENT.matcher(text).find() || LATE.matcher(text).find() || EARLY.matcher(text).find()
            || UNMARKED.matcher(text).find() || NUMBER.matcher(text).find()
            || PROTECTED_DIRECTORY.matcher(text).find()
            || DIRECTORY.matcher(text).find() && !explicitView(text).equals("AUTO");
    }

    static boolean mentionsPersonalCalendar(String text) {
        return explicitView(text).equals("AUTO") && PERSONAL_CALENDAR.matcher(text).find();
    }

    static String explicitView(String question) {
        question = AttendanceReadPeriod.withoutDates(withoutTitles(question));
        if (SCHOOL.matcher(question).find()) return "ADMIN";
        if (TEACHER.matcher(question).find()) return "TEACHER";
        if (COUNSELOR.matcher(question).find()) return "COUNSELOR";
        if (COLLEGE.matcher(question).find()) return "SECRETARY";
        return OWN.matcher(question).find() ? "STUDENT" : "AUTO";
    }

    static boolean preferLocal(String question, AttendanceAnswerService.Query previous, Preferences preferences) {
        return COLLOQUIAL.matcher(question).find() || !explicitView(question).equals("AUTO")
            || preferences.ranked() || preferences.combined() || COURSE.matcher(question).find()
            || NUMBER.matcher(question).find() || preferences.people() || isFollowup(question, previous)
            || question.matches(".*(?:按|分)(?:班级|班|学生|人|任课教师|教师|老师|课程|课次|天).*");
    }

    static Preferences preferences(String question) {
        question = withoutTitles(question);
        var fields = new ArrayList<String>();
        var rate = ATTENDANCE_RATE.matcher(question);
        if (rate.find()) fields.add("ABSENCE_RATE");
        if (ABSENT.matcher(rate.replaceAll("")).find()) fields.add("ABSENT");
        if (LATE.matcher(question).find()) fields.add("LATE");
        if (EARLY.matcher(question).find()) fields.add("EARLY_LEAVE");
        if (LEAVE.matcher(question).find() && !REVIEW_STATE.matcher(question).find()) fields.add("EXCUSED");
        if (UNMARKED.matcher(question).find()) fields.add("UNKNOWN");
        if (ON_TIME.matcher(question).find()) fields.add("ON_TIME");
        boolean ascending = question.matches(".*(?:最少|最低|从少到多|从低到高|升序).*");
        var top = TOP.matcher(question);
        int limit = top.find() ? Math.max(1, Math.min(20, AttendanceAbsenceIntent.number(top.group(1)))) : 20;
        boolean people = !question.contains("人次") && question.matches(".*(?:多少|几)(?:个|名|位)?(?:人|学生|同学).*");
        return new Preferences(List.copyOf(fields), RANKING.matcher(question).find(), ascending, limit, people);
    }

    static boolean isFollowup(String question, AttendanceAnswerService.Query previous) {
        return previous != null && (question.matches("^(?:那|再|换|改查|也|分别|按|分|只看|具体|前[0-9一二三四五六七八九十]+).*")
            || AttendanceReadPeriod.isDateChoice(question) || STUDENT_DETAIL_FOLLOWUP.matcher(question).matches()
            || METRIC_FOLLOWUP.matcher(question).matches() || subjectFollowup(question,previous));
    }

    static boolean subjectFollowup(String question, AttendanceAnswerService.Query previous) {
        return previous != null && (question.matches("^(?:那)?(?:换(?:成|到)?|只看|改查|再查)(?:学号[:：]?)?[\\p{IsHan}A-Za-z0-9·()\\-]{2,30}(?:呢|怎么样)?$")
            || question.matches("^(?:那)?[\\p{IsHan}A-Za-z0-9·()\\-]{1,24}(?:老师|同学|教师|学生|班)(?:呢|怎么样)$")
            || question.matches("^(?:那)?[\\p{IsHan}]{2,4}呢$"));
    }

    static boolean leaveRecords(String records) { return records.equals("LEAVE_REQUESTS") || records.equals("LEAVE_CANCEL_REQUESTS"); }

    static boolean continuesPrior(String question, AttendanceAnswerService.Query previous) {
        return isFollowup(question, previous) || previous != null && leaveRecords(previous.records())
                && REVIEW_STATE.matcher(question.replaceFirst("^现在","").replaceFirst("呢$","")).matches();
    }

    static AttendanceAnswerService.Query local(String question, AttendanceAnswerService.Query previous,
                                              boolean statistics, boolean absenceQuery, Preferences preferences) {
        String view = explicitView(question);
        boolean followup = continuesPrior(question, previous);
        boolean inherit = followup && (view.equals("AUTO") || previous.view().equals(view));
        // Broaden only conversational filters. StatisticsScope and role grants are
        // independently enforced by the reader and cannot be removed by a phrase.
        boolean inheritSubjects = inherit && !BROAD_SCOPE.matcher(withoutTitles(question)).find();
        if (inherit && STUDENT_DETAIL_FOLLOWUP.matcher(question).matches()) question = "哪些学生";
        String course = anchoredCourse(question), student = anchoredNumber(question);
        String residue = COURSE.matcher(question).replaceAll("");
        residue = NUMBER.matcher(residue).replaceAll("");
        residue = AttendanceReadPeriod.withoutDates(residue);
        if (absenceQuery) residue = AttendanceAbsenceIntent.withoutRatio(residue);
        for (var slots : List.of(OWN, TEACHER, COUNSELOR, COLLEGE, SCHOOL, REVIEW_STATE, ATTENDANCE_RATE, ABSENT,
                                LATE, EARLY, UNMARKED, ON_TIME, LEAVE, CALENDAR, DIRECTORY, RANKING, SUMMARY))
            residue = slots.matcher(residue).replaceAll("");
        residue = METRIC_SLOTS.matcher(residue).replaceAll("").replaceAll("[0-9一二两三四五六七八九十百零/⁄.,，、:：()（）≥><=~—–-]", "");
        if (!residue.isBlank() || course == null) return null;
        if (inherit && view.equals("AUTO")) view = previous.view();
        String group = grouping(question);
        String metric = preferences.metrics().isEmpty() ? inherit ? previous.metric() : "ALL" : preferences.metrics().get(0);
        if (preferences.combined()) metric = sortMetric(question, metric);
        boolean leave = LEAVE.matcher(question).find() || inherit && (leaveRecords(previous.records()) || "LEAVE_HOURS_REPORT".equals(previous.records())) && preferences.metrics().isEmpty();
        boolean reviewState = REVIEW_STATE.matcher(question).find();
        boolean calendar = CALENDAR.matcher(question).find() && !leave && preferences.metrics().isEmpty() && !SUMMARY.matcher(question).find();
        boolean directory = DIRECTORY.matcher(question).find() && !leave && preferences.metrics().isEmpty() && !SUMMARY.matcher(question).find();
        String records = absenceQuery ? "ATTENDANCE" : calendar ? "CALENDAR" : directory ? "DIRECTORY" :
            leave && (reviewState || !statistics && !preferences.combined() && !SUMMARY.matcher(question).find())
                ? "LEAVE_REQUESTS" : inherit && preferences.metrics().isEmpty() ? previous.records() : "ATTENDANCE";
        if (!absenceQuery && !leave && !calendar && !directory && !SUMMARY.matcher(question).find()
            && preferences.metrics().isEmpty() && !inherit) return null;
        if (records.equals("CALENDAR")) group = "LESSONS";
        if (records.equals("DIRECTORY") && group.equals("SUMMARY")) group = directoryGroup(question);
        if (records.equals("ATTENDANCE") && group.equals("SUMMARY") && inherit) group = previous.grouping();
        String leaveType = leaveType(question);
        if (leaveType.equals("ALL") && inherit && leave) leaveType = previous.leaveType();
        String requestState = PENDING.matcher(question).find() ? "PENDING" : APPROVED.matcher(question).find() ? "APPROVED"
            : REJECTED.matcher(question).find() ? "REJECTED" : inherit && !reviewState ? previous.requestState() : "ALL";
        if (records.equals("LEAVE_REQUESTS")){
            metric = "EXCUSED";
            if(question.contains("销假")||inherit&&"LEAVE_CANCEL_REQUESTS".equals(previous.records())&&!LEAVE.matcher(question).find())
                records="LEAVE_CANCEL_REQUESTS";
        }
        if (absenceQuery) metric = leave || preferences.metrics().contains("EXCUSED") ? "EXCUSED" : "ABSENT";
        return new AttendanceAnswerService.Query(view, inheritSubjects ? previous.className() : "",
            student.isEmpty() && inheritSubjects ? previous.student() : student, inheritSubjects ? previous.teacher() : "",
            course.isEmpty() && inheritSubjects ? previous.course() : course, group, metric, leaveType, records, requestState);
    }

    static String anchoredCourse(String question) {
        var matcher = COURSE.matcher(question);
        if (!matcher.find()) return "";
        String title = matcher.group(1).strip();
        return matcher.find() ? null : title;
    }

    static String anchoredNumber(String question) {
        var matcher = NUMBER.matcher(question);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String grouping(String question) {
        if (question.matches(".*(?:按天|每天|每日|趋势|变化).*")) return "TREND";
        if (question.matches(".*(?:各班|每(?:个|一)?班|哪个班|哪班|按班|分班|班级对比).*")) return "CLASSES";
        if (question.matches(".*(?:按(?:教师|老师)|每(?:位|个)(?:教师|老师)|各(?:位)?(?:教师|老师)|哪位(?:教师|老师)).*")) return "TEACHERS";
        if (question.matches(".*(?:按课程|每门课|各门课|哪一?门课).*")) return "COURSES";
        if (question.matches(".*(?:哪几节|哪几次|按课次|逐节|明细).*")) return "LESSONS";
        return question.matches(".*(?:谁|名单|哪些(?:缺勤|旷课|迟到|早退|请假)?(?:人|学生|同学)|每(?:位|个)?学生|按人|按学生).*") ? "STUDENTS" : "SUMMARY";
    }

    private static String directoryGroup(String question) {
        if (question.matches(".*(?:教师|老师|任课档案).*")) return "TEACHERS";
        if (question.matches(".*(?:课程|教学班).*")) return "LESSONS";
        if (question.matches(".*(?:哪些班|多少个班|有几个班|班级名单|班级名册).*")) return "CLASSES";
        return "STUDENTS";
    }

    private static String leaveType(String question) {
        var types = new ArrayList<String>();
        if (question.contains("病假")) types.add("SICK");
        if (question.contains("事假")) types.add("PERSONAL");
        if (question.contains("公假")) types.add("OFFICIAL");
        return types.size() == 1 ? types.get(0) : "ALL";
    }

    private static String sortMetric(String question, String fallback) {
        var order = Pattern.compile("按(旷课率|缺勤率|缺席率|旷课|缺勤|迟到|早退|请假|未点名|按时)(?:人次|次数)?(?:排|从|最多|最少|降序|升序)").matcher(question);
        if (!order.find()) return fallback;
        return switch (order.group(1)) {
            case "旷课率", "缺勤率", "缺席率" -> "ABSENCE_RATE";
            case "旷课", "缺勤" -> "ABSENT";
            case "迟到" -> "LATE";
            case "早退" -> "EARLY_LEAVE";
            case "请假" -> "EXCUSED";
            case "未点名" -> "UNKNOWN";
            default -> "ON_TIME";
        };
    }
}
