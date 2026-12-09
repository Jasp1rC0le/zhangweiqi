<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowLeft, ArrowRight, Calendar, CircleCheck, Clock, Close, DocumentChecked, Iphone, Location, Moon, Refresh, Warning } from '@element-plus/icons-vue'
import CheckInDeviceReviews from '@/components/CheckInDeviceReviews.vue'
import NightAttendanceOverview from '@/components/NightAttendanceOverview.vue'
import { summarizeNightClasses, validNightCounts } from '@/utils/nightRollCallCounts'
import DateField from '@/components/DateField.vue'
import SelectField from '@/components/SelectField.vue'
import http, { userSessionGeneration } from '@/api/http'
import { isCheckInSessionConflict, readNightStudentCheckIns, readTeachingAccess, submitNightCheckIn } from '@/api/teaching'
import { isTeachingAdmissionRejection, retryBusyTeaching } from '@/api/teachingRetry'
import { useAuthStore } from '@/stores/auth'
import { studentAttendanceUrl } from '@/utils/checkInLink'
import { nightRollCallDate } from '@/utils/nightRollCallLink'
import { isEnrollmentId } from '@/utils/teachingIds'
import { CheckInBrowserKeyUnavailable, signCheckInAction, withoutCheckInBrowserKey } from '@/utils/checkInBrowserKey'
import { readCheckInPosition } from '@/utils/checkInLocation'
import { nightCheckInReadbackFor } from '@/utils/checkInReadback'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import { deviceReviewTime, validDeviceReview } from '@/utils/deviceReview'
import { chinaDate } from '@/utils/timetable'
import '@/styles/attendance-sheet-motion.css'

const route = useRoute()
const linkedDate = computed(() => nightRollCallDate(route.query.date))
const linkedClass = computed(() => isEnrollmentId(route.query.classId) ? route.query.classId : '')
const auth = useAuthStore()
const api = '/api/teaching/night-roll-call'
const readNight = (path, signal, params) =>
  retryBusyTeaching(current => http.get(api + path, { signal: current, params }), signal, { readOnly: true })
const writeNight = (path, body, signal, params) =>
  retryBusyTeaching(current => http.post(api + path, body, { signal: current, params }), signal)
const viewLabels = { STUDENT: '学生端', COUNSELOR: '辅导员端', SECRETARY: '统计端', ADMIN: '学校管理' }
const statuses = { WAITING: '待打卡', SIGNED: '已打卡', EXCUSED: '已请假', MISSED: '待核实' }
const outcomes = { CONTACTED: '已联系本人', UNREACHABLE: '暂未联系上' }
const statusIcons = { SIGNED: CircleCheck, EXCUSED: DocumentChecked, WAITING: Clock, MISSED: Warning }
const countLabels = { expected: '应点', signed: '已打卡', excused: '已请假', waiting: '待打卡', unconfirmed: '待核实', contacted: '已联系' }
const timeFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
})
function roundTime(round, value) {
  const instant = new Date(value)
  const date = chinaDate(instant)
  const clock = timeFormat.format(instant)
  return date === round.date ? clock : `${date} ${clock}`
}
const stateText = row => outcomes[row.followUp] || statuses[row.status]

const access = ref(null)
const studentDesk = ref(null)
const staffDesk = ref(null)
const detail = ref(null)
const selectedClass = ref('')
const selectedDate = ref('')
const dateDraft = ref('')
const rosterFilter = ref('ALL')
const visibleCount = ref(40)
const loading = ref(false)
const acting = ref(false)
const networkOffline = ref(navigator.onLine === false)
const needsFreshDesk = ref(networkOffline.value)
const locating = ref(false)
const locationMessage = ref('')
const reachedCutoff = ref(-Infinity)
const checkingCutoff = ref(false)
const pendingCheckIn = shallowRef(null)
const error = ref('')
const sessionRecoveryError = ref('')
const notice = ref('')
const followUpDialog = ref(null)
const followUpHeading = ref(null)
const heldDeviceReviewRound = ref('')
const classOverviewHeading = ref(null)
const classDetailHeading = ref(null)
const followUpTarget = shallowRef(null)
const reviewingMember = computed(() => followUpTarget.value?.member)
const followUpError = ref('')
const unconfirmedFollowUp = ref('')
const today = ref(chinaDate())
let serverAt, sampledAt, readController, actionController, studentCheckInRequest, studentReadback
let cutoffTimer, requestedCutoff = -Infinity
let readError = ''

const views = computed(() => {
  const available = Object.keys(viewLabels).filter(key => access.value?.views.includes(key))
  if (auth.user?.role === 'ADMIN') available.push('ADMIN')
  return available
})
const view = computed(() => {
  const preferred = route.query.view
  return preferred ? views.value.find(key => key === preferred) : views.value[0]
})
const connectionMessage = computed(() => {
  if (networkOffline.value) {
    if (loading.value) return '正在重试连接…'
    return studentDesk.value || staffDesk.value ? '网络已断开，显示上次核对的记录。' : '网络已断开，联网后读取晚点名。'
  }
  if (!needsFreshDesk.value) return ''
  return loading.value || checkingCutoff.value ? '正在核对晚点名记录…' : '晚点名记录待核对，请点右上角刷新。'
})
const returnTo = computed(() => view.value === 'ADMIN' ? '/zhongde-admin'
  : view.value === 'STUDENT' ? studentAttendanceUrl()
    : view.value === 'COUNSELOR' && access.value?.views.includes('TEACHER')
      ? '/zhongde-attendance?view=TEACHER&tool=roll-call'
      : view.value ? `/zhongde-attendance?view=${view.value}` : '/zhongde-attendance')
const activeStudent = computed(() => {
  const desk = studentDesk.value
  if (!desk) return null
  const day = linkedDate.value || today.value
  return desk.rounds.find(item => item.round.id === pendingCheckIn.value?.roundId)
    ?? desk.rounds.find(item => item.round.date === day)
    ?? (linkedDate.value ? null : desk.rounds.find(item => Date.parse(item.round.closesAt) > Date.parse(desk.serverNow)))
    ?? null
})
const recentStudentRounds = computed(() => (studentDesk.value?.rounds ?? [])
  .filter(item => item.round.id !== activeStudent.value?.round.id))
const deviceReviewCode = computed(() => studentDesk.value?.browserVerified ? activeStudent.value?.deviceReviewCode : null)
const deviceReviewComplete = computed(() => studentDesk.value?.browserVerified && activeStudent.value?.deviceReviewComplete === true)
const reviewDeadline = computed(() => deviceReviewCode.value ? Date.parse(activeStudent.value.deviceReviewExpiresAt) : NaN)
const reachedReviewDeadline = ref(-Infinity)
const reviewExpired = computed(() => Number.isFinite(reviewDeadline.value) && reachedReviewDeadline.value >= reviewDeadline.value)
const studentAttempt = computed(() => pendingCheckIn.value?.roundId === activeStudent.value?.round.id
  ? pendingCheckIn.value : null)
const studentResultPending = computed(() => studentAttempt.value?.checked === false)
const studentCutoffPending = computed(() => activeStudent.value?.status === 'WAITING'
  && cutoffPending(activeStudent.value.round, studentDesk.value.serverNow))
const studentNeedsReadback = computed(() => studentCutoffPending.value || studentResultPending.value || needsFreshDesk.value)
const studentStatusTitle = computed(() => {
  if (studentCutoffPending.value) return '打卡结果待核对'
  if (deviceReviewCode.value) return reviewExpired.value ? '设备核验码已过期' : '等待设备核验'
  if (deviceReviewComplete.value) return '设备已核验，待打卡'
  if (studentResultPending.value) return '打卡结果待核对'
  return activeStudent.value ? stateText(activeStudent.value) : ''
})
const studentActionLabel = computed(() => {
  if (networkOffline.value) return '等待联网'
  if (locating.value) return '取消定位'
  if (acting.value) return '正在提交…'
  if ((loading.value || checkingCutoff.value) && studentNeedsReadback.value) return '正在核对…'
  if (studentNeedsReadback.value) return '核对打卡结果'
  if (studentAttempt.value || deviceReviewComplete.value) return '重新定位打卡'
  return '定位打卡'
})
const studentActionHint = computed(() => {
  if (networkOffline.value) return studentResultPending.value ? '联网后先核对刚才的打卡结果' : '联网并核对本轮记录后可继续打卡'
  if (locating.value || locationMessage.value) return locationMessage.value
  if (acting.value) return '正在等待本轮打卡结果'
  if (studentCutoffPending.value) return checkingCutoff.value ? '已到截止时间，正在核对本轮结果' : '已到截止时间，请核对本轮结果'
  if (needsFreshDesk.value) return '先核对本轮记录，再继续打卡'
  if (deviceReviewComplete.value) return '请在校内重新定位，完成本轮打卡'
  if (!studentAttempt.value) return '仅在打卡时获取位置，用于核对校园范围'
  if (!studentResultPending.value) return '刚核对，本轮仍待打卡'
  return error.value ? '暂未读到本轮记录，请重新核对' : '核对只查询本轮记录'
})
const detailCutoffPending = computed(() => cutoffPending(detail.value?.round, detail.value?.serverNow))
const canReviewDevice = computed(() => view.value === 'COUNSELOR' &&
  Number.isFinite(openCutoff(detail.value?.round, detail.value?.serverNow)) && !detailCutoffPending.value)
