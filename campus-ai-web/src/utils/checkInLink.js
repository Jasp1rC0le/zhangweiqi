import { shallowRef } from 'vue'
import { nightRollCallAlias, nightRollCallDate, nightRollCallPath, nightRollCallUrl } from './nightRollCallLink.js'

export const classCheckInPath = '/class-check-in'
export const rollCallRosterAnchor = 'roll-call-roster'
export const teacherCheckInChannel = 'campthink-classroom-rounds'
export const checkInLinkGeneration = shallowRef(0)
export const CHECK_IN_METHOD_LABELS = Object.freeze({
  QR: '扫码签到',
  LOCATION: '位置签到',
  PATTERN: '手势签到',
  PASSWORD: '密码签到',
})

export function checkInReceiptMethodLabel(receipt) {
  const label = CHECK_IN_METHOD_LABELS[checkInMethod(receipt?.method)]
  if (!label || receipt.method === 'LOCATION') return label || ''
  const location = receipt.locationRequired === true ? '已启用范围核验'
    : receipt.locationRequired === false ? '未启用范围核验' : '范围核验未记录'
  return `${label} · ${location}`
}
const proofKey = 'campthink-class-check-in'
const uuid = '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}'
const uuidPattern = new RegExp(`^${uuid}$`)
const code = '[a-zA-Z0-9_-]{43}'
const codePattern = new RegExp(`^${code}$`)
const fragmentPattern = new RegExp(`^#checkin=(${uuid})\\.(${uuid})\\.(${code})$`)
const returnPattern = new RegExp(`^#checkin-return=(${uuid})\\.(${uuid})\\.(${code}|expired)\\.(\\d{1,16})$`)
let pending
const linkLifetimeMs = 60_000
const elapsedDeadlines = new WeakMap()

export function scannedCheckInHash(value, origin) {
  if (typeof value !== 'string' || value.length > 512) return ''
  try {
    const url = new URL(value)
    return url.origin === origin && !url.username && !url.password && url.pathname === classCheckInPath &&
      !url.search && fragmentPattern.test(url.hash) ? url.hash : ''
  } catch {
    return ''
  }
}

export function parseCheckInQrHash(hash) {
  const match = fragmentPattern.exec(hash)
  if (!match) return null
  const [, lessonId, roundId, token] = match
  return { lessonId, roundId, token }
}

export function qrCodeWindow(token) {
  if (typeof token !== 'string' || !codePattern.test(token)) return null
  // The first byte identifies a time window. The server still verifies the QR signature.
  return atob(token.replaceAll('-', '+').replaceAll('_', '/') + '=').charCodeAt(0)
}

export function qrCodeExpiresAt(token, round) {
  const timing = round?.qrTiming
  const windowIndex = qrCodeWindow(token)
  if (round?.method !== 'QR' || !timing || windowIndex === null) return null
  const { intervalSeconds, validWindows } = timing
  const started = Date.parse(timing.startedAt)
  const roundEnd = Date.parse(round.expiresAt)
  if (!Number.isFinite(started) || !(roundEnd > started)
      || !Number.isSafeInteger(intervalSeconds) || intervalSeconds <= 0
      || !Number.isSafeInteger(validWindows) || validWindows <= 0) return null
  return Math.min(roundEnd, started + (windowIndex + validWindows) * intervalSeconds * 1000)
}

export const checkInLessonId = value => typeof value === 'string' && uuidPattern.test(value) ? value : ''
export function notifyTeacherCheckInChange(lessonId) {
  if (!checkInLessonId(lessonId) || typeof BroadcastChannel !== 'function') return
  let channel
  try {
    channel = new BroadcastChannel(teacherCheckInChannel)
    channel.postMessage(lessonId)
  } catch {
    // The receiving page also reads the confirmed server state on its next poll.
  } finally {
    channel?.close()
  }
}
export const checkInMethod = value => typeof value === 'string' && Object.hasOwn(CHECK_IN_METHOD_LABELS, value) ? value : ''
export const checkInProgressFocus = value => ['CURRENT', 'PREVIOUS', 'PENDING'].includes(value) ? value : ''
export const checkInCourseName = value => typeof value === 'string' && value.trim().length <= 100 ? value.trim() : ''

export function matchingCheckInCourses(lessons, name) {
  const key = title => title.normalize('NFKC').replace(/\s+/g, '').toLowerCase()
  const target = key(checkInCourseName(name))
  if (!target) return lessons
  const exact = lessons.filter(lesson => key(lesson.course) === target)
  return exact.length ? exact : lessons.filter(lesson => key(lesson.course).includes(target))
}
export const classCheckInUrl = (lessonId, method) => {
  const id = checkInLessonId(lessonId)
  if (!id) return classCheckInPath
  const choice = checkInMethod(method)
  return `${classCheckInPath}?lesson=${id}${choice ? '&method=' + choice : ''}`
}
export function studentCheckInUrl(lessonId) {
  const id = checkInLessonId(lessonId)
  return id ? classCheckInPath + '?resume=' + id : classCheckInPath
}

