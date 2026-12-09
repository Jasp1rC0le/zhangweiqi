package com.campusai.timetable;

import com.campusai.mapper.UserMapper;
import com.campusai.user.entity.User;
import com.campusai.teaching.TeachingService;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Timeout(20)
class SchoolAcademicSyncReceiptsTest {
    @Configuration @EnableTransactionManagement(proxyTargetClass=true) static class Transactions {}
    AnnotationConfigApplicationContext context;DriverManagerDataSource source;JdbcTemplate db;
    ObjectMapper json=new ObjectMapper();CourseScheduleService schedules;SchoolAcademicAttendanceBridge bridge;SchoolAcademicSyncReceipts receipts;
    String schema;final String request=UUID.randomUUID().toString();
    final CourseScheduleService.Input input=new CourseScheduleService.Input(0,"合成学期",LocalDate.of(2026,12,21),7,List.of(new CourseScheduleService.Course("合成晚课",5,"18:20","21:25",List.of(1),"合成教室")));
    @BeforeEach void setup()throws Exception{
        String url="jdbc:h2:mem:sync_receipt_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1",user="sa",password="";
        if("true".equals(System.getenv("ATTENDANCE_MYSQL"))){String port=System.getenv("ZHONGDE_MYSQL_PORT");assertTrue(port.matches("[0-9]{4,5}"));user=System.getenv("ZHONGDE_MYSQL_USER");password=System.getenv("ZHONGDE_MYSQL_PASSWORD");schema="syncreceipts_synthetic_"+UUID.randomUUID().toString().replace("-","");String base="jdbc:mysql://127.0.0.1:"+port+"/";try(var connection=java.sql.DriverManager.getConnection(base,user,password);var statement=connection.createStatement()){statement.execute("CREATE DATABASE `"+schema+"` CHARACTER SET utf8mb4");}url=base+schema+"?serverTimezone=Asia/Shanghai";}
        source=new DriverManagerDataSource(url,user,password);db=new JdbcTemplate(source);
        db.execute("CREATE TABLE users(id BIGINT PRIMARY KEY,school_id BIGINT,status INT)");db.execute("INSERT INTO users VALUES(101,1,1),(202,2,1)");
        Set<String> names=Set.of("student_course_schedule_versions","student_course_schedules","personal_schedule_terms","personal_schedule_history","material_command_receipts");
        for(String sql:Files.readString(Path.of("src/main/resources/schema.sql")).split(";"))if(names.stream().anyMatch(name->sql.contains("CREATE TABLE IF NOT EXISTS "+name+" (")))db.execute(sql);
        context=new AnnotationConfigApplicationContext();context.register(Transactions.class);context.registerBean(PlatformTransactionManager.class,()->new DataSourceTransactionManager(source));
        context.registerBean(CourseScheduleService.class,()->new CourseScheduleService(db,json));context.registerBean(SchoolAcademicSyncReceipts.class,()->new SchoolAcademicSyncReceipts(db,json));
        context.registerBean(SchoolAcademicAttendanceBridge.class,()->new SchoolAcademicAttendanceBridge(db,context.getBean(CourseScheduleService.class),mock(TeachingService.class),context.getBean(SchoolAcademicSyncReceipts.class),false));context.refresh();
        schedules=context.getBean(CourseScheduleService.class);receipts=context.getBean(SchoolAcademicSyncReceipts.class);bridge=context.getBean(SchoolAcademicAttendanceBridge.class);
    }
    @AfterEach void close()throws Exception{if(context!=null)context.close();if(schema!=null){assertTrue(schema.matches("syncreceipts_synthetic_[a-f0-9]{32}"));try(var connection=source.getConnection();var statement=connection.createStatement()){statement.execute("DROP DATABASE `"+schema+"`");}}}
    void save(){bridge.commitWithReceipt(101,input,new SchoolAcademicSyncService.Profile("合成学生","synthetic-student","", ""),1,()->true,request,1,1,"2026-12-25");}
    SchoolAcademicSyncService service(SchoolAcademicClient client){var users=mock(UserMapper.class);User owner=new User();owner.setId(101L);owner.setSchoolId(1L);owner.setStatus(1);when(users.findById(101L)).thenReturn(owner);return new SchoolAcademicSyncService(client,schedules,users,bridge,receipts,1);}
    @Test void savedReceiptIsAtomicExactAndContainsNoSchoolCredentialsOrProfile(){
        save();var receipt=receipts.find(101,1,request);assertNotNull(receipt);assertTrue(receipts.matches(receipt,schedules.get(101L).schedule()));assertEquals(1,receipt.occurrences());
        assertNull(receipts.find(202,2,request));assertNull(receipts.find(101,2,request));
        String encoded=db.queryForObject("SELECT result_json FROM material_command_receipts",String.class);assertFalse(encoded.contains("synthetic-student"));assertFalse(encoded.contains("合成学生"));assertFalse(encoded.contains("password"));assertFalse(encoded.contains("token"));
        var status=service(mock(SchoolAcademicClient.class)).status(101,request,()->true);assertEquals("SAVED",status.state());assertEquals(1,status.schedule().courses().size());
    }
    @Test void receiptFailureRollsBackCoursesHistoryAndRevisionTogether(){
        db.execute("ALTER TABLE material_command_receipts ADD CONSTRAINT reject_sync CHECK(kind<>'ACADEMIC_SYNC')");assertThrows(org.springframework.dao.DataAccessException.class,this::save);
        for(String table:List.of("student_course_schedules","student_course_schedule_versions","personal_schedule_terms","personal_schedule_history","material_command_receipts"))assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class));
    }
    @Test void unknownIdentifiersAreExplicitlyUnsavedAndRevokedReadersCannotSeePrivateReceipt(){
        var service=service(mock(SchoolAcademicClient.class));assertEquals("NOT_SAVED",service.status(101,request,()->true).state());save();
        assertEquals(401,assertThrows(ResponseStatusException.class,()->service.status(101,request,()->false)).getStatusCode().value());assertEquals(403,assertThrows(ResponseStatusException.class,()->service.status(202,request,()->true)).getStatusCode().value());
        assertThrows(ResponseStatusException.class,()->service.status(101,"invalid",()->true));
    }
    @Test void newerUserEditsAreNeverReplacedByAnEarlierSchoolReceipt(){
        save();bridge.commit(101,new CourseScheduleService.Input(1,input.semester(),input.firstMonday(),7,List.of(new CourseScheduleService.Course("合成修改课程",5,"18:20","21:25",List.of(1),"新教室"))),null,1,()->true);
        var status=service(mock(SchoolAcademicClient.class)).status(101,request,()->true);assertEquals("SUPERSEDED",status.state());assertNull(status.schedule());assertEquals("合成修改课程",schedules.get(101L).schedule().courses().get(0).name());
    }
    @Test void repeatedCommitCannotOverwriteAConfirmedRequest(){
        save();assertEquals(409,assertThrows(ResponseStatusException.class,this::save).getStatusCode().value());assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM material_command_receipts",Integer.class));assertEquals(1,schedules.get(101L).schedule().revision());
    }
    @Test void twoBoundedReadsExposeProgressAndARecoverableReceiptWithoutRetainingALogin()throws Exception{
        var client=mock(SchoolAcademicClient.class);var service=service(client);var entered=new CountDownLatch(2);var release=new CountDownLatch(1);
        when(client.login("synthetic","synthetic-password")).thenReturn(json.readTree("{\"token\":\"synthetic-token\",\"secret\":\"synthetic-secret\",\"user_info\":{\"user_name\":\"合成学生\",\"biz_type_infos\":[{\"id\":1}]}}"));
        when(client.call(eq("/common/get-semester"),anyMap(),anyString(),anyString())).thenReturn(json.readTree("[{\"id\":1,\"current\":true,\"start_date\":\"2026-12-21\",\"end_date\":\"2027-01-03\"}]"));
        when(client.call(eq("/student/user/detail"),anyMap(),anyString(),anyString())).thenReturn(json.readTree("[]"));
        when(client.call(eq("/student/course/schedule/get-course-tables"),anyMap(),anyString(),anyString())).thenAnswer(call->{Map<String,String> params=call.getArgument(1);entered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return json.readTree("[{\"course_name\":\"合成晚课\",\"date\":\""+params.get("start_date")+"\",\"start_time\":\"18:20\",\"end_time\":\"21:25\",\"room\":\"合成教室\"}]");});
        var executor=Executors.newSingleThreadExecutor();try{var future=executor.submit(()->service.sync(101,"synthetic","synthetic-password",0,request,()->true));assertTrue(entered.await(5,TimeUnit.SECONDS));var reading=service.status(101,request,()->true);assertEquals("RUNNING",reading.state());assertEquals("COURSES",reading.phase());assertEquals(2,reading.totalWeeks());release.countDown();var result=future.get(5,TimeUnit.SECONDS);assertEquals(2,result.occurrences());assertEquals("SAVED",service.status(101,request,()->true).state());verify(client,times(1)).login(anyString(),anyString());}finally{release.countDown();executor.shutdownNow();}
    }
}
