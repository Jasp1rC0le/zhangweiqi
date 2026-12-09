<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, useId, watch } from 'vue'
import { isNavigationFailure, NavigationFailureType, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { userSessionGeneration } from '@/api/http'
import { readTeachingAccess, readTeachingRegisterWarnings } from '@/api/teaching'
import StudentAbsenceReminder from '@/components/StudentAbsenceReminder.vue'
import { useAuthStore } from '@/stores/auth'
import { absenceWarningAnchor, validatedAbsenceWarnings } from '@/utils/absenceThresholds'
import { studentAttendanceUrl } from '@/utils/checkInLink'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import { createLatestRequest } from '@/utils/latestRequest'

const props = defineProps({ paused: Boolean, surface: Object })

const auth = useAuthStore()
const router = useRouter()
const owner = computed(() => auth.user ? `${auth.user.id}:${auth.user.schoolId}:${userSessionGeneration.value}` : '')
const warning = shallowRef(null)
const checking = ref(false)
const editing = ref(false)
const readScope = useId()
let eligible
let revision = 0

const reader = createLatestRequest({
  async load(readRevision, { signal }) {
    if (eligible === undefined) {
      const { data } = await readTeachingAccess(signal)
      signal.throwIfAborted()
      if (typeof data?.enabled !== 'boolean' || !Array.isArray(data.views)) throw new Error('考勤身份读取不完整')
      eligible = data.enabled && data.views.includes('STUDENT')
    }
    if (!eligible) return null
    const { data } = await readTeachingRegisterWarnings('CURRENT', signal, `${readScope}:${readRevision}`)
    return validatedAbsenceWarnings(data, 'CURRENT')
  },
  onStart: () => { checking.value = true },
  onSuccess: data => { warning.value = data },
  onError: error => {
    warning.value = null
    if ([401, 403].includes(error.response?.status)) eligible = undefined
  },
  onFinish: () => { checking.value = false },
})

function refresh() {
  if (owner.value && eligible !== false && !checking.value && !document.hidden && navigator.onLine) {
    return reader.run(++revision)
  }
}

function invalidate() {
  reader.cancel()
  warning.value = null
}

function resumed() {
  invalidate()
  if (eligible === false) eligible = undefined
  void refresh()
}

function onPageShow(event) {
  if (event.persisted) resumed()
}

async function showDetails() {
  const currentOwner = owner.value
  try {
    const failure = await router.push(`${studentAttendanceUrl()}#${absenceWarningAnchor}`)
    if (isNavigationFailure(failure, NavigationFailureType.aborted) && owner.value === currentOwner) {
      ElMessage.error('旷课明细暂未打开，请在考勤页查看')
    }
  } catch {
    if (owner.value === currentOwner) ElMessage.error('旷课明细暂未打开，请在考勤页查看')
  }
}

const poll = createForegroundPoll({ interval: 120_000, run: refresh })
watch(() => props.surface, (surface, _, cleanup) => {
  if (!surface) return
  function syncEditing() {
    const focused = document.activeElement
    editing.value = surface.hasAttribute('data-chat-keyboard-open')
      || (surface.contains(focused) && focused.matches('input, textarea, [contenteditable="true"]'))
  }
  const afterBlur = () => queueMicrotask(syncEditing)
  const keyboard = new MutationObserver(syncEditing)
  keyboard.observe(surface, { attributes: true, attributeFilter: ['data-chat-keyboard-open'] })
  surface.addEventListener('focusin', syncEditing)
  surface.addEventListener('focusout', afterBlur)
  cleanup(() => {
    keyboard.disconnect()
    surface.removeEventListener('focusin', syncEditing)
    surface.removeEventListener('focusout', afterBlur)
  })
  syncEditing()
}, { immediate: true, flush: 'post' })

watch(owner, () => { eligible = undefined; resumed() }, { flush: 'sync' })
onMounted(() => {
  document.addEventListener('visibilitychange', resumed)
  window.addEventListener('pageshow', onPageShow)
  window.addEventListener('online', resumed)
  window.addEventListener('offline', invalidate)
  poll.start()
  void refresh()
})
onBeforeUnmount(() => {
  poll.stop()
  reader.dispose()
  document.removeEventListener('visibilitychange', resumed)
  window.removeEventListener('pageshow', onPageShow)
  window.removeEventListener('online', resumed)
  window.removeEventListener('offline', invalidate)
})
</script>

<template>
  <StudentAbsenceReminder :owner="owner" :warning="warning" :enabled="!paused && !editing" :checking="checking" @details="showDetails" />
</template>
