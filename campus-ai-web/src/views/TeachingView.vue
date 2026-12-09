<script setup>
import {sourceText} from '@/utils/attendanceAnalytics'
import TeachingSelectionPanel from '@/components/TeachingSelectionPanel.vue'
import StudentLeaveAssistant from '@/components/StudentLeaveAssistant.vue'
import DateField from '@/components/DateField.vue'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, shallowRef, useId, watch } from 'vue'
import { useAuthStore } from '@/stores/auth'
import { useCourseScheduleStore } from '@/stores/courseSchedule'
import { useScopedConfirmation } from '@/utils/useScopedConfirmation'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'
import { addDays, chinaDate } from '@/utils/timetable'
import { checkInLessonId, classCheckInUrl, notifyTeacherCheckInChange, rollCallRosterAnchor, rollCallRosterFilter } from '@/utils/checkInLink'
import { ArrowRight, CircleCheck, Filter, FullScreen, Moon } from '@element-plus/icons-vue'
import {
  TEACHING_VIEWS,
  TEACHER_PERIODS,
  TEACHER_ROSTER_SIZE,
  ATTENDANCE_STATUSES,
  OFFLINE_LEAVE_LABELS,
  ROLL_CALL_FILTERS,
  ROLL_CALL_MARKS,
  matchesRollCallStatus,
  canSelectAttendanceStatus,
  rollCallClasses,
  attendanceMarkLabel,
  attendanceSummary,
  rollCallProgress,
  createTeachingResource,
  teachingClock,
  teachingDate,
  preferredRollCallLesson,
} from '@/utils/teaching'
import {
  readTeachingAccess,
  readTeachingLessonsPage,
  readTeachingTeacherDay,
  readTeachingLessonPage,
  saveRollCallPage,
  readTeachingNotices,
  recordBulkAttendance,
  undoBulkAttendance,
} from '@/api/teaching'
import { readStudentAcademicRecords } from '@/api/academicRecords'
import StudentAcademicSyncDialog from '@/components/StudentAcademicSyncDialog.vue'
import StudentExamsPanel from '@/components/StudentExamsPanel.vue'
import StudentGradesPanel from '@/components/StudentGradesPanel.vue'
import AdminTeachingPanel from '@/components/AdminTeachingPanel.vue'
import TeachingAuditPanel from '@/components/TeachingAuditPanel.vue'
import TeachingGovernancePanel from '@/components/TeachingGovernancePanel.vue'
import AttendanceRegisterPanel from '@/components/AttendanceRegisterPanel.vue'
import { absenceWarningAnchor } from '@/utils/absenceThresholds'
import AttendanceAbsencePanel from '@/components/AttendanceAbsencePanel.vue'
import PartialAbsenceControl from '@/components/PartialAbsenceControl.vue'
import TeachingAnalyticsPanel from '@/components/TeachingAnalyticsPanel.vue'
import AttendanceThresholdPanel from '@/components/AttendanceThresholdPanel.vue'
import AttendanceCockpit from '@/components/AttendanceCockpit.vue'
import AttendanceCorrectionsPanel from '@/components/AttendanceCorrectionsPanel.vue'
import OfflineLeaveReviewDialog from '@/components/OfflineLeaveReviewDialog.vue'
import AttendanceAttentionPanel from '@/components/AttendanceAttentionPanel.vue'
import TeachingRequestsPanel from '@/components/TeachingRequestsPanel.vue'
import ScheduleExportPanel from '@/components/ScheduleExportPanel.vue'
import TeachingChangeNotices from '@/components/TeachingChangeNotices.vue'
import TeacherCheckInControl from '@/components/TeacherCheckInControl.vue'
import CheckInDeviceReviews from '@/components/CheckInDeviceReviews.vue'
import { userSessionGeneration } from '@/api/http'
import { onBeforeRouteUpdate,useRoute,useRouter } from 'vue-router'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import {teachingWorkflowRoute,focusWorkflowElement} from '@/utils/teachingWorkflows'
import {captureAuditFocusIntent} from '@/utils/teachingAdministrativeAudit'
import {onTimePageCandidates,detachManualPageMark} from '@/utils/rollCallPageDraft'
import {createInstantRollCall} from '@/utils/instantRollCall'
import { bulkAttendanceImpact, bulkAttendancePreviewMessage, bulkAttendanceScopeLabel, createBulkAttendanceAttempt, loadBulkAttempt, needsBulkReadback, readBulkPreview, readBulkReceipt, storeBulkAttempt, unsavedBulkResult, useBulkReceiptRecheck, validateBulkReceipt } from '@/utils/bulkAttendance'
import '@/styles/attendance-studio.css'
import '@/styles/attendance-record-layout.css'
import '@/styles/teaching-confirmation.css'
import '@/styles/attendance-sheet-motion.css'
import '@/styles/apple-attendance.css'
import { calendarBackDestination } from '@/utils/calendarReturnContext'
import AttendanceAnswerEvidence from '@/components/AttendanceAnswerEvidence.vue'
import {askAttendance} from '@/api/attendanceAnswer'
import {resolveAttendanceQuery,attendanceHandoffRequest,matchesAttendanceHandoff,attendanceHandoffScope,attendanceHandoffHeading} from '@/utils/attendanceAnswerHandoff'
import {attendanceHourReport,attendanceCourseHoursText,attendanceStudentHoursText} from '@/utils/attendanceHourReport'
import {leaveTypeLabel} from '@/utils/leaveTypes'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const calendarBack = computed(() => calendarBackDestination(route.query))
const workflow=computed(()=>teachingWorkflowRoute(route.query))
const rollCallRequested=computed(()=>workflow.value?.tool==='roll-call')
const requestsRequested=computed(()=>workflow.value?.tool==='requests')
const recordsRequested=computed(()=>workflow.value?.tool==='records')
const resolveStudentSection = () => {
  const tool = workflow.value?.tool
  if (tool === 'exams') return 'exams'
  if (tool === 'grades') return 'grades'
  if (tool === 'leave' || tool === 'requests') return 'leave'
  return 'records'
}
const studentSection = ref(resolveStudentSection())
const studentLeaveTab = ref(requestsRequested.value ? 'requests' : 'apply')
const studentActions = { records:'考勤记录', exams:'考试安排', grades:'我的成绩', leave:'请假申请' }
const academic = reactive({ data: null, loading: false, error: '', banner: '', warning: false })
const academicSyncOpen = ref(false)
let academicController = null
let academicGeneration = 0
const studentLeaveQuery = {from:chinaDate(),to:chinaDate()}
const workflowElement=ref()
const scheduleFiles=ref()
const lessonList = ref()
const coursePickerOpen = ref(false)
const coursePickerButton = ref(null)
const coursePickerId = useId()
function showCourseRecords() {
  lessonList.value?.focus({ preventScroll: true })
  lessonList.value?.scrollIntoView({ block: 'start', behavior: 'instant' })
}
const changeNotices=ref()
const semesterThresholdPanel = ref()
const owner = computed(() =>
  auth.user ? `${auth.user.id}:${auth.user.schoolId}:${userSessionGeneration.value}` : '',
)
const answerRequested=computed(()=>Object.hasOwn(route.query,'answer'))
const answerHandoff=reactive({entry:null,result:null,busy:false,error:'',expired:false})
const answerScope=computed(()=>answerHandoff.entry?attendanceHandoffScope(answerHandoff.entry):'')
const answerMetrics=[['on_time','按时'],['absent','旷课'],['late','迟到'],['early_leave','早退'],['excused','请假'],['unmarked','未点名']]
const answerRows=computed(()=>answerHandoff.result?.facts?.rows||[])
const answerReportRows=computed(()=>answerHandoff.result?.facts?.report?.items||answerHandoff.result?.facts?.warning?.courses||[])
const answerHourReport=computed(()=>attendanceHourReport(answerHandoff.result?.facts,answerHandoff.result?.query))
const answerHourRows=computed(()=>answerHandoff.result?.facts?.hourRecords?.items||[])
const answerAbsenceRows=computed(()=>answerHandoff.result?.facts?.absenceRecords?.items||[])
const requestStateLabel=value=>({PENDING:'待审批',APPROVED:'已获批',REJECTED:'已驳回',CANCELLED:'已撤销'}[value]||value)
let answerController,answerDisposed=false
function stopAnswerHandoff(){answerController?.abort();answerController=undefined;answerHandoff.busy=false}
async function loadAnswerHandoff(){
  stopAnswerHandoff();answerHandoff.result=null;answerHandoff.error='';answerHandoff.expired=false
  answerHandoff.entry=resolveAttendanceQuery(route.query.answer,owner.value)
  if(!answerRequested.value)return
  if(!answerHandoff.entry){answerHandoff.expired=true;answerHandoff.error='这次查询已失效。回到助手重新查询，再打开明细。';return}
  const entry=answerHandoff.entry,principal=owner.value,id=route.query.answer,run=new AbortController()
  answerController=run;answerHandoff.busy=true
  const current=()=>!answerDisposed&&answerController===run&&!run.signal.aborted&&owner.value===principal&&route.query.answer===id
  try{
    const result=await askAttendance(attendanceHandoffRequest(entry),run.signal)
    if(!current())return
    if(!matchesAttendanceHandoff(entry,result))throw new Error('查询条件或可见范围已变化，请回助手重新查询。')
    answerHandoff.result=result
  }catch(error){
    if(!current())return
    answerHandoff.result=null
    answerHandoff.error=error.response?.data?.message||error.message||'明细暂时没读到，请重试。'
  }finally{if(current())stopAnswerHandoff()}
}
watch([owner,()=>route.query.answer],()=>{void loadAnswerHandoff()},{immediate:true,flush:'sync'})
watch(answerRequested,(requested,previous)=>{if(previous&&!requested)void loadInitial()},{flush:'post'})
onBeforeUnmount(()=>{answerDisposed=true;stopAnswerHandoff();answerHandoff.entry=null;answerHandoff.result=null})
const state = reactive({
  access: null,
  lessons: [],
  detail: null,
  loading: false,
  saving: false,
  error: '',
})
const readDeskRoster = (id, role, page, query, signal) =>
  readTeachingLessonPage(id, role, page, query, signal, role==='TEACHER'?TEACHER_ROSTER_SIZE:50)
const writeDeskRoster = (id, payload, page, query, signal) =>
  saveRollCallPage(id, payload, page, query, signal, TEACHER_ROSTER_SIZE)
const resource = createTeachingResource({
  owner: () => owner.value,
  state,
  readAccess: readTeachingAccess,
  readLessonsPage: readTeachingLessonsPage,
  readTeacherDay: readTeachingTeacherDay,
  readDetailPage: readDeskRoster,
  savePage: writeDeskRoster,
})
// A route expresses intent, not permission: createTeachingResource still checks
// the returned access list before selecting or reading this perspective.
const view = ref(typeof route.query.view === 'string' && Object.hasOwn(TEACHING_VIEWS, route.query.view) ? route.query.view : ''),
  from = ref(!workflow.value?.error&&workflow.value?.from||chinaDate()),
  to = ref(!workflow.value?.error&&workflow.value?.to||addDays(chinaDate(), 6)),
  search = ref('')
const teacherPeriod=ref('TODAY')
const marks = reactive({}),
  draftPeriods = reactive({}),
  reason = ref(''),
  savedNotice = ref(''),
  notices = ref([]),
  noticeError = ref('')
const detailHeading = ref()
const panelBusy=ref(false),panelDirty=ref(false),requestBusy=ref(false),requestDirty=ref(false),attentionRefresh=ref(0)
const correctionBusy=computed(()=>panelBusy.value||requestBusy.value),correctionDirty=computed(()=>panelDirty.value||requestDirty.value)
const pageFillUndo=ref(null),pageFillAction=ref()
const bulkStage = ref('')
const bulkResult = ref(null)
const bulkPending = computed(() => Boolean(bulkStage.value))
const bulkRetryButton = ref(null)
const receiptRegion = ref(null)
const bulkUndoButton = ref(null)
const bulkDialog = ref(null)
const bulkDialogId = useId()
const bulkConfirmation = shallowRef(null)
const bulkDialogConfirmButton = ref(null)
const bulkDialogCancelButton = ref(null)
const bulkPreviewRefreshButton = ref(null)
const observedCheckInRevision = ref(0)
let bulkRequest, settleBulkDialog, acceptedBulkPreview
const instantState=reactive({})
const instantOptions=ROLL_CALL_MARKS.map(value => ({value,label:ATTENDANCE_STATUSES[value]}))
const offlineReview = shallowRef(null), offlineReviewBusy = ref(false)
const rosterSearch=ref(''),registerPanel=ref(null),registerInitialFilter=ref(null)
const absencePanel=ref(null),absenceScope=ref(null),absenceKey=ref(0)
let absenceOpener
watch(()=>[owner.value,view.value],()=>{absenceScope.value=null;absenceOpener=null;registerInitialFilter.value=null},{flush:'sync'})
watch(recordsRequested,requested=>{if(!requested)registerInitialFilter.value=null})
function openAnalyticsRoster(payload){
  if(busy.value||dirty.value||correctionDirty.value)return
  registerInitialFilter.value={...payload,key:Date.now()}
  void router.push({path:'/zhongde-attendance',query:{view:view.value,tool:'records'}})
}
async function openAbsenceFilter(event,courseId='',classId='',thresholdScope=null){
  if(busy.value||dirty.value||correctionDirty.value)return
  absenceOpener=event.currentTarget
  absenceScope.value={courseId,classId,...thresholdScope};absenceKey.value++
  await nextTick()
  absencePanel.value?.focus()
}
function openThresholdDetails(event,semester,minimumHours){
  return openAbsenceFilter(event,'','',{semester,minimumHours})
}
async function closeAbsenceFilter(){
  absenceScope.value=null
  await nextTick()
  absenceOpener?.focus()
}
const deskFilter=ref('UNKNOWN'), deskPage=ref(0), rosterSearchOpen=ref(false)
const selectedDeskClass = shallowRef(null)
const rosterSearchInput = ref(null)
const rosterSearchButton = ref(null)
const rosterToolbar = ref(null)
const rosterList = ref(null)
const rosterWorkflow = ref(null)
const rollCallActions = ref(null)
const deskPageSize=40
const rosterClasses=computed(()=>rollCallClasses(state.detail?.entries||[]))
const deskClass = computed({
  get: () => selectedDeskClass.value?.id ?? '',
  set: classId => {
    if (!classId) {
      selectedDeskClass.value = null
      return
    }
    const selected = rosterClasses.value.find(item => item.id === classId)
    if (selected) selectedDeskClass.value = selected
  },
})
const removedDeskClass = computed(() => Boolean(deskClass.value
  && !rosterClasses.value.some(item => item.id === deskClass.value)))
const showDeskClass = computed(() => rosterClasses.value.length > 1 || Boolean(deskClass.value))
const classRoster=computed(()=> (state.detail?.entries||[]).filter(entry=>!deskClass.value||entry.classId===deskClass.value))
const rosterQuery=computed(()=>rosterSearch.value.trim().toLocaleLowerCase())
const rosterSearchFilter=ref('ALL')
const activeDeskFilter=computed({
  get:()=>rosterQuery.value?rosterSearchFilter.value:deskFilter.value,
  set:value=>{if(rosterQuery.value)rosterSearchFilter.value=value;else deskFilter.value=value},
})
watch(rosterQuery,query=>{if(!query)rosterSearchFilter.value='ALL'},{flush:'sync'})
const rosterMatches=computed(()=>{
  const query=rosterQuery.value
  return query?classRoster.value.filter(entry=>entry.name.toLocaleLowerCase().includes(query)
    ||entry.studentNumber.toLocaleLowerCase().includes(query)):classRoster.value
})
const pendingDeviceReviewCount = computed(() => rosterMatches.value.filter(entry => entry.deviceReviewPending).length)
const filteredRoster=computed(()=>view.value==='TEACHER'
  ?rosterMatches.value.filter(entry => activeDeskFilter.value === 'DEVICE_REVIEW'
    ? entry.deviceReviewPending === true : matchesRollCallStatus(entry.status, activeDeskFilter.value))
  :state.detail?.entries||[])
const deskPages=computed(()=>Math.ceil(filteredRoster.value.length/deskPageSize))
const currentDeskPage=computed(()=>Math.min(deskPage.value,Math.max(0,deskPages.value-1)))
const visibleRoster=computed(()=>view.value==='TEACHER'
  ?filteredRoster.value.slice(currentDeskPage.value*deskPageSize,(currentDeskPage.value+1)*deskPageSize)
  :filteredRoster.value)
function revealRosterFocus(control) {
  const footer = rollCallActions.value
  if (!footer || !rosterWorkflow.value?.contains(control) || footer.contains(control) || !control.matches(':focus-visible')) return
  // Wait for the browser's focus scroll before checking the sticky footer.
  requestAnimationFrame(() => {
    if (document.activeElement !== control || rollCallActions.value !== footer) return
    const target = control.getBoundingClientRect()
    const overlay = footer.getBoundingClientRect()
    if (target.bottom + 4 > overlay.top && target.top < overlay.bottom
      && target.right > overlay.left && target.left < overlay.right) {
      control.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' })
    }
  })
}
watch(rollCallActions, (footer, _, onCleanup) => {
  if (!footer) return
  const observer = new ResizeObserver(() => revealRosterFocus(document.activeElement))
  observer.observe(footer)
  onCleanup(() => observer.disconnect())
}, { flush: 'post' })
watch(visibleRoster, async (rows, previous) => {
  const button = document.activeElement
  if (!rosterList.value?.contains(button) || !button?.matches('.quick-mark:focus-visible')) return
  const index = previous.findIndex(row => row.studentId === button.closest('li')?.dataset.studentId)
  if (index < 0 || rows.some(row => row.studentId === previous[index].studentId)) return
  const roster = rosterList.value
  const next = rows[Math.min(index, rows.length - 1)]
  await nextTick()
  if (roster !== rosterList.value || document.activeElement !== document.body) return
  if (activeDeskFilter.value === 'DEVICE_REVIEW') {
    rosterToolbar.value?.querySelector('[data-filter="DEVICE_REVIEW"]')?.focus()
    return
  }
  const nextButton = next && roster.querySelector(
    `[data-student-id="${next.studentId}"] .quick-mark[data-status="${button.dataset.status}"]:not(:disabled)`,
  )
  if (nextButton) nextButton.focus({ preventScroll: true })
  else rosterToolbar.value?.querySelector('button[aria-pressed="true"]')?.focus()
})
async function toggleRosterSearch() {
  rosterSearchOpen.value = !rosterSearchOpen.value
  if (!rosterSearchOpen.value) rosterSearch.value = ''
  await nextTick()
  const target = rosterSearchOpen.value ? rosterSearchInput.value : rosterSearchButton.value
  target?.focus()
}
async function showAllRosterMatches() {
  activeDeskFilter.value='ALL'
  await nextTick()
  rosterToolbar.value?.querySelector('button[data-filter="ALL"]')?.focus({preventScroll:true})
}
async function changeDeskPage(page) {
  deskPage.value = page
  await nextTick()
  rosterToolbar.value?.focus({ preventScroll: true })
  rosterToolbar.value?.scrollIntoView({ block: 'start', behavior: 'instant' })
}
const pageFillCount=computed(()=>state.rosterPage?onTimePageCandidates({...state.detail,entries:visibleRoster.value},marks).length:0)
const pageFillScope=()=>JSON.stringify([owner.value,view.value,state.detail?.lesson.id,deskClass.value,activeDeskFilter.value,deskPage.value,rosterQuery.value])
watch([activeDeskFilter,deskClass,rosterQuery],()=>{deskPage.value=0;pageFillUndo.value=null})
watch(deskPage,()=>{pageFillUndo.value=null})
watch([owner,()=>state.detail?.lesson.id],()=>{deskClass.value=''})
const progress=computed(()=>rollCallProgress(state.detail,marks))
const remainingUnknown=computed(()=>progress.value.remaining)
const rosterTotal=computed(()=>Object.values(state.detail?.lesson.counts||{}).reduce((sum,value)=>sum+value,0))
const confirmedRecorded=computed(()=>rosterTotal.value-(state.detail?.lesson.counts?.unknown??0))
const deskFilterCounts = computed(() => {
  if(deskClass.value||rosterQuery.value)return Object.fromEntries(Object.keys(ROLL_CALL_FILTERS).map(key=>[key,rosterMatches.value.filter(entry=>matchesRollCallStatus(entry.status,key)).length]))
  const counts = state.detail?.lesson.counts
  return {
    UNKNOWN: counts?.unknown ?? 0,
    ABSENT: counts?.absent ?? 0,
    EXCUSED: counts?.excused ?? 0,
    PRESENT: (counts?.onTime ?? 0) + (counts?.late ?? 0) + (counts?.earlyLeave ?? 0),
    ALL: rosterTotal.value,
  }
})
const deskEmpty = computed(() => {
  if (removedDeskClass.value) return '所选班级已移出本课名单，请重新选择。'
  if (rosterQuery.value) {
    if (rosterMatches.value.length) return '当前状态没有匹配的学生。'
    return deskClass.value?'本班未找到匹配的学生。':'没有找到匹配的学生。'
  }
  if (activeDeskFilter.value === 'DEVICE_REVIEW') return '当前没有待设备核验的学生。'
  if (deskFilter.value === 'UNKNOWN' && classRoster.value.length) return deskClass.value?'该班没有待点名学生。':'没有待点名学生。'
  if (deskFilter.value === 'PRESENT') return '暂无已到课学生。'
  if (deskFilter.value === 'ABSENT') return '暂无旷课记录。'
  if (deskFilter.value === 'EXCUSED') return '暂无请假学生。'
  return '这组暂无记录。'
})
const rosterAnnouncement = computed(() => {
  if (removedDeskClass.value) return deskEmpty.value
  if (activeDeskFilter.value === 'DEVICE_REVIEW')
    return filteredRoster.value.length ? `待核验 ${filteredRoster.value.length} 人。` : deskEmpty.value
  if (!rosterQuery.value) return ''
  return filteredRoster.value.length ? `找到 ${filteredRoster.value.length} 人。` : deskEmpty.value
})
async function readRosterPage(page,query=rosterSearch.value) {
  const principal=owner.value,id=state.detail?.lesson.id
  if(!id || correctionDirty.value || correctionBusy.value)return
  savedNotice.value=''
  pendingDetailFocus?.intent?.dispose();pendingDetailFocus={owner:principal,id}
  await resource.select(id,view.value,page,query)
  await nextTick()
  focusPendingDetail()
}
async function rosterPage(page=0){if(busy.value || dirty.value || correctionDirty.value || !state.detail)return;await readRosterPage(page)}
async function reconcileMarks(event) {
  const keyboardFocus = event.currentTarget.matches(':focus-visible')
  const principal = owner.value
  const lesson = state.detail?.lesson.id
  await instant.retry()
  if (keyboardFocus && !instantState.blocked && owner.value === principal && state.detail?.lesson.id === lesson) {
    await nextTick()
    if (owner.value === principal && state.detail?.lesson.id === lesson) receiptRegion.value?.focus({ preventScroll: true })
  }
}
let disposed = false,
  lessonLoadGeneration = 0,
  pendingDetailFocus=null,
  noticeController,
  noticeGeneration = 0,
  timer
