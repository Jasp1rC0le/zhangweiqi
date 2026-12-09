package com.campusai.knowledge;

import com.campusai.message.entity.AiMessage;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Identifies public holiday questions and resolves short follow-ups from completed turns. */
public record HolidayScheduleQuery(Integer year, String holiday, boolean campus, LocalDate askedOn) {
    public static final String HOLIDAYS = "元旦|春节|清明节|劳动节|端午节|中秋节|国庆节";
    private static final Pattern HOLIDAY = Pattern.compile(HOLIDAYS);
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(20\\d{2})(?:年|(?=" + HOLIDAYS + "|全国|节假日))");
    private static final Pattern ARRANGEMENT = Pattern.compile("放假|放几天|休几天|假期|调休|补班|补课|调课|停课|上班|上课|有课|休息|哪天放|哪几天|什么时候|几号");
    private static final Pattern ANNUAL = Pattern.compile("节假日|全年放假|放假安排|放假日历|调休表");
    private static final String SCHOOL = "我们学校|本校|学校|校方|校内|中德(?:应大)?";
    private static final Pattern CAMPUS = Pattern.compile(SCHOOL + "|校历|学院|大学|课表|补课|调课|停课|上课|有课");
    private static final Pattern OTHER_SCHOOL = Pattern.compile("外校|(?:其他|别的)学校");
    private static final Pattern NATIONAL_WORK = Pattern.compile("补班|调休|补休|上班");
    private static final String FOLLOW_PREFIX = "(?:那(?:么)?|所以|再看)?";
    private static final Pattern FOLLOW_YEAR = Pattern.compile(FOLLOW_PREFIX + "(20\\d{2})年?(?:的)?呢");
    private static final Pattern FOLLOW_SCOPE = Pattern.compile("那(?:么)?(" + SCHOOL + "|全国)(?:的)?呢");
    private static final Pattern FOLLOW_ARRANGEMENT = Pattern.compile(FOLLOW_PREFIX
            + "(?<scope>" + SCHOOL + "|全国)?"
            + "(?:(?:这|那)(?:天|一天|几天)|当天|(?:(?<year>20\\d{2})年)?\\d{1,2}月\\d{1,2}[日号])?"
            + "(?:还|也)?(?:需要|要不要|用不用|会不会|是不是|要|用|会|是否|有没有|有|几号|哪天|哪几天|什么时候)?"
            + "(?<action>补班|调休|补休|补课|调课|停课|上班|上课|有课|放假|放几天|休几天)"
            + "(?:吗|呢|么|呀)?");
    private static final Pattern OTHER_FACILITY = Pattern.compile("图书馆|食堂|宿管|门诊|营业|窗口|地铁|铁路|列车|火车|签证");
    private static final Pattern EXTERNAL_AUTHORITY = Pattern.compile("香港|澳门|台湾|日本|韩国|美国|英国|加拿大|新加坡|欧洲|德国");
    private static final Pattern CULTURE = Pattern.compile("习俗|节日起源|春节由来|祝福语|春晚|旅游攻略|作文|什么意思|含义");
    private static final Pattern OTHER_SCHEDULE = Pattern.compile("寒假|暑假|开学|教资|报名|考试|上班打卡");
    private record FollowUp(Integer year, Boolean campus) {
        HolidayScheduleQuery apply(HolidayScheduleQuery previous, LocalDate today) {
            return new HolidayScheduleQuery(year == null ? previous.year() : year, previous.holiday(),
                    campus == null ? previous.campus() : campus, year == null ? previous.askedOn() : today);
        }
    }

    public static boolean isFollowUp(String question, LocalDate today) {
        return followUp(question, today) != null;
    }

    public static HolidayScheduleQuery resolve(String question, List<AiMessage> history, LocalDate today) {
        var direct = parse(question, today).orElse(null);
        if (direct != null) return direct;
        var followUp = followUp(question, today);
        if (followUp == null) return null;

        HolidayScheduleQuery previous = null;
        for (int index = 0; index < history.size(); index++) {
            var turn = history.get(index);
            if (!"user".equals(turn.getRole())) continue;
            if (index + 1 == history.size() || !"assistant".equals(history.get(index + 1).getRole())
                    || history.get(index + 1).getId() == null) {
                previous = null;
                continue;
            }
            var askedOn = turn.getCreatedAt() == null ? today : turn.getCreatedAt().toLocalDate();
            var anchor = parse(turn.getContent(), askedOn).orElse(null);
            var continuation = anchor == null && previous != null ? followUp(turn.getContent(), askedOn) : null;
            previous = continuation == null ? anchor : continuation.apply(previous, askedOn);
        }
        return previous == null ? null : followUp.apply(previous, today);
    }

    private static FollowUp followUp(String question, LocalDate today) {
        if (question == null || question.length() > 48) return null;
        String text = AcademicCalendarQuery.resolveRelativeYears(Normalizer.normalize(question, Normalizer.Form.NFKC)
                .replaceAll("\\s+", "").replaceFirst("[!?。]+$", ""), today);
        var year = FOLLOW_YEAR.matcher(text);
        if (year.matches()) return new FollowUp(Integer.parseInt(year.group(1)), null);
        var scope = FOLLOW_SCOPE.matcher(text);
        if (scope.matches()) return new FollowUp(null, !"全国".equals(scope.group(1)));
        var arrangement = FOLLOW_ARRANGEMENT.matcher(text);
        if (!arrangement.matches()) return null;
        String place = arrangement.group("scope");
        String action = arrangement.group("action");
        Boolean campus = null;
        if (place != null) campus = !"全国".equals(place);
        else if (CAMPUS.matcher(action).find()) campus = true;
        else if (NATIONAL_WORK.matcher(action).matches()) campus = false;
        String explicitYear = arrangement.group("year");
        return new FollowUp(explicitYear == null ? null : Integer.parseInt(explicitYear), campus);
    }

    private static Optional<HolidayScheduleQuery> parse(String question, LocalDate today) {
        if (question == null) return Optional.empty();
        String text = Normalizer.normalize(question, Normalizer.Form.NFKC)
                .replace("五一劳动节", "劳动节").replace("五一", "劳动节")
                .replace("十一假期", "国庆节假期").replace("十一放假", "国庆节放假")
                .replaceAll("(清明|端午|中秋|国庆)(?!节)", "$1节");
        if ((!ARRANGEMENT.matcher(text).find() && !ANNUAL.matcher(text).find()) || OTHER_FACILITY.matcher(text).find()
                || EXTERNAL_AUTHORITY.matcher(text).find() || CULTURE.matcher(text).find()
                || OTHER_SCHEDULE.matcher(text).find()) return Optional.empty();
        if (OTHER_SCHOOL.matcher(text).find() || (text.contains("大学") || text.contains("学院")) && !text.contains("中德")
                && !text.contains("我们大学") && !text.contains("我们学院")) return Optional.empty();
        List<String> holidays = HOLIDAY.matcher(text).results().map(match -> match.group()).distinct().toList();
        if (holidays.size() > 1 || holidays.isEmpty() && !ANNUAL.matcher(text).find()) return Optional.empty();
        var years = YEAR.matcher(AcademicCalendarQuery.resolveRelativeYears(text, today)).results()
                .map(match -> Integer.parseInt(match.group(1))).distinct().toList();
        if (years.size() > 1) return Optional.empty();
        return Optional.of(new HolidayScheduleQuery(years.isEmpty() ? null : years.get(0),
                holidays.isEmpty() ? null : holidays.get(0), CAMPUS.matcher(text).find(), today));
    }
}
