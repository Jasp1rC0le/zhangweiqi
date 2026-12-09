<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { saveAccountNickname, changeAccountPassword } from '@/api/accountSettings'
import { createAccountCredentials } from '@/utils/accountCredentials'

const props = defineProps({ owner: { type: String, required: true }, nickname: { type: String, default: '' }, blocked: Boolean, otherDirty: Boolean })
const emit = defineEmits(['nickname-saved', 'password-changed'])
const state = reactive({ nickname: '', savedNickname: '', currentPassword: '', password: '', confirm: '', nicknameBusy: false, passwordBusy: false,
  nicknameError: '', nicknameStatus: '', passwordError: '', passwordErrorField: '' })
const model = createAccountCredentials({ owner: () => props.owner, state, blocked: () => props.blocked, otherDirty: () => props.otherDirty,
  saveNickname: saveAccountNickname, changePassword: changeAccountPassword, nicknameSaved: value => emit('nickname-saved', value), passwordChanged: owner => emit('password-changed', owner) })
const passwordFields = [
  { key: 'currentPassword', id: 'change-current-password', label: '当前密码', autocomplete: 'current-password' },
  { key: 'password', id: 'change-new-password', label: '新密码', autocomplete: 'new-password' },
  { key: 'confirm', id: 'change-confirm-password', label: '确认新密码', autocomplete: 'new-password' },
]
const passwordForm = ref()
const revealed = ref('')
const busy = computed(() => state.nicknameBusy || state.passwordBusy)
const pendingEdits = computed(() => props.otherDirty || state.nickname !== state.savedNickname)

function handlePasswordDisclosure(event) {
  if (!event.currentTarget.open) revealed.value = ''
}
function descriptions(field) {
  const hints = []
  if (field.key === 'password') hints.push('password-minimum')
  if (state.passwordErrorField === field.key) hints.push(field.id + '-error')
  return hints.join(' ') || undefined
}
async function savePassword() {
  const principal = props.owner
  revealed.value = ''
  await model.updatePassword()
  await nextTick()
  if (props.owner === principal && state.passwordErrorField) {
    passwordForm.value?.elements.namedItem(state.passwordErrorField)?.focus()
  }
}

watch(() => props.owner, () => {
  revealed.value = ''
  model.reset(props.nickname)
}, { immediate: true, flush: 'sync' })
watch(() => props.nickname, value => model.syncNickname(value), { flush: 'sync' })
onBeforeUnmount(() => model.dispose())
defineExpose({ busy, dirty: computed(() => model.dirty()) })
</script>

<template>
  <section v-if="owner" class="account-card account-credentials" aria-labelledby="account-credentials-title">
    <h2 id="account-credentials-title" class="sr-only">昵称与密码</h2>
    <form class="nickname-form" :aria-busy="state.nicknameBusy" @submit.prevent="model.save">
      <label for="account-nickname">昵称<input id="account-nickname" v-model="state.nickname" type="text" maxlength="50" autocomplete="nickname" required :disabled="blocked || busy" @input="state.nicknameError = ''; state.nicknameStatus = ''" /></label>
      <button type="submit" :disabled="blocked || busy || state.nickname === state.savedNickname">{{ state.nicknameBusy ? '保存中…' : '保存昵称' }}</button>
      <p v-if="state.nicknameError" class="form-error credentials-error" role="alert">{{ state.nicknameError }}</p><p v-else-if="state.nicknameStatus" class="credentials-status" role="status">{{ state.nicknameStatus }}</p>
    </form>
    <details id="password-security" class="account-setting password-setting" @toggle="handlePasswordDisclosure">
      <summary>
        <span class="setting-label">修改密码</span>
        <span class="setting-chevron" aria-hidden="true"></span>
      </summary>
      <form ref="passwordForm" class="account-form credentials-password" :aria-busy="state.passwordBusy"
        novalidate @submit.prevent="savePassword" @input="model.clearPasswordError">
        <div v-for="field in passwordFields" :key="field.key" class="password-field">
          <div class="password-field-label">
            <label :for="field.id">{{ field.label }}</label>
            <span v-if="field.key === 'password'" id="password-minimum" class="credentials-hint">至少 8 个字符</span>
          </div>
          <div class="password-control">
            <input :id="field.id" v-model="state[field.key]" :name="field.key"
              :type="revealed === field.key ? 'text' : 'password'" :autocomplete="field.autocomplete"
              :minlength="field.autocomplete === 'new-password' ? 8 : undefined" maxlength="72"
              :aria-invalid="state.passwordErrorField === field.key || undefined"
              :aria-describedby="descriptions(field)" autocapitalize="off" :spellcheck="false"
              required :disabled="blocked || busy" />
            <button type="button" class="secondary password-visibility" :aria-controls="field.id"
              :aria-label="(revealed === field.key ? '隐藏' : '显示') + field.label"
              :disabled="blocked || busy" @click="revealed = revealed === field.key ? '' : field.key">
              {{ revealed === field.key ? '隐藏' : '显示' }}
            </button>
          </div>
          <p v-if="state.passwordErrorField === field.key" :id="field.id + '-error'" class="form-error credentials-error" role="alert">
            {{ state.passwordError }}
          </p>
        </div>
        <p v-if="pendingEdits" class="credentials-hint" role="status">请先保存其他修改。</p>
        <p v-else-if="state.passwordError && !state.passwordErrorField" class="form-error credentials-error" role="alert">{{ state.passwordError }}</p>
        <div class="credentials-actions">
          <button type="submit" class="password-submit" :disabled="blocked || busy || pendingEdits">
            {{ state.passwordBusy ? '保存中…' : '保存密码' }}
          </button>
          <RouterLink to="/forgot-password" class="credential-help">忘记密码？</RouterLink>
        </div>
        <p class="credentials-hint">保存后需重新登录，已有日历订阅链接会失效。</p>
      </form>
    </details>
  </section>
