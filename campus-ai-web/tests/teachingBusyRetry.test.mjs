import assert from 'node:assert/strict'
import test from 'node:test'
import { setTimeout as delay } from 'node:timers/promises'
import { retryBusyTeaching } from '../src/api/teachingRetry.js'

function serviceBusy(status = 503, retryAfter = '0.01') {
  return { response: { status, headers: { 'retry-after': retryAfter } } }
}

function admissionRejected(retryAfter) {
  const failure = serviceBusy(503, retryAfter)
  failure.response.headers['x-campthink-teaching-admission'] = 'rejected'
  return failure
}

test('a classroom request can recover after three consecutive busy responses', async t => {
  t.mock.method(Math, 'random', () => 0)
  let attempts = 0
  let waits = 0
  const answer = await retryBusyTeaching(async () => {
    if (++attempts <= 3) throw admissionRejected()
    return 'recorded'
  }, undefined, { withinMs: 2000, onWait: () => waits++ })
  assert.equal(answer, 'recorded')
  assert.equal(attempts, 4)
  assert.equal(waits, 3)
})

test('the general teaching read still stops after two retries', async t => {
  t.mock.method(Math, 'random', () => 0)
  const rejection = serviceBusy()
  let attempts = 0
  await assert.rejects(retryBusyTeaching(async () => {
    attempts++
    throw rejection
  }, undefined, { readOnly: true }), error => error === rejection)
  assert.equal(attempts, 3)
})

test('a short connection failure can be recovered on the classroom desk read', async t => {
  t.mock.method(Math, 'random', () => 0)
  const failure = new Error('connection interrupted', { cause: 'synthetic' })
  failure.code = 'ERR_NETWORK'
  let attempts = 0
  const answer = await retryBusyTeaching(async () => {
    if (++attempts === 1) throw failure
    return 'desk'
  }, undefined, { readOnly: true, withinMs: 3000 })
  assert.equal(answer, 'desk')
  assert.equal(attempts, 2)
})

test('transient gateway responses recover on classroom reads with a deadline', async t => {
  t.mock.method(Math, 'random', () => 0)
  await Promise.all([502, 504].map(async status => {
    let attempts = 0
    const answer = await retryBusyTeaching(async () => {
      if (++attempts === 1) throw serviceBusy(status, '')
      return 'desk'
    }, undefined, { readOnly: true, withinMs: 3000 })
    assert.equal(answer, 'desk')
    assert.equal(attempts, 2)
  }))
})

test('the helper never retries a refused or uncertain write', async () => {
  for (const failure of [serviceBusy(429), serviceBusy(409), serviceBusy(408), serviceBusy(503, '2'),
    serviceBusy(503, ''), serviceBusy(502), serviceBusy(504), { code: 'ERR_NETWORK' }]) {
    let attempts = 0
    await assert.rejects(retryBusyTeaching(async () => {
      attempts++
      throw failure
    }, undefined, { withinMs: 1500 }), error => error === failure)
    assert.equal(attempts, 1)
  }
})

test('the retry respects expiry and context changes', async t => {
  t.mock.method(Math, 'random', () => 0)
  const rejection = admissionRejected()
  let attempts = 0
  const request = async () => {
    attempts++
    throw rejection
  }
  await assert.rejects(retryBusyTeaching(request, undefined, { withinMs: 1 }), error => error === rejection)
  assert.equal(attempts, 1)

  let current = true
  await assert.rejects(retryBusyTeaching(request, undefined, {
    withinMs: 1500, onWait: () => { current = false }, isCurrent: () => current,
  }), error => error === rejection)
  assert.equal(attempts, 2)
})

test('optional retry jitter fits into a valid QR window', async t => {
  t.mock.method(Math, 'random', () => 0.6)
  let attempts = 0
  const answer = await retryBusyTeaching(async () => {
    if (++attempts === 1) throw serviceBusy()
    return 'admitted'
  }, undefined, { readOnly: true, withinMs: 240 })
  assert.equal(answer, 'admitted')
  assert.equal(attempts, 2)
})

test('a log-out aborts the waiting request before it can submit again', async () => {
  const controller = new AbortController()
  const reason = new Error('session changed')
  let attempts = 0
  await assert.rejects(retryBusyTeaching(async () => {
    attempts++
    throw admissionRejected('1')
  }, controller.signal, {
    withinMs: 3000, onWait: () => controller.abort(reason),
  }), error => error === reason)
  assert.equal(attempts, 1)
})

test('a mutation whose response times out is cancelled and is never retried', async () => {
  let attempts = 0
  await assert.rejects(retryBusyTeaching(async signal => {
    attempts++
    // The transport cannot distinguish a stalled response from a request that never arrived.
    return delay(200, 'late receipt', { signal })
  }, undefined, { withinMs: 1500, responseMs: 25 }), { name: 'TimeoutError' })
  assert.equal(attempts, 1)
})

test('a short QR window also limits the in-flight request', async () => {
  await assert.rejects(retryBusyTeaching(signal => delay(200, 'late receipt', { signal }), undefined,
    { withinMs: 35, responseMs: 1500 }), { name: 'TimeoutError' })
})

test('an already sent QR submission can receive its response after the last time to submit', async () => {
  const answer = await retryBusyTeaching(signal => delay(50, 'recorded', { signal }), undefined,
    { withinMs: 20, responseMs: 500, waitForInFlightResponse: true })
  assert.equal(answer, 'recorded')
})

test('a busy response received after QR expiry never starts another submission', async () => {
  const failure = admissionRejected()
  let attempts = 0
  await assert.rejects(retryBusyTeaching(async signal => {
    attempts++
    await delay(50, undefined, { signal })
    throw failure
  }, undefined, { withinMs: 20, responseMs: 500, waitForInFlightResponse: true }), error => error === failure)
  assert.equal(attempts, 1)
})

test('the request deadline still cancels a stalled transport when composite signals are unavailable', async t => {
  const support = Object.getOwnPropertyDescriptor(AbortSignal, 'any')
  Object.defineProperty(AbortSignal, 'any', { ...support, value: undefined })
  t.after(() => Object.defineProperty(AbortSignal, 'any', support))
  const controller = new AbortController()
  await assert.rejects(retryBusyTeaching(signal => delay(200, 'late receipt', { signal }), controller.signal,
    { withinMs: 1500, responseMs: 25 }), { name: 'TimeoutError' })
})

test('a session change wins over the deadline and aborts the in-flight request', async () => {
  const controller = new AbortController()
  const reason = new Error('session changed')
  const request = retryBusyTeaching(signal => delay(100, 'late receipt', { signal }), controller.signal,
    { withinMs: 1500, responseMs: 500 })
  controller.abort(reason)
  await assert.rejects(request, error => error === reason)
})
