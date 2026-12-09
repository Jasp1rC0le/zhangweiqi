package com.campusai.search;

import com.campusai.knowledge.AcademicCalendarQuery;
import com.campusai.message.entity.AiMessage;

import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Extracts dates, clocks and places for a physical library opening-hours question. */
public record LibraryOpeningQuestion(Day day, Space space, String floor, List<ClockSpan> times, boolean approximate) {
    private static final String NUMERALS = "零一二三四五六七八九";
    private static final String DAYS = "一二三四五六日";
    private static final String NUMBER = "[0-9]{1,2}|[〇零一二两三四五六七八九十]{1,3}";
    private static final Pattern LIBRARY = Pattern.compile("图书馆|自主学习空间|耕读天地|文社馆|专业馆");
    private static final Pattern OUTSIDE = Pattern.compile(
            "校外|外校|其他学校|别的学校|国家图书馆|(?:市|区|县|少儿|公共)图书馆|天津图书馆|滨海图书馆");
    private static final Pattern OTHER_SERVICE = Pattern.compile(
            "借阅规则|几[本册]|借几|借多久|续借|还书|逾期|图书证|门禁|参观|带朋友|办证|打印|数据库|知网|下载"
                    + "|食堂|体育馆|体育场|教学楼|校门|宿舍|操场|怎么放假|放假安排|放几天|哪天放假|补班");
    private static final Pattern BOOKING_WORDS = Pattern.compile("座位|预约|选座|占座|有(?:空)?位|空座|余座|暂离|违约");
    private static final Pattern SEAT_QUESTION = Pattern.compile("座位|选座|占座|有(?:空)?位|空座|余座|暂离|违约|预约自习|自习预约");
    private static final Pattern PHYSICAL_HOURS = Pattern.compile("开馆|闭馆|开门|关门|营业|开吗|开不开|能进馆|能进去");
    private static final Pattern OTHER_SEAT = Pattern.compile("座位号|火车|高铁|车厢|航班|飞机|影院|医院|入馆预约|预约入馆|课堂|考勤|点名|上课|替我|帮我");
    private static final Pattern SEAT_METHOD = Pattern.compile("怎么约|怎么预约|如何预约|怎样预约|在哪.{0,3}预约|提前|多久能约|最多|几次|多长|多长时间|预约入口|预约方式|预约步骤|学习通");
    private static final Pattern SEAT_STATUS = Pattern.compile("余座|空座|剩.{0,4}座位|有(?:没有|无|多少|没有空|空)?位|预约记录|实时");
    private static final Pattern SEAT_WALK_IN = Pattern.compile("临时就座|先坐|没(?:有)?预约.{0,10}(?:能|可以)坐|无人预约|必须预约|一定要预约|预约了还能坐"
            + "|(?:座位|自习).{0,6}(?:需要|要)(?:先)?预约");
    private static final Pattern SEAT_CLEANUP = Pattern.compile(
            "清座|(?:清理|清走|收走)[^。！？]{0,12}(?:占座|预约区)|(?:占座|预约区)[^。！？]{0,12}(?:清理|清走|收走)");
    private static final Pattern SPECIAL = Pattern.compile(
            "临时|最新|新通知|有.{0,4}调整|暂停开放|什么时候恢复|寒假|暑假|考试周|调休|去年|历史");
    private static final Pattern HOLIDAY_NAME = Pattern.compile("元旦|春节|清明(?:节)?|五一(?:劳动节)?|劳动节|端午(?:节)?|中秋(?:节)?|国庆(?:节)?");
    private static final Pattern HOLIDAY_YEAR = Pattern.compile("(20\\d{2})年|明年|今年");
    private static final Pattern HOLIDAY_PART = Pattern.compile("当天|首日|前一天|后一天|节后|第[0-9一二三四五六七八九十]+天"
            + "|(?:" + HOLIDAY_NAME.pattern() + ")(?:假期)?(?:结束)?之?[前后]");
    private static final Pattern HOURS = Pattern.compile(
            "时间|几点|多晚|开馆|闭馆|开门|关门|清场|开放|营业|还开|开吗|开不开|进(?:得去|去|馆|门)|(?:能|可以)进|来得及|赶得上|能.{0,4}去|可以.{0,4}去|自习.{0,4}(?:可以|行不行)");
    private static final Pattern ASK_FOR_HOURS = Pattern.compile("几点|什么时候|开放时间|开闭馆时段|开到多晚");
    private static final Pattern FOLLOW_UP = Pattern.compile("^(?:那|还有|换成|如果|要是|我是说|说的是)|(?:呢|行吗|可以吗)[?？。！!]*$");
    private static final Pattern FLOOR = Pattern.compile("([1-9一二两三四五六七八九](?:[、,和及到至]?[1-9一二两三四五六七八九]){0,3})[楼层]");
    private static final Pattern ROOM = Pattern.compile("(?i)B(?:20[12]|30[1-4]|40[1-3])(?!\\d)");
    private static final Pattern BACK_HALL = Pattern.compile("(?:二|2)[楼层]后大厅");
    private static final Pattern STUDY = Pattern.compile("自习|自主学习|学习空间");
    private static final Pattern READING = Pattern.compile("阅览|书库|文社馆|专业馆|科技馆|借书");
    private static final Pattern EXAM_SEASON = Pattern.compile("考试季|(?<!\\d)(?:6|12)月|六月|十二月");
    private static final Pattern REGULAR_WEEKDAY = Pattern.compile("通常|一般|平常|平时|常规");
    private static final Pattern SPECIFIC_DATE = Pattern.compile(
            "(?:(20\\d{2})年)?(\\d{1,2})月(\\d{1,2})[日号]|(20\\d{2})-(\\d{1,2})-(\\d{1,2})");
    private static final Pattern WEEKDAY = Pattern.compile("(上周|下周|本周|这周|周|星期|礼拜)([一二三四五六日天])");
    private static final Pattern RELATIVE = Pattern.compile("今天|今日|今晚|今早|明天|明日|明晚|明早|后天|昨天|昨日|昨晚");
    private static final Pattern CLEANUP_MONTH = Pattern.compile(
            "(?<!\\d)(20\\d{2}年|前年|去年|今年|明年|后年)?(" + NUMBER + ")月|本月|这个月|下个月|上个月|下月|上月");
    private static final Pattern CLEANUP_NEXT = Pattern.compile("下(?:一)?次");
    private static final Pattern CLEANUP_DATE_FOLLOW_UP = Pattern.compile("^(?:那(?:么)?|再看|还有)?(?:"
            + CLEANUP_MONTH.pattern() + "|" + SPECIFIC_DATE.pattern() + "|" + RELATIVE.pattern()
            + "|" + CLEANUP_NEXT.pattern() + "|" + HOLIDAY_NAME.pattern()
            + "|(?:具体)?(?:几点|几号|哪天|什么时候)(?:清理|清座)?)(?:呢|吗)?[?？。！!]*$");
    private static final Pattern DAY_WINDOW = Pattern.compile("法定节假日|周末|工作日|平日|考试季");
    private static final Pattern CLOCK = Pattern.compile("(?<![0-9〇零一二两三四五六七八九十:])(" + NUMBER + ")"
            + "(?:(:)(\\d{1,2})(?!\\d)|点(半|[一二三]刻|多|左右|前后|" + NUMBER + ")?(?:分|钟|整)?)");
    private static final Pattern PM = Pattern.compile("下午|傍晚|晚上|夜里|深夜|今晚|明晚|昨晚|夜间");
    private static final Pattern AM = Pattern.compile("凌晨|清晨|上午|早上|早晨|明早|今早|早间|中午");
    private static final Pattern NOW = Pattern.compile("现在|此刻|这会儿|目前");
    private static final Pattern SINCE = Pattern.compile("^(?:以|之)?后");
    private static final Pattern NOT_A_CLOCK_POINT = Pattern.compile("^(?:以?前|之前|[到至](?:" + NUMBER + "))");
    private static final Pattern APPROXIMATE_PREFIX = Pattern.compile("(?:快|将近|接近|大约|大概|差不多)$");
    private static final Pattern APPROXIMATE_SUFFIX = Pattern.compile("^(?:左右|前后|上下)");
    private static final Pattern CLOCK_DATE = Pattern.compile("(?:" + SPECIFIC_DATE + ")|周六日|(?:" + WEEKDAY + ")");
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("M月d日");

