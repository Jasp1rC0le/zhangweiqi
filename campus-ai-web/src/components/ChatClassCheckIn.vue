<script setup>
import { ArrowRight, CircleCheck } from '@element-plus/icons-vue'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { readStudentCheckInRecords, readStudentCheckInStatus, readTeacherCheckInProgress, readTeacherCheckInStatus, readTeachingAccess, readTeachingTeacherDay } from '@/api/teaching'
import { CHECK_IN_METHOD_LABELS, checkInCourseName, checkInLessonId, checkInMethod, checkInProgressFocus, checkInReceiptMethodLabel, classCheckInUrl, matchingCheckInCourses, studentAttendanceUrl, teacherRollCallUrl, validatedTeacherCheckInProgress, validatedTeacherCheckInStatus } from '@/utils/checkInLink'
import { isCurrentStudentCheckIn, recordedAttendanceSummary, scopedStudentCheckInSummary, validCurrentCheckIn } from '@/utils/studentCheckInSummary'
import { ATTENDANCE_STATUSES, rollCallWindow, teachingClock, teachingDate, validatedTeacherDay } from '@/utils/teaching'

const props = defineProps({
  action: { type: String, required: true }, method: String, focus: String,
  lessonId: String, courseName: String, personalReceipt: Object, disabled: Boolean,
})
const emit = defineEmits(['result'])
const controller = new AbortController()
const status = ref(null)
const resultEntry = shallowRef(null)
const loading = ref(true)
const failure = ref('')
const summaryTitle = ref(null)
const choiceList = ref(null)
const visibleChoiceCount = ref(3)
const chosenLessonId = ref(checkInLessonId(props.lessonId))
let reading = false
let reread = false
let choosingAgain = false
let focusResult = false
let currentReceiptLessonId = ''
const ownAttendance = { href: studentAttendanceUrl(), label: '查看本人考勤' }
const rollCall = { href: teacherRollCallUrl(), label: '查看任课点名' }
const lessonRoster = lessonId => ({ ...rollCall, href: teacherRollCallUrl(lessonId) })
const ownLessonAttendance = (lessonId, course) => ({
  href: studentAttendanceUrl(lessonId),
  label: '查看本节考勤',
  linkName: course ? '查看本节考勤 · ' + course : undefined,
})

