import { containsAcademicCredential } from './chatTeachingCommands.js'
import { checkInCourseName, checkInProgressFocus } from './checkInLink.js'

// Explicit night roll-call questions must reach the protected reader before local classroom shortcuts.
export function routesNightRollCall(text) {
  const question = typeof text === 'string' ? text.normalize('NFKC').replace(/\s+/g, '') : ''
  return /晚点名|宿舍(?:点名|打卡)/.test(question) ||
    /(?:今晚|昨晚|前晚|今夜|昨夜|前夜).{0,18}(?:打卡|点名)/.test(question) && !/课堂|上课|第几节|课次|任课/.test(question)
}

// The protected planner owns domain, dates, metrics and follow-up interpretation.
// Previous conditions are context, never a client-selected query for the new turn.
export function attendanceReadRequest(text, { previous = null, previousSchedule = null, previousCheckIn = null, statistics = null } = {}) {
  const question = typeof text === 'string' ? text.trim() : ''
  if (!question) return { error: '先输入你想了解的问题。' }
  if (question.length > 50000) return { error: '问题超过50000字，请删减后重试；原文已保留。' }
  if (containsAcademicCredential(question)) return { error: '查询只需要说明日期和对象，请删掉密码或验证码。' }
  const prior = previous?.query ? previous : null
  const period = prior || previousSchedule
  return { request: {
    question, from: null, to: null, semester: null, purpose: 'READ',
    previous: prior?.query || null,
    previousDomain: prior ? (['PERSONAL_COURSE_PROXIMITY', 'NIGHT_ROLL_CALL', 'CAMPUS_DATA'].includes(prior.type) ? prior.type : 'ATTENDANCE')
      : previousSchedule ? 'PERSONAL_SCHEDULE' : previousCheckIn ? 'CLASS_CHECK_IN' : null,
    ...(prior?.type === 'CAMPUS_DATA' && Array.isArray(prior.reads) ? { previousReads: prior.reads } : {}),
    // A cutoff is a calendar date supplied by the server, independent of the browser's time zone.
    previousPeriod: period?.from && period?.to ? {
      from: period.from, to: period.to, semester: period.semester || null,
      ...(prior?.asOf ? { asOf: prior.asOf } : {}),
    } : null,
    ...(statistics ? { statistics: { ...statistics } } : {}),
  } }
}

function emptyDomainCompletion(value, mode) {
  return value?.version === 1 && value.mode === mode && value.answer === '' &&
    value.query === null && value.clarification === null && value.facts !== null &&
    typeof value.facts === 'object' && !Array.isArray(value.facts) && Object.keys(value.facts).length === 0
}
export const isPublicAttendanceFallback = value => emptyDomainCompletion(value, 'not_applicable')
export const isDirectScheduleHandoff = value => emptyDomainCompletion(value, 'personal_schedule_direct')
export const isPersonalScheduleHandoff = value => emptyDomainCompletion(value, 'personal_schedule') || isDirectScheduleHandoff(value)
export function classCheckInHandoff(value) {
  if (value?.mode !== 'class_check_in' || value.query !== null || value.clarification !== null ||
    value.version !== 1 || value.answer !== '' || !value.facts || typeof value.facts !== 'object' || Array.isArray(value.facts) ||
    Object.keys(value.facts).some(key => key !== 'focus' && key !== 'courseName')) return null
  const focus = checkInProgressFocus(value.facts.focus)
  const courseName = checkInCourseName(value.facts.courseName)
  if (!focus || (Object.hasOwn(value.facts, 'courseName') && !courseName)) return null
  return { focus, ...(courseName ? { courseName } : {}) }
}

export function validAttendanceCompletion(value) {
  if (value?.mode === 'not_applicable') return isPublicAttendanceFallback(value)
  if (['personal_schedule', 'personal_schedule_direct'].includes(value?.mode)) return isPersonalScheduleHandoff(value)
  if (value?.mode === 'class_check_in') return Boolean(classCheckInHandoff(value))
  if (value?.facts?.type === 'CAMPUS_DATA') {
    const { readContext, sources, operation } = value.facts
    return value.version === 1 && value.mode === 'facts' && typeof value.answer === 'string' && !!value.answer.trim() &&
      !!value.query && ['REPORT', 'COMPARE', 'INTERSECT', 'FIRST_ONLY'].includes(operation) && Array.isArray(readContext) &&
      readContext.length >= 1 && readContext.length <= 4 && readContext.every(step => step && ['ATTENDANCE', 'SCHEDULE', 'NIGHT', 'COURSE_RISK', 'PUBLIC'].includes(step.tool)) &&
      Array.isArray(sources) && sources.every(source => source && typeof source.title === 'string' && typeof source.url === 'string')
  }
  return value?.version === 1 && typeof value.answer === 'string' &&
    ['model', 'facts', 'clarification'].includes(value.mode) &&
    (value.query != null || typeof value.clarification === 'string')
}
