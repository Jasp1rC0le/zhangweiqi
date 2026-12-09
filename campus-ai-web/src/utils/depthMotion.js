// Pointer work is demand-driven. A settled, hidden or touch-only scene has no RAF loop.
export function createDepthMotion({ element, bounds, enabled, frame = requestAnimationFrame, cancel = cancelAnimationFrame }) {
  let x = 0, y = 0, targetX = 0, targetY = 0, pending = 0, disposed = false
  const paint = () => {
    element.style.setProperty('--depth-x', x.toFixed(4))
    element.style.setProperty('--depth-y', y.toFixed(4))
  }
  const tick = () => {
    pending = 0
    if (disposed) return
    if (!enabled()) { reset(false); return }
    x += (targetX - x) * .12; y += (targetY - y) * .12
    if (Math.abs(targetX - x) < .0005 && Math.abs(targetY - y) < .0005) {
      x = targetX; y = targetY; paint(); return
    }
    paint(); pending = frame(tick)
  }
  function reset(animate = true) {
    targetX = 0; targetY = 0
    if (!animate || disposed || !enabled()) {
      if (pending) cancel(pending)
      pending = 0; x = 0; y = 0; paint()
    } else if (!pending && (x || y)) pending = frame(tick)
  }
  return {
    move(clientX, clientY) {
      if (disposed || !enabled()) return
      const box = bounds()
      if (!box.width || !box.height) return
      targetX = Math.max(-.5, Math.min(.5, (clientX - box.left) / box.width - .5))
      targetY = Math.max(-.5, Math.min(.5, (clientY - box.top) / box.height - .5))
      if (!pending) pending = frame(tick)
    },
    reset,
    dispose() { disposed = true; reset(false) },
  }
}
