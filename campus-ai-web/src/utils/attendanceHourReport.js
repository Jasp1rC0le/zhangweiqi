const reportKinds = new Set(['ABSENCE_REPORT','LEAVE_HOURS_REPORT'])
const leaveLabels = {PERSONAL:'事假',OFFICIAL:'公假',SICK:'病假',UNSPECIFIED:'未分类请假'}
const finite = value => typeof value === 'number' && Number.isFinite(value) && value >= 0
const displayNumber = value => finite(value) ? String(Math.round(value * 100) / 100) : '待核对'

export function attendanceHourReport(facts, query = {}) {
  if (!reportKinds.has(facts?.type)) return null
  const leave = facts.type === 'LEAVE_HOURS_REPORT'
  const label = leave ? `获批${leaveLabels[query.leaveType] || '请假'}` : '旷课'
  const report = facts.report || {}
  const criteria = report.criteria || query.absenceCriteria || {}
  const planLabel = facts.denominatorBasis === 'IMPORTED_SEMESTER_SCHEDULE' ? '已导入学期计划' : '学期计划'
  const conditions = []
  if (finite(criteria.minimumHours)) conditions.push(`累计${label}至少 ${displayNumber(criteria.minimumHours)} 课时`)
  if (finite(criteria.courseDenominator) && criteria.courseDenominator > 0) {
    const numerator = criteria.courseNumerator ?? 1
    if (finite(numerator)) conditions.push(`单门课${label}${criteria.inclusiveRatio ? '达到' : '超过'}${planLabel}课时的 ${displayNumber(numerator)}/${displayNumber(criteria.courseDenominator)}`)
  }
  const count = finite(facts.summary?.students) ? facts.summary.students : finite(report.total) ? report.total : null
  return {
    label, count, leave, planLabel, ratioUnverified: Boolean(criteria.courseDenominator) && facts.denominatorComplete === false,
    condition: conditions.join(criteria.either ? '，或' : '，且'),
    basis: `${leave ? '已开课获批请假课时' : '已确认旷课课时'} / 该生单门课${planLabel}课时`,
    completeness: facts.denominatorComplete === false ? '仅按已导入课表计算，学期总课时待核验；不作为正式达线提醒。' : '',
    unknownHours: leave ? report.unknownHourRecords : report.unknownAbsenceRecords,
    unknownSchedules: report.unknownSchedules,
  }
}

export function attendanceCourseHoursText(course, facts, query) {
  const report = attendanceHourReport(facts, query)
  if (!report) return ''
  const hours = report.leave ? course.hours : course.missedHours
  const planned = course.scheduledHours
  const percentage = finite(hours) && finite(planned) && planned > 0
    ? ` · ${displayNumber(hours / planned * 100)}%` : ''
  return `${report.label} ${displayNumber(hours)} / ${report.planLabel} ${displayNumber(planned)} 课时${percentage}`
}

export function attendanceStudentHoursText(row, facts, query) {
  const report = attendanceHourReport(facts, query)
  if (!report) return ''
  const hours = report.leave ? row.hours : row.missedHours
  const unknown = report.leave ? row.unknownHourRecords : row.unknownAbsenceRecords
  return `${report.label} ${displayNumber(hours)} 课时${finite(unknown) && unknown > 0 ? ` · ${unknown} 条课时待核对` : ''}`
}
