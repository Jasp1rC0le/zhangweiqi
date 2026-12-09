import { chinaDate } from './timetable.js'
import { planScheduleQuestion, scheduleQuery, validScheduleQuery, requestScheduleQuery, validPendingSchedule } from './scheduleIntent.js'
import { validScheduleDisplay } from './scheduleDisplay.js'
import { validScheduleRefinement } from './scheduleRefinement.js'
import { validScheduleScope } from './schedulePerspective.js'
export const resolveScheduleQuestion = planScheduleQuestion
const focusOrigins = new Set(['ALL','NEXT','PREVIOUS','CURRENT','REMAINING','FIRST','LAST','AT'])
const holidayHosts = new Set(['www.gov.cn', 'www.beijing.gov.cn', 'chinajob.mohrss.gov.cn'])
const dayReference = '(?:那(?:一)?天|这(?:一)?天|当天|当日)'
const ownDayReference = new RegExp('^(?:那(?:么)?|所以)?(?:我(?:本人)?(?:在)?' + dayReference + '|' +
  dayReference + '我(?:本人)?)(?:还|也)?(?:有没有课|有课|没课|上课|要上课|需要上课|几点上课|上什么课|上哪些课|有什么课|有哪些课|的?课表)(?:吗|没|呢|呀|啊)?$')
const monthDay = '(?:\\d{1,2}|[一二三四五六七八九十]{1,3})月(?:\\d{1,2}|[一二两三四五六七八九十]{1,3})[日号]'
const calendarDay = '(?:20\\d{2}[-/]\\d{1,2}[-/]\\d{1,2}|(?:20\\d{2}年)?' + monthDay + ')'
const schoolScope = '(?:我们学校|学校|本校|校内)'
const publicDayQuestion = new RegExp('^(?:那(?:么)?|请问)?' + schoolScope + '?(' + calendarDay + ')' + schoolScope +
  '?(?:(?:当天)?(?:还|也)?(?:要|需要|是|会)?(?:上课|有课|放假|停课|补课|补班)(?:吗|呢|么)?|呢)$')
const dayReply = new RegExp('^(?:那(?:么|就)?|就)?(?:帮我)?(?:查(?:一下|下)?|看(?:一下|下)?)?(' +
  calendarDay + ')(?:的课表|有什么课|有课吗|呢|吧)?$')
const STUDENT_DAY = { period: 'ALL', detail: 'SUMMARY', perspective: 'STUDENT' }

function completedPublicTurn(question, answer, conversationId) {
  return !!conversationId && question?.role === 'user' && answer?.role === 'assistant'
    && !question.localSchedule && !answer.localSchedule && !answer.pending && !answer.interrupted && !answer.streaming
    && Number.isSafeInteger(question.id) && question.id > 0 && Number.isSafeInteger(answer.id) && answer.id > 0
    && String(question.conversationId) === String(conversationId) && String(answer.conversationId) === String(conversationId)
}

function holidayNoticeYear(answer) {
  if (answer.sourcesOnly !== true || !Array.isArray(answer.sources)) return null
  const years = new Set()
  for (const source of answer.sources) {
    const year = /^国务院办公厅关于(20\d{2})年部分节假日安排的通知$/.exec(source.title || '')?.[1]
    if (!year || source.sourceDepartment !== '国务院办公厅' || source.documentStatus !== 'PUBLISHED'
        || source.reviewStatus !== 'CURRENT') continue
    try {
      const url = new URL(source.sourceUrl)
      if (url.protocol === 'https:' && !url.username && !url.password && !url.port && holidayHosts.has(url.hostname)) years.add(year)
    } catch { /* An incomplete citation cannot supply a reference year. */ }
  }
  return years.size === 1 ? [...years][0] : null
}

function calendarDayQuery(token, year, today) {
  if (!token) return null
  const explicitYear = /^20\d{2}(?:年|[-/])/.test(token)
  // A New Year's holiday can include the previous December. Ask for the year in that case.
  if (!explicitYear && (!year || /^(?:12|十二)月/.test(token))) return null
  const query = planScheduleQuestion(`查${token}的课表`, { today: year ? `${year}-01-01` : today })
  return validScheduleQuery(query) && query.from === query.to
    ? scheduleQuery(query.from, query.to, STUDENT_DAY) : null
}

