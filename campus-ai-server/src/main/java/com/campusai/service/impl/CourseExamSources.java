package com.campusai.service.impl;

import com.campusai.knowledge.AcademicCalendarQuery;
import com.campusai.knowledge.model.KnowledgeSearchResult;
import com.campusai.search.OfficialWebDestination;
import com.campusai.search.PublicSourceExcerpt;

import java.net.URI;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads verified school calendars and course examination rules. */
final class CourseExamSources {
    private static final Pattern CALENDAR = Pattern.compile("校历|复习考试周|期末(?:考试)?周|寒假|暑假");
    private static final Pattern OUTSIDE_SCOPE = Pattern.compile("外校|别的学校|其他学校|高考|考研|四六级|四级|六级|招生|国考|市考|驾照");
    private static final Pattern OTHER_SCHOOL = Pattern.compile("(?:大学|学院|高校)(?:的|今年|这学期)?(?:期末|考试周|寒假|暑假|校历)");
    private static final Pattern PERSONAL_EXAM = Pattern.compile(
            "(?:我的|本人|我这门课|我这科|我这一门|我哪天|我在哪)[^。！？\\n]{0,50}"
                    + "(?:考场|考试时间|哪天考|几号考|期末考(?:试)?[^。！？\\n]{0,10}(?:何时|什么时候|几点|哪天|几号))");
    private static final Pattern PERSONAL_GRADE = Pattern.compile(
            "(?:我|本人)[^。！？\\n]{0,28}(?:考了多少分|成绩是多少|分数是多少|得了几分|考了几分)");
    private static final Pattern OWN_GRADE_RULE = Pattern.compile("我的|本人|我这门|我这科");
    private static final Pattern GRADE_RELEASE = Pattern.compile("成绩.{0,20}(?:发布|公布|出分|什么时候出|几天出)");
    private static final Pattern RELEASE_RULE = Pattern.compile("成绩(?:录入和发布|录入并发布|发布|什么时候公布)");
    private static final Pattern DEFERRAL_RULE = Pattern.compile("缓考申请表|申请缓考.{0,8}(?:在|须于)考(?:试)?前");
    private static final Pattern COURSE_RULE = Pattern.compile("缓考|课程补考|期末.{0,22}(?:补考|重修|缺考|没去|没参加)");
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(20\\d{2})(?=年)");
    private static final Pattern ACADEMIC_YEAR = Pattern.compile("(?<!\\d)(20\\d{2})\\s*[—–－-]\\s*(20\\d{2})学年");
    private static final Pattern DATE = Pattern.compile("(?:(20\\d{2})年)?(\\d{1,2})月(\\d{1,2})日");
    private static final Pattern MONTH = Pattern.compile("(?<!\\d)(\\d{1,2})月");
    private static final String CALENDAR_DATE = "(?:(?:20\\d{2})年)?\\d{1,2}月\\d{1,2}日";
    private static final Pattern CALENDAR_PERIOD = Pattern.compile(
            "(秋季学期|春季学期|寒假为|暑假为)(?:自)?(" + CALENDAR_DATE + ")"
                    + "[—–－至-](" + CALENDAR_DATE + ")[，,]共(\\d{1,2})周");
    private static final Pattern EXAM_WEEK = Pattern.compile("^[。；;，,]?第(\\d{1,2})周为复习考试周");
    private static final Pattern EXAM_DATE = Pattern.compile("^[，,]?即(" + CALENDAR_DATE + ")"
            + "(?:[—–－至-](" + CALENDAR_DATE + "|\\d{1,2}日))?");
    private static final Pattern FIRST_TERM = Pattern.compile("秋季|第[一1]学期");
    private static final Pattern SECOND_TERM = Pattern.compile("春季|第[二2]学期");
    private static final Pattern RELATIVE_TERM = Pattern.compile("([上下])(?:一)?(?:个)?学期|本学期|这学期|当前学期");
    private static final Pattern REPORT_DATE = Pattern.compile("(" + CALENDAR_DATE + ")(?:全体)?学生报到");
    private static final Pattern ALL_STUDENTS_OPENING = Pattern.compile(
            "(" + CALENDAR_DATE + ")全体学生报到[，,](" + CALENDAR_DATE + ")正式上课");
    private static final Pattern GRADUATE_BREAK_RULE = Pattern.compile(
            "研究生(?:寒假|暑假|放假)(?:时间)?由导师[^。；\\n]{0,18}(?:安排|确定)");

