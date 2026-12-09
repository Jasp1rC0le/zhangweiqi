<script setup>
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { readTeacherCheckInProgress } from '@/api/teaching'
import { userSessionGeneration } from '@/api/http'
import { validatedTeacherCheckInProgress } from '@/utils/checkInLink'
import { teachingClock } from '@/utils/teaching'

const props = defineProps({
  lessonId: { type: String, required: true },
  roundId: { type: String, required: true },
  pending: { type: Number, required: true },
  revision: { type: Number, default: null },
  canRead: { type: Boolean, required: true },
  rosterHref: { type: String, required: true },
})

const opened = ref(false)
const loading = ref(false)
const snapshot = shallowRef(null)
const message = ref('')
const canRefresh = computed(() => props.canRead && !loading.value)
const upToDate = computed(() => {
  const value = snapshot.value
  if (!value) return false
  return props.revision == null || value.revision == null
    ? value.pending === props.pending
    : value.revision >= props.revision
})
const showingPrevious = computed(() => loading.value || !upToDate.value)
let activeRead = null
let queued = false

function toggle(event) {
  opened.value = event.currentTarget.open
}

function resetRead() {
  activeRead?.abort()
  activeRead = null
  queued = false
  snapshot.value = null
  loading.value = false
  message.value = ''
}

async function readRoster() {
  if (!opened.value || !props.canRead) return
  if (activeRead) {
    queued = true
    return
  }

  const controller = new AbortController()
  const { lessonId, roundId } = props
  activeRead = controller
  loading.value = true
  message.value = ''
  try {
    const { data } = await readTeacherCheckInProgress(lessonId, true, controller.signal)
    if (activeRead !== controller) return
    const progress = validatedTeacherCheckInProgress(data, lessonId, true)
    if (progress.currentRound?.roundId !== roundId) {
      snapshot.value = null
      message.value = '本轮已更新，请核对签到状态'
      return
    }
    // Keep the newest confirmed version when the compact desk and details finish out of order.
    if (snapshot.value?.revision != null && progress.revision != null && progress.revision < snapshot.value.revision) return
    snapshot.value = progress
  } catch (failure) {
    if (activeRead !== controller) return
    snapshot.value = null
    message.value = [401, 403, 404].includes(failure.response?.status)
      ? '名单暂不可查看，请核对课堂签到权限' : '暂未读到名单，可刷新重试'
  } finally {
    if (activeRead === controller) {
      activeRead = null
      loading.value = false
      const followup = queued && !upToDate.value && !message.value
      queued = false
      if (followup) void readRoster()
    }
  }
}

function refresh() {
  if (canRefresh.value) void readRoster()
}

const scope = [() => props.lessonId, () => props.roundId]
watch([...scope, userSessionGeneration], resetRead, { flush: 'sync' })
watch([opened, () => props.canRead, () => props.pending, () => props.revision, ...scope], ([open, canRead]) => {
  if (!open || !canRead) resetRead()
  else if (!upToDate.value || message.value) void readRoster()
})
onBeforeUnmount(resetRead)
</script>

<template>
  <details class="pending-roster" @toggle="toggle">
    <summary>待点名名单</summary>
    <div v-if="opened" class="pending-roster-body">
      <div class="pending-roster-tools">
        <div class="pending-roster-status">
          <p role="status" aria-atomic="true">
            <template v-if="snapshot">
              <span v-if="showingPrevious">上次核对 · </span>{{ snapshot.pending ? `${snapshot.pending} 人` : '无人待点名' }} ·
              <time :datetime="snapshot.serverNow">{{ teachingClock(snapshot.serverNow) }}</time><template v-if="!showingPrevious"> 核对</template>
            </template>
            <template v-else>{{ loading ? '正在核对…' : message || '签到状态待核对' }}</template>
          </p>
        </div>
        <button type="button" :aria-disabled="!canRefresh" @click="refresh">{{ loading ? '正在刷新…' : '刷新名单' }}</button>
      </div>
      <ul v-if="snapshot?.pendingNames.length" aria-label="待点名预览">
        <li v-for="(name, index) in snapshot.pendingNames" :key="index">{{ name }}</li>
      </ul>
      <div class="pending-roster-footer">
        <span v-if="snapshot && snapshot.pending > snapshot.pendingNames.length">显示前 {{ snapshot.pendingNames.length }} 位</span>
        <a :href="rosterHref">查看完整名单</a>
      </div>
    </div>
  </details>
</template>

<style scoped>
.pending-roster {
  margin-block-start: .65rem;
  border: 1px solid var(--check-line);
  border-radius: .75rem;
}
summary {
  min-block-size: 44px;
  padding: .65rem .8rem;
  border-radius: .67rem;
  color: var(--check-accent);
  font-weight: 650;
  line-height: 1.5;
  cursor: pointer;
}
.pending-roster-body {
  padding: 0 .8rem .45rem;
  font-size: .86rem;
}
.pending-roster-tools, .pending-roster-footer {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: .2rem .65rem;
}
.pending-roster-status p {
  margin: 0;
  color: var(--check-muted);
}
ul {
  display: grid;
  gap: .3rem;
  margin: .2rem 0 .25rem;
  padding-inline-start: 1.2rem;
  color: var(--check-ink);
  overflow-wrap: anywhere;
}
.pending-roster-footer { color: var(--check-muted); }
a, button {
  min-block-size: 44px;
  display: inline-flex;
  align-items: center;
  color: var(--check-accent);
  font-weight: 600;
}
button {
  border: 0;
  padding: .1rem .35rem;
  background: transparent;
  font: inherit;
  cursor: pointer;
}
button[aria-disabled="true"] { opacity: .6; cursor: default; }
html:root body #app .pending-roster :is(summary, a, button):focus-visible {
  outline: 2px solid var(--check-accent);
  outline-offset: 2px;
}
html:root body #app .pending-roster > summary:focus-visible { outline-offset: -3px; }
</style>