const { confirm, confirming } = useScopedConfirmation(
  () => `${owner.value}:${view.value}:${state.detail?.lesson.id || ''}`,
  () => !disposed,
)
const dirty = computed(
  () =>
    !!state.detail &&
    (instantState.pending>0 || reason.value.trim() !== '' ||
      state.detail.entries.some((e) => hasDraftChange(e))),
)
const baseBusy = computed(() => state.loading || state.saving || confirming.value || bulkPending.value)
const busy = computed(() => baseBusy.value || correctionBusy.value || instantState.busy || offlineReviewBusy.value)
let lastWorkflowFocus=''
const workflowKey=computed(()=>JSON.stringify([owner.value,workflow.value?.tool,workflow.value?.from,workflow.value?.to,workflow.value?.kind,workflow.value?.expiredOnly,workflow.value?.view,workflow.value?.classId]))
watch([workflowKey,view,busy],async()=>{
  const key=workflowKey.value,principal=owner.value
  if(workflow.value?.tool!=='evidence'||workflow.value.error||auth.user?.role==='ADMIN'||!view.value||!state.access?.governanceEnabled||busy.value||dirty.value||key===lastWorkflowFocus)return
  await nextTick();if(disposed||principal!==owner.value||key!==workflowKey.value||busy.value||dirty.value)return
  const panel=workflowElement.value?.querySelector('.teaching-governance');if(focusWorkflowElement(panel,()=>!disposed&&principal===owner.value&&key===workflowKey.value&&!busy.value&&!dirty.value))lastWorkflowFocus=key
},{flush:'post'})
useUnsavedChanges(
  () => dirty.value || correctionDirty.value,
  () => busy.value,
)
const summary = computed(() => state.summaryStale?null:state.lessonPage?attendanceSummary([{counts:state.lessonPage.summary.counts,cancelled:false}]):attendanceSummary(state.lessons))
const leadership = computed(() => ['COUNSELOR', 'SECRETARY'].includes(view.value))
const summaryContext = computed(() => {
  const query = state.lessonQuery
  if (!leadership.value || !state.lessonPage || !query) return null
  return { owner: owner.value, view: query.view, scopeLabel: query.search ? `全部负责范围 · 课程关键词“${query.search}”` : '全部负责范围', summaryScope: '完整筛选课程；不是当前页小计', queryKey: JSON.stringify([query.view, query.from, query.to, query.search]), disabled: busy.value || dirty.value || state.summaryStale || !!state.error }
})
const filtered = computed(() =>
  state.lessonPage?state.lessons:state.lessons.filter((l) =>
    `${l.course} ${l.className} ${l.teacher}`.includes(search.value.trim()),
  ),
)
const teacher = computed(() => view.value === 'TEACHER')
const focused = computed(
  () => route.query.return === 'timetable' && typeof route.query.lesson === 'string',
)
const showCoursePicker = computed(() => !focused.value && teacher.value && state.access?.enabled
  && state.access.views.includes('TEACHER') && !requestsRequested.value && !recordsRequested.value)
function closeCoursePicker() {
  coursePickerOpen.value = false
  coursePickerButton.value?.focus()
}
const studentWorkspace = computed(() => view.value==='STUDENT'&&!focused.value)
const ownStudentDesk = computed(() => route.query.view==='STUDENT' && route.query.self==='1' && !rollCallRequested.value)
const adminTools = computed(() => auth.user?.role==='ADMIN' && !ownStudentDesk.value && !studentWorkspace.value)
const showStudentRecords = computed(() => !studentWorkspace.value||studentSection.value==='records')
const rollCallNow=ref(Date.now())
let rollCallClock
let rollCallAnchor = { serverAt: rollCallNow.value, elapsedAt: performance.now() }
let rollCallTimeVerified = false
function rollCallTimeAt(at) {
  return rollCallAnchor.serverAt + at - rollCallAnchor.elapsedAt
}
function observeRollCallTime(value) {
  const sample = Date.parse(value)
  if (!Number.isFinite(sample)) return
  const elapsedAt = performance.now()
  const serverAt = rollCallTimeVerified ? Math.max(sample, rollCallTimeAt(elapsedAt)) : sample
  rollCallAnchor = { serverAt, elapsedAt }
  rollCallTimeVerified = true
  rollCallNow.value = serverAt
}
watch(() => state.teacherDay?.serverNow, observeRollCallTime)
watch(() => state.detail?.serverNow, observeRollCallTime)
const canMark = computed(() => teacher.value && state.detail?.canMark === true && rollCallNow.value < Date.parse(state.detail.lesson.endsAt))
const rollCallEnded = computed(() => rollCallNow.value >= Date.parse(state.detail?.lesson.endsAt))
const finalRosterPending = computed(() => teacher.value && rollCallEnded.value && !state.detail.lesson.cancelled
  && Date.parse(state.detail.serverNow) < Date.parse(state.detail.lesson.endsAt))
const withinRollCallWindow = computed(() => {
  const detail = state.detail
  if (!teacher.value || !detail || detail.lesson.cancelled) return false
  const opens = detail.rollCallOpensAt ? Date.parse(detail.rollCallOpensAt) : Date.parse(detail.lesson.startsAt) - 300_000
  return opens <= rollCallNow.value && rollCallNow.value < Date.parse(detail.lesson.endsAt)
})
const latestRosterRevision = computed(() => Math.max(state.detail?.lesson.revision ?? 0, observedCheckInRevision.value))
const bulkPreviewStale = computed(() => bulkConfirmation.value !== null
  && !bulkConfirmation.value.preview.scopeFingerprint
  && latestRosterRevision.value > bulkConfirmation.value.preview.revision)
const bulkPreviewChecking = computed(() => canMark.value && !!bulkConfirmation.value
  && (bulkConfirmation.value.refreshing || (bulkPreviewStale.value && !bulkConfirmation.value.error)))
const canConfirmBulkPreview = computed(() => canMark.value && !bulkPreviewChecking.value
  && !bulkConfirmation.value?.error && (bulkConfirmation.value?.preview.count ?? 0) > 0)
const bulkImpact = computed(() => bulkAttendanceImpact(bulkConfirmation.value?.preview))
const bulkReviewCount = computed(() => bulkConfirmation.value?.preview.deviceReviewCount ?? 0)
const canOpenBulkReviews = computed(() => canMark.value && bulkReviewCount.value > 0
  && !bulkPreviewChecking.value && !bulkConfirmation.value?.error)
const bulkDialogMessage = computed(() => {
  const display = bulkConfirmation.value
  if (!display) return ''
  if (!canMark.value) return '本节课点名已结束'
  if (bulkPreviewChecking.value) return '正在核对最新人数…'
  if (display.error) return display.error
  if (!display.preview.count) return '当前没有可批量登记的学生'
  return display.updated ? '名单已更新，请再次核对人数' : '本次将登记为「按时」'
})
watch([latestRosterRevision, bulkConfirmation], () => { void refreshBulkPreview() }, { flush: 'post' })
watch(canConfirmBulkPreview, allowed => {
  if (allowed || !bulkDialog.value?.open || document.activeElement !== bulkDialogConfirmButton.value) return
  void nextTick(() => {
    if (!bulkDialog.value?.open || canConfirmBulkPreview.value) return
    const next = canMark.value ? bulkPreviewRefreshButton.value ?? bulkDialogCancelButton.value : bulkDialogCancelButton.value
    next?.focus({ preventScroll: true })
  })
})
let observedDeviceReviews = ''
let rosterDeviceReviews = ''
async function syncRosterFromCheckIn(status) {
  const lesson = state.detail?.lesson
  if (!lesson || lesson.id !== status.lessonId) return
  if (status.revision !== undefined) {
    observedCheckInRevision.value = Math.max(observedCheckInRevision.value, status.revision)
  }
  const reviews = status.deviceReviewCount ? `${status.activeRoundId}:${status.deviceReviewFingerprint ?? status.deviceReviewCount}` : ''
  const reviewsChanged = reviews !== rosterDeviceReviews
  observedDeviceReviews = reviews
  const countsChanged = status.onTime !== lesson.counts.onTime || status.unknown !== lesson.counts.unknown
  if (!reviewsChanged && (status.revision === undefined ? !countsChanged : status.revision <= lesson.revision)) return
  const principal = owner.value
  const stillOnRoster = () => canMark.value && owner.value === principal && state.detail?.lesson.id === lesson.id
    && observedDeviceReviews === reviews
    && !busy.value && !dirty.value && !correctionDirty.value && !instantState.blocked
    && (status.revision === undefined || observedCheckInRevision.value <= status.revision)
  if (await refreshRollCallRoster(lesson.id, stillOnRoster, status.revision)) rosterDeviceReviews = reviews
}
async function refreshRollCallRoster(id, current, minimumRevision) {
  if (!await resource.refreshSelectedRoster('TEACHER', current, minimumRevision) || !current()) return false
  state.lessons = state.lessons.map(item => item.id === id ? state.detail.lesson : item)
  state.summaryStale = true
  return true
}
async function refreshRosterAfterApproval() {
  const principal = owner.value, lessonId = state.detail?.lesson.id
  const current = () => Boolean(lessonId && lessonId === state.detail?.lesson.id && principal === owner.value
    && teacher.value && !busy.value && !dirty.value && !correctionDirty.value)
  if (current()) await refreshRollCallRoster(lessonId, current)
}
async function closeRosterReceipt() {
  await nextTick()
  if (document.activeElement === document.body) rosterToolbar.value?.focus({ preventScroll: true })
}
const receiptClock = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false,
})
const manualSaveAt = ref(null)
const savedTime = computed(() => {
  const time = Math.max(instantState.lastReceipt?.at || 0, manualSaveAt.value || 0, bulkResult.value?.savedAt || 0)
  return time ? receiptClock.format(time) : ''
})
const hasBulkReceipt = computed(() => ['saved', 'undone'].includes(bulkResult.value?.kind))
const { pending: bulkReceiptCheckPending, failed: bulkReceiptCheckFailed, retry: retryReceiptCheck } = useBulkReceiptRecheck(() => {
  const result = bulkResult.value, lesson = state.detail?.lesson
  return view.value === 'TEACHER' && hasBulkReceipt.value && lesson ? {
    id: lesson.id, owner: owner.value, attempt: result.attempt,
    revision: result.revision, rosterRevision: latestRosterRevision.value,
  } : null
}, () => !busy.value && !dirty.value && !correctionDirty.value && !instantState.blocked, applyBulkReceipt)
const bulkReceiptScope = computed(() => {
  if (!hasBulkReceipt.value && bulkResult.value?.kind !== 'unrecorded') return ''
  return bulkAttendanceScopeLabel(bulkResult.value.classId, rosterClasses.value)
})
const receiptState = computed(() => {
  if (instantState.reconciling) return 'saving'
  if (instantState.error || instantState.blocked || state.writeBlocked) return 'error'
  if (state.saving || instantState.pending || ['saving', 'undoing', 'queued'].includes(bulkStage.value)) return 'saving'
  if (bulkReceiptCheckFailed.value) return 'ready'
  if (hasBulkReceipt.value) return 'saved'
  if (bulkResult.value?.kind === 'rejected' || (bulkResult.value?.needsSync && bulkStage.value !== 'reading')) return 'error'
  if (bulkResult.value) return 'ready'
  if (pageFillChanged.value) return 'ready'
  return savedTime.value || state.detail?.lesson.finalized ? 'saved' : 'ready'
})
const receiptLabel = computed(() => {
  if (instantState.reconciling) return '正在核对名单…'
  if (instantState.blocked || state.writeBlocked) return '保存结果待核对'
  if (bulkStage.value === 'queued') return '正在排队登记…'
  if (bulkStage.value === 'undoing') return '正在撤销本次批量…'
  if (receiptState.value === 'saving') return '正在保存…'
  const result = bulkResult.value
  if (result?.kind === 'undone') return latestRosterRevision.value > result.revision
    ? `上次撤销 · ${result.count} 人` : `已撤销 · ${result.count} 人恢复待点名`
  if (result?.kind === 'saved') {
    if (result.needsSync) {
      return bulkStage.value === 'reading'
        ? `已保存 ${result.count} 人 · 正在同步`
        : `已保存 ${result.count} 人 · 名单待同步`
    }
    if (bulkReceiptCheckFailed.value) return '名单已更新 · 回执待核对'
    if (latestRosterRevision.value > result.revision) return `上次登记 · ${result.count} 人`
    return `已保存 · ${result.count} 人到课`
  }
  if (result?.kind === 'empty') return result.message || '当前范围没有待点名学生'
  if (result?.kind === 'unrecorded') {
    return result.message + (result.needsSync ? ' · 名单待核对' : '')
  }
  if (result?.kind === 'rejected') return result.message
  if (result?.kind === 'unconfirmed') {
    if (bulkStage.value === 'reading') return '正在查询批量回执…'
    return result.attempt.undo ? '撤销结果待核对' : '登记结果待核对'
  }
  if (result?.kind === 'conflict') {
    if (bulkStage.value === 'reading') return '正在核对名单…'
    if (result.message) return result.message
    return result.needsSync ? '名单已变更 · 请重新核对' : '名单已核对 · 请重新确认人数'
  }
  if (pageFillChanged.value) return '名单已更新 · 撤销已失效'
  if (changedDraftCount.value > 0) return `已暂存 ${changedDraftCount.value} 项修改，点右侧保存生效`
  const receipt = instantState.lastReceipt
  if (receipt && receipt.at >= (manualSaveAt.value || 0)) return `${receipt.label} · ${receipt.verifiedRead ? '已确认' : '已保存'}`
  if (savedTime.value) return `已保存 · ${savedTime.value}`
  return state.detail?.lesson.finalized ? '直接点选状态即可修改，保存后生效' : '点选状态后，点右侧“保存修改”生效'
})
const markBlocked=computed(()=>baseBusy.value||correctionBusy.value||state.writeBlocked||instantState.blocked||instantState.reconciling||bulkResult.value?.needsSync)
const bulkDisabled = computed(() => busy.value || markBlocked.value || dirty.value || correctionDirty.value || !deskFilterCounts.value.UNKNOWN)
const showBulkUndo = computed(() => bulkResult.value?.kind === 'saved' && Boolean(bulkResult.value.undoAttempt))
const bulkUndoBlocked = computed(() => !showBulkUndo.value || !canMark.value || busy.value || markBlocked.value
  || bulkReceiptCheckPending.value || dirty.value || correctionDirty.value)
const pageFillChanged = computed(() => {
  const fill = pageFillUndo.value
  return fill?.confirmed && Math.max(state.detail?.lesson.revision ?? 0, observedCheckInRevision.value) > fill.revision
})
const undoPageFillBlocked = computed(() => busy.value || markBlocked.value || !canMark.value
  || !pageFillUndo.value?.confirmed || pageFillChanged.value
  || state.detail?.lesson.revision !== pageFillUndo.value.revision)