    private CourseExamSources() {}

    static boolean isPersonalExamQuestion(String question) {
        return PERSONAL_EXAM.matcher(question).find() || PERSONAL_GRADE.matcher(question).find();
    }

    static boolean isCalendarQuestion(String question) {
        return CALENDAR.matcher(question).find();
    }

    static CampusSourcesReply calendarAnswer(AcademicCalendarQuery query,List<KnowledgeSearchResult> local,LocalDate today) {
        var resolved = query.resolveYears(today);
        var reviewed = reviewedSchoolSources(local).stream().filter(source -> title(source).contains("校历")).toList();
        ExamTerm exam = null;
        if (resolved.milestones().contains(AcademicCalendarQuery.Milestone.EXAM_WEEK)) {
            var request = examRequest(resolved.examScope());
            var terms = examTerms(reviewed);
            var matches = request == null ? List.<ExamTerm>of() : examMatches(request,
                    terms.stream().filter(term -> term.week() > 0).toList(), activeSemester(terms, resolved.askedOn()));
            if (matches.stream().map(ExamTerm::semester).distinct().count() > 1)
                return calendarNotice("请补充要查哪一学期，例如“2026—2027 学年第一学期复习考试周”。");
            if (matches.stream().map(ExamTerm::answer).distinct().count() > 1)
                return calendarNotice("已核读的校历对这学期的复习考试周有出入，请核对教务处最新通知。");
            if (matches.isEmpty()) return calendarNotice("暂未核实到所问学期的复习考试周。可以到教务处查看校历和最新通知。");
            exam = matches.get(0);
            if (resolved.milestones().size() == 1) {
                return CampusSourcesReply.noticeHandoff(exam.answer() + "个人考试时间和考场可以在教务系统核对。",
                        List.of(exam.source()), List.of());
            }
        }
        var otherMilestones = EnumSet.copyOf(resolved.milestones());
        otherMilestones.remove(AcademicCalendarQuery.Milestone.EXAM_WEEK);
        var remainder = new AcademicCalendarQuery(resolved.text(), otherMilestones, resolved.askedOn());
        var facts=reviewed.stream()
                .filter(source->coversAcademicYear(resolved.text(),title(source)))
                .flatMap(source->timeline(remainder,source,today).map(answer->Map.entry(source,answer)).stream()).toList();
        boolean conflicting = facts.stream().map(Map.Entry::getValue).distinct().count() > 1;
        if (facts.isEmpty() || conflicting) {
            String message = conflicting ? "已核读的校历日期有出入，请核对教务处最新通知。"
                    : exam == null ? "暂未核实到所问日期对应的完整校历安排。可以到教务处查看最新通知。"
                    : "暂未核实到其余日期的完整安排。可以到教务处查看最新通知。";
            return exam == null ? calendarNotice(message) : CampusSourcesReply.sourcesOnlyReply(
                    exam.answer() + " [资料1]\n" + message + " [网络1]",
                    List.of(exam.source()), List.of(OfficialWebDestination.ACADEMIC_NOTICES.link()));
        }
        var fact=facts.get(0);
        if (exam == null) return CampusSourcesReply.noticeHandoff(fact.getValue(), List.of(fact.getKey()), List.of());
        if (exam.source().equals(fact.getKey()))
            return CampusSourcesReply.noticeHandoff(exam.answer() + "\n" + fact.getValue(), List.of(exam.source()), List.of());
        return CampusSourcesReply.sourcesOnlyReply(exam.answer() + " [资料1]\n" + fact.getValue() + " [资料2]",
                List.of(exam.source(), fact.getKey()), List.of());
    }

    private static CampusSourcesReply calendarNotice(String message) {
        return CampusSourcesReply.noticeHandoff(message, List.of(), List.of(OfficialWebDestination.ACADEMIC_NOTICES.link()));
    }

    private record Dates(LocalDate start,LocalDate end) {}

    private record Semester(int academicYear, int number) {
        Semester shift(int offset) {
            int index = academicYear * 2 + number - 1 + offset;
            return new Semester(index / 2, index % 2 + 1);
        }

        String academicYearLabel() {
            return academicYear + "—" + (academicYear + 1) + "学年";
        }

        String label() {
            return academicYearLabel() + (number == 1 ? "第一学期" : "第二学期");
        }
    }

