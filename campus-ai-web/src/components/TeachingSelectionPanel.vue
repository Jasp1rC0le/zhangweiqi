<script setup>
import { computed, onBeforeUnmount, reactive, watch } from 'vue'
import http, { userSessionGeneration } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'
import { studentAttendanceUrl } from '@/utils/checkInLink'

const props = defineProps({ attendanceEntry: Boolean, disabled: Boolean })
const emit = defineEmits(['bound'])
const auth = useAuthStore()
const owner = computed(() => auth.user ? `${auth.user.id}:${auth.user.schoolId}:${userSessionGeneration.value}` : '')
const academic = reactive({ username: '', password: '' })
const state = reactive({ loaded: false, enabled: null, bound: false, identity: null, busy: false, error: '', notice: '' })
const enabled = computed(() => auth.user?.schoolId === 1 && state.enabled !== false)
const locked = computed(() => state.busy || props.disabled)
const dirty = computed(() => !state.bound && Boolean(academic.password))
useUnsavedChanges(() => dirty.value, () => state.busy)
defineExpose({ busy: computed(() => state.busy), dirty, bound: computed(() => state.bound) })
let controller
let generation = 0

async function run(action) {
  if (locked.value || !owner.value) return
  controller?.abort()
  controller = new AbortController()
  const epoch = ++generation
  state.error = ''
  state.busy = true
  try {
    const { data } = await action(controller.signal)
    if (epoch === generation) return data
  } catch (failure) {
    if (epoch === generation) {
      if ([401, 403].includes(failure.response?.status)) {
        Object.assign(state, { loaded: false, enabled: null, bound: false, identity: null, notice: '' })
        Object.assign(academic, { username: '', password: '' })
      }
      state.error = failure.response?.data?.message || ([401, 403].includes(failure.response?.status) ? '请重新登录' : '暂未确认结果，请重试')
    }
  } finally {
    if (epoch === generation) state.busy = false
  }
}
async function load() {
  const data = await run(signal => http.get('/api/teaching/selection', { signal }))
  if (!data) return
  const bound = data.enabled === true && data.bound === true
  const changed = !state.bound && bound
  Object.assign(state, { loaded: true, enabled: data.enabled === true, bound, identity: bound ? data.identity || null : null })
  if (changed) emit('bound')
}
async function verifyAcademic() {
  const username = academic.username.trim()
  const password = academic.password
  if (!enabled.value || locked.value || !username || !password) return
  academic.password = ''
  const data = await run(signal => http.post('/api/timetable/courses/academic/verify-identity',
    { username, password, noticeVersion: '2026-11-04' }, { signal, timeout: 30_000 }))
  if (data?.bound) {
    state.notice = '学籍已关联'
    await load()
  }
}
function reset() {
  generation++
  controller?.abort()
  Object.assign(state, { loaded: false, enabled: null, bound: false, identity: null, busy: false, error: '', notice: '' })
  Object.assign(academic, { username: '', password: '' })
}
watch(owner, () => { reset(); void load() }, { immediate: true, flush: 'sync' })
watch(() => props.disabled, value => { if (!value && !state.loaded && !state.error) void load() })
onBeforeUnmount(reset)
</script>

<template>
  <section class="selection-panel is-identity" aria-label="学籍关联" :aria-busy="state.busy">
    <p v-if="state.error" class="identity-error" role="alert">{{ state.error }}</p>
    <p v-if="state.notice" role="status">{{ state.notice }}</p>
    <template v-if="state.bound">
      <h2>已关联学籍</h2>
      <dl class="identity-data">
        <div><dt>姓名</dt><dd>{{ state.identity?.name }}</dd></div>
        <div><dt>班级</dt><dd>{{ state.identity?.class_name }}</dd></div>
        <div><dt>学号</dt><dd>{{ state.identity?.student_number }}</dd></div>
      </dl>
      <RouterLink v-if="!attendanceEntry" class="identity-records" :to="studentAttendanceUrl()">本人考勤</RouterLink>
    </template>
    <form v-else-if="enabled" class="identity-form academic-identity-form" method="post"
      action="/api/timetable/courses/academic/verify-identity" aria-label="教务核验" @submit.prevent="verifyAcademic">
      <h2>关联学籍</h2>
      <label>教务账号<input v-model="academic.username" name="academic-username" required maxlength="100"
        autocapitalize="none" :spellcheck="false" autocomplete="off" :disabled="locked"></label>
      <label>教务密码<input v-model="academic.password" name="academic-password" type="password" required maxlength="128"
        autocomplete="off" :disabled="locked"></label>
      <p>教务密码仅用于本次核验。</p>
      <button type="submit" :disabled="locked">{{ state.busy ? '正在核验…' : '核验并关联' }}</button>
    </form>
    <p v-else-if="state.loaded">本校暂未开放教务关联。</p>
    <button v-else-if="state.error" type="button" :disabled="locked" @click="load">重新读取</button>
  </section>
</template>

<style scoped>
.selection-panel { padding: 18px; min-width: 0; border: 1px solid var(--page-line); border-radius: 16px; background: var(--page-raised); color: var(--page-ink); }
.selection-panel h2 { margin: 0 0 12px; font-size: 18px; }
.identity-form { display: grid; gap: 12px; max-width: 440px; }
.identity-form label { display: grid; gap: 5px; font-size: 13px; color: var(--page-muted); }
.identity-form input { box-sizing: border-box; min-width: 0; width: 100%; min-height: 46px; padding: 8px 12px; border: 1px solid var(--page-control-line); border-radius: 10px; background: var(--page-face); color: var(--page-ink); font: inherit; font-size: max(1rem, 16px); }
.identity-form button, .identity-records { justify-self: start; min-height: 44px; padding: 10px 14px; border: 1px solid transparent; border-radius: 10px; background: var(--page-accent); color: var(--page-on-accent); text-decoration: none; }
.identity-records { display: inline-flex; align-items: center; }
.identity-form p { margin: 0; color: var(--page-muted); font-size: 13px; }
.identity-error { color: var(--page-danger); }
.identity-data { display: grid; gap: 10px; margin: 0 0 12px; }
.identity-data div { display: grid; grid-template-columns: 50px minmax(0, 1fr); gap: 10px; }
.identity-data dt { color: var(--page-muted); }
.identity-data dd { margin: 0; overflow-wrap: anywhere; }
</style>
