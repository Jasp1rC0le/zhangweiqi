import test from 'node:test'
import assert from 'node:assert/strict'
import { createAccountCredentials, passwordIssue, nicknameIssue } from '../src/utils/accountCredentials.js'
import { createAccountActionFlow, scrubAccountActionHistory } from '../src/utils/accountActionFlow.js'

const deferred = () => { let resolve, reject; const promise = new Promise((yes, no) => { resolve = yes; reject = no }); return { promise, resolve, reject } }
function credentials() {
  let principal = 'user1:school1:session1', blocked = false, otherDirty = false
  const state = {}, names = [], passwords = [], writes = [], nameWrite = deferred(), passwordWrite = deferred()
  const model = createAccountCredentials({ owner: () => principal, state, blocked: () => blocked, otherDirty: () => otherDirty,
    saveNickname(value, options) { writes.push({ kind: 'nickname', value, signal: options.signal }); return nameWrite.promise },
    changePassword(current, next, options) { writes.push({ kind: 'password', current, next, signal: options.signal }); return passwordWrite.promise },
    nicknameSaved: value => names.push(value), passwordChanged: owner => passwords.push(owner) })
  model.reset('原昵称')
  return { model, state, names, passwords, writes, nameWrite, passwordWrite,
    owner: value => { principal = value }, blocked: value => { blocked = value }, dirty: value => { otherDirty = value } }
}
test('nickname saves a display name only, confirms readback and suppresses duplicate submission', async () => {
  const f = credentials(); f.state.nickname = ' 新昵称 '
  const pending = f.model.save(); await f.model.save(); assert.equal(f.writes.length, 1)
  f.nameWrite.resolve({ nickname: '新昵称', role: 'ADMIN', id: 99 }); await pending
  assert.deepEqual(f.names, [{ owner: 'user1:school1:session1', nickname: '新昵称' }])
  assert.equal(f.state.nickname, '新昵称'); assert.equal(f.model.dirty(), false); assert.equal(f.state.nicknameBusy, false)
})
test('stale or unverified name results never alter another account and unsent text survives an identity read', async () => {
  const f = credentials(); f.state.nickname = '未保存'; f.model.syncNickname('服务端新名'); assert.equal(f.state.nickname, '未保存')
  const pending = f.model.save(); f.owner('user2'); f.model.reset('另一个昵称'); f.nameWrite.resolve({ nickname: '未保存' }); await pending
  assert.equal(f.names.length, 0); assert.equal(f.state.nickname, '另一个昵称')
  const wrong = credentials(); wrong.state.nickname = '想保存'; const failed = wrong.model.save(); wrong.nameWrite.resolve({ nickname: '未变更' }); await failed
  assert.equal(wrong.names.length, 0); assert.match(wrong.state.nicknameError, /保存结果未核对/)
})
test('password validation covers confirmations byte limits unchanged passwords and other unsaved edits', async () => {
  assert.ok(passwordIssue('1234567')); assert.equal(passwordIssue('12345678'), '')
  assert.ok(passwordIssue('😀'.repeat(7))); assert.equal(passwordIssue('😀'.repeat(18)), '')
  assert.ok(passwordIssue('😀'.repeat(19))); assert.ok(passwordIssue('秘密'.repeat(13))); assert.ok(passwordIssue('long-enough', 'different'))
  assert.equal(passwordIssue('new-password', 'new-password'), ''); assert.ok(nicknameIssue('中间\n换行')); assert.equal(nicknameIssue('昵称 👩‍🎓'), '')
  const f = credentials()
  await f.model.updatePassword()
  assert.equal(f.state.passwordErrorField, 'currentPassword')
  Object.assign(f.state, { currentPassword: 'old-password', password: 'old-password', confirm: 'old-password' })
  await f.model.updatePassword()
  assert.equal(f.state.passwordErrorField, 'password')
  f.state.password = 'new-password'
  await f.model.updatePassword()
  assert.equal(f.state.passwordErrorField, 'confirm')
  assert.equal(f.writes.length, 0)
  f.model.clearPasswordError()
  assert.equal(f.state.passwordErrorField, '')
  f.state.confirm = 'new-password'
  f.dirty(true); await f.model.updatePassword(); assert.equal(f.writes.length, 0); assert.match(f.state.passwordError, /其他未保存/)
  f.dirty(false); f.state.nickname = '昵称草稿'; await f.model.updatePassword(); assert.equal(f.writes.length, 0)
})
test('confirmed password changes clear secrets before logout while errors never pretend success', async () => {
  const f = credentials(); Object.assign(f.state, { currentPassword: 'old-password', password: 'new-password', confirm: 'new-password' })
  const pending = f.model.updatePassword(); await f.model.updatePassword(); assert.equal(f.writes.length, 1)
  f.passwordWrite.resolve(); await pending
  assert.deepEqual(f.passwords, ['user1:school1:session1']); assert.equal(f.state.password, ''); assert.equal(f.state.currentPassword, ''); assert.equal(f.model.dirty(), false)
  const bad = credentials(); Object.assign(bad.state, { currentPassword: 'old-password', password: 'new-password', confirm: 'new-password' })
  const failure = bad.model.updatePassword(); bad.passwordWrite.reject({ response: { data: { message: '当前密码不正确' } } }); await failure
  assert.equal(bad.passwords.length, 0); assert.equal(bad.state.passwordError, '当前密码不正确')
  assert.equal(bad.state.passwordErrorField, 'currentPassword')
})
test('account cutover and disposal erase secret inputs and reject late password effects', async () => {
  const f = credentials(); Object.assign(f.state, { currentPassword: 'old-password', password: 'new-password', confirm: 'new-password' })
  const pending = f.model.updatePassword(); f.owner('user2'); f.model.reset('第二用户'); assert.equal(f.writes[0].signal.aborted, true)
  f.passwordWrite.resolve(); await pending; assert.equal(f.passwords.length, 0); assert.equal(f.state.password, '')
  assert.equal(f.state.passwordErrorField, '')
  f.state.password = 'sensitive'; f.model.dispose(); assert.equal(f.state.password, ''); await f.model.updatePassword(); assert.equal(f.writes.length, 1)
})
function publicFlow(kind = 'forgot-password') {
  let mode = kind
  const state = {}, form = {}, calls = []
  const flow = createAccountActionFlow({ mode: () => mode, state, form, request(url, body, options) { const d = deferred(); calls.push({ url, body, signal: options.signal, ...d }); return d.promise } })
  return { flow, state, form, calls, mode: value => { mode = value } }
}
test('forgot password requests submit the email alone and never reveal account existence', async () => {
  const f = publicFlow(); await f.flow.initialize(); f.form.email = ' synthetic@example.test '
  assert.equal(f.calls.length, 0); const pending = f.flow.submit(); await f.flow.submit(); assert.equal(f.calls.length, 1)
  assert.deepEqual(f.calls[0].body, { email: 'synthetic@example.test' }); f.calls[0].resolve(); await pending
  assert.equal(f.state.done, true); assert.equal(f.state.busy, false); f.flow.edit(); assert.equal(f.state.done, false); assert.equal(f.calls.length, 1)
})
async function checkValidLink(f, token = 'synthetic-onetime-token') {
  const checking = f.flow.initialize(token)
  const check = f.calls.at(-1)
  assert.equal(check.url, '/api/auth/password-reset/check')
  assert.deepEqual(check.body, { token })
  assert.equal(f.state.linkReady, false)
  check.resolve(); await checking
  assert.equal(f.state.linkReady, true)
}
test('public reset validates matching passwords consumes only its token and clears secrets on confirmation', async () => {
  const f = publicFlow('reset-password'); await checkValidLink(f)
  Object.assign(f.form, { password: 'new-password', confirm: 'different' }); await f.flow.submit()
  assert.equal(f.calls.length, 1); assert.equal(f.state.invalidField, 'confirm')
  f.form.confirm = 'new-password'; const pending = f.flow.submit(); assert.equal(f.calls[1].url, '/api/auth/password-reset/confirm')
  f.calls[1].resolve(); await pending; assert.equal(f.state.token, ''); assert.equal(f.form.password, ''); assert.equal(f.form.confirm, ''); assert.equal(f.state.done, true)
})
test('reused public routes cannot display old verification or reset results', async () => {
  const f = publicFlow('verify-email'), verify = f.flow.initialize('old-link')
  f.mode('reset-password'); await checkValidLink(f, 'new-link'); assert.equal(f.calls[0].signal.aborted, true)
  f.calls[0].resolve(); await verify; assert.equal(f.state.done, false); assert.equal(f.state.token, 'new-link')
  Object.assign(f.form, { password: 'new-password', confirm: 'new-password' }); const pending = f.flow.submit(); f.flow.dispose(); f.calls[2].resolve(); await pending
  assert.equal(f.state.done, false); assert.equal(f.form.password, ''); assert.equal(f.state.token, '')
  await f.flow.initialize('late-link'); assert.equal(f.state.token, '')
})
test('email verification can recheck an uncertain response with the same in-memory link', async () => {
  const f = publicFlow('verify-email')
  const initial = f.flow.initialize('link-token')
  f.calls[0].reject(new Error('connection dropped'))
  await initial
  assert.equal(f.state.retryVerification, true); assert.equal(f.state.done, false)
  const retry = f.flow.verifyEmail()
  await f.flow.verifyEmail()
  assert.equal(f.calls.length, 2); assert.deepEqual(f.calls[1].body, f.calls[0].body)
  f.calls[1].resolve(); await retry
  assert.equal(f.state.done, true); assert.equal(f.state.retryVerification, false); assert.equal(f.state.token, '')
})
test('a rejected email verification link is cleared without a retry action', async () => {
  const f = publicFlow('verify-email')
  const initial = f.flow.initialize('expired-link')
  f.calls[0].reject({ response: { status: 400 } })
  await initial; await f.flow.verifyEmail()
  assert.equal(f.calls.length, 1); assert.equal(f.state.retryVerification, false); assert.equal(f.state.token, '')
})
test('expired or failed reset links remain retry errors rather than a false successful reset', async () => {
  const f = publicFlow('reset-password'); await checkValidLink(f)
  Object.assign(f.form, { password: 'new-password', confirm: 'new-password' })
  const pending = f.flow.submit(); f.calls[1].reject({ response: { status: 400, data: { message: '验证链接无效或已过期' } } }); await pending
  assert.equal(f.state.done, false); assert.equal(f.state.linkReady, false); assert.match(f.state.errorText, /已失效/)
  assert.equal(f.state.token, ''); assert.equal(f.form.password, ''); assert.equal(f.form.confirm, '')
})
test('link expiry is reported before displaying the password form', async () => {
  const f = publicFlow('reset-password'), checking = f.flow.initialize('expired-link')
  await f.flow.submit()
  assert.equal(f.calls.length, 1); assert.equal(f.state.linkReady, false)
  f.calls[0].reject({ response: { status: 410 } }); await checking
  assert.match(f.state.errorText, /已过期/); assert.equal(f.state.token, '')
  await f.flow.checkResetLink(); assert.equal(f.calls.length, 1)
})
test('an ambiguous password update clears passwords and offers login before another write', async () => {
  const f = publicFlow('reset-password'); await checkValidLink(f)
  Object.assign(f.form, { password: 'new-password', confirm: 'new-password' })
  const saving = f.flow.submit(); f.calls[1].reject(new Error('connection dropped')); await saving
  assert.equal(f.state.confirmUncertain, true); assert.equal(f.state.linkReady, false)
  assert.equal(f.form.password, ''); assert.equal(f.form.confirm, '')
  await f.flow.submit(); assert.equal(f.calls.length, 2)
  const checking = f.flow.checkResetLink()
  f.calls[2].reject({ response: { status: 400 } }); await checking
  assert.equal(f.state.confirmUncertain, true); assert.equal(f.state.token, '')
})
test('resending uses the submitted email and permits a single request while pending', async () => {
  const f = publicFlow(); await f.flow.initialize(); f.form.email = 'synthetic@example.test'
  const sending = f.flow.submit(); f.calls[0].resolve(); await sending
  const repeating = f.flow.resend(); await f.flow.resend(); f.flow.edit()
  assert.equal(f.calls.length, 2); assert.equal(f.state.done, true)
  assert.deepEqual(f.calls[1].body, f.calls[0].body)
  f.calls[1].reject({ response: { status: 429, data: { message: '请求过于频繁' } } })
  await repeating; assert.equal(f.state.errorText, '请求过于频繁'); assert.equal(f.state.done, true)
})
test('current history and Vue router references drop credential fragments without destroying position metadata', () => {
  const source = { back: '/verify-email#token=old', current: '/reset-password#token=current', forward: '/chat', position: 9, scroll: { top: 17 } }
  const cleaned = scrubAccountActionHistory(source, '/reset-password', 'https://campthink.cn')
  assert.equal(cleaned.current, '/reset-password'); assert.equal(cleaned.back, '/verify-email'); assert.equal(cleaned.forward, '/chat')
  assert.equal(cleaned.position, 9); assert.deepEqual(cleaned.scroll, { top: 17 }); assert.equal(source.current, '/reset-password#token=current')
})
