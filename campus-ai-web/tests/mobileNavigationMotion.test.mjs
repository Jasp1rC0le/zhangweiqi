import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import vm from 'node:vm'
import { parse as parseSfc } from '@vue/compiler-sfc'
import { parse } from '@babel/parser'
import { createSelectionIndicator } from '../src/utils/selectionIndicator.js'
import { installMobileDrawerSwipe } from '../src/utils/mobileDrawerSwipe.js'

function indicatorScenario() {
  let selected = { offsetLeft: 116, offsetTop: 4, offsetWidth: 88, offsetHeight: 44 }
  const frames = new Map(), measures = [], scrolls = [], listeners = new Map()
  let next = 0, disconnects = 0
  const container = { querySelector: () => selected, scrollWidth: 480, clientWidth: 240, scrollLeft: 0,
    scrollTo: value => scrolls.push(value) }
  const environment = { requestAnimationFrame: fn => { frames.set(++next, fn); return next }, cancelAnimationFrame: id => frames.delete(id),
    ResizeObserver: class { observe() {} unobserve() {} disconnect() { disconnects++ } },
    addEventListener: (name, fn) => listeners.set(name, fn), removeEventListener: name => listeners.delete(name),
    matchMedia: () => ({ matches: false }) }
  const controller = createSelectionIndicator(container, value => measures.push(value), { environment })
  return { controller, container, measures, scrolls, frames, listeners, environment,
    select: value => { selected = value }, flush: () => { const pending = [...frames.values()]; frames.clear(); pending.forEach(fn => fn()) },
    disconnects: () => disconnects }
}
test('selection geometry follows in-flow controls without moving focus or changing selection', () => {
  const s = indicatorScenario(); s.flush()
  assert.deepEqual(s.measures[0], { x: 116, y: 4, width: 88, height: 44 })
  s.select({ offsetLeft: 212, offsetTop: 4, offsetWidth: 104, offsetHeight: 44 })
  s.controller.update(true); s.controller.update(true)
  assert.equal(s.frames.size, 1)
  s.flush()
  assert.deepEqual(s.scrolls, [{ left: 76, behavior: 'smooth' }])
  assert.equal(s.measures.length, 2)
})
test('missing selection hides the marker and restored layout can measure it again', () => {
  const s = indicatorScenario(); s.select(null); s.flush(); assert.equal(s.measures[0], null)
  s.select({ offsetLeft: 0, offsetTop: 60, offsetWidth: 244, offsetHeight: 56 })
  s.listeners.get('resize')(); s.flush(); assert.equal(s.measures[1].y, 60)
})
test('reduced motion keeps selected items visible without animated scrolling', () => {
  const s = indicatorScenario(); s.environment.matchMedia = () => ({ matches: true })
  s.select({ offsetLeft: 300, offsetTop: 4, offsetWidth: 80, offsetHeight: 44 })
  s.controller.update(true); s.flush()
  assert.equal(s.scrolls[0].behavior, 'instant')
})
test('unmount cancels queued geometry reads, observers and listeners', () => {
  const s = indicatorScenario(); const pending = [...s.frames.values()][0]
  s.controller.stop(); pending(); s.controller.update()
  assert.equal(s.frames.size, 0); assert.equal(s.measures.length, 0)
  assert.equal(s.listeners.size, 0); assert.equal(s.disconnects(), 1)
})
const script = parseSfc(fs.readFileSync(new URL('../src/views/ChatView.vue', import.meta.url), 'utf8')).descriptor.scriptSetup.content
const ast = parse(script, { sourceType: 'module' })
const routeWatch = ast.program.body.find(n => n.expression?.callee?.name === 'watch'
  && n.expression.arguments[0]?.body?.object?.name === 'route'
  && n.expression.arguments[0]?.body?.property?.name === 'name').expression.arguments[1]

