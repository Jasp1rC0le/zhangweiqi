package com.campusai.teaching;

import com.campusai.teaching.AttendanceAnswerService.Period;
import com.campusai.teaching.AttendanceAnswerService.Query;
import com.campusai.teaching.AttendanceAnswerService.Response;
import com.campusai.teaching.NightRollCallService.ClassSummary;
import com.campusai.teaching.NightRollCallService.Counts;
import com.campusai.teaching.NightRollCallService.FollowUp;
import com.campusai.teaching.NightRollCallService.Member;
import com.campusai.teaching.NightRollCallService.Status;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Answers only from the same scoped records used by the night roll-call desks. */
@Service
public class NightRollCallAnswer {
    static final String DOMAIN = "NIGHT_ROLL_CALL";
    private static final String DEVICE_PENDING_OTHER = "(?:本轮)?已有(?:其他)?(?:浏览器|设备)等待核验";
    private static final String LOGIN_INTERRUPTED = "(?:登录|会话)(?:已|已经)?(?:过期|失效|超时)|(?:跳回|跳到|退回)(?:到|了)?登录(?:页面|页)?|提示(?:我)?重新登录";
    private static final String CONNECTION_INTERRUPTED = "断网|掉线|离线|没网|网络(?:已)?断开|重试连接|重新联网(?:后|了)?";
    private static final String HOUSING_HOURS_QUERY = "(?:宿舍(?:楼)?|校方|学校)(?:的)?门禁|门禁时间|(?:宿舍(?:楼)?|寝室|学生公寓).{0,10}(?:关门|开门|闭寝)|(?:几点|何时|什么时候)闭寝";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(TeachingService.ZONE);
    private static final Pattern NIGHT = Pattern.compile("晚点名|宿舍(?:点名|打卡)|(?:今晚|昨晚|前晚|今夜|昨夜|前夜).{0,18}(?:打卡|点名)");
    private static final Pattern GROUP = Pattern.compile("我们班|我班|本班|这个班|全班|班级(?!负责人)|我负责|我带的班|班上|各学院|全院|统计端|辅导员端|教师端|书记端|名单|还有谁|都有谁|有谁|谁(?:还)?没|谁(?:已|联系|请假|打卡)|哪些(?:人|同学|学生)|几(?:人|个人)|多少人");
    private static final Pattern STAFF_RECEIPT_HELP = Pattern.compile("(?:辅导员|教师|老师)(?:在|的)?晚点名.{0,10}(?:核验后|核验回执|核对上次核验)");
    private static final Pattern OTHER_PERSON = Pattern.compile("室友|同桌|隔壁班|外校|其他学校|别的学校|(?:同学|学生)(?:的)?(?:个人|学号)|[0-9]{7,}");
    private static final Pattern FOLLOW_UP = Pattern.compile("^(?:那|那么|再看)?(?:我(?:的)?|我们班|本班|这个班)?(?:今晚|昨晚|今天|昨天|现在|目前)?"
            + "(?:现在|目前|(?:还)?(?:能|可以|要|需要)打卡|打卡(?:成功)?了没|打卡(?:成功)?了吗|已打卡(?:了没|了吗)?|还差几人|几点截止|什么时候截止|截止到几点|截止时间|"
            + "还有谁(?:没打卡|待核实)?|还有多少人|还有几人|谁(?:还)?没打卡|待核实(?:名单|还有谁)?|待打卡(?:名单|还有谁)?|未打卡名单|已请假(?:的|名单)?|班级进度|进度|当前)?[呢吗没]?$");
    private static final Pattern HELP_FOLLOW_UP = Pattern.compile("^(?:那么|那|再问)?[，,]?(?:我(?:的)?)?"
            + "(?:(?:设备)?核验码(?:在哪(?:里|儿)?|怎么看|怎么用|是多少|过期(?:了)?(?:怎么办)?)?|换(?:了)?(?:手机|浏览器)(?:怎么打卡|怎么办)?"
            + "|(?:提示|显示)?" + DEVICE_PENDING_OTHER + "(?:怎么办|怎么处理)?"
            + "|(?:(?:提交|打卡)后)?(?:" + CONNECTION_INTERRUPTED + ")(?:了)?(?:怎么办|怎么核对|(?:还)?(?:能|可以)打卡)?"
            + "|谁(?:来)?(?:负责|发布|发起)|负责人是谁"
            + "|结果待核对(?:怎么办)?|还(?:能|可以)补(?:打|签)(?:卡)?"
            + "|(?:(?:提交|打卡)后)?(?:" + LOGIN_INTERRUPTED + ")(?:了)?(?:怎么办|怎么处理)?"
            + "|(?:(?:跟|向)辅导员)?(?:已经|已)?(?:请(?:了|过)假|请假(?:已经|已)?获批)(?:还)?(?:要|需要)打卡"
            + "|会(?:被)?(?:记为|记成|算)(?:旷课|夜不归宿)|会(?:被)?处分)[吗呢]?$");
    private static final Pattern CHECK_IN_RESULT = Pattern.compile("打卡(?:到底)?(?:成功|登记)?(?:了吗|了没(?:有)?|成功吗|成功没)"
            + "|(?:提交|保存|登记|记上)(?:到底)?(?:成功)?(?:了吗|了没(?:有)?|成功吗|成功没)"
            + "|(?:有没有|是否(?:已)?)(?:打卡|打上卡|保存|登记|提交成功)|几时打卡成功|几点打的卡|(?:我的|本人)晚点名(?:记录|状态|结果)");
    private static final Pattern RESULT_FOLLOW_UP = Pattern.compile("^(?:那|那么|再看|帮我核对)?(?:我(?:的)?|本人)?"
            + "(?:刚才|刚刚|这次|这轮|本轮|今天|昨天|现在|目前)?(?:的)?(?:"
            + CHECK_IN_RESULT.pattern() + "|回执(?:呢|在哪(?:里|儿)?)?)$");
    private static final Pattern CHECK_IN_CUTOFF = Pattern.compile(
            "(?:几点|何时|什么时候)(?:截止|结束)|截止(?:到|至)?(?:时间|几点|何时|什么时候)"
            + "|(?:最晚|最迟)(?:到)?(?:几点|何时|什么时候)(?:打卡)?|打卡到(?:几点|何时|什么时候)");
    private static final Pattern CUTOFF_FOLLOW_UP = Pattern.compile(
            "^(?:那|那么)?(?:今天|昨天|明天)?(?:" + CHECK_IN_CUTOFF.pattern() + ")[呢吗]?$");
    private static final Pattern HOUSING_HOURS_FOLLOW_UP = Pattern.compile(
            "^(?:那|那么|还有)?(?:学校(?:的)?)?(?:" + HOUSING_HOURS_QUERY + ")(?:是几点|几点|什么时候|呢|吗)?$");
    private static final Pattern AVAILABILITY = Pattern.compile("(?:还|现在|目前|是否)(?:能|可以|要|需要)打卡|还能不能打卡|能打卡吗|还要不要打卡");
    private static final Pattern LEAVE_MENTION = Pattern.compile("请(?:了|过|病|事|公){0,2}假|病假|事假|公假|假条");
    private static final Pattern CHANGES = Pattern.compile("^(?:帮我|请帮我|我要|替我)?(?:新增|发起|关闭|补录|标记|改成|代签|替我打卡|删除)");
    private static final Pattern CLASS_LITERAL = Pattern.compile("[\\p{IsHan}A-Za-z0-9（）()]{2,48}班");
    private static final String HOUSING_GUIDE = "https://zs.tsguas.edu.cn/info/1006/1847.htm";
    private static final String HOUSING_HOURS_TEXT = "学校 2026 级新生住宿指南写明，宿舍楼 22:00 关门，次日 06:00 开门。";
    private final NightRollCallService night;
    private final TeachingService teaching;
    private final Clock clock;

