import http, { userSessionGeneration } from './http'
import { watch } from 'vue'
import { postLeaveApplication } from './leaveAttachments'
import { canReadCheckInBrowserKey, proveCheckInBrowser, withoutCheckInBrowserKey } from '@/utils/checkInBrowserKey.js'
import { CHECK_IN_READBACK_MS, CHECK_IN_RESPONSE_MS, CHECK_IN_WAIT_MS, retryBusyTeaching } from './teachingRetry.js'
import { createTeachingPageReads } from './teachingPageReads.js'

const pageReads = createTeachingPageReads()
watch(userSessionGeneration, pageReads.reset, { flush: 'sync' })
const pageReadPost = '/api/teaching/register/page'
const absenceReadPost = '/api/teaching/register/absences'
const deviceReviewLookup = /^\/api\/teaching\/(?:check-in\/teacher|night-roll-call\/staff\/rounds)\/[^/]+\/device-reviews\/lookup$/
const warningReadPath = '/api/teaching/register/absence-warnings'
http.interceptors.response.use(response => {
  const { method, url } = response.config
  if (['post', 'put', 'patch', 'delete'].includes(method) && url !== pageReadPost && url !== absenceReadPost
    && !deviceReviewLookup.test(url)
    && /^\/api\/(?:admin\/|account\/)?teaching(?:\/|-identities)/.test(url)) pageReads.invalidate()
  return response
})

function readPageData(path, { params, signal } = {}, reuseMs = 0) {
  const query = Object.entries(params ?? {}).sort(([first], [second]) => first.localeCompare(second))
  return pageReads.read(`GET ${path} ${JSON.stringify(query)}`, shared => http.get(path, { params, signal: shared }), signal, reuseMs)
}
export const readTeachingRegisterOptions = (view, signal) =>
  readPageData('/api/teaching/register/options', { params: { view }, signal })
export const readTeachingRegisterWarnings = (semester, signal, visibilityRevision = 0) =>
  pageReads.read(`GET ${warningReadPath} ${JSON.stringify([semester,visibilityRevision])}`,
    shared => http.get(warningReadPath, { params: { semester }, signal: shared }), signal)
export const readTeachingRegisterPage = (body, signal) =>
  pageReads.read(`POST ${pageReadPost} ${JSON.stringify(body)}`, shared => http.post(pageReadPost, body, { signal: shared }), signal)
export const readTeachingAbsenceReport = (body, signal) =>
  pageReads.read(`POST ${absenceReadPost} ${JSON.stringify(body)}`, shared => http.post(absenceReadPost, body, { signal: shared }), signal)

const readTeachingDesk = (url, config, timings) =>
  retryBusyTeaching(signal => http.get(url, { ...config, signal }), config.signal, { readOnly: true, ...timings })
const checkInDeskTiming = { withinMs: CHECK_IN_WAIT_MS, responseMs: CHECK_IN_RESPONSE_MS }
const checkInReceiptTiming = { withinMs: CHECK_IN_READBACK_MS, responseMs: CHECK_IN_READBACK_MS }
const teacherRoundRetryWindow = 2500

function unavailableBrowserKey(response, deviceKeyMissing) {
  return { ...response, data: withoutCheckInBrowserKey(response.data, deviceKeyMissing) }
}

async function checkStudentBrowserKey(result, signal) {
  if (result.data?.deviceBlocked === true || result.data?.deviceReady !== true || result.data.browserVerified !== true) return result
  return await canReadCheckInBrowserKey(result.data.browserKeyDigest, signal) ? result : unavailableBrowserKey(result, true)
}

export const readTeachingAccess = (signal) => readPageData('/api/teaching/access', { signal })
export const readTeachingGovernanceAccess = signal => http.get('/api/teaching/governance/access',{signal})
export const readTeachingEvidencePage = (params,signal) => http.get('/api/teaching/governance/page',{params,signal})
export const prepareTeachingEvidenceExport = (params,signal) => http.get('/api/teaching/governance/export-preview',{params,signal})
export const downloadTeachingEvidence = (data,signal) => http.post('/api/teaching/governance/export',data,{signal,responseType:'blob',timeout:20000})
export const readTeachingEvidenceClasses = (params,signal) => http.get('/api/teaching/governance/classes/page',{params,signal})
export const readTeachingLessons = (view, from, to, signal) =>
  http.get('/api/teaching/lessons', { params: { view, from, to }, signal })
