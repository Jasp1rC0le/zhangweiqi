const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

function parseIsoDay(value) {
  if (typeof value !== 'string') return null
  const match = value.trim().match(/^(\d{4})-(\d{2})-(\d{2})/)
  if (!match) return null
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  const ms = Date.UTC(year, month - 1, day)
  const check = new Date(ms)
  if (
    check.getUTCFullYear() !== year ||
    check.getUTCMonth() + 1 !== month ||
    check.getUTCDate() !== day
  ) {
    return null
  }
  return { year, month, day, ms, weekday: check.getUTCDay() }
}

export function formatExamDate(dateStr) {
  const parsed = parseIsoDay(dateStr)
  if (!parsed) return dateStr || '日期待定'
  return `${parsed.month}月${parsed.day}日 ${WEEKDAYS[parsed.weekday]}`
}

export function formatExamCountdown(dateStr, todayStr) {
  const target = parseIsoDay(dateStr)
  const today = parseIsoDay(todayStr)
  if (!target || !today) {
    return { label: '待定', days: null, tone: 'normal' }
  }
  const days = Math.round((target.ms - today.ms) / 86_400_000)
  if (days < 0) return { label: '已结束', days, tone: 'past' }
  if (days === 0) return { label: '今天', days: 0, tone: 'urgent' }
  if (days === 1) return { label: '明天', days: 1, tone: 'urgent' }
  if (days <= 7) return { label: `${days}天后`, days, tone: 'soon' }
  return { label: `${days}天后`, days, tone: 'normal' }
}

export function partitionExams(items, todayStr) {
  const list = Array.isArray(items) ? items : []
  const upcoming = []
  const finished = []
  for (const item of list) {
    const countdown = formatExamCountdown(item?.date, todayStr)
    const isPast = Boolean(item?.finished) || (countdown.days !== null && countdown.days < 0)
    const enriched = {
      ...item,
      dateLabel: formatExamDate(item?.date),
      timeRange:
        item?.startTime && item?.endTime
          ? `${item.startTime}–${item.endTime}`
          : item?.startTime || '时间待定',
      countdown: isPast ? { label: '已结束', days: countdown.days, tone: 'past' } : countdown,
    }
    if (isPast) finished.push(enriched)
    else upcoming.push(enriched)
  }
  const sortKey = (entry) => `${entry.date || '9999-99-99'} ${entry.startTime || '99:99'} ${entry.courseName || ''}`
  upcoming.sort((a, b) => sortKey(a).localeCompare(sortKey(b)))
  finished.sort((a, b) => sortKey(b).localeCompare(sortKey(a)))
  return { upcoming, finished }
}

export function parseNumericScore(scoreText) {
  if (typeof scoreText !== 'string' && typeof scoreText !== 'number') return null
  const text = String(scoreText).trim()
  if (!/^-?\d+(?:\.\d+)?$/.test(text)) return null
  const value = Number(text)
  return Number.isFinite(value) ? value : null
}

export function gradeScoreTone(course) {
  if (!course) return 'normal'
  if (course.passed === false) return 'fail'
  const numeric = parseNumericScore(course.scoreText)
  if (numeric !== null) {
    if (numeric < 60) return 'fail'
    if (numeric >= 90) return 'high'
    return 'normal'
  }
  const label = String(course.scoreText || '').trim().toUpperCase()
  if (['优秀', '优', 'A', 'A+'].includes(label)) return 'high'
  if (['不及格', '不合格', 'F', '旷考', '缺考'].includes(label)) return 'fail'
  return 'normal'
}

export function computeGradeSummary(gradeSnapshot, selectedSemesterId = 'ALL') {
  const semesters = Array.isArray(gradeSnapshot?.semesters) ? gradeSnapshot.semesters : []
  const activeSemesters =
    selectedSemesterId && selectedSemesterId !== 'ALL'
      ? semesters.filter((sem) => sem.id === selectedSemesterId)
      : semesters
  const courses = activeSemesters.flatMap((sem) => Array.isArray(sem.courses) ? sem.courses : [])

  let weightedScoreSum = 0
  let weightedCreditSum = 0
  let simpleScoreSum = 0
  let simpleScoreCount = 0
  let failedCourses = 0

  for (const course of courses) {
    if (course.passed === false) failedCourses++
    const numeric = parseNumericScore(course.scoreText)
    if (numeric !== null) {
      simpleScoreSum += numeric
      simpleScoreCount++
      const credit = parseNumericScore(course.credits)
      if (credit !== null && credit > 0) {
        weightedScoreSum += numeric * credit
        weightedCreditSum += credit
      }
    }
  }

  let avgScore = '—'
  if (weightedCreditSum > 0) {
    avgScore = (weightedScoreSum / weightedCreditSum).toFixed(1)
  } else if (simpleScoreCount > 0) {
    avgScore = (simpleScoreSum / simpleScoreCount).toFixed(1)
  }

  const single = activeSemesters.length === 1 && selectedSemesterId !== 'ALL' ? activeSemesters[0] : null
  const gp = (single ? single.semesterGp : gradeSnapshot?.totalGp) || '—'
  const credits = (single ? single.semesterCredits : gradeSnapshot?.totalCredits) || '—'

  return {
    gp,
    avgScore,
    credits,
    totalCourses: courses.length,
    failedCourses,
    semesters: activeSemesters,
    courses,
  }
}

export function formatAcademicSyncTime(iso, now = new Date()) {
  if (!iso) return ''
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return ''
  try {
    const fmt = new Intl.DateTimeFormat('zh-CN', {
      timeZone: 'Asia/Shanghai',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    })
    const dayFmt = new Intl.DateTimeFormat('zh-CN', {
      timeZone: 'Asia/Shanghai',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    })
    const parts = Object.fromEntries(fmt.formatToParts(date).map((p) => [p.type, p.value]))
    const hm = `${parts.hour}:${parts.minute}`
    if (dayFmt.format(date) === dayFmt.format(now)) return `今天 ${hm}`
    return `${parts.month}-${parts.day} ${hm}`
  } catch {
    return iso.slice(0, 16).replace('T', ' ')
  }
}
