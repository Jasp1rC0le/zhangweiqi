import test from 'node:test'
import assert from 'node:assert/strict'
import {createInstantRollCall} from '../src/utils/instantRollCall.js'
const lesson='aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',ids=['bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb','cccccccc-cccc-4ccc-8ccc-cccccccccccc']
const tick=()=>new Promise(resolve=>setTimeout(resolve,0)),failure=status=>Object.assign(new Error('synthetic failure'),status?{response:{status,data:{message:'synthetic failure'}}}:{})
function setup(unknown=2){
 let owner='teacher:school:session',online=true,cleared=false,reads=0,settlements=0,transport
 const state={},writes=[],server={detail:{lesson:{id:lesson,course:'合成课程',className:'合成班',college:'合成学院',teacher:'合成教师',room:'合成教室',startsAt:'2026-11-06T08:30:00+08:00',endsAt:'2026-11-06T10:05:00+08:00',revision:0,finalized:false,cancelled:false,counts:{unknown,onTime:0,late:0,absent:0,excused:0,earlyLeave:0}},entries:ids.map((studentId,i)=>({studentId,studentNumber:'SYN-'+i,name:'合成同学'+i,status:'UNKNOWN'})),canMark:true,canRecordAbsence:true},page:0,size:50,total:2,totalPages:1,search:''}
 server.detail.plannedPeriods=4
 let shown=structuredClone(server)
 function commit(payload){assert.equal(payload.revision,server.detail.lesson.revision);const keys={UNKNOWN:'unknown',ON_TIME:'onTime',LATE:'late',ABSENT:'absent',EXCUSED:'excused',EARLY_LEAVE:'earlyLeave'};for(const mark of payload.marks){const row=server.detail.entries.find(e=>e.studentId===mark.studentId);server.detail.lesson.counts[keys[row.status]]--;server.detail.lesson.counts[keys[mark.status]]++;row.status=mark.status;row.absencePeriods=mark.absencePeriods??null}server.detail.lesson.revision++;if(payload.finish){assert.equal(server.detail.lesson.counts.unknown,0);server.detail.lesson.finalized=true}return{data:structuredClone(server)}}
 const model=createInstantRollCall({context:()=>shown?{owner,id:lesson,page:0,search:'',detail:shown.detail,roster:shown}:null,state,online:()=>online,write:async(id,payload)=>{assert.equal(id,lesson);writes.push(structuredClone(payload));return transport?transport(payload):commit(payload)},read:async()=>{reads++;return{data:structuredClone(server)}},apply:value=>{shown=value;cleared=!value},settled:()=>{settlements++}})
 return{model,state,writes,commit,transport:f=>transport=f,shown:()=>shown,server:()=>server,reads:()=>reads,settlements:()=>settlements,online:value=>online=value,cutover(){owner='another';model.reset()},cleared:()=>cleared}
}
test('one click persists a partial mark and the final unmarked student finalizes without a second action',async()=>{const f=setup();f.model.choose(ids[0],'ON_TIME');await tick();assert.deepEqual(f.writes[0].marks,[{studentId:ids[0],status:'ON_TIME'}]);assert.equal(f.state.pending,0);assert.equal(f.state.saved[ids[0]],'ON_TIME');assert.equal(f.server().detail.lesson.finalized,false);f.model.choose(ids[1],'LATE');await tick();assert.equal(f.writes[1].finish,true);assert.equal(f.server().detail.lesson.finalized,true)})
test('slow writes serialize different students at the latest revision while accepting the next choice',async()=>{const f=setup();let done;f.transport(p=>new Promise(resolve=>done=()=>resolve(f.commit(p))));f.model.choose(ids[0],'ON_TIME');f.model.choose(ids[1],'ABSENT');assert.equal(f.state.pending,2);assert.equal(f.writes.length,1);done();await tick();assert.equal(f.writes[1].revision,1);done();await tick();assert.equal(f.state.pending,0);assert.equal(f.server().detail.entries[1].status,'ABSENT')})
test('rapid corrections preserve the latest choice and duplicate taps do not create duplicate writes',async()=>{const f=setup();let done;f.transport(p=>new Promise(resolve=>done=()=>resolve(f.commit(p))));f.model.choose(ids[0],'ON_TIME');f.model.choose(ids[0],'ABSENT');f.model.choose(ids[0],'LATE');done();await tick();assert.equal(f.state.choices[ids[0]],'LATE');done();await tick();assert.equal(f.server().detail.entries[0].status,'LATE');assert.equal(f.writes.length,2);const g=setup();g.model.choose(ids[0],'ON_TIME');g.model.choose(ids[0],'ON_TIME');await tick();assert.equal(g.writes.length,1)})
test('a lost successful response is confirmed by readback without replaying the write', async () => {
  const f = setup()
  f.transport(payload => { f.commit(payload); throw failure() })
  f.model.choose(ids[0], 'ON_TIME')
  await tick()
  assert.equal(f.reads(), 1)
  assert.equal(f.writes.length, 1)
  assert.equal(f.state.pending, 0)
  assert.equal(f.state.blocked, false)
  assert.equal(f.state.lastReceipt.verifiedRead, true)
  assert.equal(f.state.saved[ids[0]], undefined)
  assert.equal(f.settlements(), 1)
})

