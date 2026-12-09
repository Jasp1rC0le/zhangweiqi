// Layout only: preserves every authorized entry and never infers a missing clock.
export function timetableGrid(entries = [], bells = []) {
  const positioned = [], extras = []
  for (const entry of entries) {
    if (Number.isInteger(entry.startPeriod) && Number.isInteger(entry.endPeriod) && entry.startPeriod >= 1 && entry.endPeriod >= entry.startPeriod && entry.endPeriod <= 16 && entry.weekday >= 1 && entry.weekday <= 7) positioned.push(entry)
    else extras.push(entry)
  }
  const maxPeriod = positioned.length ? Math.max(8, ...positioned.map(entry => entry.endPeriod)) : 0
  const rows = Array.from({ length: maxPeriod }, (_, index) => ({ period: index + 1, ...bells.find(bell => bell.period === index + 1) }))
  const groups = []
  for (let weekday = 1; weekday <= 7; weekday++) {
    const day = positioned.filter(entry => entry.weekday === weekday).sort((a, b) => a.startPeriod - b.startPeriod || a.endPeriod - b.endPeriod || String(a.id).localeCompare(String(b.id)))
    let current
    for (const entry of day) {
      if (!current || entry.startPeriod > current.end) {
        current = { weekday, start: entry.startPeriod, end: entry.endPeriod, entries: [entry] }
        groups.push(current)
      } else { current.entries.push(entry); current.end = Math.max(current.end, entry.endPeriod) }
    }
  }
  // Join only clean, adjacent blocks of the same class. Keep every original
  // lesson so its attendance and edit actions still target the exact segment.
  const joined = []
  for (const group of groups) {
    const previous = joined.at(-1)
    if (previous && group.entries.length === 1 && contiguousCourse([...previous.entries, group.entries[0]], bells)) {
      previous.entries.push(group.entries[0]); previous.end = group.end; previous.continuous = true
    } else joined.push({ ...group, continuous: false })
  }
  return { rows, groups: joined.map(group => ({ ...group, key: JSON.stringify(group.entries.map(entry => entry.id)), tone: courseTone(group.entries[0].name) })), extras }
}
export function contiguousCourse(entries, bells = []) {
  if (entries.length < 2) return false
  const first = entries[0]
  if (!first.name?.trim() || !first.date) return false
  const minutes = value => /^\d{2}:\d{2}(?::\d{2})?$/.test(value || '') ? Number(value.slice(0,2))*60+Number(value.slice(3,5)) : NaN
  return entries.every((entry, index) => {
    if (entry.cancelled || entry.conflict || ['date','weekday','name','room','teacher','className'].some(key => (entry[key] ?? '') !== (first[key] ?? ''))) return false
    if (!index) return true
    const before = entries[index-1]
    const end = minutes(before.endTime || bells.find(bell => bell.period === before.endPeriod)?.end)
    const start = minutes(entry.startTime || bells.find(bell => bell.period === entry.startPeriod)?.start)
    return entry.startPeriod === before.endPeriod + 1 && Number.isFinite(start-end) && start-end >= 0 && start-end <= 30
  })
}
export function courseTone(name = '') {
  let hash = 0
  for (const char of name) hash = (hash * 31 + char.codePointAt(0)) | 0
  return Math.abs(hash) % 5
}