    private record ExamTerm(Semester semester, Dates dates, int week, KnowledgeSearchResult source) {
        LocalDate examStart() { return dates.start().plusWeeks(week - 1L); }

        String answer() {
            var start = examStart();
            var end = start.plusDays(6);
            String span = (start.getYear() == end.getYear() ? start.getYear() + "年" : "") + range(start, end);
            return semester.label() + "第 " + week + " 周是复习考试周，日期为 " + span + "。";
        }
    }

    private record ExamRequest(int academicYear, int calendarYear, int number, Integer offset, int month) {
        boolean needsAnchor() { return offset != null || academicYear == 0 && calendarYear == 0; }

        Semester target(Semester active) {
            if (offset != null) return active == null ? null : active.shift(offset);
            if (number != 0) {
                if (academicYear != 0) return new Semester(academicYear, number);
                if (calendarYear != 0 && month == 0) return new Semester(calendarYear - number + 1, number);
                if (calendarYear == 0 && active != null) return new Semester(active.academicYear(), number);
            }
            return academicYear == 0 && calendarYear == 0 && month == 0 ? active : null;
        }
    }

    private static ExamRequest examRequest(String focus) {
        var academic = ACADEMIC_YEAR.matcher(focus);
        int academicYear = academic.find() ? Integer.parseInt(academic.group(1)) : 0;
        if (academicYear != 0 && Integer.parseInt(academic.group(2)) != academicYear + 1) return null;
        var years = YEAR.matcher(ACADEMIC_YEAR.matcher(focus).replaceAll("")).results()
                .map(match -> Integer.parseInt(match.group(1))).distinct().toList();
        var months = MONTH.matcher(focus).results().map(match -> Integer.parseInt(match.group(1))).distinct().toList();
        if (years.size() > 1 || months.size() > 1 || !months.isEmpty() && (months.get(0) < 1 || months.get(0) > 12)) return null;
        var relative = RELATIVE_TERM.matcher(focus);
        boolean relativeTerm = relative.find();
        String direction = relativeTerm ? relative.group(1) : null;
        if (relativeTerm && relative.find()) return null;
        boolean first = FIRST_TERM.matcher(focus).find() || academicYear != 0 && "上".equals(direction);
        boolean second = SECOND_TERM.matcher(focus).find() || academicYear != 0 && "下".equals(direction);
        if (first && second) return null;
        Integer offset = null;
        if (relativeTerm && !(academicYear != 0 && direction != null)) {
            if (first || second) return null;
            offset = direction == null ? 0 : "上".equals(direction) ? -1 : 1;
        }
        return new ExamRequest(academicYear, years.isEmpty() ? 0 : years.get(0),
                first ? 1 : second ? 2 : 0, offset, months.isEmpty() ? 0 : months.get(0));
    }

    private static List<ExamTerm> examTerms(List<KnowledgeSearchResult> calendars) {
        var result = new ArrayList<ExamTerm>();
        for (var source : calendars) {
            if (!title(source).contains("校历")) continue;
            var academic = ACADEMIC_YEAR.matcher(title(source));
            if (!academic.find()) continue;
            int year = Integer.parseInt(academic.group(1));
            if (Integer.parseInt(academic.group(2)) != year + 1) continue;
            for (String raw : Objects.toString(source.getContent(), "").lines().toList()) {
                String line = raw.replaceAll("\\s+", "");
                var period = CALENDAR_PERIOD.matcher(line);
                while (period.find()) {
                    String kind = period.group(1);
                    if (!kind.endsWith("学期")) continue;
                    int number = "秋季学期".equals(kind) ? 1 : 2;
                    int startYear = year + number - 1;
                    var dates = periodDates(period, startYear);
                    if (dates == null || dates.start().getYear() != startYear || dates.end().getYear() > year + 1
                            || dates.start().getDayOfWeek() != DayOfWeek.MONDAY) continue;
                    String description = line.substring(period.end());
                    var exam = EXAM_WEEK.matcher(description);
                    int week = exam.find() ? Integer.parseInt(exam.group(1)) : 0;
                    if (week > Integer.parseInt(period.group(4))) continue;
                    if (week > 0) {
                        var start = dates.start().plusWeeks(week - 1L);
                        if (!matchesStatedExamDates(description.substring(exam.end()), start)) continue;
                    }
                    result.add(new ExamTerm(new Semester(year, number), dates, week, source));
                }
            }
        }
        return List.copyOf(result);
    }