    @Autowired public NightRollCallAnswer(NightRollCallService night, TeachingService teaching) {
        this(night, teaching, Clock.systemUTC());
    }

    NightRollCallAnswer(NightRollCallService night, TeachingService teaching, Clock clock) {
        this.night = night;
        this.teaching = teaching;
        this.clock = clock;
    }

    static boolean recognizes(String question, String previousDomain) {
        if (question.length() > 500) return false;
        if (NIGHT.matcher(question).find() && (question.contains("晚点名") || question.contains("宿舍")
                || !question.matches(".*(?:课堂|上课|第几节|课次|任课).*"))) return true;
        if (!DOMAIN.equals(previousDomain)) return false;
        String text = dateWords(question).replaceAll("[,，、]", "");
        return HELP_FOLLOW_UP.matcher(text).matches()
                || RESULT_FOLLOW_UP.matcher(text).matches()
                || CUTOFF_FOLLOW_UP.matcher(text).matches()
                || HOUSING_HOURS_FOLLOW_UP.matcher(text).matches()
                || AttendanceReadPeriod.isDateChoice(text.replaceFirst("^(?:那么|那|再看)?(?:我们班|我|本人)?", ""))
                || FOLLOW_UP.matcher(text).matches() && text.matches(".*(?:打卡|截止|名单|核实|请假|还有|进度|现在|目前|当前).*");
    }

