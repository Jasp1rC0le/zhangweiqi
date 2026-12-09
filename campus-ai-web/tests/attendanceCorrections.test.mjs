import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse,compileScript,compileStyle,compileTemplate } from '@vue/compiler-sfc'
import { MORE_ATTENDANCE,canSelectAttendanceStatus,createTeachingResource } from '../src/utils/teaching.js'
import { createCorrectionResource,validateCorrectionPage,validateAttention } from '../src/utils/attendanceCorrections.js'
const lesson='11111111-1111-4111-8111-111111111111',requestId='22222222-2222-4222-8222-222222222222',studentId='33333333-3333-4333-8333-333333333333'
const sample=()=>({id:requestId,lessonId:lesson,studentId,studentName:'合成学生',studentNumber:'SYN-1',oldStatus:'ABSENT',requestedStatus:'LATE',reason:'合成核对原因',status:'PENDING',response:'',createdAt:'2026-11-03T02:00:00Z',reviewedAt:null})
const page=()=>({items:[sample()],page:0,size:20,total:1,totalPages:1,lessonRevision:3,pendingTotal:1})
const input=()=>({requestId,lessonRevision:3,requestedStatus:'LATE',reason:'合成核对原因'})
function deferred(){let resolve,reject;const promise=new Promise((a,b)=>{resolve=a;reject=b});return{promise,resolve,reject}}
function fixture(overrides={}){
  let key='owner:STUDENT:lesson';const state={data:null,loading:false,saving:false,error:'',notice:'',uncertain:null},calls=[]
  const resource=createCorrectionResource({scope:()=>key,state,readPage:async()=>({data:page()}),readReceipt:async()=>({data:sample()}),request:async(...args)=>{calls.push(args);return{data:sample()}},review:async()=>({data:sample()}),...overrides})
  return{state,resource,calls,scope:value=>{key=value}}
}
test('extra choices preserve compact primary choices and obey authoritative timing permissions',()=>{
  assert.deepEqual(MORE_ATTENDANCE.map(x=>x.value),['LATE'])
  const before={canMark:true,canRecordAbsence:false};assert.equal(canSelectAttendanceStatus(before,'EXCUSED'),true);assert.equal(canSelectAttendanceStatus(before,'LATE'),false)
  for(const status of ['ON_TIME','LATE','ABSENT','EARLY_LEAVE','EXCUSED']){assert.equal(canSelectAttendanceStatus({canMark:true,canRecordAbsence:true},status),true);assert.equal(canSelectAttendanceStatus({canMark:false,canRecordAbsence:true},status),false)}
  for(const status of ['UNKNOWN','ADMIN',null])assert.equal(canSelectAttendanceStatus({canMark:true,canRecordAbsence:true},status),false)
})
test('list validation rejects foreign lesson rows, duplicate records and incomplete counters',()=>{
  assert.equal(validateCorrectionPage(page(),lesson,0).total,1)
  for(const bad of [{...page(),pendingTotal:2},{...page(),size:50},{...page(),items:[]},{...page(),items:[{...sample(),lessonId:studentId}]},{...page(),items:[{...sample(),status:'APPROVED'}]}])assert.throws(()=>validateCorrectionPage(bad,lesson,0))
})
test('request is explicit, single flight and successful only after exact receipt readback',async()=>{
  const pending=deferred(),f=fixture({readReceipt:()=>pending.promise})
  await f.resource.load(lesson,'STUDENT');const task=f.resource.write('request',lesson,'STUDENT',input())
  await Promise.resolve();assert.equal(await f.resource.write('request',lesson,'STUDENT',input()),false);assert.equal(f.calls.length,1);assert.equal(f.state.notice,'');assert.equal(f.state.saving,true)
  pending.resolve({data:sample()});assert.equal(await task,true);assert.match(f.state.notice,/已提交/);assert.equal(f.state.uncertain,null)
})
test('network uncertainty never resends and reconciles only the original request identifier',async()=>{
  let posts=0,receipts=0
  const f=fixture({request:async()=>{posts++;throw new Error('network')},readReceipt:async(id,request)=>{assert.equal(id,lesson);assert.equal(request,requestId);receipts++;return{data:sample()}}})
  assert.equal(await f.resource.write('request',lesson,'STUDENT',input()),false);assert.equal(posts,1);assert.ok(f.state.uncertain)
  assert.equal(await f.resource.write('request',lesson,'STUDENT',input()),false);assert.equal(await f.resource.load(lesson,'STUDENT'),false);assert.equal(posts,1)
  assert.equal(await f.resource.reconcile(),true);assert.equal(receipts,1);assert.equal(posts,1);assert.equal(f.state.uncertain,null)
})
test('rejected or unacknowledged reviews reconcile without pretending approval or rewriting results',async()=>{
  for(const result of [sample(),{...sample(),status:'REJECTED',response:'他人已核实',reviewedAt:'2026-11-03T02:10:00Z'}]){
    const f=fixture({review:async()=>{throw new Error('network')},readReceipt:async()=>({data:result})})
    await f.resource.write('review',lesson,'TEACHER',{lessonRevision:3,approved:true,response:'本人核实'},requestId)
    assert.equal(await f.resource.reconcile(),false);assert.equal(f.state.uncertain,null);assert.equal(f.state.notice,'');assert.match(f.state.error,/尚未处理|其他操作/)
  }
})
test('validation failure and permission errors do not clear drafts or report success',async()=>{
  const f=fixture({request:async()=>{throw{response:{status:409,data:{message:'版本已变化'}}}}})
  assert.equal(await f.resource.write('request',lesson,'STUDENT',input()),false);assert.match(f.state.error,/版本/);assert.equal(f.state.uncertain,null);assert.equal(f.state.notice,'')
  const mismatched=fixture({readReceipt:async()=>({data:{...sample(),id:studentId}})})
  assert.equal(await mismatched.resource.write('request',lesson,'STUDENT',input()),false);assert.ok(mismatched.state.uncertain);assert.equal(mismatched.state.notice,'')
})
test('scope switch and disposal discard delayed reads and writes from another account',async()=>{
  for(const kind of ['read','write']){
    const pending=deferred(),f=fixture(kind==='read'?{readPage:()=>pending.promise}:{request:()=>pending.promise})
    const task=kind==='read'?f.resource.load(lesson,'STUDENT'):f.resource.write('request',lesson,'STUDENT',input())
    f.scope('other-owner');f.resource.reset();pending.resolve({data:kind==='read'?page():sample()});assert.equal(await task,false);assert.equal(f.state.data,null);assert.equal(f.state.notice,'');assert.equal(f.state.saving,false)
    f.resource.dispose();assert.equal(await f.resource.load(lesson,'STUDENT'),false)
  }
})
test('attention validation preserves server scope totals instead of summing a visible sample',()=>{
  const row={id:lesson,course:'合成课',className:'合成班',college:'合成院',teacher:'合成教师',room:'合成教室',startsAt:'2026-11-03T00:30:00Z',endsAt:'2026-11-03T02:05:00Z',revision:0,finalized:false,cancelled:false,counts:{unknown:1,onTime:0,late:0,absent:0,excused:0,earlyLeave:0}}
  const data={items:[{lesson:row,pendingRequests:1,overdue:true}],page:0,size:20,total:1,totalPages:1,overdueLessons:1,pendingRequests:1,from:'2026-10-28',to:'2026-11-03'}
  assert.equal(validateAttention(data,0,data.from,data.to).pendingRequests,1)
  for(const bad of [{...data,overdueLessons:2},{...data,items:[]},{...data,items:[{...data.items[0],lesson:{...row,cancelled:true}}]}])assert.throws(()=>validateAttention(bad,0,data.from,data.to))
})
test('new controls compile with native choices, narrow-screen layout and no persistent private storage',()=>{
  for(const name of ['AttendanceCorrectionsPanel','AttendanceAttentionPanel']){
    const filename=`src/components/${name}.vue`,source=readFileSync(new URL(`../${filename}`,import.meta.url),'utf8'),{descriptor,errors}=parse(source)
    assert.deepEqual(errors,[]);compileScript(descriptor,{id:name});assert.deepEqual(compileTemplate({source:descriptor.template.content,filename,id:name}).errors,[])
    for(const style of descriptor.styles)assert.deepEqual(compileStyle({source:style.content,filename,id:name,scoped:true}).errors,[])
    assert.match(source,/min-height:44px/);assert.match(source,/prefers-reduced-motion/);assert.doesNotMatch(source,/localStorage|sessionStorage|v-html|window\.open|speech|modelClient/)
  }
})

