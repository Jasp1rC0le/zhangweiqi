import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile, writeFile, mkdir, rm } from 'node:fs/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'
import { parse, compileScript } from '@vue/compiler-sfc'
import { createRenderer, nextTick } from 'vue'
import { createTeachingFlowFixture } from '../design/teachingFlowFixture.js'
import { addDays, chinaDate, mondayOf } from '../src/utils/timetable.js'

const root = fileURLToPath(new URL('../', import.meta.url))
async function settle() { for (let index = 0; index < 20; index++) { await Promise.resolve(); await nextTick() } }
async function calendar({ mobile = false, deferScopes = false, failInitialScope = false, savedDisplay, savedNavigation, url = '/timetable' } = {}) {
  const directory = path.join(root, '.local/component-unit', crypto.randomUUID())
  await mkdir(directory, { recursive: true })
  const previous = { document: globalThis.document, window: globalThis.window }
  const previousStorage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  const storage = new Map()
  if (savedDisplay) storage.set('campthink.calendar.display.v1.2%3A1', savedDisplay)
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: key => storage.get(key), setItem: (key, value) => storage.set(key, value),
  } })
  globalThis.document = { visibilityState: 'visible', addEventListener() {}, removeEventListener() {} }
  const history = { state: { campthinkCalendar: savedNavigation }, replaceState(state) { this.state = state } }
  const location = new URL(url, 'https://example.test')
  globalThis.window = { history, location, matchMedia: () => ({ matches: mobile }),
    requestAnimationFrame: callback => setTimeout(callback, 0), cancelAnimationFrame: clearTimeout,
    addEventListener() {}, removeEventListener() {} }
  await writeFile(path.join(directory, 'bindings.mjs'), `
    import { reactive, ref } from 'vue'
    export const auth = reactive({ user: { id: 2, schoolId: 1 } }), personal = reactive({ schedule: null })
    export const useAuthStore = () => auth, useCourseScheduleStore = () => personal
    export const onBeforeRouteLeave = () => {}
    export const userSessionGeneration = ref(0), calls = []
    const location = globalThis.window.location
    const route = ref({ name: 'timetable', path: location.pathname, fullPath: location.pathname + location.search, query: Object.fromEntries(location.searchParams), hash: '' })
    export const useRoute = () => new Proxy({}, { get: (_, key) => route.value[key] })
    function resolve({ path, query, hash }) {
      const search = new URLSearchParams(query).toString()
      return { fullPath: path + (search ? '?' + search : '') + hash }
    }
    let navigation = 0
    async function replace(target) {
      const current = ++navigation
      await Promise.resolve()
      if (current !== navigation || !auth.user) return
      const { fullPath } = resolve(target)
      if (route.value.fullPath === fullPath) return
      globalThis.window.location.href = new URL(fullPath, globalThis.window.location).href
      route.value = { ...route.value, ...target, fullPath }
    }
    export const useRouter = () => ({ push() {}, resolve, replace })
    let read; export const handle = value => read = value
    export const readUnifiedTimetablePage = (monday, view, classId, signal, page) => { calls.push({ monday, view, classId, signal, page }); return read('/api/timetable/unified/page', { monday, view, classId, page, size: 50 }, signal) }
    export const readUnifiedScopesPage = (view, page, search, signal) => read('/api/timetable/unified/scopes/page', { view, page, search, size: 50 }, signal)
    export const markTeachingNoticeRead = () => {}, readTeachingNotices = () => ({ data: [] })
  `)
  async function compile(file) {
    let code = compileScript(parse(await readFile(path.join(root, 'src/components', file), 'utf8')).descriptor, { id: file }).content
    code = code.replace(/^import (\w+) from ['"][^'"]+\.vue['"]\s*$/gm, 'const $1 = {}')
      .replace(/from ['"](?:@\/stores\/(?:auth|courseSchedule)|@\/api\/(?:http|unifiedTimetable|teaching)|vue-router)['"]/g, "from './bindings.mjs'")
      .replace(/from ['"]@\/utils\/([^'"]+)['"]/g, (_, name) => `from '${pathToFileURL(path.join(root, 'src/utils', name.endsWith('.js') ? name : name + '.js'))}'`)
      .replace(/from 'element-plus'/g, "from './element.mjs'")
      .replaceAll('import.meta.env.DEV', 'false')
    const output = path.join(directory, file + '.mjs'); await writeFile(output, code)
    const component = (await import(pathToFileURL(output))).default; component.render = () => null
    const app = createRenderer({ createElement: () => ({}), createText: () => ({}), createComment: () => ({}), insert() {}, remove() {}, setText() {}, setElementText() {}, patchProp() {}, parentNode: () => null, nextSibling: () => null }).createApp(component)
    return app
  }
  await writeFile(path.join(directory, 'element.mjs'), 'export const ElDialog = {}')
  const bindings = await import(pathToFileURL(path.join(directory, 'bindings.mjs'))), fixture = createTeachingFlowFixture()
  fixture.setActor(2)
  const delays = []
  const scopesGate = Promise.withResolvers()
  let scopeReads = 0
  let hold = false
  let rejectNextWeek = false
  bindings.handle(async (url, params, signal) => {
    if (url.endsWith('/unified/scopes/page')) {
      scopeReads++
      if (deferScopes) await scopesGate.promise
      if (failInitialScope && scopeReads === 1) throw new Error('合成课表权限读取超时')
    }
    const result = await fixture.adapter({ url, method: 'get', params, signal })
    if (rejectNextWeek && url.endsWith('/unified/page')) {
      rejectNextWeek = false
      throw new Error('合成课表读取超时')
    }
    if (hold && url.endsWith('/unified/page')) return new Promise(resolve => delays.push(() => resolve(result)))
    return result
  })
  const app = await compile('UnifiedWeekCalendar.vue'); app.mount({}); await settle()
  return { state: app._instance.setupState, bindings, delays, history, location, pause() { hold = true }, compile,
    rejectNextWeek() { rejectNextWeek = true },
    get scopeReads() { return scopeReads }, releaseScopes: scopesGate.resolve,
    async close() {
      scopesGate.resolve()
      app.unmount(); Object.assign(globalThis, previous)
      if (previousStorage) Object.defineProperty(globalThis, 'localStorage', previousStorage)
      else delete globalThis.localStorage
      await rm(directory, { recursive: true, force: true })
    } }
}

test('mobile opens on the current day and applies the last shortcut once scope becomes available', async () => {
  const app = await calendar({ mobile: true, deferScopes: true })
  try {
    const state = app.state
    assert.equal(state.showWeek, false)
    assert.equal(state.selectedDay, chinaDate())
    assert.equal(state.scopeState.loading, true)
    assert.equal(state.navigationUnavailable, true)
    assert.equal(state.shortcutUnavailable, false)

    state.currentWeek()
    assert.equal(state.showWeek, true)
    state.currentDay()
    assert.equal(state.showWeek, false)
    await settle()
    assert.equal(app.location.searchParams.get('display'), 'day')
    assert.equal(app.scopeReads, 1)
    assert.equal(app.bindings.calls.length, 0)

    app.releaseScopes()
    await settle()
    assert.equal(app.scopeReads, 1)
    assert.equal(app.bindings.calls.length, 1)
    assert.ok(state.state.week)
    assert.equal(state.visibleSelectedDay, chinaDate())
    assert.equal(state.showWeek, false)
  } finally { await app.close() }
})

test('a new visit opens today at every width, including with a legacy saved week preference', async () => {
  for (const options of [{}, { savedDisplay: 'week' }, { mobile: true, savedDisplay: 'week' }]) {
    const app = await calendar(options)
    try {
      assert.equal(app.state.showWeek, false)
      assert.equal(app.state.visibleSelectedDay, chinaDate())
    } finally { await app.close() }
  }
})

test('choosing an exact date before authorization finishes opens that day once the scope is verified', async () => {
  const today = chinaDate(), target = addDays(mondayOf(today), 10)
  const app = await calendar({ deferScopes: true, url: '/timetable?display=week' })
  try {
    const state = app.state
    state.dateDraft = target
    await state.jumpDate(); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(app.location.searchParams.get('date'), target)
    assert.equal(app.scopeReads, 1)
    assert.equal(app.bindings.calls.length, 0)

    app.releaseScopes()
    await settle()
    assert.equal(app.bindings.calls.length, 1)
    assert.equal(app.bindings.calls[0].monday, mondayOf(target))
    assert.equal(state.visibleSelectedDay, target)
  } finally { await app.close() }
})

test('an explicit week link and an attendance return can reopen the week', async () => {
  const weekLink = await calendar({ mobile: true, url: '/timetable?display=week' })
  try {
    assert.equal(weekLink.state.showWeek, true)
  } finally { await weekLink.close() }

  const date = '2026-11-12'
  const returnLink = await calendar({ url: `/timetable?back=1&backDate=${date}&backView=STUDENT&backClass=&backPage=0&backDisplay=week` })
  try {
    assert.equal(returnLink.state.showWeek, true)
    assert.equal(returnLink.state.visibleSelectedDay, date)
    assert.equal(returnLink.state.selectedDayLabel, '11月12日 周四')
  } finally { await returnLink.close() }
})

test('a single-day link restores the selected date independently of browser history', async () => {
  const date = '2026-11-19'
  const app = await calendar({ url: `/timetable?display=day&date=${date}` })
  try {
    assert.equal(app.state.showWeek, false)
    assert.equal(app.state.visibleSelectedDay, date)
    assert.equal(app.scopeReads, 1)
    assert.equal(app.bindings.calls[0].monday, '2026-11-16')
  } finally { await app.close() }
})

test('an explicit single-day link wins over a legacy weekly browser snapshot', async () => {
  const url = '/timetable?display=day&date=2026-11-19'
  const app = await calendar({ url, savedNavigation: {
    owner: '2:1:0', path: url, scrollTop: 420, showWeek: true,
    query: { back: '1', backView: 'STUDENT', backClass: '', backDate: '2026-11-09', backPage: '3' },
  } })
  try {
    assert.equal(app.state.showWeek, false)
    assert.equal(app.state.visibleSelectedDay, '2026-11-19')
    assert.equal(app.state.navigationRestore, null)
    assert.deepEqual(app.bindings.calls.map(({ monday, view, classId, page }) => ({ monday, view, classId, page })),
      [{ monday: '2026-11-16', view: 'STUDENT', classId: '', page: 0 }])
  } finally { await app.close() }
})

test('a reload during a date change restores the new day even before scopes have loaded', async () => {
  const url = '/timetable?display=week&date=2026-11-09'
  const app = await calendar({ url, deferScopes: true, savedNavigation: {
    owner: '2:1:0', path: url, scrollTop: 0, showWeek: false, query: null, pendingDate: '2026-11-19',
  } })
  try {
    assert.equal(app.state.showWeek, false)
    assert.equal(app.state.selectedDay, '2026-11-19')
    assert.equal(app.location.searchParams.get('display'), 'day')
    assert.equal(app.location.searchParams.get('date'), '2026-11-19')
    assert.equal(app.history.state.campthinkCalendar.pendingDate, undefined)
    app.releaseScopes(); await settle()
    assert.deepEqual(app.bindings.calls.map(({ monday }) => monday), ['2026-11-16'])
  } finally { await app.close() }
})

test('switching the day from an attendance return keeps the checked view and starts on the first course page', async () => {
  const app = await calendar({ url: '/timetable?back=1&backDate=2026-11-12&backView=STUDENT&backClass=&backPage=4&backDisplay=week&display=day&date=2026-11-19' })
  try {
    assert.equal(app.state.showWeek, false)
    assert.equal(app.state.selectedDay, '2026-11-19')
    assert.equal(app.bindings.calls[0].view, 'STUDENT')
    assert.equal(app.bindings.calls[0].page, 0)
  } finally { await app.close() }
})

test('reopening an unchanged attendance return retains that course page', async () => {
  const app = await calendar({ url: '/timetable?back=1&backDate=2026-11-19&backView=STUDENT&backClass=&backPage=4&backDisplay=week&display=week&date=2026-11-19' })
  try {
    assert.equal(app.state.selectedDay, '2026-11-19')
    assert.equal(app.bindings.calls[0].view, 'STUDENT')
    assert.equal(app.bindings.calls[0].page, 4)
  } finally { await app.close() }
})

test('switching from a later weekly page to a day before scope loads starts at page zero', async () => {
  const date = '2026-11-19'
  const query = `back=1&backDate=${date}&backView=STUDENT&backClass=&backPage=2&backDisplay=week`
  const app = await calendar({ deferScopes: true, url: `/timetable?${query}` })
  try {
    const state = app.state
    assert.equal(state.scopeState.loading, true)
    assert.equal(state.coursePage, 2)
    assert.equal(state.showWeek, true)

    state.setDisplay(false)
    await settle()
    assert.equal(state.showWeek, false)
    assert.equal(app.location.searchParams.get('display'), 'day')
    assert.equal(app.history.state.campthinkCalendar.query.backPage, '0')
    assert.equal(app.scopeReads, 1)
    assert.equal(app.bindings.calls.length, 0)

    app.releaseScopes()
    await settle()
    assert.equal(app.bindings.calls[0].page, 0)
    assert.equal(app.bindings.calls[0].view, 'STUDENT')
    assert.equal(state.visibleSelectedDay, date)
  } finally { await app.close() }
})

test('an invalid explicit date does not silently open the current week', async () => {
  const app = await calendar({ url: '/timetable?display=day&date=2026-11-31' })
  try {
    assert.match(app.state.scopeState.error, /日期无效/)
    assert.equal(app.scopeReads, 0)
    assert.equal(app.bindings.calls.length, 0)
  } finally { await app.close() }
})

test('this week preserves the selected day, and today explicitly resets it', async () => {
  const app = await calendar()
  try {
    const state = app.state, before = app.bindings.calls.length, original = state.state.week
    assert.ok(original, state.state.error)
    const picked = original.monday === chinaDate() ? addDays(original.monday, 1) : original.monday
    state.dateDraft = picked; await state.jumpDate(); await settle()
    assert.equal(app.bindings.calls.length, before); assert.equal(state.state.week, original)
    assert.equal(state.visibleSelectedDay, picked); assert.equal(state.state.loading, false)
    state.currentWeek(); await settle(); assert.equal(app.bindings.calls.length, before)
    assert.equal(state.showWeek, true)
    assert.equal(app.location.searchParams.get('date'), picked)
    state.setDisplay(false); await settle()
    assert.equal(state.visibleSelectedDay, picked)
    assert.equal(app.location.searchParams.get('display'), 'day')
    assert.equal(app.history.state.campthinkCalendar.query.backDate, picked)
    await state.currentDay(); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(state.visibleSelectedDay, chinaDate())
    assert.equal(app.location.searchParams.get('display'), 'day')
    assert.equal(app.location.searchParams.get('date'), chinaDate())
    assert.equal(app.history.state.campthinkCalendar.path, `/timetable?display=day&date=${chinaDate()}`)
    assert.equal(app.bindings.calls.length, before)
  } finally { await app.close() }
})

test('this week returns from a different week to the current week and day', async () => {
  const today = chinaDate(), monday = mondayOf(today)
  const app = await calendar({ url: `/timetable?display=day&date=${addDays(monday, -3)}` })
  try {
    const state = app.state
    await state.currentWeek(); await settle()
    assert.equal(state.showWeek, true)
    assert.equal(state.visibleMonday, monday)
    assert.equal(state.visibleSelectedDay, today)
    assert.deepEqual(app.bindings.calls.map(call => call.monday), [addDays(monday, -7), monday])
  } finally { await app.close() }
})

test('opening a course in the week view remembers its day without reopening the timetable', async () => {
  const start = '2026-11-15', date = '2026-11-12'
  const app = await calendar({ url: `/timetable?display=week&date=${start}` })
  try {
    const state = app.state, reads = app.bindings.calls.length
    state.highlightCourseDate(date)
    await settle()
    assert.equal(state.showWeek, true)
    assert.equal(app.location.searchParams.get('date'), date)
    assert.equal(app.history.state.campthinkCalendar.query.backDate, date)
    assert.equal(app.bindings.calls.length, reads)

    state.setDisplay(false)
    await settle()
    assert.equal(app.location.searchParams.get('display'), 'day')
    assert.equal(state.visibleSelectedDay, date)
    assert.equal(app.bindings.calls.length, reads)
  } finally { await app.close() }
})

test('an immediate reload can restore the latest display and date, including while a new week is loading', async () => {
  const app = await calendar({ url: '/timetable?display=week' })
  try {
    const state = app.state, monday = state.state.week.monday
    const saved = () => app.history.state.campthinkCalendar
    state.setDisplay(false)
    assert.equal(saved()?.showWeek, false)
    state.selectDay(addDays(monday, 6))
    assert.equal(saved().query.backDate, addDays(monday, 6))

    app.pause()
    state.stepPeriod(1)
    assert.equal(state.state.loading, true)
    assert.equal(saved().query.backDate, addDays(monday, 7))
    assert.equal(saved().query.backView, 'STUDENT')
    assert.equal(saved().showWeek, false)
    state.currentWeek()
    assert.equal(saved().query.backDate, chinaDate())
    assert.equal(saved().showWeek, true)
  } finally { await app.close() }
})

test('rapid week changes keep old dates and data aligned, accept the last intent, and do not lock navigation', async () => {
  const app = await calendar({ url: '/timetable?display=week' })
  try {
    const state = app.state, original = state.state.week, before = app.bindings.calls.length
    const thursday = addDays(original.monday, 3)
    state.selectedDay = thursday; await settle()
    app.pause(); state.stepPeriod(1); await settle()
    assert.equal(state.state.week, original); assert.equal(state.visibleMonday, original.monday)
    assert.equal(state.visibleSelectedDay, thursday)
    assert.equal(state.navigationUnavailable, false); assert.equal(state.recordUnavailable, true)
    state.stepPeriod(1); await settle(); assert.equal(app.bindings.calls[before].signal.aborted, true)
    assert.equal(app.bindings.calls.at(-1).monday, addDays(original.monday, 14))
    app.delays[1](); await settle()
    assert.equal(state.visibleMonday, addDays(original.monday, 14)); assert.equal(state.visibleSelectedDay, addDays(thursday, 14))
    app.delays[0](); await settle(); assert.equal(state.visibleMonday, addDays(original.monday, 14))
  } finally { await app.close() }
})

test('day navigation reuses the current week and stays in single-day mode across a week boundary', async () => {
  const app = await calendar({ url: '/timetable?display=week' })
  try {
    const state = app.state, original = state.state.week.monday
    const reads = app.bindings.calls.length
    state.selectDay(addDays(original, 5)); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(app.location.searchParams.get('date'), addDays(original, 5))
    state.stepPeriod(1); await settle()
    assert.equal(state.visibleSelectedDay, addDays(original, 6))
    assert.equal(app.bindings.calls.length, reads)
    state.stepPeriod(1); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(state.visibleSelectedDay, addDays(original, 7))
    assert.equal(app.location.searchParams.get('date'), addDays(original, 7))
    assert.equal(app.bindings.calls.length, reads + 1)
    await state.currentDay(); await settle()
    assert.equal(state.visibleSelectedDay, chinaDate())
    assert.equal(state.showWeek, false)
    state.setDisplay(true); await settle()
    assert.equal(state.showWeek, true)
    assert.equal(state.visibleMonday, original)
  } finally { await app.close() }
})

test('switching to a single day retries the requested week after a failed read', async () => {
  const app = await calendar({ url: '/timetable?display=week' })
  try {
    const state = app.state, original = state.state.week
    const target = addDays(state.selectedDay, 7)
    app.rejectNextWeek()
    await state.stepPeriod(1); await settle()
    assert.equal(state.state.week, original)
    assert.equal(state.state.stale, true)
    assert.equal(state.selectedDay, target)

    await state.setDisplay(false); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(state.state.stale, false)
    assert.equal(state.state.error, '')
    assert.equal(state.visibleSelectedDay, target)
    assert.equal(state.state.week.monday, mondayOf(target))
    assert.equal(app.location.searchParams.get('date'), target)
  } finally { await app.close() }
})

test('tapping the active single-day view retries its failed initial data load', async () => {
  const app = await calendar({ deferScopes: true, url: '/timetable?display=day&date=2026-11-19' })
  try {
    const state = app.state
    app.rejectNextWeek()
    app.releaseScopes()
    await settle()
    assert.equal(state.state.week, null)
    assert.match(state.state.error, /读取超时/)

    await state.setDisplay(false); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(state.state.error, '')
    assert.equal(state.visibleSelectedDay, '2026-11-19')
    assert.equal(state.state.week.monday, '2026-11-16')
    assert.equal(app.bindings.calls.length, 2)
  } finally { await app.close() }
})

test('single-day mode can recover from a temporary failure to read its authorized scope', async () => {
  const app = await calendar({ failInitialScope: true, url: '/timetable?display=week' })
  try {
    const state = app.state
    assert.match(state.scopeState.error, /权限读取超时/)
    assert.equal(state.state.week, null)

    await state.setDisplay(false); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(state.scopeState.error, '')
    assert.ok(state.state.week)
    assert.equal(app.scopeReads, 2)
    assert.equal(app.bindings.calls.length, 1)
  } finally { await app.close() }
})

test('date shortcuts renew a failed scope read for the requested day or week', async () => {
  for (const weekly of [false, true]) {
    const app = await calendar({ failInitialScope: true, url: '/timetable?display=week&date=2026-10-15' })
    try {
      const state = app.state
      assert.match(state.scopeState.error, /权限读取超时/)
      assert.equal(state.state.week, null)

      if (weekly) await state.currentWeek()
      else await state.currentDay()
      await settle()
      assert.equal(state.showWeek, weekly)
      assert.equal(state.scopeState.error, '')
      assert.equal(state.visibleSelectedDay, chinaDate())
      assert.equal(state.state.week.monday, mondayOf(chinaDate()))
      assert.equal(app.scopeReads, 2)
      assert.equal(app.bindings.calls.length, 1)
      assert.equal(app.location.searchParams.get('display'), weekly ? 'week' : 'day')
    } finally { await app.close() }
  }
})

test('the last view selection wins while a new week is loading', async () => {
  const app = await calendar({ url: '/timetable?display=week' })
  try {
    const state = app.state, original = state.state.week.monday
    const nextDay = addDays(state.selectedDay, 7)
    app.pause()
    state.stepPeriod(1); await settle()
    state.setDisplay(false); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(state.visibleSelectedDay, nextDay)
    assert.equal(state.displayCalendar, false)
    assert.equal(app.location.searchParams.get('date'), nextDay)
    state.setDisplay(true); await settle()
    state.setDisplay(false); await settle()
    assert.equal(app.bindings.calls.at(-2).signal.aborted, true)
    app.delays.at(-1)(); await settle()
    assert.equal(state.showWeek, false)
    assert.equal(state.visibleSelectedDay, nextDay)
    assert.equal(state.displayCalendar, true)
    for (const release of app.delays.slice(0, -1)) release()
    await settle()
    assert.equal(state.visibleMonday, addDays(original, 7))
    assert.equal(app.location.searchParams.get('display'), 'day')
  } finally { await app.close() }
})

test('a new calendar session clears a pending old account board synchronously', async () => {
  const app = await calendar({ url: '/timetable?display=week' })
  try {
    const state = app.state
    app.pause(); state.stepPeriod(1); await settle()
    app.bindings.auth.user = null
    assert.equal(state.state.week, null); assert.equal(state.scopeState.data, null)
    app.delays[0](); await settle(); assert.equal(state.state.week, null)
  } finally { await app.close() }
})
test('week arrows reject dates beyond the supported range without a request or silent state change', async () => {
  const app = await calendar({ url: '/timetable?display=week' })
  try {
    const state = app.state, reads = app.bindings.calls.length
    for (const [day, delta] of [['2000-01-03', -1], ['2100-12-24', 1]]) {
      const monday = mondayOf(day)
      state.monday = monday; state.selectedDay = day; state.dateError = ''; state.datePicker = { open: false }
      assert.equal(state.periodStepAllowed(delta), false)
      state.stepPeriod(delta); await settle()
      assert.equal(state.monday, monday); assert.equal(app.bindings.calls.length, reads)
      assert.ok(state.dateError); assert.equal(state.datePicker.open, true)
    }
  } finally { await app.close() }
})

test('empty, daytime and late-course boards keep school period rails; a new week closes old details', async () => {
  const app = await calendar(), visual = await app.compile('VisualTimetable.vue')
  try {
    const week = app.state.state.week
    // The actual compiled component receives changing props through its mounted instance.
    visual.mount({}); const props = visual._instance.props, state = visual._instance.setupState
    props.monday = mondayOf(chinaDate()); props.bells = week.bells
    props.entries = [{ id: 'synthetic-late', weekday: 3, startPeriod: 11, endPeriod: 12, name: '晚课' }]
    await settle(); assert.ok(state.rows.length >= 12)
    state.details = true; state.selected = props.entries; props.disabled = true
    assert.equal(state.details, false); assert.deepEqual(state.selected, [])
    props.entries = []; await settle(); assert.equal(state.rows.length, Math.max(8, week.bells.length))
    props.selectedDay = addDays(props.monday, 3); await settle(); assert.equal(state.selectedIndex, 3)
  } finally { visual.unmount(); await app.close() }
})
