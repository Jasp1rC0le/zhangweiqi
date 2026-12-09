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

function parseSemesterMeta(name) {
  const raw = String(name || '').trim()
  if (!raw) return null
  const match = raw.match(/(\d{4})\s*[-—/]\s*(\d{4}).*?(第一|第二|春季|秋季|上|下|1|2)/)
  if (!match) return null
  const startYear = Number(match[1])
  const endYear = Number(match[2])
  const token = match[3]
  const term = token === '第一' || token === '秋季' || token === '上' || token === '1' ? 1 : 2
  return {
    startYear,
    endYear,
    term,
    order: startYear * 10 + term,
    key: `${startYear}-${endYear}-${term}`,
    canonicalName: `${startYear}-${endYear}学年第${term === 1 ? '一' : '二'}学期`,
  }
}

export function inferCurrentSemesterName(todayStr, examsSemesterName = '') {
  const fromExams = String(examsSemesterName || '').trim()
  if (parseSemesterMeta(fromExams)) return fromExams
  const parsed = parseIsoDay(todayStr)
  if (!parsed) return fromExams || '本学期'
  const { year, month } = parsed
  if (month >= 8) return `${year}-${year + 1}学年第一学期`
  if (month === 1) return `${year - 1}-${year}学年第一学期`
  return `${year - 1}-${year}学年第二学期`
}

function semesterHasPublishedGrades(sem) {
  if (!sem) return false
  const courses = Array.isArray(sem.courses) ? sem.courses : []
  if (courses.length > 0) return true
  const gp = parseNumericScore(sem.semesterGp)
  return gp !== null && gp > 0
}

export const CURRENT_SEMESTER_PLACEHOLDER_ID = '__CURRENT_SEMESTER__'

export function resolveGradeScopes(gradeSnapshot, { currentSemesterName = '', todayStr = '' } = {}) {
  const rawSemesters = Array.isArray(gradeSnapshot?.semesters) ? gradeSnapshot.semesters : []
  const currentName = inferCurrentSemesterName(todayStr, currentSemesterName)
  const currentMeta = parseSemesterMeta(currentName)

  const normalized = rawSemesters.map((sem) => {
    const meta = parseSemesterMeta(sem?.semesterName)
    return {
      sem,
      meta,
      hasGrades: semesterHasPublishedGrades(sem),
      isCurrent: Boolean(
        (currentMeta && meta && currentMeta.key === meta.key) ||
        (!currentMeta && currentName && String(sem?.semesterName || '').trim() === currentName),
      ),
    }
  })

  const matchedCurrent = normalized.find((item) => item.isCurrent) || null
  const currentScope = matchedCurrent
    ? {
        id: matchedCurrent.sem.id,
        semesterName: matchedCurrent.sem.semesterName || currentName,
        shortLabel: '本学期',
        hasGrades: matchedCurrent.hasGrades,
        isPlaceholder: false,
        semester: matchedCurrent.sem,
      }
    : {
        id: CURRENT_SEMESTER_PLACEHOLDER_ID,
        semesterName: currentName,
        shortLabel: '本学期',
        hasGrades: false,
        isPlaceholder: true,
        semester: null,
      }

  const others = normalized
    .filter((item) => !item.isCurrent)
    .sort((a, b) => (b.meta?.order || 0) - (a.meta?.order || 0))
  const latestPrevious = others.find((item) => item.hasGrades) || others[0] || null
  const previousScope = latestPrevious
    ? {
        id: latestPrevious.sem.id,
        semesterName: latestPrevious.sem.semesterName || '上学期',
        shortLabel: '上学期',
        hasGrades: latestPrevious.hasGrades,
        isPlaceholder: false,
        semester: latestPrevious.sem,
      }
    : null

  let defaultScopeId
  if (currentScope.hasGrades) {
    defaultScopeId = currentScope.id
  } else if (previousScope?.hasGrades) {
    defaultScopeId = previousScope.id
  } else if (rawSemesters.length > 0) {
    defaultScopeId = rawSemesters[0].id
  } else {
    defaultScopeId = currentScope.id
  }

  // Options for the full Grades page pill bar: Current -> Previous/History -> All
  const termPills = [
    {
      id: currentScope.id,
      label: currentScope.hasGrades ? `本学期 · ${shortSemesterLabel(currentScope.semesterName)}` : '本学期',
      fullName: currentScope.semesterName,
      isCurrent: true,
      hasGrades: currentScope.hasGrades,
    },
    ...others.map((item, idx) => ({
      id: item.sem.id,
      label: idx === 0 ? `上学期 · ${shortSemesterLabel(item.sem.semesterName)}` : shortSemesterLabel(item.sem.semesterName),
      fullName: item.sem.semesterName,
      isCurrent: false,
      isPrevious: idx === 0,
      hasGrades: item.hasGrades,
    })),
    {
      id: 'ALL',
      label: '全部学期',
      fullName: '全部学期',
      isAll: true,
      hasGrades: normalized.some((item) => item.hasGrades),
    },
  ]

  // Compact options for the Exam-page Grade Companion card: Current / Previous (if any) / All
  const companionOptions = [
    {
      id: currentScope.id,
      label: '本学期',
      fullName: currentScope.semesterName,
      hasGrades: currentScope.hasGrades,
      kind: 'current',
    },
  ]
  if (previousScope) {
    companionOptions.push({
      id: previousScope.id,
      label: '上学期',
      fullName: previousScope.semesterName,
      hasGrades: previousScope.hasGrades,
      kind: 'previous',
    })
  }
  if (rawSemesters.length > 0) {
    companionOptions.push({
      id: 'ALL',
      label: '全部',
      fullName: '全部学期',
      hasGrades: normalized.some((item) => item.hasGrades),
      kind: 'all',
    })
  }

  return {
    currentSemester: currentScope,
    previousSemester: previousScope,
    defaultScopeId,
    termPills,
    companionOptions,
  }
}