    public Response answer(long actor, boolean admin, String question, Query previous, Period previousPeriod) {
        return answerOn(actor,admin,question,previous,previousPeriod,null);
    }

    Response answerOn(long actor, boolean admin, String question, Query previous, Period previousPeriod, LocalDate fixedDay) {
        if (CHANGES.matcher(question).find() && !question.matches(".*(?:了吗|发起没|发起了吗|怎么|如何).*$"))
            return clarify(configuredCutoff() + "打卡和登记核实结果请在晚点名页面操作。");
        boolean wantsPeople = question.matches(".*(?:名单|还有谁|都有谁|有谁|谁(?:还)?没|谁(?:已|联系|请假|打卡)|哪些(?:人|同学|学生)).*");
        if (OTHER_PERSON.matcher(question).find()) return clarify("可以查询本人的晚点名。辅导员和统计人员可在授权范围内查询班级进度。");
        var access = teaching.access(actor);
        if (!access.nightRollCallEnabled()) return clarify("本校尚未启用晚点名。");
        var roles = new ArrayList<>(access.views());
        if (admin) roles.add("ADMIN");
        Guidance guide = Guidance.forQuestion(question);
        if (guide == Guidance.START || guide == Guidance.RESPONSIBILITY) {
            if (roles.contains("COUNSELOR")) return facts(guide.reply("COUNSELOR"), "COUNSELOR", null, "", "");
            if (roles.contains("STUDENT")) return facts(guide.reply("STUDENT"), "STUDENT", null, "", "");
            if (roles.contains("SECRETARY")) return facts(guide.reply("SECRETARY"), "SECRETARY", null, "", "");
            if (admin) return facts(guide.reply("ADMIN"), "ADMIN", null, "", "");
            return clarify(configuredCutoff());
        }
        boolean group = GROUP.matcher(question).find() || namedClass(question);
        boolean own = !group && question.matches(".*(?:我|本人|自己).*");
        String view = pickView(question, roles, previous, group, own);
        if (view == null) return clarify(group ? "当前账号没有晚点名班级查询权限。" : "请先关联本人学籍后再查晚点名。");
        boolean cutoff = CHECK_IN_CUTOFF.matcher(question).find();
        boolean result = CHECK_IN_RESULT.matcher(question).find() || RESULT_FOLLOW_UP.matcher(question).matches();
        if (guide != null && !wantsPeople && !result && !cutoff) {
            String text = guide.reply(view);
            if (guide == Guidance.HOUSING_HOURS && NIGHT.matcher(question).find())
                text = configuredCutoff() + "\n\n" + text;
            return facts(text, view, null, "", "", guide.citesHousing());
        }
        Instant now = clock.instant();
        LocalDate today = now.atZone(TeachingService.ZONE).toLocalDate();
        Period explicit = AttendanceReadPeriod.explicit(dateWords(question), today);
        if (explicit != null && (explicit.from() == null || !explicit.from().equals(explicit.to())))
            return clarify("晚点名按天查询，请说要看的具体日期。");
        if (explicit == null && question.matches(".*(?:上次|上一轮|前几天|前两天|最近几次).*$"))
            return clarify("请说要核对哪一天的晚点名。");
        LocalDate selected = fixedDay != null ? fixedDay : explicit == null ? null : explicit.from();
        if (selected == null && previousPeriod != null && !question.matches(".*(?:现在|目前|当前|刚才|刚刚).*")
                && previousPeriod.from() != null && previousPeriod.from().equals(previousPeriod.to())) selected = previousPeriod.from();
        if (selected != null && selected.isAfter(today)) {
            String text = "这一天还没到。晚点名按天自动开放。";
            if (!cutoff) return clarify(text);
            return withGuidance(text + configuredCutoff(), view, null, "", "", guide);
        }
        try {
            if ("STUDENT".equals(view)) return student(actor, selected, question, guide, cutoff);
            return staff(actor, view, question, selected, previous, wantsPeople, guide, cutoff);
        } catch (NightRollCallService.SettlementPending pending) {
            return withGuidance(pending.getReason() + "。", view, selected, "", "", guide);
        }
    }

