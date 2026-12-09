import test from 'node:test'
import assert from 'node:assert/strict'
import { createComposerDockMotion } from '../src/utils/composerDockMotion.js'

const closed = { height: 852, top: 0, keyboardOpen: false }
const opened = { height: 468, top: 0, keyboardOpen: true }

function fixture({ reduced = false, previewKeyboardReturn = false, sceneShare, initialDock = 788 } = {}) {
  let box = closed, resting = initialDock, offset = 0, nextId = 0, time = 0
  let sceneResting = 380, sceneOffset = 0
  const timers = new Map(), effects = [], returns = []
  const sceneEffects = []
  const win = {
    innerWidth: 393, scrollY: 0, CSS: { supports: () => true }, performance: { now: () => time },
    matchMedia: query => ({ matches: query.includes('coarse') || reduced }),
    setTimeout(callback) { const id = ++nextId; timers.set(id, callback); return id },
    clearTimeout(id) { timers.delete(id) },
  }
  const element = {
    getBoundingClientRect: () => ({ bottom: resting + offset }),
    animate(frames, options) {
      const offsets = frames.map(frame => Number.parseFloat(frame.translate.split(' ')[1]))
      effects.push({ offsets, duration: options.duration, delay: options.delay })
      offset = offsets[0]
      return { cancel() { offset = 0 }, finished: new Promise(() => {}) }
    },
  }
  const motion = createComposerDockMotion({
    win, element: () => element, viewport: () => box, active: () => true, previewKeyboardReturn,
    companion: () => sceneShare ? { element: scene, anchor: scene, share: sceneShare } : null,
    returning: value => returns.push(value),
  })
  const scene = {
    getBoundingClientRect: () => ({ bottom: sceneResting + sceneOffset }),
    animate(frames, options) {
      const offsets = frames.map(frame => Number.parseFloat(frame.translate.split(' ')[1]))
      sceneEffects.push({ offsets, duration: options.duration, delay: options.delay })
      sceneOffset = offsets[0]
      return { cancel() { sceneOffset = 0 }, finished: new Promise(() => {}) }
    },
  }
  function resize(next, position, scenePosition = sceneResting) {
    const previous = box
    box = next
    const visible = motion.measure(previous, next)
    resting = position
    sceneResting = scenePosition
    if (visible !== null) motion.move(visible, previous, next)
  }
  return { motion, resize, effects, sceneEffects, timers, returns,
    reflow(position, scenePosition) {
      motion.reflow(box, () => { resting = position; sceneResting = scenePosition })
    },
    advance(value, elapsed = time, scene = sceneOffset) { offset = value; sceneOffset = scene; time = elapsed } }
}

test('focus lifts the existing editor and a delayed viewport keeps the typing line in view', () => {
  const f = fixture()
  f.motion.focus()
  assert.ok(f.effects[0].offsets[1] < -100 && f.effects[0].duration >= 400)
  f.advance(-251)
  f.resize(opened, 462)
  assert.deepEqual(f.effects.at(-1).offsets, [22, 0])
  f.motion.dispose()
  assert.equal(f.timers.size, 0)
})

test('a single late close resize gets a brief correction instead of another full return', () => {
  const f = fixture()
  f.resize(opened, 462)
  f.advance(0)
  f.resize(closed, 788)
  assert.deepEqual(f.effects.at(-1).offsets, [-326, 0])
  assert.ok(f.effects.at(-1).duration <= 100)
  f.motion.dispose()
})

test('Safari can finish the return while the keyboard bounds are still stale', () => {
  const f = fixture({ previewKeyboardReturn: true })
  f.motion.focus()
  f.resize(opened, 462)
  f.advance(0)
  f.motion.blur()
  assert.deepEqual(f.effects.at(-1).offsets, [0, 326])
  assert.ok(f.effects.at(-1).duration + f.effects.at(-1).delay <= 240)
  assert.deepEqual(f.returns, [true])
  const effectsBeforeResize = f.effects.length
  f.advance(326, 416)
  f.resize(closed, 788)
  assert.equal(f.effects.length, effectsBeforeResize)
  assert.deepEqual(f.returns, [true, false])
  assert.equal(f.timers.size, 0)
  f.motion.dispose()
})

test('progressive keyboard closes follow the visible viewport without adding a lagging animation', () => {
  const f = fixture({ previewKeyboardReturn: true })
  f.motion.focus()
  f.resize(opened, 462)
  f.advance(0)
  f.motion.blur()
  const effectsAtBlur = f.effects.length
  f.advance(8, 25)
  for (const height of [508, 570, 640, 708, 772, 828, 852]) {
    f.resize({ ...opened, height, keyboardOpen: height < 732 }, Math.min(height - 6, 788))
  }
  assert.deepEqual(f.returns, [true, false])
  assert.equal(f.effects.length, effectsAtBlur)
  f.motion.dispose()
})

test('a late partial resize keeps the same return deadline and does not pull the dock back up', () => {
  const f = fixture({ previewKeyboardReturn: true })
  f.motion.focus()
  f.resize(opened, 462)
  f.advance(0)
  f.motion.blur()
  f.advance(236, 150)
  f.resize({ ...opened, height: 528 }, 522)
  assert.deepEqual(f.effects.at(-1), { offsets: [176, 266], duration: 70, delay: 0 })
  f.advance(266, 425)
  f.resize(closed, 788)
  assert.deepEqual(f.returns, [true, false])
  assert.equal(f.timers.size, 0)
  f.motion.dispose()
})

