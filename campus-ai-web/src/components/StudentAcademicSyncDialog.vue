<script setup>
import { nextTick, onBeforeUnmount, ref, useId, watch } from 'vue'
import { syncStudentAcademicRecords } from '@/api/academicRecords'

const props = defineProps({
  open: Boolean,
  defaultUsername: { type: String, default: '' },
})
const emit = defineEmits(['close', 'synced'])

const dialogRef = ref(null)
const usernameInput = ref(null)
const titleId = useId()
const username = ref('')
const password = ref('')
const showPassword = ref(false)
const busy = ref(false)
const error = ref('')
let controller = null

watch(
  () => props.open,
  async (opened) => {
    const dialog = dialogRef.value
    if (!dialog) return
    if (opened) {
      error.value = ''
      password.value = ''
      showPassword.value = false
      if (!username.value && props.defaultUsername) {
        username.value = props.defaultUsername
      }
      if (!dialog.open) dialog.showModal()
      await nextTick()
      usernameInput.value?.focus()
    } else {
      controller?.abort()
      controller = null
      password.value = ''
      if (dialog.open) dialog.close()
    }
  },
)

function requestClose() {
  if (busy.value) return
  password.value = ''
  error.value = ''
  emit('close')
}

function onBackdropClick(event) {
  if (event.target === dialogRef.value) requestClose()
}

async function submit() {
  if (busy.value) return
  const user = username.value.trim()
  const pass = password.value
  if (!user || !pass) {
    error.value = '请输入教务学号和密码'
    return
  }
  controller?.abort()
  controller = new AbortController()
  busy.value = true
  error.value = ''
  try {
    const { data } = await syncStudentAcademicRecords(user, pass, controller.signal)
    password.value = ''
    emit('synced', data)
    emit('close')
  } catch (err) {
    if (controller?.signal.aborted) return
    error.value =
      err.response?.data?.message ||
      err.message ||
      '教务系统暂时连接失败，请核对账号密码后重试'
  } finally {
    busy.value = false
  }
}

onBeforeUnmount(() => {
  controller?.abort()
  password.value = ''
})
</script>

<template>
  <dialog
    ref="dialogRef"
    class="apple-sync-dialog"
    :aria-labelledby="titleId"
    @cancel.prevent="requestClose"
    @click="onBackdropClick"
  >
    <div class="apple-sync-sheet">
      <header class="apple-sync-head">
        <div>
          <h2 :id="titleId">一次同步全部教务数据</h2>
          <p>登录一次教务，自动同步课表、考试安排、历年成绩、培养方案与全校空教室</p>
        </div>
        <button
          type="button"
          class="apple-sync-close"
          aria-label="关闭同步窗口"
          :disabled="busy"
          @click="requestClose"
        >
          <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
            <path d="M4 4l8 8M12 4l-8 8" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
          </svg>
        </button>
      </header>

      <form class="apple-sync-form" @submit.prevent="submit">
        <label class="apple-field">
          <span>教务学号</span>
          <input
            ref="usernameInput"
            v-model="username"
            type="text"
            inputmode="numeric"
            autocomplete="username"
            placeholder="请输入学号"
            maxlength="40"
            :disabled="busy"
            required
          />
        </label>

        <label class="apple-field">
          <span>教务密码</span>
          <div class="apple-password-wrap">
            <input
              v-model="password"
              :type="showPassword ? 'text' : 'password'"
              autocomplete="current-password"
              placeholder="请输入教务登录密码"
              maxlength="128"
              :disabled="busy"
              required
            />
            <button
              type="button"
              class="apple-password-toggle"
              :disabled="busy"
              @click="showPassword = !showPassword"
            >
              {{ showPassword ? '隐藏' : '显示' }}
            </button>
          </div>
        </label>

        <p v-if="error" class="apple-sync-error" role="alert">{{ error }}</p>

        <p class="apple-sync-privacy">
          一次同步后，课表、考勤、考试、成绩与空教室页面均可直接查看，无需重复登录；密码仅用于本次直连，不会被保存。
        </p>

        <div class="apple-sync-actions">
          <button type="button" class="apple-btn-secondary" :disabled="busy" @click="requestClose">
            取消
          </button>
          <button type="submit" class="apple-btn-primary" :disabled="busy">
            {{ busy ? '正在连接教务…' : '立即同步' }}
          </button>
        </div>
      </form>
    </div>
  </dialog>
