package com.campusai.teaching;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
/** Verified against supplied 113428.jpeg; no inferred practice-week classification. */
public final class ZhongdeBellSchedule {
 private ZhongdeBellSchedule(){}
 public static final LocalDate FIRST_MONDAY=LocalDate.of(2026,9,7);
 public static final String TERM="2026–2027 第一学期";
 private static final String[] START={"08:30","09:20","10:20","11:10","14:00","14:50","15:50","16:40","18:20","19:10","20:00","20:50"};
 private static final String[] END={"09:15","10:05","11:05","11:55","14:45","15:35","16:35","17:25","19:05","19:55","20:45","21:35"};
 public static String[] times(int first,int last,boolean practice,boolean continuous){
  if(first<1||last<first||last>12||(last>10&&!practice)||(continuous&&(!practice||first!=9||last!=12)))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"节次或实践专周规则未核验");
  return new String[]{START[first-1],continuous?"21:25":END[last-1]};
 }
 static Integer periods(LocalTime start,LocalTime end){
  if(start.getSecond()!=0||start.getNano()!=0||end.getSecond()!=0||end.getNano()!=0)return null;
  int first=Arrays.asList(START).indexOf(start.toString());
  if(first==8&&LocalTime.of(21,25).equals(end))return 4;
  if(first==10&&LocalTime.of(21,25).equals(end))return 2;
  int last=Arrays.asList(END).indexOf(end.toString());
  return first>=0&&last>=first?last-first+1:null;
 }
}