function positiveNumericText(raw) {
  const num = parseNumericScore(raw)
  return num !== null && num > 0 ? String(raw).trim() : ''
}

function formatCreditNumber(value) {
  if (!Number.isFinite(value) || value <= 0) return ''
  const rounded = Math.round(value * 100) / 100
  return Number.isInteger(rounded) ? `${rounded}.0` : String(rounded)
}

function computeSemesterMetrics(sem) {
  const courses = Array.isArray(sem?.courses) ? sem.courses : []
  let gpSum = 0
  let gpCreditSum = 0
  let earnedCreditSum = 0
  let totalCreditSum = 0
  for (const course of courses) {
    const credit = parseNumericScore(course?.credits)
    const courseGp = parseNumericScore(course?.gp)
    if (credit !== null && credit > 0) {
      totalCreditSum += credit
      if (course?.passed !== false) earnedCreditSum += credit
      if (courseGp !== null && courseGp >= 0) {
        gpSum += courseGp * credit
        gpCreditSum += credit
      }
    }
  }
  const officialGp = positiveNumericText(sem?.semesterGp)
  const computedGp = gpCreditSum > 0 && gpSum > 0 ? (gpSum / gpCreditSum).toFixed(2) : ''
  const officialCredits = positiveNumericText(sem?.semesterCredits)
  const computedCredits = formatCreditNumber(earnedCreditSum > 0 ? earnedCreditSum : totalCreditSum)
  return {
    semesterGp: officialGp || computedGp || (String(sem?.semesterGp || '').trim() === '0.0' && courses.length === 0 ? '' : String(sem?.semesterGp || '').trim()),
    semesterCredits: officialCredits || computedCredits || '',
  }
}

