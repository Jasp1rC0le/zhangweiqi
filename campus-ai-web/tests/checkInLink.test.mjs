import test from 'node:test'
import assert from 'node:assert/strict'
import { Buffer } from 'node:buffer'
import { checkInLoginReturnUrl, checkInReceiptMethodLabel, checkInSessionReturn, forgetCheckInLink, pendingCheckInLink, qrCodeExpiresAt, rememberCheckInLink, remainingCheckInLink, rollCallRosterFilter, scannedCheckInHash, sessionReauthenticationPath, teacherRollCallUrl, validatedTeacherCheckInProgress, validatedTeacherCheckInStatus } from '../src/utils/checkInLink.js'

const origin = 'https://campthink.example'
const lessonId = '00000000-0000-4000-8000-000000000001'
const roundId = '00000000-0000-4000-8000-000000000002'
const token = 'a'.repeat(43)
const hash = `#checkin=${lessonId}.${roundId}.${token}`

test('device recovery returns to the exact classroom lesson or night date', () => {
  const classroom = checkInSessionReturn({ checkInRecovery: 'classroom', lesson: lessonId })
  assert.deepEqual(classroom, { href: '/class-check-in?resume=' + lessonId, label: '返回课堂签到' })
  assert.equal(sessionReauthenticationPath(new URL(origin + classroom.href)), '/login?reauth=1&checkIn=1&resume=' + lessonId)
  assert.equal(checkInLoginReturnUrl(undefined, undefined, lessonId), classroom.href)
  assert.equal(checkInLoginReturnUrl(roundId, 'QR', lessonId), '/class-check-in?lesson=' + roundId + '&method=QR')
  const night = checkInSessionReturn({ checkInRecovery: 'night', date: '2026-11-29' })
  assert.deepEqual(night, { href: '/zhongde-attendance/night-roll-call?view=STUDENT&date=2026-11-29', label: '返回晚点名' })
  assert.equal(checkInSessionReturn({ checkInRecovery: 'night', date: '2026-02-30' }), null)
  assert.equal(checkInSessionReturn({ checkInRecovery: ['classroom'], lesson: lessonId }), null)
  assert.equal(checkInSessionReturn({ checkInRecovery: 'classroom', lesson: 'invalid' }), null)
})

test('lesson roster links preserve the lesson and the intended filter', () => {
  const base = '/zhongde-attendance?view=TEACHER&tool=roll-call'
  assert.equal(teacherRollCallUrl(lessonId), base + '&lesson=' + lessonId)
  for (const [mode, filter] of [['all', 'ALL'], ['pending', 'UNKNOWN']]) {
    const target = new URL(teacherRollCallUrl(lessonId, mode), origin)
    assert.equal(target.searchParams.get('lesson'), lessonId)
    assert.equal(rollCallRosterFilter(target.searchParams.get('roster')), filter)
    assert.equal(target.hash, '#roll-call-roster')
  }
  assert.equal(rollCallRosterFilter(['all', 'pending']), '')
  assert.equal(teacherRollCallUrl(lessonId, 'UNKNOWN'), base + '&lesson=' + lessonId)
  assert.equal(teacherRollCallUrl('invalid', 'all'), base)
  const classId = '00000000-0000-4000-8000-000000000002'
  const review = new URL(teacherRollCallUrl(lessonId, 'review', classId), origin)
  assert.equal(rollCallRosterFilter(review.searchParams.get('roster')), 'DEVICE_REVIEW')
  assert.equal(review.searchParams.get('rosterClass'), classId)
  assert.equal(new URL(teacherRollCallUrl(lessonId, 'review', 'invalid'), origin).searchParams.has('rosterClass'), false)
  assert.equal(new URL(teacherRollCallUrl(lessonId, 'all', classId), origin).searchParams.has('rosterClass'), false)
})

test('teacher status accepts a persisted closed round and rejects contradictory state', () => {
  const status = { lessonId, course: '合成课程', open: true, onTime: 1, unknown: 2, revision: 1, activeMethodLabel: null }
  assert.equal(validatedTeacherCheckInStatus(status, lessonId), status)
  const closed = { ...status, roundEnded: true }
  assert.equal(validatedTeacherCheckInStatus(closed, lessonId), closed)
  assert.throws(() => validatedTeacherCheckInStatus({ ...closed, activeMethodLabel: '密码签到' }, lessonId))
  const finished = { ...closed, open: false, unknown: 0, finalized: true }
  assert.equal(validatedTeacherCheckInStatus(finished, lessonId), finished)
  assert.throws(() => validatedTeacherCheckInStatus({ ...finished, open: true }, lessonId))
  const review = { ...status, activeMethodLabel: '位置签到', activeRoundId: roundId,
    deviceReviewCount: 1, deviceReviewFingerprint: 'ab'.repeat(32) }
  assert.equal(validatedTeacherCheckInStatus(review, lessonId), review)
  assert.throws(() => validatedTeacherCheckInStatus({ ...review, deviceReviewFingerprint: 'invalid' }, lessonId))
  assert.throws(() => validatedTeacherCheckInStatus({ ...review, deviceReviewCount: 0 }, lessonId))
})