const instant=createInstantRollCall({
  context:()=>state.detail&&state.rosterPage?{owner:owner.value,id:state.detail.lesson.id,page:state.rosterPage.page,search:state.rosterPage.search,detail:state.detail,roster:state.rosterPage}:null,
  state:instantState,online:()=>window.navigator.onLine!==false,
  write:writeDeskRoster,onIntent:()=>resource.invalidateTeacherRefresh(),
  read:(id,page,search,signal)=>readDeskRoster(id,'TEACHER',page,search,signal),
  apply:next=>{
    if(!next){state.detail=null;state.rosterPage=null;state.lessons=[];state.lessonPage=null;state.error='点名权限已变化，请重新读取';return}
    state.rosterPage=next;state.detail=next.detail
    state.lessons=state.lessons.map(lesson=>lesson.id===next.detail.lesson.id?next.detail.lesson:lesson)
    state.summaryStale=true
  },
  settled:()=>{
    const fill = pageFillUndo.value
    if (fill && !fill.confirmed) {
      pageFillUndo.value = state.detail?.lesson.revision === fill.revision ? { ...fill, confirmed: true } : null
    }
    attentionRefresh.value++
  },
})
watch(()=>JSON.stringify([owner.value,view.value,state.detail?.lesson.id,state.rosterPage?.page,state.rosterPage?.search]),()=>{instant.reset();pageFillUndo.value=null},{flush:'sync'})
watch(() => instantState.reconciling, reviewing => {
  if (reviewing) pageFillUndo.value = null
}, { flush: 'sync' })
watch([owner, view, () => state.detail?.lesson.id], () => {
  offlineReview.value = null
  bulkRequest?.abort()
  closeBulkDialog()
  bulkRequest = null
  bulkStage.value = ''
  bulkResult.value = null
  observedCheckInRevision.value = 0
  observedDeviceReviews = ''
  rosterDeviceReviews = ''
  manualSaveAt.value=null
  if (owner.value && view.value === 'TEACHER' && state.detail?.lesson.id) {
    const attempt = pendingBulkAttendance()
    if (attempt) {
      const request = beginBulkRequest('reading')
      void verifyBulkReceipt(request, attempt).finally(request.finish)
    }
  }
},{flush:'sync'})
const shownPeriods=entry=>Object.hasOwn(draftPeriods,entry.studentId)?draftPeriods[entry.studentId]:Object.hasOwn(instantState.periodChoices,entry.studentId)?instantState.periodChoices[entry.studentId]:entry.absencePeriods
const hasDraftChange=entry=>{
  if(!entry)return false
  const nextStatus=marks[entry.studentId]||entry.status
  if(nextStatus!==entry.status)return true
  if(nextStatus==='ABSENT' && Object.hasOwn(draftPeriods,entry.studentId)){
    return (draftPeriods[entry.studentId]??null)!==(entry.absencePeriods??null)
  }
  return false
}
const changedDraftEntries=computed(()=>(state.detail?.entries||[]).filter(hasDraftChange))
const changedDraftCount=computed(()=>changedDraftEntries.value.length)
const rowMarkLabel=entry=>attendanceMarkLabel(marks[entry.studentId]||entry.status,shownPeriods(entry),state.detail?.plannedPeriods)
const markSelected=(entry,status)=>(marks[entry.studentId]||entry.status)===status&&(status!=='ABSENT'||shownPeriods(entry)==null)
function markStudent(id,status,absencePeriods){
  const entry=state.detail?.entries?.find(item=>item.studentId===id)
  if(!entry||markBlocked.value||!canSelectAttendanceStatus(state.detail,status))return
  if (hasDraftChange(entry) && (marks[id] || entry.status) === status && (status !== 'ABSENT' || (draftPeriods[id] ?? null) === (absencePeriods ?? null))) {
    revertStudentDraft(entry)
    return
  }
  pageFillUndo.value=pageFillChanged.value?null:detachManualPageMark(pageFillUndo.value,id)
  marks[id] = status
  if (status === 'ABSENT') {
    draftPeriods[id] = absencePeriods ?? null
  } else {
    delete draftPeriods[id]
  }
  if (!hasDraftChange(entry)) delete draftPeriods[id]
  savedNotice.value = ''
  state.error = ''
  if (!showBulkUndo.value) bulkResult.value = null
}
function revertStudentDraft(entry){
  if(!entry||busy.value)return
  marks[entry.studentId]=entry.status
  delete draftPeriods[entry.studentId]
}
function discardDraftMarks(){
  if(busy.value||!state.detail)return
  for(const entry of state.detail.entries||[]){
    marks[entry.studentId]=entry.status
    delete draftPeriods[entry.studentId]
  }
  savedNotice.value=''
}
async function saveDraftMarks(){
  if (busy.value || markBlocked.value || !canMark.value || !changedDraftCount.value || !state.detail) return
  const entries = changedDraftEntries.value
  const marksPayload = entries.map(entry => {
    const status = marks[entry.studentId] || entry.status
    const periods = status === 'ABSENT' && Object.hasOwn(draftPeriods, entry.studentId) ? draftPeriods[entry.studentId] : undefined
    return periods != null ? { studentId: entry.studentId, status, absencePeriods: periods } : { studentId: entry.studentId, status }
  })
  const hasCorrection = entries.some(entry => entry.status !== 'UNKNOWN') || Boolean(state.detail.lesson.finalized)
  const finish = remainingUnknown.value === 0 && !state.detail.lesson.finalized
  const payload = {
    revision: state.detail.lesson.revision,
    marks: marksPayload,
    reason: hasCorrection ? '上课期间教师更正' : '',
    finish,
  }
  bulkResult.value = null
  savedNotice.value = ''
  if (await resource.saveMarks(state.detail.lesson.id, payload)) {
    for (const key of Object.keys(draftPeriods)) delete draftPeriods[key]
    manualSaveAt.value = Date.now()
    attentionRefresh.value++
    if (activeDeskFilter.value === 'UNKNOWN' && deskFilterCounts.value.UNKNOWN === 0) {
      activeDeskFilter.value = 'ALL'
    }
    savedNotice.value = finish
      ? `已保存 ${marksPayload.length} 项记录，本课已点完（课中随时可改）`
      : hasCorrection
        ? `已保存 ${marksPayload.length} 项更正，上课期间随时可改`
        : `已保存 ${marksPayload.length} 项考勤记录`
  }
}
watch([() => state.detail?.lesson.id, () => state.detail?.lesson.finalized], ([id, finalized], [previousId, previous]) => {
  if (view.value === 'TEACHER' && id === previousId && finalized !== previous) notifyTeacherCheckInChange(id)
})
async function correctionUpdated(){attentionRefresh.value++;if(correctionDirty.value){savedNotice.value='已处理；其他更正内容已保留，完成后刷新名单';return}if(!dirty.value&&!busy.value&&state.detail){if(await resource.refreshAfterCorrection(state.detail.lesson.id,view.value))savedNotice.value='考勤已更新'}}
function openOfflineReview(entry, decision) {
  const lesson = state.detail?.lesson
  if (!leadership.value || !lesson || lesson.cancelled || busy.value || dirty.value || correctionDirty.value
    || !entry.offlineLeaveState || entry.leaveApproved) return
  offlineReview.value = {
    owner: owner.value, view: view.value, lessonId: lesson.id, revision: lesson.revision,
    studentId: entry.studentId, studentName: entry.name, decision, requestId: crypto.randomUUID(),
    course: lesson.course, startsAt: lesson.startsAt, endsAt: lesson.endsAt,
  }
}
function currentOfflineReview(target) {
  return owner.value === target.owner && view.value === target.view && state.detail?.lesson.id === target.lessonId
}
async function offlineReviewSaved(target) {
  if (!currentOfflineReview(target)) return
  offlineReview.value = null
  await correctionUpdated()
  if (currentOfflineReview(target)) savedNotice.value = target.decision === 'ABSENT' ? '本课次已更正为旷课' : '本课次线下请假已核实'
}
function refreshOfflineReview(target) {
  if (currentOfflineReview(target)) void resource.refreshAfterCorrection(target.lessonId, target.view)
}
async function saveCurrentRollCall(){
  if (busy.value || markBlocked.value || instantState.pending || !canMark.value || remainingUnknown.value) return
  const payload = { revision: state.detail.lesson.revision, marks: [], reason: '教师完成本次点名', finish: true }
  bulkResult.value = null
  savedNotice.value = ''
  if (await resource.saveMarks(state.detail.lesson.id, payload)) {
    manualSaveAt.value = Date.now()
    attentionRefresh.value++
  }
}
function beginBulkRequest(stage) {
  const id = state.detail.lesson.id
  const principal = owner.value
  const run = new AbortController()
  bulkRequest = run
  bulkStage.value = stage
  const current = () => !disposed && !run.signal.aborted && principal === owner.value
    && id === state.detail?.lesson.id && view.value === 'TEACHER'
  const finish = () => {
    if (bulkRequest !== run) return
    bulkStage.value = ''
    bulkRequest = null
  }
  return { id, signal: run.signal, current, finish }
}
async function confirmBulkAttendance(request, preview, className) {
  if (typeof bulkDialog.value?.showModal !== 'function') {
    if (!preview.count && preview.deviceReviewCount) return 'device-review'
    const agreed = await confirm(bulkAttendancePreviewMessage(className, preview.count, preview.deviceReviewCount), {
      title: '批量登记到课', confirmText: `登记 ${preview.count} 人到课`, cancelText: '取消',
    })
    return agreed ? preview : null
  }
  bulkConfirmation.value = { request, className, preview, refreshing: false, updated: false, error: '' }
  acceptedBulkPreview = null
  await nextTick()
  if (!request.current()) return null
  const dialog = bulkDialog.value
  dialog.returnValue = ''
  dialog.removeAttribute('data-closing')
  dialog.showModal()
  const response = new Promise(resolve => { settleBulkDialog = resolve })
  void refreshBulkPreview()
  return response
}
async function refreshBulkPreview(retry = false) {
  const display = bulkConfirmation.value
  const dialog = bulkDialog.value
  if (!display?.request.current() || display.refreshing || !canMark.value || !dialog?.open || dialog.hasAttribute('data-closing')) return
  if (!retry && (!bulkPreviewStale.value || display.error)) return
  const minimumRevision = latestRosterRevision.value
  const pending = { ...display, refreshing: true }
  bulkConfirmation.value = pending
  const current = () => bulkConfirmation.value === pending && display.request.current() && dialog.open && !dialog.hasAttribute('data-closing')
  try {
    const preview = await readBulkPreview(display.request, display.preview.classId ?? null)
    if (!current()) return
    if (!preview.scopeFingerprint && preview.revision < minimumRevision) {
      bulkConfirmation.value = { ...pending, refreshing: false, error: '名单仍在同步，请重试。' }
      return
    }
    if (document.activeElement === bulkPreviewRefreshButton.value) {
      bulkDialogCancelButton.value?.focus({ preventScroll: true })
    }
    const latest = { ...pending, preview, refreshing: false, updated: true, error: '' }
    bulkConfirmation.value = latest
    void refreshRollCallRoster(display.request.id, () => bulkConfirmation.value === latest
      && display.request.current() && !bulkPreviewStale.value && !dirty.value && !correctionDirty.value, preview.revision)
  } catch (failure) {
    if (current()) bulkConfirmation.value = { ...pending, refreshing: false,
      error: failure.response?.data?.message || '暂时无法更新人数，请重试。' }
  }
}
function captureBulkApproval(event) {
  if (bulkDialog.value?.hasAttribute('data-closing')) return
  if (event.submitter?.value !== 'confirm') {
    void dismissBulkDialog('cancel')
    return
  }
  if (!canConfirmBulkPreview.value) return
  acceptedBulkPreview = bulkConfirmation.value.preview
  void dismissBulkDialog('confirm')
}
async function dismissBulkDialog(result = '') {
  const dialog = bulkDialog.value
  const request = bulkConfirmation.value?.request
  if (!dialog?.open || !request?.current() || dialog.hasAttribute('data-closing')) return
  // Keep the preview in the top layer during exit, including on WebKit.
  dialog.setAttribute('data-closing', '')
  const animations = dialog.getAnimations?.() ?? []
  if (animations.length) {
    let timer
    await Promise.race([
      Promise.allSettled(animations.map(animation => animation.finished)),
      new Promise(resolve => { timer = setTimeout(resolve, 300) }),
    ])
    clearTimeout(timer)
  }
  if (dialog.open && bulkConfirmation.value?.request === request) dialog.close(result)
}
function finishBulkDialog(action) {
  const dialog = bulkDialog.value
  if (dialog?.open) return
  if (dialog) dialog.returnValue = ''
  const settle = settleBulkDialog
  const selection = action === 'confirm' ? acceptedBulkPreview : action === 'device-review' ? action : null
  acceptedBulkPreview = null
  settleBulkDialog = undefined
  bulkConfirmation.value = null
  settle?.(selection)
}
function closeBulkDialog() {
  if (bulkDialog.value?.open) bulkDialog.value.close()
  finishBulkDialog()
}
function pendingBulkAttendance() {
  return loadBulkAttempt(owner.value, state.detail.lesson.id)
}
function rememberBulkAttendance(attempt) {
  storeBulkAttempt(owner.value, state.detail.lesson.id, attempt)
}
async function syncBulkRoster({ id, current }, { background = false } = {}) {
  const result = bulkResult.value
  if (!result?.needsSync || !current()) return
  if (!background) bulkStage.value = 'reading'
  const revision = Math.max(result.revision ?? 0, latestRosterRevision.value)
  if (await refreshRollCallRoster(id, current, revision)) {
    bulkResult.value = { ...result, needsSync: false }
  }
}
async function applyBulkReceipt(request, attempt, data, { background = false } = {}) {
  const { undone, revision } = validateBulkReceipt(data, attempt)
  const settled = { ...attempt, saved: true, undo: undone }
  rememberBulkAttendance(settled)
  const undoAttempt = !undone && data.reversible === true ? settled : null
  const needsSync = state.detail.lesson.revision < Math.max(revision, latestRosterRevision.value)
  const restoreFocus = background && !undoAttempt && document.activeElement === bulkUndoButton.value
  if (!background || undone) {
    pageFillUndo.value = null
    attentionRefresh.value++
  }
  bulkResult.value = { kind: undone ? 'undone' : 'saved', count: data.count, classId: attempt.classId,
    attempt: settled, revision, savedAt: background ? bulkResult.value?.savedAt : attempt.saved ? null : Date.now(),
    needsSync, undoAttempt }
  await syncBulkRoster(request, { background })
  if (!undone && !background && activeDeskFilter.value === 'UNKNOWN' && deskFilterCounts.value.UNKNOWN === 0) {
    activeDeskFilter.value = 'ALL'
  }
  if (restoreFocus) {
    await nextTick()
    if (request.current() && document.activeElement === document.body) receiptRegion.value?.focus({ preventScroll: true })
  }
}

function checkBulkReceipt() {
  receiptRegion.value?.focus({ preventScroll: true })
  retryReceiptCheck()
}
async function verifyBulkReceipt(request, attempt) {
  bulkStage.value = 'reading'
  bulkResult.value = { kind: 'unconfirmed', attempt, needsSync: true }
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
      rememberBulkAttendance(null)
      bulkResult.value = { kind: 'unrecorded', classId: attempt.classId, message: unsavedBulkResult(attempt), needsSync: true }
      await syncBulkRoster(request)
    }
  }
  return false
}
async function submitBulkAttendance(request, attempt) {
  bulkStage.value = attempt.undo ? 'undoing' : 'saving'
  try {
    const { revision, classId, count, requestId, scopeFingerprint } = attempt
    const { data } = attempt.undo
      ? await undoBulkAttendance(request.id, requestId, request.signal)
      : await recordBulkAttendance(request.id, { revision, classId, count, requestId, scopeFingerprint }, request.signal, {
        onWait: () => { if (request.current()) bulkStage.value = 'queued' },
      })
    if (request.current()) await applyBulkReceipt(request, attempt, data)
  } catch (failure) {
    if (!request.current()) return
    const status = failure.response?.status
    if (needsBulkReadback(failure)) {
      await verifyBulkReceipt(request, attempt)
      return
    }
    rememberBulkAttendance(null)
    if (status === 409) {
      bulkResult.value = { kind: 'conflict', needsSync: true,
        message: attempt.undo ? failure.response?.data?.message || '考勤已有更新，无法撤销'
          : attempt.scopeFingerprint ? failure.response?.data?.message || '本批名单已变化，请重新确认' : '' }
      await syncBulkRoster(request)
    } else {
      bulkResult.value = { kind: 'rejected', message: failure.response?.data?.message || (attempt.undo ? '撤销未受理' : '批量登记未受理') }
    }
  }
}
async function retryBulkRoster(event) {
  if (busy.value || !bulkResult.value?.needsSync) return
  const attempt = bulkResult.value.attempt
  const keyboardFocus = event.currentTarget.matches(':focus-visible')
  const request = beginBulkRequest('reading')
  try {
    if (!attempt) await syncBulkRoster(request)
    else if (await verifyBulkReceipt(request, attempt) && request.current() && canMark.value && !attempt.saved) {
      await submitBulkAttendance(request, attempt)
    }
  } finally {
    request.finish()
  }
  if (keyboardFocus && request.current()) {
    await nextTick()
    if (request.current()) (bulkRetryButton.value || receiptRegion.value)?.focus({ preventScroll: true })
  }
}
async function undoLastBulk(event) {
  if (bulkUndoBlocked.value) return
  const focused = event.currentTarget.matches(':focus-visible')
  const attempt = { ...bulkResult.value.undoAttempt, saved: false, undo: true }
  const request = beginBulkRequest('undoing')
  state.error = ''
  rememberBulkAttendance(attempt)
  try {
    await submitBulkAttendance(request, attempt)
  } finally {
    request.finish()
  }
  if (focused && request.current()) {
    await nextTick()
    if (request.current() && document.activeElement === document.body) {
      (bulkRetryButton.value || receiptRegion.value)?.focus({ preventScroll: true })
    }
  }
}
function reportBulkPreviewError(message) {
  if (hasBulkReceipt.value) state.error = message
  else bulkResult.value = { kind: 'rejected', message }
}
async function openBulkDeviceReviewList(request, classId) {
  const current = () => request.current() && canMark.value && (deskClass.value || null) === classId
  if (!current()) return
  const read = await refreshRollCallRoster(request.id, current, latestRosterRevision.value)
  if (!current()) return
  if (!read) {
    state.error = '暂时无法读取待核验名单，请重试'
    return
  }
  activeDeskFilter.value = 'DEVICE_REVIEW'
  await nextTick()
  if (current()) rosterToolbar.value?.querySelector('[data-filter="DEVICE_REVIEW"]')?.focus()
}

