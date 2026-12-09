import test from 'node:test'
import assert from 'node:assert/strict'
import { academicAttendanceAccessReport, academicAttendanceReport, academicAttendanceLabel, academicAttendanceIssueText } from '../src/utils/schoolAcademicAttendance.js'

const link = { state: 'LINKED', comparison: { imported: 130, attendance: 125, matched: 120, importedOnly: 10, attendanceOnly: 5 } }
test('academic reconciliation preserves full-semester totals instead of the currently shown week', () => {
  const result = academicAttendanceReport(link, 130)
  assert.deepEqual(result, link); assert.notEqual(result.comparison, link.comparison)
  assert.equal(academicAttendanceLabel(result), '考勤已关联')
})
test('forged mismatched negative incomplete or fractional counters cannot be shown as linked', () => {
  for (const comparison of [null, {}, { ...link.comparison, imported: 3 }, { ...link.comparison, attendanceOnly: -1 }, { ...link.comparison, matched: 120.5 }, { ...link.comparison, attendance: 6000 }, { ...link.comparison, importedOnly: 9 }])
    assert.deepEqual(academicAttendanceReport({ state: 'LINKED', comparison }, 130), { state: 'UNAVAILABLE', comparison: null })
})
test('non-linked statuses never carry private course counters or imply a permission grant', () => {
  for (const state of ['UNLINKED', 'CLASS_REVIEW', 'DISABLED', 'UNAVAILABLE']) {
    assert.deepEqual(academicAttendanceReport({ state, comparison: null }, 130), { state, comparison: null })
    assert.equal(academicAttendanceReport({ state, comparison: link.comparison }, 130).state, 'UNAVAILABLE')
    assert.ok(academicAttendanceLabel({ state }))
  }
  assert.equal(academicAttendanceReport({ state: 'TEACHER' }, 130).state, 'UNAVAILABLE')
  assert.equal(academicAttendanceReport(undefined, 130), null)
})
test('recovery shows only the current student grant and supplies no lesson comparison', () => {
  assert.deepEqual(academicAttendanceAccessReport({ enabled: true, views: ['STUDENT'] }), { state: 'LINKED', comparison: null })
  assert.equal(academicAttendanceAccessReport({ enabled: true, views: ['TEACHER'] }).state, 'UNLINKED')
  assert.equal(academicAttendanceAccessReport({ enabled: false, views: [] }).state, 'DISABLED')
  assert.equal(academicAttendanceAccessReport({ enabled: true, views: 'STUDENT' }).state, 'UNAVAILABLE')
})
test('only a known issue explains an unlinked account and a later grant clears the old reason', () => {
  const issue = 'ACTIVE_ROSTER_MISSING'
  const direct = academicAttendanceReport({ state: 'UNLINKED', comparison: null, issue }, 130)
  const recovered = academicAttendanceAccessReport({ enabled: true, views: [] }, issue)
  assert.deepEqual(direct, recovered)
  assert.equal(academicAttendanceIssueText(recovered), '考勤名单暂未收录你的学号。')
  assert.equal(academicAttendanceIssueText(academicAttendanceAccessReport({ enabled: true, views: ['STUDENT'] }, issue)), '')
  assert.equal(academicAttendanceIssueText({ state: 'UNLINKED', issue: [issue] }), '')
  assert.equal(academicAttendanceIssueText({ state: 'UNLINKED', issue: '__proto__' }), '')
})
