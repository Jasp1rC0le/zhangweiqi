import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile, writeFile, mkdir, rm } from 'node:fs/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'
import { parse, compileScript, compileTemplate, compileStyle } from '@vue/compiler-sfc'
import { createRenderer, nextTick } from 'vue'
import { attendanceRequestActions, createCourseAttendance, leaveEligibleEntries } from '../src/utils/courseAttendance.js'
import { validateCorrection, validateRequestInbox, createCorrectionResource } from '../src/utils/attendanceCorrections.js'

const lessonId = '11111111-1111-4111-8111-111111111111', studentId = '22222222-2222-4222-8222-222222222222', requestId = '33333333-3333-4333-8333-333333333333'
const future = Date.parse('2026-11-04T04:00:00Z')
const calendarLesson = (values = {}) => ({ id: lessonId, lessonId, date: '2026-11-04', startTime: '14:00', endTime: '15:35', cancelled: false, attendance: 'UNKNOWN', ...values })
test('leave picker includes only unfinished formal lessons with valid times and keeps source order intact', () => {
  const first = calendarLesson(), later = calendarLesson({id:studentId,date:'2026-11-05'})
  const source = [later,first,calendarLesson({lessonId:null}),calendarLesson({cancelled:true}),calendarLesson({attendance:'EXCUSED'}),calendarLesson({endTime:'bad'}),calendarLesson({endTime:'13:00'}),calendarLesson({startTime:'bad'}),calendarLesson({date:'2026-11-03'})]
  assert.deepEqual(leaveEligibleEntries(source,future),[first,later])
  assert.equal(source[0],later)
  assert.deepEqual(leaveEligibleEntries([first],Date.parse('2026-11-04T15:35:00+08:00')),[])
  assert.deepEqual(leaveEligibleEntries([first],NaN),[])
})
const detail = () => ({ lesson: { id: lessonId, course: '合成网络课', className: '合成班', college: '合成学院', teacher: '合成教师', room: '合成教室', startsAt: '2026-11-04T06:00:00Z', endsAt: '2026-11-04T07:35:00Z', revision: 0, finalized: false, cancelled: false, counts: { unknown: 1, onTime: 0, late: 0, absent: 0, excused: 0, earlyLeave: 0 } }, entries: [{ studentId, studentNumber: 'SYN-1', name: '合成学生', status: 'UNKNOWN' }], canMark: false, canRecordAbsence: false })
const detailPage = () => ({ detail: detail(), page: 0, size: 50, total: 1, totalPages: 1, search: '' })
const leave = () => ({ id: requestId, lessonId, studentId, studentName: '合成学生', studentNumber: 'SYN-1', oldStatus: 'UNKNOWN', requestedStatus: 'EXCUSED', reason: '合成请假原因', status: 'PENDING', response: '', createdAt: '2026-11-04T04:00:00Z', reviewedAt: null, kind: 'LEAVE' })
function deferred() { let resolve, reject; const promise = new Promise((a,b) => { resolve=a; reject=b }); return { promise, resolve, reject } }
const root = fileURLToPath(new URL('../', import.meta.url))
async function settle() { for(let i=0;i<6;i++) { await Promise.resolve(); await nextTick() } }