    private static boolean matchesStatedExamDates(String tail, LocalDate start) {
        var dates = EXAM_DATE.matcher(tail);
        if (!dates.find()) return true;
        if (!start.equals(firstDate(dates.group(1), start.getYear()))) return false;
        if (dates.group(2) == null) return true;
        var end = start.plusDays(6);
        String statedEnd = dates.group(2);
        return statedEnd.contains("月") ? end.equals(firstDate(statedEnd, end.getYear()))
                : start.getMonth() == end.getMonth() && statedEnd.equals(end.getDayOfMonth() + "日");
    }

    private static Semester activeSemester(List<ExamTerm> terms, LocalDate day) {
        var active = terms.stream().filter(term -> !day.isBefore(term.dates().start()) && !day.isAfter(term.dates().end()))
                .map(ExamTerm::semester).distinct().toList();
        if (active.size() != 1) return null;
        var semester = active.get(0);
        return terms.stream().filter(term -> semester.equals(term.semester())).map(ExamTerm::dates).distinct().count() == 1
                ? semester : null;
    }

    private static List<ExamTerm> examMatches(ExamRequest request, List<ExamTerm> terms, Semester active) {
        if (request.needsAnchor() && active == null) return List.of();
        var target = request.target(active);
        return terms.stream().filter(term -> {
            var semester = term.semester();
            var start = term.examStart();
            var end = start.plusDays(6);
            if (target != null && !target.equals(semester)) return false;
            if (request.academicYear() != 0 && request.academicYear() != semester.academicYear()) return false;
            if (request.number() != 0 && request.number() != semester.number()) return false;
            if (request.academicYear() == 0 && request.calendarYear() == 0 && target == null
                    && semester.academicYear() != active.academicYear()) return false;
            int year = request.number() != 0 && request.month() == 0 ? 0 : request.calendarYear();
            return withinRequestedMonth(start, year, request.month()) || withinRequestedMonth(end, year, request.month());
        }).toList();
    }

    private static boolean withinRequestedMonth(LocalDate date, int year, int month) {
        return (year == 0 || date.getYear() == year) && (month == 0 || date.getMonthValue() == month);
    }

    static List<KnowledgeSearchResult> retrieveCalendar(AcademicCalendarQuery query,
            Function<String, List<KnowledgeSearchResult>> search) {
        var local = new ArrayList<>(search.apply("天津中德 校历 " + query.text()));
        if (!query.milestones().contains(AcademicCalendarQuery.Milestone.EXAM_WEEK)) return local;
        var request = examRequest(query.examScope());
        if (request == null) return local;
        var date = query.askedOn();
        var terms = examTerms(reviewedSchoolSources(local));
        var active = activeSemester(terms, date);
        if (request.needsAnchor() && active == null) {
            int year = date.getMonthValue() >= 8 ? date.getYear() : date.getYear() - 1;
            var hint = new Semester(year, 1);
            local.addAll(search.apply("天津中德 " + hint.academicYearLabel() + " 校历 教学周"));
            terms = examTerms(reviewedSchoolSources(local));
            active = activeSemester(terms, date);
        }
        var target = request.target(active);
        if (target != null && terms.stream().noneMatch(term -> target.equals(term.semester()) && term.week() > 0)) {
            local.addAll(search.apply("天津中德 " + target.label() + " 校历 复习考试周"));
        }
        return local;
    }