export const readTeachingLessonsPage = (view,from,to,signal,page=0,search='') =>
  readPageData('/api/teaching/lessons/page', { params: { view,from,to,page,size:50,search },signal })
export const readTeachingTeacherDay = (signal,page=0,search='') =>
  readTeachingDesk('/api/teaching/teacher-day', {params:{page,size:50,search},signal})
export const readTeachingLesson = (id, view, signal) =>
  readTeachingDesk(`/api/teaching/lessons/${id}`, { params: { view }, signal })
export const readTeachingLessonPage = (id, view, page, search, signal, size=50) =>
  readTeachingDesk(`/api/teaching/lessons/${id}/page`, { params: { view,page,search,size }, signal })
export const saveRollCallPage = (id,input,page,search,signal,size=50) =>
  http.put(`/api/teaching/lessons/${id}/attendance/page`,input,{params:{page,search,size},signal})
export const readTeachingAudit = (id, view, page, signal) =>
  http.get(`/api/teaching/lessons/${id}/audit`, { params: { view, page, size: 25 }, signal })
export const saveRollCall = (id, input, signal) =>
  http.put(`/api/teaching/lessons/${id}/attendance`, input, { signal })
export const reviewOfflineLeave = (id, studentId, input, signal) =>
  http.post(`/api/teaching/lessons/${id}/attendance/offline-leave/${studentId}/review`, input, { signal })
export const previewBulkAttendance = (id, classId, signal) =>
  readTeachingDesk(`/api/teaching/lessons/${id}/attendance/bulk`, { params: { classId: classId || undefined }, signal })
export function recordBulkAttendance(id, input, signal, { onWait } = {}) {
  const generation = userSessionGeneration.value
  const isCurrent = () => userSessionGeneration.value === generation
  const path = `/api/teaching/lessons/${id}/attendance/bulk`

  // Retry only when admission explicitly refused the write before it reached the handler.
  return retryBusyTeaching(requestSignal => http.post(path, input, { signal: requestSignal }),
    signal, { withinMs: CHECK_IN_WAIT_MS, isCurrent, onWait })
}
export const readBulkAttendanceReceipt = (id, requestId, signal, undo = false) =>
  readTeachingDesk(`/api/teaching/lessons/${id}/attendance/bulk/${requestId}`, { signal, params: undo ? { undo: true } : undefined })
export const undoBulkAttendance = (id, requestId, signal) =>
  http.post(`/api/teaching/lessons/${id}/attendance/bulk/${requestId}/undo`, null, { signal })
async function timedTeacherCheckIn(request) {
  const requestStartedAt = performance.now()
  return { ...await request(), requestStartedAt }
}

export const readTeacherCheckIn = (id, signal, roundId) =>
  retryBusyTeaching(requestSignal => timedTeacherCheckIn(() => http.get(`/api/teaching/check-in/teacher/${id}`, {
    signal: requestSignal, params: { roundId: roundId || undefined },
  })), signal, { readOnly: true, ...checkInDeskTiming })
export const readTeacherCheckInStatus = (id, signal) =>
  readTeachingDesk(`/api/teaching/check-in/teacher/${id}/status`, { signal }, checkInDeskTiming)
export const readTeacherCheckInProgress = (id, includePending, signal) =>
  readTeachingDesk(`/api/teaching/check-in/teacher/${id}/progress`, { params: { includePending }, signal })
export const readCheckInDeviceReviews = (id, roundId, signal) =>
  readTeachingDesk(`/api/teaching/check-in/teacher/${id}/device-reviews`, { params: { roundId }, signal }, checkInDeskTiming)
export const findCheckInDeviceReview = (id, input, signal) =>
  retryBusyTeaching(requestSignal => http.post(`/api/teaching/check-in/teacher/${id}/device-reviews/lookup`, input, {
    signal: requestSignal,
  }), signal, { readOnly: true, ...checkInDeskTiming })

function writeTeacherRound(request, signal, { isCurrent, onWait } = {}) {
  // Retry the same action only when admission refused it before any write.
  return retryBusyTeaching(requestSignal => timedTeacherCheckIn(() => request(requestSignal)),
    signal, { withinMs: teacherRoundRetryWindow, isCurrent, onWait })
}

export const startClassCheckIn = (id, input, signal, options) =>
  writeTeacherRound(requestSignal => http.post(`/api/teaching/check-in/teacher/${id}`, input, { signal: requestSignal }),
    signal, options)
