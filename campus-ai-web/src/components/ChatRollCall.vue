<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, useId, watch } from 'vue'
import DateField from './DateField.vue'
import PartialAbsenceControl from './PartialAbsenceControl.vue'
import TeacherCheckInControl from './TeacherCheckInControl.vue'
import { readTeachingAccess, readTeachingLessonsPage, readTeachingLessonPage, recordBulkAttendance, saveRollCallPage } from '@/api/teaching'
import { ATTENDANCE_STATUSES, OFFLINE_LEAVE_LABELS, ROLL_CALL_FILTERS, ROLL_CALL_MARKS, TEACHER_ROSTER_SIZE, attendanceMarkLabel, canSelectAttendanceStatus, createTeachingResource, matchesRollCallStatus, preferredRollCallLesson, rollCallClasses, rollCallWindow, sameAttendanceMark, teachingClock, teachingDate } from '@/utils/teaching'
import { notifyTeacherCheckInChange, teacherRollCallUrl } from '@/utils/checkInLink'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import { createInstantRollCall } from '@/utils/instantRollCall'
import { bulkAttendancePreviewMessage, bulkAttendanceScopeLabel, createBulkAttendanceAttempt, loadBulkAttempt, needsBulkReadback, readBulkPreview, readBulkReceipt, storeBulkAttempt, unsavedBulkResult, useBulkReceiptRecheck, validateBulkReceipt } from '@/utils/bulkAttendance'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'

const props = defineProps({ owner:{type:String,required:true}, intent:{type:Object,required:true}, disabled:Boolean })
const emit = defineEmits(['lock','result'])
const state = reactive({ access:null, lessons:[], detail:null, loading:false, error:'' })
const writeState = reactive({})
const from = ref(props.intent.from), to = ref(props.intent.to), search = ref(props.intent.search || '')
const chooseCourse = ref(false), filter = ref('UNKNOWN'), page = ref(0), classId=ref('')
const bulk = shallowRef(null)
const bulkReceipt = shallowRef(null)
const bulkBusy = ref(false)
const bulkHeading = ref(null)
const bulkTrigger = ref(null)
const bulkStatusId = useId()
const bulkStatus = ref(null)
let bulkRequest
const pageSize = 10
const now = ref(Date.now())
let serverOffset = 0, lastRosterRead = 0, refreshingRoster = false
let checkInStatus
async function read(id, currentPage, query, signal) {
  const response = await readTeachingLessonPage(id, 'TEACHER', currentPage, query, signal, TEACHER_ROSTER_SIZE)
  if (!signal.aborted) {
    lastRosterRead = Date.now()
    const serverTime = Date.parse(response.headers?.date)
    if (Number.isFinite(serverTime)) serverOffset = serverTime - lastRosterRead
    now.value = lastRosterRead + serverOffset
  }
  return response
}
const write = (id, payload, currentPage, query, signal) => saveRollCallPage(id,payload,currentPage,query,signal,TEACHER_ROSTER_SIZE)
const resource = createTeachingResource({
  owner:() => props.owner,state,readAccess:readTeachingAccess,readLessonsPage:readTeachingLessonsPage,
  readDetailPage:(id,view,currentPage,query,signal) => read(id,currentPage,query,signal),savePage:write,
})
const awaitingMark = row => row.status === 'UNKNOWN' && !row.leaveApproved
const pending = computed(() => state.detail?.entries.filter(awaitingMark) || [])
const classes = computed(()=>rollCallClasses(state.detail?.entries||[]))
const classRoster = computed(() => (state.detail?.entries ?? []).filter(row => !classId.value || row.classId === classId.value))
const pendingInClass = computed(() => classRoster.value.filter(awaitingMark))
const deviceReviews = computed(() => pending.value.filter(row => row.deviceReviewPending).length)
const reviewsInClass = computed(() => pendingInClass.value.filter(row => row.deviceReviewPending).length)
const saving = computed(() => !!(writeState.busy||writeState.pending))
const working = computed(() => saving.value || bulkBusy.value)
const locked = computed(() => props.disabled || state.loading || working.value)
const bulkPreview = computed(() => bulk.value?.kind === 'preview' ? bulk.value : null)
const bulkUnconfirmed = computed(() => bulk.value?.kind === 'unconfirmed')
const bulkNeedsSync = computed(() => bulkReceipt.value?.needsSync === true)
const bulkBlocksMarks = computed(() => Boolean(bulkPreview.value || bulkUnconfirmed.value || bulkNeedsSync.value))
// The shared writer serializes row changes. Keep scope changes and bulk actions locked until it settles.
const marksLocked = computed(() => props.disabled || state.loading || bulkBusy.value || bulkBlocksMarks.value ||
  writeState.blocked || writeState.reconciling)
