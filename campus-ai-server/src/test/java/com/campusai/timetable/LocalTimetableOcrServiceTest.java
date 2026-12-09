package com.campusai.timetable;

import com.campusai.mapper.UserMapper;
import com.campusai.user.entity.User;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.campusai.timetable.LocalOcrEngine.*;

class LocalTimetableOcrServiceTest {
    final LocalOcrEngine engine=mock(LocalOcrEngine.class);final UserMapper users=mock(UserMapper.class);final LocalTimetableOcrService service=new LocalTimetableOcrService(engine,users);
    byte[] picture;
    static User user(long school){var u=new User();u.setId(7L);u.setStatus(1);u.setSchoolId(school);return u;}
    @BeforeEach void setup()throws Exception{
        when(users.findById(7L)).thenReturn(user(1));when(engine.available()).thenReturn(true);when(engine.engine()).thenReturn("synthetic-local");
        when(engine.read(any(),anyLong())).thenReturn(SchoolTimetableImageParserTest.lines());
        when(engine.regions(any(),anyList(),anyLong())).thenAnswer(call->{List<Region> regions=call.getArgument(1);if(regions.size()==1&&!regions.get(0).enhance())return List.of(new RegionText(0,List.of(),null));return List.of(new RegionText(0,List.of(),"合成课程甲 公共教学楼D-101"),new RegionText(1,List.of(),"合成课程乙 体育馆"));});
        var out=new ByteArrayOutputStream();ImageIO.write(SchoolTimetableImageParserTest.image(),"png",out);picture=out.toByteArray();
    }
    @Test void localRecognitionReturnsOnlyUploadedFactsAndNoExternalContract(){
        var result=service.recognize(7,picture);assertEquals(2,result.version());assertEquals("local-ocr",result.provider());assertFalse(result.external());assertEquals(2,result.rows().size());assertEquals("2026-09-07",result.firstMonday());verify(users,times(2)).findById(7L);
        verify(engine,times(1)).read(any(),anyLong());
    }
    @Test void incompleteHeaderGetsOneBoundedFullFrameRereadWhileBodyKeepsOriginalPixels(){
        var first=new ArrayList<>(SchoolTimetableImageParserTest.lines());first.removeIf(l->l.text().equals("第9周")||l.text().equals("11-04"));first.add(SchoolTimetableImageParserTest.line("1-04",275,140,50,20));
        var second=SchoolTimetableImageParserTest.lines().stream().filter(l->!l.text().contains("学期")).map(l->new Line(l.text(),l.confidence(),l.x()*2,l.y()*2,l.width()*2,l.height()*2)).toList();
        when(engine.read(any(),anyLong())).thenReturn(first,second);
        assertEquals("2026-09-07",service.recognize(7,picture).firstMonday());
        var images=org.mockito.ArgumentCaptor.forClass(java.awt.image.BufferedImage.class);verify(engine,times(2)).read(images.capture(),anyLong());
        assertEquals(800,images.getAllValues().get(0).getWidth());assertEquals(1600,images.getAllValues().get(1).getWidth());
        verify(engine,times(2)).regions(argThat(im->im.getWidth()==800&&im.getHeight()==1000),anyList(),anyLong());
    }
    @Test void contradictoryHeaderDoesNotGetRetriedUntilOneReadingHappensToWin(){
        var first=new ArrayList<>(SchoolTimetableImageParserTest.lines());first.add(SchoolTimetableImageParserTest.line("第10周",350,60,80,20));when(engine.read(any(),anyLong())).thenReturn(first);
        assertNull(service.recognize(7,picture).firstMonday());verify(engine,times(1)).read(any(),anyLong());
    }
    @Test void compressedHeaderUsesObservedLocalTextWithoutChangingBodyOrInventingDates(){
        var missing=SchoolTimetableImageParserTest.lines().stream().filter(l->!l.text().contains("学期")&&!l.text().equals("第9周")).toList();
        var scaled=missing.stream().map(l->new Line(l.text(),l.confidence(),l.x()*2,l.y()*2,l.width()*2,l.height()*2)).toList();
        when(engine.read(any(),anyLong())).thenReturn(missing,scaled);
        when(engine.headerLines(any(),anyInt(),anyLong())).thenReturn(List.of(SchoolTimetableImageParserTest.line("2026-2027学年第1学期",260,20,300,25),SchoolTimetableImageParserTest.line("第9周",350,60,80,20)));
        var result=service.recognize(7,picture);assertEquals(9,result.week());assertEquals("2026-09-07",result.firstMonday());
        verify(engine,times(1)).headerLines(argThat(im->im.getWidth()==800),anyInt(),anyLong());
    }
    @Test void aMissingWeekdayAfterBothFullPassesCanBeReadFromObservedLocalHeaderTiles(){
        var partial=SchoolTimetableImageParserTest.lines().stream().filter(l->!l.text().equals("周五")).toList();
        when(engine.read(any(),anyLong())).thenReturn(partial,partial.stream().map(l->new Line(l.text(),l.confidence(),l.x()*2,l.y()*2,l.width()*2,l.height()*2)).toList());
        when(engine.regions(any(),argThat((List<Region> r)->r!=null&&r.size()==7),anyLong())).thenAnswer(call->SchoolTimetableImageParserTest.recoveryReadings(call.getArgument(1)));
        var result=service.recognize(7,picture);assertEquals("2026-09-07",result.firstMonday());assertEquals(9,result.week());assertEquals(2,result.rows().size());
        verify(engine,times(3)).regions(argThat(im->im.getWidth()==800),anyList(),anyLong());
    }
    @Test void missingLayoutCannotBeRecoveredFromOnlyTwoWeekdaysOrACompletelyDifferentImage(){
        when(engine.read(any(),anyLong())).thenReturn(List.of(SchoolTimetableImageParserTest.line("周一",80,100,40,20),SchoolTimetableImageParserTest.line("周日",680,100,40,20)),List.of());
        assertEquals(422,assertThrows(ResponseStatusException.class,()->service.recognize(7,picture)).getStatusCode().value());verify(engine,never()).regions(any(),anyList(),anyLong());
    }
    @Test void unavailableEngineAndInvalidAccountRefuseBeforeReadingImage(){
        when(engine.available()).thenReturn(false);assertThrows(ResponseStatusException.class,()->service.recognize(7,picture));verify(engine,never()).read(any(),anyLong());
        when(users.findById(7L)).thenReturn(null);assertThrows(ResponseStatusException.class,()->service.capability(7));
    }
    @Test void onlyAnAuthorizedAvailableCapabilityReadPrewarmsTheLocalModel(){
        assertTrue(service.capability(7).available());verify(engine).warmup();clearInvocations(engine);
        when(engine.available()).thenReturn(false);assertFalse(service.capability(7).available());verify(engine,never()).warmup();
        when(users.findById(7L)).thenReturn(null);clearInvocations(engine);
        assertThrows(ResponseStatusException.class,()->service.capability(7));verifyNoInteractions(engine);
    }
    @Test void changedSchoolDiscardsCompletedResult(){
        when(users.findById(7L)).thenReturn(user(1),user(2));var error=assertThrows(ResponseStatusException.class,()->service.recognize(7,picture));assertEquals(403,error.getStatusCode().value());
    }
    @Test void malformedImagesFailWithoutOcrAndSlotsRemainUsable(){
        assertThrows(ResponseStatusException.class,()->service.recognize(7,new byte[]{1,2,3}));verify(engine,never()).read(any(),anyLong());assertEquals(2,service.recognize(7,picture).rows().size());
    }
    @Test @Timeout(10) void oneLocalCpuJobIsBoundedGloballyAndReleasedAfterCompletion()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);when(users.findById(8L)).thenReturn(user(1));
        when(engine.read(any(),anyLong())).thenAnswer(call->{entered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return SchoolTimetableImageParserTest.lines();});
        var pool=Executors.newSingleThreadExecutor();
        try{var first=pool.submit(()->service.recognize(7,picture));assertTrue(entered.await(5,TimeUnit.SECONDS));
            assertEquals(429,assertThrows(ResponseStatusException.class,()->service.recognize(7,picture)).getStatusCode().value());
            assertEquals(429,assertThrows(ResponseStatusException.class,()->service.recognize(8,picture)).getStatusCode().value());
            release.countDown();assertEquals(2,first.get(5,TimeUnit.SECONDS).rows().size());assertEquals(2,service.recognize(8,picture).rows().size());
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test @Timeout(10) void batchKeepsItsCpuSlotAcrossAllPicturesAndDoesNotAcceptAnInterleavedUpload()throws Exception{
        var secondEntered=new CountDownLatch(1);var release=new CountDownLatch(1);var reads=new java.util.concurrent.atomic.AtomicInteger();
        when(users.findById(8L)).thenReturn(user(1));
        when(engine.read(any(),anyLong())).thenAnswer(call->{if(reads.incrementAndGet()==2){secondEntered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));}return SchoolTimetableImageParserTest.lines();});
        var pool=Executors.newSingleThreadExecutor();
        try{
            var batch=pool.submit(()->service.recognizeBatch(7,List.of(picture,picture)));assertTrue(secondEntered.await(5,TimeUnit.SECONDS));
            assertEquals(429,assertThrows(ResponseStatusException.class,()->service.recognize(8,picture)).getStatusCode().value());
            release.countDown();assertEquals(2,batch.get(5,TimeUnit.SECONDS).size());assertEquals(2,service.recognize(8,picture).rows().size());
        }finally{release.countDown();pool.shutdownNow();}
    }
    @Test void batchBoundsAndInvalidLaterPicturesReleaseTheSlotWithoutCallingAnExternalEngine(){
        assertEquals(400,assertThrows(ResponseStatusException.class,()->service.recognizeBatch(7,List.of())).getStatusCode().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->service.recognizeBatch(7,Collections.nCopies(21,picture))).getStatusCode().value());
        assertThrows(ResponseStatusException.class,()->service.recognizeBatch(7,List.of(picture,new byte[]{1,2,3})));
        assertEquals(2,service.recognize(7,picture).rows().size());
    }
}