async function bulkOnTime(event) {
  if (bulkDisabled.value || !canMark.value || rosterSearch.value.trim() || !['UNKNOWN', 'ALL'].includes(deskFilter.value)) return
  const focused = event?.currentTarget?.matches(':focus-visible')
  const classId = deskClass.value || null
  const className = bulkAttendanceScopeLabel(classId, rosterClasses.value)
  const request = beginBulkRequest('preview')
  const { current } = request
  let submitted = false
  state.error = ''
  try {
    const preview = await readBulkPreview(request, classId)
    if (!current()) return
    if (!preview.count && !preview.deviceReviewCount
        && (preview.scopeFingerprint || preview.revision >= latestRosterRevision.value)) {
      bulkResult.value = { kind: 'empty', revision: preview.revision, needsSync: true }
      await syncBulkRoster(request)
      return
    }
    const agreed = await confirmBulkAttendance(request, preview, className)
    if (agreed === 'device-review') {
      await openBulkDeviceReviewList(request, classId)
      return
    }
    if (!agreed?.count || !current() || (deskClass.value || null) !== classId) return
    if (!canMark.value) {
      reportBulkPreviewError('本节课点名已结束。')
      return
    }
    if (!agreed.scopeFingerprint && agreed.revision < latestRosterRevision.value) {
      bulkResult.value = { kind: 'conflict', revision: latestRosterRevision.value, needsSync: true }
      await syncBulkRoster(request)
      return
    }
    const attempt = createBulkAttendanceAttempt(agreed)
    bulkResult.value = null
    rememberBulkAttendance(attempt)
    submitted = true
    await submitBulkAttendance(request, attempt)
  } catch (failure) {
    if (!current()) return
    const status = failure.response?.status
    const message = failure.response?.data?.message || (status === 409 ? '已错过点名时间' : '暂时无法读取待点名人数，请重试')
    reportBulkPreviewError(message)
  } finally {
    request.finish()
    if (submitted && focused && current()) {
      await nextTick()
      if (current() && document.activeElement === document.body) {
        (bulkRetryButton.value || receiptRegion.value)?.focus({ preventScroll: true })
      }
    }
  }
}
async function fillPageOnTime() {
  if(busy.value||markBlocked.value||!canMark.value||!state.rosterPage)return
  const studentIds=onTimePageCandidates({...state.detail,entries:visibleRoster.value},marks)
  const revision=state.detail.lesson.revision+1
  if(instant.chooseMany(studentIds.map(studentId=>({studentId,status:'ON_TIME'})), { preserveDeviceReviews: true })){
    pageFillUndo.value={scope:pageFillScope(),studentIds,revision,confirmed:false}
    for(const id of studentIds)marks[id]='ON_TIME'
  }
}
async function undoPageFill(event) {
  const fill=pageFillUndo.value
  if (undoPageFillBlocked.value || fill?.scope!==pageFillScope() || !fill.studentIds.length) return
  const { lesson, entries }=state.detail
  if (fill.studentIds.some(id=>!entries.some(row=>row.studentId===id&&row.status==='ON_TIME'&&!row.leaveApproved))) {
    pageFillUndo.value=null
    savedNotice.value='名单已更新，撤销已失效。'
    return
  }
  const keyboardFocus=event.currentTarget.matches(':focus-visible')
  pageFillUndo.value=null
  // The server checks this exact revision. An undo must never be replayed on a newer roster.
  const saved=await resource.saveMarks(lesson.id,{
    revision:fill.revision,
    marks:fill.studentIds.map(studentId=>({studentId,status:'UNKNOWN'})),
    reason:'教师撤销本页批量登记',
    finish:false,
  })
  if (fill.scope!==pageFillScope()) return
  if (saved) {
    manualSaveAt.value=Date.now()
    attentionRefresh.value++
    savedNotice.value='已撤销本页批量。'
  } else if (state.writeBlocked) {
    state.error='请重新核对名单，确认撤销结果。'
  }
  if (keyboardFocus) {
    await nextTick()
    if (fill.scope===pageFillScope() && document.activeElement===document.body) {
      (pageFillAction.value||receiptRegion.value)?.focus({preventScroll:true})
    }
  }
}
const title = computed(
  () =>
    ({
      STUDENT: '我的考勤',
      TEACHER: '任课点名',
      COUNSELOR: '考勤统计',
      SECRETARY: '考勤统计',
    })[view.value] || (rollCallRequested.value?'任课课程点名':'教学考勤'),
)
const roleHint = computed(
  () =>
    ({
      STUDENT: '只显示本人课程和考勤记录',
      TEACHER: '只显示已绑定的任课课程',
      COUNSELOR: '只显示负责班级的记录',
      SECRETARY: '只显示已授权范围的记录',
    })[view.value] || '按已确认的教学归属开放',
)
const selectedLabel = computed(() =>
  state.detail ? `${state.detail.lesson.course} · ${state.detail.lesson.className}` : '',
)
watch(
  () => state.detail,
  (detail) => {
    for (const key of Object.keys(marks)) delete marks[key]
    for (const key of Object.keys(draftPeriods)) delete draftPeriods[key]
    for (const e of detail?.entries || []) marks[e.studentId] = instantState.choices[e.studentId] || e.status
    reason.value = ''
  },
)
watch(
  owner,
  () => {
    instant.reset()
    coursePickerOpen.value = false
    resource.reset()
    noticeController?.abort()
    noticeGeneration++
    notices.value = []
    view.value = typeof route.query.view==='string'&&Object.hasOwn(TEACHING_VIEWS,route.query.view)?route.query.view:''
    studentSection.value=resolveStudentSection()
    studentLeaveTab.value=requestsRequested.value?'requests':'apply'
    academicController?.abort()
    academicGeneration++
    academic.data = null
    academic.loading = false
    academic.error = ''
    academic.banner = ''
    academic.warning = false
    academicSyncOpen.value = false
    teacherPeriod.value='TODAY'
    savedNotice.value = ''
    pendingDetailFocus?.intent?.dispose();pendingDetailFocus=null
    noticeError.value = ''
    search.value=''
    if (owner.value) loadInitial()
  },
  { flush: 'sync' },
)
async function mayReplace() {
  if (busy.value) return false
  return (
    !dirty.value && !correctionDirty.value ||
    (await confirm(correctionDirty.value?'申请内容尚未提交，要放弃填写吗？':'当前点名选择尚未保存。放弃后只重新读取记录，不会替你提交。', {
      title: correctionDirty.value?'保留申请内容？':'保留未保存点名？',
      confirmText: '放弃选择并继续',
    }))
  )
}
async function openAttendanceCheckIn(event) {
  if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
  const destination = event.currentTarget.href
  event.preventDefault()
  // Camera and location permissions are scoped to the destination document.
  if (await mayReplace()) window.location.assign(destination)
}
onBeforeRouteUpdate((target,current)=>target.fullPath!==current.fullPath?mayReplace():true)
watch(()=>[route.query.view,route.query.tool,route.query.lesson,rollCallRosterFilter(route.query.roster),checkInLessonId(route.query.rosterClass),
  route.hash === '#' + rollCallRosterAnchor].join('|'),()=>{
  if(!owner.value)return
  const requested=route.query.view
  if(typeof requested==='string'&&Object.hasOwn(TEACHING_VIEWS,requested))view.value=requested
  studentSection.value=resolveStudentSection()
  studentLeaveTab.value=requestsRequested.value?'requests':'apply'
  loadInitial()
},{flush:'post'})
watch(workflow,next=>{if(next?.error||!next?.from||!next?.to)return;from.value=next.from;to.value=next.to;if(owner.value&&!busy.value&&!dirty.value)load()},{flush:'post'})
function loadInitial({ useRouteLesson = true } = {}) {
  if(answerRequested.value)return
  const query=workflow.value
  const range=query&&!query.error&&query.from?query:null
  const today=chinaDate()
  from.value=range?.from||today
  to.value=range?.to||addDays(today,6)
  return load(0,search.value.trim(),range?null:{from:addDays(today,-6),to:today},{useRouteLesson})
}
async function load(page=0,appliedSearch=search.value.trim(),studentRange=null,{useRouteLesson=false,keepTeacherLesson=false}={}) {
  if(answerRequested.value)return
  if (!owner.value || disposed) return
  const principal=owner.value,generation=++lessonLoadGeneration
  const priorLesson=state.detail?.lesson.id
  const linkedView = useRouteLesson ? route.query.view : null
  const linkedLesson = useRouteLesson && typeof route.query.lesson === 'string' ? route.query.lesson : null
  const linkedRosterFilter = rollCallRosterFilter(route.query.roster)
  const linkedRosterClass = linkedRosterFilter === 'DEVICE_REVIEW' ? checkInLessonId(route.query.rosterClass) : null
  const teacherLessonId = linkedView === 'TEACHER' ? checkInLessonId(linkedLesson)
    : keepTeacherLesson && view.value === 'TEACHER' ? priorLesson : null
  rosterSearch.value=''
  const selected = await resource.load(rollCallRequested.value?'TEACHER':view.value, from.value, to.value,page,appliedSearch,{requireView:rollCallRequested.value,teacherPeriod:teacherPeriod.value,studentRange,teacherLessonId})
  if(disposed || principal!==owner.value || generation!==lessonLoadGeneration)return
  if (selected) view.value = selected
  if(state.lessonQuery){from.value=state.lessonQuery.from;to.value=state.lessonQuery.to}
  else if(rollCallRequested.value)view.value=''
  if (selected === 'TEACHER' && teacherLessonId) {
    view.value = selected
    const rosterRequested = () => useRouteLesson && !disposed && owner.value === principal
      && generation === lessonLoadGeneration && view.value === 'TEACHER'
      && route.hash === '#' + rollCallRosterAnchor && state.detail?.lesson.id === teacherLessonId
    if (rosterRequested()) {
      if (linkedRosterFilter === 'DEVICE_REVIEW') {
        await nextTick()
        if (!rosterRequested()) return
        selectedDeskClass.value = linkedRosterClass
          ? rosterClasses.value.find(item => item.id === linkedRosterClass) ?? { id: linkedRosterClass, name: '原选班级' }
          : null
      }
      const lesson = state.detail.lesson
      deskFilter.value = linkedRosterFilter || (lesson.counts.unknown > 0 || (canMark.value && !lesson.finalized) ? 'UNKNOWN' : 'ALL')
      deskPage.value = 0
      rosterSearchOpen.value = false
      await nextTick()
      const selector = linkedRosterFilter === 'DEVICE_REVIEW' ? '[data-filter="DEVICE_REVIEW"]' : linkedRosterFilter === 'ALL'
        ? 'button[data-filter="ALL"]' : '.bulk-roll-call[aria-disabled="false"]'
      const target = rosterToolbar.value?.querySelector(selector)
      focusWorkflowElement(target || rosterToolbar.value, rosterRequested)
    }
    await loadNotices()
    return
  }
  if (
    linkedLesson &&
    state.access?.views.includes(String(linkedView)) && (!rollCallRequested.value || linkedView==='TEACHER')
  ) {
    view.value = String(linkedView)
    await resource.select(linkedLesson, view.value)
  } else if(selected==='TEACHER' && !requestsRequested.value && !recordsRequested.value) {
    const preferred=state.lessons.find(lesson=>lesson.id===priorLesson)
      || preferredRollCallLesson(state.lessons,Date.parse(state.teacherDay?.serverNow)||Date.now())
    if(preferred)await resource.select(preferred.id,'TEACHER')
  }
  await loadNotices()
}
async function changeLessonPage(page) {
  if(!(await mayReplace()))return
  const q=state.lessonQuery
  if(!q)return
  savedNotice.value=''
  // Pagination stays on the applied dates/search, not half-edited filter controls.
  from.value=q.from;to.value=q.to;search.value=q.search
  await load(page,q.search)
}
async function reload() {
  if (await mayReplace()) {
    savedNotice.value = ''
    await load(0,search.value.trim(),null,{useRouteLesson:!state.detail,keepTeacherLesson:true})
  }
}
async function configurationSaved(){
  if(busy.value||dirty.value||correctionDirty.value){savedNotice.value='教学变更已保存；当前填写内容已保留，请完成后刷新。';return}
  await load()
}
async function changeView(event) {
  const next = event.target.value
  event.target.value = view.value
  if (!(await mayReplace())) return
  view.value = next
  studentSection.value='records'
  teacherPeriod.value='TODAY'
  await loadInitial({ useRouteLesson: false })
}
async function changeTeacherPeriod(period) {
  if(period===teacherPeriod.value||!Object.hasOwn(TEACHER_PERIODS,period)||!(await mayReplace()))return
  teacherPeriod.value=period;from.value='';to.value='';savedNotice.value='';search.value=''
  await load()
}
async function changeStudentSection(section) {
  if (section===studentSection.value||!(await mayReplace())) return
  studentSection.value=section
  if (section==='exams' || section==='grades') {
    if (!academic.data && !academic.loading) void loadAcademicRecords()
  }
}
async function changeStudentLeaveTab(tab) {
  if (tab===studentLeaveTab.value||!(await mayReplace())) return
  studentLeaveTab.value=tab
}
async function loadAcademicRecords() {
  if (!owner.value || !studentWorkspace.value || disposed) return
  academicController?.abort()
  academicController = new AbortController()
  const principal = owner.value, gen = ++academicGeneration, signal = academicController.signal
  academic.loading = true
  academic.error = ''
  try {
    const { data } = await readStudentAcademicRecords(signal)
    if (disposed || principal !== owner.value || gen !== academicGeneration || signal.aborted) return
    academic.data = data
  } catch (err) {
    if (disposed || principal !== owner.value || gen !== academicGeneration || signal.aborted) return
    academic.error = err.response?.data?.message || '考试与成绩暂时无法读取，请稍后重试'
  } finally {
    if (!disposed && principal === owner.value && gen === academicGeneration) academic.loading = false
  }
}
function handleAcademicSynced(result) {
  if (result?.records) academic.data = result.records
  void useCourseScheduleStore().load(true)
  const warnings = Array.isArray(result?.warnings) ? result.warnings.filter(Boolean) : []
  academic.warning = warnings.length > 0
  academic.banner = warnings.length
    ? `同步完成（部分提示：${warnings.join('；')}）`
    : '已同步全部教务数据（课表、考试、成绩与空教室）'
}
watch(
  [owner, studentWorkspace],
  ([principal, active]) => {
    if (principal && active && !academic.data && !academic.loading) void loadAcademicRecords()
  },
  { flush: 'post', immediate: true },
)
async function returnToAttendanceRecords(event) {
  const panel = studentWorkspace.value && registerPanel.value
  const principal = owner.value
  const keyboard = panel && event.currentTarget.matches(':focus-visible')
  state.detail = null
  state.rosterPage = null
  if (!panel) return

  await nextTick()
  if (disposed || owner.value !== principal || state.detail || registerPanel.value !== panel) return
  panel.refreshInBackground()
  if (keyboard && document.activeElement === document.body) panel.focusHeading()
}
async function select(lesson) {
  if (!(await mayReplace())) return
  if(studentWorkspace.value)studentSection.value='records'
  const principal = owner.value
  savedNotice.value = ''
  rosterSearch.value=lesson.studentNumber||''
  deskFilter.value=lesson.studentNumber?'ALL':'UNKNOWN'
  deskPage.value=0
  rosterSearchOpen.value=Boolean(lesson.studentNumber)
  pendingDetailFocus?.intent?.dispose();pendingDetailFocus={owner:principal,id:lesson.id,force:recordsRequested.value||studentWorkspace.value||coursePickerOpen.value}
  await resource.select(lesson.id, view.value,0,view.value==='TEACHER'?'':rosterSearch.value)
  if (state.detail?.lesson.id === lesson.id) coursePickerOpen.value = false
  await nextTick()
  focusPendingDetail()
}
function focusPendingDetail(){
  const request=pendingDetailFocus
  if(!request)return
  if(disposed || owner.value!==request.owner || window.innerWidth>760&&!request.force || request.intent&&!request.intent.current()){request.intent?.dispose();pendingDetailFocus=null;return}
  if (
    detailHeading.value &&
    state.detail?.lesson.id === request.id &&
    !detailHeading.value?.closest('[inert]')
  ) {
    request.intent?.dispose();pendingDetailFocus=null
    const scrollTarget=teacher.value&&!focused.value?detailHeading.value.closest('header'):detailHeading.value
    if(request.force)scrollTarget.style.scrollMarginTop='100px'
    detailHeading.value?.focus({ preventScroll: true })
    scrollTarget?.scrollIntoView({
      block: 'start',
      behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth',
    })
  }
}
async function loadNotices() {
  noticeController?.abort()
  noticeController = new AbortController()
  const signal = noticeController.signal,
    epoch = ++noticeGeneration,
    principal = owner.value
  const current = () =>
    !disposed && owner.value === principal && epoch === noticeGeneration && !signal.aborted
  try {
    if (!state.access?.enabled || !state.access.views.length) return
    const response = await readTeachingNotices(signal)
    if (!current()) return
    if (!Array.isArray(response.data) || response.data.length > 100) throw new Error('通知响应异常')
    notices.value = response.data
    noticeError.value = ''
  } catch {
    if (current()) noticeError.value = '站内通知暂时没能读取，下次刷新再试'
  }
}
async function openChangedLesson(notice){
  if(notice.outdated||!notice.targetLessonId||!['STUDENT','TEACHER'].includes(notice.view)||!(await mayReplace()))return
  const principal=owner.value
  if(!state.access?.views.includes(notice.view))return
  view.value=notice.view;rosterSearch.value=''
  pendingDetailFocus?.intent?.dispose()
  pendingDetailFocus={owner:principal,id:notice.targetLessonId,force:true,intent:captureAuditFocusIntent(window)}
  await resource.select(notice.targetLessonId,notice.view)
  if(owner.value===principal&&state.error){noticeError.value='课程暂时无法打开，请刷新课表核对；没有代你点名。';pendingDetailFocus?.intent?.dispose();pendingDetailFocus=null}
  await nextTick();focusPendingDetail()
}
async function pollTeachingDay(){
  if(answerRequested.value || checkingRollCallBoundary)return
  if(busy.value)return
  if(studentWorkspace.value && showStudentRecords.value && !state.detail) await registerPanel.value?.refreshInBackground()
  await Promise.all([loadNotices(), changeNotices.value?.refresh()])
  await semesterThresholdPanel.value?.refresh()
  if(teacher.value&&await resource.refreshTeacherDay(()=>!busy.value&&!dirty.value&&!correctionDirty.value)&&state.teacherDay){
    state.summaryStale=false
    from.value=state.lessonQuery.from;to.value=state.lessonQuery.to
    const selected = state.detail?.lesson
    const fresh = state.lessons.find(lesson => lesson.id === selected?.id)
    if (fresh && fresh.revision > selected.revision && !busy.value && !dirty.value && !correctionDirty.value) {
      await resource.refreshAfterCorrection(selected.id, 'TEACHER')
    }
  }
}
async function incomingLessonChange({owner:principal}){
  if(disposed||principal!==owner.value)return
  if(busy.value||dirty.value||state.detail){if(dirty.value)savedNotice.value='收到新的课程变更，未保存点名已保留；请核对并刷新后继续。';return}
  await load()
}
let checkingRollCallBoundary = false
let lastBoundaryLesson = ''
let nextBoundaryReadAt = 0
async function tickRollCallClock() {
  const at = performance.now()
  rollCallNow.value = rollCallTimeAt(at)
  const detail = state.detail
  if (checkingRollCallBoundary || !rollCallTimeVerified || !detail || navigator.onLine === false) return
  const needsMarkingState = withinRollCallWindow.value && (!detail.canMark
    || (!detail.canRecordAbsence && rollCallNow.value >= Date.parse(detail.lesson.startsAt)))
  if (!needsMarkingState && !finalRosterPending.value) return
  const id = detail.lesson.id, principal = owner.value
  const current = () => !disposed && teacher.value && owner.value === principal && state.detail?.lesson.id === id
    && !busy.value && !dirty.value && !correctionDirty.value && !instantState.blocked
  if (!current() || (lastBoundaryLesson === id && at < nextBoundaryReadAt)) return
  lastBoundaryLesson = id
  nextBoundaryReadAt = at + 5000
  checkingRollCallBoundary = true
  try {
    await refreshRollCallRoster(id, current, latestRosterRevision.value)
  } finally {
    checkingRollCallBoundary = false
  }
}
async function teachingBecameVisible() {
  if (document.visibilityState !== 'visible') return
  await tickRollCallClock()
  if (!disposed) await pollTeachingDay()
}
function demoClockChanged() {
  if (!busy.value && !dirty.value) load()
}
onMounted(() => {
  rollCallClock=createForegroundPoll({ interval:1000, jitter:0, run:tickRollCallClock })
  rollCallClock.start()
  loadInitial()
  if (import.meta.env.DEV) window.addEventListener('campthink-demo-clock', demoClockChanged)
  timer = createForegroundPoll({ interval: 30000, run: pollTeachingDay })
  timer.start()
  document.addEventListener('visibilitychange',teachingBecameVisible)
})
onBeforeUnmount(() => {
  bulkRequest?.abort()
  closeBulkDialog()
  rollCallClock?.stop()
  disposed = true
  pendingDetailFocus?.intent?.dispose();pendingDetailFocus=null
  instant.dispose()
  resource.reset()
  noticeController?.abort()
  noticeGeneration++
  academicController?.abort()
  academicGeneration++
  timer?.stop()
  document.removeEventListener('visibilitychange',teachingBecameVisible)
  window.removeEventListener('campthink-demo-clock', demoClockChanged)
})
</script>