    public enum Space { STUDY, READING, STUDY_ROOM, BACK_HALL, LIBRARY, UNKNOWN }
    public enum SeatTopic { SCHEDULE, BOOK, CHECK_IN, LEAVE, VIOLATION, AVAILABILITY, WALK_IN, CLEANUP }
    public record CleanupMonth(Integer year, int month) {
        public YearMonth inSeason(YearMonth start) {
            int resolvedYear = year != null ? year : start.getYear() + (month < start.getMonthValue() ? 1 : 0);
            return YearMonth.of(resolvedYear, month);
        }
    }
    public record SeatRequest(LibraryOpeningQuestion schedule, Set<SeatTopic> topics, CleanupMonth cleanupMonth) {}
    public record NamedHoliday(String name, Integer year) {}
    public record Day(String label, boolean offDay, boolean examSeason, LocalDate date, NamedHoliday holiday) {
        public Day(String label, boolean offDay, boolean examSeason, LocalDate date) {
            this(label, offDay, examSeason, date, null);
        }
    }
    /** Inclusive lower and upper minute bounds for phrases such as “九点多”. */
    public record ClockSpan(int from, int to) {}
    private record Timing(List<ClockSpan> spans, boolean approximate) {}
    private record Place(Space space, String floor) {}

    public static Optional<LibraryOpeningQuestion> parse(String question, List<AiMessage> history,
                                                         String resolved, LocalDateTime now) {
        String text = normalize(question);
        if (!eligible(text)) return Optional.empty();
        boolean namesLibrary = library(text);
        String interpretation = normalize(resolved);
        boolean interpretedHours = eligible(interpretation) && library(interpretation) && HOURS.matcher(interpretation).find();
        boolean asksAboutHours = HOURS.matcher(text).find() || interpretedHours && mentionsTimeOrPlace(text);
        boolean refersBack = FOLLOW_UP.matcher(text).find() || isBareChange(text);
        if (!namesLibrary && !refersBack) return Optional.empty();
        var turns = new ArrayList<>(List.of(text));
        if (!namesLibrary || refersBack) {
            if (!mentionsTimeOrPlace(text) && !asksAboutHours) return Optional.empty();
            if (!addLibraryContext(turns, history, PHYSICAL_HOURS.matcher(text).find()) && !namesLibrary)
                return Optional.empty();
        }
        // The model may clarify intent. Only user turns supply the place and time.
        if (!asksAboutHours && (!refersBack || !mentionsTimeOrPlace(text) || turns.size() == 1)) {
            return Optional.empty();
        }
        try {
            return Optional.of(readWindow(turns, now, true));
        } catch (DateTimeException | IllegalArgumentException ambiguous) {
            return Optional.empty();
        }
    }

