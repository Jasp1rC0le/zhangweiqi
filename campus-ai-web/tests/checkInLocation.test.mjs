import assert from 'node:assert/strict'
import test from 'node:test'
import { readCheckInPosition } from '../src/utils/checkInLocation.js'

function positionFixture() {
  const cleared = []
  const watches = []
  const geolocation = {
    watchPosition(onPosition, onError, options) {
      assert.deepEqual(options, { enableHighAccuracy: true, timeout: 12_000, maximumAge: 0 })
      return watches.push({ accept: onPosition, fail: onError }) - 1
    },
    clearWatch(id) { cleared.push(id) },
  }
  return {
    geolocation,
    cleared,
    watches,
    update(accuracy, index = watches.length - 1, timestamp = Date.now()) {
      watches[index].accept({ coords: { latitude: 39, longitude: 117, accuracy }, timestamp })
    },
    report(error, index = watches.length - 1) { watches[index].fail(error) },
  }
}

test('location waits for a reading within the server accuracy limit and stops watching after success', async () => {
  const fixture = positionFixture()
  const request = new AbortController()
  let warnings = 0
  const position = readCheckInPosition(fixture.geolocation, request.signal, {
    waitMs: 1000, onLowAccuracy: () => { warnings++ },
  })
  fixture.update(180)
  fixture.update(125)
  fixture.update(20)
  fixture.report({ code: 2 })
  assert.equal(warnings, 1)
  assert.deepEqual(fixture.cleared, [])
  fixture.update(5)
  assert.deepEqual(await position, { latitude: 39, longitude: 117, accuracy: 5 })
  request.abort()
  assert.deepEqual(fixture.cleared, [0])
})

test('location refines a usable but coarse first fix when a more accurate reading follows', async () => {
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 5000 })
  fixture.update(16)
  assert.deepEqual(fixture.cleared, [])
  fixture.update(5)
  assert.deepEqual(await position, { latitude: 39, longitude: 117, accuracy: 5 })
  assert.deepEqual(fixture.cleared, [0])
})

test('an accurate old fix waits for a reading acquired during the active watch', async () => {
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 5000 })
  fixture.update(5, 0, Date.now() - 60_000)
  assert.deepEqual(fixture.cleared, [])
  fixture.update(5)
  assert.deepEqual(await position, { latitude: 39, longitude: 117, accuracy: 5 })
  assert.deepEqual(fixture.cleared, [0])
})

test('missing and future acquisition times trigger a new watch without accepting a retired fix', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 10_000 })
  const fixture = positionFixture()
  let retries = 0
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, {
    waitMs: 5000, onRetry: () => { retries++ },
  })
  fixture.watches[0].accept({ coords: { latitude: 39, longitude: 117, accuracy: 5 } })
  fixture.update(4, 0, Date.now() + 5000)
  assert.equal(retries, 1)
  mock.timers.tick(1000)
  assert.deepEqual(fixture.cleared, [0])
  fixture.update(3, 0)
  fixture.update(5, 1, Date.now() - 1000)
  fixture.update(5)
  assert.equal((await position).accuracy, 5)
  assert.deepEqual(fixture.cleared, [0, 1])
})

test('the positioning budget ends with a distinct error when only old fixes arrive', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 20_000 })
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 800 })
  fixture.update(4, 0, Date.now() - 10_000)
  mock.timers.tick(800)
  await assert.rejects(position, { name: 'FreshPositionError' })
  assert.deepEqual(fixture.cleared, [0])
})

test('positioning waits when the first fix exceeds the round-specific accuracy limit', async () => {
  const fixture = positionFixture()
  const request = new AbortController()
  let refinements = 0
  const position = readCheckInPosition(fixture.geolocation, request.signal, {
    waitMs: 5000, maxAccuracyMeters: 12, onLowAccuracy: () => { refinements++ },
  })
  fixture.update(25)
  fixture.update(16)
  assert.deepEqual(fixture.cleared, [])
  assert.equal(refinements, 1)
  fixture.update(5)
  assert.deepEqual(await position, { latitude: 39, longitude: 117, accuracy: 5 })
  assert.deepEqual(fixture.cleared, [0])
})