const scheduleDesk = computed(() => view.value === 'STUDENT' ? studentDesk.value : staffDesk.value)
const scheduledHours = computed(() => {
  const hours = scheduleDesk.value?.checkInWindow
  return hours ? [hours.opensAt, hours.closesAt].map(value => timeFormat.format(new Date(value))).join('–') : '21:00–22:30'
})
const windowPhase = computed(() => {
  const desk = scheduleDesk.value
  const hours = desk?.checkInWindow
  if (!hours) return ''
  const now = Math.max(Date.parse(desk.serverNow), reachedCutoff.value)
  if (now < Date.parse(hours.opensAt)) return 'BEFORE'
  return now < Date.parse(hours.closesAt) ? 'OPEN' : 'CLOSED'
})
const emptyNight = computed(() => {
  const day = view.value === 'STUDENT' ? linkedDate.value || today.value : staffDesk.value?.date
  if (day && day !== today.value) return day + ' 没有晚点名记录'
  if (windowPhase.value === 'BEFORE') return '今晚的晚点名将在 ' + timeFormat.format(new Date(scheduleDesk.value.checkInWindow.opensAt)) + ' 自动开放'
  if (windowPhase.value === 'OPEN') return '尚未读到本班的打卡名单，页面会自动更新'
  return windowPhase.value === 'CLOSED' ? '今日打卡已截止，未查到本轮记录' : '晚点名每天自动开放'
})
const knownOpenCutoffs = computed(() => [
  ...(studentDesk.value?.rounds ?? []).filter(item => item.status === 'WAITING')
    .map(item => openCutoff(item.round, studentDesk.value.serverNow)),
  ...(staffDesk.value?.classes ?? []).map(item => openCutoff(item.round, staffDesk.value.serverNow)),
  openCutoff(detail.value?.round, detail.value?.serverNow),
  ...[scheduleDesk.value?.checkInWindow?.opensAt, scheduleDesk.value?.checkInWindow?.closesAt]
    .map(closesAt => openCutoff({ closesAt }, scheduleDesk.value?.serverNow)),
].filter(Number.isFinite))
const studentPanel = ref(null)
const studentHeading = ref(null)

watch([() => activeStudent.value?.status, studentCutoffPending, deviceReviewComplete], async () => {
  const focused = document.activeElement
  if (!studentPanel.value?.contains(focused)) return
  await nextTick()
  if (!focused.isConnected && document.activeElement === document.body) studentHeading.value?.focus({ preventScroll: true })
})
async function closeDeviceReview() {
  heldDeviceReviewRound.value = ''
  await nextTick()
  if (document.activeElement === document.body) classDetailHeading.value?.focus({ preventScroll: true })
  void refresh(true)
}
const selectedClassSummary = computed(() => staffDesk.value?.classes.find(row => row.id === selectedClass.value))
const className = computed(() => selectedClassSummary.value?.name)
const missingLinkedClass = computed(() => linkedClass.value && linkedClass.value === selectedClass.value && !className.value)
const readingCurrent = computed(() => !selectedDate.value)
const canViewToday = computed(() => readingCurrent.value && staffDesk.value &&
  detail.value?.round && detail.value.round.date !== today.value && Date.parse(detail.value.round.closesAt) <= serverAt)
const members = computed(() => detail.value?.members ?? [])
const unresolved = member => member.status === 'MISSED' && member.followUp !== 'CONTACTED'
const classIsOpen = computed(() => !!detail.value?.round && Date.parse(detail.value.serverNow) < Date.parse(detail.value.round.closesAt))
const roster = computed(() => {
  if (rosterFilter.value === 'ATTENTION') return members.value.filter(classIsOpen.value ? row => row.status === 'WAITING' : unresolved)
  if (rosterFilter.value === 'EXCUSED') return members.value.filter(row => row.status === 'EXCUSED')
  return members.value
})
const currentCounts = computed(() => {
  const counts = { expected: members.value.length, signed: 0, excused: 0, waiting: 0, unconfirmed: 0, contacted: 0 }
  for (const item of members.value) {
    if (item.status === 'SIGNED') counts.signed++
    else if (item.status === 'EXCUSED') counts.excused++
    else if (item.status === 'WAITING') counts.waiting++
    else if (unresolved(item)) counts.unconfirmed++
    else counts.contacted++
  }
  return counts
})

const scopeCounts = computed(() => summarizeNightClasses(staffDesk.value?.classes ?? [], staffDesk.value?.date,
  detail.value?.round?.id, currentCounts.value))
const scopeOpen = computed(() => (staffDesk.value?.classes ?? []).some(item =>
  item.round && Date.parse(item.round.closesAt) > Date.parse(staffDesk.value.serverNow)))
const scopeCutoffPending = computed(() => (staffDesk.value?.classes ?? []).some(item => cutoffPending(item.round, staffDesk.value.serverNow)))
const rosterChoices = computed(() => [
  { key: 'ATTENTION', label: classIsOpen.value ? '待打卡' : '待核实名单', count: classIsOpen.value ? currentCounts.value.waiting : currentCounts.value.unconfirmed },
  { key: 'ALL', label: '全部学生', count: currentCounts.value.expected },
  { key: 'EXCUSED', label: '已请假', count: currentCounts.value.excused },
])
function classStatus(item) {
  if (!item.round) return staffDesk.value.date === today.value && windowPhase.value !== 'CLOSED' ? '待开放' : '无记录'
  if (cutoffPending(item.round, staffDesk.value.serverNow)) return '截止结果待核对'
  const counts = detail.value?.round?.id === item.round.id ? currentCounts.value : item.counts
  if (counts.unconfirmed) return counts.unconfirmed + ' 人待核实'
  if (counts.waiting) return counts.waiting + ' 人待打卡'
  return '已打卡 ' + counts.signed + ' / ' + counts.expected
}

function setTime(now) {
  serverAt = Date.parse(now)
  sampledAt = performance.now()
  today.value = chinaDate(new Date(serverAt))
}

function clearReadError() {
  if (error.value === readError) error.value = ''
  readError = ''
}

function openCutoff(round, observedAt) {
  const cutoff = Date.parse(round?.closesAt)
  return cutoff > Date.parse(observedAt) ? cutoff : Infinity
}

function cutoffPending(round, observedAt) {
  return openCutoff(round, observedAt) <= reachedCutoff.value
}

function estimatedServerTime() {
  return serverAt + performance.now() - sampledAt
}

function readDueCutoffs() {
  if (networkOffline.value || document.visibilityState !== 'visible' || readController || actionController) return
  const due = Math.max(-Infinity, ...knownOpenCutoffs.value.filter(cutoff => cutoff <= reachedCutoff.value))
  if (due <= requestedCutoff) return
  requestedCutoff = due
  void refresh(true, true)
}

function scheduleCutoff() {
  clearTimeout(cutoffTimer)
  if (document.visibilityState !== 'visible') return
  const now = estimatedServerTime()
  if (Number.isFinite(reviewDeadline.value) && reviewDeadline.value <= now) {
    reachedReviewDeadline.value = Math.max(reachedReviewDeadline.value, reviewDeadline.value)
  }
  for (const cutoff of knownOpenCutoffs.value) {
    if (cutoff <= now) reachedCutoff.value = Math.max(reachedCutoff.value, cutoff)
  }
  readDueCutoffs()
  const nextCutoff = Math.min(Infinity, ...knownOpenCutoffs.value.filter(cutoff => cutoff > reachedCutoff.value))
  const nextReview = reviewDeadline.value > reachedReviewDeadline.value ? reviewDeadline.value : Infinity
  const nextWake = Math.min(nextCutoff, nextReview)
  if (Number.isFinite(nextWake)) {
    // Spread simultaneous reads from the same class across a short window.
    const delay = nextWake === nextReview ? 0 : Math.floor(Math.random() * 200)
    cutoffTimer = setTimeout(scheduleCutoff, Math.max(0, Math.ceil(nextWake - now) + delay))
  }
}

watch([knownOpenCutoffs, reviewDeadline, () => studentDesk.value?.serverNow], scheduleCutoff, { flush: 'post' })

function pinnedClassDate(classId) {
  const round = detail.value?.round
  if (!round || round.classId !== classId) return ''
  return round.id === heldDeviceReviewRound.value || round.id === followUpTarget.value?.roundId ? round.date : ''
}

function validStudentRound(item) {
  const round = item?.round
  return isEnrollmentId(round?.id) && isEnrollmentId(round.classId) && typeof round.className === 'string'
    && !!nightRollCallDate(round.date) && Number.isFinite(Date.parse(round.closesAt))
    && Object.hasOwn(statuses, item.status) && typeof item.leavePending === 'boolean'
    && (item.status === 'SIGNED' ? Number.isFinite(Date.parse(item.checkedAt)) : item.checkedAt == null)
    && validDeviceReview(item, 'WAITING', item.round.closesAt)
}

