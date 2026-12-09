/** Local-only synthetic attendance statistics for the leadership statistics page. Never used by the build. */
const CLASSES = [
  ['a1f0c3d2-0000-4000-8000-000000000001', '物联网2401班（示例）', '智能制造学院', '物联网'],
  ['a1f0c3d2-0000-4000-8000-000000000002', '物联网2402班（示例）', '智能制造学院', '物联网'],
  ['a1f0c3d2-0000-4000-8000-000000000003', '机电一体化2401班（示例）', '智能制造学院', '机电一体化'],
  ['a1f0c3d2-0000-4000-8000-000000000004', '机电一体化2402班（示例）', '智能制造学院', '机电一体化'],
  ['a1f0c3d2-0000-4000-8000-000000000005', '工业机器人2401班（示例）', '智能制造学院', '工业机器人'],
  ['a1f0c3d2-0000-4000-8000-000000000006', '汽车检测2401班（示例）', '智能制造学院', '汽车检测'],
]
// Per class: students, absence weight, late weight, unmarked weight.
const PROFILE = [[42, 0.062, 0.03, 0.01], [40, 0.021, 0.018, 0], [38, 0.094, 0.041, 0.035], [41, 0.034, 0.02, 0.004], [36, 0.012, 0.01, 0], [39, 0.048, 0.026, 0.012]]
const SURNAMES = '王李张刘陈杨赵黄周吴徐孙胡朱高林何郭马罗'
const GIVEN = ['子涵', '浩然', '欣怡', '宇轩', '梓萱', '俊杰', '雨桐', '博文', '思琪', '一鸣', '嘉怡', '天佑']

function hash(text) { let h = 2166136261; for (const c of text) { h ^= c.charCodeAt(0); h = Math.imul(h, 16777619) } return (h >>> 0) / 4294967295 }
const iso = date => date.toISOString().slice(0, 10)
function addDays(day, n) { const d = new Date(day + 'T00:00:00Z'); d.setUTCDate(d.getUTCDate() + n); return iso(d) }
function weekday(day) { return new Date(day + 'T00:00:00Z').getUTCDay() }

function dayCounts(classIndex, day) {
  const wd = weekday(day)
  if (wd === 0 || wd === 6) return null
  const [students, absent, late, unmarked] = PROFILE[classIndex]
  const lessons = 2 + Math.floor(hash(day + classIndex) * 2)
  const expected = students * lessons
  const wave = 0.75 + hash(classIndex + day) * 0.6 + (wd === 1 ? 0.25 : 0)
  const un = Math.round(expected * unmarked * (hash('u' + day + classIndex) > 0.6 ? 1.8 : 0.2))
  const marked = expected - un
  const ab = Math.round(marked * absent * wave)
  const la = Math.round(marked * late * wave)
  const ex = Math.round(marked * 0.022 * (0.6 + hash('e' + day + classIndex)))
  const el = Math.round(marked * 0.006 * hash('l' + day + classIndex))
  return { expected, marked, unmarked: un, absent: ab, late: la, excused: ex, early_leave: el, on_time: marked - ab - la - ex - el, lessons }
}
const FIELDS = ['expected', 'marked', 'unmarked', 'absent', 'late', 'excused', 'early_leave', 'on_time']
function sum(rows) { const out = Object.fromEntries(FIELDS.map(f => [f, 0])); for (const r of rows) if (r) for (const f of FIELDS) out[f] += r[f]; return out }
const withRate = row => ({ ...row, absence_rate: row.marked ? Math.round(row.absent * 1000 / row.marked) / 10 : null })

