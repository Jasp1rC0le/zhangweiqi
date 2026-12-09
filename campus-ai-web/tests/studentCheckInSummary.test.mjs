import test from 'node:test'
import assert from 'node:assert/strict'
import { deviceReviewRemainingMs, sameDeviceReviewStudent, validDeviceReview } from '../src/utils/deviceReview.js'
import { recentStudentCheckIn, recordedAttendanceSummary, refreshStudentCheckInReceipt, scopedStudentCheckInSummary, studentCheckInChoiceStatus, studentCheckInTarget, validatedStudentCheckInReceipt } from '../src/utils/studentCheckInSummary.js'

const lessonId='11111111-1111-4111-8111-111111111111'
const recorded={lessonId,course:'概率论与数理统计',startsAt:'2026-11-18T02:00:00Z',status:'ON_TIME'}

test('overlapping course choices distinguish pending proof, expiry and recorded attendance', () => {
  const time = Date.parse('2026-11-18T02:00:00Z')
  const review = { status: 'UNKNOWN', deviceReviewCode: '018593', deviceReviewExpiresAt: '2026-11-18T02:00:00Z' }
  assert.equal(studentCheckInChoiceStatus({ status: 'UNKNOWN' }, time), '待签到')
  assert.equal(studentCheckInChoiceStatus(review, time - 1), '待老师核验')
  assert.equal(studentCheckInChoiceStatus(review, time), '核验码已过期')
  assert.equal(studentCheckInChoiceStatus({ status: 'UNKNOWN', deviceReviewComplete: true }, time), '设备已核验，待签到')
  assert.equal(studentCheckInChoiceStatus({ ...recorded, currentCheckIn: true }, time), '签到已保存')
  assert.equal(studentCheckInChoiceStatus({ ...recorded, currentCheckIn: false }, time), '已登记到课')
})

test('a verified browser still needs attendance for that round', () => {
  const ready = { status: 'UNKNOWN', deviceReviewComplete: true }
  assert.equal(validDeviceReview(ready, 'UNKNOWN'), true)
  assert.equal(validDeviceReview({ ...ready, status: 'ON_TIME' }, 'UNKNOWN'), false)
  assert.equal(validDeviceReview({ ...ready, deviceReviewCode: '123456' }, 'UNKNOWN'), false)
  assert.equal(validDeviceReview({ ...ready, deviceReviewComplete: 'true' }, 'UNKNOWN'), false)
  assert.throws(() => validatedStudentCheckInReceipt({ ...ready, lessonId, recorded: false }, lessonId), /回执/)
})

test('review timing is measured from the server read and supports older responses', () => {
  const time = { serverNow: '2026-11-29T01:00:00Z', expiresAt: '2026-11-29T01:00:09Z' }
  assert.equal(deviceReviewRemainingMs(time), 9000)
  assert.equal(deviceReviewRemainingMs({ ...time, expiresAt: time.serverNow }), 0)
  assert.equal(deviceReviewRemainingMs({}), Infinity)
  assert.ok(Number.isNaN(deviceReviewRemainingMs({ ...time, serverNow: 'invalid' })))
})

test('renewing a code keeps the selected learner while other learners still differ', () => {
  const learner = { id: 'old-request', studentId: 'student-a' }
  assert.equal(sameDeviceReviewStudent(learner, { ...learner, id: 'new-request' }), true)
  assert.equal(sameDeviceReviewStudent(learner, { ...learner, studentId: 'student-b' }), false)
  assert.equal(sameDeviceReviewStudent({ id: 'old-request' }, { id: 'new-request' }), false)
})

test('a classroom submission can return a device request or an attendance result for the same lesson', () => {
  const pending = { lessonId, status: 'UNKNOWN', recorded: false, currentCheckIn: false, deviceReviewCode: '018593' }
  const saved = { lessonId, status: 'ON_TIME', recorded: true, currentCheckIn: true, deviceReviewCode: null }
  const manual = { lessonId, status: 'ON_TIME', recorded: false, currentCheckIn: false }
  const excused = { lessonId, status: 'EXCUSED', recorded: false, currentCheckIn: false }
  for (const result of [pending, saved, manual, excused])
    assert.equal(validatedStudentCheckInReceipt(result, lessonId), result)

  const roundEnds = '2026-11-28T12:00:30.000Z'
  assert.equal(validatedStudentCheckInReceipt({ ...pending, deviceReviewExpiresAt: roundEnds }, lessonId, roundEnds)
    .deviceReviewExpiresAt, roundEnds)
  for (const data of [
    null, { ...pending, lessonId: '99999999-9999-4999-8999-999999999999' },
    { ...pending, deviceReviewCode: null }, { ...pending, deviceReviewCode: 123456 },
    { ...pending, deviceReviewCode: '12A456' }, { ...pending, recorded: true },
    { ...pending, currentCheckIn: true }, { ...pending, status: 'ON_TIME' },
    { ...saved, currentCheckIn: false }, { ...saved, status: 'ABSENT' }, { ...saved, recorded: 'true' },
    { ...pending, deviceReviewExpiresAt: 'unknown' }, { ...saved, deviceReviewExpiresAt: roundEnds },
    { ...pending, deviceReviewExpiresAt: '2026-11-28T12:00:31.000Z' },
  ]) assert.throws(() => validatedStudentCheckInReceipt(data, lessonId, roundEnds), /回执/)
})

