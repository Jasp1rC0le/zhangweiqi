<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ElDialog } from 'element-plus'
import SheetHandle from './SheetHandle.vue'
import { addDays } from '@/utils/timetable'
import { timetableGrid, courseTone, contiguousCourse } from '@/utils/timetableGrid'
import { courseLocation } from '@/utils/courseLocation'
import { ATTENDANCE_STATUSES } from '@/utils/teaching'
import CourseAttendancePanel from './CourseAttendancePanel.vue'
import { leaveEligibleEntries } from '@/utils/courseAttendance'
import { useTimetableClock } from '@/utils/useTimetableClock'
import { animateContentChange, stopContentMotion } from '@/utils/interactionMotion'
const props = defineProps({ entries: { type: Array, default: () => [] }, bells: { type: Array, default: () => [] }, monday: String, today: String, selectedDay: String, owner: String, view: String, disabled: Boolean, dateDisabled: Boolean, pending: Boolean, recordDisabled: Boolean, bound:Boolean, partial: Boolean, week: { type: Boolean, default: true } })
const emit = defineEmits(['day', 'choose-date', 'open', 'associate', 'import', 'edit', 'detail-active', 'attendance-updated', 'bind'])
const model = computed(() => timetableGrid(props.entries, props.bells)), selected = ref([]), details = ref(false)
const activeAttendance = ref(''), workflowLocks = ref({}), attendanceChanged = ref(false)
const workflowLocked = computed(() => Object.values(workflowLocks.value).some(Boolean))
const detailMode=ref('course'),sheetExpanded=ref(false),sheetDragHeight=ref(null)
const dailyStage = ref(null)
const gridStage = ref(null)
watch(() => props.selectedDay, async (next, prev) => {
  if (props.week || !next || !prev || next === prev) return
  const direction = next > prev ? 1 : -1
  await nextTick()
  animateContentChange(dailyStage.value, globalThis, { axis: 'x', distance: direction * 14, opacity: 0.68, duration: 230 })
})
watch(() => props.week, async (isWeek) => {
  await nextTick()
  animateContentChange(isWeek ? gridStage.value : dailyStage.value, globalThis, { distance: 8, opacity: 0.72, duration: 240 })
})
const sheetSize = computed(() => {
  if (sheetDragHeight.value !== null) return `${sheetDragHeight.value}px`
  if (sheetExpanded.value) return '92dvh'
  return props.view === 'STUDENT' ? 'min(67dvh, 580px)' : '54dvh'
})
function expandForField(event){if(event.target.matches?.('input,textarea,[role=combobox]'))sheetExpanded.value=true}
const now=useTimetableClock()
const leaveChoices=computed(()=>leaveEligibleEntries(props.entries,now.value.getTime()))
// Keep the school's period rails present even on empty weeks or weeks without late classes.
const rows = computed(() => Array.from({ length: Math.max(8, props.bells.length, model.value.rows.length) }, (_, index) => ({ period: index + 1, ...props.bells.find(bell => bell.period === index + 1) })))
const selectedIndex = computed(() => weekdays.findIndex((_, index) => addDays(props.monday, index) === props.selectedDay))
const weekdays = ['一', '二', '三', '四', '五', '六', '日']
const scheduledDays = computed(() => new Set(props.entries.map(entry => entry.weekday)))
const sheetHeading = computed(() => {
  const iso = (!props.week && props.selectedDay) || props.monday || ''
  const parts = iso.split('-').map(Number)
  if (parts.length !== 3 || parts.some(Number.isNaN)) return props.week ? '整周安排' : '当日安排'
  const [y, m, d] = parts
  if (props.week) return `${y}年${m}月`
  const wd = selectedIndex.value >= 0 ? ` 周${weekdays[selectedIndex.value]}` : ''
  return `${y}年${m}月${d}日${wd}`
})
const sheetSummary = computed(() => {
  if (props.pending) return '同步中…'
  if (props.week) {
    const count = model.value.groups.length + model.value.extras.length
    return count ? `本周 ${count} 节` : '本周无课'
  }
  const count = dailyAgenda.value.length
  return count ? `${count} 节课` : '今日无课'
})
const dailyAgenda = computed(() => {
  const weekday = Math.max(0, selectedIndex.value) + 1
  return [
    ...model.value.groups.filter(group => group.weekday === weekday),
    ...model.value.extras.filter(entry => entry.weekday === weekday).map(entry => ({
      key: JSON.stringify([entry.id]), start: entry.startPeriod, end: entry.endPeriod,
      tone: courseTone(entry.name), entries: [entry],
    })),
  ].map(group => {
    const first = group.entries[0]
    const overlap = group.entries.length > 1 && !group.continuous
    const start = group.entries.map(entry => entry.startTime).filter(Boolean).sort()[0]
    const end = group.entries.map(entry => entry.endTime).filter(Boolean).sort().at(-1)
    const periods = group.start === group.end ? `第${group.start}节` : `第${group.start}—${group.end}节`
    return {
      ...group,
      startLabel: start?.slice(0, 5),
      endLabel: end?.slice(0, 5),
      periods: group.start ? periods : '',
      title: overlap ? `${group.entries.length} 项安排` : first.name,
      caption: overlap ? group.entries.map(entry => entry.name).join('、') :
        [courseLocation(first.room).short, props.view === 'TEACHER' ? first.className : first.teacher].filter(Boolean).join(' · '),
      status: agendaStatus(group),
    }
  }).sort((a, b) => (a.startLabel || '99:99').localeCompare(b.startLabel || '99:99') || (a.start || 99) - (b.start || 99))
})
function agendaStatus(group) {
  if (group.entries.every(entry => entry.cancelled)) return '已取消'
  if (group.entries.some(entry => entry.conflict) || group.entries.length > 1 && !group.continuous) return '安排冲突'
  if (props.view !== 'STUDENT') return ''
  const statuses = new Set(group.entries.map(entry => entry.attendance || 'UNKNOWN'))
  if (statuses.size > 1) return '分段考勤'
  const status = group.entries[0].attendance
  return status && status !== 'UNKNOWN' ? ATTENDANCE_STATUSES[status] : ''
}
const continuousSelection = computed(() => contiguousCourse(selected.value, props.bells))
const groupedStudentCourse = computed(() => props.view === 'STUDENT' && continuousSelection.value)
const detailTitle = computed(() => detailMode.value==='leave-picker'?'选择请假课程':selected.value.length === 1 || continuousSelection.value ? selected.value[0].name : `${selected.value.length}项安排`)
function detailTime(entry) {
  if (!groupedStudentCourse.value) return entry.timeLabel
  const first = selected.value[0], last = selected.value.at(-1)
  const start = first.startTime || props.bells.find(bell => bell.period === first.startPeriod)?.start
  const end = last.endTime || props.bells.find(bell => bell.period === last.endPeriod)?.end
  return start && end ? `${start.slice(0, 5)}—${end.slice(0, 5)}` : entry.timeLabel
}
function attendanceHeading(entry) {
  if (selected.value.length === 1) return ''
  if (!groupedStudentCourse.value) return '本节考勤'
  const periods = entry.startPeriod === entry.endPeriod
    ? `第${entry.startPeriod}节` : `第${entry.startPeriod}—${entry.endPeriod}节`
  return `${periods} · ${entry.timeLabel}`
}
function toggleAttendance(id) {
  if (!props.recordDisabled && !workflowLocked.value)
    activeAttendance.value = activeAttendance.value === id ? '' : id
}
function show(entries) { if (props.disabled) return; detailMode.value='course';workflowLocks.value = {}; attendanceChanged.value = false; selected.value = entries; activeAttendance.value = entries.length === 1 ? entries[0].id : ''; emit('day',entries[0].date); details.value = true }
function requestLeave(){if(props.disabled||props.pending||props.recordDisabled||workflowLocked.value||!props.owner||props.view!=='STUDENT')return;selected.value=[];activeAttendance.value='';workflowLocks.value={};attendanceChanged.value=false;detailMode.value='leave-picker';details.value=true}
function chooseLeave(entry){if(props.disabled||props.recordDisabled||!props.bound||workflowLocked.value||!leaveChoices.value.some(item=>item.id===entry.id))return;detailMode.value='leave';selected.value=[entry];activeAttendance.value=entry.id;emit('day',entry.date)}
function bind(){if(workflowLocked.value)return;details.value=false;emit('bind')}
defineExpose({requestLeave})
function clearPrivateDetails() { attendanceChanged.value = false; workflowLocks.value = {}; details.value = false; selected.value = []; activeAttendance.value = ''; emit('detail-active', false) }
function closeDetails(done) { if (workflowLocked.value) return; if (typeof done === 'function') done(); else details.value = false }
function openCourseDay(date) {
  if (props.dateDisabled || workflowLocked.value) return
  closeDetails()
  emit('choose-date', date)
}
function detailClosed() { if (attendanceChanged.value) { attendanceChanged.value = false; emit('attendance-updated') } emit('detail-active', false) }
watch(() => props.owner, clearPrivateDetails, { flush: 'sync' })
watch(() => props.entries, clearPrivateDetails, {flush:'post'})
watch(() => props.disabled, value => { if (value) clearPrivateDetails() }, { flush: 'sync' })
watch(() => props.monday, clearPrivateDetails)
watch(details, value => { sheetExpanded.value=false;sheetDragHeight.value=null;if (value) emit('detail-active', true) }, { flush: 'sync' })
onBeforeUnmount(() => {
  stopContentMotion(dailyStage.value)
  stopContentMotion(gridStage.value)
  emit('detail-active', false)
})
function record(entry) { if (props.recordDisabled || entry.cancelled || workflowLocked.value) return; details.value = false; emit('open', entry) }
function edit(entry) { if (props.disabled || props.pending || workflowLocked.value) return; details.value = false; emit('edit', entry) }
</script>
<template>
  <section class="visual-timetable" :class="{ 'is-pending': pending, 'is-daily': !week }" :aria-label="week ? '整周课表' : '单日课表'" :aria-busy="pending">
      <div class="visual-sheet-header">
        <strong class="visual-sheet-date">{{ sheetHeading }}</strong>
        <span class="visual-sheet-count" :class="{ 'is-empty': !pending && (week ? !model.groups.length && !model.extras.length : !dailyAgenda.length) }">{{ sheetSummary }}</span>
      </div>
      <div class="visual-days" role="group" aria-label="按星期查看">
        <span v-if="week" aria-hidden="true"></span>
        <button v-for="(label, index) in weekdays" :key="label" type="button" :disabled="dateDisabled" :class="{ today: addDays(monday,index) === today, chosen: addDays(monday,index) === selectedDay }" :aria-pressed="addDays(monday,index) === selectedDay" :aria-label="`${addDays(monday,index)} 周${label}`" :aria-description="scheduledDays.has(index + 1) ? '有课程安排' : undefined" :data-scheduled="scheduledDays.has(index + 1)" @click="emit('choose-date', addDays(monday,index))"><b>周{{ label }}</b><span>{{ addDays(monday,index).slice(5).replace('-','/') }}</span></button>
      </div>
      <div v-if="!week" ref="dailyStage" class="visual-daily">
        <ul v-if="dailyAgenda.length" class="visual-daily-list" aria-label="当天课程">
          <li v-for="group in dailyAgenda" :key="group.key">
            <button type="button" class="visual-daily-course" :data-tone="group.tone" :disabled="disabled" @click="show(group.entries)">
              <span v-if="group.startLabel" class="visual-daily-time"><strong>{{ group.startLabel }}</strong><small v-if="group.endLabel">{{ group.endLabel }}</small></span>
              <span v-else class="visual-daily-time">{{ group.periods || '时间待定' }}</span>
              <span class="visual-daily-axis" aria-hidden="true"><i class="visual-daily-dot"></i></span>
              <span class="visual-daily-details">
                <strong>{{ group.title }}</strong>
                <span v-if="group.caption">{{ group.caption }}</span>
                <small v-if="group.status || (group.periods && group.startLabel)">{{ [group.startLabel && group.periods, group.status].filter(Boolean).join(' · ') }}</small>
              </span>
              <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m8 5 5 5-5 5"/></svg>
            </button>
          </li>
        </ul>
        <div v-else class="visual-daily-empty">
          <p>{{ pending ? '正在读取当天课程…' : partial ? '本页无当天课程' : '当天暂无课程' }}</p>
          <button v-if="!partial && !entries.length" type="button" :disabled="disabled" @click="emit('import')">导入课表</button>
        </div>
      </div>
      <div v-else ref="gridStage" class="visual-grid" :style="{ '--period-count': rows.length }">
        <template v-for="row in rows" :key="row.period">
          <div class="visual-time" :style="{ gridColumn:1, gridRow:row.period }"><strong>{{ row.period }}</strong><span v-if="row.start">{{ row.start }}</span></div>
          <span v-for="day in 7" :key="day" class="visual-cell" :data-period="row.period" :data-weekday="day" :style="{ gridColumn:day+1, gridRow:row.period }" aria-hidden="true"></span>
        </template>
        <button v-for="group in model.groups" :key="group.key" class="visual-course" :data-tone="group.tone" :class="{ cancelled: group.entries.every(entry=>entry.cancelled), conflict: group.entries.some(entry=>entry.conflict), single: group.start===group.end }" type="button" :disabled="disabled" :style="{ gridColumn:group.weekday+1, gridRow:`${group.start} / span ${group.end-group.start+1}` }" :aria-label="group.entries.map(entry=>`${entry.date} ${entry.name} ${entry.timeLabel} ${entry.room || ''}`).join('；')" @click="show(group.entries)">
          <strong>{{ group.entries.length>1 && !group.continuous?`${group.entries.length}项安排`:group.entries[0].name }}</strong><span v-if="group.entries.length>1 && !group.continuous">{{group.entries.slice(0,2).map(entry=>entry.name).join('、')}}</span>
          <span v-if="group.entries.length === 1 || group.continuous" class="visual-room" :title="courseLocation(group.entries[0].room).full">{{ courseLocation(group.entries[0].room).short }}</span>
          <small v-if="group.continuous" class="visual-stack">第{{ group.start }}—{{ group.end }}节<template v-if="view==='STUDENT' && group.entries.some(entry=>entry.attendance && entry.attendance!=='UNKNOWN')"> · {{group.entries.every(entry=>entry.attendance===group.entries[0].attendance)?ATTENDANCE_STATUSES[group.entries[0].attendance]:'分段考勤'}}</template></small>
          <small v-else-if="group.entries.length > 1" class="visual-stack">{{ group.entries.length }}项</small>
          <small v-else-if="group.entries[0].cancelled">已取消</small>
          <small v-else-if="group.entries[0].conflict">冲突</small>
          <small v-else-if="view==='STUDENT' && group.entries[0].attendance && group.entries[0].attendance!=='UNKNOWN'" class="visual-attendance">{{ATTENDANCE_STATUSES[group.entries[0].attendance]}}</small>
        </button>
        <div v-if="!entries.length" class="visual-empty">
          <svg viewBox="0 0 48 48" aria-hidden="true"><rect x="8" y="11" width="32" height="30" rx="6"/><path d="M15 7v9m18-9v9M8 22h32m-24 8h6m4 0h6"/></svg>
          <p>本周暂无安排</p><button type="button" :disabled="disabled" @click="emit('import')">导入</button>
        </div>
      </div>
      <div v-if="week && model.extras.length" class="visual-extras" aria-label="按钟点安排的课程">
        <button v-for="entry in model.extras" :key="entry.id" type="button" :data-tone="courseTone(entry.name)" :disabled="disabled" @click="show([entry])"><time>周{{ weekdays[entry.weekday-1] }} · {{ entry.timeLabel }}</time><strong>{{ entry.name }}</strong><span>{{ entry.room }}</span></button>
      </div>
    <ElDialog v-model="details" :title="detailTitle" :class="{'course-sheet-expanded':sheetExpanded,'course-sheet-dragging':sheetDragHeight!==null,'course-student-sheet':view==='STUDENT'}" :style="{'--course-sheet-size':sheetSize}" class="course-detail-dialog" modal-class="course-detail-overlay" width="min(480px, calc(100vw - 32px))" align-center :show-close="false" :before-close="closeDetails" :close-on-click-modal="!workflowLocked" :close-on-press-escape="!workflowLocked" append-to-body destroy-on-close @closed="detailClosed">
      <template #header="{ titleId }">
        <SheetHandle v-model:expanded="sheetExpanded" :dismiss-locked="workflowLocked" @drag="sheetDragHeight=$event" @close="closeDetails()" />
        <div class="course-detail-heading">
          <h2 :id="titleId">{{ detailTitle }}</h2>
          <button type="button" class="course-detail-close" aria-label="关闭课程详情" :disabled="workflowLocked" @click="closeDetails()"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg></button>
        </div>
      </template>
      <div class="course-detail-content" :class="{ 'course-detail-segments': groupedStudentCourse }" @focusin="expandForField">
        <div v-if="detailMode==='leave-picker'" class="course-leave-picker">
          <div v-if="!bound" class="course-activity-empty"><p>先关联学籍，再使用请假与考勤</p><button type="button" @click="bind">关联学籍</button></div>
          <template v-else-if="leaveChoices.length"><button v-for="entry in leaveChoices" :key="entry.id" type="button" class="course-leave-choice" @click="chooseLeave(entry)"><span><strong>{{entry.name}}</strong><small>{{entry.date.slice(5).replace('-','/')}} · {{entry.timeLabel}}</small><small>{{courseLocation(entry.room).full}}</small></span><svg viewBox="0 0 20 20" aria-hidden="true"><path d="m8 5 5 5-5 5"/></svg></button></template>
          <div v-else class="course-activity-empty"><p>本周暂无可请假课程</p><button type="button" @click="closeDetails()">返回课表</button></div>
        </div>
        <article v-for="entry in selected" v-else :key="entry.id" class="course-detail-entry">
          <template v-if="!groupedStudentCourse || entry === selected[0]">
            <h3 v-if="selected.length > 1 && !groupedStudentCourse">{{ continuousSelection ? `第${entry.startPeriod}—${entry.endPeriod}节` : entry.name }}</h3>
            <div class="course-detail-meta">
              <span><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="5" width="18" height="16" rx="3"/><path d="M7 3v4m10-4v4M3 11h18"/></svg><time :datetime="entry.date">{{ entry.date.replaceAll('-', '/') }} 周{{ weekdays[entry.weekday-1] }}</time></span>
              <span><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>{{ detailTime(entry) }}</span>
              <button
                v-if="week && detailMode === 'course' && entry === selected[0]"
                type="button"
                class="course-detail-day-link"
                :disabled="dateDisabled || workflowLocked"
                @click="openCourseDay(entry.date)"
              >查看当天课表</button>
            </div>
            <div class="course-detail-location">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M19 10c0 5-7 11-7 11S5 15 5 10a7 7 0 1 1 14 0Z"/><circle cx="12" cy="10" r="2.5"/></svg>
              <div><span>上课地点</span><p>{{ courseLocation(entry.room).full || '地点未填写' }}</p></div>
            </div>
            <p v-if="entry.teacher" class="course-detail-teacher"><span>教师</span>{{ entry.teacher }}</p>
            <h3 v-if="groupedStudentCourse" class="course-attendance-list-heading">本节考勤</h3>
          </template>
          <span v-if="entry.cancelled" class="course-detail-status">已取消</span>
          <span v-else-if="entry.conflict" class="course-detail-status">安排冲突</span>
          <template v-if="view==='STUDENT' && entry.lessonId && !entry.cancelled">
            <CourseAttendancePanel sheet :owner="owner" :lesson-id="entry.lessonId" :snapshot-status="entry.attendance || undefined"
              :segment-label="attendanceHeading(entry)" :actions-collapsed="activeAttendance !== entry.id"
              :actions-locked="workflowLocked" :initial-leave="detailMode==='leave'" :disabled="recordDisabled"
              @toggle-actions="toggleAttendance(entry.id)" @lock="workflowLocks[entry.id]=$event" @updated="attendanceChanged=true">
              <template v-if="groupedStudentCourse" #actions>
                <slot name="actions" :entry="entry" :segment="true" />
                <button v-if="entry.sources?.includes('PERSONAL')" type="button" class="course-segment-edit"
                  :disabled="disabled || pending || workflowLocked" @click="edit(entry)">修改本段</button>
              </template>
            </CourseAttendancePanel>
          </template>
          <div v-else-if="view==='STUDENT' && !entry.lessonId && !entry.cancelled" class="course-detail-unlinked"><span>{{bound?'本节尚未关联学校考勤课次':'关联学籍后可查看本节考勤'}}</span><button v-if="!bound" type="button" class="course-detail-attendance-toggle" @click="bind">关联学籍</button></div>
          <div v-if="!groupedStudentCourse || !entry.lessonId" class="course-detail-actions">
            <slot name="actions" :entry="entry" />
            <button v-if="entry.sources?.includes('PERSONAL')" type="button" :class="{ 'course-detail-primary': !entry.lessonId }" :disabled="disabled||pending||workflowLocked" @click="edit(entry)">修改课程</button>
            <button v-if="view !== 'STUDENT' && entry.lessonId && !entry.cancelled" type="button" class="course-detail-primary" :disabled="recordDisabled||workflowLocked" @click="record(entry)">{{ view === 'TEACHER' && entry.canMark ? '本节点名' : '查看本节考勤' }}</button>
            <button v-else-if="!entry.teacher && entry.sources?.includes('PERSONAL')" type="button" :disabled="disabled||workflowLocked" @click="details=false;emit('associate')">关联教师</button>
          </div>
        </article>
      </div>
    </ElDialog>
  </section>
