package com.campusai.teaching;

import com.campusai.database.DatabaseTables;
import org.springframework.jdbc.core.JdbcTemplate;

/** Approval comes from a review receipt, never a manually selected EXCUSED status. */
final class ApprovedLeavePolicy {
 private final JdbcTemplate db;
 private volatile Boolean available;
 ApprovedLeavePolicy(JdbcTemplate db){this.db=db;}
 boolean available(){
  Boolean known=available;if(known!=null)return known;
  synchronized(this){
   if(available!=null)return available;
   // Legacy installations without requests stay readable. Database failures are not swallowed.
   available=DatabaseTables.exists(db,"teaching_attendance_requests");return Boolean.TRUE.equals(available);
  }
 }
 String projection(String attendance){
  return available()?"("+attendance+".status='EXCUSED' AND EXISTS(SELECT 1 FROM teaching_attendance_requests leave_request WHERE leave_request.lesson_id="+attendance+".lesson_id AND leave_request.student_id="+attendance+".student_id AND leave_request.request_kind IN ('LEAVE','LEAVE_APPEAL') AND leave_request.status='APPROVED'))":"FALSE";
 }
}