export function computeGradeSummary(gradeSnapshot, selectedSemesterId = 'ALL') {
  const semesters = Array.isArray(gradeSnapshot?.semesters) ? gradeSnapshot.semesters : []
  if (selectedSemesterId === CURRENT_SEMESTER_PLACEHOLDER_ID) {
    return {
      gp: '—',
      avgScore: '—',
      credits: '—',
      totalCourses: 0,
      failedCourses: 0,
      semesters: [],
      courses: [],
      unpublished: true,
    }
  }
  const activeSemesters = (
    selectedSemesterId && selectedSemesterId !== 'ALL'
      ? semesters.filter((sem) => sem.id === selectedSemesterId)
      : semesters
  ).map((sem) => {
    const resolved = computeSemesterMetrics(sem)
    return {
      ...sem,
      semesterGp: resolved.semesterGp,
      semesterCredits: resolved.semesterCredits,
    }
  })
  const courses = activeSemesters.flatMap((sem) => Array.isArray(sem.courses) ? sem.courses : [])

  let weightedScoreSum = 0
  let weightedCreditSum = 0
  let weightedGpSum = 0
  let weightedGpCreditSum = 0
  let earnedCreditSum = 0
  let totalCreditSum = 0
  let simpleScoreSum = 0
  let simpleScoreCount = 0
  let failedCourses = 0

  for (const course of courses) {
    if (course.passed === false) failedCourses++
    const credit = parseNumericScore(course.credits)
    const courseGp = parseNumericScore(course.gp)
    if (credit !== null && credit > 0) {
      totalCreditSum += credit
      if (course.passed !== false) earnedCreditSum += credit
      if (courseGp !== null && courseGp >= 0) {
        weightedGpSum += courseGp * credit
        weightedGpCreditSum += credit
      }
    }
    const numeric = parseNumericScore(course.scoreText)
    if (numeric !== null) {
      simpleScoreSum += numeric
      simpleScoreCount++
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
  const fallbackGp = weightedGpCreditSum > 0 ? (weightedGpSum / weightedGpCreditSum).toFixed(2) : '—'
  const rawGp = single ? single.semesterGp : gradeSnapshot?.totalGp
  const gp = positiveNumericText(rawGp) || fallbackGp

  const fallbackCredits = formatCreditNumber(earnedCreditSum > 0 ? earnedCreditSum : totalCreditSum) || '—'
  const rawCredits = single ? single.semesterCredits : gradeSnapshot?.totalCredits
  const credits = positiveNumericText(rawCredits) || fallbackCredits

  return {
    gp,
    avgScore,
    credits,
    totalCourses: courses.length,
    failedCourses,
    semesters: activeSemesters,
    courses,
    unpublished: courses.length === 0,
  }
}

const SCORE_BUCKETS = [
  { key: 'excellent', label: '优秀', color: '#34c759' },
  { key: 'good', label: '良好', color: '#3075c3' },
  { key: 'average', label: '中等', color: '#5856d6' },
  { key: 'pass', label: '及格', color: '#ff9500' },
  { key: 'fail', label: '未通过', color: '#ff3b30' },
]

function classifyScoreBucket(course) {
  if (!course) return null
  if (course.passed === false) return 'fail'
  const numeric = parseNumericScore(course.scoreText)
  if (numeric !== null) {
    if (numeric < 60) return 'fail'
    if (numeric >= 90) return 'excellent'
    if (numeric >= 80) return 'good'
    if (numeric >= 70) return 'average'
    return 'pass'
  }
  const label = String(course.scoreText || '').trim().toUpperCase()
  if (['优秀', '优', 'A', 'A+'].includes(label)) return 'excellent'
  if (['良好', '良', 'B+', 'B', 'A-'].includes(label)) return 'good'
  if (['中等', '中', 'C+', 'C', 'B-'].includes(label)) return 'average'
  if (['及格', '合格', '通过', 'D', 'P', 'PASS'].includes(label)) return 'pass'
  if (['不及格', '不合格', 'F', '旷考', '缺考'].includes(label)) return 'fail'
  return null
}

export function computeGradeDistribution(courses, gpText = '') {
  const list = Array.isArray(courses) ? courses : []
  const counts = { excellent: 0, good: 0, average: 0, pass: 0, fail: 0 }
  let scoredCount = 0
  let failedCourses = 0

  for (const course of list) {
    if (course?.passed === false) failedCourses++
    const key = classifyScoreBucket(course)
    if (key) {
      counts[key]++
      scoredCount++
    }
  }

  const buckets = SCORE_BUCKETS.map((item) => ({
    ...item,
    count: counts[item.key],
    share: scoredCount > 0 ? Math.round((counts[item.key] / scoredCount) * 1000) / 10 : 0,
  }))
  const activeBuckets = buckets.filter((item) => item.count > 0)
  const totalCourses = list.length
  const passedCourses = Math.max(0, totalCourses - failedCourses)
  const passRate = totalCourses > 0 ? Math.round((passedCourses / totalCourses) * 100) : 0

  const parsedGp = parseNumericScore(gpText)
  const gpaScale = parsedGp !== null && parsedGp > 4.05 ? 5 : 4
  const gpaRatio = parsedGp !== null && parsedGp >= 0 ? Math.min(1, parsedGp / gpaScale) : 0

  return {
    buckets,
    activeBuckets,
    scoredCount,
    totalCourses,
    passedCourses,
    failedCourses,
    passRate,
    gpaValue: parsedGp,
    gpaScale,
    gpaRatio,
  }
}

function shortSemesterLabel(name) {
  const raw = String(name || '').trim()
  const match = raw.match(/(\d{4})\s*[-—]\s*(\d{4}).*?(第一|第二|1|2)/)
  if (match) {
    const term = match[3] === '第一' || match[3] === '1' ? '上' : '下'
    return `${match[1].slice(-2)}-${match[2].slice(-2)}${term}`
  }
  return raw.length > 8 ? `${raw.slice(0, 7)}…` : raw
}

export function computeSemesterGpaTrend(semesters) {
  const list = Array.isArray(semesters) ? semesters : []
  const valid = []
  for (const sem of list) {
    const resolved = computeSemesterMetrics(sem)
    const gp = parseNumericScore(resolved.semesterGp)
    if (gp !== null && gp > 0) {
      valid.push({
        id: sem.id || sem.semesterName,
        name: sem.semesterName || '',
        label: shortSemesterLabel(sem.semesterName),
        gp,
        gpText: resolved.semesterGp,
      })
    }
  }
  // Academic snapshots list newest semester first; display oldest -> newest.
  const ordered = valid.slice(0, 6).reverse()
  const maxScale = ordered.some((item) => item.gp > 4.05) ? 5 : 4
  return ordered.map((item) => ({
    ...item,
    ratio: Math.min(1, item.gp / maxScale),
  }))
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
