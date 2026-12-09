package com.campusai.service.impl;

import com.campusai.knowledge.HolidayScheduleQuery;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.message.entity.AiMessage;
import com.campusai.search.PublicSourceExcerpt;

import java.net.URI;
import java.time.LocalDate;
import java.time.Month;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.campusai.knowledge.HolidayScheduleQuery.HOLIDAYS;

final class NationalHolidaySources {
    private static final Pattern HOLIDAY = Pattern.compile(HOLIDAYS);
    private static final Pattern NATIONAL_WORK = Pattern.compile("补班|调休|补休|上班");
    private static final Pattern ASKS_ABOUT_CLASSES = Pattern.compile("课表|有课|上课|调课|停课|补课");
    private static final Pattern CLASS_ARRANGEMENT = Pattern.compile("课程安排|调课|停课|补课|正常上课|按[^，。！？]{0,24}(?:课表|上课)");
    private static final Pattern FACILITY_NOTICE = Pattern.compile("图书馆|开馆|闭馆|食堂|宿舍|医务室|门诊|校车|营业");
    private static final Pattern DATED_PASSAGE = Pattern.compile("\\d{1,2}\\s*月\\s*\\d{1,2}[日号]");
    private static final String ACADEMIC_OFFICE = "[教务处](https://jwc.tsguas.edu.cn/)通知和本人课表";
    private static final Pattern OFFICIAL_TITLE = Pattern.compile("国务院办公厅关于(20\\d{2})年部分节假日安排的通知");
    private static final String DATE = "\\d{4}-\\d{2}-\\d{2}";
    private static final Pattern ROW = Pattern.compile("(" + HOLIDAYS + ")\\s*\\|\\s*(" + DATE + ")\\s*\\|\\s*("
            + DATE + ")\\s*\\|\\s*(无|" + DATE + "(?:\\s*,\\s*" + DATE + ")*)");
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("M月d日");

    private NationalHolidaySources() {}

    private record DayRange(LocalDate from, LocalDate to, List<LocalDate> workDays) {}
    private record Calendar(int year, Map<String,DayRange> days, KnowledgeSearchResult source) {}
    record HolidayPeriod(String name, LocalDate from, LocalDate to, KnowledgeSearchResult source) {}

    static Optional<HolidayPeriod> holidayOn(LocalDate date, Function<String,List<KnowledgeSearchResult>> sources) {
        var inYear = load(date.getYear(), sources).flatMap(calendar -> periodAt(calendar, date));
        if (inYear.isPresent() || date.getMonth() != Month.DECEMBER) return inYear;
        return load(date.getYear() + 1, sources).flatMap(calendar -> periodAt(calendar, date));
    }

    static Optional<HolidayPeriod> namedHoliday(String name, Integer year, LocalDate today,
                                                 Function<String,List<KnowledgeSearchResult>> sources) {
        if (!HOLIDAY.matcher(name).matches()) return Optional.empty();
        int specified = year == null ? today.getYear() : year;
        var calendar = load(specified, sources);
        if (year == null && calendar.map(value -> value.days().get(name).to().isBefore(today)).orElse(false))
            calendar = load(specified + 1, sources);
        return calendar.map(value -> period(value, name));
    }

    private static Optional<HolidayPeriod> periodAt(Calendar calendar, LocalDate date) {
        return calendar.days().entrySet().stream().filter(entry ->
                        !date.isBefore(entry.getValue().from()) && !date.isAfter(entry.getValue().to()))
                .map(entry -> period(calendar, entry.getKey())).findFirst();
    }

    private static HolidayPeriod period(Calendar calendar, String name) {
        var dates = calendar.days().get(name);
        return new HolidayPeriod(name, dates.from(), dates.to(), calendar.source());
    }