const { failed: bulkReceiptCheckFailed, retry: retryReceiptCheck } = useBulkReceiptRecheck(() => {
  const receipt = bulkReceipt.value, lesson = state.detail?.lesson
  return receipt && lesson ? { id: lesson.id, owner: props.owner, attempt: receipt.attempt,
    revision: receipt.revision, rosterRevision: lesson.revision } : null
}, () => !locked.value && !writeState.blocked && !bulkUnconfirmed.value, applyBulkReceipt)
const bulkPreviewStale = computed(() => {
  const preview = bulkPreview.value?.preview
  return Boolean(preview && ((preview.classId ?? null) !== (classId.value || null)
    || !preview.scopeFingerprint && preview.revision < state.detail?.lesson.revision))
})
const bulkClassName = computed(() => bulkAttendanceScopeLabel(classId.value, classes.value))
const bulkMessage = computed(() => {
  const current = bulk.value
  if (bulkBusy.value && current?.waiting) return '正在排队登记…'
  if (bulkBusy.value && current?.kind === 'unconfirmed') return '正在核对批量结果…'
  if (current?.kind === 'unconfirmed') return '暂未确认批量登记结果'
  if (current?.kind === 'unrecorded') return `${bulkAttendanceScopeLabel(current.classId, classes.value)} · ${current.message}`
  const receipt = bulkReceipt.value
  if (!receipt) return ''
  const scope = bulkAttendanceScopeLabel(receipt.attempt.classId, classes.value)
  const operation = receipt.undone ? '撤销' : '登记'
  if (state.detail?.lesson.revision > receipt.revision) {
    if (bulkReceiptCheckFailed.value) return `${scope} · 名单已更新，回执待核对`
    return `${scope} · 上次${operation} ${receipt.count} 人 · 名单已更新`
  }
  const message = `${scope} · 已${operation} ${receipt.count} 人${receipt.undone ? '' : '到课'}`
  return receipt.needsSync ? message + (bulkBusy.value ? ' · 正在更新名单' : ' · 名单待更新') : message
})
const windowStatus = computed(() => state.detail ? rollCallWindow(state.detail.lesson, now.value) : '')
const canMark = computed(() => state.detail?.canMark === true && windowStatus.value === 'OPEN')
const statusNote = computed(() => ({
  CANCELLED: '这节课已取消。',
  CLOSED: '已下课，点名已锁定。',
  UPCOMING: '课前 5 分钟开放点名。',
  OPEN: '正在核对点名状态。',
})[windowStatus.value])
const rollCallHref = computed(() => teacherRollCallUrl(state.detail?.lesson.id))
const reviewRosterHref = computed(() => {
  const preview = bulkPreview.value?.preview
  return preview?.deviceReviewCount > 0
    ? teacherRollCallUrl(state.detail?.lesson.id, 'review', preview.classId) : ''
})
const displayed = computed(() => classRoster.value.filter(row => matchesRollCallStatus(row.status, filter.value)))
const visible = computed(() => displayed.value.slice(page.value*pageSize,(page.value+1)*pageSize))
const pageCount = computed(() => Math.ceil(displayed.value.length/pageSize))
const writer = createInstantRollCall({
  context:() => state.detail&&state.rosterPage&&{owner:props.owner,id:state.detail.lesson.id,page:0,search:'',detail:state.detail,roster:state.rosterPage},
  state:writeState,online:() => window.navigator.onLine!==false,
  write,read,onIntent:resource.invalidateTeacherRefresh,
  apply:next=>{state.rosterPage=next;state.detail=next?.detail||null},
  settled:()=>emit('result',writeState.lastReceipt?.verifiedRead?'当前点名进度已核对。':'当前点名进度已保存。'),
})
useUnsavedChanges(() => !!writeState.pending,() => !!writeState.busy || bulkBusy.value)
watch(working,value=>emit('lock',value),{flush:'sync'})
watch([filter,classId],()=>{page.value=0})
watch([classId, () => state.detail?.lesson.revision], () => {
  if (bulkPreviewStale.value && !bulkPreview.value?.error) void prepareBulkPreview(true)
})
watch([() => state.detail?.lesson.id, () => state.detail?.lesson.finalized], ([id, finalized], [previousId, previous]) => {
  if (id === previousId && finalized !== previous) notifyTeacherCheckInChange(id)
})
watch(pageCount,value=>{page.value=Math.min(page.value,Math.max(0,value-1))})
watch(() => props.owner, () => {
  resetBulk(); writer.reset(); resource.reset(); chooseCourse.value=false
  serverOffset = 0
  lastRosterRead = 0
  checkInStatus = undefined
  now.value = Date.now()
  if(props.owner) void load()
},{immediate:true,flush:'sync'})

