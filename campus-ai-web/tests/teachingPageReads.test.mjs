import test from 'node:test'
import assert from 'node:assert/strict'
import { setImmediate } from 'node:timers'
import { createTeachingPageReads } from '../src/api/teachingPageReads.js'

test('switching panels shares a read while canceling only the old caller', async () => {
  const reads = createTeachingPageReads()
  const first = new AbortController()
  let calls = 0
  let complete
  const load = () => { calls++; return new Promise(resolve => { complete = resolve }) }
  const old = reads.read('notices', load, first.signal)
  const current = reads.read('notices', load)
  first.abort()
  await assert.rejects(old, { name: 'AbortError' })
  complete(['current notice'])
  assert.deepEqual(await current, ['current notice'])
  assert.equal(calls, 1)
  assert.equal(await reads.read('notices', async () => 'updated'), 'updated')
})

test('admission backoff shares Retry-After with subsequent reads', async () => {
  const reads = createTeachingPageReads()
  let firstAt
  const attempts = []
  const primary = reads.read('attendance', async () => {
    attempts.push(Date.now())
    if (attempts.length === 1) {
      firstAt = attempts[0]
      throw Object.assign(new Error('Too many reads'), { response: { status: 429, headers: { 'retry-after': '1' } } })
    }
    return ['attendance']
  })
  await new Promise(resolve => setImmediate(resolve))
  const notices = reads.read('notices', async () => {
    assert.ok(Date.now() - firstAt >= 990)
    return ['notice']
  })
  assert.deepEqual(await Promise.all([primary, notices]), [['attendance'], ['notice']])
  assert.equal(attempts.length, 2)
  assert.ok(attempts[1] - attempts[0] >= 990)
})

test('writes expire cached data and session reset cancels old private reads', async () => {
  const reads = createTeachingPageReads()
  assert.equal(await reads.read('capabilities', async () => 'old', undefined, 6000), 'old')
  assert.equal(await reads.read('capabilities', async () => 'another', undefined, 6000), 'old')
  reads.invalidate()
  assert.equal(await reads.read('capabilities', async () => 'new', undefined, 6000), 'new')
  let complete
  const oldSession = reads.read('scope', () => new Promise(resolve => { complete = resolve }))
  await new Promise(resolve => setImmediate(resolve))
  reads.reset()
  complete('old session')
  await assert.rejects(oldSession, { name: 'AbortError' })
  assert.equal(await reads.read('capabilities', async () => 'current'), 'current')
})
