package com.campusai.teaching;

import com.campusai.teaching.AttendanceAnswerService.Period;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AttendanceReadPeriodTest {
    private final LocalDate today = LocalDate.of(2026, 11, 4);

    @Test
    void preservesDaysWeeksMonthsAndTermSelection() {
        assertEquals(period("2026-11-05", "2026-11-05"), AttendanceReadPeriod.explicit("明天的课有几个人请假", today));
        assertEquals(period("2026-10-26", "2026-11-01"), AttendanceReadPeriod.explicit("看上礼拜的考勤", today));
        assertEquals(period("2026-11-06", "2026-11-06"), AttendanceReadPeriod.explicit("那本周五呢", today));
        assertEquals(period("2026-10-01", "2026-10-31"), AttendanceReadPeriod.explicit("上个月谁迟到最多", today));
        assertEquals(period("2026-11-02", "2026-11-04"), AttendanceReadPeriod.explicit("11月2日至11月4日旷课的名单", today));
        assertEquals(new Period(null, null, "PREVIOUS"), AttendanceReadPeriod.explicit("上一个学期的考勤", today));
        assertEquals(new Period(null, null, "2025—2026学年第二学期"),
                AttendanceReadPeriod.explicit("查2025—2026学年第二学期的考勤", today));
        assertNull(AttendanceReadPeriod.explicit("那旷课超过总课时1/3的人呢", today));
    }

    @ParameterizedTest
    @ValueSource(strings = {"11月31日旷课", "查11月2日到4日", "这周和昨天分别查", "11月4日至11月2日考勤",
            "11月2日至11月4日到6日"})
    void refusesToGuessAnInvalidOrIncompleteExplicitRange(String question) {
        assertEquals(400, assertThrows(ResponseStatusException.class,
                () -> AttendanceReadPeriod.explicit(question, today)).getStatusCode().value());
    }

    @ParameterizedTest
    @CsvSource({
        "上周三到周五谁旷课,2026-10-28,2026-10-30",
        "下周三到周五谁请假,2026-11-11,2026-11-13",
        "上周五到周一的考勤,2026-10-30,2026-11-02",
        "本周五到周一的请假,2026-11-06,2026-11-09",
        "上星期三至星期五,2026-10-28,2026-10-30",
        "上礼拜三到礼拜五,2026-10-28,2026-10-30",
        "上周三到本周五,2026-10-28,2026-11-06",
        "上周三到昨天,2026-10-28,2026-11-03",
        "我11月的考勤,2026-11-01,2026-11-30",
        "2024年2月的请假,2024-02-01,2024-02-29",
        "12月到1月,2026-12-01,2027-01-31",
        "2024年2月28日至3月1日,2024-02-28,2024-03-01",
        "2023年12月29日至2月29日,2023-12-29,2024-02-29",
        "2025年12月29日至1月2日,2025-12-29,2026-01-02"
    })
    void abbreviatedRangesKeepTheirCalendarAnchor(String question,String from,String to) {
        assertEquals(period(from,to),AttendanceReadPeriod.explicit(question,today));
    }

    @ParameterizedTest
    @ValueSource(strings={"13月的考勤","2023年2月28日至2月29日","2026年11月18日至2025年11月20日"})
    void invalidCalendarAnchorsAreNotConvertedToTheCurrentTerm(String question) {
        assertEquals(400,assertThrows(ResponseStatusException.class,()->AttendanceReadPeriod.explicit(question,today)).getStatusCode().value());
    }

    private static Period period(String from, String to) {
        return new Period(LocalDate.parse(from), LocalDate.parse(to), "");
    }
}
