import test from 'node:test'
import assert from 'node:assert/strict'
import {setImmediate} from 'node:timers'
import {createTeachingResource,validatedTeacherDay,teacherPeriodRange} from '../src/utils/teaching.js'
const id='10000000-0000-4000-8000-000000000001',person='20000000-0000-4000-8000-000000000001'
const counts={unknown:1,onTime:0,late:0,absent:0,excused:0,earlyLeave:0}
const lesson={id,course:'合成课程',className:'合成甲班 / 合成乙班',college:'合成学院',teacher:'合成教师',room:'合成教室',startsAt:'2026-11-04T00:30:00Z',endsAt:'2026-11-04T02:05:00Z',revision:0,finalized:false,cancelled:false,counts}
const day=(date='2026-11-04')=>({date,serverNow:date+'T00:20:00Z',page:{items:date==='2026-11-04'?[structuredClone(lesson)]:[],page:0,size:50,total:date==='2026-11-04'?1:0,totalPages:date==='2026-11-04'?1:0,summary:{counts:date==='2026-11-04'?structuredClone(counts):{...counts,unknown:0},absentStudents:0},planned:date==='2026-11-04'?1:0,today:date==='2026-11-04'?1:0,conflicts:0,conflictIds:[]},reminders:date==='2026-11-04'?[structuredClone(lesson)]:[]})

test('a known teacher lesson starts together with the authorized overview and reconciles a newer revision', async () => {
  const state = {}
  const calls = []
  let finishOverview
  let numberOfRosterReads = 0
  const resource = createTeachingResource({
    state, owner: () => 'synthetic:teacher',
    readAccess: async () => { calls.push('access'); return { data: { enabled: true, views: ['TEACHER'] } } },
    readTeacherDay: () => { calls.push('overview'); return new Promise(resolve => { finishOverview = resolve }) },
    readLessonsPage: async () => { throw new Error('Expected a same-day overview') },
    readDetail: async (selected, view) => {
      calls.push('roster')
      assert.equal(selected, id)
      assert.equal(view, 'TEACHER')
      return { data: { lesson: { ...structuredClone(lesson), revision: numberOfRosterReads++ }, entries: [] } }
    },
  })
  const opening = resource.load('TEACHER', '', '', 0, '', { teacherLessonId: id, requireView: true })
  await new Promise(setImmediate)
  assert.deepEqual(calls, ['access', 'overview', 'roster'])
  const overview = day()
  overview.page.items[0].revision = 1
  finishOverview({ data: overview })
  assert.equal(await opening, 'TEACHER')
  assert.equal(state.detail.lesson.revision, 1)
  assert.equal(numberOfRosterReads, 2)
})

test('a linked teacher lesson request never starts before the actor has teaching access', async () => {
  const state = {}
  let loads = 0
  const resource = createTeachingResource({
    state, owner: () => 'synthetic:student',
    readAccess: async () => ({ data: { enabled: true, views: ['STUDENT'] } }),
    readTeacherDay: async () => { loads++ },
    readLessonsPage: async () => { loads++ },
    readDetail: async () => { loads++ },
  })
  assert.equal(await resource.load('TEACHER', '', '', 0, '', { teacherLessonId: id, requireView: true }), undefined)
  assert.equal(loads, 0)
  assert.equal(state.detail, null)
})