export function checkInSessionReturn(query) {
  if (query?.checkInRecovery === 'classroom' && checkInLessonId(query.lesson)) {
    return { href: studentCheckInUrl(query.lesson), label: '返回课堂签到' }
  }
  if (query?.checkInRecovery === 'night') {
    const date = nightRollCallDate(query.date)
    if (date) return { href: nightRollCallUrl({ view: 'STUDENT', date }), label: '返回晚点名' }
  }
  return null
}

export function checkInLoginQuery(lessonId, method, resume) {
  const query = { reauth: '1', checkIn: '1' }
  const id = checkInLessonId(lessonId)
  if (id) {
    query.lesson = id
    const choice = checkInMethod(method)
    if (choice) query.method = choice
  } else if (checkInLessonId(resume)) {
    query.resume = resume
  }
  return query
}
export function sessionReauthenticationQuery({ pathname, search }) {
  const path = pathname.endsWith('/') ? pathname.slice(0, -1) : pathname
  const params = new URLSearchParams(search)
  const single = name => {
    const values = params.getAll(name)
    return values.length === 1 ? values[0] : undefined
  }
  if (path === classCheckInPath) return checkInLoginQuery(single('lesson'), single('method'), single('resume'))
  if ((path === nightRollCallPath || path === nightRollCallAlias)
    && (!params.has('view') || single('view') === 'STUDENT')) {
    const date = nightRollCallDate(single('date'))
    return { reauth: '1', checkIn: 'night', ...(date ? { date } : {}) }
  }
  return { reauth: '1' }
}

export function sessionReauthenticationPath(location) {
  return '/login?' + new URLSearchParams(sessionReauthenticationQuery(location))
}
export function studentAttendanceUrl(lessonId) {
  const id = checkInLessonId(lessonId)
  const url = '/zhongde-attendance?view=STUDENT&self=1'
  return id ? url + '&lesson=' + id : url
}

export const rollCallRosterFilter = value => value === 'all' ? 'ALL' : value === 'pending' ? 'UNKNOWN'
  : value === 'review' ? 'DEVICE_REVIEW' : ''

export function teacherRollCallUrl(lessonId, roster, classId) {
  const id = checkInLessonId(lessonId)
  const url = '/zhongde-attendance?view=TEACHER&tool=roll-call'
  if (!id) return url
  const rosterClass = roster === 'review' && checkInLessonId(classId)
  const scope = rosterClass ? '&rosterClass=' + rosterClass : ''
  return url + '&lesson=' + id + (rollCallRosterFilter(roster)
    ? '&roster=' + roster + scope + '#' + rollCallRosterAnchor : '')
}

export function validatedTeacherCheckInStatus(data, lessonId) {
  if (!checkInLessonId(lessonId) || data?.lessonId !== lessonId || typeof data.course !== 'string'
    || typeof data.open !== 'boolean' || ![data.onTime, data.unknown].every(count => Number.isSafeInteger(count) && count >= 0)
    || (data.finalized !== undefined && (typeof data.finalized !== 'boolean'
      || (data.finalized && (data.open || data.activeMethodLabel !== null))))
    || (data.revision !== undefined && (!Number.isSafeInteger(data.revision) || data.revision < 0))
    || (data.roundEnded !== undefined && (typeof data.roundEnded !== 'boolean'
      || (data.roundEnded && data.activeMethodLabel !== null)))
    || (data.activeRoundId != null && (!checkInLessonId(data.activeRoundId) || data.activeMethodLabel === null))
    || (data.deviceReviewCount !== undefined && (!Number.isSafeInteger(data.deviceReviewCount) || data.deviceReviewCount < 0
      || (data.deviceReviewCount > 0 && !data.activeRoundId)))
    || (data.deviceReviewFingerprint != null && (typeof data.deviceReviewFingerprint !== 'string'
      || !/^[a-f0-9]{64}$/.test(data.deviceReviewFingerprint) || !(data.deviceReviewCount > 0)))
    || (data.activeMethodLabel !== null && !Object.values(CHECK_IN_METHOD_LABELS).includes(data.activeMethodLabel))) {
    throw new Error('签到状态读取不完整')
  }
  return data
}

