package com.campusai.timetable;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import tools.jackson.databind.ObjectMapper;

/** Exact commit evidence only: no school login, password, token or profile is retained. */
@Service
public class SchoolAcademicSyncReceipts {
    private final JdbcTemplate db; private final ObjectMapper json;
    public SchoolAcademicSyncReceipts(JdbcTemplate db,ObjectMapper json){this.db=db;this.json=json;}
    public record Receipt(String requestId, int baseRevision, int revision, int occurrences, int weeks, String firstDate,
                          String snapshotSha256,
                          @JsonInclude(JsonInclude.Include.NON_NULL) SchoolAcademicAttendanceBridge.LinkIssue attendanceIssue) {}
    static void validId(String id){try{if(id==null||!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException();}catch(Exception failure){throw SchoolAcademicClient.invalid("同步编号无效，请重新打开同步入口");}}
    private String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    String fingerprint(CourseScheduleService.Snapshot snapshot){return sha(json.writeValueAsString(List.of(snapshot.revision(),snapshot.semester(),snapshot.firstMonday().toString(),snapshot.remindDays(),snapshot.courses())));}
    @Transactional(propagation=Propagation.MANDATORY)
    public void record(long owner,long school,String id,int base,CourseScheduleService.Snapshot snapshot,int occurrences,int weeks,
                       String firstDate, SchoolAcademicAttendanceBridge.LinkIssue attendanceIssue) {
        validId(id);var receipt=new Receipt(id,base,snapshot.revision(),occurrences,weeks,firstDate,fingerprint(snapshot),attendanceIssue);
        db.update("INSERT INTO material_command_receipts(owner_id,school_id,request_id,kind,payload_sha256,result_json) VALUES(?,?,?,'ACADEMIC_SYNC',?,?)",owner,school,id,sha(base+":"+id),json.writeValueAsString(receipt));
    }
    @Transactional(readOnly=true)
    public Receipt find(long owner,long school,String id){
        validId(id);var rows=db.queryForList("SELECT result_json FROM material_command_receipts WHERE owner_id=? AND school_id=? AND request_id=? AND kind='ACADEMIC_SYNC'",String.class,owner,school,id);
        return rows.isEmpty()?null:json.readValue(rows.get(0),Receipt.class);
    }
    boolean matches(Receipt receipt,CourseScheduleService.Snapshot snapshot){return snapshot!=null&&receipt.revision()==snapshot.revision()&&receipt.snapshotSha256().equals(fingerprint(snapshot));}
}