    private static Optional<String> timeline(AcademicCalendarQuery query,KnowledgeSearchResult source,LocalDate today) {
        String text=query.text(),content=Objects.toString(source.getContent(),"");
        String autumn=section(content,"秋季学期"),spring=section(content,"春季学期"),winter=section(content,"寒假为");
        var academic = ACADEMIC_YEAR.matcher(title(source));
        if (!academic.find()) return Optional.empty();
        int autumnYear = Integer.parseInt(academic.group(1)), springYear = Integer.parseInt(academic.group(2));
        if (springYear != autumnYear + 1) return Optional.empty();
        var fallDates = dates(autumn, "秋季学期", autumnYear);
        var springDates = dates(spring, "春季学期", springYear);
        if (fallDates == null && springDates == null || fallDates != null && springDates != null
                && !fallDates.end().isBefore(springDates.start())) return Optional.empty();
        var fallStart = fallDates == null ? null : fallDates.start();
        var springStart = springDates == null ? null : springDates.start();
        if (fallStart != null && fallStart.getYear() != autumnYear || springStart != null && springStart.getYear() != springYear)
            return Optional.empty();
        boolean dated=YEAR.matcher(text).find()||ACADEMIC_YEAR.matcher(text).find();
        if(!dated&&today.isBefore(fallStart == null ? springStart : fallStart))return Optional.empty();
        String opening=query.openingScope();
        boolean afterSummer=opening.matches(".*暑假(?:结束)?(?:后|之后).*");
        boolean fallOpening=FIRST_TERM.matcher(opening).find()&&!SECOND_TERM.matcher(opening).find();
        boolean openingRequested=query.milestones().contains(AcademicCalendarQuery.Milestone.REGISTRATION)
                ||query.milestones().contains(AcademicCalendarQuery.Milestone.CLASS_START);
        var group=query.studentGroup();
        String springNotes=winter+"\n"+spring;
        boolean appliesToAll=openingRequested&&!fallOpening&&!afterSummer&&springStart!=null
                &&ALL_STUDENTS_OPENING.matcher(springNotes).results().anyMatch(match -> {
                    var reported=firstDate(match.group(1),springYear);
                    return reported!=null&&reported.getYear()==springYear&&reported.isBefore(springStart)
                            &&springStart.equals(firstDate(match.group(2),springYear));
                });
        boolean graduate=group.filter(name->name.contains("研究生")).isPresent();
        if(openingRequested&&graduate&&!appliesToAll)return Optional.empty();
        var answers=new ArrayList<String>();
        for(var milestone:query.milestones()){
            switch(milestone){
                case EXAM_WEEK -> throw new IllegalArgumentException("复习考试周应按已核读的学期查询");
                case WINTER_BREAK, SUMMER_BREAK -> {
                    boolean cold=milestone==AcademicCalendarQuery.Milestone.WINTER_BREAK;
                    String name=cold?"寒假":"暑假";
                    String section = cold ? winter : spring;
                    var holiday=dates(section,name+"为",springYear);
                    if(holiday==null||!requestedYearMatches(text,holiday.start().getYear())
                            || !dated&&today.isAfter(holiday.end()))return Optional.empty();
                    if (text.contains("研究生")) {
                        if (!GRADUATE_BREAK_RULE.matcher(section).find()) return Optional.empty();
                        answers.add("研究生" + name + "时间由导师按培养安排确定。");
                    } else {
                        String answer = breakAnswer(name, holiday, today, query);
                        String breakGroup = query.breakStudentGroup();
                        if (breakGroup != null) {
                            String scope = query.asksWhyBreakApplies()
                                    ? "校历按学期公布统一的" + name + "安排，未给" + breakGroup + "另列日期。"
                                    : breakGroup + "也参考校历上的" + name + "安排。";
                            String personal = "个人最后一门考试看教务系统，具体离校安排以学院通知为准。";
                            answer = scope + answer + personal;
                        }
                        answers.add(answer);
                    }
                }
                case REGISTRATION -> {
                    if(fallOpening||afterSummer||springStart==null)return Optional.empty();
                    var reports = REPORT_DATE.matcher(springNotes).results()
                            .map(match -> firstDate(match.group(1), springYear)).distinct().toList();
                    if(reports.size()!=1)return Optional.empty();
                    var day=reports.get(0);
                    if(day==null||day.getYear()!=springYear||!day.isBefore(springStart)
                            || !dated&&today.isAfter(springStart)||!requestedYearMatches(text,day.getYear()))return Optional.empty();
                    answers.add(day.getYear()+"年"+monthDay(day)+"学生报到。");
                }
                case CLASS_START -> {
                    if(afterSummer)return Optional.empty();
                    var day=fallOpening?fallStart:springStart;
                    if(day==null||!dated&&today.isAfter(day)||!requestedYearMatches(text,day.getYear()))return Optional.empty();
                    answers.add(day.getYear()+"年"+monthDay(day)+"正式上课。");
                }
            }
        }
        if(appliesToAll&&group.isPresent()){
            answers.add("春季校历注明，这些报到和开课安排适用于全体学生。");
            if(graduate&&GRADUATE_BREAK_RULE.matcher(winter).find())
                answers.add("研究生的寒假时间由导师按培养安排确定。");
        }
        return Optional.of(String.join("\n",answers));
    }