function applyStudentDesk(data) {
  if (!Number.isFinite(Date.parse(data?.serverNow)) || !Array.isArray(data?.rounds) || !data.rounds.every(validStudentRound)
      || !Number.isFinite(data.maxAccuracyMeters) || data.maxAccuracyMeters <= 0
      || typeof data.deviceBlocked !== 'boolean' || typeof data.browserVerified !== 'boolean') {
    throw new Error('晚点名记录读取不完整，请重新核对')
  }
  setTime(data.serverNow)
  studentDesk.value = data
  clearReadError()
  const matching = data.rounds.find(item => studentReadback?.has(item.round.id))
  if (!matching) {
    pendingCheckIn.value = null
    return
  }
  const id = matching.round.id
  error.value = ''
  if (matching.status === 'WAITING'
      && !(data.browserVerified && (matching.deviceReviewCode || matching.deviceReviewComplete)) && !data.deviceBlocked) {
    pendingCheckIn.value = { roundId: id, checked: true }
  } else {
    studentReadback.resolve(id)
    pendingCheckIn.value = null
  }
}

function confirmConnection() {
  networkOffline.value = false
  needsFreshDesk.value = false
}

async function refresh(background = false, cutoffRead = false, probeConnection = false) {
  if (networkOffline.value && !probeConnection) return false
  if (background && (readController || actionController)) return
  readController?.abort()
  const request = new AbortController()
  const { signal } = request
  readController = request
  loading.value = !background
  checkingCutoff.value = cutoffRead
  if (!background || cutoffRead) error.value = ''
  try {
    if (!access.value) {
      const { data } = await readTeachingAccess(signal)
      if (signal.aborted) return
      access.value = data
    }
    if (!access.value.nightRollCallEnabled || !view.value) {
      confirmConnection()
      return
    }
    if (view.value === 'STUDENT') {
      const { data } = await readNightStudentCheckIns(signal, linkedDate.value)
      if (signal.aborted) return
      applyStudentDesk(data)
      confirmConnection()
      return true
    }
    const params = { view: view.value, date: selectedDate.value || undefined }
    const { data } = await readNight('/staff', signal, params)
    if (signal.aborted) return
    if (!Number.isFinite(Date.parse(data?.serverNow)) || !Array.isArray(data?.classes) ||
        !data.classes.every(item => item && typeof item.id === 'string' && typeof item.name === 'string' && validNightCounts(item.counts))) {
      throw new Error('晚点名名单读取不完整，请重新核对')
    }
    const preferred = data.classes.find(item => item.id === selectedClass.value)
    const missingLink = linkedClass.value && selectedClass.value === linkedClass.value && !preferred
    const selected = missingLink ? null : preferred
      || data.classes.find(item => item.counts.unconfirmed > 0)
      || data.classes.find(item => item.counts.waiting > 0) || data.classes.find(item => item.round) || data.classes[0]
    const readDate = pinnedClassDate(selected?.id) || selected?.round?.date || data.date
    const result = selected ? (await readNight(`/staff/classes/${selected.id}`, signal, { ...params, date: readDate })).data : null
    if (signal.aborted) return
    const pinnedDate = pinnedClassDate(selected?.id)
    if (pinnedDate && readDate !== pinnedDate) return
    if (result && (!Number.isFinite(Date.parse(result.serverNow)) || !Array.isArray(result.members)
        || result.round && (result.round.classId !== selected.id || result.round.date !== readDate))) {
      throw new Error('晚点名轮次刚有变化，请重新读取')
    }
    setTime(result?.serverNow || data.serverNow)
    if (readingCurrent.value && (!staffDesk.value || dateDraft.value === staffDesk.value.date)) dateDraft.value = data.date
    staffDesk.value = data
    selectedClass.value = missingLink ? linkedClass.value : selected?.id || ''
    if (result?.round?.id !== detail.value?.round?.id) {
      const closed = result?.round && Date.parse(result.round.closesAt) <= serverAt
      rosterFilter.value = closed || (view.value === 'SECRETARY' && result?.members.some(row => row.status === 'WAITING')) ? 'ATTENTION' : 'ALL'
      visibleCount.value = 40
    }
    detail.value = result
    clearReadError()
    confirmConnection()
    return true
  } catch (failure) {
    if (signal.aborted) return
    const status = failure.response?.status
    if (view.value === 'STUDENT' && failure.isAxiosError && (!status || status >= 500)) {
      needsFreshDesk.value = true
    }
    const clearsDesk = [401, 403, 404, 503].includes(status)
    if (clearsDesk && !isTeachingAdmissionRejection(failure)) {
      heldDeviceReviewRound.value = ''
      followUpDialog.value?.close()
      followUpTarget.value = null
      unconfirmedFollowUp.value = ''
      studentDesk.value = staffDesk.value = detail.value = null
    }
    readError = failure.response?.data?.message
      || (failure instanceof Error && !failure.isAxiosError ? failure.message : '晚点名记录暂时没有更新，请刷新重试')
    error.value = readError
  } finally {
    if (readController === request) {
      readController = null
      loading.value = false
      checkingCutoff.value = false
      readDueCutoffs()
    }
  }
}

function reset() {
  clearTimeout(cutoffTimer)
  reachedCutoff.value = requestedCutoff = -Infinity
  reachedReviewDeadline.value = -Infinity
  checkingCutoff.value = false
  readError = ''
  readController?.abort()
  actionController?.abort()
  actionController = null
  studentCheckInRequest = null
  acting.value = locating.value = false
  locationMessage.value = ''
  pendingCheckIn.value = null
  studentReadback = undefined
  heldDeviceReviewRound.value = ''
  access.value = studentDesk.value = staffDesk.value = detail.value = null
  selectedClass.value = selectedDate.value = dateDraft.value = error.value = notice.value = ''
  followUpDialog.value?.close()
  followUpTarget.value = null
  unconfirmedFollowUp.value = ''
}

watch([userSessionGeneration, () => auth.user?.id, () => route.query.view, linkedDate, linkedClass], () => {
  reset()
  selectedClass.value = linkedClass.value
  selectedDate.value = dateDraft.value = linkedDate.value
  if (auth.user?.id) {
    studentReadback = nightCheckInReadbackFor(auth.user)
    void refresh()
  }
}, { immediate: true, flush: 'sync' })

const poll = createForegroundPoll({ interval: 20_000, run: () => refresh(true) })
function becameVisible() {
  scheduleCutoff()
  if (document.visibilityState === 'visible') void refresh(true)
}
function becameOffline() {
  networkOffline.value = true
  needsFreshDesk.value = true
  readController?.abort()
  if (studentCheckInRequest && actionController === studentCheckInRequest) cancelPosition('')
}
function becameOnline() {
  networkOffline.value = false
  needsFreshDesk.value = true
  if (auth.user?.id && document.visibilityState === 'visible') void refresh()
}
onMounted(() => {
  poll.start()
  document.addEventListener('visibilitychange', becameVisible)
  window.addEventListener('offline', becameOffline)
  window.addEventListener('online', becameOnline)
})
onBeforeUnmount(() => {
  poll.stop()
  document.removeEventListener('visibilitychange', becameVisible)
  window.removeEventListener('offline', becameOffline)
  window.removeEventListener('online', becameOnline)
  reset()
})

function chooseClass(id) {
  if (id === selectedClass.value) return
  selectedClass.value = id
  heldDeviceReviewRound.value = ''
  detail.value = null
  notice.value = ''
  void refresh()
}

function selectDate(date) {
  if (date === selectedDate.value) return
  selectedDate.value = date
  heldDeviceReviewRound.value = ''
  detail.value = null
  notice.value = ''
  void refresh()
}

function changeDate() {
  const date = nightRollCallDate(dateDraft.value)
  if (date && date <= today.value) selectDate(date)
}

async function showCurrent() {
  dateDraft.value = staffDesk.value.date
  selectDate('')
  await nextTick()
  classOverviewHeading.value?.focus({ preventScroll: true })
}

async function showToday() {
  dateDraft.value = today.value
  selectDate(today.value)
  await nextTick()
  classDetailHeading.value?.focus({ preventScroll: true })
}

async function perform(action, { refreshAfter = true, studentCheckIn = false } = {}) {
  if (actionController || loading.value) return
  if (networkOffline.value) {
    error.value = '网络已断开，请联网后重试'
    return
  }
  readController?.abort()
  const request = new AbortController()
  const { signal } = request
  actionController = request
  if (studentCheckIn) studentCheckInRequest = request
  acting.value = true
  error.value = notice.value = ''
  sessionRecoveryError.value = ''
  try {
    const result = await action(signal)
    if (signal.aborted) return
    notice.value = result
    if (refreshAfter) await refresh()
    return signal.aborted ? undefined : result
  } catch (failure) {
    if (signal.aborted) return
    const sessionConflict = isCheckInSessionConflict(failure)
    if (!sessionConflict && (failure.response?.status === 409 || failure.code === 'ERR_NETWORK' || failure.code === 'ECONNABORTED')) {
      await refresh()
    }
    if (signal.aborted) return
    error.value = failure.response?.data?.message
      || (failure instanceof Error && !failure.isAxiosError ? failure.message : '操作结果暂未确认，请刷新核对')
    if (sessionConflict) sessionRecoveryError.value = error.value
  } finally {
    if (studentCheckInRequest === request) studentCheckInRequest = null
    if (actionController === request) {
      actionController = null
      acting.value = locating.value = false
      readDueCutoffs()
    }
  }
}

