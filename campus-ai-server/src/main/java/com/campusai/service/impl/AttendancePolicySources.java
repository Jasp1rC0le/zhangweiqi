package com.campusai.service.impl;

import com.campusai.message.entity.AiMessage;
import com.campusai.search.AttendancePolicyQuery;
import com.campusai.search.ZhongdeAttendancePolicy;
import com.campusai.search.model.WebSearchResult;
import com.campusai.teaching.AttendanceRegisterService;
import com.campusai.teaching.DayLeaveService;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class AttendancePolicySources {
    private static final WebSearchResult UNDERGRADUATE = ZhongdeAttendancePolicy.UNDERGRADUATE_ASSESSMENT;
    private static final WebSearchResult VOCATIONAL = ZhongdeAttendancePolicy.VOCATIONAL_ASSESSMENT;
    private static final WebSearchResult DISCIPLINE = ZhongdeAttendancePolicy.handbook("学生违纪处分规定 第二十二条", 177);
    private static final WebSearchResult DISCIPLINE_CONTINUED = ZhongdeAttendancePolicy.handbook("第二十二条续 · 学期 41–50 学时与学年条款", 178);
    private static final WebSearchResult SCHOOL_LEAVE = ZhongdeAttendancePolicy.handbook("学生课堂行为规范 第七条", 96);
    private static final String DIGITS = "零一二三四五六七八九";
    private static final String NUMBER_BOUNDARY = "(?<![0-9零〇一二三四五六七八九十百千两点半.−~-])";
    private static final String NUMBER = "([0-9]{1,3}|[零〇一二三四五六七八九两十百]{1,5})";
    private static final Pattern EXACT_HOURS = Pattern.compile(NUMBER_BOUNDARY + NUMBER + "(?:课时|学时)");
    private static final Pattern EXACT_DAYS = Pattern.compile(NUMBER_BOUNDARY + NUMBER + "天");
    private static final Pattern COMPARISON = Pattern.compile("超过|不到|多于|少于|以上|以下|至少|以内|不足|大约|大概|将近|左右|上下"
            + "|(?:课时|学时|天)多|(?:到|至)(?=" + NUMBER + ")");
    private static final Pattern CHINESE_NUMBER = Pattern.compile(
            "[零〇一二三四五六七八九两]|[一二三四五六七八九]?十[一二三四五六七八九]?"
                    + "|[一二三四五六七八九两]百(?:零[一二三四五六七八九]|[一二三四五六七八九]十[一二三四五六七八九]?)?");

    private AttendancePolicySources() {}

    static CampusSourcesReply answer(String question, List<AiMessage> history, BooleanSupplier zhongdeSchool) {
        var topic = AttendancePolicyQuery.parse(question).orElse(null);
        var level = level(question);
        if (topic == null) {
            topic = AttendancePolicyQuery.followUp(question).orElse(null);
            if (topic == null) return null;
            var previousLevel = precedingPolicy(history, topic);
            if (previousLevel == null) return null;
            if (level == Level.UNSPECIFIED) level = previousLevel;
        }
        if (!AttendancePolicyQuery.isZhongdeQuestion(question)) return null;
        return switch (topic) {
            case APP_LEAVE -> appLeave(question);
            case APP_REMINDERS -> appReminders();
            case COURSE_ASSESSMENT -> zhongdeSchool.getAsBoolean() ? courseAssessment(level) : null;
            case DISCIPLINE -> zhongdeSchool.getAsBoolean() ? discipline(question) : null;
            case SCHOOL_LEAVE -> zhongdeSchool.getAsBoolean() ? CampusSourcesReply.noticeHandoff(
                    "学校公开的《学生课堂行为规范》第七条要求提前办理书面请假。获批后，上课前把假条交给任课老师。"
                            + "这条规定还说明，未按要求办理会按旷课处理。具体审批人和电子材料的要求请向所在学院确认。",
                    List.of(), List.of(SCHOOL_LEAVE)) : null;
        };
    }

    private static Level precedingPolicy(List<AiMessage> history, AttendancePolicyQuery topic) {
        var selected = Level.UNSPECIFIED;
        for (int index = history.size() - 1; index >= 0; index--) {
            var previous = history.get(index);
            if (!"user".equals(previous.getRole()) || previous.getContent() == null) continue;
            String question = previous.getContent();
            if (!AttendancePolicyQuery.isZhongdeQuestion(question)) return null;
            if (selected == Level.UNSPECIFIED) selected = level(question);
            if (AttendancePolicyQuery.parse(question).orElse(null) == topic) return selected;
            if (AttendancePolicyQuery.followUp(question).orElse(null) != topic) return null;
        }
        return null;
    }

    private static CampusSourcesReply courseAssessment(Level level) {
        var sources = switch (level) {
            case UNDERGRADUATE -> List.of(UNDERGRADUATE);
            case VOCATIONAL -> List.of(VOCATIONAL);
            case UNSPECIFIED -> List.of(UNDERGRADUATE, VOCATIONAL);
        };
        String text = "按学校 2025 年公开汇编，**" + level.label + "**学生单门课累计缺课超过该课总学时的三分之一，属于取消该课考核资格的情形。"
                + (sources.size() == 1 ? " [网络1]" : " [网络1] [网络2]")
                + "\n\n原文同时使用了“超过”和“及以上”。如果刚好是三分之一，或缺课里有获批请假，请带上记录向任课教师和学院教学办核对。"
                + "\n\n如学校正式取消该门课的考核资格，相应课程没有最终成绩，也没有补考资格。个人考核资格以学校正式通知为准。";
        return CampusSourcesReply.sourcesOnlyReply(text, List.of(), sources);
    }

    private static CampusSourcesReply discipline(String question) {
        String text = compact(question);
        var hours = exactAmount(text, EXACT_HOURS);
        String introduction = "按学校 2025 年公开汇编所收录的《学生违纪处分规定》第二十二条，";
        String decision = "\n\n个人处理结果以学校正式决定为准。";
        if (hours.isEmpty() || text.contains("学年") && text.contains("学期")) {
            String table = "旷课按学期累计学时核算。 [网络1]\n\n"
                    + "- **1–10** · 学院批评教育、通报批评\n"
                    + "- **11–20** · 警告\n- **21–30** · 严重警告\n- **31–40** · 记过\n"
                    + "- **41–50** · 留校察看 [网络2]\n\n"
                    + "开除学籍条款另列学期“50 学时以上”或学年“60 学时以上”。刚好 50 学时的档次请向学院核对。";
            return CampusSourcesReply.sourcesOnlyReply(introduction + table + decision, List.of(), List.of(DISCIPLINE, DISCIPLINE_CONTINUED));
        }
        int total = hours.getAsInt();
        String answer;
        if (text.contains("学年")) {
            answer = "学年累计是 **" + total + " 学时**。原文写明学年“60 学时以上”列入开除学籍条款。"
                    + (total < 60 ? "单学期累计仍需按相应档次另行核对。"
                    : total == 60 ? "刚好 60 学时请带上记录向学院核对适用情况。" : "这个数量达到原文所列学年门槛。");
        } else if (total == 50) {
            answer = "原文把学期累计 **41–50 学时**列为留校察看，下一档又写了“50 学时以上”。刚好 50 学时的档次请向学院核对。";
        } else if (total == 0) {
            answer = "学期累计 **0 学时**时，没有该条所列的旷课情形。";
        } else {
            answer = "如果是单学期累计 **" + total + " 学时**，对应条款是**" + disciplineBand(total) + "**。";
        }
        var source = text.contains("学年") || total >= 41 ? DISCIPLINE_CONTINUED : DISCIPLINE;
        return CampusSourcesReply.noticeHandoff(introduction + answer + decision, List.of(), List.of(source));
    }

    private static String disciplineBand(int hours) {
        if (hours <= 10) return "学院批评教育、通报批评";
        if (hours <= 20) return "警告";
        if (hours <= 30) return "严重警告";
        if (hours <= 40) return "记过";
        if (hours < 50) return "留校察看";
        return "开除学籍条款所列情形";
    }

    private static CampusSourcesReply appLeave(String question) {
        int limit = DayLeaveService.MAX_COUNSELOR_LEAVE_DAYS;
        var days = exactAmount(compact(question), EXACT_DAYS);
        if (days.isPresent() && days.getAsInt() > DayLeaveService.MAX_REQUEST_DAYS) {
            return CampusSourcesReply.sourcesOnlyReply("在 Campthink，按天请假一次最多 **"
                    + DayLeaveService.MAX_REQUEST_DAYS + " 天**。你可以到「考勤 → 申请请假」查看日期预览。", List.of(), List.of());
        }
        String approval = days.isPresent() && days.getAsInt() > 0
                ? "在 Campthink，按天请 **" + days.getAsInt() + " 天**由**" + (days.getAsInt() <= limit ? "辅导员" : "书记") + "**审批。"
                : "在 Campthink，单节请假和 **" + limit + " 天以内**的按天请假由辅导员审批，超过 " + limit + " 天由书记审批。";
        return CampusSourcesReply.sourcesOnlyReply(approval + "按天请假包含起止日，获批后同步到尚未结束的课次。"
                + "\n\n到「考勤 → 申请请假」提交至少一份佐证材料，在「申请进度」查看审批结果。", List.of(), List.of());
    }

    private static OptionalInt exactAmount(String text, Pattern unit) {
        if (COMPARISON.matcher(text).find()) return OptionalInt.empty();
        var matcher = unit.matcher(text);
        if (!matcher.find()) return OptionalInt.empty();
        String value = matcher.group(1);
        if (matcher.find()) return OptionalInt.empty();
        if (value.matches("[0-9]+")) return OptionalInt.of(Integer.parseInt(value));
        if (!CHINESE_NUMBER.matcher(value).matches()) return OptionalInt.empty();
        int total = 0, digit = 0;
        for (char c : value.replace('两', '二').replace('〇', '零').toCharArray()) {
            if (c == '十' || c == '百') {
                total += Math.max(digit, 1) * (c == '十' ? 10 : 100);
                digit = 0;
            } else {
                digit = DIGITS.indexOf(c);
            }
        }
        return OptionalInt.of(total + digit);
    }

    private static String compact(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("[\\s\\p{Z}]+", "");
    }

    private static CampusSourcesReply appReminders() {
        String hours = AttendanceRegisterService.SEMESTER_THRESHOLDS.stream().map(String::valueOf).collect(Collectors.joining("、"));
        String ratios = AttendanceRegisterService.COURSE_RATIO_DENOMINATORS.stream().sorted(Comparator.reverseOrder())
                .map(denominator -> "1/" + denominator).collect(Collectors.joining("、"));
        return CampusSourcesReply.sourcesOnlyReply("Campthink 按学期累计已确认的旷课课时，达到 **" + hours
                + " 课时**时显示相应提醒。单门课按学期计划课时计算，显示严格超过 **" + ratios + "** 后达到的最高档。"
                + "待点名保留原状态，可在「考勤」查看实际记录。", List.of(), List.of());
    }

    private enum Level {
        UNDERGRADUATE("本科"), VOCATIONAL("高职"), UNSPECIFIED("本科和高职");

        final String label;
        Level(String label) { this.label = label; }
    }

    private static Level level(String question) {
        boolean undergraduate = question.contains("本科"), vocational = question.matches("(?s).*(?:高职|专科|大专).*");
        if (undergraduate == vocational) return Level.UNSPECIFIED;
        return undergraduate ? Level.UNDERGRADUATE : Level.VOCATIONAL;
    }
}