test('closed receipts distinguish enabled, disabled and unknown location requirements', () => {
  const receipt = { roundId, method: 'PASSWORD', signedCount: 1, endedAt: '2026-11-21T07:00:00Z' }
  const progress = { lessonId, course: '合成课程', serverNow: '2026-11-21T07:02:00Z',
    active: false, pending: 0, currentRound: null, pendingNames: [] }
  for (const [value,expected] of [[true,'已启用范围核验'],[false,'未启用范围核验'],[null,'范围核验未记录']]) {
    const lastClosedRound = { ...receipt, locationRequired: value }
    assert.equal(validatedTeacherCheckInProgress({ ...progress,lastClosedRound },lessonId,false).lastClosedRound, lastClosedRound)
    assert.equal(checkInReceiptMethodLabel(lastClosedRound),'密码签到 · '+expected)
  }
  assert.equal(checkInReceiptMethodLabel(receipt),'密码签到 · 范围核验未记录')
  assert.equal(checkInReceiptMethodLabel({ ...receipt, method: 'LOCATION',locationRequired: true }),'位置签到')
  assert.throws(()=>validatedTeacherCheckInProgress({ ...progress,lastClosedRound:{...receipt,locationRequired:'false'} },lessonId,false))
})

test('the camera accepts only the classroom link at the current origin', () => {
  assert.equal(scannedCheckInHash(origin + '/class-check-in' + hash, origin), hash)
  assert.equal(scannedCheckInHash('https://other.example/class-check-in' + hash, origin), '')
  assert.equal(scannedCheckInHash(origin + '/login' + hash, origin), '')
  assert.equal(scannedCheckInHash(origin + '/class-check-in?lesson=1' + hash, origin), '')
  assert.equal(scannedCheckInHash(origin + '/class-check-in#checkin=malformed', origin), '')
})

test('QR retries use the scanned window and the server supplied round timing', () => {
  const startedAt = '2026-11-20T13:59:55Z'
  const round = {
    method: 'QR', expiresAt: '2026-11-20T14:00:11Z',
    qrTiming: { startedAt, intervalSeconds: 5, validWindows: 2 },
  }
  const tokenForWindow = index => {
    const bytes = Buffer.alloc(32)
    bytes[0] = index
    return bytes.toString('base64url')
  }
  assert.equal(qrCodeExpiresAt(tokenForWindow(0), round), Date.parse('2026-11-20T14:00:05Z'))
  assert.equal(qrCodeExpiresAt(tokenForWindow(1), round), Date.parse('2026-11-20T14:00:10Z'))
  assert.equal(qrCodeExpiresAt(tokenForWindow(2), round), Date.parse(round.expiresAt))
  assert.equal(qrCodeExpiresAt(tokenForWindow(1), { method: 'QR', expiresAt: round.expiresAt }), null)
  assert.equal(qrCodeExpiresAt('malformed', round), null)
  assert.equal(qrCodeExpiresAt(tokenForWindow(1), { ...round, qrTiming: { ...round.qrTiming, intervalSeconds: 0 } }), null)
})

test('a delayed login keeps the expiry context and discards the old proof', t => {
  const until = Date.now() - 1000
  let stored = JSON.stringify({ lessonId, roundId, token, until })
  Object.defineProperty(globalThis, 'sessionStorage', {
    configurable: true,
    value: { getItem: () => stored, removeItem: () => { stored = null } },
  })
  t.after(() => { delete globalThis.sessionStorage })
  assert.deepEqual(pendingCheckInLink(), { lessonId, roundId, until })
  assert.equal(stored, null)
  assert.equal(pendingCheckInLink(), null)
})

