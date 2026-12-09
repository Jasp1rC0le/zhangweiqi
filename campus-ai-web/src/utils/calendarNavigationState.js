import { calendarBackPreset, calendarBackQuery } from './calendarReturnContext.js'
import { calendarDateTarget } from './calendarDateTarget.js'
const field = 'campthinkCalendar'

// Navigation hints only. Every restored range still goes through authorized scope/calendar reads.
export function readCalendarNavigation(state, owner, path) {
  const saved = state?.[field]
  if (!owner || saved?.owner !== owner || saved.path !== path ||
      !Number.isFinite(saved.scrollTop) || saved.scrollTop < 0 || saved.scrollTop > 10000000) return null
  const target = saved.query === null ? null : calendarBackPreset(saved.query)
  if (saved.query !== null && (!target || target.error)) return null
  const showWeek = typeof saved.showWeek === 'boolean' ? saved.showWeek : undefined
  if (!target && showWeek == null) return null
  const restored = { ...target, ...(showWeek != null ? { showWeek } : {}), scrollTop: saved.scrollTop }
  // Only a selection made while updating the URL can take precedence over it.
  if (showWeek != null && saved.pendingDate != null && (!target || target.date === saved.pendingDate)) {
    try { restored.pendingDate = calendarDateTarget(saved.pendingDate).date } catch { /* Restore the URL instead. */ }
  }
  return restored
}

export function rememberCalendarNavigation(history, owner, path, value, scrollTop = 0) {
  if (!owner || !/^\/timetable(?:[?#]|$)/.test(path || '') || !history?.replaceState) return false
  const { showWeek, pendingDate, ...target } = value ?? {}
  let query = null
  if (Object.keys(target).length || typeof showWeek !== 'boolean') {
    try { query = calendarBackQuery(target) } catch { return false }
  }
  if (!Number.isFinite(scrollTop) || scrollTop < 0 || scrollTop > 10000000) return false
  const saved = { owner, path, query, scrollTop, ...(typeof showWeek === 'boolean' ? { showWeek } : {}),
    ...(pendingDate ? { pendingDate } : {}) }
  if (JSON.stringify(history.state?.[field]) === JSON.stringify(saved)) return true
  try { history.replaceState({ ...history.state, [field]: saved }, '', path); return true }
  catch { return false }
}
