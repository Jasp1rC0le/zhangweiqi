const states = new Set(['LINKED', 'UNLINKED', 'CLASS_REVIEW', 'DISABLED', 'UNAVAILABLE'])
const unavailable = () => ({ state: 'UNAVAILABLE', comparison: null })
const issueText = Object.freeze({
  PROFILE_INCOMPLETE: '教务还缺姓名或学号。',
  MEMBERSHIP_REVIEW: '考勤名单暂无有效在读记录。',
  ACTIVE_ROSTER_MISSING: '考勤名单暂未收录你的学号。',
  ROSTER_AMBIGUOUS: '考勤名单中有重复学籍。',
  NAME_MISMATCH: '教务姓名与考勤名单不一致。',
  COLLEGE_MISMATCH: '教务学院与考勤名单不一致。',
  CLASS_ALIAS_AMBIGUOUS: '教务班级简称对应多个考勤班级。',
  CLASS_MISMATCH: '教务班级与考勤名单不一致。',
  ADMIN_UNBOUND: '此学籍的考勤关联已解除。',
})
const hasIssue = issue => typeof issue === 'string' && Object.hasOwn(issueText, issue)

function attendanceState(state, issue) {
  return state === 'UNLINKED' && hasIssue(issue)
    ? { state, comparison: null, issue }
    : { state, comparison: null }
}

// The schedule receipt is independent: an invalid optional diagnostic must not hide a committed schedule.
export function academicAttendanceReport(value, expectedImported) {
  if (value == null) return null // Compatible with a previously deployed backend.
  if (!states.has(value.state)) return unavailable()
  if (value.state !== 'LINKED') return value.comparison == null ? attendanceState(value.state, value.issue) : unavailable()
  const c = value.comparison
  if (!c || !Number.isInteger(expectedImported) || expectedImported < 1 || expectedImported > 3600 ||
      ['imported', 'attendance', 'matched', 'importedOnly', 'attendanceOnly'].some(key => !Number.isInteger(c[key]) || c[key] < 0 || c[key] > 5000) ||
      c.imported !== expectedImported || c.matched + c.importedOnly !== c.imported || c.matched + c.attendanceOnly !== c.attendance) return unavailable()
  return { state: 'LINKED', comparison: { imported: c.imported, attendance: c.attendance, matched: c.matched, importedOnly: c.importedOnly, attendanceOnly: c.attendanceOnly } }
}

export function academicAttendanceAccessReport(value, recordedIssue) {
  if (value?.enabled === false) return { state: 'DISABLED', comparison: null }
  if (value?.enabled !== true || !Array.isArray(value.views)) return unavailable()
  return attendanceState(value.views.includes('STUDENT') ? 'LINKED' : 'UNLINKED', recordedIssue)
}

export function academicAttendanceIssueText(value) {
  return value?.state === 'UNLINKED' && hasIssue(value.issue) ? issueText[value.issue] : ''
}

export function academicAttendanceLabel(value) {
  return { LINKED: '考勤已关联', UNLINKED: '本人考勤暂未开通', CLASS_REVIEW: '班级待核对', DISABLED: '考勤暂未启用', UNAVAILABLE: '考勤核对暂未完成' }[value?.state] || ''
}
