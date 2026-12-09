import test from 'node:test'
import assert from 'node:assert/strict'
import {attendanceQuestion,managedDataQuestion,attendanceReviewQuestion,leaveApplicationQuestion,previousAttendanceQuestion} from '../src/utils/attendanceQuestion.js'
const options={today:'2026-11-06'}
test('students and leaders route attendance reads to the authorized endpoint',()=>{
 for(const text of ['我的考勤记录','本周我负责学院谁缺勤最多','按教师整理本周考勤','全班有哪些学生迟到','今天获批请假的学生有哪些']){const q=attendanceQuestion(text,options);assert.ok(q,text);assert.equal(q.clarification,'')}
 assert.equal(attendanceQuestion('上周缺勤趋势',options).from,'2026-10-26')
})
test('followups keep current query scope/date but do not revive another account or old topic',()=>{
 const context={from:'2026-10-26',to:'2026-11-01',query:{view:'SECRETARY',className:'一班'}}
 const msgs=[{role:'assistant',localAttendance:true,attendanceOwner:'a',attendanceContext:context}]
 const previous=previousAttendanceQuestion(msgs,'a');assert.deepEqual(attendanceQuestion('那哪些学生呢',{...options,previous}).previous,context.query)
 assert.equal(attendanceQuestion('按班级整理',{...options,previous}).from,'2026-10-26')
 assert.equal(previousAttendanceQuestion(msgs,'b'),null)
 assert.equal(previousAttendanceQuestion([...msgs,{role:'assistant',content:'其他话题'}],'a'),null)
})
test('writes, policy questions and unsupported date spans are never silently recast as current attendance',()=>{
 for(const text of ['帮我请假','批准张三的请假','把他改为缺勤','修改考勤','考勤制度是什么','考勤接口代码'])assert.equal(attendanceQuestion(text,options),null)
 assert.equal(attendanceQuestion('这学期的考勤',options).semester,'CURRENT')
 assert.equal(attendanceQuestion('最近100天出勤情况',options).from,'2026-07-30')
 assert.ok(attendanceQuestion('最近999天出勤情况',options).clarification)
})

test('classified leave and request approval status are reads, while approval commands remain business actions',()=>{
 for(const text of ['本学期病假有哪些','待审批请假有哪些','查事假审批状态','本周已批准的公假记录'])assert.ok(attendanceQuestion(text,options),text)
 assert.equal(attendanceQuestion('请批准张三的病假',options),null)
})

test('authorized institutional record requests route without requiring the word attendance',()=>{assert.ok(attendanceQuestion('本学期我负责学院的所有记录',options));assert.equal(attendanceQuestion('我负责学院的成绩档案',options),null)})

test('review commands prepare counselor candidates while status and policy questions stay read-only',()=>{
 for(const text of ['批准张三的病假','驳回李四明天的请假申请','帮我审核请假','我要审批公假']){const q=attendanceReviewQuestion(text,options);assert.equal(q.purpose,'REVIEW');assert.equal(q.clarification,'')}
 assert.equal(attendanceReviewQuestion('批准张三的病假',options).semester,'CURRENT')
 for(const text of ['张三的病假批准了吗','请假怎么审批','待审批的病假有哪些','查请假审批状态'])assert.equal(attendanceReviewQuestion(text,options),null,text)
})
test('questions about application forms stay out of leave review while explicit leave follow-ups keep their scope', () => {
  const leaveContext = { ...options, previous: { query: { records: 'LEAVE_REQUESTS' } } }
  const cancelContext = { ...options, previous: { query: { records: 'LEAVE_CANCEL_REQUESTS' } } }
  for (const text of ['那一轮的申请审批表要家长签吗？', '转专业申请审核后需要交几份纸质表？', '申请表要谁审批？']) {
    assert.equal(attendanceReviewQuestion(text, options), null, text)
    assert.equal(attendanceReviewQuestion(text, leaveContext), null, text)
  }
  assert.equal(attendanceReviewQuestion('批准这份申请', options), null)
  assert.equal(attendanceReviewQuestion('批准这份申请', leaveContext).purpose, 'REVIEW')
  assert.equal(attendanceReviewQuestion('驳回这份申请', cancelContext).purpose, 'REVIEW_CANCEL')
})
test('student leave opens a real form without sending an application from text alone',()=>{
 const q=leaveApplicationQuestion('我想请病假',options);assert.equal(q.leaveType,'SICK');assert.equal(q.from,'2026-11-06');assert.equal(q.to,'2026-11-06')
 assert.equal(leaveApplicationQuestion('我明天想请事假',options).from,'2026-11-07')
 for(const text of ['帮我审核请假','我的请假记录','我想查询请假状态','请假制度是什么','我要查病假有多少次'])assert.equal(leaveApplicationQuestion(text,options),null,text)
 assert.equal(leaveApplicationQuestion('我要请假',options).leaveType,'')
})

