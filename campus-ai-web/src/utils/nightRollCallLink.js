import { validPickerDate } from './datePicker.js'
import { isEnrollmentId } from './teachingIds.js'

const housingGuide = 'https://zs.tsguas.edu.cn/info/1006/1847.htm'
export const nightRollCallPath = '/zhongde-attendance/night-roll-call'
export const nightRollCallAlias = '/night-roll-call'

export function nightRollCallDate(value) {
  return validPickerDate(value) && value >= '2000-01-01' && value <= '2100-12-31' ? value : ''
}

export function nightRollCallUrl(target) {
  if (!['STUDENT', 'COUNSELOR', 'SECRETARY', 'ADMIN'].includes(target?.view)) return ''
  const date = nightRollCallDate(target.date)
  if ((target.date != null && target.date !== '' && !date)
      || (target.classId && (target.view === 'STUDENT' || !date || !isEnrollmentId(target.classId)))) return ''
  const query = new URLSearchParams({ view: target.view })
  if (date) query.set('date', date)
  if (target.classId) query.set('classId', target.classId)
  return nightRollCallPath + '?' + query
}

export function nightRollCallHousingGuide(target) {
  return target?.housingGuide === housingGuide ? housingGuide : ''
}
