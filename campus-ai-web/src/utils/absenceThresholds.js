export const absenceThresholds = Object.freeze([10, 20, 30, 40, 50])
export const absenceWarningAnchor = 'absence-warnings'

export function highestAbsenceThreshold(hours) {
  return absenceThresholds.filter(level => level <= hours).at(-1)
}

export function validatedAbsenceWarnings(value, semester) {
  if (typeof value?.semester !== 'string' || !value.semester.trim()
      || (semester !== 'CURRENT' && value.semester !== semester)
      || !Number.isSafeInteger(value.missedHours) || value.missedHours < 0
      || !Array.isArray(value.reachedThresholds) || !Array.isArray(value.courses)) {
    throw new Error('提醒响应不完整')
  }
  if (value.unmarkedLessons !== undefined && (!Number.isSafeInteger(value.unmarkedLessons) || value.unmarkedLessons < 0)) {
    throw new Error('待点名课次数不完整')
  }
  return value
}
