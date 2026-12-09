import test from 'node:test'
import assert from 'node:assert/strict'
import { containsAcademicCredential, containsCheckInCredential, resolveAttendanceExportPreset, resolveChatTeachingCommand } from '../src/utils/chatTeachingCommands.js'
import { classCheckInUrl, matchingCheckInCourses } from '../src/utils/checkInLink.js'

const ask = text => resolveChatTeachingCommand(text, { today:'2026-11-04' })

test('classroom check-in commands open the desk, request teacher entry or check the current account’s result', () => {
  for (const question of ['我要签到', '帮我打开课堂签到', '扫码签到', '进入签到页面']) {
    assert.deepEqual(ask(question), { workflow: 'CLASS_CHECK_IN', action: 'OPEN' }, question)
  }
  assert.deepEqual(ask('发起课堂签到'), { workflow: 'CLASS_CHECK_IN', action: 'START' })
  for (const [question, method] of [['帮我发起扫码签到','QR'], ['开始位置签到','LOCATION'], ['开始手势签到','PATTERN'], ['请帮我发起密码签到','PASSWORD']]) {
    assert.deepEqual(ask(question), { workflow: 'CLASS_CHECK_IN', action: 'START', method }, question)
  }
  const lesson = '90a7a28c-941e-4725-8a7c-721cbc4f7400'
  assert.equal(classCheckInUrl(lesson, 'LOCATION'), '/class-check-in?lesson=' + lesson + '&method=LOCATION')
  assert.equal(classCheckInUrl(lesson, 'OTHER'), '/class-check-in?lesson=' + lesson)
  assert.equal(classCheckInUrl('', 'LOCATION'), '/class-check-in')
  for (const question of ['我刚才签上了吗？', '签到成功了吗', '查下我的签到结果']) {
    assert.deepEqual(ask(question), { workflow: 'CLASS_CHECK_IN', action: 'STATUS' }, question)
  }
  for (const question of ['老师怎么开启扫码签到', '别人有没有签到', '本学期谁没签到', '查我的签到记录', '不要签到', '不要发起签到', '帮我做扫码签到小程序']) {
    assert.equal(ask(question), null, question)
  }
})

test('personal check-in questions retain the requested day, course and current lesson scope', () => {
  const cases = [
    ['昨天签上了吗', '2026-11-03', '2026-11-03', '', false],
    ['我昨天《计算机原理》签到成功了吗', '2026-11-03', '2026-11-03', '计算机原理', false],
    ['帮我查昨天计算机原理课签上了吗', '2026-11-03', '2026-11-03', '计算机原理', false],
    ['我11月4日至11月6日《计算机原理》签到结果', '2026-11-04', '2026-11-06', '计算机原理', false],
    ['看下我今天有没有签到', '2026-11-04', '2026-11-04', '', false],
    ['我这节课签了没', '2026-11-04', '2026-11-04', '', true],
  ]
  for (const [question, from, to, courseName, current] of cases) {
    assert.deepEqual(ask(question), {
      workflow: 'CLASS_CHECK_IN', action: 'STATUS', personalReceipt: { from, to, current, courseName },
    }, question)
  }
  assert.ok(ask('我这节课昨天签到成功了没').clarification)
  for (const question of ['我们班昨天谁没签到吗', '我教的《计算机原理》签到结果', '我教的计算机原理签到结果', '帮我查其他同学签到成功了吗'])
    assert.equal(ask(question)?.personalReceipt, undefined, question)
})

test('personal receipt follow-ups carry the resolved course and recheck the same lesson only when the scope is unchanged', () => {
  const lessonId = '90a7a28c-941e-4725-8a7c-721cbc4f7400'
  const previousPersonalCheckIn = {
    from: '2026-11-04', to: '2026-11-04', current: true, courseName: '计算机',
    selected: { date: '2026-11-04', courseName: '计算机原理', lessonId },
  }
  const follow = question => resolveChatTeachingCommand(question, { today: '2026-11-05', previousPersonalCheckIn })
  const checkReceipt = (question, from, to, courseName, expectedLessonId) => {
    assert.deepEqual(follow(question), {
      workflow: 'CLASS_CHECK_IN', action: 'STATUS',
      ...(expectedLessonId ? { lessonId: expectedLessonId } : {}),
      personalReceipt: { from, to, current: false, courseName },
    }, question)
  }
  checkReceipt('那昨天呢？', '2026-11-04', '2026-11-04', '计算机原理')
  checkReceipt('昨天', '2026-11-04', '2026-11-04', '计算机原理')
  checkReceipt('那上周呢', '2026-10-26', '2026-11-01', '计算机原理')
  checkReceipt('那昨天签到成功了没', '2026-11-04', '2026-11-04', '计算机原理')
  checkReceipt('那《操作系统》呢', '2026-11-04', '2026-11-04', '操作系统')
  checkReceipt('那十一月二号《操作系统》呢', '2026-11-02', '2026-11-02', '操作系统')
  checkReceipt('那几点签的', '2026-11-04', '2026-11-04', '计算机原理', lessonId)
  checkReceipt('再核对一下这节课', '2026-11-04', '2026-11-04', '计算机原理', lessonId)
  assert.match(follow('那上学期呢').clarification, /最多31天/)
  assert.match(follow('那今天、昨天呢').clarification, /哪一天/)
  for (const question of ['那图书馆呢', '那室友昨天呢', '那昨天有什么课', '那谁没签到', '那晚点名呢',
    '那《操作系统》《计算机原理》呢', '那《操作系统》正文呢']) assert.equal(follow(question), null, question)
  assert.equal(ask('那昨天呢'), null)
  assert.deepEqual(follow('我昨天签上了没'), {
    workflow: 'CLASS_CHECK_IN', action: 'STATUS',
    personalReceipt: { from: '2026-11-04', to: '2026-11-04', current: false, courseName: '' },
  })
  assert.equal(ask('那几点签的'), null)
})

