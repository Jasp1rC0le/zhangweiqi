package com.campusai.timetable;

import tools.jackson.databind.JsonNode;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.time.temporal.*;
import java.util.*;
import static com.campusai.timetable.SchoolAcademicClient.invalid;

/** Typed school values only: never infer missing terms, dates or classrooms from OCR. */
final class SchoolAcademicParser {
    record Semester(String id,String label,LocalDate monday,LocalDate start,LocalDate end){}
    record Profile(String name,String studentNumber,String college,String className){}
    static String text(JsonNode node,String... keys){
        if(node==null)return "";
        for(String key:keys){var value=node.get(key);if(value!=null&&value.isValueNode()&&!value.isNull()&&!value.asText().isBlank())return value.asText().strip();}
        return "";
    }
    static JsonNode data(JsonNode node){for(int depth=0;depth<3&&node!=null&&node.isObject()&&node.has("data")&&!node.get("data").isNull();depth++)node=node.get("data");return node;}
    static JsonNode array(JsonNode node,String... keys){
        node=data(node);if(node!=null&&node.isArray())return node;
        if(node!=null)for(String key:keys){var candidate=node.get(key);if(candidate!=null&&candidate.isArray())return candidate;}
        throw invalid("教务数据格式已变化，未覆盖课表，请反馈管理员");
    }
    static LocalDate date(String value){
        try{String normalized=value.replace('/','-');return LocalDate.parse(normalized.length()>=10?normalized.substring(0,10):normalized);}catch(Exception failure){throw invalid("教务日期不完整，未覆盖课表");}
    }
    static Semester semester(JsonNode response,LocalDate today){
        String current=text(response,"cur_semester_id","current_semester_id","currentSemesterId");
        if(current.isBlank())current=text(data(response),"cur_semester_id","current_semester_id","currentSemesterId");
        JsonNode list=array(response,"semesters","semester_list","semesterList","list","rows");
        if(list.isEmpty()||list.size()>100)throw invalid("教务没有返回可用学期");
        JsonNode selected=null,marked=null,matching=null;
        for(var item:list){
            if(text(item,"id","semester_id","semesterId").equals(current)&&!current.isBlank())selected=item;
            for(String key:List.of("current","is_current","isCurrent","is_current_semester")){var value=item.get(key);if(value!=null&&(value.asText().equals("true")||value.asText().equals("1"))&&marked==null)marked=item;}
            try{LocalDate start=date(text(item,"first_monday","firstMonday","start_date","begin_date","startDate","beginDate","from_date","fromDate")),end=date(text(item,"end_date","finish_date","endDate","finishDate","to_date","toDate"));if(!today.isBefore(start)&&!today.isAfter(end)&&matching==null)matching=item;}catch(ResponseStatusException ignored){}
        }
        JsonNode item=selected!=null?selected:marked!=null?marked:matching!=null?matching:list.get(0);
        String id=text(item,"id","semester_id","semesterId");if(id.isBlank()||id.length()>100)throw invalid("教务学期编号不完整");
        LocalDate start=date(text(item,"first_monday","firstMonday","start_date","begin_date","startDate","beginDate","from_date","fromDate"));
        LocalDate end=date(text(item,"end_date","finish_date","endDate","finishDate","to_date","toDate"));
        LocalDate monday=start.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        if(start.getYear()<2000||end.getYear()>2100||end.isBefore(start)||ChronoUnit.DAYS.between(monday,end)>=210)throw invalid("教务学期日期超出支持范围，未覆盖课表");
        String label=text(item,"semester_name","semester_text","text","semester","name");
        String year=text(item,"year","academic_year","school_year"),term=text(item,"term","term_name","termName");
        if(!year.isBlank()&&!(label.contains(year))){String t=term.isBlank()?label:term;label=year+"学年 "+(t.equals("1")?"第一学期":t.equals("2")?"第二学期":t);}
        if(label.isBlank())label="教务学期 "+id;
        if(label.length()>100)throw invalid("教务学期名称过长");
        return new Semester(id,label,monday,start,end);
    }
    static String clean(String value){
        if(value==null)return "";String text=value.strip();if(text.length()>100||text.chars().anyMatch(c->c<32||c==127))throw invalid("教务课程字段不完整，未覆盖课表");return text;
    }
    static String joined(JsonNode node,String arrayName,String... keys){
        var names=new LinkedHashSet<String>();var list=node.get(arrayName);
        if(list!=null&&list.isArray())for(var item:list){String value=item.isTextual()?item.asText():text(item,keys);if(!value.isBlank())names.add(value);}
        return String.join("、",names);
    }
    static String time(String value){if(value.matches("(?:[01]\\d|2[0-3]):[0-5]\\d(?::00)?"))return value.substring(0,5);throw invalid("教务课程时间不完整，未覆盖课表");}
    static Integer unit(JsonNode node,String... keys){String value=text(node,keys);if(value.isBlank())return null;try{int n=Integer.parseInt(value);if(n>=1&&n<=16)return n;}catch(Exception ignored){}throw invalid("教务节次不完整，未覆盖课表");}
    static List<CourseScheduleService.Course> week(JsonNode response,Semester semester,LocalDate from,LocalDate to){
        JsonNode root=data(response),list=array(response,"week_lessons","day_lessons","lesson_tables","course_tables","lesson_list","lessons");
        if(list.size()>1000)throw invalid("教务课程数量异常，未覆盖课表");
        var result=new ArrayList<CourseScheduleService.Course>();
        int dayIndex=0;
        for(var item:list){
            JsonNode children=null;for(String key:List.of("lessons","lesson_list","course_tables","lesson_tables")){var value=item.get(key);if(value!=null&&value.isArray()){children=value;break;}}
            if(children!=null){
                String day=text(item,"date","lesson_date","day_date","course_date");
                JsonNode dates=root==null?null:root.get("date_list");
                if(day.isBlank()&&dates!=null&&dates.isArray()&&dayIndex<dates.size()&&dates.get(dayIndex).isTextual())day=dates.get(dayIndex).asText();
                for(var lesson:children)result.add(course(lesson,day,semester,from,to));
            }else result.add(course(item,"",semester,from,to));
            dayIndex++;
        }
        // An explicit empty array is an empty week; unknown objects have already been rejected.
        if(root==null)throw invalid("教务课程回执为空");return result;
    }
    static CourseScheduleService.Course course(JsonNode raw,String groupDate,Semester semester,LocalDate from,LocalDate to){
        String name=clean(text(raw,"course_name","courseName","lesson_name","name"));if(name.isBlank())throw invalid("教务课程名称不完整，未覆盖课表");
        String day=text(raw,"date","lesson_date","day_date","course_date");if(day.isBlank())day=groupDate;
        Integer weekday=unit(raw,"week_day","weekday","day_of_week","weekDay");
        LocalDate actual;
        if(!day.isBlank()){actual=date(day);if(weekday!=null&&actual.getDayOfWeek().getValue()!=weekday)throw invalid("教务星期与日期不一致，未覆盖课表");weekday=actual.getDayOfWeek().getValue();}
        else {if(weekday==null||weekday>7)throw invalid("教务课程日期缺失，未覆盖课表");actual=from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusDays(weekday-1);}
        if(actual.isBefore(from)||actual.isAfter(to)||actual.isBefore(semester.start())||actual.isAfter(semester.end()))throw invalid("教务返回了范围外课程，未覆盖课表");
        int week=(int)(ChronoUnit.DAYS.between(semester.monday(),actual)/7)+1;
        Integer first=unit(raw,"start_unit","startUnit","unit"),last=unit(raw,"end_unit","endUnit");if(last==null)last=first;
        if(first==null){String section=text(raw,"section_text");var match=java.util.regex.Pattern.compile("^第?\\s*(\\d{1,2})\\s*(?:[-—~至]\\s*(\\d{1,2}))?\\s*节?$").matcher(section);if(match.matches()){first=Integer.parseInt(match.group(1));last=match.group(2)==null?first:Integer.parseInt(match.group(2));}}
        if(first!=null&&(first<1||last==null||last<first||last>16))throw invalid("教务节次不完整，未覆盖课表");
        String start=text(raw,"start_time","startTime"),end=text(raw,"end_time","endTime");
        if(!start.isBlank()||!end.isBlank()){
            start=time(start);end=time(end);if(start.compareTo(end)>=0)throw invalid("教务时间顺序异常，未覆盖课表");
            // Explicit clock times win over inferred standard bells, including special practice evenings.
            first=null;last=null;
        }else if(first==null)throw invalid("教务课程缺少钟点和节次，未覆盖课表");else{start=null;end=null;}
        String room=text(raw,"place","class_room","classroom","room","address");if(room.isBlank())room=joined(raw,"rooms","name","address");
        String teacher=text(raw,"teacher_name","teacher","teacherName");if(teacher.isBlank())teacher=joined(raw,"teachers","name","teacher_name","teacherName");
        return new CourseScheduleService.Course(name,weekday,start,end,List.of(week),clean(room),first,last,clean(teacher));
    }
    static List<CourseScheduleService.Course> merge(List<CourseScheduleService.Course> rows){
        var groups=new LinkedHashMap<CourseScheduleService.Course,SortedSet<Integer>>();
        for(var c:rows){var key=new CourseScheduleService.Course(c.name(),c.weekday(),c.startTime(),c.endTime(),List.of(),c.room(),c.startPeriod(),c.endPeriod(),c.teacher());groups.computeIfAbsent(key,k->new TreeSet<>()).addAll(c.weeks());}
        return groups.entrySet().stream().map(e->{var c=e.getKey();return new CourseScheduleService.Course(c.name(),c.weekday(),c.startTime(),c.endTime(),List.copyOf(e.getValue()),c.room(),c.startPeriod(),c.endPeriod(),c.teacher());}).toList();
    }
    static Profile profile(JsonNode user,JsonNode detail){
        String name=text(user,"user_name","userName","name"),code=text(user,"user_code","userCode","student_number","studentNumber"),college=text(user,"depart_name","departName","college_name"),className=text(user,"class_name","className");
        if (detail != null) {
            try {
                for (var section : array(detail, "list", "sections")) {
                    var fields = section.get("content");
                    if (fields == null || !fields.isArray()) continue;
                    for (var field : fields) {
                        String value = text(field, "content");
                        if (value.isBlank()) continue;
                        switch (text(field, "title")) {
                            case "姓名" -> name = value;
                            case "学号" -> code = value;
                            case "学院", "院系" -> college = value;
                            case "班级", "行政班" -> className = value;
                            default -> { }
                        }
                    }
                }
            } catch (ResponseStatusException ignored) {
                // An unavailable details section cannot erase the authenticated login profile.
            }
        }
        return new Profile(clean(name),clean(code),clean(college),clean(className));
    }
}
