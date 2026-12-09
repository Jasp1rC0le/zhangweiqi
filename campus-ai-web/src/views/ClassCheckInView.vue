<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowLeft, ArrowRight, CircleCheck, Close, Document, FullScreen, Grid, Iphone, Key, Location, Refresh } from '@element-plus/icons-vue'
import CampMark from '@/components/CampMark.vue'
import CheckInDeviceReviews from '@/components/CheckInDeviceReviews.vue'
import CheckInCourseChoices from '@/components/CheckInCourseChoices.vue'
import CheckInMethodPicker from '@/components/CheckInMethodPicker.vue'
import CheckInPattern from '@/components/CheckInPattern.vue'
import CheckInPendingRoster from '@/components/CheckInPendingRoster.vue'
import CheckInRoundCounts from '@/components/CheckInRoundCounts.vue'
import CheckInScanner from '@/components/CheckInScanner.vue'
import SelectField from '@/components/SelectField.vue'
import TeacherCheckInPhoneHandoff from '@/components/TeacherCheckInPhoneHandoff.vue'
import {
  readTeacherCheckIn, startClassCheckIn, endClassCheckIn, readStudentCheckIns, readStudentCheckInStatus,
  readStudentCheckInAttendance, admitQrLocation, isCheckInSessionConflict, submitClassCheckIn,
} from '@/api/teaching'
import { isTeachingAdmissionRejection } from '@/api/teachingRetry.js'
import { userSessionGeneration } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import { CHECK_IN_METHOD_LABELS, checkInLessonId, checkInLinkGeneration, checkInMethod, checkInReceiptMethodLabel, forgetCheckInLink, parseCheckInQrHash, pendingCheckInLink, qrCodeExpiresAt, qrCodeWindow, rememberCheckInLink, remainingCheckInLink, studentAttendanceUrl, teacherCheckInChannel, teacherRollCallUrl } from '@/utils/checkInLink'
import { CheckInBrowserKeyUnavailable, signCheckInAction, withoutCheckInBrowserKey } from '@/utils/checkInBrowserKey'
import { CHECK_IN_RADIUS_METERS, readCheckInPosition } from '@/utils/checkInLocation'
import { checkInReadbackFor } from '@/utils/checkInReadback'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import { deviceReviewTime, validDeviceReview } from '@/utils/deviceReview'
import { recentStudentCheckIn, refreshStudentCheckInReceipt, studentCheckInChoiceStatus, studentCheckInTarget, studentReceiptTitle, studentStatusText as statusText, validCurrentCheckIn, validatedStudentCheckInReceipt } from '@/utils/studentCheckInSummary'
import { ATTENDANCE_STATUSES, teachingClock, validatedDetail } from '@/utils/teaching'
import { chinaDate } from '@/utils/timetable'

const route = useRoute()
const lessonId = computed(() => checkInLessonId(route.query.lesson))
const staff = computed(() => Boolean(lessonId.value))
const resumeStudentLesson = staff.value ? '' : checkInLessonId(route.query.resume)
const back = computed(() => staff.value
  ? teacherRollCallUrl(lessonId.value)
  : studentAttendanceUrl())
const methods = {
  QR: { label: CHECK_IN_METHOD_LABELS.QR, hint: '动态码', detail: '学生将相机对准老师屏幕，等二维码更新后确认定位。', icon: FullScreen },
  LOCATION: { label: CHECK_IN_METHOD_LABELS.LOCATION, hint: '仅定位', detail: '学生确认定位后提交签到。', icon: Location },
  PATTERN: { label: CHECK_IN_METHOD_LABELS.PATTERN, hint: '九宫格', detail: '先连接至少 4 个点，发起后将顺序展示给学生。', icon: Grid },
  PASSWORD: { label: CHECK_IN_METHOD_LABELS.PASSWORD, hint: '6 位数字', detail: '发起后生成 6 位密码，供现场学生输入。', icon: Key },
}
const desk = ref(null)
const requestedMethod = staff.value && checkInMethod(route.query.method)
const choice = ref(requestedMethod || 'QR')
const setupRequested = ref(Boolean(requestedMethod))
const activeRoundHeading = ref(null)
const endedRoundHeading = ref(null)
const pendingRoundHeading = ref(null)
const teacherRoundSection = ref(null)
const teacherSetupSection = ref(null)
const switchDialog = ref(null)
const switchOpener = ref(null)
const switchTarget = shallowRef(null)
const switchChoice = ref('')
const endDialog = ref(null)
const endTarget = shallowRef(null)
const supportsCheckInDialog = typeof HTMLDialogElement !== 'undefined' && typeof HTMLDialogElement.prototype.showModal === 'function'
const completedLessonHeading = ref(null)
const checkInHeading = ref(null)
const deviceReviewEntry = ref(null)
const heldDeviceReviewRound = ref('')
const verificationHeading = ref(null)
const scanner = ref(null)
const selection = shallowRef(resumeStudentLesson ? { lessonId: resumeStudentLesson } : null)
const requireStudentChoice = ref(false)
const studentSectionTitle = ref(null)
const studentReviewTitle = ref(null)
const pattern = ref([])
const patternDrawing = ref(false)
const patternReady = computed(() => !patternDrawing.value && pattern.value.length >= 4)
const password = ref('')
const error = ref('')
const sessionRecoveryError = ref('')
const identityRequired = computed(() => !staff.value && !desk.value && error.value === '关联本人学籍后即可签到')
const proof = shallowRef(pendingCheckInLink())
const scanReadback = shallowRef(null)
const awaitingScanReadback = computed(() => Boolean(proof.value && scanReadback.value?.scan === proof.value))
const qrLocationPass = shallowRef(null)
const qrScanPass = shallowRef(null)
const pendingCheckIn = checkInReadbackFor(staff.value ? null : useAuthStore().user)
const pendingFor = id => pendingCheckIn.has(id) ? id : ''
const initialReceiptLesson = proof.value?.lessonId || resumeStudentLesson
const unconfirmedLesson = ref(initialReceiptLesson ? pendingFor(initialReceiptLesson) : pendingCheckIn.latest())
const receipt = ref(null)
const receiptHeading = ref(null)
const selectedAttendance = shallowRef(null)
const attendanceRead = shallowRef(null)
const blockedScanLessonId = ref('')
const teacherRetry = shallowRef(null)
const closingRoundId = ref('')
const pendingStart = shallowRef(null)
const teacherRoundNotice = ref('')
const savedCheckIn = shallowRef(null)
const savedCheckInError = ref(false)
const busy = ref(false)
const setupLocked = computed(() => busy.value || pendingStart.value !== null)
const locationRequest = shallowRef(null)
const locationMessage = ref('')
const locating = computed(() => locationRequest.value !== null)
const waitingToRetry = ref(false)
const checkingReceipt = ref(false)
const reading = ref(false)
const checkingDesk = ref(false)
const connectionStale = ref(false)
const networkOffline = ref(navigator.onLine === false)
const reconnectFailed = ref(false)
const connectionMessage = computed(() => {
  if (networkOffline.value) {
    if (reconnectFailed.value) return '暂未连上，请重试'
    if (!staff.value) return '网络已断开，联网后核对考勤'
    return desk.value ? '网络已断开，显示上次结果' : '网络已断开'
  }
  if (connectionStale.value && desk.value) return '暂未更新，正在重试'
  return checkingDesk.value && desk.value ? '正在核对签到状态…' : teacherRoundNotice.value
})
const qrImage = ref(null)
const qrDisplayDeadline = ref(null)
const qrError = ref('')
const qrRecovery = ref(null)
const recoveringQr = ref(false)
const projectionReloadKey = 'campthink-check-in:projection-reload'
const projectedRoundId = ref(restoreProjection())
const projectionToggle = ref(null)
const ended = ref(false)
// Server deadlines advance using elapsed browser time, independent of device clock corrections.
const clockAnchor = shallowRef({ serverAt: Date.now(), elapsedAt: performance.now() })
const elapsed = ref(clockAnchor.value.elapsedAt)
let hasServerTime = false
function serverTime(at = performance.now()) {
  const { serverAt, elapsedAt } = clockAnchor.value
  return serverAt + (at - elapsedAt)
}
const now = computed(() => serverTime(elapsed.value))
function observeServerTime(sample) {
  const observedAt = performance.now()
  // A delayed response can confirm state without moving the countdown backwards.
  const serverAt = hasServerTime ? Math.max(sample, serverTime(observedAt)) : sample
  clockAnchor.value = { serverAt, elapsedAt: observedAt }
  elapsed.value = observedAt
  hasServerTime = true
}
const lifetime = new AbortController()
let deskRead
lifetime.signal.addEventListener('abort', () => {
  deskRead?.abort(lifetime.signal.reason)
  attendanceRead.value?.controller.abort(lifetime.signal.reason)
}, { once: true })
let mutation = 0
let deskVersion = 0
let requireDeviceCookieReadback = false
let refreshQueued = false
let teacherChannel = null
let nextQrRetry = 0
let resolvedProof
let receiptCheckDay = ''
let receiptCheckAfter = 0
let receiptRequest = 0

const unconfirmedSubmission = '暂时无法确认这次签到是否已保存。'
const offlineSubmission = '网络已断开，本次未提交。'
const receiptRefreshInterval = 60_000
const receiptRetryInterval = 12_000

const studentLessons = computed(() => (desk.value?.lessons ?? [])
  .filter(item => Date.parse(item.round.expiresAt) > now.value))
const deviceBlocked = computed(() => !staff.value && desk.value?.deviceBlocked === true)
const browserVerified = computed(() => desk.value?.deviceReady === true && desk.value.browserVerified === true)
const studentOffline = computed(() => !staff.value && networkOffline.value)
const scannerConnectionMessage = computed(() => {
  if (studentOffline.value) return reconnectFailed.value ? '暂未连上网络，请重试' : '网络已断开，相机已关闭'
  return connectionStale.value ? '签到状态待核对，相机已关闭' : ''
})
const receiptNeedsReview = computed(() => studentOffline.value || connectionStale.value)
const recentReceiptNeedsReview = computed(() => receiptNeedsReview.value || savedCheckInError.value)
const receiptTitle = computed(() => receiptNeedsReview.value && receipt.value
  ? '上次核对 · ' + ATTENDANCE_STATUSES[receipt.value.status] : receipt.value?.title)
const scannedLesson = computed(() => {
  const scanned = proof.value
  if (!scanned) return null
  return studentLessons.value.find(item => item.lessonId === scanned.lessonId &&
    item.round.id === scanned.roundId && item.round.method === 'QR')
})
const pendingStudentLessons = computed(() => studentLessons.value.filter(item => item.status === 'UNKNOWN'))
const availableStudentLessons = computed(() => pendingStudentLessons.value.filter(item => item.browserReserved !== true))
const scannerReady = computed(() => !staff.value && browserVerified.value && !deviceBlocked.value
  && (!pendingStudentLessons.value.length || availableStudentLessons.value.length > 0))
const deviceNeedsVerification = computed(() => !staff.value && !browserVerified.value && availableStudentLessons.value.length > 0)
const deviceVerificationUnavailable = computed(() => desk.value?.deviceVerificationUnavailable === true)
const deviceKeyMissing = computed(() => desk.value?.deviceKeyMissing === true)
const showDeviceVerification = computed(() => deviceNeedsVerification.value ||
  (deviceVerificationUnavailable.value && !savedCheckIn.value && !unconfirmedLesson.value))
const studentLesson = computed(() => proof.value ? scannedLesson.value
  : studentCheckInTarget(studentLessons.value, selection.value?.lessonId, requireStudentChoice.value))
const studentLessonReserved = computed(() => studentLesson.value?.status === 'UNKNOWN' && studentLesson.value.browserReserved === true)
const deviceReviewComplete = computed(() => browserVerified.value && studentLesson.value?.deviceReviewComplete === true)
const reviewCode = computed(() => studentLesson.value?.status === 'UNKNOWN'
  && /^[0-9]{6}$/.test(studentLesson.value.deviceReviewCode || '') ? studentLesson.value.deviceReviewCode : '')
const reviewDeadline = computed(() => reviewCode.value ? Date.parse(studentLesson.value.deviceReviewExpiresAt) : NaN)
const reviewExpired = computed(() => Number.isFinite(reviewDeadline.value) && now.value >= reviewDeadline.value)
const checkedBlockedScan = computed(() => blockedScanLessonId.value
  && selectedAttendance.value?.lessonId === blockedScanLessonId.value ? selectedAttendance.value : null)
const recordedBlockedScan = computed(() => {
  const checked = checkedBlockedScan.value
  return Boolean(checked?.cancelled || (checked?.status && checked.status !== 'UNKNOWN'))
})
const blockedLesson = computed(() => {
  if (!deviceBlocked.value) return null
  if (blockedScanLessonId.value) {
    const checked = checkedBlockedScan.value
    return checked?.status || checked?.cancelled ? checked : null
  }
  const lesson = studentLesson.value
  return lesson && statusText[lesson.status] ? lesson : null
})
const blockedReceipt = computed(() => blockedScanLessonId.value ? null
  : savedCheckIn.value?.selfCheckIn ?? savedCheckIn.value)
const chooseStudentCourse = computed(() => !proof.value && !selection.value
  && (requireStudentChoice.value ? pendingStudentLessons.value.length > 0 : pendingStudentLessons.value.length > 1))
const unavailableStudentCourse = computed(() => !proof.value && selection.value && !studentLesson.value ? selection.value : null)
const attendanceReadLesson = computed(() => {
  if (staff.value || receipt.value) return ''
  // The receipt is an authorized read of this student's lesson, independent of device enrollment.
  if (unconfirmedLesson.value) return unconfirmedLesson.value
  if (deviceBlocked.value) return blockedScanLessonId.value
  return desk.value ? unavailableStudentCourse.value?.lessonId || '' : ''
})
const readbackSnapshot = computed(() => selectedAttendance.value?.lessonId === unconfirmedLesson.value
  ? selectedAttendance.value : null)
const needsSubmissionReadback = computed(() => Boolean(studentLesson.value &&
  unconfirmedLesson.value === studentLesson.value.lessonId && readbackSnapshot.value?.status !== 'UNKNOWN'))
const readbackStillUnmarked = computed(() => readbackSnapshot.value?.status === 'UNKNOWN')
const selectedCourseAttendance = computed(() => selectedAttendance.value?.lessonId === unavailableStudentCourse.value?.lessonId
  ? selectedAttendance.value : null)
const unavailableStudentTitle = computed(() => {
  const checked = selectedCourseAttendance.value
  if (checked?.cancelled) return '课程已取消'
  if (checked?.status || Date.parse(unavailableStudentCourse.value?.expiresAt) <= now.value) return '本轮签到已结束'
  return checked ? '当前课次无法签到' : '正在核对本节课…'
})
const selectedAttendanceLabel = computed(() => {
  const checked = selectedCourseAttendance.value
  if (!checked) return '正在核对…'
  if (!checked.status) return '暂未读到'
  const label = checked.status === 'UNKNOWN' ? '待点名' : studentReceiptTitle(checked)
  return receiptNeedsReview.value ? '上次核对 · ' + label : label
})
const otherStudentLessons = computed(() => pendingStudentLessons.value.filter(item =>
  item.lessonId !== (receipt.value?.lessonId ?? selection.value?.lessonId)))
const canResumeReceipt = computed(() => !deviceBlocked.value && receipt.value?.status === 'UNKNOWN' && studentLessons.value.some(item =>
  item.lessonId === receipt.value.lessonId && item.status === 'UNKNOWN' && item.browserReserved !== true))
const submitLabel = computed(() => {
  if (checkingReceipt.value) return '正在核对结果…'
  if (waitingToRetry.value) return '当前繁忙，正在重试…'
  return '正在签到…'
})
const round = computed(() => {
  const active = staff.value ? desk.value?.round : studentLesson.value?.round
  return active && Date.parse(active.expiresAt) > now.value ? active : null
})
const showUnconfirmedReadback = computed(() => Boolean(unconfirmedLesson.value &&
  !(round.value && reviewCode.value && studentLesson.value?.lessonId === unconfirmedLesson.value)))
const awaitingFinalReceipt = computed(() => staff.value && Boolean(desk.value?.round)
  && (!round.value || desk.value.round.id === closingRoundId.value))
const finalReceiptMessage = computed(() => {
  if (networkOffline.value) return '联网后核对本轮签到人数。'
  if (waitingToRetry.value) return '签到繁忙，正在重试结束。'
  if (connectionStale.value) return '暂未读到回执，可以重新核对。'
  return closingRoundId.value ? '等待确认本轮已结束。' : '签到时间已到，正在核对结果。'
})
const needsPosition = computed(() => round.value?.method === 'LOCATION' || round.value?.requiresLocation === true)
const activeLocationRadius = computed(() => round.value?.locationRadiusMeters ?? CHECK_IN_RADIUS_METERS)
const teacherAccuracyLimit = computed(() => {
  const limit = round.value?.maxStudentAccuracyMeters
  if (!Number.isFinite(limit) || limit <= 0) return ''
  return limit < 0.1 ? '小于 0.1 米' : `${Math.floor(limit * 10) / 10} 米`
})
const validScanPass = computed(() => {
  const pass = qrScanPass.value
  const course = scannedLesson.value
  return pass && course?.lessonId === pass.lessonId && course.browserReserved !== true && course.round.id === pass.roundId
    && pass.deadline > now.value ? pass : null
})
const remaining = computed(() => {
  const deadline = qrLocationPass.value?.deadline ?? validScanPass.value?.deadline ?? Date.parse(round.value?.expiresAt || '')
  return Math.max(0, Math.ceil((deadline - now.value) / 1000) || 0)
})
const clock = computed(() => `${Math.floor(remaining.value / 60)}:${String(remaining.value % 60).padStart(2, '0')}`)
const teacherRetrySeconds = computed(() => teacherRetry.value
  ? Math.max(0, Math.ceil((teacherRetry.value.until - now.value) / 1000)) : 0)
