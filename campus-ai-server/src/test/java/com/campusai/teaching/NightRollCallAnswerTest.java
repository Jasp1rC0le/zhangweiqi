package com.campusai.teaching;

import com.campusai.teaching.AttendanceAnswerService.Period;
import com.campusai.teaching.NightRollCallService.ClassDetail;
import com.campusai.teaching.NightRollCallService.ClassSummary;
import com.campusai.teaching.NightRollCallService.Counts;
import com.campusai.teaching.NightRollCallService.FollowUp;
import com.campusai.teaching.NightRollCallService.Member;
import com.campusai.teaching.NightRollCallService.Round;
import com.campusai.teaching.NightRollCallService.StaffDesk;
import com.campusai.teaching.NightRollCallService.Status;
import com.campusai.teaching.NightRollCallService.StudentDesk;
import com.campusai.teaching.NightRollCallService.StudentRound;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class NightRollCallAnswerTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);
    private static final Instant NOW = Instant.parse("2026-11-27T14:05:00Z");
    private static final String CLASS = "10420d37-c547-48fc-84cc-c745284ce10f";
    private static final String NAME = "合成物联网甲班";
    private final NightRollCallService night = mock(NightRollCallService.class);
    private final TeachingService teaching = mock(TeachingService.class);
    private final NightRollCallAnswer answer = new NightRollCallAnswer(night, teaching, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach void scope() {
        when(teaching.access(12L)).thenReturn(new TeachingService.Access(true,List.of("STUDENT"),true,true));
        when(teaching.access(13L)).thenReturn(new TeachingService.Access(true,List.of("COUNSELOR","STUDENT"),true,true));
    }

    @Test void studentReadsActualReceiptAndDateFollowUpWithoutADeviceCode() {
        var open = new Round("open", CLASS, NAME, TODAY, NOW.minusSeconds(800), NOW.plusSeconds(900));
        var previous = new Round("previous", CLASS, NAME, TODAY.minusDays(1), NOW.minusSeconds(90000), NOW.minusSeconds(88000));
        when(night.studentOn(12L,TODAY)).thenReturn(new StudentDesk(NOW,50,List.of(new StudentRound(open,Status.SIGNED,NOW,false,null,null))));
        when(night.studentOn(12L,TODAY.minusDays(1))).thenReturn(new StudentDesk(NOW,50,List.of(new StudentRound(previous,Status.EXCUSED,null,false,null,null))));

        assertThat(NightRollCallAnswer.recognizes("我今晚打卡了吗",null)).isTrue();
        var first = answer.answer(12,false,"我今晚打卡了吗",null,null);
        assertThat(first.answer()).contains("已打卡", "11月27日 22:05", "11月27日 22:20");
        assertThat(first.facts().get("nightRollCall")).isEqualTo(Map.of("date",TODAY.toString(),"view","STUDENT","classId",""));
        assertThat(NightRollCallAnswer.recognizes("那我昨天呢",NightRollCallAnswer.DOMAIN)).isTrue();
        var last = answer.answer(12,false,"那我昨天呢",first.query(),new Period(TODAY,TODAY,""));
        assertThat(last.answer()).contains("2026-11-26", "已请假").doesNotContain("已打卡");
    }

    @Test void openOvernightRoundIsAvailableInCurrentViewAndTheNewDateIsExact() {
        Instant afterMidnight = Instant.parse("2026-11-27T16:05:00Z");
        var carry = new Round("past", CLASS, NAME, TODAY, afterMidnight.minusSeconds(1200), afterMidnight.plusSeconds(900));
        var desk = new StudentDesk(afterMidnight,50,List.of(new StudentRound(carry,Status.WAITING,null,false,null,null)));
        when(night.student(12L)).thenReturn(desk);
        when(night.studentOn(12L,TODAY.plusDays(1))).thenReturn(new StudentDesk(afterMidnight,50,List.of()));
        var late = new NightRollCallAnswer(night,teaching,Clock.fixed(afterMidnight,ZoneOffset.UTC));
        assertThat(late.answer(12,false,"我晚点名几点截止",null,null).answer()).contains("11月28日 00:20");
        assertThat(late.answer(12,false,"我今晚打卡了吗",null,null).answer()).contains("2026-11-28 暂无本人的晚点名记录");
    }

    @Test void aClosedOvernightRoundStillExplainsThePersonalResult() {
        Instant midnight = Instant.parse("2026-11-27T16:00:00Z");
        Instant late = midnight.plusSeconds(1500);
        var carried = new Round("carried", CLASS, NAME, TODAY, midnight.minusSeconds(600), midnight.plusSeconds(1200));
        var endedBeforeMidnight = new Round("ended", CLASS, NAME, TODAY, midnight.minusSeconds(1800), midnight);
        var current = new Round("current", CLASS, NAME, TODAY.plusDays(1), midnight.plusSeconds(1300), midnight.plusSeconds(2200));
        var previous = new StudentRound(carried,Status.MISSED,null,false,FollowUp.CONTACTED,null);
        when(night.student(12L)).thenReturn(
                new StudentDesk(late,50,List.of(previous)),
                new StudentDesk(late,50,List.of(new StudentRound(endedBeforeMidnight,Status.MISSED,null,false,null,null))),
                new StudentDesk(late,50,List.of(new StudentRound(current,Status.WAITING,null,false,null,null),previous)));

        var reader = new NightRollCallAnswer(night,teaching,Clock.fixed(late,ZoneOffset.UTC));
        var carriedResult = reader.answer(12,false,"我晚点名打卡了吗",null,null);
        assertThat(carriedResult.answer()).contains("2026-11-27", "核实结果为已联系");
        assertThat(carriedResult.facts()).containsEntry("from","2026-11-27");
        assertThat(reader.answer(12,false,"我晚点名打卡了吗",null,null).answer()).contains("2026-11-28 暂无");
        assertThat(reader.answer(12,false,"我晚点名现在还能打卡吗",null,null).answer()).contains("2026-11-28", "本轮开放");
    }

    @Test void guidanceUsesRoleSpecificActionsWithoutReadingAttendance() {
        var entry = answer.answer(12,false,"晚点名怎么打卡",null,null);
        assertThat(entry.answer()).contains("21:00 自动开放后", "定位打卡", "校园内");
        assertThat(entry.facts().get("nightRollCall")).isEqualTo(Map.of("date","","view","STUDENT","classId",""));
        assertThat(NightRollCallAnswer.recognizes("那设备核验码怎么看",NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(answer.answer(12,false,"那设备核验码怎么看",entry.query(),null).answer())
                .contains("当面", "辅导员确认后", "6 位核验码");
        assertThat(NightRollCallAnswer.recognizes("那本轮已有浏览器等待核验怎么办",NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(answer.answer(12,false,"那本轮已有浏览器等待核验怎么办",entry.query(),null).answer())
                .contains("退出其他会话", "重新定位", "新 6 位核验码");
        assertThat(answer.answer(12,false,"晚点名提交后断网怎么办",null,null).answer())
                .contains("核对打卡结果", "待打卡");
        assertThat(answer.answer(12,false,"晚点名结束可以补打吗",null,null).answer())
                .contains("无法自行补打", "联系本班辅导员");
        assertThat(answer.answer(12,false,"怎么发起晚点名",null,null).answer())
                .contains("每天北京时间 21:00 自动开放", "22:30 截止").doesNotContain("发布本班晚点名");
        assertThat(answer.answer(12,false,"晚点名负责人怎么申请",null,null).answer())
                .contains("本班辅导员", "21:00 自动开放").doesNotContain("提交申请", "审核后");
        assertThat(answer.answer(12,false,"谁负责晚点名",null,null).answer())
                .contains("学生负责人申请已取消", "22:30 截止");
        assertThat(NightRollCallAnswer.recognizes("那谁负责呢", NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(NightRollCallAnswer.recognizes("那谁负责呢", null)).isFalse();
        var launch = answer.answer(13,false,"怎么发起晚点名",null,null);
        assertThat(launch.query().view()).isEqualTo("COUNSELOR");
        assertThat(launch.answer()).contains("每天北京时间 21:00 自动开放", "22:30 截止").doesNotContain("确认发起");
        when(teaching.access(14L)).thenReturn(new TeachingService.Access(true,List.of("SECRETARY"),true,true));
        var statistics = answer.answer(14,false,"统计端怎么核验晚点名设备",null,null);
        assertThat(statistics.query().view()).isEqualTo("SECRETARY");
        assertThat(statistics.answer()).contains("查看登记结果").doesNotContain("输入学生");
        verifyNoInteractions(night);
    }

    @Test void excusedAndAwaitingOwnAttendanceRemainPersonalWhenCounselorIsMentioned() {
        var open = new Round("open", CLASS, NAME, TODAY, NOW.minusSeconds(800), NOW.plusSeconds(900));
        when(night.studentOn(12L,TODAY)).thenReturn(
                new StudentDesk(NOW,50,List.of(new StudentRound(open,Status.EXCUSED,null,false,null,null))),
                new StudentDesk(NOW,50,List.of(new StudentRound(open,Status.WAITING,null,true,null,null))),
                new StudentDesk(NOW,50,List.of(new StudentRound(open,Status.WAITING,null,false,null,null))));
        var question = "我今晚跟辅导员请了假，晚点名还要打卡吗";
        var saved = answer.answer(12,false,question,null,null);
        assertThat(saved.query().view()).isEqualTo("STUDENT");
        assertThat(saved.answer()).contains("已请假", "无需定位打卡");
        assertThat(NightRollCallAnswer.recognizes("那我跟辅导员请了假还需要打卡吗",NightRollCallAnswer.DOMAIN)).isTrue();
        var waiting = answer.answer(12,false,"那我跟辅导员请了假还需要打卡吗",saved.query(),new Period(TODAY,TODAY,""));
        assertThat(waiting.answer()).contains("本轮开放", "仍在审批");
        assertThat(answer.answer(12,false,question,null,null).answer()).contains("暂无已获批且覆盖当日的按天请假");
        verify(night,never()).staff(anyLong(),any(),any());
    }

    @Test void pendingVerificationIsDistinctFromSchoolHousingPolicy() {
        var publicRule = answer.answer(12,false,"晚点名没打卡会被当成夜不归宿吗",null,null);
        assertThat(publicRule.answer()).contains("待核实", "核对联系情况", "2026 级新生住宿指南", "提前向辅导员申请");
        assertThat(publicRule.facts().get("nightRollCall")).isEqualTo(Map.of("date","","view","STUDENT","classId","",
                "housingGuide","https://zs.tsguas.edu.cn/info/1006/1847.htm"));
        verifyNoInteractions(night);
        var closed = new Round("closed", CLASS, NAME, TODAY.minusDays(1), NOW.minusSeconds(88000), NOW.minusSeconds(86000));
        when(night.studentOn(12L,TODAY.minusDays(1))).thenReturn(
                new StudentDesk(NOW,50,List.of(new StudentRound(closed,Status.MISSED,null,false,null,null))));
        var receipt = answer.answer(12,false,"我昨晚晚点名打卡了吗，会被处分吗",null,null);
        assertThat(receipt.answer()).contains("本轮未打卡", "正在等待核实", "个人处理结果请向所属学院核实");
        assertThat(receipt.facts()).containsEntry("from",TODAY.minusDays(1).toString());
    }

    @Test void unstartedRoundGivesTheConfiguredCutoffAndCitesTheSeparateHousingHours() {
        when(night.studentOn(12L, TODAY)).thenReturn(new StudentDesk(NOW, 50, List.of()));

        var current = answer.answer(12, false, "今晚晚点名最晚几点打卡，宿舍楼几点关门", null, null);
        assertThat(current.answer()).contains("暂无本人的晚点名记录", "22:30 截止",
                "宿舍楼 22:00 关门，次日 06:00 开门");
        assertThat(current.facts().get("nightRollCall")).isEqualTo(Map.of("date", TODAY.toString(),
                "view", "STUDENT", "classId", "", "housingGuide", "https://zs.tsguas.edu.cn/info/1006/1847.htm"));

        String followUp = "那学校的宿舍几点关门";
        assertThat(NightRollCallAnswer.recognizes(followUp, NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(NightRollCallAnswer.recognizes(followUp, null)).isFalse();
        var housing = answer.answer(12, false, followUp, current.query(), new Period(TODAY, TODAY, ""));
        assertThat(housing.answer()).contains("22:00 关门").doesNotContain("晚点名记录");
        verify(night).studentOn(12L, TODAY);
        verifyNoMoreInteractions(night);
    }

    @Test void mixedDeadlineQuestionUsesTheActualStoredCutoffForAHistoricalRound() {
        LocalDate date = TODAY.minusDays(1);
        Instant closes = Instant.parse("2026-11-26T14:20:00Z");
        var round = new Round("past", CLASS, NAME, date, closes.minusSeconds(1_200), closes);
        when(night.studentOn(12L, date)).thenReturn(new StudentDesk(NOW, 50,
                List.of(new StudentRound(round, Status.MISSED, null, false, null, null))));

        var response = answer.answer(12, false, "昨晚晚点名几点截止，校方门禁又是几点", null, null);
        assertThat(response.answer()).contains("11月26日 22:20", "22:00 关门")
                .doesNotContain("22:30");
        assertThat(response.facts()).containsEntry("from", date.toString());
        verify(night).studentOn(12L, date);
    }

    @Test void afterLoginExpiryAnActualReceiptQuestionReadsTheRightDateAndReportsSavedOrWaiting() {
        var round = new Round("open", CLASS, NAME, TODAY, NOW.minusSeconds(800), NOW.plusSeconds(900));
        when(night.studentOn(12L, TODAY)).thenReturn(new StudentDesk(NOW, 50,
                List.of(new StudentRound(round, Status.SIGNED, NOW, false, null, null))));
        when(night.student(12L)).thenReturn(new StudentDesk(NOW, 50,
                List.of(new StudentRound(round, Status.WAITING, null, false, null, null))));

        String question = "我今晚晚点名提交后登录过期了，刚才保存了吗";
        var receipt = answer.answer(12, false, question, null, null);
        assertThat(receipt.answer()).contains("已打卡", "11月27日 22:05", "用原账号重新登录", "核对打卡结果");
        var yesterday = TODAY.minusDays(1);
        String followUp = "那我刚才提交成功没";
        assertThat(NightRollCallAnswer.recognizes(followUp, NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(NightRollCallAnswer.recognizes("那课堂签到提交成功没", NightRollCallAnswer.DOMAIN)).isFalse();
        var waiting = answer.answer(12, false, followUp, receipt.query(), new Period(yesterday, yesterday, ""));
        assertThat(waiting.answer()).contains("本轮尚未记为已打卡");
        assertThat(waiting.facts()).containsEntry("from", TODAY.toString());
        verify(night).student(12L);
        verify(night, never()).studentOn(12L, yesterday);
    }

    @Test void expiredLoginHowToAndCutoffFollowUpKeepTheNightRollCallContext() {
        String help = "那我登录过期了怎么办";
        assertThat(NightRollCallAnswer.recognizes(help, NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(NightRollCallAnswer.recognizes(help, null)).isFalse();
        assertThat(NightRollCallAnswer.recognizes("那最晚几点打卡", NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(answer.answer(12, false, help, null, null).answer())
                .contains("用原账号重新登录", "核对本轮记录");
        verifyNoInteractions(night);
    }

    @Test void aConnectionFollowUpExplainsRecoveryAndKeepsTheStudentAndCounselorActionsDistinct() {
        var followUp = "那我离线能打卡吗";
        assertThat(NightRollCallAnswer.recognizes(followUp, NightRollCallAnswer.DOMAIN)).isTrue();
        assertThat(NightRollCallAnswer.recognizes(followUp, null)).isFalse();
        assertThat(answer.answer(12, false, followUp, null, null).answer())
                .contains("离线时显示上次核对的记录", "联网后页面先核对本轮记录", "确认仍待打卡且在截止前");
        assertThat(answer.answer(13, false, "辅导员晚点名核验后断网怎么办", null, null).answer())
                .contains("本班同一日期", "核对上次核验", "登记回执");
        verifyNoInteractions(night);
    }

    @Test void currentCounselorCanSeeUnresolvedNamesButStudentsCannotReadTheClass() {
        var round = new Round("past", CLASS, NAME, TODAY, NOW.minusSeconds(2400), NOW.minusSeconds(600));
        var classes = List.of(new ClassSummary(CLASS,NAME,"合成学院",round,new Counts(3,0,1,0,1,1)));
        when(night.staff(13L,"COUNSELOR",TODAY)).thenReturn(new StaffDesk(TODAY,NOW,true,classes));
        when(night.staff(13L,"COUNSELOR",null)).thenReturn(new StaffDesk(TODAY,NOW,true,classes));
        when(night.classDetail(13L,"COUNSELOR",CLASS,TODAY)).thenReturn(new ClassDetail(NOW,round,List.of(
                new Member("a","s-01","合成待确认",true,Status.MISSED,null,false,null,null,0),
                new Member("b","s-02","合成已联系",true,Status.MISSED,null,false,FollowUp.CONTACTED,NOW,1),
                new Member("c","s-03","合成已请假",true,Status.EXCUSED,null,false,null,null,0)),0));
        var question = "今晚我们班晚点名还有谁待核实";
        var result = answer.answer(13,false,question,null,null);
        assertThat(result.answer()).contains("待核实 1 人", "合成待确认").doesNotContain("合成已联系", "合成已请假", "s-01");
        assertThat(result.facts().get("nightRollCall")).isEqualTo(Map.of("date",TODAY.toString(),"view","COUNSELOR","classId",CLASS));
        assertThat(answer.answer(12,false,question,null,null).answer()).contains("没有晚点名班级查询权限");
        verify(night,never()).staff(eq(12L),any(),any());
        assertThat(answer.answer(13,false,"晚点名合成计算机乙班还有谁待核实",null,null).mode()).isEqualTo("clarification");
    }

    @Test void severalManagedClassesReportContactOutcomesWithoutConflatingAllMissedCheckIns() {
        String other = "0701fa76-401c-41d4-924b-57a2c072593e";
        var first = new Round("first",CLASS,NAME,TODAY,NOW.minusSeconds(5400),NOW.minusSeconds(30));
        var second = new Round("second",other,"合成物联网乙班",TODAY,NOW.minusSeconds(5400),NOW.minusSeconds(30));
        when(teaching.access(13L)).thenReturn(new TeachingService.Access(true,List.of("COUNSELOR"),true,true));
        when(night.staff(13L,"COUNSELOR",null)).thenReturn(new StaffDesk(TODAY,NOW,false,List.of(
                new ClassSummary(CLASS,NAME,"合成学院",first,new Counts(2,0,0,0,1,1)),
                new ClassSummary(other,"合成物联网乙班","合成学院",second,new Counts(1,0,0,0,1,0)))));
        when(night.classDetail(13L,"COUNSELOR",CLASS,TODAY)).thenReturn(new ClassDetail(NOW,first,List.of(
                new Member("a","s01","甲同学",true,Status.MISSED,null,false,FollowUp.UNREACHABLE,null,1),
                new Member("b","s02","乙同学",true,Status.MISSED,null,false,FollowUp.CONTACTED,null,1)),0));
        when(night.classDetail(13L,"COUNSELOR",other,TODAY)).thenReturn(new ClassDetail(NOW,second,List.of(
                new Member("c","s03","丙同学",true,Status.MISSED,null,false,null,null,0)),0));
        var reply=answer.answer(13,false,"我负责的班晚点名有哪些人暂未联系上",null,null);
        assertThat(reply.answer()).contains("合计暂未联系上 1 人","甲同学").doesNotContain("乙同学","丙同学","s01");
        assertThat(reply.facts()).containsEntry("rosterCount",1);
    }


    @Test void currentStaffOverviewKeepsMixedDatesAndOpensTheMatchingClassRoster() {
        Instant midnight = Instant.parse("2026-11-27T16:00:00Z");
        Instant late = midnight.plusSeconds(900);
        LocalDate today = TODAY.plusDays(1);
        String otherClass = "0701fa76-401c-41d4-924b-57a2c072593e";
        var carried = new Round("past", CLASS, NAME, TODAY, midnight.minusSeconds(600), midnight.plusSeconds(300));
        var current = new Round("current", otherClass, "合成物联网乙班", today, midnight.plusSeconds(600), midnight.plusSeconds(2000));
        var oldSummary = new ClassSummary(CLASS,NAME,"合成学院",carried,new Counts(2,1,0,0,1,0));
        var newSummary = new ClassSummary(otherClass,current.className(),"合成学院",current,new Counts(3,1,1,1,0,0));
        when(night.staff(14L,"SECRETARY",null)).thenReturn(new StaffDesk(today,late,false,List.of(oldSummary,newSummary)));
        when(night.classDetail(14L,"SECRETARY",CLASS,TODAY)).thenReturn(new ClassDetail(late,carried,List.of(
                new Member("test-a","s-01","合成待核实",true,Status.MISSED,null,false,null,null,0)),0));
        when(teaching.access(14L)).thenReturn(new TeachingService.Access(true,List.of("SECRETARY"),true,true));
        var reader = new NightRollCallAnswer(night,teaching,Clock.fixed(late,ZoneOffset.UTC));

        var overview = reader.answer(14,false,"统计端晚点名进度",null,null);
        assertThat(overview.answer()).contains(NAME + " · 2026-11-27", "合成物联网乙班 · 2026-11-28", "待核实 1 人");
        assertThat(overview.facts()).containsEntry("from","");
        var summary = reader.answer(14,false,NAME + "晚点名进度",overview.query(),null);
        assertThat(NightRollCallAnswer.recognizes("那还有谁待核实",NightRollCallAnswer.DOMAIN)).isTrue();
        when(night.staff(14L,"SECRETARY",TODAY)).thenReturn(new StaffDesk(TODAY,late,false,List.of(oldSummary)));
        var roster = reader.answer(14,false,"那还有谁待核实",summary.query(),new Period(TODAY,TODAY,""));
        assertThat(roster.answer()).contains("2026-11-27", "合成待核实").doesNotContain("s-01");
        assertThat(roster.facts().get("nightRollCall")).isEqualTo(Map.of("date",TODAY.toString(),"view","SECRETARY","classId",CLASS));
        verify(night).classDetail(14L,"SECRETARY",CLASS,TODAY);
    }

    @Test void unrelatedAndFutureQuestionsDoNotReadNightRecords() {
        assertThat(NightRollCallAnswer.recognizes("我今晚有上课点名吗",null)).isFalse();
        assertThat(NightRollCallAnswer.recognizes("那图书馆几点关门",NightRollCallAnswer.DOMAIN)).isFalse();
        assertThat(answer.answer(12,false,"明晚晚点名几点截止",null,null).answer()).contains("这一天还没到");
        assertThat(answer.answer(12,false,"我室友晚点名打卡了吗",null,null).mode()).isEqualTo("clarification");
        verifyNoInteractions(night);
    }
}
