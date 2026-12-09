import { SESSION_REVISION_KEY } from '../api/sessionSync.js'
import { DRAFT_TTL_MS } from './draftRecovery.js'

const key = 'campthink-chat-reply-v1'
const validId = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/
const validConversation = value => Number.isSafeInteger(value) && value > 0

function ownerKey(user) {
  const id = String(user?.id ?? '')
  const school = String(user?.schoolId ?? '')
  return /^[1-9]\d*$/.test(id) && /^[1-9]\d*$/.test(school) ? id + ':' + school : null
}

// Resume an authenticated receipt read, never an identity or a model request.
export function createChatReplyCheckpoint({
  storage = () => window.sessionStorage,
  revision = () => window.localStorage.getItem(SESSION_REVISION_KEY),
  now = Date.now,
} = {}) {
  function clear() {
    try { storage()?.removeItem(key) } catch { /* Storage may be disabled. */ }
  }

  function read(user) {
    const owner = ownerKey(user)
    if (!owner) return null
    try {
      const raw = storage()?.getItem(key)
      if (!raw) return null
      const saved = raw.length <= 1000 ? JSON.parse(raw) : null
      const time = now()
      if (saved?.owner === owner && saved.revision === revision()
        && (saved.revision === null || typeof saved.revision === 'string')
        && typeof saved.id === 'string' && validId.test(saved.id) && validConversation(saved.conversationId)
        && Number.isSafeInteger(saved.savedAt) && saved.savedAt <= time && time - saved.savedAt < DRAFT_TTL_MS) {
        return { id: saved.id, conversationId: saved.conversationId }
      }
    } catch { /* An unverifiable checkpoint cannot be used. */ }
    clear()
    return null
  }

  function save(user, attempt) {
    const owner = ownerKey(user)
    if (!owner || typeof attempt?.id !== 'string' || !validId.test(attempt.id) || !validConversation(attempt.conversationId)) return
    try {
      const session = revision()
      if (session === null || typeof session === 'string') {
        storage()?.setItem(key, JSON.stringify({
          owner, revision: session, id: attempt.id, conversationId: attempt.conversationId, savedAt: now(),
        }))
      }
    } catch { /* The existing in-page receipt recovery remains available. */ }
  }

  function forget(user, id) {
    if (read(user)?.id === id) clear()
  }

  return { read, save, forget, clear }
}

export const chatReplyCheckpoint = createChatReplyCheckpoint()