async function load(currentPage=0) {
  if(locked.value||!props.owner)return
  writer.reset();resetBulk()
  const role=await resource.load('TEACHER',from.value,to.value,currentPage,search.value.trim(),{requireView:true})
  if(role!=='TEACHER')return
  const eligible=state.lessons.filter(lesson=>!lesson.cancelled)
  const candidate=state.lessonPage?.total===1 ? eligible[0] :
    !props.intent.bulk&&!search.value.trim()&&from.value===to.value ? preferredRollCallLesson(eligible,Date.now()) : null
  if(candidate)await openLesson(candidate)
  else chooseCourse.value=true
}
async function openLesson(lesson) {
  if(locked.value||lesson.cancelled)return
  const owner = props.owner
  checkInStatus = undefined
  resetBulk();writer.reset();filter.value='UNKNOWN';classId.value='';page.value=0;chooseCourse.value=false
  await resource.select(lesson.id,'TEACHER')
  if (props.owner !== owner || state.detail?.lesson.id !== lesson.id) return
  if (!pending.value.length) filter.value='ALL'
  const attempt = loadBulkAttempt(owner, lesson.id)
  if (attempt) {
    bulk.value = { kind: 'unconfirmed', attempt }
    await recoverBulk()
  } else if (props.intent.bulk && canMark.value && pending.value.length) {
    const namedClass = classes.value.find(item => item.name === search.value.trim())
    if (namedClass) classId.value = namedClass.id
    await prepareBulkPreview()
  }
}
const shownStatus=row=>writeState.choices[row.studentId]||row.status
const shownPeriods=row=>Object.hasOwn(writeState.periodChoices,row.studentId)?writeState.periodChoices[row.studentId]:row.absencePeriods
function mark(row,status,absencePeriods) {
  const displayedMark = { status: shownStatus(row), absencePeriods: shownPeriods(row) }
  if (!canMark.value || marksLocked.value || row.leaveApproved || !canSelectAttendanceStatus(state.detail,status) ||
      sameAttendanceMark(displayedMark,{status,absencePeriods})) return
  if (writer.choose(row.studentId,status,absencePeriods)) bulk.value = null
}