function setup(){let owner='synthetic:teacher',read=async()=>({data:day()}),generic=0;const state={lessons:[]};const detail={lesson:structuredClone(lesson),entries:[{studentId:person,studentNumber:'SYN-1',name:'合成学生',status:'UNKNOWN'}],canMark:false,canRecordAbsence:false};const resource=createTeachingResource({state,owner:()=>owner,readAccess:async()=>({data:{enabled:true,views:['STUDENT','TEACHER']}}),readLessonsPage:async()=>{generic++;throw new Error('Use canonical endpoint')},readTeacherDay:(...args)=>read(...args),readDetailPage:async()=>({data:{detail,page:0,size:50,total:1,totalPages:1,search:''}})});return{state,resource,detail,setRead:f=>{read=f},generic:()=>generic,switchOwner:()=>{owner='synthetic:student';resource.reset()}}}
test('teacher defaults to the server school day irrespective of device or route dates',async()=>{const s=setup();assert.equal(await s.resource.load('','2030-01-01','2030-01-07'),'TEACHER');assert.equal(s.state.lessonQuery.from,'2026-11-04');assert.equal(s.state.lessonQuery.to,'2026-11-04');assert.equal(s.state.lessons.length,1);assert.equal(s.state.teacherDay.reminders.length,1);assert.equal(s.generic(),0)})
test('out-of-day rows and reminders outside ten minutes fail closed',()=>{for(const mutate of [v=>{v.date='2026-11-03'},v=>{v.page.items[0].startsAt='2026-11-05T00:30:00Z';v.page.items[0].endsAt='2026-11-05T02:05:00Z'},v=>{v.serverNow='2026-11-04T00:19:59Z'},v=>{v.serverNow='2026-11-04T00:30:00Z'},v=>{v.reminders[0].cancelled=true},v=>{v.reminders[0].finalized=true}]){const value=day();mutate(value);assert.throws(()=>validatedTeacherDay(value))}assert.doesNotThrow(()=>validatedTeacherDay(day()))})
test('late polling cannot replace a selected roster or cross an account boundary',async()=>{const s=setup();await s.resource.load('TEACHER','','');let release;s.setRead(()=>new Promise(resolve=>{release=resolve}));const poll=s.resource.refreshTeacherDay();await s.resource.select(id,'TEACHER');const detail=s.state.detail;release({data:day('2026-11-05')});assert.equal(await poll,false);assert.equal(s.state.detail,detail);const another=s.resource.refreshTeacherDay();s.switchOwner();release({data:day()});assert.equal(await another,false);assert.equal(s.state.teacherDay,null);assert.deepEqual(s.state.lessons,[])})
test('editing preserves the roster; a safe midnight refresh switches only the school day',async()=>{const s=setup();await s.resource.load('TEACHER','','');await s.resource.select(id,'TEACHER');const detail=s.state.detail;s.setRead(async()=>({data:day('2026-11-05')}));assert.equal(await s.resource.refreshTeacherDay(()=>false),false);assert.equal(s.state.detail,detail);assert.equal(s.state.teacherDay.date,'2026-11-04');assert.equal(await s.resource.refreshTeacherDay(()=>true),true);assert.equal(s.state.teacherDay.date,'2026-11-05');assert.equal(s.state.detail,null);assert.deepEqual(s.state.lessons,[])})
test('a polling response is discarded if editing begins while it is in flight',async()=>{const s=setup();await s.resource.load('TEACHER','','');let release,unlocked=true;s.setRead(()=>new Promise(resolve=>{release=resolve}));const pending=s.resource.refreshTeacherDay(()=>unlocked);unlocked=false;release({data:day('2026-11-05')});assert.equal(await pending,false);assert.equal(s.state.teacherDay.date,'2026-11-04')})
test('authorized cross-day teacher details and student history remain readable',async()=>{const s=setup();s.setRead(async()=>({data:day('2026-11-05')}));await s.resource.load('TEACHER','','');await s.resource.select(id,'TEACHER');assert.equal(s.state.detail.lesson.id,id);assert.equal(s.state.error,'');await s.resource.select(id,'STUDENT');assert.equal(s.state.detail.lesson.id,id)})