function scannedQrRemaining(scanned, course, at = performance.now()) {
  if (!scanned?.token) return 0
  const deadline = qrCodeExpiresAt(scanned.token, course?.round)
  return Math.min(remainingCheckInLink(scanned, at), deadline === null ? Infinity : deadline - serverTime(at))
}

function rejectCameraQr(hash) {
  if (scannerConnectionMessage.value || busy.value) return scannerConnectionMessage.value || '正在核对签到状态'
  const scanned = parseCheckInQrHash(hash)
  if (!hasServerTime || !scanned) return ''
  // A newly started round and already recorded attendance are resolved through server readback.
  const course = desk.value?.lessons?.find(item => item.lessonId === scanned.lessonId
    && item.round.id === scanned.roundId && item.status === 'UNKNOWN')
  const deadline = qrCodeExpiresAt(scanned.token, course?.round)
  if (deadline !== null && deadline <= serverTime())
    return course?.round.qrConfirmationRequired ? '请保持对准，等待二维码更新' : '二维码已过期，请扫最新码'
  if (!course?.round.qrConfirmationRequired) return ''
  const first = proof.value
  const pass = qrScanPass.value
  const sameRound = first?.lessonId === scanned.lessonId && first.roundId === scanned.roundId
  if (sameRound && pass?.roundId === first.roundId && pass.deadline > serverTime()) {
    if (qrCodeWindow(scanned.token) > qrCodeWindow(first.token)) return ''
  } else if (!sameRound || (!reading.value && first.token !== scanned.token)) {
    rememberCheckInLink(hash)
  }
  return '请保持对准，等待二维码更新'
}

function acceptCameraQr(hash) {
  if (scannerConnectionMessage.value || busy.value) return
  const confirmation = parseCheckInQrHash(hash)
  const first = proof.value
  const course = scannedLesson.value
  if (course?.round.qrConfirmationRequired && validScanPass.value
      && confirmation?.roundId === first?.roundId && confirmation?.lessonId === first?.lessonId) {
    void prepareQrLocation(course, first, confirmation.token)
  } else rememberCheckInLink(hash)
}

function pauseCameraScan() {
  const scanned = proof.value
  if (scanned && scannedLesson.value?.round.qrConfirmationRequired
    && !qrLocationPass.value && !pendingCheckIn.has(scanned.lessonId)) clearProof(scanned)
}

const hasQr = computed(() => Boolean(validScanPass.value) || (Boolean(scannedLesson.value)
  && scannedQrRemaining(proof.value, scannedLesson.value, elapsed.value) > 0))
const canSubmitQr = computed(() => round.value?.requiresLocation === true
  ? !!qrLocationPass.value && qrLocationPass.value.deadline > now.value
  : hasQr.value)
const unconfirmedReadbackText = computed(() => {
  if (studentOffline.value) return readbackStillUnmarked.value
    ? '上次核对仍待点名，联网后可继续核对。'
    : '网络已断开，联网后可核对签到结果。'
  if (connectionStale.value && readbackStillUnmarked.value) return '上次核对仍待点名，暂未读到最新结果。'
  if (readbackSnapshot.value?.cancelled) return '本节课已取消。'
  if (checkingDesk.value && !connectionStale.value) return '正在核对本次签到和设备核验状态…'
  const scanned = proof.value
  const codeExpired = scanned?.lessonId === unconfirmedLesson.value && !qrLocationPass.value && !validScanPass.value
    && scannedQrRemaining(scanned, scannedLesson.value, elapsed.value) <= 0
  if (codeExpired) {
    return readbackStillUnmarked.value ? '二维码已过期，当前仍待点名。请重新扫码。'
      : '二维码已过期，暂时无法确认签到结果。'
  }
  if (!readbackStillUnmarked.value) return unconfirmedSubmission
  const current = round.value
  const usable = !deviceBlocked.value && !deviceNeedsVerification.value && !checkingDesk.value && !connectionStale.value
    && studentLesson.value?.lessonId === unconfirmedLesson.value && current
    && (current.method !== 'QR' || canSubmitQr.value)
  return usable ? '当前仍待点名，可手动确认签到。' : '当前仍待点名，可查看本节考勤。'
})
const qrExpired = computed(() => Number.isFinite(qrDisplayDeadline.value) && qrDisplayDeadline.value <= elapsed.value)
const displayQr = computed(() => qrImage.value?.id === round.value?.id && qrImage.value?.displayUntil > elapsed.value
  ? qrImage.value.data : '')
const qrFrame = computed(() => {
  const current = round.value
  if (!staff.value || current?.method !== 'QR') return null
  const expired = qrExpired.value
  if (checkingDesk.value && !networkOffline.value) {
    return connectionStale.value
      ? { message: expired ? '二维码已过期' : '暂未读到签到状态', action: 'refresh' }
      : { message: '正在核对签到状态…' }
  }
  if (displayQr.value) return { image: displayQr.value }
  if (networkOffline.value) {
    return { message: expired ? '二维码已过期' : '网络已断开', action: 'connect' }
  }
  if (qrError.value === 'module') return { message: '二维码组件加载失败', action: 'reload' }
  if (expired) return { message: '二维码已过期', action: 'refresh' }
  if (qrError.value === 'encode') return { message: '二维码生成失败', action: 'encode' }
  if (connectionStale.value || !current.token || !Number.isFinite(qrDisplayDeadline.value)) {
    return { message: '暂时无法更新二维码', action: 'refresh' }
  }
  return { message: '正在生成二维码…' }
})
const qrProjected = computed(() => staff.value && !awaitingFinalReceipt.value
  && round.value?.method === 'QR' && round.value.id === projectedRoundId.value)
const activeDeviceReviewRound = computed(() => staff.value && desk.value?.lessonId === lessonId.value
  && !qrProjected.value && !awaitingFinalReceipt.value && desk.value?.deviceReviewCount !== undefined
  ? round.value?.id || '' : '')
const deviceReviewRound = computed(() => heldDeviceReviewRound.value || activeDeviceReviewRound.value)
watch(lessonId, () => {
  heldDeviceReviewRound.value = ''
  switchDialog.value?.close()
  endDialog.value?.close()
}, { flush: 'sync' })
async function closeDeviceReview() {
  heldDeviceReviewRound.value = ''
  await nextTick()
  if (!lifetime.signal.aborted && document.activeElement === document.body)
    (endedRoundHeading.value ?? completedLessonHeading.value ?? activeRoundHeading.value ?? checkInHeading.value)
      ?.focus({ preventScroll: true })
}
const rosterRecorded = computed(() => staff.value && desk.value?.unknown === 0)
const canStart = computed(() => desk.value?.open && !rosterRecorded.value && now.value < Date.parse(desk.value.endsAt))
const pendingSwitch = computed(() => Boolean(pendingStart.value?.replaceRoundId))
const pendingLocationRefresh = computed(() => pendingSwitch.value && pendingStart.value.refreshLocation === true)
const switchBlocked = computed(() => !canStart.value || !round.value || awaitingFinalReceipt.value
  || busy.value || reading.value || networkOffline.value || teacherRetrySeconds.value > 0
  || !pendingSwitch.value && (checkingDesk.value || connectionStale.value))
const switchActionBlocked = computed(() => switchBlocked.value || switchTarget.value?.id !== round.value?.id
  || (!pendingSwitch.value && (!switchChoice.value || !switchTarget.value?.refreshLocation && switchChoice.value === 'PATTERN' && !patternReady.value)))
const switchStatus = computed(() => {
  if (locationMessage.value) return locationMessage.value
  if (networkOffline.value) return '网络已断开，联网后可重新核对。'
  if (teacherRetrySeconds.value) return `请在 ${teacherRetrySeconds.value} 秒后重试。`
  const updating = switchTarget.value?.refreshLocation
  if (checkingReceipt.value || reading.value && pendingSwitch.value) return updating ? '正在核对定位更新结果…' : '正在核对切换结果…'
  if (busy.value) return updating ? '正在更新定位…' : '正在切换签到方式…'
  return pendingSwitch.value ? (updating ? '定位更新结果待核对。' : '切换结果待核对。') : ''
})
const endBlocked = computed(() => !round.value || desk.value?.lessonId !== lessonId.value || awaitingFinalReceipt.value
  || networkOffline.value || checkingDesk.value || connectionStale.value || busy.value || teacherRetrySeconds.value > 0)
const endSummary = computed(() => {
  if (networkOffline.value) return '网络已断开，联网后可结束。'
  if (checkingDesk.value || connectionStale.value) return '正在核对本轮签到状态。'
  const pending = desk.value?.unknown ?? 0
  const reviews = desk.value?.deviceReviewCount ?? 0
  if (reviews > 0) return `还有 ${pending} 人待点名，其中 ${reviews} 人等待设备核验。`
  return pending ? `还有 ${pending} 人待点名。` : '本课名单已处理完毕。'
})
const endNote = '结束后可在点名名单中补登剩余同学。'

function validRoundReceipt(result, time) {
  return checkInLessonId(result.roundId) && Object.hasOwn(methods, result.method)
    && Number.isSafeInteger(result.signedCount) && result.signedCount >= 0
    && (result.locationRequired == null || typeof result.locationRequired === 'boolean')
    && (result.endedAt === null || (typeof result.endedAt === 'string' && Date.parse(result.endedAt) <= time))
}

function validTeacherReceipts(next, time, requestedId) {
  const requested = next.requestedRoundReceipt
  if (requested != null && (requested.roundId !== requestedId || !validRoundReceipt(requested, time))) return false
  const result = next.roundReceipt
  if (result == null) return true
  if (!validRoundReceipt(result, time)) return false
  return next.round
    ? result.roundId === next.round.id && result.method === next.round.method && result.endedAt === null
    : result.endedAt !== null
}

function applyRequestedRound(next, requestedId) {
  if (!requestedId) return
  const requested = next.requestedRoundReceipt
  const readableClosed = requested?.endedAt
  const endedNotice = readableClosed ? `该轮已结束，签到 ${requested.signedCount} 人。`
    : requested ? `该轮当前未进行，已签到 ${requested.signedCount} 人。` : '暂未读到该轮回执。'
  const attempt = pendingStart.value
  if (attempt?.requestId === requestedId) {
    error.value = ''
    if (requested) {
      pendingStart.value = null
      pattern.value = []
      if (attempt.replaceRoundId && next.round?.id === requestedId) {
        choice.value = attempt.method
        rememberTeacherMethod(attempt.method)
      }
      teacherRoundNotice.value = next.round?.id === requestedId
        ? (attempt.refreshLocation ? '本轮定位已更新。' : '') : endedNotice
    } else if (!next.open || next.unknown === 0
        || (next.round?.id ?? null) !== (attempt.replaceRoundId ?? null)) {
      pendingStart.value = null
      teacherRoundNotice.value = next.round ? '当前显示另一轮签到。' : next.unknown === 0 ? ''
        : next.open ? '原签到已结束，可以再发起一轮。' : '本课已无法发起签到。'
    }
  }
  if (closingRoundId.value === requestedId) {
    error.value = ''
    closingRoundId.value = ''
    teacherRoundNotice.value = next.round?.id === requestedId ? '本轮仍在进行，可以再次结束。'
      : readableClosed && next.roundReceipt?.roundId === requestedId ? '' : endedNotice
  }
}

const studentCourseSnapshot = lesson => ({ lessonId: lesson.lessonId, course: lesson.course, expiresAt: lesson.round.expiresAt })

function apply(next, requestedRoundId) {
  const time = Date.parse(next?.serverNow)
  if (!Number.isFinite(time) || (staff.value
    ? next.lessonId !== lessonId.value || ![next.onTime, next.unknown].every(count => Number.isSafeInteger(count) && count >= 0)
      || (next.revision !== undefined && (!Number.isSafeInteger(next.revision) || next.revision < 0))
      || (next.deviceReviewCount !== undefined && (!Number.isSafeInteger(next.deviceReviewCount) || next.deviceReviewCount < 0))
      || (next.finalized !== undefined && (typeof next.finalized !== 'boolean'
        || (next.finalized && (next.open || next.round))))
      || (next.round && (!checkInLessonId(next.round.id) || !Object.hasOwn(methods, next.round.method)
        || !Number.isFinite(Date.parse(next.round.expiresAt))))
      || !validTeacherReceipts(next, time, requestedRoundId)
    : !Array.isArray(next.lessons) || next.lessons.some(item => !checkInLessonId(item?.lessonId)
      || typeof item.course !== 'string' || !Object.hasOwn(ATTENDANCE_STATUSES, item.status)
      || !validDeviceReview(item, 'UNKNOWN', item.round?.expiresAt)
      || !validCurrentCheckIn(item.currentCheckIn, item.status)
      || !checkInLessonId(item.round?.id) || !Object.hasOwn(methods, item.round.method)
      || !Number.isFinite(Date.parse(item.round.expiresAt)) || !Number.isFinite(Date.parse(item.endsAt)))
      || (Object.hasOwn(next, 'deviceBlocked') && typeof next.deviceBlocked !== 'boolean')
      || (Object.hasOwn(next, 'deviceReady') && typeof next.deviceReady !== 'boolean'))) {
    throw new Error('签到状态读取不完整，请刷新核对')
  }
  if (staff.value) {
    if (teacherRetry.value && (!next.open || next.round?.id !== desk.value?.round?.id)) teacherRetry.value = null
    applyRequestedRound(next, requestedRoundId)
    if (next.round) {
      ended.value = false
      setupRequested.value = false
    } else if (next.roundReceipt?.endedAt || (desk.value?.lessonId === next.lessonId && desk.value.round)) ended.value = true
    else if (desk.value?.roundReceipt) ended.value = false
  } else if (!unconfirmedLesson.value && studentLesson.value?.status === 'UNKNOWN' && next.lessons.some(item =>
    item.lessonId === studentLesson.value.lessonId && item.status !== 'UNKNOWN')) {
    error.value = ''
  }
  desk.value = next
  connectionStale.value = false
  observeServerTime(time)
  if (deviceBlocked.value) {
    if (proof.value) {
      // Retain the destination for an own-record read after discarding the submission proof.
      blockedScanLessonId.value = proof.value.lessonId
      clearProof()
      clearRecentReceipt()
    } else if (resumeStudentLesson) blockedScanLessonId.value = resumeStudentLesson
    error.value = ''
    locationMessage.value = ''
  } else blockedScanLessonId.value = ''
  if (!staff.value && !deviceBlocked.value && unconfirmedLesson.value && !receipt.value) {
    const saved = next.lessons.find(item => item.lessonId === unconfirmedLesson.value && item.status !== 'UNKNOWN')
    if (saved) {
      confirmReadback(saved)
      return
    }
    const reviewed = browserVerified.value && next.lessons.find(item => item.lessonId === unconfirmedLesson.value
      && item.deviceReviewComplete)
    if (reviewed) {
      pendingCheckIn.resolve(reviewed.lessonId)
      if (!selection.value && !proof.value) selection.value = studentCourseSnapshot(reviewed)
      unconfirmedLesson.value = ''
      if (error.value === unconfirmedSubmission) error.value = ''
    }
  }
  if (!staff.value && !proof.value && !receipt.value && !deviceBlocked.value) {
    const previous = !selection.value && unconfirmedLesson.value
      ? studentLessons.value.find(item => item.lessonId === unconfirmedLesson.value) : null
    if (previous) selection.value = studentCourseSnapshot(previous)
    else if (!selection.value && pendingStudentLessons.value.length > 1) requireStudentChoice.value = true
    const nextLesson = studentLesson.value
    if (nextLesson) selection.value = studentCourseSnapshot(nextLesson)
    else if (unavailableStudentCourse.value && !unconfirmedLesson.value) error.value = ''
  }
  if (!staff.value && !deviceBlocked.value && !receipt.value && reviewCode.value
      && (!unconfirmedLesson.value || unconfirmedLesson.value === studentLesson.value.lessonId)) {
    showPendingDeviceReview(studentLesson.value, proof.value)
  }
}

function applyTeacherRound(next, requestedRoundId, requestStartedAt) {
  const previous = desk.value?.round?.id
  apply(next, requestedRoundId)
  // Anchor the server's remaining QR lifetime to the successful request's start.
  // Response delay never adds time to an already-issued QR code.
  qrDisplayDeadline.value = next.round?.method === 'QR'
    ? requestStartedAt + (Date.parse(next.round.qrExpiresAt) - Date.parse(next.serverNow))
    : null
  if (next.round?.id !== previous) {
    if (next.round && !previous && !busy.value) {
      error.value = ''
      locationMessage.value = ''
    }
    teacherChannel?.postMessage(next.lessonId)
  }
}