test('the student can appeal marked or completed lessons and request normal leave before attendance', () => {
  assert.deepEqual(attendanceRequestActions(detail(), future), { leave: true, appeal: false, correction: false })
  assert.deepEqual(attendanceRequestActions(detail(), Date.parse(detail().lesson.startsAt)), { leave: true, appeal: false, correction: true })
  assert.deepEqual(attendanceRequestActions(detail(), Date.parse(detail().lesson.endsAt)), { leave: false, appeal: true, correction: true })
  assert.deepEqual(attendanceRequestActions({ ...detail(), entries: [{...detail().entries[0], status:'EXCUSED'}] }, future), { leave: false, appeal: false, correction: false })
  for(const invalid of [null, {...detail(),entries:[]}, {...detail(),entries:[...detail().entries,...detail().entries]}, {...detail(),lesson:{...detail().lesson,cancelled:true}}, {...detail(),lesson:{...detail().lesson,endsAt:'invalid'}}])
    assert.deepEqual(attendanceRequestActions(invalid, future), { leave: false, appeal: false, correction: false })
  const marked=detail(); marked.entries[0].status='ABSENT'
  assert.deepEqual(attendanceRequestActions(marked,Date.parse(marked.lesson.startsAt)),{leave:false,appeal:true,correction:true})
  marked.entries[0].status='EXCUSED'
  assert.equal(attendanceRequestActions(marked,Date.parse(marked.lesson.endsAt)).appeal,false)
})
test('student detail reader requests the exact authorized lesson and rejects expanded rosters or write powers', async () => {
  let received
  const state={}, resource=createCourseAttendance({ scope:()=> 'owner:STUDENT:lesson',state,read:async(...args)=> { received=args;return {data:detailPage()} } })
  assert.equal(await resource.load(lessonId),true);assert.deepEqual(received.slice(0,4),[lessonId,'STUDENT',0,'']);assert.equal(state.detail.entries.length,1)
  for(const invalid of [{...detailPage(),total:2,detail:{...detail(),entries:[...detail().entries,{...detail().entries[0],studentId:requestId}]}},{...detailPage(),detail:{...detail(),canMark:true}},{...detailPage(),detail:{...detail(),canRecordAbsence:true}},{...detailPage(),detail:{...detail(),lesson:{...detail().lesson,id:studentId}}}]) {
    const s={},r=createCourseAttendance({scope:()=> 'owner',state:s,read:async()=>({data:invalid})});assert.equal(await r.load(lessonId),false);assert.equal(s.detail,null);assert.ok(s.error)
  }
})
test('delayed reads cannot repopulate an old account or lesson and permission loss evicts cached detail', async () => {
  const pending=deferred();let key='owner:lesson';const state={}
  const resource=createCourseAttendance({scope:()=>key,state,read:()=>pending.promise}),task=resource.load(lessonId)
  key='other:lesson';resource.reset();pending.resolve({data:detailPage()});assert.equal(await task,false);assert.equal(state.detail,null)
  const denied={detail:detail()},r=createCourseAttendance({scope:()=>key,state:denied,read:async()=>{throw {response:{status:403,data:{message:'权限已变化'}}}}})
  assert.equal(await r.load(lessonId),false);assert.equal(denied.detail,null);assert.equal(denied.error,'权限已变化');r.dispose();assert.equal(await r.load(lessonId),false)
})
test('leave type must survive exact receipt reconciliation and cannot accept an ordinary correction receipt', async () => {
  assert.equal(validateCorrection(leave(),lessonId).kind,'LEAVE')
  for(const invalid of [{...leave(),kind:'OTHER'},{...leave(),requestedStatus:'ON_TIME'}])assert.throws(()=>validateCorrection(invalid,lessonId))
  const state={},input={requestId,lessonRevision:0,requestedStatus:'EXCUSED',reason:leave().reason,kind:'LEAVE'}
  const resource=createCorrectionResource({scope:()=> 'scope',state,request:async()=>({data:{...leave(),kind:'CORRECTION'}}),readReceipt:async()=>({data:leave()})})
  assert.equal(await resource.write('request',lessonId,'STUDENT',input),false);assert.ok(state.uncertain);assert.equal(state.notice,'')
})