test('safe foreground reads update course-time permissions while uncertain writes stay blocked',async()=>{const s=setup();await s.resource.load('TEACHER','','');await s.resource.select(id,'TEACHER');assert.equal(s.state.detail.canMark,false);s.detail.canMark=true;assert.equal(await s.resource.refreshTeacherDay(),true);assert.equal(s.state.detail.canMark,true);s.state.writeBlocked=true;s.detail.canMark=false;await s.resource.refreshTeacherDay();assert.equal(s.state.writeBlocked,true)})
test('revoked teaching permission clears previously visible data without sending any write',async()=>{const s=setup();await s.resource.load('TEACHER','','');await s.resource.select(id,'TEACHER');s.setRead(async()=>{throw {response:{status:403}}});assert.equal(await s.resource.refreshTeacherDay(),false);assert.equal(s.state.detail,null);assert.equal(s.state.teacherDay,null);assert.deepEqual(s.state.lessons,[])})
test('a school-day rollover can safely return from a vanished later page to page zero',async()=>{const s=setup();await s.resource.load('TEACHER','','');s.state.lessonQuery.page=1;const pages=[];s.setRead(async(_signal,page)=>{pages.push(page);if(page===1)throw {response:{status:400}};return {data:day('2026-11-05')}});assert.equal(await s.resource.refreshTeacherDay(),true);assert.deepEqual(pages,[1,0]);assert.equal(s.state.lessonQuery.page,0);assert.equal(s.state.teacherDay.date,'2026-11-05')})
test('a verified leadership view opens the cockpit by default without changing an explicit teacher choice',async()=>{let calls=0;const state={lessons:[]};const resource=createTeachingResource({state,owner:()=> 'synthetic:leader',readAccess:async()=>({data:{enabled:true,views:['STUDENT','TEACHER','COUNSELOR','SECRETARY']}}),readLessonsPage:async()=>({data:day().page}),readTeacherDay:async()=>{calls++;return {data:day()}}});assert.equal(await resource.load('','2026-11-04','2026-11-04'),'SECRETARY');assert.equal(calls,0);assert.equal(await resource.load('TEACHER','2026-11-04','2026-11-04'),'TEACHER');assert.equal(calls,1)})
test('the isolated application fixture supports the same daily endpoint and ten-minute boundary',async()=>{const {createTeachingFlowFixture}=await import('../design/teachingFlowFixture.js');const fixture=createTeachingFlowFixture();fixture.setActor(4);fixture.advanceTo('13:49');let result=await fixture.adapter({url:'/api/teaching/teacher-day',params:{size:50,page:0}});validatedTeacherDay(result.data);assert.equal(result.data.reminders.length,0);fixture.advanceTo('13:50');result=await fixture.adapter({url:'/api/teaching/teacher-day',params:{size:50,page:0}});validatedTeacherDay(result.data);assert.equal(result.data.reminders.length,1);assert.ok(result.data.page.items.some(l=>l.id===result.data.reminders[0].id));fixture.setActor(2);await assert.rejects(fixture.adapter({url:'/api/teaching/teacher-day',params:{size:50,page:0}}),e=>e.response?.status===403)})

