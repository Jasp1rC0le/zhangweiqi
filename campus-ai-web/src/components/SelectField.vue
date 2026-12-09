<script setup>
import { computed, getCurrentInstance, nextTick, onBeforeUnmount, onMounted, onUpdated, ref, useAttrs, useId, watch } from 'vue'
import { claimPicker, releasePicker, controlPopupPosition, pickerViewport, nativeOptions, nextEnabledOption, rawOptionValue, scrollOptionIntoView } from '@/utils/controlPicker'

defineOptions({ inheritAttrs: false })
const props = defineProps({ modelValue: { default: undefined }, value: { default: undefined }, modelModifiers: { default: () => ({}) }, disabled: Boolean, required: Boolean })
const emit = defineEmits(['update:modelValue', 'input', 'change', 'focus', 'blur'])
const attrs = useAttrs(), instance = getCurrentInstance(), id = useId(), root = ref(), source = ref(), trigger = ref(), popup = ref(), list = ref()
function hasModelBinding() {
  const bindings = instance.vnode.props || {}
  return Object.hasOwn(bindings, 'modelValue') || Object.hasOwn(bindings, 'model-value')
}
const boundValue = () => hasModelBinding() ? props.modelValue : props.value
const draft = ref(boundValue()), label = ref('请选择'), caption = ref('选择'), open = ref(false), items = ref([]), active = ref(-1), search = ref(''), position = ref({}), error = ref(false)
const visibleItems = computed(() => items.value.filter(item => !search.value.trim() || `${item.group} ${item.label}`.toLocaleLowerCase().includes(search.value.trim().toLocaleLowerCase())))
const popupId = `${id}-choices`
const blocked = () => props.disabled || source.value?.matches(':disabled') || source.value?.closest('[inert]')
let resizeFrame, listening = false
function readLabel() {
  const selected = source.value?.selectedOptions?.[0]
  if (selected) label.value = selected.label || selected.textContent || '请选择'
  else label.value = source.value?.options?.[0]?.label || source.value?.options?.[0]?.textContent || '请选择'
  const associated = attrs.id ? document.getElementById(attrs.id)?.labels : []
  const labels = Array.from(new Set([...Array.from(source.value?.labels || []), ...Array.from(associated || [])])).map(item => {
    const copy = item.cloneNode(true)
    copy.querySelectorAll('select, button, input, textarea, .select-field').forEach(node => node.remove())
    return copy.textContent.trim()
  }).filter(Boolean)
  caption.value = attrs['aria-label'] || labels.join(' ') || '选择'
  if (open.value) {
    if (blocked() || !source.value?.isConnected) { close(false); return }
    const next = nativeOptions(source.value)
    if (JSON.stringify(next) !== JSON.stringify(items.value)) items.value = next
  }
}
function close(restore = false) {
  open.value = false; releasePicker(id)
  if (restore && trigger.value?.isConnected && !blocked()) trigger.value.focus({ preventScroll: true })
}
async function reposition() {
  if (!open.value || !trigger.value) return
  const viewport = pickerViewport(), rect = trigger.value.getBoundingClientRect()
  if (!rect.width || !rect.height) {
    close()
    return
  }
  const width = Math.min(420, Math.max(280, rect.width))
  position.value = controlPopupPosition(rect, viewport, popup.value?.getBoundingClientRect().height || 420, width)
}
function schedulePosition() {
  if (resizeFrame != null) return
  resizeFrame = requestAnimationFrame(() => { resizeFrame = undefined; void reposition() })
}
async function focusActive() {
  await nextTick()
  list.value?.focus({ preventScroll: true })
  scrollOptionIntoView(list.value, popup.value?.querySelector(`[data-option="${active.value}"]`))
}
async function show() {
  if (blocked()) return
  if (open.value) { close(true); return }
  readLabel(); search.value = ''; items.value = nativeOptions(source.value)
  active.value = items.value.findIndex(item => item.selected && !item.disabled)
  if (active.value < 0) active.value = nextEnabledOption(items.value, -1, 1)
  claimPicker(id, close); open.value = true
  await nextTick(); await reposition(); await focusActive()
}
function nativeChange(event) {
  const selected = source.value?.options?.[source.value.selectedIndex]
  draft.value = rawOptionValue(selected)
  error.value = false
  emit('update:modelValue', draft.value); emit('change', event)
  void nextTick(() => {
    const controlled = boundValue()
    if (controlled !== undefined && draft.value !== controlled) draft.value = controlled
    readLabel()
  })
}
function choose(index) {
  if (blocked()) { close(false); return }
  const option = source.value?.options?.[index]
  if (!option || option.disabled || option.parentElement?.disabled) return
  source.value.selectedIndex = index; draft.value = rawOptionValue(option)
  source.value.dispatchEvent(new Event('input', { bubbles: true }))
  source.value.dispatchEvent(new Event('change', { bubbles: true }))
  close(true)
}
function invalid(event) { event.preventDefault(); error.value = true; trigger.value?.focus({ preventScroll: true }) }
function keyboard(event) {
  if (event.key === 'Escape') { event.preventDefault(); close(true); return }
  if (event.key === 'Tab') { close(true); return }
  if (event.target.tagName === 'INPUT' && !['ArrowDown', 'ArrowUp', 'Enter'].includes(event.key)) return
  const shown = visibleItems.value
  const current = shown.findIndex(item => item.index === active.value)
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault(); const next = nextEnabledOption(shown, current, event.key === 'ArrowDown' ? 1 : -1)
    active.value = shown[next]?.index ?? -1; void focusActive()
  } else if (event.key === 'Home' || event.key === 'End') {
    event.preventDefault(); const next = nextEnabledOption(shown, event.key === 'Home' ? -1 : 0, event.key === 'Home' ? 1 : -1)
    active.value = shown[next]?.index ?? -1; void focusActive()
  } else if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); if (active.value >= 0) choose(active.value) }
  else if (event.key.length === 1 && !event.ctrlKey && !event.metaKey) {
    const index = shown.findIndex(item => !item.disabled && item.label.toLocaleLowerCase().startsWith(event.key.toLocaleLowerCase()))
    if (index >= 0) { event.preventDefault(); active.value = shown[index].index; void focusActive() }
  }
}
function triggerKey(event) { if (['ArrowDown', 'ArrowUp', 'Enter', ' '].includes(event.key)) { event.preventDefault(); void show() } }
function outside(event) { if (!root.value?.contains(event.target) && !popup.value?.contains(event.target)) close(false) }
function scrollOutside(event) { if (open.value && !popup.value?.contains(event.target)) schedulePosition() }
function listeners(enabled) {
  if (listening === enabled) return
  listening = enabled; const method = enabled ? 'addEventListener' : 'removeEventListener'
  document[method]('pointerdown', outside); document[method]('focusin', outside)
  window[method]('resize', schedulePosition); window[method]('scroll', scrollOutside, true)
  window.visualViewport?.[method]('resize', schedulePosition); window.visualViewport?.[method]('scroll', schedulePosition)
}
watch(open, value => listeners(value), { flush: 'post' })
watch(boundValue, value => { draft.value = value; void nextTick(readLabel) })
watch(() => props.disabled, value => { if (value) close(false) })
watch(search, () => { const shown = visibleItems.value; if (!shown.some(item => item.index === active.value && !item.disabled)) active.value = shown.find(item => !item.disabled)?.index ?? -1 })
onMounted(() => {
  if (boundValue() === undefined && !hasModelBinding() && source.value?.options.length) draft.value = rawOptionValue(source.value.options[0])
  void nextTick(readLabel)
})
onUpdated(readLabel)
onBeforeUnmount(() => { close(false); listeners(false); if (resizeFrame != null) cancelAnimationFrame(resizeFrame) })
defineExpose({ focus: options => trigger.value?.focus(options), blur: () => trigger.value?.blur() })
</script>