function message(failure, fallback) {
  return failure?.response?.data?.message || (!failure?.response && failure?.message) || fallback
}

function attendanceForLesson(id) {
  return studentAttendanceUrl(id)
}

function clearRecentReceipt() {
  receiptRequest++
  receiptCheckDay = ''
  receiptCheckAfter = 0
  savedCheckIn.value = null
  savedCheckInError.value = false
}

async function readLatestSavedCheckIn(quiet, observed) {
  const canShowReceipt = () => deviceBlocked.value ? !blockedLesson.value && !blockedScanLessonId.value
    : !(proof.value || receipt.value || round.value || chooseStudentCourse.value || unavailableStudentCourse.value)
  if (!canShowReceipt()) {
    clearRecentReceipt()
    return
  }
  const day = chinaDate(new Date(desk.value.serverNow))
  if (quiet && day === receiptCheckDay && performance.now() < receiptCheckAfter) return
  if (day !== receiptCheckDay) clearRecentReceipt()
  receiptCheckDay = day
  receiptCheckAfter = performance.now() + receiptRefreshInterval
  const request = ++receiptRequest
  const version = deskVersion
  const current = () => !lifetime.signal.aborted && !studentOffline.value && observed === mutation && request === receiptRequest
    && version === deskVersion && desk.value && canShowReceipt()
  try {
    const { data } = await readStudentCheckInStatus(lifetime.signal)
    if (!current()) return
    savedCheckIn.value = recentStudentCheckIn(data?.latest, data?.latestAttendance)
    savedCheckInError.value = false
  } catch (failure) {
    if (!current()) return
    if ([401, 403, 404].includes(failure.response?.status)) savedCheckIn.value = null
    savedCheckInError.value = true
    receiptCheckAfter = performance.now() + receiptRetryInterval
  }
}

function refreshIfQueued() {
  if (refreshQueued && !busy.value && !reading.value && document.visibilityState === 'visible') void refresh(true)
}

function recheckDesk() {
  if (lifetime.signal.aborted) return
  // A response already in flight may describe the round before this change.
  deskVersion++
  refreshQueued = true
  checkingDesk.value = Boolean(desk.value)
  elapsed.value = performance.now()
  refreshIfQueued()
}

async function refresh(quiet = false, probeConnection = false) {
  const canRead = () => !networkOffline.value || probeConnection
  if (reading.value || busy.value || lifetime.signal.aborted || !canRead()) return false
  deskRead = new AbortController()
  const { signal } = deskRead
  const observed = mutation
  const version = deskVersion
  const selectedLesson = lessonId.value
  const requestedRoundId = closingRoundId.value || pendingStart.value?.requestId
  const scanned = staff.value || awaitingScanReadback.value ? null : proof.value
  const displayed = receipt.value
  const current = () => !signal.aborted && canRead() && observed === mutation && version === deskVersion
    && selectedLesson === lessonId.value && displayed === receipt.value
  const background = quiet && !checkingDesk.value && !connectionStale.value
  refreshQueued = false
  reading.value = true
  if (!quiet) {
    error.value = ''
    if (proof.value && !hasQr.value) resolvedProof = null
  }
  try {
    const { data, requestStartedAt } = staff.value
      ? await readTeacherCheckIn(selectedLesson, signal, requestedRoundId)
      : await readStudentCheckIns(signal, qrScanPass.value || qrLocationPass.value ? null : scanned,
        { includeDesk: !requireDeviceCookieReadback })
    if (!current()) return false
    const updated = displayed && !staff.value
      ? await refreshStudentCheckInReceipt(displayed, data, id => readOwnAttendance(id, signal), { quiet: background }) : null
    if (!current()) return false
    if (staff.value) applyTeacherRound(data, requestedRoundId, requestStartedAt)
    else apply(data, requestedRoundId)
    if (scanned && scanned === proof.value) {
      const pass = data.qrScanPass
      const deadline = Date.parse(pass?.expiresAt)
      if (pass && pass.lessonId === scanned.lessonId && pass.roundId === scanned.roundId
          && /^scan\.[0-9]{10}\.[A-Za-z0-9_-]{43}$/.test(pass.token ?? '')
          && deadline > now.value && deadline <= Date.parse(scannedLesson.value?.round.expiresAt)) {
        qrScanPass.value = { ...pass, deadline }
      }
    }
    if (probeConnection) {
      networkOffline.value = false
      if (error.value === offlineSubmission) error.value = ''
    }
    checkingDesk.value = false
    if (displayed) receipt.value = updated
    if (!staff.value) {
      if (attendanceReadLesson.value) void readSelectedAttendance(!background)
      else void readLatestSavedCheckIn(background, observed)
    }
  } catch (failure) {
    if (!current()) return false
    if ([401, 403, 404].includes(failure.response?.status)) {
      if (probeConnection) networkOffline.value = false
      heldDeviceReviewRound.value = ''
      desk.value = null
      blockedScanLessonId.value = ''
      closingRoundId.value = ''
      pendingStart.value = null
      teacherRoundNotice.value = ''
      selection.value = null
      requireStudentChoice.value = false
      checkingDesk.value = false
      connectionStale.value = false
      receipt.value = null
      clearRecentReceipt()
    } else if (desk.value) connectionStale.value = true
    if (!networkOffline.value && (!quiet || !desk.value)) error.value = message(failure, '暂时无法读取课堂签到，请刷新重试')
    return false
  } finally {
    deskRead = undefined
    reading.value = false
    refreshIfQueued()
  }
  if (!staff.value) await resolveScan()
  return true
}

async function devicePosition(expiresAt, { qr = false, maxAccuracyMeters, radiusMeters, switching = false, refreshingLocation = false } = {}) {
  const policy = document.permissionsPolicy || document.featurePolicy
  const outcome = refreshingLocation ? '本次未更新定位'
    : switching ? '本次未切换' : staff.value ? '本轮未发起' : '本次未提交'
  const expiresIn = () => Date.parse(expiresAt) - serverTime()
  const endedMessage = qr ? '定位签到已超时，请重新扫码'
    : switching ? `原签到已结束，${outcome}。`
      : staff.value ? '课程已结束，本轮未发起。' : '本轮签到已结束，本次未提交。请查看本节考勤。'
  if (expiresIn() <= 0) throw new Error(endedMessage)
  const geolocation = navigator.geolocation
  if (!window.isSecureContext || !geolocation?.watchPosition || policy?.allowsFeature?.('geolocation') === false) {
    const alternative = staff.value ? '也可回到点名名单现场登记' : '也可请老师现场登记'
    throw new Error(`此页面无法使用定位，${outcome}。请用系统浏览器打开，${alternative}。`)
  }
  const request = new AbortController()
  const cancelOnLeave = () => request.abort(lifetime.signal.reason)
  if (lifetime.signal.aborted) cancelOnLeave()
  else lifetime.signal.addEventListener('abort', cancelOnLeave, { once: true })
  locationRequest.value = request
  locationMessage.value = '正在获取位置，若浏览器询问，请允许访问位置。'
  try {
    return await readCheckInPosition(geolocation, request.signal, {
      waitMs: Math.min(30_000, expiresIn()),
      maxAccuracyMeters,
      radiusMeters,
      onLowAccuracy: () => { locationMessage.value = '正在获取更精确的位置。' },
      onRetry: () => { locationMessage.value = '定位暂不可用，正在重试。' },
    })
  } catch (failure) {
    if (lifetime.signal.aborted) throw failure
    if (request.signal.aborted) return null
    if (expiresIn() <= 0) throw new Error(endedMessage, { cause: failure })
    if (failure?.code === 1) throw new Error(`未允许位置访问，${outcome}。请在浏览器设置中允许位置后重试。`, { cause: failure })
    if (failure?.name === 'AccuracyError') throw new Error(`位置精度不足，${outcome}。请靠近窗边后重试。`, { cause: failure })
    if (failure?.name === 'FreshPositionError') throw new Error(`未取得本次定位，${outcome}。请重新定位。`, { cause: failure })
    if (failure?.code === 3 || failure?.name === 'TimeoutError') throw new Error(`定位超时，${outcome}。请确认位置权限后重新定位。`, { cause: failure })
    throw new Error(`无法取得位置，${outcome}。请打开系统定位后重试。`, { cause: failure })
  } finally {
    lifetime.signal.removeEventListener('abort', cancelOnLeave)
    locationRequest.value = null
    if (!request.signal.aborted) locationMessage.value = ''
  }
}

function cancelLocation(note = staff.value ? '已取消定位，本轮未发起。' : '已取消定位，本次未提交。') {
  const request = locationRequest.value
  if (!request) return
  request.abort()
  locationMessage.value = note
}

async function perform(action, fallback) {
  if (busy.value || lifetime.signal.aborted || (staff.value && teacherRetrySeconds.value > 0)) return
  mutation++
  busy.value = true
  error.value = ''
  sessionRecoveryError.value = ''
  locationMessage.value = ''
  teacherRetry.value = null
  if (staff.value) teacherRoundNotice.value = ''
  try { await action() }
  catch (failure) {
    if (!lifetime.signal.aborted) {
      error.value = message(failure, fallback)
      if (isCheckInSessionConflict(failure)) sessionRecoveryError.value = error.value
    }
  } finally {
    busy.value = false
    waitingToRetry.value = false
    refreshIfQueued()
  }
}

function showTeacherRateLimit(failure, action) {
  if (failure.response?.status !== 429) return false
  const seconds = Number(failure.response.headers?.['retry-after'])
  elapsed.value = performance.now()
  teacherRetry.value = {
    action,
    until: now.value + (Number.isSafeInteger(seconds) && seconds > 0 ? seconds * 1000 : 0),
  }
  return true
}

async function readTeacherReceipt(target, roundId) {
  const version = deskVersion
  checkingReceipt.value = true
  checkingDesk.value = true
  try {
    const { data, requestStartedAt } = await readTeacherCheckIn(target, lifetime.signal, roundId)
    if (lifetime.signal.aborted || target !== lessonId.value) return null
    applyTeacherRound(data, roundId, requestStartedAt)
    if (version === deskVersion) checkingDesk.value = false
    return data
  } catch (failure) {
    if (!lifetime.signal.aborted && target === lessonId.value && desk.value
        && ![401, 403, 404].includes(failure.response?.status)) connectionStale.value = true
    throw failure
  } finally {
    checkingReceipt.value = false
  }
}

async function openRound(replacing = null) {
  const replaceRoundId = replacing?.id ?? null
  const refreshingLocation = replacing?.refreshLocation === true
  const ready = () => canStart.value && !awaitingFinalReceipt.value && (round.value?.id ?? null) === replaceRoundId
    && (!replacing || switchTarget.value?.id === replaceRoundId && serverTime() < Date.parse(round.value?.expiresAt))
  if (!ready() || networkOffline.value || checkingDesk.value) return
  const retry = pendingStart.value
  if (retry && ((retry.replaceRoundId ?? null) !== replaceRoundId || Boolean(retry.refreshLocation) !== refreshingLocation)) return
  const selected = replacing ? switchChoice.value : choice.value
  if (!retry && (!selected || !refreshingLocation && selected === 'PATTERN' && !patternReady.value)) return
  const action = refreshingLocation ? '更新定位' : replacing ? '切换' : '发起'
  await perform(async () => {
    const target = lessonId.value
    const version = deskVersion
    const current = () => !lifetime.signal.aborted && target === lessonId.value
    const attempt = retry ?? {
      requestId: crypto.randomUUID(),
      previousRoundId: !replacing && desk.value?.roundReceipt?.endedAt ? desk.value.roundReceipt.roundId : null,
      ...(replacing ? { replaceRoundId } : {}),
      ...(refreshingLocation ? { refreshLocation: true } : {}),
      method: selected,
      pattern: !refreshingLocation && selected === 'PATTERN' ? [...pattern.value] : undefined,
    }
    const position = await devicePosition(replacing ? round.value.expiresAt : desk.value.endsAt, { switching: Boolean(replacing), refreshingLocation })
    if (!position) return
    const input = { ...attempt, position }
    if (!current() || networkOffline.value) return
    if (version !== deskVersion || !ready()) {
      throw new Error(`签到状态已变化，本次未${action}。`)
    }
    if (serverTime() >= Date.parse(desk.value?.endsAt)) {
      throw new Error('课程已结束，本轮未发起。')
    }
    pendingStart.value = attempt
    try {
      const { data, requestStartedAt } = await startClassCheckIn(target, input, lifetime.signal, {
        isCurrent: () => current() && !networkOffline.value && version === deskVersion && ready(),
        onWait: () => { waitingToRetry.value = true },
      }).finally(() => { waitingToRetry.value = false })
      if (!current()) return
      if (data?.requestedRoundReceipt?.roundId !== attempt.requestId) throw new Error(`未收到本次${action}回执`)
      applyTeacherRound(data, attempt.requestId, requestStartedAt)
    } catch (failure) {
      if (!current()) return
      const status = failure.response?.status
      if (showTeacherRateLimit(failure, action)) {
        if (!retry) pendingStart.value = null
        return
      }
      if ((!retry && isTeachingAdmissionRejection(failure)) || (status && status !== 409 && status !== 408 && status < 500)) {
        pendingStart.value = null
        throw failure
      }
      if (networkOffline.value) return
      const state = await readTeacherReceipt(target, attempt.requestId).catch(readFailure => {
        if (readFailure.response?.status < 500 && readFailure.response.status !== 429) throw readFailure
        throw new Error(`暂未确认${action}结果，页面会继续核对。`, { cause: readFailure })
      })
      if (status === 409 && state && !state.requestedRoundReceipt) {
        pendingStart.value = null
        teacherRoundNotice.value = ''
        throw failure
      }
    }
  }, refreshingLocation ? '未能更新定位，请刷新后重试' : `未能${action}签到，请刷新后重试`)
  if (replacing) {
    if (round.value?.id !== replaceRoundId) switchDialog.value?.close()
  } else if (round.value) {
    await nextTick()
    activeRoundHeading.value?.focus({ preventScroll: true })
  }
}

function openSwitchDialog(refreshingLocation = false) {
  const dialog = switchDialog.value
  if (switchBlocked.value || !dialog || dialog.open || pendingStart.value && !pendingSwitch.value) return
  const active = round.value
  const retry = pendingStart.value?.replaceRoundId === active.id ? pendingStart.value : null
  if (retry && (retry.refreshLocation === true) !== refreshingLocation) return
  if (refreshingLocation && !teacherAccuracyLimit.value) return
  switchTarget.value = { id: active.id, method: active.method, refreshLocation: refreshingLocation }
  switchChoice.value = retry?.method ?? (refreshingLocation ? active.method : '')
  resetMethodFields(retry?.pattern)
  dialog.showModal()
}

async function switchMethod() {
  if (switchActionBlocked.value) return
  const source = switchTarget.value
  if (pendingSwitch.value && (!await refresh() || switchTarget.value !== source || !pendingSwitch.value)) return
  await openRound(source)
}

function cancelSwitchDialog(event) {
  if (busy.value && !locating.value) {
    event.preventDefault()
    return
  }
  locationRequest.value?.abort()
  error.value = ''
  locationMessage.value = ''
}

async function onSwitchDialogClosed() {
  if (switchDialog.value?.open) return
  const source = switchTarget.value
  switchTarget.value = null
  switchChoice.value = ''
  if (!source || round.value?.id === source.id) return
  await nextTick()
  if (!lifetime.signal.aborted && !switchDialog.value?.open
      && (document.activeElement === switchOpener.value || document.activeElement === document.body)) {
    (activeRoundHeading.value ?? pendingRoundHeading.value ?? endedRoundHeading.value ?? checkInHeading.value)
      ?.focus({ preventScroll: true })
  }
}

function requestRoundEnd() {
  if (endBlocked.value || lifetime.signal.aborted) return
  const target = { lessonId: lessonId.value, roundId: round.value.id }
  if (!supportsCheckInDialog) {
    if (window.confirm(`结束本轮签到？\n${endSummary.value}\n${endNote}`)) void closeRound(target)
    return
  }
  const dialog = endDialog.value
  if (!dialog || dialog.open) return
  endTarget.value = target
  dialog.returnValue = ''
  dialog.showModal()
}

async function onEndDialogClosed(event) {
  const dialog = event.currentTarget
  if (dialog.open) return
  const target = endTarget.value
  const decision = dialog.returnValue
  dialog.returnValue = ''
  endTarget.value = null
  if (!target || lifetime.signal.aborted) return
  if (decision === 'end') await closeRound(target)
  if (round.value?.id === target.roundId && !awaitingFinalReceipt.value) return
  await nextTick()
  // The invoking control can disappear when the round closes in another tab or reaches its deadline.
  if (!lifetime.signal.aborted && !dialog.open && document.activeElement === document.body) {
    (pendingRoundHeading.value ?? activeRoundHeading.value ?? endedRoundHeading.value ?? checkInHeading.value)
      ?.focus({ preventScroll: true })
  }
}

