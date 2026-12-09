import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import {
  CURRENT_SEMESTER_PLACEHOLDER_ID,
  computeGradeDistribution,
  computeGradeSummary,
  computeSemesterGpaTrend,
  formatExamCountdown,
  formatExamDate,
  gradeScoreTone,
  partitionExams,
  resolveGradeScopes,
} from '../src/utils/studentAcademic.js'

test('formatExamDate and formatExamCountdown produce expected Chinese labels and tones', () => {
  assert.equal(formatExamDate('2026-12-22'), '12月22日 周二')
  assert.equal(formatExamDate('invalid'), 'invalid')
  assert.deepEqual(formatExamCountdown('2026-12-09', '2026-12-09'), { label: '今天', days: 0, tone: 'urgent' })
  assert.deepEqual(formatExamCountdown('2026-12-10', '2026-12-09'), { label: '明天', days: 1, tone: 'urgent' })
  assert.deepEqual(formatExamCountdown('2026-12-14', '2026-12-09'), { label: '5天后', days: 5, tone: 'soon' })
  assert.deepEqual(formatExamCountdown('2026-12-25', '2026-12-09'), { label: '16天后', days: 16, tone: 'normal' })
  assert.deepEqual(formatExamCountdown('2026-12-01', '2026-12-09'), { label: '已结束', days: -8, tone: 'past' })
})

test('partitionExams splits upcoming and finished exams and sorts them cleanly', () => {
  const { upcoming, finished } = partitionExams(
    [
      { courseName: '大学英语III', date: '2026-12-25', startTime: '09:00', endTime: '11:00', place: 'D-204', finished: false },
      { courseName: '计算机原理', date: '2026-12-11', startTime: '14:00', endTime: '16:00', place: 'F2-418', finished: false },
      { courseName: '概率论', date: '2026-12-05', startTime: '08:30', endTime: '10:30', place: 'D-210', finished: false },
      { courseName: '大学物理II', date: '2026-12-12', startTime: '10:00', endTime: '12:00', place: 'D-109', finished: true },
    ],
    '2026-12-09',
  )
  assert.deepEqual(upcoming.map((e) => e.courseName), ['计算机原理', '大学英语III'])
  assert.equal(upcoming[0].timeRange, '14:00–16:00')
  assert.equal(upcoming[0].countdown.label, '2天后')
  assert.deepEqual(finished.map((e) => e.courseName), ['大学物理II', '概率论'])
})

test('computeGradeSummary calculates credit-weighted average and filters by semester', () => {
  const snapshot = {
    totalGp: '3.78',
    totalCredits: '42.0',
    semesters: [
      {
        id: '101',
        semesterName: '2025-2026学年 第一学期',
        semesterGp: '3.90',
        semesterCredits: '6.0',
        courses: [
          { id: '1', courseName: 'Python程序设计', credits: '4.0', gp: '4.0', scoreText: '95', passed: true },
          { id: '2', courseName: '大学英语', credits: '2.0', gp: '3.3', scoreText: '83', passed: true },
        ],
      },
      {
        id: '100',
        semesterName: '2024-2025学年 第二学期',
        semesterGp: '3.50',
        semesterCredits: '2.0',
        courses: [
          { id: '3', courseName: '大学体育', credits: '1.0', gp: '4.0', scoreText: '优秀', passed: true },
          { id: '4', courseName: '线性代数', credits: '1.0', gp: '0', scoreText: '52', passed: false },
        ],
      },
    ],
  }

  const all = computeGradeSummary(snapshot, 'ALL')
  assert.equal(all.gp, '3.78')
  assert.equal(all.credits, '42.0')
  assert.equal(all.avgScore, '85.4')
  assert.equal(all.failedCourses, 1)

  const term = computeGradeSummary(snapshot, '101')
  assert.equal(term.gp, '3.90')
  assert.equal(term.credits, '6.0')
  assert.equal(term.avgScore, '91.0')

  assert.equal(gradeScoreTone({ scoreText: '95', passed: true }), 'high')
  assert.equal(gradeScoreTone({ scoreText: '优秀', passed: true }), 'high')
  assert.equal(gradeScoreTone({ scoreText: '83', passed: true }), 'normal')
  assert.equal(gradeScoreTone({ scoreText: '52', passed: false }), 'fail')

  const dist = computeGradeDistribution(all.courses, all.gp)
  assert.equal(dist.scoredCount, 4)
  assert.equal(dist.passedCourses, 3)
  assert.equal(dist.passRate, 75)
  assert.equal(dist.gpaScale, 4)
  assert.deepEqual(dist.activeBuckets.map((b) => [b.key, b.count]), [['excellent', 2], ['good', 1], ['fail', 1]])

  const trend = computeSemesterGpaTrend(snapshot.semesters)
  assert.deepEqual(trend.map((t) => [t.label, t.gp]), [['24-25下', 3.5], ['25-26上', 3.9]])
})