test('multiple pending lessons require a choice and a closed selection never falls through to another course', () => {
  const first = { lessonId, status: 'UNKNOWN' }
  const second = { lessonId: '22222222-2222-4222-8222-222222222222', status: 'UNKNOWN' }
  const third = { lessonId: '33333333-3333-4333-8333-333333333333', status: 'ON_TIME' }
  assert.equal(studentCheckInTarget([first, second, third]), null)
  assert.equal(studentCheckInTarget([first, second], first.lessonId, true), first)
  assert.equal(studentCheckInTarget([second, third], first.lessonId), null)
  assert.equal(studentCheckInTarget([second, third], '', true), null)
  assert.equal(studentCheckInTarget([second, third]), second)
  assert.equal(studentCheckInTarget([third]), third)
})

test('teacher attendance is shown without inventing a student check-in receipt and links directly to the lesson',()=>{
  const result=recordedAttendanceSummary(recorded,null)
  assert.equal(result.title,'《概率论与数理统计》已登记到课')
  assert.equal(result.detail,'今天 10:00 的课')
  assert.equal(result.success,true)
  assert.equal(result.href,'/zhongde-attendance?view=STUDENT&self=1&lesson='+lessonId)
  assert.equal(result.label,'查看本节考勤')
})
for (const [status,label] of [['LATE','迟到'],['ABSENT','旷课'],['EXCUSED','请假'],['EARLY_LEAVE','早退']]) {
  test('current '+status+' is not presented as a successful arrival',()=>{
    const result=recordedAttendanceSummary({...recorded,status},null)
    assert.equal(result.title,'《概率论与数理统计》已记为'+label)
    assert.equal(result.success,false)
  })
}
test('the same lesson keeps its actual student self check-in receipt',()=>{
  assert.equal(recordedAttendanceSummary(recorded,{lessonId}),null)
})
test('a newer recorded course can replace a different course receipt without claiming all courses are done',()=>{
  const result=recordedAttendanceSummary(recorded,{lessonId:'22222222-2222-4222-8222-222222222222'})
  assert.equal(result.title,'《概率论与数理统计》已登记到课')
})
test('old server responses and an empty day remain compatible',()=>{
  assert.equal(recordedAttendanceSummary(null,null),null)
  assert.equal(recordedAttendanceSummary(undefined,null),null)
})
for (const patch of [{lessonId:'bad&view=ADMIN'},{startsAt:'bad'},{course:''},{status:'UNKNOWN'},{status:'invented'}]) {
  test('invalid attendance metadata is rejected: '+JSON.stringify(patch),()=>{
    assert.throws(()=>recordedAttendanceSummary({...recorded,...patch},null),/考勤记录读取不完整/)
  })
}

const confirmed = { lessonId, course: recorded.course, status: 'ON_TIME', title: '签到成功' }
const otherLessonId = '22222222-2222-4222-8222-222222222222'
const idle = { lessons: [] }
const unexpectedRead = () => assert.fail('an extra attendance read was made')

test('a superseded check-in retains its time and is labelled historical in today and date-range summaries', () => {
  const latest = {lessonId,course:recorded.course,recordedAt:recorded.startsAt,attendanceStatus:'ON_TIME',currentCheckIn:false}
  const recent = recentStudentCheckIn(latest, recorded)
  assert.equal(recent.title,'已登记到课')
  assert.equal(recent.historical,true)
  assert.equal(recent.recordedAt,latest.recordedAt)
  const query = {from:'2026-11-18',to:'2026-11-18'}
  const lesson = {...recorded, endsAt:'2026-11-18T03:40:00Z',checkedInAt:latest.recordedAt,cancelled:false,currentCheckIn:false}
  const data = {...query,serverNow:'2026-11-18T03:00:00Z',lessons:[lesson]}
  assert.match(scopedStudentCheckInSummary(data,query).title,/已登记到课/)
  assert.equal(scopedStudentCheckInSummary(data,query).detail,'10:00 曾自主签到')
  assert.throws(()=>recentStudentCheckIn({...latest,attendanceStatus:'ABSENT',currentCheckIn:true},recorded),/读取不完整/)
})

