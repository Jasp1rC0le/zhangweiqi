import { courseKey, isPeriodCourse, normalizeCourse } from './courseSchedule.js'
import { dayNumber } from './timetable.js'

export function personalCourseMatches(courses, query = '', missingTeacherOnly = false) {
  const search = query.trim()
  return (courses || []).filter(course => (!missingTeacherOnly || !course.teacher?.trim()) && `${course.name} ${course.room} ${course.teacher || ''}`.includes(search))
}
export function personalCourseSelection(matches, keys) {
  const visible = new Set(matches.map(courseKey)), selected = [...new Set(keys)]
  return { selected, hidden: selected.filter(key => !visible.has(key)), inside: selected.filter(key => visible.has(key)) }
}
// The list is already read through the current account's protected endpoint.
// A handoff date is intent, not authority and not permission to pick another term.
export function requiredPersonalTerm(terms, firstMonday) {
  if (typeof firstMonday !== 'string') throw new Error('带入的保存学期无效，请重新打开补录入口')
  dayNumber(firstMonday)
  const found = terms.filter(term => term.firstMonday === firstMonday)
  if (found.length !== 1) throw new Error('带入的保存学期已变化或无法明确确认；没有改用其他学期，请重试核对或手动选择')
  return found[0].firstMonday
}

// A merged calendar card displays the formal label. Match its saved source
// with the same aliases as TimetableMatchKey on the server.
const roman = ['I','II','III','IV','V','VI','VII','VIII','IX','X','XI','XII']
const courseLabel = value => value.replace(/[Ⅰ-Ⅻ]/g, glyph => roman[glyph.charCodeAt(0) - 0x2160])
  .replaceAll('（','(').replaceAll('）',')').replace(/[ \u3000\t\r\n]/g,'')
function roomLabel(value) {
  const label = courseLabel(value).replace(/[－—–]/g,'-').replace(/\(本校区\)$/,'')
  const roomCodes = label.toUpperCase().match(/[A-Z][0-9]{0,2}-[0-9]{2,4}[A-Z]?/g)
  return roomCodes?.length === 1 && label.toUpperCase().endsWith(roomCodes[0]) ? roomCodes[0] : label
}

// A calendar entry is only navigation intent. Resolve it against freshly read, owner-scoped terms.
export function personalCourseTarget(terms, entry) {
  if (!entry?.sources?.includes('PERSONAL') || typeof entry.date !== 'string')
    throw new Error('此课不是个人导入安排，请从教学管理修改正式课次')
  const date = dayNumber(entry.date)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(entry.date) || new Date(date * 86400000).toISOString().slice(0, 10) !== entry.date)
    throw new Error('课程日期无效，请刷新课表')
  const weekday = new Date(date * 86400000).getUTCDay() || 7
  const merged = entry.sources.includes('TEACHING')
  const name = merged ? courseLabel(entry.name) : entry.name
  const room = merged ? roomLabel(entry.room) : entry.room
  const found = []
  for (const term of terms) {
    const week = Math.floor((date - dayNumber(term.firstMonday)) / 7) + 1
    for (const course of term.courses) {
      if (course.weekday !== weekday || !course.weeks.includes(week)) continue
      if ((merged ? courseLabel(course.name) : course.name) !== name || (merged ? roomLabel(course.room) : course.room) !== room) continue
      const teacher = merged ? course.teacher?.trim() : course.teacher
      if (teacher && teacher !== (merged ? entry.teacher?.trim() : entry.teacher)) continue
      const sameTime = isPeriodCourse(course)
        ? course.startPeriod === entry.startPeriod && course.endPeriod === entry.endPeriod
        : course.startTime === entry.startTime && course.endTime === entry.endTime
      if (sameTime) found.push({ term, course })
    }
  }
  if (found.length !== 1) throw new Error('课程来源已变化或存在重复，请刷新课表后重试；没有选择其他课程')
  return found[0]
}

// New calendars preserve the personal occurrence id even when formal attendance splits a long class.
export function resolvedPersonalCourses(terms, entry, matches) {
  if (matches === undefined) return [personalCourseTarget(terms, entry)]
  if (!Array.isArray(matches)) throw new Error('个人课表来源未读完整，请重新打开课程')
  const fits = slot => slot && (entry.startTime && entry.endTime
    ? slot.startTime === entry.startTime && slot.endTime === entry.endTime
    : Number.isInteger(entry.startPeriod) && slot.startPeriod === entry.startPeriod && slot.endPeriod === entry.endPeriod)
  return matches.map(match => {
    const term = terms.find(t => t.firstMonday === match.firstMonday && t.revision === match.revision)
    const key = courseKey(normalizeCourse(match.course))
    const course = term?.courses.find(c => courseKey(c) === key)
    if (!course || !entry.originIds?.includes(match.originId) || match.originId === entry.lessonId)
      throw new Error('个人课表版本已变化，请返回课表重新打开本段')
    if (fits(match.whole)) return {term,course}
    const parts = match.parts
    if (!Array.isArray(parts) || parts.length < 2 || parts[0].startTime !== match.whole?.startTime
        || parts.at(-1).endTime !== match.whole?.endTime || parts.some((part,i) =>
          !part.startTime || !part.endTime || part.startTime >= part.endTime || (i && parts[i-1].endTime > part.startTime)
          || (isPeriodCourse(course) && !(Number.isInteger(part.startPeriod) && Number.isInteger(part.endPeriod)))))
      return null
    const index = parts.findIndex(fits)
    return index >= 0 ? {term,course,segment:{parts,index}} : null
  }).filter(Boolean)
}