test('switching input fields keeps the dock at the open keyboard and a refocus cancels the return', () => {
  const f = fixture({ previewKeyboardReturn: true })
  f.motion.focus()
  f.resize(opened, 462)
  f.advance(0)
  f.motion.blur({ relatedTarget: { matches: () => true } })
  assert.equal(f.returns.length, 0)
  f.motion.blur()
  f.motion.focus()
  assert.deepEqual(f.returns, [true, false])
  assert.equal(f.timers.size, 0)
  f.motion.dispose()
})

test('rapid refocus keeps the already-moving editor and transcript continuous through late viewport reports', () => {
  const f = fixture({ sceneShare: 1, previewKeyboardReturn: true })
  f.motion.focus()
  f.resize(opened, 462, 258)
  f.advance(0, 550, 0)
  f.motion.blur()
  f.advance(150, 662, 150)
  f.motion.focus()
  assert.deepEqual(f.effects.at(-1), { offsets: [150, 0], duration: 180, delay: 0 })
  assert.deepEqual(f.sceneEffects.at(-1), f.effects.at(-1))
  assert.deepEqual(f.returns, [true], 'the editor remains visible throughout the correction')
  assert.equal(f.timers.size, 0)
  f.advance(100, 710, 100)
  f.resize({ ...opened, height: 510 }, 504, 300)
  assert.deepEqual(f.effects.at(-1), { offsets: [58, 0], duration: 132, delay: 0 })
  assert.deepEqual(f.sceneEffects.at(-1), f.effects.at(-1))
  f.motion.dispose()
  assert.deepEqual(f.returns, [true, false])
})

test('without a software keyboard, the preview returns and reduced motion stays static', () => {
  const f = fixture()
  f.motion.focus()
  f.advance(-220)
  f.timers.values().next().value()
  assert.deepEqual(f.effects.at(-1).offsets, [-220, 0])
  assert.equal(f.timers.size, 0)
  f.motion.dispose()

  const staticDock = fixture({ reduced: true, previewKeyboardReturn: true })
  staticDock.motion.focus()
  staticDock.resize(opened, 462)
  assert.equal(staticDock.effects.length, 0)
  staticDock.motion.dispose()
})

test('the greeting shares the keyboard timeline and stays in place across the delayed layout resize', () => {
  const f = fixture({ sceneShare: .5, previewKeyboardReturn: true })
  f.motion.focus()
  assert.equal(f.sceneEffects[0].offsets[1], f.effects[0].offsets[1] / 2)
  assert.equal(f.sceneEffects[0].duration, f.effects[0].duration)
  f.advance(-251, 230, -125.5)
  f.resize(opened, 462, 217)
  assert.deepEqual(f.effects.at(-1).offsets, [22, 0])
  assert.deepEqual(f.sceneEffects.at(-1).offsets, [11, 0])
  f.advance(0, 550, 0)
  f.motion.blur()
  assert.equal(f.sceneEffects.at(-1).offsets[1], 163)
  assert.equal(f.sceneEffects.at(-1).delay, f.effects.at(-1).delay)
  f.motion.dispose()
})

test('the followed transcript shares the complete editor motion and a scroll cancels its adjustment only', () => {
  const f = fixture({ sceneShare: 1 })
  f.motion.focus()
  assert.deepEqual(f.sceneEffects[0].offsets, f.effects[0].offsets)
  f.motion.stopCompanion()
  f.motion.dispose()
})

test('the followed transcript shares the visibility correction after a late keyboard resize', () => {
  const f = fixture({ sceneShare: 1 })
  f.motion.focus()
  f.advance(-251, 230, -251)
  f.resize(opened, 462, 54)
  assert.deepEqual(f.effects.at(-1).offsets, [22, 0])
  assert.deepEqual(f.sceneEffects.at(-1), f.effects.at(-1))
  f.motion.dispose()
})

test('a shorter restored viewport keeps the editor and followed conversation continuous when the bottom gap changes', () => {
  const f = fixture({ sceneShare: 1 })
  f.motion.focus()
  f.advance(-4, 200, -4)
  f.reflow(770, 362)
  assert.deepEqual(f.effects.at(-1).offsets, [14, 0])
  assert.deepEqual(f.sceneEffects.at(-1), f.effects.at(-1))
  f.motion.dispose()
})

test('a transient top-aligned measurement on focus does not send the editor or transcript above the viewport', () => {
  const f = fixture({ initialDock: 50, sceneShare: 1, previewKeyboardReturn: true })
  f.motion.focus()
  f.advance(-251, 230, -251)
  f.resize(opened, 462, 54)
  assert.equal(f.effects.at(-1).offsets[1], 0)
  assert.equal(f.sceneEffects.at(-1).offsets[1], 0)
  f.advance(0, 530, 0)
  f.motion.blur()
  assert.equal(f.effects.at(-1).offsets[1], 326)
  f.motion.dispose()
})
