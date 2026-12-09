<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { isNavigationFailure, NavigationFailureType, useRouter } from 'vue-router'
import { Bell, Close } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import { userSessionGeneration } from '@/api/http'
import { useClassReminderStore } from '@/stores/classReminders'

const props = defineProps({ paused: Boolean, inline: Boolean, target: { type: Object, default: null } })
const emit = defineEmits(['focus-return'])
const auth = useAuthStore(), reminders = useClassReminderStore(), router = useRouter(), navigationError = ref('')
const noticeElement = ref(null)
const owner = computed(() => auth.user && !props.paused ? `${auth.user.id}:${auth.user.schoolId}:${auth.user.role}:${userSessionGeneration.value}` : '')
const preferenceOwner = () => auth.user ? `${auth.user.id}:${auth.user.schoolId}` : ''
const banner = computed(() => {
  const route = router.currentRoute.value
  const timetable = route.name === 'timetable'
  const shownHere = props.inline ? timetable : props.target && !timetable && route.name !== 'teaching'
  return shownHere && reminders.state.banner?.owner === owner.value ? reminders.state.banner : null
})
const announcement = computed(() => {
  const row = banner.value?.rows[0]
  return row ? `即将上课，${row.name}，${row.minutesUntil} 分钟后` : ''
})
async function openCourse() {
  const notice = banner.value
  if (!notice || props.paused) return
  navigationError.value = ''
  try {
    const failure = await router.push(notice.destination)
    if (notice.owner === owner.value && (!failure || isNavigationFailure(failure, NavigationFailureType.duplicated))) reminders.dismiss()
  } catch { if (notice.owner === owner.value) navigationError.value = '课表暂未打开，请重试' }
}
watch(banner, next => {
  navigationError.value = ''
  if (!next && noticeElement.value?.contains(document.activeElement)) emit('focus-return')
}, { flush: 'sync' })

// The workspace instance owns delivery. The calendar displays the same reminder.
if (!props.inline) {
  let timer
  function foreground() {
    if (document.visibilityState === 'visible' && !props.paused) void reminders.pulse()
    else reminders.suspend()
  }
  const changedStorage = event => reminders.storageChanged(event.key)
  watch(owner, () => reminders.syncOwner(), { flush: 'sync' })
  onMounted(() => {
    reminders.attach(() => owner.value, preferenceOwner)
    timer = window.setInterval(foreground, 15000)
    document.addEventListener('visibilitychange', foreground)
    window.addEventListener('focus', foreground)
    window.addEventListener('storage', changedStorage)
  })
  onBeforeUnmount(() => {
    window.clearInterval(timer)
    document.removeEventListener('visibilitychange', foreground)
    window.removeEventListener('focus', foreground)
    window.removeEventListener('storage', changedStorage)
    reminders.detach()
  })
}
</script>

<template>
  <Teleport :to="target || 'body'" :disabled="inline || !target">
    <p class="class-notice-announcement" role="status" aria-atomic="true">{{ announcement }}</p>
    <Transition name="class-notice" :css="!inline">
      <aside v-if="banner" ref="noticeElement" class="class-reminder" :class="{ 'class-reminder-calendar': inline }" aria-label="课前提醒">
        <div class="class-notice-copy">
          <p class="class-notice-heading"><Bell aria-hidden="true" />即将上课</p>
          <ul role="list">
            <li v-for="row in banner.rows.slice(0, 2)" :key="row.id">
              <strong>{{ row.name }}</strong>
              <span>{{ row.startTime.slice(0, 5) }}<template v-if="row.room"> · {{ row.room }}</template> · {{ row.minutesUntil }} 分钟后<template v-if="row.conflict"> · 时间重叠，请核对</template></span>
            </li>
          </ul>
          <p v-if="banner.rows.length > 2" class="class-notice-warning">还有 {{ banner.rows.length - 2 }} 项即将上课</p>
        </div>
        <div class="class-notice-actions">
          <button type="button" class="class-notice-open" @click="openCourse">查看课表</button>
          <button type="button" class="class-notice-close" aria-label="关闭这次上课提醒" @click="reminders.dismiss"><Close aria-hidden="true" /></button>
        </div>
        <p v-if="navigationError" class="class-notice-warning" role="alert">{{ navigationError }}</p>
      </aside>
    </Transition>
  </Teleport>
</template>

<style scoped>
.class-notice-announcement {
  position: absolute;
  clip-path: inset(50%);
  inline-size: 1px;
  block-size: 1px;
  overflow: hidden;
  white-space: nowrap;
  margin: 0;
}
.class-reminder {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 4px 10px;
  min-inline-size: 0;
  margin-block-end: 8px;
  padding: 8px 8px 8px 12px;
  border: 1px solid var(--page-line, #dedde7);
  border-radius: 12px;
  background: var(--assistant-surface, #fff);
  color: var(--assistant-ink, #29323c);
}
.class-reminder-calendar { margin-block-end: 12px; }
.class-notice-copy { min-inline-size: 0; overflow-wrap: anywhere; }
.class-notice-heading {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 0 0 3px;
  color: var(--assistant-accent, #245b9e);
  font-size: .75rem;
  font-weight: 650;
}
.class-notice-heading svg { inline-size: 14px; block-size: 14px; flex: none; }
.class-notice-copy ul { list-style: none; margin: 0; padding: 0; }
.class-notice-copy li + li { margin-block-start: 4px; }
.class-notice-copy li strong { display: block; font-size: .875rem; line-height: 1.4; }
.class-notice-copy li span { display: block; color: var(--assistant-muted, #58667a); font-size: .75rem; line-height: 1.45; }
.class-notice-actions { display: flex; align-items: center; gap: 3px; }
.class-notice-actions button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-inline-size: 44px;
  min-block-size: 44px;
  padding-inline: 8px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--assistant-accent, #245b9e);
  font: inherit;
  font-size: .8125rem;
  font-weight: 650;
  cursor: pointer;
}
.class-notice-actions button:focus-visible { outline: 2px solid currentColor; outline-offset: 2px; }
button.class-notice-open { background: var(--assistant-soft, #edf3fd); white-space: nowrap; }
.class-notice-close svg { inline-size: 17px; block-size: 17px; }
.class-notice-warning { grid-column: 1 / -1; margin: 3px 0 0; color: var(--page-warning, #805617); font-size: .75rem; }
.class-notice-enter-active,.class-notice-leave-active { transition: opacity 160ms ease; }
.class-notice-leave-active { pointer-events: none; }
.class-notice-enter-from,.class-notice-leave-to { opacity: 0; }
@media (prefers-reduced-motion: reduce) {
  .class-notice-enter-active,.class-notice-leave-active { transition: none; }
}
</style>
