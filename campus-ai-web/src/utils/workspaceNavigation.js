// One small daily navigation; task-specific workspaces live in the header.
export function workspaceToolsPlacement(width, height, anchorRight, anchorBottom) {
  const menuWidth = Math.min(300, width - 24)
  const top = anchorBottom + 8
  return {
    top: `${top}px`,
    right: `${Math.min(Math.max(12, width - anchorRight), Math.max(12, width - menuWidth - 12))}px`,
    maxHeight: `${Math.max(0, height - top - 16)}px`,
  }
}

export const primaryNavigation = Object.freeze(
  [
    { name: 'chat', label: 'AI助手', path: '/chat', icon: 'assistant' },
    { name: 'timetable', label: '课表', path: '/timetable', icon: 'timetable' },
    { name: 'teaching', label: '考勤', path: '/zhongde-attendance', icon: 'attendance' },
  ].map(Object.freeze),
)

export function createBottomNavigationDrag(activate, environment = globalThis) {
  let active
  let drop
  let frame
  let suppressClickUntil = 0
  const now = () => environment.performance.now()
  const clampIndex = value => Math.max(0, Math.min(primaryNavigation.length - 1, value))
  const isHorizontal = (dx, dy) => Math.abs(dx) >= 12 && Math.abs(dx) > Math.abs(dy) * 1.4

  function clearPosition(rail) {
    rail.removeAttribute('data-rail-dragging')
    rail.style.removeProperty('--rail-drag-index')
  }
  function stopTracking() {
    if (frame !== undefined) environment.cancelAnimationFrame(frame)
    frame = undefined
    active = undefined
  }
  function cancel(event) {
    if (event && active?.id !== event.pointerId) return
    if (active?.locked) {
      suppressClickUntil = now() + 420
      clearPosition(active.rail)
    }
    stopTracking()
    if (!event && drop) {
      clearPosition(drop.rail)
      drop = undefined
    }
  }

  return {
    start(event) {
      if (event.isPrimary === false) return cancel()
      if (event.button !== 0) return
      cancel()
      suppressClickUntil = 0
      const rail = event.currentTarget
      const width = rail.querySelector('.mobile-primary-selection')?.getBoundingClientRect().width
      const index = primaryNavigation.findIndex(item => item.name === rail.dataset.active)
      if (!(width > 0) || index < 0) return
      active = { rail, width, index, id: event.pointerId, x: event.clientX, y: event.clientY,
        reduced: environment.matchMedia?.('(prefers-reduced-motion: reduce)').matches }
    },
    move(event) {
      const drag = active
      if (!drag || drag.id !== event.pointerId) return
      const dx = event.clientX - drag.x
      const dy = event.clientY - drag.y
      if (!drag.locked) {
        if (Math.abs(dy) >= 12 && Math.abs(dy) >= Math.abs(dx)) return cancel(event)
        if (!isHorizontal(dx, dy)) return
        drag.locked = true
        try { drag.rail.setPointerCapture(event.pointerId) } catch { /* The pointer can already be gone. */ }
      }
      if (drag.reduced) return
      drag.position = clampIndex(drag.index + dx / drag.width)
      if (frame !== undefined) return
      frame = environment.requestAnimationFrame(() => {
        frame = undefined
        drag.rail.setAttribute('data-rail-dragging', '')
        drag.rail.style.setProperty('--rail-drag-index', String(drag.position))
      })
    },
    end(event) {
      const drag = active
      if (!drag || drag.id !== event.pointerId) return
      stopTracking()
      const dx = event.clientX - drag.x
      const horizontal = isHorizontal(dx, event.clientY - drag.y)
      if (!drag.locked && !horizontal) return
      suppressClickUntil = now() + 420
      const travel = Math.abs(dx)
      const steps = horizontal && travel >= 30 ? Math.sign(dx) * Math.max(1, Math.round(travel / drag.width)) : 0
      const target = clampIndex(drag.index + steps)
      if (target === drag.index) return clearPosition(drag.rail)
      drag.rail.removeAttribute('data-rail-dragging')
      if (!drag.reduced) drag.rail.style.setProperty('--rail-drag-index', String(target))
      drop = drag
      const finish = () => {
        if (drop !== drag) return
        drop = undefined
        clearPosition(drag.rail)
      }
      Promise.resolve(activate(primaryNavigation[target])).then(finish, finish)
    },
    cancel,
    lostCapture(event) {
      // A button's implicit touch capture can move to the rail as the drag begins.
      if (event.target === event.currentTarget) cancel(event)
    },
    click(event) {
      if (!suppressClickUntil || now() > suppressClickUntil || event.detail === 0) return
      suppressClickUntil = 0
      event.preventDefault()
      event.stopImmediatePropagation()
    },
  }
}

export const workspaceTools = Object.freeze(
  [
    { name: 'account', label: '个人信息', path: '/account', icon: 'sources', description: '账号、身份与通知设置' },
    { name: 'feedback', label: '问题反馈', path: '/feedback', icon: 'feedback', description: '遇到问题直接告诉我们' },
  ].map(Object.freeze),
)
