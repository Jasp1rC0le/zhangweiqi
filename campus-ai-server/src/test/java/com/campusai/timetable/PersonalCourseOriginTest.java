package com.campusai.timetable;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PersonalCourseOriginTest {
    @Test void rebasedOccurrenceResolvesToTheOriginalTermAndOnlyTheCurrentOwner() {
        LocalDate monday=LocalDate.of(2026,11,16), day=LocalDate.of(2026,12,2);
        var raw=new CourseScheduleService.Course("计算机原理与组成",3,"08:30","11:55",List.of(2,3,4),"合成教室",null,null,"");
        var saved=new CourseScheduleService.Snapshot(11,"合成学期",monday,7,List.of(raw),Instant.EPOCH,Instant.EPOCH);
        String origin=PersonalCourseOrigin.id(7,11,day,CourseScheduleService.calendarCourse(raw));
        var targets=PersonalCourseOrigin.resolve(7,day,origin,List.of(saved),true,true);
        assertEquals(1,targets.size());
        var match=targets.get(0);
        assertEquals(monday,match.firstMonday());assertEquals(raw,match.course());
        assertEquals("10:05",match.parts().get(0).endTime());assertEquals("10:20",match.parts().get(1).startTime());
        assertTrue(PersonalCourseOrigin.resolve(8,day,origin,List.of(saved),true,true).isEmpty());
        assertTrue(PersonalCourseOrigin.resolve(7,day.plusWeeks(1),origin,List.of(saved),true,true).isEmpty());
        var overlapping=new CourseScheduleService.Snapshot(12,"另一份学期",monday.minusWeeks(1),7,List.of(raw),Instant.EPOCH,Instant.EPOCH);
        assertTrue(PersonalCourseOrigin.resolve(7,day,origin,List.of(saved,overlapping),true,true).isEmpty());
        String current=PersonalCourseOrigin.id(7,12,day,CourseScheduleService.calendarCourse(raw));
        assertEquals(2,PersonalCourseOrigin.resolve(7,day,current,List.of(saved,overlapping),true,true).size());
    }
}