test('future and history defaults use the verified school day, and date ranges stay bounded',()=>{
 assert.deepEqual(teacherPeriodRange('TODAY','2026-11-04','2030-01-01','2030-01-03'),{from:'2026-11-04',to:'2026-11-04'})
 assert.deepEqual(teacherPeriodRange('FUTURE','2026-11-04'),{from:'2026-11-05',to:'2026-12-04'})
 assert.deepEqual(teacherPeriodRange('HISTORY','2026-11-04'),{from:'2026-10-05',to:'2026-11-03'})
 assert.deepEqual(teacherPeriodRange('HISTORY','2026-11-04','2026-09-01','2026-10-01'),{from:'2026-09-01',to:'2026-10-01'})
 for(const args of [['INVALID','2026-11-04'],['FUTURE','2026-11-04','2026-11-04','2026-11-05'],['HISTORY','2026-11-04','2026-11-01','2026-11-04'],['FUTURE','2026-11-04','2026-11-05','2026-12-06'],['HISTORY','2026-11-04','2026-02-30','2026-03-01']])assert.throws(()=>teacherPeriodRange(...args))
})
function periodsSetup(){
 const state={lessons:[]},calls=[];let currentDay=day(),fail=null,read,principal='synthetic:teacher'
 const detail={lesson:structuredClone(lesson),entries:[{studentId:person,studentNumber:'SYN-1',name:'合成学生',status:'UNKNOWN'}],canMark:false,canRecordAbsence:false}
 const resource=createTeachingResource({state,owner:()=>principal,readAccess:async()=>({data:{enabled:true,views:['TEACHER']}}),readTeacherDay:async()=>({data:structuredClone(currentDay)}),readLessonsPage:async(view,from,to,signal,page,search)=>{calls.push({view,from,to,page,search});if(fail)throw fail;if(read)return read();const result=structuredClone(day().page);result.items[0].startsAt=from+'T00:30:00Z';result.items[0].endsAt=from+'T02:05:00Z';return{data:result}},readDetailPage:async()=>({data:{detail,page:0,size:50,total:1,totalPages:1,search:''}})})
 return {state,resource,calls,detail,setDay:value=>{currentDay=value},fail:value=>{fail=value},setRead:value=>{read=value},switchOwner:()=>{principal='synthetic:other';resource.reset()}}
}
test('future and history keep today reminders while querying only the selected teacher date scope',async()=>{
 const s=periodsSetup()
 for(const[period,date]of[['FUTURE','2026-11-05'],['HISTORY','2026-10-05']]){
  assert.equal(await s.resource.load('TEACHER','','',0,'合成',{teacherPeriod:period}),'TEACHER')
  assert.equal(s.state.lessonQuery.teacherPeriod,period);assert.equal(s.state.lessonQuery.from,date)
  assert.equal(s.state.teacherDay.date,'2026-11-04');assert.equal(s.state.teacherDay.reminders.length,1)
  assert.ok(s.state.lessons[0].startsAt.startsWith(date));assert.equal(s.calls.at(-1).view,'TEACHER');assert.equal(s.calls.at(-1).search,'合成')
 }
})
test('history selection and future read-only details use backend permissions instead of a today-only gate',async()=>{
 const s=periodsSetup();await s.resource.load('TEACHER','','',0,'',{teacherPeriod:'FUTURE'})
 s.detail.lesson.startsAt='2026-11-05T00:30:00Z';s.detail.lesson.endsAt='2026-11-05T02:05:00Z'
 await s.resource.select(id,'TEACHER');assert.equal(s.state.detail.canMark,false)
 await s.resource.load('TEACHER','','',0,'',{teacherPeriod:'HISTORY'})
 s.detail.lesson.startsAt='2026-11-03T00:30:00Z';s.detail.lesson.endsAt='2026-11-03T02:05:00Z'
 await s.resource.select(id,'TEACHER');assert.equal(s.state.detail.lesson.id,id)
 await s.resource.refreshTeacherDay();assert.ok(s.state.detail.lesson.startsAt.startsWith('2026-11-03'));assert.equal(s.state.lessonQuery.teacherPeriod,'HISTORY')
})
test('a future filter safely advances at Beijing midnight without switching to today or losing reminders',async()=>{
 const s=periodsSetup();await s.resource.load('TEACHER','','',0,'',{teacherPeriod:'FUTURE'});s.setDay(day('2026-11-05'))
 assert.equal(await s.resource.refreshTeacherDay(),true);assert.equal(s.state.teacherDay.date,'2026-11-05');assert.equal(s.state.lessonQuery.teacherPeriod,'FUTURE');assert.equal(s.state.lessonQuery.from,'2026-11-06');assert.equal(s.state.lessonQuery.to,'2026-12-04')
})
test('teacher history scope rejects malformed ranges, out-of-range rows and revoked access',async()=>{
 const s=periodsSetup();await s.resource.load('TEACHER','2026-11-05','2026-11-06',0,'',{teacherPeriod:'HISTORY'});assert.equal(s.calls.length,0);assert.equal(s.state.lessons.length,0);assert.match(s.state.error,/历史记录/)
 s.setRead(async()=>({data:day().page}));await s.resource.load('TEACHER','','',0,'',{teacherPeriod:'HISTORY'});assert.match(s.state.error,/日期超出/);assert.equal(s.state.lessons.length,0)
 s.setRead(null);await s.resource.load('TEACHER','','',0,'',{teacherPeriod:'HISTORY'});await s.resource.select(id,'TEACHER');s.fail({response:{status:403}});assert.equal(await s.resource.refreshTeacherDay(),false);assert.deepEqual(s.state.lessons,[]);assert.equal(s.state.detail,null)
})
test('in-flight future reads never replace a changed account or a later history query',async()=>{
 const s=periodsSetup();let release;s.setRead(()=>new Promise(resolve=>{release=resolve}))
 const future=s.resource.load('TEACHER','','',0,'',{teacherPeriod:'FUTURE'});await new Promise(resolve=>setImmediate(resolve));s.switchOwner();release({data:day().page});await future;assert.deepEqual(s.state.lessons,[]);assert.equal(s.state.teacherDay,null)
})

test('a delayed idle refresh is invalidated when immediate recording starts, even after recording is idle again',async()=>{
 const s=setup();await s.resource.load('TEACHER','','');let resolve
 s.setRead(()=>new Promise(done=>resolve=done));const pending=s.resource.refreshTeacherDay(()=>true)
 await Promise.resolve();s.resource.invalidateTeacherRefresh();s.state.lessons[0]={...s.state.lessons[0],revision:20}
 resolve({data:day()});assert.equal(await pending,false);assert.equal(s.state.lessons[0].revision,20)
})
