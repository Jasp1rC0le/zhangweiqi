const LIFT_MS = 420
const PREVIEW_RESET_MS = 440
const KEYBOARD_RETURN_MS = 220
const EARLY_FRAME_MS = 30
const RETURN_CORRECTION_MS = 84
const REFOCUS_MS = 180
const EARLY_RESIZE_MS = 80
export const COMPOSER_VIEWPORT_WAIT_MS = 640
const VIEWPORT_QUIET_MS = 82
const LIFT_EASING = 'cubic-bezier(.22,.56,.24,1)'
const RETURN_EASING = 'cubic-bezier(.33,.13,.24,1)'

export function createComposerDockMotion({ win, element, viewport, active, companion = () => null,
  previewKeyboardReturn = false, returning = () => {} }) {
  const reduceMotion = win.matchMedia('(prefers-reduced-motion: reduce)')
  const touch = win.matchMedia('(pointer: coarse)')
  const individualTranslate = win.CSS?.supports('translate', '0 0')
  let animation, companionAnimation, waitTimer, settleTimer
  let preview, learned, direction, endAt, width
  let restingDock, closePreview, refocusAnimation

  function available() {
    return active() && touch.matches && !reduceMotion.matches && element()?.animate
      && Math.abs((win.visualViewport?.scale ?? 1) - 1) <= .05
  }

  // Convert the compositor's current rectangle to coordinates inside the visible page.
  function capture(box) {
    const bottom = target => target.getBoundingClientRect().bottom + win.scrollY - box.top
    const layer = companion()
    return { dock: bottom(element()), layer: layer && { ...layer, bottom: bottom(layer.anchor) } }
  }

  function closedDockPosition(measured, box) {
    // A focus event can arrive between WebKit's flex layout and its first visible frame.
    if (measured >= box.height * .5 && measured <= box.height + 8) return measured
    const footer = element().parentElement
    const gap = footer && Number.parseFloat(win.getComputedStyle(footer).paddingBottom)
    return box.height - (Number.isFinite(gap) ? gap : 64)
  }

  function clearPreview() {
    win.clearTimeout(waitTimer)
    win.clearTimeout(settleTimer)
    waitTimer = settleTimer = undefined
    preview = undefined
  }

  function stopCompanion() {
    companionAnimation?.cancel()
    companionAnimation = undefined
  }

  function cancelAnimation() {
    animation?.cancel()
    animation = undefined
    stopCompanion()
  }

  function clearClosePreview(keepOverflow = false) {
    if (!closePreview) return
    win.clearTimeout(closePreview.timer)
    closePreview = undefined
    if (!keepOverflow) returning(false)
  }

  function clearRefocus() {
    if (!refocusAnimation) return
    refocusAnimation = undefined
    returning(false)
  }

  function reset() {
    clearPreview()
    clearClosePreview()
    clearRefocus()
    cancelAnimation()
    direction = undefined
  }

  function play(visible, resting, to, duration, delay = 0, fromLimit = Infinity) {
    cancelAnimation()
    const measuredFrom = visible.dock - resting.dock
    const from = Math.min(fromLimit, measuredFrom)
    const frame = y => individualTranslate ? { translate: `0 ${y}px` } : { transform: `translateY(${y}px)` }
    const easing = to > from ? RETURN_EASING : LIFT_EASING
    function animate(target, start, end) {
      if (!target.animate || (Math.abs(start) < .5 && Math.abs(end) < .5)) return undefined
      const effect = target.animate([frame(start), frame(end)], { delay, duration, easing, fill: 'both' })
      if (end === 0) effect.finished.then(() => effect.cancel(), () => {})
      return effect
    }
    animation = animate(element(), from, to)
    const layer = resting.layer
    if (layer && visible.layer?.element === layer.element) {
      // A visibility correction for the input must move the adjacent content in the same frame.
      const correction = (measuredFrom - from) * layer.share
      companionAnimation = animate(layer.element, visible.layer.bottom - layer.bottom - correction, to * layer.share)
    }
  }

  function finishPreview() {
    if (!preview) return
    if (!available()) { reset(); return }
    const box = viewport()
    if (box.keyboardOpen && preview.viewportBottom != null) {
      const distance = preview.resting - preview.viewportBottom
      if (distance > 0) learned = { width, distance }
      if (preview.target >= preview.viewportBottom) { clearPreview(); return }
    }
    const visible = capture(box)
    cancelAnimation()
    const resting = capture(box)
    clearPreview()
    play(visible, resting, 0, box.keyboardOpen ? Math.max(120, endAt - win.performance.now()) : PREVIEW_RESET_MS)
  }

  function startClosePreview(box) {
    if (!previewKeyboardReturn || !available() || !restingDock || width !== win.innerWidth) return
    const visible = capture(box)
    clearPreview()
    cancelAnimation()
    clearRefocus()
    const resting = capture(box)
    const distance = restingDock - resting.dock
    if (distance < 12) return
    const started = win.performance.now()
    closePreview = { target: restingDock, started, end: started + KEYBOARD_RETURN_MS }
    // The keyboard can move before Safari expands the reported visual viewport.
    returning(true)
    // Give a prompt viewport frame a chance to take over before drawing the predicted motion.
    play(visible, resting, distance, KEYBOARD_RETURN_MS - EARLY_FRAME_MS, EARLY_FRAME_MS)
    closePreview.timer = win.setTimeout(() => {
      const current = viewport()
      clearClosePreview()
      if (!current || !available()) { reset(); return }
      const visible = capture(current)
      cancelAnimation()
      play(visible, capture(current), 0, RETURN_CORRECTION_MS)
    }, COMPOSER_VIEWPORT_WAIT_MS)
  }

  function animateRefocus(visible, box) {
    cancelAnimation()
    const resting = capture(box)
    play(visible, resting, 0, Math.max(32, endAt - win.performance.now()))
    refocusAnimation = animation
    const effect = refocusAnimation
    if (!effect) { returning(false); return }
    effect.finished.then(() => {
      if (refocusAnimation === effect) clearRefocus()
    }, () => {})
  }

  function moveDown(visible, previous, next) {
    clearPreview()
    direction = 'down'
    const closing = closePreview
    const now = win.performance.now()
    const step = next.height - previous.height
    cancelAnimation()
    const resting = capture(next)
    const from = visible.dock - resting.dock
    const reportedIntermediate = next.keyboardOpen && step > 0 && step < 110

    // A late partial report can still describe the keyboard's old position.
    if (closing && next.keyboardOpen && (!reportedIntermediate || now - closing.started > EARLY_RESIZE_MS)) {
      const target = Math.max(0, closing.target - resting.dock)
      play(visible, resting, target, Math.max(1, closing.end - now))
      return
    }

    clearClosePreview()
    if (closing && !next.keyboardOpen) {
      play(visible, resting, 0, Math.max(32, Math.min(RETURN_CORRECTION_MS, closing.end - now)))
    } else if (closing && from > 4) {
      play(visible, resting, 0, 48, 0, 16)
    } else if (!reportedIntermediate && step >= 110 && Math.abs(from) > 42) {
      play(visible, resting, 0, RETURN_CORRECTION_MS)
    }
  }

  reduceMotion.addEventListener?.('change', reset)
  return {
    focus() {
      const box = viewport()
      if (!box || !available()) return
      if (box.keyboardOpen) {
        if (closePreview) {
          const visible = capture(box)
          // Refocus can interrupt Safari's predicted return before its viewport expands.
          // Keep the currently rendered position and allow overflow until it reaches the open dock.
          clearClosePreview(true)
          direction = 'up'
          endAt = win.performance.now() + REFOCUS_MS
          animateRefocus(visible, box)
        }
        return
      }
      const visible = capture(box)
      reset()
      width = win.innerWidth
      const resting = capture(box)
      restingDock = closedDockPosition(resting.dock, box)
      const distance = Math.min(
        learned?.width === width ? learned.distance : Math.min(280, box.height * .34),
        Math.max(0, box.height - 200),
      )
      if (distance < 1) return
      preview = { resting: restingDock, target: restingDock - distance }
      direction = 'up'
      endAt = win.performance.now() + LIFT_MS
      play(restingDock === resting.dock ? visible : resting, resting, -distance, LIFT_MS)
      // Some mobile browsers publish the viewport only after the keyboard starts moving.
      waitTimer = win.setTimeout(finishPreview, COMPOSER_VIEWPORT_WAIT_MS)
    },
    blur(event) {
      const box = viewport()
      if (!box?.keyboardOpen) {
        if (preview) finishPreview()
        return
      }
      if (!closePreview && !event?.relatedTarget?.matches?.('input, textarea, select, [contenteditable]:not([contenteditable="false"])')) {
        startClosePreview(box)
      }
    },
    measure(previous, next) {
      if (!available() || (width && width !== win.innerWidth)) {
        reset()
        restingDock = undefined
        width = win.innerWidth
        return null
      }
      if (!previous || !(preview || closePreview || refocusAnimation || previous.keyboardOpen || next.keyboardOpen)) return null
      return capture(previous)
    },
    move(visible, previous, next) {
      if (refocusAnimation) {
        animateRefocus(visible, next)
        return
      }
      if (closePreview || (next.height > previous.height && previous.keyboardOpen)) {
        moveDown(visible, previous, next)
        return
      }
      clearClosePreview()
      if (direction !== 'up') {
        direction = 'up'
        endAt = win.performance.now() + LIFT_MS
      }
      cancelAnimation()
      const resting = capture(next)
      const target = preview ? Math.min(preview.target, resting.dock) : resting.dock
      // Keep the editing line inside the newly visible area even after a late resize.
      play(visible, resting, target - resting.dock, Math.max(120, endAt - win.performance.now()), 0,
        next.keyboardOpen ? 22 : Infinity)
      if (preview && next.keyboardOpen) {
        preview.viewportBottom = resting.dock
        win.clearTimeout(waitTimer)
        win.clearTimeout(settleTimer)
        settleTimer = win.setTimeout(finishPreview, VIEWPORT_QUIET_MS)
      }
    },
    reflow(box, update) {
      const visible = available() ? capture(box) : null
      if (visible) cancelAnimation()
      update()
      if (visible) play(visible, capture(box), 0, RETURN_CORRECTION_MS)
    },
    stopCompanion,
    reset,
    dispose() {
      reset()
      reduceMotion.removeEventListener?.('change', reset)
    },
  }
}
