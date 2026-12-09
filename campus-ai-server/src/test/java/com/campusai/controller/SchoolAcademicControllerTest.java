package com.campusai.controller;
import com.campusai.security.AuthSessionService;
import com.campusai.timetable.SchoolAcademicSyncService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.function.BooleanSupplier;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
class SchoolAcademicControllerTest {
 @Test void credentialRequestRequiresCurrentFeatureNoticeAndUsesAuthenticatedOwner()throws Exception{
  var service=mock(SchoolAcademicSyncService.class);var sessions=mock(AuthSessionService.class);when(sessions.active("session",101L,"STUDENT")).thenReturn(true);
  var mvc=MockMvcBuilders.standaloneSetup(new SchoolAcademicController(service,sessions)).build();
  mvc.perform(post("/api/timetable/courses/academic/sync").requestAttr("currentUserId",101L).requestAttr("currentSessionId","session").requestAttr("currentUserRole","STUDENT").contentType("application/json").content("{\"username\":\"student\",\"password\":\"synthetic\",\"revision\":0}")).andExpect(status().isBadRequest());verifyNoInteractions(service);
  when(service.sync(eq(101L),eq("student"),eq("synthetic"),eq(0),any())).thenAnswer(call->{BooleanSupplier active=call.getArgument(4);org.junit.jupiter.api.Assertions.assertTrue(active.getAsBoolean());return null;});
  mvc.perform(post("/api/timetable/courses/academic/sync").requestAttr("currentUserId",101L).requestAttr("currentSessionId","session").requestAttr("currentUserRole","STUDENT").contentType("application/json").content("{\"username\":\"student\",\"password\":\"synthetic\",\"revision\":0,\"noticeVersion\":\"2026-11-04\"}")).andExpect(status().isOk());verify(service).sync(eq(101L),eq("student"),eq("synthetic"),eq(0),any());verify(sessions).active("session",101L,"STUDENT");
 }
 @Test void exactRequestAndReceiptUseTheAuthenticatedOwnerAndDisableCaching()throws Exception{
  var service=mock(SchoolAcademicSyncService.class);var sessions=mock(AuthSessionService.class);when(sessions.active("session",101L,"STUDENT")).thenReturn(true);var mvc=MockMvcBuilders.standaloneSetup(new SchoolAcademicController(service,sessions)).build();String id=java.util.UUID.randomUUID().toString();
  when(service.sync(eq(101L),eq("student"),eq("synthetic"),eq(0),eq(id),any())).thenAnswer(call->{org.junit.jupiter.api.Assertions.assertTrue(((BooleanSupplier)call.getArgument(5)).getAsBoolean());return null;});
  String data="{\"username\":\"student\",\"password\":\"synthetic\",\"revision\":0,\"noticeVersion\":\"2026-11-04\",\"requestId\":\""+id+"\"}";
  mvc.perform(post("/api/timetable/courses/academic/sync").requestAttr("currentUserId",101L).requestAttr("currentSessionId","session").requestAttr("currentUserRole","STUDENT").contentType("application/json").content(data)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
  when(service.status(eq(101L),eq(id),any())).thenAnswer(call->{org.junit.jupiter.api.Assertions.assertTrue(((BooleanSupplier)call.getArgument(2)).getAsBoolean());return null;});
  mvc.perform(get("/api/timetable/courses/academic/requests/"+id).requestAttr("currentUserId",101L).requestAttr("currentSessionId","session").requestAttr("currentUserRole","STUDENT")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
  verify(service).sync(eq(101L),eq("student"),eq("synthetic"),eq(0),eq(id),any());verify(service).status(eq(101L),eq(id),any());
 }
}