function refreshFixture(overrides={}){
  const counts={unknown:0,onTime:0,late:1,absent:0,excused:0,earlyLeave:0}
  const next={id:lesson,course:'合成课',className:'合成班',college:'合成院',teacher:'合成教师',room:'合成教室',startsAt:'2026-11-03T00:30:00Z',endsAt:'2026-11-03T02:05:00Z',revision:4,finalized:true,cancelled:false,counts}
  const detail={lesson:{...next,revision:3},entries:[{studentId,name:'合成学生',studentNumber:'SYN-1',status:'ABSENT'}],canMark:true,canRecordAbsence:true}
  const query={view:'TEACHER',from:'2026-11-03',to:'2026-11-03',page:0,search:''}
  const freshDetail={...detail,lesson:next,entries:[{...detail.entries[0],status:'LATE'}]}
  const state={detail,rosterPage:{detail,page:0,size:50,total:1,totalPages:1,search:''},lessons:[detail.lesson],lessonQuery:query,loading:false,saving:false,writeBlocked:false}
  let owner='scope',nullAssignments=0,visibleDetail=detail
  Object.defineProperty(state,'detail',{get:()=>visibleDetail,set:value=>{if(value===null)nullAssignments++;visibleDetail=value},configurable:true})
  const resource=createTeachingResource({owner:()=>owner,state,readDetailPage:async()=>({data:{detail:freshDetail,page:0,size:50,total:1,totalPages:1,search:''}}),readLessonsPage:async()=>({data:{items:[next],page:0,size:50,total:1,totalPages:1,summary:{counts,absentStudents:0},planned:1,today:1,conflicts:0,conflictIds:[]}}),...overrides})
  return{state,resource,nullAssignments:()=>nullAssignments,scope:value=>{owner=value}}
}
test('correction refresh updates complete aggregates without unmounting the current detail',async()=>{
  const f=refreshFixture();assert.equal(await f.resource.refreshAfterCorrection(lesson,'TEACHER'),true)
  assert.equal(f.nullAssignments(),0);assert.equal(f.state.detail.entries[0].status,'LATE');assert.equal(f.state.lessonPage.summary.counts.absent,0);assert.equal(f.state.summaryStale,false)
})
test('refresh closes private detail on authorization failure and ignores late cross-account completion',async()=>{
  const denied=refreshFixture({readDetailPage:async()=>{throw{response:{status:403,data:{message:'授权已撤销'}}}}})
  assert.equal(await denied.resource.refreshAfterCorrection(lesson,'TEACHER'),false);assert.equal(denied.nullAssignments(),1);assert.equal(denied.state.summaryStale,true)
  const pending=deferred(),f=refreshFixture({readDetailPage:()=>pending.promise}),task=f.resource.refreshAfterCorrection(lesson,'TEACHER')
  f.scope('other');f.resource.reset();pending.resolve({data:{}});assert.equal(await task,false);assert.equal(f.state.lessonPage,null)
})

test('rate-limited receipt retry never resubmits the leave request', async () => {
  let reads=0
  const f=fixture({readReceipt:async()=>{
    if(++reads===1)throw {response:{status:429,headers:{'retry-after':'1'}}}
    return {data:sample()}
  }})
  assert.equal(await f.resource.write('request',lesson,'STUDENT',input()),true)
  assert.equal(f.calls.length,1)
  assert.equal(reads,2)
  assert.equal(f.state.uncertain,null)
})

test('rate-limited leave form data is reread once for the current owner', async () => {
  let reads = 0
  const f = fixture({readPage: async () => {
    if (++reads === 1) throw {response: {status: 429, headers: {'retry-after': '1'}}}
    return {data: page()}
  }})
  assert.equal(await f.resource.load(lesson, 'STUDENT'), true)
  assert.equal(f.state.data.total, 1)
  assert.equal(reads, 2)
  assert.equal(f.calls.length, 0)
})