    private static String pickView(String question, List<String> roles, Query previous, boolean group, boolean own) {
        if (question.contains("统计端") || question.contains("书记端")) return roles.contains("SECRETARY") ? "SECRETARY" : null;
        if (question.contains("辅导员端") || question.contains("教师端")) return roles.contains("COUNSELOR") ? "COUNSELOR" : null;
        if (own) return roles.contains("STUDENT") ? "STUDENT" : null;
        if (roles.contains("COUNSELOR") && STAFF_RECEIPT_HELP.matcher(question).find()) return "COUNSELOR";
        if (previous != null && roles.contains(previous.view()) && (!group || !"STUDENT".equals(previous.view()))) return previous.view();
        if (!group && roles.contains("STUDENT")) return "STUDENT";
        return List.of("COUNSELOR", "SECRETARY", "ADMIN").stream().filter(roles::contains).findFirst().orElse(null);
    }

    private Response student(long actor, LocalDate requested, String question, Guidance guide, boolean cutoff) {
        var desk = requested == null ? night.student(actor) : night.studentOn(actor, requested);
        LocalDate day = requested == null ? desk.serverNow().atZone(TeachingService.ZONE).toLocalDate() : requested;
        var round = desk.rounds().stream().filter(item -> item.round().date().equals(day)).findFirst()
                .orElseGet(() -> requested == null ? desk.rounds().stream()
                        .filter(item -> item.round().continuesFromPreviousDay(day)).findFirst().orElse(null) : null);
        boolean availability = AVAILABILITY.matcher(question).find();
        if (round == null) {
            String text = day + " 暂无本人的晚点名记录。";
            if (cutoff) text += "\n" + configuredCutoff();
            if (availability && day.equals(desk.serverNow().atZone(TeachingService.ZONE).toLocalDate())) {
                text += desk.serverNow().isBefore(NightRollCallService.nightDeadline(day))
                        ? "晚点名每天 21:00 自动开放，名单内的学生可在校园内定位打卡。"
                        : "当天的打卡截止时间已过。";
            }
            return withGuidance(text, "STUDENT", day, "", "", guide);
        }
        var text = new StringBuilder(round.round().date() + " · " + round.round().className() + "\n");
        text.append(switch (round.status()) {
            case SIGNED -> "已打卡，登记时间为 " + TIME.format(round.checkedAt()) + "（北京时间）。";
            case EXCUSED -> "已请假，有效的按天请假覆盖本轮，无需定位打卡。";
            case WAITING -> "本轮尚未记为已打卡。"
                    + (availability ? "本轮开放，可在校园内打开晚点名定位打卡。" : "");
            case MISSED -> round.followUp() == FollowUp.CONTACTED ? "本轮未打卡，核实结果为已联系。"
                    : round.followUp() == FollowUp.UNREACHABLE ? "本轮未打卡，暂未联系上你。" : "本轮未打卡，正在等待核实。";
        });
        text.append("\n打卡截止时间为 ").append(TIME.format(round.round().closesAt())).append("（北京时间）。");
        if (round.leavePending() && round.status() != Status.SIGNED) text.append("按天请假仍在审批。");
        else if (round.status() == Status.WAITING && LEAVE_MENTION.matcher(question).find())
            text.append("本轮暂无已获批且覆盖当日的按天请假。");
        return withGuidance(text.toString(), "STUDENT", round.round().date(), "", "", guide);
    }