function resetBulk() {
  bulkRequest?.abort()
  bulkRequest = null
  bulkBusy.value = false
  bulk.value = null
  bulkReceipt.value = null
}
async function runBulk(action) {
  const owner = props.owner, id = state.detail.lesson.id
  const controller = new AbortController()
  const { signal } = controller
  const current = () => !signal.aborted && props.owner === owner && state.detail?.lesson.id === id
  resource.invalidateTeacherRefresh()
  bulkRequest = controller
  bulkBusy.value = true
  try { return await action({ owner, id, signal, current }) }
  finally {
    if (bulkRequest === controller) {
      bulkRequest = null
      bulkBusy.value = false
    }
  }
}
async function prepareBulkPreview(updated = false) {
  if (!canMark.value || locked.value || writeState.blocked || bulkUnconfirmed.value || bulkNeedsSync.value) return
  const selected = classId.value || null
  const loading = { kind: 'preview', updated }
  bulk.value = loading
  await runBulk(async request => {
    try {
      const preview = await readBulkPreview(request, selected)
      if (request.current()) bulk.value = { ...loading, preview }
    } catch (failure) {
      if (request.current()) bulk.value = { ...loading, error: failure.response?.data?.message || '暂时无法读取人数' }
    }
  })
}
async function openBulkPreview(event) {
  const focused = event.currentTarget.matches(':focus-visible')
  await prepareBulkPreview()
  if (!focused) return
  await nextTick()
  if (document.activeElement === document.body) bulkHeading.value?.focus({ preventScroll: true })
}
async function cancelBulkPreview() {
  bulk.value = null
  await nextTick()
  if (document.activeElement === document.body) bulkTrigger.value?.focus({ preventScroll: true })
}
async function syncBulkRoster(request, receipt) {
  if (await resource.refreshSelectedRoster('TEACHER', request.current, receipt.revision) && request.current()) {
    bulkReceipt.value = { ...receipt, needsSync: false }
  }
}
async function applyBulkReceipt(request, attempt, data, { background = false } = {}) {
  const { revision, undone } = validateBulkReceipt(data, attempt)
  const settled = { ...attempt, saved: true, undo: undone }
  storeBulkAttempt(request.owner, request.id, settled)
  const receipt = { attempt: settled, count: data.count, undone, revision, needsSync: state.detail.lesson.revision < revision }
  bulkReceipt.value = receipt
  if (!background) bulk.value = null
  if (receipt.needsSync) await syncBulkRoster(request, receipt)
}