    public static Optional<SeatRequest> parseSeatReservation(String question, List<AiMessage> history, LocalDateTime now) {
        String text = normalize(question);
        if (!seatAllowed(text)) return Optional.empty();
        boolean explicit = asksAboutSeats(text);
        var topics = seatTopics(text);
        boolean cleanupFollowUp = CLEANUP_DATE_FOLLOW_UP.matcher(text).matches();
        boolean reference = FOLLOW_UP.matcher(text).find() || isBareChange(text) || !topics.isEmpty() || cleanupFollowUp;
        if ((!explicit && !reference) || (!explicit && (PHYSICAL_HOURS.matcher(text).find()
                || library(text) && text.contains("开放"))))
            return Optional.empty();
        var turns = new ArrayList<>(List.of(text));
        if (!(explicit && library(text)) && !addSeatContext(turns, history, explicit))
            return Optional.empty();
        if (topics.isEmpty() && cleanupFollowUp) {
            var previousTopics = turns.stream().skip(1).map(LibraryOpeningQuestion::seatTopics)
                    .filter(known -> !known.isEmpty()).findFirst();
            if (previousTopics.filter(known -> known.contains(SeatTopic.CLEANUP)).isPresent()) topics.add(SeatTopic.CLEANUP);
            else if (!mentionsTimeOrPlace(text)) return Optional.empty();
        }
        if (topics.isEmpty()) {
            boolean schedule = reference || mentionsTimeOrPlace(text) || HOURS.matcher(text).find();
            topics.add(schedule ? SeatTopic.SCHEDULE : SeatTopic.BOOK);
        }
        try {
            var schedule = readWindow(turns, now, false);
            var month = topics.contains(SeatTopic.CLEANUP) ? cleanupMonth(turns, now.toLocalDate()) : null;
            return Optional.of(new SeatRequest(schedule, Set.copyOf(topics), month));
        } catch (DateTimeException | IllegalArgumentException ambiguous) {
            return Optional.empty();
        }
    }

