import test from 'node:test'
import assert from 'node:assert/strict'
import geo from '../public/run-route/vendor/geographiclib-geodesic.mjs'
import {
  METRES,
  SECONDS,
  SPEED,
  courseFrom,
  oval,
  makeGPX,
  point,
  sample,
  readPoint,
  closeStroke,
  parsePlan,
} from '../public/run-route/course.mjs'

const earth = geo.Geodesic.WGS84
const distance = (a, b) => earth.Inverse(a.lat, a.lon, b.lat, b.lon).s12
const close = (a, b, tolerance) => assert.ok(Math.abs(a - b) < tolerance, `${a} differs from ${b}`)

function checkExport(course) {
  const xml = makeGPX(course, new Date('2026-12-02T00:00:00Z'))
  const nodes = [
    ...xml.matchAll(/<trkpt lat="([^"]+)" lon="([^"]+)"><time>([^<]+)<\/time><\/trkpt>/g),
  ].map(([, lat, lon, t]) => ({ lat: Number(lat), lon: Number(lon), ms: Date.parse(t) }))
  assert.ok(nodes.length > 2)
  let total = 0
  for (let i = 1; i < nodes.length; i++) {
    const dt = (nodes[i].ms - nodes[i - 1].ms) / 1000
    const d = distance(nodes[i - 1], nodes[i])
    assert.ok(dt > 0 && dt <= 2.001)
    // GPX times are rounded to a millisecond and coordinates to nine decimal places.
    close(d, dt * course.plan.speed, Math.max(0.004, course.plan.speed * 0.0012))
    total += d
  }
  close(total, course.plan.metres, 0.03)
  assert.equal(nodes.at(-1).ms - nodes[0].ms, Math.round(course.plan.duration * 1000))
}

test('four 400 m laps close at 2, 4, 6 and 8 minutes over several latitudes and at the date line', () => {
  for (const [lat, lon, axis] of [
    [0, 0, 0],
    [39, 117, 90],
    [-35, -179.9999, 41],
    [76, 22, 135],
    [89.999, 179, 18],
  ]) {
    const run = courseFrom(oval(point(lat, lon), axis))
    close(run.sourceMetres, 400, 0.0001)
    assert.equal(run.closed, true)
    for (let lap = 0; lap <= 4; lap++) {
      const p = sample(run, 120 * lap)
      close(distance(p, run.segments[0].a), 0, 0.0001)
      assert.equal(p.distance, lap * 400)
    }
    checkExport(run)
  }
})

test('an open route reverses at its endpoint and a long route stops at 1600 m', () => {
  const a = point(12.5, 179.9999)
  for (const length of [200, 731.7, 4500, 1.01]) {
    const b = earth.Direct(a.lat, a.lon, 63, length)
    const run = courseFrom([a, a, point(b.lat2, b.lon2)])
    assert.equal(run.closed, false)
    checkExport(run)
    if (length < METRES)
      close(distance(sample(run, length / SPEED), point(b.lat2, b.lon2)), 0, 0.0001)
    if (length > METRES) close(distance(sample(run, SECONDS), a), METRES, 0.0001)
    assert.equal(sample(run, SECONDS + 1).distance, METRES)
    assert.equal(sample(run, -1).distance, 0)
  }
})

test('a closed imported route preserves its corners, order and repeated laps', () => {
  const a = point(44.3, -90.8)
  const run = courseFrom([a, point(44.301, -90.8), point(44.301, -90.799), a])
  assert.equal(run.closed, true)
  close(distance(sample(run, run.sourceMetres / SPEED), a), 0, 0.0001)
  checkExport(run)
})

test('input validation rejects missing or non-geographic points before generating a route', () => {
  assert.deepEqual(readPoint(' -90， 180 '), point(-90, 180))
  for (const input of ['', '91,0', '0,-181', 'NaN,0', '12,', '12,0,9'])
    assert.throws(() => readPoint(input))
  assert.throws(() => courseFrom([point(0, 0), point(0, 0)]))
  assert.throws(() => courseFrom([point(0, 0), point(0.000001, 0)]))
})

test('finishing a hand-drawn loop continues in order and stops exactly at a custom distance and pace', () => {
  const stroke = [
    point(35, 120),
    point(35.0004, 120.0005),
    point(35.0009, 120.0001),
    point(35.0006, 119.9997),
  ]
  const closed = closeStroke(stroke)
  assert.deepEqual(closed[0], closed.at(-1))
  for (const [km, pace] of [
    ['0.777', '4:30'],
    ['0.02', '6:00'],
    ['2,4', '5'],
  ]) {
    const p = parsePlan(km, pace),
      c = courseFrom(closed, p)
    assert.equal(c.closed, true)
    assert.equal(sample(c, p.duration + 2).distance, p.metres)
    checkExport(c)
  }
  assert.throws(() => closeStroke([stroke[0], stroke[1], stroke[0]]))
  for (const [km, pace] of [
    ['0', '5:00'],
    ['1.6', '5:60'],
    ['1', '0:00'],
    ['NaN', '5:00'],
  ])
    assert.throws(() => parsePlan(km, pace))
})
