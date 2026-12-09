<script setup>
import VisualTimetable from './VisualTimetable.vue'
import CollegeWeekAgenda from './CollegeWeekAgenda.vue'
import ClassReminderHost from './ClassReminderHost.vue'
import DateField from '@/components/DateField.vue'
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, useId, watch } from 'vue'
import { useAuthStore } from '@/stores/auth'
import { useCourseScheduleStore } from '@/stores/courseSchedule'
import { userSessionGeneration } from '@/api/http'
import { addDays, chinaDate, mondayOf } from '@/utils/timetable'
import { createUnifiedTimetable, createUnifiedScopes, unifiedLayoutReadiness } from '@/utils/unifiedTimetable'
import { readUnifiedTimetablePage, readUnifiedScopesPage } from '@/api/unifiedTimetable'
import { useRouter, useRoute, onBeforeRouteLeave } from 'vue-router'
import { readCalendarNavigation, rememberCalendarNavigation } from '@/utils/calendarNavigationState'
import { calendarSchedulePreset } from '@/utils/schedulePerspective.js'
import { scheduleDateLabel } from '@/utils/scheduleDisplay'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import TeachingChangeNotices from './TeachingChangeNotices.vue'
import { changeNoticeDestination } from '@/utils/lessonChangeNotices'
import AttendanceCockpit from './AttendanceCockpit.vue'
import AttendanceStatisticsAsk from './AttendanceStatisticsAsk.vue'
import { checkedCalendarExportContext } from '@/utils/calendarExportHandoff'
import CourseEntryCopy from './CourseEntryCopy.vue'
import { calendarDateTarget, CALENDAR_DATE_MIN, CALENDAR_DATE_MAX } from '@/utils/calendarDateTarget'
import { calendarBackPreset, calendarBackQuery } from '@/utils/calendarReturnContext'
const props = defineProps({ academicSynced: Boolean })
const emit = defineEmits(['available', 'scope', 'layout', 'export-context', 'associate', 'import', 'edit', 'connect-academic'])
const auth = useAuthStore(),
  personal = useCourseScheduleStore(),
  router = useRouter(),
  route = useRoute()
const owner = computed(() =>
  auth.user ? `${auth.user.id}:${auth.user.schoolId}:${userSessionGeneration.value}` : '',
)
const state = reactive({ week: null, loading: false, stale: false, error: '', unsupported: false })
const resource = createUnifiedTimetable({
  owner: () => owner.value,
  state,
  read: readUnifiedTimetablePage,
})
const scopeState = reactive({ data: null, loading: false, error: '' })
const layoutReadiness = computed(() => unifiedLayoutReadiness(state, scopeState))
watch([owner, layoutReadiness], ([principal, status]) => emit('layout', { owner: principal, status }), { immediate: true, flush: 'post' })
const scopes = createUnifiedScopes({ owner: () => owner.value, state: scopeState, read: readUnifiedScopesPage })
const coursePage = ref(0), classSearch = ref(''), classFinderVisible = ref(false), courseDetailsOpen = ref(false)
const showWeek = ref(false)
const monday = ref(mondayOf(chinaDate())),
  view = ref(''),
  classId = ref(''),
  selectedDay = ref(chinaDate())
const dateDraft = ref(selectedDay.value), dateError = ref(''), dateHintId = useId()
const datePicker = ref(), datePickerTrigger = ref()
watch(selectedDay, value => { dateDraft.value = value; dateError.value = '' }, { flush: 'sync' })
const dateHint = computed(() => {
  if (dateDraft.value !== selectedDay.value) return '输入完成后，按回车或点“查看”。'
  if (state.loading) return `正在读取 ${selectedDay.value} 的课表…`
  if (state.error || state.stale || !state.week) return '课表尚未读取成功，请重试。'
  if (showWeek.value && state.pagination?.totalPages > 1) return `当前日期 ${selectedDay.value}。明细按整周分页，统计仍覆盖整周。`
  return `当前日期 ${selectedDay.value}。`
})
async function jumpDate() {
  if (!owner.value || disposed || shortcutUnavailable.value) return
  let target
  try { target = calendarDateTarget(dateDraft.value) } catch (failure) { dateError.value = failure.message; return }
  dateError.value = ''
  if (datePicker.value) {
    datePicker.value.open = false
    void nextTick(() => datePickerTrigger.value?.focus({ preventScroll: true }))
  }
  await navigateToDay(target.date, target.monday)
}
const queryPreset=computed(()=>{
  const own=calendarSchedulePreset(route.query),back=calendarBackPreset(route.query)
  if(own&&back)return{error:'课表链接混合了不同返回入口，请重新选择课表范围；没有切换身份或班级。'}
  const preset = back || own
  if (preset?.error || !Object.hasOwn(route.query, 'date')) return preset
  try {
    const target = calendarDateTarget(route.query.date)
    return { ...preset, ...target, ...(back && back.date !== target.date ? { page: 0 } : {}) }
  } catch {
    return { error: '链接中的课表日期无效。' }
  }
})
const calendarRoot = ref()
let navigationRestore = null, scrollRoot = null, navigationTimer = null, navigationFrame = null
let calendarLocationUpdate = null
function applyQueryPreset() {
  const requested = queryPreset.value
  const display = route.query.display
  const requestedWeek = ['week', 'day'].includes(display) ? display === 'week'
    : requested?.showWeek ?? (requested?.date ? false : undefined)
  const saved = requested?.error ? null : readCalendarNavigation(window.history?.state, owner.value, route.fullPath)
  showWeek.value = (saved?.pendingDate ? saved.showWeek : requestedWeek) ?? saved?.showWeek ?? false
  const date = saved?.pendingDate || requested?.date || saved?.date || chinaDate()
  const sameSelection = saved && (!saved.date || saved.date === date) &&
    (saved.showWeek == null || saved.showWeek === showWeek.value)
  navigationRestore = sameSelection ? { owner: owner.value, top: saved.scrollTop } : null
  const preset = saved?.date && (sameSelection || !requested?.view) ? saved : requested
  view.value = preset?.view || ''
  selectedDay.value = date
  monday.value = mondayOf(date)
  if (preset && Object.hasOwn(preset, 'classId')) {
    classId.value = preset.classId
    coursePage.value = preset.date === date && (preset.showWeek == null || preset.showWeek === showWeek.value) ? preset.page : 0
  }
  if (saved?.pendingDate) updateCalendarLocation()
}
const labels = {
  STUDENT: '我的课程',
  TEACHER: '任课安排',
  COUNSELOR: '班级考勤',
  SECRETARY: '学院考勤',
}
const leadership = computed(() => ['COUNSELOR', 'SECRETARY'].includes(state.week?.view))
const hasCoursePages = computed(() => state.pagination?.totalPages > 1)
const dayPagination = computed(() => state.pagination?.day?.date === selectedDay.value ? state.pagination.day : null)
const previousCoursePage = computed(() => showWeek.value ? state.pagination?.page > 0 : !!dayPagination.value?.previous)
const nextCoursePage = computed(() => state.pagination?.page < 10000 && (showWeek.value
  ? state.pagination.page + 1 < state.pagination.totalPages : !!dayPagination.value?.next))
