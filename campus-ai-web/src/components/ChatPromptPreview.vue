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
const quickPrompts = [
  { label: '今日课表', prompt: '我今天和明天分别有什么课？在哪上课？' },
  { label: '查空教室', prompt: '现在学校有哪些空闲教室可以自习？' },
  { label: '考试与成绩', prompt: '看看我最近有什么考试，顺便总结一下我的成绩和绩点' },
  { label: '考勤状态', prompt: '我这学期考勤和请假情况怎么样？有缺课风险吗？' },
]
function nextExample() {
  if (prompts.value.length <= 1) return
  const currentIdx = prompts.value.indexOf(question.value)
  question.value = prompts.value[(currentIdx + 1) % prompts.value.length]
}
</script>

<template>
  <div ref="preview" class="chat-example"
    @pointerenter="hovered = $event.pointerType === 'mouse'" @pointerleave="hovered = false">
    <div class="example-card-row">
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
      <button v-if="prompts.length > 1" type="button" class="example-next" aria-label="换一条示例问句" :disabled="disabled" @click="nextExample">
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M21 12a9 9 0 1 1-2.64-6.36" /><path d="M21 3v6h-6" />
        </svg>
      </button>
    </div>
    <div class="example-quick-chips" role="group" aria-label="常用校园场景快捷提问">
      <button
        v-for="item in quickPrompts"
        :key="item.label"
        type="button"
        class="example-quick-chip"
        :disabled="disabled"
        @click="emit('select', item.prompt)"
      >
        {{ item.label }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.chat-example {
  inline-size: min(100%, 448px);
  min-inline-size: 0;
  margin-inline: auto;
  display: grid;
  gap: 12px;
}
.example-card-row {
  position: relative;
  display: flex;
  align-items: center;
}
.chat-example .example-pick {
  position: relative;
  isolation: isolate;
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr);
  align-items: center;
  gap: 12px;
  inline-size: 100%;
  min-block-size: 64px;
  padding: 10px 44px 10px 14px;
  border: 1px solid rgba(0, 0, 0, 0.075);
  border-radius: 18px;
  background: #ffffff;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03), 0 6px 18px rgba(0, 0, 0, 0.035);
  color: #1d1d1f;
  font: inherit;
  text-align: start;
  cursor: pointer;
}
.example-next {
  position: absolute;
  right: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #86868b;
  cursor: pointer;
  transition: background-color 140ms ease, color 140ms ease;
}
.example-next:hover:not(:disabled) {
  background: rgba(0, 0, 0, 0.05);
  color: #1d1d1f;
}
.example-quick-chips {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 7px;
}
.example-quick-chip {
  min-height: 32px;
  padding: 0 13px;
  border: 1px solid rgba(0, 0, 0, 0.075);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.85);
  color: #3a3a3c;
  font: inherit;
  font-size: 12.5px;
  font-weight: 540;
  cursor: pointer;
  transition: background-color 140ms ease, border-color 140ms ease, color 140ms ease;
}
.example-quick-chip:hover:not(:disabled) {
  background: #ffffff;
  border-color: rgba(48, 117, 195, 0.35);
  color: #3075c3;
}
.example-mark {
  display: grid;
  place-items: center;
  inline-size: 34px;
  block-size: 34px;
  border: 0;
  border-radius: 10px;
  background: rgba(48, 117, 195, 0.1);
  color: #3075c3;
}
.example-icon { width: 17px; height: 17px; }
.example-copy { display: grid; gap: 3px; min-inline-size: 0; }
.example-label { font-size: .72rem; line-height: 1.25; color: #86868b; }
.example-text-slot { display: grid; align-items: start; min-block-size: 2.6em; font-size: .875rem; line-height: 1.42; }
.example-question {
  grid-area: 1 / 1;
  overflow-wrap: anywhere;
  text-wrap: balance;
  font-weight: 560;
}
.chat-example .example-pick:focus-visible,
.example-next:focus-visible,
.example-quick-chip:focus-visible {
  outline: 2px solid #3075c3;
  outline-offset: 2px;
}
@media (hover: hover) and (pointer: fine) {
  .chat-example .example-pick:hover:not(:disabled) {
    border-color: rgba(0, 0, 0, 0.13);
    background: #fcfcfd;
  }
}
.chat-example .example-pick:active:not(:disabled) {
  transform: scale(.99);
}
@media (forced-colors: active) {
  .chat-example .example-pick:focus-visible { outline-color: Highlight; }
}
@media (prefers-reduced-motion: no-preference) {
  .chat-example .example-pick {
    transition: border-color 140ms ease, background-color 140ms ease, transform 140ms ease;
  }
  .example-turn-enter-active, .example-turn-leave-active { transition: opacity 280ms ease-in-out; }
  .example-turn-enter-from, .example-turn-leave-to { opacity: 0; }
}
</style>