    private static String configuredCutoff() {
        return "晚点名每天北京时间 " + NightRollCallService.CHECK_IN_START
                + " 自动开放，" + NightRollCallService.CHECK_IN_CUTOFF + " 截止。";
    }

    private static Response withGuidance(String answer, String view, LocalDate date, String className, String classId,
                                        Guidance guide) {
        if (guide != null) answer += "\n\n" + guide.reply(view);
        return facts(answer, view, date, className, classId, guide != null && guide.citesHousing());
    }

    private enum Guidance {
        POLICY("夜不归宿|晚归|全校统一|学校.{0,5}(?:统一|规定|要求|强制)|处分|扣分|记(?:成|为)?旷课|算旷课"),
        HOUSING_HOURS(HOUSING_HOURS_QUERY),
        START("(?:怎么|如何|怎样).{0,7}(?:发起|开启|发布)|(?:发起|开启|发布).{0,7}(?:怎么|如何|怎样)|(?:几点|什么时候|何时).{0,5}(?:开始|开放|开启|发起)|(?:自动|人工|手动)(?:发起|发布|开启)"),
        RESPONSIBILITY("负责人|谁.{0,4}(?:负责|发布|发起)"),
        DEVICE_CONFLICT(DEVICE_PENDING_OTHER),
        DEVICE("核验码|核验.{0,6}设备|设备核验|浏览器.{0,5}绑定|换(?:了)?(?:手机|浏览器)"),
        POSITION("定位(?:失败|不准|超时|权限|精度)|校界|校园范围外|校外.{0,5}打卡"),
        READBACK(CONNECTION_INTERRUPTED + "|结果待核对|结果未确认|提交.{0,5}(?:中断|没回执)|核对上次核验|" + LOGIN_INTERRUPTED),
        DEADLINE("补(?:打|签)|(?:过了|超过).{0,5}(?:截止|时间)"),
        LEAVE("(?:怎么|如何|怎样).{0,5}请假|请假(?:流程|入口)"),
        START_PAGE("入口|在哪(?:里|儿)?|(?:怎么|如何|怎样).{0,8}(?:打卡|操作|晚点名)|晚点名(?:怎么|如何|怎样)(?:用|弄|参加)?$");

        private final Pattern clue;
        Guidance(String clue) { this.clue = Pattern.compile(clue); }

        boolean citesHousing() { return this == POLICY || this == HOUSING_HOURS; }

        static Guidance forQuestion(String question) {
            for (var guide : values()) if (guide.clue.matcher(question).find()) return guide;
            return null;
        }