test('a range summary separates current self check-ins, registered attendance and historical receipts', () => {
  const query = {from:'2026-11-18',to:'2026-11-18'}
  const lesson = {...recorded, endsAt:'2026-11-18T03:40:00Z', cancelled:false,
    checkedInAt:recorded.startsAt, currentCheckIn:true}
  const make = (number, values) => ({...lesson, lessonId:`${number.repeat(8)}-${number.repeat(4)}-4111-8111-111111111111`, ...values})
  const data = {...query, serverNow:'2026-11-18T03:00:00Z', lessons:[
    lesson,
    make('2', {currentCheckIn:false, checkedInAt:null}),
    make('3', {currentCheckIn:false, status:'LATE'}),
    make('4', {currentCheckIn:false, checkedInAt:null, status:'UNKNOWN'}),
    make('5', {currentCheckIn:false, checkedInAt:null, status:'UNKNOWN', startsAt:'2026-11-18T03:35:00Z'}),
    make('6', {cancelled:true}),
  ]}
  const result = scopedStudentCheckInSummary(data,query)
  assert.equal(result.title,'自主签到 1 节')
  assert.equal(result.detail,'登记到课 1 节 · 待点名 1 节 · 曾自主签到 1 节')
  assert.deepEqual(result.choices.map(row=>row.resultLabel),
    ['签到已保存','已登记到课','已记迟到','仍待点名','还没到点名时间','已停课'])
  assert.equal(result.choices[2].resultDetail,'10:00 曾自主签到')
  assert.equal(result.choices[5].resultDetail,'')
})

test('an unavailable selected lesson asks for another choice even if only one result remains', () => {
  const query = {from:'2026-11-18',to:'2026-11-18'}
  const lesson = {...recorded, endsAt:'2026-11-18T03:40:00Z', cancelled:false, checkedInAt:null, currentCheckIn:false}
  const data = {...query, serverNow:'2026-11-18T03:00:00Z', lessons:[lesson]}
  const result = scopedStudentCheckInSummary(data,query,otherLessonId)
  assert.equal(result.title,'所选课次已无法核对')
  assert.equal(result.href,undefined)
  assert.equal(result.choices[0].id,lessonId)
})

test('refreshing a confirmed current lesson keeps that receipt once a new lesson is open', () => {
  const period = { from: '2026-11-18', to: '2026-11-18', current: true }
  const first = {
    ...recorded, endsAt: '2026-11-18T03:40:00Z', cancelled: false, currentCheckIn: true,
    checkedInAt: '2026-11-18T02:01:00Z',
  }
  const next = {
    ...first, lessonId: otherLessonId, course: '另一门课', startsAt: '2026-11-18T03:40:00Z',
    endsAt: '2026-11-18T04:30:00Z', status: 'UNKNOWN', currentCheckIn: false, checkedInAt: null,
  }
  const reply = { ...period, serverNow: '2026-11-18T03:41:00Z', lessons: [first, next] }
  const pinned = scopedStudentCheckInSummary(reply, period, lessonId)
  assert.deepEqual(pinned.receiptTarget, { lessonId, courseName: first.course, date: '2026-11-18' })
  assert.equal(pinned.detail, '10:01 自主签到')
  assert.equal(scopedStudentCheckInSummary(reply, period).lessonId, otherLessonId)
  const removed = scopedStudentCheckInSummary({ ...reply, lessons: [next] }, period, lessonId)
  assert.equal(removed.title, '所选课次已无法核对')
  assert.equal(removed.receiptTarget, undefined)
})

test('a verified change of origin updates a live success even when attendance is still ON_TIME', async () => {
  const revised = {...confirmed,currentCheckIn:false}
  const refreshed = await refreshStudentCheckInReceipt(confirmed,{lessons:[revised]},unexpectedRead)
  assert.equal(refreshed.title,'已登记到课')
  assert.equal(refreshed.corrected,true)
  const replaced = await refreshStudentCheckInReceipt(refreshed,idle,async()=>({...revised,currentCheckIn:true}),{quiet:false})
  assert.equal(replaced.title,'签到已保存')
})

