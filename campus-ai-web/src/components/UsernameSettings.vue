<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import http from '@/api/http'

const props = defineProps({ owner: String, username: String, blocked: Boolean })
const emit = defineEmits(['changed'])
const state = ref(null)
const draft = ref('')
const code = ref('')
const busy = ref(false)
const error = ref('')
const notice = ref('')
const dirty = computed(() => Boolean(code.value || (draft.value && draft.value !== state.value?.pendingUsername)))
const pending = computed(() => state.value?.pendingUsername === draft.value.trim() && state.value?.expiresInSeconds > 0)
const nextChange = computed(() => state.value?.cooldownSeconds
  ? new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit' })
    .format(Date.now() + state.value.cooldownSeconds * 1000)
  : '')
let controller
let generation = 0

async function run(path = '', body) {
  if (props.blocked || busy.value || !props.owner) return
  const epoch = ++generation
  controller?.abort()
  controller = new AbortController()
  const options = { signal: controller.signal }
  error.value = ''
  notice.value = ''
  busy.value = true
  try {
    const url = '/api/account/username' + path
    const { data } = body ? await http.post(url, body, options) : await http.get(url, options)
    if (epoch !== generation) return
    state.value = data
    return data
  } catch (failure) {
    if (epoch === generation) error.value = failure.response?.data?.message || '操作未确认，请重试'
  } finally {
    if (epoch === generation) busy.value = false
  }
}

async function read() {
  const data = await run()
  if (data && !draft.value) draft.value = data.pendingUsername || ''
}
function toggle(event) {
  if (event.currentTarget.open) void read()
  else code.value = ''
}
async function sendCode() {
  const requested = draft.value.trim()
  const data = await run('/code', { username: requested })
  if (!data) return
  draft.value = requested
  code.value = ''
  notice.value = '验证码已发到找回邮箱，10 分钟内有效'
}
async function confirm() {
  if (!pending.value) return
  const data = await run('/confirm', { code: code.value.trim() })
  if (!data) return
  draft.value = ''
  code.value = ''
  notice.value = '用户名已更新'
  emit('changed', data.username)
}
function reset() {
  generation++
  controller?.abort()
  state.value = null
  draft.value = ''
  code.value = ''
  error.value = ''
  notice.value = ''
  busy.value = false
}
watch(() => props.owner, reset, { flush: 'sync' })
onBeforeUnmount(reset)
defineExpose({ busy, dirty })
</script>

<template>
  <details id="username-settings" class="account-card account-setting username-setting" @toggle="toggle">
    <summary><span class="setting-label">用户名</span><span class="setting-value">{{ username }}</span><span class="setting-chevron" aria-hidden="true"></span></summary>
    <div class="username-body">
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p class="username-status" role="status">{{ notice }}</p>
      <p v-if="nextChange">{{ nextChange }} 后可再修改。</p>
      <template v-else-if="state && !state.emailVerified">
        <p>先验证找回邮箱即可修改用户名。</p>
        <RouterLink to="/account#security" class="username-email-link">验证找回邮箱</RouterLink>
      </template>
      <template v-else-if="state">
        <form class="username-form" method="post" action="/api/account/username/code" aria-label="发送用户名修改验证码" @submit.prevent="sendCode">
          <label for="proposed-username">新用户名</label>
          <input id="proposed-username" v-model="draft" name="username" required pattern="[A-Za-z0-9_]{3,50}"
            title="3–50 位字母、数字或下划线" maxlength="50" autocomplete="off" autocapitalize="none" :spellcheck="false"
            :disabled="busy || blocked" @input="code = ''; notice = ''; error = ''" />
          <button type="submit" :disabled="busy || blocked">{{ pending ? '重发验证码' : '发送验证码' }}</button>
        </form>
        <form v-if="pending" class="username-form" method="post" action="/api/account/username/confirm"
          aria-label="确认修改用户名" @submit.prevent="confirm">
          <label for="username-verification-code">邮箱验证码</label>
          <input id="username-verification-code" v-model="code" name="code" required pattern="[0-9]{6}" maxlength="6"
            autocomplete="one-time-code" inputmode="numeric" :disabled="busy || blocked" />
          <button type="submit" :disabled="busy || blocked">确认修改</button>
        </form>
        <p class="username-hint">每 30 天可修改一次。</p>
      </template>
      <button v-else-if="error" type="button" class="secondary" :disabled="blocked || busy" @click="read">重新读取</button>
      <p v-else-if="busy">正在读取…</p>
    </div>
  </details>
</template>

<style scoped>
.username-body { padding: 0 0 16px; min-width: 0; }
.username-status:empty { margin: 0; }
.username-form { display: grid; gap: 8px; max-width: 440px; margin: 12px 0; }
.username-form input { min-width: 0; min-height: 46px; font: inherit; font-size: max(1rem, 16px); }
.username-form button, .username-email-link { justify-self: start; min-height: 44px; }
.username-email-link { display: inline-flex; align-items: center; color: var(--page-accent); }
.username-hint { color: var(--page-muted); font-size: 13px; }
/* Same row as the other account settings (the parent's scoped summary rules do not reach this component). */
.username-setting > summary { display: flex; align-items: center; gap: 10px; min-height: 52px; list-style: none; cursor: pointer; }
.username-setting > summary::-webkit-details-marker { display: none; }
.username-setting > summary:hover .setting-label { color: var(--page-accent, #22528d); }
.username-setting > summary:focus-visible { outline: 2px solid var(--page-accent, #2264c0); outline-offset: 2px; }
.setting-label { flex: none; font-size: 14px; font-weight: 580; }
.setting-value { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; margin-left: auto; color: #52647a; font-size: 13px; }
.setting-chevron { flex: none; width: 7px; height: 7px; margin-right: 3px; border-top: 1.5px solid #61748b; border-right: 1.5px solid #61748b; transform: rotate(45deg); transition: transform 180ms ease; }
.username-setting[open] > summary .setting-chevron { transform: rotate(135deg); }
@media (prefers-reduced-motion: reduce) { .setting-chevron { transition: none; } }
</style>
