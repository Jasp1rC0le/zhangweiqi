package com.campusai.teaching;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class NightRollCallBoundaryTest {
    // Synthetic concave campus, with a notch in the northeast corner.
    private final NightRollCallBoundary campus = new NightRollCallBoundary(
            "39.00,117.00;39.00,117.01;39.005,117.01;39.005,117.005;39.01,117.005;39.01,117.00");

    @Test
    void acceptsAWellLocatedFixInEitherWing() {
        assertDoesNotThrow(() -> campus.requireInside(39.003, 117.007, 50.0));
        assertDoesNotThrow(() -> campus.requireInside(39.008, 117.003, 12.0));
    }

    @Test
    void rejectsAnOutsideFixAndOneThatMayCrossTheBoundary() {
        assertTrue(assertThrows(ResponseStatusException.class,
                () -> campus.requireInside(39.008, 117.008, 8.0)).getReason().contains("校园范围外"));
        assertTrue(assertThrows(ResponseStatusException.class,
                () -> campus.requireInside(39.003, 117.0001, 12.0)).getReason().contains("靠近校界"));
    }

    @Test
    void rejectsInvalidAndImpreciseFixes() {
        assertThrows(ResponseStatusException.class, () -> campus.requireInside(39.003, 117.007, 51.0));
        assertThrows(ResponseStatusException.class, () -> campus.requireInside(Double.NaN, 117.007, 10.0));
        assertThrows(ResponseStatusException.class, () -> campus.requireInside(39.003, null, 10.0));
        assertThrows(ResponseStatusException.class, () -> campus.requireInside(39.003, 117.007, -1.0));
    }

    @Test
    void preventsMisconfiguredPolygons() {
        assertThrows(IllegalArgumentException.class, () -> new NightRollCallBoundary("39,117;40,118"));
        assertThrows(IllegalArgumentException.class, () -> new NightRollCallBoundary("39,117;40,118;40,117;39,118"));
        assertThrows(IllegalArgumentException.class, () -> new NightRollCallBoundary("39,117;39,118;39,119"));
    }

    @Test
    void aNewRoundClosesAtBeijing2230OnItsOwnDate() {
        var date = LocalDate.of(2026, 11, 28);
        var deadline = NightRollCallService.nightDeadline(date);
        assertEquals(Instant.parse("2026-11-28T14:30:00Z"), deadline);
        var round = new NightRollCallService.Round("round", "class", "测试班", date,
                deadline.minusSeconds(600), deadline);
        assertTrue(round.open(deadline.minusNanos(1)));
        assertFalse(round.open(deadline));
        assertFalse(round.continuesFromPreviousDay(date.plusDays(1)));
    }
}