function showNightSheet(dialog, trigger) {
  if (!dialog?.isConnected || dialog.open) return
  dialog.removeAttribute('data-closing')
  trigger?.focus({ preventScroll: true })
  dialog.showModal()
}

async function dismissNightSheet(dialog) {
  if (!dialog?.open || dialog.hasAttribute('data-closing')) return
  // Keep the sheet in the top layer during its exit, including on WebKit.
  dialog.setAttribute('data-closing', '')
  const animations = dialog.getAnimations?.() ?? []
  if (animations.length) {
    let timer
    await Promise.race([
      Promise.allSettled(animations.map(animation => animation.finished)),
      new Promise(resolve => { timer = setTimeout(resolve, 280) }),
    ])
    clearTimeout(timer)
  }
  if (dialog.open && dialog.hasAttribute('data-closing')) dialog.close()
}

function validFollowUpMember(latest, member) {
  return latest?.studentId === member.studentId && Object.hasOwn(statuses, latest.status)
    && Number.isInteger(latest.revision) && latest.revision >= member.revision
}

function matchesFollowUp(latest, member, outcome) {
  return validFollowUpMember(latest, member) && latest.status === 'MISSED'
    && latest.followUp === outcome && Number.isFinite(Date.parse(latest.followedAt))
}

async function rereadFollowUp(target, outcome, signal) {
  const read = await refresh()
  if (signal.aborted || followUpTarget.value !== target) return
  const member = target.member
  const latest = read && detail.value?.round?.id === target.roundId
    ? detail.value.members.find(row => row.studentId === member.studentId) : null
  if (!validFollowUpMember(latest, member)) throw new Error('暂未读到这条核实记录，请重新核对')
  if (matchesFollowUp(latest, member, outcome)) return `${latest.name} · ${outcomes[outcome]}`
  followUpTarget.value = { ...target, member: latest }
  unconfirmedFollowUp.value = ''
  followUpError.value = latest.status === 'MISSED' ? '已读取当前记录，请核对后选择。'
    : `本轮当前状态为「${statuses[latest.status]}」。`
}

async function submitFollowUp(target, outcome, signal) {
  const { member, roundId } = target
  try {
    const { data } = await writeNight(`/staff/rounds/${roundId}/students/${member.studentId}/follow-up`, {
      outcome, revision: member.revision,
    }, signal, { view: view.value })
    if (!matchesFollowUp(data, member, outcome)) throw new Error('核实回执不完整')
  } catch (failure) {
    const status = failure.response?.status
    if (signal.aborted || isTeachingAdmissionRejection(failure)
        || status && status !== 408 && status !== 409 && status < 500) throw failure
    if (followUpTarget.value === target) unconfirmedFollowUp.value = outcome
    return rereadFollowUp(target, outcome, signal)
  }
  if (!signal.aborted) await refresh()
  return `${member.name} · ${outcomes[outcome]}`
}

async function openFollowUp(member, event) {
  const round = detail.value?.round
  if (acting.value || loading.value || !round || followUpTarget.value) return
  const trigger = event.currentTarget
  const target = { member, roundId: round.id, date: round.date }
  followUpTarget.value = target
  followUpError.value = ''
  unconfirmedFollowUp.value = ''
  await nextTick()
  if (followUpTarget.value === target) showNightSheet(followUpDialog.value, trigger)
}

async function runFollowUp(target, action) {
  followUpError.value = ''
  const result = await perform(action, { refreshAfter: false })
  if (result && followUpTarget.value === target) void dismissNightSheet(followUpDialog.value)
  else if (followUpTarget.value === target && error.value) {
    followUpError.value = error.value
    error.value = ''
  }
  await nextTick()
  if (followUpDialog.value?.open && !followUpDialog.value.contains(document.activeElement)) {
    followUpHeading.value?.focus({ preventScroll: true })
  }
}

function confirmFollowUp(outcome) {
  const target = followUpTarget.value
  if (target?.member.status !== 'MISSED' || unconfirmedFollowUp.value || followUpDialog.value?.hasAttribute('data-closing')) return
  return runFollowUp(target, signal => submitFollowUp(target, outcome, signal))
}

function checkFollowUpResult() {
  const target = followUpTarget.value
  const outcome = unconfirmedFollowUp.value
  if (target && outcome && !followUpDialog.value?.hasAttribute('data-closing')) {
    return runFollowUp(target, signal => rereadFollowUp(target, outcome, signal))
  }
}

function dismissFollowUp() {
  if (!acting.value) void dismissNightSheet(followUpDialog.value)
}

async function closeFollowUp() {
  if (followUpDialog.value?.open) return
  const hadTarget = followUpTarget.value !== null
  followUpTarget.value = null
  followUpError.value = ''
  unconfirmedFollowUp.value = ''
  if (!hadTarget) return
  await nextTick()
  if (document.activeElement === document.body) classDetailHeading.value?.focus({ preventScroll: true })
  void refresh(true)
}

async function position(deadline, signal) {
  const policy = document.permissionsPolicy || document.featurePolicy
  const geo = navigator.geolocation
  if (!window.isSecureContext || !geo?.watchPosition || policy?.allowsFeature?.('geolocation') === false) {
    throw new Error('当前页面无法定位，请在系统浏览器打开本页后重试')
  }
  const wait = Math.min(25_000, positionTimeLeft(deadline))
  if (wait <= 0) throw new Error('这轮晚点名已截止，请联系本班辅导员')
  locating.value = true
  locationMessage.value = '正在获取位置。如浏览器询问，请允许访问位置'
  const maxAccuracy = studentDesk.value.maxAccuracyMeters
  try {
    return await readCheckInPosition(geo, signal, {
      waitMs: wait, maxAccuracyMeters: maxAccuracy, radiusMeters: maxAccuracy + 1,
      onLowAccuracy: () => { locationMessage.value = '正在获取更精确的位置' },
      onRetry: () => { locationMessage.value = '定位暂不可用，正在重试' },
    })
  } catch (failure) {
    if (signal.aborted) throw failure
    if (positionTimeLeft(deadline) <= 0) throw new Error('这轮晚点名已截止，请联系本班辅导员', { cause: failure })
    if (failure.code === 1) throw new Error('请在系统和浏览器设置中允许位置访问，再重新打卡', { cause: failure })
    if (failure.name === 'AccuracyError') throw new Error('位置精度不足，请到校内开阔处重新定位', { cause: failure })
    throw new Error('没有取得本次位置，请确认系统定位已开启再重试', { cause: failure })
  } finally {
    if (!signal.aborted) {
      locating.value = false
      locationMessage.value = ''
    }
  }
}

function positionTimeLeft(deadline) {
  return Date.parse(deadline) - estimatedServerTime()
}

function studentCheckInAction(round) {
  if (networkOffline.value) return
  if (locating.value) return cancelPosition()
  if (acting.value || loading.value || checkingCutoff.value) return
  if (studentNeedsReadback.value || positionTimeLeft(round.closesAt) <= 0) return refresh()
  return checkIn(round)
}

function checkIn(round) {
  if (networkOffline.value || needsFreshDesk.value || activeStudent.value?.round.id !== round.id || activeStudent.value.status !== 'WAITING'
      || activeStudent.value.browserReserved === true || deviceReviewCode.value
      || !studentDesk.value.browserVerified || studentDesk.value.deviceBlocked) return
  return perform(async signal => {
    locationMessage.value = ''
    const coordinates = await position(round.closesAt, signal)
    const checkedDesk = studentDesk.value
    let signed
    try {
      signed = await signCheckInAction(checkedDesk, 'night-roll-call', round.id, coordinates, signal)
    } catch (failure) {
      if (!(failure instanceof CheckInBrowserKeyUnavailable)) throw failure
      if (!signal.aborted && studentDesk.value === checkedDesk) {
        studentDesk.value = withoutCheckInBrowserKey(checkedDesk, true)
      }
      return ''
    }
    signal.throwIfAborted()
    if (networkOffline.value || needsFreshDesk.value) return ''
    if (positionTimeLeft(round.closesAt) <= 0) throw new Error('这轮晚点名已截止，请联系本班辅导员')
    const priorAttempt = studentAttempt.value
    studentReadback.remember(round.id)
    pendingCheckIn.value = { roundId: round.id, checked: false }
    let data
    try {
      const response = await submitNightCheckIn(round.id, signed, signal)
      signal.throwIfAborted()
      data = response.data
      if (!validStudentRound(data) || data.round.id !== round.id || data.status === 'MISSED'
          || (data.status === 'WAITING' && !data.deviceReviewCode)) throw new Error('打卡回执读取不完整')
    } catch (failure) {
      if (signal.aborted) throw failure
      const status = failure.response?.status
      if (isCheckInSessionConflict(failure)) {
        studentReadback.resolve(round.id)
        pendingCheckIn.value = null
        throw failure
      }
      if (!isTeachingAdmissionRejection(failure) && (!status || status === 408 || status === 409 || status >= 500)) {
        // The server might already have saved a receipt. Read before offering another submission.
        await refresh()
        return ''
      }
      if (!priorAttempt) studentReadback.resolve(round.id)
      pendingCheckIn.value = priorAttempt
      throw failure
    }
    studentReadback.resolve(round.id)
    pendingCheckIn.value = null
    studentDesk.value = { ...studentDesk.value, rounds: studentDesk.value.rounds.map(item => item.round.id === round.id ? data : item) }
    return ''
  }, { refreshAfter: false, studentCheckIn: true })
}

