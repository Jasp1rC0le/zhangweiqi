<script setup>
import { computed,nextTick,onBeforeUnmount,onMounted, reactive, ref,watch } from 'vue'
import { isNavigationFailure,useRoute,useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import http,{userSessionGeneration} from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import AccountIdentityPanel from '@/components/AccountIdentityPanel.vue'
import AccountCredentials from '@/components/AccountCredentials.vue'
import UsernameSettings from '@/components/UsernameSettings.vue'
import TeachingIdentityPanel from '@/components/TeachingIdentityPanel.vue'
import TeachingSelectionPanel from '@/components/TeachingSelectionPanel.vue'
import ClassReminderPanel from '@/components/ClassReminderPanel.vue'
import { wasRouteFailureHandled } from '@/utils/routeRecovery'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'
import {focusWorkflowElement} from '@/utils/teachingWorkflows'
import { useScopedConfirmation } from '@/utils/useScopedConfirmation'
import { createAccountLifecycle } from '@/utils/accountLifecycle'
import { createLatestRequest } from '@/utils/latestRequest'
import { checkInSessionReturn } from '@/utils/checkInLink'
import { themeMode, setThemeMode } from '@/utils/themeMode'

const router = useRouter()
const route=useRoute(),accountRoot=ref(),credentialsPanel=ref(),accountIdentityPanel=ref(),studentIdentityPanel=ref(),usernamePanel=ref()
let focusDisposed=false
const auth = useAuthStore()
const owner = computed(() => auth.user ? `${auth.user.id}:${auth.user.schoolId}:${userSessionGeneration.value}` : '')
const lifecycle = createAccountLifecycle(() => owner.value)
const { confirm, confirming } = useScopedConfirmation(lifecycle.key, () => !focusDisposed)
const verifiedEmail = ref('')
const pendingVerification = ref(null)
const emailPanel = ref(null)
let emailExpiryTimer
const busy = ref(false)
const deleteBusy = ref(false)
const exportBusy = ref(false), emailLoading = ref(true), emailError = ref('')
const emailSendNotice = ref(''), emailSubmitError = ref(''), deletionError = ref('')
const accountDeleted = ref(false)
const sessions = ref([]), sessionsLoading = ref(false), revokeBusy = ref(false), sessionsError = ref(''), sessionsStatus = ref('')
const externalAccountBusy = computed(() => busy.value || deleteBusy.value || revokeBusy.value || exportBusy.value || confirming.value || Boolean(accountIdentityPanel.value?.busy)||Boolean(studentIdentityPanel.value?.busy)||Boolean(usernamePanel.value?.busy))
const accountBusy = computed(() => externalAccountBusy.value || Boolean(credentialsPanel.value?.busy))
const sessionsBusy = computed(() => sessionsLoading.value || accountBusy.value)
const checkInReturn = computed(() => route.hash === '#sessions' ? checkInSessionReturn(route.query) : null)
const sessionDate = value => new Date(value).toLocaleString('zh-CN', { hour12: false })
const sessionsReader = createLatestRequest({
  load: options => http.get('/api/account/sessions', options),
  onStart: () => { sessionsLoading.value = true; sessionsError.value = '' },
  onSuccess: ({ data }) => { sessions.value = data },
  onError: () => { sessionsError.value = '最新登录记录未能读取，下方仅保留上次结果。请重试刷新记录' },
  onFinish: () => { sessionsLoading.value = false },
})
function loadSessions() { if (owner.value && !focusDisposed && !accountBusy.value) return sessionsReader.run() }
async function revokeOthers() {
  if (sessionsBusy.value || sessionsError.value || !sessions.value.some(session => !session.current)) return
  const ticket = lifecycle.capture()
  if (!ticket.current() || !(await confirm('其他登录会话会立即失效，当前页面保持登录。继续？', { title: '退出其他会话', confirmText: '退出其他会话', cancelText: '取消' })) || !ticket.current()) return
  revokeBusy.value = true; sessionsError.value = ''; sessionsStatus.value = ''
  try {
    const { data } = await http.post('/api/account/sessions/revoke-others', undefined, { signal: ticket.signal })
    if (!ticket.current()) return
    sessions.value = sessions.value.filter(session => session.current)
    sessionsStatus.value = `已退出 ${data.revoked} 个其他会话，当前会话保持登录`
    await sessionsReader.run()
  } catch { if (ticket.current()) sessionsError.value = '未能确认退出成功，请先刷新记录核对，再决定是否重试' }
  finally { if (ticket.current()) revokeBusy.value = false }
}
const emailForm = reactive({ email: '', password: '' })
const emailPasswordPrompted = ref(false)
const emailRequiresPassword = computed(() => Boolean(verifiedEmail.value) || auth.user?.role === 'ADMIN' || emailPasswordPrompted.value)
const requestedEmail = computed(() => pendingVerification.value?.email || '')
const emailExpired = computed(() => pendingVerification.value?.expiresInSeconds === 0)
const emailSummary = computed(() => {
  if (emailError.value) return '待核对'
  if (requestedEmail.value) return emailExpired.value ? '已过期' : '待确认'
  if (verifiedEmail.value) return '已绑定'
  return emailLoading.value ? '读取中' : '未绑定'
})
const emailMessage = computed(() => {
  if (emailSendNotice.value) return emailSendNotice.value
  if (emailError.value) return ''
  if (emailExpired.value) return '验证链接已过期，请重新发送。'
  if (requestedEmail.value) return `请在 ${requestedEmail.value} 打开验证链接。`
  if (verifiedEmail.value) return `已绑定 ${verifiedEmail.value}`
  return emailLoading.value ? '' : '打开邮件链接完成绑定。'
})
const emailDirty = computed(() => {
  const email = emailForm.email.trim().toLowerCase()
  return Boolean(email && email !== requestedEmail.value && email !== verifiedEmail.value)
})
const deletion = reactive({ password: '' })
useUnsavedChanges(
  () => !accountDeleted.value && (Boolean(emailDirty.value || deletion.password) || Boolean(credentialsPanel.value?.dirty)||Boolean(studentIdentityPanel.value?.dirty)||Boolean(usernamePanel.value?.dirty)),
  () => !accountDeleted.value && accountBusy.value,
)

function applyNickname(result) {
  if (!focusDisposed && result.owner === owner.value && auth.user) auth.user.nickname = result.nickname
}
function applyUsername(username) {
  if (!focusDisposed && auth.user) auth.user.username = username
}
async function finishPasswordChange(principal) {
  if (focusDisposed || principal !== owner.value) return
  auth.clearLocalSession()
  ElMessage.success('密码已更新，请重新登录')
  // Let the expired view unmount its form guards before leaving the route.
  await nextTick()
  try {
    const navigation = await router.replace('/login?reauth=1')
    if (isNavigationFailure(navigation) && router.currentRoute.value.meta.requiresAuth) {
      window.location.replace('/login?reauth=1')
    }
  }
  catch (error) { if (!wasRouteFailureHandled(error)) ElMessage.error('密码已更新，请返回登录页重新登录') }
}

function setPendingVerification(pending) {
  clearTimeout(emailExpiryTimer)
  pendingVerification.value = pending?.email && Number.isInteger(pending.expiresInSeconds) ? pending : null
  if (pendingVerification.value?.expiresInSeconds > 0) {
    emailExpiryTimer = setTimeout(() => {
      pendingVerification.value = { ...pendingVerification.value, expiresInSeconds: 0 }
    }, pending.expiresInSeconds * 1000)
  }
}

const emailReader = createLatestRequest({
  load: options => http.get('/api/account/email', options),
  onStart: () => { emailLoading.value = true; emailError.value = '' },
  onSuccess: ({ data }) => {
    const previous = requestedEmail.value
    verifiedEmail.value = data.email || ''
    setPendingVerification(data.pending)
    if (requestedEmail.value && (!emailForm.email || emailForm.email === previous)) {
      emailForm.email = requestedEmail.value
    }
    emailSendNotice.value = ''
  },
  onError: () => { emailError.value = '暂时无法读取邮箱状态，请重试' },
  onFinish: () => { emailLoading.value = false },
})
function loadEmail() {
  if (owner.value && !focusDisposed && !accountBusy.value && !emailLoading.value) return emailReader.run()
}

function refreshEmailOnReturn() {
  if (document.visibilityState === 'visible' && (emailPanel.value?.open || requestedEmail.value)) void loadEmail()
}

async function requestVerification() {
  if (accountBusy.value) return
  const ticket = lifecycle.capture()
  if (!ticket.current()) return
  if (!emailForm.email.trim()) return ElMessage.warning('请填写邮箱')
  if (emailRequiresPassword.value && !emailForm.password) {
    emailSubmitError.value = '请先输入当前密码确认身份'
    return
  }
  const recipient = emailForm.email.trim().toLowerCase()
  const payload = emailRequiresPassword.value ? { email: recipient, password: emailForm.password } : { email: recipient }
  emailReader.cancel()
  busy.value = true; emailSendNotice.value = ''; emailSubmitError.value = ''
  try {
    await http.post('/api/account/email/verification', payload, { signal: ticket.signal })
    if (!ticket.current()) return
    emailForm.email = recipient
    emailForm.password = ''
    emailPasswordPrompted.value = false
    emailSendNotice.value = `已向 ${recipient} 提交发信请求。请在 30 分钟内打开验证链接。`
    await emailReader.run()
  } catch (error) {
    if (!ticket.current()) return
    const message = error.response?.data?.message || '暂未确认发送结果，请先核对邮箱。'
    if (error.response?.status === 400 && message.includes('当前密码')) emailPasswordPrompted.value = true
    emailSubmitError.value = message
    if (!error.response) await emailReader.run()
  } finally { if (ticket.current()) busy.value = false }
}

async function exportData() {
  if (exportBusy.value || accountBusy.value) return
  const ticket = lifecycle.capture()
  if (!ticket.current()) return
  exportBusy.value = true
  try {
    const response = await http.get('/api/account/export', { responseType: 'blob', signal: ticket.signal })
    if (!ticket.current()) return
    const url = URL.createObjectURL(response.data)
    const link = document.createElement('a')
    link.href = url
    link.download = 'campus-ai-account-data.json'
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 60000)
  } catch { if (ticket.current()) ElMessage.error('导出失败，请稍后重试') }
  finally { if (ticket.current()) exportBusy.value = false }
}

