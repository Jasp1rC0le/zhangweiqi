import { chinaDate } from './timetable.js'

export const CHAT_EXAMPLE_REFRESH_MS = 5 * 60 * 1000
const semesterCalendar = month => {
  if (month >= 11 || month <= 2) return '寒假'
  if (month >= 5 && month <= 8) return '暑假'
  return '开学'
}

function documentTime(value) {
  if (typeof value !== 'string' || !value) return NaN
  return Date.parse(/(?:Z|[+-]\d{2}:\d{2})$/i.test(value) ? value : value.replace(' ', 'T') + '+08:00')
}

export function nextCampusQuestionExpiry(publications, now) {
  return publications.reduce((next, item) => {
    const deadline = documentTime(item?.availableUntil)
    return deadline > now.getTime() ? Math.min(next, deadline) : next
  }, Infinity)
}

export function recentCampusQuestions(documents, now) {
  if (!Array.isArray(documents)) return []
  const latest = now.getTime()
  const candidates = documents.flatMap(document => {
    const date = documentTime(document?.publishedAt)
    if (!(date <= latest) || !(documentTime(document?.availableUntil) > latest)) return []
    const title = typeof document.title === 'string' ? document.title.trim()
      .replace(/^关于/u, '').replace(/^20\d{2}年\d{1,2}月\d{1,2}[日号]\s*/u, '')
      .split(/[：:，,；;。！？!?]/u, 1)[0].replace(/(?:的)?(?:公告|通知)$/u, '').trim() : ''
    if (!title || Array.from(title).length > 26 || !/^[\p{L}\p{N}（）()、·—\-/ ]+$/u.test(title)
      || /名单|学号|个人电话/.test(title)) return []
    return [{ question: `《${title}》有哪些要点？`, category: document.category, date }]
  })
  const seen = new Set()
  const categories = new Set()
  const primary = [], additional = []
  for (const item of candidates.sort((left, right) => right.date - left.date)) {
    if (seen.has(item.question)) continue
    seen.add(item.question)
    if (categories.has(item.category)) additional.push(item.question)
    else {
      categories.add(item.category)
      primary.push(item.question)
    }
  }
  return [...primary, ...additional].slice(0, 3)
}

export function chatExampleQuestions(now, views, updates, campusQuestions) {
  const day = chinaDate(now)
  const month = Number(day.slice(5, 7))
  const weekday = new Date(day + 'T00:00:00Z').getUTCDay()
  const weekend = weekday === 0 || weekday === 6
  const milestone = semesterCalendar(month)
  const featureExamples = updates.filter(group => group.date <= day)
    .flatMap(group => group.items)
    .map(item => item.chatExample)
    .filter(example => example && (!example.view || views.includes(example.view)))
    .slice(0, 3)
    .map(example => example.question)

  const daily = [
    weekend ? '下周课表怎么排？' : '今天下一节课在哪上？',
    weekend ? '周末图书馆几点关门？' : '图书馆今天几点关门？',
    weekday < 3 ? '这周我在哪些教室上课？' : '明天第一节课几点上？',
    milestone === '开学' ? '现在是第几教学周？' : `学校什么时候放${milestone}？`,
    month >= 11 || month <= 2 ? '宿舍暖气不热去哪报修？' : '校园卡丢了怎么补办？',
  ]
  if (views.includes('STUDENT')) daily.push(
    weekend ? '上周我有几次迟到？' : '这周我有哪些课还待点名？',
    '我最近的请假申请通过了吗？',
  )
  if (views.includes('TEACHER')) daily.push('我今天有哪些课还没点过名？')
  if (views.includes('COUNSELOR')) daily.push('我负责的班级这周有哪些缺勤记录？')
  if (views.includes('SECRETARY')) daily.push('我负责的学院有哪些请假待审批？')
  return [...new Set([...campusQuestions, ...featureExamples, ...daily])]
}
