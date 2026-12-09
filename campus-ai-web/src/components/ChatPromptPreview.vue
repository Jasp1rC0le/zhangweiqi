<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ChatDotRound } from '@element-plus/icons-vue'
import http from '@/api/http'
import { CHAT_EXAMPLE_REFRESH_MS, chatExampleQuestions, nextCampusQuestionExpiry, recentCampusQuestions } from '@/utils/chatExampleQuestions'
import { productUpdates } from '@/utils/productUpdates'

const props = defineProps({
  active: Boolean,
  disabled: Boolean,
  owner: { type: String, default: '' },
  views: { type: Array, default: () => [] },
})
const emit = defineEmits(['select'])
function shuffle(questions) {
  const copy = [...questions]
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    const question = copy[i]
    copy[i] = copy[j]
    copy[j] = question
  }
  return copy
}

const preview = ref()
const today = ref(new Date())
const publications = ref({ owner: '', documents: [], checkedAt: 0 })
const campusQuestions = computed(() => publications.value.owner === props.owner
  ? recentCampusQuestions(publications.value.documents, today.value) : [])
const prompts = computed(() => chatExampleQuestions(today.value, props.views, productUpdates, campusQuestions.value))
const question = ref('')
const hovered = ref(false)
const focused = ref(false)
let remaining = []
let priority = ''

function showNewPublication() {
  if (!priority || hovered.value || focused.value || !props.active) return
  if (prompts.value.includes(priority)) {
    question.value = priority
    remaining = remaining.filter(item => item !== priority)
  }
  priority = ''
}

watch(prompts, (latest, previous = []) => {
  if (latest.length === previous.length && latest.every((item, index) => item === previous[index])) return
  const other = latest.filter(item => item !== question.value)
  remaining = [
    ...shuffle(other.filter(item => !previous.includes(item))),
    ...shuffle(other.filter(item => previous.includes(item))),
  ]
  if (!latest.includes(question.value)) {
    question.value = campusQuestions.value[0] ?? remaining.shift()
    remaining = remaining.filter(item => item !== question.value)
  }
  priority = campusQuestions.value.find(item => !previous.includes(item)) ?? priority
  showNewPublication()
}, { immediate: true })
watch([hovered, focused], showNewPublication)
const motion = window.matchMedia('(prefers-reduced-motion: reduce)')
const reduceMotion = ref(motion.matches)
const pageVisible = ref(!document.hidden)
const updateMotion = event => { reduceMotion.value = event.matches }
const updatePageVisibility = () => { pageVisible.value = !document.hidden }

onMounted(() => {
  motion.addEventListener('change', updateMotion)
  document.addEventListener('visibilitychange', updatePageVisibility)
})
onBeforeUnmount(() => {
  motion.removeEventListener('change', updateMotion)
  document.removeEventListener('visibilitychange', updatePageVisibility)
})
watch(() => props.active && pageVisible.value ? props.owner : '', (owner, _, onCleanup) => {
  if (!owner) return
  let controller, timer
  let stopped = false
  function schedule() {
    const now = new Date()
    const { documents, checkedAt } = publications.value
    const next = Math.min(checkedAt + CHAT_EXAMPLE_REFRESH_MS, nextCampusQuestionExpiry(documents, now))
    timer = window.setTimeout(refresh, Math.max(20, next - now.getTime() + 1))
  }
  async function refresh() {
    if (stopped || controller) return
    today.value = new Date()
    const checkedAt = today.value.getTime()
    if (publications.value.owner === owner && checkedAt - publications.value.checkedAt < CHAT_EXAMPLE_REFRESH_MS) {
      schedule()
      return
    }
    controller = new AbortController()
    const { signal } = controller
    try {
      const { data } = await http.get('/api/knowledge/question-suggestions', {
        signal, timeout: 8000,
      })
      if (!signal.aborted) {
        today.value = new Date()
        publications.value = { owner, documents: Array.isArray(data) ? data : [], checkedAt }
      }
    } catch {
      if (!signal.aborted) publications.value = { owner, documents: [], checkedAt }
    } finally {
      controller = undefined
      if (!stopped) schedule()
    }
  }
  void refresh()
  onCleanup(() => {
    stopped = true
    window.clearTimeout(timer)
    controller?.abort()
  })
}, { immediate: true })
watch(() => props.active && pageVisible.value && !reduceMotion.value && !hovered.value && !focused.value,
  (rotate, _, onCleanup) => {
    if (!rotate) return
    const timer = window.setInterval(() => {
      if (!preview.value || window.getComputedStyle(preview.value).visibility === 'hidden') return
      if (!remaining.length) remaining = shuffle(prompts.value.filter(item => item !== question.value))
      question.value = remaining.shift() ?? question.value
    }, 6000)
    onCleanup(() => window.clearInterval(timer))
  }, { immediate: true })

