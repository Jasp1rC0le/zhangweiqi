package com.campusai.controller;
import com.campusai.teaching.*;import com.campusai.security.*;import com.campusai.exception.GlobalExceptionHandler;import io.jsonwebtoken.Claims;import org.junit.jupiter.api.*;import org.springframework.test.web.servlet.*;import org.springframework.test.web.servlet.setup.MockMvcBuilders;import tools.jackson.databind.ObjectMapper;
import static org.mockito.Mockito.*;import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
class AttendanceRegisterHttpTest{
 AttendanceRegisterService service;AttendanceRegisterWriter writer;MockMvc mvc;
 @BeforeEach void setup(){service=mock(AttendanceRegisterService.class);writer=mock(AttendanceRegisterWriter.class);var jwt=mock(JwtService.class);var sessions=mock(AuthSessionService.class);var claims=mock(Claims.class);when(claims.getSubject()).thenReturn("4");when(claims.get("role",String.class)).thenReturn("STUDENT");when(claims.get("sid",String.class)).thenReturn("synthetic");when(jwt.parseToken("valid")).thenReturn(claims);when(sessions.active("synthetic",4L,"STUDENT")).thenReturn(true);mvc=MockMvcBuilders.standaloneSetup(new AttendanceRegisterController(service,writer,new ObjectMapper())).setControllerAdvice(new GlobalExceptionHandler()).addInterceptors(new JwtInterceptor(jwt,sessions)).build();}
 @Test void allRecordAndExportRoutesDenyAnonymousBeforeAnyRead()throws Exception{mvc.perform(get("/api/teaching/register/options").param("view","SECRETARY")).andExpect(status().isUnauthorized());for(String path:new String[]{"page","lessons","export","absences","absences/records"})mvc.perform(post("/api/teaching/register/"+path).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());verifyNoInteractions(service,writer);}
 @Test void absenceQueriesDefaultToFirstPageAndConjunctiveCriteria()throws Exception{
  var filter=new AttendanceRegisterService.AbsenceFilter("STUDENT",null,null,"TERM",null,null,null);
  var criteria=new AttendanceRegisterService.AbsenceCriteria(40,null,false);
  mvc.perform(post("/api/teaching/register/absences").header("Authorization","Bearer valid").contentType("application/json")
      .content("{\"filter\":{\"view\":\"STUDENT\",\"semester\":\"TERM\"},\"criteria\":{\"minimumHours\":40}}"))
      .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
  verify(service).absences(4L,filter,criteria,0);
  String studentId="00000000-0000-4000-8000-000000000001";
  mvc.perform(post("/api/teaching/register/absences/records").header("Authorization","Bearer valid").contentType("application/json")
      .content("{\"filter\":{\"view\":\"STUDENT\",\"semester\":\"TERM\"},\"studentId\":\""+studentId+"\"}"))
      .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
  verify(service).absenceRecords(4L,filter,studentId,0);
 }
 @Test void unknownMutationOrSqlPropertiesAreRejectedBeforeRead()throws Exception{mvc.perform(post("/api/teaching/register/export").header("Authorization","Bearer valid").contentType("application/json").content("{\"view\":\"STUDENT\",\"sql\":\"select * from users\"}")).andExpect(status().isBadRequest());verifyNoInteractions(service,writer);}
}