export const endClassCheckIn = (id, roundId, signal, options) =>
  writeTeacherRound(requestSignal => http.delete(`/api/teaching/check-in/teacher/${id}/${roundId}`, { signal: requestSignal }),
    signal, options)
export const approveCheckInDevice = (id, requestId, input, signal) =>
  writeTeacherRound(requestSignal => http.post(`/api/teaching/check-in/teacher/${id}/device-reviews/${requestId}`, input, { signal: requestSignal }), signal)
export const readCheckInDeviceApproval = (id, requestId, signal) =>
  readTeachingDesk(`/api/teaching/check-in/teacher/${id}/device-reviews/${requestId}/receipt`, { signal }, checkInReceiptTiming)

function withCheckInBrowserLock(initial, fetchDesk, signal, settled, confirm) {
  const locks = navigator.locks
  if (!locks?.request || settled(initial)) return confirm(initial)
  const name = 'campthink-check-in-device'
  return locks.request(name, { ifAvailable: true }, lock => {
    signal.throwIfAborted()
    if (lock) return confirm(initial)
    // The other tab may have updated the verification cookie while we waited.
    return locks.request(name, { signal }, async () => confirm(await fetchDesk()))
  })
}

export function readStudentCheckIns(signal, scan, { includeDesk = true } = {}) {
  const generation = userSessionGeneration.value
  const isCurrent = () => userSessionGeneration.value === generation
  let scanHeader = scan?.token ? `${scan.lessonId}.${scan.roundId}.${scan.token}` : ''
  let qrScanPass
  const retainScanPass = result => {
    const lessons = result.data?.lessons
    if (!qrScanPass || result.data?.deviceBlocked === true || !Array.isArray(lessons) || !lessons.some(item =>
      item?.lessonId === qrScanPass.lessonId && item.round?.id === qrScanPass.roundId
      && item.round.method === 'QR' && item.status === 'UNKNOWN' && item.browserReserved !== true)) return result
    return { ...result, data: { ...result.data, qrScanPass } }
  }
  return retryBusyTeaching(async requestSignal => {
    const fetchDesk = async () => {
      requestSignal.throwIfAborted()
      if (!isCurrent()) throw new DOMException('登录状态已变化，请刷新签到页', 'AbortError')
      const headers = scanHeader ? { 'X-Campthink-Check-In-Scan': scanHeader } : undefined
      const result = await http.get('/api/teaching/check-in/student', { signal: requestSignal, headers })
      scanHeader = ''
      if (!isCurrent()) throw new DOMException('登录状态已变化，请刷新签到页', 'AbortError')
      const pass = result.data?.qrScanPass
      if (scan && pass?.lessonId === scan.lessonId && pass?.roundId === scan.roundId) qrScanPass = pass
      // The first desk read may have accepted the code before the browser key was ready.
      return retainScanPass(result)
    }
    const settledBrowser = ({ data }) => data?.deviceBlocked === true
      || (data?.deviceReady === true && data.browserVerified === true)
    const confirmBrowser = async result => {
      if (settledBrowser(result)) return checkStudentBrowserKey(result, requestSignal)
      const expectedDigest = result.data?.browserKeyDigest
      let proved
      try {
        proved = await proveCheckInBrowser(http, requestSignal, isCurrent, {
          expectedDigest,
          initialChallenge: result.headers?.['x-campthink-check-in-challenge'],
          includeDesk,
        })
      } catch (failure) {
        // An app bundle can briefly reach the previous backend during a rollout.
        if ([404, 405].includes(failure.response?.status)) return result
        throw failure
      }
      if (!proved) return unavailableBrowserKey(result, Boolean(expectedDigest))
      const confirmed = proved.data?.desk
      if (includeDesk && confirmed?.deviceReady === true && confirmed.browserVerified === true
          && typeof confirmed.deviceBlocked === 'boolean' && Array.isArray(confirmed.lessons)
          && Number.isFinite(Date.parse(confirmed.serverNow))
          && /^[A-Za-z0-9_-]{43}$/.test(confirmed.browserKeyDigest ?? '')
          && (confirmed.deviceBlocked ? confirmed.signingContext === null
            : /^[A-Za-z0-9_-]{43}$/.test(confirmed.signingContext ?? ''))) {
        return checkStudentBrowserKey(retainScanPass({ ...proved, data: confirmed }), requestSignal)
      }
      // Older versions and changed browser markers still need a separate authoritative read.
      const checked = await fetchDesk()
      if (proved.data?.refresh === true && checked.data?.deviceBlocked === false && checked.data.browserVerified === false) {
        return unavailableBrowserKey(checked, false)
      }
      return checkStudentBrowserKey(checked, requestSignal)
    }
    // Admit a time-sensitive scan before waiting for another tab's browser confirmation.
    const initial = await fetchDesk()
    return withCheckInBrowserLock(initial, fetchDesk, requestSignal, settledBrowser, confirmBrowser)
  }, signal, { readOnly: true, ...checkInDeskTiming })
}
export const readStudentCheckInStatus = signal =>
  readTeachingDesk('/api/teaching/check-in/student/status', { signal }, checkInReceiptTiming)