async function closeRound({ lessonId: target, roundId: id }) {
  if (endBlocked.value || lessonId.value !== target || round.value?.id !== id
      || serverTime() >= Date.parse(round.value.expiresAt)) return
  const version = deskVersion
  await perform(async () => {
    closingRoundId.value = id
    try {
      const { data, requestStartedAt } = await endClassCheckIn(target, id, lifetime.signal, {
        isCurrent: () => !lifetime.signal.aborted && !networkOffline.value && version === deskVersion
          && target === lessonId.value && round.value?.id === id,
        onWait: () => { waitingToRetry.value = true },
      }).finally(() => { waitingToRetry.value = false })
      if (!lifetime.signal.aborted && target === lessonId.value) applyTeacherRound(data, id, requestStartedAt)
    } catch (failure) {
      if (lifetime.signal.aborted || target !== lessonId.value) return
      const status = failure.response?.status
      if (showTeacherRateLimit(failure, '结束')) {
        closingRoundId.value = ''
        return
      }
      if (status && status !== 409 && status !== 408 && status < 500) {
        closingRoundId.value = ''
        if ([401, 403, 404].includes(status)) recheckDesk()
        throw failure
      }
      if (!networkOffline.value) await readTeacherReceipt(target, id)
    }
  }, '暂未确认签到是否结束，请刷新核对')
}

function showReceipt(result, scanned) {
  pendingCheckIn.resolve(result.lessonId)
  if (unconfirmedLesson.value === result.lessonId) unconfirmedLesson.value = ''
  const active = desk.value?.lessons?.find(item => item.lessonId === result.lessonId)
  if (active && active.status !== result.status) {
    // Keep the confirmed write visible while the next desk read is still pending.
    const updated = { ...active, status: result.status, currentCheckIn: result.currentCheckIn,
      deviceReviewCode: null, deviceReviewExpiresAt: null, deviceReviewComplete: false }
    desk.value = { ...desk.value, lessons: desk.value.lessons.map(item => item === active ? updated : item) }
  }
  receipt.value = result
  const shown = receipt.value
  if (scanned) clearProof(scanned)
  pattern.value = []
  password.value = ''
  void nextTick(() => {
    if (!lifetime.signal.aborted && receipt.value === shown && document.activeElement === document.body) {
      receiptHeading.value?.focus()
    }
  })
}

function showPendingDeviceReview(course, scanned) {
  selection.value = studentCourseSnapshot(course)
  if (unconfirmedLesson.value !== course.lessonId) {
    if (!pendingCheckIn.has(course.lessonId)) pendingCheckIn.remember(course.lessonId)
    unconfirmedLesson.value = course.lessonId
  }
  if (scanned) clearProof(scanned)
  if (error.value === unconfirmedSubmission) error.value = ''
}

async function retryUnconfirmedCheckIn(event) {
  const restoreFocus = event.currentTarget === document.activeElement
  await refresh()
  if (!restoreFocus) return
  await nextTick()
  if (!lifetime.signal.aborted && document.activeElement === document.body) {
    studentReviewTitle.value?.focus({ preventScroll: true })
  }
}

function confirmReadback(result) {
  const scanned = proof.value?.lessonId === result.lessonId ? proof.value : null
  showReceipt({ lessonId: result.lessonId, course: result.course, status: result.status,
    currentCheckIn: result.currentCheckIn, title: studentReceiptTitle(result) }, scanned)
  error.value = ''
}

async function checkStudentResult(id) {
  checkingReceipt.value = true
  try {
    return await readOwnAttendance(id)
  } finally {
    checkingReceipt.value = false
  }
}

async function refreshDisplayedReceipt() {
  const previous = receipt.value
  if (!previous || studentOffline.value || reading.value) return
  await perform(async () => {
    checkingReceipt.value = true
    try {
      const result = await refreshStudentCheckInReceipt(previous, null, readOwnAttendance)
      if (lifetime.signal.aborted || studentOffline.value || receipt.value !== previous) return
      receipt.value = result
      if (!result) error.value = '暂未读到本节考勤。'
    } finally {
      checkingReceipt.value = false
    }
  }, '暂未读到本节考勤，请稍后核对')
}

async function readOwnAttendance(id, signal = lifetime.signal, { includeCancelled = false } = {}) {
  const { data } = await readStudentCheckInAttendance(id, signal)
  const { lesson, entries, currentCheckIn } = validatedDetail(data, id, 1)
  if (lesson.cancelled) return includeCancelled ? { lessonId: id, course: lesson.course, cancelled: true } : null
  if (entries.length !== 1) return null
  if (!validCurrentCheckIn(currentCheckIn, entries[0].status)) throw new Error('本节考勤记录读取不完整')
  return { lessonId: id, course: lesson.course, status: entries[0].status, currentCheckIn }
}

watch(attendanceReadLesson, () => {
  attendanceRead.value?.controller.abort()
  selectedAttendance.value = null
  attendanceRead.value = null
}, { flush: 'sync' })

function saveSelectedAttendance(lessonId, result) {
  const retryAfter = unconfirmedLesson.value || !result ? 12_000 : 60_000
  selectedAttendance.value = { ...result, lessonId, checkAfter: performance.now() + retryAfter }
}

async function readSelectedAttendance(force = false) {
  const id = attendanceReadLesson.value
  const previous = attendanceRead.value
  if (!id || busy.value || studentOffline.value || lifetime.signal.aborted ||
      (!force && (previous || performance.now() < selectedAttendance.value?.checkAfter))) return
  previous?.controller.abort()
  const request = { controller: new AbortController() }
  attendanceRead.value = request
  const observed = mutation
  const version = deskVersion
  const current = () => !lifetime.signal.aborted && !request.controller.signal.aborted && observed === mutation && version === deskVersion &&
    attendanceRead.value === request && attendanceReadLesson.value === id
  try {
    const result = await readOwnAttendance(id, request.controller.signal, { includeCancelled: true })
    if (!current()) return
    if (unconfirmedLesson.value === id && result?.status && result.status !== 'UNKNOWN') {
      confirmReadback(result)
    } else saveSelectedAttendance(id, result)
  } catch {
    if (current()) saveSelectedAttendance(id, null)
  } finally {
    if (attendanceRead.value === request) attendanceRead.value = null
  }
}

async function resolveScan() {
  const scanned = proof.value
  if (!scanned || reading.value || busy.value || studentOffline.value || lifetime.signal.aborted) return
  if (awaitingScanReadback.value) {
    await readScannedAttendance(scanned)
    return
  }
  const course = scannedLesson.value
  if (course?.browserReserved === true) {
    clearProof(scanned)
    selection.value = studentCourseSnapshot(course)
    return
  }
  if (course?.status === 'UNKNOWN' && deviceNeedsVerification.value && hasQr.value) return
  if (resolvedProof === scanned && (!qrLocationPass.value || scannedLesson.value?.status === 'UNKNOWN')) return
  resolvedProof = scanned
  if (pendingCheckIn.has(scanned.lessonId)) {
    unconfirmedLesson.value = scanned.lessonId
    void readSelectedAttendance()
    return
  }
  if (course?.status === 'UNKNOWN' && hasQr.value && !deviceBlocked.value) {
    if (course.round.requiresLocation === true) {
      if (!course.round.qrConfirmationRequired) await prepareQrLocation(course, scanned)
    } else {
      await checkIn()
    }
    return
  }
  // Subsequent checks for this scan only read attendance.
  scanReadback.value = { scan: scanned, failed: false }
  qrLocationPass.value = null
  qrScanPass.value = null
  await readScannedAttendance(scanned)
}

async function readScannedAttendance(scanned) {
  const recorded = studentLessons.value.find(item => item.lessonId === scanned.lessonId && item.status !== 'UNKNOWN')
  if (recorded) {
    confirmReadback(recorded)
    return
  }
  const current = () => !lifetime.signal.aborted && scanned === proof.value
  await perform(async () => {
    let result
    try { result = await checkStudentResult(scanned.lessonId) }
    catch (failure) {
      if (!current()) return
      if (![403, 404].includes(failure.response?.status)) {
        scanReadback.value = { scan: scanned, failed: true }
        return
      }
    }
    if (!current()) return
    if (result && result.status !== 'UNKNOWN') confirmReadback(result)
    else {
      const course = scannedLesson.value
      clearProof(scanned)
      if (deviceBlocked.value) return
      if (!result) error.value = '该课次无法签到，请核对课堂码'
      else if (!course) {
        const replacement = studentLessons.value.find(item => item.lessonId === scanned.lessonId)
        if (!replacement) {
          showReceipt({ lessonId: result.lessonId, course: result.course, status: result.status,
            title: '本轮已结束，仍待点名' }, null)
        } else {
          selection.value = studentCourseSnapshot(replacement)
          error.value = replacement.round.method === 'QR' ? '本轮签到已更新，请重新扫码' : '签到方式已更新，请按当前方式签到'
        }
      } else if (scannedQrRemaining(scanned, course) <= 0) error.value = '二维码已过期，请重新扫码'
      else error.value = '未能确认本轮签到，请刷新'
    }
  }, '暂未查到签到结果，请刷新')
}

async function signStudentAction(purpose, lessonId, input) {
  const checkedDesk = desk.value
  try {
    return await signCheckInAction(checkedDesk, purpose, lessonId, input, lifetime.signal)
  } catch (failure) {
    if (!(failure instanceof CheckInBrowserKeyUnavailable)) throw failure
    if (lifetime.signal.aborted || desk.value !== checkedDesk) return null
    desk.value = withoutCheckInBrowserKey(checkedDesk, true)
    resolvedProof = null
    void nextTick(() => {
      if (deviceKeyMissing.value && document.activeElement === document.body) {
        verificationHeading.value?.focus({ preventScroll: true })
      }
    })
    return null
  }
}

async function prepareQrLocation(course, scanned, confirmationToken) {
  const current = () => !lifetime.signal.aborted && scanned === proof.value
  const scanPass = validScanPass.value
  if (course.round.qrConfirmationRequired && (!scanPass || !confirmationToken)) return
  const admissionRemaining = () => scanPass
    ? scanPass.deadline - serverTime()
    : scannedQrRemaining(scanned, course)
  await perform(async () => {
    try {
      const signed = await signStudentAction('qr-location', course.lessonId, {
        roundId: scanned.roundId,
        token: scanPass?.token ?? scanned.token,
        ...(confirmationToken ? { firstToken: scanned.token, confirmationToken } : {}),
      })
      if (!signed || !current()) return
      if (studentOffline.value) {
        resolvedProof = null
        return
      }
      const remainingMs = admissionRemaining()
      if (remainingMs <= 0) throw new Error('二维码已过期，请重新扫码')
      const { data } = await admitQrLocation(course.lessonId, signed, lifetime.signal, {
        remainingMs,
        isCurrent: () => current() && !studentOffline.value && round.value?.id === course.round.id,
      })
      if (!current()) return
      const deadline = Date.parse(data?.expiresAt)
      const sample = Date.parse(data?.serverNow)
      if (!/^[0-9]{10}\.[A-Za-z0-9_-]{43}$/.test(data?.token ?? '')
          || !(deadline <= Date.parse(course.round.expiresAt))) throw new Error('未能确认课堂码，请重新扫码')
      if (Number.isFinite(sample)) observeServerTime(sample)
      if (deadline <= serverTime()) throw new Error('定位签到已超时，请重新扫码')
      qrLocationPass.value = { token: data.token, expiresAt: data.expiresAt, deadline }
      qrScanPass.value = null
      forgetCheckInLink()
    } catch (failure) {
      if (!current()) return
      if (studentOffline.value) {
        resolvedProof = null
        return
      }
      const status = failure.response?.status
      if (status === 409) {
        const result = await checkStudentResult(course.lessonId).catch(() => null)
        if (!current()) return
        if (result && result.status !== 'UNKNOWN') { confirmReadback(result); return }
        requireDeviceCookieReadback = true
        recheckDesk()
      }
      clearProof(scanned)
      const busyResponse = status === 429 || status === 503
      if ((!status || busyResponse) && admissionRemaining() <= 0) {
        throw new Error('二维码已过期，请重新扫码', { cause: failure })
      }
      if (busyResponse) throw new Error('当前签到较忙，请重新扫码', { cause: failure })
      throw failure
    }
  }, '未能确认课堂码，请重新扫码')
}

function showStudentLesson(id, event) {
  if (busy.value || checkingDesk.value || deviceBlocked.value || lifetime.signal.aborted) return
  const next = id ? studentLessons.value.find(item => item.lessonId === id) : null
  if (id && !next) { void refresh(); return }
  const moveFocus = event?.currentTarget === document.activeElement
  selection.value = next ? studentCourseSnapshot(next) : null
  requireStudentChoice.value = !next
  receipt.value = null
  error.value = ''
  unconfirmedLesson.value = pendingFor(next?.lessonId)
  void refresh()
  if (moveFocus) void nextTick(() => {
    if (!lifetime.signal.aborted && document.activeElement === document.body) studentSectionTitle.value?.focus({ preventScroll: true })
  })
}

function showOtherStudentLessons(event) {
  const others = otherStudentLessons.value
  if (others.length) showStudentLesson(others.length === 1 ? others[0].lessonId : '', event)
}

async function checkIn() {
  if (studentOffline.value) {
    error.value = offlineSubmission
    return
  }
  const active = round.value
  const course = studentLesson.value
  if (checkingDesk.value || deviceBlocked.value || deviceNeedsVerification.value || needsSubmissionReadback.value || awaitingScanReadback.value ||
      !active || !course || course.status !== 'UNKNOWN' || studentLessonReserved.value || reviewCode.value) return
  const version = deskVersion
  const scanned = proof.value
  const locationPass = qrLocationPass.value
  const scanPass = validScanPass.value
  const pass = locationPass ?? scanPass
  if (active.method === 'QR' && !canSubmitQr.value) return
  if (active.method === 'PASSWORD' && !/^[0-9]{6}$/.test(password.value)) return
  if (active.method === 'PATTERN' && !patternReady.value) return
  const current = () => !lifetime.signal.aborted && scanned === proof.value
  await perform(async () => {
    const input = { roundId: active.id }
    if (needsPosition.value) {
      try {
        input.position = await devicePosition(pass?.expiresAt ?? active.expiresAt, {
          qr: Boolean(locationPass),
          maxAccuracyMeters: active.maxStudentAccuracyMeters,
          radiusMeters: activeLocationRadius.value,
        })
      } catch (failure) {
        if (!current()) return
        if (studentOffline.value) throw failure
        // Another browser may have recorded attendance while this device was locating.
        const result = await checkStudentResult(course.lessonId).catch(() => null)
        if (!current()) return
        if (!result || result.status === 'UNKNOWN') throw failure
        confirmReadback(result)
        return
      }
      if (!input.position) return
    }
    if (active.method === 'PATTERN') input.pattern = pattern.value
    if (active.method === 'PASSWORD') input.password = password.value
    if (active.method === 'QR') input.token = pass?.token ?? scanned.token
    if (!current()) return
    const signed = await signStudentAction('submit', course.lessonId, input)
    if (!signed || !current()) return
    if (studentOffline.value) {
      if (scanned) resolvedProof = null
      throw new Error(offlineSubmission)
    }
    if (version !== deskVersion) throw new Error('签到状态正在核对，本次未提交。')
    const submittedAt = performance.now()
    const currentTime = serverTime(submittedAt)
    const roundRemainingMs = Date.parse(active.expiresAt) - currentTime
    if (roundRemainingMs <= 0 || round.value?.id !== active.id) {
      if (scanned) clearProof(scanned)
      throw new Error('本轮签到已结束')
    }
    const proofRemainingMs = pass ? pass.deadline - currentTime
      : scanned ? scannedQrRemaining(scanned, course, submittedAt) : Infinity
    const remainingMs = Math.min(roundRemainingMs, proofRemainingMs)
    if (remainingMs <= 0) {
      clearProof(scanned)
      throw new Error(locationPass ? '定位签到已超时，请重新扫码' : '二维码已过期，请重新扫码')
    }
    // A refresh can interrupt the response after the server has received the request.
    // Keep only the lesson reference so recovery always reads the server first.
    pendingCheckIn.remember(course.lessonId)
    unconfirmedLesson.value = ''
    try {
      const { data } = await submitClassCheckIn(course.lessonId, signed, lifetime.signal, {
        remainingMs,
        withPosition: Boolean(input.position),
        withScanPass: Boolean(scanPass),
        waitForInFlightResponse: active.method === 'QR',
        onWait: () => { waitingToRetry.value = true },
        isCurrent: () => current() && !studentOffline.value && version === deskVersion && round.value?.id === active.id,
      })
      if (!current()) return
      const result = validatedStudentCheckInReceipt(data, course.lessonId, active.expiresAt)
      if (result.status === 'UNKNOWN') {
        desk.value = { ...desk.value, lessons: desk.value.lessons.map(item => item.lessonId === course.lessonId
          ? { ...item, deviceReviewComplete: false, deviceReviewCode: result.deviceReviewCode,
            deviceReviewExpiresAt: result.deviceReviewExpiresAt } : item) }
        showPendingDeviceReview(course, scanned)
        password.value = ''
        pattern.value = []
        await nextTick()
        if (!lifetime.signal.aborted && studentLesson.value?.lessonId === course.lessonId && document.activeElement === document.body) {
          studentReviewTitle.value?.focus({ preventScroll: true })
        }
        return
      }
      showReceipt({ lessonId: course.lessonId, course: course.course, status: result.status,
        currentCheckIn: result.recorded ? true : result.currentCheckIn,
        title: result.recorded ? '签到成功' : studentReceiptTitle(result) }, scanned)
    } catch (failure) {
      if (!current()) return
      const status = failure.response?.status
      if (!isTeachingAdmissionRejection(failure) && (!status || status === 408 || status >= 500)) {
        const result = await checkStudentResult(course.lessonId).catch(() => null)
        if (!current()) return
        if (result && result.status !== 'UNKNOWN') { confirmReadback(result); return }
        unconfirmedLesson.value = course.lessonId
        if (result?.status === 'UNKNOWN') saveSelectedAttendance(course.lessonId, result)
        recheckDesk()
        throw new Error(unconfirmedSubmission, { cause: failure })
      }
      pendingCheckIn.resolve(course.lessonId)
      if (isCheckInSessionConflict(failure)) selection.value = studentCourseSnapshot(course)
      else if (status === 409) {
        const result = await checkStudentResult(course.lessonId).catch(() => null)
        if (!current()) return
        if (result && result.status !== 'UNKNOWN') { confirmReadback(result); return }
        requireDeviceCookieReadback = true
        recheckDesk()
      }
      if (scanned && [400, 409].includes(status)) clearProof(scanned)
      throw failure
    }
  }, '未能确认签到，请刷新查看记录后再试')
}