test('the positioning deadline never returns an unusable fix for the active round', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout'] })
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, {
    waitMs: 15, maxAccuracyMeters: 20,
  })
  fixture.update(25)
  mock.timers.tick(15)
  await assert.rejects(position, { name: 'AccuracyError' })
  assert.deepEqual(fixture.cleared, [0])
})

test('clock correction during positioning leaves time for a more accurate reading', async ({ mock }) => {
  mock.timers.enable({ apis: ['Date'], now: 1000 })
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 5000 })
  mock.timers.setTime(361_000)
  fixture.update(65)
  assert.deepEqual(fixture.cleared, [])
  fixture.update(5)
  assert.deepEqual(await position, { latitude: 39, longitude: 117, accuracy: 5 })
  assert.deepEqual(fixture.cleared, [0])
})

test('location uses the best usable reading in time to submit', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 0 })
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 1500 })
  fixture.update(18)
  mock.timers.tick(250)
  fixture.update(14)
  mock.timers.tick(250)
  assert.deepEqual(await position, { latitude: 39, longitude: 117, accuracy: 14 })
  assert.deepEqual(fixture.cleared, [0])
})

test('cancelling location ignores readings delivered after the watch stops', async () => {
  const fixture = positionFixture()
  const request = new AbortController()
  const position = readCheckInPosition(fixture.geolocation, request.signal, { waitMs: 5000 })
  fixture.update(66)
  request.abort()
  fixture.update(12)
  await assert.rejects(position, { name: 'AbortError' })
  assert.deepEqual(fixture.cleared, [0])
})

test('permission denial stops the location watch immediately', async () => {
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 1000 })
  const denial = { code: 1 }
  fixture.report(denial)
  await assert.rejects(position, error => error === denial)
  assert.deepEqual(fixture.cleared, [0])
})

test('a temporary first error can recover on its current watch before restarting', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout'] })
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 5000 })
  fixture.report({ code: 2 })
  mock.timers.tick(300)
  fixture.update(5)
  assert.equal((await position).accuracy, 5)
  mock.timers.tick(2000)
  assert.equal(fixture.watches.length, 1)
  assert.deepEqual(fixture.cleared, [0])
})

test('a silent watch after an acquisition timeout is restarted within the same budget', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout'] })
  const fixture = positionFixture()
  let notified = 0
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, {
    waitMs: 6000, maxAccuracyMeters: 20, onRetry: () => { notified++ },
  })
  fixture.report({ code: 3 })
  assert.equal(notified, 1)
  mock.timers.tick(1000)
  assert.deepEqual(fixture.cleared, [0])
  fixture.update(1, 0)
  fixture.update(25)
  fixture.update(5)
  assert.equal((await position).accuracy, 5)
  assert.deepEqual(fixture.cleared, [0, 1])
})

test('cancelling while a location retry is scheduled never starts another watch', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout'] })
  const fixture = positionFixture()
  const request = new AbortController()
  const position = readCheckInPosition(fixture.geolocation, request.signal, { waitMs: 6000 })
  fixture.report({ code: 2 })
  request.abort()
  await assert.rejects(position, { name: 'AbortError' })
  mock.timers.tick(4000)
  assert.equal(fixture.watches.length, 1)
  assert.deepEqual(fixture.cleared, [0])
})

test('a temporary error close to the deadline ends without another acquisition', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout'] })
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 1800 })
  const failure = { code: 2 }
  fixture.report(failure)
  mock.timers.tick(1800)
  await assert.rejects(position, value => value === failure)
  assert.equal(fixture.watches.length, 1)
  assert.deepEqual(fixture.cleared, [0])
})

test('the class deadline stops a location watch that only reports coarse readings', async ({ mock }) => {
  mock.timers.enable({ apis: ['setTimeout'] })
  const fixture = positionFixture()
  const position = readCheckInPosition(fixture.geolocation, new AbortController().signal, { waitMs: 15 })
  fixture.update(160)
  mock.timers.tick(15)
  await assert.rejects(position, { name: 'AccuracyError' })
  assert.deepEqual(fixture.cleared, [0])
})
