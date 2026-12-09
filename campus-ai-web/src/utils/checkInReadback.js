import { SESSION_REVISION_KEY } from '../api/sessionSync.js'
import { checkInLessonId } from './checkInLink.js'

const STORAGE_KEY = 'campthink-check-in-readback-v1'
const NIGHT_STORAGE_KEY = 'campthink-night-check-in-readback-v1'
const READBACK_KEYS = [STORAGE_KEY, NIGHT_STORAGE_KEY]
const TTL_MS = 15 * 60 * 1000
const MAX_LESSONS = 20

function readbackContext(user, browser) {
  const id = String(user?.id ?? ''), school = String(user?.schoolId ?? '')
  if (!/^[1-9]\d{0,18}$/.test(id) || !/^[1-9]\d{0,18}$/.test(school)) return {}
  try {
    return { scope: JSON.stringify([school, id, browser.localStorage.getItem(SESSION_REVISION_KEY)]), storage: browser.sessionStorage }
  } catch { return {} }
}

function freshLessons(entries, time) {
  if (!Array.isArray(entries) || entries.length > MAX_LESSONS) return []
  return entries.filter(item => checkInLessonId(item?.lessonId) &&
    Number.isSafeInteger(item.sentAt) && item.sentAt <= time && time - item.sentAt < TTL_MS)
    .map(item => ({ lessonId: item.lessonId, sentAt: item.sentAt }))
}

function readRecord(storage, key = STORAGE_KEY) {
  try {
    const raw = storage?.getItem(key)
    return raw && raw.length <= 2500 ? JSON.parse(raw) : null
  } catch { return null }
}

function writeRecord(storage, scope, pending, { reauthentication = false, key = STORAGE_KEY } = {}) {
  try {
    if (scope && pending.length) {
      storage?.setItem(key, JSON.stringify({ scope, pending, ...(reauthentication ? { reauthentication: true } : {}) }))
    } else storage?.removeItem(key)
  } catch { /* Recovery remains available until this page is closed. */ }
}

export function clearCheckInReadback(browser = globalThis) {
  for (const key of READBACK_KEYS) {
    try { browser.sessionStorage?.removeItem(key) } catch { /* Storage may be unavailable. */ }
  }
}

// Carry only recent check-in references from the session that expired.
export function prepareCheckInReauthentication(principal, browser = globalThis) {
  const [id, schoolId] = typeof principal === 'string' ? principal.split(':') : []
  const { storage, scope } = readbackContext({ id, schoolId }, browser)
  if (!scope) {
    clearCheckInReadback(browser)
    return
  }
  const now = Date.now()
  for (const key of READBACK_KEYS) {
    const saved = readRecord(storage, key)
    const entries = saved?.scope === scope ? freshLessons(saved.pending, now) : []
    writeRecord(storage, scope, entries, { reauthentication: true, key })
  }
}

// Call only with the identity returned by a successful sign-in, before rotating the revision.
export function takeCheckInReauthentication(user, browser = globalThis) {
  const { storage, scope } = readbackContext(user, browser)
  const pending = new Map()
  if (scope) {
    const now = Date.now()
    for (const key of READBACK_KEYS) {
      const saved = readRecord(storage, key)
      if (saved?.scope === scope && saved.reauthentication === true) {
        const entries = freshLessons(saved.pending, now)
        if (entries.length) pending.set(key, entries)
      }
    }
  }
  clearCheckInReadback(browser)
  return pending
}

export function restoreCheckInReadback(user, pending, browser = globalThis) {
  if (!pending?.size) return
  const { storage, scope } = readbackContext(user, browser)
  if (!scope) return
  const now = Date.now()
  for (const [key, entries] of pending) {
    writeRecord(storage, scope, freshLessons(entries, now), { key })
  }
}

export function checkInReadbackFor(user, browser = globalThis) {
  const { storage, scope } = readbackContext(user, browser)
  return createCheckInReadback(storage, scope)
}

export function nightCheckInReadbackFor(user, browser = globalThis) {
  const { storage, scope } = readbackContext(user, browser)
  return createCheckInReadback(storage, scope, Date.now, NIGHT_STORAGE_KEY)
}

export function createCheckInReadback(storage, scope, now = Date.now, key = STORAGE_KEY) {
  let pending = []

  function persist() {
    if (!scope) return
    writeRecord(storage, scope, pending, { key })
  }

  function prune() {
    const fresh = freshLessons(pending, now())
    if (fresh.length !== pending.length) {
      pending = fresh
      persist()
    }
  }

  const saved = readRecord(storage, key)
  if (saved?.reauthentication !== true || saved.scope !== scope) {
    if (scope && saved?.scope === scope) pending = freshLessons(saved.pending, now())
    persist()
  }

  return {
    latest() {
      prune()
      return pending.at(-1)?.lessonId ?? ''
    },
    has(lessonId) {
      prune()
      return pending.some(item => item.lessonId === lessonId)
    },
    remember(lessonId) {
      if (!checkInLessonId(lessonId)) return
      prune()
      pending = pending.filter(item => item.lessonId !== lessonId).slice(-(MAX_LESSONS - 1))
      pending.push({ lessonId, sentAt: now() })
      persist()
    },
    resolve(lessonId) {
      const remaining = pending.filter(item => item.lessonId !== lessonId)
      if (remaining.length === pending.length) return
      pending = remaining
      persist()
    },
  }
}