test('current sign-in availability is distinct from saved attendance and keeps an explicit course', () => {
  const availability = { workflow: 'CLASS_CHECK_IN', action: 'AVAILABILITY' }
  for (const question of [
    '我现在能签到吗？', '这节课还能签到吗？', '我现在还需要签到吗？', '我要不要签到？',
    '老师发起签到了吗？', '老师这节课开始签到了吗？',
    '现在有没有可以签到的课？', '那还能签到吗？', '签到还开着吗？',
  ]) assert.deepEqual(ask(question), availability, question)

  for (const question of ['《计算机原理》现在还能签到吗？', '我现在计算机原理课还能签到吗？']) {
    assert.deepEqual(ask(question), { ...availability, courseName: '计算机原理' }, question)
  }
  for (const question of ['我现在签上了吗？', '我这会儿签到成功了吗？'])
    assert.deepEqual(ask(question), { workflow: 'CLASS_CHECK_IN', action: 'STATUS' }, question)

  assert.ok(ask('昨天《计算机原理》还能签到吗？').clarification)
  assert.ok(ask('明天还能签到吗？').clarification)
  for (const question of ['老师怎么发起签到', '怎么签到', '别人还能签到吗',
    '我们班还有多少同学没签到', '我教的计算机原理还能签到吗', '我《课程甲》《课程乙》还能签到吗'])
    assert.notEqual(ask(question)?.action, 'AVAILABILITY', question)
})

test('classroom progress retains a confirmed lesson for follow-ups and leaves broader attendance questions to the planner', () => {
  for (const question of ['这轮签了几个', '查看本轮签到进度', '这轮有几个人签到']) {
    assert.deepEqual(ask(question), { workflow: 'CLASS_CHECK_IN', action: 'STATUS', focus: 'CURRENT' }, question)
  }
  const lessonId = '90a7a28c-941e-4725-8a7c-721cbc4f7400'
  const previousCheckIn = { lessonId, focus: 'CURRENT' }
  for (const [question, focus] of [['上一轮呢', 'PREVIOUS'], ['那还有谁', 'PENDING'], ['那还有谁没点名','PENDING']]) {
    assert.deepEqual(resolveChatTeachingCommand(question, { previousCheckIn }),
      { workflow: 'CLASS_CHECK_IN', action: 'STATUS', focus, lessonId })
  }
  for (const question of ['昨天这轮签到人数', '《计算机原理》和《操作系统》这轮签了几个', '这学期有多少人旷课', '上一轮呢']) {
    assert.notEqual(ask(question)?.focus, 'CURRENT', question)
    assert.notEqual(ask(question)?.focus, 'PREVIOUS', question)
  }
  assert.equal(resolveChatTeachingCommand('那还有谁没点名', { previousAttendance: { query: { view: 'TEACHER' } } })?.focus, undefined)
})

test('a named check-in question replaces the previous lesson, and repeated titles stay selectable', () => {
  const previousCheckIn = { lessonId: '90a7a28c-941e-4725-8a7c-721cbc4f7400', focus: 'CURRENT' }
  assert.deepEqual(resolveChatTeachingCommand('那《计算机原理》上一轮呢', { previousCheckIn }),
    { workflow: 'CLASS_CHECK_IN', action: 'STATUS', focus: 'PREVIOUS', courseName: '计算机原理' })
  const lessons = [
    { id:'one', course:'计算机原理' }, { id:'two', course:'计算机原理' },
    { id:'three', course:'计算机原理实验' }, { id:'four', course:'Python 程序设计' },
  ]
  assert.deepEqual(matchingCheckInCourses(lessons, '计算机原理').map(lesson => lesson.id), ['one','two'])
  assert.deepEqual(matchingCheckInCourses(lessons, '计算机').map(lesson => lesson.id), ['one','two','three'])
  assert.equal(matchingCheckInCourses(lessons, 'Ｐｙｔｈｏｎ程序设计')[0].id, 'four')
  assert.deepEqual(matchingCheckInCourses(lessons, '微积分'), [])
})

