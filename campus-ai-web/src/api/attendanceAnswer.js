import { requestWithUserSession } from './http'
import { readChatStream } from './chatStream.js'
import { validAttendanceCompletion } from '@/utils/attendanceReadRequest'
export async function askAttendance(request, signal, handlers = {}) {
  const base = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/$/, '')
  return requestWithUserSession((token, scopedSignal) => fetch(`${base}/api/teaching/attendance/ask/stream`, {
    method: 'POST', headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify(request), credentials: 'include', signal: scopedSignal,
  }), (response, lease) => readChatStream(response, handlers, { ...lease,
    useBusinessErrors: true,
    validateCompletion: validAttendanceCompletion,
  }), { signal, timeoutMs: 190000 })
}
