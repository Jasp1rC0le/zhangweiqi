package com.campusai.timetable;

import org.junit.jupiter.api.Test;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static com.campusai.timetable.LocalOcrEngine.*;

class SchoolTimetableImageParserTest {
    static BufferedImage image(){var image=new BufferedImage(800,1000,BufferedImage.TYPE_INT_RGB);var g=image.createGraphics();g.setColor(Color.WHITE);g.fillRect(0,0,800,1000);g.setColor(new Color(90,170,230));g.fillRect(52,200,96,120);g.setColor(new Color(240,160,140));g.fillRect(252,440,96,120);g.dispose();return image;}
    static List<Line> lines(){
        var result=new ArrayList<Line>();result.add(line("2026-2027学年第1学期",260,20,300,25));result.add(line("第9周",350,60,80,20));
        String[] weekdays={"周一","周二","周三","周四","周五","周六","周日"};
        for(int i=0;i<7;i++){result.add(line(weekdays[i],80+100*i,100,40,20));result.add(line("11-0"+(i+2),75+100*i,140,50,20));}
        for(int n=1;n<=12;n++)result.add(line(String.valueOf(n),10,200+(n-1)*60+20,20,20));
        return result;
    }
    static Line line(String text,double x,double y,double width,double height){return new Line(text,.95,x,y,width,height);}
    @Test void missingLastPeriodNumberCannotShortenAVisiblyTwoPeriodLateClass(){
        var picture=image();var graphics=picture.createGraphics();graphics.setColor(new Color(90,170,230));graphics.fillRect(452,800,96,120);graphics.dispose();
        var observed=new ArrayList<>(lines());observed.removeIf(l->l.text().equals("12"));
        var parser=new SchoolTimetableImageParser();var header=parser.header(picture,observed);
        var grid=parser.grid(picture,header,observed,List.of(),parser.periodStrip(picture,header));
        assertEquals(11,grid.maxPeriod());
        var late=parser.cards(picture,header,grid).stream().filter(c->c.weekday()==5).findFirst().orElseThrow();
        assertEquals(11,late.startPeriod());assertEquals(12,late.endPeriod());
    }
    @Test void severalUnreadableBottomNumbersStillPreserveVisibleEveningBoundaries(){
        var picture=image();var graphics=picture.createGraphics();graphics.setColor(new Color(90,170,230));graphics.fillRect(452,680,96,240);graphics.dispose();
        var observed=new ArrayList<>(lines());observed.removeIf(l->Set.of("9","10","11","12").contains(l.text()));
        var parser=new SchoolTimetableImageParser();var h=parser.header(picture,observed);var grid=parser.grid(picture,h,observed,List.of(),parser.periodStrip(picture,h));
        assertEquals(8,grid.maxPeriod());var late=parser.cards(picture,h,grid).stream().filter(c->c.weekday()==5).findFirst().orElseThrow();
        assertEquals(9,late.startPeriod());assertEquals(12,late.endPeriod());
    }
    @Test void croppedCourseBottomIsUnknownInsteadOfSnappedToTheNearestFullPeriod(){
        var picture=new BufferedImage(800,920,BufferedImage.TYPE_INT_RGB);var graphics=picture.createGraphics();graphics.drawImage(image(),0,0,null);graphics.setColor(new Color(90,170,230));graphics.fillRect(452,800,96,120);graphics.dispose();
        var observed=new ArrayList<>(lines());observed.removeIf(l->l.text().equals("12"));var parser=new SchoolTimetableImageParser();var h=parser.header(picture,observed);
        var late=parser.cards(picture,h,parser.grid(picture,h,observed,List.of(),parser.periodStrip(picture,h))).stream().filter(c->c.weekday()==5).findFirst().orElseThrow();
        assertNull(late.startPeriod());assertNull(late.endPeriod());
    }
    @Test void bottomNavigationButtonsDoNotBecomeMondayOrSundayLessons(){
        var picture=image();var graphics=picture.createGraphics();graphics.setColor(new Color(90,170,230));graphics.fillOval(58,853,66,66);graphics.fillOval(668,853,66,66);graphics.dispose();
        var parser=new SchoolTimetableImageParser();var h=parser.header(picture,lines());var cards=parser.cards(picture,h,parser.grid(picture,h,lines(),List.of(),parser.periodStrip(picture,h)));
        assertEquals(2,cards.size());assertTrue(cards.stream().noneMatch(c->c.weekday()==7||Integer.valueOf(12).equals(c.startPeriod())));
    }
    @Test void sevenColumnsAndObservedPeriodAnchorsDetermineExactBlocks(){
        var parser=new SchoolTimetableImageParser();var image=image();var h=parser.header(image,lines());var strip=parser.periodStrip(image,h);var grid=parser.grid(image,h,lines(),List.of(),strip);var cards=parser.cards(image,h,grid);
        assertEquals(200,grid.top(),.1);assertEquals(60,grid.periodHeight(),.1);assertEquals(12,grid.maxPeriod());assertEquals(2,cards.size());
        assertEquals(1,cards.get(0).weekday());assertEquals(1,cards.get(0).startPeriod());assertEquals(2,cards.get(0).endPeriod());assertEquals(3,cards.get(1).weekday());assertEquals(5,cards.get(1).startPeriod());assertEquals(6,cards.get(1).endPeriod());
    }
    @Test void datesAndExplicitWeekResolveTheAnchorWithoutTodayOrWholeTermGuesses(){
        var parser=new SchoolTimetableImageParser();var image=image();var h=parser.header(image,lines());var cards=parser.cards(image,h,parser.grid(image,h,lines(),List.of(),parser.periodStrip(image,h)));
        var result=parser.finish(h,cards,List.of(new RegionText(0,List.of(),"合成课程甲 公共教学楼(D座)D-101"),new RegionText(1,List.of(),"合成课程乙 体育馆(G座)二楼")));
        assertEquals("2026-09-07",result.firstMonday());assertEquals("2026-11-02",result.weekMonday());assertEquals(9,result.week());
        assertEquals("合成课程甲",result.rows().get(0).name());assertEquals("公共教学楼(D座)D-101",result.rows().get(0).room());assertEquals(List.of(9),result.rows().get(0).weeks());assertEquals("",result.rows().get(0).teacher());
    }
    @Test void missingWeekOrInconsistentDatesRemainUnknown(){
        var parser=new SchoolTimetableImageParser();var image=image();var supplied=new ArrayList<>(lines());supplied.removeIf(l->l.text().equals("第9周"));
        var h=parser.header(image,supplied);var cards=parser.cards(image,h,parser.grid(image,h,supplied,List.of(),parser.periodStrip(image,h)));
        var data=List.of(new RegionText(0,List.of(),"合成课甲"),new RegionText(1,List.of(),"合成课乙"));var result=parser.finish(h,cards,data);assertNull(result.firstMonday());assertTrue(result.rows().get(0).weeks().isEmpty());
        supplied=new ArrayList<>(lines());supplied.removeIf(l->l.text().equals("11-08"));supplied.add(line("11-09",675,140,50,20));h=parser.header(image,supplied);assertNull(parser.finish(h,cards,data).firstMonday());
    }
    @Test void aNonTimetableOrMissingDayHeaderIsRejectedInsteadOfSentToAProvider(){
        var parser=new SchoolTimetableImageParser();assertThrows(RuntimeException.class,()->parser.header(image(),List.of(line("普通图片",100,100,100,30))));
        var source=new ArrayList<>(lines());source.removeIf(l->l.text().equals("周五"));assertThrows(RuntimeException.class,()->parser.header(image(),source));
    }
    @Test void suspiciousSymbolsAreMarkedForReviewRatherThanSilentlyCorrected(){
        var parser=new SchoolTimetableImageParser();var h=parser.header(image(),lines());var cards=parser.cards(image(),h,parser.grid(image(),h,lines(),List.of(),parser.periodStrip(image(),h)));
        var result=parser.finish(h,cards,List.of(new RegionText(0,List.of(),"合成课程川 体育馆"),new RegionText(1,List.of(),"另一课程")));
        assertEquals("合成课程川",result.rows().get(0).name());assertFalse(result.rows().get(0).reviewNote().isBlank());
    }
    @Test void adjacentWeekdayTokensAreJoinedOnlyWithinTheirActualColumn(){
        var split=new ArrayList<>(lines());split.removeIf(l->l.text().equals("周四"));
        split.add(line("周",380,100,16,20));split.add(line("四",400,100,16,20));
        var parser=new SchoolTimetableImageParser();assertNotNull(parser.header(image(),split));
        split.removeIf(l->l.text().equals("四"));split.add(line("四",480,100,16,20));
        assertThrows(RuntimeException.class,()->parser.header(image(),split));
        assertTrue(SchoolTimetableImageParser.weekdayAnchors(List.of(line("周",20,20,15,20),line("四",40,60,15,20))).isEmpty());
    }
    @Test void uncertainWeekDigitsStayUnknownAndConflictingExactWeeksAreNotChosen(){
        var supplied=new ArrayList<>(lines());supplied.removeIf(l->l.text().equals("第9周"));
        supplied.add(line("第9?周",350,60,80,20));assertNull(new SchoolTimetableImageParser().header(image(),supplied).week());
        supplied.add(line("第9周",350,60,80,20));supplied.add(line("第10周",350,60,80,20));
        assertNull(new SchoolTimetableImageParser().header(image(),supplied).week());
    }
    @Test void layoutFieldsKeepLocationsOutOfTitlesAndNormalizeRomanTypography(){
        var parser=new SchoolTimetableImageParser();var h=parser.header(image(),lines());var cards=parser.cards(image(),h,parser.grid(image(),h,lines(),List.of(),parser.periodStrip(image(),h)));
        var result=parser.finish(h,cards,List.of(new RegionText(0,List.of(),"混读内容", "合成课程Ⅲ","实验楼(Q座)Q-101",true),new RegionText(1,List.of(),"另一个混读内容","另一课程","合成场馆",false)));
        assertEquals("合成课程III",result.rows().get(0).name());assertEquals("实验楼(Q座)Q-101",result.rows().get(0).room());assertTrue(result.rows().get(1).reviewNote().contains("文字未读清"));
    }
    @Test void aSeparateSportsVenueLineDoesNotBecomePartOfTheCourseName(){
        var parser=new SchoolTimetableImageParser();
        var header=parser.header(image(),lines());
        var cards=parser.cards(image(),header,parser.grid(image(),header,lines(),List.of(),parser.periodStrip(image(),header)));
        var result=parser.finish(header,cards,List.of(
            new RegionText(0,List.of(line("大学体育Ⅲ",5,8,75,20),line("羽毛球场一",5,41,85,20)),"大学体育Ⅲ 羽毛球场一"),
            new RegionText(1,List.of(line("羽毛球场管理",5,8,90,20)),"羽毛球场管理")));
        assertEquals("大学体育III",result.rows().get(0).name());
        assertEquals("羽毛球场一",result.rows().get(0).room());
        assertEquals("羽毛球场管理",result.rows().get(1).name());
        assertEquals("",result.rows().get(1).room());
    }
    @Test void rereadCombinesExplicitHeaderFactsButOnlyAWholeObservedConsecutiveDateRow(){
        var parser=new SchoolTimetableImageParser();var initial=new ArrayList<>(lines());initial.removeIf(l->l.text().equals("第9周")||l.text().equals("11-04"));initial.add(line("1-04",275,140,50,20));
        var retry=new ArrayList<>(lines());retry.removeIf(l->l.text().contains("学期"));
        var combined=parser.reconcile(parser.header(image(),initial),parser.header(image(),retry));
        assertTrue(parser.complete(combined));assertEquals("2026-09-07",parser.finish(combined,List.of(),List.of()).firstMonday());
        // The reverse case retains the complete first date row when the reread
        // supplies semester/week but loses a digit in one date.
        var datesOnly=new ArrayList<>(lines());datesOnly.removeIf(l->l.text().contains("学期")||l.text().equals("第9周"));
        var badDates=new ArrayList<>(initial);badDates.add(line("第9周",350,60,80,20));
        assertTrue(parser.complete(parser.reconcile(parser.header(image(),datesOnly),parser.header(image(),badDates))));
        datesOnly.removeIf(l->l.text().equals("11-04"));badDates.removeIf(l->l.text().equals("1-04"));
        assertFalse(parser.complete(parser.reconcile(parser.header(image(),datesOnly),parser.header(image(),badDates))));
    }
    @Test void conflictingExactWeeksOrTermsNeverBecomeValidThroughRereading(){
        var parser=new SchoolTimetableImageParser();var initial=parser.header(image(),lines());
        for(String conflict:List.of("第10周","2027-2028学年第1学期")){
            var retry=new ArrayList<>(lines());retry.removeIf(l->conflict.contains("学期")?l.text().contains("学期"):l.text().equals("第9周"));retry.add(line(conflict,260,20,300,25));
            assertFalse(parser.complete(parser.reconcile(initial,parser.header(image(),retry))));
        }
        var ambiguous=new ArrayList<>(lines());ambiguous.add(line("第10周",350,60,80,20));
        assertTrue(parser.header(image(),ambiguous).ambiguous());assertFalse(parser.complete(parser.reconcile(parser.header(image(),ambiguous),initial)));
    }
    @Test void observedHeaderSupplementKeepsCrossYearDatesAndRejectsContradictions(){
        var p=new SchoolTimetableImageParser();var dates=List.of("12-28","12-29","12-30","12-31","01-01","01-02","01-03");
        var h=new SchoolTimetableImageParser.Header(50,100,110,null,null,List.of(),dates,false);
        var facts=List.of(line("2026-2027学年第1学期",200,20,300,25),line("第17周",300,60,90,20));
        var fixed=p.supplement(h,facts);assertTrue(p.complete(fixed));assertEquals("2026-09-07",p.finish(fixed,List.of(),List.of()).firstMonday());assertEquals("2026-12-28",p.finish(fixed,List.of(),List.of()).weekMonday());
        assertFalse(p.complete(p.supplement(fixed,List.of(line("第16周",300,60,90,20)))));
        assertNull(p.supplement(h,List.of(line("第1?周",300,60,90,20))).week());
        assertNull(p.supplement(h,List.of(new Line("第17周",.4,300,60,90,20))).week());
    }
    static List<RegionText> recoveryReadings(List<Region> regions){
        var days=List.of("周一","周二","周三","周四","周五","周六","周日");var readings=new ArrayList<RegionText>();
        for(int i=0;i<7;i++){
            var r=regions.get(i);readings.add(new RegionText(i,List.of(line(days.get(i),80+100*i-r.x(),100-r.y(),40,20),line("11-0"+(i+2),75+100*i-r.x(),140-r.y(),50,20)),null));
        }
        return readings;
    }
    @Test void partialWeekdaysLocateSevenCropsButCannotInventTheirMissingText(){
        var parser=new SchoolTimetableImageParser();var partial=lines().stream().filter(l->!Set.of("周二","周四","周五","周六").contains(l.text())).toList();
        var regions=parser.headerRecoveryRegions(image(),partial);assertEquals(7,regions.size());assertEquals(51,regions.get(0).x());assertTrue(regions.stream().allMatch(Region::enhance));
        var recovered=parser.recoveredHeader(image(),regions,recoveryReadings(regions),partial);assertTrue(parser.complete(recovered));assertEquals("2026-09-07",parser.finish(recovered,List.of(),List.of()).firstMonday());
        var missing=new ArrayList<>(recoveryReadings(regions));missing.set(4,new RegionText(4,List.of(),null));
        assertThrows(RuntimeException.class,()->parser.recoveredHeader(image(),regions,missing,partial));
    }
    @Test void tooFewOrMisalignedWeekdaysCannotSelectARecoveryLayout(){
        var parser=new SchoolTimetableImageParser();assertTrue(parser.headerRecoveryRegions(image(),List.of(line("周一",80,100,40,20),line("周日",680,100,40,20))).isEmpty());
        assertTrue(parser.headerRecoveryRegions(image(),List.of(line("周一",80,100,40,20),line("周四",550,100,40,20),line("周日",680,100,40,20))).isEmpty());
    }
    @Test void recoveryRequiresActualDatesAndQualityAndKeepsOriginalWeekConflicts(){
        var parser=new SchoolTimetableImageParser();var regions=parser.headerRecoveryRegions(image(),lines());var readings=new ArrayList<>(recoveryReadings(regions));var r=regions.get(2);
        readings.set(2,new RegionText(2,List.of(line("周三",280-r.x(),100-r.y(),40,20),new Line("11-04",.84,275-r.x(),140-r.y(),50,20)),null));
        assertFalse(parser.complete(parser.recoveredHeader(image(),regions,readings,lines())));
        var conflict=new ArrayList<>(lines());conflict.add(line("第10周",350,60,80,20));assertTrue(parser.recoveredHeader(image(),regions,recoveryReadings(regions),conflict).ambiguous());
        var outOfOrder=new ArrayList<>(recoveryReadings(regions));Collections.swap(outOfOrder,0,1);assertThrows(RuntimeException.class,()->parser.recoveredHeader(image(),regions,outOfOrder,lines()));
    }
}
