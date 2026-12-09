package com.campusai.timetable;

import java.util.Locale;
import java.util.regex.Pattern;

/** Presentation-only aliases. Time, authorised enrolment and bidirectional uniqueness still decide linking. */
final class TimetableMatchKey {
 private static final String[] ROMAN={"Ⅰ","Ⅱ","Ⅲ","Ⅳ","Ⅴ","Ⅵ","Ⅶ","Ⅷ","Ⅸ","Ⅹ","Ⅺ","Ⅻ"};
 private static final String[] LATIN={"I","II","III","IV","V","VI","VII","VIII","IX","X","XI","XII"};
 private static final Pattern ANY_ROOM=Pattern.compile("[A-Z][0-9]{0,2}-[0-9]{2,4}[A-Z]?");
 private static final Pattern ROOM=Pattern.compile("[A-Z][0-9]{0,2}-[0-9]{2,4}[A-Z]?$");
 private static final String MAIN_CAMPUS="(本校区)";
 static String name(String value){String s=value==null?"":value;for(int i=0;i<ROMAN.length;i++)s=s.replace(ROMAN[i],LATIN[i]);return s.replace('（','(').replace('）',')').replace(" ","").replace("　","").replace("\t","").replace("\r","").replace("\n","");}
 static String room(String value){
  String s=name(value).replace('－','-').replace('—','-').replace('–','-');
  // The school app appends this default-campus label to the same room number.
  if(s.endsWith(MAIN_CAMPUS))s=s.substring(0,s.length()-MAIN_CAMPUS.length());
  String upper=s.toUpperCase(Locale.ROOT);
  var room=ROOM.matcher(upper);var codes=ANY_ROOM.matcher(upper);
  return codes.find()&&!codes.find()&&room.find()?room.group():s;
 }
 static String nameSql(String column){String s=column;for(int i=0;i<ROMAN.length;i++)s="REPLACE("+s+",'"+ROMAN[i]+"','"+LATIN[i]+"')";for(String[] pair:new String[][]{{"（","("},{"）",")"},{" ",""},{"　",""}})s="REPLACE("+s+",'"+pair[0]+"','"+pair[1]+"')";for(int c:new int[]{9,10,13})s="REPLACE("+s+",CHAR("+c+"),'')";return s;}
 static String roomSql(String column){
  String s=nameSql(column);
  for(String dash:new String[]{"－","—","–"})s="REPLACE("+s+",'"+dash+"','-')";
  s="REGEXP_REPLACE("+s+",'[(]本校区[)]$','')";
  return "CASE WHEN REGEXP_SUBSTR(UPPER("+s+"),'[A-Z][0-9]{0,2}-[0-9]{2,4}[A-Z]?',1,2) IS NOT NULL THEN "+s+" ELSE COALESCE(REGEXP_SUBSTR(UPPER("+s+"),'[A-Z][0-9]{0,2}-[0-9]{2,4}[A-Z]?$'),"+s+") END";
 }
 private TimetableMatchKey(){}
}