        String reply(String view) {
            return switch (this) {
                case POLICY -> configuredCutoff() + "截止后，未打卡且无当日获批请假的同学进入「待核实」名单，由授权人员核对联系情况。"
                        + "个人处理结果请向所属学院核实。\n\n" + HOUSING_HOURS_TEXT
                        + "门禁时段确需外出，要提前向辅导员申请。";
                case HOUSING_HOURS -> HOUSING_HOURS_TEXT;
                case DEVICE -> switch (view) {
                    case "STUDENT" -> "首次用新浏览器或换手机时，先定位打卡。若显示「等待设备核验」，请在 "
                            + PendingDeviceReviews.REVIEW_WINDOW.toMinutes() + " 分钟内、当轮截止前当面出示 6 位核验码。"
                            + "如果核验码过期且本轮仍开放，在校内重新定位获取新码。辅导员确认后，本轮才会登记为已打卡。";
                    case "COUNSELOR" -> "进入本轮的「设备核验」，输入学生当面出示的 6 位码，再核对姓名及学号后确认。";
                    default -> "设备核验由该班辅导员办理。当前视图可在晚点名查看登记结果和待核实名单。";
                };
                case POSITION -> "在校园内打开晚点名，点「定位打卡」并允许访问位置。定位精度不足或靠近校界时，到校内开阔处重新定位。";
                case DEVICE_CONFLICT -> "STUDENT".equals(view)
                        ? "若刚换手机，在新手机上进入「账户与安全 → 登录会话」，确认「退出其他会话」。返回晚点名后在校内重新定位，把新 6 位核验码当面出示给本班辅导员。"
                        : "请让学生在新手机登录自己的账号，在「登录会话」确认退出其他会话，再返回晚点名重新定位。辅导员核对本人和新码后登记。";
                case READBACK -> switch (view) {
                    case "STUDENT" -> "离线时显示上次核对的记录。联网后页面先核对本轮记录，若仍显示「打卡结果待核对」，点「核对打卡结果」。"
                            + "确认仍待打卡且在截止前，可重新定位。提示登录过期时，用原账号重新登录，页面会核对本轮记录。";
                    case "COUNSELOR" -> "联网后打开本班同一日期的晚点名。若显示「核对上次核验」，点开可查服务器保存的登记回执。";
                    default -> "联网后打开授权班级同一日期的晚点名，查看该轮已打卡和待核实的记录。";
                };
                case DEADLINE -> "晚点名截止后，学生无法自行补打。请在晚点名页核对这轮记录，如有情况联系本班辅导员核实。";
                case LEAVE -> "在「考勤 → 按天请假」选起止日期、填写原因并提交佐证材料，在「申请进度」查看结果。获批且覆盖本轮日期后，晚点名会显示「已请假」。";
                case START -> configuredCutoff();
                case RESPONSIBILITY -> "学生负责人申请已取消。" + configuredCutoff() + "需要核实打卡情况时可联系本班辅导员。";
                case START_PAGE -> "STUDENT".equals(view)
                        ? "打开「考勤 → 晚点名」。21:00 自动开放后，在校园内点「定位打卡」并允许访问位置。提交后以页面显示的打卡结果为准。"
                        : "打开「考勤 → 晚点名」查看授权班级。选班级和日期可核对已打卡、已请假和待核实名单。";
            };
        }
    }

