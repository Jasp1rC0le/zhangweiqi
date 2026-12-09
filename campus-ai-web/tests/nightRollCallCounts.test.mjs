import test from 'node:test'
import assert from 'node:assert/strict'
import { summarizeNightClasses, validNightCounts } from '../src/utils/nightRollCallCounts.js'

const current = '2026-12-02'
const empty = { expected: 0, signed: 0, excused: 0, waiting: 0, unconfirmed: 0, contacted: 0 }
test('summary uses a newer selected roster only for its own round and preserves all date scopes', () => {
  const first = { ...empty, expected: 4, signed: 1, excused: 1, waiting: 2 }
  const updated = { ...first, signed: 2, waiting: 1 }
  const carried = { ...empty, expected: 2, unconfirmed: 1, contacted: 1 }
  const classes = [
    { round: { id: 'a', date: current }, counts: first },
    { round: { id: 'b', date: '2026-12-01' }, counts: carried },
    { round: null, counts: empty },
  ]
  const summary = summarizeNightClasses(classes, current, 'a', updated)
  assert.deepEqual(summary, { expected: 6, signed: 2, excused: 1, waiting: 1, unconfirmed: 1, contacted: 1, rounds: 2, includesPreviousDate: true })
  assert.equal(summarizeNightClasses(classes, current, 'another', updated).signed, 1)
  assert.equal(summarizeNightClasses([{round: null, counts: empty}], current, null, empty).rounds, 0)
})
test('incomplete, inconsistent or negative person counts cannot render as a confirmed zero', () => {
  assert.equal(validNightCounts(empty), true)
  assert.equal(validNightCounts(undefined), false)
  assert.equal(validNightCounts({ ...empty, signed: 1 }), false)
  assert.equal(validNightCounts({ ...empty, waiting: -1, contacted: 1 }), false)
})