const partialDay = computed(() => hasCoursePages.value && state.stale)
const unavailable = computed(() => state.loading || state.stale)
// Repeated date taps can cancel a pending read; scope changes remain locked.
const navigationUnavailable = computed(() => scopeState.loading || !scopeState.data || !!scopeState.error)
const shortcutUnavailable = computed(() => Boolean(queryPreset.value?.error))
const canReadShortcut = computed(() => !shortcutUnavailable.value && !scopeState.loading && !scopeState.unsupported)
const visibleMonday = computed(() => state.week?.monday || monday.value)
const displayCalendar = computed(() => !!state.week && (showWeek.value || state.week.monday === monday.value))
const lastVisibleDay = ref(selectedDay.value)
watch([selectedDay, () => state.week?.monday], () => {
  if (state.week?.monday === mondayOf(selectedDay.value)) lastVisibleDay.value = selectedDay.value
}, { flush: 'sync' })
const visibleSelectedDay = computed(() => {
  if (!showWeek.value || !state.week) return selectedDay.value
  return mondayOf(lastVisibleDay.value) === visibleMonday.value ? lastVisibleDay.value : visibleMonday.value
})
const selectedDayLabel = computed(() => scheduleDateLabel(visibleSelectedDay.value))
defineExpose({ getSelectedDate: () => visibleSelectedDay.value, reloadScopes: loadScopes })
function editPersonal(entry) {
  if (unavailable.value || scopeState.loading || state.loading || !state.week) return
  const current = state.week.entries.find(value => value.id === entry?.id && value.date === entry?.date)
  if (current?.sources?.includes('PERSONAL')) emit('edit', current)
}
const navigationStatus = computed(() => {
  if (!displayCalendar.value) return ''
  if (state.loading) return showWeek.value ? `正在读取 ${monday.value} 所在周` : `正在读取 ${selectedDay.value} 的课表`
  return state.stale ? '显示上次课表' : ''
})
const appliedExportScope = ref('')
const scopeConfirmed=computed(()=>appliedExportScope.value===JSON.stringify([owner.value,view.value,monday.value,classId.value]))
const exportContext = computed(() => checkedCalendarExportContext({ owner: owner.value, week: state.week, loading: state.loading, stale: state.stale, error: state.error, scopeLoading: scopeState.loading, scopeError: scopeState.error, confirmed: scopeConfirmed.value, view: view.value, monday: monday.value, classId: classId.value }))
watch(exportContext, value => emit('export-context', value), { immediate: true, flush: 'sync' })
const returnContext = computed(() => {
  if (!exportContext.value || mondayOf(selectedDay.value) !== state.week.monday) return null
  try { return calendarBackQuery({ date: selectedDay.value, view: state.week.view, classId: classId.value, page: coursePage.value, showWeek: showWeek.value }) } catch { return null }
})
function persistNavigation() {
  if (disposed || !owner.value || queryPreset.value?.error || route.name !== 'timetable' ||
      route.fullPath !== window.location.pathname + window.location.search + window.location.hash) return
  // Keep the user's selection even during a read. The restored range still needs authorization.
  const target = { showWeek: showWeek.value }
  if (view.value) Object.assign(target, {
    date: selectedDay.value, view: view.value, classId: classId.value, page: coursePage.value,
  })
  if (calendarLocationUpdate?.owner === owner.value && calendarLocationUpdate.fullPath !== route.fullPath) {
    target.pendingDate = selectedDay.value
  }
  const top = navigationRestore?.owner === owner.value ? navigationRestore.top : scrollRoot?.scrollTop || 0
  rememberCalendarNavigation(window.history, owner.value, route.fullPath, target, top)
}
function scheduleNavigationSave() {
  clearTimeout(navigationTimer)
  navigationTimer = setTimeout(persistNavigation, 220)
}
function updateCalendarLocation() {
  if (route.name !== 'timetable' || !owner.value || queryPreset.value?.error) return
  const display = showWeek.value ? 'week' : 'day'
  const date = selectedDay.value
  if (route.query.display === display && route.query.date === date && !calendarLocationUpdate) { persistNavigation(); return }
  const target = { path: route.path, query: { ...route.query, display, date }, hash: route.hash }
  const navigation = { owner: owner.value, fullPath: router.resolve(target).fullPath }
  calendarLocationUpdate = navigation
  persistNavigation()
  const clear = () => {
    if (calendarLocationUpdate !== navigation) return
    calendarLocationUpdate = null
    persistNavigation()
  }
  void router.replace(target).then(clear, clear)
}
function restoreNavigationScroll() {
  if (!navigationRestore || navigationRestore.owner !== owner.value || layoutReadiness.value !== 'ready' || navigationFrame !== null) return
  navigationFrame = window.requestAnimationFrame(() => {
    navigationFrame = null
    if (disposed || route.name !== 'timetable' || layoutReadiness.value !== 'ready' || navigationRestore?.owner !== owner.value) return
    scrollRoot ||= calendarRoot.value?.closest('.workspace-content')
    if (!scrollRoot) return
    const top = navigationRestore.top
    navigationRestore = null
    scrollRoot.scrollTop = Math.min(top, Math.max(0, scrollRoot.scrollHeight - scrollRoot.clientHeight))
    persistNavigation()
  })
}
function navigationScrolled() {
  if (navigationRestore && scrollRoot?.scrollTop > 0) navigationRestore = null
  scheduleNavigationSave()
}
watch([returnContext, owner, layoutReadiness, showWeek], () => { restoreNavigationScroll(); scheduleNavigationSave() }, { flush: 'post' })
onBeforeRouteLeave(() => { clearTimeout(navigationTimer); persistNavigation() })
const recordUnavailable = computed(() => unavailable.value || !returnContext.value)
const visualCalendar=ref()
function requestLeave(){if(!recordUnavailable.value)visualCalendar.value?.requestLeave()}
async function bindStudent(){await router.push({path:'/zhongde-attendance',query:{view:'STUDENT',...(returnContext.value?{return:'timetable',...returnContext.value}:{})}})}
const ownAttendanceDestination = computed(() => !recordUnavailable.value && !scopeState.loading
  && state.week?.view === 'STUDENT' && scopeState.data?.scopes.viewHasTeaching ? {
    path: '/zhongde-attendance',
    query: { view: 'STUDENT', self: '1', tool: 'records', return: 'timetable', ...returnContext.value },
  } : null)
const outsideClassOption = computed(() => classId.value && !scopeState.data?.scopes.classes.some(row => row.id === classId.value))
const needsIdentity=computed(()=>!props.academicSynced&&auth.user?.schoolId===1&&auth.user?.role==='STUDENT'&&!!personal.schedule&&state.week?.view==='STUDENT'
  &&scopeState.data?.scopes.teachingEnabled&&scopeState.data.scopes.viewHasTeaching===false)
