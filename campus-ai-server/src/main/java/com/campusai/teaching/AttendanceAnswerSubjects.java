package com.campusai.teaching;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Resolves names only against the caller's captured roster and course ownership. */
final class AttendanceAnswerSubjects {
    private static final Pattern CLASS_NUMBER=Pattern.compile("(?<![0-9一二两三四五六七八九十])(?:第)?([0-9]{1,3}|[一二两三四五六七八九十]{1,4})班");
    private static final Pattern CLASS_REFERENCE=Pattern.compile("^(?:请问|麻烦|帮我|给我|看下|查下|查一下|查询|查|那|只看|再查|换到|换成|换)*([\\p{IsHan}0-9()]{2,30}?班)(?:这|本|上|下|今|昨|明|前|后|最近|[0-9]|的|有|考勤|出勤|旷课|缺勤|迟到|谁|呢)");
    private final TeachingAnalyticsService analytics;

    AttendanceAnswerSubjects(TeachingAnalyticsService analytics) {
        this.analytics = analytics;
    }

    record Mentions(String remaining, String className, String student, String teacher, boolean abbreviatedClass) {
        boolean found() { return !className.isEmpty() || !student.isEmpty() || !teacher.isEmpty(); }

        AttendanceAnswerService.Query apply(AttendanceAnswerService.Query plan, String view, boolean replace) {
            return new AttendanceAnswerService.Query(view,
                choose(className, plan.className(), replace), choose(student, plan.student(), replace),
                choose(teacher, plan.teacher(), replace), choose("", plan.course(), replace),
                plan.grouping(), plan.metric(), plan.leaveType(), plan.records(), plan.requestState());
        }

        private static String choose(String specified, String planned, boolean replace) {
            return !specified.isEmpty() ? specified : replace ? "" : planned;
        }
    }

    Mentions inQuestion(long actor, TeachingAnalyticsService.Filter scope, String question) {
        String text = compact(question);
        var allowedClasses = analytics.answerClasses(actor, scope.view(), scope.classId(), scope.majorClassId());
        var classes = allowedClasses.stream().filter(option -> compact(option.name()).length() >= 2 && text.contains(compact(option.name()))).toList();
        var clazz = mention(classes, text, TeachingService.ClassOption::name, "班级");
        String classText = clazz == null ? "" : compact(clazz.name());
        boolean abbreviatedClass = false;
        if (clazz == null) {
            var alias = CLASS_NUMBER.matcher(text);
            if (alias.find()) {
                String phrase=alias.group();
                int number=AttendanceAbsenceIntent.number(alias.group(1));
                if(alias.find())throw error("请指定一个班级，或问“各班考勤”。");
                var matching=allowedClasses.stream().filter(option->classNumber(option.name())==number).toList();
                if(matching.size()!=1)throw error(matching.isEmpty()?"授权范围内没找到这个班级，请核对班级全名。":"多个班级有这个编号，请补充年级或班级全名。");
                clazz=matching.get(0);
                classText=phrase;
                abbreviatedClass=true;
            }
        }
        if(clazz==null){
            var reference=CLASS_REFERENCE.matcher(text);
            if(reference.find()&&!reference.group(1).matches(".*(?:全班|各班|每班|本班|每个班|我们班|这个班|那个班|此班|该班|所选班|我带的班|我教的班|我负责的班|哪个班|哪些班).*"))
                throw error("当前授权范围内没找到这个班级，请核对班级全名。");
        }
        String classId = clazz == null ? scope.classId() : clazz.id();
        var narrowed = new TeachingAnalyticsService.Filter(scope.view(), scope.from(), scope.to(), classId,
            scope.lessonId(), scope.studentId(), scope.teacherKey(), scope.course(), true, "ALL", scope.semester())
            .withCourseId(scope.courseId()).withMajorClassId(scope.majorClassId());
        String remaining = classText.isEmpty() ? text : text.replace(classText, "");
        var teachers = analytics.answerSubjects(actor, narrowed, true, remaining, true);
        var teacher = mention(teachers, remaining, TeachingAnalyticsService.AnswerSubject::label, "教师");
        String number=AttendanceReadIntent.anchoredNumber(remaining);
        var student=number.isEmpty()
            ?mention(analytics.answerSubjects(actor,narrowed,false,remaining,true),remaining,TeachingAnalyticsService.AnswerSubject::label,"学生")
            :resolve(actor,narrowed,false,number);
        if (teacher != null && student != null && compact(teacher.label()).equals(compact(student.label()))) {
            if (remaining.matches(".*(?:老师|教师|任课).*")) student = null;
            else if (remaining.matches(".*(?:同学|学生|学号).*")) teacher = null;
            else throw error("这个姓名同时匹配了学生和教师，请补一下身份。");
        }
        if (teacher != null) remaining = remaining.replaceAll(Pattern.quote(compact(teacher.label())) + "(?:老师|教师)?", "");
        if (student != null) remaining = remaining.replaceAll(Pattern.quote(compact(student.label())) + "(?:同学|学生)?", "");
        return new Mentions(remaining, clazz == null ? "" : clazz.name(),
            student == null ? "" : student.label(), teacher == null ? "" : teacher.label(), abbreviatedClass);
    }

    static boolean containsClassNumber(String text){return CLASS_NUMBER.matcher(text).find();}
    private static int classNumber(String text){
        var match=CLASS_NUMBER.matcher(compact(text));
        int number=-1;
        while(match.find())number=AttendanceAbsenceIntent.number(match.group(1));
        return number;
    }

    TeachingAnalyticsService.AnswerSubject resolve(long actor, TeachingAnalyticsService.Filter scope, boolean teacher, String text) {
        var candidates = analytics.answerSubjects(actor, scope, teacher, text, false);
        if (teacher && candidates.isEmpty() && text.endsWith("老师") && text.length() > 2)
            candidates = analytics.answerSubjects(actor, scope, true, text.substring(0, text.length() - 2), false);
        String needle = compact(text);
        var exact = candidates.stream().filter(row -> compact(row.label()).equals(needle)
            || row.studentNumber() != null && compact(row.studentNumber()).equals(needle)).toList();
        var matched = exact.isEmpty() ? candidates : exact;
        String kind = teacher ? "教师" : "学生";
        if (matched.isEmpty()) throw error("当前授权范围内未找到这位" + kind + "。请核对姓名" + (teacher ? "或班级。" : "或学号。"));
        if (matched.stream().map(TeachingAnalyticsService.AnswerSubject::key).distinct().count() != 1)
            throw error(teacher ? "找到多位匹配的教师，请补充姓名或班级。" : "找到多位匹配的学生，请补充学号或班级。");
        return matched.get(0);
    }

    private static <T> T mention(List<T> matches, String question, Function<T, String> label, String kind) {
        if (matches.isEmpty()) return null;
        var sorted = matches.stream().sorted(Comparator.comparingInt((T row) -> compact(label.apply(row)).length()).reversed()).toList();
        T first = sorted.get(0);
        String name = compact(label.apply(first)), remainder = question.replace(name, "");
        if (sorted.stream().skip(1).anyMatch(row -> compact(label.apply(row)).equals(name) || remainder.contains(compact(label.apply(row)))))
            throw error("匹配到多位或多个" + kind + "，请明确一个对象或补充完整名称。");
        return first;
    }

    private static String compact(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private static ResponseStatusException error(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