async function timedOutCorrection() {
  const f = setup()
  let rejectWrite
  f.transport(() => new Promise((_, reject) => { rejectWrite = reject }))
  f.model.choose(ids[0], 'ON_TIME')
  f.model.choose(ids[0], 'UNKNOWN')
  rejectWrite(failure(504))
  await tick()
  assert.equal(f.state.pending, 1)
  assert.equal(f.state.blocked, true)
  assert.equal(f.state.lastReceipt, null)
  f.transport(payload => f.commit(payload))
  return f
}

test('confirming the original status after a timeout invalidates a late earlier tap', async () => {
  const f = await timedOutCorrection()
  assert.equal(await f.model.retry(), true)
  assert.equal(f.writes[1].confirmUnchanged, true)
  assert.deepEqual(f.writes[1].marks, [{ studentId: ids[0], status: 'UNKNOWN' }])
  assert.equal(f.server().detail.lesson.revision, f.writes[0].revision + 1)
  assert.throws(() => f.commit(f.writes[0]))
  assert.equal(f.shown().detail.entries[0].status, 'UNKNOWN')
})

test('when the earlier tap arrives before retry, the receipt reflects the final correction', async () => {
  const f = await timedOutCorrection()
  f.commit(f.writes[0])
  assert.equal(await f.model.retry(), true)
  assert.equal(f.writes[1].revision, 1)
  assert.equal(f.writes[1].confirmUnchanged, undefined)
  assert.equal(f.server().detail.lesson.revision, 2)
  assert.equal(f.shown().detail.entries[0].status, 'UNKNOWN')
})

test('a new student check-in at the same status as a timed-out tap is kept', async () => {
  const f = await timedOutCorrection()
  f.commit(f.writes[0])
  f.server().detail.entries[0].currentCheckIn = true
  assert.equal(await f.model.retry(), false)
  assert.equal(f.writes.length, 1)
  assert.equal(f.shown().detail.entries[0].status, 'ON_TIME')
  assert.equal(f.state.pending, 0)
})

test('readback protects a later student check-in after the first manual receipt is lost', async () => {
  const f = setup()
  let loseResponse
  f.transport(payload => new Promise((_, reject) => {
    f.commit(payload)
    loseResponse = () => reject(failure(502))
  }))
  f.model.choose(ids[0], 'LATE')
  f.model.choose(ids[1], 'ABSENT')
  f.commit({ revision: 1, marks: [{ studentId: ids[1], status: 'ON_TIME' }] })
  loseResponse()
  await tick()
  assert.equal(f.reads(), 1)
  assert.equal(f.writes.length, 1)
  assert.deepEqual(f.shown().detail.entries.map(row => row.status), ['LATE', 'ON_TIME'])
  assert.equal(f.state.pending, 0)
  assert.equal(f.state.blocked, false)
  assert.match(f.state.error, /学生记录已更新/)
  assert.equal(f.settlements(), 0)
})