function checkBulkReceipt() {
  bulkStatus.value?.focus({ preventScroll: true })
  retryReceiptCheck()
}
async function verifyBulkReceipt(request, attempt) {
  try {
    const data = await readBulkReceipt(request, attempt)
    if (!request.current()) return false
    if (data === null) return true
    await applyBulkReceipt(request, attempt, data)
  } catch (failure) {
    if (!request.current()) return false
    const status = failure.response?.status
    if (status === 404) return true
    if (status === 410) {
      storeBulkAttempt(request.owner, request.id, null)
      bulkReceipt.value = null
      bulk.value = { kind: 'unrecorded', classId: attempt.classId, message: unsavedBulkResult(attempt) }
      await resource.refreshSelectedRoster('TEACHER', request.current)
    }
  }
  return false
}
async function submitBulk(request, attempt) {
  try {
    const { revision, classId, count, requestId, scopeFingerprint } = attempt
    const { data } = await recordBulkAttendance(request.id, { revision, classId, count, requestId, scopeFingerprint }, request.signal, {
      onWait: () => { if (request.current()) bulk.value = { kind: 'unconfirmed', attempt, waiting: true } },
    })
    if (request.current()) await applyBulkReceipt(request, attempt, data)
  } catch (failure) {
    if (!request.current()) return
    if (needsBulkReadback(failure)) {
      bulk.value = { kind: 'unconfirmed', attempt }
      await verifyBulkReceipt(request, attempt)
      return
    }
    storeBulkAttempt(request.owner, request.id, bulkReceipt.value?.attempt ?? null)
    bulk.value = { kind: 'error', error: failure.response?.data?.message || '批量登记未受理' }
    return failure.response?.status === 409
  }
}
async function markRemaining(event) {
  const preview = bulkPreview.value?.preview
  if (!canMark.value || locked.value || !preview?.count || bulkPreviewStale.value) return
  const attempt = createBulkAttendanceAttempt(preview)
  const restoreFocus = event.currentTarget.matches(':focus-visible')
  const principal = props.owner
  const lessonId = state.detail.lesson.id
  bulk.value = { kind: 'unconfirmed', attempt }
  const updated = await runBulk(request => {
    storeBulkAttempt(request.owner, request.id, attempt)
    return submitBulk(request, attempt)
  })
  if (updated) await prepareBulkPreview(true)
  if (restoreFocus) {
    await nextTick()
    if (props.owner === principal && state.detail?.lesson.id === lessonId && document.activeElement === document.body) {
      (bulkHeading.value || bulkStatus.value)?.focus({ preventScroll: true })
    }
  }
}
async function recoverBulk(retry = false, event) {
  if (locked.value) return
  const focused = event?.currentTarget?.matches(':focus-visible')
  const principal = props.owner
  const lessonId = state.detail?.lesson.id
  const current = bulk.value
  const receipt = bulkReceipt.value
  if (receipt?.needsSync) {
    await runBulk(request => syncBulkRoster(request, receipt))
  } else if (current?.kind === 'unconfirmed') {
    const { attempt } = current
    const updated = await runBulk(async request => {
      const missing = await verifyBulkReceipt(request, attempt)
      if (missing && retry && request.current() && canMark.value && !attempt.saved && !attempt.undo) {
        return submitBulk(request, attempt)
      }
    })
    if (updated) await prepareBulkPreview(true)
  }
  if (focused) {
    await nextTick()
    if (props.owner === principal && state.detail?.lesson.id === lessonId && document.activeElement === document.body) {
      bulkStatus.value?.focus({ preventScroll: true })
    }
  }
}
function refresh() {
  if(locked.value)return
  if(state.detail)void openLesson(state.detail.lesson)
  else void load()
}
function reloadAfterFailure() {
  writer.reset()
  refresh()
}
const rosterIdle = () => !locked.value && !writeState.blocked && !chooseCourse.value
function acceptCheckInStatus(status) {
  if (state.detail?.lesson.id !== status.lessonId) return
  checkInStatus = status
  void refreshVisibleRoster()
}
async function refreshVisibleRoster() {
  const local = Date.now()
  now.value = local + serverOffset
  const detail = state.detail
  if (!detail || !rosterIdle() || refreshingRoster || document.visibilityState !== 'visible') return
  const open = windowStatus.value === 'OPEN'
  const crossedBoundary = detail.canMark !== open
    || (open && !detail.canRecordAbsence && now.value >= Date.parse(detail.lesson.startsAt))
  const observed = checkInStatus?.lessonId === detail.lesson.id ? checkInStatus : null
  const revision = observed?.revision ?? detail.lesson.revision
  const checkInChanged = observed && (revision > detail.lesson.revision || revision === detail.lesson.revision
    && (observed.onTime !== detail.lesson.counts.onTime || observed.unknown !== detail.lesson.counts.unknown
      || (observed.deviceReviewCount ?? 0) !== deviceReviews.value))
  if ((!open && !crossedBoundary) || local - lastRosterRead < (crossedBoundary || checkInChanged ? 4000 : 30000)) return
  lastRosterRead = local
  refreshingRoster = true
  try { await resource.refreshSelectedRoster('TEACHER', rosterIdle, revision) }
  finally { refreshingRoster = false }
}
const clock = createForegroundPoll({ interval: 1000, jitter: 0, run: refreshVisibleRoster })
function returnFromCheckIn(event) {
  if (!event.persisted) return
  lastRosterRead = 0
  void refreshVisibleRoster()
}
onMounted(() => {
  clock.start()
  window.addEventListener('pageshow', returnFromCheckIn)
})
onBeforeUnmount(() => {
  clock.stop()
  window.removeEventListener('pageshow', returnFromCheckIn)
  resetBulk(); writer.dispose(); resource.reset(); emit('lock', false)
})
</script>