function cancelPosition(message = '已取消定位，可以重新打卡') {
  actionController?.abort()
  actionController = null
  studentCheckInRequest = null
  acting.value = locating.value = false
  locationMessage.value = message
  readDueCutoffs()
}
</script>

<template>
  <main class="night-page" aria-labelledby="night-title">
    <div class="night-shell">
      <header class="night-header">
        <div class="night-header-links">
          <a :href="returnTo" class="back-link"><ArrowLeft aria-hidden="true" />返回考勤</a>
          <RouterLink v-if="view === 'STUDENT' && linkedDate && studentDesk" class="back-link current-night-link"
            :to="{ name: 'night-roll-call', query: { view: 'STUDENT' } }">返回当前晚点名<ArrowRight aria-hidden="true" /></RouterLink>
        </div>
        <div class="heading-row">
          <span class="night-icon" aria-hidden="true"><Moon /></span>
          <h1 id="night-title">{{ view === 'SECRETARY' || view === 'ADMIN' ? '晚点名统计' : '晚点名' }}</h1>
          <button v-if="view || networkOffline" type="button" class="night-icon-button" :class="{ 'is-network-retry': networkOffline }"
            :aria-label="networkOffline ? '重试连接' : '刷新'" :disabled="loading || acting" @click="refresh(false, false, networkOffline)">
            <Refresh aria-hidden="true" /><span v-if="networkOffline">重试连接</span>
          </button>
        </div>
        <nav v-if="access?.nightRollCallEnabled && views.length > 1" aria-label="晚点名视图" class="view-switcher">
          <RouterLink v-for="key in views" :key="key" :to="{ name: 'night-roll-call', query: { view: key } }"
            :aria-current="view === key ? 'page' : undefined">{{ viewLabels[key] }}</RouterLink>
        </nav>
        <p v-if="access?.nightRollCallEnabled && view" class="eyebrow">每天 {{ scheduledHours }}（北京时间）</p>
      </header>

      <p class="connection-status" :class="{ 'announce-only': !connectionMessage, 'is-offline': networkOffline }"
        role="status" aria-atomic="true">{{ connectionMessage }}</p>
      <p v-if="error && !activeStudent && !networkOffline" class="alert" role="alert">{{ error }}</p>
      <p class="live-status" :class="{ 'announce-only': view === 'STUDENT' && activeStudent?.status !== 'WAITING' }" role="status">{{ notice }}</p>
      <section v-if="loading && (!access || view === 'STUDENT' && !studentDesk || view && view !== 'STUDENT' && !staffDesk)"
        class="panel empty" role="status" aria-busy="true"><p class="muted">正在读取晚点名</p></section>
      <button v-else-if="!access && error && !networkOffline" type="button" class="secondary" @click="refresh()">重新读取</button>
      <p v-else-if="access && !access.nightRollCallEnabled" class="panel">本校尚未启用晚点名</p>
      <p v-else-if="access && !view" class="panel">当前账号没有这个晚点名视图的权限</p>

      <template v-else-if="view === 'STUDENT' && studentDesk">
        <section v-if="activeStudent" ref="studentPanel" class="panel student-panel" :data-state="activeStudent.status" aria-labelledby="current-night">
          <div class="student-identity">
            <span class="student-status-icon" aria-hidden="true"><component :is="deviceReviewCode && !studentCutoffPending ? Iphone : statusIcons[activeStudent.status]" /></span>
            <div>
              <h2 id="current-night" ref="studentHeading" tabindex="-1" aria-live="polite">{{ studentStatusTitle }}</h2>
              <p class="eyebrow">{{ activeStudent.round.className }} · <time :datetime="activeStudent.round.date">{{ activeStudent.round.date }}</time></p>
            </div>
          </div>
          <div v-if="activeStudent.status === 'WAITING' || activeStudent.checkedAt" class="student-time">
            <dl>
              <div v-if="activeStudent.checkedAt"><dt>打卡时间</dt><dd><time :datetime="activeStudent.checkedAt">{{ roundTime(activeStudent.round, activeStudent.checkedAt) }}</time></dd></div>
              <div v-else><dt>打卡截止</dt><dd><time :datetime="activeStudent.round.closesAt">{{ roundTime(activeStudent.round, activeStudent.round.closesAt) }}</time></dd></div>
            </dl>
            <small>北京时间</small>
          </div>
          <p v-if="activeStudent.status === 'SIGNED'" class="muted receipt-note">打卡结果已同步到班级名单</p>
          <p v-if="activeStudent.status === 'EXCUSED'" class="muted">已批准的按天请假覆盖本轮</p>
          <p v-if="activeStudent.leavePending && activeStudent.status !== 'SIGNED'" class="muted">按天请假仍在审批</p>
          <p v-if="activeStudent.status === 'MISSED' && activeStudent.followUp !== 'CONTACTED'" class="muted">本轮已截止。如有情况，请联系本班辅导员。</p>
          <div v-if="deviceReviewCode && !studentCutoffPending" class="student-review-code">
            <p id="night-device-review-hint">
              <template v-if="reviewExpired">先核对打卡结果，仍待打卡时可重新定位取码。</template>
              <template v-else-if="activeStudent.deviceReviewExpiresAt">
                请当面向本班辅导员出示。<br>
                核验码有效至 <time :datetime="activeStudent.deviceReviewExpiresAt">{{ deviceReviewTime(activeStudent.deviceReviewExpiresAt) }}</time>
              </template>
              <template v-else>请在 5 分钟内、当轮截止前当面向本班辅导员出示。</template>
            </p>
            <output v-if="!reviewExpired" aria-label="晚点名设备核验码" aria-describedby="night-device-review-hint">{{ deviceReviewCode }}</output>
            <button class="secondary" type="button" :disabled="loading || acting || networkOffline" @click="refresh()">核对打卡结果</button>
          </div>
          <p v-else-if="activeStudent.status === 'WAITING' && !studentCutoffPending && studentDesk.deviceBlocked"
            class="alert location-error" role="status" aria-atomic="true">
            {{ studentDesk.otherStudentReviewPending === true
              ? '此浏览器有另一位学生的核验待处理。请用自己的浏览器打卡，或联系辅导员。'
              : '此浏览器已绑定另一位学生，请使用本人已核验的浏览器打卡' }}
          </p>
          <p v-else-if="activeStudent.status === 'WAITING' && !studentCutoffPending && activeStudent.browserReserved === true"
            class="alert location-error" role="status" aria-atomic="true">
            此浏览器已用于本轮另一位学生的核验。请使用本人设备，或联系本班辅导员。
          </p>
          <div v-else-if="activeStudent.status === 'WAITING' && !studentCutoffPending && !studentDesk.browserVerified" class="student-review-code">
            <p>暂时无法核验此浏览器。请允许本站使用存储后重试，或联系本班辅导员。</p>
            <button class="secondary" type="button" :disabled="loading || acting || networkOffline" @click="refresh()">重试设备核验</button>
          </div>
          <template v-else-if="activeStudent.status === 'WAITING'">
            <button class="primary student-location-action" :class="{ 'cancel-position': locating }" type="button"
              :aria-disabled="networkOffline || !locating && (acting || loading || checkingCutoff)"
              aria-describedby="night-location-hint" @click="studentCheckInAction(activeStudent.round)">
              <component :is="locating ? Close : studentNeedsReadback ? Refresh : Location" aria-hidden="true" />
              {{ studentActionLabel }}
            </button>
            <p id="night-location-hint" class="muted location-hint" role="status">{{ studentActionHint }}</p>
          </template>
          <div v-if="error && !studentResultPending && !networkOffline" class="alert location-error">
            <p role="alert">{{ error }}</p>
            <RouterLink v-if="error === sessionRecoveryError && activeStudent.status === 'WAITING' && !studentCutoffPending" class="session-recovery-link"
              :to="{ name: 'account', query: { checkInRecovery: 'night', date: activeStudent.round.date }, hash: '#sessions' }">管理登录会话 <ArrowRight aria-hidden="true" /></RouterLink>
          </div>
        </section>
        <section v-else class="panel empty">
          <h2>{{ linkedDate && linkedDate !== today ? '晚点名记录' : '今晚晚点名' }}</h2>
          <p class="muted" role="status">{{ emptyNight }}</p>
        </section>
        <section v-if="recentStudentRounds.length" class="panel">
          <h2>最近记录</h2>
          <ul class="receipts">
            <li v-for="item in recentStudentRounds" :key="item.round.id">
              <span>{{ item.round.date }}<small>{{ item.round.className }}</small></span>
              <span class="state" :data-state="item.status">{{ stateText(item) }}</span>
            </li>
          </ul>
        </section>
      </template>

      <template v-else-if="view && view !== 'STUDENT' && staffDesk">
        <NightAttendanceOverview :totals="scopeCounts" :class-count="staffDesk.classes.length" :date="staffDesk.date"
          :open-round="scopeOpen" :checking-cutoff="scopeCutoffPending" :empty-message="emptyNight" />
        <div class="staff-layout" :class="{ 'no-rounds': !scopeCounts.rounds }">
          <section class="panel class-overview" aria-labelledby="class-overview-title">
            <div class="overview-heading">
              <h2 id="class-overview-title" ref="classOverviewHeading" tabindex="-1"><Calendar aria-hidden="true" />班级概览</h2>
              <button v-if="!readingCurrent" type="button" class="secondary" :disabled="acting || loading" @click="showCurrent">回到当前</button>
            </div>
            <form class="date-control" method="get" aria-label="按日期查看晚点名" @submit.prevent="changeDate">
              <label for="night-date">点名日期</label>
              <DateField id="night-date" v-model="dateDraft" name="date" :max="today" required :disabled="acting || loading" @change="changeDate" />
              <button type="submit" class="secondary" :disabled="acting || loading || dateDraft === selectedDate">查看</button>
            </form>
            <p v-if="missingLinkedClass" class="muted">未找到你负责范围内的指定班级。</p>
              <div v-if="staffDesk.classes.length" class="mobile-class-picker">
              <label for="night-staff-class">选择班级</label>
              <SelectField id="night-staff-class" aria-label="选择班级" :model-value="selectedClass" :disabled="acting" @update:model-value="chooseClass">
                <option v-if="missingLinkedClass" :value="selectedClass" disabled>原班级不在授权范围</option>
                <option v-for="item in staffDesk.classes" :key="item.id" :value="item.id">
                  {{ item.name }} · {{ classStatus(item) }}{{ item.round && item.round.date !== staffDesk.date ? ' · ' + item.round.date : '' }}
                </option>
              </SelectField>
            </div>
            <ul class="class-list">
              <li v-for="item in staffDesk.classes" :key="item.id">
                <button type="button" class="class-row" :aria-pressed="selectedClass === item.id"
                  :disabled="acting" @click="chooseClass(item.id)">
                  <strong>{{ item.name }}</strong>
                  <span v-if="item.round && item.round.date !== staffDesk.date" class="carry-over">
                    <time :datetime="item.round.date">{{ item.round.date }}</time> · 跨零点
                  </span>
                  <span class="class-progress">{{ classStatus(item) }}</span>
                </button>
              </li>
            </ul>
          </section>

          <section v-if="className && (detail?.round || loading || scopeCounts.rounds)" class="panel class-detail" aria-labelledby="night-class-title" :aria-busy="loading">
            <div class="section-heading">
              <div>
                <h2 id="night-class-title" ref="classDetailHeading" tabindex="-1">{{ className }}</h2>
                <p v-if="detail?.round" class="eyebrow">
                  <time :datetime="detail.round.date">{{ detail.round.date }}</time>
                  · 截止 <time :datetime="detail.round.closesAt">{{ roundTime(detail.round, detail.round.closesAt) }}</time>（北京时间）
                </p>
              </div>
              <button v-if="canViewToday" type="button" class="secondary" :disabled="acting || loading" @click="showToday">查看今天</button>
            </div>
            <p v-if="!detail && loading" class="muted">正在读取名单</p>
            <template v-else-if="detail?.round">
              <p v-if="detailCutoffPending" class="cutoff-note" role="status">
                <Clock aria-hidden="true" />{{ checkingCutoff ? '已到截止时间，正在核对名单' : '截止结果待核对' }}
              </p>
              <details class="class-breakdown">
                <summary>本班打卡明细 <span>{{ currentCounts.signed }} / {{ currentCounts.expected }} 人已打卡</span></summary>
                <dl class="counts">
                  <div v-for="(label, key) in countLabels" :key="key" :data-count="key"><dt>{{ label }}</dt><dd>{{ currentCounts[key] }}</dd></div>
                </dl>
              </details>
              <div class="control-row filters" role="group" aria-label="名单筛选">
                <button v-for="choice in rosterChoices" :key="choice.key" type="button" class="secondary"
                  :aria-label="choice.label" :aria-pressed="rosterFilter === choice.key" @click="rosterFilter = choice.key; visibleCount = 40">
                  {{ choice.label }}<span aria-hidden="true">{{ choice.count }}</span>
                </button>
              </div>
              <CheckInDeviceReviews v-if="view === 'COUNSELOR'" :key="detail.round.id" :round-id="detail.round.id"
                :count="detail.deviceReviewCount || 0" :round-active="Boolean(canReviewDevice)" night-roll-call :disabled="acting || loading"
                @opened="heldDeviceReviewRound = $event" @closed="closeDeviceReview" @approved="refresh(true)" @updated="refresh(true)" />
              <p v-if="!roster.length" class="muted">{{ rosterFilter === 'ATTENTION' ? (classIsOpen ? '当前没有待打卡的学生' : '当前没有需要核实的学生') : rosterFilter === 'EXCUSED' ? '本轮没有已请假的学生' : '当前班级没有点名成员' }}</p>
              <div v-else class="roster-scroll" role="region" aria-labelledby="night-class-title" tabindex="0">
                <table class="night-roster">
                  <caption class="announce-only">{{ className }} · {{ detail.round.date }} 晚点名名单</caption>
                  <thead><tr><th scope="col">学生</th><th scope="col">打卡状态</th><th v-if="!classIsOpen" scope="col">核实</th></tr></thead>
                  <tbody>
                    <tr v-for="member in roster.slice(0, visibleCount)" :key="member.studentId">
                      <th scope="row" class="member-name">
                        <strong>{{ member.name }}</strong>
                        <small>{{ member.studentNumber }}<template v-if="!member.accountLinked"> · 未关联账号</template></small>
                        <small v-if="member.leavePending && member.status !== 'SIGNED'">按天请假审批中</small>
                      </th>
                      <td><span class="state" :data-state="member.status" :data-follow-up="member.followUp">
                        {{ stateText(member) }}
                      </span>
                        <time v-if="member.checkedAt || member.followedAt" :datetime="member.checkedAt || member.followedAt">
                          {{ roundTime(detail.round, member.checkedAt || member.followedAt) }}
                        </time>
                      </td>
                      <td v-if="!classIsOpen">
                        <button v-if="member.status === 'MISSED'" type="button" class="secondary follow-up"
                          :aria-label="`核实 ${member.name}`" :aria-disabled="acting || loading" @click="openFollowUp(member, $event)">
                          核实
                        </button><span v-else aria-hidden="true">—</span>
                      </td>
                    </tr>
                  </tbody>
                </table>
              </div>
              <button v-if="roster.length > visibleCount" class="secondary show-more" type="button" @click="visibleCount += 40">再显示 {{ Math.min(40, roster.length - visibleCount) }} 人</button>
            </template>
            <p v-else-if="detail" class="muted" role="status">{{ emptyNight }}</p>
          </section>
        </div>
      </template>
      <dialog ref="followUpDialog" class="night-confirm-sheet attendance-action-sheet" aria-labelledby="night-confirm-title"
        @close="closeFollowUp" @cancel.prevent="dismissFollowUp">
        <div class="confirmation-header">
          <span class="night-icon"><CircleCheck aria-hidden="true" /></span>
          <h2 id="night-confirm-title" ref="followUpHeading" tabindex="-1" autofocus>登记核实结果</h2>
          <button type="button" class="sheet-close" aria-label="关闭核实" :aria-disabled="acting" @click="dismissFollowUp"><Close aria-hidden="true" /></button>
        </div>
        <div v-if="reviewingMember" class="confirmation-body">
          <div class="confirmation-scope"><strong>{{ reviewingMember.name }}</strong><span>{{ reviewingMember.studentNumber }}</span></div>
          <p class="confirmation-location"><Calendar aria-hidden="true" /><time :datetime="followUpTarget.date">{{ followUpTarget.date }}</time> 的晚点名</p>
          <p v-if="reviewingMember.followUp && !unconfirmedFollowUp" class="muted">当前记录 {{ outcomes[reviewingMember.followUp] }}</p>
          <p v-if="followUpError" role="alert" class="alert">{{ followUpError }}</p>
          <p v-if="acting" role="status" class="muted">{{ unconfirmedFollowUp ? '正在核对登记结果…' : '正在保存核实结果…' }}</p>
          <button v-if="unconfirmedFollowUp" type="button" class="primary" :disabled="acting" @click="checkFollowUpResult">
            <Refresh aria-hidden="true" />核对登记结果
          </button>
          <template v-else-if="reviewingMember.status === 'MISSED'">
            <button v-for="(label, key) in outcomes" :key="key" type="button" :class="key === 'CONTACTED' ? 'primary' : 'secondary'"
              :disabled="acting || reviewingMember.followUp === key" @click="confirmFollowUp(key)">
              <component :is="key === 'CONTACTED' ? CircleCheck : Clock" aria-hidden="true" />{{ label }}
            </button>
          </template>
          <button v-else type="button" class="secondary" @click="dismissFollowUp">完成</button>
        </div>
      </dialog>
    </div>
  </main>