const copyForeground = ref(document.visibilityState !== 'hidden')
// Reuse the verified calendar scope; a URL, retained error snapshot or current page is not authority.
const copyScope = computed(() => copyForeground.value && exportContext.value ? JSON.stringify([exportContext.value, coursePage.value, selectedDay.value, state.week.now]) : '')
function copyVisibilityChanged() { copyForeground.value = document.visibilityState !== 'hidden' }
const summaryContext = computed(() => {
  if (!state.week || !leadership.value || !state.pagination) return null
  const selected = state.week.classes.find(item => item.id === classId.value) || scopeState.data?.scopes.classes.find(item => item.id === classId.value)
  return { owner: owner.value, view: state.week.view, scopeLabel: classId.value ? selected ? `${selected.college} · ${selected.name}` : '指定班级尚未核对' : '全部负责班级', summaryScope: state.pagination.summaryScope, queryKey: JSON.stringify([state.week.view, state.week.monday, classId.value]), disabled: unavailable.value || scopeState.loading || !!scopeState.error || !!classId.value && !selected }
})
const statisticsScope=computed(()=> {
  if(!summaryContext.value||!scopeConfirmed.value||state.stale||state.error||scopeState.error
    ||state.week.view!==view.value||state.week.monday!==monday.value)return null
  return {view:state.week.view,from:state.week.monday,to:state.week.sunday,classId:classId.value||undefined}
})
const noticeError = ref('')
const changeNotices=ref()
let refreshAfterChange=false
let timer,
  changeNoticeTimer,
  disposed = false