<template>
  <section class="chat-roll-call" aria-label="在对话中点名" :aria-busy="state.loading||writeState.busy">
    <header>
      <div>
        <h3>{{ state.detail?.lesson.course || '任课点名' }}</h3>
        <p v-if="state.detail">{{ teachingDate(state.detail.lesson.startsAt) }} {{ teachingClock(state.detail.lesson.startsAt) }} · {{ state.detail.lesson.className }}<template v-if="state.detail.plannedPeriods"> · {{state.detail.plannedPeriods}} 课时</template></p>
      </div>
      <button v-if="state.access?.views.includes('TEACHER')" type="button" :disabled="locked" @click="chooseCourse=!chooseCourse">{{ chooseCourse?'收起':'换课' }}</button>
    </header>
    <form v-if="chooseCourse" class="roll-call-course" @submit.prevent="load()">
      <label>从<DateField v-model="from" label="点名开始日期" :disabled="locked" required /></label>
      <label>至<DateField v-model="to" label="点名结束日期" :disabled="locked" required /></label>
      <label>课程或班级<input v-model="search" maxlength="100" :disabled="locked" /></label>
      <button :disabled="locked">找课程</button>
    </form>
    <template v-if="chooseCourse && state.lessons.length">
      <ul class="course-results">
        <li v-for="lesson in state.lessons" :key="lesson.id">
          <button type="button" :disabled="locked||lesson.cancelled" @click="openLesson(lesson)">
            <strong>{{ lesson.course }}</strong><small>{{ teachingDate(lesson.startsAt) }} {{ teachingClock(lesson.startsAt) }} · {{ lesson.className }}</small>
          </button>
        </li>
      </ul>
      <nav v-if="state.lessonPage?.totalPages>1" aria-label="课程分页">
        <button :disabled="locked||!state.lessonPage.page" @click="load(state.lessonPage.page-1)">上一页</button>
        <span>{{ state.lessonPage.page+1 }} / {{ state.lessonPage.totalPages }}</span>
        <button :disabled="locked||state.lessonPage.page+1>=state.lessonPage.totalPages" @click="load(state.lessonPage.page+1)">下一页</button>
      </nav>
    </template>
    <p v-if="state.loading" role="status">正在读取名单…</p>
    <p v-if="state.error || writeState.error" class="roll-call-error" role="alert">{{ state.error || writeState.error }}</p>
    <p v-if="bulk?.kind==='error'" class="roll-call-error" role="alert">{{ bulk.error }}</p>
    <nav v-if="writeState.blocked && writeState.pending" aria-label="核对保存结果">
      <button type="button" :disabled="disabled||writeState.busy" @click="writer.retry()">核对后重试</button>
      <button type="button" :disabled="disabled||writeState.busy" @click="reloadAfterFailure">放弃未确认选择并重读</button>
    </nav>
    <p v-if="state.access&&!state.access.views.includes('TEACHER')">当前账号还没有任课点名权限。<RouterLink to="/account#teaching-identity">查看教师身份</RouterLink></p>
    <p v-else-if="state.lessonPage?.total===0&&!state.loading">这段时间没找到符合条件的任课课程。</p>
    <template v-if="state.detail&&!chooseCourse">
      <p v-if="!canMark" role="status">{{ statusNote }} <button type="button" :disabled="locked" @click="refresh">刷新名单</button></p>
      <TeacherCheckInControl v-else :owner="owner" :lesson-id="state.detail.lesson.id"
        :review-disabled="locked || bulkBlocksMarks || writeState.blocked" @status="acceptCheckInStatus" />
      <label v-if="classes.length>1" class="chat-class-filter">班级 <SelectField v-model="classId" aria-label="点名班级" :disabled="locked||bulkUnconfirmed"><option value="">全部班级</option><option v-for="item in classes" :key="item.id" :value="item.id">{{item.name}}</option></SelectField></label>
      <div class="roll-call-actions">
        <div :id="bulkStatusId" ref="bulkStatus" class="roster-status" role="status" aria-atomic="true" tabindex="-1">
          <p class="roster-scope-summary">
            <span><template v-if="classes.length>1">{{ bulkClassName }} · </template>已登记 <strong>{{ classRoster.length - pendingInClass.length }} / {{ classRoster.length }}</strong> 人</span>
            <small v-if="reviewsInClass">{{ reviewsInClass }} 人待设备核验</small>
          </p>
          <p v-if="writeState.reconciling">正在核对名单…</p>
          <p v-else-if="writeState.blocked">待核对 {{ writeState.pending }} 人</p>
          <p v-else-if="saving">正在保存 {{ writeState.pending }} 人的点名结果…</p>
          <p v-else-if="bulkMessage">{{ bulkMessage }}</p>
          <p v-else-if="writeState.lastReceipt?.verifiedRead">保存结果已核对</p>
        </div>
        <button v-if="canMark&&pendingInClass.length&&!bulkBlocksMarks&&!writeState.blocked" ref="bulkTrigger"
          type="button" :disabled="locked" :aria-describedby="bulkStatusId" @click="openBulkPreview">批量登记到课</button>
        <button v-if="bulkUnconfirmed||bulkNeedsSync" type="button" :disabled="locked" :aria-describedby="bulkStatusId" @click="recoverBulk(true,$event)">
          {{ bulkNeedsSync ? '更新名单' : canMark && !bulk.attempt?.saved && !bulk.attempt?.undo ? '核对并重试' : '核对回执' }}
        </button>
        <button v-else-if="bulkReceiptCheckFailed" type="button" :disabled="locked" :aria-describedby="bulkStatusId" @click="checkBulkReceipt">核对批量回执</button>
      </div>
      <div v-if="canMark && bulkPreview" class="bulk-review">
        <p ref="bulkHeading" tabindex="-1" role="status" aria-atomic="true" :aria-busy="bulkBusy">
          <template v-if="bulkPreview.error">{{ bulkPreview.error }}</template>
          <template v-else-if="bulkPreviewStale">名单已更新，请核对人数</template>
          <template v-else-if="bulkPreview.preview">
            {{ bulkPreview.updated ? '名单已更新，请重新确认。' : '' }}{{ reviewRosterHref && !bulkPreview.preview.count
              ? '当前没有可批量登记的学生' : bulkAttendancePreviewMessage(bulkClassName, bulkPreview.preview.count, 0) }}
          </template>
          <template v-else>正在核对人数…</template>
        </p>
        <a v-if="reviewRosterHref && !locked && !bulkPreview.error && !bulkPreviewStale"
          class="chat-roll-link chat-review-roster" :href="reviewRosterHref">
          查看 {{ bulkPreview.preview.deviceReviewCount }} 人待核验名单
        </a>
        <button v-if="bulkPreview.error || bulkPreviewStale" type="button" :disabled="locked" @click="prepareBulkPreview(true)">更新人数</button>
        <button v-else-if="bulkPreview.preview?.count" type="button" :disabled="locked" class="primary" @click="markRemaining">
          登记 {{ bulkPreview.preview.count }} 人到课
        </button>
        <button type="button" :disabled="locked" @click="cancelBulkPreview">取消</button>
      </div>
      <nav aria-label="名单筛选" class="roster-filters">
        <button v-for="(label,value) in ROLL_CALL_FILTERS" :key="value" type="button" :aria-pressed="filter===value" @click="filter=value">{{ label }}</button>
      </nav>
      <p v-if="!displayed.length">{{ filter === 'ABSENT' ? '暂无旷课记录。' : '这个状态下没有学生。' }}</p>
      <ul class="chat-roster">
        <li v-for="row in visible" :key="row.studentId" :class="{ 'approved-leave':row.leaveApproved }">
          <div>
            <strong>{{ row.name }}</strong>
            <small>{{ row.studentNumber }}<template v-if="classes.length>1&&!classId"> · {{ row.className }}</template> · {{ row.leaveApproved ? '请假已获批' : attendanceMarkLabel(shownStatus(row), shownPeriods(row), state.detail.plannedPeriods) }}<template v-if="writeState.choices[row.studentId]"> · {{ writeState.blocked || writeState.reconciling ? '待核对' : '待保存' }}</template><template v-else-if="row.currentCheckIn"> · 本人签到</template><template v-else-if="row.deviceReviewPending"> · 待设备核验</template><template v-else-if="row.offlineLeaveState"> · {{ OFFLINE_LEAVE_LABELS[row.offlineLeaveState] }}</template></small>
          </div>
          <div v-if="!row.leaveApproved && canMark" class="mark-options">
            <button v-for="status in ROLL_CALL_MARKS" :key="status" type="button" :aria-pressed="shownStatus(row)===status&&(status!=='ABSENT'||shownPeriods(row)==null)"
              :aria-label="row.name+ATTENDANCE_STATUSES[status]" :disabled="marksLocked||!canSelectAttendanceStatus(state.detail,status)" @click="mark(row,status)">
              {{ ATTENDANCE_STATUSES[status] }}
            </button>
            <PartialAbsenceControl v-if="state.detail.plannedPeriods>1&&state.detail.canRecordAbsence" :name="row.name" :planned="state.detail.plannedPeriods" :selected="shownPeriods(row)" :disabled="marksLocked" @mark="mark(row,'ABSENT',$event)" />
          </div>
        </li>
      </ul>
      <nav v-if="pageCount>1" aria-label="名单分页">
        <button :disabled="locked||page===0" @click="page--">上一页</button><span>{{ page+1 }} / {{ pageCount }}</span>
        <button :disabled="locked||page+1>=pageCount" @click="page++">下一页</button>
      </nav>
      <footer>
        <a v-if="bulkMessage&&!locked" class="chat-roll-link" :href="rollCallHref">打开点名页</a>
        <button v-if="canMark&&!bulkUnconfirmed&&!bulkNeedsSync" type="button" :disabled="locked" @click="refresh">刷新名单</button>
      </footer>
    </template>
  </section>
