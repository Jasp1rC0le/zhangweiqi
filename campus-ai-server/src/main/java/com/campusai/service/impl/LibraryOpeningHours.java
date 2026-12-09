package com.campusai.service.impl;

import com.campusai.knowledge.KnowledgeFreshness;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.LibraryOpeningQuestion;
import com.campusai.search.LibraryOpeningQuestion.ClockSpan;
import com.campusai.search.LibraryOpeningQuestion.Day;
import com.campusai.search.LibraryOpeningQuestion.Space;
import com.campusai.search.model.WebSearchResult;

import java.net.URI;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Evaluates physical library hours from the school's checked, published timetable. */
final class LibraryOpeningHours {
    static final String SOURCE = "https://tsg.tsguas.edu.cn/info/5756/7893.htm";
    static final String SOURCE_QUERY = "图书馆开馆时间 自主学习空间 耕读天地";
    private static final String RANGE = "(\\d{1,2}:\\d{2})\\s*[—–－至-]\\s*(\\d{1,2}:\\d{2})";
    private static final String SEPARATOR = "[；;，,。]\\s*";
    private static final String WEEKDAY = "(?:周一至周五|工作日|平日)\\s*" + RANGE + SEPARATOR;
    private static final String OFF_DAYS = "(?:周六日|周六、周日|周末)及法定节假日\\s*";
    private static final String EXAM_SEASON = "(?:时间表另列)?(?:考试季6月、12月|6月、12月考试季)\\s*";
    private static final Pattern STUDY = Pattern.compile(
            "二、三楼自主学习空间[：:]\\s*" + WEEKDAY + OFF_DAYS + RANGE
                    + SEPARATOR + EXAM_SEASON + RANGE);
    private static final Pattern READING = Pattern.compile(
            "四楼文社馆、五楼专业馆、六楼科技馆的阅览区和书库[：:]\\s*" + WEEKDAY + OFF_DAYS + "不开放");
    private static final Pattern ROOMS = Pattern.compile(
            "耕读天地[^\\r\\n：:]{0,100}[：:]\\s*" + WEEKDAY + OFF_DAYS + "不开放");
    private static final Pattern CLEARING = Pattern.compile("闭馆前\\s*(\\d{1,2})\\s*分钟开始清场提示");
    private static final String NOTICES = "https://tsg.tsguas.edu.cn/xwzx/tzgg.htm";
    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("uuuu年M月d日");

    private LibraryOpeningHours() {}

    static Optional<CampusSourcesReply> answer(LibraryOpeningQuestion question, List<KnowledgeSearchResult> candidates) {
        if (question.day().holiday() != null) return Optional.empty();
        return reviewedSchedule(candidates).map(table -> {
            var day = question.day();
            String date = day.date() == null ? "" : "所问日期为 " + LONG_DATE.format(day.date()) + "。";
            boolean examHours = day.examSeason() && List.of(Space.STUDY, Space.LIBRARY, Space.BACK_HALL).contains(question.space());
            String timing = examHours ? "按图书馆官网公布的常规表计算，二、三楼自习区采用表内考试季时段。"
                    : "按图书馆官网公布的常规表计算。";
            String answer = table.schedule().describe(question) + "\n\n" + date + timing
                    + "当天如有节假日或临时调整，以馆方公告为准。";
            return CampusSourcesReply.noticeHandoff(answer, List.of(table.source()), List.of());
        });
    }

    private record ReviewedSchedule(Schedule schedule, KnowledgeSearchResult source) {}

    private static Optional<ReviewedSchedule> reviewedSchedule(List<KnowledgeSearchResult> candidates) {
        return candidates.stream()
                .filter(source -> activeReviewedSource(source, SOURCE))
                .flatMap(source -> read(source.getContent()).map(schedule -> new ReviewedSchedule(schedule, source)).stream())
                .findFirst();
    }

