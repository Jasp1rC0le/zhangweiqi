const deadlineClock = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
})

export function deviceReviewTime(value) {
  return deadlineClock.format(new Date(value))
}

export function deviceReviewRemainingMs({ expiresAt, serverNow }) {
  if (expiresAt == null && serverNow == null) return Infinity
  if (typeof expiresAt !== 'string' || typeof serverNow !== 'string') return NaN
  return Date.parse(expiresAt) - Date.parse(serverNow)
}

export function sameDeviceReviewStudent(first, second) {
  return first.studentId && second.studentId ? first.studentId === second.studentId : first.id === second.id
}

export function validDeviceReview(value, pendingStatus, roundEndsAt) {
  const { deviceReviewCode: code, deviceReviewExpiresAt: expiresAt, deviceReviewComplete: complete } = value
  if (complete !== undefined && typeof complete !== 'boolean') return false
  if (complete) return value.status === pendingStatus && code == null && expiresAt == null
  if (code == null) return expiresAt == null
  if (value.status !== pendingStatus || typeof code !== 'string' || !/^[0-9]{6}$/.test(code)) return false
  if (expiresAt == null) return true
  const deadline = Date.parse(expiresAt)
  return typeof expiresAt === 'string' && Number.isFinite(deadline)
    && (roundEndsAt == null || deadline <= Date.parse(roundEndsAt))
}