    private static LibraryOpeningQuestion readWindow(List<String> turns, LocalDateTime now, boolean defaultToday) {
        Day selectedDay = null;
        Timing clock = time(turns.get(0), now);
        boolean asksHours = clock == null && ASK_FOR_HOURS.matcher(turns.get(0)).find();
        for (String turn : turns) {
            if (selectedDay == null) selectedDay = day(turn, now.toLocalDate());
            if (clock == null && !asksHours) clock = time(turn, now);
        }
        if (selectedDay == null && (defaultToday || clock != null)) selectedDay = onDate(now.toLocalDate(), "今天");
        Place place = place(turns);
        return new LibraryOpeningQuestion(selectedDay, place.space(), place.floor(),
                clock == null ? List.of() : clock.spans(), clock != null && clock.approximate());
    }

    private static boolean addLibraryContext(List<String> turns, List<AiMessage> history, boolean physicalSwitch) {
        for (int index = history.size() - 1; index >= 0 && turns.size() <= 4; index--) {
            var message = history.get(index);
            if (!"user".equals(message.getRole())) continue;
            String prior = normalize(message.getContent());
            if (physicalSwitch && seatAllowed(prior) && library(prior) && asksAboutSeats(prior)) {
                turns.add(prior);
                return true;
            }
            if (!eligible(prior)) break;
            if (library(prior) && HOURS.matcher(prior).find()) {
                turns.add(prior);
                return true;
            }
            if (!mentionsTimeOrPlace(prior) || (!FOLLOW_UP.matcher(prior).find() && !isBareChange(prior))) break;
            turns.add(prior);
        }
        // A short question is never attached across an intervening unrelated topic.
        turns.subList(1, turns.size()).clear();
        return false;
    }

    private static boolean addSeatContext(List<String> turns, List<AiMessage> history, boolean explicit) {
        boolean establishedSeatTopic = false;
        for (int index = history.size() - 1; index >= 0 && turns.size() <= 4; index--) {
            var message = history.get(index);
            if (!"user".equals(message.getRole())) continue;
            String prior = normalize(message.getContent());
            if (!seatAllowed(prior)) break;
            boolean priorSeat = asksAboutSeats(prior);
            if (library(prior)) {
                if (priorSeat || (explicit || establishedSeatTopic) && HOURS.matcher(prior).find()) {
                    turns.add(prior);
                    return true;
                }
                break;
            }
            boolean dateFollowUp = CLEANUP_DATE_FOLLOW_UP.matcher(prior).matches();
            if (!priorSeat && !FOLLOW_UP.matcher(prior).find() && !isBareChange(prior) && !dateFollowUp) break;
            if (!priorSeat && !mentionsTimeOrPlace(prior) && seatTopics(prior).isEmpty() && !dateFollowUp) break;
            establishedSeatTopic |= priorSeat;
            turns.add(prior);
        }
        return false;
    }

    private static EnumSet<SeatTopic> seatTopics(String text) {
        var topics = EnumSet.noneOf(SeatTopic.class);
        if (SEAT_CLEANUP.matcher(text).find()) topics.add(SeatTopic.CLEANUP);
        if (SEAT_METHOD.matcher(text).find()) topics.add(SeatTopic.BOOK);
        if (text.contains("签到") && !text.contains("课堂")) topics.add(SeatTopic.CHECK_IN);
        if (text.contains("暂离") || text.contains("离席")) topics.add(SeatTopic.LEAVE);
        if (text.contains("违约") || text.contains("黑名单")) topics.add(SeatTopic.VIOLATION);
        if (SEAT_STATUS.matcher(text).find()) topics.add(SeatTopic.AVAILABILITY);
        if (SEAT_WALK_IN.matcher(text).find()) topics.add(SeatTopic.WALK_IN);
        if (!topics.contains(SeatTopic.CLEANUP) && mentionsTimeOrPlace(text)
                && (HOURS.matcher(text).find() || text.contains("预约") && topics.isEmpty()))
            topics.add(SeatTopic.SCHEDULE);
        return topics;
    }