    private static String breakAnswer(String name, Dates holiday, LocalDate today, AcademicCalendarQuery query) {
        LocalDate start = holiday.start(), end = holiday.end();
        String period = (start.getYear() == end.getYear() ? start.getYear() + "年" : "") + range(start, end);
        String dates = "按校历，" + name + "为 " + period;
        if (query.asksForBreakCountdown()) {
            if (today.isBefore(start)) return "距离" + name + "开始还有 " + ChronoUnit.DAYS.between(today, start)
                    + " 天，" + start.getYear() + "年" + monthDay(start) + "开始。";
            if (today.equals(start)) return name + "今天开始。" + dates + "。";
            return name + (today.isAfter(end) ? "已结束。" : "已开始。") + dates + "。";
        }
        return dates + (query.asksForBreakDuration()
                ? "，共 " + (ChronoUnit.DAYS.between(start, end) + 1) + " 天（含首尾）。" : "。");
    }

    private static Dates dates(String line,String name,int defaultYear) {
        var sections=CALENDAR_PERIOD.matcher(line.replaceAll("\\s+",""));
        while(sections.find()){
            if(!name.equals(sections.group(1)))continue;
            var dates = periodDates(sections, defaultYear);
            if (dates != null) return dates;
        }
        return null;
    }

    private static Dates periodDates(Matcher period, int defaultYear) {
        var start = firstDate(period.group(2), defaultYear);
        var end = firstDate(period.group(3), defaultYear);
        if (start == null || end == null) return null;
        if (!period.group(3).contains("年") && end.isBefore(start)) end = end.plusYears(1);
        int weeks = Integer.parseInt(period.group(4));
        return weeks > 0 && ChronoUnit.DAYS.between(start, end) + 1 == 7L * weeks ? new Dates(start, end) : null;
    }

    static CampusSourcesReply teachingWeek(LocalDate date, List<KnowledgeSearchResult> local) {
        record Fact(KnowledgeSearchResult source, String answer) {}
        var facts = reviewedSchoolSources(local).stream().filter(source -> title(source).contains("校历"))
                .flatMap(source -> weekAt(source, date).map(answer -> new Fact(source, answer)).stream())
                .toList();
        var notices = List.of(OfficialWebDestination.ACADEMIC_NOTICES.link());
        if (facts.isEmpty()) {
            return CampusSourcesReply.noticeHandoff("还没核实到这一天对应的校历。可以到教务处查看最新安排。", List.of(), notices);
        }
        if (facts.stream().map(Fact::answer).distinct().count() > 1) {
            return CampusSourcesReply.noticeHandoff("找到的校历对这一天的安排有出入，请以教务处最新通知为准。",
                    List.of(), notices);
        }
        var fact = facts.get(0);
        return CampusSourcesReply.noticeHandoff(fact.answer(), List.of(fact.source()), List.of());
    }

    private static Optional<String> weekAt(KnowledgeSearchResult source, LocalDate date) {
        var year = ACADEMIC_YEAR.matcher(title(source));
        if (!year.find()) return Optional.empty();
        int first = Integer.parseInt(year.group(1)), second = Integer.parseInt(year.group(2));
        if (second != first + 1) return Optional.empty();
        for (String raw : Objects.toString(source.getContent(), "").lines().toList()) {
            String line = raw.replaceAll("\\s+", "");
            var periods = CALENDAR_PERIOD.matcher(line);
            while (periods.find()) {
                String kind = periods.group(1);
                int startYear = "秋季学期".equals(kind) ? first : second;
                LocalDate start = firstDate(periods.group(2), startYear);
                LocalDate end = firstDate(periods.group(3), startYear);
                int weeks = Integer.parseInt(periods.group(4));
                if (start == null || end == null || start.getYear() != startYear) continue;
                if (!periods.group(3).contains("年") && end.isBefore(start)) end = end.plusYears(1);
                if (end.getYear() > second || weeks == 0
                        || ChronoUnit.DAYS.between(start, end) + 1 != 7L * weeks
                        || date.isBefore(start) || date.isAfter(end)) continue;
                if (kind.endsWith("为")) return Optional.of("在" + kind.substring(0, 2) + "（" + range(start, end) + "）。");
                if (start.getDayOfWeek() != DayOfWeek.MONDAY) continue;
                int week = (int) ChronoUnit.WEEKS.between(start, date) + 1;
                LocalDate monday = start.plusWeeks(week - 1L);
                String span = range(monday, monday.plusDays(6));
                var exam = EXAM_WEEK.matcher(line.substring(periods.end()));
                if (exam.find() && Integer.parseInt(exam.group(1)) == week) {
                    return Optional.of("是本学期第 " + week + " 周（" + span + "），也是复习考试周。");
                }
                return Optional.of("是第 " + week + " 教学周（" + span + "）。");
            }
        }
        return Optional.empty();
    }

