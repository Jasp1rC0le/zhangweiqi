import { SESSION_REVISION_KEY } from '../api/sessionSync.js'
import { checkInLessonId } from './checkInLink.js'

const STORAGE_KEY = 'campthink-device-approval-readback-v1'
const MAX_ENTRIES = 20
const TTL = 15 * 60 * 1000

function validEntry(entry, time) {
  return (entry?.kind === 'classroom' || entry?.kind === 'night')
    && checkInLessonId(entry.contextId) && checkInLessonId(entry.roundId) && checkInLessonId(entry.requestId)
    && (entry.kind !== 'night' || entry.contextId === entry.roundId)
    && Number.isSafeInteger(entry.sentAt) && entry.sentAt <= time && time - entry.sentAt < TTL
}

export function deviceApprovalReadbackFor(user, kind, contextId, browser = globalThis, now = Date.now) {
  const principal = String(user?.id ?? ''), school = String(user?.schoolId ?? '')
  const owner = /^[1-9]\d{0,18}$/.test(principal) && /^[1-9]\d{0,18}$/.test(school)
  const matches = entry => entry.kind === kind && entry.contextId === contextId
  let storage, revision, pending = []
  try {
    if (owner) {
      revision = browser.localStorage.getItem(SESSION_REVISION_KEY)
      storage = browser.sessionStorage
    }
  } catch { /* This page can still check its own in-memory attempt. */ }
  const scope = JSON.stringify([school, principal, revision])

  function entries() {
    try {
      if (storage) {
        if (browser.localStorage.getItem(SESSION_REVISION_KEY) !== revision) return []
        const raw = storage.getItem(STORAGE_KEY)
        const saved = raw && raw.length < 6000 ? JSON.parse(raw) : null
        pending = saved?.scope === scope && Array.isArray(saved.pending) ? saved.pending.slice(-MAX_ENTRIES) : []
      }
    } catch { /* Preserve the page's most recent attempt when storage is unavailable. */ }
    const time = now()
    return pending.filter(entry => validEntry(entry, time))
      .map(({ kind, contextId, requestId, roundId, sentAt }) => ({ kind, contextId, requestId, roundId, sentAt }))
  }

  function persist(next) {
    pending = next
    try {
      if (!storage || browser.localStorage.getItem(SESSION_REVISION_KEY) !== revision) return
      if (next.length) storage.setItem(STORAGE_KEY, JSON.stringify({ scope, pending: next }))
      else storage.removeItem(STORAGE_KEY)
    } catch { storage = undefined }
  }

  return {
    load() { return entries().find(matches) ?? null },
    remember(requestId, roundId) {
      const entry = { kind, contextId, requestId, roundId, sentAt: now() }
      if (!validEntry(entry, entry.sentAt)) return null
      persist([...entries().filter(item => !matches(item)).slice(-(MAX_ENTRIES - 1)), entry])
      return entry
    },
    resolve(requestId) {
      const current = entries()
      const remaining = current.filter(entry => !matches(entry) || entry.requestId !== requestId)
      if (remaining.length !== current.length) persist(remaining)
    },
  }
}
