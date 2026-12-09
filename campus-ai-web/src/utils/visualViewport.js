// The visual viewport can pan while the layout viewport resizes. Their bounds update independently.
export function visualViewportBox({ layoutHeight, height, offsetTop = 0, scale = 1, baselineHeight, focused = false }) {
  const positive = (value, fallback) => Number.isFinite(value) && value > 0 ? value : fallback
  const layout = positive(layoutHeight, 844)
  const zoomed = Math.abs(positive(scale, 1) - 1) > .05
  const visible = zoomed ? layout : positive(height, layout)
  const top = zoomed || !Number.isFinite(offsetTop) ? 0 : offsetTop
  return {
    height: Math.round(visible),
    top: Math.round(top),
    keyboardOpen: !zoomed && focused && positive(baselineHeight, layout) - visible > 120,
  }
}

export function isIOSDevice(device) {
  return /iP(?:hone|ad|od)/.test(device?.userAgent || '')
    || (device?.platform === 'MacIntel' && device.maxTouchPoints > 1)
}

export function observeVisualViewport(win, onChange, { documentRelative = false } = {}) {
  const viewport = win.visualViewport
  const waitForKeyboardBounds = documentRelative && viewport && isIOSDevice(win.navigator)
  let frame = null, settleTimer = null, stopped = false
  let baseline = 0, restTop = 0, previousWidth = 0, previousBox = null
  const clearSettleTimer = () => {
    if (settleTimer != null) win.clearTimeout(settleTimer)
    settleTimer = null
  }
  const refresh = (settled = false) => {
    if (stopped) return
    if (frame != null) win.cancelAnimationFrame(frame)
    frame = null
    const layout = win.innerHeight || win.document?.documentElement?.clientHeight || 844
    const width = win.innerWidth || win.document?.documentElement?.clientWidth
    const height = viewport?.height
    const focused = Boolean(win.document?.activeElement?.matches?.('input, textarea, [contenteditable="true"]'))
    const trackingKeyboard = focused || previousBox?.keyboardOpen || settleTimer != null
    const widthChanged = width !== previousWidth
    if (!baseline || widthChanged || !trackingKeyboard) {
      baseline = Number.isFinite(height) && height > 0 ? height : layout
    }
    previousWidth = width
    // WebKit can move the document viewport without reporting the same change in offsetTop.
    let top = documentRelative ? viewport?.pageTop : viewport?.offsetTop
    if (documentRelative && (!Number.isFinite(top)
      || (waitForKeyboardBounds && trackingKeyboard && Math.abs(top - restTop) <= 48))) {
      // The layout scroll and visual offset can be current before WebKit updates pageTop.
      const measuredTop = (win.scrollY || 0) + (viewport?.offsetTop || 0)
      if (!Number.isFinite(top) || Math.abs(measuredTop - restTop) > 48) top = measuredTop
    }
    const box = visualViewportBox({ layoutHeight: layout, height, offsetTop: top,
      scale: viewport?.scale, baselineHeight: baseline, focused: trackingKeyboard })
    // iOS can report the keyboard resize and the document pan in separate frames.
    if (waitForKeyboardBounds && previousBox && !widthChanged) {
      const panned = Math.abs(box.top - restTop) > 48
      const opening = trackingKeyboard && !previousBox.keyboardOpen
      const closingPanFirst = !focused && box.keyboardOpen && !panned && Math.abs(previousBox.top - restTop) > 48
      const partial = (opening && box.keyboardOpen !== panned)
        || (previousBox.keyboardOpen && ((!box.keyboardOpen && panned) || closingPanFirst))
      if (partial && !settled) {
        settleTimer ??= win.setTimeout(() => refresh(true), 72)
        return
      }
      if (partial && !box.keyboardOpen) box.top = restTop
    }
    clearSettleTimer()
    if (!box.keyboardOpen && (!focused || widthChanged)) restTop = box.top
    if (!previousBox || box.height !== previousBox.height || box.top !== previousBox.top || box.keyboardOpen !== previousBox.keyboardOpen) {
      previousBox = box
      onChange(box)
    }
  }
  const schedule = () => { if (!stopped && frame == null) frame = win.requestAnimationFrame(() => refresh()) }
  const targets = [[win, 'resize'], [win, 'orientationchange'], [win, 'focusin'], [win, 'focusout'],
    ...(documentRelative ? [[win, 'scroll']] : []),
    ...(viewport ? [[viewport, 'resize'], [viewport, 'scroll']] : [])]
  for (const [target, event] of targets) target.addEventListener(event, schedule)
  refresh()
  return {
    refresh,
    stop() {
      stopped = true
      clearSettleTimer()
      if (frame != null) win.cancelAnimationFrame(frame)
      for (const [target, event] of targets) target.removeEventListener(event, schedule)
    },
  }
}
