<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useAttrs, useId, watch } from 'vue'
import { claimPicker, releasePicker, controlPopupPosition, pickerViewport, timeMinutes, timeAllowed } from '@/utils/controlPicker'

defineOptions({ inheritAttrs: false })
const props = defineProps({ modelValue: { type: String, default: '' }, disabled: Boolean, required: Boolean,
  min: { type: String, default: '' }, max: { type: String, default: '' }, step: { type: [String, Number], default: 60 } })
const emit = defineEmits(['update:modelValue', 'input', 'change'])
const attrs = useAttrs(), id = useId(), root = ref(), input = ref(), trigger = ref(), popup = ref()
const draft = ref(props.modelValue), open = ref(false), hour = ref(8), minute = ref(30), position = ref({})
const pad = value => String(value).padStart(2, '0')
const chosen = computed(() => `${pad(hour.value)}:${pad(minute.value)}`)
const allowed = value => timeAllowed(value, props)
const blocked = () => props.disabled || input.value?.matches(':disabled') || input.value?.closest('[inert]')
let emittedValue, frame, listening = false
function validate() { input.value?.setCustomValidity(draft.value && !allowed(draft.value) ? '请填写范围内的有效时间' : '') }
function close(restore = false) {
  open.value = false; releasePicker(id)
  if (restore && trigger.value?.isConnected && !blocked()) trigger.value.focus({ preventScroll: true })
}
function reposition() {
  if (open.value && root.value) position.value = controlPopupPosition(root.value.getBoundingClientRect(), pickerViewport(), popup.value?.getBoundingClientRect().height || 376, 320)
}
function schedulePosition() { if (frame == null) frame = requestAnimationFrame(() => { frame = undefined; reposition() }) }
function outside(event) { if (!root.value?.contains(event.target) && !popup.value?.contains(event.target)) close() }
function scrollOutside(event) { if (!popup.value?.contains(event.target)) schedulePosition() }
function listeners(enabled) {
  if (listening === enabled) return
  listening = enabled; const method = enabled ? 'addEventListener' : 'removeEventListener'
  document[method]('pointerdown', outside); document[method]('focusin', outside)
  window[method]('resize', schedulePosition); window[method]('scroll', scrollOutside, true)
  window.visualViewport?.[method]('resize', schedulePosition); window.visualViewport?.[method]('scroll', schedulePosition)
}
function focusChoice(part) {
  const value = part === 'hour' ? hour.value : minute.value
  const target = popup.value?.querySelector(`[data-${part}="${value}"]`)
  target?.focus({ preventScroll: true })
  if (target?.parentElement) target.parentElement.scrollTop = Math.max(0, target.offsetTop - target.parentElement.offsetTop - 88)
}
async function show() {
  if (blocked()) return
  if (open.value) { close(true); return }
  let initial = timeMinutes(draft.value)
  if (initial === null || !allowed(draft.value)) {
    initial = Array.from({ length: 1440 }, (_, index) => index).find(value => allowed(`${pad(Math.floor(value / 60))}:${pad(value % 60)}`)) ?? 510
  }
  hour.value = Math.floor(initial / 60); minute.value = initial % 60
  claimPicker(id, close); open.value = true
  await nextTick(); reposition(); focusChoice('minute'); focusChoice('hour')
}
function type(event) {
  draft.value = event.target.value
  emittedValue = timeMinutes(draft.value) === null ? '' : draft.value
  emit('update:modelValue', emittedValue); emit('input', event)
  void nextTick(() => { emittedValue = undefined; validate() })
}
function choose(value = chosen.value) {
  if (blocked() || value && !allowed(value)) return
  draft.value = value; emittedValue = value
  emit('update:modelValue', value); emit('input', value); emit('change', value)
  close(true); void nextTick(() => { emittedValue = undefined; validate() })
}
function hourAllowed(value) { return Array.from({ length: 60 }, (_, n) => n).some(n => allowed(`${pad(value)}:${pad(n)}`)) }
function setHour(value) {
  hour.value = value
  if (!allowed(chosen.value)) minute.value = Array.from({ length: 60 }, (_, n) => n).find(n => allowed(`${pad(value)}:${pad(n)}`)) ?? minute.value
}
function keyboard(event) {
  if (event.key === 'Escape') { event.preventDefault(); close(true); return }
  if (event.key === 'Tab') { close(true); return }
  const part = event.target.dataset.hour !== undefined ? 'hour' : event.target.dataset.minute !== undefined ? 'minute' : ''
  if (!part || !['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key)) return
  event.preventDefault()
  const values = Array.from({ length: part === 'hour' ? 24 : 60 }, (_, n) => n).filter(n => part === 'hour' ? hourAllowed(n) : allowed(`${pad(hour.value)}:${pad(n)}`))
  const current = values.indexOf(part === 'hour' ? hour.value : minute.value)
  const next = event.key === 'Home' ? values[0] : event.key === 'End' ? values.at(-1) : values[(current + (event.key === 'ArrowDown' ? 1 : -1) + values.length) % values.length]
  if (next === undefined) return
  if (part === 'hour') setHour(next); else minute.value = next
  void nextTick(() => focusChoice(part))
}
watch(open, value => listeners(value), { flush: 'post' })
watch(() => props.modelValue, value => { if (value !== emittedValue) draft.value = value; void nextTick(validate) })
watch(() => [props.min, props.max, props.step], () => { void nextTick(validate) })
watch(() => props.disabled, value => { if (value) close() })
onMounted(validate)
onBeforeUnmount(() => { close(); listeners(false); if (frame != null) cancelAnimationFrame(frame) })
defineExpose({ focus: options => input.value?.focus(options), blur: () => input.value?.blur() })
</script>

<template>
  <span ref="root" class="time-field" :class="{ 'control-open': open }">
    <input ref="input" v-bind="attrs" type="text" inputmode="numeric" autocomplete="off" placeholder="时:分" maxlength="5" pattern="[0-2][0-9]:[0-5][0-9]"
      :value="draft" :required="required" :disabled="disabled" @input="type" @blur="validate" @keydown.alt.down.prevent="show" />
    <button ref="trigger" type="button" class="time-trigger" :disabled="disabled" :aria-expanded="open" :aria-controls="`${id}-time`" :aria-label="attrs['aria-label'] ? `选择${attrs['aria-label']}` : '选择时间'" @click.prevent="show"><svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="8.5" /><path d="M12 7v5l3 2" /></svg></button>
    <Teleport to="body"><Transition name="control-popover">
      <section v-if="open" :id="`${id}-time`" ref="popup" class="cinema-picker time-picker" :style="position" role="dialog" aria-label="选择时间" @keydown.stop="keyboard">
        <header class="control-picker-heading"><strong>{{ chosen }}</strong><button type="button" aria-label="收起时间" @click="close(true)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m7 7 10 10M17 7 7 17" /></svg></button></header>
        <div class="time-columns">
          <div role="group" aria-label="小时"><button v-for="n in 24" :key="n" type="button" :data-hour="n-1" :disabled="!hourAllowed(n-1)" :aria-pressed="hour===n-1" :tabindex="hour===n-1?0:-1" @click="setHour(n-1)">{{ pad(n-1) }}</button></div>
          <span aria-hidden="true">:</span>
          <div role="group" aria-label="分钟"><button v-for="n in 60" :key="n" type="button" :data-minute="n-1" :disabled="!allowed(`${pad(hour)}:${pad(n-1)}`)" :aria-pressed="minute===n-1" :tabindex="minute===n-1?0:-1" @click="minute=n-1">{{ pad(n-1) }}</button></div>
        </div>
        <footer class="control-picker-footer"><button v-if="!required && modelValue" type="button" @click="choose('')">清除</button><button type="button" class="control-done" :disabled="!allowed(chosen)" @click="choose()">完成</button></footer>
      </section>
    </Transition></Teleport>
  </span>
</template>