export function createTeachingAnalyticsFixture({ today }) {
  const semesterFrom = '2026-09-07'
  const reply = (data, config) => ({ data, status: 200, statusText: 'OK', headers: {}, config })
  function range(params) {
    if (params.semester) return { from: semesterFrom, to: today, semester: '2026-2027学年第一学期（示例）' }
    return { from: params.from || addDays(today, -6), to: params.to || today }
  }
  function classIndexes(params) {
    if (params.classId) return CLASSES.map((c, i) => c[0] === params.classId ? i : -1).filter(i => i >= 0)
    if (params.majorClassId) { const major = CLASSES.find(c => c[0] === params.majorClassId)?.[3]; return CLASSES.map((c, i) => c[3] === major ? i : -1).filter(i => i >= 0) }
    return CLASSES.map((_, i) => i)
  }
  function days(from, to) { const out = []; for (let d = from; d <= to; d = addDays(d, 1)) out.push(d); return out }
  function overview(params) {
    const { from, to, semester } = range(params)
    const indexes = classIndexes(params), list = days(from, to)
    const classes = indexes.map(i => withRate({ class_id: CLASSES[i][0], class_name: CLASSES[i][1], ...sum(list.map(d => dayCounts(i, d))) }))
    const weekly = list.length > 31
    const trend = []
    for (let first = from; first <= to;) {
      let last = first
      if (weekly) { while (weekday(last) !== 0 && last < to) last = addDays(last, 1) }
      const slice = days(first, last)
      trend.push(withRate({ day: first, ...(weekly ? { to: last } : {}), ...sum(slice.flatMap(d => indexes.map(i => dayCounts(i, d)))) }))
      first = addDays(last, 1)
    }
    const total = sum(classes)
    const lessons = list.reduce((n, d) => n + indexes.reduce((m, i) => m + (dayCounts(i, d)?.lessons || 0), 0), 0)
    const students = indexes.reduce((n, i) => n + PROFILE[i][0], 0)
    return { summary: { ...withRate(total), lessons, students }, classes, trend, from, to, denominator: 'MARKED_STUDENT_LESSONS', futureExcluded: true, trendUnit: weekly ? 'WEEK' : 'DAY', ...(semester ? { semester } : {}) }
  }
  function studentsPage(params) {
    const { from, to } = range(params), list = days(from, to)
    const rows = []
    for (const i of classIndexes(params)) {
      const [students, absent] = PROFILE[i]
      const total = sum(list.map(d => dayCounts(i, d)))
      for (let s = 0; s < students; s++) {
        const weight = Math.pow(hash('s' + i + s), 3.2)
        const ab = Math.round(total.absent * weight * 0.18 * (absent > 0.05 ? 1.2 : 0.8))
        const marked = Math.round(total.marked / students)
        const la = Math.round(total.late / students * hash('t' + s))
        const ex = Math.max(0, Math.min(marked - ab - la, Math.round(total.excused / students)))
        const on = Math.max(0, marked - ab - la - ex)
        rows.push(withRate({ student_id: `${i}-${s}`, student_name: SURNAMES[(i * 7 + s) % SURNAMES.length] + GIVEN[(s * 5 + i) % GIVEN.length], student_number: `24${String(i + 1).padStart(2, '0')}${String(s + 1).padStart(3, '0')}`, class_name: CLASSES[i][1], expected: on + ab + la + ex, marked: on + ab + la + ex, unmarked: 0, absent: ab, late: la, excused: ex, early_leave: 0, on_time: on }))
      }
    }
    const search = String(params.search || '').trim()
    const filtered = rows.filter(r => !search || r.student_name.includes(search) || r.student_number.includes(search)).sort((a, b) => b.absent - a.absent || a.student_number.localeCompare(b.student_number))
    const page = Number(params.page || 0), size = 50
    return { items: filtered.slice(page * size, page * size + size), page, total: filtered.length, totalPages: Math.ceil(filtered.length / size), size }
  }
  function lessonsPage(params) {
    const { from, to } = range(params), items = []
    for (const d of days(from, to).reverse()) for (const i of classIndexes(params)) {
      const counts = dayCounts(i, d); if (!counts) continue
      items.push(withRate({ lesson_id: `L-${d}-${i}`, class_id: CLASSES[i][0], class_name: CLASSES[i][1], course: ['电工电子技术', '工程制图', 'PLC 控制', '高等数学'][(i + weekday(d)) % 4] + '（示例）', room: `F${2 + i % 3}-${300 + i}（示例）`, teacher: ['教师甲', '教师乙', '教师丙'][i % 3] + '（示例）', starts_at: `${d}T00:30:00Z`, ends_at: `${d}T02:05:00Z`, finalized: true, started: true, ...counts }))
    }
    const page = Number(params.page || 0)
    return { items: items.slice(page * 20, page * 20 + 20), page, total: items.length, totalPages: Math.ceil(items.length / 20), size: 20 }
  }
  function teachersPage(params) {
    const o = overview(params)
    const items = ['教师甲', '教师乙', '教师丙'].map((name, k) => withRate({ teacher_key: `account:${k + 11}`, teacher: name + '（示例）', lessons: 18 + k * 4, classes: 2, ...sum(o.classes.filter((_, i) => i % 3 === k)) }))
    return { items, page: 0, total: items.length, totalPages: 1, size: 50 }
  }
  function absences(body) {
    const minimum = body.criteria?.minimumHours || 10
    const all = studentsPage({ semester: 'CURRENT' }).items.map(r => ({ studentId: r.student_id, name: r.student_name, className: r.class_name, missedHours: r.absent * 2 })).filter(r => r.missedHours >= minimum)
    return { semester: '2026-2027学年第一学期（示例）', criteria: { minimumHours: minimum }, items: all.slice(0, 5), total: all.length, page: 0, totalPages: Math.ceil(all.length / 5) || 0, unknownAbsenceRecords: 0 }
  }
  function registerOptions() {
    const courses = ['电工电子技术（示例）', '工程制图（示例）', 'PLC 控制（示例）', '高等数学（示例）'].map((name, idx) => ({
      id: `course-${idx + 1}`, name, semester: '2026-2027学年第一学期（示例）',
    }))
    return {
      currentSemester: '2026-2027学年第一学期（示例）',
      semesters: [{ name: '2026-2027学年第一学期（示例）', from: semesterFrom, to: today }],
      classes: CLASSES.map(([id, name, college]) => ({ id, name, college })),
      courses,
    }
  }
  function registerPage(body) {
    const f = body?.filter || {}
    const targetStatus = f.status && f.status !== 'ALL' ? f.status : null
    const allStudents = studentsPage({ semester: 'CURRENT', classId: f.classId || undefined }).items
    const statuses = ['ABSENT', 'LATE', 'EARLY_LEAVE', 'EXCUSED', 'UNKNOWN', 'ON_TIME']
    const items = allStudents.slice(0, 24).map((s, idx) => {
      const st = targetStatus || statuses[idx % statuses.length]
      return {
        lessonId: `L-${today}-${idx % CLASSES.length}`,
        lesson_id: `L-${today}-${idx % CLASSES.length}`,
        courseId: `course-${(idx % 4) + 1}`,
        course: ['电工电子技术', '工程制图', 'PLC 控制', '高等数学'][idx % 4] + '（示例）',
        semester: '2026-2027学年第一学期（示例）',
        teacher: ['教师甲', '教师乙', '教师丙'][idx % 3] + '（示例）',
        classId: CLASSES[idx % CLASSES.length][0],
        className: s.class_name,
        studentId: s.student_id,
        studentNumber: s.student_number,
        studentName: s.student_name,
        startsAt: `${today}T00:30:00Z`,
        endsAt: `${today}T02:05:00Z`,
        status: st,
        leaveType: st === 'EXCUSED' ? 'SICK' : 'NONE',
        started: true,
        finalized: st !== 'UNKNOWN',
        absenceHours: st === 'ABSENT' ? 2 : null,
      }
    })
    const o = overview({ semester: f.semester ? 'CURRENT' : undefined, from: f.from, to: f.to, classId: f.classId || undefined })
    return {
      items,
      page: Number(body?.page || 0),
      total: items.length,
      totalPages: 1,
      size: 20,
      scope: f.classId ? (CLASSES.find(c => c[0] === f.classId)?.[1] || '指定班级') : '全部授权班级',
      filter: { ...f, from: o.from, to: o.to },
      summary: { ...o.summary, future: 0 },
    }
  }
  return {
    adapter(config) {
      const url = config.url, params = config.params || {}
      if (url === '/api/teaching/analytics/options') return reply(CLASSES.map(([id, name, college, major]) => ({ id, name, college, major })), config)
      if (url === '/api/teaching/analytics') return reply(overview(params), config)
      if (url === '/api/teaching/analytics/students') return reply(studentsPage(params), config)
      if (url === '/api/teaching/analytics/lessons') return reply(lessonsPage(params), config)
      if (url === '/api/teaching/analytics/teachers') return reply(teachersPage(params), config)
      if (url === '/api/teaching/register/absences') return reply(absences(typeof config.data === 'string' ? JSON.parse(config.data) : config.data || {}), config)
      if (url === '/api/teaching/register/options') return reply(registerOptions(), config)
      if (url === '/api/teaching/register/page') return reply(registerPage(typeof config.data === 'string' ? JSON.parse(config.data) : config.data || {}), config)
      return null
    },
  }
}
