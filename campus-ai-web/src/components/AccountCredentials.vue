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
    <details id="nickname-settings" class="account-setting nickname-setting">
      <summary>
        <span class="setting-label">昵称</span>
        <span class="setting-value">{{ state.savedNickname || '未设置' }}</span>
        <span class="setting-chevron" aria-hidden="true"></span>
      </summary>
      <form class="nickname-form" :aria-busy="state.nicknameBusy" @submit.prevent="model.save">
        <label for="account-nickname">新昵称<input id="account-nickname" v-model="state.nickname" type="text" maxlength="50" autocomplete="nickname" required :disabled="blocked || busy" @input="state.nicknameError = ''; state.nicknameStatus = ''" /></label>
        <button type="submit" :disabled="blocked || busy || state.nickname === state.savedNickname">{{ state.nicknameBusy ? '保存中…' : '保存' }}</button>
        <p v-if="state.nicknameError" class="form-error credentials-error" role="alert">{{ state.nicknameError }}</p>
        <p v-else-if="state.nicknameStatus" class="credentials-status" role="status">{{ state.nicknameStatus }}</p>
      </form>
    </details>
    <details id="password-security" class="account-setting password-setting" @toggle="handlePasswordDisclosure">
      <summary>
        <span class="setting-label">登录密码</span>
        <span class="setting-value">修改</span>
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
.account-credentials { padding: 0; }
.nickname-setting { border-bottom: 1px solid rgba(0, 0, 0, 0.06); }
.nickname-setting > summary,
.password-setting > summary {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 52px;
  list-style: none;
  cursor: pointer;
}
.nickname-setting > summary::-webkit-details-marker,
.password-setting > summary::-webkit-details-marker { display: none; }
.setting-label { flex: none; font-size: 14.5px; font-weight: 500; color: #1d1d1f; }
.setting-value { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; margin-left: auto; color: #6e6e73; font-size: 13.5px; }
.setting-chevron {
  width: 6px;
  height: 6px;
  flex: none;
  margin-right: 2px;
  border-top: 1.5px solid #c7c7cc;
  border-right: 1.5px solid #c7c7cc;
  transform: rotate(45deg);
  transition: transform 160ms ease;
}
.nickname-setting[open] .setting-chevron,
.password-setting[open] .setting-chevron { transform: rotate(135deg); }
.nickname-form { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: end; gap: 10px 12px; max-width: 440px; padding: 4px 0 16px; }
.nickname-form label { display: grid; gap: 6px; min-width: 0; color: #6e6e73; font-size: 13px; }
.nickname-form button {
  min-height: 42px;
  padding: 0 16px;
  border: 0;
  border-radius: 10px;
  background: #3075c3;
  color: #ffffff;
  font: inherit;
  font-size: 14px;
  font-weight: 580;
  cursor: pointer;
}
.nickname-form button:hover:not(:disabled) { background: #2763a8; }
.nickname-form button:disabled { opacity: 0.45; cursor: not-allowed; }
.account-credentials input {
  box-sizing: border-box;
  min-width: 0;
  width: 100%;
  min-height: 42px;
  padding: 9px 12px;
  border: 1px solid rgba(0, 0, 0, 0.11);
  border-radius: 10px;
  background: #f5f5f7;
  color: #1d1d1f;
  font: inherit;
  font-size: 15px;
}
.account-credentials input:focus {
  outline: none;
  background: #ffffff;
  border-color: #3075c3;
  box-shadow: 0 0 0 3px rgba(48, 117, 195, 0.14);
}
.nickname-form > p { grid-column: 1 / -1; margin: 0; }
.credentials-password { display: grid; gap: 14px; max-width: 420px; padding: 4px 0 16px; }
.password-field { display: grid; gap: 6px; min-width: 0; }
.password-field-label { display: flex; align-items: baseline; flex-wrap: wrap; gap: 2px 8px; }
.password-field-label label { color: #3a3a3c; font-size: 13px; font-weight: 550; }
.password-control { position: relative; }
.password-control input { padding-inline-end: 60px; }
:global(html:root body #app .workspace .account-page--profile .password-control input[aria-invalid="true"]) { border-color: #d70015; }
.password-field .password-visibility {
  position: absolute;
  inset-block: 1px;
  inset-inline-end: 1px;
  display: grid;
  place-items: center;
  min-width: 52px;
  min-height: 40px;
  margin: 0;
  padding: 0 10px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: #3075c3;
  box-shadow: none;
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}
.credentials-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 14px; }
.credentials-actions .password-submit {
  min-height: 42px;
  padding: 0 18px;
  border: 0;
  border-radius: 10px;
  background: #3075c3;
  color: #ffffff;
  font: inherit;
  font-size: 14px;
  font-weight: 580;
  cursor: pointer;
}
.credentials-actions .password-submit:not(:disabled):hover { background: #2763a8; }
.credentials-actions .password-submit:disabled, .password-field .password-visibility:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.credentials-error { color: #d70015; font-size: 13px; line-height: 1.5; }
.credentials-status, .credentials-hint { color: #6e6e73; font-size: 12.5px; line-height: 1.5; }
.credentials-password .credentials-error, .credentials-password .credentials-hint { margin: 0; }
.credential-help { display: inline-flex; align-items: center; min-height: 42px; color: #3075c3; font-size: 13px; text-decoration: none; }
.credential-help:hover { text-decoration: underline; text-underline-offset: 3px; }
.account-credentials :is(input, button, a, summary):focus-visible { outline: 2px solid #3075c3; outline-offset: 2px; }
@media (prefers-reduced-motion: reduce) { .setting-chevron { transition: none; } }
</style>