    private Response staff(long actor, String view, String question, LocalDate requested, Query previous,
                           boolean people, Guidance guide, boolean cutoff) {
        var desk = night.staff(actor, view, requested);
        var target = classTarget(desk.classes(), question, previous);
        if (target == null) return clarify("请确认你负责范围内的班级全名。");
        if (target.isEmpty()) return clarify("当前没有可查询的负责班级。");
        boolean count=question.matches(".*(?:几人|几个|多少人|多少位).*") && question.matches(".*(?:联系|打卡|请假|待核实).*");
        if(people||count)return rosterAnswer(actor,view,question,requested,target,people,guide);
        if (target.size() > 1) {
            var lines = target.stream().limit(8).map(item -> item.name()
                    + (item.round() == null ? " · 暂无本轮记录" : " · " + item.round().date() + " · "
                    + (cutoff ? "打卡截止 " + TIME.format(item.round().closesAt()) + "（北京时间）" : counts(item.counts())))).toList();
            String rest = target.size() > lines.size() ? "\n还有 " + (target.size() - lines.size()) + " 个班可在晚点名页查看。" : "";
            String heading = requested == null ? "当前授权班级晚点名" : requested + " 授权班级晚点名";
            String standard = cutoff && target.stream().anyMatch(item -> item.round() == null) ? "\n" + configuredCutoff() : "";
            return withGuidance(heading + "\n" + String.join("\n", lines) + rest + standard, view, requested, "", "", guide);
        }
        var item = target.get(0);
        LocalDate roundDate = item.round() == null ? desk.date() : item.round().date();
        var text = new StringBuilder(roundDate + " · " + item.name() + "\n");
        if (item.round() == null) {
            text.append("所选日期暂无本班晚点名记录。");
            if (cutoff) text.append('\n').append(configuredCutoff());
            return withGuidance(text.toString(), view, roundDate, item.name(), item.id(), guide);
        }
        text.append(counts(item.counts())).append("。\n截止时间为 ").append(TIME.format(item.round().closesAt())).append("（北京时间）。");
        return withGuidance(text.toString(), view, roundDate, item.name(), item.id(), guide);
    }

    private static List<ClassSummary> classTarget(List<ClassSummary> classes, String question, Query previous) {
        var matched = classes.stream().filter(item -> !item.name().isBlank() && question.contains(item.name())).toList();
        if (!matched.isEmpty()) return matched.stream().filter(item -> matched.stream().noneMatch(other ->
                !other.id().equals(item.id()) && other.name().length() > item.name().length() && other.name().contains(item.name()))).toList();
        if (namedClass(question)) return null;
        if (previous == null || previous.className().isBlank() || question.matches(".*(?:各班|所有班|全部班).*$")) return classes;
        var carried = classes.stream().filter(item -> item.name().equals(previous.className())).toList();
        return carried.isEmpty() ? null : carried;
    }

    private static boolean namedClass(String question) {
        return CLASS_LITERAL.matcher(question.replaceAll("晚点名|宿舍点名|宿舍打卡|我负责的班|我们班|我带的班|本班|我班|我们这个班|这个班|"
                + "该班|全班|全校|各班|所有班|全部班|哪些班|哪个班|班级|班主任|班上|班里", "，")).find();
    }

    private static String counts(Counts counts) {
        return "应点 " + counts.expected() + " 人，已打卡 " + counts.signed() + " 人，已请假 " + counts.excused()
                + " 人，待打卡 " + counts.waiting() + " 人，待核实 " + counts.unconfirmed() + " 人，已联系 " + counts.contacted() + " 人";
    }