test('pasted classroom proof goes to the desk and ordinary numbers remain usable in chat', () => {
  const id = '90a7a28c-941e-4725-8a7c-721cbc4f7400'
  assert.equal(containsCheckInCredential('老师的签到密码：１２３４５６'), true)
  assert.equal(containsCheckInCredential('https://campthink.cn/class-check-in#checkin=' + id + '.' + id + '.' + 'a'.repeat(43)), true)
  for (const question of ['签到密码在哪里看', '密码签到怎么弄', '我的订单号是 123456', '签到密码有6位么']) {
    assert.equal(containsCheckInCredential(question), false, question)
  }
})

test('a roll call request preserves the date and course and separates bulk confirmation', () => {
  assert.deepEqual(ask('点名'), {
    workflow:'ROLL_CALL_INLINE',from:'2026-11-04',to:'2026-11-04',search:'',bulk:false,clarification:'',
  })
  assert.deepEqual(ask('给《概率论》明天点名'), {
    workflow:'ROLL_CALL_INLINE',from:'2026-11-05',to:'2026-11-05',search:'概率论',bulk:false,clarification:'',
  })
  assert.equal(ask('把本节课剩余学生都标记为按时').bulk,true)
})

test('leave management separates withdrawal, cancellation and review', () => {
  for (const [question, action, view, kind, state] of [
    ['我要撤回请假','WITHDRAW','STUDENT','LEAVE','PENDING'],
    ['取消已经批准的请假','CANCEL','STUDENT','LEAVE','APPROVED'],
    ['撤回销假申请','WITHDRAW_CANCEL','STUDENT','LEAVE_CANCEL','PENDING'],
    ['批准合成甲的销假','REVIEW','COUNSELOR','LEAVE_CANCEL','PENDING'],
    ['查看销假申请','READ','STUDENT','LEAVE_CANCEL','ALL'],
  ]) {
    const resolved = ask(question)
    assert.deepEqual([resolved.action,resolved.view,resolved.kind,resolved.state],[action,view,kind,state])
  }
  assert.equal(ask('批准合成甲的销假').search,'合成甲')
})

test('attendance exports narrow to an authorized and unambiguous catalog match', () => {
  const catalog = {
    currentSemester:'2026-2027学年第1学期',
    semesters:[{name:'2026-2027学年第1学期'},{name:'2025-2026学年第2学期'}],
    classes:[{name:'合成甲班',id:'class-a'}],
    courses:[
      {name:'概率论',id:'course-a',semester:'2026-2027学年第1学期'},
      {name:'概率论',id:'course-b',semester:'2025-2026学年第2学期'},
    ],
  }
  const term = ask('导出本学期《概率论》考勤 Excel')
  assert.deepEqual(resolveAttendanceExportPreset(term,catalog), {
    semester:'2026-2027学年第1学期',courseId:'course-a',classId:'',missing:[],
  })
  assert.deepEqual(resolveAttendanceExportPreset(ask('导出本周《概率论》考勤'),catalog).missing,['课程'])
  assert.deepEqual(resolveAttendanceExportPreset(ask('导出《合成乙班》考勤'),catalog).missing,['班级'])
  const counselor = ask('导出我带的班的考勤')
  assert.equal(counselor.view,'COUNSELOR')
  assert.equal(counselor.courseName,'')
  assert.equal(ask('导出本周考勤').from,'2026-11-02')
})

test('ordinary questions do not open workflows and credential text stays out of chat', () => {
  for (const question of ['怎么销假','学生怎么撤回请假','我今天有几个人请假','老师为什么没点名','别点名','查点名记录']) {
    assert.equal(ask(question),null,question)
  }
  assert.equal(ask('关联学籍').workflow,'ACADEMIC_VERIFY')
  assert.equal(ask('帮我同步教务课表').workflow,'ACADEMIC_SYNC')
  assert.equal(containsAcademicCredential('同步教务课表，教务密码：fake-only-0911'),true)
  assert.equal(containsAcademicCredential('登录密码 example-0911'),true)
  assert.equal(containsAcademicCredential('教务密码忘了怎么办'),false)
  assert.equal(containsAcademicCredential('我的登录密码是多少？'),false)
  assert.equal(containsAcademicCredential('教务密码是啥？'),false)
  assert.equal(containsAcademicCredential('登录密码是 example-0911'),true)
})
