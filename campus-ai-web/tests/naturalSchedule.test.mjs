import test from 'node:test'
import assert from 'node:assert/strict'
import { naturalScheduleContext, readNaturalSchedule, naturalScheduleNotice, planScheduleFacts } from '../src/utils/naturalSchedule.js'
import { previousScheduleQuery } from '../src/utils/scheduleChat.js'
import { scheduleQuery, requestScheduleQuery } from '../src/utils/scheduleIntent.js'
const query = { ...scheduleQuery('2026-10-12', '2026-10-18'), perspective: 'AUTO', course: '' }
const answer = { version: 1, ...query, anchor: null, asOf: '2026-10-24T12:00:00Z', count: 0, unknownTimes: 0, focus: null, answer: '该范围没有已保存课程', queryScope: { version: 1, requested: 'AUTO', resolved: 'STUDENT' } }
const response = () => ({ data: { version: 1, query, result: answer, clarification: null, interpreter: { provider: 'deepseek', model: 'synthetic-intent' } } })

test('only a data-free trusted completion offers direct facts on interpreter unavailability', async () => {
  const terminal = {version:1, query:null, clarification:null, result:null, interpreter:null, narration:null, fallback:'direct_query'}
  const output = await readNaturalSchedule('今天有课吗', null, null, async body => {
    assert.equal(body.allowDirectFacts, true)
    return {data:terminal}
  })
  assert.deepEqual(output, {directFacts:true})
  for (const patch of [{query}, {result:answer}, {interpreter:response().data.interpreter}, {fallback:'other'}, {clarification:'假结果'}])
    await assert.rejects(readNaturalSchedule('今天有课吗', null, null, async () => ({data:{...terminal,...patch}})), /响应异常/)
})

test('direct facts retain oral dates, focus and authorized perspective', () => {
  const today = '2026-11-16'
  assert.deepEqual(planScheduleFacts('今儿有啥课', {today}), scheduleQuery(today))
  assert.deepEqual(planScheduleFacts('我今天没课吧', {today}), scheduleQuery(today))
  assert.deepEqual(planScheduleFacts('上礼拜都上啥', {today}), scheduleQuery('2026-11-09','2026-11-15'))
  assert.deepEqual(planScheduleFacts('上周什么课表', {today}), scheduleQuery('2026-11-09','2026-11-15'))
  const previous = {...scheduleQuery(today, today, {perspective:'TEACHER'}), focus:today+'T14:00', focusName:'程序设计'}
  assert.deepEqual(planScheduleFacts('那明天呢', {today,previous}), scheduleQuery('2026-11-17','2026-11-17',{perspective:'TEACHER'}))
  const location = planScheduleFacts('这节在哪上', {today,previous})
  assert.deepEqual(location, scheduleQuery(today,today,{selection:'AT',anchor:previous.focus,detail:'LOCATION',course:'程序设计',perspective:'TEACHER'}))
  assert.deepEqual(planScheduleFacts('那后天呢', {today,previous:location}), scheduleQuery('2026-11-18','2026-11-18',{perspective:'TEACHER'}))
  assert.deepEqual(planScheduleFacts('这门课后天呢', {today,previous:location}), scheduleQuery('2026-11-18','2026-11-18',{course:'程序设计',perspective:'TEACHER'}))
})

test('direct facts do not guess the day or turn people, classes or attendance into course names', () => {
  const today = '2026-11-16'
  const pending = planScheduleFacts('我的课表', {today})
  assert.match(pending.clarification, /哪一天/)
  assert.deepEqual(planScheduleFacts('那明天呢', {today,previous:{awaiting:true,pendingSchedule:pending.pendingSchedule}}), scheduleQuery('2026-11-17'))
  for (const question of ['那明天呢','小王今天有课吗','物联网2班今天有课吗','他今天有课吗','今天有课吗，有没有旷课','图书馆今天开门吗'])
    assert.equal(planScheduleFacts(question,{today}), null, question)
  assert.deepEqual(planScheduleFacts('明天《程序设计》在哪上',{today}), scheduleQuery('2026-11-17','2026-11-17',{detail:'LOCATION',course:'程序设计'}))
})