test('a failed manual request shows the latest roster and keeps its unchanged choice for explicit retry', async () => {
  const f = setup()
  f.transport(() => {
    f.commit({ revision: 0, marks: [{ studentId: ids[1], status: 'ON_TIME' }] })
    throw failure(408)
  })
  f.model.choose(ids[0], 'LATE')
  await tick()
  assert.equal(f.reads(), 1)
  assert.equal(f.writes.length, 1)
  assert.deepEqual(f.shown().detail.entries.map(row => row.status), ['UNKNOWN', 'ON_TIME'])
  assert.deepEqual(f.state.choices, { [ids[0]]: 'LATE' })
  assert.equal(f.state.blocked, true)
  f.transport(payload => f.commit(payload))
  assert.equal(await f.model.retry(), true)
  assert.equal(f.writes[1].revision, 1)
  assert.deepEqual(f.writes[1].marks, [{ studentId: ids[0], status: 'LATE' }])
})

test('a review that arrives after selecting a page stays pending through readback and retry', async () => {
  const f = setup()
  f.transport(() => {
    f.server().detail.entries[0].deviceReviewPending = true
    throw failure(409)
  })
  assert.equal(f.model.chooseMany(ids.map(studentId => ({ studentId, status: 'ON_TIME' })),
    { preserveDeviceReviews: true }), true)
  await tick()
  assert.equal(f.writes.length, 1)
  assert.equal(f.writes[0].preserveDeviceReviews, true)
  assert.equal(f.state.choices[ids[0]], undefined)
  assert.equal(f.state.choices[ids[1]], 'ON_TIME')
  assert.match(f.state.error, /1 人正在核验设备/)
  f.transport(payload => f.commit(payload))
  assert.equal(await f.model.retry(), true)
  assert.deepEqual(f.writes[1].marks, [{ studentId: ids[1], status: 'ON_TIME' }])
  assert.equal(f.writes[1].finish, false)
  assert.equal(f.server().detail.entries[0].status, 'UNKNOWN')
})

test('a newer choice for the same student can be reviewed after the earlier choice is confirmed', async () => {
  const f = setup()
  let loseResponse
  f.transport(payload => new Promise((_, reject) => {
    f.commit(payload)
    loseResponse = () => reject(failure())
  }))
  f.model.choose(ids[0], 'ON_TIME')
  f.model.choose(ids[0], 'LATE')
  loseResponse()
  await tick()
  assert.equal(f.writes.length, 1)
  assert.equal(f.shown().detail.entries[0].status, 'ON_TIME')
  assert.deepEqual(f.state.choices, { [ids[0]]: 'LATE' })
  assert.equal(f.state.blocked, true)
  f.transport(payload => f.commit(payload))
  assert.equal(await f.model.retry(), true)
  assert.equal(f.writes[1].revision, 1)
  assert.equal(f.shown().detail.entries[0].status, 'LATE')
})