</template>

<style scoped>
.apple-sync-dialog {
  padding: 0;
  border: 0;
  background: transparent;
  max-width: min(420px, calc(100vw - 32px));
  width: 100%;
  margin: auto;
  overflow: visible;
}
.apple-sync-dialog::backdrop {
  background: rgba(15, 23, 42, 0.32);
  backdrop-filter: blur(8px);
  -webkit-backdrop-filter: blur(8px);
}
.apple-sync-sheet {
  background: #ffffff;
  color: #1d1d1f;
  border-radius: 22px;
  padding: 24px;
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.18), 0 0 0 1px rgba(0, 0, 0, 0.06);
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Text", "PingFang SC", "Helvetica Neue", sans-serif;
}
.apple-sync-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 20px;
}
.apple-sync-head h2 {
  margin: 0;
  font-size: 20px;
  font-weight: 650;
  letter-spacing: -0.02em;
  color: #1d1d1f;
}
.apple-sync-head p {
  margin: 4px 0 0;
  font-size: 13px;
  line-height: 1.5;
  color: #6e6e73;
}
.apple-sync-close {
  width: 32px;
  height: 32px;
  flex: none;
  border-radius: 999px;
  border: 0;
  background: #f2f2f7;
  color: #6e6e73;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}
.apple-sync-close:hover:not(:disabled) {
  background: #e5e5ea;
  color: #1d1d1f;
}
.apple-sync-form {
  display: grid;
  gap: 14px;
}
.apple-field {
  display: grid;
  gap: 6px;
}
.apple-field span {
  font-size: 13px;
  font-weight: 550;
  color: #3a3a3c;
}
.apple-field input {
  width: 100%;
  box-sizing: border-box;
  height: 44px;
  padding: 0 14px;
  border-radius: 12px;
  border: 1px solid rgba(0, 0, 0, 0.12);
  background: #f5f5f7;
  color: #1d1d1f;
  font: inherit;
  font-size: 15px;
  transition: border-color 160ms ease, background-color 160ms ease, box-shadow 160ms ease;
}
.apple-field input:focus {
  outline: none;
  background: #ffffff;
  border-color: #3075c3;
  box-shadow: 0 0 0 3px rgba(48, 117, 195, 0.16);
}
.apple-password-wrap {
  position: relative;
  display: flex;
  align-items: center;
}
.apple-password-wrap input {
  padding-right: 60px;
}
.apple-password-toggle {
  position: absolute;
  right: 8px;
  height: 32px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #3075c3;
  font: inherit;
  font-size: 13px;
  font-weight: 550;
  cursor: pointer;
}
.apple-sync-error {
  margin: 0;
  padding: 10px 12px;
  border-radius: 12px;
  background: #fff2f2;
  color: #d70015;
  font-size: 13px;
  line-height: 1.45;
}
.apple-sync-privacy {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: #86868b;
}
.apple-sync-actions {
  display: grid;
  grid-template-columns: 1fr 1.35fr;
  gap: 10px;
  margin-top: 6px;
}
.apple-btn-primary,
.apple-btn-secondary {
  height: 44px;
  border-radius: 12px;
  border: 0;
  font: inherit;
  font-size: 15px;
  font-weight: 600;
  cursor: pointer;
  transition: transform 120ms ease, opacity 140ms ease, background-color 140ms ease;
}
.apple-btn-secondary {
  background: #f2f2f7;
  color: #1d1d1f;
}
.apple-btn-secondary:hover:not(:disabled) {
  background: #e5e5ea;
}
.apple-btn-primary {
  background: #3075c3;
  color: #ffffff;
}
.apple-btn-primary:hover:not(:disabled) {
  background: #2763a8;
}
.apple-btn-primary:disabled,
.apple-btn-secondary:disabled {
  opacity: 0.55;
  cursor: default;
}
</style>
