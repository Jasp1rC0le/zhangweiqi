import { dayNumber } from './timetable.js'
import { createScheduleExportResource } from './scheduleExport.js'

export function calendarDevice(navigator = {}, agent = navigator.userAgent || '') {
  const embedded = /MicroMessenger|QQ\//i.test(agent)
  const apple = /iPhone|iPad|iPod/i.test(agent) || /Mac/i.test(navigator.platform || '') && navigator.maxTouchPoints > 1
  const harmony = /HarmonyOS|OpenHarmony|HuaweiBrowser|HUAWEI/i.test(agent)
  return { platform: apple ? 'apple' : harmony ? 'harmony' : /Android/i.test(agent) ? 'android' : 'desktop', embedded }
}
export const CALENDAR_GUIDES = Object.freeze({
  apple: ['点击导入手机日历', '在系统日历确认订阅', '在日历中检查提醒'],
  android: ['点击导入手机日历', '系统面板选择支持ICS的日历', '确认添加课程'],
  harmony: ['保存课表日历文件', '日历中打开添加／导入日程', '从文件导入并确认'],
  desktop: ['打开课表日历文件', '选择使用的日历', '确认导入课程'],
})
export async function calendarFileBatches(file, count, limit = 30) {
  if (!Number.isSafeInteger(count) || count < 1 || count > 2000 || !Number.isSafeInteger(limit) || limit < 1 || limit > 30 || file.blob.size > 4 * 1024 * 1024) throw new Error('日历分批信息异常，请重新准备')
  const text = await file.blob.text(), events = [...text.matchAll(/^BEGIN:VEVENT\r\n[\s\S]*?^END:VEVENT\r\n/gm)]
  if (events.length !== count || !text.startsWith('BEGIN:VCALENDAR\r\n') || !events.length) throw new Error('日历课程数量不一致，未生成不完整批次')
  const header = text.slice(0, events[0].index), tail = text.slice(events.at(-1).index + events.at(-1)[0].length)
  if (tail !== 'END:VCALENDAR\r\n' || events.some((event, i) => i && event.index !== events[i - 1].index + events[i - 1][0].length)) throw new Error('日历结构异常，请重新准备')
  const ids = events.map(event => event[0].replace(/\r\n[ \t]/g, '').match(/^UID:([^\r\n]+)\r?$/m)?.[1])
  if (ids.some(id => !id) || new Set(ids).size !== count) throw new Error('日历课程编号异常，未拆分')
  const files = [], base = file.filename.replace(/\.ics$/i, '')
  for (let i = 0; i < count; i += limit) {
    const rows = events.slice(i, i + limit)
    files.push({ blob: new Blob([header, ...rows.map(row => row[0]), tail], { type: 'text/calendar;charset=UTF-8' }), filename: `${base}_${i + 1}-${i + rows.length}.ics`, count: rows.length })
  }
  return { files, identity: ids.join('\n') }
}
export function checkedCalendarLink(value, origin, now = Date.now()) {
  if (!value || typeof value.active !== 'boolean' || ![5, 10, 15, 30].includes(value.minutes)
    || typeof value.from !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value.from) || !Number.isFinite(dayNumber(value.from))
    || new Date(value.from + 'T00:00:00Z').toISOString().slice(0, 10) !== value.from
    || typeof value.to !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value.to) || !Number.isFinite(dayNumber(value.to))
    || new Date(value.to + 'T00:00:00Z').toISOString().slice(0, 10) !== value.to || dayNumber(value.to) < dayNumber(value.from) || dayNumber(value.to) - dayNumber(value.from) >= 210
    || value.count != null && (!Number.isSafeInteger(value.count) || value.count < 1 || value.count > 2000)) throw new Error('日历准备信息异常，请重试')
  if (value.active) {
    let url
    try { url = new URL(value.url) } catch { throw new Error('日历地址未核对，请重试') }
    if (url.origin !== origin || url.username || url.password || url.search || url.hash
      || !/^\/api\/calendar-feed\/[a-f0-9]{64}\.[A-Za-z0-9_-]{43}\/calendar\.ics$/.test(url.pathname)
      || url.protocol !== 'https:' && !(['localhost', '127.0.0.1'].includes(url.hostname) && url.protocol === 'http:')
      || !Number.isFinite(Date.parse(value.expiresAt)) || Date.parse(value.expiresAt) <= now || Date.parse(value.expiresAt) > now + 181 * 86400000)
      throw new Error('日历地址或有效期未核对，请重试')
  } else if (value.url != null || value.expiresAt != null) throw new Error('日历状态未核对，请重试')
  return value
}

