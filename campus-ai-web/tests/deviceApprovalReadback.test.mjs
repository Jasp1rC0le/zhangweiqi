import test from 'node:test'
import assert from 'node:assert/strict'
import { deviceApprovalReadbackFor } from '../src/utils/deviceApprovalReadback.js'

const id = number => `00000000-0000-4000-8000-${String(number).padStart(12, '0')}`
const teacher = { id: 42, schoolId: 1 }
const storageKey = 'campthink-device-approval-readback-v1'

function browserFixture() {
  const values = new Map()
  let revision = 'first-session'
  const browser = {
    localStorage: { getItem: () => revision },
    sessionStorage: {
      getItem: key => values.get(key),
      setItem: (key, value) => values.set(key, value),
      removeItem: key => values.delete(key),
    },
  }
  return { browser, values, rotate: () => { revision = 'next-session' } }
}

test('recover the precise approval after reload and resolve it independently of another lesson or night round', () => {
  const { browser, values } = browserFixture()
  const classroom = deviceApprovalReadbackFor(teacher, 'classroom', id(1), browser)
  const night = deviceApprovalReadbackFor(teacher, 'night', id(2), browser)
  const saved = classroom.remember(id(3), id(4))
  night.remember(id(5), id(2))
  const reloaded = deviceApprovalReadbackFor(teacher, 'classroom', id(1), browser)
  assert.deepEqual(reloaded.load(), saved)
  assert.equal(night.load().requestId, id(5))
  assert.deepEqual(Object.keys(JSON.parse(values.get(storageKey)).pending[0]),
    ['kind', 'contextId', 'requestId', 'roundId', 'sentAt'])
  reloaded.resolve(id(5))
  assert.equal(reloaded.load().requestId, id(3))
  reloaded.resolve(id(3))
  assert.equal(classroom.load(), null)
  assert.equal(night.load().requestId, id(5))
})

test('receipts remain scoped to the original account, school and session and expire after 15 minutes', () => {
  const { browser, rotate } = browserFixture()
  let time = 100_000
  const scoped = user => deviceApprovalReadbackFor(user, 'classroom', id(1), browser, () => time)
  const firstSession = scoped(teacher)
  firstSession.remember(id(2), id(3))
  assert.equal(scoped({ ...teacher, id: 43 }).load(), null)
  assert.equal(scoped({ ...teacher, schoolId: 2 }).load(), null)
  time += 15 * 60 * 1000
  assert.equal(scoped(teacher).load(), null)
  firstSession.remember(id(4), id(5))
  rotate()
  const secondSession = scoped(teacher)
  assert.equal(secondSession.load(), null)
  secondSession.remember(id(6), id(7))
  firstSession.resolve(id(6))
  assert.equal(secondSession.load().requestId, id(6))
})

test('invalid data is discarded and a blocked store can still use the current page', () => {
  const { browser, values } = browserFixture()
  const night = deviceApprovalReadbackFor(teacher, 'night', id(1), browser)
  assert.equal(night.remember(id(2), id(3)), null)
  night.remember(id(2), id(1))
  const record = JSON.parse(values.get(storageKey))
  record.pending[0].requestId = 'not-a-request'
  values.set(storageKey, JSON.stringify(record))
  assert.equal(night.load(), null)

  browser.sessionStorage.setItem = () => { throw new Error('Storage blocked') }
  night.remember(id(4), id(1))
  assert.equal(night.load().requestId, id(4))
  night.resolve(id(4))
  assert.equal(night.load(), null)
})