test('a lost final receipt can be verified after the roster closes', async () => {
  const f = setup()
  f.transport(payload => {
    f.commit(payload)
    f.server().detail.canMark = false
    throw failure(502)
  })
  f.model.chooseMany(ids.map(studentId => ({ studentId, status: 'ON_TIME' })))
  await tick()
  assert.equal(f.writes.length, 1)
  assert.equal(f.shown().detail.canMark, false)
  assert.equal(f.shown().detail.lesson.finalized, true)
  assert.equal(f.state.lastReceipt.verifiedRead, true)
  assert.equal(f.state.pending, 0)
  assert.equal(f.state.error, '')
  assert.equal(f.settlements(), 1)
})
test('partial absence uses exact hours in writes, reconciliation and corrections to full absence',async()=>{
 const f=setup()
 assert.equal(f.model.choose(ids[0],'ABSENT',4),false)
 assert.equal(f.model.choose(ids[0],'ON_TIME',1),false)
 f.model.choose(ids[0],'ABSENT',2);await tick()
 assert.equal(f.shown().detail.entries[0].absencePeriods,2)
 assert.deepEqual(f.writes[0].marks,[{studentId:ids[0],status:'ABSENT',absencePeriods:2}])
 f.transport(()=>{throw failure()})
 f.model.choose(ids[0],'ABSENT',1);await tick()
 assert.equal(f.state.blocked,true)
 assert.equal(f.shown().detail.entries[0].absencePeriods,2)
 f.transport(payload=>f.commit(payload));assert.equal(await f.model.retry(),true)
 assert.equal(f.shown().detail.entries[0].absencePeriods,1)
 f.model.choose(ids[0],'ABSENT');await tick()
 assert.equal(f.shown().detail.entries[0].absencePeriods,null)
 assert.equal(f.server().detail.lesson.counts.absent,1)
})
test('uncommitted failures stay visibly unsaved until an explicit checked retry',async()=>{const f=setup();f.transport(()=>{throw failure()});f.model.choose(ids[0],'ON_TIME');await tick();assert.equal(f.writes.length,1);assert.equal(f.state.pending,1);assert.equal(f.state.blocked,true);assert.equal(f.state.saved[ids[0]],undefined);f.transport(p=>f.commit(p));assert.equal(await f.model.retry(),true);assert.equal(f.writes.length,2)})
test('a stale write refreshes a different student’s check-in and keeps the draft for explicit retry', async () => {
  const f = setup()
  f.transport(() => {
    f.commit({ revision: 0, marks: [{ studentId: ids[1], status: 'ON_TIME' }] })
    throw failure(409)
  })
  f.model.choose(ids[0], 'LATE')
  await tick()
  assert.equal(f.reads(), 1)
  assert.equal(f.writes.length, 1)
  assert.equal(f.shown().detail.entries[1].status, 'ON_TIME')
  assert.equal(f.state.pending, 1)
  assert.equal(f.state.blocked, true)
  assert.equal(f.state.lastReceipt, null)
  f.transport(payload => f.commit(payload))
  assert.equal(await f.model.retry(), true)
  assert.deepEqual(f.writes[1].marks, [{ studentId: ids[0], status: 'LATE' }])
  assert.equal(f.writes[1].revision, 1)
  assert.equal(f.shown().detail.lesson.finalized, true)
})

test('same-student check-in replaces the conflicting draft on the first readback', async () => {
  const f = setup()
  f.transport(() => {
    f.commit({ revision: 0, marks: [{ studentId: ids[0], status: 'ON_TIME' }] })
    throw failure(409)
  })
  f.model.choose(ids[0], 'ABSENT')
  await tick()
  assert.equal(f.reads(), 1)
  assert.equal(f.shown().detail.entries[0].status, 'ON_TIME')
  assert.equal(f.state.pending, 0)
  assert.equal(f.state.blocked, false)
  assert.match(f.state.error, /记录已更新/)
  assert.equal(await f.model.retry(), false)
  assert.equal(f.writes.length, 1)
})

test('an identical concurrent check-in is confirmed from the roster without a second write', async () => {
  const f = setup()
  f.transport(payload => {
    f.commit(payload)
    throw failure(409)
  })
  f.model.choose(ids[0], 'ON_TIME')
  await tick()
  assert.equal(f.reads(), 1)
  assert.equal(f.writes.length, 1)
  assert.equal(f.state.pending, 0)
  assert.equal(f.state.blocked, false)
  assert.equal(f.state.lastReceipt.verifiedRead, true)
})

test('approved leave is immediately displayed and remains protected when the stale write is rejected', async () => {
  const f = setup()
  f.transport(() => {
    f.commit({ revision: 0, marks: [{ studentId: ids[0], status: 'EXCUSED' }] })
    f.server().detail.entries[0].leaveApproved = true
    throw failure(409)
  })
  f.model.choose(ids[0], 'ABSENT')
  await tick()
  assert.equal(f.reads(), 1)
  assert.equal(await f.model.retry(), false)
  assert.equal(f.writes.length, 1)
  assert.equal(f.shown().detail.entries[0].status, 'EXCUSED')
  assert.equal(f.state.pending, 0)
})