test('colloquial last-week question goes to protected model-backed API unchanged', async () => {
  let request
  const result = await readNaturalSchedule('上周什么课表', null, new AbortController().signal, async body => { request = body; return response() })
  assert.equal(request.question, '上周什么课表'); assert.equal(request.previous, null)
  assert.equal(result.query.from, '2026-10-12'); assert.equal(result.result.answer, answer.answer)
})
test('context whitelists intent and never forwards timetable rows or assistant text', () => {
  const context = naturalScheduleContext({ ...query, scope: 'private-owner', display: { entries: [{ room: 'private-room' }] }, answer: 'private answer', teacher: 'private teacher' })
  assert.deepEqual(context, requestScheduleQuery(query))
  assert.ok(!JSON.stringify(context).includes('private'))
})
test('previous user wording survives model clarification for a follow-up', async () => {
  const scope = '2:1:1:standard:new:true'
  const previous = previousScheduleQuery([{ role: 'user', content: '课表里的体育呢', localSchedule: true, scheduleOwner: scope }, { role: 'assistant', localSchedule: true, scheduleQuery: { scope, awaiting: true, naturalQuestion: '课表里的体育呢' } }], scope)
  let request
  await readNaturalSchedule('明天', previous, new AbortController().signal, async body => { request = body; return response() })
  assert.equal(request.previousQuestion, '课表里的体育呢'); assert.equal(request.previous, null)
})
test('mismatched dates or query scope cannot be shown as a successful model lookup', async () => {
  for (const modified of [{ ...answer, from: '2026-10-19' }, { ...answer, queryScope: { version: 1, requested: 'TEACHER', resolved: 'TEACHER' } }])
    await assert.rejects(readNaturalSchedule('上周课表', null, new AbortController().signal, async () => ({ data: { ...response().data, result: modified } })), /响应异常/)
})
test('permission failure propagates with no alternate query or public model fallback', async () => {
  const failure = { response: { status: 403 } }; let calls = 0
  await assert.rejects(readNaturalSchedule('我教的课', null, new AbortController().signal, async () => { calls++; throw failure }), error => error === failure)
  assert.equal(calls, 1)
})
test('cancelled model request cannot publish a late provider response', async () => {
  const controller = new AbortController()
  await assert.rejects(readNaturalSchedule('上周课表', null, controller.signal, async () => { controller.abort(); return response() }), { name: 'AbortError' })
})
test('clarification requires model provenance and no contradictory data payload', async () => {
  const body = { version: 1, query: null, result: null, clarification: '请补充日期', interpreter: { provider: 'deepseek', model: 'synthetic-intent' } }
  const result = await readNaturalSchedule('课表', null, null, async () => ({ data: body }))
  assert.deepEqual(result.query, { clarification: '请补充日期' })
  await assert.rejects(readNaturalSchedule('课表', null, null, async () => ({ data: { ...body, result: answer } })), /响应异常/)
})
test('database-grounded model prose and exact-fact fallbacks show honest provenance', async () => {
  for (const narration of [{ mode: 'model', provider: 'kimi', model: 'synthetic-writer', reason: '' }, { mode: 'facts', provider: null, model: null, reason: 'unavailable' }, { mode: 'facts', provider: null, model: null, reason: 'updated' }]) {
    const result = await readNaturalSchedule('10.13', null, null, async () => ({ data: { ...response().data, narration } }))
    assert.deepEqual(result.narration, narration)
  }
  assert.match(naturalScheduleNotice({ mode: 'model' }), /AI根据课程记录回答/)
  assert.match(naturalScheduleNotice({ mode: 'facts', reason: 'unavailable' }), /先显示课程记录/)
  assert.match(naturalScheduleNotice({ mode: 'facts', reason: 'updated' }), /最新/)
  for (const narration of [{ mode: 'model', provider: 'unknown', model: 'x', reason: '' }, { mode: 'facts', reason: 1 }, { mode: 'invented', reason: '' }])
    await assert.rejects(readNaturalSchedule('10.13', null, null, async () => ({ data: { ...response().data, narration } })), /来源异常/)
})