test('an open round replaces stale success and a correction to pending never creates a new check-in', async () => {
  const live = status => ({ lessons: [{ ...confirmed, status }] })
  const saved = await refreshStudentCheckInReceipt(confirmed, live('ON_TIME'), unexpectedRead)
  assert.equal(saved.title, '签到成功')
  assert.equal(saved.corrected, false)
  const changed = await refreshStudentCheckInReceipt(saved, live('ABSENT'), unexpectedRead)
  assert.equal(changed.title, '已记旷课')
  assert.equal(changed.corrected, true)
  const pending = await refreshStudentCheckInReceipt(changed, live('UNKNOWN'), unexpectedRead)
  assert.equal(pending.status, 'UNKNOWN')
  assert.equal(pending.title, '当前待点名')
})

test('a closed receipt reads only its own lesson, bounds background reads and supports explicit refresh', async () => {
  let reads = 0
  const otherRound = { lessons: [{ ...confirmed, lessonId: otherLessonId, status: 'ABSENT' }] }
  const own = async id => {
    assert.equal(id, lessonId)
    reads++
    return { ...confirmed, status: 'LATE' }
  }
  const closed = await refreshStudentCheckInReceipt(confirmed, otherRound, own, { quiet: true, now: 1000 })
  assert.equal(closed.title, '已记迟到')
  assert.equal(closed.checkAfter, 61000)
  assert.equal(await refreshStudentCheckInReceipt(closed, idle, unexpectedRead, { quiet: true, now: 60999 }), closed)
  await refreshStudentCheckInReceipt(closed, idle, own, { quiet: false, now: 2000 })
  await refreshStudentCheckInReceipt(closed, idle, own, { quiet: true, now: 61000 })
  assert.equal(reads, 3)
})

test('unavailable records and revoked access clear receipts while transient failures never invent a result', async () => {
  const blocked = { deviceBlocked: true, lessons: [{ ...confirmed, status: 'ABSENT' }] }
  const own = await refreshStudentCheckInReceipt(confirmed, blocked, async id => {
    assert.equal(id, lessonId)
    return { ...confirmed, status: 'LATE' }
  })
  assert.equal(own.title, '已记迟到')
  assert.equal(await refreshStudentCheckInReceipt(confirmed, idle, async () => null), null)
  const fail = status => () => { throw Object.assign(new Error('read failed'), { response: { status } }) }
  for (const status of [403, 404]) assert.equal(await refreshStudentCheckInReceipt(confirmed, idle, fail(status)), null)
  for (const status of [401, 503]) await assert.rejects(refreshStudentCheckInReceipt(confirmed, idle, fail(status)), /read failed/)
  for (const patch of [{ lessonId: otherLessonId }, { status: 'invalid' }]) {
    await assert.rejects(refreshStudentCheckInReceipt(confirmed, idle, async () => ({ ...confirmed, ...patch })), /读取不完整/)
  }
  assert.equal(confirmed.title, '签到成功')
})

test('an idle student sees teacher-marked attendance even without a self check-in, and a historical self check-in keeps its own time', () => {
  const manual = recentStudentCheckIn(null, { ...recorded, status: 'ABSENT' })
  assert.equal(manual.success, false)
  assert.match(manual.title, /已记为旷课/)
  assert.equal(manual.recordedAt, undefined)
  assert.equal(recentStudentCheckIn(null, null), null)
  const saved = recentStudentCheckIn({
    lessonId, course: recorded.course, recordedAt: recorded.startsAt, attendanceStatus: 'LATE',
  }, recorded)
  assert.equal(saved.success, false)
  assert.equal(saved.title, '当前考勤为迟到')
  assert.equal(saved.recordedAt, recorded.startsAt)
  assert.equal(saved.href, '/zhongde-attendance?view=STUDENT&self=1&lesson=' + lessonId)
  assert.throws(() => recentStudentCheckIn(undefined, recorded), /签到回执读取不完整/)
})

test('today’s most recent marked lesson and a different personal check-in both link to their own records', () => {
  const latest = { lessonId, course: '前一节课程', recordedAt: recorded.startsAt, attendanceStatus: 'LATE' }
  const nextCourse = { ...recorded, lessonId: otherLessonId, course: '后一节课程', status: 'ABSENT' }
  const result = recentStudentCheckIn(latest, nextCourse)
  assert.equal(result.title, '《后一节课程》已记为旷课')
  assert.equal(result.href, '/zhongde-attendance?view=STUDENT&self=1&lesson=' + otherLessonId)
  assert.equal(result.selfCheckIn.course, '前一节课程')
  assert.equal(result.selfCheckIn.status, 'LATE')
  assert.equal(result.selfCheckIn.href, '/zhongde-attendance?view=STUDENT&self=1&lesson=' + lessonId)
  assert.equal(result.selfCheckIn.recordedAt, latest.recordedAt)
  assert.equal(recentStudentCheckIn(latest, recorded).selfCheckIn, undefined)
  assert.equal(recentStudentCheckIn(latest, null).href, result.selfCheckIn.href)
})
