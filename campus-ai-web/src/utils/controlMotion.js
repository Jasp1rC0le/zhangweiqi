import { createSelectionIndicator } from './selectionIndicator.js'
import { animateContentChange, stopContentMotion } from './interactionMotion.js'

// Decorations follow existing state. They never handle, delay or replay a business action.
export const controlMotionGroups = [
  { selector: '.primary-navigation' },
  { selector: '.table-filters, .table-categories' },
  { selector: '.studio-tabs' },
  { selector: '.work-tabs', scope: '.study-page, .wall-page', content: '.study-fields, .wall-list, .wall-quiet-empty' },
  { selector: '.calendar-day-tabs' },
  { selector: '.visual-days' },
  { selector: '.calendar-view-switch', scope: '.unified-calendar', content: '.visual-timetable, .college-week-agenda' },
  { selector: '.timetable-mode-switch' },
  { selector: '.apple-segmented-control', scope: '.student-workspace', content: '.attendance-register' },
  { selector: '.apple-leave-switch' },
  { selector: '.apple-companion-scope' },
  { selector: '.apple-term-pills' },
  { selector: '.register-tabs', scope: '.attendance-register', content: '.personal-records, .register-table, .register-summary' },
  { selector: '.roll-call-filters', scope: '.roll-call', content: '.roll-call-list, .roll-call-filter-empty' },
  { selector: '.er-date-switch' },
  { selector: '.er-slots' },
  { selector: '.er-buildings', scope: '.empty-rooms-wrap', content: '.er-building-list, .er-state' },
  { selector: '.film-role-nav' },
  { selector: '.theme-mode-switch' },
  { selector: '.admin-sidebar nav[aria-label="后台模块"]', scope: '.admin-page', content: ':scope > main' },
  { selector: '.role-navigation', scope: '.admin-workbench', content: '.workbench-stage' },
  { selector: '.record-kind', scope: '.workbench-stage', content: '.audit-records, .empty-records' },
  { selector: '.analytics-tabs', scope: '.teaching-analytics', content: '.analytics-class-list, .analytics-lesson-list, .analytics-student-list, .analytics-empty' },
  { selector: '.teacher-periods', scope: '.teaching-page', content: '.teacher-range-filters, .teaching-layout, .teaching-empty' },
  { selector: '.request-filters', scope: '.teaching-requests', content: '.request-list, .request-empty' },
  { selector: '.course-import-methods', scope: '.course-import', content: ':scope > :not(.course-import-methods):not(button)' },
  { selector: '.enrollment-modes', scope: '.withdrawal-panel', content: '.reenrollment-actions, .enrollment-actions' },
  { selector: '.calendar-import-platforms', scope: '.calendar-import-action', content: 'ol' },
  { selector: '.home-agenda-controls', scope: '.home-agenda', content: '.home-agenda-body' },
  { selector: '.statistics-period', scope: '.website-statistics', content: '.statistics-charts' },
  { selector: '.inbox-tools', scope: '.change-inbox', content: '.change-rows, .inbox-body>.hint' },
  { selector: '.source-mode, .action-options' },
  { selector: '.instrument-directory', scope: '.instrument-library', content: '.instrument-detail' },
  { selector: '.hero-demo-toolbar > div' },
  { selector: '[data-motion-group]' },
]
const groupSelector = controlMotionGroups.map(item => item.selector).join(', ')
const selectedSelector = ':scope > button:is([aria-pressed="true"], [aria-current="page"], [aria-current="step"], [aria-selected="true"], .active)'
const presses = new WeakMap()
const reduced = environment => environment.matchMedia?.('(prefers-reduced-motion: reduce)').matches

export function pressControl(button, environment = globalThis) {
  if (!button?.animate || button.disabled || button.getAttribute?.('aria-disabled') === 'true' || button.getAttribute?.('aria-busy') === 'true' || reduced(environment)) return null
  if (button.closest?.('[inert], [data-motion-static], .mobile-sidebar-mask, .control-native-source')) return null
  const previous = presses.get(button)
  try { previous?.cancel() } catch { /* Feedback is optional. */ }
  try {
    const style = environment.getComputedStyle?.(button)
    const shadow = style?.boxShadow || 'none'
    const pressed = style?.getPropertyValue('--motion-pressed').trim() || 'inset 0 2px 4px #20395620'
    const effect = button.animate([
      { translate: '0 0', boxShadow: shadow },
      { translate: '0 1px', boxShadow: pressed, offset: .3 },
      { translate: '0 0', boxShadow: shadow },
    ], { duration: 240, easing: 'cubic-bezier(.22,.8,.24,1)', fill: 'none' })
    presses.set(button, effect)
    const done = () => { if (presses.get(button) === effect) presses.delete(button) }
    effect.finished?.then(done, done)
    return effect
  } catch { return null }
}