    static CampusSourcesReply answer(String question, List<AiMessage> history, LocalDate today,
                                    Function<String,List<KnowledgeSearchResult>> sources, BooleanSupplier zhongde) {
        var query = HolidayScheduleQuery.resolve(question, history, today);
        if (query == null || query.campus() && !zhongde.getAsBoolean()) return null;
        if (query.campus() && query.holiday() == null) {
            return CampusSourcesReply.sourcesOnlyReply("你想核对哪个节假日的校内安排？可以告诉我年份和节日。",
                    List.of(), List.of());
        }

        int firstYear = query.year() == null ? query.askedOn().getYear() : query.year();
        var calendar = load(firstYear, sources);
        if (query.year() == null && query.holiday() != null
                && calendar.map(c -> c.days().get(query.holiday()).to().isBefore(query.askedOn())).orElse(false)) {
            firstYear++;
            calendar = load(firstYear, sources);
        }
        String subject = firstYear + "年" + (query.holiday() == null ? "节假日" : query.holiday());
        var schoolSources = query.campus() ? campusSources(firstYear, query.holiday(), sources) : List.<KnowledgeSearchResult>of();
        if (!schoolSources.isEmpty()) return campusAnswer(subject + " " + question, schoolSources);

        String campusNote = query.campus()
                ? "校内" + subject + "停课、补课安排请核对" + ACADEMIC_OFFICE + "。"
                        + "暂未核实到对应的校方通知。"
                : "";
        if (calendar.isEmpty()) {
            String missing = "暂未核实到" + subject + "的全国放假调休公告。";
            return CampusSourcesReply.sourcesOnlyReply(campusNote.isEmpty() ? missing : campusNote + "\n\n" + missing,
                    List.of(), List.of());
        }
        Calendar verified = calendar.get();
        String answer;
        if (query.holiday() == null) {
            List<String> lines = verified.days().entrySet().stream()
                    .map(entry -> "- " + entry.getKey() + " " + describe(entry.getValue()))
                    .toList();
            answer = verified.year() + "年全国放假调休安排 [资料1]\n\n" + String.join("\n", lines);
        } else {
            var days = verified.days().get(query.holiday());
            String noWorkDays = days.workDays().isEmpty()
                    && NATIONAL_WORK.matcher(question).find() ? "通知未列补班日期。" : "";
            answer = verified.year() + "年全国" + query.holiday() + " " + describe(days) + noWorkDays + " [资料1]";
        }
        return CampusSourcesReply.sourcesOnlyReply(campusNote.isEmpty() ? answer : campusNote + "\n\n" + answer,
                List.of(verified.source()), List.of());
    }

    private static Optional<Calendar> load(int year, Function<String,List<KnowledgeSearchResult>> sources) {
        var matches = sources.apply(year + "年 国务院办公厅 全国 部分节假日安排 放假调休")
                .stream().filter(CampusSourcesReply::isCurrentlyReviewed).filter(CampusSourcesReply::canCite)
                .filter(source -> "国务院办公厅".equals(source.getSourceDepartment()) && officialHost(source.getSourceUrl()))
                .map(source -> readCalendar(year, source)).flatMap(Optional::stream).toList();
        if (matches.isEmpty() || matches.stream().anyMatch(candidate -> !candidate.days().equals(matches.get(0).days())))
            return Optional.empty();
        return Optional.of(matches.get(0));
    }

    private static Optional<Calendar> readCalendar(int year, KnowledgeSearchResult source) {
        if (source.getTitle() == null || source.getContent() == null) return Optional.empty();
        var title = OFFICIAL_TITLE.matcher(source.getTitle().trim());
        if (!title.matches() || !title.group(1).equals(Integer.toString(year))) return Optional.empty();
        var rows = ROW.matcher(source.getContent());
        Map<String,DayRange> days = new LinkedHashMap<>();
        try {
            while (rows.find()) {
                LocalDate first = LocalDate.parse(rows.group(2)), last = LocalDate.parse(rows.group(3));
                List<LocalDate> work = "无".equals(rows.group(4)) ? List.of()
                        : Stream.of(rows.group(4).split(",")).map(String::trim).map(LocalDate::parse).toList();
                boolean crossesNewYear = "元旦".equals(rows.group(1)) && first.getYear()==year-1 && first.getMonthValue()==12;
                if (first.getYear()!=year && !crossesNewYear || last.getYear()!=year || last.isBefore(first)
                        || ChronoUnit.DAYS.between(first,last)>13 || work.stream().anyMatch(day ->
                        day.getYear()!=year || !day.isBefore(first) && !day.isAfter(last))
                        || days.putIfAbsent(rows.group(1),new DayRange(first,last,work))!=null) return Optional.empty();
            }
        } catch (java.time.DateTimeException invalid) {
            return Optional.empty();
        }
        if (days.size()!=7) return Optional.empty();
        return Optional.of(new Calendar(year, days, source));
    }

