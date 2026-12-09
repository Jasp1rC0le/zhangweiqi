import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {runInNewContext} from 'node:vm'
import {parse,compileScript,compileTemplate} from '@vue/compiler-sfc'
import {planOnTimePage,applyOnTimePage,undoOnTimePage,detachManualPageMark,onTimePageCandidates} from '../src/utils/rollCallPageDraft.js'
import {createTeachingFlowFixture} from '../design/teachingFlowFixture.js'
import {createTeachingResource,rollCallProgress} from '../src/utils/teaching.js'
const opts={timeout:5000},id='10000000-0000-4000-8000-000000079000'
async function setup(){const f=createTeachingFlowFixture({largeClass:true});f.setActor(4);f.advanceTo('14:02');const state={lessons:[]},resource=createTeachingResource({owner:()=>String(f.principal().id),state,readDetailPage:(id,view,page,search)=>f.adapter({url:`/api/teaching/lessons/${id}/page`,params:{view,page,size:50,search}}),savePage:(id,data,page,search)=>f.adapter({url:`/api/teaching/lessons/${id}/attendance/page`,method:'put',data,params:{page,size:50,search}})});await resource.select(id,'TEACHER');return{f,state,resource,marks:Object.fromEntries(state.detail.entries.map(e=>[e.studentId,e.status]))}}
test('only current-page untouched unknowns enter a draft, not recorded values or manual absence and early leave',opts,async()=>{
  const s=await setup(),entries=s.state.detail.entries;s.marks[entries[0].studentId]='ABSENT';s.marks[entries[1].studentId]='EARLY_LEAVE';entries[2].status='LATE';s.marks[entries[2].studentId]='LATE'
  const plan=planOnTimePage('teacher:page0',s.state.detail,s.marks);assert.equal(plan.studentIds.length,47);assert.equal(s.marks[entries[3].studentId],'UNKNOWN')
  const undo=applyOnTimePage(plan,'teacher:page0',s.state.detail,s.marks);assert.equal(undo.studentIds.length,47);assert.equal(s.marks[entries[0].studentId],'ABSENT');assert.equal(s.marks[entries[1].studentId],'EARLY_LEAVE');assert.equal(s.marks[entries[2].studentId],'LATE');assert.equal(onTimePageCandidates(s.state.detail,s.marks).length,0)
  const stored=(await s.f.adapter({url:`/api/teaching/lessons/${id}/page`,params:{view:'TEACHER',page:0,size:50,search:''}})).data;assert.ok(stored.detail.entries.every(e=>e.status==='UNKNOWN'));assert.equal(stored.detail.lesson.counts.unknown,702)
})
test('scope version permission and manual changes invalidate an awaiting confirmation before any modification',opts,async()=>{
  const s=await setup(),d=s.state.detail,plan=planOnTimePage('teacher:page0',d,s.marks)
  assert.throws(()=>applyOnTimePage(plan,'student:page0',d,s.marks),/账号|发生变化/);assert.throws(()=>applyOnTimePage(plan,'teacher:page1',d,s.marks),/发生变化/)
  assert.throws(()=>applyOnTimePage(plan,'teacher:page0',{...d,lesson:{...d.lesson,revision:1}},s.marks),/发生变化/)
  s.marks[d.entries[0].studentId]='ABSENT';assert.throws(()=>applyOnTimePage(plan,'teacher:page0',d,s.marks),/发生变化/)
  for(const value of [{...d,canMark:false},{...d,lesson:{...d.lesson,cancelled:true}},{...d,lesson:{...d.lesson,finalized:true}}])assert.throws(()=>planOnTimePage('teacher',value,s.marks),/不能批量/)
  assert.equal(s.marks[d.entries[1].studentId],'UNKNOWN')
})
test('undo restores only this fill and explicitly detached later manual decisions remain untouched',opts,async()=>{
  const s=await setup(),d=s.state.detail,ids=d.entries.map(e=>e.studentId),plan=planOnTimePage('teacher',d,s.marks);let undo=applyOnTimePage(plan,'teacher',d,s.marks)
  s.marks[ids[0]]='ABSENT';undo=detachManualPageMark(undo,ids[0]);undo=detachManualPageMark(undo,ids[1]);s.marks[ids[1]]='ON_TIME'
  assert.equal(undoOnTimePage(undo,'teacher',d,s.marks),48);assert.equal(s.marks[ids[0]],'ABSENT');assert.equal(s.marks[ids[1]],'ON_TIME');assert.equal(s.marks[ids[2]],'UNKNOWN')
  assert.throws(()=>undoOnTimePage(undo,'other',d,s.marks),/撤销对象/)
})
test('a filled 50-person draft needs the separate real save and cannot finalize the remaining 652 people',opts,async()=>{
  const s=await setup(),d=s.state.detail;applyOnTimePage(planOnTimePage('teacher',d,s.marks),'teacher',d,s.marks)
  const p={revision:d.lesson.revision,marks:d.entries.map(e=>({studentId:e.studentId,status:s.marks[e.studentId]})),reason:'',finish:false}
  assert.equal(d.lesson.counts.unknown,702);assert.equal(rollCallProgress(d,s.marks).remaining,652)
  assert.equal(await s.resource.saveMarks(id,p),true);assert.equal(s.state.detail.lesson.counts.unknown,652);assert.equal(s.state.detail.lesson.finalized,false)
  await s.resource.select(id,'TEACHER',1);assert.ok(s.state.detail.entries.every(e=>e.status==='UNKNOWN'))
  s.f.setActor(2);await assert.rejects(s.f.adapter({url:`/api/teaching/lessons/${id}/attendance/page`,method:'put',params:{page:1,size:50,search:''},data:{...p,revision:1}}),e=>[403,404].includes(e.response.status))
})
test('the real bulk handler now persists the visible untouched candidates in one action',opts,async()=>{
  const s=await setup(),source=readFileSync(new URL('../src/views/TeachingView.vue',import.meta.url),'utf8'),fn=source.slice(source.indexOf('async function fillPageOnTime()'),source.indexOf('\nasync function undoPageFill',source.indexOf('async function fillPageOnTime()')))
  const held = s.state.detail.entries[0]
  held.deviceReviewPending = true
  const calls=[],context={busy:{value:false},markBlocked:{value:false},state:s.state,visibleRoster:{value:s.state.detail.entries.slice(0,40)},canMark:{value:true},marks:s.marks,onTimePageCandidates,pageFillScope:()=> 'teacher:page0',pageFillUndo:{value:null},instant:{chooseMany:(rows, options)=>{calls.push(rows);assert.equal(options.preserveDeviceReviews, true);return true}}},handler=runInNewContext('('+fn+')',context)
  await handler();assert.equal(calls.length,1);assert.equal(calls[0].length,39);assert.ok(calls[0].every(row=>row.status==='ON_TIME'));assert.equal(context.pageFillUndo.value.studentIds.length,39)
  assert.equal(s.marks[held.studentId], 'UNKNOWN')
  assert.equal(context.pageFillUndo.value.revision,s.state.detail.lesson.revision+1)
  assert.equal(context.pageFillUndo.value.confirmed,false)
  context.markBlocked.value=true;await handler();assert.equal(calls.length,1)
})
test('undo submits the original saved revision once and leaves the visible roster intact until confirmed',opts,async()=>{
  const {state}=await setup()
  const entry=state.detail.entries[0]
  entry.status='ON_TIME'
  const fill={scope:'teacher:page0',studentIds:[entry.studentId],revision:14,confirmed:true}
  const source=readFileSync(new URL('../src/views/TeachingView.vue',import.meta.url),'utf8')
  const start=source.indexOf('async function undoPageFill(event)')
  const fn=source.slice(start,source.indexOf('\nconst title =',start))
  const requests=[]
  const context={state,pageFillScope:()=>fill.scope,pageFillUndo:{value:fill},
    undoPageFillBlocked:{value:true},savedNotice:{value:''},
    resource:{saveMarks:async(id,payload)=>{
      requests.push({id,payload});state.writeBlocked=true;return false
    }},
  }
  const undo=runInNewContext('('+fn+')',context)
  const pointerEvent={currentTarget:{matches:()=>false}}
  await undo(pointerEvent)
  assert.equal(requests.length,0)
  context.undoPageFillBlocked.value=false
  await undo(pointerEvent)
  assert.equal(requests.length,1)
  assert.equal(requests[0].id,state.detail.lesson.id)
  assert.equal(requests[0].payload.revision,fill.revision)
  assert.equal(requests[0].payload.marks[0].status,'UNKNOWN')
  assert.equal(requests[0].payload.reason,'教师撤销本页批量登记')
  assert.equal(entry.status,'ON_TIME')
  assert.equal(context.pageFillUndo.value,null)
  assert.match(state.error,/重新核对名单/)
})
test('the point-name template compiles with five direct choices, draft staging, explicit save and undo',opts,()=>{
  const source=readFileSync(new URL('../src/views/TeachingView.vue',import.meta.url),'utf8'),{descriptor,errors}=parse(source);assert.deepEqual(errors,[]);compileScript(descriptor,{id:'instant-call'});assert.deepEqual(compileTemplate({source:descriptor.template.content,id:'instant-call',filename:'TeachingView.vue'}).errors,[])
  assert.match(source,/async function saveDraftMarks\(/);assert.match(source,/function revertStudentDraft\(/);assert.match(source,/v-for="choice in instantOptions"/);assert.match(descriptor.template.content,/保存修改/);assert.match(descriptor.template.content,/放弃修改/);assert.match(source,/instantState.blocked/)
  assert.equal((source.match(/createForegroundPoll\(\{/g)||[]).length,2) // day data polling plus a local-only deadline clock
})