    private static String range(LocalDate from, LocalDate to) {
        if (from.getYear() != to.getYear()) return from.getYear() + "年" + monthDay(from)
                + "—" + to.getYear() + "年" + monthDay(to);
        return monthDay(from) + "—" + (from.getMonth() == to.getMonth() ? to.getDayOfMonth() + "日" : monthDay(to));
    }

    private static String monthDay(LocalDate date) {
        return date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
    }

    static List<KnowledgeSearchResult> reviewedSchoolSources(List<KnowledgeSearchResult> local) {
        return local.stream().filter(CampusSourcesReply::canCite)
                .filter(CampusSourcesReply::isCurrentlyReviewed)
                .filter(CourseExamSources::schoolPublication).toList();
    }

    static Optional<CampusSourcesReply> reply(RuntimeException failure, String question,
                                               List<KnowledgeSearchResult> local, LocalDate today) {
        if (OUTSIDE_SCOPE.matcher(question).find() || OTHER_SCHOOL.matcher(question.replace("天津中德应用技术大学", "")).find())
            return Optional.empty();
        var reviewed = reviewedSchoolSources(local);
        if (reviewed.isEmpty()) return Optional.empty();

        if (isPersonalExamQuestion(question)) {
            return Optional.of(destination(failure, question, OfficialWebDestination.ACADEMIC_OFFICE));
        }
        var calendarQuery=AcademicCalendarQuery.parse(question);
        if(calendarQuery.isPresent())return Optional.of(calendarAnswer(calendarQuery.get(),local,today));
        if (isCalendarQuestion(question)) {
            String scopedQuestion = AcademicCalendarQuery.resolveRelativeYears(question, today);
            var calendars = reviewed.stream().filter(source -> title(source).contains("校历")).toList();
            if (calendars.isEmpty()) return Optional.empty();
            if (!question.matches("(?s).*(?:期末|复习考试周|寒假|暑假).*")) {
                var calendar = calendars.stream().filter(source -> coversAcademicYear(scopedQuestion, title(source))).toList();
                return Optional.of(calendar.isEmpty() ? destination(failure, question, OfficialWebDestination.ACADEMIC_NOTICES)
                        : CampusSourcesReply.forUnavailableModel(failure, question, calendar, List.of()));
            }
            if (!question.contains("寒假") && !question.contains("暑假"))
                return Optional.of(destination(failure, question, OfficialWebDestination.ACADEMIC_NOTICES));
            return Optional.of(calendars.stream()
                    .filter(source -> coversAcademicYear(scopedQuestion, title(source)))
                    .map(source -> calendarExcerpt(scopedQuestion, source, today)
                            .map(excerpt -> CampusSourcesReply.reviewedExcerpt(failure, source, excerpt)))
                    .flatMap(Optional::stream).findFirst()
                    .orElseGet(() -> destination(failure, question, OfficialWebDestination.ACADEMIC_NOTICES)));
        }

        boolean gradeRule = GRADE_RELEASE.matcher(question).find() && !OWN_GRADE_RULE.matcher(question).find();
        if (!gradeRule && !COURSE_RULE.matcher(question).find()) return Optional.empty();
        if (question.contains("高职") && question.contains("本科") && !question.contains("高职升本科")) return Optional.empty();
        // 高职升本科 students are under the undergraduate rules after enrolling.
        String program = question.contains("本科") || question.contains("专升本") ? "本科" : question.contains("高职") ? "高职" : "";
        if (program.isEmpty()) return Optional.empty();
        var rules = reviewed.stream().filter(source -> title(source).contains(program))
                .filter(source -> title(source).contains("期末") && title(source).contains("缓考")).toList();
        if (rules.isEmpty()) return Optional.empty();
        if (gradeRule || question.contains("缓考")) {
            var clause = gradeRule ? RELEASE_RULE : DEFERRAL_RULE;
            String focus = question + (gradeRule ? " 结课考核 录入和发布" : " 缓考申请表");
            return rules.stream().map(source -> ruleExcerpt(focus, source, clause)
                    .map(passage -> CampusSourcesReply.reviewedExcerpt(failure, source, passage)))
                    .flatMap(Optional::stream).findFirst()
                    .or(() -> Optional.of(destination(failure, question, OfficialWebDestination.ACADEMIC_OFFICE)));
        }
        String focus = question.replace("没去", "缺考").replace("没参加", "缺考");
        return Optional.of(CampusSourcesReply.reviewedExcerpt(failure, focus, rules));
    }

