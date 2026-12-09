export const LEAVE_TYPES = Object.freeze({ PERSONAL: '事假', OFFICIAL: '公假', SICK: '病假', UNSPECIFIED: '未分类' })
export const leaveTypeLabel = value => LEAVE_TYPES[value] || '未分类'

export const isCourseLeave = kind => kind === 'LEAVE' || kind === 'LEAVE_APPEAL'
export const courseRequestKind = item => item.leaveAppeal && item.kind === 'LEAVE' ? 'LEAVE_APPEAL' : item.kind
export const courseRequestLabel = item => courseRequestKind(item) === 'LEAVE_APPEAL' ? '申诉请假 · ' + leaveTypeLabel(item.leaveType)
  : item.kind === 'LEAVE_CANCEL' ? '销假申请' : item.kind === 'LEAVE' ? leaveTypeLabel(item.leaveType) + '申请' : '考勤更正'