</template>

<style scoped>
.night-page {
  --night-accent: var(--page-accent, #2858ac);
  --night-deep: var(--page-deep, #1b3972);
  --night-tint: var(--page-soft, #e9f0fd);
  --night-line: var(--page-line, #d6dce7);
  min-height: 100%;
  padding: clamp(10px, 2.7vw, 30px) clamp(14px, 3vw, 36px) max(32px, env(safe-area-inset-bottom));
  color: var(--page-ink);
}
.night-shell { container: night-shell / inline-size; max-width: 68rem; margin-inline: auto; }
.night-header { margin-block-end: 16px; }
.night-header-links { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; column-gap: 12px; }
.back-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-block-size: 44px;
  color: var(--page-muted);
  font-size: .875rem;
  font-weight: 600;
  text-decoration: none;
}
.current-night-link { min-block-size: 48px; color: var(--night-deep); }
.back-link svg, .class-overview h2 svg { inline-size: 1rem; block-size: 1rem; flex: none; }
.heading-row { display: flex; align-items: center; gap: 12px; margin-block: 3px 8px; }
.night-icon, .student-status-icon {
  display: grid;
  place-items: center;
  flex: none;
  inline-size: 44px;
  block-size: 44px;
  border-radius: 14px;
  background: var(--night-tint);
  color: var(--night-accent);
}
.night-icon svg, .student-status-icon svg { inline-size: 22px; block-size: 22px; }
.heading-row h1 { flex: 1; margin: 0; font-size: clamp(1.65rem, 4.3vw, 2.25rem); line-height: 1.2; letter-spacing: -.025em; }
.night-icon-button, .sheet-close {
  display: grid;
  place-items: center;
  flex: none;
  inline-size: 44px;
  padding: 0;
  border-radius: 50%;
  color: var(--page-muted);
}
.night-icon-button svg, .sheet-close svg { inline-size: 18px; block-size: 18px; }
.night-icon-button.is-network-retry {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  inline-size: auto;
  padding-inline: 10px;
  border-radius: 12px;
  font-size: .88rem;
  white-space: nowrap;
}
.connection-status {
  margin: 0 0 10px;
  padding: 10px 12px;
  border-radius: 12px;
  background: var(--night-tint);
  color: var(--night-deep);
  font-size: .88rem;
  line-height: 1.5;
}
.connection-status.is-offline { background: var(--page-amber-soft); color: var(--page-amber); }
.view-switcher, .control-row { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.view-switcher { margin-block-start: 10px; }
.view-switcher a {
  display: inline-flex;
  align-items: center;
  min-block-size: 44px;
  padding: 4px 11px;
  border-radius: 12px;
  color: var(--page-muted);
  font-size: .875rem;
  text-decoration: none;
}
.view-switcher a[aria-current=page], button[aria-pressed=true] { background: var(--night-tint); color: var(--night-deep); }
.panel { min-inline-size: 0; padding: clamp(16px, 3vw, 26px); border: 1px solid var(--night-line); border-radius: 20px; background: var(--page-raised); }
.panel + .panel { margin-block-start: 12px; }
.panel h2 { margin: 0 0 8px; font-size: 1.13rem; line-height: 1.35; overflow-wrap: break-word; }
.student-panel {
  display: grid;
  gap: 14px;
  max-inline-size: 39rem;
  padding: clamp(18px, 4vw, 26px);
  background: linear-gradient(165deg, #f9f6fc, #fff 56%);
}
.student-panel[data-state=SIGNED] { background: linear-gradient(165deg, #f0f8f4, #fff 56%); }
.student-identity { display: flex; align-items: center; gap: 12px; min-inline-size: 0; }
.student-status-icon { inline-size: 48px; block-size: 48px; }
.student-panel[data-state=SIGNED] .student-status-icon { background: var(--page-success-soft); color: var(--page-success); }
.student-panel[data-state=MISSED] .student-status-icon { background: var(--page-warning-soft); color: var(--page-warning); }
.student-identity h2 { margin: 0 0 2px; font-size: clamp(1.48rem, 5.4vw, 1.85rem); letter-spacing: -.02em; }
.student-panel > p { margin: 0; }
.student-time {
  display: grid;
  grid-template-columns: minmax(0,1fr) auto;
  align-items: center;
  gap: 8px;
  padding: 11px 12px;
  border: 1px solid #eae3f2;
  border-radius: 13px;
  background: #f7f3fa;
}
.student-time dl { min-inline-size: 0; margin: 0; }
.student-time dl div { display: flex; flex-wrap: wrap; align-items: baseline; gap: 4px 10px; }
.student-time dt,.student-time small { color: var(--page-muted); font-size: .79rem; }
.student-time dd { margin: 0; font-size: 1.04rem; font-weight: 680; font-variant-numeric: tabular-nums; }
.student-location-action.primary { inline-size: 100%; min-block-size: 52px; border-radius: 14px; }
.location-hint { min-block-size: 1.5em; text-align: center; font-size: .8rem; }
button.student-location-action.cancel-position { border-color: var(--night-line); background: var(--night-tint); color: var(--night-deep); }
button.student-location-action[aria-disabled=true] { opacity: .62; cursor: default; }
.student-review-code { display: grid; gap: 9px; }
.student-review-code p { margin: 0; color: var(--page-muted); font-size: .9rem; }
.student-review-code output { padding: 10px; border-radius: 14px; background: var(--night-tint); color: var(--night-deep); text-align: center; font-size: clamp(1.5rem, 6vw, 2rem); font-weight: 700; letter-spacing: .16em; font-variant-numeric: tabular-nums; }
.student-panel .receipt-note { color: var(--page-success); font-size: .88rem; }
.location-error { font-size: .9rem; }
.location-error p { margin: 0; }
.session-recovery-link { display: inline-flex; align-items: center; gap: 6px; min-block-size: 44px; color: inherit; font-weight: 650; text-underline-offset: 3px; }
.session-recovery-link svg { inline-size: 15px; block-size: 15px; flex: none; }
.student-panel + .panel, .night-shell > .empty { max-inline-size: 39rem; }
.empty .muted { margin: 0; }
.muted, .eyebrow { color: var(--page-muted); line-height: 1.5; }
.eyebrow { margin: 0; font-size: .84rem; font-variant-numeric: tabular-nums; }
.alert { padding: 9px 12px; border-inline-start: 3px solid var(--page-danger); border-radius: 8px; background: var(--page-danger-soft); color: var(--page-danger); }
.live-status { margin: 0; color: var(--page-success); }
.live-status:not(:empty) { margin-block-end: 12px; }
.announce-only { position: absolute; inline-size: 1px; block-size: 1px; overflow: hidden; clip-path: inset(50%); }
.staff-layout { display: grid; grid-template-columns: minmax(12rem, .4fr) minmax(0, 1fr); align-items: start; gap: 12px; }
.staff-layout .panel { margin: 0; }
.overview-heading, .section-heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px 12px; margin-block-end: 10px; }
.overview-heading h2, .section-heading h2 { margin: 0; }
.section-heading .eyebrow { margin-block-start: 4px; }
.cutoff-note { display: flex; align-items: center; gap: 7px; margin: 0 0 8px; color: var(--night-deep); font-size: .85rem; }
.cutoff-note svg { inline-size: 16px; block-size: 16px; flex: none; }
.class-overview h2 { display: flex; align-items: center; gap: 7px; }
.class-overview h2 svg { color: var(--night-accent); }
.class-list, .receipts { margin: 10px 0 0; padding: 0; list-style: none; }
.class-list { display: grid; gap: 6px; }
.class-row { display: grid; gap: 3px; inline-size: 100%; padding: 9px 10px; text-align: start; }
.class-row span, .receipts small { color: var(--page-muted); font-size: .8rem; line-height: 1.4; }
.class-row .carry-over { color: var(--night-deep); font-variant-numeric: tabular-nums; }
.class-row[aria-pressed=true] { border-color: #b29ac9; }
.date-control { display: grid; grid-template-columns: minmax(0,1fr) auto; gap: 5px; }
.date-control label { grid-column: 1/-1; color: var(--page-muted); font-size: .82rem; }
.counts { display: grid; grid-template-columns: repeat(6,minmax(0,1fr)); gap: 6px; margin: 10px 0 13px; }
.counts div { padding: 8px 4px; border-radius: 12px; background: #f5f3f8; text-align: center; }
.counts div[data-count=signed] { background: var(--page-success-soft); color: var(--page-success); }
.counts div[data-count=unconfirmed] { background: var(--page-warning-soft); color: var(--page-warning); }
.counts dt { color: var(--page-muted); font-size: .78rem; }
.counts dd { margin: 3px 0 0; font-size: 1.25rem; line-height: 1; font-weight: 680; font-variant-numeric: tabular-nums; }
.receipts li { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px 10px; padding: 9px 0; border-bottom: 1px solid #eeeaf1; }
.receipts li:last-child { border-bottom: 0; }
.receipts small { display: block; overflow-wrap: anywhere; }
.member-name { flex: 1 1 7rem; min-inline-size: 0; }
.member-name strong { overflow-wrap: break-word; }
.state { display: inline-flex; flex-wrap: wrap; gap: 2px 5px; padding: 4px 8px; border-radius: 8px; background: var(--night-tint); color: var(--night-deep); font-size: .8rem; font-weight: 630; }
.state time { font-variant-numeric: tabular-nums; }
.state[data-state=SIGNED] { background: var(--page-success-soft); color: var(--page-success); }
.state[data-state=MISSED] { background: var(--page-warning-soft); color: var(--page-warning); }
.show-more { margin-block-start: 10px; }
.night-confirm-sheet {
  inline-size: min(27.5rem, calc(100% - 32px));
  max-height: 85vh;
  max-height: 85dvh;
  padding: 0;
  border: 1px solid var(--night-line);
  border-radius: 22px;
  background: var(--page-raised);
  color: var(--page-ink);
  box-shadow: 0 22px 72px rgb(35 22 52 / .19);
}
.confirmation-header { display: grid; grid-template-columns: 44px minmax(0,1fr) 44px; align-items: center; gap: 12px; padding: 20px 20px 14px; }
.confirmation-header h2 { margin: 0; font-size: 1.24rem; line-height: 1.3; text-wrap: balance; }
.confirmation-header h2:focus { outline: none; }
.sheet-close { border-color: transparent; background: #f5f3f8; }
.confirmation-body { display: grid; gap: 12px; padding: 0 20px calc(20px + env(safe-area-inset-bottom, 0px)); }
.confirmation-body .muted, .confirmation-body .alert { margin: 0; font-size: .86rem; }
.confirmation-body > button { min-block-size: 52px; border-radius: 14px; }
.confirmation-scope { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 4px 10px; min-inline-size: 0; padding: 13px 14px; border-radius: 14px; background: #f6f3f9; }
.confirmation-scope strong { min-inline-size: 0; overflow-wrap: break-word; }
.confirmation-scope span, .confirmation-location { display: flex; align-items: center; gap: 6px; color: var(--page-muted); font-size: .84rem; font-variant-numeric: tabular-nums; }
.confirmation-location { min-block-size: 24px; margin: 0; }
.confirmation-scope svg, .confirmation-location svg { inline-size: 16px; block-size: 16px; flex: none; color: var(--night-accent); }
.night-confirm-sheet :is(summary, button):active { box-shadow: none !important; }
button, input:not([type=radio]) { min-block-size: 44px; border: 1px solid var(--night-line); border-radius: 10px; background: var(--page-raised); color: inherit; font: inherit; }
button { min-inline-size: 44px; cursor: pointer; }
button.primary, button.secondary { display: inline-flex; align-items: center; justify-content: center; gap: 6px; padding: 6px 11px; }
button.primary { border-color: var(--night-deep); background: var(--night-deep); color: #fff; font-weight: 650; }
:is(button.primary, .follow-up, .confirmation-body button) svg { inline-size: 18px; block-size: 18px; flex: none; }
button:disabled, button[aria-disabled=true] { cursor: default; opacity: .62; }
:where(button,a,input,summary):focus-visible { outline: 2px solid var(--night-accent); outline-offset: 2px; }
@container night-shell (max-width: 37rem) {
  .staff-layout { grid-template-columns: minmax(0, 1fr); }
  .counts { grid-template-columns: repeat(3,minmax(0,1fr)); }
}
.staff-layout.no-rounds { grid-template-columns: 1fr; }
.staff-layout .panel { padding: 18px 20px; border-radius: 16px; }
.staff-layout .class-list { max-block-size: 30rem; overflow-y: auto; gap: 2px; margin-top: 12px; }
.staff-layout .class-row { position: relative; padding: 10px 12px; border: 0; border-radius: 8px; background: transparent; box-shadow: none; color: var(--page-ink); }
.staff-layout .class-row[aria-pressed=true] { background: #f0ebf5; color: var(--night-deep); }
.class-row strong { font-size: .95rem; line-height: 1.45; }
.class-progress, .night-roster time { font-variant-numeric: tabular-nums; }
.mobile-class-picker { display: none; }
.class-breakdown { margin: 12px 0 8px; border-block: 1px solid var(--night-line); }
.class-breakdown summary { min-height: 44px; padding: 11px 0; box-sizing: border-box; cursor: pointer; color: var(--page-muted); font-size: .85rem; }
.class-breakdown summary span { margin-inline-start: 8px; color: var(--night-deep); font-variant-numeric: tabular-nums; }
.staff-layout .filters { display: flex; flex-wrap: wrap; gap: 4px; margin: 8px 0; }
.staff-layout .filters .secondary { min-height: 44px; padding: 5px 10px; border: 0; border-radius: 8px; background: transparent; box-shadow: none; font-size: .87rem; color: var(--page-muted); }
.staff-layout .filters .secondary[aria-pressed=true] { background: var(--night-tint); color: var(--night-deep); font-weight: 650; }
.filters button span { font-size: .78rem; font-variant-numeric: tabular-nums; }
.roster-scroll { max-block-size: 62vh; overflow: auto; scrollbar-color: var(--night-line) transparent; }
.night-roster { width: 100%; border-spacing: 0; font-size: .9rem; text-align: start; }
.night-roster thead th { position: sticky; inset-block-start: 0; z-index: 1; padding: 8px 10px; background: #f7f5f9; color: var(--page-muted); white-space: nowrap; font-size: .8rem; font-weight: 540; }
.night-roster th, .night-roster td { text-align: start; }
.night-roster tbody th, .night-roster td { padding: 10px; border-block-end: 1px solid var(--night-line); vertical-align: middle; }
.night-roster tbody tr:last-child > * { border-block-end: 0; }
.night-roster .member-name { min-width: 0; font-weight: 500; overflow-wrap: anywhere; }
.night-roster .member-name strong, .night-roster small, .night-roster time { display: block; }
.night-roster .member-name strong { font-size: .93rem; font-weight: 620; }
.night-roster small, .night-roster time { margin-top: 3px; color: var(--page-muted); font-size: .78rem; line-height: 1.4; }
.night-roster .state { display: inline-flex; padding: 3px 8px; white-space: nowrap; font-size: .82rem; }
.night-roster .state[data-follow-up=CONTACTED] { color: var(--page-success); background: var(--page-success-soft); }
.night-roster .follow-up { background: transparent; box-shadow: none; font-size: .83rem; color: var(--night-deep); }
.night-roster td:last-child > span[aria-hidden] { color: var(--page-muted); }
.roster-scroll:focus-visible { outline: 2px solid var(--night-accent); outline-offset: 2px; }
@container night-shell (max-width: 37rem) {
  .staff-layout .panel { padding: 15px; }
  .staff-layout .class-list { display: none; }
  .mobile-class-picker { display: grid; gap: 5px; margin-top: 10px; color: var(--page-muted); font-size: .82rem; }
  .mobile-class-picker :deep(.select-field) { width: 100%; min-width: 0; }
  .night-roster td, .night-roster tbody th, .night-roster thead th { padding-inline: 6px; }
}
@container night-shell (min-width: 37.01rem) {
  .no-rounds .class-overview { display: grid; grid-template-columns: minmax(13rem, .65fr) minmax(0, 1.35fr); gap: 4px 28px; }
  .no-rounds .overview-heading { grid-column: 1/-1; }
  .no-rounds .class-list { margin: 0; }
  .no-rounds .date-control { align-content: start; }
}


@media (max-width: 640px) {
  .night-confirm-sheet { inset: auto 0 0; margin: 0; inline-size: 100%; max-inline-size: none; border-width: 1px 0 0; border-radius: 26px 26px 0 0; }
}
@media (hover: hover) {
  button.secondary:hover:not(:disabled), .night-icon-button:hover:not(:disabled) { background: var(--night-tint); }
}
@media (prefers-reduced-motion: no-preference) {
  .night-shell { animation: night-enter 250ms cubic-bezier(.2,0,0,1) both; }
  .student-panel[data-state=SIGNED] .student-status-icon { animation: night-enter 270ms cubic-bezier(.2,0,0,1) both; }
  @keyframes night-enter { from { opacity: .58; transform: translateY(5px); } to { opacity: 1; transform: none; } }
}
</style>