const summary = computed(() => {
  if (loading.value) return { title: '正在核对签到…' }
  if (resultEntry.value) return resultEntry.value
  if (failure.value === 'UNBOUND') return {
    title: props.personalReceipt ? '关联本人学籍后即可查询' : '关联学籍后就能签到',
    href: '/zhongde-attendance',
    label: '打开考勤',
  }
  if (failure.value) return { title: '暂时没查到签到状态', retry: true }

  const { openLessons: available, latest, deviceBlocked, otherStudentReviewPending } = status.value
  const requestedCourse = props.action === 'AVAILABILITY' ? checkInCourseName(props.courseName) : ''
  const openLessons = matchingCheckInCourses(available, requestedCourse)
  const recorded = recordedAttendanceSummary(status.value.latestAttendance, latest)
  const pending = openLessons.filter(lesson => lesson.status === 'UNKNOWN')
  const target = pending.length === 1 ? pending[0] : null
  const signable = pending.filter(lesson => lesson.browserReserved !== true)
  const checkIn = { href: classCheckInUrl(), label: '打开签到' }
  const checkingStatus = props.action === 'STATUS'
  if (!checkingStatus && deviceBlocked && pending.length) return {
    title: '请用自己的设备签到',
    detail: otherStudentReviewPending === true
      ? '此浏览器有另一位学生的核验待处理。也可请老师点名。'
      : '当前浏览器已关联另一位学生。也可请老师登记。',
    blocked: true,
    ...(target ? ownLessonAttendance(target.lessonId, target.course) : ownAttendance),
  }
  const currentCheckIn = latest && isCurrentStudentCheckIn(latest.attendanceStatus, latest.currentCheckIn)
  const correction = currentCheckIn ? '' : ATTENDANCE_STATUSES[latest?.attendanceStatus]
  const earlier = latest ? [currentCheckIn ? '最近一次签到' : '曾签到', latest.course, teachingClock(latest.recordedAt),
    correction ? '当前考勤为' + correction : ''].filter(Boolean).join(' · ') : recorded ? '最近考勤 · ' + recorded.title : ''
  if (!checkingStatus) {
    if (signable.length) return {
      title: signable.length === 1 ? '《' + signable[0].course + '》签到已开放' : signable.length + ' 节课开放签到',
      ...checkIn,
    }
    if (pending.length) return {
      title: '请用自己的设备签到',
      detail: '此浏览器已用于本轮另一位学生的核验。也可请老师点名。',
      blocked: true,
      ...(target ? ownLessonAttendance(target.lessonId, target.course) : ownAttendance),
    }
    if (props.action === 'AVAILABILITY' && openLessons.length === 1) {
      const lesson = openLessons[0]
      return {
        title: '《' + lesson.course + '》已记为' + ATTENDANCE_STATUSES[lesson.status],
        ...ownLessonAttendance(lesson.lessonId, lesson.course),
      }
    }
    if (requestedCourse) return { title: '《' + requestedCourse + '》当前没有待签到的课次', ...ownAttendance }
    return {
      title: '现在没有待签到的课程',
      detail: earlier,
      ...(deviceBlocked ? ownAttendance : checkIn),
    }
  }
  const previousForTarget = target && latest?.lessonId === target.lessonId
  if (pending.length) return {
    title: target ? '《' + target.course + '》仍待点名' : pending.length + ' 节课待点名',
    detail: previousForTarget ? '曾自主签到 · ' + teachingClock(latest.recordedAt) : earlier,
    ...(target && (previousForTarget || !earlier) ? ownLessonAttendance(target.lessonId, target.course) : ownAttendance),
  }
  const activeLesson = openLessons.length === 1 ? openLessons[0] : null
  if (activeLesson && (latest?.lessonId !== activeLesson.lessonId || latest.attendanceStatus !== activeLesson.status)) return {
    title: '《' + activeLesson.course + '》已记为' + ATTENDANCE_STATUSES[activeLesson.status],
    ...ownLessonAttendance(activeLesson.lessonId, activeLesson.course),
  }
  if (!activeLesson && recorded) return recorded
  if (latest) return {
    title: currentCheckIn ? '签到已保存' : latest.attendanceStatus === 'ON_TIME' ? '已登记到课' : '当前考勤为' + correction,
    detail: [latest.course, teachingClock(latest.recordedAt) + (currentCheckIn ? ' 自主签到' : ' 曾签到')].join(' · '),
    success: currentCheckIn,
    ...ownLessonAttendance(latest.lessonId),
  }
  return { title: '今天还没有已登记的考勤', ...ownAttendance }
})

const canChooseAnother = computed(() => !loading.value && !summary.value.choices &&
  (summary.value.switchable || (chosenLessonId.value && (summary.value.lessonId || summary.value.retry))))
const visibleChoices = computed(() => props.personalReceipt
  ? summary.value.choices?.slice(0, visibleChoiceCount.value) : summary.value.choices)
const hasMoreChoices = computed(() => props.personalReceipt && summary.value.choices?.length > visibleChoiceCount.value)

async function showMoreChoices(event) {
  const focus = event.currentTarget.matches(':focus-visible')
  const firstNew = visibleChoiceCount.value
  visibleChoiceCount.value += 4
  if (!focus) return
  await nextTick()
  choiceList.value?.querySelectorAll('button')[firstNew]?.focus()
}

function lessonCaption(lesson, includeDate = false) {
  const time = lesson.startsAt && lesson.endsAt ? teachingClock(lesson.startsAt) + '–' + teachingClock(lesson.endsAt) : ''
  return [lesson.className, includeDate && time && teachingDate(lesson.startsAt), time].filter(Boolean).join(' · ')
}