test('a scan retained by the open page ages according to elapsed time during clock correction', t => {
  t.mock.timers.enable({ apis: ['Date'], now: 1000 })
  Object.defineProperty(globalThis, 'sessionStorage', {
    configurable: true,
    value: { setItem: () => {}, removeItem: () => {} },
  })
  t.after(() => {
    forgetCheckInLink()
    delete globalThis.sessionStorage
  })
  rememberCheckInLink(hash)
  const scan = pendingCheckInLink()
  assert.equal(scan.token, token)
  t.mock.timers.setTime(361_000)
  assert.equal(pendingCheckInLink(), scan)
  assert.ok(remainingCheckInLink(scan, performance.now() + 60_001) < 0)
})

test('expired classroom sessions return to the allowed classroom context', () => {
  const login = path => sessionReauthenticationPath(new URL(origin + path))
  const start = '/login?reauth=1'
  assert.equal(login('/class-check-in' + hash), start + '&checkIn=1')
  assert.equal(login('/class-check-in/?lesson=' + lessonId + '&method=PATTERN' + hash),
    start + '&checkIn=1&lesson=' + lessonId + '&method=PATTERN')
  assert.equal(login('/class-check-in?lesson=' + lessonId + '&method=unknown'),
    start + '&checkIn=1&lesson=' + lessonId)
  assert.equal(login('/class-check-in?lesson=&lesson=' + lessonId + '&method=QR'), start + '&checkIn=1')
  assert.equal(login('/chat?lesson=' + lessonId + '&method=QR'), start)
})

test('student night roll call restores only an approved route and a valid date', () => {
  const login = path => sessionReauthenticationPath(new URL(origin + path))
  const start = '/login?reauth=1'
  const night = '/zhongde-attendance/night-roll-call'
  assert.equal(login(night), start + '&checkIn=night')
  assert.equal(login(night + '/?view=STUDENT&date=2026-11-28&lesson=' + lessonId + hash),
    start + '&checkIn=night&date=2026-11-28')
  assert.equal(login('/night-roll-call?view=STUDENT&date=2026-02-30&next=https://example.invalid'), start + '&checkIn=night')
  assert.equal(login(night + '?view=STUDENT&date=2026-11-27&date=2026-11-28'), start + '&checkIn=night')
  assert.equal(login(night + '?view=COUNSELOR&date=2026-11-28'), start)
  assert.equal(login(night + '?view=STUDENT&view=SECRETARY'), start)
  assert.equal(login('/chat?checkIn=night&date=2026-11-28'), start)
})

test('the hard login return carries an unpersisted scan with its original deadline', t => {
  t.mock.timers.enable({ apis: ['Date'], now: 100_000 })
  Object.defineProperty(globalThis, 'sessionStorage', {
    configurable:true,
    get() { throw new DOMException('Storage unavailable','SecurityError') },
  })
  t.after(() => { forgetCheckInLink(); delete globalThis.sessionStorage })
  rememberCheckInLink(hash)
  const original = pendingCheckInLink()
  const returned = new URL(checkInLoginReturnUrl(), origin)
  assert.equal(returned.pathname, '/class-check-in')
  assert.equal(returned.search, '')
  assert.equal(scannedCheckInHash(returned.href, origin), '', 'The login return is restricted to the destination page')
  const deadline = Number(returned.hash.split('.').at(-1))
  assert.ok(deadline <= original.until && deadline > Date.now())

  forgetCheckInLink()
  t.mock.timers.setTime(101_000)
  rememberCheckInLink(returned.hash)
  assert.deepEqual(pendingCheckInLink(), {...original,until:deadline})
})

test('a stored scan uses the clean return URL and an expired one carries only a reference', t => {
  t.mock.timers.enable({ apis: ['Date'], now: 100_000 })
  const data = new Map()
  Object.defineProperty(globalThis,'sessionStorage',{configurable:true,value:{
    getItem: key => data.get(key) ?? null,
    setItem: (key,value) => data.set(key,value),
    removeItem: key => data.delete(key),
  }})
  t.after(() => { forgetCheckInLink(); delete globalThis.sessionStorage })
  rememberCheckInLink(hash)
  assert.equal(checkInLoginReturnUrl(),'/class-check-in')
  assert.equal(checkInLoginReturnUrl(lessonId,'PATTERN'),'/class-check-in?lesson='+lessonId+'&method=PATTERN')
  rememberCheckInLink('#checkin-return='+lessonId+'.'+roundId+'.'+token+'.99999')
  const returned = new URL(checkInLoginReturnUrl(),origin)
  assert.match(returned.hash,/\.expired\./)
  assert.equal(returned.hash.includes(token),false)
  assert.equal(data.size,0)
  rememberCheckInLink(returned.hash)
  assert.equal(pendingCheckInLink()?.lessonId,lessonId)
  assert.equal(pendingCheckInLink()?.token,undefined)
})
