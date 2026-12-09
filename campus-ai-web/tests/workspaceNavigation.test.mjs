import test from 'node:test'
import assert from 'node:assert/strict'
import { createBottomNavigationDrag, primaryNavigation, workspaceTools, workspaceToolsPlacement } from '../src/utils/workspaceNavigation.js'
import { isAdministrator } from '../src/utils/adminAccess.js'

test('daily sidebar contains exactly the three attendance destinations in order', () => {
  assert.deepEqual(
    primaryNavigation.map((item) => item.label),
    ['AI助手', '课表', '考勤'],
  )
  assert.deepEqual(
    primaryNavigation.map((item) => item.path),
    ['/chat', '/timetable', '/zhongde-attendance'],
  )
})
test('secondary workspaces remain discoverable without duplicate navigation', () => {
  assert.deepEqual(
    workspaceTools.map((item) => item.name),
    ['account', 'feedback'],
  )
  const all = [...primaryNavigation, ...workspaceTools]
  assert.equal(new Set(all.map((item) => item.path)).size, 5)
  assert.ok(all.every((item) => item.label && item.icon && item.path.startsWith('/')))
  assert.ok(Object.isFrozen(primaryNavigation) && Object.isFrozen(workspaceTools))
})
test('navigation cleanup grants no administrator access to ordinary accounts', () => {
  for (const role of ['STUDENT', 'TEACHER', '', null, undefined])
    assert.equal(isAdministrator({ role }), false)
  assert.equal(isAdministrator({ role: 'ADMIN' }), true)
  assert.ok([...primaryNavigation, ...workspaceTools].every((item) => item.name !== 'admin'))
})

test('tools stay inside narrow and wide viewports even when the trigger is inset', () => {
  for (const width of [320, 360, 390, 768, 1440]) {
    for (const anchorRight of [width - 14, width - 60, 80]) {
      const style = workspaceToolsPlacement(width, 720, anchorRight, 56)
      const right = parseFloat(style.right)
      const left = width - right - Math.min(300, width - 24)
      assert.ok(left >= 12 && right >= 12, `${width}px viewport must retain both gutters`)
      assert.equal(style.top, '64px')
      assert.equal(style.maxHeight, '640px')
    }
  }
  assert.equal(workspaceToolsPlacement(320, 100, 300, 90).maxHeight, '0px')
})

function railGesture(active = 'timetable', reduced = false) {
  const changes = []
  const styles = new Map(), attributes = new Set(), frames = new Map()
  const rail = {
    dataset: { active }, captured: undefined,
    querySelector: () => ({ getBoundingClientRect: () => ({ width: 88 }) }),
    setPointerCapture(id) { this.captured = id },
    style: { setProperty: (name, value) => styles.set(name, value), removeProperty: name => styles.delete(name) },
    setAttribute: name => attributes.add(name), removeAttribute: name => attributes.delete(name),
  }
  let sequence = 0
  const gesture = createBottomNavigationDrag(async item => {
    changes.push(item.name)
    rail.dataset.active = item.name
  }, {
    performance: { now: () => 350 },
    matchMedia: () => ({ matches: reduced }),
    requestAnimationFrame(callback) { frames.set(++sequence, callback); return sequence },
    cancelAnimationFrame: id => frames.delete(id),
  })
  function pointer(type, x, y, target = rail) {
    gesture[type]({ currentTarget: rail, target, pointerId: 1, isPrimary: true, clientX: x, clientY: y, button: 0 })
  }
  function click(detail) {
    let consumed = false
    gesture.click({ detail, preventDefault() {}, stopImmediatePropagation() { consumed = true } })
    return consumed
  }
  const flushFrame = () => { for (const [id, callback] of frames) { frames.delete(id); callback() } }
  return { changes, pointer, click, rail, styles, attributes, flushFrame }
}

test('a rail drag follows the pointer and selects the destination in the physical direction', async () => {
  const fixture = railGesture('teaching')
  fixture.pointer('start', 280, 820)
  fixture.pointer('move', 236, 823)
  fixture.pointer('lostCapture', 236, 823, {})
  fixture.flushFrame()
  assert.equal(fixture.rail.captured, 1)
  assert.equal(fixture.styles.get('--rail-drag-index'), '1.5')
  assert.equal(fixture.attributes.has('data-rail-dragging'), true)
  fixture.pointer('end', 238, 824)
  assert.deepEqual(fixture.changes, ['timetable'])
  assert.equal(fixture.styles.get('--rail-drag-index'), '1')
  assert.equal(fixture.attributes.has('data-rail-dragging'), false)
  assert.equal(fixture.click(0), false)
  assert.equal(fixture.click(1), true)
  await Promise.resolve()
  assert.equal(fixture.styles.size, 0)
  fixture.pointer('start', 190, 820)
  fixture.pointer('end', 228, 822)
  assert.deepEqual(fixture.changes, ['timetable', 'teaching'])
})

test('short drags and pointer cancellation restore the marker, and ordinary clicks stay available', () => {
  const fixture = railGesture()
  fixture.pointer('start', 190, 820)
  fixture.pointer('move', 165, 821)
  fixture.flushFrame()
  fixture.pointer('end', 162, 822)
  assert.equal(fixture.click(1), true)
  assert.equal(fixture.styles.size, 0)
  fixture.pointer('start', 190, 820)
  fixture.pointer('move', 150, 819)
  fixture.flushFrame()
  fixture.pointer('lostCapture', 150, 819)
  assert.equal(fixture.styles.size, 0)
  fixture.pointer('start', 190, 820)
  fixture.pointer('move', 191, 780)
  fixture.pointer('end', 188, 750)
  assert.deepEqual(fixture.changes, [])
  fixture.pointer('start', 190, 820)
  fixture.pointer('end', 189, 819)
  assert.equal(fixture.click(1), false)
})

test('reduced motion switches tabs without moving the highlight during a drag', () => {
  const fixture = railGesture('chat', true)
  fixture.pointer('start', 105, 820)
  fixture.pointer('move', 170, 822)
  fixture.flushFrame()
  assert.equal(fixture.styles.size, 0)
  fixture.pointer('end', 170, 822)
  assert.deepEqual(fixture.changes, ['timetable'])
  assert.equal(fixture.styles.size, 0)
})