export function installControlMotion(document, environment = globalThis) {
  if (!document?.body || !environment.MutationObserver || !environment.requestAnimationFrame) return () => {}
  const records = new Map(), animated = new Set()
  let stopped = false
  function add(group) {
    if (records.has(group) || !group.querySelector(selectedSelector)) return
    const config = controlMotionGroups.find(item => group.matches(item.selector))
    const scope = config.scope ? group.closest(config.scope) || group.parentElement : null
    const existing = group.querySelector(':scope > .motion-selection-indicator')
    const marker = existing || document.createElement('span')
    let first = true, current = group.querySelector(selectedSelector), pending = false, frame = null, disposed = false
    if (!existing) {
      marker.className = 'motion-selection-indicator'
      marker.setAttribute('aria-hidden', 'true')
      group.append(marker)
    }
    group.setAttribute('data-depth-group', '')
    const controller = existing ? null : createSelectionIndicator(group, box => {
      if (!box) { marker.dataset.ready = 'false'; return }
      if (first) marker.style.transition = 'none'
      Object.assign(marker.style, { width: `${box.width}px`, height: `${box.height}px`, transform: `translate(${box.x}px,${box.y}px)` })
      marker.dataset.ready = 'true'
      if (first) { first = false; environment.requestAnimationFrame(() => { if (!stopped && group.isConnected) marker.style.removeProperty('transition') }) }
    }, { selector: selectedSelector, environment })
    function paintContent() {
      frame = null
      if (stopped || disposed || !pending || !group.isConnected || !scope?.isConnected) return
      if (current?.disabled || scope.closest('[aria-busy="true"]') || scope.querySelector('[data-motion-wait][aria-busy="true"]')) return
      const roots = [...scope.querySelectorAll(config.content)].filter(element => element.getBoundingClientRect().height > 0)
      if (!roots.length) return
      pending = false
      for (const element of roots.slice(0, 4)) {
        animated.add(element)
        animateContentChange(element, environment, { distance: 9, opacity: .94, duration: 280 })
      }
    }
    function schedule() {
      if (!disposed && pending && frame === null) frame = environment.requestAnimationFrame(paintContent)
    }
    const contentObserver = scope && config.content ? new environment.MutationObserver(schedule) : null
    contentObserver?.observe(scope, { childList: true, subtree: true, attributes: true, attributeFilter: ['aria-busy', 'disabled'] })
    const record = {
      update() {
        const selected = group.querySelector(selectedSelector)
        controller?.update(selected !== current)
        if (selected && selected !== current) { current = selected; pending = Boolean(contentObserver); schedule() }
        else schedule()
      },
      stop() {
        disposed = true; pending = false
        controller?.stop(); contentObserver?.disconnect()
        if (frame !== null) environment.cancelAnimationFrame(frame)
        if (!existing) marker.remove()
        group.removeAttribute('data-depth-group')
      },
    }
    records.set(group, record)
  }
  function discover(node) {
    if (node.nodeType !== 1) return
    const parentGroup = node.closest(groupSelector)
    if (parentGroup) add(parentGroup)
    node.querySelectorAll(groupSelector).forEach(add)
  }
  discover(document.body)
  const observer = new environment.MutationObserver(changes => {
    if (stopped) return
    for (const change of changes) {
      if (change.type === 'childList') {
        change.addedNodes.forEach(discover)
        const hostGroup = change.target?.nodeType === 1 ? change.target.closest(groupSelector) : null
        if (hostGroup) {
          add(hostGroup)
          records.get(hostGroup)?.update()
        }
      } else {
        const group = change.target.closest(groupSelector)
        if (group) { add(group); records.get(group)?.update() }
      }
    }
    for (const [group, record] of records) if (!group.isConnected) { record.stop(); records.delete(group) }
    for (const element of animated) if (!element.isConnected) { stopContentMotion(element); animated.delete(element) }
  })
  observer.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['aria-pressed', 'aria-current', 'aria-selected', 'disabled', 'class'] })
  const press = event => {
    if (event.type === 'click' && event.detail !== 0) return
    const target = event.target.closest?.('#app button, #app a[href], #app summary, .el-overlay button, .cinema-picker button, .el-message-box button, .auth-fullscreen button, .auth-fullscreen a[href]')
    if (target) pressControl(target, environment)
  }
  document.addEventListener('pointerdown', press, { passive: true })
  document.addEventListener('click', press, { passive: true })
  return () => {
    stopped = true; observer.disconnect()
    document.removeEventListener('pointerdown', press); document.removeEventListener('click', press)
    for (const record of records.values()) record.stop()
    for (const element of animated) stopContentMotion(element)
    records.clear(); animated.clear()
  }
}
