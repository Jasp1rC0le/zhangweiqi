// Decoration follows native interaction and confirmed state; it never invokes an action.
export function installTactileFeedback(document, environment = globalThis) {
  if (!document?.body || !environment.MutationObserver) return () => {}
  const reduce = environment.matchMedia?.('(prefers-reduced-motion: reduce)')
  const contrast = environment.matchMedia?.('(forced-colors: active)')
  const effects = new Set(), pointers = new Map(), springs = new Map(), armed = new Map(), waves = new Map(), checks = new Map()
  const quiet = () => reduce?.matches || contrast?.matches
  const animate = (element, frames, options) => { try { return element.animate?.(frames, options) } catch { return null } }
  const eligible = target => {
    const button = target?.closest?.('#app button, .auth-fullscreen button, .el-overlay button')
    return button && !button.disabled && button.getAttribute('aria-disabled') !== 'true'
      && !button.closest('[inert], [data-motion-static], .hold-talk, .mobile-sidebar-mask, .profile-menu-scrim, .roll-call-list, .member-list, .table-stars, .visual-days, .calendar-day-tabs, .sheet-handle') ? button : null
  }
  function temporary(animation, cleanup) {
    let stopped = false
    const stop = () => { if (stopped) return; stopped = true; animation?.cancel(); cleanup(); effects.delete(stop) }
    effects.add(stop)
    if (animation?.finished) animation.finished.then(stop, stop)
    else stop()
    return stop
  }
  function spring(button, release = false, cancelled = false) {
    const face = button.querySelector(':scope > .chat-start-symbol, :scope > .navigation-icon, :scope > .workspace-icon, :scope > .el-icon, :scope > .press-face')
    if (!face?.animate || quiet()) return
    const scale = environment.getComputedStyle(face).scale || '1'
    springs.get(face)?.()
    const animation = animate(face, release
      ? [{ scale: scale === 'none' ? '.96' : scale }, ...(cancelled ? [] : [{ scale: '1.025', offset: .58 }]), { scale: '1' }]
      : [{ scale: scale === 'none' ? '1' : scale }, { scale: '.96' }],
    { duration: release ? (cancelled ? 100 : 260) : 90, easing: 'cubic-bezier(.22,.8,.24,1)', fill: release ? 'none' : 'forwards' })
    if (!animation) return
    let stopped = false
    const stop = () => { if (stopped) return; stopped = true; animation.cancel(); effects.delete(stop); if (springs.get(face) === stop) springs.delete(face) }
    springs.set(face, stop); effects.add(stop)
    if (release) animation.finished.then(stop, stop)
  }
  function ripple(button, x, y) {
    if (quiet() || !button.animate) return
    waves.get(button)?.()
    const box = button.getBoundingClientRect()
    if (!box.width || !box.height) return
    const px = Math.max(0, Math.min(box.width, x - box.left)), py = Math.max(0, Math.min(box.height, y - box.top))
    const radius = Math.hypot(Math.max(px, box.width - px), Math.max(py, box.height - py))
    const layer = document.createElement('span'), wave = document.createElement('i')
    layer.className = 'tactile-ripple-layer'; layer.setAttribute('aria-hidden', 'true')
    wave.style.cssText = `left:${px}px;top:${py}px;width:${radius * 2}px;height:${radius * 2}px`
    layer.append(wave)
    button.toggleAttribute('data-tactile-static', environment.getComputedStyle?.(button)?.position === 'static')
    button.setAttribute('data-tactile-host', ''); button.append(layer)
    const animation = animate(wave, [{ transform: 'translate(-50%,-50%) scale(0)', opacity: .12 }, { transform: 'translate(-50%,-50%) scale(1)', opacity: 0 }], { duration: 430, easing: 'cubic-bezier(.2,.65,.3,1)' })
    if (!animation?.finished) { layer.remove(); button.removeAttribute('data-tactile-host'); button.removeAttribute('data-tactile-static'); return }
    const stop = temporary(animation, () => { layer.remove(); button.removeAttribute('data-tactile-host'); button.removeAttribute('data-tactile-static'); if (waves.get(button) === stop) waves.delete(button) })
    waves.set(button, stop)
  }
  function burst(button) {
    if (quiet() || !button.isConnected || !button.animate) return
    const box = button.getBoundingClientRect(), layer = document.createElement('span')
    if (!box.width || !box.height) return
    layer.className = 'tactile-like-burst'; layer.setAttribute('aria-hidden', 'true')
    layer.style.cssText = `left:${box.left + box.width / 2}px;top:${box.top + box.height / 2}px;color:${environment.getComputedStyle(button).color}`
    for (let i = 0; i < 8; i++) {
      const dot = document.createElement('i'), angle = i * Math.PI / 4
      dot.style.setProperty('--burst-x', `${Math.cos(angle) * 28}px`); dot.style.setProperty('--burst-y', `${Math.sin(angle) * 24}px`); layer.append(dot)
    }
    document.body.append(layer)
    temporary(animate(layer, [{ opacity: 1 }, { opacity: 1, offset: .55 }, { opacity: 0 }], { duration: 420 }), () => layer.remove())
  }
  function down(event) {
    if (quiet() || (event.button != null && event.button !== 0) || event.isPrimary === false) return
    const button = eligible(event.target)
    if (!button) return
    const id = event.pointerId ?? 'key', old = pointers.get(id)
    if (old) spring(old.button, true, true)
    pointers.set(id, { button, x: event.clientX, y: event.clientY })
    spring(button); ripple(button, event.clientX, event.clientY)
  }
  function release(event, cancel = false) {
    const id = event.pointerId ?? 'key', record = pointers.get(id)
    if (!record) return
    pointers.delete(id); spring(record.button, true, cancel)
  }
  const move = event => {
    const record = pointers.get(event.pointerId)
    if (record && Math.hypot(event.clientX - record.x, event.clientY - record.y) > 12) { waves.get(record.button)?.(); release(event, true) }
  }
  const cancel = event => { const record = pointers.get(event.pointerId); if (record) waves.get(record.button)?.(); release(event, true) }
  const keydown = event => {
    if (event.repeat || !['Enter', ' '].includes(event.key)) return
    const button = eligible(event.target); if (!button) return
    const box = button.getBoundingClientRect()
    down({ target: button, clientX: box.left + box.width / 2, clientY: box.top + box.height / 2 })
  }
  const keyup = event => { if (['Enter', ' '].includes(event.key)) release(event) }
  const click = event => {
    const button = eligible(event.target)
    if (button?.dataset.celebrate === 'like' && button.getAttribute('aria-pressed') !== 'true' && !quiet()) {
      if (armed.has(button)) environment.clearTimeout(armed.get(button))
      armed.set(button, environment.setTimeout(() => armed.delete(button), 20000))
    }
  }
  const change = event => {
    const input = event.target
    if (!input.matches?.('input[type=checkbox]:not([role=switch])') || input.disabled || quiet()) return
    if (checks.has(input)) environment.clearTimeout(checks.get(input))
    input.setAttribute('data-check-draw', '')
    checks.set(input, environment.setTimeout(() => { input.removeAttribute('data-check-draw'); checks.delete(input) }, 280))
  }
  const observer = new environment.MutationObserver(changes => {
    for (const { target } of changes) {
      if (!armed.has(target)) continue
      if (target.getAttribute('aria-pressed') === 'true') { environment.clearTimeout(armed.get(target)); armed.delete(target); burst(target) }
      else if (!target.disabled) { environment.clearTimeout(armed.get(target)); armed.delete(target) }
    }
    for (const [button, timer] of armed) if (!button.isConnected) { environment.clearTimeout(timer); armed.delete(button) }
    for (const [button, stop] of waves) if (!button.isConnected) stop()
    for (const [face, stop] of springs) if (!face.isConnected) stop()
  })
  observer.observe(document.body, { subtree: true, childList: true, attributes: true, attributeFilter: ['aria-pressed', 'disabled'] })
  const clear = () => {
    for (const cleanup of effects) cleanup()
    for (const timer of armed.values()) environment.clearTimeout(timer)
    for (const [input, timer] of checks) { environment.clearTimeout(timer); input.removeAttribute('data-check-draw') }
    armed.clear(); checks.clear(); pointers.clear()
  }
  const hidden = () => { if (document.hidden) clear() }
  const preference = () => { if (quiet()) clear() }
  const listeners = [['pointerdown', down], ['pointerup', release], ['pointercancel', cancel], ['pointermove', move], ['keydown', keydown], ['keyup', keyup], ['click', click], ['change', change], ['visibilitychange', hidden]]
  for (const [type, listener] of listeners) document.addEventListener(type, listener, true)
  environment.addEventListener?.('blur', clear); reduce?.addEventListener?.('change', preference); contrast?.addEventListener?.('change', preference)
  return () => { observer.disconnect(); clear(); for (const [type, listener] of listeners) document.removeEventListener(type, listener, true); environment.removeEventListener?.('blur', clear); reduce?.removeEventListener?.('change', preference); contrast?.removeEventListener?.('change', preference) }
}