// All capability/credential-bearing state stays in this owner-bound closure, not localStorage.
export function createCalendarImport({ owner, minutes, revision = () => '', active, state, readLink, enableLink, revokeLink,
  readAccess, prepare, download, origin, now = Date.now, digest, fileBatchSize = 0 }) {
  let generation = 0, controller, disposed = false, file, preview, verifiedAt = 0, meta, preparedScope = '', attemptedScope = '', metaScope = ''
  let batches = [], batchIndex = 0, batchIdentity = ''
  const fileState = {}
  const scope = () => owner() && active() ? JSON.stringify([owner(), minutes(), revision()]) : ''
  const resource = createScheduleExportResource({ owner: () => !disposed ? scope() : '', state: fileState,
    readAccess, prepare, download, now, ...(digest ? { digest } : {}), onFile: (blob, filename) => { file = { blob, filename } } })
  function reset() {
    generation++; controller?.abort(); resource.reset(true); file = null; preview = null; meta = null; verifiedAt = 0; preparedScope = ''; attemptedScope = ''; metaScope = ''
    batches = []; batchIndex = 0; batchIdentity = ''
    Object.assign(state, { busy: false, ready: false, count: 0, error: '', notice: '', hasLink: false, batch: 0, batches: 0, batchCount: 0 })
  }
  const current = (key, epoch) => !disposed && key && key === scope() && epoch === generation
  async function warm() {
    const previous = { scope: preparedScope, index: batchIndex, identity: batchIdentity }
    reset(); const key = scope(), epoch = generation
    if (!key) return false
    attemptedScope = key
    controller = new AbortController(); state.busy = true
    try {
      const response = await readLink(controller.signal)
      if (!current(key, epoch)) return false
      meta = checkedCalendarLink(response.data, origin, now()); metaScope = key; state.hasLink = meta.active
      if (!await resource.access() || !current(key, epoch)) throw new Error(fileState.error || '日历能力未读取，请重试')
      const filter = { source: 'PERSONAL', view: 'STUDENT', from: meta.from, to: meta.to, classId: '', period: 'ALL', format: 'ICS', search: '', includeCancelled: true, reminderMinutes: minutes() }
      if (!await resource.prepare(filter) || !current(key, epoch)) throw new Error(fileState.error || '日历未准备好，请重试')
      preview = fileState.preview
      if (!await resource.download() || !current(key, epoch)) throw new Error(fileState.error || '日历文件未核对，请重试')
      const plan = fileBatchSize ? await calendarFileBatches(file, preview.count, fileBatchSize) : { files: [{ ...file, count: preview.count }], identity: '' }
      if (!current(key, epoch)) return false
      batches = plan.files; batchIdentity = plan.identity
      if (previous.scope === key && previous.identity === batchIdentity) batchIndex = Math.min(previous.index, batches.length - 1)
      Object.assign(state, { batch: batchIndex + 1, batches: batches.length, batchCount: batches[batchIndex].count })
      verifiedAt = now(); preparedScope = key; state.count = preview.count; state.ready = true
      return true
    } catch (failure) {
      if (current(key, epoch)) state.error = failure.response?.status === 404 ? '日历直导服务暂未就绪，请稍后重试' : failure.response?.data?.message || failure.message || '日历未准备好，请重试'
      return false
    } finally { if (current(key, epoch)) state.busy = false }
  }
  // The SHA/MIME-checked snapshot is valid only for its owner, course revision,
  // reminder setting and server-issued expiry. Synchronous access preserves the
  // click activation required by mobile file sharing; it never mints a feed URL.
  function readyFile() {
    return !disposed && preparedScope && preparedScope === scope() && preview && file && state.ready && !state.busy
      && now() >= verifiedAt && Date.parse(preview.expiresAt) > now() ? batches[batchIndex] : null
  }
  async function verifiedFile() {
    if (readyFile()) return readyFile()
    const currentScope = scope()
    if (disposed || !currentScope || state.busy) return null
    if (preparedScope ? preparedScope !== currentScope : attemptedScope !== currentScope) return null
    return await warm() ? readyFile() : null
  }
  async function subscription() {
    const key = scope(), epoch = generation
    if (!key || disposed || state.busy) return null
    controller = new AbortController(); state.busy = true; state.error = ''
    try {
      const response = await enableLink(minutes(), controller.signal)
      if (!current(key, epoch)) return null
      const value = checkedCalendarLink(response.data, origin, now())
      if (!value.active || value.minutes !== minutes() || !value.count) throw new Error('日历订阅范围未核对，请重试')
      meta = value; metaScope = key; state.hasLink = true; state.count = value.count
      return value.url
    } catch (failure) { if (current(key, epoch)) state.error = failure.response?.data?.message || failure.message || '日历暂未打开，请重试'; return null }
    finally { if (current(key, epoch)) state.busy = false }
  }
  async function revoke() {
    const key = scope(), epoch = generation
    if (!key || disposed || state.busy) return false
    controller = new AbortController(); state.busy = true; state.error = ''
    try {
      await revokeLink(controller.signal); if (!current(key, epoch)) return false
      state.hasLink = false; meta = null; metaScope = ''; state.notice = '站内链接已停用，手机已保存的日程请在日历中移除'
      return true
    } catch { if (current(key, epoch)) state.error = '未能确认停用结果，请重试'; return false }
    finally { if (current(key, epoch)) state.busy = false }
  }
  return { warm, readyFile, verifiedFile, subscription, revoke, reset,
    stepBatch(direction) {
      if (![1, -1].includes(direction) || !readyFile() || batchIndex + direction < 0 || batchIndex + direction >= batches.length) return false
      batchIndex += direction; Object.assign(state, { batch: batchIndex + 1, batchCount: batches[batchIndex].count, notice: '' }); return true
    },
    currentLink() { return !disposed && metaScope === scope() && scope() && meta?.active && meta.minutes === minutes() && Date.parse(meta.expiresAt) > now() ? meta.url : null },
    notice(text) { state.notice = text }, fail(text) { state.error = text },
    clearFeedback() { state.error = ''; state.notice = '' },
    dispose() { disposed = true; reset(); resource.dispose() } }
}
