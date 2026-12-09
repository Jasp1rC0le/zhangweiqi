<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { readTeachingLessonPage } from '@/api/teaching'
import { ATTENDANCE_STATUSES, OFFLINE_LEAVE_LABELS, attendanceMarkLabel } from '@/utils/teaching'
import { attendanceRequestActions, createCourseAttendance } from '@/utils/courseAttendance'
import { useTimetableClock } from '@/utils/useTimetableClock'
import AttendanceCorrectionsPanel from './AttendanceCorrectionsPanel.vue'

const props = defineProps({
  owner: { type: String, required: true },
  lessonId: { type: String, required: true },
  disabled: Boolean,
  initialLeave: Boolean,
  initialLeaveType: String,
  sheet: Boolean,
  segmentLabel: String,
  snapshotStatus: String,
  actionsCollapsed: Boolean,
  actionsLocked: Boolean,
})
const emit = defineEmits(['updated', 'lock', 'busy', 'dirty', 'toggle-actions'])
const state = reactive({ detail: null, loading: false, error: '' })
const busy = ref(false), dirty = ref(false)
const now = useTimetableClock(() => [state.detail?.lesson.startsAt,state.detail?.lesson.endsAt])
const startAppeal = ref(false)
function openAppeal() {
  startAppeal.value = true
  emit('toggle-actions')
}
watch(() => props.actionsCollapsed, collapsed => { if (collapsed) startAppeal.value = false })
const scope = computed(() => props.owner ? `${props.owner}:STUDENT:${props.lessonId}` : '')
const resource = createCourseAttendance({ scope: () => scope.value, state, read: readTeachingLessonPage })
const locked = computed(() => busy.value || dirty.value)
const heading = computed(() => props.segmentLabel || (props.sheet ? '本节考勤' : '我的考勤'))
const status = computed(() => {
  const row = state.detail?.entries[0]
  if (state.detail?.lesson.cancelled) return { label: '已取消' }
  if (row) return { code: row.status, label: attendanceMarkLabel(row.status, row.absencePeriods, state.detail.plannedPeriods) }
  if (scope.value && !state.error && Object.hasOwn(ATTENDANCE_STATUSES, props.snapshotStatus))
    return { code: props.snapshotStatus, label: ATTENDANCE_STATUSES[props.snapshotStatus] }
  return null
})
watch(locked, value => emit('lock', value), { flush: 'sync' })
watch(busy,value=>emit('busy',value),{flush:'sync'})
watch(dirty,value=>emit('dirty',value),{flush:'sync'})
watch(scope, () => { startAppeal.value = false; busy.value = false; dirty.value = false; resource.reset(); if (scope.value) resource.load(props.lessonId) }, { immediate: true, flush: 'sync' })
async function updated() { emit('updated'); await resource.load(props.lessonId) }
onBeforeUnmount(() => { resource.dispose(); emit('lock', false) })
</script>