    private static boolean officialHost(String url) {
        if (url == null) return false;
        URI uri = URI.create(url);
        return "https".equals(uri.getScheme()) && uri.getUserInfo() == null && List.of(
                "www.gov.cn", "www.beijing.gov.cn", "chinajob.mohrss.gov.cn").contains(uri.getHost());
    }

    private static String describe(DayRange days) {
        String from = (days.from().getYear()!=days.to().getYear() ? days.from().getYear()+"年" : "") + MONTH_DAY.format(days.from());
        String dates = days.from().equals(days.to()) ? from : from + "至" + MONTH_DAY.format(days.to());
        long length = ChronoUnit.DAYS.between(days.from(), days.to()) + 1;
        var work = days.workDays().stream().map(MONTH_DAY::format).toList();
        return dates + "放假，共" + length + "天。" + (work.isEmpty() ? "" : String.join("、",work) + "补班。");
    }

    private static List<KnowledgeSearchResult> campusSources(int year, String holiday,
                                                               Function<String,List<KnowledgeSearchResult>> sources) {
        if (holiday == null) return List.of();
        return sources.apply("天津中德应用技术大学 " + year + "年 " + holiday + " 放假 调课 通知").stream()
                .filter(CampusSourcesReply::isCurrentlyReviewed).filter(CampusSourcesReply::canCite)
                .filter(source -> isSchoolNotice(source, year, holiday)).toList();
    }

    private static boolean isSchoolNotice(KnowledgeSearchResult source, int year, String holiday) {
        URI uri = URI.create(source.getSourceUrl());
        String host = uri.getHost();
        String title = source.getTitle(), text = source.getContent();
        if (!"https".equals(uri.getScheme()) || host == null || !host.endsWith(".tsguas.edu.cn")
                || title == null || text == null || FACILITY_NOTICE.matcher(title).find()
                || !title.contains(year + "年") || !title.contains(holiday)) return false;
        boolean wholeSchool = "www.tsguas.edu.cn".equals(host) || "jwc.tsguas.edu.cn".equals(host)
                || title.startsWith("天津中德应用技术大学关于") || text.contains("各学院、部、所、处、室、中心");
        return wholeSchool && (title.contains("放假") || CLASS_ARRANGEMENT.matcher(title).find());
    }

    private static CampusSourcesReply campusAnswer(String question, List<KnowledgeSearchResult> sources) {
        boolean asksClasses = ASKS_ABOUT_CLASSES.matcher(question).find();
        for (var source : sources) {
            var excerpt = PublicSourceExcerpt.selectFromReferencedSource(question, source.getTitle(), source.getContent())
                    .filter(passage -> DATED_PASSAGE.matcher(passage.text()).find())
                    .filter(passage -> !asksClasses || CLASS_ARRANGEMENT.matcher(passage.text()).find());
            if (excerpt.isPresent()) {
                return CampusSourcesReply.noticeHandoff(excerpt.get().text(), List.of(source), List.of());
            }
        }
        return CampusSourcesReply.noticeHandoff("已查到校方假期通知。具体停课、补课日期请核对" + ACADEMIC_OFFICE + "。",
                List.of(sources.get(0)), List.of());
    }
}
