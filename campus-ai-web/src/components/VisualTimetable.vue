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
      <div class="visual-days" role="group" aria-label="按星期查看">
        <span v-if="week" aria-hidden="true"></span>
        <button v-for="(label, index) in weekdays" :key="label" type="button" :disabled="dateDisabled" :class="{ today: addDays(monday,index) === today, chosen: addDays(monday,index) === selectedDay }" :aria-pressed="addDays(monday,index) === selectedDay" :aria-label="`${addDays(monday,index)} 周${label}`" :aria-description="scheduledDays.has(index + 1) ? '有课程安排' : undefined" :data-scheduled="scheduledDays.has(index + 1)" @click="emit('choose-date', addDays(monday,index))"><b>周{{ label }}</b><span>{{ addDays(monday,index).slice(5).replace('-','/') }}</span></button>
      </div>
      <div v-if="!week" ref="dailyStage" class="visual-daily">
        <ul v-if="dailyAgenda.length" class="visual-daily-list" aria-label="当天课程">
          <li v-for="group in dailyAgenda" :key="group.key">
            <button type="button" class="visual-daily-course" :data-tone="group.tone" :disabled="disabled" @click="show(group.entries)">
              <span v-if="group.startLabel" class="visual-daily-time"><strong>{{ group.startLabel }}</strong><small v-if="group.endLabel">至 {{ group.endLabel }}</small></span>
              <span v-else class="visual-daily-time">{{ group.periods || '时间待定' }}</span>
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
  --rail:44px;--row-height:76px;
  --schedule-surface:#fffdf9;--schedule-rule:#e8e6e1;--schedule-muted:#5b656d;
  --schedule-selected:#263645;--schedule-on-selected:#f2ece3;
  min-width:0;padding:6px;border-radius:22px;background:var(--schedule-surface);
  color:var(--assistant-ink,#29323c);box-shadow:inset 0 1px 1px #fff,0 2px 4px #26364506,0 12px 32px -18px #26364528;
  font-variant-numeric:tabular-nums;
}
.visual-days,.visual-grid{display:grid;grid-template-columns:var(--rail) repeat(7,minmax(0,1fr))}
.visual-days{position:sticky;top:var(--calendar-view-bar-height,0px);z-index:1;background:var(--schedule-surface);padding-block:8px;border-radius:16px 16px 0 0}
.visual-days button{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:5px;min-width:0;min-height:54px;padding:6px 0;border:0;border-radius:12px;background:transparent;color:var(--schedule-muted);font:inherit;font-size:12px;cursor:pointer;font-variant-numeric:tabular-nums}
.visual-days button b{font-weight:500;color:var(--assistant-ink,#29323c)}
.visual-days button{position:relative}.visual-days button.today{color:var(--assistant-accent,#795438)}.visual-days button.today b{color:inherit}.visual-days button.chosen{background:var(--schedule-selected);color:var(--schedule-on-selected)}.visual-days button.chosen b{color:inherit}
.visual-days button.today:not(.chosen) b{text-decoration:underline;text-underline-offset:4px;text-decoration-thickness:1px}
.visual-grid{position:relative;grid-template-rows:repeat(var(--period-count),var(--row-height));background:var(--schedule-surface);border-radius:0 0 16px 16px;overflow:hidden;gap:0}
.visual-grid,.visual-extras{opacity:1;transition:opacity 140ms ease-out}.is-pending .visual-grid,.is-pending .visual-extras{opacity:1}
.visual-time{display:flex;flex-direction:column;align-items:center;padding-top:13px;gap:6px;min-width:0;font-variant-numeric:tabular-nums}.visual-time strong{font-size:12px;font-weight:600}.visual-time span{font-size:10px;color:var(--schedule-muted)}
.visual-cell{border-top:1px solid var(--schedule-rule);border-inline-start:0}
.visual-cell[data-weekday='6'],.visual-cell[data-weekday='7']{background:#26364503}.visual-cell[data-period='5'],.visual-cell[data-period='9']{border-top-color:#cdd5d7}
.visual-course,.visual-extras button,.visual-daily-course{
  --course-bg:#dceaf8;--course-ink:#24476a;
  background:linear-gradient(165deg,rgb(255 255 255 / .28),transparent 55%,rgb(26 38 49 / .02)),var(--course-bg);
  color:var(--course-ink);border:0;text-align:left;font:inherit;cursor:pointer;
}
.visual-timetable [data-tone="1"]{--course-bg:#d9e9df;--course-ink:#214f3f}
.visual-timetable [data-tone="2"]{--course-bg:#f6e8ca;--course-ink:#644819}
.visual-timetable [data-tone="3"]{--course-bg:#f0dde3;--course-ink:#713748}
.visual-timetable [data-tone="4"]{--course-bg:#e5def2;--course-ink:#4f3e6b}
.visual-course{position:relative;align-self:stretch;min-width:0;min-height:0;margin:5px 4px;padding:12px 9px;border-radius:14px;display:flex;flex-direction:column;gap:8px;overflow:hidden;box-shadow:inset 0 1px 1px rgb(255 255 255 / .75),inset 0 -1px 1px rgb(27 43 56 / .025),0 3px 7px -3px rgb(27 43 56 / .16);transition:box-shadow 180ms ease-out,transform 160ms cubic-bezier(.16,1,.3,1)}
.visual-course strong{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:4;overflow:hidden;font-size:14px;font-weight:650;line-height:1.45;overflow-wrap:anywhere}
.visual-course>span{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;font-size:12px;line-height:1.5;overflow-wrap:anywhere}
.visual-course>.visual-room{font-weight:600;font-variant-numeric:tabular-nums}
.visual-course>small{font-size:11px;margin-top:auto;line-height:1.4}
.visual-course:active{transform:scale(.96);box-shadow:inset 0 1px 3px rgb(27 43 56 / .12)}
.visual-course.cancelled{background:var(--schedule-surface);color:var(--schedule-muted);box-shadow:inset 0 0 0 1px var(--schedule-rule)}
.visual-course.cancelled strong{text-decoration:line-through}
.visual-course.conflict{outline:1px dashed var(--assistant-warning,#9a5400);outline-offset:-2px}
@media(hover:hover) and (pointer:fine){.visual-course:hover:not(:disabled){transform:translateY(-1px);box-shadow:inset 0 1px 0 rgb(255 255 255 / .65),0 4px 9px rgb(27 43 56 / .13)}.visual-course:active:not(:disabled){transform:scale(.96)}}
.visual-extras{display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:10px;margin-top:12px}.visual-extras button{display:flex;flex-direction:column;gap:6px;min-height:80px;padding:14px;border-radius:12px}.visual-extras time,.visual-extras span{font-size:12px}.visual-extras strong{font-size:15px;font-weight:500}
.visual-empty{position:absolute;inset:0 0 0 var(--rail);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:16px;background:var(--schedule-surface)}.visual-empty svg{width:42px;height:42px;stroke:var(--assistant-accent,#087f7b);stroke-width:2;fill:none;stroke-linecap:round}.visual-empty p{margin:0;font-size:16px;color:var(--schedule-muted)}
.visual-empty button{min-height:44px;border:0;border-radius:10px;background:var(--assistant-soft,#e3f3ef);color:var(--assistant-accent,#087f7b);padding:10px 16px;font:inherit;font-size:14px;cursor:pointer}
.visual-timetable button:focus-visible{outline:2px solid var(--assistant-accent,#087f7b);outline-offset:-2px}.visual-timetable button:disabled{cursor:default;opacity:.6}
.visual-timetable.is-pending button:disabled{opacity:1}
.visual-timetable ::selection{background:var(--schedule-selected);color:var(--schedule-on-selected)}
.is-daily .visual-days{grid-template-columns:repeat(7,minmax(0,1fr))}
.visual-daily{padding:4px 10px 10px}
.visual-daily-list{display:grid;gap:8px;padding:0;margin:0;list-style:none}
.visual-daily-course{display:grid;grid-template-columns:clamp(3.35rem,10vw,5.5rem) minmax(0,1fr) 14px;align-items:start;gap:clamp(10px,2vw,20px);width:100%;min-height:76px;padding:13px clamp(10px,2vw,20px);border-radius:13px;transition:transform 160ms ease-out}
.visual-daily-course:active:not(:disabled){transform:scale(.985)}
.visual-daily-time,.visual-daily-details{display:grid;gap:4px;overflow-wrap:anywhere}
.visual-daily-time{padding-top:1px;font-size:12px;line-height:1.4}
.visual-daily-time strong{font-size:16px;line-height:1.2}
.visual-daily-details{font-size:13px;line-height:1.45}
.visual-daily-details strong{font-size:15px;line-height:1.35}
.visual-daily-course small{font-size:12px}
.visual-daily-course svg{width:14px;height:14px;align-self:center;fill:none;stroke:currentColor;stroke-width:1.6;stroke-linecap:round;stroke-linejoin:round}
.visual-daily-empty{display:grid;justify-items:center;align-content:center;gap:6px;min-height:130px;color:var(--schedule-muted);font-size:14px}
.visual-daily-empty p{margin:0}
.visual-daily-empty button{min-height:44px;padding:6px 10px;border:0;border-radius:10px;background:transparent;color:var(--assistant-accent,#795438);font:inherit;font-size:13px;font-weight:600;cursor:pointer}
.visual-daily-empty button:active{background:var(--assistant-soft,#eee2d3)}
@media(max-width:600px){.visual-timetable{--rail:28px;--row-height:66px;padding:4px;border-radius:18px}.visual-days button{font-size:10px;min-height:50px;gap:4px}.visual-days button b{font-size:11px}.visual-course{padding:8px 4px;gap:6px;margin:3px 2px;border-radius:10px}.visual-course strong{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:4;overflow:hidden;font-size:11px;line-height:1.45}.visual-course>span{display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:2;overflow:hidden;font-size:10px;line-height:1.4;letter-spacing:-.02em}.visual-time{padding-top:12px}.visual-time span{font-size:8px}.visual-time strong{font-size:11px}}
@media(max-width:600px){
  .visual-days button::after{content:'';width:4px;height:4px;border-radius:50%;background:currentColor;opacity:0}
  .visual-days button[data-scheduled='true']::after{opacity:1}
  .visual-daily{padding:0 8px 8px}
}
@media(prefers-reduced-motion:reduce){.visual-course,.visual-days button,.visual-grid,.visual-extras{transition:none}.visual-course:active{transform:none}}
@media(prefers-reduced-motion:reduce){.visual-daily-course{transition:none}.visual-daily-course:active:not(:disabled){transform:none}}
@media(prefers-reduced-motion:reduce) and (hover:hover) and (pointer:fine){.visual-course:hover:not(:disabled),.visual-course:active:not(:disabled){transform:none}}
@media(forced-colors:active){.visual-timetable{--schedule-surface:Canvas;--schedule-rule:CanvasText;--schedule-muted:CanvasText;--schedule-selected:Highlight;--schedule-on-selected:HighlightText;box-shadow:none}.visual-course,.visual-extras button{background:Canvas;color:CanvasText;box-shadow:none;outline:1px solid CanvasText;outline-offset:-1px}}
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