test('leave mentioned as background or a possible requirement stays a question', () => {
  for (const text of [
    '我是中德全日制本科，发烧赶不上期末，已经在考勤请假了，还需要办缓考吗？要交什么？',
    '我已经请病假了，还需要办缓考吗？',
    '期末那天生病，我想请假可以不去考试吗？',
    '我已经向辅导员请了假，缓考去哪办？',
    '我想知道这种情况需不需要再请假',
  ]) assert.equal(leaveApplicationQuestion(text, options), null, text)
  for (const text of ['我发烧了，想请病假', '我发烧了，能帮我请明天的病假吗？', '请帮我申请病假']) {
    assert.equal(leaveApplicationQuestion(text, options)?.leaveType, 'SICK', text)
  }
})

test('formal teaching directory and calendar stay private with meaningful default ranges',()=>{
 for(const text of ['我负责学院有哪些学生','本班有多少人','我带的班有哪些任课教师','我负责学院有哪些课程']){const q=managedDataQuestion(text,options);assert.ok(q,text);assert.equal(q.semester,'CURRENT');assert.equal(q.from,null)}
 const today=managedDataQuestion('我负责学院今天有哪些课',options);assert.equal(today.from,'2026-11-06');assert.equal(today.to,'2026-11-06')
 const tomorrow=managedDataQuestion('合成一班明天的课表',options);assert.equal(tomorrow.from,'2026-11-07')
 for(const text of ['我今天有课吗','我的课表','今天有几节课','学生请假制度','批准学生病假','学院有哪些缺勤学生','修改学院课程安排','学生成绩'])assert.equal(managedDataQuestion(text,options),null,text)
})

test('semester labels, explicit dates and cancellation review preserve the requested scope', () => {
  const named = attendanceQuestion('查2026–2027 第一学期的考勤', options)
  assert.equal(named.semester, '2026–2027 第一学期')
  assert.equal(named.clarification, '')
  const day = attendanceQuestion('这学期10月12日旷课几次', options)
  assert.equal(day.semester, 'CURRENT')
  assert.equal(day.from, '2026-10-12')
  assert.equal(day.to, '2026-10-12')
  const review = attendanceReviewQuestion('帮我审批本学期的病假', options)
  assert.equal(review.semester, 'CURRENT')
  assert.equal(review.clarification, '')
  assert.equal(attendanceReviewQuestion('帮我审批销假', options).purpose, 'REVIEW_CANCEL')
})

test('an absence ratio is not mistaken for January 3 and custom thresholds keep explicit dates', () => {
  assert.equal(attendanceQuestion('谁单门课旷课超过1/3？', options).semester, 'CURRENT')
  const range = attendanceQuestion('11月4日这门课旷课超1/3的人', options)
  assert.equal(range.from, '2026-11-04')
  assert.equal(range.to, '2026-11-04')
  assert.equal(attendanceQuestion('哪些人旷课至少35课时？', options).semester, 'CURRENT')
})

test('an undated spoken threshold starts at the current term even after a separate dated question', () => {
  const previous={from:'2026-11-02',to:'2026-11-08',query:{view:'TEACHER',metric:'ABSENT'}}
  for (const text of ['我的课有人旷了三分之一了吗？','我的课有人旷了 1/3 吗？','谁旷了30课时？']) {
    const result=attendanceQuestion(text,{...options,previous})
    assert.equal(result.semester,'CURRENT',text)
    assert.equal(result.from,null,text)
    assert.equal(result.to,null,text)
  }
  assert.equal(attendanceQuestion('我教的课上学期有人旷课超过三分之一吗？',options).semester,'PREVIOUS')
  assert.equal(attendanceQuestion('1/3谁旷课了？',options).from.slice(5),'01-03')
})

test('spoken leave fractions start a new semester query without losing the scoped subjects', () => {
  const previous={from:'2026-11-09',to:'2026-11-15',semester:'',query:{view:'SECRETARY',metric:'EXCUSED',records:'LEAVE_REQUESTS',className:'合成甲班',teacher:'合成教师',course:'合成课程'}}
  for(const text of ['请假5分之一有没有','请假五分之一有没有','请假1/5有没有','请假超过1/5的有没有','病假达到五分之一的人','请假20%有没有','请假百分之二十有没有','请假12.5%的人','请假2/5有没有']) {
    const result=attendanceQuestion(text,{...options,previous})
    assert.equal(result.semester,'CURRENT',text)
    assert.equal(result.from,null,text)
    assert.equal(result.to,null,text)
    assert.deepEqual(result.previous,previous.query,text)
  }
  const dated=attendanceQuestion('11月4日请假超过1/5的人',{...options,previous})
  assert.equal(dated.from,'2026-11-04')
  assert.equal(dated.to,'2026-11-04')
  assert.equal(attendanceQuestion('上学期请假5分之一有没有',options).semester,'PREVIOUS')
  assert.equal(attendanceQuestion('1月5日谁请假了',options).from.slice(5),'01-05')
})

