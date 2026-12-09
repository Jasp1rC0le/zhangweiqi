import test from 'node:test'
import assert from 'node:assert/strict'
import {
  checkInReadbackFor, createCheckInReadback, clearCheckInReadback, nightCheckInReadbackFor,
  prepareCheckInReauthentication, takeCheckInReauthentication, restoreCheckInReadback,
} from '../src/utils/checkInReadback.js'

const first = '00000000-0000-0000-0000-000000000001'
const second = '00000000-0000-0000-0000-000000000002'
const user = { id: 42, schoolId: 1 }
const classroomKey = 'campthink-check-in-readback-v1'
const nightKey = 'campthink-night-check-in-readback-v1'

function fixture() {
  const records = new Map()
  let revision = 'first-session'
  const browser = {
    localStorage: { getItem: () => revision },
    sessionStorage: {
      getItem: key => records.get(key),
      setItem: (key, value) => { records.set(key, value) },
      removeItem: key => { records.delete(key) },
    },
  }
  return { browser, saved: (key = classroomKey) => records.get(key), rotate: () => { revision = 'next-session' } }
}

test('night readback survives reload with only a round reference and clears across session changes', () => {
  const { browser, rotate } = fixture()
  checkInReadbackFor(user, browser).remember(first)
  nightCheckInReadbackFor(user, browser).remember(second)
  assert.equal(checkInReadbackFor(user, browser).latest(), first)
  assert.equal(nightCheckInReadbackFor(user, browser).latest(), second)
  const marker = JSON.parse(browser.sessionStorage.getItem(nightKey))
  assert.deepEqual(marker.pending, [{ lessonId: second, sentAt: marker.pending[0].sentAt }])
  assert.equal(nightCheckInReadbackFor({ ...user, id: 43 }, browser).latest(), '')
  nightCheckInReadbackFor(user, browser).remember(second)
  rotate()
  assert.equal(nightCheckInReadbackFor(user, browser).latest(), '')
  nightCheckInReadbackFor(user, browser).remember(second)
  clearCheckInReadback(browser)
  assert.equal(nightCheckInReadbackFor(user, browser).latest(), '')
})

test('a reload recovers only recent lesson references and resolving one preserves the other', () => {
  const { browser, saved } = fixture()
  const original = checkInReadbackFor(user, browser)
  original.remember(first)
  original.remember(second)
  assert.deepEqual(JSON.parse(saved()).pending.map(entry => Object.keys(entry)), [
    ['lessonId', 'sentAt'], ['lessonId', 'sentAt'],
  ])
  const reloaded = checkInReadbackFor(user, browser)
  assert.equal(reloaded.latest(), second)
  assert.equal(reloaded.has(first), true)
  reloaded.resolve(second)
  assert.equal(checkInReadbackFor(user, browser).latest(), first)
  reloaded.resolve(first)
  assert.equal(saved(), undefined)
})

test('another account or a new session does not recover the old lesson', () => {
  const { browser, saved, rotate } = fixture()
  checkInReadbackFor(user, browser).remember(first)
  assert.equal(checkInReadbackFor({ id: 43, schoolId: 1 }, browser).latest(), '')
  assert.equal(saved(), undefined)
  checkInReadbackFor(user, browser).remember(first)
  rotate()
  assert.equal(checkInReadbackFor(user, browser).latest(), '')
  assert.equal(saved(), undefined)
})

test('reauthentication recovers both check-in kinds for the same account with their original expiry', () => {
  const { browser, saved, rotate } = fixture()
  checkInReadbackFor(user, browser).remember(first)
  nightCheckInReadbackFor(user, browser).remember(second)
  const original = JSON.parse(saved()).pending[0]
  const originalNight = JSON.parse(saved(nightKey)).pending[0]
  prepareCheckInReauthentication('42:1', browser)
  assert.equal(JSON.parse(saved()).reauthentication, true)
  assert.equal(JSON.parse(saved(nightKey)).reauthentication, true)
  assert.equal(checkInReadbackFor(user, browser).latest(), '')
  assert.equal(nightCheckInReadbackFor(user, browser).latest(), '')
  const pending = takeCheckInReauthentication(user, browser)
  assert.deepEqual(pending.get(classroomKey), [original])
  assert.deepEqual(pending.get(nightKey), [originalNight])
  assert.equal(saved(), undefined)
  assert.equal(saved(nightKey), undefined)
  rotate()
  restoreCheckInReadback(user, pending, browser)
  const rebound = JSON.parse(saved())
  assert.deepEqual(JSON.parse(rebound.scope), ['1', '42', 'next-session'])
  assert.deepEqual(rebound.pending, [original])
  assert.equal(rebound.reauthentication, undefined)
  assert.equal(checkInReadbackFor(user, browser).latest(), first)
  assert.deepEqual(JSON.parse(saved(nightKey)), { scope: rebound.scope, pending: [originalNight] })
  assert.equal(nightCheckInReadbackFor(user, browser).latest(), second)
})

test('a night-only marker survives login and keeps its original expiry during reauthentication', t => {
  t.mock.timers.enable({ apis: ['Date'], now: 100_000 })
  const { browser, saved, rotate } = fixture()
  nightCheckInReadbackFor(user, browser).remember(second)
  prepareCheckInReauthentication('42:1', browser)
  assert.equal(JSON.parse(saved(nightKey)).reauthentication, true)
  const pending = takeCheckInReauthentication(user, browser)
  assert.equal(pending.size, 1)
  rotate()
  t.mock.timers.tick(15 * 60 * 1000)
  restoreCheckInReadback(user, pending, browser)
  assert.equal(saved(nightKey), undefined)
  assert.equal(nightCheckInReadbackFor(user, browser).latest(), '')
})

test('switching accounts, crossing schools or clearing the session discards the recovery', () => {
  const { browser, saved } = fixture()
  for (const changed of [{ id: 43, schoolId: 1 }, { id: 42, schoolId: 2 }]) {
    checkInReadbackFor(user, browser).remember(first)
    nightCheckInReadbackFor(user, browser).remember(second)
    prepareCheckInReauthentication('42:1', browser)
    assert.equal(takeCheckInReauthentication(changed, browser).size, 0)
    assert.equal(saved(), undefined)
    assert.equal(saved(nightKey), undefined)
    assert.equal(takeCheckInReauthentication(user, browser).size, 0)
  }
  checkInReadbackFor(user, browser).remember(first)
  nightCheckInReadbackFor(user, browser).remember(second)
  prepareCheckInReauthentication('42:1', browser)
  clearCheckInReadback(browser)
  assert.equal(takeCheckInReauthentication(user, browser).size, 0)
})

test('invalid and expired lesson markers are ignored, an unavailable store retains in-page recovery', () => {
  const { browser, saved } = fixture()
  let time = 10_000
  const readback = createCheckInReadback(browser.sessionStorage, 'test-owner', () => time)
  readback.remember('teacher-password')
  assert.equal(saved(), undefined)
  readback.remember(first)
  time += 15 * 60 * 1000
  assert.equal(createCheckInReadback(browser.sessionStorage, 'test-owner', () => time).latest(), '')
  assert.equal(saved(), undefined)
  const restricted = checkInReadbackFor(user, {
    get localStorage() { throw new Error('storage unavailable') },
  })
  restricted.remember(second)
  assert.equal(restricted.latest(), second)
})
