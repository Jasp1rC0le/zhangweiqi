<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, toRefs, watch } from 'vue'
import { useRoute } from 'vue-router'
import http from '@/api/http'
import CampMark from '@/components/CampMark.vue'
import { Check, Lock } from '@element-plus/icons-vue'
import { createAccountActionFlow, scrubAccountActionHistory } from '@/utils/accountActionFlow'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'

const route = useRoute()
const mode = computed(() => route.name)
const enterLogin = '/login?reauth=1&open=1'
const completion = {
  'verify-email': '邮箱验证成功，现在可以用于找回密码。',
  'reset-password': '密码已更新，原有会话已退出。',
  'forgot-password': '如果此邮箱已验证，请查收最新的重置邮件，链接有效期为 20 分钟。',
}
const actionForm = ref()
const state = reactive({
  token: '', busy: false, done: false, errorText: '', invalidField: '',
  retryVerification: false, linkReady: false, confirmUncertain: false,
})
const { token, busy, done, errorText, invalidField, retryVerification, linkReady, confirmUncertain } = toRefs(state)
const form = reactive({ email: '', password: '', confirm: '' })
const flow = createAccountActionFlow({ mode: () => mode.value, state, form, request: (url, body, options) => http.post(url, body, options) })
watch(() => route.fullPath, () => {
  const params = new URLSearchParams(window.location.hash.replace(/^#/, ''))
  const value = params.get('token') || ''
  if (value) window.history.replaceState(scrubAccountActionHistory(window.history.state, window.location.pathname, window.location.origin), '', window.location.pathname)
  void flow.initialize(value)
}, { immediate: true, flush: 'sync' })
async function submit() {
  await flow.submit()
  if (invalidField.value) {
    await nextTick()
    actionForm.value?.elements.namedItem(invalidField.value)?.focus()
  }
}
async function editEmail() {
  flow.edit()
  await nextTick()
  actionForm.value?.elements.namedItem('email')?.focus()
}
useUnsavedChanges(() => !done.value && Boolean(form.email || form.password || form.confirm), () => busy.value)
onBeforeUnmount(() => flow.dispose())
</script>

<template>
  <main class="action-page">
    <RouterLink to="/login" class="brand"><CampMark /> Campthink.</RouterLink>
    <section class="action-card">
      <div class="action-symbol" :class="{ 'is-done': done }" aria-hidden="true"><Check v-if="done" /><Lock v-else /></div>
      <h1 id="account-action-title">{{ mode === 'verify-email' ? '验证邮箱' : mode === 'reset-password' ? '设置新密码' : '找回密码' }}</h1>
      <p class="description completion-message" role="status">{{ done ? completion[mode] : '' }}</p>
      <template v-if="!done && mode === 'verify-email'">
        <p class="description" :role="errorText ? 'alert' : 'status'">{{ busy ? '正在验证…' : errorText }}</p>
        <button v-if="retryVerification" type="button" class="verification-retry" @click="flow.verifyEmail">重新核对</button>
      </template>
      <div v-else-if="!done && mode === 'reset-password' && !linkReady">
        <p v-if="busy" class="description" role="status">正在核验重置链接…</p>
        <p v-else class="description" role="alert">{{ errorText }}</p>
        <div v-if="!busy" class="recovery-options">
          <RouterLink v-if="confirmUncertain" :to="enterLogin" class="action-primary">试用新密码登录</RouterLink>
          <button v-if="token" type="button" class="action-secondary" @click="flow.checkResetLink">重新核对链接</button>
          <RouterLink to="/forgot-password" :class="token || confirmUncertain ? 'quiet-action' : 'action-primary'">重新申请重置邮件</RouterLink>
        </div>
      </div>
      <template v-else-if="!done">
        <p id="account-action-hint" class="description">{{ mode === 'forgot-password' ?
          '通过找回邮箱收取一次性重置链接。' : '新密码至少 8 个字符。' }}</p>
        <form ref="actionForm" method="post" :action="mode === 'forgot-password' ? '/api/auth/password-reset/request' : '/api/auth/password-reset/confirm'"
          aria-labelledby="account-action-title" :aria-busy="busy" @submit.prevent="submit" @input="flow.clearError">
          <template v-if="mode === 'forgot-password'">
            <label for="recovery-email">已验证的找回邮箱</label>
            <input id="recovery-email" name="email" v-model="form.email" type="email" autocomplete="email" autocorrect="off"
              autocapitalize="none" :spellcheck="false" enterkeyhint="send" maxlength="254" :disabled="busy" required />
          </template>
          <template v-else>
            <label for="new-password">新密码</label>
            <input id="new-password" name="password" v-model="form.password" type="password" autocomplete="new-password"
              :aria-invalid="invalidField === 'password'" :aria-describedby="invalidField === 'password' ? 'account-action-error account-action-hint' : 'account-action-hint'"
              enterkeyhint="next" required minlength="8" maxlength="72" :disabled="busy" />
            <label for="confirm-password">再次输入新密码</label>
            <input id="confirm-password" name="confirm" v-model="form.confirm" type="password" autocomplete="new-password"
              :aria-invalid="invalidField === 'confirm'" :aria-describedby="invalidField === 'confirm' ? 'account-action-error' : undefined"
              enterkeyhint="done" required minlength="8" maxlength="72" :disabled="busy" />
          </template>
          <p v-if="errorText" id="account-action-error" class="error" role="alert">{{ errorText }}</p>
          <button type="submit" :disabled="busy">
            {{ mode === 'forgot-password' ? (busy ? '正在提交…' : '发送重置链接') : (busy ? '正在更新…' : '更新密码') }}
          </button>
        </form>
      </template>
      <template v-if="done && mode === 'forgot-password'">
        <p class="description">没收到可先查看垃圾邮件。</p>
        <p v-if="errorText" class="error" role="alert">{{ errorText }}</p>
        <div class="recovery-options repeat-actions">
          <button type="button" class="action-secondary" :disabled="busy" @click="flow.resend">{{ busy ? '正在提交…' : '重新发送' }}</button>
          <button type="button" class="quiet-action" :disabled="busy" @click="editEmail">更换邮箱</button>
        </div>
      </template>
      <RouterLink v-if="mode === 'verify-email'" to="/account#security" class="return-link">返回邮箱设置 →</RouterLink>
      <RouterLink v-else-if="mode === 'reset-password' && done" :to="enterLogin" class="action-primary">使用新密码登录</RouterLink>
      <RouterLink v-else-if="!confirmUncertain" :to="enterLogin" class="return-link">返回登录 →</RouterLink>
    </section>
  </main>
</template>

<style scoped>
.action-page { min-height: 100svh; background: radial-gradient(circle at 65% 8%, #eaf1fb, transparent 42%), #f7f8fa; padding: 28px; }
.brand { color: #20252e; text-decoration: none; font-size: 18px; font-weight: 700; letter-spacing: -.04em; }
.action-card { max-width: 480px; margin: max(9vh, 50px) auto 0; padding: clamp(28px, 6vw, 48px); background: #fff; border: 1px solid #e6e9ee; border-radius: 28px; box-shadow: 0 28px 80px #243f6810; }
h1 { margin: 10px 0 14px; font-size: clamp(32px, 5vw, 44px); letter-spacing: -.06em; color: #1d1d1f; }
.description { color: #6d7480; line-height: 1.7; }
.completion-message:empty { margin: 0; }
form { display: grid; gap: 11px; margin-top: 30px; }
label { color: #434b57; font-size: 13px; font-weight: 600; }
input { box-sizing: border-box; min-inline-size: 0; min-height: 49px; padding: 0 15px; border: 1px solid #8391a5; border-radius: 12px; font: inherit; font-size: max(1rem, 1em); background: #fafbfc; }
input:focus-visible { border-color: #3675cd; box-shadow: 0 0 0 3px #3675cd22; }
input[aria-invalid="true"] { border-color: #a83b42; }
button, .action-primary { min-height: 49px; margin-top: 12px; border: 0; border-radius: 12px; background: #1967d2; color: #fff; font: inherit; font-weight: 600; cursor: pointer; }
button:disabled { opacity: .55; cursor: wait; }
.action-primary { box-sizing: border-box; display: grid; place-items: center; padding: .65rem .9rem; text-decoration: none; }
.action-secondary { padding-inline: .9rem; background: #eaf1fb; color: #24558e; }
.recovery-options { display: grid; gap: .5rem; }
.repeat-actions { grid-template-columns: 1fr 1fr; }
.quiet-action { display: grid; place-items: center; margin: 0; min-height: 48px; background: transparent; color: #3565ae; text-decoration: underline; text-underline-offset: .2em; }
.recovery-options > *, .action-card > .action-primary { margin-block-start: .5rem; }
button:focus-visible, a:focus-visible { outline: 2px solid #235ba6; outline-offset: 2px; }
.verification-retry { width: 100%; margin-top: .5rem; }
.error { color: #a83b42; margin: 2px 0; }
.return-link { display: inline-block; margin-top: 28px; color: #3565ae; text-decoration: none; font-size: 14px; }
</style>