export const readStudentCheckInRecords = ({ from, to }, signal) =>
  readTeachingDesk('/api/teaching/check-in/student/records', { params: { from, to }, signal }, checkInReceiptTiming)
export const readStudentCheckInAttendance = (id, signal) =>
  readTeachingDesk(`/api/teaching/lessons/${id}`, { params: { view: 'STUDENT' }, signal }, checkInReceiptTiming)
const postSignedCheckIn = (path, { body, publicKey, signature }, signal) =>
  http.post(path, body, {
    signal,
    headers: {
      'Content-Type': 'application/json',
      'X-Campthink-Check-In-Key': publicKey,
      'X-Campthink-Check-In-Signature': signature,
    },
    transformRequest: [bytes => bytes],
  })

const nightStudentPath = '/api/teaching/check-in/student/night-roll-call'
export const isCheckInSessionConflict = failure => failure?.response?.status === 409
  && failure.response.headers?.['x-campthink-check-in-recovery'] === 'end-other-sessions'
export function readNightStudentCheckIns(signal, date) {
  const generation = userSessionGeneration.value
  const isCurrent = () => userSessionGeneration.value === generation
  return retryBusyTeaching(async requestSignal => {
    const fetchDesk = () => http.get(nightStudentPath, { signal: requestSignal, params: date ? { date } : undefined })
    const needsProof = data => data?.rounds?.some(round => round.status === 'WAITING' && round.browserReserved !== true)
      && !data.deviceBlocked && !data.browserVerified
    const initial = await fetchDesk()
    return withCheckInBrowserLock(initial, fetchDesk, requestSignal, result => !needsProof(result.data), async result => {
      if (!needsProof(result.data)) return checkStudentBrowserKey(result, requestSignal)
      const expectedDigest = result.data.browserKeyDigest
      const proof = await proveCheckInBrowser(http, requestSignal, isCurrent, {
        expectedDigest, initialChallenge: result.headers?.['x-campthink-check-in-challenge'],
      })
      if (!proof) return unavailableBrowserKey(result, Boolean(expectedDigest))
      const checked = await fetchDesk()
      return needsProof(checked.data) ? unavailableBrowserKey(checked, false) : checkStudentBrowserKey(checked, requestSignal)
    })
  }, signal, { readOnly: true, ...checkInDeskTiming, isCurrent })
}

export const submitNightCheckIn = (roundId, signed, signal) => retryBusyTeaching(
  requestSignal => postSignedCheckIn(`${nightStudentPath}/${roundId}`, signed, requestSignal), signal,
  { withinMs: CHECK_IN_WAIT_MS, responseMs: CHECK_IN_RESPONSE_MS, waitForInFlightResponse: true },
)
const nightReviewPath = roundId => `/api/teaching/night-roll-call/staff/rounds/${roundId}/device-reviews`
export const readNightDeviceReviews = (roundId, signal) => readTeachingDesk(nightReviewPath(roundId), { signal }, checkInDeskTiming)
export const findNightDeviceReview = (roundId, input, signal) => retryBusyTeaching(
  requestSignal => http.post(nightReviewPath(roundId) + '/lookup', input, { signal: requestSignal }), signal,
  { readOnly: true, ...checkInDeskTiming },
)
export const approveNightDeviceReview = (roundId, requestId, input, signal) => writeTeacherRound(
  requestSignal => http.post(`${nightReviewPath(roundId)}/${requestId}`, input, { signal: requestSignal }), signal,
)
export const readNightDeviceApproval = (roundId, requestId, signal) =>
  readTeachingDesk(`${nightReviewPath(roundId)}/${requestId}/receipt`, { signal }, checkInReceiptTiming)