    private enum RosterStatus {
        UNSIGNED("尚未打卡", m -> m.status()==Status.WAITING || m.status()==Status.MISSED),
        SIGNED("已打卡", m -> m.status()==Status.SIGNED),
        EXCUSED("已请假", m -> m.status()==Status.EXCUSED),
        UNCONFIRMED("待核实", m -> m.status()==Status.MISSED && m.followUp()!=FollowUp.CONTACTED),
        UNREACHABLE("暂未联系上", m -> m.status()==Status.MISSED && m.followUp()==FollowUp.UNREACHABLE),
        CONTACTED("已联系本人", m -> m.status()==Status.MISSED && m.followUp()==FollowUp.CONTACTED);
        final String label;
        final java.util.function.Predicate<Member> matches;
        RosterStatus(String label,java.util.function.Predicate<Member> matches){this.label=label;this.matches=matches;}
        static RosterStatus forQuestion(String q){
            if(q.matches(".*(?:暂未联系上|没(?:有)?联系上|未联系上|联系不上|联系未果).*"))return UNREACHABLE;
            if(q.matches(".*(?:已经联系|已联系|联系上了|已经联系到).*"))return CONTACTED;
            if(q.matches(".*(?:待核实|待联系|还没核实).*"))return UNCONFIRMED;
            if(!q.matches(".*(?:没|未|没有)请假.*")&&q.matches(".*(?:请过假|已请假|请了假|请假的|谁请假|哪些人请假).*"))return EXCUSED;
            if(q.matches(".*(?:已打卡|谁打卡了).*"))return SIGNED;
            return UNSIGNED;
        }
    }
    private Response rosterAnswer(long actor,String view,String question,LocalDate requested,List<ClassSummary> classes,boolean names,Guidance guide){
        boolean several=classes.size()>1;
        if(several&&!question.matches(".*(?:各班|所有班|全部班|全院|我(?:负责|管理|带|分管)(?:的)?(?:几个|多个|所有|全部|各个)?班|所带班级).*"))
            return clarify("请说出要看名单的班级全名。");
        if(classes.size()>8)return clarify("授权范围内有 "+classes.size()+" 个班。请指定一个班级，我可以列出该班的学生。");
        var selected=RosterStatus.forQuestion(question);
        var text=new StringBuilder();int total=0,shown=0;boolean complete=true;
        for(var item:classes){
            if(!text.isEmpty())text.append("\n\n");
            text.append(item.name());
            if(item.round()==null){text.append(" · 所选日期暂无晚点名记录。");complete=false;continue;}
            var day=item.round().date();
            var detail=night.classDetail(actor,view,item.id(),day);
            if(detail.round()==null||!detail.round().id().equals(item.round().id()))return clarify("晚点名轮次刚有变化，请重新核对。");
            var matches=detail.members().stream().filter(selected.matches).toList();
            total+=matches.size();text.append(" · ").append(day).append("\n").append(selected.label).append(' ').append(matches.size()).append(" 人。");
            if(names&&shown<20&&!matches.isEmpty()){
                var batch=matches.stream().limit(20-shown).map(Member::name).toList();
                text.append("\n").append(String.join("、",batch));shown+=batch.size();
            }
        }
        if(several)text.insert(0,(complete?"合计":"已建立轮次的班级合计")+selected.label+" "+total+" 人。\n\n");
        if(names&&total>shown)text.append("\n先显示 ").append(shown).append(" 人，完整名单可在晚点名页查看。");
        if(selected==RosterStatus.UNCONFIRMED)text.append("\n待核实表示截止后尚待确认联系结果。");
        var first=classes.get(0);var day=several||first.round()==null?requested:first.round().date();
        var result=withGuidance(text.toString(),view,day,several?"":first.name(),several?"":first.id(),guide);
        if(!complete)return result;
        var facts=new LinkedHashMap<String,Object>(result.facts());facts.put("rosterCount",total);facts.put("rosterLabel",selected.label);
        return new Response(result.version(),result.answer(),result.clarification(),result.mode(),result.query(),Map.copyOf(facts));
    }


    private static String dateWords(String question) {
        return question.replace("今晚", "今天").replace("今夜", "今天").replace("昨晚", "昨天").replace("昨夜", "昨天")
                .replace("前晚", "前天").replace("前夜", "前天").replace("明晚", "明天");
    }

    private static Response clarify(String answer) {
        return new Response(1, answer, answer, "clarification", null, Map.of());
    }

    private static Response facts(String answer, String view, LocalDate date, String className, String classId) {
        return facts(answer, view, date, className, classId, false);
    }

    private static Response facts(String answer, String view, LocalDate date, String className, String classId,
                                  boolean housingGuide) {
        String day = date == null ? "" : date.toString();
        var query = new Query(view, className, "", "", "", "SUMMARY", "ALL");
        var destination = new LinkedHashMap<>(Map.of("date", day, "view", view, "classId", classId));
        if (housingGuide) destination.put("housingGuide", HOUSING_GUIDE);
        return new Response(1, answer, null, "facts", query, Map.of("type", DOMAIN, "view", view,
                "scope", "STUDENT".equals(view) ? "本人晚点名" : "授权班级晚点名", "from", day, "to", day,
                "nightRollCall", Map.copyOf(destination)));
    }
}