async function readRoundProgress(lessonId, focus) {
  const includePending = focus === 'PENDING'
  const { data } = await readTeacherCheckInProgress(lessonId, includePending, controller.signal)
  if (controller.signal.aborted) return null
  const progress = validatedTeacherCheckInProgress(data, lessonId, includePending)
  const roster = lessonRoster(lessonId)
  const includeDate = Boolean(progress.startsAt && teachingDate(progress.startsAt) !== teachingDate(progress.serverNow))
  const scope = {
    context: [progress.course, lessonCaption(progress, includeDate)].filter(Boolean).join(' · '),
    switchable: Boolean(checkInCourseName(props.courseName)),
    lessonId,
  }
  if (includePending) return {
    title: progress.pending ? `还有 ${progress.pending} 人待点名` : '本节课没有待点名学生',
    pendingNames: progress.pendingNames,
    href: teacherRollCallUrl(lessonId, progress.pending ? 'pending' : 'all'),
    label: progress.pending ? '查看待点名名单' : '查看本节课点名',
    ...scope,
  }
  const previous = focus === 'PREVIOUS' || !progress.active
  const receipt = previous ? progress.lastClosedRound : progress.currentRound
  const title = focus === 'PREVIOUS' ? '上一轮' : previous ? '最近一轮' : '本轮'
  if (!receipt) return {
    title: !previous ? '本轮签到人数暂不可查' : '暂无可核对的' + (focus === 'PREVIOUS' ? '上一轮' : '') + '签到结果',
    ...roster,
    ...scope,
  }
  const state = previous
    ? `${teachingDate(receipt.endedAt)} ${teachingClock(receipt.endedAt)} 结束`
    : `本课待点名 ${progress.pending} 人`
  return {
    title: `${title}签到 ${receipt.signedCount} 人`,
    detail: [checkInReceiptMethodLabel(receipt), state].join(' · '),
    href: classCheckInUrl(lessonId),
    label: '查看签到详情',
    ...scope,
  }
}

