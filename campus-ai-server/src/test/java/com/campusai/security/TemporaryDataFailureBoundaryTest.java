package com.campusai.security;

import com.campusai.controller.ClassCheckInController;
import com.campusai.exception.GlobalExceptionHandler;
import com.campusai.teaching.ClassCheckInService;
import com.campusai.teaching.TeacherAttendanceWrite;
import org.junit.jupiter.api.Test;
import org.springframework.dao.*;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;

class TemporaryDataFailureBoundaryTest {
    @RestController static class Probe {
        @GetMapping("/api/probe/{kind}") Object read(@PathVariable String kind){
            RuntimeException failure=switch(kind){
                case "timeout" -> new QueryTimeoutException("SECRET SQL private-host");
                case "connection" -> new org.springframework.jdbc.CannotGetJdbcConnectionException("SECRET SQL private-host");
                case "transport" -> new RecoverableDataAccessException("SECRET SQL private-host");
                case "transaction" -> new CannotCreateTransactionException("SECRET SQL private-host");
                case "rollback" -> new org.springframework.transaction.TransactionSystemException("SECRET SQL private-host");
                default -> new org.springframework.jdbc.BadSqlGrammarException("SECRET","SELECT PRIVATE",new java.sql.SQLException());
            };throw failure;
        }
    }
    @Test void temporaryDataFailuresAreSanitizedBoundedAndDoNotClaimAWriteWasRolledBack()throws Exception{
        var mvc=MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build();
        for(String kind:new String[]{"timeout","connection","transport","transaction","rollback"})mvc.perform(get("/api/probe/"+kind))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After","2"))
                .andExpect(header().string("Cache-Control","no-store"))
                .andExpect(content().string(containsString("结果尚未确认")))
                .andExpect(content().string(not(containsString("SECRET"))))
                .andExpect(content().string(not(containsString("private-host"))))
                .andExpect(content().string(not(containsString("未写入"))));
    }
    @Test void invalidSqlDoesNotMasqueradeAsTemporaryOverload()throws Exception{
        MockMvcBuilders.standaloneSetup(new Probe()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/api/probe/syntax")).andExpect(status().isInternalServerError())
                .andExpect(content().string(not(containsString("SECRET"))));
    }

    @Test void checkInCommitUncertaintyDoesNotAdvertiseAnAutomaticRetry() throws Exception {
        var checkIns = mock(ClassCheckInService.class);
        var browser = mock(CheckInBrowserCredentials.class);
        String lesson = "00000000-0000-4000-8000-000000000001";
        String digest = "a".repeat(64);
        when(browser.requireSignedAction(eq(1L), eq("session"), isNull(), isNull(), eq("submit"), eq(lesson),
                any(byte[].class), isNull(), isNull())).thenReturn(digest);
        when(checkIns.submit(eq(1L), eq(lesson), eq(digest), eq("session"), any(ClassCheckInService.Submission.class)))
                .thenThrow(new org.springframework.transaction.TransactionSystemException("private commit details"));
        var controller = new ClassCheckInController(checkIns, mock(CheckInDevice.class), browser, new ObjectMapper(),
                new TeacherAttendanceWrite(mock(AuthSessionService.class)));
        var mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build();
        for (String suffix : new String[]{"", "/position", "/scan"}) {
            mvc.perform(post("/api/teaching/check-in/student/" + lesson + suffix)
                            .requestAttr("currentUserId", 1L).requestAttr("currentSessionId", "session")
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().doesNotExist("Retry-After"))
                    .andExpect(header().doesNotExist(TeachingRequestGate.ADMISSION_HEADER))
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(containsString("签到结果待核对")))
                    .andExpect(content().string(not(containsString("private commit details"))));
        }
        verify(checkIns, times(3)).submit(eq(1L), eq(lesson), eq(digest), eq("session"), any());
    }
}