<template>
  <main v-if="answerRequested" class="work-page teaching-page answer-handoff" :data-teaching-view="view">
    <header class="teaching-heading"><h1>考勤明细</h1><RouterLink to="/chat">返回助手</RouterLink></header>
    <p v-if="answerScope" class="answer-handoff-scope">{{answerScope}}</p>
    <p v-if="answerHandoff.busy" role="status">正在按原查询条件核对明细…</p>
    <section v-else-if="answerHandoff.error" class="answer-handoff-error" role="alert">
      <p>{{answerHandoff.error}}</p><button v-if="!answerHandoff.expired" class="teaching-button" type="button" @click="loadAnswerHandoff">重新读取</button>
      <RouterLink v-else to="/chat">回助手重新查询</RouterLink>
    </section>
    <template v-else-if="answerHandoff.result">
      <AttendanceAnswerEvidence :facts="answerHandoff.result.facts" :query="answerHandoff.result.query" :show-link="false" />
      <section class="answer-handoff-details" aria-label="原查询条件的真实明细">
        <h2>{{attendanceHandoffHeading(answerHandoff.result)}}</h2>
        <ul v-if="answerRows.length" class="answer-handoff-rows">
          <li v-for="(row,index) in answerRows" :key="index">
            <template v-if="answerHandoff.result.facts.type==='LEAVE_REQUESTS'">
              <strong>{{row.student}} · {{row.course}}</strong>
              <p>{{[row.class_name,row.starts_at?teachingDate(row.starts_at)+' '+teachingClock(row.starts_at):'',leaveTypeLabel(row.leave_type),requestStateLabel(row.status)].filter(Boolean).join(' · ')}}</p>
            </template>
            <template v-else><strong>{{row.label}}</strong><dl><template v-for="[key,label] in answerMetrics" :key="key"><div v-if="typeof row[key]==='number'" :data-mark="key"><dt>{{label}}</dt><dd>{{row[key]}} {{answerHandoff.result.facts.unit==='人数（去重）'?'人':'人次'}}</dd></div></template></dl></template>
          </li>
        </ul>
        <ul v-else-if="answerReportRows.length" class="answer-handoff-rows">
          <li v-for="(row,index) in answerReportRows" :key="index"><strong>{{row.name||row.course}}<template v-if="row.className"> · {{row.className}}</template></strong>
            <p v-if="answerHourReport">{{attendanceStudentHoursText(row,answerHandoff.result.facts,answerHandoff.result.query)}}</p>
            <p v-else>旷课 {{row.missedHours}} 课时<template v-if="row.scheduledHours!=null"> / 计划 {{row.scheduledHours}} 课时</template><template v-if="row.unknownAbsenceRecords"> · {{row.unknownAbsenceRecords}} 条课时待核对</template></p>
            <p v-for="course in row.courses||[]" :key="course.courseId||course.course">{{course.course}} · {{attendanceCourseHoursText(course,answerHandoff.result.facts,answerHandoff.result.query)}}</p>
          </li>
        </ul>
        <p v-else>原查询条件下暂无明细。</p>
        <ul v-if="answerAbsenceRows.length" class="answer-handoff-rows"><li v-for="(row,index) in answerAbsenceRows" :key="index"><strong>{{row.course}}</strong><p>{{teachingDate(row.startsAt)}} {{teachingClock(row.startsAt)}} · {{row.absenceHours==null?'课时待核对':`旷课 ${row.absenceHours} 课时`}}</p></li></ul>
        <ul v-if="answerHourRows.length" class="answer-handoff-rows"><li v-for="(row,index) in answerHourRows" :key="row.lessonId||index"><strong>{{row.course}}<template v-if="row.className"> · {{row.className}}</template></strong><p>{{teachingDate(row.startsAt)}} {{teachingClock(row.startsAt)}} · {{row.hours==null?'课时待核对':`${answerHourReport.label} ${row.hours} 课时`}}</p></li></ul>
        <p v-if="answerHandoff.result.facts.truncated">当前显示 {{answerRows.length}} 项，共 {{answerHandoff.result.facts.rowTotal}} 项。可回助手缩小日期或指定学生查看。</p>
        <p v-if="answerHandoff.result.facts.report?.total>answerReportRows.length">当前显示 {{answerReportRows.length}} 人，共 {{answerHandoff.result.facts.report.total}} 人。可回助手指定班级或学生继续查看。</p>
        <p v-if="answerHandoff.result.facts.absenceRecords?.total>answerAbsenceRows.length">当前显示 {{answerAbsenceRows.length}} 条旷课记录，共 {{answerHandoff.result.facts.absenceRecords.total}} 条。可回助手缩小日期继续查看。</p>
        <p v-if="answerHandoff.result.facts.hourRecords?.total>answerHourRows.length">当前显示 {{answerHourRows.length}} 条获批请假记录，共 {{answerHandoff.result.facts.hourRecords.total}} 条。可回助手缩小日期继续查看。</p>
      </section>
    </template>
  </main>
  <main v-else ref="workflowElement" class="work-page teaching-page" :class="{'student-workspace':studentWorkspace}" :data-teaching-view="view">
    <OfflineLeaveReviewDialog :review="offlineReview" @close="offlineReview=null" @saved="offlineReviewSaved"
      @stale="refreshOfflineReview" @busy="offlineReviewBusy=$event" />
    <nav v-if="adminTools" class="admin-settings-bar" aria-label="管理后台返回">
      <span>当前处于管理后台 · 审核与设置</span>
      <div>
        <RouterLink to="/zhongde-admin">考勤与教学</RouterLink>
        <RouterLink to="/admin">运营与内容</RouterLink>
        <RouterLink to="/zhongde-attendance?view=STUDENT&self=1">切换为本人学生考勤</RouterLink>
      </div>
    </nav>
    <header class="teaching-heading" :class="{ 'focused-heading': focused, 'teacher-desk-heading': teacher && !focused, 'statistics-heading': leadership && !focused }">
      <RouterLink v-if="route.query.return === 'timetable' && !calendarBack.error" :to="calendarBack.to">返回课表</RouterLink>
      <p v-else-if="route.query.return === 'timetable'" class="teaching-error" role="alert">{{ calendarBack.error }} <RouterLink to="/timetable">重新选择课表范围</RouterLink></p>
      <div :class="{ 'teacher-course-heading': showCoursePicker }">
        <h1 :title="roleHint">{{ studentWorkspace ? '考勤与学业' : leadership && recordsRequested ? '点名明细' : leadership && requestsRequested ? '请假审批' : recordsRequested ? '考勤记录' : auth.user?.role==='ADMIN' && !teacher && !studentWorkspace ? '中德考勤' : title }}</h1>
        <button v-if="showCoursePicker" ref="coursePickerButton" class="course-picker-toggle" type="button"
          :aria-controls="coursePickerId" :aria-expanded="coursePickerOpen" @click="coursePickerOpen = !coursePickerOpen">
          {{ state.detail ? '换课' : '查找课程' }}
          <svg viewBox="0 0 16 16" fill="none" aria-hidden="true"><path d="m4 6 4 4 4-4" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/></svg>
        </button>
      </div>
      <button
        v-if="studentWorkspace && state.access?.views.includes('STUDENT')"
        type="button"
        class="apple-sync-trigger"
        :disabled="busy"
        @click="academicSyncOpen = true"
      >
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M21 12a9 9 0 1 1-2.64-6.36M21 3v6h-6" />
        </svg>
        同步教务
      </button>
      <RouterLink v-if="!focused && teacher && state.access?.views.includes('TEACHER')" class="teacher-export-link" :aria-disabled="busy" :to="{path:'/zhongde-attendance',query:{view:'TEACHER',tool:recordsRequested?'roll-call':'records'}}">
        <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="M5 4h14v16H5zM8 9h8m-8 5h5"/></svg>{{recordsRequested?'返回点名':'考勤记录'}}
      </RouterLink>
      <a v-if="!focused && teacher && state.access?.nightRollCallEnabled && state.access.views.includes('COUNSELOR')"
        class="teacher-export-link night-staff-entry" href="/zhongde-attendance/night-roll-call?view=COUNSELOR" :aria-disabled="busy" @click="openAttendanceCheckIn"><Moon aria-hidden="true" />晚点名</a>
      <label v-if="!focused && !ownStudentDesk && !rollCallRequested && state.access?.views.length>1" class="view-control"
        >当前视图
        <SelectField :value="view" aria-label="当前视图" :disabled="busy" @change="changeView">
          <option v-for="role in state.access.views" :key="role" :value="role">
            {{ TEACHING_VIEWS[role] }}
          </option>
        </SelectField>
      </label>
      <button v-if="!focused && !recordsRequested && !teacher && !leadership && !studentWorkspace && (auth.user?.role==='ADMIN' || state.access?.views.length)" type="button" class="schedule-file-entry" @click="scheduleFiles?.open()" aria-label="导出课表"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true"><path d="M12 3v12m-4-4 4 4 4-4M5 16v5h14v-5" /></svg>导出</button>
      <button v-if="leadership && !focused && state.access?.views.includes(view)" type="button" class="stats-absence-filter"
        :disabled="busy||dirty||correctionDirty" :aria-expanded="!!absenceScope" @click="openAbsenceFilter($event)">
        <Filter aria-hidden="true" />旷课筛选
      </button>
    </header>
    <nav v-if="!focused&&view&&view!=='STUDENT'&&!teacher&&state.access?.views.includes(view)" :class="leadership ? 'statistics-nav' : 'staff-shortcuts'" aria-label="考勤操作">
      <RouterLink :aria-disabled="busy" :to="{path:'/zhongde-attendance',query:{view}}" :aria-current="!recordsRequested&&!requestsRequested?'page':undefined">考勤统计</RouterLink>
      <RouterLink :aria-disabled="busy" :to="{path:'/zhongde-attendance',query:{view,tool:'records'}}" :aria-current="recordsRequested?'page':undefined">点名明细</RouterLink>
      <RouterLink :aria-disabled="busy" :to="{path:'/zhongde-attendance',query:{view,tool:'requests'}}" :aria-current="requestsRequested?'page':undefined">请假审批</RouterLink>
      <a v-if="state.access.nightRollCallEnabled" class="night-staff-entry" :href="`/zhongde-attendance/night-roll-call?view=${view}`" :aria-disabled="busy" @click="openAttendanceCheckIn"><Moon aria-hidden="true" />{{ view === 'SECRETARY' ? '晚点名统计' : '晚点名' }}</a>
    </nav>
    <AttendanceAbsencePanel v-if="absenceScope&&(leadership||teacher)&&state.access?.views.includes(view)" :key="absenceKey"
      ref="absencePanel" :owner="owner" :view="view" :initial-class="absenceScope.classId" :initial-course="absenceScope.courseId"
      :initial-semester="absenceScope.semester" :initial-minimum-hours="absenceScope.minimumHours"
      :disabled="busy||dirty||correctionDirty" :refresh="attentionRefresh"
      @close="closeAbsenceFilter" @lesson="row=>{absenceScope=null;select({id:row.lessonId})}" />
    <p v-if="workflow?.error" class="teaching-workflow-warning" role="alert">{{ workflow.error }}</p>
    <p v-else-if="workflow&&!['evidence','roll-call','requests','leave','records','exams','grades'].includes(workflow.tool)&&auth.user?.role!=='ADMIN'" class="teaching-workflow-warning" role="status">此操作需要本校管理员权限。</p>

    <section v-if="!state.access && state.error" class="teaching-empty">
      <h2>暂时打不开考勤</h2>
      <p role="alert">{{ state.error }}</p>
      <button type="button" class="teaching-button primary" :disabled="busy" @click="loadInitial">重新读取</button>
    </section>
    <p v-else-if="!state.access && state.loading" class="teaching-loading" role="status">正在读取考勤权限…</p>
    <section v-else-if="state.access && !state.access.enabled" class="teaching-empty">
      <h2>教学考勤未开放</h2>
      <p>个人课表可继续使用。</p>
      <RouterLink to="/timetable">回到我的课表</RouterLink>
    </section>
    <section v-else-if="rollCallRequested && state.access && !state.access.views.includes('TEACHER')" class="teaching-empty" role="status">
      <h2>当前账号还不能点名</h2>
      <p>需通过教师审核并绑定任课课程。</p>
      <RouterLink to="/account#teaching-identity">核对本人的教学身份</RouterLink> · <RouterLink to="/zhongde-attendance">查看原有授权视图</RouterLink>
    </section>
    <template v-else-if="state.access && (ownStudentDesk ? !state.access.views.includes('STUDENT') : !state.access.views.length && !adminTools)">
      <TeachingSelectionPanel v-if="auth.user?.schoolId===1" attendance-entry class="teaching-identity" @bound="loadInitial" />
      <section v-else class="teaching-empty">
        <h2>先关联学籍</h2>
        <p>关联后可以查本人考勤、提交请假。</p>
        <RouterLink to="/account#student-identity">去关联学籍</RouterLink>
      </section>
    </template>
    <template v-else-if="state.access?.views.length">

      <p v-if="studentWorkspace && academic.banner" class="apple-sync-banner" :class="{ 'has-warning': academic.warning }" role="status">
        <span>{{ academic.banner }}</span>
        <button type="button" @click="academic.banner = ''">知道了</button>
      </p>

      <nav v-if="studentWorkspace" class="student-attendance-actions" aria-label="学生考勤与学业导航">
        <div class="student-check-in-links" :class="{ 'with-night': state.access.nightRollCallEnabled }">
          <a class="student-check-in-entry" :href="classCheckInUrl()" aria-labelledby="student-class-entry" :aria-disabled="busy" @click="openAttendanceCheckIn">
            <span class="entry-icon" aria-hidden="true"><FullScreen /></span>
            <span class="entry-copy"><strong id="student-class-entry">课堂签到</strong><small>按老师发起的方式签到</small></span>
            <ArrowRight class="entry-arrow" aria-hidden="true" />
          </a>
          <a v-if="state.access.nightRollCallEnabled" class="student-check-in-entry night-entry" href="/zhongde-attendance/night-roll-call?view=STUDENT"
            aria-labelledby="student-night-entry" aria-describedby="student-night-entry-detail" :aria-disabled="busy" @click="openAttendanceCheckIn">
            <span class="entry-icon" aria-hidden="true"><Moon /></span>
            <span class="entry-copy"><strong id="student-night-entry">晚点名</strong><small id="student-night-entry-detail">每天 21:00–22:30 · 校内打卡</small></span>
            <ArrowRight class="entry-arrow" aria-hidden="true" />
          </a>
        </div>
        <div class="apple-segmented-control" role="group" aria-label="考勤与学业功能切换">
          <button v-for="(label,section) in studentActions" :key="section" type="button" :aria-pressed="studentSection===section" :disabled="busy" @click="changeStudentSection(section)">
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path v-if="section==='records'" d="M4 7h16v13H4zM8 4v5m8-5v5m-8 6 3 3 5-5"/>
              <path v-else-if="section==='exams'" d="M5 4h14v16H5zM8 9h8M8 13h5M8 17h3"/>
              <path v-else-if="section==='grades'" d="M4 19h16M7 15v-4M12 15V7M17 15v-6"/>
              <path v-else d="M8 20H5V4h14v6M8 8h8M8 12h5m-1 6 6-6 3 3-6 6h-3z"/>
            </svg>
            {{ label }}
          </button>
        </div>
      </nav>
      <Transition name="apple-stage-fade" mode="out-in">
        <StudentExamsPanel
          v-if="studentWorkspace && studentSection === 'exams'"
          key="student-exams"
          :exams="academic.data?.exams"
          :grades="academic.data?.grades"
          :extras="academic.data?.extras"
          :loading="academic.loading"
          :error="academic.error"
          @sync="academicSyncOpen = true"
          @retry="loadAcademicRecords"
          @open-grades="changeStudentSection('grades')"
        />
        <StudentGradesPanel
          v-else-if="studentWorkspace && studentSection === 'grades'"
          key="student-grades"
          :grades="academic.data?.grades"
          :extras="academic.data?.extras"
          :current-semester-name="academic.data?.exams?.semesterName || ''"
          :loading="academic.loading"
          :error="academic.error"
          @sync="academicSyncOpen = true"
          @retry="loadAcademicRecords"
        />
        <div v-else-if="studentWorkspace && studentSection === 'leave'" key="student-leave" class="apple-leave-stage">
          <div class="apple-leave-switch" role="group" aria-label="请假功能切换">
            <button type="button" :aria-pressed="studentLeaveTab === 'apply'" :disabled="busy" @click="changeStudentLeaveTab('apply')">按天请假</button>
            <button type="button" :aria-pressed="studentLeaveTab === 'requests'" :disabled="busy" @click="changeStudentLeaveTab('requests')">申请进度</button>
          </div>
          <Transition name="apple-stage-fade" mode="out-in">
            <StudentLeaveAssistant v-if="studentLeaveTab === 'apply'" key="leave-apply" :owner="owner" :query="studentLeaveQuery" standalone @busy="panelBusy=$event" @dirty="panelDirty=$event" @updated="attentionRefresh++" />
            <TeachingRequestsPanel v-else-if="!focused && !recordsRequested && state.access?.views.includes(view)" key="leave-requests" :owner="owner" :view="view" :disabled="baseBusy || dirty || panelBusy || panelDirty" :refresh="attentionRefresh" simple @open="select" @updated="correctionUpdated" @busy="requestBusy=$event" @dirty="requestDirty=$event" />
          </Transition>
        </div>
      </Transition>
      <TeachingRequestsPanel v-if="!studentWorkspace && !focused && !recordsRequested && (requestsRequested || (!teacher && !leadership)) && state.access?.views.includes(view)" :owner="owner" :view="view" :disabled="baseBusy || dirty || panelBusy || panelDirty" :refresh="attentionRefresh" @open="select" @updated="correctionUpdated" @busy="requestBusy=$event" @dirty="requestDirty=$event" />
      <AttendanceRegisterPanel v-if="studentWorkspace && showStudentRecords" v-show="!state.detail" ref="registerPanel" :owner="owner" view="STUDENT" student-semester
        :focus-warning="ownStudentDesk && route.hash === '#' + absenceWarningAnchor" :warning-active="!state.detail"
        :disabled="busy||dirty||correctionDirty" :refresh="attentionRefresh" @lesson="row=>select({id:row.lesson_id})" />

      <section v-if="showCoursePicker" v-show="coursePickerOpen" :id="coursePickerId" class="teacher-course-picker"
        aria-label="查找任课课程" @keydown.esc.stop="closeCoursePicker">
      <nav class="teacher-periods" aria-label="任课课程范围">
        <button v-for="(label,period) in TEACHER_PERIODS" :key="period" type="button" :aria-pressed="teacherPeriod===period" :disabled="busy" @click="changeTeacherPeriod(period)">{{ label }}</button>
      </nav>
      <div v-if="!focused && teacher && state.teacherDay" class="teacher-day-heading">
        <div><span>{{ TEACHER_PERIODS[teacherPeriod] }}</span><time v-if="teacherPeriod==='TODAY'">{{ state.teacherDay.date }}</time><small>{{ state.lessonPage?.total || 0 }} 课次 · 北京时间</small></div>
        <button class="teaching-button" type="button" :disabled="busy" @click="reload">刷新</button>
      </div>
      <form v-if="!focused && teacher && teacherPeriod!=='TODAY' && state.teacherDay" class="teaching-filters teacher-range-filters" aria-label="任课课程日期筛选" @submit.prevent="reload">
        <label>开始日期<DateField v-model="from" :disabled="busy" :min="teacherPeriod==='FUTURE'?addDays(state.teacherDay.date,1):undefined" :max="teacherPeriod==='HISTORY'?addDays(state.teacherDay.date,-1):undefined" required /></label>
        <label>结束日期<DateField v-model="to" :disabled="busy" :min="from" :max="teacherPeriod==='HISTORY'&&addDays(from||state.teacherDay.date,30)>=state.teacherDay.date?addDays(state.teacherDay.date,-1):addDays(from||state.teacherDay.date,30)" required /></label>
        <label class="teaching-search">筛选课程<input v-model="search" type="search" maxlength="100" placeholder="课程或班级" :disabled="busy" /></label>
        <button class="teaching-button" :disabled="busy">查询</button>
      </form>
      <p v-if="!focused && teacher && teacherPeriod==='HISTORY'" class="roll-call-hint">当天记录在“今天”查看。</p>
      <section v-if="!focused && teacher && state.teacherDay?.reminders.length" class="teacher-day-reminders" aria-label="课前十分钟站内提醒">
        <div role="status"><span class="reminder-indicator" aria-hidden="true"></span>即将上课 · 点名名单已备好</div>
        <button v-for="lesson in state.teacherDay.reminders" :key="lesson.id" type="button" :disabled="busy" @click="select(lesson)"><span><strong>{{ lesson.course }}</strong><small>{{ teachingClock(lesson.startsAt) }} · {{ lesson.room }} · {{ lesson.className }}</small></span><b>打开名单 ↗</b></button>
      </section>
      <div v-if="state.detail && filtered.length" class="teacher-course-options">
        <button v-for="lesson in filtered" :key="lesson.id" type="button" :disabled="busy" :aria-pressed="lesson.id===state.detail.lesson.id" @click="select(lesson)">
          <strong>{{lesson.course}}</strong><small>{{teachingDate(lesson.startsAt)}} {{teachingClock(lesson.startsAt)}} · {{lesson.className}}</small>
        </button>
      </div>
      <nav v-if="state.detail && state.lessonPage?.totalPages>1" class="roll-call-page-controls" aria-label="课程分页">
        <button type="button" class="teaching-button" :disabled="busy||state.lessonPage.page===0" @click="changeLessonPage(state.lessonPage.page-1)">上一页课程</button>
        <span>{{state.lessonPage.page+1}} / {{state.lessonPage.totalPages}}</span>
        <button type="button" class="teaching-button" :disabled="busy||state.lessonPage.page+1>=state.lessonPage.totalPages" @click="changeLessonPage(state.lessonPage.page+1)">下一页课程</button>
      </nav>
      </section>
      <p v-if="state.error && !canMark" class="teaching-error" role="alert">
        {{ state.error }} <button type="button" :disabled="busy" @click="reload">重新读取</button>
      </p>
      <p v-if="noticeError" class="teaching-error" role="status">{{ noticeError }}</p>
      <AttendanceRegisterPanel ref="registerPanel" v-if="!focused && recordsRequested && !studentWorkspace && state.access?.views.includes(view)" v-show="!state.detail" :owner="owner" :view="view" expanded :initial-filter="registerInitialFilter" :disabled="busy||dirty||correctionDirty" :refresh="attentionRefresh" @absence="openAbsenceFilter($event)" @lesson="row=>select({id:row.lesson_id,studentNumber:row.studentNumber})" />
      <TeachingAnalyticsPanel v-if="!focused && leadership && !recordsRequested && !requestsRequested && state.access?.views.includes(view)"
        id="attendance-summary" :owner="owner" :view="view" :disabled="busy || dirty || correctionDirty" :refresh="attentionRefresh"
        @lesson="row=>select({id:row.lesson_id})" @roster="openAnalyticsRoster">
        <template #warnings>
          <AttendanceThresholdPanel ref="semesterThresholdPanel" :owner="owner" :view="view" :disabled="busy || dirty || correctionDirty"
            :refresh="attentionRefresh" @details="openThresholdDetails" />
        </template>
      </TeachingAnalyticsPanel>
      <AttendanceCockpit id="attendance-summary" v-if="!focused && !recordsRequested && adminTools && !leadership && !teacher && view!=='STUDENT' && summary && state.lessonQuery"
        :counts="summary" :planned="state.lessonPage?.planned"
        :absent-students="state.lessonPage?.summary.absentStudents"
        :from="state.lessonQuery.from" :to="state.lessonQuery.to" :summary-context="summaryContext">
        <template #action><button type="button" :disabled="busy || !state.lessons.length" @click="showCourseRecords">查看课程记录</button></template>
      </AttendanceCockpit>
      <div
        v-else-if="!focused && !recordsRequested && !leadership && !teacher && !studentWorkspace && state.lessons.length && summary"
        class="teaching-summary"
        aria-label="当前查询范围考勤统计"
      >
        <span class="attendance-metric on-time"
          >按时 <strong>{{ summary.onTime }}</strong></span
        ><span class="attendance-metric absent"
          >旷课 <strong>{{ summary.absent }}</strong></span
        ><span class="attendance-metric early-leave"
          >早退 <strong>{{ summary.earlyLeave }}</strong></span
        ><span
          >待点名 <strong>{{ summary.unknown }}</strong></span
        >
        <small>{{ state.lessonPage?'全部筛选课程 · 人次；':'人次；' }}待点名不计旷课<span v-if="summary.late || summary.excused"> · 迟到 {{ summary.late }}，请假 {{ summary.excused }}</span></small>
      </div>
      <p v-if="!studentWorkspace && state.loading && !state.lessons.length" class="teaching-loading" role="status">
        正在读取授权范围内的课程…
      </p>
      <div v-else-if="showStudentRecords && (!recordsRequested||state.detail) && ((!studentWorkspace && !leadership && !(teacher && requestsRequested)) || state.detail)" id="attendance-records" class="teaching-layout" :class="{ 'focused-lesson': focused || leadership || studentWorkspace || (teacher && !!state.detail), 'with-detail':!!state.detail }">
        <section v-if="!studentWorkspace && !focused && !leadership && !(teacher && state.detail)" ref="lessonList" class="lesson-list" tabindex="-1" aria-label="课程安排">
          <nav v-if="state.lessonPage && state.lessonPage.totalPages>1" class="roster-pagination" aria-label="课程分页">
            <span>共 {{ state.lessonPage.total }} 项课程 · 第 {{ state.lessonPage.page+1 }}/{{ state.lessonPage.totalPages }} 页</span>
            <div>
              <button type="button" class="teaching-button" :disabled="busy || state.lessonPage.page===0" @click="changeLessonPage(state.lessonPage.page-1)">上一页课程</button>
              <button type="button" class="teaching-button" :disabled="busy || state.lessonPage.page+1>=state.lessonPage.totalPages" @click="changeLessonPage(state.lessonPage.page+1)">下一页课程</button>
            </div>
          </nav>
          <p v-if="!state.error && state.lessonQuery && !filtered.length && state.access?.views.length" class="teaching-empty-copy">
            {{
              state.lessons.length || state.lessonQuery?.search
                ? '没有匹配课程，试试其他关键词。'
                : teacher ? (teacherPeriod==='TODAY'?'今天没有已发布的任课课程。':'所选日期没有已发布的任课课程。') : '这段时间没有考勤记录，可以换个日期。'
            }}
          </p>
          <button
            v-for="lesson in filtered"
            :key="lesson.id"
            type="button"
            class="lesson-choice" :class="{ selected:state.detail?.lesson.id===lesson.id }"
            :aria-pressed="state.detail?.lesson.id === lesson.id"
            :disabled="busy"
            @click="select(lesson)"
          >
            <time
              >{{ teachingDate(lesson.startsAt)
              }}<b>{{ teachingClock(lesson.startsAt) }}—{{ teachingClock(lesson.endsAt) }}</b></time
            >
            <strong>{{ lesson.course }}</strong
            ><span>{{ lesson.className }} · {{ lesson.room }}</span
            ><small v-if="!teacher">任课教师 {{ lesson.teacher }}</small>
            <span class="lesson-state">{{
              lesson.cancelled ? '已取消' : lesson.finalized ? '点名完成' : lesson.counts.unknown===0 ? '已记录 · 待完成' : '待点名'
            }}</span>
          </button>
        </section>
        <Transition name="teaching-detail" mode="out-in" @after-enter="focusPendingDetail">
          <section
            v-if="state.detail"
            :key="state.detail.lesson.id"
            class="roll-call"
            :class="{ 'is-teacher-desk': teacher }"
            aria-label="课程考勤"
            :aria-busy="state.saving"
          >
            <header>
              <button v-if="leadership||recordsRequested||studentWorkspace" type="button" class="teaching-button lesson-back" :disabled="busy||dirty||correctionDirty" @click="returnToAttendanceRecords">{{recordsRequested||studentWorkspace?'返回记录':'返回统计'}}</button>
              <h2 ref="detailHeading" tabindex="-1" :aria-label="selectedLabel">{{ state.detail.lesson.course }}</h2>
              <p class="roll-call-lesson-meta">
                {{ state.detail.lesson.className }}<template v-if="state.detail.lesson.room"> · {{ state.detail.lesson.room }}</template>
                <template v-if="state.detail.plannedPeriods"> · {{ state.detail.plannedPeriods }} 课时</template>
                <template v-if="!teacher"> · 任课教师 {{ state.detail.lesson.teacher }}</template>
              </p>
              <div class="roll-call-lesson-row">
                <p>{{ teachingDate(state.detail.lesson.startsAt) }} ·
                  {{ teachingClock(state.detail.lesson.startsAt) }}—{{ teachingClock(state.detail.lesson.endsAt) }}</p>
                <button v-if="teacher&&state.detail.lesson.courseId&&!state.detail.lesson.cancelled" type="button"
                  class="teaching-button course-absence-link" aria-label="本课程超 1/3 名单"
                  :disabled="busy||dirty||correctionDirty" @click="openAbsenceFilter($event,state.detail.lesson.courseId,deskClass)">超 1/3 名单</button>
              </div>
            </header>
            <p v-if="focused && !teacher && view !== 'STUDENT'" class="focused-counts">
              待点名 {{ state.detail.lesson.counts.unknown }} 人<small>未点名不计旷课</small>
            </p>
            <p v-if="state.detail.lesson.cancelled" class="teaching-error">
              {{view==='STUDENT'?'此课已取消。保留原记录，不能继续点名。':'本课已取消'}}
            </p>
            <p v-else-if="view==='STUDENT'" class="roll-call-hint">
              {{
                teacher
                  ? ''
                  : view === 'STUDENT'
                    ? '下方只有本人的记录，如有异议请联系任课老师核对。'
                    : ''
              }}
            </p>
            <p v-if="teacher && canMark && !state.detail.canRecordAbsence && !state.detail.lesson.cancelled" class="roll-call-hint">
              开课前 5 分钟可先记按时、迟到与请假；正式开课后可记旷课与早退，上课期间随时可改。
            </p>
            <p v-if="teacher && !canMark && !state.detail.lesson.cancelled" class="roll-call-hint teacher-roll-call-notice">
              <span>
                <span role="status">{{ finalRosterPending ? '已下课，正在同步最终名单。'
                  : rollCallEnded ? '已下课，本节考勤已锁定。'
                  : withinRollCallWindow ? '正在刷新点名状态…' : '还没到点名时间（课前 5 分钟开放）。' }}</span>
                <small v-if="rollCallEnded && !finalRosterPending">学生可在课后提交请假申诉（辅导员审批），其他情况如需修改请联系管理员。</small>
              </span>
              <button
                type="button"
                class="teaching-button"
                :disabled="busy"
                @click="reload"
              >
                刷新
              </button>
            </p>
            <div v-if="teacher" :id="rollCallRosterAnchor" ref="rosterToolbar" class="roll-call-toolbar" tabindex="-1">
              <div v-if="canMark || showDeskClass" class="roster-commands">
                <div v-if="canMark" class="roll-call-primary-actions">
                  <TeacherCheckInControl :owner="owner" :lesson-id="state.detail.lesson.id" :review-disabled="busy || dirty || correctionDirty"
                    @status="syncRosterFromCheckIn" />
                  <button v-if="!state.detail.lesson.finalized && !rosterSearch.trim() && (deskFilter === 'UNKNOWN' || deskFilter === 'ALL')" type="button" class="teaching-button bulk-roll-call"
                    :aria-disabled="bulkDisabled"
                    @click="bulkOnTime">批量到课</button>
                </div>
                <SelectField v-if="showDeskClass" v-model="deskClass" aria-label="点名班级"
                  class="roster-class-choice" :disabled="bulkPending">
                  <option value="">全部班级</option>
                  <option v-if="removedDeskClass" :value="deskClass" disabled>{{ selectedDeskClass.name }}（已移出）</option>
                  <option v-for="item in rosterClasses" :key="item.id" :value="item.id">{{item.name}}</option>
                </SelectField>
              </div>
              <CheckInDeviceReviews v-if="!canMark && !state.detail.lesson.cancelled" :key="state.detail.lesson.id"
                :lesson-id="state.detail.lesson.id" round-id="" :count="0" :round-active="false"
                @closed="closeRosterReceipt" @approved="refreshRosterAfterApproval" />
              <nav class="roll-call-filters" aria-label="点名名单状态">
                <button v-for="(label,status) in ROLL_CALL_FILTERS" :key="status" type="button" :data-filter="status" :aria-pressed="activeDeskFilter===status" @click="activeDeskFilter=status">
                  {{ label }} <span>{{ deskFilterCounts[status] }}</span>
                </button>
              </nav>
              <button ref="rosterSearchButton" class="roll-call-search-toggle" type="button" aria-label="查学生" title="查学生" :aria-expanded="rosterSearchOpen" @click="toggleRosterSearch">
                <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><circle cx="10.5" cy="10.5" r="5.5"/><path d="m15 15 4 4"/></svg>
              </button>
              <label v-if="rosterSearchOpen" class="roll-call-search">
                姓名或学号
                <input ref="rosterSearchInput" v-model="rosterSearch" type="search" maxlength="100" @keydown.esc.prevent.stop="toggleRosterSearch" />
              </label>
              <button v-if="pendingDeviceReviewCount || activeDeskFilter === 'DEVICE_REVIEW'" type="button"
                class="roll-call-review-filter" data-filter="DEVICE_REVIEW"
                :aria-pressed="activeDeskFilter === 'DEVICE_REVIEW'"
                @click="activeDeskFilter = activeDeskFilter === 'DEVICE_REVIEW' ? 'UNKNOWN' : 'DEVICE_REVIEW'">
                待核验 <span>{{ pendingDeviceReviewCount }}</span>
              </button>
              <span class="visually-hidden" role="status" aria-atomic="true">{{ rosterAnnouncement }}</span>
            </div>
            <form v-else-if="state.rosterPage && view!=='STUDENT'" class="roster-pagination" @submit.prevent="rosterPage(0)">
              <label>查找名单<input v-model="rosterSearch" type="search" maxlength="100" placeholder="姓名或学号" :disabled="busy || dirty || correctionDirty" /></label>
              <button class="teaching-button" :disabled="busy || dirty || correctionDirty">查找</button>
              <span>{{ state.rosterPage.search ? '匹配' : '本课名单' }} {{ state.rosterPage.total }} 人 · 本课待点名 {{ state.detail.lesson.counts.unknown }} 人</span>
              <div v-if="state.rosterPage.totalPages>1"><button type="button" class="teaching-button" :disabled="busy || dirty || correctionDirty || state.rosterPage.page===0" @click="rosterPage(state.rosterPage.page-1)">上一页</button><span>{{ state.rosterPage.totalPages ? state.rosterPage.page+1 : 0 }}/{{ state.rosterPage.totalPages }}</span><button type="button" class="teaching-button" :disabled="busy || dirty || correctionDirty || state.rosterPage.page+1>=state.rosterPage.totalPages" @click="rosterPage(state.rosterPage.page+1)">下一页</button></div>
              <small v-if="dirty">保存后可翻页</small>
            </form>
            <div ref="rosterWorkflow" class="roll-call-workflow" @focusin="revealRosterFocus($event.target)">
            <div v-if="teacher && !visibleRoster.length" class="roll-call-filter-empty">
              <span :role="rosterQuery || removedDeskClass || activeDeskFilter === 'DEVICE_REVIEW' ? undefined : 'status'">{{ deskEmpty }}</span>
              <button v-if="rosterQuery && rosterMatches.length" type="button" class="teaching-button" @click="showAllRosterMatches">
                查看全部 {{ rosterMatches.length }} 人
              </button>
              <button v-else-if="deskFilter === 'UNKNOWN' && classRoster.length && canMark" type="button" class="teaching-button" @click="activeDeskFilter = 'ALL'">
                查看全部名单（可随时更正）
              </button>
            </div>
            <ol ref="rosterList" class="roll-call-list">
              <li v-for="entry in visibleRoster" :key="entry.studentId" :data-student-id="entry.studentId" :data-status="marks[entry.studentId] || entry.status" :class="{'is-approved-leave':entry.leaveApproved,'is-draft-dirty':hasDraftChange(entry),'is-recording':instantState.choices[entry.studentId],'is-unconfirmed':instantState.blocked&&instantState.choices[entry.studentId]}">
                <div class="student-label">
                  <strong>{{ entry.name }}</strong
                  ><span>{{ sourceText(entry.studentNumber,'学号待核对') }}<template v-if="teacher&&rosterClasses.length>1&&!deskClass"> · {{ entry.className }}</template></span>
                  <small v-if="teacher && canMark && !entry.leaveApproved && (hasDraftChange(entry) || activeDeskFilter !== 'UNKNOWN' || instantState.choices[entry.studentId])" class="row-save-state" :class="{ 'is-draft-badge': hasDraftChange(entry) }">
                    {{ hasDraftChange(entry) ? `未保存：${rowMarkLabel(entry)}` : instantState.choices[entry.studentId] ? instantState.reconciling ? '正在核对…' : instantState.blocked ? '待核对' : '保存中…' : rowMarkLabel(entry) }}<template v-if="!hasDraftChange(entry) && !instantState.choices[entry.studentId] && entry.currentCheckIn"> · 本人签到</template><template v-else-if="!hasDraftChange(entry) && !instantState.choices[entry.studentId] && instantState.saved[entry.studentId] === entry.status"> · 已保存</template>
                  </small>
                  <small v-if="entry.offlineLeaveState" class="offline-leave-source">{{ OFFLINE_LEAVE_LABELS[entry.offlineLeaveState] }}</small>
                  <small v-if="entry.deviceReviewPending && !instantState.choices[entry.studentId]" class="row-save-state">待设备核验</small>
                </div>
                <div v-if="teacher && canMark && !entry.leaveApproved && entry.offlineLeaveState !== 'CONFIRMED' && !state.detail.lesson.cancelled" class="quick-marks" role="group"
                  :aria-label="`${entry.name}的考勤状态`" aria-description="迟到、早退各记 1 课时，旷课按本次课时记录">
                  <button v-for="choice in instantOptions" :key="choice.value" type="button" class="quick-mark" :data-status="choice.value" :aria-pressed="markSelected(entry,choice.value)" :aria-label="`${entry.name}：${choice.label}`" :title="choice.value==='EXCUSED'?'登记本课次线下请假':choice.value==='ABSENT'&&state.detail.plannedPeriods?`全缺 · ${state.detail.plannedPeriods} 课时`:undefined" :disabled="markBlocked || !canSelectAttendanceStatus(state.detail,choice.value)" @click="markStudent(entry.studentId,choice.value)">
                    <svg v-if="markSelected(entry,choice.value)" viewBox="0 0 16 16" fill="none" aria-hidden="true"><path d="m3 8 3 3 7-7" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" /></svg>{{ choice.label }}
                  </button>
                  <PartialAbsenceControl v-if="state.detail.plannedPeriods>2&&state.detail.canRecordAbsence" class="quick-partial" :name="entry.name" :planned="state.detail.plannedPeriods" :selected="shownPeriods(entry)" :disabled="markBlocked" @mark="markStudent(entry.studentId,'ABSENT',$event)" />
                  <button v-if="hasDraftChange(entry)" type="button" class="quick-mark quick-mark-revert" :disabled="busy" @click="revertStudentDraft(entry)">撤销</button>
                </div>
                <div v-else-if="leadership && entry.offlineLeaveState && !state.detail.lesson.cancelled" class="offline-leave-review-actions">
                  <button v-if="entry.offlineLeaveState==='PENDING'" type="button" class="teaching-button"
                    :disabled="busy||dirty||correctionDirty" @click="openOfflineReview(entry,'CONFIRM')">核实请假</button>
                  <button type="button" class="teaching-button" :disabled="busy||dirty||correctionDirty"
                    @click="openOfflineReview(entry,'ABSENT')">改为旷课</button>
                </div>
                <span v-else class="attendance-state" :class="entry.status.toLowerCase()">
                  {{ entry.leaveApproved ? '请假已获批' : entry.offlineLeaveState === 'CONFIRMED' ? '线下请假已核实' : rowMarkLabel(entry) }}<template v-if="teacher && !instantState.choices[entry.studentId] && entry.currentCheckIn"> · 本人签到</template>
                </span>
              </li>
            </ol>
            <nav v-if="teacher && deskPages > 1" class="roll-call-page-controls roster-paging" aria-label="名单翻页">
              <button type="button" class="teaching-button" :disabled="busy || correctionDirty || currentDeskPage === 0" @click="changeDeskPage(currentDeskPage - 1)">上一页</button>
              <span aria-live="polite" aria-atomic="true">第 {{ currentDeskPage + 1 }} / {{ deskPages }} 页</span>
              <button type="button" class="teaching-button" :disabled="busy || correctionDirty || currentDeskPage + 1 >= deskPages" @click="changeDeskPage(currentDeskPage + 1)">下一页</button>
            </nav>
            <section
              v-if="teacher && (canMark || instantState.pending || instantState.error || state.writeBlocked || bulkResult)"
              ref="rollCallActions"
              class="roll-call-actions"
              aria-label="点名进度"
            >
              <div class="roll-call-confirmation">
                <div :id="`${bulkDialogId}-receipt`" ref="receiptRegion" class="instant-progress" role="status" aria-atomic="true" :data-receipt="receiptState" tabindex="-1">
                  <strong>{{ state.detail.lesson.finalized ? (canMark ? '本课已点完 · 课中随时可改' : '本课点名已完成') : `${bulkResult?.needsSync ? '上次同步' : '本课已记'} ${confirmedRecorded} / ${rosterTotal} 人` }}</strong>
                  <span v-if="receiptState !== 'error' || !(instantState.error || state.error)" class="roll-call-receipt" :title="receiptState === 'saved' && savedTime ? savedTime : undefined">
                    <svg v-if="receiptState === 'saved'" viewBox="0 0 16 16" fill="none" aria-hidden="true">
                      <path d="m3 8 3 3 7-7" pathLength="1" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
                    </svg>
                    <span><span v-if="bulkReceiptScope">{{ bulkReceiptScope }} · </span><span>{{ receiptLabel }}</span></span>
                  </span>
                </div>
                <button v-if="instantState.blocked" type="button" class="teaching-button primary" :disabled="instantState.busy" @click="reconcileMarks">{{ instantState.busy ? '正在核对…' : '核对并重试' }}</button>
                <button v-else-if="state.writeBlocked" type="button" class="teaching-button" :disabled="busy" @click="readRosterPage(state.rosterPage?.page ?? 0, state.rosterPage?.search ?? '')">刷新最新名单</button>
                <button v-else-if="bulkResult?.needsSync" ref="bulkRetryButton" type="button" class="teaching-button" :disabled="busy"
                  :aria-describedby="`${bulkDialogId}-receipt`" @click="retryBulkRoster">
                  {{ bulkStage === 'reading' ? '正在核对…' : bulkResult.attempt
                    ? (canMark && !bulkResult.attempt.saved ? '核对并重试' : '核对回执')
                    : '核对名单' }}
                </button>
                <div v-else-if="canMark && changedDraftCount > 0" class="roll-call-draft-buttons">
                  <button type="button" class="teaching-button" :disabled="busy" @click="discardDraftMarks">放弃修改</button>
                  <button type="button" class="teaching-button primary" :disabled="busy || markBlocked" @click="saveDraftMarks">{{ state.saving ? '正在保存…' : `保存修改 (${changedDraftCount})` }}</button>
                </div>
                <button v-else-if="canMark && !remainingUnknown && !state.detail.lesson.finalized" type="button" class="teaching-button primary"
                  :disabled="busy || markBlocked || instantState.pending > 0" @click="saveCurrentRollCall">{{ state.saving ? '正在保存…' : '保存本次点名' }}</button>
              </div>
              <progress v-if="rosterTotal" class="roll-call-meter" :value="confirmedRecorded" :max="rosterTotal"
                aria-label="本课点名进度"></progress>
              <p v-if="instantState.error" class="teaching-error" role="alert">{{ instantState.error }}</p>
              <p v-if="state.error" class="teaching-error" role="alert">{{ state.error }}</p>
              <div v-if="bulkReceiptCheckFailed || showBulkUndo || pageFillCount && rosterSearch.trim() || pageFillUndo?.confirmed && pageFillUndo.studentIds.length" class="page-fill-actions">
                <button v-if="bulkReceiptCheckFailed" type="button" class="teaching-button" :disabled="busy"
                  :aria-describedby="`${bulkDialogId}-receipt`" @click="checkBulkReceipt">核对批量回执</button>
                <button v-if="showBulkUndo" ref="bulkUndoButton" type="button" class="teaching-button page-fill-undo" :aria-disabled="bulkUndoBlocked"
                  :aria-describedby="`${bulkDialogId}-receipt`" @click="undoLastBulk">撤销本次批量</button>
                <button v-if="pageFillCount && rosterQuery" ref="pageFillAction" type="button" class="teaching-button" :disabled="busy||markBlocked" @click="fillPageOnTime">本页待点名 {{ pageFillCount }} 人记为到课</button>
                <button v-if="pageFillUndo?.confirmed && pageFillUndo.studentIds.length" type="button" class="teaching-button page-fill-undo" :aria-disabled="undoPageFillBlocked" @click="undoPageFill">撤销本页批量</button>
              </div>
              <p v-if="savedNotice" class="teaching-saved" role="status">{{ savedNotice }}</p>
            </section>
            </div>
            <AttendanceCorrectionsPanel v-if="state.access?.views.includes(view)" :owner="owner" :detail="state.detail" :view="view" :disabled="baseBusy || dirty || requestBusy || requestDirty" @busy="panelBusy=$event" @dirty="panelDirty=$event" @updated="correctionUpdated" />
            <TeachingAuditPanel v-if="adminTools" :owner="owner" :lesson-id="state.detail.lesson.id" :view="view" :revision="state.detail.lesson.revision" />
          </section>
          <section v-else-if="state.lessons.length&&!studentWorkspace" class="teaching-selection-empty">
            <h2>{{ state.loading ? '正在读取名单' : '选一节课' }}</h2>
            <p>
              {{ teacher ? '选择节次后点名' : '查看本节考勤' }}
            </p>
          </section>
        </Transition>
      </div>
      <TeachingChangeNotices v-if="studentWorkspace && showStudentRecords" ref="changeNotices" :owner="owner" :disabled="busy" hide-empty @open="openChangedLesson" @new-change="incomingLessonChange" />
      <AttendanceAttentionPanel v-if="!focused && teacher && requestsRequested && state.access?.views.includes(view)" id="attendance-summary" :owner="owner" :view="view" :disabled="busy || dirty || correctionDirty" :refresh="attentionRefresh" @open="select" />
      <StudentAcademicSyncDialog
        v-if="studentWorkspace"
        :open="academicSyncOpen"
        :default-username="auth.user?.studentNumber || ''"
        @close="academicSyncOpen = false"
        @synced="handleAcademicSynced"
      />
      <template v-if="!focused && !recordsRequested && teacher && state.access?.views.includes('TEACHER')">
        <RouterLink v-if="!requestsRequested" class="teacher-secondary-link" to="/zhongde-attendance?view=TEACHER&tool=requests">查看请假与更正 ↗</RouterLink>
        <RouterLink v-else class="teacher-secondary-link" to="/zhongde-attendance?view=TEACHER&tool=roll-call">返回点名 ↗</RouterLink>
        <AttendanceRegisterPanel ref="registerPanel" :owner="owner" view="TEACHER" corner-only :disabled="busy||dirty||correctionDirty" :refresh="attentionRefresh" @absence="openAbsenceFilter($event)" @lesson="row=>select({id:row.lesson_id,studentNumber:row.studentNumber})" />
      </template>

    </template>
    <ScheduleExportPanel v-if="!focused && !recordsRequested && !teacher && !leadership && !studentWorkspace" ref="scheduleFiles" :owner="owner" :preferred-view="auth.user?.role==='ADMIN'?'ADMIN':view" :active="!busy&&!dirty" :from="from" :to="to" />
    <TeachingGovernancePanel v-if="!focused && !recordsRequested && adminTools && state.access?.governanceEnabled && view" :key="workflow?.tool==='evidence'?workflowKey:`evidence-${owner}-${view}`" :owner="owner" :preferred-view="view" :active="!busy && !dirty" :preset="workflow?.tool==='evidence'?workflow:null" />
    <AdminTeachingPanel v-if="!focused && !recordsRequested && adminTools" :workflow="workflow" @saved="configurationSaved" />
    <dialog ref="bulkDialog" class="bulk-confirmation attendance-action-sheet" :aria-labelledby="`${bulkDialogId}-title`"
      :aria-describedby="`${bulkDialogId}-scope ${bulkDialogId}-details`" @cancel.prevent="dismissBulkDialog()"
      @close="finishBulkDialog($event.currentTarget.returnValue)">
      <header class="bulk-sheet-header">
        <span class="bulk-sheet-icon"><CircleCheck aria-hidden="true" /></span>
        <div>
          <h1 :id="`${bulkDialogId}-title`">批量登记到课</h1>
          <p :id="`${bulkDialogId}-scope`">{{ state.detail?.lesson.course }} · {{ bulkConfirmation?.className }}</p>
        </div>
      </header>
      <div :aria-busy="bulkPreviewChecking">
        <dl class="bulk-preview-counts">
          <div class="bulk-preview-pending">
            <dt>本次登记</dt>
            <dd>{{ bulkConfirmation?.preview.count }} <span>人</span></dd>
          </div>
          <div v-if="bulkImpact">
            <dt>保留原记录</dt>
            <dd>{{ bulkImpact.total }} <span>人</span></dd>
          </div>
        </dl>
        <ul v-if="bulkImpact?.details.length" class="bulk-preview-breakdown" aria-label="保留的考勤记录">
          <li v-for="item in bulkImpact.details" :key="item.status">{{ item.label }} <strong>{{ item.count }}</strong></li>
        </ul>
      </div>
      <button v-if="bulkReviewCount" type="button" class="bulk-preview-reviews" :disabled="!canOpenBulkReviews"
        @click="dismissBulkDialog('device-review')">
        <span><strong>{{ bulkReviewCount }} 人待设备核验</strong><small>保留待点名 · 查看名单</small></span>
        <ArrowRight aria-hidden="true" />
      </button>
      <div class="bulk-preview-feedback">
        <p :id="`${bulkDialogId}-details`" role="status" aria-atomic="true">{{ bulkDialogMessage }}</p>
        <button v-if="canMark && bulkConfirmation?.error" ref="bulkPreviewRefreshButton" type="button" class="bulk-preview-refresh"
          :aria-disabled="bulkConfirmation.refreshing" @click="refreshBulkPreview(true)">更新人数</button>
      </div>
      <form method="dialog" @submit.prevent="captureBulkApproval">
        <button ref="bulkDialogCancelButton" type="submit" value="cancel" class="teaching-button" autofocus>取消</button>
        <button ref="bulkDialogConfirmButton" type="submit" value="confirm" class="teaching-button primary bulk-preview-confirm" :disabled="!canConfirmBulkPreview">
          {{ bulkConfirmation?.preview.count ? `登记 ${bulkConfirmation.preview.count} 人到课` : '登记到课' }}
        </button>
      </form>
    </dialog>
  </main>