function routeScenario({ phone = true, drawer = true, chat = false } = {}) {
  const effects = [], ticks = []
  let drawerCancels = 0
  const context = { mobileLayout: { value: phone }, mobileSidebarOpen: { value: drawer }, mobileTabTransition: null,
    drawerSwipe: { cancel: () => { drawerCancels++ } },
    isChatRoute: { value: chat }, closeChatTools() {}, chatAttachment: { value: { reset() {} } },
    routeReadSequence: 0, disposed: false, cancelAnswer() {}, cancelInterruptedReplyCheck() {}, historyRequests: { cancel: () => false },
    historyNeedsReload: { value: false }, profileMenuOpen: { value: false },
    nextTick: () => new Promise(resolve => ticks.push(resolve)),
    animateContentChange: (...args) => effects.push(args), workspaceScene: { value: 'chat-scene' }, workspaceContent: { value: 'work-content' }, window: {},
    resizeComposer() {}, loadConversationList: async () => {}, activeConversationId: { value: null } }
  const change = vm.runInNewContext(script.slice(routeWatch.start, routeWatch.end), context)
  return { context, effects, change, drawerCancels: () => drawerCancels, flush: () => ticks.splice(0).forEach(resolve => resolve()) }
}
test('phone route handoff closes the drawer and bridges into real destination content', async () => {
  for (const chat of [false, true]) {
    const s = routeScenario({ chat }); const done = s.change()
    assert.equal(s.drawerCancels(), 1)
    assert.equal(s.context.mobileSidebarOpen.value, false)
    s.flush(); await done
    assert.equal(s.effects.length, 1)
    assert.equal(s.effects[0][0], chat ? 'chat-scene' : 'work-content')
    assert.equal(s.effects[0][2].delay, 40)
    assert.equal(s.effects[0][2].opacity, .96)
    assert.equal(s.effects[0][2].duration, 340)
  }
})
test('native tab transitions do not stack a second incoming animation', async () => {
  const s = routeScenario()
  s.context.mobileTabTransition = {}
  const done = s.change()
  s.flush()
  await done
  assert.equal(s.effects.length, 0)
})
test('rapid navigation discards old pending motion, and disposal prevents late effects', async () => {
  const s = routeScenario(); const old = s.change(), current = s.change()
  s.flush(); await Promise.all([old, current]); assert.equal(s.effects.length, 1)
  const later = s.change(); s.context.disposed = true; s.flush(); await later
  assert.equal(s.effects.length, 1)
})
test('desktop routes retain their existing transition and do not run mobile pane effects', async () => {
  const s = routeScenario({ phone: false }); const done = s.change(); s.flush(); await done
  assert.equal(s.effects.length, 0)
})

function drawerSwipes({ open = true, conversation = false, button = false } = {}) {
  class TouchTarget {
    closest(selector) {
      if (conversation && selector === '[data-conversation-hold]') return this
      return button && selector.startsWith('button,') ? this : null
    }
  }
  const target = new TouchTarget()
  const listeners = new Map(), documentListeners = new Map(), frames = new Map(), previews = [], settled = [], held = [], pulses = []
  let time = 0, sequence = 0
  const win = {
    Element: TouchTarget, innerWidth: 393,
    requestAnimationFrame(callback) { frames.set(++sequence, callback); return sequence },
    cancelAnimationFrame: id => frames.delete(id),
    getSelection: () => ({ isCollapsed: true }), performance: { now: () => time },
    navigator: { vibrate: duration => pulses.push(duration) },
  }
  const doc = {
    defaultView: win,
    addEventListener: (type, handler) => documentListeners.set(type, handler),
    removeEventListener: type => documentListeners.delete(type),
  }
  const surface = {
    ownerDocument: doc,
    addEventListener: (type, handler, options) => listeners.set(type, { handler, options }),
    removeEventListener: type => listeners.delete(type),
  }
  const drawer = installMobileDrawerSwipe(surface, {
    enabled: () => true, isOpen: () => open, preview: value => previews.push(value),
    settle: value => settled.push(value), hold: value => held.push(value),
  })
  function touch(type, x, y, cancelable = true) {
    if (type === 'touchstart') documentListeners.get('touchstart')?.()
    let canceled = false
    const finger = { clientX: x, clientY: y, identifier: 1 }
    const { handler, options } = listeners.get(type)
    handler({
      target, touches: type === 'touchend' ? [] : [finger], changedTouches: [finger],
      cancelable, preventDefault() { assert.equal(options.passive, false); canceled = true },
    })
    return canceled
  }
  function click(x, y) {
    let blocked = false
    documentListeners.get('click')?.({
      clientX: x, clientY: y, detail: 1, preventDefault() {}, stopImmediatePropagation() { blocked = true },
    })
    return blocked
  }
  function paint(elapsed) {
    time += elapsed
    const pending = [...frames.values()]
    frames.clear()
    pending.forEach(callback => callback(time))
  }
  return { drawer, listeners, documentListeners, settled, held, pulses, previews, touch, click, paint, advance: elapsed => { time += elapsed } }
}