export function calendarScheduleFollowUp(text, { messages, scope, conversationId, today }) {
  if (!scope || typeof text !== 'string' || text.length > 80 || !Array.isArray(messages)) return null
  const value = text.normalize('NFKC').replace(/\s+/g, '').replace(/[!?。]+$/, '')
  const answer = messages.at(-1), question = messages.at(-2)
  const awaiting = answer?.localSchedule && !answer.pending && answer.scheduleOwner === scope
    && answer.conversationId === conversationId && answer.calendarDateReply
  const reply = awaiting ? dayReply.exec(value) : null
  const asksDay = ownDayReference.test(value)
  if (!asksDay && !reply) return null

  const publicTurn = completedPublicTurn(question, answer, conversationId)
  const year = awaiting ? answer.calendarDateReply.year : publicTurn ? holidayNoticeYear(answer) : null
  if (reply) {
    const query = calendarDayQuery(reply[1], year, today)
    if (query) return query
    return { clarification: '请给出有效的完整日期，包括年份、月份和日。', calendarDateReply: { year }, pendingSchedule: STUDENT_DAY }
  }
  if (publicTurn && typeof question.content === 'string') {
    const prompt = question.content.normalize('NFKC').replace(/\s+/g, '').replace(/[!?。]+$/, '')
    const exact = calendarDayQuery(publicDayQuestion.exec(prompt)?.[1], year, today)
    if (exact) return exact
  }
  const prior = answer?.localSchedule ? previousScheduleQuery(messages, scope) : null
  if (prior?.from && prior.from === prior.to) {
    return scheduleQuery(prior.from, prior.to, { ...STUDENT_DAY, perspective: prior.perspective || 'AUTO' })
  }
  return {
    clarification: year ? `想查 ${year} 年哪一天的本人课表？回复月日即可。如果跨年，请写明年份。`
      : '要查哪一天的本人课表？请告诉我完整日期。',
    calendarDateReply: { year },
    pendingSchedule: STUDENT_DAY,
  }
}

// View-only provenance: a detail answer must not turn a current/past lesson into
// an upcoming selection. Never include this hint in the API or model history.
export function scheduleFocusOrigin(query, focus, previous) {
  if (!focus || !validScheduleQuery(query)) return null
  if (query.selection === 'AT' && query.anchor === focus && previous?.focus === focus &&
      (query.perspective || 'AUTO') === (previous.perspective || 'AUTO') &&
      (!query.course || query.course === previous.course || query.course === previous.focusName)) {
    const origin = previous.focusOrigin || previous.selection
    if (focusOrigins.has(origin)) return origin
  }
  return query.selection
}

// Rebind only user-authored intent from history already read through the current
// account's protected endpoint. Never infer intent/data from a model's answer.
export function scopeScheduleHistory(messages, scope, today) {
  if (!Array.isArray(messages)) return []
  const bound = []
  for (const message of messages) {
    if (message.role !== 'user' || message.localSchedule) { bound.push(message); continue }
    const sentAt = typeof message.createdAt === 'string' ? Date.parse(message.createdAt) : NaN
    const date = Number.isFinite(sentAt) ? chinaDate(new Date(sentAt)) : today
    const intent = scope ? resolveScheduleQuestion(message.content, { today: date, previous: previousScheduleQuery(bound, scope) }) : null
    bound.push({ ...message, scheduleQuestion: validScheduleQuery(intent) ? { ...intent, scope } : intent?.clarification ? { awaiting: true, scope } : null })
  }
  return bound
}