test('class closure refreshes the read-only roster and clears an unsendable selection', async () => {
  const f = setup()
  f.transport(() => {
    f.server().detail.canMark = false
    throw failure(409)
  })
  f.model.choose(ids[0], 'LATE')
  await tick()
  assert.equal(f.shown().detail.canMark, false)
  assert.equal(f.state.pending, 0)
  assert.match(f.state.error, /点名已关闭/)
  assert.equal(f.writes.length, 1)
})
test('an account cutover clears pending identities and ignores late receipts',async()=>{const f=setup();let done;f.transport(p=>new Promise(resolve=>done=()=>resolve(f.commit(p))));f.model.choose(ids[0],'ON_TIME');f.model.choose(ids[1],'ON_TIME');f.cutover();done();await tick();assert.deepEqual(f.state.choices,{});assert.deepEqual(f.state.saved,{});assert.equal(f.writes.length,1);assert.equal(f.shown().detail.lesson.revision,0)})
test('offline choices do not claim success and require an online read before retry',async()=>{const f=setup();f.online(false);f.model.choose(ids[0],'ON_TIME');await tick();assert.equal(f.writes.length,0);assert.match(f.state.error,/离线/);assert.equal(f.state.pending,1);assert.equal(await f.model.retry(),false);f.online(true);assert.equal(await f.model.retry(),true);assert.equal(f.reads(),1);assert.equal(f.writes.length,1)})
test('invalid receipts keep pending choices instead of displaying a false saved state',async()=>{const f=setup();f.transport(()=>({data:{}}));f.model.choose(ids[0],'ON_TIME');await tick();assert.equal(f.state.saved[ids[0]],undefined);assert.equal(f.state.pending,1);assert.equal(f.state.blocked,true)})
test('a visible completed page cannot finalize hundreds of unmarked students elsewhere',async()=>{const f=setup(702);f.model.chooseMany(ids.map(studentId=>({studentId,status:'ON_TIME'})));await tick();assert.equal(f.writes.length,1);assert.equal(f.writes[0].finish,false);assert.equal(f.server().detail.lesson.counts.unknown,700)})
test('revoked access clears the private roster and does not replay queued records',async()=>{const f=setup();f.transport(()=>{throw failure(403)});f.model.choose(ids[0],'ON_TIME');await tick();assert.equal(f.cleared(),true);assert.equal(f.state.pending,0);assert.equal(f.writes.length,1)})

test('approved leave cannot be selected individually or through bulk choices; manual leave is distinct',async()=>{
 const f=setup();Object.assign(f.shown().detail.entries[0],{status:'EXCUSED',leaveApproved:true});Object.assign(f.server().detail.entries[0],{status:'EXCUSED',leaveApproved:true});
 assert.equal(f.model.choose(ids[0],'ABSENT'),false);assert.equal(f.model.chooseMany(ids.map(studentId=>({studentId,status:'ON_TIME'}))),false);await tick();assert.equal(f.writes.length,0);
 const g=setup();g.shown().detail.entries[0].status='EXCUSED';g.server().detail.entries[0].status='EXCUSED';g.shown().detail.entries[0].leaveApproved=false;assert.equal(g.model.choose(ids[0],'ON_TIME'),true);await tick();assert.equal(g.writes.length,1);
})

test('the teacher receipt names the confirmed mark, survives a failed next write and clears on account change', async () => {
  const f = setup()
  f.model.choose(ids[0], 'ABSENT', 2)
  await tick()
  const receipt = f.state.lastReceipt
  assert.equal(receipt.label, '合成同学0 · 旷课 2 课时')
  assert.ok(Number.isFinite(receipt.at))
  f.transport(() => { throw failure() })
  f.model.choose(ids[1], 'LATE')
  await tick()
  assert.equal(f.state.blocked, true)
  assert.equal(f.state.lastReceipt, receipt)
  f.transport(payload => f.commit(payload))
  assert.equal(await f.model.retry(), true)
  assert.equal(f.state.lastReceipt.label, '合成同学1 · 迟到')
  f.cutover()
  assert.equal(f.state.lastReceipt, null)
})
