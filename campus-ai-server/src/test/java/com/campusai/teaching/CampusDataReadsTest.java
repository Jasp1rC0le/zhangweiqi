package com.campusai.teaching;

import java.util.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CampusDataReadsTest {
    @Test void inheritedFiltersAndDatesAreReplayedWithoutSendingPrivateValuesBackToThePlanner(){
        var dates=Map.of("mode","RANGE","from","2026-11-23","to","2026-11-29");
        var history=List.of(Map.<String,Object>of("tool","ATTENDANCE","view","COUNSELOR","student","测试私有姓名","className","测试私有班级","time",dates,"metric","ABSENT"));
        var changed=Map.<String,Object>of("prior",1,"className","$PREVIOUS","metric","EARLY_LEAVE","time",Map.of("mode","INHERIT"));
        var plan=CampusDataReads.decode(Map.of("domain","DATA_READS","operation","REPORT","reads",List.of(changed)),history,"第一项改查早退");
        var args=plan.steps().get(0).args();
        assertEquals("测试私有班级",args.get("className"));assertEquals("测试私有姓名",args.get("student"));assertEquals(dates,args.get("time"));
        String publicContext=CampusDataReads.describe(history).toString();
        assertFalse(publicContext.contains("私有"));assertTrue(publicContext.contains("2026-11-23"));assertTrue(publicContext.contains("$PREVIOUS"));
    }
    @Test void normalizedPublicSearchRetainsTheLiteralQuestionAndExcludesThePrivateClause(){
        assertEquals("查查图书馆周三几点关闭",CampusDataReads.publicClause("明晚我有没有课？顺便查查图书馆周三几点关闭。","图书馆周三开放时间"));
        assertEquals("",CampusDataReads.publicClause("我的考勤有没有旷课","图书馆开放时间"));
    }
    @Test void differencesRequireTwoComparableObservations(){
        var a=new CampusDataReads.Result("本周","数据未登记",null,Map.of());
        var b=new CampusDataReads.Result("上周","一次",new CampusDataReads.Scalar(BigDecimal.ONE,"次"),Map.of());
        String reply=CampusDataReads.answer("COMPARE",List.of(a,b));
        assertTrue(reply.contains("不足以计算差值"));assertFalse(reply.contains("少 1"));
    }
    @Test void aNegatedSecondStatusCannotReturnStudentsWhoHaveBothStatuses(){
        var late=Map.of("tool","ATTENDANCE","grouping","STUDENTS","metric","LATE");
        var absent=Map.of("tool","ATTENDANCE","grouping","STUDENTS","metric","ABSENT");
        var plan=CampusDataReads.decode(Map.of("domain","DATA_READS","operation","INTERSECT","reads",List.of(absent,late)),
            List.of(),"上周有迟到、这周没查到旷课记录的学生名单");
        assertEquals("FIRST_ONLY",plan.operation());assertEquals("LATE",plan.steps().get(0).args().get("metric"));
    }
}