async function readStaffEntry(focus) {
  const { data: access } = await readTeachingAccess(controller.signal)
  if (controller.signal.aborted) return null
  if (typeof access?.enabled !== 'boolean' || !Array.isArray(access.views)) throw new Error('签到权限读取不完整')
  if (!access.enabled) return { title: '教学考勤暂未开放' }
  if (!access.views.includes('TEACHER')) {
    if (focus) return { title: '任课教师可查看课堂签到进度', href: '/zhongde-attendance', label: '查看考勤' }
    return access.views.length && !access.views.includes('STUDENT')
      ? { title: '当前账号可查看授权考勤', href: '/zhongde-attendance', label: '查看考勤' }
      : null
  }
  if (focus && chosenLessonId.value) return readRoundProgress(chosenLessonId.value, focus)
  const { data } = await readTeachingTeacherDay(controller.signal)
  if (controller.signal.aborted) return null
  const day = validatedTeacherDay(data)
  const now = Date.parse(day.serverNow)
  if (day.page.totalPages > 1) return { title: '今天课次较多，请在任课点名选择', ...rollCall }
  const courseName = focus && !choosingAgain ? checkInCourseName(props.courseName) : ''
  const lessons = matchingCheckInCourses(day.page.items.filter(lesson => !lesson.cancelled), courseName)
  const open = lessons.filter(lesson => rollCallWindow(lesson, now) === 'OPEN')
  const candidates = focus && (courseName || choosingAgain || !open.length)
    ? lessons.filter(lesson => Date.parse(lesson.startsAt) <= now || rollCallWindow(lesson, now) === 'OPEN')
    : open
  if (focus && (candidates.length > 1 || choosingAgain && candidates.length > 0))
    return { title: '选择要查的课次', choices: candidates }
  if (candidates.length > 1) return { title: '选一节任课课程', ...rollCall }
  const lesson = candidates[0]
  if (!lesson && courseName) return {
    title: lessons.length ? '这门课还没到点名时间' : '今天没有匹配的任课课次',
    switchable: true,
  }
  if (!lesson) return { title: focus ? '今天暂无可核对的任课课次' : '现在没有可点名的任课课次', ...rollCall }
  if (focus) return readRoundProgress(lesson.id, focus)
  const { data: statusData } = await readTeacherCheckInStatus(lesson.id, controller.signal)
  if (controller.signal.aborted) return null
  const current = validatedTeacherCheckInStatus(statusData, lesson.id)
  const counts = `按时 ${current.onTime} 人 · 待点名 ${current.unknown} 人`
  const roster = { ...lessonRoster(lesson.id), lessonId: lesson.id }
  if (current.activeMethodLabel) return {
    title: `《${current.course}》${current.activeMethodLabel}进行中`,
    detail: counts,
    href: classCheckInUrl(lesson.id),
    label: '查看正在进行的签到',
    lessonId: lesson.id,
  }
  if (current.finalized || current.unknown === 0) return {
    ...roster,
    title: current.finalized ? '点名已完成' : '暂无待点名',
    context: `${current.course} · 按时 ${current.onTime} 人`,
    href: teacherRollCallUrl(lesson.id, 'all'),
    label: '查看本节课点名',
    linkName: '查看本节课点名 · ' + current.course,
  }
  if (props.action === 'STATUS' || !current.open) {
    return {
      title: current.open ? `《${current.course}》按时 ${current.onTime} 人` : `《${current.course}》当前无法发起签到`,
      detail: current.open ? `待点名 ${current.unknown} 人` : counts,
      ...roster,
    }
  }
  const method = checkInMethod(props.method)
  const label = CHECK_IN_METHOD_LABELS[method]
  return {
    title: `《${current.course}》可以发起${label || '签到'}`,
    href: classCheckInUrl(lesson.id, method),
    label: label ? `打开${label}` : '选择签到方式',
    lessonId: lesson.id,
  }
}

function chooseLesson(lessonId, event) {
  if (props.disabled || loading.value || (lessonId && !summary.value.choices?.some(lesson => lesson.id === lessonId))) return
  focusResult = document.activeElement === event.currentTarget
  chosenLessonId.value = lessonId
  currentReceiptLessonId = ''
  if (!lessonId) choosingAgain = true
  emit('result', '正在核对签到…')
  void load()
}

function retryRead(event) {
  focusResult = document.activeElement === event.currentTarget
  void load()
}