export function validatedTeacherCheckInProgress(data, lessonId, includePending) {
  const count = value => Number.isSafeInteger(value) && value >= 0
  const receipt = item => checkInLessonId(item?.roundId) && checkInMethod(item.method) && count(item.signedCount)
    && (item.locationRequired == null || typeof item.locationRequired === 'boolean')
  const now = Date.parse(data?.serverNow)
  const start = Date.parse(data?.startsAt), end = Date.parse(data?.endsAt)
  const hasLessonContext = data?.className != null || data?.startsAt != null || data?.endsAt != null
  if (!checkInLessonId(lessonId) || data?.lessonId !== lessonId || typeof data.course !== 'string'
    || !Number.isFinite(now) || typeof data.active !== 'boolean' || !count(data.pending) || data.pending > 2000
    || (data.revision !== undefined && !count(data.revision))
    || (hasLessonContext && (typeof data.className !== 'string' || !Number.isFinite(start) || !(end > start)))
    || (data.currentRound !== null && (!data.active || !receipt(data.currentRound) || data.currentRound.endedAt !== null))
    || (data.lastClosedRound !== null && (!receipt(data.lastClosedRound)
      || typeof data.lastClosedRound.endedAt !== 'string' || !(Date.parse(data.lastClosedRound.endedAt) <= now)
      || data.lastClosedRound.roundId === data.currentRound?.roundId))
    || !Array.isArray(data.pendingNames) || data.pendingNames.length !== (includePending ? Math.min(data.pending, 6) : 0)
    || data.pendingNames.some(name => typeof name !== 'string' || !name.trim())) {
    throw new Error('签到进度读取不完整')
  }
  return data
}

export function rememberCheckInLink(hash) {
  const match = fragmentPattern.exec(hash) ?? returnPattern.exec(hash)
  if (!match) return
  const [, lessonId, roundId, code, originalDeadline] = match
  const now = Date.now()
  const until = originalDeadline === undefined ? now + linkLifetimeMs : Number(originalDeadline)
  if (!Number.isSafeInteger(until)) return
  const remaining = Math.min(linkLifetimeMs, until - now)
  const token = code !== 'expired' && remaining > 0 ? code : undefined
  pending = { lessonId, roundId, token, until: now + remaining }
  elapsedDeadlines.set(pending, performance.now() + remaining)
  try {
    if (token) sessionStorage.setItem(proofKey, JSON.stringify(pending))
    else sessionStorage.removeItem(proofKey)
  } catch { /* The open application can fall back to memory. */ }
  checkInLinkGeneration.value++
}

export function forgetCheckInLink() {
  pending = undefined
  try { sessionStorage.removeItem(proofKey) } catch { /* Storage may be unavailable. */ }
}

export function remainingCheckInLink(scan, at = performance.now()) {
  if (!scan?.token || !Number.isFinite(scan.until)) return 0
  let deadline = elapsedDeadlines.get(scan)
  if (deadline === undefined) {
    // On a new document, import the stored expiry once, bounded by the original link lifetime.
    deadline = at + Math.min(linkLifetimeMs, scan.until - Date.now())
    elapsedDeadlines.set(scan, deadline)
  }
  return deadline - at
}

function storedCheckInLink() {
  try { return JSON.parse(sessionStorage.getItem(proofKey)) } catch { return null }
}

export function pendingCheckInLink() {
  if (!pending) pending = storedCheckInLink()
  if (!pending) return null
  if (!checkInLessonId(pending.lessonId) || !checkInLessonId(pending.roundId)
      || !Number.isSafeInteger(pending.until) || (pending.token !== undefined
        && (typeof pending.token !== 'string' || !codePattern.test(pending.token)))) {
    forgetCheckInLink()
    return null
  }
  if (pending.token && remainingCheckInLink(pending) <= 0) {
    // Preserve the feedback after login without reusing or retaining stale proof.
    const { lessonId, roundId, until } = pending
    forgetCheckInLink()
    return { lessonId, roundId, until }
  }
  return pending
}

export function checkInLoginReturnUrl(lessonId, method, resume) {
  if (checkInLessonId(lessonId)) return classCheckInUrl(lessonId, method)
  const target = studentCheckInUrl(resume)
  const scan = pendingCheckInLink()
  if (!scan) return target
  const stored = storedCheckInLink()
  if (scan.token && stored?.token === scan.token && stored.lessonId === scan.lessonId
      && stored.roundId === scan.roundId && stored.until === scan.until) return target
  // The dedicated page needs a new document for its camera and location policy.
  // When browser storage can't carry the scan, the router consumes this fragment once.
  const remaining = Math.max(0, Math.floor(remainingCheckInLink(scan)))
  const token = remaining ? scan.token : 'expired'
  const until = Date.now() + remaining
  return `${target}#checkin-return=${scan.lessonId}.${scan.roundId}.${token}.${until}`
}
