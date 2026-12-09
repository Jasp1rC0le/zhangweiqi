package com.campusai.service.impl;

import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.LibraryOpeningQuestion;
import com.campusai.search.LibraryOpeningQuestion.SeatRequest;
import com.campusai.search.LibraryOpeningQuestion.Space;
import java.net.URI;
import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Public seat rules have their own date, locations and time windows. */
final class LibrarySeatReservation {
    static final String SOURCE = "https://tsg.tsguas.edu.cn/info/5570/8480.htm";
    static final String SOURCE_QUERY = "天津中德 图书馆 座位预约 管理 通知 预约时段 耕读天地 二楼后大厅 学习通";
    private static final String RANGE = "(\\d{1,2}:\\d{2})\\s*[—–－至-]\\s*(\\d{1,2}:\\d{2})";
    private static final Pattern WINDOWS = Pattern.compile("平日\\s*" + RANGE
            + "\\s*开放预约。区域为二楼后大厅[^\\r\\n]{0,150}周六和周日的预约时段仍为\\s*" + RANGE
            + "\\s*[，,]\\s*耕读天地暂时关闭");
    private static final Pattern NOTICE_WINDOWS = Pattern.compile("预约座位区域:\\s*二楼后大厅[^。]{0,120}耕读天地[^。]{0,100}。"
            + "\\s*(?:二、)?预约时段:\\s*周一至周五\\s*\\(" + RANGE + "\\)\\s*全部区域开放[,;。]\\s*周六、周日\\s*\\("
            + RANGE + "\\)[^。]{0,8}耕读天地[^。]{0,8}暂不开放");
    private static final Pattern COUNT = Pattern.compile(
            "(?:每笔最多|单次最多预约时长为)(\\d{1,2})小时[，,]每人(?:一天|每天)最多(?:可)?预约(\\d{1,2})次");
    private static final Pattern ADVANCE = Pattern.compile("从所选日期的前([两二]|\\d{1,2})日到当日");
    private static final Pattern CHECK_IN = Pattern.compile("预约开始前(\\d{1,2})分钟至开始后(\\d{1,2})分钟[^。]{0,12}扫桌面二维码签到");
    private static final Pattern LEAVE = Pattern.compile("临时离席先点暂离[，,](\\d{1,2})分钟内回来扫码");
    private static final Pattern VIOLATION = Pattern.compile("(\\d{1,3})天内累计(\\d{1,2})次违约会暂停预约(\\d{1,2})天");
    private static final Pattern CLEANUP_RULE = Pattern.compile(
            "考试季(?:期间)?[（(]?(\\d{1,2})月至次年(\\d{1,2})月[）)]?[^。\\r\\n]{0,40}"
                    + "每月最后一个(?:周五|星期五)[^。\\r\\n]{0,55}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu年M月d日");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("uuuu年M月");
    private static final String CURRENT_SEATS = "实时余座可在学习通或二楼预约屏查看。本人预约记录可在学习通核对。";

    private LibrarySeatReservation() {}

    static Optional<CampusSourcesReply> answer(SeatRequest request, List<KnowledgeSearchResult> candidates, LocalDate today) {
        var day = request.schedule().day();
        LocalDate date = day == null || day.date() == null ? today : day.date();
        boolean cleanup = request.topics().contains(LibraryOpeningQuestion.SeatTopic.CLEANUP);
        return candidates.stream()
                .filter(source -> officialSeatNotice(source)
                        && CampusSourcesReply.hasPublishedBody(source) && source.getPublishedAt() != null
                        && !source.getPublishedAt().toLocalDate().isAfter(today)
                        && (cleanup || !date.isBefore(source.getPublishedAt().toLocalDate())))
                .sorted(Comparator.comparing(KnowledgeSearchResult::getPublishedAt).reversed())
                .map(source -> CampusSourcesReply.noticeHandoff(describe(request, source, today), List.of(source), List.of()))
                .findFirst();
    }

    private static boolean officialSeatNotice(KnowledgeSearchResult source) {
        if (LibraryOpeningHours.activeReviewedSource(source, SOURCE)) return true;
        if (!CampusSourcesReply.canCite(source) || !CampusSourcesReply.isCurrentlyReviewed(source)) return false;
        URI url = URI.create(source.getSourceUrl());
        String title = source.getTitle();
        return "https".equals(url.getScheme()) && "tsg.tsguas.edu.cn".equals(url.getHost()) && url.getPath().startsWith("/info/")
                && title != null && title.contains("座位") && title.contains("预约");
    }