async function load(locateDay = true) {
  if (!owner.value || disposed) return
  if (courseDetailsOpen.value) { refreshAfterChange = true; return }
  if(queryPreset.value?.error){resource.reset();scopes.reset();scopeState.error=queryPreset.value.error;return}
  if (!scopeState.data) { await loadScopes(); return }
  const principal=owner.value, requestedMonday=monday.value, requestedClass=classId.value
  const loadedPage = await resource.load(requestedMonday, view.value, requestedClass, coursePage.value, showWeek.value ? '' : selectedDay.value, locateDay)
  if(disposed||owner.value!==principal)return
  if (loadedPage != null) coursePage.value = loadedPage
  if (state.week) {
    view.value = state.week.view
    if (!state.loading && !state.stale && !state.error && requestedMonday===monday.value && requestedClass===classId.value)
      appliedExportScope.value=JSON.stringify([principal,state.week.view,requestedMonday,requestedClass])
    emit('available', true)
    emit('scope', state.week.view)
  } else if (state.unsupported) emit('available', false)
  if(refreshAfterChange && !state.loading){refreshAfterChange=false;if(state.week)await load()}
}
function detailActive(value) {
  courseDetailsOpen.value = value
  if (!value && refreshAfterChange) { refreshAfterChange = false; load() }
}
function attendanceUpdated() { refreshAfterChange = true }
async function changed({owner:principal}){
  if(disposed||principal!==owner.value)return
  if(state.loading||scopeState.loading){refreshAfterChange=true;return}
  await load()
}
async function openChangedNotice(notice){
  if(state.loading||scopeState.loading)return
  const destination=changeNoticeDestination(notice,scopeState.data?.scopes.views)
  if(!destination){noticeError.value='通知或查看范围已变化，请重新读取课表与通知。';return}
  const principal=owner.value
  try{await router.push(destination)}catch{if(!disposed&&owner.value===principal)noticeError.value='课程入口暂时无法打开，请重新核对；没有提交点名。'}
}
async function loadScopes(page = 0) {
  if (!owner.value || disposed) return
  if(queryPreset.value?.error){resource.reset();scopes.reset();scopeState.error=queryPreset.value.error;return}
  const principal = owner.value
  resource.reset()
  const result = await scopes.load(view.value, page, classSearch.value)
  if (owner.value !== principal || disposed) return
  if (!result) { if (scopeState.unsupported) emit('available', false); return }
  view.value = result.scopes.view
  classFinderVisible.value ||= result.totalPages > 1 || !!classSearch.value
  if (classSearch.value && result.total === 1) {
    classId.value = result.scopes.classes[0].id
    coursePage.value = 0
  }
  emit('scope', view.value)
  // The filter is available even if the first calendar read fails.
  emit('available', true)
  await load()
}
function changeClass() { coursePage.value = 0; load() }
function searchClasses() { classId.value = ''; coursePage.value = 0; loadScopes() }
function stepCourse(delta) {
  if (unavailable.value || !(delta < 0 ? previousCoursePage.value : nextCoursePage.value)) return
  coursePage.value = state.pagination.page + delta
  load(false)
}
function firstCoursePage() { if (!state.loading && !scopeState.loading) { coursePage.value = 0; load() } }
function scrollToCalendarTop() {
  navigationRestore = null
  if (scrollRoot) scrollRoot.scrollTop = 0
}
async function navigateToDay(date, targetMonday) {
  const alreadyLoaded = !state.loading && !state.stale && !state.error && state.week?.monday === targetMonday && !hasCoursePages.value
  coursePage.value = 0
  monday.value = targetMonday
  selectedDay.value = date
  showWeek.value = false
  scrollToCalendarTop()
  updateCalendarLocation()
  if (!alreadyLoaded && canReadShortcut.value) await load()
}
function selectDay(date) {
  if (navigationUnavailable.value) return
  if (date === selectedDay.value && !showWeek.value && !state.stale) { updateCalendarLocation(); return }
  return navigateToDay(date, mondayOf(date))
}
function highlightCourseDate(date) {
  if (date === selectedDay.value) return
  selectedDay.value = date
  if (showWeek.value) updateCalendarLocation()
}
function setDisplay(weekly) {
  const changed = showWeek.value !== weekly
  const retry = !queryPreset.value?.error &&
    !state.unsupported && !scopeState.unsupported && !!(state.error || scopeState.error)
  if (!changed && !retry) { updateCalendarLocation(); return }
  const needsPage = changed && !navigationUnavailable.value &&
    (state.loading || coursePage.value > 0 || (!weekly && hasCoursePages.value))
  // Clear the previous view's page even if the first scope read is still pending.
  coursePage.value = 0
  showWeek.value = weekly
  if (changed) scrollToCalendarTop()
  updateCalendarLocation()
  if (retry || needsPage) return load()
}
function periodStepDate(delta) {
  return addDays(selectedDay.value, showWeek.value ? delta * 7 : delta)
}
function periodStepAllowed(delta) {
  try { calendarDateTarget(periodStepDate(delta)); return true } catch { return false }
}
function stepPeriod(delta) {
  if (navigationUnavailable.value) return
  let target
  try { target = calendarDateTarget(periodStepDate(delta)) } catch (failure) { dateError.value = failure.message; if (datePicker.value) datePicker.value.open = true; return }
  if (!showWeek.value) return navigateToDay(target.date, target.monday)
  coursePage.value = 0
  monday.value = target.monday
  selectedDay.value = target.date
  updateCalendarLocation()
  load()
}
function currentWeek() {
  if (shortcutUnavailable.value) return
  showWeek.value = true
  const today = chinaDate(), targetMonday = mondayOf(today)
  const alreadyLoaded = !state.loading && !state.stale && !state.error && state.week?.monday === targetMonday && coursePage.value === 0
  if (mondayOf(selectedDay.value) !== targetMonday) selectedDay.value = today
  coursePage.value = 0
  monday.value = targetMonday
  updateCalendarLocation()
  if (!alreadyLoaded && canReadShortcut.value) return load()
}
function currentDay() {
  if (shortcutUnavailable.value) return
  const today = chinaDate()
  return navigateToDay(today, mondayOf(today))
}
function changeView() {
  classId.value = ''
  coursePage.value = 0
  classSearch.value = ''
  classFinderVisible.value = false
  loadScopes()
}
async function open(entry) {
  if (!entry.lessonId || recordUnavailable.value) return
  await router.push({
    path: '/zhongde-attendance',
    query: { lesson: entry.lessonId, view: state.week.view, date: entry.date, return: 'timetable', ...returnContext.value },
  })
}
function demoClockChanged() {
  load()
}
watch(
  [owner,()=>route.query.display,()=>route.query.date,()=>route.query.queryView,()=>route.query.queryDate,()=>route.query.back,()=>route.query.backDate,()=>route.query.backView,()=>route.query.backClass,()=>route.query.backPage,()=>route.query.backDisplay],
  ([principal], [previousPrincipal]) => {
    if (principal === previousPrincipal && principal === calendarLocationUpdate?.owner && route.fullPath === calendarLocationUpdate.fullPath) {
      // Keep the current verified scope and rows when mirroring the selection in the URL.
      persistNavigation()
      return
    }
    resource.reset()
    scopes.reset()
    noticeError.value = ''
    refreshAfterChange=false
    courseDetailsOpen.value=false
    view.value = ''
    classId.value = ''
    coursePage.value = 0
    classSearch.value = ''
    classFinderVisible.value = false
    dateDraft.value = selectedDay.value
    dateError.value = ''
    emit('available', false)
    emit('scope', '')
    applyQueryPreset()
    if (owner.value) load()
  },
  { flush: 'sync' },
)
watch(
  () => personal.schedule?.revision,
  () => {
    if (!owner.value) return
    const current = scopeState.data?.scopes
    if (current?.view === 'STUDENT' && current.teachingEnabled && !current.viewHasTeaching) loadScopes()
    else load()
  },
)
onMounted(() => {
  scrollRoot = calendarRoot.value?.closest('.workspace-content')
  scrollRoot?.addEventListener('scroll', navigationScrolled, { passive: true })
  document.addEventListener('campthink-workspace-ready', restoreNavigationScroll, true)
  document.addEventListener('visibilitychange', copyVisibilityChanged)
  applyQueryPreset()
  load()
  if (import.meta.env.DEV) window.addEventListener('campthink-demo-clock', demoClockChanged)
  timer = createForegroundPoll({ interval: 300000, run: () => !state.loading && !courseDetailsOpen.value && load() })
  changeNoticeTimer = createForegroundPoll({ interval: 60000, run: () => !state.loading && !courseDetailsOpen.value && changeNotices.value?.refresh() })
  timer.start(); changeNoticeTimer.start()
})
onBeforeUnmount(() => {
  disposed = true
  clearTimeout(navigationTimer)
  if (navigationFrame !== null) window.cancelAnimationFrame(navigationFrame)
  scrollRoot?.removeEventListener('scroll', navigationScrolled)
  document.removeEventListener('campthink-workspace-ready', restoreNavigationScroll, true)
  document.removeEventListener('visibilitychange', copyVisibilityChanged)
  timer?.stop()
  changeNoticeTimer?.stop()
  window.removeEventListener('campthink-demo-clock', demoClockChanged)
  resource.reset()
  scopes.reset()
})
</script>
<template>
  <section ref="calendarRoot" class="unified-calendar">
    <div v-if="owner" class="calendar-graph-toolbar">
      <div class="calendar-graph-week">
        <div class="calendar-period-controls">
          <details ref="datePicker" class="calendar-date-picker">
            <summary ref="datePickerTrigger" :aria-label="`选择课表日期，当前展示${showWeek ? visibleMonday + '所在周' : visibleSelectedDay}`">
              <svg class="calendar-date-icon" viewBox="0 0 20 20" aria-hidden="true"><rect x="3" y="4.5" width="14" height="12.5" rx="2.5"/><path d="M6.5 2.75v3m7-3v3M3 8.5h14"/></svg>
              <span class="calendar-date-caption">选日期</span>
              <span v-if="showWeek" class="calendar-date-value">{{ visibleMonday.slice(5).replace('-', '/') }} — {{ addDays(visibleMonday, 6).slice(5).replace('-', '/') }}</span>
              <span v-else class="calendar-date-value">{{ selectedDayLabel }}</span>
              <svg class="calendar-date-caret" viewBox="0 0 16 16" aria-hidden="true"><path d="m4.5 6.5 3.5 3.5 3.5-3.5"/></svg>
              <span class="calendar-read-indicator" :class="{ active: state.loading }" aria-hidden="true"></span>
            </summary>
            <form class="calendar-date-jump" novalidate @submit.prevent="jumpDate">
              <label>日期<DateField v-model="dateDraft" aria-label="查看课表日期" :aria-describedby="dateHintId" :aria-invalid="!!dateError" :min="CALENDAR_DATE_MIN" :max="CALENDAR_DATE_MAX" required :disabled="shortcutUnavailable" @input="dateError=''" @change="jumpDate" /></label>
              <button type="submit" :disabled="shortcutUnavailable">查看</button>
            </form>
            <p :id="dateHintId" :role="dateError ? 'alert' : 'status'" class="calendar-date-hint">{{ dateError||dateHint }}</p>
          </details>
          <nav class="calendar-week-controls" aria-label="课表日期导航">
            <button type="button" :disabled="navigationUnavailable||!periodStepAllowed(-1)" :aria-label="showWeek ? '上一周' : '前一天'" @click="stepPeriod(-1)"><svg viewBox="0 0 20 20" aria-hidden="true"><path d="m12 5-5 5 5 5"/></svg></button>
            <button type="button" class="calendar-period-shortcut" :disabled="shortcutUnavailable" @click="currentDay">今天</button>
            <button type="button" class="calendar-period-shortcut" :disabled="shortcutUnavailable" @click="currentWeek">本周</button>
            <button type="button" :disabled="navigationUnavailable||!periodStepAllowed(1)" :aria-label="showWeek ? '下一周' : '后一天'" @click="stepPeriod(1)"><svg viewBox="0 0 20 20" aria-hidden="true"><path d="m8 5 5 5-5 5"/></svg></button>
          </nav>
        </div>
        <div class="calendar-toolbar-trailing">
          <div class="calendar-view-switch" role="group" aria-label="课表视图">
            <button type="button" aria-label="单日课表" :aria-pressed="!showWeek" @click="setDisplay(false)">单日</button>
            <button type="button" aria-label="整周课表" :aria-pressed="showWeek" @click="setDisplay(true)">整周</button>
          </div>
          <nav v-if="['TEACHER','COUNSELOR','SECRETARY'].includes(state.week?.view)" class="calendar-own-actions" aria-label="考勤工作台">
            <button type="button" :disabled="recordUnavailable" @click="router.push({path:'/zhongde-attendance',query:{view:state.week.view,from:state.week.monday,to:state.week.sunday,return:'timetable',...returnContext}})">{{state.week.view==='COUNSELOR'?'请假审批':state.week.view==='TEACHER'?'点名与请假':'考勤汇总'}}</button>
          </nav>
          <nav v-if="state.week?.view==='STUDENT'" class="calendar-own-actions" aria-label="请假与本人考勤">
            <button type="button" :disabled="recordUnavailable||scopeState.loading" @click="requestLeave"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 4h8m-8 0v3h8V4M7 5H5v16h14V5h-3M8 12h8m-8 4h5"/></svg>请假</button>
            <RouterLink v-if="ownAttendanceDestination" :to="ownAttendanceDestination"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 3H5v18h14V3h-3M8 3h8v4H8zM8 14l3 3 5-6"/></svg>本学期考勤</RouterLink>
          </nav>
        </div>
        <aside v-if="needsIdentity" class="calendar-academic-proof" aria-label="连接教务">
          <div><p>用教务课表更新本学期安排，系统会自动匹配学籍。</p><button type="button" :disabled="unavailable" @click="emit('connect-academic')">连接教务</button></div>
        </aside>
      </div>
      <div v-if="scopeState.data" class="calendar-graph-filters">
        <label v-if="scopeState.data.scopes.views.length>1">范围<SelectField v-model="view" aria-label="查看范围" :disabled="unavailable||scopeState.loading" @change="changeView"><option v-for="v in scopeState.data.scopes.views" :key="v" :value="v">{{ labels[v] }}</option></SelectField></label>
        <label v-if="scopeState.data.total>1||classId||classSearch">班级<SelectField v-model="classId" aria-label="筛选班级" :disabled="unavailable||scopeState.loading" @change="changeClass"><option value="">全部负责班级</option><option v-if="outsideClassOption" :value="classId">指定班级</option><option v-for="c in scopeState.data.scopes.classes" :key="c.id" :value="c.id">{{ c.college }} · {{ c.name }}</option></SelectField></label>
      </div>
      <span class="calendar-quiet-hint" role="status" aria-live="polite">{{ navigationStatus }}</span>
    </div>
    <ClassReminderHost inline />
    <p v-if="scopeState.error" class="calendar-error" role="alert">{{ scopeState.error }} <RouterLink v-if="queryPreset?.error" to="/timetable">重新打开课表</RouterLink><button v-else type="button" @click="loadScopes()">重试</button></p>
    <p v-if="state.error" class="calendar-error" role="alert">{{ state.error }} <button v-if="!state.unsupported" type="button" @click="load()">重试</button><button v-if="coursePage>0&&!state.unsupported" type="button" :disabled="state.loading" @click="firstCoursePage">第一页</button></p>
    <p v-if="(scopeState.loading || state.loading) && !displayCalendar" class="calendar-loading" role="status">{{ showWeek ? '正在读取课表…' : '正在读取当天课程…' }}</p>
    <form v-if="classFinderVisible" class="calendar-class-search" @submit.prevent="searchClasses"><label>班级<input v-model="classSearch" maxlength="100" placeholder="班级或学院" :disabled="unavailable||scopeState.loading"/></label><button type="submit" :disabled="unavailable||scopeState.loading">搜索</button><span>{{ scopeState.data?.page+1 }}/{{ scopeState.data?.totalPages }}</span><button type="button" :disabled="!scopeState.data||scopeState.data.page===0||unavailable" @click="classId='';loadScopes(scopeState.data.page-1)">上一页</button><button type="button" :disabled="!scopeState.data||scopeState.data.page+1>=scopeState.data.totalPages||unavailable" @click="classId='';loadScopes(scopeState.data.page+1)">下一页</button></form>
    <template v-if="displayCalendar">
      <AttendanceCockpit v-if="leadership" v-show="showWeek" :counts="state.week.summary.attendance" :planned="state.week.summary.plannedClasses" :absent-students="state.week.summary.absentStudents" :from="state.week.monday" :to="state.week.sunday" :stale="state.stale" :summary-context="summaryContext">
        <template #assistant><AttendanceStatisticsAsk v-if="statisticsScope" class="calendar-statistics-assistant" :owner="owner" :scope="statisticsScope" :scope-label="summaryContext.scopeLabel" :disabled="summaryContext.disabled" /></template>
        <template #action><RouterLink v-if="!unavailable" :to="{path:'/zhongde-attendance',query:{view:state.week.view,tool:'evidence',from:state.week.monday,to:state.week.sunday,classId:classId||undefined}}">查看记录</RouterLink></template>
      </AttendanceCockpit>
      <nav v-if="hasCoursePages && (showWeek || previousCoursePage || nextCoursePage)" class="calendar-pagination" aria-label="课程明细分页">
        <span>{{ showWeek ? `整周明细 ${state.pagination.page + 1}/${state.pagination.totalPages}页` : '当天明细' }}</span>
        <button type="button" :disabled="unavailable || !previousCoursePage" @click="stepCourse(-1)">上一页</button>
        <button type="button" :disabled="unavailable || !nextCoursePage" @click="stepCourse(1)">下一页</button>
      </nav>
      <CollegeWeekAgenda v-if="leadership" :entries="state.week.entries" :monday="state.week.monday" :today="state.week.today" :selected-day="showWeek ? '' : visibleSelectedDay" :total="state.pagination?.total ?? state.week.entries.length" :page="state.pagination?.page||0" :size="state.pagination?.size||50" :view="state.week.view" :disabled="recordUnavailable" :date-disabled="navigationUnavailable" :pending="state.loading" :partial-day="partialDay" @day="selectDay" @open="open" />
      <VisualTimetable v-else ref="visualCalendar" :week="showWeek" :entries="state.week.entries" :bells="state.week.bells" :monday="state.week.monday" :today="state.week.today" :selected-day="visibleSelectedDay" :owner="owner" :view="state.week.view" :pending="state.loading" :disabled="unavailable||scopeState.loading" :date-disabled="navigationUnavailable" :record-disabled="recordUnavailable" :bound="scopeState.data?.scopes.viewHasTeaching" :partial="partialDay" @choose-date="selectDay" @day="highlightCourseDate" @open="open" @associate="emit('associate')" @import="emit('import')" @edit="editPersonal" @detail-active="detailActive" @attendance-updated="attendanceUpdated" @bind="bindStudent"><template #actions="{entry, segment}"><CourseEntryCopy :entry="entry" :scope="copyScope" :as-of="state.week.now" :segment="segment" /></template></VisualTimetable>
      <TeachingChangeNotices v-if="state.week.teachingEnabled&&['STUDENT','TEACHER'].includes(state.week.view)" ref="changeNotices" :owner="owner" :disabled="unavailable||scopeState.loading" @open="openChangedNotice" @new-change="changed"/>
      <details v-if="state.week.warnings.length" class="calendar-explanations"><summary>待核对 {{state.week.warnings.length}}</summary><p v-for="warning in state.week.warnings" :key="warning">{{warning}}</p></details>
      <p v-if="noticeError" class="calendar-error" role="status">{{noticeError}}<button type="button" :disabled="unavailable" @click="load()">刷新</button></p>
    </template>
  </section>