test('resolveGradeScopes prioritizes current semester and falls back to previous while keeping current selectable', () => {
  const snapshotWithoutCurrent = {
    totalGp: '3.68',
    totalCredits: '42.5',
    semesters: [
      {
        id: '2025-2026-2',
        semesterName: '2025-2026学年第二学期',
        semesterGp: '3.82',
        semesterCredits: '22.0',
        courses: [{ id: 'c1', courseName: '高数下', credits: '5.0', gp: '4.0', scoreText: '93', passed: true }],
      },
      {
        id: '2025-2026-1',
        semesterName: '2025-2026学年第一学期',
        semesterGp: '3.52',
        semesterCredits: '20.5',
        courses: [{ id: 'c2', courseName: '高数上', credits: '5.0', gp: '3.7', scoreText: '88', passed: true }],
      },
    ],
  }

  const fallback = resolveGradeScopes(snapshotWithoutCurrent, {
    currentSemesterName: '2026-2027学年第一学期',
    todayStr: '2026-12-09',
  })
  assert.equal(fallback.currentSemester.id, CURRENT_SEMESTER_PLACEHOLDER_ID)
  assert.equal(fallback.currentSemester.hasGrades, false)
  assert.equal(fallback.defaultScopeId, '2025-2026-2')
  assert.deepEqual(
    fallback.companionOptions.map((o) => [o.label, o.id]),
    [['本学期', CURRENT_SEMESTER_PLACEHOLDER_ID], ['上学期', '2025-2026-2'], ['全部', 'ALL']],
  )
  const unpublishedSummary = computeGradeSummary(snapshotWithoutCurrent, CURRENT_SEMESTER_PLACEHOLDER_ID)
  assert.equal(unpublishedSummary.gp, '—')
  assert.equal(unpublishedSummary.unpublished, true)

  const snapshotWithCurrent = {
    ...snapshotWithoutCurrent,
    semesters: [
      {
        id: '2026-2027-1',
        semesterName: '2026-2027学年第一学期',
        semesterGp: '3.95',
        semesterCredits: '18.0',
        courses: [{ id: 'c0', courseName: '计算机原理', credits: '4.0', gp: '4.0', scoreText: '95', passed: true }],
      },
      ...snapshotWithoutCurrent.semesters,
    ],
  }
  const activeCurrent = resolveGradeScopes(snapshotWithCurrent, {
    currentSemesterName: '2026-2027学年第一学期',
    todayStr: '2026-12-09',
  })
  assert.equal(activeCurrent.currentSemester.id, '2026-2027-1')
  assert.equal(activeCurrent.currentSemester.hasGrades, true)
  assert.equal(activeCurrent.defaultScopeId, '2026-2027-1')
  assert.equal(activeCurrent.previousSemester?.id, '2025-2026-2')
})

test('Apple HIG student hub components compile cleanly and remove expired notice wall', () => {
  for (const rel of [
    '../src/components/StudentAcademicSyncDialog.vue',
    '../src/components/StudentExamsPanel.vue',
    '../src/components/StudentGradesPanel.vue',
    '../src/components/TeachingChangeNotices.vue',
    '../src/views/TeachingView.vue',
  ]) {
    const code = readFileSync(new URL(rel, import.meta.url), 'utf8')
    const { descriptor, errors } = parse(code)
    assert.deepEqual(errors, [], `${rel} SFC parse errors`)
    compileScript(descriptor, { id: rel })
    const compiled = compileTemplate({ source: descriptor.template.content, id: rel, filename: rel })
    assert.deepEqual(compiled.errors, [], `${rel} template compile errors`)
  }

  const teaching = readFileSync(new URL('../src/views/TeachingView.vue', import.meta.url), 'utf8')
  assert.doesNotMatch(teaching, /class="teaching-notices"/)
  assert.doesNotMatch(teaching, /下节课提醒/)
  assert.match(teaching, /<TeachingChangeNotices[^>]+hide-empty/)
  assert.match(teaching, /<StudentExamsPanel/)
  assert.match(teaching, /<StudentGradesPanel/)
  assert.match(teaching, /<StudentAcademicSyncDialog/)
})
