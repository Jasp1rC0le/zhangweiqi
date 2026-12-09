import http, { requestWithUserSession } from './http'
import { readChatStream } from './chatStream.js'
import { isDirectScheduleCompletion } from '@/utils/naturalSchedule'
export const readUnifiedTimetable = (monday, view, classId, signal) =>
  http.get('/api/timetable/unified', { params: { monday, view: view || undefined, classId: classId || undefined }, signal })
export const readUnifiedDay = (date, signal) => http.get('/api/timetable/unified/day', { params: { date }, signal })
export const queryOwnTimetable = (query, signal) => http.get('/api/timetable/unified/query', { params: query, signal })
export const askOwnTimetable = (request, signal) => http.post('/api/timetable/unified/ask', request, { signal, timeout: 120000 })
export async function askOwnTimetableStream(request, signal, handlers = {}) {
  const base = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/$/, '')
  const data = await requestWithUserSession((token, scopedSignal) => fetch(`${base}/api/timetable/unified/ask/stream`, {
    method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(request), credentials: 'include', signal: scopedSignal,
  }), (response, lease) => readChatStream(response, handlers, { ...lease,
    validateCompletion: value => isDirectScheduleCompletion(value) ||
      (value?.version === 1 && (value.query != null || typeof value.clarification === 'string') && typeof value.interpreter?.provider === 'string'),
  }), { signal, timeoutMs: 190000 })
  return { data }
}
export const readUnifiedTimetablePage = (monday, view, classId, signal, page = 0) =>
  http.get('/api/timetable/unified/page', { params: { monday, view: view || undefined, classId: classId || undefined, page, size: 50 }, signal })
export const readUnifiedScopesPage = (view, page, search, signal) =>
  http.get('/api/timetable/unified/scopes/page', { params: { view: view || undefined, page, size: 50, search: search || undefined }, signal })