function clearProof(scanned = proof.value) {
  if (scanned !== proof.value) return
  qrLocationPass.value = null
  qrScanPass.value = null
  scanReadback.value = null
  proof.value = null
  resolvedProof = null
  forgetCheckInLink()
}

function resetMethodFields(value = []) {
  pattern.value = [...value]
  patternDrawing.value = false
  error.value = ''
  locationMessage.value = ''
}

function rememberTeacherMethod(method) {
  const url = new URL(window.location.href)
  if (url.searchParams.get('method') === method) return
  url.searchParams.set('method', method)
  window.history.replaceState(window.history.state, '', url)
}

function changeCheckInMethod(method) {
  resetMethodFields()
  rememberTeacherMethod(method)
}

function enterPassword(event) {
  const input = event.target
  const digits = input.value.replace(/[０-９]/g, digit => String.fromCharCode(digit.charCodeAt(0) - 0xfee0))
    .replace(/[^0-9]/g, '').slice(0, 6)
  password.value = digits
  if (input.value !== digits) input.value = digits
}

async function retryDeviceVerification(event) {
  const restoreFocus = document.activeElement === event.currentTarget
  if (!await refresh() || !restoreFocus || !scannerReady.value || receipt.value) return
  await nextTick()
  if (document.activeElement !== document.body) return
  if (chooseStudentCourse.value || (round.value && round.value.method !== 'QR')) {
    studentSectionTitle.value?.focus({ preventScroll: true })
  } else {
    scanner.value?.focusTrigger()
  }
}

watch(scannerReady, ready => {
  if (ready || !scanner.value?.ownsFocus()) return
  void nextTick(() => {
    if (!scannerReady.value) (verificationHeading.value ?? checkInHeading.value)?.focus({ preventScroll: true })
  })
})

watch(deviceReviewComplete, async approved => {
  const focused = document.activeElement
  if (!approved || !focused?.closest('.device-review-receipt')) return
  await nextTick()
  if (!focused.isConnected && document.activeElement === document.body) {
    studentSectionTitle.value?.focus({ preventScroll: true })
  }
})

watch([() => studentLesson.value?.lessonId, () => round.value?.id, deviceNeedsVerification], () => {
  pattern.value = []
  password.value = ''
  locationMessage.value = ''
})
watch(checkInLinkGeneration, () => {
  if (staff.value || lifetime.signal.aborted) return
  locationRequest.value?.abort()
  locationMessage.value = ''
  qrLocationPass.value = null
  qrScanPass.value = null
  scanReadback.value = null
  proof.value = pendingCheckInLink()
  blockedScanLessonId.value = ''
  error.value = ''
  unconfirmedLesson.value = proof.value ? pendingFor(proof.value.lessonId) : pendingCheckIn.latest()
  receipt.value = null
  selection.value = null
  requireStudentChoice.value = false
  // Give the new, short-lived classroom code priority over an obsolete read.
  deskRead?.abort()
  recheckDesk()
})
watch(userSessionGeneration, () => {
  lifetime.abort()
  switchDialog.value?.close()
  endDialog.value?.close()
  heldDeviceReviewRound.value = ''
  tick.stop()
  poll.stop()
  clearProof()
  desk.value = null
  blockedScanLessonId.value = ''
  checkingDesk.value = false
  refreshQueued = false
  connectionStale.value = false
  teacherRetry.value = null
  closingRoundId.value = ''
  pendingStart.value = null
  teacherRoundNotice.value = ''
  ended.value = false
  receipt.value = null
  selection.value = null
  requireStudentChoice.value = false
  clearRecentReceipt()
  unconfirmedLesson.value = ''
  locationMessage.value = ''
  password.value = ''
  qrImage.value = null
  qrDisplayDeadline.value = null
  error.value = '登录状态已变化，请重新打开课堂签到'
}, { flush: 'sync' })

async function renderQr() {
  const current = round.value
  if (!staff.value || current?.method !== 'QR' || !current.token) { qrImage.value = null; return }
  const frame = qrImage.value
  if (frame?.id === current.id && frame.token === current.token) {
    qrImage.value = { ...frame, displayUntil: qrDisplayDeadline.value }
    return
  }
  if (!(qrDisplayDeadline.value > performance.now())) return
  if (qrError.value === 'module') return
  qrError.value = ''
  const stillCurrent = () => !lifetime.signal.aborted && round.value?.id === current.id && round.value?.token === current.token
  let stage = 'module'
  try {
    const { default: encoder } = await import('qrcode')
    if (!stillCurrent()) return
    stage = 'encode'
    const url = `${window.location.origin}/class-check-in#checkin=${lessonId.value}.${current.id}.${current.token}`
    const image = await encoder.toDataURL(url, { errorCorrectionLevel: 'M', width: 768, margin: 4 })
    if (stillCurrent() && qrDisplayDeadline.value > performance.now()) {
      qrImage.value = { id: current.id, token: current.token, data: image, displayUntil: qrDisplayDeadline.value }
    }
  } catch {
    if (stillCurrent()) qrError.value = stage
  }
}

function restoreProjection() {
  if (!staff.value) return ''
  try {
    const raw = sessionStorage.getItem(projectionReloadKey)
    sessionStorage.removeItem(projectionReloadKey)
    const previous = JSON.parse(raw)
    return previous?.lessonId === lessonId.value ? checkInLessonId(previous.roundId) : ''
  } catch {
    return ''
  }
}

function reloadCheckInPage() {
  if (lifetime.signal.aborted) return
  lifetime.abort()
  window.location.reload()
}

async function recoverQr(event) {
  const action = qrFrame.value?.action
  if (!action || reading.value || busy.value || recoveringQr.value) return
  if (action === 'reload') {
    if (qrProjected.value) {
      try {
        sessionStorage.setItem(projectionReloadKey, JSON.stringify({ lessonId: lessonId.value, roundId: round.value.id }))
      } catch { /* Reload still recovers the classroom desk when storage is unavailable. */ }
    }
    reloadCheckInPage()
    return
  }
  const restoreFocus = event.currentTarget === document.activeElement
  recoveringQr.value = true
  try {
    if (action === 'encode') await renderQr()
    else await refresh(true, action === 'connect')
  } finally {
    recoveringQr.value = false
  }
  if (!restoreFocus) return
  await nextTick()
  if (!lifetime.signal.aborted && document.activeElement === document.body) {
    const destination = qrRecovery.value ?? activeRoundHeading.value ?? pendingRoundHeading.value
      ?? endedRoundHeading.value ?? checkInHeading.value
    destination?.focus({ preventScroll: true })
  }
}
watch([() => round.value?.id, () => round.value?.token, qrDisplayDeadline], renderQr)
watch(() => qrImage.value?.displayUntil, (deadline, _, onCleanup) => {
  if (!Number.isFinite(deadline)) return
  const timer = setTimeout(() => { elapsed.value = performance.now() },
    Math.max(0, Math.ceil(deadline - performance.now())))
  onCleanup(() => clearTimeout(timer))
})
watch([reviewDeadline, clockAnchor], ([deadline], _, onCleanup) => {
  if (!Number.isFinite(deadline)) return
  const timer = setTimeout(() => { elapsed.value = performance.now() },
    Math.max(0, Math.ceil(deadline - serverTime())))
  onCleanup(() => clearTimeout(timer))
})
watch(awaitingFinalReceipt, pending => {
  if (!teacherRoundSection.value?.contains(document.activeElement)) return
  void nextTick(() => {
    if (lifetime.signal.aborted || pending !== awaitingFinalReceipt.value || document.activeElement !== document.body) return
    const heading = pending ? pendingRoundHeading.value : round.value ? activeRoundHeading.value : endedRoundHeading.value
    const destination = heading ?? checkInHeading.value
    destination?.focus({ preventScroll: true })
  })
})
watch(() => round.value?.id, (id, previous) => {
  if (!staff.value) return
  if (id && !previous && teacherSetupSection.value?.contains(document.activeElement)) {
    void nextTick(() => {
      if (!lifetime.signal.aborted && round.value?.id === id && document.activeElement === document.body) {
        activeRoundHeading.value?.focus({ preventScroll: true })
      }
    })
  }
  if (switchTarget.value && id !== switchTarget.value.id && (!busy.value || locating.value)) {
    locationRequest.value?.abort()
    switchDialog.value?.close()
  }
  if (endTarget.value && id !== endTarget.value.roundId) endDialog.value?.close()
  if (id !== projectedRoundId.value) projectedRoundId.value = ''
  // A local deadline can pass before the next regular status read.
  if (!id && previous && desk.value?.round?.id === previous) recheckDesk()
})
watch([rosterRecorded, () => round.value?.id], ([complete, id]) => {
  if (!complete || id) return
  const focused = document.activeElement
  if (!teacherRoundSection.value?.contains(focused) && !teacherSetupSection.value?.contains(focused)) return
  void nextTick(() => {
    if (!lifetime.signal.aborted && rosterRecorded.value && !round.value && document.activeElement === document.body) {
      (endedRoundHeading.value ?? completedLessonHeading.value)?.focus({ preventScroll: true })
    }
  })
})

function toggleProjection() {
  if (staff.value && round.value?.method === 'QR') {
    projectedRoundId.value = qrProjected.value ? '' : round.value.id
  }
}

function exitProjectionOnEscape(event) {
  if (event.key !== 'Escape' || event.defaultPrevented || !qrProjected.value || endDialog.value?.open) return
  event.preventDefault()
  projectedRoundId.value = ''
  void nextTick(() => projectionToggle.value?.focus({ preventScroll: true }))
}

const tick = createForegroundPoll({ interval: 1000, jitter: 0, run: () => {
  const currentElapsed = performance.now()
  elapsed.value = currentElapsed
  if (!networkOffline.value && staff.value && round.value?.method === 'QR'
      && (qrExpired.value || Date.parse(round.value.qrRefreshAt) <= now.value) && currentElapsed >= nextQrRetry) {
    nextQrRetry = currentElapsed + 4000
    void refresh(true)
  }
  const locationExpired = qrLocationPass.value && qrLocationPass.value.deadline <= now.value
  const scanExpired = qrScanPass.value && qrScanPass.value.deadline <= now.value
  if ((locationExpired || scanExpired) && !busy.value) {
    clearProof()
    if (!unconfirmedLesson.value) error.value = locationExpired ? '定位签到已超时，请重新扫码' : '二维码已过期，请重新扫码'
  }
} })
const poll = createForegroundPoll({ interval: 7000 + Math.round(Math.random() * 2500), run: () => refresh(true) })

function checkOnReturn() {
  if (document.visibilityState !== 'visible') return
  if (networkOffline.value || locating.value) {
    elapsed.value = performance.now()
    // A browser permission prompt can briefly interrupt page visibility.
    if (!networkOffline.value) refreshQueued = true
    return
  }
  recheckDesk()
}

function connectionLost() {
  networkOffline.value = true
  reconnectFailed.value = false
  connectionStale.value = Boolean(desk.value)
  if (staff.value) {
    const outcome = switchTarget.value?.refreshLocation ? '本次未更新定位'
      : switchTarget.value ? '本次未切换' : '本轮未发起'
    cancelLocation(`网络已断开，${outcome}。联网后请重新定位。`)
    return
  }
  deskRead?.abort()
  attendanceRead.value?.controller.abort()
  const checked = readbackSnapshot.value
  if (checked) selectedAttendance.value = { ...checked, checkAfter: 0 }
  if (savedCheckIn.value) savedCheckInError.value = true
  cancelLocation(offlineSubmission)
}

function connectionRestored() {
  networkOffline.value = false
  if (error.value === offlineSubmission) error.value = ''
  checkOnReturn()
}

async function retryConnection(event) {
  if (reading.value || busy.value || lifetime.signal.aborted) return
  const restoreFocus = event?.currentTarget === document.activeElement
  reconnectFailed.value = false
  // Confirm reachability before lifting the browser's offline state.
  const restored = await refresh(true, true)
  if (!restored && networkOffline.value) {
    if (!lifetime.signal.aborted) reconnectFailed.value = true
    return
  }
  if (!restoreFocus) return
  await nextTick()
  if (!lifetime.signal.aborted && document.activeElement === document.body) {
    const destination = staff.value
      ? activeRoundHeading.value ?? endedRoundHeading.value ?? pendingRoundHeading.value ?? checkInHeading.value
      : receiptHeading.value ?? verificationHeading.value ?? studentSectionTitle.value ?? checkInHeading.value
    destination?.focus({ preventScroll: true })
  }
}

onMounted(async () => {
  const { signal } = lifetime
  document.addEventListener('visibilitychange', checkOnReturn, { signal })
  window.addEventListener('pageshow', event => { if (event.persisted) checkOnReturn() }, { signal })
  window.addEventListener('offline', connectionLost, { signal })
  window.addEventListener('online', connectionRestored, { signal })
  window.addEventListener('keydown', exitProjectionOnEscape, { signal })
  if (staff.value && typeof BroadcastChannel === 'function') {
    try { teacherChannel = new BroadcastChannel(teacherCheckInChannel) } catch { /* Regular refresh still works. */ }
    teacherChannel?.addEventListener('message', event => {
      if (staff.value && event.data === lessonId.value) recheckDesk()
    }, { signal })
    signal.addEventListener('abort', () => { teacherChannel?.close(); teacherChannel = null }, { once: true })
  }
  tick.start()
  await refresh()
  if (!lifetime.signal.aborted) poll.start()
})
onBeforeUnmount(() => { lifetime.abort(); tick.stop(); poll.stop() })
</script>

