import test from 'node:test'
import { deepEqual, equal, doesNotMatch } from 'node:assert/strict'
import { createChatReplyCheckpoint } from '../src/utils/chatReplyCheckpoint.js'

const owner = { id: 12, schoolId: 1 }
const first = { id: '00000000-0000-4000-8000-000000000001', conversationId: 17 }
const later = { id: '00000000-0000-4000-8000-000000000002', conversationId: 18 }

function fixture() {
  let stored = null
  let revision = 'session-a'
  let time = 2_000
  const options = {
    storage: () => ({
      setItem: (name, value) => { stored = value },
      getItem: () => stored,
      removeItem: () => { stored = null },
    }),
    revision: () => revision,
    now: () => time,
  }
  return {
    recovery: createChatReplyCheckpoint(options),
    reopen: () => createChatReplyCheckpoint(options),
    getStored: () => stored,
    switchSession: () => { revision = 'session-b' },
    expire: () => { time += 30 * 60 * 1_000 },
  }
}

test('reload reads only the same account receipt identifiers and resolving an older reply preserves a newer receipt', () => {
  const f = fixture()
  f.recovery.save(owner, { ...first, content: '合成 private question', token: 'ignored' })
  deepEqual(f.reopen().read(owner), first)
  doesNotMatch(f.getStored(), /content|private question|token/)
  f.recovery.save(owner, later)
  f.recovery.forget(owner, first.id)
  deepEqual(f.reopen().read(owner), later)
  f.recovery.forget(owner, later.id)
  equal(f.getStored(), null)
})

test('an account, login-session or age change clears the stored check and cannot restore an old reply', () => {
  const f = fixture()
  f.recovery.save(owner, first)
  equal(f.recovery.read({ ...owner, id: 13 }), null)
  equal(f.getStored(), null)
  f.recovery.save(owner, first)
  f.switchSession()
  equal(f.recovery.read(owner), null)
  f.recovery.save(owner, first)
  f.expire()
  equal(f.recovery.read(owner), null)
  equal(f.getStored(), null)
})

test('if browser storage is denied, cleanup and in-page replies remain usable', () => {
  const f = createChatReplyCheckpoint({ storage: () => { throw new Error('Storage is unavailable') } })
  f.save(owner, first)
  equal(f.read(owner), null)
  f.forget(owner, first.id)
  f.clear()
})