async function load() {
  if (controller.signal.aborted) return
  if (reading) {
    reread = true
    return
  }
  reading = true
  loading.value = true
  failure.value = ''
  status.value = null
  resultEntry.value = null
  const signal = controller.signal
  try {
    if (props.personalReceipt) {
      const { data } = await readStudentCheckInRecords(props.personalReceipt, signal)
      if (signal.aborted) return
      const picked = chosenLessonId.value || currentReceiptLessonId
      const result = scopedStudentCheckInSummary(data, props.personalReceipt, picked)
      if (props.personalReceipt.current && result.lessonId) currentReceiptLessonId = result.lessonId
      resultEntry.value = result
      return
    }
    const focus = checkInProgressFocus(props.focus)
    const requestsTeacher = props.action === 'START' || Boolean(focus)
    if (requestsTeacher) {
      const entry = await readStaffEntry(focus)
      if (signal.aborted) return
      if (entry) { resultEntry.value = entry; return }
    }
    const response = await readStudentCheckInStatus(signal).catch(error => {
      if (error.response?.status === 403) return null
      throw error
    })
    if (signal.aborted) return
    if (!response) {
      const entry = requestsTeacher || props.action === 'AVAILABILITY' ? null : await readStaffEntry()
      if (signal.aborted) return
      resultEntry.value = entry
      if (!entry) failure.value = 'UNBOUND'
      return
    }
    const { data } = response
    if (!Array.isArray(data?.openLessons) || typeof data.deviceBlocked !== 'boolean'
      || data.openLessons.some(lesson => !checkInLessonId(lesson?.lessonId)
        || typeof lesson.course !== 'string' || !Object.hasOwn(ATTENDANCE_STATUSES, lesson.status))
      || (data.latest && (!checkInLessonId(data.latest.lessonId)
        || typeof data.latest.course !== 'string' || !Object.hasOwn(ATTENDANCE_STATUSES, data.latest.attendanceStatus)
        || !validCurrentCheckIn(data.latest.currentCheckIn, data.latest.attendanceStatus)
        || !Number.isFinite(Date.parse(data.latest.recordedAt)))))
      throw new Error('Invalid check-in status')
    recordedAttendanceSummary(data.latestAttendance, data.latest)
    status.value = data
  } catch (error) {
    if (!signal.aborted) failure.value = props.personalReceipt && error.response?.status === 403 ? 'UNBOUND' : 'RETRY'
  } finally {
    reading = false
    if (reread && !signal.aborted) {
      reread = false
      void load()
    } else if (!signal.aborted) {
      loading.value = false
      const result = summary.value
      const personalContext = props.personalReceipt && resultEntry.value ? { ...props.personalReceipt, selected: result.receiptTarget }
        : status.value && props.action === 'STATUS' ? {} : null
      emit('result', [result.title, result.context, result.detail].filter(Boolean).join(' · '), result.lessonId, personalContext)
      if (focusResult) {
        focusResult = false
        await nextTick()
        if (!signal.aborted && document.activeElement === document.body) summaryTitle.value?.focus({ preventScroll: true })
      }
    }
  }
}

function checkOnReturn() {
  if (document.visibilityState === 'visible') void load()
}

onMounted(() => {
  const { signal } = controller
  document.addEventListener('visibilitychange', checkOnReturn, { signal })
  window.addEventListener('pageshow', event => { if (event.persisted) checkOnReturn() }, { signal })
  void load()
})
onBeforeUnmount(() => controller.abort())
</script>

<template>
  <div class="chat-check-in" :class="{ verified: summary.success, blocked: summary.blocked }">
    <div class="chat-check-in-copy" role="status" aria-atomic="true" :aria-busy="loading">
      <p ref="summaryTitle" class="chat-check-in-title" tabindex="-1">
        <CircleCheck v-if="summary.success" aria-hidden="true" />
        <span>{{ summary.title }}</span>
      </p>
      <p v-if="summary.context" class="chat-check-in-detail">{{ summary.context }}</p>
      <p v-if="summary.detail" class="chat-check-in-detail">{{ summary.detail }}</p>
    </div>
    <ul v-if="visibleChoices" ref="choiceList" class="chat-check-in-choices" role="list" :aria-label="personalReceipt ? '可查询的本人课次' : '可查询的任课课次'">
      <li v-for="lesson in visibleChoices" :key="lesson.id">
        <button class="chat-check-in-choice" type="button" :disabled="disabled" @click="chooseLesson(lesson.id, $event)">
          <span>
            <strong>{{ lesson.course }}</strong>
            <small>{{ [lesson.resultLabel, lessonCaption(lesson, personalReceipt && personalReceipt.from !== personalReceipt.to), lesson.resultDetail].filter(Boolean).join(' · ') }}</small>
          </span>
          <ArrowRight aria-hidden="true" />
        </button>
      </li>
    </ul>
    <ul v-if="summary.pendingNames?.length" class="chat-check-in-people" aria-label="待点名名单预览">
      <li v-for="(name, index) in summary.pendingNames" :key="index">{{ name }}</li>
    </ul>
    <div v-if="hasMoreChoices || summary.retry || summary.href && !disabled || canChooseAnother" class="chat-check-in-actions">
      <button v-if="hasMoreChoices" class="chat-check-in-action chat-check-in-switch" type="button" :disabled="disabled" @click="showMoreChoices">显示更多课次</button>
      <button v-if="summary.retry" class="chat-check-in-action" type="button" :disabled="disabled" @click="retryRead">重试</button>
      <a v-else-if="summary.href && !disabled" class="chat-check-in-action" :href="summary.href" :aria-label="summary.linkName">
        {{ summary.label }} <ArrowRight aria-hidden="true" />
      </a>
      <button v-if="canChooseAnother" class="chat-check-in-action chat-check-in-switch" type="button" :disabled="disabled"
        @click="chooseLesson('', $event)">换课次</button>
    </div>
  </div>
