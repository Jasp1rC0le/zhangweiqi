package com.campusai.controller;

import com.campusai.security.CheckInBrowserCredentials;
import com.campusai.security.CheckInDevice;
import com.campusai.teaching.NightRollCallService;
import com.campusai.teaching.TeacherAttendanceWrite;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NightRollCallDeviceHttpTest {
    private static final String ROUND = "1ffbbc1a-9567-44dc-9714-0058548bf396";
    private static final String BODY = "{\"latitude\":39,\"longitude\":117,\"accuracy\":8}";
    private final NightRollCallService service = mock(NightRollCallService.class);
    private final TeacherAttendanceWrite write = mock(TeacherAttendanceWrite.class);
    private final CheckInBrowserCredentials browser = mock(CheckInBrowserCredentials.class);
    private final MockMvc http = MockMvcBuilders.standaloneSetup(new NightRollCallController(
            service, write, mock(CheckInDevice.class), browser, new ObjectMapper())).build();

    @Test void retiredStudentAndStaffDelegationRoutesCannotReadOrWrite() throws Exception {
        String base = "/api/teaching/night-roll-call";
        for (String path : java.util.List.of("/student/responsibility", "/student/responsibility/classes/" + ROUND + "/rounds",
                "/staff/classes/" + ROUND + "/responsibilities/" + ROUND)) {
            http.perform(post(base + path).requestAttr("currentUserId", 12L).requestAttr("currentSessionId", "session")
                    .contentType("application/json").content("{}")).andExpect(status().isNotFound());
        }
        http.perform(get(base + "/staff/classes/" + ROUND + "/responsibilities").param("view", "COUNSELOR")
                .requestAttr("currentUserId", 12L)).andExpect(status().isNotFound());
        verifyNoInteractions(service, write);
    }

    @Test void legacyStudentWriteIsUnavailable() throws Exception {
        http.perform(post("/api/teaching/night-roll-call/student/" + ROUND)
                        .requestAttr("currentUserId", 12L).requestAttr("currentSessionId", "session")
                        .contentType("application/json").content(BODY))
                .andExpect(status().isNotFound());
        verifyNoInteractions(service, write, browser);
    }

    @Test void requiresBrowserProofForTheExactRoundAndRequestBeforeAnyWrite() throws Exception {
        var request = post("/api/teaching/check-in/student/night-roll-call/" + ROUND)
                .requestAttr("currentUserId", 12L).requestAttr("currentSessionId", "session")
                .contentType("application/json").content(BODY);
        when(browser.requireSignedAction(eq(12L), eq("session"), eq(null), eq(null), eq("night-roll-call"), eq(ROUND),
                aryEq(BODY.getBytes(StandardCharsets.UTF_8)), eq(null), eq(null)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT));
        http.perform(request).andExpect(status().isConflict());
        verifyNoInteractions(service, write);

        when(browser.requireSignedAction(eq(12L), eq("session"), eq("ticket"), eq("proof"), eq("night-roll-call"), eq(ROUND),
                aryEq(BODY.getBytes(StandardCharsets.UTF_8)), eq("browser-key"), eq("signature"))).thenReturn("browser-digest");
        when(write.execute(eq(12L), eq("session"), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(2).get());
        http.perform(request.cookie(new Cookie(CheckInDevice.COOKIE, "ticket"),
                                new Cookie(CheckInBrowserCredentials.SESSION_COOKIE, "proof"))
                        .header(CheckInBrowserCredentials.ACTION_KEY_HEADER, "browser-key")
                        .header(CheckInBrowserCredentials.ACTION_SIGNATURE_HEADER, "signature"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        verify(service).checkIn(12L, "session", ROUND, "browser-digest", new NightRollCallService.Position(39d, 117d, 8d));
    }
}