<template>
  <main class="check-in-page" :class="{ 'is-qr-projection': qrProjected }">
    <div class="check-in-wrap">
      <nav v-show="!qrProjected" class="check-in-nav" aria-label="课堂签到">
        <a :href="back" @click="forgetCheckInLink"><ArrowLeft aria-hidden="true" />{{ staff ? '返回点名' : '返回考勤' }}</a>
        <CampMark />
      </nav>
      <header class="check-in-title">
        <div class="check-in-title-row">
          <h1 ref="checkInHeading" tabindex="-1">{{ qrProjected ? desk.course : '课堂签到' }}</h1>
          <CheckInScanner
            v-if="scannerReady" ref="scanner" :key="userSessionGeneration" :disabled="busy"
            :live-pair="studentLessons.some(item => item.round.qrConfirmationRequired)"
            :connection-message="scannerConnectionMessage" :reconnecting="reading"
            :scan-rejection="rejectCameraQr" @scan="acceptCameraQr" @reload="reloadCheckInPage"
            @connection-pause="pauseCameraScan" @reconnect="retryConnection()"
          />
        </div>
        <p v-if="staff && desk && (!qrProjected || desk.room)">
          <template v-if="!qrProjected">{{ desk.course }}</template>
          <span v-if="desk.room" class="check-in-room">{{ qrProjected ? desk.room : ' · ' + desk.room }}</span>
        </p>
        <div v-if="!awaitingFinalReceipt && (!qrFrame || qrFrame.image)" class="check-in-connection" :class="{ 'is-stale': networkOffline || (connectionStale && desk), 'is-checking': checkingDesk && desk && !receiptNeedsReview }">
          <span role="status">{{ connectionMessage }}</span>
          <button v-if="networkOffline" type="button" :disabled="reading || busy" @click="retryConnection">
            <Refresh aria-hidden="true" />{{ reading ? '正在连接…' : '重试连接' }}
          </button>
          <button v-else-if="!networkOffline && connectionStale && desk && !pendingStart" type="button" :disabled="reading || busy" @click="refresh()">
            <Refresh aria-hidden="true" />刷新
          </button>
        </div>
      </header>

      <section v-if="!desk && !receipt && !error && !networkOffline" class="check-in-panel check-in-skeleton" aria-label="正在读取课堂签到" aria-busy="true">
        <span></span><span></span><span></span>
      </section>
      <section v-if="awaitingFinalReceipt" ref="teacherRoundSection" class="check-in-panel check-in-ended check-in-end-pending">
        <div class="round-ended-heading">
          <Refresh aria-hidden="true" />
          <div>
            <h2 ref="pendingRoundHeading" tabindex="-1">核对本轮结果</h2>
            <p role="status">{{ finalReceiptMessage }}</p>
          </div>
        </div>
        <button type="button" class="check-in-secondary" :disabled="reading || busy || checkingReceipt" @click="retryConnection">
          核对结果
        </button>
      </section>
      <section v-else-if="staff && desk && !round" class="check-in-panel">
        <div v-if="ended" class="check-in-ended">
          <div class="round-ended-heading" role="status">
            <CircleCheck aria-hidden="true" />
            <div>
              <h2 ref="endedRoundHeading" tabindex="-1">本轮签到已结束</h2>
              <p v-if="desk.roundReceipt?.endedAt">
                {{ checkInReceiptMethodLabel(desk.roundReceipt) }} · <time :datetime="desk.roundReceipt.endedAt">{{ teachingClock(desk.roundReceipt.endedAt) }}</time> 结束
              </p>
            </div>
          </div>
          <CheckInRoundCounts :signed="desk.roundReceipt?.signedCount" :on-time="desk.onTime" :pending="desk.unknown" />
          <a class="check-in-primary" :href="teacherRollCallUrl(lessonId, desk.unknown ? 'pending' : 'all')">
            {{ desk.unknown ? '查看待点名名单' : '查看本课点名' }}
            <ArrowRight aria-hidden="true" />
          </a>
        </div>
        <details v-if="canStart" ref="teacherSetupSection" class="check-in-setup" :open="!ended || setupRequested">
          <summary v-show="ended" class="check-in-restart">
            <ArrowRight aria-hidden="true" />再发起一轮
          </summary>
          <div class="check-in-setup-fields">
            <CheckInMethodPicker v-model="choice" :methods="methods" :disabled="setupLocked"
              description="check-in-method-help" @select="changeCheckInMethod" />
            <p id="check-in-method-help">{{ methods[choice].detail }}</p>
            <CheckInPattern v-if="choice === 'PATTERN'" v-model="pattern" v-model:drawing="patternDrawing" :disabled="setupLocked" />
            <p id="teacher-location-help">请在教室内发起。系统会核验学生是否在发起地点 {{ CHECK_IN_RADIUS_METERS }} 米内。</p>
            <div class="check-in-action">
              <button type="button" class="check-in-primary" :class="{ 'is-location-cancel': locating }"
                      :disabled="!locating && (networkOffline || busy || (pendingStart ? reading : checkingDesk || teacherRetrySeconds > 0 || (choice === 'PATTERN' && !patternReady)))"
                      :aria-busy="!locating && (busy || !!pendingStart && reading)"
                      :aria-describedby="!locating && !pendingStart ? 'teacher-location-help' : undefined"
                      @click="locating ? cancelLocation() : pendingStart ? retryConnection($event) : openRound()">
                <template v-if="locating">取消定位</template>
                <template v-else-if="!pendingStart && teacherRetrySeconds">{{ teacherRetrySeconds }} 秒后可发起</template>
                <template v-else-if="pendingStart && !busy"><Refresh aria-hidden="true" />{{ reading ? '正在核对…' : '核对发起结果' }}</template>
                <template v-else>{{ checkingReceipt ? '正在核对…' : busy ? '正在发起…' : '定位并发起' }} <ArrowRight v-if="!busy" aria-hidden="true" /></template>
              </button>
              <p class="check-in-location-feedback" role="status" aria-atomic="true">{{ locationMessage }}</p>
            </div>
            <TeacherCheckInPhoneHandoff v-if="!pendingStart" :key="lessonId" :lesson-id="lessonId" :method="choice" />
            <div v-if="pendingStart" class="check-in-start-state">
              <div role="status" aria-atomic="true">
                <h2 v-if="waitingToRetry">签到繁忙，正在重试发起</h2>
                <h2 v-else-if="!busy || checkingReceipt">发起结果待核对</h2>
              </div>
              <button v-if="!busy && !networkOffline" type="button" class="check-in-secondary"
                      :disabled="reading || checkingDesk || teacherRetrySeconds > 0" @click="openRound()">
                {{ teacherRetrySeconds ? `${teacherRetrySeconds} 秒后可发起` : '重试发起' }}
              </button>
            </div>
          </div>
        </details>
        <template v-else-if="!ended">
          <h2 ref="completedLessonHeading" tabindex="-1">{{ desk.finalized ? '本课点名已完成' : rosterRecorded ? '本课暂无待点名' : now >= Date.parse(desk.endsAt) ? '课程已结束' : '点名还未开放' }}</h2>
          <a v-if="desk.finalized || rosterRecorded" class="check-in-primary" :href="teacherRollCallUrl(lessonId, 'all')">
            查看本课点名 <ArrowRight aria-hidden="true" />
          </a>
          <p v-else>{{ now >= Date.parse(desk.endsAt) ? '返回点名页查看本次记录。' : '开课前 5 分钟可以发起签到。' }}</p>
        </template>
      </section>

      <section v-if="staff && desk && round && !awaitingFinalReceipt" ref="teacherRoundSection" class="check-in-panel active-panel">
        <div class="round-heading">
          <h2 ref="activeRoundHeading" tabindex="-1">{{ methods[round.method].label }}</h2>
          <div class="round-heading-actions">
            <time v-if="!checkingDesk" class="round-clock" :datetime="`PT${remaining}S`" :aria-label="`剩余 ${clock}`">{{ clock }}</time>
            <button v-if="round.method === 'QR'" ref="projectionToggle" type="button"
                    class="check-in-secondary projection-toggle" @click="toggleProjection">
              <Close v-if="qrProjected" aria-hidden="true" /><FullScreen v-else aria-hidden="true" />
              {{ qrProjected ? '退出投屏' : '投屏显示' }}
            </button>
          </div>
        </div>
        <div v-if="qrFrame" class="qr-display">
          <div class="qr-plate" :class="{ 'is-unavailable': !qrFrame.image }">
            <img v-if="qrFrame.image" :src="qrFrame.image" alt="本轮课堂签到二维码" width="768" height="768" />
            <div v-else class="qr-frame-content">
              <component :is="qrFrame.action ? FullScreen : Refresh" aria-hidden="true" />
              <p class="qr-frame-message">{{ qrFrame.message }}</p>
              <button v-if="qrFrame.action" ref="qrRecovery" type="button" class="check-in-primary qr-recover"
                      :aria-disabled="reading || busy || recoveringQr" @click="recoverQr">
                {{ { connect: '重试连接', encode: '重新生成二维码', reload: '刷新签到页', refresh: '刷新二维码' }[qrFrame.action] }}
              </button>
            </div>
          </div>
          <span class="qr-announcement" role="status">{{ qrFrame.action ? qrFrame.message : '' }}</span>
        </div>
        <p v-if="qrFrame" class="qr-caption">
          <template v-if="qrFrame.image">
            {{ networkOffline ? '离线 · 显示上次核对' : connectionStale ? '上次核对 · 二维码暂未更新'
              : round.qrConfirmationRequired ? '保持对准直到二维码更新，再确认定位'
              : round.requiresLocation ? '扫码后确认定位 · 每 5 秒更新' : '微信或课堂签到页扫一扫 · 每 5 秒更新' }}
          </template>
          <template v-else-if="qrFrame.action || connectionStale || checkingDesk">上次核对人数</template>
        </p>
        <template v-else-if="round.method !== 'QR' && !checkingDesk">
          <template v-if="round.method === 'PASSWORD'">
            <div class="check-in-password" aria-label="课堂签到密码">{{ round.password }}</div>
            <p>学生打开「课堂签到」，输入这 6 位密码</p>
          </template>
          <CheckInPattern v-else-if="round.method === 'PATTERN' && round.pattern?.length" :model-value="round.pattern" readonly />
          <p v-else>请学生打开考勤页的「课堂签到」{{ round.method === 'LOCATION' ? '并允许定位' : '并绘制老师指定的手势' }}</p>
          <p v-if="round.requiresLocation">已开启 {{ activeLocationRadius }} 米范围核验。</p>
        </template>
        <div v-if="teacherAccuracyLimit && !qrProjected" class="teacher-location-quality">
          <p id="teacher-location-accuracy">发起点的学生定位误差上限 {{ teacherAccuracyLimit }}</p>
          <button v-if="supportsCheckInDialog" type="button" class="check-in-secondary"
            :aria-disabled="switchBlocked || pendingSwitch && !pendingLocationRefresh"
            aria-haspopup="dialog" aria-describedby="teacher-location-accuracy" @click="openSwitchDialog(true)">
            {{ pendingLocationRefresh ? '核对定位更新' : '重新定位' }}
          </button>
        </div>
        <div class="round-progress">
          <div class="round-progress-layout">
            <CheckInRoundCounts :signed="desk.roundReceipt?.signedCount" :on-time="desk.onTime" :pending="desk.unknown" />
            <div class="round-controls">
              <button v-if="supportsCheckInDialog && !qrProjected" ref="switchOpener" type="button" class="check-in-secondary"
                :aria-disabled="switchBlocked || pendingLocationRefresh" aria-haspopup="dialog" @click="openSwitchDialog()">
                {{ pendingSwitch && !pendingLocationRefresh ? '核对切换' : '更换方式' }}
              </button>
              <button type="button" class="check-in-secondary" :disabled="endBlocked"
                :aria-haspopup="supportsCheckInDialog ? 'dialog' : undefined" @click="requestRoundEnd">
                <template v-if="teacherRetrySeconds">{{ teacherRetrySeconds }} 秒后可结束</template>
                <template v-else>{{ checkingReceipt ? '正在核对…' : busy ? '请稍候…' : '结束签到' }}</template>
              </button>
            </div>
          </div>
          <CheckInPendingRoster v-if="!qrProjected && desk.unknown > 0" :key="round.id"
            :lesson-id="lessonId" :round-id="round.id" :pending="desk.unknown" :revision="desk.revision"
            :can-read="!networkOffline && !checkingDesk && !connectionStale"
            :roster-href="teacherRollCallUrl(lessonId, 'all')" />
          <div v-if="activeDeviceReviewRound && (desk.deviceReviewCount > 0 || heldDeviceReviewRound)"
            ref="deviceReviewEntry" class="device-review-entry"></div>
        </div>
      </section>

      <dialog v-if="staff && supportsCheckInDialog" ref="switchDialog" class="check-in-dialog"
        aria-labelledby="check-in-switch-title" aria-describedby="check-in-switch-description"
        @cancel="cancelSwitchDialog" @close="onSwitchDialogClosed">
        <h1 id="check-in-switch-title">{{ switchTarget?.refreshLocation ? '重新定位' : '更换签到方式' }}</h1>
        <p id="check-in-switch-description">
          <template v-if="switchTarget?.refreshLocation">
            当前使用{{ methods[switchTarget.method].label }}，截止时间 {{ teachingClock(round?.expiresAt) }}。
            更新后，待签到的同学请{{ switchTarget.method === 'QR' ? '扫新二维码' : '按本轮方式重新签到' }}。
          </template>
          <template v-else>
            当前使用{{ switchTarget ? methods[switchTarget.method].label : '' }}。已签到记录保留，待核验的同学需按新方式重新提交。
          </template>
        </p>
        <CheckInMethodPicker v-if="switchTarget && !switchTarget.refreshLocation" v-model="switchChoice" :methods="methods" :exclude="switchTarget.method"
          :disabled="setupLocked" description="check-in-switch-help" @select="resetMethodFields()" />
        <p v-if="!switchTarget?.refreshLocation" id="check-in-switch-help">{{ methods[switchChoice]?.detail || `重新定位后，学生可在发起地点 ${CHECK_IN_RADIUS_METERS} 米内签到。` }}</p>
        <CheckInPattern v-if="!switchTarget?.refreshLocation && switchChoice === 'PATTERN'" v-model="pattern" v-model:drawing="patternDrawing" :disabled="setupLocked" />
        <div class="check-in-dialog-actions">
          <form method="dialog" @submit="cancelSwitchDialog">
            <button class="check-in-secondary" type="submit" autofocus :aria-disabled="busy && !locating">
              {{ locating ? '取消定位' : '取消' }}
            </button>
          </form>
          <button class="check-in-primary" type="button" :aria-disabled="switchActionBlocked"
            :aria-describedby="switchStatus ? 'check-in-switch-status' : undefined" @click="switchMethod">
            {{ pendingSwitch ? '核对并继续' : switchTarget?.refreshLocation ? '定位并更新' : '定位并切换' }}
          </button>
        </div>
        <p id="check-in-switch-status" class="switch-method-status" role="status" aria-atomic="true">{{ switchStatus }}</p>
        <p v-if="error && switchTarget" class="check-in-error" role="alert">{{ error }}</p>
      </dialog>

      <dialog v-if="staff && supportsCheckInDialog" ref="endDialog" class="check-in-dialog"
        aria-labelledby="check-in-end-title" aria-describedby="check-in-end-summary check-in-end-note" @close="onEndDialogClosed">
        <h1 id="check-in-end-title">结束本轮签到？</h1>
        <p id="check-in-end-summary" role="status">{{ endSummary }}</p>
        <p id="check-in-end-note" class="check-in-dialog-note">{{ endNote }}</p>
        <form method="dialog" class="check-in-dialog-actions">
          <button class="check-in-secondary" type="submit" value="continue" autofocus>继续签到</button>
          <button class="check-in-primary" type="submit" value="end" :disabled="endBlocked">确认结束</button>
        </form>
      </dialog>

      <CheckInDeviceReviews v-if="staff && desk?.lessonId === lessonId" :key="lessonId"
        :round-active="Boolean(deviceReviewRound && deviceReviewRound === activeDeviceReviewRound)"
        :lesson-id="lessonId" :round-id="deviceReviewRound" :count="desk?.deviceReviewCount ?? 0"
        :inline-entry="false" :entry-target="deviceReviewEntry" :hide-entry="qrProjected"
        :disabled="networkOffline || connectionStale || busy || checkingDesk"
        @opened="heldDeviceReviewRound = $event" @closed="closeDeviceReview" @approved="recheckDesk" @updated="recheckDesk" />

      <section v-if="!staff && receipt" class="check-in-panel check-in-success" :data-attendance="receiptNeedsReview ? undefined : receipt.status">
        <CircleCheck v-if="!receiptNeedsReview && receipt.status === 'ON_TIME'" aria-hidden="true" />
        <Document v-else class="check-in-record-icon" aria-hidden="true" />
        <div class="check-in-receipt-message" role="status">
          <h2 ref="receiptHeading" tabindex="-1">{{ receiptTitle }}</h2>
          <p>{{ receipt.course }}<template v-if="receipt.corrected"> · 考勤已更新</template></p>
        </div>
        <div class="saved-check-in-actions">
          <a :href="attendanceForLesson(receipt.lessonId)" class="check-in-primary">查看考勤记录</a>
          <button type="button" class="check-in-refresh" :disabled="busy || reading || studentOffline"
                  :aria-busy="checkingReceipt" @click="refreshDisplayedReceipt">
            <Refresh aria-hidden="true" />{{ checkingReceipt ? '正在核对…' : '核对结果' }}
          </button>
        </div>
        <button v-if="canResumeReceipt" type="button" class="check-in-secondary" :disabled="busy || checkingDesk" @click="showStudentLesson(receipt.lessonId, $event)">返回本轮签到</button>
      </section>
      <section v-if="!staff && receipt && !deviceBlocked && otherStudentLessons.length" class="check-in-panel check-in-next-courses">
        <h2>{{ receiptNeedsReview ? '上次核对的待签到课程' : '其他待签到课程' }}</h2>
        <CheckInCourseChoices :lessons="otherStudentLessons" :now="now" :disabled="busy || checkingDesk" @select="showStudentLesson" />
      </section>

      <section v-if="!staff && desk && !receipt" class="check-in-panel">
        <template v-if="deviceBlocked">
          <h2 ref="verificationHeading" tabindex="-1">{{ recordedBlockedScan ? '本节考勤' : '请使用自己的设备签到' }}</h2>
          <div class="saved-check-in">
            <p v-if="!recordedBlockedScan" role="status" aria-atomic="true">
              {{ desk.otherStudentReviewPending === true
                ? '此浏览器有另一位学生的核验待处理。请换用自己的浏览器，或请老师点名。'
                : '此浏览器已绑定另一位学生，也可请老师点名。' }}
            </p>
            <p v-if="blockedScanLessonId && !checkedBlockedScan">
              {{ studentOffline ? '联网后核对本节考勤。' : '正在核对本节考勤…' }}
            </p>
            <div role="status" aria-atomic="true">
              <p v-if="blockedLesson" class="recorded-status" :data-attendance="receiptNeedsReview ? undefined : blockedLesson.status">
                {{ receiptNeedsReview ? '上次核对 · ' : '' }}{{ blockedLesson.course }} · {{ blockedLesson.cancelled ? '课程已取消' : studentReceiptTitle(blockedLesson) }}
              </p>
              <p v-else-if="checkedBlockedScan">暂未读到本节考勤。</p>
              <template v-else-if="blockedReceipt">
                <p class="recorded-status" :data-attendance="recentReceiptNeedsReview ? undefined : blockedReceipt.status">
                  {{ recentReceiptNeedsReview ? '上次核对 · ' : '' }}{{ blockedReceipt.title }}
                </p>
                <p v-if="blockedReceipt.recordedAt">{{ blockedReceipt.course }} · <time :datetime="blockedReceipt.recordedAt">{{ teachingClock(blockedReceipt.recordedAt) }}</time> {{ blockedReceipt.historical ? '曾签到' : '签到' }}</p>
                <p v-else>{{ blockedReceipt.detail }}</p>
              </template>
            </div>
          </div>
          <a :href="blockedLesson ? attendanceForLesson(blockedLesson.lessonId) : blockedReceipt?.href ?? back" class="check-in-secondary">
            {{ blockedLesson || blockedReceipt ? '查看本节考勤' : '查看本人考勤' }}
          </a>
        </template>
        <template v-else-if="awaitingScanReadback">
          <h2>核对扫码结果</h2>
          <p role="status">{{ scanReadback.failed ? '暂未读到本节考勤。' : '' }}</p>
          <button type="button" class="check-in-secondary" :disabled="reading || busy || studentOffline" @click="resolveScan">
            <Refresh aria-hidden="true" />核对本节考勤
          </button>
        </template>
        <template v-else-if="showDeviceVerification && !studentLessonReserved">
          <h2 ref="verificationHeading" tabindex="-1">{{ deviceKeyMissing ? '无法读取签到密钥' : deviceVerificationUnavailable ? '浏览器无法核验设备' : '签到设备待核验' }}</h2>
          <p role="status">{{
            deviceKeyMissing ? '请检查浏览器的站点存储设置，或请老师点名。'
              : deviceVerificationUnavailable ? '请用系统浏览器打开，或请老师点名。' : '请重新核验，或请老师点名。'
          }}</p>
          <div class="saved-check-in-actions">
            <button type="button" class="check-in-primary" :disabled="reading || busy || studentOffline" @click="retryDeviceVerification">
              {{ reading ? '正在核验…' : '重新核验' }}
            </button>
            <a :href="back" class="check-in-secondary">查看本人考勤</a>
          </div>
        </template>
        <template v-else-if="chooseStudentCourse">
          <h2 ref="studentSectionTitle" tabindex="-1">选择要签到的课次</h2>
          <CheckInCourseChoices :lessons="pendingStudentLessons" :now="now" :disabled="busy || checkingDesk" @select="showStudentLesson" />
        </template>
        <template v-else-if="studentLesson && round">
          <label v-if="studentLessons.length > 1 && !proof" class="lesson-choice">当前课程
            <SelectField :model-value="studentLesson.lessonId" aria-label="当前课程" :disabled="busy || checkingDesk" @update:model-value="showStudentLesson">
              <option v-for="item in studentLessons" :key="item.lessonId" :value="item.lessonId">
                {{ item.course }} · {{ studentCheckInChoiceStatus(item, now) }}<template v-if="item.status === 'UNKNOWN'"> · {{ teachingClock(item.round.expiresAt) }} 签到截止</template>
              </option>
            </SelectField>
          </label>
          <div class="round-heading">
            <h2 ref="studentSectionTitle" tabindex="-1">{{ studentLesson.course }}</h2>
            <time class="round-clock" :datetime="`PT${remaining}S`" :aria-label="`${qrLocationPass ? '定位时间' : '剩余'} ${clock}`">{{ clock }}</time>
          </div>
          <p>{{ methods[round.method].label }}<span v-if="studentLesson.room"> · {{ studentLesson.room }}</span>
            · <time :datetime="round.expiresAt">{{ teachingClock(round.expiresAt) }}</time> 签到截止
          </p>
          <p v-if="deviceReviewComplete" role="status" class="device-review-complete">
            浏览器已核验，{{ round.method === 'QR' && !canSubmitQr ? '请重新扫描老师的签到码。' : '请按本轮方式完成签到。' }}
          </p>
          <p v-if="needsPosition && studentLesson.status === 'UNKNOWN' && !studentLessonReserved && !reviewCode && (round.method !== 'QR' || canSubmitQr || locating)"
             id="student-location-help">仅用本次定位核对老师发起位置的 {{ activeLocationRadius }} 米范围。</p>
          <template v-if="studentLesson.status !== 'UNKNOWN'">
            <p class="recorded-status" :data-attendance="studentLesson.status">
              <CircleCheck v-if="studentLesson.status === 'ON_TIME'" aria-hidden="true" /><Document v-else aria-hidden="true" />{{ studentReceiptTitle(studentLesson) }}
            </p>
            <button v-if="otherStudentLessons.length" type="button" class="check-in-secondary" :disabled="busy || checkingDesk" @click="showOtherStudentLessons">查看其他签到</button>
          </template>
          <template v-else-if="studentLessonReserved">
            <p class="check-in-error" role="status" aria-atomic="true">此浏览器已用于本轮另一位学生的核验。请使用本人设备，或请老师点名。</p>
            <div class="saved-check-in-actions">
              <a :href="attendanceForLesson(studentLesson.lessonId)" class="check-in-secondary">查看本节考勤</a>
              <button v-if="otherStudentLessons.length" type="button" class="check-in-secondary" :disabled="busy || checkingDesk"
                @click="showOtherStudentLessons">查看其他签到</button>
            </div>
          </template>
          <section v-else-if="reviewCode" class="device-review-receipt" aria-label="浏览器核验">
            <div ref="studentReviewTitle" tabindex="-1" role="status" aria-atomic="true">
              <Iphone aria-hidden="true" /><strong>{{ reviewExpired ? '设备核验码已过期' : '等待老师核验设备' }}</strong>
            </div>
            <p id="class-device-review-hint">
              <template v-if="reviewExpired">先核对签到结果，仍待点名时可按本轮方式重新签到。</template>
              <template v-else-if="studentLesson.deviceReviewExpiresAt">
                请当面向老师出示。<br>
                核验码有效至 <time :datetime="studentLesson.deviceReviewExpiresAt">{{ deviceReviewTime(studentLesson.deviceReviewExpiresAt) }}</time>（北京时间）
              </template>
              <template v-else>请在本轮结束前当面向老师出示核验码。</template>
            </p>
            <output v-if="!reviewExpired" aria-label="设备核验码" aria-describedby="class-device-review-hint">{{ reviewCode }}</output>
            <div class="saved-check-in-actions">
              <button type="button" class="check-in-secondary" :disabled="reading || busy || studentOffline" @click="refresh()">核对签到结果</button>
              <button v-if="otherStudentLessons.length" type="button" class="check-in-secondary" :disabled="busy || checkingDesk"
                @click="showOtherStudentLessons">查看其他签到</button>
            </div>
          </section>
          <template v-else-if="round.method === 'PATTERN'">
            <p>按老师给出的顺序连接至少 4 个点</p>
            <CheckInPattern v-model="pattern" v-model:drawing="patternDrawing" :disabled="busy" />
            <button type="button" class="check-in-primary" :class="{ 'is-location-cancel': locating }"
                    :disabled="!locating && (studentOffline || checkingDesk || busy || needsSubmissionReadback || !patternReady)"
                    :aria-busy="busy && !locating" :aria-describedby="needsPosition && !locating ? 'student-location-help' : undefined"
                    @click="locating ? cancelLocation() : checkIn()">
              {{ locating ? '取消定位' : busy ? submitLabel : needsPosition ? '定位并签到' : '提交手势' }}
            </button>
          </template>
          <form v-else-if="round.method === 'PASSWORD'" class="check-in-password-form" @submit.prevent="locating ? cancelLocation() : checkIn()">
            <label>签到密码
              <input :value="password" type="text" inputmode="numeric" autocomplete="off" minlength="6" maxlength="32"
                     placeholder="老师屏幕上的 6 位数字" :disabled="busy" @input="enterPassword">
            </label>
            <button type="submit" class="check-in-primary" :class="{ 'is-location-cancel': locating }"
                    :disabled="!locating && (studentOffline || checkingDesk || busy || needsSubmissionReadback || password.length !== 6)"
                    :aria-busy="busy && !locating" :aria-describedby="needsPosition && !locating ? 'student-location-help' : undefined">
              {{ locating ? '取消定位' : busy ? submitLabel : needsPosition ? '定位并签到' : '确认签到' }}
            </button>
          </form>
          <template v-else-if="round.method === 'LOCATION' || canSubmitQr || locating || (busy && qrLocationPass)">
            <div class="check-in-action">
              <button type="button" class="check-in-primary" :class="{ 'is-location-cancel': locating }"
                      :disabled="!locating && (studentOffline || checkingDesk || busy || needsSubmissionReadback)" :aria-busy="busy && !locating"
                      :aria-describedby="needsPosition && !locating ? 'student-location-help' : undefined"
                      @click="locating ? cancelLocation() : checkIn()">
                {{ locating ? '取消定位' : busy ? submitLabel : needsPosition ? '定位并签到' : '确认签到' }}
              </button>
            </div>
          </template>
          <p v-else role="status">{{ round.requiresLocation && proof && busy
            ? '正在核对课堂码…' : round.qrConfirmationRequired ? '在本页点「扫一扫」，保持对准老师屏幕直到二维码更新'
            : round.requiresLocation ? '扫码后确认定位' : '用微信或页面上的「扫一扫」签到' }}</p>
          <p v-if="needsPosition && studentLesson.status === 'UNKNOWN'" class="check-in-location-feedback" role="status">{{ locationMessage }}</p>
        </template>
        <template v-else-if="unavailableStudentCourse">
          <div>
            <h2 ref="studentSectionTitle" tabindex="-1" aria-live="polite">{{ unavailableStudentTitle }}</h2>
            <p v-if="unavailableStudentCourse.course || selectedCourseAttendance?.course">
              {{ unavailableStudentCourse.course || selectedCourseAttendance.course }}
            </p>
          </div>
          <div v-if="!selectedCourseAttendance?.cancelled" class="selected-attendance">
            <p role="status" :aria-busy="!!attendanceRead || !selectedCourseAttendance">
              <span>本节考勤</span>
              <strong :data-attendance="selectedCourseAttendance?.status">{{ selectedAttendanceLabel }}</strong>
            </p>
            <button type="button" class="check-in-refresh" :disabled="busy || !!attendanceRead || studentOffline"
              aria-label="刷新本节考勤" @click="readSelectedAttendance(true)"><Refresh aria-hidden="true" /></button>
          </div>
          <div class="saved-check-in-actions">
            <a :href="attendanceForLesson(unavailableStudentCourse.lessonId)" class="check-in-secondary">查看本节考勤 <ArrowRight aria-hidden="true" /></a>
            <button v-if="otherStudentLessons.length" type="button" class="check-in-secondary" :disabled="busy || checkingDesk" @click="showOtherStudentLessons">查看其他签到</button>
          </div>
        </template>
        <template v-else-if="!proof && savedCheckIn">
          <div class="saved-check-in" role="status">
            <h2>
              <CircleCheck v-if="savedCheckIn.success && !recentReceiptNeedsReview" aria-hidden="true" />
              {{ recentReceiptNeedsReview ? '考勤暂未更新' : savedCheckIn.title }}
            </h2>
            <p v-if="recentReceiptNeedsReview">上次核对 · {{ savedCheckIn.title }}</p>
            <p v-else-if="savedCheckIn.recordedAt">{{ savedCheckIn.course }} · <time :datetime="savedCheckIn.recordedAt">{{ teachingClock(savedCheckIn.recordedAt) }}</time> {{ savedCheckIn.historical ? '曾签到' : '签到' }}</p>
            <p v-else>{{ savedCheckIn.detail }}</p>
          </div>
          <div class="saved-check-in-actions">
            <a :href="savedCheckIn.href" class="check-in-secondary">查看本节考勤 <ArrowRight aria-hidden="true" /></a>
            <button type="button" class="check-in-refresh" :disabled="reading || busy || studentOffline" @click="refresh()">
              <Refresh aria-hidden="true" />刷新
            </button>
          </div>
          <a v-if="savedCheckIn.selfCheckIn" :href="savedCheckIn.selfCheckIn.href" class="other-check-in">
            <span>
              <small>{{ savedCheckIn.selfCheckIn.historical ? '曾自主签到' : '最近自主签到' }} · <time :datetime="savedCheckIn.selfCheckIn.recordedAt">{{ teachingClock(savedCheckIn.selfCheckIn.recordedAt) }}</time></small>
              <strong>{{ savedCheckIn.selfCheckIn.course }} · {{ ATTENDANCE_STATUSES[savedCheckIn.selfCheckIn.status] }}</strong>
            </span>
            <ArrowRight aria-hidden="true" />
          </a>
        </template>
        <template v-else>
          <h2>{{ unconfirmedLesson ? '核对上次签到' : proof ? (busy || reading ? '正在核对扫码结果' : '核对扫码结果') : '暂时没有待签到课程' }}</h2>
          <p v-if="!proof && !unconfirmedLesson">{{ savedCheckInError ? '暂未读到最近回执，请刷新' : '老师发起签到后，课程会显示在这里' }}</p>
          <button v-if="!unconfirmedLesson && !studentOffline" type="button" class="check-in-secondary" :disabled="reading || busy" @click="refresh()">
            <Refresh aria-hidden="true" />{{ proof ? '重新读取' : '刷新' }}
          </button>
        </template>
      </section>
      <p v-if="staff && desk && teacherRetry" class="teacher-retry-note" role="status">
        操作较频繁，本次{{ teacherRetry.action }}请求未受理。{{ teacherRetrySeconds ? '请稍候重试。' : '现在可以重试。' }}
      </p>
      <div v-if="(error && !awaitingFinalReceipt && !switchTarget) || showUnconfirmedReadback" class="check-in-error"
        :class="{ 'check-in-readback': showUnconfirmedReadback && (readbackStillUnmarked || checkingDesk && !connectionStale) }">
        <p :role="showUnconfirmedReadback ? 'status' : 'alert'" aria-atomic="true">{{ showUnconfirmedReadback ? unconfirmedReadbackText : error }}</p>
        <div v-if="showUnconfirmedReadback" class="saved-check-in-actions">
          <button type="button" class="check-in-secondary" :disabled="busy || reading || !!attendanceRead || studentOffline"
            :aria-busy="reading || !!attendanceRead" @click="retryUnconfirmedCheckIn">{{ reading || attendanceRead ? '正在核对…' : '核对签到结果' }}</button>
          <a :href="attendanceForLesson(unconfirmedLesson)" class="check-in-secondary">查看本节考勤 <ArrowRight aria-hidden="true" /></a>
        </div>
        <RouterLink v-if="identityRequired" class="check-in-secondary" :to="back">去关联考勤学籍 <ArrowRight aria-hidden="true" /></RouterLink>
        <RouterLink v-else-if="!showUnconfirmedReadback && error && error === sessionRecoveryError && selection" class="check-in-secondary"
          :to="{ name: 'account', query: { checkInRecovery: 'classroom', lesson: selection.lessonId }, hash: '#sessions' }">管理登录会话 <ArrowRight aria-hidden="true" /></RouterLink>
        <button v-else-if="!desk && !networkOffline" type="button" class="check-in-secondary" :disabled="reading" @click="refresh()">重新读取</button>
      </div>
    </div>
  </main>