    private static boolean asksAboutSeats(String text) {
        return SEAT_QUESTION.matcher(text).find() || SEAT_CLEANUP.matcher(text).find()
                || text.contains("预约") && (BACK_HALL.matcher(text).find() || text.contains("耕读天地"))
                || text.contains("预约") && SEAT_METHOD.matcher(text).find();
    }

    private static CleanupMonth cleanupMonth(List<String> turns, LocalDate today) {
        for (String turn : turns) {
            if (CLEANUP_NEXT.matcher(turn).find()) return null;
            var month = CLEANUP_MONTH.matcher(turn);
            if (month.find()) {
                var selected = month.toMatchResult();
                if (month.find()) throw new IllegalArgumentException("Ambiguous cleanup month");
                if (selected.group(2) != null) {
                    int value = number(selected.group(2));
                    if (value < 1 || value > 12) throw new IllegalArgumentException("Invalid cleanup month");
                    Integer year = selected.group(1) == null ? null
                            : number(AcademicCalendarQuery.resolveRelativeYears(selected.group(1), today).replace("年", ""));
                    return new CleanupMonth(year, value);
                }
                String word = selected.group();
                var relative = YearMonth.from(today).plusMonths(word.startsWith("下") ? 1 : word.startsWith("上") ? -1 : 0);
                return new CleanupMonth(relative.getYear(), relative.getMonthValue());
            }
            if (SPECIFIC_DATE.matcher(turn).find() || RELATIVE.matcher(turn).find() || WEEKDAY.matcher(turn).find()) {
                var selected = day(turn, today);
                if (selected != null && selected.date() != null)
                    return new CleanupMonth(selected.date().getYear(), selected.date().getMonthValue());
            }
        }
        return null;
    }

    private static boolean seatAllowed(String text) {
        return allowedLibraryText(text) && !OTHER_SEAT.matcher(text).find();
    }

    private static boolean eligible(String value) {
        return allowedLibraryText(value) && !BOOKING_WORDS.matcher(value).find();
    }

    private static boolean allowedLibraryText(String value) {
        return !value.isEmpty() && value.length() <= 180
                && !OUTSIDE.matcher(value).find() && !PublicWebQueryPlanner.namesAnotherSchool(value)
                && !OTHER_SERVICE.matcher(value).find() && !SPECIAL.matcher(value).find()
                && !(HOLIDAY_NAME.matcher(value).find() && HOLIDAY_PART.matcher(value).find())
                && !(BACK_HALL.matcher(value).find() && (value.contains("耕读天地") || ROOM.matcher(value).find()))
                && !value.contains("翻译");
    }

    private static boolean library(String text) {
        return LIBRARY.matcher(text).find() || ROOM.matcher(text).find() || BACK_HALL.matcher(text).find();
    }

    private static boolean mentionsTimeOrPlace(String text) {
        return FLOOR.matcher(text).find() || ROOM.matcher(text).find() || CLOCK.matcher(text).find()
                || RELATIVE.matcher(text).find() || WEEKDAY.matcher(text).find()
                || SPECIFIC_DATE.matcher(text).find() || NOW.matcher(text).find() || READING.matcher(text).find()
                || DAY_WINDOW.matcher(text).find() || HOLIDAY_NAME.matcher(text).find();
    }

    private static boolean isBareChange(String value) {
        if (!mentionsTimeOrPlace(value)) return false;
        String remainder = value;
        for (var detail : List.of(SPECIFIC_DATE, WEEKDAY, DAY_WINDOW, RELATIVE, AM, PM, CLOCK, FLOOR, ROOM, NOW, READING,
                HOLIDAY_NAME, HOLIDAY_YEAR)) {
            remainder = detail.matcher(remainder).replaceAll("");
        }
        return remainder.matches("[、，,。！!？?：:]*");
    }