function select() {
  today.value = new Date()
  if (prompts.value.includes(question.value)) emit('select', question.value)
}
</script>

<template>
  <div ref="preview" class="chat-example"
    @pointerenter="hovered = $event.pointerType === 'mouse'" @pointerleave="hovered = false">
    <button class="example-pick" type="button" :aria-label="`填入问句 ${question}`" :disabled="disabled"
      @focus="focused = true" @blur="focused = false" @click="select">
      <span class="example-mark" aria-hidden="true">
        <ChatDotRound class="example-icon" />
      </span>
      <span class="example-copy" aria-hidden="true">
        <span class="example-label">试试问我</span>
        <span class="example-text-slot">
          <Transition name="example-turn">
            <span :key="question" class="example-question">{{ question }}</span>
          </Transition>
        </span>
      </span>
    </button>
  </div>
</template>

<style scoped>
.chat-example {
  inline-size: min(100%, 348px);
  min-inline-size: 0;
  margin-inline: auto;
}
.chat-example .example-pick {
  position: relative;
  isolation: isolate;
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr);
  align-items: center;
  gap: 11px;
  inline-size: 100%;
  min-block-size: 64px;
  padding: 8px 13px;
  border: 1px solid color-mix(in srgb, var(--page-accent) 14%, var(--page-paper));
  border-radius: 20px;
  corner-shape: superellipse(1.18);
  background: var(--page-raised);
  background: linear-gradient(154deg, var(--page-raised) 4%,
    color-mix(in srgb, var(--page-raised) 54%, var(--page-soft)) 100%);
  box-shadow: inset 0 1px 0 var(--page-key-light),
    0 1px 2px var(--page-contact),
    0 9px 18px -13px var(--page-cast);
  color: var(--page-ink, #342c38);
  font: inherit;
  text-align: start;
}
.example-pick::before {
  position: absolute;
  z-index: -1;
  inset: 0;
  border-radius: inherit;
  corner-shape: inherit;
  background: linear-gradient(150deg, var(--page-key-light), transparent 56%);
  box-shadow: 0 11px 22px -13px var(--page-cast);
  opacity: 0;
  content: "";
  pointer-events: none;
}
.example-mark {
  display: grid;
  place-items: center;
  inline-size: 34px;
  block-size: 34px;
  border: 1px solid color-mix(in srgb, var(--page-muted, #65556c) 15%, transparent);
  border-radius: 10px;
  background: color-mix(in srgb, var(--page-soft) 50%, var(--page-raised));
  box-shadow: inset 0 1px 0 var(--page-key-light), 0 1px 2px var(--page-contact);
  color: var(--page-accent, #745374);
}
.example-icon { width: 17px; height: 17px; }
.example-copy { display: grid; gap: 3px; min-inline-size: 0; }
.example-label { font-size: .72rem; line-height: 1.25; color: var(--page-muted, #65556c); }
.example-text-slot { display: grid; align-items: start; min-block-size: 2.8em; font-size: .875rem; line-height: 1.4; }
.example-question {
  grid-area: 1 / 1;
  overflow-wrap: anywhere;
  text-wrap: balance;
  font-weight: 550;
}
.chat-example .example-pick:focus-visible {
  outline: 2px solid var(--page-accent, #745374);
  outline-offset: 3px;
}
.chat-example .example-pick:focus-visible::before { opacity: .85; }
@media (hover: hover) and (pointer: fine) {
  .chat-example .example-pick:hover:not(:disabled)::before { opacity: 1; }
}
.chat-example .example-pick:active:not(:disabled) {
  background: var(--page-soft);
  box-shadow: inset 0 1px 2px var(--page-contact), 0 1px 1px var(--page-contact);
}
.chat-example .example-pick:active:not(:disabled)::before { opacity: 0; }
@media (forced-colors: active) {
  .chat-example .example-pick:focus-visible { outline-color: Highlight; }
}
@media (prefers-reduced-motion: no-preference) {
  .chat-example .example-pick {
    transition: transform 240ms cubic-bezier(.2, 0, 0, 1);
  }
  .example-pick::before { transition: opacity 180ms ease-out; }
  @media (hover: hover) and (pointer: fine) {
    .chat-example .example-pick:hover:not(:disabled) {
      transform: translateY(-2px);
      transition-duration: 100ms;
    }
  }
  .chat-example .example-pick:active:not(:disabled) {
    transform: translateY(1px) scale(.985);
    transition-duration: 120ms;
  }
  .example-turn-enter-active, .example-turn-leave-active { transition: opacity 330ms ease-in-out; }
  .example-turn-enter-from, .example-turn-leave-to { opacity: 0; }
}
</style>