test('a short horizontal drawer drag consumes the release without closing or tapping a row', () => {
  const s = drawerSwipes()
  s.touch('touchstart', 236, 290)
  assert.equal(s.touch('touchmove', 220, 293), false)
  assert.equal(s.touch('touchend', 212, 295), true)
  assert.deepEqual(s.settled, [true])
  s.drawer.dispose()
  assert.equal(s.listeners.size, 0)
  assert.equal(s.documentListeners.size, 0)
})

test('tap and vertical releases stay native, and a 25px left swipe works at slow or fast speeds', () => {
  for (const open of [false, true]) {
    const s = drawerSwipes({ open })
    s.touch('touchstart', 338, 290)
    assert.equal(s.touch('touchend', 336, 291), false)
    s.touch('touchstart', 230, 290)
    s.touch('touchmove', 219, 335)
    assert.equal(s.touch('touchend', 210, 420), false)
    assert.deepEqual(s.settled, [])
    for (const elapsed of [4, 300]) {
      s.touch('touchstart', 338, 290)
      for (let step = 1; step <= 5; step++) {
        s.advance(elapsed)
        s.touch('touchmove', 338 - step * 5, 290)
      }
      assert.equal(s.touch('touchend', 313, 290), true)
    }
    assert.deepEqual(s.settled, [!open, !open])
    s.drawer.dispose()
  }
})

test('a noncancelable drag release blocks only the associated compatibility click', () => {
  const s = drawerSwipes()
  s.touch('touchstart', 330, 320)
  assert.equal(s.touch('touchend', 312, 321, false), false)
  assert.equal(s.click(312, 321), true)
  s.touch('touchstart', 330, 320)
  s.touch('touchend', 312, 321, false)
  s.touch('touchstart', 312, 321)
  s.touch('touchend', 312, 321)
  assert.equal(s.click(312, 321), false)
  s.drawer.dispose()
})

test('a fast drag limits the visual advance and still eases the last part after release', () => {
  const s = drawerSwipes({ open: false })
  s.touch('touchstart', 330, 290)
  s.touch('touchmove', 100, 290)
  for (let frame = 0; frame < 15; frame++) s.paint(16)
  assert.ok(s.previews[0] > 0 && s.previews[0] <= .067)
  assert.ok(s.previews.slice(1).every((value, index) => value - s.previews[index] <= .067))
  assert.equal(s.previews.at(-1), .75)
  s.touch('touchend', 100, 290)
  assert.deepEqual(s.settled, [true])
  s.drawer.dispose()
})

test('a left swipe beginning on a button cancels its click and emits one haptic pulse', () => {
  const s = drawerSwipes({ open: false, button: true })
  s.touch('touchstart', 236, 290)
  assert.equal(s.touch('touchend', 235, 290), false)
  assert.equal(s.click(235, 290), false)
  s.touch('touchstart', 236, 290)
  s.touch('touchmove', 219, 290)
  assert.equal(s.touch('touchend', 211, 290), true)
  assert.equal(s.click(211, 290), true)
  assert.deepEqual(s.settled, [true])
  assert.deepEqual(s.pulses, [12])
  s.drawer.dispose()
})

test('a held conversation requests confirmation on release and a moved finger cancels the hold', () => {
  const s = drawerSwipes({ conversation: true })
  s.touch('touchstart', 100, 390)
  s.advance(550)
  assert.equal(s.touch('touchend', 101, 391), true)
  assert.equal(s.held.length, 1)
  assert.equal(s.click(101, 391), true)
  s.touch('touchstart', 100, 390)
  s.touch('touchmove', 110, 396)
  s.advance(550)
  assert.equal(s.touch('touchend', 103, 391), false)
  assert.equal(s.held.length, 1)
  s.drawer.dispose()
})

test('a right swipe opens the closed drawer even from a button, while right swipe on open drawer does not close it', () => {
  const closed = drawerSwipes({ open: false, button: true })
  closed.touch('touchstart', 60, 290)
  closed.touch('touchmove', 90, 290)
  closed.paint(16)
  assert.ok(closed.previews.at(-1) > 0)
  assert.equal(closed.touch('touchend', 112, 290), true)
  assert.equal(closed.click(112, 290), true)
  assert.deepEqual(closed.settled, [true])
  closed.drawer.dispose()

  const opened = drawerSwipes({ open: true })
  opened.touch('touchstart', 80, 290)
  opened.touch('touchmove', 150, 290)
  opened.paint(16)
  assert.equal(opened.touch('touchend', 180, 290), false)
  assert.deepEqual(opened.previews, [])
  assert.deepEqual(opened.settled, [])
  opened.drawer.dispose()
})