    private static Place place(List<String> turns) {
        var floors = new LinkedHashSet<Integer>();
        Space purpose = null;
        for (String turn : turns) {
            if (floors.isEmpty()) {
                var room = ROOM.matcher(turn);
                if (room.find()) return new Place(Space.STUDY_ROOM, room.group().toUpperCase(java.util.Locale.ROOT) + " ");
                FLOOR.matcher(turn).results().forEach(match -> match.group(1).codePoints()
                        .filter(c -> Character.isDigit(c) || NUMERALS.indexOf(c) >= 0 || c == '两')
                        .map(c -> number(Character.toString(c))).forEach(floors::add));
            }
            if (purpose != null) continue;
            if (BACK_HALL.matcher(turn).find()) purpose = Space.BACK_HALL;
            else if (turn.contains("耕读天地")) purpose = Space.STUDY_ROOM;
            else if (READING.matcher(turn).find() && STUDY.matcher(turn).find()) purpose = Space.UNKNOWN;
            else if (READING.matcher(turn).find()) purpose = Space.READING;
            else if (STUDY.matcher(turn).find()) purpose = Space.STUDY;
        }
        String floor = floors.isEmpty() ? "" : String.join("、",
                floors.stream().map(n -> Character.toString(NUMERALS.charAt(n))).toList()) + "楼";
        boolean studyFloors = !floors.isEmpty() && floors.stream().allMatch(n -> n == 2 || n == 3);
        boolean collectionFloors = !floors.isEmpty() && floors.stream().allMatch(n -> n >= 4 && n <= 6);
        if (purpose == null) purpose = studyFloors ? Space.STUDY : collectionFloors ? Space.READING : Space.LIBRARY;
        if (!floors.isEmpty() && switch (purpose) {
            case STUDY -> !studyFloors;
            case READING -> !collectionFloors;
            case STUDY_ROOM -> floors.stream().anyMatch(n -> n < 2 || n > 4);
            case BACK_HALL -> !floors.equals(java.util.Set.of(2));
            case LIBRARY, UNKNOWN -> true;
        }) return new Place(Space.UNKNOWN, floor);
        return new Place(purpose, floor);
    }

    private static Day day(String text, LocalDate today) {
        var date = SPECIFIC_DATE.matcher(text);
        if (date.find()) {
            boolean iso = date.group(4) != null;
            int year = iso ? number(date.group(4)) : date.group(1) == null ? today.getYear() : number(date.group(1));
            LocalDate value = LocalDate.of(year, number(date.group(iso ? 5 : 2)), number(date.group(iso ? 6 : 3)));
            return onDate(value, value.format(MONTH_DAY) + dayName(value));
        }
        var holiday = namedHoliday(text, today);
        if (holiday != null) {
            String label = (holiday.year() == null ? "" : holiday.year() + "年") + holiday.name();
            return new Day(label, true, false, null, holiday);
        }
        boolean exam = EXAM_SEASON.matcher(text).find();
        if (text.contains("法定节假日")) return new Day("法定节假日", true, false, null);
        if (text.contains("周末") || text.contains("周六日")) return new Day("周末", true, exam, null);
        if (text.contains("工作日") || text.contains("平日") || text.contains("周一至周五"))
            return new Day("工作日", false, exam, null);
        var relative = RELATIVE.matcher(text);
        if (relative.find()) {
            var word = relative.group();
            int offset = word.startsWith("明") ? 1 : word.startsWith("昨") ? -1 : word.equals("后天") ? 2 : 0;
            return onDate(today.plusDays(offset), offset == 1 ? "明天" : offset == 2 ? "后天" : offset < 0 ? "昨天" : "今天");
        }
        var weekday = WEEKDAY.matcher(text);
        if (weekday.find()) {
            var weekdayName = weekday.group(2).replace('天', '日');
            var target = DayOfWeek.of(DAYS.indexOf(weekdayName) + 1);
            String scope = weekday.group(1);
            if (REGULAR_WEEKDAY.matcher(text).find() && Set.of("周", "星期", "礼拜").contains(scope)) {
                return new Day((exam ? "考试季" : "常规") + "周" + weekdayName,
                        target == DayOfWeek.SATURDAY || target == DayOfWeek.SUNDAY, exam, null);
            }
            var day = switch (scope) {
                case "上周", "下周", "本周", "这周" -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        .plusWeeks(scope.equals("上周") ? -1 : scope.equals("下周") ? 1 : 0).plusDays(target.getValue() - 1);
                default -> today.with(TemporalAdjusters.nextOrSame(target));
            };
            return new Day(scope + weekdayName, offDay(day), exam || examMonth(day), day);
        }
        return exam ? new Day("考试季", false, true, null) : null;
    }

    private static Day onDate(LocalDate date, String label) {
        return new Day(label, offDay(date), examMonth(date), date);
    }