    private static Optional<PublicSourceExcerpt> ruleExcerpt(String question, KnowledgeSearchResult source, Pattern clause) {
        var lines = Objects.toString(source.getContent(), "").lines()
                .filter(line -> !line.stripLeading().startsWith("成绩复核") && clause.matcher(line).find())
                .toList();
        return PublicSourceExcerpt.select(question, title(source), String.join("\n", lines));
    }

    private static Optional<PublicSourceExcerpt> calendarExcerpt(String question, KnowledgeSearchResult source, LocalDate today) {
        String content = Objects.toString(source.getContent(), "");
        String autumn = section(content, "秋季学期"), spring = section(content, "春季学期"), winter = section(content, "寒假为");
        LocalDate fallStart = firstDate(autumn, 0), springStart = firstDate(spring, 0);
        if (fallStart == null || springStart == null || !fallStart.isBefore(springStart)) return Optional.empty();
        boolean dated = YEAR.matcher(question).find();
        if (!dated && today.isBefore(fallStart)) return Optional.empty();
        boolean asksWinter = question.contains("寒假");
        if (asksWinter && !dated && !today.isBefore(springStart)) return Optional.empty();
        String part = asksWinter ? winter : spring;
        int position = part.indexOf(asksWinter ? "寒假为" : "暑假为");
        if (position < 0) return Optional.empty();
        var fact = firstDate(part.substring(position), springStart.getYear());
        if (fact == null || !requestedYearMatches(question, fact.getYear())) return Optional.empty();
        String focus = question + (asksWinter ? " 寒假为 学生报到" : " 暑假为");
        return PublicSourceExcerpt.select(focus, "", part);
    }

    private static String section(String content, String heading) {
        return content.lines().map(String::strip).filter(line -> line.startsWith(heading)).findFirst().orElse("");
    }

    private static LocalDate firstDate(String line, int defaultYear) {
        var date = DATE.matcher(line);
        if (!date.find()) return null;
        int year = date.group(1) == null ? defaultYear : Integer.parseInt(date.group(1));
        if (year < 2000) return null;
        try {
            return LocalDate.of(year, Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3)));
        } catch (DateTimeException malformed) {
            return null;
        }
    }

    private static boolean coversAcademicYear(String question, String title) {
        var requested = ACADEMIC_YEAR.matcher(question);
        var year = ACADEMIC_YEAR.matcher(title);
        if (requested.find()) {
            return year.find() && requested.group(1).equals(year.group(1)) && requested.group(2).equals(year.group(2));
        }
        var singleYears = YEAR.matcher(question).results().map(match -> match.group(1)).distinct().toList();
        return singleYears.isEmpty() || year.find()
                && singleYears.stream().allMatch(value -> value.equals(year.group(1)) || value.equals(year.group(2)));
    }

    private static boolean requestedYearMatches(String question, int year) {
        return ACADEMIC_YEAR.matcher(question).find()
                || YEAR.matcher(question).results().allMatch(match -> Integer.parseInt(match.group(1)) == year);
    }

    private static boolean schoolPublication(KnowledgeSearchResult source) {
        var url = URI.create(source.getSourceUrl());
        return "https".equalsIgnoreCase(url.getScheme()) && url.getHost().endsWith(".tsguas.edu.cn");
    }

    private static String title(KnowledgeSearchResult source) {
        return Objects.toString(source.getTitle(), "");
    }

    private static CampusSourcesReply destination(RuntimeException failure, String question, OfficialWebDestination link) {
        return CampusSourcesReply.forUnavailableModel(failure, question, List.of(), List.of(link.link()));
    }
}
