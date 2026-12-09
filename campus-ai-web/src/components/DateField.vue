<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useAttrs, useId, watch } from 'vue'
import NavigationIcon from './NavigationIcon.vue'
import { chinaDate } from '@/utils/timetable'
import { claimPicker, releasePicker, controlPopupPosition, pickerViewport, scrollOptionIntoView } from '@/utils/controlPicker'
import { pickerDateAllowed, pickerInputValue, pickerKeyDate, pickerMonthDays, shiftPickerMonth, validPickerDate } from '@/utils/datePicker'

defineOptions({ inheritAttrs: false })
const props = defineProps({ modelValue: { type: String, default: '' }, disabled: Boolean, required: Boolean,
  min: { type: String, default: '' }, max: { type: String, default: '' }, mondayOnly: Boolean })
const emit = defineEmits(['update:modelValue', 'input', 'change'])
const attrs = useAttrs(), id = useId(), root = ref(), input = ref(), popup = ref(), trigger = ref()
const draft = ref(props.modelValue)
let emittedValue, frame, listening = false
const open = ref(false), year = ref(2026), month = ref(1), cursor = ref(''), position = ref({}), mode = ref('days')
const today = computed(() => chinaDate())
const days = computed(() => pickerMonthDays(year.value, month.value))
const weeks = computed(() => Array.from({ length: 6 }, (_, i) => days.value.slice(i * 7, i * 7 + 7)))
const years = computed(() => {
  const first = Math.max(1, validPickerDate(props.min) ? Number(props.min.slice(0, 4)) : year.value - 60)
  const last = Math.min(9999, validPickerDate(props.max) ? Number(props.max.slice(0, 4)) : year.value + 60)
  return Array.from({ length: Math.max(0, Math.min(201, last - first + 1)) }, (_, i) => first + i)
})
const allowed = value => pickerDateAllowed(value, props)
function monthAllowed(valueYear, valueMonth) {
  const value = `${String(valueYear).padStart(4, '0')}-${String(valueMonth).padStart(2, '0')}`
  return (!validPickerDate(props.min) || value >= props.min.slice(0, 7)) && (!validPickerDate(props.max) || value <= props.max.slice(0, 7))
}
function canMoveMonth(delta) {
  const first = `${String(year.value).padStart(4, '0')}-${String(month.value).padStart(2, '0')}-01`
  const next = shiftPickerMonth(first, delta)
  return next !== first && monthAllowed(Number(next.slice(0, 4)), Number(next.slice(5, 7)))
}
const blocked = () => props.disabled || input.value?.matches(':disabled') || input.value?.closest('[inert]')
function validate() {
  input.value?.setCustomValidity(draft.value && !allowed(draft.value)
    ? props.mondayOnly ? '请选择有效的周一日期' : '请填写有效日期，并遵守所示日期范围' : '')
}
function close(restore = false) {
  open.value = false; releasePicker(id)
  if (restore && trigger.value?.isConnected && !blocked()) trigger.value?.focus({ preventScroll: true })
}
function view(value) { year.value = Number(value.slice(0, 4)); month.value = Number(value.slice(5, 7)) }
function reconcileCursor() {
  const prefix = `${String(year.value).padStart(4, '0')}-${String(month.value).padStart(2, '0')}`
  if (!cursor.value.startsWith(prefix) || !allowed(cursor.value))
    cursor.value = days.value.find(day => !day.outside && allowed(day.value))?.value || days.value.find(day => allowed(day.value))?.value || ''
}
async function focusDay() {
  await nextTick()
  const target = popup.value?.querySelector(`[data-date="${cursor.value}"]:not(:disabled)`) || popup.value?.querySelector('button:not(:disabled)')
  target?.focus({ preventScroll: true })
}
async function show() {
  if (blocked()) return
  if (open.value) { close(); return }
  cursor.value = validPickerDate(props.modelValue) ? props.modelValue : today.value
  if (validPickerDate(props.min) && cursor.value < props.min) cursor.value = props.min
  if (validPickerDate(props.max) && cursor.value > props.max) cursor.value = props.max
  view(cursor.value)
  if (!allowed(cursor.value)) reconcileCursor()
  mode.value = 'days'; claimPicker(id, close); open.value = true
  await nextTick(); reposition()
  await focusDay()
}
function choose(value) {
  if (blocked() || (value && !allowed(value))) return
  draft.value = value; emittedValue = value
  emit('update:modelValue', value); emit('input', value); emit('change', value)
  void nextTick(() => { emittedValue = undefined; validate() })
  close(true)
}
function type(event) {
  draft.value = event.target.value
  emittedValue = pickerInputValue(draft.value)
  emit('update:modelValue', emittedValue); emit('input', event)
  void nextTick(() => { emittedValue = undefined; validate() })
}
function moveMonth(delta) {
  if (!canMoveMonth(delta)) return
  const first = `${String(year.value).padStart(4, '0')}-${String(month.value).padStart(2, '0')}-01`
  const next = shiftPickerMonth(first, delta)
  view(next); cursor.value = next
}
function keyboard(event) {
  if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); close(true); return }
  if (event.key === 'Tab') { close(true); return }
  const part = event.target.dataset.year !== undefined ? 'year' : event.target.dataset.month !== undefined ? 'month' : ''
  if (part && ['ArrowLeft','ArrowRight','ArrowUp','ArrowDown','Home','End'].includes(event.key)) {
    event.preventDefault()
    const values = part === 'year' ? years.value : Array.from({ length: 12 }, (_, index) => index + 1).filter(value => monthAllowed(year.value,value))
    const index = values.indexOf(Number(event.target.dataset[part]))
    const delta = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -3, ArrowDown: 3 }[event.key] || 0
    const next = event.key === 'Home' ? 0 : event.key === 'End' ? values.length - 1 : Math.max(0,Math.min(values.length-1,index+delta))
    const target = popup.value?.querySelector(`[data-${part}="${values[next]}"]`)
    target?.focus({ preventScroll: true });scrollOptionIntoView(target?.parentElement,target)
    return
  }
  if (!event.target.dataset.date) return
  const key = props.mondayOnly && event.key === 'ArrowRight' ? 'ArrowDown' : props.mondayOnly && event.key === 'ArrowLeft' ? 'ArrowUp' : event.key
  const next = pickerKeyDate(event.target.dataset.date, key, event.shiftKey)
  if (next === event.target.dataset.date) return
  event.preventDefault()
  if (!allowed(next)) return
  cursor.value = next; view(next); void focusDay()
}
function outside(event) {
  if (open.value && !root.value?.contains(event.target) && !popup.value?.contains(event.target)) close()
}
function focusOutside(event) { outside(event) }
function reposition() {
  if (open.value && root.value) position.value = controlPopupPosition(root.value.getBoundingClientRect(), pickerViewport(), popup.value?.getBoundingClientRect().height || 440)
}
function schedulePosition() { if (frame == null) frame = requestAnimationFrame(() => { frame = undefined; reposition() }) }
function scrollOutside(event) { if (open.value && !popup.value?.contains(event.target)) schedulePosition() }
function listeners(enabled) {
  if (listening === enabled) return
  listening = enabled; const method = enabled ? 'addEventListener' : 'removeEventListener'
  document[method]('pointerdown', outside); document[method]('focusin', focusOutside)
  window[method]('resize', schedulePosition); window[method]('scroll', scrollOutside, true)
  window.visualViewport?.[method]('resize', schedulePosition); window.visualViewport?.[method]('scroll', schedulePosition)
}
async function chooseMode(value) {
  mode.value = mode.value === value ? 'days' : value
  await nextTick(); reposition()
  const target = popup.value?.querySelector(`[data-${mode.value === 'years' ? 'year' : 'month'}="${mode.value === 'years' ? year.value : month.value}"]`)
  target?.focus({ preventScroll: true })
  if (target?.parentElement && mode.value === 'years') target.parentElement.scrollTop = Math.max(0, target.offsetTop - target.parentElement.offsetTop - 88)
}
function selectYear(value) {
  year.value = value
  if (!monthAllowed(value,month.value)) month.value = Array.from({ length: 12 }, (_, index) => index + 1).find(n => monthAllowed(value,n)) || 1
  mode.value = 'months'
  void nextTick(() => { reposition(); popup.value?.querySelector(`[data-month="${month.value}"]`)?.focus({ preventScroll: true }) })
}
function selectMonth(value) { month.value = value; mode.value = 'days'; void nextTick(() => { reposition(); void focusDay() }) }
watch(open, value => listeners(value), { flush: 'post' })
watch([year, month], reconcileCursor)
watch(() => props.modelValue, value => { if (value !== emittedValue) draft.value = value; void nextTick(validate) })
watch(() => [props.min, props.max, props.mondayOnly], () => { void nextTick(validate) })
watch(() => props.disabled, disabled => { if (disabled) close() })
onMounted(validate)
onBeforeUnmount(() => { close(); listeners(false); if (frame != null) cancelAnimationFrame(frame) })
defineExpose({ focus: options => input.value?.focus(options), blur: () => input.value?.blur() })
</script>

