import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import {
  computeGradeDistribution,
  computeGradeSummary,
  computeSemesterGpaTrend,
  formatExamCountdown,
  formatExamDate,
  gradeScoreTone,
  partitionExams,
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