test('plain questions use a meaningful semester, keep explicit dates and leave followups on the business route', () => {
  assert.equal(attendanceQuestion('我翘了几节课',options).semester,'CURRENT')
  assert.equal(attendanceQuestion('谁旷课最多？',options).semester,'CURRENT')
  assert.equal(attendanceQuestion('我上学期缺勤几次？',options).semester,'PREVIOUS')
  assert.equal(attendanceQuestion('上礼拜谁还没来上课？',options).from,'2026-10-26')
  assert.equal(attendanceQuestion('我的请假批准了吗？',options).semester,'CURRENT')
  assert.equal(attendanceReviewQuestion('我请的假通过了吗？',options),null)
  const previous={from:'2026-11-01',to:'2026-11-02',semester:'',query:{view:'STUDENT',metric:'ABSENT',records:'LEAVE_REQUESTS'}}
  assert.equal(attendanceQuestion('批了没？',{...options,previous}).from,'2026-11-01')
  assert.equal(attendanceQuestion('那超过40课时的呢？',{...options,previous}).from,'2026-11-01')
  assert.equal(attendanceQuestion('本周图书馆几点开门？',{...options,previous}),null)
})

test('short named follow-ups and warning tiers keep their existing scoped dates', () => {
  const previous={from:'2026-11-02',to:'2026-11-08',semester:'',query:{view:'SECRETARY',metric:'ABSENT',records:'ATTENDANCE'}}
  for(const question of ['那换合成课时班呢？','只看合成学生乙','陈老师呢？','那王小明呢？']){
    const result=attendanceQuestion(question,{...options,previous})
    assert.equal(result?.from,previous.from,question)
    assert.equal(result.previous,previous.query)
  }
  assert.equal(attendanceQuestion('那食堂呢？',{...options,previous}),null)
  const warning={...previous,semester:'合成学期',query:{view:'STUDENT',metric:'ABSENT',records:'ABSENCE_WARNINGS'}}
  assert.equal(attendanceQuestion('那下一档提醒呢？',{...options,previous:warning}).semester,'合成学期')
  assert.equal(attendanceQuestion('我的旷课警告到哪一档了？',options).semester,'CURRENT')
})

test('undated attendance reads consistently use the current semester, not a silent week or older term', () => {
  for (const text of ['谁旷课了','学生考勤情况','查迟到记录','有谁请假','我的考勤','待点名有哪些']) {
    const result=attendanceQuestion(text,options)
    assert.equal(result.semester,'CURRENT',text)
    assert.equal(result.from,null,text)
    assert.equal(result.to,null,text)
  }
  assert.equal(attendanceQuestion('最近一个学期谁旷课了',options).semester,'RECENT')
  assert.equal(attendanceQuestion('上学期谁旷课了',options).semester,'PREVIOUS')
  assert.equal(attendanceQuestion('昨天谁旷课了',options).from,'2026-11-05')
})

test('colloquial details, bare names and metric followups retain the private query context', () => {
  const previous={from:'2026-10-26',to:'2026-11-01',semester:'',query:{view:'SECRETARY',className:'合成甲班',student:'合成甲',metric:'ABSENT',records:'ATTENDANCE'}}
  for(const text of ['他们是谁','具体哪些学生','这几个学生的名字','张三呢','迟到呢','旷课的呢','那全院呢','再查全院考勤']) {
    const result=attendanceQuestion(text,{...options,previous})
    assert.ok(result,text)
    assert.equal(result.from,previous.from,text)
    assert.equal(result.to,previous.to,text)
    assert.deepEqual(result.previous,previous.query,text)
  }
  for(const text of ['他们是谁','具体哪些学生','张三呢']) assert.equal(attendanceQuestion(text,options),null,text)
  for(const text of ['天气呢','食堂呢','成绩呢','图书馆呢','邮箱呢']) assert.equal(attendanceQuestion(text,{...options,previous}),null,text)
  const otherOwner=previousAttendanceQuestion([{role:'assistant',localAttendance:true,attendanceOwner:'a',attendanceContext:previous}],'b')
  assert.equal(attendanceQuestion('他们是谁',{...options,previous:otherOwner}),null)
})

test('named teachers route course questions to scoped teaching reads without capturing teacher knowledge', () => {
  for(const text of ['张老师有哪些课','王老师教哪些课','李老师有哪些课程','帮我查陈老师这周的课表','合成用户2老师上什么课','张老师的课程表']) {
    const result=managedDataQuestion(text,options)
    assert.ok(result,text)
    assert.equal(result.clarification,'',text)
  }
  assert.equal(managedDataQuestion('张老师明天有几节课',options).from,'2026-11-07')
  assert.equal(managedDataQuestion('王老师本学期的课表',options).semester,'CURRENT')
  for(const text of ['老师资格证怎么考','王老师如何申请教师资格证','教师招聘需要什么条件','张老师有哪些教学方法','老师为什么要备课','老师工资多少','我的课表']) {
    assert.equal(managedDataQuestion(text,options),null,text)
  }
})

test('current-semester defaults never override explicit leave dates or introduce a semester filter', () => {
  for(const [text,date] of [['今天几个人请假','2026-11-06'],['明天有多少人请病假','2026-11-07'],['昨天有谁请假','2026-11-05']]) {
    const result=attendanceQuestion(text,options)
    assert.equal(result.from,date,text)
    assert.equal(result.to,date,text)
    assert.equal(result.semester,'',text)
  }
})