async function deleteAccount() {
  if (accountBusy.value) return
  if (!deletion.password) return ElMessage.warning('请输入当前密码')
  const ticket = lifecycle.capture(), password = deletion.password
  if (!ticket.current() || !(await confirm('删除后聊天记录、反馈和提交资料无法恢复。确认永久删除？',
    { title: '再次确认', confirmText: '永久删除', cancelText: '取消', type: 'warning' })) || !ticket.current()) return
  if (password !== deletion.password) { deletionError.value = '确认期间密码输入发生变化，请重新确认；未提交删除'; return }
  deleteBusy.value = true; deletionError.value = ''
  try {
    await http.delete('/api/account', { data: { password }, signal: ticket.signal })
    if (!ticket.current()) return
    deletion.password = ''
    accountDeleted.value = true
    auth.clearLocalSession()
    ElMessage.success('账户已删除')
    await router.replace('/login')
  } catch (error) {
    if (ticket.current()) deletionError.value = error.response?.data?.message || '未能确认删除结果，请检查连接后重新登录核对'
  } finally { if (ticket.current()) deleteBusy.value = false }
}

async function focusAccountWorkflow() {
  const current = owner.value, hash = route.hash
  if (!current || focusDisposed) return
  if (hash === '#invoice-info') {
    try { await router.replace('/campus#invoice-info') }
    catch (error) { if (!wasRouteFailureHandled(error)) ElMessage.error('校园资料暂未打开，请重试') }
    return
  }
  if (!['#class-reminder-preferences','#security','#password-security','#username-settings','#sessions','#my-data','#close-account','#student-identity','#teaching-identity'].includes(hash)) return
  await nextTick()
  if (focusDisposed || owner.value !== current || route.hash !== hash) return
  const target = accountRoot.value?.querySelector(hash)
  let disclosure = target?.closest('details')
  while (disclosure) { disclosure.open = true; disclosure = disclosure.parentElement?.closest('details') }
  await nextTick()
  if (!focusDisposed && owner.value === current && route.hash === hash)
    focusWorkflowElement(target, () => !focusDisposed && owner.value === current && route.hash === hash)
}
watch(()=>route.hash,focusAccountWorkflow,{flush:'post'})
watch(owner, () => {
  lifecycle.reset()
  for (const reader of [emailReader, sessionsReader]) reader.cancel()
  for (const form of [emailForm, deletion]) for (const key of Object.keys(form)) form[key] = ''
  verifiedEmail.value = ''; setPendingVerification(null); sessions.value = []
  for (const value of [emailError, emailSubmitError, emailSendNotice, sessionsError, sessionsStatus, deletionError]) value.value = ''
  for (const value of [busy, deleteBusy, revokeBusy, exportBusy, accountDeleted]) value.value = false
  if (owner.value) { emailReader.run(); sessionsReader.run() }
}, { immediate: true, flush: 'sync' })
onBeforeUnmount(() => {
  focusDisposed = true
  lifecycle.dispose()
  clearTimeout(emailExpiryTimer)
  for (const reader of [emailReader, sessionsReader]) reader.dispose()
  document.removeEventListener('visibilitychange', refreshEmailOnReturn)
  window.removeEventListener('focus', refreshEmailOnReturn)
  window.removeEventListener('pageshow', refreshEmailOnReturn)
})
onMounted(() => {
  void focusAccountWorkflow()
  document.addEventListener('visibilitychange', refreshEmailOnReturn)
  window.addEventListener('focus', refreshEmailOnReturn)
  window.addEventListener('pageshow', refreshEmailOnReturn)
})
</script>

