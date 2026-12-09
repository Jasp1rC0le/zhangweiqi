package com.campusai.teaching;
import org.springframework.jdbc.core.*;
import java.util.*;
final class LeaveTypes {
 private LeaveTypes(){}
 private static final Map<JdbcTemplate,Boolean> READY=Collections.synchronizedMap(new WeakHashMap<>());
 static boolean ready(JdbcTemplate db){return READY.computeIfAbsent(db,key->Boolean.TRUE.equals(key.execute((ConnectionCallback<Boolean>)connection->{
  for(String table:List.of("teaching_attendance_requests","TEACHING_ATTENDANCE_REQUESTS"))try(var columns=connection.getMetaData().getColumns(connection.getCatalog(),null,table,null)){while(columns.next())if("leave_type".equalsIgnoreCase(columns.getString("COLUMN_NAME")))return true;}return false;
 })));}
 static final Set<String> VALUES=Set.of("PERSONAL","OFFICIAL","SICK","UNSPECIFIED");
 static String label(String type){return switch(type){case "PERSONAL"->"事假";case "OFFICIAL"->"公假";case "SICK"->"病假";default->"未分类请假";};}
}
