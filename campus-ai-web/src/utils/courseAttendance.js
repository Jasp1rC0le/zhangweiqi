import { validatedDetailPage } from './teaching.js'
import { readAfterTeachingCooldown } from './attendanceCorrections.js'

export function leaveEligibleEntries(entries, now = Date.now()) {
  if (!Number.isFinite(now)) return []
  return entries.filter(entry => {
    const start = Date.parse(`${entry.date}T${entry.startTime}+08:00`)
    const end = Date.parse(`${entry.date}T${entry.endTime}+08:00`)
    return entry.lessonId && !entry.cancelled && entry.attendance !== 'EXCUSED' &&
      Number.isFinite(start) && Number.isFinite(end) && end > start && end > now
  }).sort((a, b) => `${a.date} ${a.startTime} ${a.id}`.localeCompare(`${b.date} ${b.startTime} ${b.id}`))
}

export function attendanceRequestActions(detail, now = Date.now()) {
  const start = Date.parse(detail?.lesson?.startsAt), end = Date.parse(detail?.lesson?.endsAt)
  const own = detail?.entries?.length === 1 && !detail.lesson?.cancelled && Number.isFinite(now) && Number.isFinite(start) && Number.isFinite(end) && end > start
  const started = own && now >= start
  const ended = own && now >= end
  const needsLeave = !!own && detail.entries[0].status !== 'EXCUSED'
  const appeal = needsLeave && !!started && (ended || detail.lesson.finalized === true || detail.entries[0].status !== 'UNKNOWN')
  return {
    leave: needsLeave && !ended && !appeal,
    appeal,
    correction: !!started,
  }
}

// This reader accepts one owner-scoped student row only. It never derives a
// formal lesson identifier from a title, classroom or personal import.
export function createCourseAttendance({ scope, state, read }) {
  let generation = 0, controller, disposed = false
  function reset() {
    generation++; controller?.abort()
    Object.assign(state, { detail: null, loading: false, error: '' })
  }
  async function load(lesson) {
    if (!scope() || disposed) return false
    controller?.abort(); controller = new AbortController()
    const key = scope(), epoch = ++generation, signal = controller.signal
    const current = () => !disposed && !!key && key === scope() && generation === epoch && !signal.aborted
    state.loading = true; state.error = ''
    try {
      const { data } = await readAfterTeachingCooldown(() => read(lesson, 'STUDENT', 0, '', signal), current)
      if (!current()) return false
      const page = validatedDetailPage(data, lesson, 0, '')
      if (page.total !== 1 || page.detail.entries.length !== 1 || page.detail.canMark || page.detail.canRecordAbsence)
        throw new Error('本人考勤范围异常，请重新读取')
      state.detail = page.detail
      return true
    } catch (failure) {
      if (current()) {
        state.detail = null
        state.error = failure.response?.data?.message || failure.message || '考勤暂时无法读取，请重试'
      }
      return false
    } finally { if (current()) state.loading = false }
  }
  return { load, reset, dispose() { disposed = true; reset() } }
}