    static CampusSourcesReply holiday(SeatRequest request, NationalHolidaySources.HolidayPeriod national) {
        String label = national == null ? request.schedule().day().label() : national.name() + "假期";
        String note = label + "的座位预约时段暂未核实，请看馆方当期公告 [网络1]。";
        if (national == null)
            return CampusSourcesReply.sourcesOnlyReply(note, List.of(), List.of(LibraryOpeningHours.noticeIndex()));
        String dates = national.from().equals(national.to()) ? national.from().toString() : national.from() + " 至 " + national.to();
        return CampusSourcesReply.sourcesOnlyReply("全国" + national.name() + "放假时段为 " + dates + " [资料1]。\n\n" + note,
                List.of(national.source()), List.of(LibraryOpeningHours.noticeIndex()));
    }

    static CampusSourcesReply unavailable() {
        return CampusSourcesReply.noticeHandoff("暂未核实到适用于所问时间的图书馆座位预约规则。可查看馆方公告。",
                List.of(), List.of(LibraryOpeningHours.noticeIndex()));
    }

    private static String describe(SeatRequest request, KnowledgeSearchResult source, LocalDate today) {
        String content = Normalizer.normalize(source.getContent(), Normalizer.Form.NFKC);
        var parts = new ArrayList<String>();
        for (var topic : LibraryOpeningQuestion.SeatTopic.values()) {
            if (!request.topics().contains(topic)) continue;
            String section = switch (topic) {
                case SCHEDULE -> schedule(request.schedule(), content);
                case BOOK -> booking(content);
                case CHECK_IN -> checkIn(content);
                case LEAVE -> match(LEAVE, content, "离席前先点「暂离」，在 %s 分钟内回来扫码。");
                case VIOLATION -> match(VIOLATION, content, "%s 天内累计 %s 次违约，暂停预约 %s 天。");
                case AVAILABILITY -> content.contains("余座和个人预约记录") ? CURRENT_SEATS : "";
                case WALK_IN -> content.contains("无人预约时可临时坐") || content.contains("座位暂无读者预约时,可临时使用")
                        ? "空着且无人预约的座位可以临时使用，遇到预约者请让座。" : "";
                case CLEANUP -> cleanup(request, source, content, today);
            };
            if (!section.isBlank()) parts.add(section);
        }
        return parts.isEmpty() ? "所问细则暂未从已核读内容中确认，可查看原通知及附件。" : String.join("\n\n", parts);
    }

    private static String booking(String content) {
        var parts = new ArrayList<String>();
        if (content.contains("学习通APP") && content.contains("二楼电梯对面"))
            parts.add("可在学习通预约，也可以到图书馆二楼电梯对面的屏幕选座。");
        else if (content.contains("手机预约渠道") && content.contains("二楼电梯对面"))
            parts.add("可用馆方的手机预约渠道，也可以到图书馆二楼电梯对面的屏幕选座。");
        String advance = match(ADVANCE, content, "可从所选日期前 %s 日起预约，当天也可以约。");
        String count = match(COUNT, content, "单次最多 %s 小时，每人每天最多 %s 次。");
        if (!advance.isEmpty()) parts.add(advance);
        if (content.contains("时间按半小时选") || content.contains("预约时长以0.5小时为单位"))
            parts.add("时段按半小时选择。");
        if (!count.isEmpty()) parts.add(count);
        return String.join("", parts);
    }

    private static String checkIn(String content) {
        String time = match(CHECK_IN, content, "在预约开始前 %s 分钟至开始后 %s 分钟内扫桌面二维码签到。");
        return content.contains("超时座位会释放并记违约") ? time + "超时会释放座位并记录违约。" : time;
    }

    private static String match(Pattern rule, String content, String sentence) {
        var found = rule.matcher(content);
        if (!found.find()) return "";
        Object[] values = new Object[found.groupCount()];
        for (int index = 0; index < values.length; index++) {
            String value = found.group(index + 1);
            values[index] = ("两".equals(value) || "二".equals(value)) ? "2" : value;
        }
        return String.format(java.util.Locale.ROOT, sentence, values);
    }

