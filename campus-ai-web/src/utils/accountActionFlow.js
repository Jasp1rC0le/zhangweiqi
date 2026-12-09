import { passwordIssue } from './accountCredentials.js'

const invalidLink = '验证链接无效或已过期'
const invalidResetLink = '重置链接已失效，请重新申请。'
const expiredResetLink = '重置链接已过期，请重新申请。'

export function scrubAccountActionHistory(state, pathname, origin) {
  const clean = value => {
    if (typeof value !== 'string') return value
    try {
      const url = new URL(value, origin)
      return url.origin === origin && ['/reset-password', '/verify-email', '/teacher-activation'].includes(url.pathname)
        ? url.pathname : value
    } catch { return value }
  }
  const next = { ...state }
  for (const key of ['back', 'current', 'forward']) next[key] = clean(next[key])
  next.current = pathname
  return next
}

export function createAccountActionFlow({ mode, state, form, request }) {
  let generation = 0, controller = new AbortController(), disposed = false
  const current = (epoch, kind) => !disposed && generation === epoch && mode() === kind
  function clearPasswords() { form.password = ''; form.confirm = '' }
  function clear() { form.email = ''; clearPasswords() }
  function clearError() { state.errorText = ''; state.invalidField = '' }
  async function initialize(token = '') {
    if (disposed) return
    generation++; controller.abort(); controller = new AbortController(); clear()
    Object.assign(state, { token: typeof token === 'string' && token.length <= 128 ? token : '',
      busy: false, done: false, errorText: '', invalidField: '', retryVerification: false,
      linkReady: false, confirmUncertain: false })
    if (mode() === 'reset-password') {
      if (!state.token) { state.errorText = '重置链接不完整，请重新申请。'; return }
      await checkResetLink()
      return
    }
    if (mode() !== 'verify-email') return
    if (!state.token) { state.errorText = '验证链接不完整，请重新申请'; return }
    await verifyEmail()
  }
  async function verifyEmail() {
    if (disposed || mode() !== 'verify-email' || state.busy || state.done || !state.token) return
    const epoch = generation, kind = mode()
    state.errorText = ''
    state.retryVerification = false
    state.busy = true
    try {
      await request('/api/auth/email/verify', { token: state.token }, { signal: controller.signal })
      if (current(epoch, kind)) { state.done = true; state.token = '' }
    } catch (error) {
      if (current(epoch, kind)) {
        const status = error.response?.status
        state.retryVerification = !status || status === 408 || status === 429 || status >= 500
        if (!state.retryVerification) state.token = ''
        state.errorText = error.response?.data?.message ||
          (state.retryVerification ? '暂未确认验证结果，可以重新核对。' : invalidLink)
      }
    }
    finally { if (current(epoch, kind)) state.busy = false }
  }
  async function checkResetLink() {
    if (disposed || mode() !== 'reset-password' || state.busy || state.done || !state.token) return
    const epoch = generation
    clearError()
    state.busy = true
    try {
      await request('/api/auth/password-reset/check', { token: state.token }, { signal: controller.signal })
      if (current(epoch, 'reset-password')) {
        state.linkReady = true
        state.confirmUncertain = false
      }
    } catch (error) {
      if (!current(epoch, 'reset-password')) return
      const status = error.response?.status
      if (status === 400 || status === 410) {
        state.token = ''
        state.errorText = status === 410 ? expiredResetLink : invalidResetLink
      } else {
        state.errorText = status === 429 ? '核验过于频繁，请 15 分钟后重试。' : '暂时无法核验重置链接，请重试。'
      }
    } finally { if (current(epoch, 'reset-password')) state.busy = false }
  }
  async function submit(resend = false) {
    const epoch = generation, kind = mode()
    if (disposed || state.busy || (resend ? kind !== 'forgot-password' || !state.done : state.done)) return
    clearError()
    if (!['forgot-password', 'reset-password'].includes(kind)) return
    if (kind === 'reset-password') {
      if (!state.token || !state.linkReady) return
      const passwordError = passwordIssue(form.password)
      if (passwordError) { state.invalidField = 'password'; state.errorText = passwordError; return }
      if (form.password !== form.confirm) {
        state.invalidField = 'confirm'
        state.errorText = '两次输入的密码不一致'
        return
      }
    } else if (!form.email.trim()) { state.errorText = '请填写已验证的找回邮箱'; return }
    state.busy = true
    try {
      await request(kind === 'forgot-password' ? '/api/auth/password-reset/request' : '/api/auth/password-reset/confirm',
        kind === 'forgot-password' ? { email: form.email.trim() } : { token: state.token, password: form.password },
        { signal: controller.signal })
      if (!current(epoch, kind)) return
      state.done = true; clearPasswords()
      if (kind === 'reset-password') state.token = ''
    } catch (error) {
      if (!current(epoch, kind)) return
      const status = error.response?.status, message = error.response?.data?.message
      if (kind === 'reset-password' && (status === 410 || (status === 400 && message === invalidLink))) {
        state.token = ''
        state.linkReady = false
        clearPasswords()
        state.errorText = status === 410 ? expiredResetLink : invalidResetLink
      } else if (kind === 'reset-password' && (!status || status === 408 || status >= 500)) {
        state.linkReady = false
        state.confirmUncertain = true
        clearPasswords()
        state.errorText = '暂未确认密码是否更新。可以先试用新密码登录。'
      } else if (kind === 'forgot-password' && status === 503) {
        state.errorText = '请求暂未受理，请在 30 秒后重试。'
      } else if (kind === 'forgot-password' && (!status || status === 408 || status >= 500)) {
        state.errorText = '暂未确认请求是否提交。请先检查收件箱，再尝试发送。'
      } else {
        state.errorText = message || '操作暂未完成，请稍后重试。'
      }
    }
    finally { if (current(epoch, kind)) state.busy = false }
  }
  return { initialize, verifyEmail, checkResetLink, submit, clearError,
    resend() { return submit(true) },
    edit() { if (!disposed && mode() === 'forgot-password' && !state.busy) { state.done = false; clearError() } },
    dispose() {
      disposed = true; generation++; controller.abort(); clear(); clearError()
      Object.assign(state, { token: '', busy: false, done: false, retryVerification: false, linkReady: false, confirmUncertain: false })
    },
  }
}