    static CampusSourcesReply holidayAnswer(LibraryOpeningQuestion question, NationalHolidaySources.HolidayPeriod holiday,
                                            Function<String, List<KnowledgeSearchResult>> search) {
        String from = LONG_DATE.format(holiday.from());
        String to = holiday.from().getYear() != holiday.to().getYear()
                ? LONG_DATE.format(holiday.to()) : holiday.to().getMonthValue() + "月" + holiday.to().getDayOfMonth() + "日";
        String range = holiday.from().equals(holiday.to()) ? from : from + "至" + to;
        String date = question.day().date() == null ? "" : LONG_DATE.format(question.day().date()) + "在这一假期内。";
        String answer = "国务院公布的" + holiday.name() + "放假时段为" + range + " [资料1]。" + date;
        int year = holiday.to().getYear();
        var notice = search.apply("图书馆 " + year + "年 " + holiday.name() + " 假期开馆时间调整 开放区域").stream()
                .filter(source -> isHolidayOpeningNotice(source, year, holiday.name()))
                .findFirst();
        if (notice.isPresent()) {
            return CampusSourcesReply.sourcesOnlyReply(answer + "\n\n馆方已公布该假期的开放安排。具体日期、区域和服务时段请查看这份通知 [资料2]。",
                    List.of(holiday.source(), notice.get()), List.of());
        }
        answer += "\n\n目前未核实到馆方这段假期的专门开放通知。具体安排请看图书馆公告 [网络1]。";
        var table = question.space() == Space.BACK_HALL ? Optional.<ReviewedSchedule>empty() : reviewedSchedule(search.apply(SOURCE_QUERY));
        if (table.isEmpty()) return CampusSourcesReply.sourcesOnlyReply(answer, List.of(holiday.source()), List.of(noticeIndex()));

        // The ordinary holiday timetable does not establish availability on a named date.
        var reference = new LibraryOpeningQuestion(new Day("节假日", true, false, null),
                question.space(), question.floor(), List.of(), false);
        return CampusSourcesReply.sourcesOnlyReply(answer + "\n\n馆方常规节假日时段供参考 [资料2]。\n"
                + table.get().schedule().describe(reference), List.of(holiday.source(), table.get().source()), List.of(noticeIndex()));
    }

    private static boolean isHolidayOpeningNotice(KnowledgeSearchResult source, int year, String holiday) {
        if (!CampusSourcesReply.canCite(source) || !CampusSourcesReply.isCurrentlyReviewed(source)
                || !CampusSourcesReply.hasPublishedBody(source)) return false;
        URI uri = URI.create(source.getSourceUrl());
        String title = source.getTitle();
        String name = holiday.endsWith("节") ? holiday.substring(0, holiday.length() - 1) : holiday;
        return "https".equals(uri.getScheme()) && "tsg.tsguas.edu.cn".equals(uri.getHost())
                && uri.getPath().startsWith("/info/") && title != null
                && title.contains(year + "年") && title.contains(name)
                && (title.contains("开馆") || title.contains("开放") || title.contains("闭馆"));
    }

    static CampusSourcesReply holidayUnavailable(LibraryOpeningQuestion question) {
        return CampusSourcesReply.noticeHandoff("暂未核实到" + question.day().label()
                + "的图书馆开放安排。可以到图书馆公告栏核对。", List.of(), List.of(noticeIndex()));
    }

    static boolean activeReviewedSource(KnowledgeSearchResult source, String url) {
        // The editorial review deadline is distinct from the notice's business validity.
        return url.equals(source.getSourceUrl()) && CampusSourcesReply.canCite(source)
                && source.getBusinessStatus() == KnowledgeFreshness.BusinessStatus.ACTIVE
                && source.getReviewStatus() != KnowledgeFreshness.ReviewStatus.UNREVIEWED;
    }

    static CampusSourcesReply unavailable() {
        return CampusSourcesReply.noticeHandoff("这次未能核对图书馆的常规开放表。出发前可以查看馆方公告。", List.of(), List.of(noticeIndex()));
    }

    static WebSearchResult noticeIndex() {
        return new WebSearchResult("图书馆通知公告", NOTICES, "", "", WebSearchResult.Evidence.OFFICIAL_INDEX_LINK);
    }

