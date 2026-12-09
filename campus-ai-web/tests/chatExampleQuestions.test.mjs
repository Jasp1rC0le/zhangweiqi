import test from 'node:test'
import assert from 'node:assert/strict'
import { chatExampleQuestions, nextCampusQuestionExpiry, recentCampusQuestions } from '../src/utils/chatExampleQuestions.js'
import { productUpdates } from '../src/utils/productUpdates.js'

const monday = new Date('2026-11-23T09:00:00+08:00')
const studentExample = '我有没有缺勤快到三分之一的课？'

test('examples follow the campus weekday, term and granted attendance views', () => {
  const student = chatExampleQuestions(monday, ['STUDENT'], productUpdates, [])
  assert.ok(student.includes(studentExample))
  assert.ok(student.includes('今天下一节课在哪上？'))
  assert.ok(student.includes('学校什么时候放寒假？'))
  assert.ok(!student.includes('我今天有哪些课还没点过名？'))
  const sunday = new Date('2026-06-13T17:00:00Z')
  const teacher = chatExampleQuestions(sunday, ['TEACHER'], productUpdates, [])
  assert.ok(teacher.includes('下周课表怎么排？'))
  assert.ok(teacher.includes('学校什么时候放暑假？'))
  assert.ok(teacher.includes('我今天有哪些课还没点过名？'))
  assert.ok(!teacher.includes(studentExample))
})

test('a newly released feature example leads the pool for authorized users', () => {
  const question = '今天哪些班级有考勤待核对？'
  const updates = [{
    date: '2026-11-24', items: [{chatExample: {question, view: 'COUNSELOR'}}],
  }, ...productUpdates]
  assert.ok(!chatExampleQuestions(monday, ['COUNSELOR'], updates, []).includes(question))
  const releaseDay = new Date('2026-11-24T09:00:00+08:00')
  assert.ok(!chatExampleQuestions(releaseDay, ['STUDENT'], updates, []).includes(question))
  assert.equal(chatExampleQuestions(releaseDay, ['COUNSELOR'], updates, [])[0], question)
})

test('current publications use readable headings and diversify the rotating questions', () => {
  const current = {
    category: '图书馆', publishedAt: '2026-11-19T09:00:00', availableUntil: '2026-12-19T09:00:00',
    title: '关于校图书馆开放调整的通知',
  }
  const newer = { ...current, title: '2026年11月22日图书馆座位预约新规：周末开放、预约时长和30天违约',
    publishedAt: '2026-11-23T08:30:00', availableUntil: '2026-11-23T09:01:00' }
  const documents = [
    current, newer, newer,
    { ...current, title: '校园卡服务点启用公告', category: '校园服务' },
    { ...current, title: '校历安排', category: '教务' },
    { ...current, title: '到期活动', availableUntil: '2026-11-22T08:00:00' },
    { ...current, title: '名单附件' },
    { ...current, title: '未来公告', publishedAt: '2026-11-25T09:00:00' },
    { ...current, title: '无日期', availableUntil: '日期无法读取' },
  ]
  const questions = recentCampusQuestions(documents, monday)
  assert.deepEqual(questions, ['《图书馆座位预约新规》有哪些要点？', '《校园卡服务点启用》有哪些要点？', '《校历安排》有哪些要点？'])
  const expired = new Date('2026-11-23T09:01:00+08:00')
  assert.equal(nextCampusQuestionExpiry(documents, monday), expired.getTime())
  assert.equal(recentCampusQuestions(documents, expired)[0], '《校图书馆开放调整》有哪些要点？')
  assert.deepEqual(recentCampusQuestions([], monday), [])
  assert.equal(chatExampleQuestions(monday, ['STUDENT'], productUpdates, questions)[0], questions[0])
})
