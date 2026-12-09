package com.campusai.teaching;

import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Spreadsheet error values are never usable academic identity keys. */
public final class TeachingAcademicIdentifiers {
 private TeachingAcademicIdentifiers() {}
 private static final Set<String> ERRORS=Set.of("#N/A","N/A","NAN","#VALUE!","#REF!","#DIV/0!","#NAME?","#NUM!","#NULL!","#SPILL!","#CALC!","#GETTING_DATA");
 public static void requireStudentNumber(String number){
  if(number==null||number.isBlank()||ERRORS.contains(number.trim().toUpperCase(Locale.ROOT)))
   throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"学号待核对，请核验原始名册；未绑定账号");
 }
}