<template>
  <span ref="root" class="select-field" :class="[attrs.class, { 'control-open': open, 'control-error': error }]" :style="attrs.style">
    <select ref="source" v-bind="{ ...attrs, class: 'control-native-source', style: undefined, id: attrs.id ? `${attrs.id}-native` : undefined, 'aria-label': undefined }"
      v-model="draft" :required="required" :disabled="disabled" tabindex="-1" aria-hidden="true" @invalid="invalid" @change="nativeChange" @input="emit('input', $event)" @focus="trigger?.focus({preventScroll:true})" @click.prevent="show"><slot /></select>
    <button :id="attrs.id" ref="trigger" type="button" class="control-face select-trigger" role="combobox" :disabled="disabled" :aria-expanded="open"
      aria-haspopup="listbox" :aria-controls="`${popupId}-list`" :aria-label="`${caption}：${label}`" :aria-describedby="attrs['aria-describedby']" :aria-invalid="error || undefined" :title="label" @click.prevent="show" @keydown="triggerKey" @focus="emit('focus', $event)" @blur="emit('blur', $event)">
      <span>{{ label }}</span><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m7 10 5 5 5-5" /></svg>
    </button>
    <Teleport to="body"><Transition name="control-popover">
      <section v-if="open" :id="popupId" ref="popup" class="cinema-picker select-picker" :style="position" :aria-label="caption" role="dialog" @keydown.stop="keyboard">
        <header class="control-picker-heading"><strong>{{ caption }}</strong><button type="button" aria-label="收起选择" @click="close(true)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m7 7 10 10M17 7 7 17" /></svg></button></header>
        <input v-if="items.length>8" v-model="search" class="control-search" type="search" placeholder="搜索选项" :aria-label="`搜索${caption}`" autocomplete="off" />
        <div :id="`${popupId}-list`" ref="list" class="control-options" role="listbox" tabindex="0" :aria-label="caption" :aria-activedescendant="active>=0?`${id}-option-${active}`:undefined">
          <template v-for="(item,index) in visibleItems" :key="item.index">
            <p v-if="item.group && (index===0 || visibleItems[index-1].group!==item.group)" class="control-group">{{ item.group }}</p>
            <button :id="`${id}-option-${item.index}`" type="button" role="option" tabindex="-1" :data-option="item.index" :aria-selected="item.selected" :disabled="item.disabled" :class="{ 'control-option-active': active===item.index }" @pointermove="active=item.index" @click="choose(item.index)"><span>{{ item.label }}</span><svg v-if="item.selected" viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 4 4L19 6" /></svg></button>
          </template>
          <p v-if="!visibleItems.length" class="control-empty" role="status">没有匹配选项</p>
        </div>
      </section>
    </Transition></Teleport>
  </span>
</template>