</template>
<style scoped>
.visual-course>.visual-attendance{font-weight:600}
.visual-timetable{
  --rail:48px;--row-height:74px;
  --schedule-surface:#ffffff;--schedule-rule:rgba(0,0,0,.06);--schedule-muted:#86868b;
  --schedule-selected:#3075c3;--schedule-on-selected:#ffffff;
  min-width:0;padding:0;border-radius:20px;background:var(--schedule-surface);
  border:1px solid rgba(0,0,0,.06);
  color:var(--assistant-ink,#1d1d1f);
  box-shadow:0 1px 2px rgba(0,0,0,.025),0 8px 24px -12px rgba(0,0,0,.06);
  overflow:clip;
  font-variant-numeric:tabular-nums;
}
.visual-sheet-header{
  display:flex;align-items:baseline;justify-content:space-between;gap:12px;
  padding:16px 20px 4px;background:var(--schedule-surface);
}
.visual-sheet-date{
  font-size:15px;font-weight:650;letter-spacing:-.015em;color:var(--assistant-ink,#1d1d1f);
  font-variant-numeric:tabular-nums;
}
.visual-sheet-count{
  font-size:12.5px;font-weight:580;color:var(--schedule-selected);
  padding:2px 9px;border-radius:999px;background:rgba(48,117,195,.09);
  font-variant-numeric:tabular-nums;
}
.visual-sheet-count.is-empty{color:var(--schedule-muted);background:rgba(0,0,0,.045)}
.visual-days,.visual-grid{display:grid;grid-template-columns:var(--rail) repeat(7,minmax(0,1fr))}
.visual-days{position:sticky;top:0;z-index:2;background:var(--schedule-surface);padding:10px 14px 12px;gap:6px;border-bottom:1px solid var(--schedule-rule)}
.is-daily .visual-days{position:static;top:auto;grid-template-columns:repeat(7,minmax(0,1fr))}
.visual-days button{position:relative;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:3px;min-width:0;min-height:58px;padding:8px 4px 10px;border:0;border-radius:13px;background:transparent;color:var(--schedule-muted);font:inherit;font-size:14.5px;font-weight:620;letter-spacing:-.01em;cursor:pointer;font-variant-numeric:tabular-nums;transition:background-color 140ms ease,color 140ms ease}
.visual-days button:hover:not(.chosen):not(:disabled){background:rgba(0,0,0,.035)}
.visual-days button b{font-size:12px;font-weight:520;color:var(--schedule-muted);letter-spacing:.01em}
.visual-days button span{font-size:14.5px;font-weight:640;color:var(--assistant-ink,#1d1d1f)}
.visual-days button::after{content:'';width:4px;height:4px;border-radius:50%;margin-top:2px;background:var(--schedule-selected);opacity:0;transition:opacity 160ms ease,background-color 160ms ease}
.visual-days button[data-scheduled='true']::after{opacity:.7}
.visual-days button.today:not(.chosen) b,
.visual-days button.today:not(.chosen) span{color:var(--schedule-selected)}
.visual-days button.chosen{background:var(--schedule-selected);color:var(--schedule-on-selected)}
.visual-days button.chosen b,
.visual-days button.chosen span{color:inherit}
.visual-days button.chosen[data-scheduled='true']::after{background:rgba(255,255,255,.88);opacity:1}
.visual-grid{position:relative;grid-template-rows:repeat(var(--period-count),var(--row-height));background:var(--schedule-surface);padding:0 8px 8px 0;gap:0}
.visual-grid,.visual-extras{opacity:1;transition:opacity 140ms ease-out}.is-pending .visual-grid,.is-pending .visual-extras{opacity:1}
.visual-time{display:flex;flex-direction:column;align-items:center;padding-top:11px;gap:4px;min-width:0;font-variant-numeric:tabular-nums}.visual-time strong{font-size:12px;font-weight:620;color:#3a3a3c}.visual-time span{font-size:10px;color:var(--schedule-muted)}
.visual-cell{border-top:1px solid var(--schedule-rule);border-inline-start:0}
.visual-cell[data-period='1']{border-top:0}
.visual-cell[data-weekday='6'],.visual-cell[data-weekday='7']{background:rgba(0,0,0,.014)}
.visual-cell[data-period='5'],.visual-cell[data-period='9']{border-top-color:rgba(0,0,0,.12)}
.visual-course,.visual-extras button,.visual-daily-course{
  --course-bg:#f2f6fc;--course-ink:#1c3d63;--course-border:rgba(48,117,195,.14);
  --course-dot:#3075c3;--course-dot-ring:rgba(48,117,195,.16);
  --course-pill-bg:rgba(48,117,195,.09);--course-pill-ink:#245996;
  text-align:left;font:inherit;cursor:pointer;
}
.visual-course,.visual-extras button{
  background:var(--course-bg);
  color:var(--course-ink);border:1px solid var(--course-border);
}
.visual-timetable [data-tone="1"]{
  --course-bg:#f0f8f3;--course-ink:#1b4d35;--course-border:rgba(36,138,61,.14);
  --course-dot:#248a3d;--course-dot-ring:rgba(36,138,61,.16);
  --course-pill-bg:rgba(36,138,61,.1);--course-pill-ink:#1d6b30;
}
.visual-timetable [data-tone="2"]{
  --course-bg:#fcf7ed;--course-ink:#5e4014;--course-border:rgba(180,120,20,.14);
  --course-dot:#c87a08;--course-dot-ring:rgba(200,122,8,.16);
  --course-pill-bg:rgba(200,122,8,.11);--course-pill-ink:#8a5304;
}
.visual-timetable [data-tone="3"]{
  --course-bg:#fbf2f4;--course-ink:#6e2c40;--course-border:rgba(184,70,102,.14);
  --course-dot:#c23b63;--course-dot-ring:rgba(194,59,99,.16);
  --course-pill-bg:rgba(194,59,99,.1);--course-pill-ink:#8f2546;
}
.visual-timetable [data-tone="4"]{
  --course-bg:#f4f2fa;--course-ink:#443466;--course-border:rgba(116,86,178,.14);
  --course-dot:#6c52b5;--course-dot-ring:rgba(108,82,181,.16);
  --course-pill-bg:rgba(108,82,181,.1);--course-pill-ink:#4d378a;
}
.visual-course{position:relative;align-self:stretch;min-width:0;min-height:0;margin:3px;padding:9px 8px;border-radius:11px;display:flex;flex-direction:column;gap:5px;overflow:hidden;box-shadow:none;transition:filter 140ms ease,border-color 140ms ease,transform 150ms cubic-bezier(.16,1,.3,1)}
.visual-course strong{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:4;overflow:hidden;font-size:13px;font-weight:650;line-height:1.38;overflow-wrap:anywhere}
.visual-course>span{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;font-size:11.5px;line-height:1.42;opacity:.82;overflow-wrap:anywhere}
.visual-course>.visual-room{font-weight:580;font-variant-numeric:tabular-nums}
.visual-course>small{font-size:10.5px;margin-top:auto;line-height:1.35;opacity:.78}
.visual-course:active{transform:scale(.97)}
.visual-course.cancelled{background:var(--schedule-surface);color:var(--schedule-muted);border-color:var(--schedule-rule)}
.visual-course.cancelled strong{text-decoration:line-through}
.visual-course.conflict{outline:1px dashed var(--assistant-warning,#b25000);outline-offset:-2px}
@media(hover:hover) and (pointer:fine){.visual-course:hover:not(:disabled){filter:brightness(.975);transform:translateY(-1px)}.visual-course:active:not(:disabled){transform:scale(.97)}}
.visual-extras{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:10px;padding:12px 14px 14px;border-top:1px solid var(--schedule-rule)}.visual-extras button{display:flex;flex-direction:column;gap:6px;min-height:76px;padding:13px 14px;border-radius:13px}.visual-extras time,.visual-extras span{font-size:12px;opacity:.8}.visual-extras strong{font-size:14.5px;font-weight:620}
.visual-empty{position:absolute;inset:0 0 0 var(--rail);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:14px;background:var(--schedule-surface)}.visual-empty svg{width:36px;height:36px;stroke:var(--schedule-muted);stroke-width:1.6;fill:none;stroke-linecap:round}.visual-empty p{margin:0;font-size:15px;color:var(--schedule-muted)}
.visual-empty button{min-height:38px;border:0;border-radius:999px;background:rgba(48,117,195,.1);color:var(--schedule-selected);padding:0 18px;font:inherit;font-size:13.5px;font-weight:600;cursor:pointer}
.visual-timetable button:focus-visible{outline:2px solid var(--schedule-selected);outline-offset:-2px}.visual-timetable button:disabled{cursor:default;opacity:.6}
.visual-timetable.is-pending button:disabled{opacity:1}
.visual-timetable ::selection{background:var(--schedule-selected);color:var(--schedule-on-selected)}
.visual-daily{padding:16px 18px 18px}
.visual-daily-list{display:grid;gap:10px;padding:0;margin:0;list-style:none}
.visual-daily-course{
  display:grid;grid-template-columns:clamp(3.8rem,9vw,4.6rem) 20px minmax(0,1fr) 16px;
  align-items:center;gap:clamp(10px,1.6vw,14px);
  width:100%;min-height:84px;padding:16px clamp(14px,2vw,18px);
  border-radius:15px;background:#fafbfd;border:1px solid rgba(0,0,0,.055);
  color:var(--assistant-ink,#1d1d1f);
  transition:background-color 150ms ease,border-color 150ms ease,transform 150ms cubic-bezier(.16,1,.3,1);
}
.visual-daily-course:active:not(:disabled){transform:scale(.992)}
.visual-daily-time,.visual-daily-details{display:grid;gap:3px;overflow-wrap:anywhere}
.visual-daily-time{text-align:right;font-size:12px;line-height:1.3}
.visual-daily-time strong{font-size:16px;font-weight:680;letter-spacing:-.02em;line-height:1.2;color:var(--assistant-ink,#1d1d1f)}
.visual-daily-time small{font-size:11.5px;color:var(--schedule-muted)}
.visual-daily-axis{display:flex;align-items:center;justify-content:center;align-self:stretch;position:relative}
.visual-daily-axis::before{content:'';position:absolute;top:2px;bottom:2px;width:1px;background:rgba(0,0,0,.06)}
.visual-daily-dot{position:relative;z-index:1;width:8px;height:8px;border-radius:50%;background:var(--course-dot);box-shadow:0 0 0 3px var(--course-dot-ring)}
.visual-daily-details{font-size:13px;line-height:1.45;gap:4px}
.visual-daily-details strong{font-size:15.5px;font-weight:640;letter-spacing:-.015em;line-height:1.3;color:var(--assistant-ink,#1d1d1f)}
.visual-daily-details>span{color:#6e6e73}
.visual-daily-details>small{
  display:inline-flex;align-items:center;width:fit-content;margin-top:3px;
  padding:2px 9px;border-radius:999px;background:var(--course-pill-bg);color:var(--course-pill-ink);
  font-size:11.5px;font-weight:580;line-height:1.4;
}
.visual-daily-course svg{width:15px;height:15px;align-self:center;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round;color:#aeaeb2;transition:transform 150ms ease,color 150ms ease}
@media(hover:hover) and (pointer:fine){
  .visual-daily-course:hover:not(:disabled){background:#f2f4f8;border-color:rgba(0,0,0,.09)}
  .visual-daily-course:hover:not(:disabled) svg{color:#3a3a3c;transform:translateX(2px)}
}
.visual-daily-empty{display:grid;justify-items:center;align-content:center;gap:8px;min-height:148px;color:var(--schedule-muted);font-size:14px}
.visual-daily-empty p{margin:0}
.visual-daily-empty button{min-height:38px;padding:0 16px;border:0;border-radius:999px;background:rgba(48,117,195,.1);color:var(--schedule-selected);font:inherit;font-size:13.5px;font-weight:600;cursor:pointer}
.visual-daily-empty button:hover{background:rgba(48,117,195,.16)}
@media(max-width:600px){
  .visual-timetable{--rail:30px;--row-height:66px;border-radius:18px}
  .visual-sheet-header{padding:13px 14px 2px}
  .visual-sheet-date{font-size:14px}
  .visual-days{padding:8px 8px 10px;gap:3px}
  .visual-days button{min-height:54px;padding:6px 2px 8px;border-radius:11px;gap:2px}
  .visual-days button b{font-size:11px}
  .visual-days button span{font-size:12.5px}
  .visual-daily{padding:12px}
  .visual-daily-list{gap:8px}
  .visual-daily-course{grid-template-columns:3.5rem 16px minmax(0,1fr) 14px;gap:10px;padding:13px 12px;border-radius:13px}
  .visual-daily-time strong{font-size:14.5px}
  .visual-daily-details strong{font-size:14.5px}
  .visual-course{padding:7px 4px;gap:4px;margin:2px;border-radius:9px}
  .visual-course strong{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:4;overflow:hidden;font-size:11px;line-height:1.4}
  .visual-course>span{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;font-size:10px;line-height:1.35;letter-spacing:-.02em}
  .visual-time{padding-top:10px}
  .visual-time span{font-size:8px}
  .visual-time strong{font-size:11px}
}
@media(prefers-reduced-motion:reduce){.visual-course,.visual-days button,.visual-days button::after,.visual-grid,.visual-extras,.visual-daily-course,.visual-daily-course svg{transition:none}.visual-course:active,.visual-daily-course:active:not(:disabled){transform:none}}
@media(prefers-reduced-motion:reduce) and (hover:hover) and (pointer:fine){.visual-course:hover:not(:disabled),.visual-course:active:not(:disabled),.visual-daily-course:hover:not(:disabled) svg{transform:none}}
@media(forced-colors:active){.visual-timetable{--schedule-surface:Canvas;--schedule-rule:CanvasText;--schedule-muted:CanvasText;--schedule-selected:Highlight;--schedule-on-selected:HighlightText;box-shadow:none}.visual-course,.visual-extras button,.visual-daily-course{background:Canvas;color:CanvasText;box-shadow:none;outline:1px solid CanvasText;outline-offset:-1px}}
</style>

<style scoped>
.visual-course>.visual-room{white-space:pre-line}.visual-course.single{gap:3px;padding-block:5px}.visual-course.single strong{-webkit-line-clamp:1;line-height:1.3}.visual-course.single>.visual-room{-webkit-line-clamp:2}
</style>

<style>
.course-detail-dialog.el-dialog{box-sizing:border-box;max-height:85vh;max-height:85dvh;display:flex;flex-direction:column;padding:0;border-radius:20px;background:#fff;color:var(--assistant-ink,#29323c);font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC',sans-serif;box-shadow:0 18px 70px rgb(20 31 48 / .2)}
.course-detail-dialog .el-dialog__header{padding:24px 24px 0;margin:0;flex:none}.course-detail-dialog .el-dialog__body{min-height:0;padding:20px 24px 24px;overflow-y:auto;overscroll-behavior:contain;scrollbar-width:thin;scrollbar-color:#cad3df transparent}
.course-detail-heading{display:flex;align-items:flex-start;gap:16px}.course-detail-heading h2{flex:1;min-width:0;white-space:normal;overflow-wrap:anywhere;font-size:24px;font-weight:650;line-height:1.35;letter-spacing:-.025em;margin:4px 0 0;color:#29323c}
.course-detail-close{flex:none;display:grid;place-items:center;width:44px;height:44px;padding:0;border:0;border-radius:50%;background:#f1ede7;color:#52606a;cursor:pointer}.course-detail-close svg{width:20px;height:20px;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round}
.course-detail-content{min-width:0}.course-detail-entry{min-width:0}.course-detail-entry+.course-detail-entry{margin-top:24px;padding-top:24px;border-top:1px solid #e2e7ec}.course-detail-entry h3{margin:0 0 16px;font-size:20px;line-height:1.4;font-weight:600;white-space:normal;overflow-wrap:anywhere}
.course-detail-segments .course-detail-entry+.course-detail-entry{margin-top:8px;padding-top:0;border:0}
.course-detail-entry .course-attendance-list-heading{margin:16px 0 8px;font-size:16px}
.course-detail-meta{display:flex;flex-wrap:wrap;gap:10px 18px;color:#5d6876;font-size:14px;line-height:1.5;font-variant-numeric:tabular-nums}.course-detail-meta>span{display:flex;align-items:center;gap:7px;min-width:0;overflow-wrap:anywhere}.course-detail-meta svg{width:17px;height:17px;flex:none;fill:none;stroke:currentColor;stroke-width:1.6;stroke-linecap:round;stroke-linejoin:round}
.course-detail-day-link{flex:none;min-height:44px;padding:8px 0;border:0;background:transparent;color:#795438;font:inherit;font-weight:600;text-decoration:underline;text-underline-offset:4px;cursor:pointer}
.course-detail-location{display:flex;align-items:flex-start;gap:12px;padding:18px;margin-top:22px;background:linear-gradient(135deg,#f7f2e9,#f0ece5);border-radius:16px}.course-detail-location>svg{width:21px;height:21px;flex:none;margin-top:2px;fill:none;stroke:#795438;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round}.course-detail-location>div{min-width:0;flex:1}.course-detail-location span{font-size:14px;line-height:1.5;color:#5d6876}.course-detail-location p{margin:6px 0 0;font-size:18px;font-weight:600;line-height:1.6;color:#29323c;white-space:normal;overflow:visible;overflow-wrap:anywhere;word-break:normal}
.course-detail-teacher{display:flex;gap:14px;margin:18px 0 0;font-size:16px;line-height:1.6;white-space:normal;overflow-wrap:anywhere}.course-detail-teacher>span{flex:none;font-size:14px;color:#5d6876}.course-detail-status{display:inline-block;margin-top:16px;font-size:14px;color:#92501b}
.course-student-sheet .course-detail-location{align-items:center;gap:8px;margin-top:12px;padding:9px 12px;border-radius:10px}
.course-student-sheet .course-detail-location>svg{width:18px;height:18px;margin:0}
.course-student-sheet .course-detail-location>div{display:flex;flex-wrap:wrap;align-items:baseline;column-gap:8px}
.course-student-sheet .course-detail-location p{margin:0;font-size:15px}
.course-student-sheet .course-detail-teacher{margin-top:8px;font-size:14px}
.course-detail-unlinked{margin:18px 0 0;font-size:13px;line-height:1.6;color:#5d6876}.course-detail-attendance-toggle{min-height:44px;margin-top:16px;padding:8px 14px;border:0;border-radius:10px;background:var(--assistant-soft,#eee2d3);color:var(--assistant-accent,#795438);font:inherit;font-size:14px;cursor:pointer}
.course-leave-choice{display:flex;align-items:center;justify-content:space-between;gap:16px;width:100%;padding:16px 0;text-align:left;border:0;border-bottom:1px solid #e7e3dc;background:transparent;color:#263645;font:inherit;cursor:pointer}.course-leave-choice>span{display:grid;gap:5px;min-width:0}.course-leave-choice strong{font-size:16px;line-height:1.5;overflow-wrap:anywhere}.course-leave-choice small{font-size:13px;line-height:1.6;color:#5b656d;overflow-wrap:anywhere}.course-leave-choice>svg{width:20px;height:20px;flex:none;fill:none;stroke:currentColor;stroke-width:1.7}.course-activity-empty{padding:20px 0 8px;text-align:center}.course-activity-empty p{font-size:15px;line-height:1.6;color:#5b656d}.course-activity-empty button{min-height:44px;padding:10px 20px;border:0;border-radius:12px;background:var(--assistant-accent,#795438);color:#fff;font:inherit;cursor:pointer}
.course-detail-actions{display:flex;flex-wrap:wrap;align-items:flex-start;gap:10px;margin-top:24px}.course-detail-actions>button,.course-detail-actions .course-copy-action{box-sizing:border-box;min-height:44px;padding:11px 16px;margin:0;border:1px solid #ded9d1;border-radius:12px;background:#fff;color:#795438;font:inherit;font-size:16px;line-height:1.4;cursor:pointer}.course-detail-actions .course-entry-copy{min-width:0;flex:1 1 150px;margin:0}.course-detail-actions .course-copy-action{width:100%}.course-detail-actions>button{flex:1 1 140px}.course-detail-actions>.course-detail-primary{border-color:transparent;background:#263645;color:#fff}.course-detail-actions .course-copy-feedback{font-size:14px;line-height:1.6;overflow-wrap:anywhere}
.course-detail-dialog button{transition:background-color 160ms ease-out,transform 160ms ease-out}
.course-student-sheet .course-detail-actions{margin-top:12px}
.course-segment-edit{min-height:44px;padding:6px 2px;border:0;background:transparent;color:#795438;font:inherit;font-size:13px;cursor:pointer}
@media(hover:hover) and (pointer:fine){.course-detail-dialog button:hover:not(:disabled){filter:brightness(.96)}}.course-detail-dialog button:active:not(:disabled){transform:scale(.96)}.course-detail-dialog button:disabled{opacity:.5;cursor:default}.course-detail-dialog button:focus-visible{outline:2px solid #795438;outline-offset:3px}.course-detail-dialog ::selection{background:#e7dac7;color:#263645}
@media(max-width:600px){.course-detail-overlay .el-overlay-dialog{display:flex;align-items:flex-end;justify-content:center}.course-detail-dialog.el-dialog{width:100%!important;margin:0!important;border-radius:24px 24px 0 0;box-shadow:0 -12px 45px rgb(20 31 48 / .16)}.course-detail-dialog .el-dialog__header{padding:22px 20px 0}.course-detail-dialog .el-dialog__body{padding:18px 20px calc(24px + env(safe-area-inset-bottom))}.course-detail-heading h2{font-size:22px}.course-detail-overlay.dialog-fade-enter-active .course-detail-dialog{animation:course-sheet-in 260ms cubic-bezier(.16,1,.3,1)}.course-detail-overlay.dialog-fade-leave-active .course-detail-dialog{animation:course-sheet-out 160ms ease-in}}
@keyframes course-sheet-in{from{transform:translateY(24px);opacity:.7}to{transform:translateY(0);opacity:1}}@keyframes course-sheet-out{to{transform:translateY(16px);opacity:0}}
@media(prefers-reduced-motion:reduce){.course-detail-overlay,.course-detail-overlay .course-detail-dialog{animation:none!important;transition:none!important}.course-detail-dialog button{transition:none}.course-detail-dialog button:active:not(:disabled){transform:none}}
</style>