export const admitQrLocation = (id, signed, signal, { remainingMs = CHECK_IN_RESPONSE_MS, isCurrent } = {}) => retryBusyTeaching(
  requestSignal => postSignedCheckIn(`/api/teaching/check-in/student/${id}/qr-location`, signed, requestSignal),
  signal, {
    readOnly: true, withinMs: Math.min(CHECK_IN_RESPONSE_MS, remainingMs),
    responseMs: CHECK_IN_READBACK_MS, waitForInFlightResponse: true, isCurrent,
  })
export function submitClassCheckIn(id, signed, signal, {
  remainingMs = CHECK_IN_WAIT_MS, waitForInFlightResponse, onWait, isCurrent, withPosition = false, withScanPass = false,
} = {}) {
  const basePath = `/api/teaching/check-in/student/${id}`
  let path = basePath + (withPosition ? '/position' : withScanPass ? '/scan' : '')
  return retryBusyTeaching(async requestSignal => {
    try {
      return await postSignedCheckIn(path, signed, requestSignal)
    } catch (failure) {
      if (path === basePath || ![404, 405].includes(failure.response?.status)) throw failure
      path = basePath
      return postSignedCheckIn(path, signed, requestSignal)
    }
  }, signal, {
    withinMs: Math.min(CHECK_IN_WAIT_MS, remainingMs), responseMs: CHECK_IN_RESPONSE_MS, waitForInFlightResponse, onWait, isCurrent,
  })
}
export const readAttendanceCorrections = (lesson,params,signal) => http.get(`/api/teaching/lessons/${lesson}/corrections`,{params:{...params,size:20},signal})
export const readAttendanceCorrection = (lesson,id,view,signal) => http.get(`/api/teaching/lessons/${lesson}/corrections/${id}`,{params:{view},signal})
export const requestAttendanceCorrection = (lesson,input,signal) => postLeaveApplication(`/api/teaching/lessons/${lesson}/corrections`,input,signal)
export const reviewAttendanceCorrection = (lesson,id,input,signal) => http.post(`/api/teaching/lessons/${lesson}/corrections/${id}/review`,input,{signal})
export const withdrawLeaveRequest = (lesson,id,signal) => http.post(`/api/teaching/lessons/${lesson}/corrections/${id}/withdraw`,null,{signal})
export const convertCourseLeaveToAppeal = (lesson,id,input,signal) =>
  http.post(`/api/teaching/lessons/${lesson}/corrections/${id}/appeal`,input,{signal})
export const requestLeaveCancellation = (lesson,id,input,signal) => http.post(`/api/teaching/lessons/${lesson}/corrections/${id}/cancel-leave`,input,{signal})
export const readAttendanceAttention = (params,signal) => http.get('/api/teaching/attention',{params:{...params,size:20},signal})
export const readTeachingNotices = (signal) => readPageData('/api/teaching/notices', { signal })
export const markTeachingNoticeRead = (id, signal) =>
  http.post(`/api/teaching/notices/${id}/read`, null, { signal })
export const readLessonChangeNotices = (params,signal) => readPageData('/api/teaching/lesson-change-notices',{params,signal})
export const markLessonChangeNoticeRead = (id,signal) => http.post(`/api/teaching/lesson-change-notices/${id}/read`,null,{signal})
export const readMyTeachingDay = (date, signal) =>
  http.get('/api/teaching/my-day', { params: { date }, signal })
