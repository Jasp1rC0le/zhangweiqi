<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { TopRight } from '@element-plus/icons-vue'
import CheckInDeviceReviews from '@/components/CheckInDeviceReviews.vue'
import { readTeacherCheckInStatus } from '@/api/teaching'
import { classCheckInUrl, teacherCheckInChannel, validatedTeacherCheckInStatus } from '@/utils/checkInLink'
import { createForegroundPoll } from '@/utils/foregroundPoll'

const props = defineProps({
  owner: { type: String, required: true },
  lessonId: { type: String, required: true },
  reviewDisabled: Boolean,
})
const emit = defineEmits(['status'])
const method = ref('')
const ended = ref(false)
const rosterRecorded = ref(false)
const stale = ref(false)
const checking = ref(true)
const accessConfirmed = ref(false)
const activeRound = ref(null)
const heldReviewRound = ref('')
const reviewCount = ref(0)
const checkInLink = ref()
const scope = new AbortController()
let request
let channel
let statusVersion = 0
let refreshQueued = false

const uncertain = computed(() => stale.value || checking.value)
const hasResult = computed(() => ended.value || rosterRecorded.value)
const reviewRound = computed(() => heldReviewRound.value || activeRound.value)

async function closeDeviceReview() {
  heldReviewRound.value = ''
  await nextTick()
  if (!activeRound.value && document.activeElement === document.body) checkInLink.value?.focus({ preventScroll: true })
}

const statusLabel = computed(() => {
  if (stale.value) return '签到状态待核对'
  if (checking.value) return ''
  if (method.value) return method.value + '进行中'
  return ended.value ? '本轮签到已结束' : ''
})

async function refresh() {
  if (!props.owner || request || scope.signal.aborted || document.visibilityState !== 'visible' || navigator.onLine === false) return
  const principal = props.owner, lessonId = props.lessonId
  const version = statusVersion
  const run = new AbortController()
  request = run
  refreshQueued = false
  const current = () => request === run && !run.signal.aborted && version === statusVersion
    && props.owner === principal && props.lessonId === lessonId
  try {
    const { data } = await readTeacherCheckInStatus(lessonId, run.signal)
    if (!current()) return
    const status = validatedTeacherCheckInStatus(data, lessonId)
    accessConfirmed.value = true
    ended.value = status.roundEnded ?? (!status.activeMethodLabel && Boolean(method.value || ended.value))
    method.value = status.activeMethodLabel || ''
    activeRound.value = status.activeRoundId || null
    reviewCount.value = status.deviceReviewCount || 0
    rosterRecorded.value = status.finalized === true || status.unknown === 0
    stale.value = false
    checking.value = false
    emit('status', status)
  } catch (error) {
    if (!current()) return
    if ([401, 403, 404].includes(error?.response?.status)) {
      accessConfirmed.value = false
      method.value = ''
      ended.value = false
      rosterRecorded.value = false
      activeRound.value = null
      heldReviewRound.value = ''
      reviewCount.value = 0
    }
    stale.value = true
    checking.value = false
  } finally {
    if (request === run) {
      request = null
      if (refreshQueued) void refresh()
    }
  }
}

function recheck() {
  if (scope.signal.aborted) return
  statusVersion++
  refreshQueued = true
  checking.value = true
  void refresh()
}

function onVisible() {
  if (document.visibilityState === 'visible') recheck()
}

function onOffline() {
  // Going back online should not have to wait for the disconnected request.
  statusVersion++
  request?.abort()
  request = null
  refreshQueued = false
  checking.value = false
  stale.value = true
}

const poll = createForegroundPoll({ interval: 7000, run: refresh })
watch([() => props.owner, () => props.lessonId], () => {
  request?.abort()
  request = null
  accessConfirmed.value = false
  method.value = ''
  ended.value = false
  rosterRecorded.value = false
  activeRound.value = null
  heldReviewRound.value = ''
  reviewCount.value = 0
  stale.value = false
  recheck()
}, { flush: 'sync' })

