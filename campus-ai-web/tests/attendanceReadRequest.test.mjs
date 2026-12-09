import assert from 'node:assert/strict'
import test from 'node:test'
import {attendanceReadRequest,classCheckInHandoff,isPublicAttendanceFallback,isPersonalScheduleHandoff,isDirectScheduleHandoff,routesNightRollCall,validAttendanceCompletion} from '../src/utils/attendanceReadRequest.js'
import {readChatStream} from '../src/api/chatStream.js'
import {nightRollCallHousingGuide,nightRollCallUrl} from '../src/utils/nightRollCallLink.js'

test('new questions are not assigned front-end dates, metrics, or keywords',()=>{
 for(const text of ['请假1/5有没有','一百节里有二十节不在的','1月5日请病假的','图书馆周末开吗']){
  assert.deepEqual(attendanceReadRequest(text).request,{question:text,from:null,to:null,semester:null,purpose:'READ',previous:null,previousDomain:null,previousPeriod:null})
 }
})

test('check-in handoff carries a read focus and keeps the previous lesson out of planning',()=>{
 const previousCheckIn = { lessonId:'90a7a28c-941e-4725-8a7c-721cbc4f7400', focus:'CURRENT' }
 const request = attendanceReadRequest('更早那一批有几位提交', {previousCheckIn}).request
 assert.equal(request.previousDomain,'CLASS_CHECK_IN')
 assert.equal(request.previousPeriod,null)
 assert.ok(!JSON.stringify(request).includes(previousCheckIn.lessonId))
 const handoff={version:1,mode:'class_check_in',answer:'',clarification:null,query:null,facts:{focus:'PREVIOUS'}}
 assert.deepEqual(classCheckInHandoff(handoff),{focus:'PREVIOUS'})
 assert.deepEqual(classCheckInHandoff({...handoff,facts:{focus:'PREVIOUS',courseName:'计算机原理'}}),
  {focus:'PREVIOUS',courseName:'计算机原理'})
 assert.equal(validAttendanceCompletion(handoff),true)
 assert.equal(isPublicAttendanceFallback(handoff),false)
 assert.equal(validAttendanceCompletion({...handoff,facts:{focus:'START'}}),false)
 assert.equal(validAttendanceCompletion({...handoff,facts:{focus:'PREVIOUS', lessonId:previousCheckIn.lessonId}}),false)
 assert.equal(validAttendanceCompletion({...handoff,facts:{focus:'PREVIOUS',courseName:' '}}),false)
 assert.equal(validAttendanceCompletion({...handoff, answer:'unsupported duration'}),false)
})

test('the protected read gateway preserves long questions up to the existing largest composer limit',()=>{
 for(const length of [501,10000,50000]){
  const question='问'.repeat(length),result=attendanceReadRequest(question)
  assert.equal(result.error,undefined)
  assert.equal(result.request.question,question)
 }
 const rejected=attendanceReadRequest('问'.repeat(50001))
 assert.equal(rejected.request,undefined);assert.match(rejected.error,/50000字/)
})

test('personal schedule follow-up sends only its domain and period to the first planner',()=>{
 const previousSchedule={from:'2026-11-13',to:'2026-11-13',focus:{name:'不进入首轮的课程名'},focusName:'不进入首轮的课程名',naturalQuestion:'旧私人课表问题',rows:[{name:'私人内容'}]}
 const {request}=attendanceReadRequest('那明天呢',{previousSchedule})
 assert.equal(request.previousDomain,'PERSONAL_SCHEDULE');assert.equal(request.previous,null)
 assert.deepEqual(request.previousPeriod,{from:'2026-11-13',to:'2026-11-13',semester:null})
 assert.doesNotMatch(JSON.stringify(request),/课程名|旧私人|私人内容|focus|rows/)
})
test('only an explicit empty OTHER completion permits public fallback',()=>{
 const other={version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null}
 assert.equal(isPublicAttendanceFallback(other),true);assert.equal(validAttendanceCompletion(other),true)
 for(const patch of [{query:{}},{facts:{scope:'private'}},{facts:[]},{facts:null},{facts:undefined},{answer:'私有结果'},{clarification:'他们是谁？'},{version:2}]){
  assert.equal(isPublicAttendanceFallback({...other,...patch}),false)
  assert.equal(validAttendanceCompletion({...other,...patch}),false)
 }
 assert.equal(isPublicAttendanceFallback({...other,mode:'clarification'}),false)
 assert.equal(validAttendanceCompletion({...other,mode:'clarification',clarification:'请明确对象'}),true)
})

test('attendance follow-ups carry the server calendar cutoff without turning it into a timestamp', () => {
 const previous = { from: '2026-09-07', to: '2027-01-24', semester: '合成学期', asOf: '2026-11-15', query: { view: 'STUDENT' } }
 const { request } = attendanceReadRequest('那还差多少课时？', { previous })
 assert.deepEqual(request.previousPeriod, { from: previous.from, to: previous.to, semester: previous.semester, asOf: previous.asOf })
 assert.equal(request.previousDomain, 'ATTENDANCE')
})

test('a lesson-by-lesson follow-up keeps the private course comparison without sending its evidence', () => {
 const previous = { from: '2026-09-07', to: '2027-01-24', semester: '合成学期', asOf: '2026-11-15',
   type: 'PERSONAL_COURSE_PROXIMITY', query: { view: 'STUDENT', course: '合成课程' }, absenceRecords: [{ lessonId: 'private-id' }] }
 const { request } = attendanceReadRequest('具体是哪几次？', { previous })
 assert.equal(request.previousDomain, 'PERSONAL_COURSE_PROXIMITY')
 assert.equal(request.previousPeriod.asOf, previous.asOf)
 assert.doesNotMatch(JSON.stringify(request), /private-id|absenceRecords/)
})