    private static Optional<Schedule> read(String content) {
        if (content == null) return Optional.empty();
        var study = STUDY.matcher(content);
        var reading = READING.matcher(content);
        var rooms = ROOMS.matcher(content);
        var clearing = CLEARING.matcher(content);
        if (!study.find() || !reading.find() || !rooms.find() || !clearing.find()) return Optional.empty();
        try {
            int clearance = Integer.parseInt(clearing.group(1));
            if (clearance < 1 || clearance > 60) return Optional.empty();
            return Optional.of(new Schedule(window(study.group(1), study.group(2), clearance),
                    window(study.group(3), study.group(4), clearance),
                    window(study.group(5), study.group(6), clearance),
                    window(reading.group(1), reading.group(2), clearance),
                    window(rooms.group(1), rooms.group(2), clearance)));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static Opens window(String from, String to, int clearance) {
        int start = minute(from), end = minute(to);
        if (end - start <= clearance) throw new IllegalArgumentException("Invalid library opening window");
        return new Opens(start, end, end - clearance);
    }

    static int minute(String time) {
        var fields = time.split(":");
        int h = Integer.parseInt(fields[0]), m = Integer.parseInt(fields[1]);
        if (h > 23 || m > 59) throw new IllegalArgumentException("Invalid library clock");
        return h * 60 + m;
    }

    static String clock(int minutes) {
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }

    private enum Availability { BEFORE_OPENING, OPEN, CLEARING, CLOSED }

    private record Opens(int start, int end, int clearing) {
        String label() { return clock(start) + "–" + clock(end); }
        Availability at(int time) {
            if (time < start) return Availability.BEFORE_OPENING;
            if (time >= end) return Availability.CLOSED;
            return time < clearing ? Availability.OPEN : Availability.CLEARING;
        }
    }

    private record Schedule(Opens weekday, Opens offDay, Opens exams, Opens reading, Opens rooms) {
        Opens forArea(Space area, Day day) {
            return switch (area) {
                case STUDY, LIBRARY -> day.examSeason() ? exams : day.offDay() ? offDay : weekday;
                case READING -> day.offDay() ? null : reading;
                case STUDY_ROOM -> day.offDay() ? null : rooms;
                case BACK_HALL, UNKNOWN -> null;
            };
        }

        String describe(LibraryOpeningQuestion q) {
            if (q.space() == Space.BACK_HALL) {
                return "常规开馆表列出了" + q.day().label() + "二、三楼自习区的开放时段 "
                        + forArea(Space.STUDY, q.day()).label()
                        + "。二楼后大厅的单独开闭馆时间请向馆方核对。";
            }
            String floor = q.floor();
            String label = switch (q.space()) {
                case STUDY, LIBRARY -> (floor.isEmpty() ? "二、三楼" : floor) + "自主学习空间";
                case READING -> (floor.isEmpty() ? "四至六楼" : floor) + "阅览区和书库";
                case STUDY_ROOM -> floor + "耕读天地";
                case BACK_HALL -> "二楼后大厅";
                case UNKNOWN -> floor.isEmpty() ? "你问的区域" : floor;
            };
            if (q.space() == Space.UNKNOWN) {
                return "馆方常规表无法确认" + label + "这项服务的开放时间。表中列有二、三楼自主学习空间、四至六楼阅览区和书库，以及耕读天地。";
            }
            var window = forArea(q.space(), q.day());
            if (window == null) return q.day().label() + label + "按常规安排不开放。";

            if (q.times().isEmpty() && q.space() == Space.LIBRARY) {
                return q.day().label() + "的开放安排按区域区分。\n\n- 二、三楼自主学习空间 " + describeWindow(window)
                        + "\n- 四至六楼阅览区和书库 " + describeWindow(forArea(Space.READING, q.day()))
                        + "\n- 耕读天地 " + describeWindow(forArea(Space.STUDY_ROOM, q.day()));
            }
            String hours = q.day().label() + label + "开放 " + window.label() + "，" + clock(window.clearing()) + " 起提示清场。";
            if (q.times().isEmpty()) return hours;
            if (q.approximate()) {
                return hours + "如果你说的是临近闭馆的时刻，建议在清场提示前到馆。";
            }
            var times = new ArrayList<String>();
            for (ClockSpan span : q.times()) times.add(describeTime(span, window));
            return q.day().label() + " " + String.join("\n", times) + "\n\n" + hours;
        }

        private static String describeWindow(Opens opens) {
            return opens == null ? "不开放" : opens.label() + "，" + clock(opens.clearing()) + " 起提示清场";
        }

        private static String describeTime(ClockSpan span, Opens window) {
            Availability start = window.at(span.from()), end = window.at(span.to());
            String label = clock(span.from()) + (span.from() == span.to() ? "" : span.to() == 1439 ? "以后" : "–" + clock(span.to()));
            if (start != end) {
                int arrival = Math.max(span.from(), window.start());
                if (arrival < window.clearing()) return label + " 可在 " + clock(arrival)
                        + " 至 " + clock(window.clearing()) + " 清场提示前到馆。";
                return label + " 涵盖了清场和闭馆，建议在 " + clock(window.clearing()) + " 前到馆。";
            }
            return label + switch (start) {
                case BEFORE_OPENING -> " 还未到开放时间。";
                case OPEN -> " 在开放时段，可按常规安排前往。";
                case CLEARING -> " 已开始清场提示，建议提前到馆。";
                case CLOSED -> span.from() == window.end()
                        ? " 已到闭馆时间，该区域停止开放。"
                        : " 已过闭馆时间，该区域停止开放。";
            };
        }
    }
}