<template>
  <section class="course-attendance" :class="{ 'course-attendance-sheet': sheet, 'course-attendance-segment': segmentLabel }"
    :aria-label="segmentLabel ? segmentLabel + '考勤' : heading" :aria-busy="state.loading">
    <div class="course-attendance-heading">
      <component :is="segmentLabel ? 'h4' : 'h3'">{{ heading }}</component>
      <span v-if="status" class="course-attendance-state" :data-status="status.code">
        <strong>{{ status.label }}</strong><small v-if="state.detail?.currentCheckIn">本人签到</small>
        <small v-else-if="state.detail?.entries[0].offlineLeaveState">{{ OFFLINE_LEAVE_LABELS[state.detail.entries[0].offlineLeaveState] }}</small>
      </span>
    </div>
    <p v-if="state.loading && !status" class="course-attendance-loading" role="status">正在核对本节考勤…</p>
    <p v-if="state.error" class="course-attendance-error" role="alert">{{ state.error }}<button type="button" :disabled="disabled || state.loading || locked" @click="resource.load(lessonId)">重试</button></p>
    <div v-if="$slots.actions || (state.detail && segmentLabel && !state.detail.lesson.cancelled)" class="course-attendance-inline-actions">
      <button v-if="actionsCollapsed && attendanceRequestActions(state.detail,now.getTime()).appeal" type="button" class="course-attendance-manage"
        :aria-label="`${segmentLabel} 申诉请假`" :disabled="disabled || actionsLocked || state.loading || !!state.error" @click="openAppeal">申诉请假</button>
      <button v-if="state.detail && segmentLabel && !state.detail.lesson.cancelled" type="button" class="course-attendance-manage"
        :aria-label="`${state.detail.lesson.course} ${segmentLabel}的请假与更正`" :aria-expanded="!actionsCollapsed"
        :disabled="disabled || actionsLocked" @click="emit('toggle-actions')">{{ actionsCollapsed ? '请假与更正' : '收起本段操作' }}</button>
      <slot name="actions" />
    </div>
    <AttendanceCorrectionsPanel v-if="state.detail && !actionsCollapsed" :owner="owner" :detail="state.detail" view="STUDENT" compact :initial-leave="initialLeave" :initial-appeal="startAppeal" :initial-leave-type="initialLeaveType" :disabled="disabled || state.loading || !!state.error" @busy="busy=$event" @dirty="dirty=$event" @updated="updated" />
  </section>
</template>

<style scoped>
.course-attendance{margin-top:24px;padding-top:20px;border-top:1px solid var(--assistant-line,#ddd5c9);min-width:0}
.course-attendance-heading{display:flex;align-items:center;justify-content:space-between;gap:12px}.course-attendance-heading :is(h3,h4){min-width:0;margin:0;font-size:16px;font-weight:600;line-height:1.5;color:var(--assistant-ink,#263645)}
.course-attendance-heading h4{font-size:14px}
.course-attendance-state{font-size:14px;font-weight:600;line-height:1.5;color:#5b656d}.course-attendance-state[data-status='ON_TIME'],.course-attendance-state[data-status='EXCUSED']{color:#246447}.course-attendance-state[data-status='ABSENT']{color:#a33434}.course-attendance-state[data-status='LATE'],.course-attendance-state[data-status='EARLY_LEAVE']{color:#805314}
.course-attendance-state small{display:block;color:#5b656d;font-size:11px;font-weight:400;text-align:end}
.course-attendance-sheet{margin-top:16px;padding:12px 14px;border:1px solid var(--assistant-line,#ddd5c9);border-radius:12px;background:#faf8f4}
.course-attendance-sheet .course-attendance-state{flex:none;padding:4px 9px;border-radius:8px;background:#eeece8;text-align:end}
.course-attendance-sheet .course-attendance-state[data-status='ON_TIME'],.course-attendance-sheet .course-attendance-state[data-status='EXCUSED']{background:#e5f1e9}
.course-attendance-sheet .course-attendance-state[data-status='ABSENT']{background:#f8e9e7}
.course-attendance-sheet .course-attendance-state[data-status='LATE'],.course-attendance-sheet .course-attendance-state[data-status='EARLY_LEAVE']{background:#f6eddb}
.course-attendance-segment{margin-top:0}
.course-attendance-inline-actions{display:flex;align-items:flex-start;gap:12px;flex-wrap:wrap;margin:4px 0 -6px}
.course-attendance-manage{min-height:44px;padding:6px 2px;border:0;background:transparent;color:var(--assistant-accent,#795438);font:inherit;font-size:13px;cursor:pointer}
.course-attendance-loading,.course-attendance-error{font-size:14px;line-height:1.6;margin:12px 0;color:#5b656d}.course-attendance-error{color:#a33434}.course-attendance-error button{min-height:44px;margin-left:8px;padding:8px 12px;border:0;border-radius:10px;background:var(--assistant-soft,#eee2d3);color:var(--assistant-accent,#795438);font:inherit;cursor:pointer}
.course-attendance-error button:focus-visible{outline:2px solid var(--assistant-accent,#795438);outline-offset:3px}.course-attendance-error button:disabled{opacity:.5;cursor:default}.course-attendance :deep(.attendance-corrections){margin-top:12px;padding-top:0;border-top:0}
</style>