</template>

<style scoped>
.sr-only{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap;border:0}
.account-credentials { padding: 22px 0; }
.nickname-form { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: end; gap: 10px 14px; }
.nickname-form label { display: grid; gap: 8px; min-width: 0; color: #29323c; font-size: 14px; }
.account-credentials input {
  box-sizing: border-box;
  min-width: 0;
  width: 100%;
  min-height: 46px;
  padding: 10px 12px;
  border: 1px solid #dbe3ec;
  border-radius: 10px;
  background: #f7f9fc;
  color: #29323c;
  font: inherit;
  font-size: 16px;
}
.nickname-form > p { grid-column: 1 / -1; margin: 0; }
.password-setting { margin: 0; }
.password-setting > summary {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 52px;
  list-style: none;
  cursor: pointer;
}
.password-setting > summary::-webkit-details-marker { display: none; }
.password-setting .setting-label { font-size: 14px; font-weight: 580; }
.password-setting .setting-chevron {
  width: 7px;
  height: 7px;
  flex: none;
  margin: 0 4px 0 auto;
  border-top: 1.5px solid #61748b;
  border-right: 1.5px solid #61748b;
  transform: rotate(45deg);
  transition: transform 180ms ease;
}
.password-setting[open] .setting-chevron { transform: rotate(135deg); }
.credentials-password { display: grid; gap: 14px; max-width: 416px; padding: 6px 0 16px; }
.password-field { display: grid; gap: 6px; min-width: 0; }
.password-field-label { display: flex; align-items: baseline; flex-wrap: wrap; gap: 2px 8px; }
.password-field-label label { color: #29323c; font-size: 14px; font-weight: 550; }
.password-control { position: relative; }
.password-control input { padding-inline-end: 64px; }
:global(html:root body #app .workspace .account-page--profile .password-control input[aria-invalid="true"]) { border-color: #a43434; }
.password-field .password-visibility {
  position: absolute;
  inset-block: 1px;
  inset-inline-end: 1px;
  display: grid;
  place-items: center;
  min-width: 54px;
  min-height: 44px;
  margin: 0;
  padding: 0 10px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: #22528d;
  box-shadow: none;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}
:global(html:root body .calm-workspace .account-credentials .password-control .password-visibility.secondary) {
  background: transparent;
  color: #22528d;
}
:global(html:root body .calm-workspace .account-credentials .password-control .password-visibility.secondary:hover:not(:disabled)) {
  background: #e9f0fa;
}
.credentials-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 14px; }
.credentials-actions .password-submit {
  min-height: 44px;
  padding: 9px 16px;
  border: 0;
  border-radius: 10px;
  background: #2557a3;
  color: #fff;
  font: inherit;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}
.credentials-actions .password-submit:not(:disabled):hover { background: #204a8b; }
:global(html:root body .calm-workspace .account-credentials .credentials-actions .password-submit) { min-height: 44px; }
.credentials-actions .password-submit:disabled, .password-field .password-visibility:disabled {
  opacity: .55;
  cursor: not-allowed;
}
.credentials-error { color: #a43434; font-size: 13px; line-height: 1.55; }
.credentials-status, .credentials-hint { color: #516278; font-size: 13px; line-height: 1.55; }
.credentials-password .credentials-error, .credentials-password .credentials-hint { margin: 0; }
.credential-help { display: inline-flex; align-items: center; min-height: 44px; color: #22528d; font-size: 13px; text-underline-offset: 3px; }
.account-credentials :is(input, button, a, summary):focus-visible { outline: 2px solid #2264c0; outline-offset: 2px; }
.account-credentials a:hover { text-decoration: underline; }
@media (prefers-reduced-motion: reduce) { .password-setting .setting-chevron { transition: none; } }
@media (max-width: 520px) {
  .nickname-form { gap: 10px; }
  .nickname-form button { padding: 10px 12px; }
}
</style>