</template>

<style scoped>
.chat-check-in {
  --check-in-ink: var(--assistant-ink, #263445);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 18px;
  max-width: 38rem;
  padding: 14px 16px;
  border: 1px solid var(--page-line);
  border-radius: 14px;
  color: var(--check-in-ink);
  background: var(--page-face);
  box-shadow: var(--page-shadow-surface);
}
.chat-check-in.verified .chat-check-in-title svg { color: var(--page-success); }
.chat-check-in.blocked .chat-check-in-title { color: var(--page-warning); }
.chat-check-in-copy { flex: 1 1 12rem; min-width: 0; overflow-wrap: anywhere; }
.chat-check-in-title { display: flex; gap: 7px; align-items: baseline; margin: 0; font-size: 17px; font-weight: 650; }
.chat-check-in-title span { font-variant-numeric: tabular-nums; }
.chat-check-in-title svg { align-self: center; flex: none; width: 1.1em; height: 1.1em; }
.chat-check-in-detail { margin: 4px 0 0; font-size: 14px; line-height: 1.55; font-variant-numeric: tabular-nums; }
.chat-check-in-choices {
  display: grid;
  flex: 1 0 100%;
  min-inline-size: 0;
  gap: 6px;
  margin: 6px 0 0;
  padding: 0;
  list-style: none;
}
.chat-check-in-choice {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  inline-size: 100%;
  min-block-size: 48px;
  padding: 8px 10px;
  border: 1px solid color-mix(in srgb, var(--check-in-ink) 14%, transparent);
  border-radius: 9px;
  background: var(--assistant-choice-surface, color-mix(in srgb, Canvas 80%, transparent));
  color: inherit;
  font: inherit;
  text-align: start;
  overflow-wrap: anywhere;
  cursor: pointer;
}
.chat-check-in-choice strong, .chat-check-in-choice small { display: block; }
.chat-check-in-choice strong { font-size: 14px; font-weight: 650; line-height: 1.4; }
.chat-check-in-choice small { margin-block-start: 3px; font-size: 13px; line-height: 1.35; font-variant-numeric: tabular-nums; }
.chat-check-in-choice svg { inline-size: 1em; block-size: 1em; }
@media (hover: hover) {
  .chat-check-in-choice:enabled:hover { border-color: currentColor; }
}
.chat-check-in-choice:disabled { opacity: .55; cursor: default; }
.chat-check-in-people {
  flex: 1 0 100%;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(7rem, 100%), 1fr));
  gap: 4px 24px;
  margin: 6px 0 0;
  padding: 9px 0 3px 20px;
  border-top: 1px solid color-mix(in srgb, var(--check-in-ink) 13%, transparent);
  font-size: 14px;
  overflow-wrap: anywhere;
}
.chat-check-in-action {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  min-height: 44px;
  padding: 0 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: inherit;
  font: inherit;
  font-weight: 650;
  text-decoration: underline;
  text-underline-offset: 4px;
  cursor: pointer;
}
.chat-check-in-action svg { width: 1em; height: 1em; }
.chat-check-in-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 0 6px; min-inline-size: 0; }
.chat-check-in-action:focus-visible, .chat-check-in-choice:focus-visible, .chat-check-in-title:focus-visible { outline: 2px solid currentColor; outline-offset: 2px; }
.chat-check-in-switch { font-size: 14px; font-weight: 500; }
.chat-check-in-action:disabled { opacity: .55; cursor: default; }
</style>
