import assert from 'node:assert/strict'
import test from 'node:test'
import { appendPatternDots, dotsAlongSegment, patternPoints } from '../src/utils/checkInPattern.js'

const point = dot => patternPoints[dot - 1]

test('a diagonal drag can graze a neighboring cell without selecting its dot', () => {
  const detour = { x: 30, y: 35 }
  const route = [point(1), detour, point(5), point(9), point(8)]
  const crossings = route.slice(1).flatMap((end, index) => dotsAlongSegment(route[index], end))
  assert.deepEqual(appendPatternDots([1], crossings), [1, 5, 9, 8])
  assert.ok(!crossings.includes(4))
})

test('one fast sample includes all crossed dots in both directions', () => {
  assert.deepEqual(dotsAlongSegment(point(1), point(3)), [1, 2, 3])
  assert.deepEqual(dotsAlongSegment(point(9), point(1)), [9, 5, 1])
})

test('motion past the edge and a stationary pointer leave the board alone', () => {
  assert.deepEqual(dotsAlongSegment({ x: 0, y: 0 }, { x: 100, y: 0 }), [])
  assert.deepEqual(dotsAlongSegment(point(5), point(5)), [])
})

test('taps and drags preserve midpoint rules without adding a dot twice', () => {
  const previous = [1]
  assert.deepEqual(appendPatternDots(previous, [3, 3, 9, 2]), [1, 2, 3, 6, 9])
  assert.deepEqual(previous, [1])
})