</template>

<style scoped>
.device-review-complete{color:var(--assistant-accent-hover,#4e387f);font-weight:550}
.device-review-receipt{display:grid;gap:10px;padding:14px 16px;border:1px solid #deD4e9;border-radius:15px;background:#f6f1fa;color:#3b2b53}
.device-review-receipt div{display:flex;align-items:center;gap:7px}
.device-review-receipt svg{width:20px;height:20px}
.device-review-receipt p{margin:0;line-height:1.55}
.device-review-receipt output{font-size:1.9rem;font-weight:750;letter-spacing:.18em;font-variant-numeric:tabular-nums}
.device-review-receipt button{justify-self:start;min-height:44px}
.check-in-page {
  --check-ink: var(--page-ink, #23344b);
  --check-muted: var(--page-muted, #52647c);
  --check-line: var(--page-line);
  --check-wash: var(--page-recess);
  --check-accent: var(--page-accent, #2f5596);
  color-scheme: light;
  min-height: 100dvh;
  padding: max(1rem, env(safe-area-inset-top)) max(1rem, env(safe-area-inset-right)) max(1.5rem, env(safe-area-inset-bottom)) max(1rem, env(safe-area-inset-left));
  background: var(--page-paper, #f4f6fb);
  color: var(--check-ink);
}
.check-in-wrap { max-width: 35rem; margin-inline: auto; }
.check-in-nav {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 3rem;
  padding-inline: .25rem;
  border-bottom: 1px solid var(--check-line);
}
.check-in-nav a { display: inline-flex; align-items: center; gap: .35rem; min-height: 2.75rem; color: var(--check-accent); text-decoration: none; }
.check-in-nav :deep(svg) { width: 1.25rem; height: 1.25rem; }
.check-in-title {
  margin-block: 1rem .85rem;
  padding: 1.15rem 1.25rem;
  border: 1px solid var(--page-stage-face);
  border-radius: 1rem;
  background: var(--page-stage-deep);
  background-image: radial-gradient(ellipse at 100% 0, var(--page-stage-glint), transparent 70%),
                    linear-gradient(155deg, var(--page-stage-face), var(--page-stage-deep) 76%);
  box-shadow: inset 0 1px 0 var(--page-stage-rim), 0 2px 4px var(--page-contact), 0 14px 24px -10px var(--page-cast);
}
.check-in-title h1 { margin: 0; color: var(--page-stage-ink); font-size: 1.85rem; line-height: 1.15; letter-spacing: -.025em; font-weight: 750; }
.check-in-title-row { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
.check-in-title p { margin: .5rem 0 0; color: var(--page-stage-muted); line-height: 1.6; overflow-wrap: anywhere; }
.check-in-connection:not(.is-stale, .is-checking) { position: absolute; }
.check-in-connection.is-checking {
  margin-top: .8rem;
  padding: .55rem .7rem;
  border-radius: .65rem;
  background: var(--page-soft);
  color: var(--check-muted);
  font-size: .94rem;
  line-height: 1.5;
}
.check-in-connection.is-stale {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: .5rem;
  margin-top: .8rem;
  padding-inline: .65rem .2rem;
  border-radius: .65rem;
  background: #fff3db;
  color: #805119;
  font-size: .94rem;
  line-height: 1.5;
}
.check-in-connection.is-stale > span { padding-block: .45rem; }
.check-in-connection button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: .3rem;
  min-height: 2.75rem;
  min-width: 2.75rem;
  padding: .4rem .55rem;
  border: 0;
  border-radius: .5rem;
  background: transparent;
  color: inherit;
  font: inherit;
  font-weight: 650;
  cursor: pointer;
}
.check-in-connection button:hover:not(:disabled) { background: #f4e2bf; }
.check-in-connection button:disabled { opacity: .65; cursor: wait; }
.check-in-connection svg { width: 1rem; height: 1rem; }
.check-in-panel p { color: var(--check-muted); line-height: 1.6; overflow-wrap: anywhere; }
.check-in-panel {
  display: grid;
  align-items: start;
  gap: .95rem;
  padding: 1.25rem;
  border: 1px solid var(--check-line);
  border-radius: 1rem;
  background: var(--page-raised);
  box-shadow: var(--page-shadow-surface);
}
.check-in-room { display: inline-block; max-inline-size: 100%; overflow-wrap: anywhere; }
.check-in-panel h2 { margin: 0; color: var(--check-ink); line-height: 1.3; font-size: 1.25rem; overflow-wrap: anywhere; }
.check-in-panel p { margin: 0; font-size: .94rem; }
.check-in-primary, .check-in-secondary {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: fit-content;
  min-height: 2.75rem;
  gap: .35rem;
  padding: .5rem .9rem;
  border: 1px solid transparent;
  border-radius: .65rem;
  color: var(--check-accent);
  background: var(--check-wash);
  font: inherit;
  font-weight: 650;
  text-decoration: none;
  cursor: pointer;
  transition: background-color 120ms ease;
}
.check-in-primary { width: 100%; border-color: var(--page-deep); background: linear-gradient(160deg,var(--check-accent),var(--page-deep)); color: var(--page-on-accent); box-shadow: var(--page-shadow-action); }
.check-in-primary:hover:not(:disabled) { background: var(--page-deep, #223d70); }
.check-in-primary:active:not(:disabled) { box-shadow: var(--page-shadow-inset); }
.check-in-secondary:hover:not(:disabled) { background: var(--page-soft, #e6eefc); }
.check-in-primary:disabled, .check-in-secondary:disabled { opacity: .6; cursor: wait; }
@media (prefers-reduced-motion: no-preference) {
  .check-in-primary { transition: transform 130ms ease-out; }
  .check-in-primary:active:not(:disabled) { transform: translateY(1px); }
}
@media (forced-colors: active) {
  .check-in-title { border-color: CanvasText; }
}
.check-in-primary[aria-busy="true"] { opacity: 1; color: var(--check-accent); background: var(--check-wash); border-color: var(--check-line); box-shadow: none; }
.check-in-primary.is-location-cancel {
  min-inline-size: 44px;
  min-block-size: 44px;
  border-color: var(--page-control-line);
  color: var(--check-accent);
  background: var(--page-raised);
  box-shadow: var(--page-shadow-control);
}
.check-in-primary.is-location-cancel:hover { background: var(--page-soft); }
.check-in-action { min-inline-size: 0; }
.check-in-location-feedback:not(:empty) { margin-block-start: .55rem; font-size: .875rem; }
.check-in-primary svg, .check-in-secondary svg, .recorded-status svg { width: 1rem; height: 1rem; flex: none; }
.check-in-page :deep(:focus-visible) { outline: 2px solid var(--check-accent); outline-offset: 3px; }
.round-heading { display: flex; flex-wrap: wrap; align-items: start; justify-content: space-between; gap: .8rem; }
.round-heading h2 { min-inline-size: 0; text-wrap: balance; }
.round-heading-actions { display: flex; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: .45rem; }
.projection-toggle { min-block-size: 44px; min-inline-size: 44px; white-space: nowrap; }
.round-clock { flex: none; padding: .22rem .55rem; border-radius: .5rem; background: var(--page-soft, #e6eefc); color: var(--page-deep, #223d70); font-weight: 700; font-variant-numeric: tabular-nums; }
.qr-display { display: grid; justify-items: center; }
.qr-plate { display: grid; place-items: center; inline-size: min(100%, 20rem); min-inline-size: 0; aspect-ratio: 1; }
.qr-plate img { display: block; inline-size: 100%; block-size: auto; }
.qr-plate.is-unavailable { border-radius: .8rem; background: var(--check-wash); }
.qr-frame-content {
  display: grid;
  justify-items: center;
  gap: .65rem;
  padding: .85rem;
  color: var(--check-muted);
  text-align: center;
  min-inline-size: 0;
}
.qr-frame-content svg { inline-size: 1.5rem; block-size: 1.5rem; }
.qr-frame-content p {
  color: var(--check-ink);
  font-size: clamp(1rem, 1.5vw, 1.25rem);
  font-weight: 650;
}
.qr-recover { min-block-size: 44px; min-inline-size: 44px; justify-content: center; }
.qr-recover[aria-disabled="true"] { opacity: .7; cursor: wait; }
.qr-announcement { position: absolute; inline-size: 1px; block-size: 1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
.qr-caption { min-block-size: 1.6em; }
.is-qr-projection {
  --qr-projection-space: calc(100vh - 10.25rem);
  --qr-projection-space: calc(100dvh - 10.25rem);
  padding: max(.75rem, env(safe-area-inset-top)) max(.75rem, env(safe-area-inset-right))
           max(.75rem, env(safe-area-inset-bottom)) max(.75rem, env(safe-area-inset-left));
}
.is-qr-projection .check-in-wrap { max-inline-size: 68rem; container: check-in-projection / inline-size; }
.is-qr-projection .check-in-title {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: .25rem .75rem;
  margin: 0 0 .65rem;
  padding: .2rem .35rem;
  border: 0;
  background: transparent;
  box-shadow: none;
}
.is-qr-projection .check-in-title h1 {
  font-size: clamp(1.25rem, 1.5vw + .55rem, 1.85rem);
  color: var(--check-ink);
  overflow-wrap: anywhere;
}
.is-qr-projection .check-in-title p { margin: 0; font-size: .9rem; color: var(--check-muted); }
.is-qr-projection .check-in-title .check-in-connection { flex-basis: 100%; margin-top: 0; }
.is-qr-projection .active-panel { padding: .75rem; gap: .65rem 1.25rem; }
.is-qr-projection .qr-plate {
  inline-size: min(100%, 46rem, max(9rem, var(--qr-projection-space)));
}
.is-qr-projection .qr-display img { image-rendering: pixelated; }
@container check-in-projection (inline-size >= 41rem) {
  .active-panel {
    grid-template-columns: minmax(0, 1fr) minmax(13rem, 18rem);
    grid-template-rows: auto 1fr 1fr;
    grid-template-areas: "heading heading" "code caption" "code counts";
  }
  .active-panel .round-heading { grid-area: heading; align-items: center; }
  .active-panel .qr-display { grid-area: code; align-self: center; }
  .active-panel .qr-frame-message { font-size: clamp(1.25rem, 1.9vw, 1.65rem); }
  .active-panel .qr-caption { grid-area: caption; align-self: end; text-align: start; font-weight: 650; }
  .active-panel .round-progress { grid-area: counts; align-self: start; }
  .round-progress :deep(dt) { font-size: .9rem; }
  .round-progress :deep(dd:not(.round-count-unavailable)) { font-size: clamp(1.5rem, 2vw, 2rem); font-weight: 750; }
}
.check-in-password {
  padding-block: 1.25rem;
  border-radius: .75rem;
  background: var(--check-wash);
  color: var(--check-accent);
  text-align: center;
  font-size: clamp(2rem, 8vw, 3.25rem);
  font-weight: 750;
  font-variant-numeric: tabular-nums;
  letter-spacing: .12em;
}
.check-in-password-form { display:grid; gap:.8rem; }
.check-in-password-form label { display:grid; gap:.35rem; font-weight:650; }
.check-in-password-form input {
  min-width: 0;
  width: 100%;
  min-height: 2.75rem;
  padding: .55rem .7rem;
  border: 1px solid var(--check-line);
  border-radius: .65rem;
  background: #fff;
  color: var(--check-ink);
  font: inherit;
  font-size: 1rem;
  font-variant-numeric: tabular-nums;
}
.check-in-password-form input::placeholder { color: var(--check-muted); font-weight: 400; }
.active-panel > p { text-align: center; }
.round-progress { container: round-progress / inline-size; padding-top: .75rem; border-top: 1px solid var(--check-line); }
.round-progress-layout { display: grid; gap: .65rem; }
.teacher-location-quality { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; column-gap: .75rem; row-gap: .25rem; }
.teacher-location-quality p { margin: 0; font-size: .85rem; color: var(--check-muted); }
.teacher-location-quality button { min-block-size: 44px; }
.round-progress-layout button { justify-self: stretch; min-block-size: 44px; }
.round-controls { display: flex; flex-wrap: wrap; gap: .45rem; }
.round-controls button { flex: 1 0 auto; }
@container round-progress (inline-size >= 26rem) {
  .round-progress-layout { grid-template-columns: minmax(0, 1fr) auto; align-items: center; }
}
.check-in-dialog {
  inline-size: min(29rem, calc(100% - 2rem));
  max-block-size: calc(100% - 2rem);
  max-block-size: calc(100dvh - 2rem);
  padding: clamp(.95rem, 4vw, 1.35rem);
  overflow: auto;
  border: 1px solid var(--check-line);
  border-radius: 1rem;
  color: var(--check-ink);
  background: var(--page-raised);
}
.check-in-dialog[open] { display: grid; gap: .75rem; }
.check-in-dialog:modal { overscroll-behavior: contain; }
.check-in-dialog::backdrop { overflow: hidden; overscroll-behavior: contain; background: rgb(26 36 57 / .37); }
.check-in-dialog h1 { margin: 0; font-size: 1.25rem; line-height: 1.3; }
.check-in-dialog p { margin: 0; font-size: .9rem; line-height: 1.5; overflow-wrap: anywhere; }
#check-in-switch-description, #check-in-switch-help, .switch-method-status, .check-in-dialog-note { color: var(--check-muted); }
.switch-method-status:empty { position: absolute; inline-size: 1px; block-size: 1px; overflow: hidden; clip-path: inset(50%); }
.check-in-dialog-actions { display: flex; flex-wrap: wrap; justify-content: end; gap: .5rem; }
.check-in-dialog-actions .check-in-primary { inline-size: auto; }
.check-in-dialog button[aria-disabled="true"], .round-controls button[aria-disabled="true"],
.teacher-location-quality button[aria-disabled="true"] {
  opacity: .65;
  cursor: default;
  transform: none;
  box-shadow: none;
}
.check-in-ended { display: grid; gap: .9rem; }
.check-in-end-pending > button { justify-self: start; }
.round-ended-heading { display: flex; align-items: flex-start; gap: .55rem; }
.round-ended-heading svg { flex: none; width: 1rem; height: 1rem; margin-top: .2rem; color: var(--check-accent); }
.round-ended-heading h2 { margin: 0; font-size: 1.08rem; }
.round-ended-heading p { margin-block: .25rem 0; }
.round-ended-heading h2:focus-visible { outline: 2px solid var(--check-accent); outline-offset: .22rem; border-radius: .16rem; }
.check-in-setup-fields { display: grid; gap: .95rem; min-inline-size: 0; }
.check-in-start-state { display: grid; gap: .35rem; }
.check-in-start-state h2 { font-size: 1rem; }
.check-in-restart {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: .4rem;
  list-style: none;
  min-block-size: 44px;
  padding: .4rem .65rem;
  border-radius: .65rem;
  color: var(--check-accent);
  font-size: .9rem;
  font-weight: 650;
  cursor: pointer;
}
.check-in-restart::-webkit-details-marker { display: none; }
.check-in-restart svg { inline-size: 1rem; block-size: 1rem; }
.check-in-setup[open] > .check-in-restart { margin-block-end: .75rem; }
.check-in-setup[open] > .check-in-restart svg { transform: rotate(90deg); }
@media (hover: hover) { .check-in-restart:hover { background: var(--check-wash); } }
.check-in-success { justify-items: center; text-align: center; padding-top: 1.6rem; }
.check-in-next-courses { margin-block-start: .75rem; }
.check-in-success > svg { width: 2.25rem; height: 2.25rem; color: var(--check-accent); }
.check-in-success .saved-check-in-actions { justify-content: center; }
.check-in-success .saved-check-in-actions .check-in-primary { inline-size: auto; }
.check-in-receipt-message { display: grid; gap: .45rem; }
.check-in-receipt-message h2 { scroll-margin-block-start: 1rem; }
[data-attendance="ABSENT"] { --record-ink: #973644; }
[data-attendance="LATE"], [data-attendance="EARLY_LEAVE"] { --record-ink: #82531e; }
[data-attendance="ON_TIME"] { --record-ink: var(--check-accent); }
.check-in-success > .check-in-record-icon { color: var(--record-ink, var(--check-muted)); }
.saved-check-in { display: grid; gap: .45rem; }
.saved-check-in h2, .saved-check-in-actions { display: flex; align-items: center; gap: .5rem; }
.saved-check-in h2 svg { color: var(--check-accent); width: 1.2rem; height: 1.2rem; flex: none; }
.saved-check-in time { font-variant-numeric: tabular-nums; }
.saved-check-in-actions { flex-wrap: wrap; justify-content: space-between; }
.other-check-in {
  display: flex; align-items: center; justify-content: space-between; gap: .75rem;
  min-height: 2.75rem; padding: .65rem .25rem .15rem;
  border-top: 1px solid var(--check-line); color: var(--check-accent); text-decoration: none;
}
.other-check-in > span { min-width: 0; display: grid; gap: .15rem; }
.other-check-in small { color: var(--check-muted); font-size: .84rem; font-variant-numeric: tabular-nums; }
.other-check-in strong { font-size: .94rem; line-height: 1.45; overflow-wrap: anywhere; }
.other-check-in svg { flex: none; width: 1rem; height: 1rem; }
.other-check-in:is(:hover, :focus-visible) strong { text-decoration: underline; }
.check-in-refresh {
  display: inline-flex; align-items: center; gap: .35rem;
  min-height: 2.75rem; padding-inline: .55rem; border: 0; border-radius: .5rem;
  background: transparent; color: var(--check-accent); font: inherit; cursor: pointer;
}
.check-in-refresh:hover:not(:disabled) { background: var(--check-wash); }
.check-in-refresh:disabled { opacity: .65; cursor: wait; }
.check-in-refresh svg { width: 1rem; height: 1rem; }
.selected-attendance {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: .5rem;
  min-inline-size: 0;
  padding-inline: .7rem .3rem;
  border-radius: .65rem;
  background: var(--check-wash);
}
.selected-attendance p { display: flex; align-items: baseline; flex-wrap: wrap; column-gap: .55rem; }
.selected-attendance strong { color: var(--record-ink, var(--check-ink)); }
.selected-attendance button { flex: none; }
.recorded-status { display: flex; align-items: center; gap: .4rem; color: var(--record-ink, var(--check-muted)) !important; font-weight: 700; }
.lesson-choice { display: grid; gap: .35rem; color: var(--check-muted); font-size: .9rem; }
.lesson-choice :deep(.select-field) { width: 100%; }
.check-in-error { display: grid; gap: .55rem; margin-top: .75rem; padding: .75rem; border-radius: .65rem; color: #8a2c22; background: #fbedeb; line-height: 1.55; }
.check-in-readback { color: var(--check-ink); background: var(--check-wash); border: 1px solid var(--check-line); }
.check-in-error p { margin: 0; }
.teacher-retry-note { margin: .65rem 0 0; padding: .65rem .8rem; border-radius: .65rem; background: #fff3db; color: #805119; line-height: 1.5; }
.check-in-skeleton span { height: 2.75rem; border-radius: .65rem; background: var(--check-wash); }
@media (max-width: 360px) {
  .check-in-panel { padding: .9rem; }
}
@media (prefers-reduced-motion: no-preference) {
  :is(.check-in-primary, .check-in-secondary) {
    transition: background-color 120ms ease, transform 160ms cubic-bezier(.22, 1, .36, 1);
  }
  :is(.check-in-primary, .check-in-secondary):active:not(:disabled) {
    transform: scale(.98);
    transition-duration: 80ms;
  }
}
</style>