<template>
  <span ref="root" class="date-field" :class="{ 'date-field-open': open }">
    <input ref="input" v-bind="attrs" type="text" :value="draft" :required="required" :disabled="disabled"
      inputmode="numeric" autocomplete="off" placeholder="年-月-日" maxlength="10" pattern="\d{4}-\d{2}-\d{2}"
      @input="type" @blur="validate" @keydown.alt.down.prevent="show" />
    <button ref="trigger" type="button" class="date-trigger" :disabled="disabled" :aria-expanded="open"
      :aria-controls="`${id}-calendar`" :aria-label="attrs['aria-label'] ? `选择${attrs['aria-label']}` : '打开日期选择器'" @click.prevent="show"><NavigationIcon name="timetable" /></button>
    <Teleport to="body"><Transition name="control-popover">
      <section v-if="open" :id="`${id}-calendar`" ref="popup" class="campthink-calendar cinema-picker" :style="position" role="dialog" aria-label="选择日期" @keydown.stop="keyboard">
        <header class="picker-heading">
          <button type="button" aria-label="上个月" :disabled="!canMoveMonth(-1)" @click="moveMonth(-1)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m14 6-6 6 6 6" /></svg></button>
          <div><button type="button" :aria-pressed="mode==='years'" aria-label="选择年份" @click="chooseMode('years')">{{ year }}年</button><button type="button" :aria-pressed="mode==='months'" aria-label="选择月份" @click="chooseMode('months')">{{ month }}月</button></div>
          <button type="button" aria-label="下个月" :disabled="!canMoveMonth(1)" @click="moveMonth(1)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m10 6 6 6-6 6" /></svg></button>
        </header>
        <p v-if="mondayOnly" class="picker-note">请选择开学第一周的周一</p>
        <div v-if="mode==='years'" class="picker-periods" role="group" aria-label="年份"><button v-for="n in years" :key="n" type="button" :data-year="n" :aria-pressed="year===n" @click="selectYear(n)">{{ n }}年</button></div>
        <div v-else-if="mode==='months'" class="picker-periods picker-months" role="group" aria-label="月份"><button v-for="n in 12" :key="n" type="button" :data-month="n" :aria-pressed="month===n" :disabled="!monthAllowed(year,n)" @click="selectMonth(n)">{{ n }}月</button></div>
        <div v-else role="grid" :aria-label="`${year}年${month}月`">
          <div class="picker-week" role="row"><span v-for="d in ['一','二','三','四','五','六','日']" :key="d" role="columnheader">{{ d }}</span></div>
          <div v-for="(week,index) in weeks" :key="index" class="picker-week" role="row">
            <button v-for="day in week" :key="day.value" type="button" role="gridcell" :data-date="day.value"
              :aria-label="day.value" :aria-selected="day.value === modelValue" :aria-current="day.value === today ? 'date' : undefined"
              :disabled="!allowed(day.value)" :tabindex="day.value === cursor ? 0 : -1"
              :class="{ 'picker-other': day.outside, 'picker-today': day.value === today, 'picker-selected': day.value === modelValue }" @click="choose(day.value)">{{ day.day }}</button>
          </div>
        </div>
        <footer><button type="button" :disabled="!allowed(today)" @click="choose(today)">今天</button><button v-if="!required && modelValue" type="button" @click="choose('')">清除</button><button type="button" @click="close(true)">收起</button></footer>
      </section>
    </Transition></Teleport>
  </span>
</template>

