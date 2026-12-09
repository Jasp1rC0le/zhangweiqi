package com.campusai.controller;
import com.campusai.teaching.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
@Timeout(30) class ManualAttendanceIdentityTest {
 TeachingIntakeHttpTest f;TeachingSelectionService service;
 @BeforeEach void setup()throws Exception{f=new TeachingIntakeHttpTest();f.setup();service=f.context.getBean(TeachingSelectionService.class);}
 @AfterEach void close()throws Exception{f.close();}
 @Test void manualBindingExposesOnlyOwnAcademicIdentity(){var own=service.mine(2);assertEquals(true,own.get("bound"));assertTrue(own.get("identity").toString().contains("合成同学"));assertEquals(java.util.List.of(),own.get("options"));assertEquals(false,service.mine(3).get("bound"));assertEquals(false,service.mine(9).get("bound"));}
 @Test void inactiveMembershipIsNeverReinterpretedAsManualBinding(){String student=f.db.queryForObject("SELECT id FROM teaching_students WHERE user_id=2",String.class);f.db.update("INSERT INTO teaching_intake_memberships(school_id,student_id,class_id,status) VALUES(1,?,?,'left')",student,f.classId);assertEquals(false,service.mine(2).get("bound"));}
}