onMounted(() => {
  const { signal } = scope
  document.addEventListener('visibilitychange', onVisible, { signal })
  window.addEventListener('focus', onVisible, { signal })
  window.addEventListener('online', onVisible, { signal })
  window.addEventListener('offline', onOffline, { signal })
  if (typeof BroadcastChannel === 'function') {
    try { channel = new BroadcastChannel(teacherCheckInChannel) } catch { /* Polling also covers older browsers. */ }
    channel?.addEventListener('message', event => {
      if (event.data === props.lessonId) recheck()
    }, { signal })
  }
  if (navigator.onLine === false) onOffline()
  else void refresh()
  poll.start()
})

onBeforeUnmount(() => {
  scope.abort()
  request?.abort()
  channel?.close()
  poll.stop()
})
</script>

<template>
  <div class="teacher-check-in">
    <a ref="checkInLink" class="teaching-button primary teacher-check-in-link" :href="classCheckInUrl(lessonId, method || uncertain || hasResult ? undefined : 'QR')" target="_blank" rel="noopener"
      aria-description="在新标签页打开" title="在新标签页打开">
      <span>{{ uncertain ? '打开签到' : hasResult ? '查看签到结果' : method ? '查看签到' : '发起签到' }}</span>
      <TopRight aria-hidden="true" />
    </a>
    <span class="teacher-check-in-status" role="status">
      <span v-if="statusLabel" class="teacher-check-in-badge" :data-tone="stale ? 'stale' : method ? 'live' : 'ended'">{{ statusLabel }}</span>
    </span>
    <CheckInDeviceReviews v-if="accessConfirmed" :key="lessonId" :lesson-id="lessonId" :round-id="reviewRound || ''"
      :round-active="Boolean(reviewRound && reviewRound === activeRound)" :count="reviewCount" :disabled="reviewDisabled || stale"
      @opened="heldReviewRound = $event" @closed="closeDeviceReview"
      @approved="recheck" @updated="recheck" />
  </div>
</template>

<style>
/* Hallmark · component: classroom check-in control · modern-minimal · v2.0.0 */
:root {
  --check-in-default-accent: var(--page-accent);
  --check-in-on-accent: var(--page-on-accent);
  --check-in-live-background: #eaf3ed;
  --check-in-live-ink: #205644;
  --check-in-pending-background: #f5edda;
  --check-in-pending-ink: #704a1a;
  --check-in-ended-background: var(--page-recess);
  --check-in-ended-ink: var(--page-muted);
}
</style>

<style scoped>
.teacher-check-in {
  --check-in-accent: var(--assistant-accent, var(--check-in-default-accent));
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-inline-size: 0;
  max-inline-size: 100%;
}
.teacher-check-in-link {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px 8px;
  min-block-size: 44px;
  min-inline-size: 44px;
  padding: 8px 12px;
  border: 1px solid var(--check-in-accent);
  border-radius: 12px;
  background: var(--check-in-accent);
  color: var(--check-in-on-accent);
  font-size: .875rem;
  font-weight: 600;
  line-height: 1.35;
  text-decoration: none;
  white-space: nowrap;
}
.teacher-check-in-link > svg { inline-size: 13px; block-size: 13px; }
.teacher-check-in-badge {
  display: inline-block;
  padding: 4px 8px;
  border-radius: 7px;
  background: var(--check-in-live-background);
  color: var(--check-in-live-ink);
  font-size: .8rem;
  line-height: 1.5;
}
.teacher-check-in-badge[data-tone='stale'] {
  background: var(--check-in-pending-background);
  color: var(--check-in-pending-ink);
}
.teacher-check-in-badge[data-tone='ended'] {
  background: var(--check-in-ended-background);
  color: var(--check-in-ended-ink);
}
.teacher-check-in-link:active { filter: brightness(.94); }
.teacher-check-in-link:focus-visible { outline: 2px solid var(--check-in-accent); outline-offset: 2px; }
</style>