</template>

<style scoped>
.chat-roll-call{min-width:0;color:var(--page-ink);font-size:14px;line-height:1.6}
header,footer,nav{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:8px}
header h3{margin:0;font-size:19px;font-weight:650;overflow-wrap:anywhere}
p{margin:7px 0} header p,small,footer{color:var(--assistant-muted,#4e655f)}
button{min-height:44px;padding:8px 12px;border:1px solid var(--page-control-line);border-radius:10px;background:var(--page-raised);color:inherit;font:inherit;cursor:pointer}
button:disabled{opacity:.55;cursor:default}button:focus-visible,input:focus-visible{outline:2px solid var(--page-accent);outline-offset:2px}
button.primary,button[aria-pressed=true]{color:var(--page-on-accent);background:var(--page-accent);border-color:var(--page-deep)}
button.primary{background-image:linear-gradient(165deg,var(--page-accent),var(--page-deep));box-shadow:var(--page-shadow-action)}
.chat-roll-link{display:inline-flex;align-items:center;gap:7px;width:fit-content;min-height:44px;padding:7px 12px;border-radius:10px;background:var(--page-soft);color:var(--page-deep);font-weight:650;text-decoration:none}
.chat-roll-link:hover,.chat-roll-link:focus-visible{background:var(--page-recess)}
.chat-roll-link:focus-visible{outline:2px solid var(--page-accent);outline-offset:2px}
.roll-call-course{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));align-items:end;gap:8px;margin:12px 0}
label{display:grid;gap:4px;min-width:0}input{box-sizing:border-box;width:100%;min-height:44px;padding:8px;border:1px solid var(--page-control-line);border-radius:10px;font:inherit;font-size:16px}
.roster-filters{justify-content:flex-start;margin:12px 0}
ul{list-style:none;margin:0;padding:0}.chat-roster li{border-block-start:1px solid var(--page-line);padding:11px 0}
.chat-roster li.approved-leave{color:var(--page-plum);background:var(--page-plum-soft);padding-inline:10px;border-radius:10px}
.chat-roster small,.course-results small{display:block;overflow-wrap:anywhere}
.course-results button{width:100%;text-align:start;margin-block:3px}.mark-options{display:flex;flex-wrap:wrap;gap:4px;margin-top:7px}
.mark-options button{padding-inline:8px}.bulk-review{background:var(--page-recess);border-radius:12px;padding:10px 12px;margin-block:10px}
.chat-class-filter{display:flex;align-items:center;gap:8px;margin:10px 0;max-width:360px}.chat-class-filter .select-field{min-width:0;flex:1}
.roll-call-actions{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:.4rem .75rem;margin-block:.55rem}
.roster-status{min-width:0;overflow-wrap:anywhere;color:var(--assistant-muted,#4e655f)}
.roster-status p{margin:0}
.roster-scope-summary{display:flex;flex-wrap:wrap;align-items:baseline;gap:0 .65rem}
.roster-scope-summary small{white-space:nowrap}
.roster-status strong{color:var(--page-ink);font-variant-numeric:tabular-nums}
.roster-status small,.roster-status p+p{font-size:.8125rem}
.bulk-review button+button{margin-inline-start:6px}.roll-call-error{color:var(--page-danger)}
.bulk-review .chat-review-roster { display: inline-flex; align-items: center; min-block-size: 44px; margin-inline-end: .75rem; }
footer{justify-content:flex-start;margin-top:8px;font-size:13px}
</style>