<template>
  <main ref="accountRoot" class="account-page account-page--profile">
    <div class="account-content">
      <header class="account-intro">
        <h1>账号与设置</h1>
      </header>

      <AccountIdentityPanel ref="accountIdentityPanel" :blocked="accountBusy" />
      <section class="account-settings" aria-labelledby="account-settings-title">
        <h2 id="account-settings-title">账号与安全</h2>
        <div class="account-group">
          <AccountCredentials ref="credentialsPanel" :owner="owner" :nickname="auth.user?.nickname || ''" :blocked="externalAccountBusy"
            :other-dirty="Boolean(emailDirty || deletion.password)"
            @nickname-saved="applyNickname" @password-changed="finishPasswordChange" />
          <UsernameSettings ref="usernamePanel" :owner="owner" :username="auth.user?.username || ''"
            :blocked="accountBusy" @changed="applyUsername" />

        <details id="security" ref="emailPanel" class="account-card account-setting">
          <summary id="recovery-email-title"><span class="setting-label">找回邮箱</span><span class="setting-value" :class="{ 'setting-warning': emailSummary !== '已绑定' }">{{ emailSummary }}</span><span class="setting-chevron" aria-hidden="true"></span></summary>
          <div class="setting-body">
            <p v-if="emailError" class="form-error" role="alert">{{ emailError }}</p>
            <p v-if="verifiedEmail && requestedEmail" class="email-current">当前绑定 {{ verifiedEmail }}</p>
            <p id="email-verification-status" class="email-status" role="status">{{ emailMessage }}</p>
            <form class="account-form" method="post" action="/api/account/email/verification" aria-labelledby="recovery-email-title" :aria-busy="busy" @submit.prevent="requestVerification" @input="emailSubmitError = ''">
              <label for="account-email">邮箱地址<input id="account-email" name="email" v-model.trim="emailForm.email" autocorrect="off" autocapitalize="none" :spellcheck="false" :aria-describedby="emailMessage ? 'email-verification-status' : undefined" :disabled="accountBusy" type="email" autocomplete="email" required maxlength="254" placeholder="name@example.com" /></label>
              <label v-if="emailRequiresPassword" for="account-email-password">当前密码<input id="account-email-password" name="password" v-model="emailForm.password" type="password" autocomplete="current-password" required maxlength="72" :disabled="accountBusy" placeholder="请输入当前账号密码以确认身份" /></label>
              <p v-if="emailSubmitError" id="email-verification-error" class="form-error" role="alert">{{ emailSubmitError }}</p>
              <div class="email-actions">
                <button type="submit" :disabled="accountBusy">{{ busy ? '发送中…' : requestedEmail && emailForm.email.trim().toLowerCase() === requestedEmail ? '重新发送验证邮件' : verifiedEmail ? '发送更换验证邮件' : '发送验证邮件' }}</button>
                <button v-if="requestedEmail || emailError" class="secondary" type="button" :disabled="emailLoading || accountBusy" @click="loadEmail">刷新状态</button>
              </div>
            </form>
          </div>
        </details>

        <details id="sessions" class="account-card account-setting" aria-labelledby="sessions-title">
          <summary id="sessions-title"><span class="setting-label">登录设备</span><span class="setting-value">{{ sessionsError ? '待核对' : sessionsLoading ? '读取中' : sessions.length ? `${sessions.length} 台设备` : '暂无记录' }}</span><span class="setting-chevron" aria-hidden="true"></span></summary>
          <div class="setting-body">
            <p v-if="sessionsStatus" role="status">{{ sessionsStatus }}</p>
            <p v-if="sessionsError" class="form-error" role="alert">{{ sessionsError }}</p>
            <p v-else-if="sessionsBusy" role="status">正在更新会话…</p>
            <ul class="session-list"><li v-for="(session, index) in sessions" :key="index"><strong>{{ session.current ? '当前会话' : '其他会话' }}</strong><span>登录于 {{ sessionDate(session.createdAt) }}</span><small>到期 {{ sessionDate(session.expiresAt) }}</small></li></ul>
            <div class="session-actions">
              <button class="secondary" :disabled="sessionsBusy" @click="loadSessions">刷新记录</button>
              <button :disabled="sessionsBusy || Boolean(sessionsError) || !sessions.some(s => !s.current)" @click="revokeOthers">{{ revokeBusy ? '退出中…' : '退出其他设备' }}</button>
              <a v-if="checkInReturn" class="session-return" :href="checkInReturn.href"
                :aria-disabled="accountBusy || undefined" @click="accountBusy && $event.preventDefault()">{{ checkInReturn.label }}</a>
            </div>
          </div>
        </details>

        </div>
      </section>

      <section class="account-settings" aria-labelledby="campus-settings-title">
        <h2 id="campus-settings-title">校园身份与偏好</h2>
        <div class="account-group">
          <div class="account-card account-theme-row">
            <span class="setting-label">外观模式</span>
            <div class="theme-mode-switch" role="group" aria-label="外观模式">
              <button type="button" :aria-pressed="themeMode === 'system'" @click="setThemeMode('system')">跟随系统</button>
              <button type="button" :aria-pressed="themeMode === 'light'" @click="setThemeMode('light')">浅色</button>
              <button type="button" :aria-pressed="themeMode === 'dark'" @click="setThemeMode('dark')">深色</button>
            </div>
          </div>
          <details id="student-identity" class="account-card account-setting">
            <summary><span class="setting-label">学籍关联</span><span class="setting-value" :class="{ 'setting-confirmed': studentIdentityPanel?.bound }">{{ studentIdentityPanel?.bound ? '已关联' : '去关联' }}</span><span class="setting-chevron" aria-hidden="true"></span></summary>
            <div class="setting-body"><TeachingSelectionPanel ref="studentIdentityPanel" :disabled="Boolean(busy||deleteBusy||revokeBusy||exportBusy||confirming||accountIdentityPanel?.busy||credentialsPanel?.busy)" /></div>
          </details>
          <details id="teaching-identity" class="account-card account-setting">
            <summary><span class="setting-label">教师 / 辅导员认证</span><span class="setting-value">申请与状态</span><span class="setting-chevron" aria-hidden="true"></span></summary>
            <div class="setting-body"><TeachingIdentityPanel tabindex="-1" /></div>
          </details>
          <details id="class-reminder-preferences" class="account-card account-setting">
            <summary><span class="setting-label">课前提醒</span><span class="setting-value">通知设置</span><span class="setting-chevron" aria-hidden="true"></span></summary>
            <div class="setting-body"><ClassReminderPanel :owner="owner" :disabled="accountBusy" /></div>
          </details>
        </div>
      </section>

      <section class="account-settings" aria-labelledby="account-data-title">
        <h2 id="account-data-title">数据与隐私</h2>
        <div class="account-group">
          <div id="my-data" class="account-card account-data-row" tabindex="-1">
            <span class="setting-label">导出个人数据</span>
            <button class="secondary" type="button" :disabled="exportBusy || accountBusy" @click="exportData">{{ exportBusy ? '准备中…' : '下载 JSON' }}</button>
          </div>
          <RouterLink to="/privacy" class="account-card account-link-row">
            <span class="setting-label">隐私说明</span>
            <span class="setting-chevron" aria-hidden="true"></span>
          </RouterLink>
        <details id="close-account" class="account-card account-setting danger-card">
          <summary><span class="setting-label">注销账户</span><span class="setting-chevron" aria-hidden="true"></span></summary>
          <div class="setting-body">
            <p>永久注销无法撤销。已发布的公共校园资料可能仍保留，详见隐私说明。</p>
            <form class="account-form" :aria-busy="deleteBusy" @submit.prevent="deleteAccount" @input="deletionError = ''">
              <label for="account-delete-password">当前密码<input id="account-delete-password" v-model="deletion.password" :disabled="accountBusy" type="password" autocomplete="current-password" required /></label>
              <p v-if="deletionError" class="form-error" role="alert">{{ deletionError }}</p>
              <button class="danger" type="submit" :disabled="accountBusy">{{ deleteBusy ? '处理中…' : '确认永久注销' }}</button>
            </form>
          </div>
        </details>
        </div>
      </section>
    </div>
  </main>