</template>
<style scoped>
.calendar-statistics-assistant{margin-top:12px}
.calendar-academic-proof{margin:10px 0 14px;padding:10px 14px;border:1px solid var(--assistant-line,#d6c9b7);border-radius:14px;background:var(--assistant-panel,#f5efe5)}
.calendar-academic-proof>div{display:flex;align-items:center;justify-content:space-between;gap:8px 14px;flex-wrap:wrap}
.calendar-academic-proof p{flex:1 1 160px;margin:0;color:var(--assistant-ink,#263645);font-size:13px;line-height:1.6}
.calendar-academic-proof>div button{min-height:44px;padding:8px 12px;border:1px solid var(--assistant-line,#d6c9b7);border-radius:10px;color:var(--assistant-accent,#725536);background:var(--assistant-surface,#fff);font:inherit;font-size:14px;cursor:pointer}
.calendar-academic-proof>div button:disabled{opacity:.55;cursor:default}
.calendar-academic-proof>div button:focus-visible{outline:2px solid currentColor;outline-offset:2px}
.calendar-own-actions{display:flex;align-items:center;gap:8px;margin:0}
.calendar-own-actions :is(button,a){display:inline-flex;align-items:center;justify-content:center;gap:6px;min-height:40px;height:40px;padding:0 13px;border:1px solid rgba(0,0,0,.08);border-radius:11px;background:#fff;color:var(--assistant-ink,#1d1d1f);font:inherit;font-size:13.5px;font-weight:560;box-shadow:0 1px 2px rgba(0,0,0,.025);text-decoration:none;cursor:pointer;white-space:nowrap;transition:background-color 140ms ease,border-color 140ms ease,transform 140ms ease}
.calendar-own-actions svg{width:16px;height:16px;fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round;opacity:.78}
.calendar-own-actions :is(button,a):hover:not(:disabled){background-color:#f2f2f7;border-color:rgba(0,0,0,.12)}
.calendar-own-actions button:active:not(:disabled){transform:scale(.97)}
.calendar-own-actions :is(button,a):focus-visible{outline:2px solid var(--assistant-accent,#3075c3);outline-offset:2px}
.calendar-own-actions button:disabled{opacity:.5;cursor:default}
@media(prefers-reduced-motion:reduce){.calendar-own-actions button{transition:none}.calendar-own-actions button:active:not(:disabled){transform:none}}
.calendar-toolbar{display:flex;align-items:center;justify-content:space-between;gap:16px;flex-wrap:wrap;margin-bottom:18px}.calendar-toolbar .calendar-controls{flex:1;min-width:0;margin:0}.calendar-toolbar .calendar-date-jump{margin:0;flex:none;gap:8px}.calendar-toolbar .calendar-date-jump>label{font-size:0}.calendar-toolbar .calendar-date-jump :deep(.date-field){width:180px}.calendar-quiet-hint{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap}.calendar-reading-notes{margin-top:24px;color:var(--assistant-muted);font-size:13px}.calendar-reading-notes summary{min-height:44px;align-content:center;cursor:pointer}.calendar-empty{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:12px;min-height:30vh;text-align:center}.calendar-empty .navigation-icon{width:38px;height:38px;color:var(--assistant-accent)}.calendar-empty h2{font-size:22px;letter-spacing:-.02em;font-weight:500;margin:0;color:var(--assistant-ink)}.calendar-empty p{font-size:14px;margin:0;color:var(--assistant-muted)}
@media(max-width:760px){.calendar-toolbar{align-items:stretch;gap:14px}.calendar-toolbar .calendar-controls{flex-basis:100%}.calendar-toolbar .calendar-date-jump{width:100%}.calendar-toolbar .calendar-date-jump>label{flex:1}.calendar-toolbar .calendar-date-jump :deep(.date-field){width:100%}.calendar-empty{min-height:25vh}.calendar-empty h2{font-size:20px}}

.leadership-records-heading { margin: 30px 0 16px; font-size: 20px; font-weight: 600; letter-spacing: -.025em; }
.unified-calendar {
  --calendar-switch-button-height: 34px;
  --calendar-view-bar-height: 0px;
  color: var(--assistant-ink, #1d1d1f);
  font-size: 16px;
  line-height: 1.65;
}
.calendar-read-indicator{width:6px;height:6px;flex:none;margin-left:8px;border-radius:50%;background:var(--assistant-accent,#087f7b);opacity:0;transition:opacity 120ms ease-out}.calendar-read-indicator.active{opacity:1}.calendar-graph-week .calendar-week-controls button{min-width:44px;transition:background-color 120ms ease-out,transform 120ms ease-out}.calendar-graph-week .calendar-week-controls button:active:not(:disabled){transform:scale(.96);background:var(--assistant-soft,#e3f3ef)}
@media(prefers-reduced-motion:reduce){.calendar-read-indicator,.calendar-graph-week .calendar-week-controls button{transition:none}.calendar-graph-week .calendar-week-controls button:active:not(:disabled){transform:none}}
.calendar-controls {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.calendar-date-jump { display: flex; align-items: flex-end; flex-wrap: wrap; gap: 8px; margin: 0 0 6px; }
.calendar-date-jump label { display: grid; gap: 6px; color: var(--assistant-muted, #5d6876); font-size: 14px; line-height: 1.6; }
.calendar-date-jump input { min-width: 0; width: 190px; min-height: 44px; box-sizing: border-box; padding: 8px 12px; border: 1px solid var(--assistant-line, #e2e7ec); border-radius: 12px; background: var(--assistant-surface, #fff); color: var(--assistant-ink, #29323c); font: inherit; font-size: 16px; font-variant-numeric: tabular-nums; caret-color: var(--assistant-accent, #0b62db); color-scheme: light; }
.calendar-date-jump input:disabled { opacity: .6; cursor: not-allowed; }
.calendar-date-jump input[aria-invalid='true'] { border-color: var(--assistant-danger, #a43e42); }
.calendar-date-hint { margin: 6px 0 20px; color: var(--assistant-muted, #5d6876); font-size: 14px; line-height: 1.7; overflow-wrap: anywhere; }
.calendar-date-hint.calendar-error { color: var(--assistant-danger, #a43e42); }
.calendar-controls label {
  font-size: 12px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.calendar-controls select { max-width: min(400px, 60vw); }
.calendar-class-search, .calendar-pagination {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 13px;
  margin: 12px 0 20px;
}
.calendar-class-search label { display: flex; align-items: center; gap: 8px; }
.calendar-class-search input {
  min-width: 0;
  width: min(260px, 48vw);
  min-height: 44px;
  border: 1px solid var(--assistant-line, #e2e7ec);
  border-radius: 10px;
  padding: 8px 12px;
  font: inherit;
  color: inherit;
  background: var(--assistant-surface, #fff);
}
.calendar-pagination span { margin-right: auto; }
.calendar-day-list time small { display: block; margin-bottom: 3px; }
.calendar-pending, .calendar-attendance:is([data-status='UNKNOWN'], [data-status='LATE'],[data-status='EARLY_LEAVE']) {
  color: var(--assistant-warning, #8b5e14);
  background: var(--assistant-warning-soft, #fff4d9);
}
.calendar-recorded-absence, .calendar-attendance[data-status='ABSENT'] {
  color: var(--assistant-danger, #a43e42);
  background: var(--assistant-danger-soft, #fdeced);
}
.calendar-attendance[data-status='ON_TIME'] {
  color: var(--assistant-success, #216b4c);
  background: var(--assistant-success-soft, #eaf6ef);
}
.calendar-totals :is(.calendar-pending, .calendar-recorded-absence), .calendar-attendance {
  padding: 5px 9px;
  border-radius: 8px;
}
.calendar-totals :is(.calendar-pending, .calendar-recorded-absence) strong { color: inherit; }
.calendar-controls select,
button {
  font: inherit;
  color: inherit;
  min-height: 44px;
  border: 1px solid var(--assistant-line, #e2e7ec);
  background: #fff;
  border-radius: 12px;
  padding: 9px 13px;
}
button {
  cursor: pointer;
  transition: background-color 180ms ease-out;
}
button:hover:not(:disabled) {
  background: var(--assistant-soft, #eaf0f6);
}
button:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
.calendar-range {
  color: var(--assistant-muted, #5d6876);
  font-size: 14px;
  font-variant-numeric: tabular-nums;
  margin-left: auto;
}
nav {
  display: flex;
  gap: 4px;
}
nav svg {
  width: 18px;
  height: 18px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.6;
  display: block;
}
.calendar-focus {
  display: flex;
  align-items: center;
  gap: 24px;
  justify-content: space-between;
  padding: 24px;
  border:0;
  background:var(--assistant-soft,#eaf2ff);
  border-radius:16px;
}
.calendar-focus > div > span {
  font-size: 14px;
  color: var(--assistant-muted, #5d6876);
}
h2 {
  font-size: 26px;
  font-weight: 600;
  line-height: 1.3;
  letter-spacing: -0.025em;
  margin: 8px 0 10px;
}
.calendar-focus p {
  font-size: 14px;
  color: var(--assistant-muted, #5d6876);
  margin: 4px 0;
}
.calendar-primary {
  background: var(--assistant-accent, #536f90);
  border-color: transparent;
  color: #fff;
  white-space: nowrap;
  font-weight: 500;
}
.calendar-primary:hover:not(:disabled) {
  background: var(--assistant-accent-hover, #405b7b);
}
.calendar-totals {
  display: flex;
  gap: 20px;
  align-items: baseline;
  flex-wrap: wrap;
  padding: 20px 0;
  font-size: 14px;
  color: var(--assistant-muted, #5d6876);
}
.calendar-totals strong {
  font-weight: 600;
  color: var(--assistant-ink, #29323c);
  font-variant-numeric: tabular-nums;
  margin: 0 4px;
}
.calendar-totals small {
  margin-left: auto;
}
.calendar-warning,
.calendar-error {
  color: #a24439;
}
.calendar-day-tabs {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 4px;
  margin: 8px 0 20px;
}
.calendar-day-tabs button {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 8px 2px;
  border: 0;
  background: transparent;
  font-size: 13px;
}
.calendar-day-tabs strong {
  font-weight: 500;
}
.calendar-day-tabs span {
  font-size: 12px;
  color: var(--assistant-muted, #5d6876);
}
.calendar-day-tabs button[aria-pressed='true'] {
  background: var(--assistant-soft, #eaf0f6);
  color: var(--assistant-accent, #536f90);
}
.calendar-day-list {
  padding: 0;
  margin: 0;
  list-style: none;
}
.calendar-day-list li {
  display: flex;
  align-items: center;
  gap: 20px;
  padding: 20px 0;
  border-bottom: 1px solid var(--assistant-line, #e2e7ec);
}
.calendar-day-list time {
  width: 132px;
  flex: none;
  font-size: 14px;
  font-variant-numeric: tabular-nums;
  color: var(--assistant-muted, #5d6876);
}
.calendar-day-list li > div {
  flex: 1;
  min-width: 0;
}
.calendar-day-list strong {
  font-size: 17px;
  font-weight: 500;
  overflow-wrap: anywhere;
}
.calendar-day-list p {
  font-size: 14px;
  color: var(--assistant-muted, #5d6876);
  margin: 5px 0;
}
.calendar-day-list small {
  font-size: 12px;
  color: var(--assistant-muted, #5d6876);
}
.calendar-attendance {
  font-size: 13px;
  color: var(--assistant-accent, #536f90);
  white-space: nowrap;
}
.cancelled > div > strong {
  text-decoration: line-through;
}
.calendar-no-next,
.calendar-empty,
.calendar-loading {
  padding: 24px 0;
  color: var(--assistant-muted, #5d6876);
  font-size: 14px;
}
.calendar-week-toggle {
  border: 0;
  background: transparent;
  color: var(--assistant-accent, #536f90);
  margin-top: 16px;
}
.calendar-explanations {
  font-size: 13px;
  margin: 20px 0;
  color: var(--assistant-muted, #5d6876);
}
summary {
  min-height: 44px;
  align-content: center;
  cursor: pointer;
}
.calendar-footnote {
  font-size: 12px;
  line-height: 1.8;
  color: var(--assistant-muted, #5d6876);
  margin-top: 24px;
}
.calendar-grid-scroll {
  overflow-x: auto;
  margin-top: 14px;
  scrollbar-color: var(--assistant-accent, #536f90) transparent;
}
.calendar-grid {
  display: grid;
  grid-template-columns: 72px repeat(7, minmax(110px, 1fr));
  grid-template-rows: 44px repeat(8, minmax(74px, auto));
  min-width: 850px;
}
.grid-corner,
.grid-day,
.grid-time {
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  font-weight: 500;
  color: var(--assistant-muted, #5d6876);
}
.grid-time {
  flex-direction: column;
  font-variant-numeric: tabular-nums;
  font-size: 11px;
  line-height: 1.4;
}
.grid-time b {
  font-size: 13px;
  margin-bottom: 3px;
}
.grid-cell {
  border-top: 1px solid var(--assistant-line, #e2e7ec);
  border-left: 1px solid var(--assistant-line, #e2e7ec);
}
.grid-course {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 5px;
  align-items: flex-start;
  justify-content: center;
  text-align: left;
  margin: 4px;
  padding: 8px;
  border: 0;
  background: var(--assistant-soft, #eaf0f6);
  overflow-wrap: anywhere;
}
.grid-course strong {
  font-size: 13px;
  font-weight: 500;
}
.grid-course span,
.grid-course small {
  font-size: 12px;
  color: var(--assistant-muted, #5d6876);
}
:focus-visible {
  outline: 2px solid var(--assistant-accent, #536f90);
  outline-offset: 3px;
}
::selection {
  background: var(--assistant-soft, #eaf0f6);
  color: var(--assistant-ink, #29323c);
}
@media (max-width: 760px) {
  .calendar-controls {
    gap: 8px;
  }
  .calendar-range {
    margin-left: 0;
    font-size: 13px;
  }
  .calendar-controls nav {
    margin-left: auto;
  }
  .calendar-focus {
    align-items: flex-start;
    flex-direction: column;
    gap: 16px;
    padding-top: 8px;
  }
  h2 {
    font-size: 24px;
  }
  .calendar-primary {
    width: 100%;
  }
  .calendar-totals {
    gap: 10px 16px;
  }
  .calendar-totals small {
    flex-basis: 100%;
    margin: 0;
  }
  .calendar-day-list li {
    flex-wrap: wrap;
    gap: 8px 12px;
    padding: 18px 0;
  }
  .calendar-day-list time {
    width: 100%;
    font-size: 13px;
  }
  .calendar-day-list li > button {
    min-width: 64px;
  }
  .calendar-day-tabs {
    gap: 2px;
  }
  .calendar-day-tabs strong {
    font-size: 12px;
  }
  .calendar-day-tabs span {
    font-size: 11px;
  }
  .calendar-grid {
    min-width: 850px;
  }
}
@media (prefers-reduced-motion: reduce) {
  button {
    transition: none;
  }
}
@media (max-width: 760px) {
  .calendar-controls {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    gap: 10px 12px;
  }
  .calendar-controls .calendar-range {
    grid-column: 1;
    grid-row: 1;
    align-self: center;
  }
  .calendar-controls nav {
    grid-column: 2;
    grid-row: 1;
    justify-self: end;
  }
  .calendar-controls label {
    min-width: 0;
    flex-direction: column;
    align-items: flex-start;
    gap: 4px;
  }
  .calendar-controls select {
    width: 100%;
    min-width: 0;
    max-width: 100%;
    padding-inline: 10px;
  }
  .calendar-controls nav button {
    padding-inline: 12px;
  }
}
</style>

<style scoped>
.calendar-graph-toolbar{margin:0 0 14px}
.calendar-graph-filters{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:8px}
.calendar-graph-filters:empty{display:none}
.calendar-graph-filters label{display:flex;align-items:center;gap:8px;white-space:nowrap;font-size:12px;color:var(--assistant-muted)}
.calendar-graph-filters select{min-height:40px;max-width:230px;font-size:13.5px}
.calendar-graph-week{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px 12px}
.calendar-period-controls{
  display:inline-flex;align-items:center;flex-wrap:nowrap;gap:0;min-width:0;
  border-radius:12px;background:#fff;border:1px solid rgba(0,0,0,.075);
  box-shadow:0 1px 2px rgba(0,0,0,.025);
}
.calendar-toolbar-trailing{display:flex;align-items:center;flex-wrap:wrap;gap:8px;margin-left:auto}
.calendar-view-switch{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));width:max-content;max-width:100%;gap:2px;padding:3px;height:40px;box-sizing:border-box;border-radius:11px;background:rgba(0,0,0,.055)}
.calendar-view-switch button{display:inline-flex;align-items:center;justify-content:center;min-height:34px;height:34px;padding:0 14px;border:0;border-radius:8px;background:transparent;color:#6e6e73;font-size:13.5px;font-weight:560;line-height:1;white-space:nowrap;touch-action:manipulation;cursor:pointer;transition:background-color 140ms ease,color 140ms ease,transform 120ms ease}
.calendar-view-switch button[aria-pressed='true']{background:#fff;color:#1d1d1f;font-weight:640;box-shadow:0 1px 2px rgba(0,0,0,.08)}
.calendar-view-switch button:active:not(:disabled){transform:scale(.97)}
.calendar-graph-week .calendar-week-controls{
  display:inline-flex;align-items:center;flex:none;gap:2px;height:38px;box-sizing:border-box;
  padding:2px 4px;margin-left:0;border-radius:0 11px 11px 0;background:transparent;
  border:0;border-left:1px solid rgba(0,0,0,.07);box-shadow:none;
}
.calendar-graph-week .calendar-week-controls button{display:inline-flex;align-items:center;justify-content:center;min-width:32px;min-height:32px;height:32px;padding:0 9px;font-size:13px;border:0;border-radius:8px;background:transparent;color:var(--assistant-ink,#1d1d1f);cursor:pointer;transition:background-color 120ms ease,transform 120ms ease}
.calendar-graph-week .calendar-week-controls .calendar-period-shortcut{padding-inline:10px;font-weight:600}
.calendar-graph-week .calendar-week-controls button:hover:not(:disabled){background:rgba(0,0,0,.05)}
.calendar-graph-week .calendar-week-controls svg{width:16px;height:16px;stroke:currentColor;stroke-width:1.8;fill:none;stroke-linecap:round;stroke-linejoin:round}
.calendar-date-picker{min-width:0;position:relative}
.calendar-date-picker summary{
  position:relative;display:inline-flex;align-items:center;gap:7px;min-width:44px;min-height:38px;height:38px;
  padding:0 12px;list-style:none;font-size:13.5px;font-weight:620;line-height:1;font-variant-numeric:tabular-nums;
  box-sizing:border-box;white-space:nowrap;border-radius:11px 0 0 11px;background:transparent;border:0;
  box-shadow:none;color:var(--assistant-ink,#1d1d1f);cursor:pointer;transition:background-color 140ms ease;
}
.calendar-date-caption{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap}
.calendar-date-icon{width:15px;height:15px;flex:none;fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round;opacity:.68}
.calendar-date-value{letter-spacing:-.01em}
.calendar-date-caret{width:14px;height:14px;flex:none;fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round;opacity:.55;transition:transform 160ms ease}
.calendar-date-picker[open] .calendar-date-caret{transform:rotate(180deg)}
.calendar-date-picker .calendar-read-indicator{position:absolute;top:5px;right:5px;margin-left:0}
.calendar-date-picker summary:hover{background:#f2f2f7;border-color:rgba(0,0,0,.12)}
.calendar-date-picker summary::-webkit-details-marker{display:none}
.calendar-date-picker[open]{flex:0 1 auto}
.calendar-date-picker[open] summary{background:#fff;border-color:rgba(48,117,195,.35)}
.calendar-date-picker[open] .calendar-date-jump{margin-top:10px}
.calendar-date-picker .calendar-date-hint{font-size:12px;max-width:35ch;margin:6px 0 0}
.calendar-academic-proof{flex-basis:100%}
.unified-calendar .calendar-pagination{margin:8px 0;font-size:12px}
.calendar-graph-toolbar button:focus-visible,.calendar-date-picker summary:focus-visible,.calendar-view-switch button:focus-visible{outline:2px solid var(--assistant-accent,#3075c3);outline-offset:-2px}
@media(max-width:760px){
  .calendar-graph-week{gap:8px}
  .calendar-period-controls{width:100%;justify-content:space-between}
  .calendar-toolbar-trailing{width:100%;margin-left:0;justify-content:space-between}
  .calendar-own-actions{flex:1;justify-content:flex-end}
}
@media(max-width:480px){
  .calendar-toolbar-trailing{gap:8px}
  .calendar-view-switch{flex:none}
  .calendar-own-actions{flex:1 1 auto}
  .calendar-own-actions :is(button,a){flex:1;padding-inline:10px;font-size:13px}
}
@media(max-width:360px){
  .calendar-period-controls{column-gap:4px}
  .calendar-date-picker summary{padding-inline:9px;font-size:12.5px}
}
@media(forced-colors:active){.calendar-graph-week .calendar-week-controls{background:Canvas;border:1px solid CanvasText;box-shadow:none}.calendar-view-switch{outline:1px solid CanvasText;outline-offset:-1px}.calendar-view-switch button[aria-pressed='true']{forced-color-adjust:none;background:Highlight;color:HighlightText}}
@media(prefers-reduced-motion:reduce){.calendar-view-switch button,.calendar-date-caret{transition:none}.calendar-view-switch button:active:not(:disabled){transform:none}}
</style>