test('night roll-call follow-ups carry their date and use only the scoped internal destination', () => {
 const classId = '10420d37-c547-48fc-84cc-c745284ce10f'
 const day = '2026-11-27'
 const previous = { type:'NIGHT_ROLL_CALL',from:day,to:day,query:{view:'COUNSELOR',className:'合成物联网甲班'} }
 const {request} = attendanceReadRequest('那待核实名单呢？',{previous})
 assert.equal(request.previousDomain,'NIGHT_ROLL_CALL')
 assert.equal(request.previousPeriod.from,day)
 assert.equal(nightRollCallUrl({view:'COUNSELOR',date:day,classId}), '/zhongde-attendance/night-roll-call?view=COUNSELOR&date=2026-11-27&classId='+classId)
 assert.equal(nightRollCallUrl({view:'STUDENT',date:day,classId}),'')
 assert.equal(nightRollCallUrl({view:'TEACHER',date:day}),'')
 assert.equal(nightRollCallUrl({view:'COUNSELOR',date:'2026-02-30',classId}),'')
 assert.equal(nightRollCallUrl({view:'STUDENT',date:''}),'/zhongde-attendance/night-roll-call?view=STUDENT')
 assert.equal(nightRollCallUrl({view:'COUNSELOR',classId}),'')
 assert.equal(routesNightRollCall('昨晚我们班晚点名还有谁待核实？'),true)
 assert.equal(routesNightRollCall('我今晚打卡了吗？'),true)
 assert.equal(routesNightRollCall('我今晚有上课点名吗？'),false)
})

test('night roll-call guidance links only to the reviewed official housing page', () => {
 const guide='https://zs.tsguas.edu.cn/info/1006/1847.htm'
 assert.equal(nightRollCallHousingGuide({housingGuide:guide}),guide)
 for (const housingGuide of ['javascript:alert(1)', 'https://zs.tsguas.edu.cn.example/info/1006/1847.htm', undefined]) {
  assert.equal(nightRollCallHousingGuide({housingGuide}),'')
 }
})

test('the SSE reader accepts the empty OTHER terminal and rejects private payloads in that terminal',async()=>{
 const other={version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null}
 const response=value=>new Response(`event: done\ndata: ${JSON.stringify(value)}\n\n`,{headers:{'Content-Type':'text/event-stream'}})
 assert.deepEqual(await readChatStream(response(other),{},{validateCompletion:validAttendanceCompletion}),other)
 for(const patch of [{query:{student:'合成学生'}},{facts:{rows:[{name:'合成学生'}]}},{answer:'私有考勤结果'}]){
  await assert.rejects(readChatStream(response({...other,...patch}),{},{validateCompletion:validAttendanceCompletion}),error=>error.response?.status===502)
 }
})

test('personal schedule is a separate empty protected handoff, never a public fallback',()=>{
 const value={version:1,mode:'personal_schedule',answer:'',query:null,facts:{},clarification:null}
 assert.equal(validAttendanceCompletion(value),true)
 assert.equal(isPersonalScheduleHandoff(value),true)
 assert.equal(isPublicAttendanceFallback(value),false)
 for(const patch of [{facts:{schedule:[{name:'private'}]}},{query:{}},{answer:'私有课程'}]){
  assert.equal(validAttendanceCompletion({...value,...patch}),false)
 }
})

test('only a complete, empty protected terminal enables direct schedule facts', async () => {
 const value={version:1,mode:'personal_schedule_direct',answer:'',query:null,facts:{},clarification:null}
 assert.equal(isDirectScheduleHandoff(value),true)
 assert.equal(isPersonalScheduleHandoff(value),true)
 assert.equal(isPublicAttendanceFallback(value),false)
 const response=(data)=>new Response(`event: done\ndata: ${JSON.stringify(data)}\n\n`,{headers:{'Content-Type':'text/event-stream'}})
 assert.deepEqual(await readChatStream(response(value),{},{validateCompletion:validAttendanceCompletion}),value)
 for (const patch of [{query:{}},{facts:{entries:[]}},{facts:null},{answer:'假课表'},{clarification:'不该同时出现'}])
   await assert.rejects(readChatStream(response({...value,...patch}),{},{validateCompletion:validAttendanceCompletion}), error=>error.response?.status===502)
})

test('compound follow-ups carry query conditions but never result rows or other account data', () => {
 const reads=[{tool:'ATTENDANCE',view:'STUDENT',metric:'LATE',time:{mode:'RANGE',from:'2026-11-23',to:'2026-11-29'}}]
 const last={type:'CAMPUS_DATA',query:{view:'AUTO'},reads,answer:'private answer',sources:[{title:'private name'}]}
 const {request}=attendanceReadRequest('第二项换成早退',{previous:last})
 assert.equal(request.previousDomain,'CAMPUS_DATA');assert.deepEqual(request.previousReads,reads)
 assert.ok(!JSON.stringify(request).includes('private'))
 const result={version:1,mode:'facts',query:{view:'AUTO'},answer:'已核对',facts:{type:'CAMPUS_DATA',readContext:reads,sources:[],operation:'REPORT'}}
 assert.equal(validAttendanceCompletion(result),true)
 assert.equal(validAttendanceCompletion({...result,facts:{...result.facts,readContext:[]}}),false)
 assert.equal(attendanceReadRequest('新的校园问题').request.previousReads,undefined)
})

