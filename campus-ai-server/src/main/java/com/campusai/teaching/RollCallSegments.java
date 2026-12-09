package com.campusai.teaching;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** Uses the verified bell schedule, never a guessed duration divided by 45 minutes. */
public final class RollCallSegments {
    private RollCallSegments() {}
    public record Span(String start,String end) {}
    public static List<Span> split(long school,String start,String end){
        return split(null, school, start, end);
    }
    public static List<Span> split(org.springframework.jdbc.core.JdbcTemplate db,long school,String start,String end){
        Integer count=AttendancePeriods.isZhongdeSchool(db, school)?ZhongdeBellSchedule.periods(LocalTime.parse(start),LocalTime.parse(end)):null;
        if(count==null||count<=2)return List.of(new Span(start,end));
        int first=0;
        for(int i=1;i<=12;i++)if(ZhongdeBellSchedule.times(i,i,true,false)[0].equals(start)){first=i;break;}
        if(first==0)return List.of(new Span(start,end));
        var result=new ArrayList<Span>();
        for(int offset=0;offset<count;offset+=2){
            var times=ZhongdeBellSchedule.times(first+offset,first+Math.min(offset+1,count-1),true,false);
            result.add(new Span(times[0],offset+2>=count?end:times[1]));
        }
        return List.copyOf(result);
    }

    static boolean sameTeachingWindow(long school, java.time.Instant firstStart, java.time.Instant firstEnd,
                                      java.time.Instant secondStart, java.time.Instant secondEnd) {
        if (firstStart.equals(secondStart) && firstEnd.equals(secondEnd)) return true;
        var a = firstStart.atZone(TeachingService.ZONE);
        var b = secondStart.atZone(TeachingService.ZONE);
        if (!a.toLocalDate().equals(b.toLocalDate())) return false;
        var first = split(school, a.toLocalTime().toString(), firstEnd.atZone(TeachingService.ZONE).toLocalTime().toString());
        var second = split(school, b.toLocalTime().toString(), secondEnd.atZone(TeachingService.ZONE).toLocalTime().toString());
        return first.containsAll(second) || second.containsAll(first);
    }
}