</template>

<style scoped>
.account-page {
  --cinema-line: rgba(0, 0, 0, 0.06);
  --assistant-line: rgba(0, 0, 0, 0.06);
  color: #1d1d1f;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "PingFang SC", "Helvetica Neue", sans-serif;
}
:global(html:root body .workspace-page .account-page--profile .account-content) {
  display: block;
  box-sizing: border-box;
  width: 100%;
  max-width: 680px;
  margin: auto;
  padding: 28px 24px 64px;
}
:global(html:root body .workspace-page .account-page--profile .account-intro) {
  position: static;
  inset: auto;
  height: auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin: 0 0 18px;
  padding: 0;
  border: 0;
  background: none;
}
:global(html:root body .workspace-page .account-page--profile .account-intro h1) {
  margin: 0;
  font-size: 28px;
  line-height: 1.2;
  font-weight: 700;
  letter-spacing: -0.028em;
  color: #1d1d1f;
}
.account-settings { margin-top: 26px; }
:global(html:root body .workspace-page .account-page--profile .account-settings > h2) {
  margin: 0 0 8px;
  padding-left: 14px;
  font-size: 13px;
  line-height: 1.4;
  font-weight: 560;
  color: #6e6e73;
}
.account-group {
  border: 1px solid rgba(0, 0, 0, 0.06);
  border-radius: 16px;
  padding: 0 18px;
  background: #ffffff;
  min-width: 0;
  overflow: hidden;
}
:global(html:root body .workspace-page .account-page--profile .account-group .account-card) {
  min-width: 0;
  padding: 0;
  margin: 0;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  background: transparent;
}
:global(html:root body .workspace-page .account-page--profile .account-group > .account-card + .account-card) {
  border-top: 1px solid rgba(0, 0, 0, 0.06);
}
.account-setting > summary,
.account-data-row,
.account-link-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 52px;
  text-decoration: none;
  color: inherit;
}
.account-setting > summary { list-style: none; cursor: pointer; }
.account-setting > summary::-webkit-details-marker { display: none; }
.setting-label { flex: none; font-size: 14.5px; font-weight: 500; color: #1d1d1f; }
.setting-value { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; margin-left: auto; color: #6e6e73; font-size: 13.5px; }
.setting-warning { color: #b25000; }
.setting-confirmed { color: #248a3d; }
.setting-chevron {
  flex: none;
  width: 6px;
  height: 6px;
  margin-left: auto;
  margin-right: 2px;
  border-top: 1.5px solid #c7c7cc;
  border-right: 1.5px solid #c7c7cc;
  transform: rotate(45deg);
  transition: transform 160ms ease;
}
.setting-value + .setting-chevron { margin-left: 0; }
.account-setting[open] > summary .setting-chevron { transform: rotate(135deg); }
.setting-body { padding: 4px 0 16px; }
.setting-body :deep(.teaching-identity) { padding: 0; }
.setting-body :deep(.account-reminder-preferences) { margin: 0; padding: 0; border: 0; }
.setting-body :deep(.account-reminder-preferences h2) { display: none; }
.account-form { display: grid; gap: 13px; max-width: 440px; }
.email-status, .email-current { overflow-wrap: anywhere; }
.email-status:empty { margin: 0; }
.email-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.email-actions button { min-block-size: 42px; }
label { display: block; min-width: 0; color: #6e6e73; font-size: 13px; line-height: 1.5; }
input {
  box-sizing: border-box;
  display: block;
  width: 100%;
  min-width: 0;
  min-height: 42px;
  margin-top: 6px;
  padding: 9px 12px;
  border: 1px solid rgba(0, 0, 0, 0.11);
  border-radius: 10px;
  background: #f5f5f7;
  color: #1d1d1f;
  font: inherit;
  font-size: 15px;
}
input:focus {
  outline: none;
  background: #ffffff;
  border-color: #3075c3;
  box-shadow: 0 0 0 3px rgba(48, 117, 195, 0.14);
}
.account-card p { margin: 0 0 12px; overflow-wrap: anywhere; color: #6e6e73; font-size: 13px; line-height: 1.55; }
.account-card .form-error, .danger-card > summary .setting-label { color: #d70015; }
.account-card button {
  min-height: 38px;
  width: fit-content;
  border: 0;
  border-radius: 10px;
  padding: 0 14px;
  background: #3075c3;
  color: #ffffff;
  font: inherit;
  font-size: 13.5px;
  font-weight: 560;
  cursor: pointer;
}
.account-card button:hover:not(:disabled) { background: #2763a8; }
.account-card button.secondary {
  background: #f2f2f7;
  color: #1d1d1f;
}
.account-card button.secondary:hover:not(:disabled) { background: #e5e5ea; }
.account-card button.danger { background: #d70015; color: #ffffff; }
.account-card button.danger:hover:not(:disabled) { background: #b80012; }
button:disabled { opacity: 0.48; cursor: not-allowed; }
button:focus-visible, input:focus-visible, .account-link-row:focus-visible, .account-setting > summary:focus-visible {
  outline: 2px solid #3075c3;
  outline-offset: 2px;
}
.session-list { list-style: none; margin: 0 0 12px; padding: 0; }
.session-list li { display: grid; gap: 3px; padding: 10px 0; border-bottom: 1px solid rgba(0, 0, 0, 0.06); font-size: 13px; }
.session-list li:last-child { border-bottom: 0; }
.session-list span, .session-list small { color: #6e6e73; font-size: 12px; font-variant-numeric: tabular-nums; }
.session-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.session-return { display: inline-flex; align-items: center; min-block-size: 40px; padding-inline: 10px; color: #3075c3; font-size: 13.5px; font-weight: 580; text-decoration: none; }
.session-return[aria-disabled="true"] { opacity: 0.5; cursor: not-allowed; }
.account-data-row { justify-content: space-between; }
@media (max-width: 600px) {
  :global(html:root body .workspace-page .account-page--profile .account-content) { padding: 20px 14px 48px; }
  :global(html:root body .workspace-page .account-page--profile .account-intro h1) { font-size: 24px; }
  .account-group { padding-inline: 14px; }
  .account-settings { margin-top: 22px; }
}
@media (prefers-reduced-motion: reduce) { .setting-chevron { transition: none; } }
</style>