    private static String schedule(LibraryOpeningQuestion question, String content) {
        var windows = WINDOWS.matcher(content);
        if (!windows.find()) {
            windows = NOTICE_WINDOWS.matcher(content);
            if (!windows.find()) return "";
        }
        try {
            Window weekday = new Window(windows.group(1), windows.group(2));
            Window weekend = new Window(windows.group(3), windows.group(4));
            return describeSchedule(question, weekday, weekend);
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }

    private static String cleanup(SeatRequest request, KnowledgeSearchResult source, String content, LocalDate today) {
        var rule = CLEANUP_RULE.matcher(content);
        if (!rule.find()) return "";
        String clause = rule.group();
        if (!clause.contains("预约区") || !clause.contains("物品") || !clause.contains("违规占") || !clause.contains("清理"))
            return "";
        int firstMonth = Integer.parseInt(rule.group(1)), lastMonth = Integer.parseInt(rule.group(2));
        if (firstMonth > 12 || lastMonth < 1 || firstMonth <= lastMonth) return "";
        LocalDate published = source.getPublishedAt().toLocalDate();
        int startYear = published.getYear() - (published.getMonthValue() <= lastMonth ? 1 : 0);
        var first = YearMonth.of(startYear, firstMonth);
        var last = YearMonth.of(startYear + 1, lastMonth);
        String scope = "该公告的例行清理安排覆盖 " + MONTH.format(first) + "至" + MONTH.format(last) + "。";
        if (request.schedule().day() != null && request.schedule().day().holiday() != null)
            return scope + "涉及假日调整，请查看馆方当期通知。";
        var requestedMonth = request.cleanupMonth();
        if (requestedMonth != null) {
            var month = requestedMonth.inSeason(first);
            var day = lastFriday(month);
            if (month.isBefore(first) || month.isAfter(last) || !withinPublishedWindow(day, source))
                return scope + "所问月份的安排请以馆方当期通知为准。";
            return cleanupDate("馆方公告所列的当月清理日为 ", day);
        }
        for (YearMonth month = first; !month.isAfter(last); month = month.plusMonths(1)) {
            LocalDate day = lastFriday(month);
            if (day.isBefore(today) || !withinPublishedWindow(day, source)) continue;
            return cleanupDate(day.equals(today) ? "今天是公告计划的清理日，" : "按公告，下一次例行清理是 ", day);
        }
        return scope + "下一次安排请查看馆方公告。";
    }

    private static LocalDate lastFriday(YearMonth month) {
        return month.atDay(1).with(TemporalAdjusters.lastInMonth(DayOfWeek.FRIDAY));
    }

    private static boolean withinPublishedWindow(LocalDate date, KnowledgeSearchResult source) {
        return !date.isBefore(source.getPublishedAt().toLocalDate())
                && (source.getEffectiveAt() == null || !date.isBefore(source.getEffectiveAt().toLocalDate()))
                && (source.getExpiresAt() == null || date.isBefore(source.getExpiresAt().toLocalDate()));
    }

    private static String cleanupDate(String introduction, LocalDate day) {
        return introduction + DATE.format(day) + "（周五）。安排涉及预约区违规占座的物品，具体执行时刻以馆方当期通知为准。";
    }

    private static String describeSchedule(LibraryOpeningQuestion question, Window weekday, Window weekend) {
        var day = question.day();
        Space space = question.space();
        if (space == Space.READING || space == Space.UNKNOWN || question.floor().startsWith("B")) {
            return "这份公告列出的预约区是二楼后大厅和指定的耕读天地。你问的楼层或房间请按学习通中的区域名称核对。";
        }
        if (day == null) {
            return "周一至周五的座位预约时段是 " + weekday.label() + "，包括二楼后大厅和指定的耕读天地。"
                    + "周六、周日二楼后大厅可预约 " + weekend.label() + "，耕读天地暂停开放。";
        }
        Window selected = day.offDay() ? weekend : weekday;
        if (day.offDay() && space == Space.STUDY_ROOM) {
            return day.label() + "耕读天地暂停开放，二楼后大厅的座位预约时段为 " + selected.label() + "。";
        }
        String area = switch (space) {
            case BACK_HALL -> "二楼后大厅";
            case STUDY_ROOM -> question.floor() + "耕读天地";
            default -> day.offDay() ? "二楼后大厅" : "二楼后大厅和指定的耕读天地";
        };
        String reply = day.label() + area + "的座位预约时段为 " + selected.label() + "。";
        if (!question.approximate() && question.times().size() == 1) {
            var span = question.times().get(0);
            if (span.from() == span.to()) {
                reply += LibraryOpeningHours.clock(span.from()) + (span.from() >= selected.start() && span.from() < selected.end()
                        ? " 在公告所列预约时段内。" : " 超出公告所列预约时段。");
            }
        }
        return reply;
    }

    private record Window(int start, int end) {
        Window(String start, String end) {
            this(LibraryOpeningHours.minute(start), LibraryOpeningHours.minute(end));
            if (start() >= end()) throw new IllegalArgumentException("Invalid seat window");
        }
        String label() {
            return LibraryOpeningHours.clock(start) + "–" + LibraryOpeningHours.clock(end);
        }
    }
}