export const readTeachingClasses = (signal) => http.get('/api/admin/teaching/classes', { signal })
export const readTeachingConfigPage = (params, signal) => readPageData('/api/admin/teaching/scopes/page', { params, signal })
export const readTeachingCapabilities = signal => readPageData('/api/admin/teaching/capabilities', { signal }, 6000)
export const readTeachingAdministrativeAuditAccess = signal => http.get('/api/admin/teaching/operations/audit/access',{signal})
export const readTeachingAdministrativeAuditPage = (params,signal) => http.get('/api/admin/teaching/operations/audit/page',{params,signal})
export const prepareTeachingAdministrativeAuditExport = (params,signal) => http.get('/api/admin/teaching/operations/audit/export-preview',{params,signal})
export const downloadTeachingAdministrativeAuditExport = (input,signal) => http.post('/api/admin/teaching/operations/audit/export',input,{signal,responseType:'blob',timeout:45000})
export const createTeachingRosterCourse = (input, signal) => http.post('/api/admin/teaching/courses/roster', input, { signal })
export const readTeachingCourseRoster = (id, signal) => http.get(`/api/admin/teaching/courses/${id}/roster`, { signal })
export const readTeachingCourseRosterPage = (id,page,search,signal) => http.get(`/api/admin/teaching/courses/${id}/roster/page`,{params:{page,size:25,search,activeOnly:false},signal})
export const readTeachingCourseMember = (id,student,signal) => http.get(`/api/admin/teaching/courses/${id}/members/${student}/status`,{signal})
export const readTeachingCourseMode = (id,signal) => http.get(`/api/admin/teaching/courses/${id}/enrollment-mode`,{signal})
export const reviewTeachingCourseMode = (id,input,signal) => http.post(`/api/admin/teaching/courses/${id}/enrollment-mode/review`,input,{signal})
export const readTeachingStudentStatus = (id,signal) => http.get(`/api/admin/teaching/students/${id}/status`,{signal})
export const transitionTeachingStudent = (id,input,signal) => http.post(`/api/admin/teaching/students/${id}/transition`,input,{signal})
export const withdrawTeachingMember = (id, studentId, input, signal) => http.post(`/api/admin/teaching/courses/${id}/members/${studentId}/withdraw`, input, { signal })
export const reenrollTeachingMember = (id,studentId,input,signal) => http.post(`/api/admin/teaching/courses/${id}/members/${studentId}/reenroll`,input,{signal})
export const createTeachingClass = (input, signal) => http.post('/api/admin/teaching/classes', input, { signal })
export const createTeachingCourse = (input, signal) => http.post('/api/admin/teaching/courses', input, { signal })
export const readTeachingCourseDefinition = (id,signal) => http.get(`/api/admin/teaching/courses/${id}/definition`,{signal})
export const readLessonChangeAccess = signal => readPageData('/api/admin/teaching/lesson-changes/access',{signal})
export const readLessonChangePage = (params,signal) => http.get('/api/admin/teaching/lesson-changes/page',{params,signal})
export const readLessonChangeTarget = (id,signal) => http.get(`/api/admin/teaching/lesson-changes/target/${id}`,{signal})
export const previewLessonChange = (input,signal) => http.post('/api/admin/teaching/lesson-changes/preview',input,{signal,timeout:30000})
export const saveLessonChange = (input,signal) => http.post('/api/admin/teaching/lesson-changes',input,{signal,timeout:30000})
export const readLessonChangeReceipt = (id,signal) => http.get(`/api/admin/teaching/lesson-changes/requests/${id}`,{signal})
export const previewTeachingCourse = (input,signal) => http.post('/api/admin/teaching/courses/preview',input,{signal})
export const readScheduleExportAccess = signal => http.get('/api/timetable/exports/access',{signal})
export const readScheduleExportClasses = (params,signal) => http.get('/api/timetable/exports/classes/page',{params,signal})
export const prepareScheduleExport = (input,signal) => http.post('/api/timetable/exports/prepare',input,{signal,timeout:45000})
export const downloadScheduleExport = (input,signal) => http.post('/api/timetable/exports/download',input,{signal,responseType:'blob',timeout:45000})
export const setTeachingGrant = (input, signal) => http.post('/api/admin/teaching/grants', input, { signal })
export const readTeachingResponsibilityAccess = signal => readPageData('/api/admin/teaching/responsibilities/access',{signal})
export const readTeachingResponsibility = (params,signal) => http.get('/api/admin/teaching/responsibilities/check',{params,signal})
export const readTeachingResponsibilityPage = (params,signal) => http.get('/api/admin/teaching/responsibilities/page',{params,signal})
export const changeTeachingResponsibility = (input,signal) => http.post('/api/admin/teaching/responsibilities/change',input,{signal})
export const readTeachingResponsibilityReceipt = (id,signal) => http.get(`/api/admin/teaching/responsibilities/requests/${id}`,{signal})
export const readTeachingMembers = (id, signal) => http.get(`/api/admin/teaching/classes/${id}/members`, { signal })
export const bindTeachingMember = (id, input, signal) => http.put(`/api/admin/teaching/members/${id}/account`, input, { signal })

export const readTeachingRequests = (params,signal) => http.get('/api/teaching/requests',{params:{...params,size:20},signal})

export const readAttendanceReviewPreview = (lesson,id,view,signal) => http.get(`/api/teaching/lessons/${lesson}/corrections/${id}/review-preview`,{params:{view},signal})