    private static NamedHoliday namedHoliday(String text, LocalDate today) {
        var names = HOLIDAY_NAME.matcher(text).results().map(match -> switch (match.group()) {
            case "五一", "五一劳动节" -> "劳动节";
            case "清明", "端午", "中秋", "国庆" -> match.group() + "节";
            default -> match.group();
        }).distinct().toList();
        if (names.isEmpty()) return null;
        var years = HOLIDAY_YEAR.matcher(text).results().map(match -> match.group(1) != null
                ? Integer.parseInt(match.group(1)) : today.getYear() + ("明年".equals(match.group()) ? 1 : 0))
                .distinct().toList();
        if (names.size() != 1 || years.size() > 1)
            throw new IllegalArgumentException("Ambiguous library holiday");
        return new NamedHoliday(names.get(0), years.isEmpty() ? null : years.get(0));
    }

    private static String dayName(LocalDate day) {
        return "周" + DAYS.charAt(day.getDayOfWeek().getValue() - 1);
    }

    private static boolean offDay(LocalDate day) {
        return day.getDayOfWeek().getValue() >= 6;
    }

    private static boolean examMonth(LocalDate day) {
        return day.getMonthValue() == 6 || day.getMonthValue() == 12;
    }

    private static Timing time(String text, LocalDateTime now) {
        // Mask date text without shifting offsets used to inspect the clock's surrounding words.
        String withoutDate = CLOCK_DATE.matcher(text).replaceAll(match -> " ".repeat(match.group().length()));
        var clock = CLOCK.matcher(withoutDate);
        if (!clock.find()) {
            if (!NOW.matcher(text).find()) return null;
            int current = now.getHour() * 60 + now.getMinute();
            return new Timing(List.of(new ClockSpan(current, current)), false);
        }
        int hour = number(clock.group(1));
        boolean digital = clock.group(2) != null;
        String word = digital ? clock.group(3) : clock.group(4);
        String period = text.substring(0, clock.start());
        String following = text.substring(clock.end());
        boolean since = SINCE.matcher(following).find();
        boolean pm = PM.matcher(period).find();
        boolean am = AM.matcher(period).find();
        if (clock.find() || hour > 23 || pm && am || NOT_A_CLOCK_POINT.matcher(following).find()) {
            throw new IllegalArgumentException("Ambiguous clock");
        }
        boolean approximate = "左右".equals(word) || "前后".equals(word)
                || APPROXIMATE_PREFIX.matcher(period).find() || APPROXIMATE_SUFFIX.matcher(following).find();
        int minute = word == null ? 0 : switch (word) {
            case "半" -> 30;
            case "一刻" -> 15;
            case "二刻" -> 30;
            case "三刻" -> 45;
            case "多", "左右", "前后" -> 0;
            default -> number(word);
        };
        if (minute > 59) throw new IllegalArgumentException("Invalid clock");
        boolean vagueHour = "多".equals(word);
        if (pm && hour < 12) hour += 12;
        else if (hour == 12 && (period.contains("凌晨") || pm && !period.contains("下午"))) hour = 0;
        var first = span(hour, minute, vagueHour, since);
        return new Timing(!digital && !am && !pm && hour > 0 && hour < 12
                ? List.of(first, span(hour + 12, minute, vagueHour, since)) : List.of(first), approximate);
    }

    private static ClockSpan span(int hour, int minute, boolean vague, boolean since) {
        return new ClockSpan(hour * 60 + minute, since ? 1439 : hour * 60 + (vague ? 59 : minute));
    }

    private static int number(String word) {
        if (word.chars().allMatch(Character::isDigit)) return Integer.parseInt(word);
        String value = word.replace('两', '二').replace('〇', '零');
        if (value.length() == 1 && !value.equals("十")) return NUMERALS.indexOf(value.charAt(0));
        if (!value.matches("[一二三四五六七八九]?十[一二三四五六七八九]?"))
            throw new IllegalArgumentException("Invalid Chinese numeral");
        int tens = value.indexOf('十');
        return (tens == 0 ? 1 : NUMERALS.indexOf(value.charAt(0))) * 10
                + (tens == value.length() - 1 ? 0 : NUMERALS.indexOf(value.charAt(tens + 1)));
    }

    private static String normalize(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("[\\s\\p{Z}]+", "");
    }
}
