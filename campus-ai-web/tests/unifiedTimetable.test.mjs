import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createTeachingFlowFixture } from '../design/teachingFlowFixture.js'
import { addDays } from '../src/utils/timetable.js'
import {
  createUnifiedTimetable,
  validatedUnifiedWeek,
} from '../src/utils/unifiedTimetable.js'
const opts = { timeout: 3000 }
const response = async () =>
  (
    await createTeachingFlowFixture().adapter({
      url: '/api/timetable/unified',
      method: 'get',
      params: {},
    })
  ).data
const deferred = () => {
  let resolve, reject
  const promise = new Promise((a, b) => {
    resolve = a
    reject = b
  })
  return { promise, resolve, reject }
}
function movedWeek(original, monday) {
  return { ...original, monday, sunday: addDays(monday, 6), next: null, attention: null,
    entries: original.entries.map(entry => ({ ...entry, date: addDays(monday, entry.weekday - 1) })) }
}
test('week navigation retains the actual old date and rows until an atomically validated reply', opts, async () => {
  const original = await response(), state = {}, pending = deferred(), next = addDays(original.monday, 7)
  let calls = 0
  const r = createUnifiedTimetable({ owner: () => '2:1:1', state, read: async () => ++calls === 1 ? { data: original } : pending.promise })
  await r.load(original.monday, 'STUDENT', '')
  const board = state.week, switching = r.load(next, 'STUDENT', '')
  assert.equal(state.week, board); assert.equal(state.week.monday, original.monday)
  assert.equal(state.loading, true); assert.equal(state.stale, true)
  pending.resolve({ data: movedWeek(original, next) }); await switching
  assert.equal(state.week.monday, next); assert.equal(state.loading, false); assert.equal(state.stale, false)
  assert.ok(state.week.entries.every(entry => entry.date === addDays(next, entry.weekday - 1)))
})
test('rapid forward and backward week taps accept only the newest request, even out of order', opts, async () => {
  const original = await response(), state = {}, delayed = [], signals = []
  const r = createUnifiedTimetable({ owner: () => '2:1:1', state, read: async (_m, _v, _c, signal) => {
    signals.push(signal)
    if (signals.length === 1) return { data: original }
    const request = deferred(); delayed.push(request); return request.promise
  } })
  await r.load(original.monday, 'STUDENT')
  const forward = r.load(addDays(original.monday, 7), 'STUDENT'), back = r.load(addDays(original.monday, -7), 'STUDENT')
  assert.equal(signals[1].aborted, true); assert.equal(state.week.monday, original.monday)
  delayed[1].resolve({ data: movedWeek(original, addDays(original.monday, -7)) }); await back
  delayed[0].resolve({ data: movedWeek(original, addDays(original.monday, 7)) }); await forward
  assert.equal(state.week.monday, addDays(original.monday, -7)); assert.equal(state.loading, false)
})
test('failed or malformed next-week reads retain their correctly dated snapshot, but permission denial clears it', opts, async () => {
  const original = await response(), state = {}; let mode = 'ok'
  const r = createUnifiedTimetable({ owner: () => '2:1:1', state, read: async () => {
    if (mode === 'offline') throw new Error('synthetic offline')
    if (mode === 'forbidden') throw { response: { status: 403 } }
    return { data: original }
  } })
  await r.load(original.monday, 'STUDENT')
  const next = addDays(original.monday, 7)
  for (mode of ['offline', 'wrong-date']) {
    await r.load(next, 'STUDENT'); assert.equal(state.week.monday, original.monday); assert.equal(state.stale, true); assert.ok(state.error)
  }
  mode = 'forbidden'; await r.load(next, 'STUDENT'); assert.equal(state.week, null); assert.equal(state.pagination, null)
})
test('retained week snapshots never cross class, role or account-session boundaries', opts, async () => {
  const original = await response()
  for (const boundary of ['class', 'role', 'session']) {
    const state = {}, pending = deferred(); let principal = '2:1:1', calls = 0
    const r = createUnifiedTimetable({ owner: () => principal, state, read: async () => ++calls === 1 ? { data: original } : pending.promise })
    await r.load(original.monday, 'STUDENT', '')
    if (boundary === 'session') principal = '2:1:2'
    const switchScope = r.load(addDays(original.monday, 7), boundary === 'role' ? 'TEACHER' : 'STUDENT', boundary === 'class' ? 'different-class' : '')
    assert.equal(state.week, null, boundary); assert.equal(state.pagination, null, boundary)
    r.reset(); pending.resolve({ data: original }); await switchScope; assert.equal(state.week, null)
  }
})
test('private schedule revision matches the existing million-version server contract',opts,async()=>{
  const value=await response()
  for(const revision of [0,150001,1000000]){value.summary.personalRevision=revision;assert.equal(validatedUnifiedWeek(value).summary.personalRevision,revision)}
  for(const revision of [-1,1000001,0.5,'1000000']){value.summary.personalRevision=revision;assert.throws(()=>validatedUnifiedWeek(value))}
})
test(
  'same-query refresh retains readable data but marks it stale until success',
  opts,
  async () => {
    const data = await response(),
      state = {},
      d = deferred()
    let reads = 0
    const r = createUnifiedTimetable({
      owner: () => '2:1:1',
      state,
      read: () => (++reads === 1 ? Promise.resolve({ data }) : d.promise),
    })
    await r.load(data.monday, 'STUDENT', '')
    const original = state.week,
      p = r.load(data.monday, 'STUDENT', '')
    assert.equal(state.week, original)
    assert.equal(state.stale, true)
    assert.equal(state.loading, true)
    d.resolve({ data })
    await p
    assert.equal(state.stale, false)
    assert.equal(state.loading, false)
  },
)
test('failed transient refresh keeps stale data; privilege rejection clears it', opts, async () => {
  const data = await response(),
    state = {}
  let status = 0
  const r = createUnifiedTimetable({
    owner: () => '2:1:1',
    state,
    read: async () => {
      if (status) throw { response: { status } }
      return { data }
    },
  })
  await r.load(data.monday, 'STUDENT')
  status = 503
  await r.load(data.monday, 'STUDENT')
  assert.ok(state.week)
  assert.equal(state.stale, true)
  status = 403
  await r.load(data.monday, 'STUDENT')
  assert.equal(state.week, null)
  assert.equal(state.stale, false)
})
test(
  'scope switch clears old rows and late old response cannot replace newer scope',
  opts,
  async () => {
    const data = await response(),
      state = {},
      old = deferred()
    let calls = 0
    const r = createUnifiedTimetable({
      owner: () => '4:1:1',
      state,
      read: () =>
        ++calls === 1
          ? Promise.resolve({ data })
          : calls === 2
            ? old.promise
            : Promise.reject({ response: { status: 403 } }),
    })
    await r.load(data.monday, 'STUDENT')
    const slow = r.load(data.monday, 'STUDENT')
    const changed = r.load(data.monday, 'SECRETARY')
    assert.equal(state.week, null)
    await changed
    old.resolve({ data })
    await slow
    assert.equal(state.week, null)
    assert.match(state.error, /读取失败|重试/)
  },
)
test('account/epoch change and dispose abort discard pending response', opts, async () => {
  const data = await response(),
    state = {},
    d = deferred()
  let owner = '2:1:1',
    signal
  const r = createUnifiedTimetable({
    owner: () => owner,
    state,
    read: (a, b, c, s) => {
      signal = s
      return d.promise
    },
  })
  const p = r.load(data.monday, 'STUDENT')
  owner = '2:1:2'
  r.reset()
  assert.equal(signal.aborted, true)
  d.resolve({ data })
  await p
  assert.equal(state.week, null)
})
test('wrong queried week or role cannot be accepted', opts, async () => {
  const data = await response(),
    state = {}
  const r = createUnifiedTimetable({ owner: () => '2:1:1', state, read: async () => ({ data }) })
  await r.load('2026-01-05', 'STUDENT')
  assert.equal(state.week, null)
  assert.match(state.error, /范围/)
  await r.load(data.monday, 'TEACHER')
  assert.equal(state.week, null)
  assert.match(state.error, /范围/)
})
test(
  'malformed dates clocks counts and focus targets reject before rendering',
  opts,
  async () => {
    const original = await response()
    for (const mutate of [
      (v) => (v.entries[0].date = '2026-02-30'),
      (v) => (v.entries[0].startTime = '25:00'),
      (v) => (v.entries[0].counts = { unknown: -1 }),
      (v) => (v.bells[0].period = 2),
      (v) => (v.next = { id: '10000000-0000-4000-8000-000000999999' }),
    ]) {
      const value = structuredClone(original)
      mutate(value)
      assert.throws(() => validatedUnifiedWeek(value))
    }
    original.next = { ...original.next, name: 'not authoritative' }
    const parsed = validatedUnifiedWeek(original)
    assert.notEqual(parsed.next.name, 'not authoritative')
  },
)
test(
  'UI delegates joining to backend and guards stale operations; importer remains a secondary task',
  opts,
  () => {
    const calendar = readFileSync(
      new URL('../src/components/UnifiedWeekCalendar.vue', import.meta.url),
      'utf8',
    )
    assert.match(calendar, /<VisualTimetable/)
    assert.match(calendar, /<TeachingChangeNotices/)
    assert.doesNotMatch(calendar, /calendar-notices|readTeachingNotices/)
    assert.match(calendar, /:record-disabled="recordUnavailable"/)
    assert.match(calendar, /:entries="state.week.entries"/)
    assert.match(calendar, /:counts="state.week.summary.attendance"/)
    const chat = readFileSync(new URL('../src/views/ChatView.vue', import.meta.url), 'utf8')
    assert.match(chat, /import \{ queryOwnTimetable, askOwnTimetableStream \} from '@\/api\/unifiedTimetable'/)
    const page = readFileSync(new URL('../src/views/TimetableView.vue', import.meta.url), 'utf8')
    assert.match(page, /<CourseSchedulePanel[^>]*:manage-only="true"/)
    assert.equal((page.match(/<CourseSchedulePanel\b/g) || []).length, 1, 'scope bootstrap must not remount and discard an import draft')
  },
)