async function harness(name,props,handler=async()=>({data:{}})) {
  const directory=path.join(root,'.local/component-unit',crypto.randomUUID());await mkdir(directory,{recursive:true})
  await writeFile(path.join(directory,'bindings.mjs'),`import{ref}from'vue';export const now=ref(new Date('2026-11-04T04:00:00Z')),calls=[];let handler;export const handle=value=>handler=value;const send=(kind,...args)=>{calls.push({kind,args});return handler(kind,...args)};export const useTimetableClock=()=>now,ElDialog={};export const readTeachingRequests=(...a)=>send('inbox',...a),readAttendanceCorrections=(...a)=>send('page',...a),readAttendanceCorrection=(...a)=>send('receipt',...a),requestAttendanceCorrection=(...a)=>send('request',...a),reviewAttendanceCorrection=(...a)=>send('review',...a),convertCourseLeaveToAppeal=(...a)=>send('convert',...a),withdrawLeaveRequest=(...a)=>send('withdraw',...a),requestLeaveCancellation=(...a)=>send('cancel',...a),readTeachingLessonPage=(...a)=>send('detail',...a);`)
  const bindings=await import(pathToFileURL(path.join(directory,'bindings.mjs')));bindings.handle(handler)
  const filename=`src/components/${name}.vue`,source=await readFile(path.join(root,filename),'utf8'),{descriptor}=parse(source)
  assert.deepEqual(compileTemplate({source:descriptor.template.content,id:name,filename}).errors,[])
  for(const style of descriptor.styles)assert.deepEqual(compileStyle({source:style.content,filename,id:name,scoped:style.scoped}).errors,[])
  let code=compileScript(descriptor,{id:name}).content
  code=code.replace(/^import (\w+) from ['"][^'"]+\.vue['"]\s*$/gm,'const $1={}')
    .replace(/from ['"](?:@\/api\/teaching|@\/utils\/useTimetableClock|element-plus)['"]/g,"from './bindings.mjs'")
    .replace(/from ['"]@\/utils\/([^'"]+)['"]/g,(_,name)=>`from '${pathToFileURL(path.join(root,'src/utils',name+'.js'))}'`)
  await writeFile(path.join(directory,'component.mjs'),code)
  const component=(await import(pathToFileURL(path.join(directory,'component.mjs')))).default;component.render=()=>null
  const app=createRenderer({createElement:()=>({}),createText:()=>({}),createComment:()=>({}),insert(){},remove(){},setText(){},setElementText(){},patchProp(){},parentNode:()=>null,nextSibling:()=>null}).createApp(component,props);app.mount({});await settle()
  return { state:app._instance.setupState,props:app._instance.props,bindings,async close(){app.unmount();await rm(directory,{recursive:true,force:true})} }
}
test('future course opens a concise leave form and submits once with authoritative lesson revision', async () => {
  let saved
  const page=()=>({items:saved?[saved]:[],page:0,size:20,total:saved?1:0,totalPages:saved?1:0,lessonRevision:0,pendingTotal:saved?1:0})
  const h=await harness('AttendanceCorrectionsPanel',{owner:'owner',view:'STUDENT',detail:detail(),compact:true},async(kind,...args)=> {
    if(kind==='page')return {data:page()}
    if(kind==='request'){saved={...leave(),id:args[1].requestId,reason:args[1].reason,leaveType:args[1].leaveType};return{data:saved}}
    if(kind==='receipt')return{data:saved}
    throw new Error('unexpected operation')
  })
  try {
    assert.equal(h.state.canStart('LEAVE'),true);assert.equal(h.state.canStart('CORRECTION'),false)
    h.state.edit('LEAVE');assert.equal(h.state.requestKind,'LEAVE');assert.equal(h.state.desired,'EXCUSED');assert.equal(h.state.hasDraft,true)
    h.state.reason='合成请假原因';h.state.leaveType='SICK';await h.state.submit()
    assert.equal(h.bindings.calls.filter(x=>x.kind==='request').length,0)
    const evidence=new File(['synthetic'], '合成凭证.png', {type:'image/png'})
    h.state.files=[evidence];await h.state.submit();await settle()
    const writes=h.bindings.calls.filter(x=>x.kind==='request');assert.equal(writes.length,1);assert.equal(writes[0].args[1].kind,'LEAVE');assert.equal(writes[0].args[1].leaveType,'SICK');assert.equal(writes[0].args[1].lessonRevision,0)
    assert.deepEqual(writes[0].args[1].files,[evidence]);assert.equal(h.state.files.length,0)
    assert.equal(h.state.editing,false);assert.equal(h.state.hasDraft,false);assert.equal(h.state.state.data.pendingTotal,1);assert.equal(h.props.detail.entries[0].status,'UNKNOWN')
    h.state.edit('LEAVE');assert.equal(h.state.editing,false)
  } finally {await h.close()}
})
test('changing student session erases leave drafts and reads only the new scope', async () => {
  const h=await harness('AttendanceCorrectionsPanel',{owner:'first',view:'STUDENT',detail:detail()},async()=>({data:{items:[],page:0,size:20,total:0,totalPages:0,lessonRevision:0,pendingTotal:0}}))
  try {h.state.edit('LEAVE');h.state.reason='合成私有原因';h.props.owner='second';await settle();assert.equal(h.state.reason,'');assert.equal(h.state.editing,false);assert.equal(h.state.hasDraft,false)}finally{await h.close()}
})
test('course sheet protects leave drafts and refreshes the calendar only after the sheet exit completes', async () => {
  const events=[],entry={id:lessonId,lessonId,date:'2026-11-04',name:'合成课',sources:['TEACHING'],cancelled:false}
  const h=await harness('VisualTimetable',{entries:[entry],bells:[],monday:'2026-11-02',owner:'owner',view:'STUDENT',onDetailActive:value=>events.push(['active',value]),onAttendanceUpdated:()=>events.push(['updated']),onOpen:()=>events.push(['open']),onEdit:()=>events.push(['edit'])})
  try {
    h.state.show([entry]);h.state.workflowLocks={[lessonId]:true};h.state.closeDetails();h.state.record(entry);h.state.edit(entry);assert.equal(h.state.details,true);assert.equal(events.some(x=>['open','edit'].includes(x[0])),false)
    h.state.workflowLocks={};h.state.attendanceChanged=true;h.state.closeDetails();assert.equal(h.state.details,false);assert.equal(events.some(x=>x[0]==='updated'),false)
    h.state.detailClosed();assert.deepEqual(events.slice(-2),[['updated'],['active',false]])
    h.state.show([entry]);h.state.workflowLocks={[lessonId]:true};h.props.owner='other';await settle();assert.equal(h.state.details,false);assert.equal(h.state.selected.length,0);assert.equal(h.state.workflowLocked,false)
  } finally {await h.close()}
})
test('inline course panel fetches a single owner row, reloads a saved request and relays draft locks', async () => {
  const locks=[],h=await harness('CourseAttendancePanel',{owner:'first',lessonId,onLock:value=>locks.push(value)},async()=>({data:detailPage()}))
  try {assert.equal(h.state.state.detail.entries.length,1);h.state.dirty=true;await settle();assert.equal(locks.at(-1),true);h.state.dirty=false;await h.state.updated();assert.equal(h.bindings.calls.filter(x=>x.kind==='detail').length,2);h.props.owner='second';await settle();assert.equal(h.state.dirty,false);assert.equal(h.state.state.detail.lesson.id,lessonId)}finally{await h.close()}
})

test('direct leave intent waits for owned request history and does not reopen after cancellation', async () => {
  const pending=deferred(),page={items:[],page:0,size:20,total:0,totalPages:0,lessonRevision:0,pendingTotal:0}
  let read=0
  const h=await harness('AttendanceCorrectionsPanel',{owner:'owner',view:'STUDENT',detail:detail(),compact:true,initialLeave:true},async kind=>{
    assert.equal(kind,'page');return ++read===1?pending.promise:{data:page}
  })
  try {
    assert.equal(h.state.editing,false)
    pending.resolve({data:page});await settle()
    assert.equal(h.state.editing,true);assert.equal(h.state.requestKind,'LEAVE');assert.equal(h.state.reason,'')
    assert.equal(h.bindings.calls.some(c=>c.kind==='request'),false)
    h.state.editing=false;await h.state.load();await settle();assert.equal(h.state.editing,false)
  } finally {await h.close()}
})
test('direct leave intent preserves an existing pending request instead of starting a second form', async () => {
  const h=await harness('AttendanceCorrectionsPanel',{owner:'owner',view:'STUDENT',detail:detail(),compact:true,initialLeave:true},async()=>({data:{items:[leave()],page:0,size:20,total:1,totalPages:1,lessonRevision:0,pendingTotal:1}}))
  try {assert.equal(h.state.editing,false);assert.equal(h.state.opened,true);assert.equal(h.bindings.calls.some(c=>c.kind==='request'),false)}finally{await h.close()}
})
test('leave picker expires courses as the page stays open and refuses stale or unbound choices', async () => {
  const entry=calendarLesson({name:'合成课',sources:['TEACHING']})
  const h=await harness('VisualTimetable',{entries:[entry],bells:[],monday:'2026-11-02',owner:'owner',view:'STUDENT',bound:true})
  try {
    h.state.requestLeave();assert.equal(h.state.details,true);assert.equal(h.state.leaveChoices.length,1)
    h.props.bound=false;h.state.chooseLeave(entry);assert.equal(h.state.selected.length,0)
    h.props.bound=true;h.bindings.now.value=new Date('2026-11-04T07:35:00Z');await settle()
    assert.equal(h.state.leaveChoices.length,0);h.state.chooseLeave(entry);assert.equal(h.state.selected.length,0)
    h.state.closeDetails();h.props.recordDisabled=true;h.state.requestLeave();assert.equal(h.state.details,false)
    h.props.recordDisabled=false;h.props.view='TEACHER';h.state.requestLeave();assert.equal(h.state.details,false)
  } finally {await h.close()}
})

const inboxRow=()=>({request:leave(),course:'合成网络课',className:'合成班',startsAt:detail().lesson.startsAt,lessonRevision:0,cancelled:false,canReview:true})
const inboxPage=rows=>({items:rows,page:0,size:20,total:rows.length,totalPages:rows.length?1:0,pendingTotal:rows.filter(row=>row.request.status==='PENDING').length})
test('inbox rejects forged approval powers, canceled approval and partial results',()=>{
  const row=inboxRow(),page=inboxPage([row]);assert.equal(validateRequestInbox(page,0,'COUNSELOR').items.length,1)
  for(const view of ['STUDENT','TEACHER','SECRETARY'])assert.throws(()=>validateRequestInbox(page,0,view))
  for(const value of [{...page,items:[]},{...page,items:[{...row,cancelled:true}]},{...page,items:[{...row,request:{...row.request,status:'APPROVED'}}]}])assert.throws(()=>validateRequestInbox(value,0,'COUNSELOR'))
})
test('counselor inbox approves once and uses exact scoped receipt; typed remarks survive reads',async()=>{
  let row=inboxRow(),writes=0
  const h=await harness('TeachingRequestsPanel',{owner:'counselor',view:'COUNSELOR'},async(kind,...args)=>{
    if(kind==='inbox')return {data:inboxPage(row.request.status==='PENDING'?[row]:[])}
    if(kind==='review'){writes++;assert.equal(args[2].view,'COUNSELOR');assert.equal(args[2].response,'同意请假');row={...row,canReview:false,request:{...row.request,status:'APPROVED',response:args[2].response,reviewedAt:'2026-11-04T04:10:00Z'}};return {data:row.request}}
    if(kind==='receipt'){assert.equal(args[2],'COUNSELOR');return {data:row.request}}
    throw new Error('unexpected operation')
  })
  try{
    assert.equal(h.state.filter,'ALL');assert.equal(h.state.state.data.items.length,1)
    await h.state.decide(row,false);assert.equal(writes,0)
    h.state.responses[requestId]='保留的备注';await settle();const count=h.bindings.calls.length;h.state.refreshResults();assert.equal(h.bindings.calls.length,count)
    delete h.state.responses[requestId];await settle();await h.state.decide(row,true);assert.equal(writes,1);assert.equal(h.state.state.data.total,0)
    assert.equal(h.bindings.calls.filter(call=>call.kind==='receipt').length,1)
    h.state.responses[requestId]='私有原因';h.props.owner='other';await settle();assert.deepEqual({...h.state.responses},{})
  }finally{await h.close()}
})
test('teacher may review corrections but cannot approve a leave in course details',async()=>{
  const row=leave(),h=await harness('AttendanceCorrectionsPanel',{owner:'teacher',view:'TEACHER',detail:detail()},async()=>({data:{items:[row],page:0,size:20,total:1,totalPages:1,lessonRevision:0,pendingTotal:1}}))
  try{assert.equal(h.state.canReview(row),false);h.state.responses[row.id]='不能代批';await h.state.decide(row,true);assert.equal(h.bindings.calls.some(c=>c.kind==='review'),false);h.props.view='COUNSELOR';await settle();assert.equal(h.state.canReview(row),true)}finally{await h.close()}
})

test('a filled ordinary leave can cross the closing bell without losing its file, type or reason', async () => {
  const page={items:[],page:0,size:20,total:0,totalPages:0,lessonRevision:0,pendingTotal:0}
  const h=await harness('AttendanceCorrectionsPanel',{owner:'owner',view:'STUDENT',detail:detail(),compact:true},
    async()=>({data:page}))
  try {
    h.state.edit('LEAVE')
    h.state.leaveType='SICK'
    h.state.reason='跨下课保留的说明'
    const file=new File(['fixture'],'evidence.png',{type:'image/png'})
    h.state.files=[file]
    h.bindings.now.value=new Date(detail().lesson.endsAt)
    await settle()
    assert.equal(h.state.canRequest,false)
    h.state.convertDraft()
    assert.equal(h.state.requestKind,'LEAVE_APPEAL')
    assert.equal(h.state.reason,'跨下课保留的说明')
    assert.equal(h.state.leaveType,'SICK')
    assert.equal(h.state.files[0],file)
    assert.equal(h.state.canRequest,true)
    assert.equal(h.bindings.calls.filter(c=>c.kind==='request').length,0)
  } finally {await h.close()}
})
