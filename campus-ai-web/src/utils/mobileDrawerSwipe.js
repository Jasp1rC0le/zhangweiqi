const scrollable = /^(auto|scroll|overlay)$/
const editor = 'input, textarea, select, [contenteditable]:not([contenteditable="false"]), [role="slider"], .composer-wrap'
const swipeSlop = 14
const leftSwipeDistance = 25
const rightSwipeDistance = 36
const horizontalRatio = 1.55
const holdSlop = 8
const holdDelay = 500
const previewLimit = 0.75
const previewTravelMs = 240

function hasHorizontalScroll(target, surface, win, dx) {
  for (let element = target; element && element !== surface; element = element.parentElement) {
    if (element.scrollWidth > element.clientWidth + 2 && scrollable.test(win.getComputedStyle(element).overflowX)) {
      if (dx > 0 && element.scrollLeft <= 1) continue
      if (dx < 0 && element.scrollLeft + element.clientWidth >= element.scrollWidth - 1) continue
      return true
    }
  }
  return false
}

export function installMobileDrawerSwipe(surface, { enabled, isOpen, preview, settle, hold }) {
  const doc = surface.ownerDocument
  const win = doc.defaultView
  const reducedMotion = win.matchMedia?.('(prefers-reduced-motion: reduce)')
  let gesture
  let frame
  let release

  function finish(commit = false) {
    const previous = gesture
    gesture = undefined
    if (frame !== undefined) win.cancelAnimationFrame(frame)
    frame = undefined
    if (previous?.direction) settle(commit ? !previous.open : previous.open)
  }

  function start(event) {
    finish()
    if (!enabled() || event.touches.length !== 1 || (win.visualViewport?.scale ?? 1) > 1.01) return
    const target = event.target
    const open = isOpen()
    if (!(target instanceof win.Element) || target.closest(editor) || target.closest('[draggable="true"]')) return
    const { clientX: x, clientY: y, identifier } = event.touches[0]
    const width = win.innerWidth
    // Keep Safari's outermost edge-back gesture available while allowing effortless in-page right-swipe.
    if (x < 16 || x > width - 16) return
    const holdTarget = open ? target.closest('[data-conversation-hold]') : null
    gesture = { target, open, x, y, identifier, distance: 0, progress: 0, width, holdTarget,
      started: win.performance.now() }
  }

  function lockHorizontal(dx, dy) {
    if (gesture.direction) return true
    if (Math.abs(dx) < swipeSlop || Math.abs(dx) <= dy * horizontalRatio) return false
    // When the drawer is already open, only left swipe fades & closes it; right swipe is a no-op.
    if (gesture.open && dx > 0) {
      finish()
      return false
    }
    if (hasHorizontalScroll(gesture.target, surface, win, dx)
      || win.getSelection()?.isCollapsed === false) {
      finish()
      return false
    }
    gesture.direction = Math.sign(dx)
    gesture.threshold = dx < 0 ? leftSwipeDistance : Math.min(rightSwipeDistance, Math.max(30, gesture.width * 0.1))
    gesture.previewRange = Math.max(84, gesture.threshold * 1.6)
    return true
  }

  function paintPreview(time) {
    frame = undefined
    const drag = gesture
    if (!drag) return
    const target = Math.max(0, Math.min(previewLimit, drag.distance / drag.previewRange))
    const elapsed = Math.max(0, Math.min(32, time - (drag.lastPaint ?? time - 16)))
    const remaining = target - drag.progress
    // Limit the visual advance. The release itself is decided by distance alone.
    const step = reducedMotion?.matches ? Math.abs(remaining) : Math.min(Math.abs(remaining), elapsed / previewTravelMs)
    drag.progress += Math.sign(remaining) * step
    drag.lastPaint = time
    preview(drag.open ? 1 - drag.progress : drag.progress)
    if (Math.abs(target - drag.progress) > .001) frame = win.requestAnimationFrame(paintPreview)
  }

  function move(event) {
    if (!gesture) return
    const touch = event.touches[0]
    if (!enabled() || event.touches.length !== 1 || touch.identifier !== gesture.identifier) return finish()
    const dx = touch.clientX - gesture.x
    const dy = Math.abs(touch.clientY - gesture.y)
    if (Math.hypot(dx, dy) > holdSlop) gesture.holdTarget = null
    if (!gesture.direction && dy >= swipeSlop && dy >= Math.abs(dx)) return finish()
    if (!lockHorizontal(dx, dy)) return
    gesture.distance = Math.max(0, dx * gesture.direction)
    if (frame === undefined) frame = win.requestAnimationFrame(paintPreview)
  }

  function ownRelease(event, touch) {
    if (event.cancelable) event.preventDefault()
    release = { x: touch.clientX, y: touch.clientY, startX: gesture.x, startY: gesture.y, time: win.performance.now() }
  }

  function end(event) {
    if (!gesture) return
    const touch = event.changedTouches[0]
    if (!enabled() || event.touches.length !== 0 || touch?.identifier !== gesture.identifier) return finish()
    const dx = touch.clientX - gesture.x
    const dy = Math.abs(touch.clientY - gesture.y)
    if (gesture.holdTarget && Math.hypot(dx, dy) <= holdSlop && win.performance.now() - gesture.started >= holdDelay) {
      const target = gesture.holdTarget
      ownRelease(event, touch)
      finish()
      hold?.(target)
      return
    }
    if (!lockHorizontal(dx, dy)) return finish()
    // A horizontal drag owns its release even when it snaps back to the drawer.
    ownRelease(event, touch)
    const distance = dx * gesture.direction
    const commit = distance >= gesture.threshold && distance > dy * horizontalRatio
    const pulse = commit && gesture.direction < 0
    finish(commit)
    if (pulse) win.navigator?.vibrate?.(12)
  }

  function clearRelease() { release = undefined }
  function preventGestureClick(event) {
    if (!release || event.detail === 0 || event.sourceCapabilities?.firesTouchEvents === false) return
    if (win.performance.now() - release.time > 450) { clearRelease(); return }
    if (Math.hypot(event.clientX - release.x, event.clientY - release.y) > 25
      && Math.hypot(event.clientX - release.startX, event.clientY - release.startY) > 25) return
    clearRelease()
    event.preventDefault()
    event.stopImmediatePropagation()
  }

  const cancel = () => finish()
  const listeners = { touchstart: start, touchmove: move, touchend: end, touchcancel: cancel }
  for (const [type, handler] of Object.entries(listeners)) surface.addEventListener(type, handler, { passive: type !== 'touchend' })
  doc.addEventListener('touchstart', clearRelease, { capture: true, passive: true })
  doc.addEventListener('click', preventGestureClick, true)
  return {
    cancel,
    dispose() {
      cancel()
      clearRelease()
      for (const [type, handler] of Object.entries(listeners)) surface.removeEventListener(type, handler)
      doc.removeEventListener('touchstart', clearRelease, true)
      doc.removeEventListener('click', preventGestureClick, true)
    },
  }
}