// Only structured intent stays in this view. Never save or send course details to a model.
export function previousScheduleQuery(messages, scope) {
  if (!scope || !Array.isArray(messages)) return null
  const answer = messages.at(-1), question = messages.at(-2)
  if (answer?.role !== 'assistant' || question?.role !== 'user') return null
  if(answer.localAction && question.localAction && answer.workflowContext?.scope===scope &&
      answer.workflowContext.workflow==='PERSONAL_SOURCES' && answer.workflowContext.awaitingScheduleDate===true)
    return {awaiting:true,pendingSchedule:{period:'ALL',detail:'SUMMARY',perspective:'STUDENT'}}
  const query = answer.localSchedule || question.localSchedule
    ? answer.localSchedule && question.localSchedule && answer.scheduleQuery
    : question.scheduleQuestion
  if (!query || query.scope !== scope) return null
  const normalized = query.date ? scheduleQuery(query.date) : query
  const naturalQuestion = typeof query.naturalQuestion === 'string' && query.naturalQuestion.length <= 300 ? { naturalQuestion: query.naturalQuestion } : {}
  if (!validScheduleQuery(normalized)) return query.awaiting ? { awaiting: true,...naturalQuestion,...(validPendingSchedule(query.pendingSchedule)?{pendingSchedule:{...query.pendingSchedule}}:{}) } : null
  return { ...requestScheduleQuery(normalized), ...(query.focus ? { focus: query.focus } : {}),
    ...(query.focus && focusOrigins.has(query.focusOrigin) ? { focusOrigin: query.focusOrigin } : {}),
    ...(typeof query.focusName === 'string' && query.focusName.trim() && query.focusName.length <= 100 ? { focusName: query.focusName } : {}), ...naturalQuestion }
}

// Remove transient data only after the current protected read is denied. This
// does not mutate server history or erase unrelated public/other-scope messages.
export function clearDeniedScheduleResults(messages, scope, status) {
  if(!Array.isArray(messages))return []
  if(!scope || ![401,403].includes(status))return messages
  const remove=new Set()
  for(let i=0;i<messages.length;i++){
    const message=messages[i]
    if(!message.localSchedule || (message.scheduleQuery?.scope||message.scheduleOwner)!==scope)continue
    remove.add(i)
    const question=messages[i-1]
    if(message.role==='assistant' && question?.role==='user' && question.localSchedule &&
        (!question.scheduleOwner || question.scheduleOwner===scope))remove.add(i-1)
  }
  return messages.filter((_message,index)=>!remove.has(index))
}

export function deniedScheduleIntent(query) {
  if(!validScheduleQuery(query))return null
  return scheduleQuery(query.from,query.to,{
    period:query.period,detail:query.detail,selection:query.selection==='AT'?'ALL':query.selection,
    ...(query.perspective?{perspective:query.perspective}:{}),
  })
}

export async function readPrivateSchedule(date, signal, read) {
  const { data } = await read(date, signal)
  if (data?.date !== date || typeof data.answer !== 'string' || !data.answer.trim() || data.answer.length > 20000)
    throw new Error('本人课表响应异常，请重新读取；没有显示其他日期或不完整内容')
  return data.answer
}

export async function readPrivateScheduleQuery(query, signal, read) {
  if (!validScheduleQuery(query)) throw new Error('课表查询条件无效，请重新指定日期')
  const { data } = await read(requestScheduleQuery(query), signal)
  if (data?.version !== 1 || !['from', 'to', 'period', 'selection', 'detail'].every(key => data[key] === query[key]) ||
      (data.anchor || null) !== (query.anchor || null) || !Number.isFinite(Date.parse(data.asOf)) || !Number.isInteger(data.unknownTimes) || data.unknownTimes < 0 ||
      (data.course || '') !== (query.course || '') ||
      !Number.isInteger(data.count) || data.count < 0 || data.count > 200 || typeof data.answer !== 'string' || !data.answer.trim() || data.answer.length > 100000 ||
      (data.focus != null && !validScheduleQuery({ ...query, selection: 'AT', anchor: data.focus })) ||
      (data.display !== undefined && data.display !== null && !validScheduleDisplay(data.display, data)) ||
      (data.refinement !== undefined && data.refinement !== null && !validScheduleRefinement(data.refinement, data)) ||
      !validScheduleScope(data.queryScope,query,data))
    throw new Error('本人课表响应异常，未显示错误范围的结果；请重试')
  return data
}