</template>

<style scoped>
.teaching-page :deep(.teaching-identity.selection-panel){width:100%;max-width:620px;box-sizing:border-box;border-color:var(--page-line);background:var(--attendance-card,#fff);box-shadow:var(--attendance-shadow);--academic-proof-muted:var(--cinema-muted)}
.admin-settings-bar{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px 16px;margin:0 0 20px;padding:12px 16px;border:1px solid #d5e2dc;border-radius:14px;background:#f2f8f5;color:#1d362d;font-size:13px}
.admin-settings-bar>div{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.admin-settings-bar a{display:inline-flex;align-items:center;min-height:36px;padding:0 12px;border-radius:9px;background:#ffffff;border:1px solid #d2ddd8;color:#176653;font-weight:580;text-decoration:none}
.admin-settings-bar a:hover{background:#e7f3ee}
.answer-handoff{max-width:960px;margin-inline:auto}.answer-handoff-scope{margin:0 0 24px;color:var(--assistant-muted,#58667a);font-size:14px;line-height:1.7;overflow-wrap:anywhere}.answer-handoff-details{margin-top:28px}.answer-handoff-details h2{font-size:20px;margin:0 0 12px}.answer-handoff-rows{list-style:none;margin:0;padding:0}.answer-handoff-rows li{padding-block:18px;border-bottom:1px solid var(--assistant-line,#d8e0e9);overflow-wrap:anywhere}.answer-handoff-rows strong{font-size:16px;line-height:1.6}.answer-handoff-rows p,.answer-handoff-details>p{font-size:14px;line-height:1.7;color:var(--assistant-muted,#58667a);margin:6px 0}.answer-handoff-rows dl{display:flex;flex-wrap:wrap;gap:8px 18px;margin:10px 0 0;font-size:14px}.answer-handoff-rows dl>div{display:flex;gap:6px;align-items:baseline}.answer-handoff-rows dt{color:var(--assistant-muted,#58667a)}.answer-handoff-rows dd{margin:0;font-weight:600;font-variant-numeric:tabular-nums}.answer-handoff-rows [data-mark=absent] dd{color:#922f4a}.answer-handoff-rows [data-mark=excused] dd{color:#66458a}.answer-handoff a,.answer-handoff-error button{display:inline-flex;align-items:center;min-height:44px}.answer-handoff a:focus-visible{outline:2px solid currentColor;outline-offset:3px}.answer-handoff-error{padding-block:16px;line-height:1.7}
.staff-shortcuts{flex-wrap:wrap}
.staff-shortcuts button{min-height:44px;padding:8px 16px;border:1px solid transparent;border-radius:10px;background:var(--assistant-soft,#e3f3ef);color:var(--assistant-accent,#216b58);font:inherit;font-size:14px;cursor:pointer}
.staff-shortcuts button:focus-visible{outline:2px solid currentColor;outline-offset:2px}
.staff-shortcuts button:disabled{opacity:.55;cursor:default}
.roll-call-lesson-meta,
.roll-call-lesson-row { grid-column: 1 / -1; }
.roll-call-lesson-row { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 0 8px; }
.roll-call-lesson-row > p { min-width: 0; }
.roll-call-lesson-row > .course-absence-link { min-height: 44px; margin: 0; padding: 5px 8px; font-size: 12px; }
.roll-call-primary-actions{display:flex;flex-wrap:wrap;gap:8px;margin-block:12px}
.roll-call-primary-actions a{display:inline-flex;align-items:center;gap:7px;text-decoration:none}
.roll-call-primary-actions svg{width:16px;height:16px;flex:none}
.bulk-roll-call[aria-disabled="true"], .page-fill-undo[aria-disabled="true"] { opacity: .56; cursor: default; transform: none; }
.bulk-confirmation {
  box-sizing: border-box;
  inline-size: min(28rem, calc(100% - 2rem));
  max-inline-size: none;
  max-block-size: calc(100vh - 2rem);
  max-block-size: calc(100dvh - 2rem);
  margin: auto;
  padding: clamp(1rem, 4vw, 1.5rem);
  border: 1px solid var(--page-line);
  border-radius: 1.25rem;
  background: var(--page-paper, #fff);
  color: var(--page-ink, #24213a);
  box-shadow: 0 14px 46px #231b3a2c;
  overflow: auto;
}
.bulk-sheet-header { display: flex; align-items: center; gap: .75rem; margin-block-end: 1.125rem; }
.bulk-sheet-header > div { min-inline-size: 0; }
.bulk-sheet-icon {
  display: grid;
  place-items: center;
  flex: none;
  inline-size: 2.75rem;
  block-size: 2.75rem;
  border-radius: .875rem;
  color: var(--page-accent, #4e3969);
  background: var(--page-soft, #eee9f6);
}
.bulk-sheet-icon svg { inline-size: 1.4rem; block-size: 1.4rem; }
.bulk-sheet-header h1 { margin: 0; font-size: 1.25rem; line-height: 1.3; text-wrap: balance; }
.bulk-sheet-header p {
  margin: .25rem 0 0;
  color: var(--page-muted, #575166);
  font-size: .8125rem;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.bulk-preview-counts { display: flex; flex-wrap: wrap; gap: .5rem; margin: 0; }
.bulk-preview-counts > div {
  flex: 1 1 7.25rem;
  padding: .6875rem .875rem;
  border-radius: .875rem;
  background: var(--page-wash, #f5f3f7);
}
.bulk-preview-counts > .bulk-preview-pending {
  color: var(--page-accent, #4e3969);
  background: var(--page-soft, #eee9f6);
}
.bulk-preview-counts dt { font-size: .8125rem; line-height: 1.5; }
.bulk-preview-counts dd {
  margin: .125rem 0 0;
  font-size: 1.875rem;
  line-height: 1.15;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.bulk-preview-counts dd span { font-size: .8125rem; font-weight: 500; }
.bulk-preview-breakdown {
  display: flex;
  flex-wrap: wrap;
  gap: .375rem .5rem;
  margin: .625rem 0 0;
  padding: 0;
  list-style: none;
}
.bulk-preview-breakdown li {
  padding: .25rem .5rem;
  border: 1px solid var(--page-line, #ded9e6);
  border-radius: .45rem;
  font-size: .8125rem;
  line-height: 1.3;
}
.bulk-preview-breakdown strong { font-variant-numeric: tabular-nums; }
.bulk-confirmation:modal { overscroll-behavior: contain; }
.bulk-confirmation::backdrop { overflow: hidden; overscroll-behavior: contain; }
.bulk-preview-reviews {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: .75rem;
  width: 100%;
  margin-block-start: .75rem;
  padding: .625rem .75rem;
  border: 1px solid var(--page-line, #ded9e6);
  border-radius: .75rem;
  background: var(--page-paper, #fff);
  color: var(--page-ink, #24213a);
  font: inherit;
  text-align: start;
  cursor: pointer;
}
.bulk-preview-reviews:disabled { opacity: .6; cursor: default; }
.bulk-preview-reviews strong { display: block; font-size: .9375rem; font-variant-numeric: tabular-nums; }
.bulk-preview-reviews small { display: block; margin-block-start: .125rem; color: var(--page-muted, #575166); }
.bulk-preview-reviews svg { flex: none; inline-size: 1rem; block-size: 1rem; color: var(--page-accent, #4e3969); }
.bulk-preview-feedback { display: flex; flex-wrap: wrap; align-items: center; gap: .25rem .5rem; min-block-size: 44px; margin-block: .375rem; }
.bulk-preview-feedback p { flex: 1 1 11rem; margin: 0; color: var(--page-muted, #575166); font-size: .875rem; line-height: 1.5; text-wrap: pretty; }
.bulk-preview-refresh {
  padding: .25rem .375rem;
  border: 0;
  background: transparent;
  color: var(--page-accent, #4e3969);
  font: inherit;
  font-size: .875rem;
  text-decoration: underline;
  cursor: pointer;
}
.bulk-preview-refresh[aria-disabled="true"] { opacity: .56; cursor: default; }
.bulk-confirmation form { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: .5rem; }
.bulk-confirmation button { min-block-size: 44px; min-inline-size: 44px; }
.bulk-confirmation form > .teaching-button { margin: 0; width: auto; min-height: 48px; white-space: normal; }
.bulk-confirmation form > .teaching-button:is(:hover, :active) { transform: none; }
.bulk-confirmation button:focus-visible { outline: 2px solid var(--page-accent, #4e3969); outline-offset: 2px; }
@media (max-width: 640px) {
  .bulk-confirmation {
    inset-block: auto 0;
    inline-size: min(100%, 30rem);
    max-block-size: calc(100vh - 2rem);
    max-block-size: calc(100dvh - max(2rem, env(safe-area-inset-top, 0px)));
    margin-block: 0;
    padding-inline: max(1rem, env(safe-area-inset-left, 0px)) max(1rem, env(safe-area-inset-right, 0px));
    padding-block-end: max(1rem, env(safe-area-inset-bottom, 0px));
    border-radius: 1.5rem 1.5rem 0 0;
  }
  .bulk-confirmation form > .teaching-button { flex: 1 1 4rem; }
  .bulk-confirmation form > .bulk-preview-confirm { flex: 2 1 9rem; }
}
.leadership-query-controls { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; margin: 0 0 16px; }
.leadership-query-controls > span { font-size: 14px; color: var(--assistant-muted, #5d6876); overflow-wrap: anywhere; }
.schedule-file-entry{min-height:44px;padding:10px 16px;font:inherit;font-size:16px;border:1px solid var(--assistant-line,#e2e7ec);border-radius:12px;background:var(--assistant-soft,#eaf2ff);color:var(--assistant-accent,#0b62db);cursor:pointer}
.teaching-workflow-warning{color:var(--assistant-warning,#9a5400);font-size:16px;line-height:1.7;overflow-wrap:anywhere}
.teaching-entry-hint{max-width:65ch;margin:16px 0;color:var(--assistant-muted,#5d6876);font-size:16px;line-height:1.7;overflow-wrap:anywhere}
.quick-marks{display:flex;gap:8px;flex:none}.quick-mark{display:inline-flex;align-items:center;justify-content:center;gap:5px;min-width:76px;min-height:44px;padding:10px 12px;border:1px solid var(--assistant-line,#dbe3ef);border-radius:10px;font:inherit;font-size:15px;font-weight:600;background:var(--assistant-surface,#fff);cursor:pointer;transition:background-color 180ms ease,color 180ms ease,border-color 180ms ease}.quick-mark svg{width:16px;height:16px;flex:none}.quick-mark[data-status='ON_TIME']{color:var(--assistant-success,#187248);background:var(--assistant-success-soft,#e8f7ef);border-color:transparent}.quick-mark[data-status='ABSENT']{color:var(--assistant-danger,#bf303d);background:var(--assistant-danger-soft,#fff0f1);border-color:transparent}.quick-mark[data-status='EARLY_LEAVE']{color:var(--assistant-warning,#a65b00);background:var(--assistant-warning-soft,#fff4de);border-color:transparent}.quick-mark[aria-pressed='true'][data-status='ON_TIME']{background:var(--assistant-success,#187248);color:white}.quick-mark[aria-pressed='true'][data-status='ABSENT']{background:var(--assistant-danger,#bf303d);color:white}.quick-mark[aria-pressed='true'][data-status='EARLY_LEAVE']{background:var(--assistant-warning,#a65b00);color:white}.quick-mark:hover:not(:disabled){filter:brightness(.96)}.quick-mark:disabled{opacity:.45;cursor:not-allowed}.legacy-status{font-size:13px;color:var(--assistant-muted,#5d6876);margin-top:5px}.attendance-metric{padding:9px 13px;border-radius:10px;display:inline-flex;align-items:center;gap:8px}.attendance-metric.on-time{color:var(--assistant-success);background:var(--assistant-success-soft)}.attendance-metric.absent{color:var(--assistant-danger);background:var(--assistant-danger-soft)}.attendance-metric.early-leave{color:var(--assistant-warning);background:var(--assistant-warning-soft)}.teaching-summary .attendance-metric strong{color:inherit;font-size:24px}.attendance-state.early_leave{color:var(--assistant-warning)}.teaching-page .roll-call header{padding:20px 22px;border-radius:16px;background:var(--assistant-soft)}.teaching-page .roll-call-list{margin-top:24px}.teaching-page .roll-call-list li{padding-block:17px}.teaching-page .teaching-button.primary{box-shadow:0 3px 8px rgb(11 98 219 / 16%)}
@media(max-width:760px){.roll-call-list li{flex-wrap:wrap}.quick-marks{width:100%}.quick-mark{flex:1;font-size:16px}.teaching-page .roll-call header{padding:18px}.student-label span{font-size:14px}}
@media(prefers-reduced-motion:reduce){.quick-mark{transition:none}.quick-mark:active:not(:disabled){transform:none}}
.roster-pagination{display:flex;gap:12px;align-items:center;flex-wrap:wrap;margin-block:24px 12px;font-size:14px;color:var(--assistant-muted,#5d6876)}.roster-pagination label{display:grid;gap:6px;min-width:0;flex:1 1 180px}.roster-pagination input{font:inherit;font-size:16px;min-height:44px;box-sizing:border-box;max-width:100%;color:var(--assistant-ink,#29323c);border:1px solid var(--assistant-line,#e2e7ec);border-radius:12px;padding:9px 12px;background:var(--assistant-surface,#fff)}.roster-pagination div{display:flex;gap:12px;align-items:center}.roster-pagination small{flex-basis:100%;font-size:14px;color:var(--assistant-warning,#8b5e14)}
.teaching-page {
  max-width: 1240px;
  color: var(--assistant-ink, #29323c);
  font-family: -apple-system, BlinkMacSystemFont, 'SF Pro Text', 'PingFang SC', sans-serif;
  font-size: 16px;
  line-height: 1.65;
}
.teaching-layout.focused-lesson {
  display: block;
  max-width: 820px;
}
.focused-counts {
  font-size: 14px;
  margin: 18px 0;
  color: var(--assistant-muted, #5d6876);
  font-variant-numeric: tabular-nums;
}
.focused-counts small {
  display: block;
  font-size: 12px;
  margin-top: 4px;
}
.teaching-heading > a {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  color: var(--assistant-accent, #536f90);
  text-underline-offset: 4px;
  white-space: nowrap;
}
.teaching-heading.focused-heading {
  align-items: flex-start;
  flex-direction: column;
  gap: 14px;
  margin-bottom: 24px;
}
.teaching-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  margin-bottom: 30px;
}
h1 {
  font-size: 30px;
  line-height: 1.25;
  font-weight: 600;
  letter-spacing: -0.03em;
  margin: 0 0 8px;
}
h2 {
  font-size: 20px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: -0.02em;
  margin: 0 0 8px;
}
p {
  margin: 0;
}
.teaching-heading p,
.roll-call header p,
.roll-call-hint,
.teaching-empty p,
.teaching-selection-empty p,
.teaching-footnote {
  color: var(--assistant-muted, #5d6876);
}
label {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
}
.view-control {
  min-width: 130px;
}
input,
select,
.teaching-button {
  min-height: 44px;
  border: 1px solid var(--assistant-line, #e2e7ec);
  border-radius: 12px;
  background: #fff;
  color: inherit;
  padding: 9px 13px;
  font: inherit;
  caret-color: var(--assistant-accent, #536f90);
}
select {
  cursor: pointer;
}
.teaching-button {
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color 180ms ease-out,
    transform 180ms ease-out;
}
.teaching-button.primary {
  background: var(--assistant-accent, #536f90);
  border-color: transparent;
  color: #fff;
}
.teaching-button.primary:hover {
  background: var(--assistant-accent-hover, #405b7b);
}
.teaching-button:active {
  transform: scale(0.98);
}
button:disabled,
input:disabled,
select:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.teaching-button:hover:not(:disabled) {
  background: var(--assistant-soft, #eaf0f6);
}
.teaching-button.primary:hover:not(:disabled) {
  background: var(--assistant-accent-hover, #405b7b);
}
.teaching-filters {
  display: flex;
  align-items: flex-end;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 24px;
}
.teaching-search {
  margin-left: auto;
  min-width: 190px;
  max-width: 300px;
}
.teaching-summary {
  display: flex;
  gap: 20px;
  align-items: baseline;
  flex-wrap: wrap;
  padding: 18px 0;
  margin-bottom: 20px;
  border-top: 1px solid var(--assistant-line, #e2e7ec);
  border-bottom: 1px solid var(--assistant-line, #e2e7ec);
  font-size: 14px;
  color: var(--assistant-muted, #5d6876);
}
.teaching-summary strong {
  font-size: 19px;
  font-weight: 600;
  color: var(--assistant-ink, #29323c);
  font-variant-numeric: tabular-nums;
  margin-left: 4px;
}
.teaching-summary small {
  margin-left: auto;
}
.teaching-layout {
  display: grid;
  grid-template-columns: minmax(230px, 1fr) minmax(0, 1.7fr);
  gap: 38px;
  align-items: start;
}
.lesson-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.lesson-choice {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  position: relative;
  text-align: left;
  border: 0;
  border-radius: 14px;
  background: transparent;
  padding: 18px;
  color: inherit;
  font: inherit;
  cursor: pointer;
  transition: background-color 180ms ease-out;
}
.lesson-choice:hover {
  background: var(--assistant-panel, #f0f3f6);
}
.lesson-choice.selected {
  background: var(--assistant-soft, #eaf0f6);
}
.lesson-choice time {
  color: var(--assistant-muted, #5d6876);
  font-size: 12px;
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  font-variant-numeric: tabular-nums;
}
.lesson-choice time b {
  font-weight: 500;
}
.lesson-choice > strong {
  font-size: 17px;
  font-weight: 600;
}
.lesson-choice > span:not(.lesson-state),
.lesson-choice small {
  font-size: 13px;
  color: var(--assistant-muted, #5d6876);
}
.lesson-state {
  margin-top: 5px;
  font-size: 12px;
  color: var(--assistant-accent, #536f90);
}
.roll-call {
  min-width: 0;
}
.roll-call-hint {
  font-size: 13px;
  line-height: 1.7;
  margin-top: 14px;
  max-width: 65ch;
}
.teacher-roll-call-notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}
.teacher-roll-call-notice small {
  display: block;
  font-size: 12px;
}
.teacher-roll-call-notice button {
  flex: none;
  min-block-size: 44px;
}
.roll-call-list {
  list-style: none;
  padding: 0;
  margin: 20px 0;
}
.roll-call-list li {
  display: flex;
  gap: 16px;
  justify-content: space-between;
  align-items: center;
  padding: 13px 0;
  border-bottom: 1px solid var(--assistant-line, #e2e7ec);
}
.student-label {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.student-label strong {
  font-weight: 500;
  overflow-wrap: anywhere;
}
.student-label span {
  font-size: 12px;
  color: var(--assistant-muted, #5d6876);
  font-variant-numeric: tabular-nums;
}
.status-choice {
  min-width: 108px;
}
.attendance-state {
  font-size: 14px;
}
.attendance-state.absent {
  color: #a24439;
}
.attendance-state.late {
  color: #795d25;
}
.attendance-state.unknown {
  color: var(--assistant-muted, #5d6876);
}
.roll-call-actions {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-block: 14px max(14px,env(safe-area-inset-bottom));
  border-top: 1px solid var(--assistant-line,#e2e7ec);
  background: var(--assistant-surface,#fff);
}
.roll-call-workflow {display:flow-root}
.roll-call-actions .teaching-button {font-size:16px}
.roll-call-progress {display:flex;flex-wrap:wrap;gap:2px 14px;font-size:14px;font-variant-numeric:tabular-nums}
.roll-call-progress strong {font-weight:600}
.roll-call-progress > span {color:var(--assistant-muted,#5d6876)}
.roll-call-page-controls {display:flex;align-items:center;justify-content:space-between;gap:12px;font-size:14px;color:var(--assistant-muted,#5d6876)}
.roster-paging { margin-top: 8px; font-variant-numeric: tabular-nums; }
.roster-paging > .teaching-button { min-height: 44px; padding: 5px 10px; font-size: 13px; }
.roll-call-toolbar { scroll-margin-top: 72px; }
.roll-call-receipt { display: flex; align-items: center; gap: 4px; }
.roll-call-receipt svg { width: 13px; height: 13px; flex: none; }
.roll-call-receipt > span { overflow-wrap: anywhere; }
.roll-call-meter {
  appearance: none;
  inline-size: 100%;
  block-size: 4px;
  border: 0;
  border-radius: 2px;
  overflow: clip;
  background: var(--page-recess, #e2e9f3);
}
.roll-call-meter::-webkit-progress-bar { background: transparent; }
.roll-call-meter::-webkit-progress-value { border-radius: 2px; background: var(--page-accent, var(--assistant-accent, #315fc1)); }
.roll-call-meter::-moz-progress-bar { border-radius: 2px; background: var(--page-accent, var(--assistant-accent, #315fc1)); }
@media (forced-colors: active) {
  .roll-call-meter { appearance: auto; }
}
@media (prefers-reduced-motion: no-preference) {
  .is-teacher-desk :is(.quick-mark, .roll-call-primary-actions .teaching-button, .roll-call-confirmation .teaching-button) {
    transition: transform 180ms cubic-bezier(.2, .74, .25, 1), background-color 120ms ease;
  }
  .is-teacher-desk :is(.quick-mark, .roll-call-primary-actions .teaching-button, .roll-call-confirmation .teaching-button):active:not(:disabled) {
    transform: scale(.97);
    transition-duration: 80ms;
  }
  .roll-call-receipt path {
    stroke-dasharray: 1;
    animation: draw-roll-call-receipt 200ms ease-out both;
  }
  @keyframes draw-roll-call-receipt {
    from { stroke-dashoffset: 1; }
    to { stroke-dashoffset: 0; }
  }
}
.roll-call-actions > .roll-call-confirmation { display: flex; flex-wrap: nowrap; align-items: center; justify-content: space-between; gap: 10px; }
.roll-call-confirmation > .teaching-button { width: auto; min-height: 44px; flex: none; padding: 7px 12px; font-size: 13px; }
.roll-call-actions input {font-size:16px;min-width:0}
.roll-call-actions .teaching-error,.roll-call-actions .teaching-saved {margin:0}
.pending-mark {font-size:14px;color:var(--assistant-warning,#9a5400)}
.roll-call-actions label span {
  font-weight: 400;
  color: var(--assistant-muted, #5d6876);
}
.roll-call-actions > div {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
@media(max-width:600px){
  .roll-call-actions > div.page-fill-actions{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));align-items:stretch}
  .page-fill-actions > .teaching-button{width:100%;min-width:0;min-height:48px;white-space:normal}
}
.draft-status {
  font-size: 12px;
  color: var(--assistant-muted, #5d6876);
}
.teaching-empty,
.teaching-selection-empty {
  padding: 40px 0;
  max-width: 65ch;
}
.teaching-empty a {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  margin-top: 12px;
  color: var(--assistant-accent, #536f90);
  text-underline-offset: 4px;
}
.teaching-empty-copy {
  font-size: 14px;
  color: var(--assistant-muted, #5d6876);
  padding: 18px;
}
.teaching-error {
  color: #a24439;
  margin: 12px 0;
  font-size: 14px;
  overflow-wrap: anywhere;
}
.teaching-error button {
  min-height: 44px;
  background: transparent;
  border: 0;
  color: inherit;
  font: inherit;
  text-decoration: underline;
  cursor: pointer;
}
.teaching-saved {
  font-size: 14px;
  margin-top: 16px;
  color: var(--assistant-accent, #536f90);
}
.teaching-loading {
  padding: 30px 0;
  color: var(--assistant-muted, #5d6876);
}
.teaching-footnote {
  font-size: 12px;
  line-height: 1.8;
  max-width: 85ch;
  margin-top: 36px;
}
.teaching-notices {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 20px;
}
.teaching-notices button {
  display: flex;
  flex-direction: column;
  gap: 4px;
  align-items: flex-start;
  text-align: left;
  max-width: 100%;
  border: 0;
  border-radius: 14px;
  padding: 12px 16px;
  background: var(--assistant-soft, #eaf0f6);
  color: inherit;
  font: inherit;
  cursor: pointer;
}
.teaching-notices button > span {
  font-size: 12px;
  color: var(--assistant-accent, #536f90);
}
.teaching-notices strong {
  font-size: 15px;
  font-weight: 500;
}
.teaching-notices small {
  font-size: 12px;
  color: var(--assistant-muted, #5d6876);
}
.teaching-detail-enter-active,
.teaching-detail-leave-active {
  transition:
    opacity 180ms ease-out,
    transform 180ms cubic-bezier(0.16, 1, 0.3, 1);
}
.teaching-detail-enter-from,
.teaching-detail-leave-to {
  opacity: 0;
  transform: translateY(4px);
}
:focus-visible {
  outline: 2px solid var(--assistant-accent, #536f90);
  outline-offset: 3px;
}
::selection {
  background: var(--assistant-soft, #eaf0f6);
  color: var(--assistant-ink, #29323c);
}
.visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  clip-path: inset(50%);
  overflow: hidden;
  white-space: nowrap;
}
@media (max-width: 760px) {
  .teaching-heading {
    align-items: flex-start;
    gap: 14px;
    margin-bottom: 24px;
  }
  h1 {
    font-size: 26px;
  }
  .teaching-heading p {
    font-size: 14px;
  }
  .view-control {
    min-width: 105px;
  }
  .teaching-filters {
    gap: 10px;
  }
  .teaching-filters > label:not(.teaching-search) {
    flex: 1;
    min-width: 130px;
  }
  .teaching-search {
    order: 4;
    flex-basis: 100%;
    max-width: none;
    margin-left: 0;
  }
  .teaching-layout {
    grid-template-columns: 1fr;
    gap: 24px;
  }
  .lesson-list {
    display: grid;
    grid-template-columns: 1fr;
  }
  .lesson-choice {
    padding: 16px;
  }
  .teaching-summary {
    gap: 10px 16px;
  }
  .teaching-summary small {
    flex-basis: 100%;
    margin: 0;
  }
  .roll-call-actions > div {
    align-items: stretch;
  }
  .roll-call-actions .page-fill-actions > .teaching-button {
    flex: 1;
  }
  .draft-status {
    flex-basis: 100%;
  }
  .teaching-empty {
    padding: 26px 0;
  }
}
@media (prefers-reduced-motion: reduce) {
  .teaching-detail-enter-active,
  .teaching-detail-leave-active,
  .lesson-choice,
  .teaching-button {
    transition: none;
  }
  .teaching-detail-enter-from,
  .teaching-detail-leave-to,
  .teaching-button:active {
    transform: none;
  }
}

</style>

<style scoped>
.teacher-day-reminders button small{color:var(--assistant-ink)}
</style>

<style scoped>
.teaching-page .teaching-heading{gap:12px;margin-bottom:16px}.roll-call-actions>div{display:flex;gap:8px;flex-wrap:wrap}.roll-call-actions .teaching-button{min-height:44px}.focused-counts{display:flex;align-items:center;gap:8px;flex-wrap:wrap;font-variant-numeric:tabular-nums}.teaching-filters{gap:12px}.roll-call-progress{gap:8px}.teaching-search input{font-size:16px}

</style>

<style scoped>
.staff-shortcuts{display:flex;align-items:center;gap:8px;margin:4px 0 18px}.staff-shortcuts a{display:inline-flex;align-items:center;justify-content:center;min-height:44px;padding:8px 18px;border-radius:10px;background:var(--assistant-soft,#e3f3ef);color:var(--assistant-accent,#087f7b);font-size:14px;text-decoration:none}.staff-shortcuts a:focus-visible{outline:2px solid var(--assistant-accent);outline-offset:3px}#attendance-summary,#attendance-records{scroll-margin-top:80px}


.teaching-page .quick-marks { display:grid;grid-template-columns:repeat(5,minmax(0,1fr));gap:6px;width:min(100%,350px); }
.offline-leave-review-actions{display:flex;flex-wrap:wrap;gap:6px}
.offline-leave-review-actions button{min-height:44px}
.offline-leave-source{font-size:12px;color:var(--assistant-muted,#556275)}
.teaching-page .quick-mark,.teaching-page .quick-mark-more { box-sizing:border-box;min-width:0;min-height:44px;padding:9px 6px;font-size:14px; }
.teaching-page .quick-mark-more { width:100%;border:1px solid var(--assistant-line,#dce3eb);border-radius:10px;color:var(--assistant-ink,#29323c);background:var(--assistant-surface,#fff);font-family:inherit;font-size:16px;cursor:pointer; }
.teaching-page .quick-mark-more.select-field { padding:0;border:0;background:transparent; }
.teaching-page .quick-mark-more :deep(.select-trigger) { min-height:44px;height:100%;padding:8px 6px;gap:4px;font-size:14px;white-space:nowrap; }
.teaching-page .quick-mark-more :deep(.select-trigger > span) { white-space:nowrap; }
.teaching-page .quick-mark-more:focus-visible { outline:2px solid var(--assistant-accent,#0b62db);outline-offset:3px; }
.teaching-page .quick-mark-more:disabled { cursor:default;opacity:.5; }
.teaching-page .roll-call header .lesson-back{margin-bottom:16px;background:transparent;color:#f0ede6;border-color:#8c98a2;font-size:13px}
.teacher-periods{scroll-margin-top:76px}.roll-call header{scroll-margin-top:80px}.teacher-range-filters{display:grid;grid-template-columns:repeat(2,minmax(0,240px)) minmax(180px,1fr) auto;align-items:end;gap:12px}.teacher-range-filters>label{min-width:0}.teacher-range-filters>.teaching-search{width:100%;margin:0}.teacher-range-filters>.teaching-button{min-height:44px}@media(max-width:760px){.teacher-range-filters{grid-template-columns:minmax(0,1fr) auto}.teacher-range-filters>label:not(.teaching-search){grid-column:1/-1}.teacher-range-filters>.teaching-search{grid-column:1}.teacher-range-filters>.teaching-button{grid-column:2;grid-row:3}}
.additional-status { margin-top:5px;color:var(--assistant-muted,#5d6876);font-size:13px; }
@media(max-width:1100px) { .teaching-page .teaching-layout { grid-template-columns:minmax(0,1fr);gap:24px; }.teaching-page .roll-call-list li { flex-wrap:wrap; } }
@media(max-width:760px) { .teaching-page .quick-marks { width:100%; } }
.teaching-page .roll-call header{background:linear-gradient(135deg,#293b4c,#1b2835);border:1px solid #657383;color:#f0ede6;padding:24px;border-radius:20px}.teaching-page .roll-call header h2{font-size:clamp(24px,3vw,30px);line-height:1.25;letter-spacing:-.025em;color:#f0ede6}.teaching-page .roll-call header p{color:#c3cbd1;font-size:13px;margin:8px 0 0}.roll-call-class{display:block;margin:10px 0 16px;font-size:14px;color:#d7c2aa}.schedule-file-entry{display:inline-flex;align-items:center;justify-content:center;gap:8px}.roster-pagination>div[hidden]{display:none}
</style>

<style scoped>
.teacher-periods{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:4px;padding:4px;margin:0 0 18px;max-width:420px;background:var(--assistant-soft);border:1px solid var(--assistant-line);border-radius:16px}.teacher-periods button{min-width:0;min-height:44px;padding:10px 8px;border:1px solid transparent;border-radius:12px;background:transparent;color:var(--assistant-ink);font:inherit;font-size:14px;font-weight:500;cursor:pointer}.teacher-periods button[aria-pressed=true]{background:var(--assistant-ink);color:var(--assistant-surface)}.teacher-periods button:focus-visible{outline:2px solid var(--assistant-accent);outline-offset:2px}.teacher-periods button:disabled{cursor:wait;opacity:.65}.teacher-range-filters{margin-bottom:18px}.teacher-day-heading{display:flex;align-items:center;justify-content:space-between;gap:12px;margin:8px 0 20px}.teacher-day-heading>div{display:flex;flex-wrap:wrap;align-items:baseline;gap:10px;min-width:0}.teacher-day-heading time{font-variant-numeric:tabular-nums;font-size:20px;font-weight:600}.teacher-day-heading small{font-size:13px;color:var(--assistant-muted)}
.teacher-day-reminders{margin:0 0 20px;padding:16px;border:1px solid var(--assistant-line);border-radius:18px;background:var(--assistant-surface)}.teacher-day-reminders>div{display:flex;align-items:center;gap:8px;font-size:13px;color:var(--assistant-muted);margin-bottom:8px}.reminder-indicator{width:8px;height:8px;flex:none;border-radius:50%;background:var(--assistant-accent)}.teacher-day-reminders>button{display:flex;align-items:center;justify-content:space-between;gap:16px;width:100%;min-width:0;min-height:56px;border:0;border-radius:12px;padding:12px;background:var(--assistant-soft);color:var(--assistant-ink);font:inherit;text-align:left;cursor:pointer}.teacher-day-reminders>button+button{margin-top:8px}.teacher-day-reminders button>span{min-width:0}.teacher-day-reminders small{display:block;color:var(--assistant-muted);font-size:13px;line-height:1.6;margin-top:6px}.teacher-day-reminders b{font-size:13px;flex:none}
@media(max-width:480px){.teacher-day-reminders>button{align-items:flex-start;flex-direction:column;gap:8px}.teacher-day-heading small{flex-basis:100%}}
</style>

<style scoped>
.teacher-export-link,.teacher-secondary-link,.roll-call-search-toggle{display:inline-flex;align-items:center;gap:7px;min-height:44px;padding:7px 10px;border:0;border-radius:10px;background:transparent;color:var(--page-deep);font:inherit;font-size:13px;text-decoration:none;cursor:pointer}
.teacher-desk-heading .teacher-export-link{margin-left:auto}
.teacher-export-link:hover,.teacher-secondary-link:hover,.roll-call-search-toggle:hover{background:var(--page-soft)}
.teacher-export-link:disabled{opacity:.5;cursor:default}
.teacher-course-heading { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.teacher-course-picker { margin: 0 0 12px; padding: 12px; border: 1px solid var(--page-line); border-radius: 12px; background: #f8fafd; }
.course-picker-toggle { display: inline-flex; align-items: center; justify-content: center; gap: 4px; min-height: 44px; padding: 4px 8px; border: 0; border-radius: 8px; background: transparent; color: #325f50; font: inherit; font-size: 14px; cursor: pointer; }
.course-picker-toggle svg { width: 16px; height: 16px; }
.course-picker-toggle[aria-expanded="true"] svg { transform: rotate(180deg); }
.course-picker-toggle:is(:hover,[aria-expanded="true"]) { background: var(--page-soft); }
.course-picker-toggle:focus-visible { outline: 2px solid var(--page-accent); outline-offset: 2px; }
.teacher-course-options{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,170px),1fr));gap:8px;margin:12px 0}
.teacher-course-options button{display:grid;gap:4px;min-height:54px;padding:9px 11px;border:1px solid var(--page-line);border-radius:10px;background:white;color:#24473e;text-align:left;cursor:pointer}
.teacher-course-options button[aria-pressed=true]{background:var(--assistant-soft);border-color:var(--page-control-line)}
.teacher-course-options button small{color:var(--page-muted);overflow-wrap:anywhere}
.roll-call-toolbar{display:grid;grid-template-columns:minmax(0,max-content) 44px;align-items:center;gap:5px 7px;margin:8px 0 8px}
.roll-call-search-toggle{justify-content:center;min-width:44px}
.roll-call-filters{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));gap:3px;min-width:0;padding:3px;border-radius:13px;background:#eaf0ed}
.roll-call-filters button{min-height:44px;padding:6px 10px;border:1px solid transparent;border-radius:10px;background:transparent;color:#37574b;font:inherit;font-size:13px;font-weight:600;white-space:nowrap;cursor:pointer}
.roll-call-filters button span{margin-left:3px;font-variant-numeric:tabular-nums;font-weight:500}
.roll-call-filters button[aria-pressed=true]{border-color:var(--page-control-line);background:#fff;color:var(--page-deep);box-shadow:0 2px 5px #273e6315}
.roll-call-filters button[data-filter=EXCUSED][aria-pressed=true]{border-color:#d9cbe8;color:#624484}
.roll-call-filters button[data-filter=UNKNOWN][aria-pressed=true]{border-color:#e9d7b5;color:#7c5415}
.roll-call-filters button[data-filter=ABSENT][aria-pressed=true]{border-color:#ecc6c9;color:#963642}
.roll-call-search{grid-column:1/-1;display:grid;gap:5px;max-width:320px;color:var(--page-ink);font-size:13px}
.roll-call-search input{min-height:44px;padding:8px 11px;border:1px solid #bed5cb;border-radius:10px;background:#fff;color:#213a32;font:inherit;font-size:16px}
.roster-commands { grid-column: 1 / -1; container: roster-commands / inline-size; display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; margin: 0 0 4px; }
.roll-call-toolbar:focus-visible { outline: 2px solid var(--page-accent); outline-offset: 4px; border-radius: 12px; }
.roster-commands .roll-call-primary-actions { display: flex; gap: 6px; }
.roster-class-choice { width: auto; min-width: 0; max-width: min(100%, 18rem); }
.roll-call-review-filter {
  grid-column: 1 / -1;
  justify-self: start;
  display: inline-flex;
  align-items: center;
  gap: .5rem;
  min-block-size: 44px;
  max-inline-size: 100%;
  padding-inline: .75rem;
  border: 1px solid var(--page-line);
  border-radius: 10px;
  background: var(--page-raised);
  color: var(--check-in-pending-ink, #704a1a);
  font: inherit;
  font-size: .875rem;
  cursor: pointer;
}
.roll-call-review-filter[aria-pressed="true"] {
  border-color: currentColor;
  background: var(--check-in-pending-background, #f5edda);
  font-weight: 650;
}
.roll-call-review-filter span { font-variant-numeric: tabular-nums; }
.roll-call-review-filter:focus-visible { outline: 2px solid var(--page-accent); outline-offset: 2px; }
.quick-partial{grid-column:1/-1;min-width:0;width:100%}
.roll-call-filter-empty{margin:0;padding:20px 13px;border-radius:12px;background:var(--assistant-panel);color:var(--assistant-muted);font-size:14px}
.roll-call-filter-empty:has(button){display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:8px;padding-block:10px}
.roll-call-filter-empty .teaching-button{min-height:44px;padding-inline:12px;font-size:13px}
.roll-call-filters button:focus-visible,.teacher-export-link:focus-visible,.roll-call-search-toggle:focus-visible,.teacher-course-options button:focus-visible{outline:2px solid var(--page-accent);outline-offset:2px}
@media(max-width:530px){.roll-call-toolbar{grid-template-columns:minmax(0,1fr) 44px;gap:4px}.roll-call-filters button{padding-inline:2px;font-size:12px;line-height:1.3}.roll-call-filters button span{display:block;margin-left:0;font-size:11px}}
@media(max-width:350px){.roll-call-toolbar{margin-inline:-10px}.roll-call-filters{gap:2px}}
</style>

<style scoped>
.student-attendance-actions{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:4px;width:min(100%,454px);margin:0 0 18px;padding:4px;border-radius:14px;background:var(--page-recess)}
.student-check-in-links{grid-column:1/-1;display:grid;gap:8px}
.student-check-in-links.with-night{grid-template-columns:repeat(2,minmax(0,1fr))}
.student-check-in-entry[aria-disabled=true],.night-staff-entry[aria-disabled=true],.staff-shortcuts a[aria-disabled=true]{opacity:.65;cursor:default}
.staff-shortcuts{flex-wrap:wrap}
.student-check-in-entry{
  display:grid;
  grid-template-columns:2.25rem minmax(0,1fr) auto;
  align-items:center;
  gap:8px;
  min-block-size:64px;
  padding:12px;
  border:1px solid var(--page-line);
  border-radius:14px;
  background:var(--page-raised);
  color:var(--page-ink);
  text-decoration:none;
}
.with-night .student-check-in-entry{grid-template-columns:minmax(0,1fr) auto;min-block-size:97px}
.with-night .entry-copy{grid-column:1/-1;grid-row:2}
.night-entry{background:var(--page-soft)}
.entry-copy{min-width:0;display:grid;gap:3px;line-height:1.3}
.entry-copy strong{font-size:.98rem;font-weight:680}
.entry-copy small{color:var(--page-muted);font-size:.775rem}
.entry-icon{display:grid;place-items:center;inline-size:2.25rem;block-size:2.25rem;border-radius:10px;color:var(--page-accent);background:var(--page-soft)}
.night-entry .entry-icon{background:var(--page-raised);color:var(--page-deep)}
.student-check-in-entry .entry-icon svg{inline-size:1.2rem;block-size:1.2rem}
.student-check-in-entry .entry-arrow,.night-staff-entry svg{inline-size:1rem;block-size:1rem;flex:none;color:var(--page-accent)}
.night-staff-entry{gap:6px}
@media (hover: hover) {
  .student-check-in-entry:hover:not([aria-disabled=true]){border-color:var(--page-accent)}
}
.student-check-in-entry:focus-visible{outline:2px solid var(--page-accent);outline-offset:2px}
@media (prefers-reduced-motion: no-preference){
  .entry-arrow{transition:transform 200ms cubic-bezier(.2,0,0,1)}
  .student-check-in-entry:active:not([aria-disabled=true]) .entry-arrow{transform:translateX(3px)}
}
.student-attendance-actions button{display:flex;align-items:center;justify-content:center;gap:7px;min-width:0;min-height:46px;padding:6px;border:1px solid transparent;border-radius:10px;background:transparent;color:#345a4d;font:inherit;font-size:14px;font-weight:620;cursor:pointer}
.student-attendance-actions button[aria-pressed=true]{border-color:var(--page-accent);background:var(--page-soft);color:var(--page-deep)}
.student-attendance-actions button:hover:not([aria-pressed=true]):not(:disabled){background:var(--assistant-panel)}
.student-attendance-actions button:disabled{opacity:.65;cursor:default}
.student-attendance-actions svg{flex:none}
.student-attendance-actions button:focus-visible{outline:2px solid var(--page-accent);outline-offset:2px}
@media(max-width:450px){
  .student-attendance-actions button{font-size:13px;gap:5px}
  .student-attendance-actions svg{width:16px;height:16px}
}
</style>
