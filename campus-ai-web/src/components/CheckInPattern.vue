<script setup>
import { computed, onBeforeUnmount, ref, useId, watch } from 'vue'
import { appendPatternDots, dotsAlongSegment, patternPoints } from '@/utils/checkInPattern.js'

const props = defineProps({ disabled: Boolean, readonly: Boolean })
const pattern = defineModel({ type: Array, required: true })
const drawing = defineModel('drawing', { type: Boolean, default: false })
const board = ref()
const descriptionId = useId()
const draft = ref(null)
const interrupted = ref(false)
let pointer = null

const visiblePattern = computed(() => draft.value ?? pattern.value)
const lines = computed(() => visiblePattern.value.slice(1).map((dot, index) => {
  const previous = patternPoints[visiblePattern.value[index] - 1]
  const next = patternPoints[dot - 1]
  const x = next.x - previous.x
  const y = next.y - previous.y
  return {
    left: `${previous.x}%`, top: `${previous.y}%`, width: `${Math.hypot(x, y)}%`,
    transform: `translateY(-50%) rotate(${Math.atan2(y, x)}rad)`,
  }
}))

function connect(dots) {
  if (props.disabled || props.readonly || !dots.length) return
  interrupted.value = false
  const next = appendPatternDots(visiblePattern.value, dots)
  if (next.length === visiblePattern.value.length) return
  if (pointer) draft.value = next
  else pattern.value = next
}

function coordinates(event, bounds) {
  return {
    x: (event.clientX - bounds.left) * 100 / bounds.width,
    y: (event.clientY - bounds.top) * 100 / bounds.height,
  }
}

function start(event) {
  if (pointer || !event.isPrimary || event.button !== 0 || props.disabled || props.readonly) return
  const dot = Number(event.target.closest('[data-dot]')?.dataset.dot)
  if (!dot) return
  const bounds = board.value.getBoundingClientRect()
  board.value.setPointerCapture(event.pointerId)
  pointer = { id: event.pointerId, bounds, point: coordinates(event, bounds) }
  drawing.value = true
  draft.value = pattern.value
  connect([dot])
}

function move(event) {
  if (pointer?.id !== event.pointerId || props.disabled || props.readonly) return
  const dots = []
  for (const sample of [...(event.getCoalescedEvents?.() ?? []), event]) {
    const next = coordinates(sample, pointer.bounds)
    dots.push(...dotsAlongSegment(pointer.point, next))
    pointer.point = next
  }
  connect(dots)
}

function endStroke() {
  if (!pointer) return
  const { id } = pointer
  pointer = null
  draft.value = null
  drawing.value = false
  if (board.value?.hasPointerCapture(id)) board.value.releasePointerCapture(id)
}

function cancel(event) {
  if (pointer?.id !== event.pointerId) return
  endStroke()
  interrupted.value = true
}

function finish(event) {
  if (pointer?.id !== event.pointerId) return
  move(event)
  const completed = draft.value
  endStroke()
  if (!props.disabled && !props.readonly && completed !== null) pattern.value = completed
}

function clear() {
  endStroke()
  interrupted.value = false
  pattern.value = []
}

watch(pattern, () => {
  endStroke()
  interrupted.value = false
}, { flush: 'sync' })
watch(() => props.disabled || props.readonly, disabled => {
  if (disabled) endStroke()
}, { flush: 'sync' })
onBeforeUnmount(endStroke)
</script>

<template>
  <div class="pattern-control" :class="{ 'is-readonly': readonly }">
    <div ref="board" class="pattern-grid" :role="readonly ? 'img' : 'group'" :aria-label="readonly ? '本轮手势' : '手势签到连点'"
         :aria-describedby="readonly ? descriptionId : undefined"
         @pointerdown="start" @pointermove="move" @pointerup="finish"
         @pointercancel="cancel" @lostpointercapture="cancel">
      <i v-for="(style, index) in lines" :key="index" :style="style" aria-hidden="true"></i>
      <component :is="readonly ? 'span' : 'button'" v-for="dot in 9" :key="dot" class="pattern-dot"
              :type="readonly ? undefined : 'button'" :data-dot="dot" :aria-label="readonly ? undefined : `第 ${dot} 个点`"
              :data-selected="visiblePattern.includes(dot)" :aria-pressed="readonly ? undefined : visiblePattern.includes(dot)"
              :aria-hidden="readonly || undefined" :disabled="readonly ? undefined : disabled"
              @click="event => { if (event.detail === 0 && !drawing) connect([dot]) }">
        <span>{{ readonly && pattern.includes(dot) ? pattern.indexOf(dot) + 1 : '' }}</span>
      </component>
    </div>
    <div class="pattern-caption">
      <span v-if="readonly" :id="descriptionId">连点顺序 {{ pattern.join(' → ') }}</span>
      <span v-else role="status" aria-atomic="true" :aria-busy="drawing">
        {{ interrupted ? '手势已中断，继续连点' : `已连接 ${visiblePattern.length} 个点` }}
      </span>
      <button v-if="!readonly" type="button" :disabled="disabled || !visiblePattern.length" @click="clear">清空手势</button>
    </div>
  </div>
</template>

<style scoped>
.pattern-control {
  width: min(100%, 14rem);
  margin-inline: auto;
}
.pattern-grid {
  position: relative;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  aspect-ratio: 1;
  border: 1px solid var(--check-line, #d8e0e8);
  border-radius: 1rem;
  background: var(--check-wash, #f3f7fa);
  touch-action: none;
  user-select: none;
}
.pattern-grid .pattern-dot {
  position: relative;
  display: grid;
  place-items: center;
  padding: 0;
  border: 0;
  border-radius: .75rem;
  background: transparent;
  cursor: pointer;
}
.pattern-grid .pattern-dot > span {
  width: .75rem;
  height: .75rem;
  border: 2px solid #627789;
  border-radius: 50%;
  background: #fff;
  transition: background .14s ease, scale .14s ease;
  pointer-events: none;
}
.pattern-grid .pattern-dot[data-selected="true"] > span {
  border-color: var(--check-accent, #176353);
  background: var(--check-accent, #176353);
  scale: 1.22;
}
.pattern-grid i {
  position: absolute;
  height: .2rem;
  border-radius: 1rem;
  background: var(--check-accent, #176353);
  transform-origin: left;
  pointer-events: none;
}
.pattern-caption {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: .4rem;
  min-height: 2.75rem;
  color: var(--check-muted, #4e6271);
  font-size: .875rem;
}
.pattern-caption button {
  flex: none;
  min-height: 2.75rem;
  padding-inline: .3rem;
  border: 0;
  background: transparent;
  color: var(--check-accent, #176353);
  cursor: pointer;
  font: inherit;
  white-space: nowrap;
}
.pattern-caption button:disabled { opacity: .55; cursor: default; }
.is-readonly .pattern-grid { touch-action: auto; }
.is-readonly .pattern-dot { cursor: default; }
.is-readonly .pattern-dot[data-selected=true] > span {
  display: grid;
  place-items: center;
  width: 1.5rem;
  height: 1.5rem;
  color: #fff;
  font-size: .85rem;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  scale: 1;
}
.is-readonly .pattern-caption { justify-content: center; }
@media (prefers-reduced-motion: reduce) { .pattern-grid .pattern-dot > span { transition: none; } }
</style>
