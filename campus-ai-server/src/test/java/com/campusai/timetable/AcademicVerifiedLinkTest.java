package com.campusai.timetable;

import java.util.*;
import com.campusai.teaching.AcademicLoginResolver;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AcademicVerifiedLinkTest {
    SchoolAcademicAttendanceBridgeTest f;SchoolAcademicAttendanceBridge bridge;TransactionTemplate tx;
    @BeforeEach void setup(){
        f=new SchoolAcademicAttendanceBridgeTest();bridge=f.fixture(false);
        f.db.execute("CREATE TABLE teaching_intake_memberships(school_id BIGINT,student_id VARCHAR(36),class_id VARCHAR(36),status VARCHAR(16))");
        f.db.execute("CREATE TABLE teaching_binding_audit(id VARCHAR(36),school_id BIGINT,student_id VARCHAR(36),actor_id BIGINT,old_user_id BIGINT,new_user_id BIGINT,recorded_at TIMESTAMP)");
        f.db.execute("CREATE TABLE teaching_student_claims(school_id BIGINT,user_id BIGINT,student_number VARCHAR(40),status VARCHAR(16),reviewer_id BIGINT,evidence_ref VARCHAR(200))");
        f.db.execute("CREATE TABLE teaching_claim_versions(school_id BIGINT,user_id BIGINT,revision INT)");
        f.db.execute("CREATE TABLE teaching_claim_audit(id VARCHAR(36),school_id BIGINT,user_id BIGINT,revision INT,actor_id BIGINT,action VARCHAR(30),student_number VARCHAR(40),status VARCHAR(16),evidence_ref VARCHAR(200))");
        f.db.execute("INSERT INTO teaching_students VALUES('unclaimed',1,'class','S001','合成同学',NULL)");
        f.db.execute("INSERT INTO teaching_intake_memberships VALUES(1,'unclaimed','class','active')");
        tx=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(f.db.getDataSource())));
    }
    void commit(SchoolAcademicSyncService.Profile profile){tx.execute(status->bridge.commit(101,f.input,profile,1,()->true));}
    Long linked(){return f.db.queryForObject("SELECT user_id FROM teaching_students WHERE id='unclaimed'",Long.class);}
    @Test void authenticatedSchoolProfileLinksOnlyItsExactActiveRosterAndDoesNotGrantStaffAccess(){
        commit(f.profile);assertEquals(101L,linked());assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
        commit(f.profile);assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
        assertEquals(202L,f.db.queryForObject("SELECT user_id FROM teaching_students WHERE id='other'",Long.class));verifyNoInteractions(f.teaching);
    }
    @Test void identityOnlyVerificationRecognizesImportedDepartmentPlaceholderAndEnablesNextLogin() {
        f.db.update("UPDATE teaching_classes SET college='中德' WHERE id='class'");
        var resolver=new AcademicLoginResolver(f.db,true);
        assertNull(resolver.resolve("S001","STUDENT"));
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,f.profile,()->true));
        assertEquals(101L,linked());
        assertEquals(101L,resolver.resolve("S001","STUDENT"));
        verifyNoInteractions(f.schedules);
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,f.profile,()->true));
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit",Integer.class));
        f.db.update("UPDATE teaching_intake_memberships SET status='left'");
        assertNull(resolver.resolve("S001","STUDENT"));
    }
    @Test void nameCollegeClassMissingAndAmbiguousEvidenceNeverLink(){
        for(var p:List.of(new SchoolAcademicSyncService.Profile("别人","S001",f.profile.college(),f.profile.className()),new SchoolAcademicSyncService.Profile(f.profile.name(),"S001","另一学院",f.profile.className()),new SchoolAcademicSyncService.Profile(f.profile.name(),"S001",f.profile.college(),"另一班"),new SchoolAcademicSyncService.Profile("","","",""))){commit(p);assertNull(linked());}
        f.db.execute("INSERT INTO teaching_intake_memberships VALUES(1,'unclaimed','class','active')");commit(f.profile);assertNull(linked());
    }
    @Test void existingBindingInactiveMembershipAndExplicitAdministrativeUnbindAreRespected(){
        f.db.update("UPDATE teaching_students SET user_id=303 WHERE id='unclaimed'");assertEquals(409,assertThrows(ResponseStatusException.class,()->commit(f.profile)).getStatusCode().value());
        f.db.update("UPDATE teaching_students SET user_id=NULL WHERE id='unclaimed'");f.db.update("UPDATE teaching_intake_memberships SET status='left'");commit(f.profile);assertNull(linked());
        f.db.update("UPDATE teaching_intake_memberships SET status='active'");f.db.execute("INSERT INTO teaching_binding_audit VALUES('old',1,'unclaimed',1,303,NULL,CURRENT_TIMESTAMP)");commit(f.profile);assertNull(linked());
    }
    @Test void accountSessionAndSchoolAreRecheckedAndScheduleFailureRollsBackTheWholeAssociation(){
        assertEquals(401,assertThrows(ResponseStatusException.class,()->tx.execute(status->bridge.commit(101,f.input,f.profile,1,()->false))).getStatusCode().value());assertNull(linked());
        assertEquals(403,assertThrows(ResponseStatusException.class,()->tx.execute(status->bridge.commit(101,f.input,f.profile,2,()->true))).getStatusCode().value());assertNull(linked());
        when(f.schedules.saveAcademicImported(eq(101L),any(),eq(1L),any())).thenThrow(new IllegalStateException("synthetic revision conflict"));assertThrows(IllegalStateException.class,()->commit(f.profile));assertNull(linked());assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
    }
    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "REJECTED"})
    void verifiedRosterReplacesAnUnverifiedClaimDuringTimetableSync(String status) {
        f.db.update("INSERT INTO teaching_student_claims VALUES(1,101,'S002',?,NULL,NULL)", status);
        f.db.update("INSERT INTO teaching_claim_versions VALUES(1,101,1)");
        commit(f.profile);
        assertEquals(101L, linked());
        assertEquals("APPROVED", f.db.queryForObject("SELECT status FROM teaching_student_claims", String.class));
        assertEquals("S001", f.db.queryForObject("SELECT student_number FROM teaching_student_claims", String.class));
        assertEquals(2, f.db.queryForObject("SELECT revision FROM teaching_claim_versions", Integer.class));
        assertEquals("SCHOOL_LOGIN_VERIFIED", f.db.queryForObject("SELECT evidence_ref FROM teaching_claim_audit", String.class));
        verify(f.schedules).saveAcademicImported(eq(101L), eq(f.input), eq(1L), any());
    }

    @Test void missingRosterDoesNotPreventSyncingTheVerifiedPersonalTimetable() {
        f.db.update("DELETE FROM teaching_intake_memberships");
        commit(f.profile);
        assertNull(linked());
        verify(f.schedules).saveAcademicImported(eq(101L), eq(f.input), eq(1L), any());
        assertEquals(0, f.db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit", Integer.class));
    }

    @Test void omittedCollegeAndClassUseTheUniqueActiveRosterForTheVerifiedStudent() {
        var profile = new SchoolAcademicSyncService.Profile(f.profile.name(), f.profile.studentNumber(), "", null);
        commit(profile);
        assertEquals(101L, linked());
        assertEquals("LINKED", bridge.reconcile(101, f.input, profile, 1, f.first, f.last, () -> true).state());
        assertEquals("SCHOOL_LOGIN_VERIFIED", f.db.queryForObject(
                "SELECT evidence_ref FROM teaching_claim_audit", String.class));
    }

    void verificationRejected(SchoolAcademicSyncService.Profile profile, String reason) {
        var failure=assertThrows(ResponseStatusException.class,()->tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,profile,()->true)));
        assertEquals(422,failure.getStatusCode().value());
        assertTrue(failure.getReason().contains(reason),failure.getReason());
        assertNull(linked());
        assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
        assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit",Integer.class));
        verifyNoInteractions(f.schedules,f.teaching);
    }
    @Test void verifiedIdentityNamesTheFailedFieldWithoutDisclosingAnotherProfile() {
        verificationRejected(new SchoolAcademicSyncService.Profile("不同姓名","S001",f.profile.college(),f.profile.className()),"姓名与考勤名单不一致");
        verificationRejected(new SchoolAcademicSyncService.Profile(f.profile.name(),"S001","不同学院",f.profile.className()),"学院与考勤名单不一致");
        verificationRejected(new SchoolAcademicSyncService.Profile(f.profile.name(),"S001",f.profile.college(),"不同班级"),"班级与考勤名单不一致");
        verificationRejected(new SchoolAcademicSyncService.Profile("","","",""),"学籍资料不完整");
    }
    @Test void missingInactiveAmbiguousAndAdministrativelyUnboundRecordsAreExplained() {
        verificationRejected(new SchoolAcademicSyncService.Profile(f.profile.name(),"S002",f.profile.college(),f.profile.className()),"有效在读记录");
        f.db.update("UPDATE teaching_intake_memberships SET status='transfer_out'");
        verificationRejected(f.profile,"有效在读记录");
        f.db.update("UPDATE teaching_intake_memberships SET status='active'");
        f.db.execute("INSERT INTO teaching_intake_memberships VALUES(1,'unclaimed','class','active')");
        verificationRejected(f.profile,"记录不唯一");
        f.db.update("DELETE FROM teaching_intake_memberships");
        f.db.execute("INSERT INTO teaching_intake_memberships VALUES(1,'unclaimed','class','active')");
        f.db.execute("INSERT INTO teaching_binding_audit VALUES('old',1,'unclaimed',1,303,NULL,CURRENT_TIMESTAMP)");
        var failure=assertThrows(ResponseStatusException.class,()->tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,f.profile,()->true)));
        assertTrue(failure.getReason().contains("管理员解除关联"));assertNull(linked());
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
    }
    @Test void fullWidthBracketsAndWhitespaceStillLinkTheExactVerifiedClassOnlyOnce() {
        f.db.update("UPDATE teaching_classes SET college='中德',name='25物联网工程(本)1班' WHERE id='class'");
        var profile=new SchoolAcademicSyncService.Profile(" 合成 同学 "," S001 ","合成学院","25物联网工程（本）1 班");
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,profile,()->true));
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,profile,()->true));
        assertEquals(101L,linked());
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit",Integer.class));
    }

    SchoolAcademicSyncService.Profile classProfile(String name) {
        return new SchoolAcademicSyncService.Profile(f.profile.name(), f.profile.studentNumber(), f.profile.college(), name);
    }
    void formattedRoster() {
        f.db.update("UPDATE teaching_classes SET name='25物联网工程(本)1班' WHERE id='class' AND school_id=1");
    }
    void additionalClass(String id, String name) {
        f.db.update("INSERT INTO teaching_classes VALUES(?,1,?,?)", id, f.profile.college(), name);
        f.db.update("INSERT INTO teaching_students VALUES(?,1,?,'S009','另一合成同学',NULL)", id, id);
        f.db.update("INSERT INTO teaching_intake_memberships VALUES(1,?,?,'active')", id, id);
    }
    @ParameterizedTest
    @ValueSource(strings={"物联网工程1班", "25物联网工程1班", "2025级物联网工程1班", "25级物联网工程（本科）1班",
            "2025物联网工程(本)01班", "物联网工程一班", " 25 物联网工程（本）1 班 ", "２５物联网工程（本科）１班"})
    void unambiguousSchoolClassFormattingLinksAndEnablesTheStudentAlias(String name) {
        formattedRoster();
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,classProfile(name),()->true));
        assertEquals(101L,linked());
        assertEquals(101L,new AcademicLoginResolver(f.db,true).resolve("S001","STUDENT"));
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,classProfile(name),()->true));
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_claim_audit",Integer.class));
        assertEquals("STUDENT",f.db.queryForObject("SELECT role FROM users WHERE id=101",String.class));
        verifyNoInteractions(f.schedules,f.teaching);
    }
    @Test void anOmittedCohortNeverChoosesBetweenTwoActiveYears() {
        formattedRoster();additionalClass("previous-year","24物联网工程(本)1班");
        verificationRejected(classProfile("物联网工程1班"),"无法唯一对应");
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,classProfile("2025级物联网工程（本科）1班"),()->true));
        assertEquals(101L,linked());
        assertNull(f.db.queryForObject("SELECT user_id FROM teaching_students WHERE id='previous-year'",Long.class));
    }
    @Test void anOmittedDegreeNeverChoosesBetweenUndergraduateAndCollegeClasses() {
        formattedRoster();additionalClass("college-level","25物联网工程(专)1班");
        verificationRejected(classProfile("25物联网工程1班"),"无法唯一对应");
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,classProfile("25级物联网工程（本科）1班"),()->true));
        assertEquals(101L,linked());
        assertNull(f.db.queryForObject("SELECT user_id FROM teaching_students WHERE id='college-level'",Long.class));
    }
    @ParameterizedTest
    @ValueSource(strings={"25物联网工程(本)2班","24物联网工程(本)1班","25物联网工程(专)1班","25物联网应用工程(本)1班","物联网工程"})
    void otherGroupsYearsDegreesAndSimilarMajorsNeverBecomeTheSameClass(String name) {
        formattedRoster();verificationRejected(classProfile(name),"班级与考勤名单不一致");
    }
    @Test void otherSchoolAndOrphanMembershipsCannotMakeThisSchoolClassAmbiguous() {
        formattedRoster();
        f.db.update("UPDATE teaching_classes SET name='24物联网工程(本)1班',college=? WHERE id='other'",f.profile.college());
        f.db.execute("INSERT INTO teaching_intake_memberships VALUES(2,'other','other','active')");
        f.db.update("INSERT INTO teaching_classes VALUES('orphan',1,?,'24物联网工程(本)1班')",f.profile.college());
        f.db.execute("INSERT INTO teaching_intake_memberships VALUES(1,'missing-student','orphan','active')");
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,classProfile("物联网工程1班"),()->true));
        assertEquals(101L,linked());
        assertEquals(202L,f.db.queryForObject("SELECT user_id FROM teaching_students WHERE id='other'",Long.class));
    }
    @Test void theSameAliasIsRecognizedByExistingBindingAndScheduleComparison() {
        formattedRoster();var profile=classProfile("物联网工程1班");
        tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,profile,()->true));
        assertEquals("LINKED",bridge.reconcile(101,f.input,profile,1,f.first,f.last,()->true).state());
        assertEquals(101L,linked());
        assertEquals(1,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
    }
    @Test void classAliasDoesNotOverrideAnotherAccountOrADifferentApprovedClaim() {
        formattedRoster();var profile=classProfile("物联网工程1班");
        f.db.update("UPDATE teaching_students SET user_id=303 WHERE id='unclaimed'");
        assertEquals(409,assertThrows(ResponseStatusException.class,()->tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,profile,()->true))).getStatusCode().value());
        assertEquals(303L,linked());
        f.db.update("UPDATE teaching_students SET user_id=NULL WHERE id='unclaimed'");
        f.db.execute("INSERT INTO teaching_student_claims VALUES(1,101,'S002','APPROVED',NULL,NULL)");
        f.db.execute("INSERT INTO teaching_claim_versions VALUES(1,101,1)");
        assertEquals(409,assertThrows(ResponseStatusException.class,()->tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,profile,()->true))).getStatusCode().value());
        assertNull(linked());assertEquals("S002",f.db.queryForObject("SELECT student_number FROM teaching_student_claims",String.class));
        assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
    }
    @Test void aSessionRevokedAfterAssociationRollsBackBindingClaimsAndAudits() {
        formattedRoster();var reads=new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(401,assertThrows(ResponseStatusException.class,()->tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,classProfile("物联网工程1班"),()->reads.incrementAndGet()<3))).getStatusCode().value());
        assertNull(linked());
        for(String table:List.of("teaching_binding_audit","teaching_student_claims","teaching_claim_versions","teaching_claim_audit"))
            assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class));
    }
    @Test void aDisabledAccountCannotLinkByClassAlias() {
        formattedRoster();f.db.update("UPDATE users SET status=0 WHERE id=101");
        assertEquals(403,assertThrows(ResponseStatusException.class,()->tx.executeWithoutResult(status->bridge.verifyIdentity(101,1,classProfile("物联网工程1班"),()->true))).getStatusCode().value());
        assertNull(linked());assertEquals(0,f.db.queryForObject("SELECT COUNT(*) FROM teaching_binding_audit",Integer.class));
    }
}
