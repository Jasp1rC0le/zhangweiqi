import { ATTENDANCE_STATUSES, attendanceMarkLabel, canSelectAttendanceStatus, sameAttendanceMark, validatedDetailPage, validateMarkReceipt } from './teaching.js'

// One serial writer per visible roster. Desired choices stay separate from confirmed receipts.
export function createInstantRollCall({ context, state, write, read, apply, settled = () => {}, onIntent = () => {}, online = () => true }) {
  let epoch = 0, controller, disposed = false, running = false
  const desired = new Map()
  const key = value => value && JSON.stringify([value.owner, value.id, value.page, value.search])
  const current = (scope, turn) => !disposed && turn === epoch && scope === key(context())
  function publish() {
    state.pending = desired.size
    state.choices = Object.fromEntries([...desired].map(([id, value]) => [id, value.status]))
    state.periodChoices = Object.fromEntries([...desired].map(([id, value]) => [id, value.absencePeriods]))
  }
  function reset() {
    epoch++; controller?.abort(); desired.clear(); running = false
    Object.assign(state, { busy: false, pending: 0, choices: {}, periodChoices: {}, saved: {}, lastReceipt: null, blocked: false, error: '', reconciling: false })
  }
  reset()
  function accept(next, batch, scope, turn, verifiedRead = false) {
    if (!current(scope, turn)) return false
    apply(next)
    const confirmed = new Map(next.detail.entries.map(entry => [entry.studentId, entry]))
    for (const item of batch) {
      const entry = confirmed.get(item.studentId)
      const target = desired.get(item.studentId)
      if (target?.sequence === item.sequence) desired.delete(item.studentId)
      else if (target) target.observed = entry
      if (!verifiedRead) state.saved[item.studentId] = entry.status
    }
    const single = batch.length === 1 ? confirmed.get(batch[0].studentId) : null
    const label = single
      ? `${single.name} · ${attendanceMarkLabel(single.status, single.absencePeriods, next.detail.plannedPeriods)}`
      : `${batch.length} 人`
    state.lastReceipt = { at: Date.now(), label, verifiedRead }
    publish(); return true
  }
  async function readCurrentPage(before, scope, turn, signal) {
    state.reconciling = true
    try {
      const c = context(), response = await read(c.id, c.page, c.search, signal)
      if (!current(scope, turn)) return null
      const next = validatedDetailPage(response.data, c.id, c.page, c.search)
      if (next.detail.lesson.revision < before.lesson.revision) throw new Error('名单尚未同步')
      return next
    } catch (error) {
      if (current(scope, turn) && [401, 403, 404].includes(error.response?.status)) {
        reset()
        apply(null)
      }
      return null
    } finally {
      if (current(scope, turn)) state.reconciling = false
    }
  }
  async function reviewPending(before, scope, turn, signal, submitted = []) {
    // Mark the ambiguity before reading: even the readback can be interrupted.
    for (const mark of submitted) {
      const latest = desired.get(mark.studentId)
      if (latest && !sameAttendanceMark(latest, mark)) {
        latest.uncertainWrite = { revision: before.lesson.revision, status: mark.status, absencePeriods: mark.absencePeriods }
      }
    }
    const next = await readCurrentPage(before, scope, turn, signal)
    if (!current(scope, turn)) return false
    if (!next) {
      state.blocked = true
      state.error = '暂时无法核对名单。请稍后重试。'
      return false
    }

    const { detail } = next
    const open = detail.canMark && !detail.lesson.cancelled
    const sameTime = before.lesson.startsAt === detail.lesson.startsAt && before.lesson.endsAt === detail.lesson.endsAt
    const samePeriods = before.plannedPeriods === detail.plannedPeriods
    const rows = new Map(detail.entries.map(row => [row.studentId, row]))
    const sent = new Map(submitted.map(mark => [mark.studentId, mark]))
    const preserveDeviceReviews = [...desired.values()].some(choice => choice.preserveDeviceReviews)
    const confirmed = []
    let conflicts = 0
    let heldForReview = 0
    let waitingForEarlierWrite = false
    for (const [studentId, choice] of desired) {
      const row = rows.get(studentId)
      const comparable = sameTime && samePeriods && row && !row.leaveApproved
        && row.studentNumber === choice.observed.studentNumber && row.classId === choice.observed.classId
      const held = preserveDeviceReviews && choice.status === 'ON_TIME' && row?.deviceReviewPending
      const newEvidence = (row?.currentCheckIn && !choice.observed.currentCheckIn) ||
        (row?.offlineLeaveState === 'CONFIRMED' && choice.observed.offlineLeaveState !== 'CONFIRMED')
      const eligible = open && comparable && !held && !newEvidence && (choice.status === 'UNKNOWN' || canSelectAttendanceStatus(detail, choice.status))
      const earlier = choice.uncertainWrite
      const canStillArrive = earlier?.revision === detail.lesson.revision
      if (comparable && sameAttendanceMark(row, choice) && !canStillArrive) {
        confirmed.push({ studentId, ...choice })
      } else if (eligible && canStillArrive && sameAttendanceMark(row, choice)) {
        // The visible row is still at the old revision. It cannot confirm the newer tap yet.
        waitingForEarlierWrite = true
      } else if (eligible && (sameAttendanceMark(row, sent.get(studentId)) ||
          (earlier && detail.lesson.revision === earlier.revision + 1 && !row.currentCheckIn && sameAttendanceMark(row, earlier)))) {
        choice.observed = row
      } else if (!eligible || !sameAttendanceMark(row, choice.observed)) {
        desired.delete(studentId)
        conflicts++
        if (held) heldForReview++
      }
      if (earlier && detail.lesson.revision > earlier.revision) delete choice.uncertainWrite
    }
    if (confirmed.length) {
      accept(next, confirmed, scope, turn, true)
    } else {
      apply(next)
      publish()
    }
    state.blocked = desired.size > 0
    if (!open && conflicts > 0) state.error = '点名已关闭，已显示实际记录。'
    else if (heldForReview > 0) state.error = `${heldForReview} 人正在核验设备，保留待点名。${state.blocked ? '请核对剩余选择后重试。' : ''}`
    else if (conflicts > 0) state.error = state.blocked
      ? '部分学生记录已更新。请核对剩余选择后重试。'
      : '学生记录已更新。请查看最新状态后再点选。'
    else if (waitingForEarlierWrite) state.error = '上一条保存尚未确认。请核对后重试，以最后一次点选为准。'
    else state.error = state.blocked ? '名单已更新。请核对后重试。' : ''
    return conflicts === 0 && (open || !desired.size)
  }
  async function drain() {
    if (running || disposed || state.blocked || !desired.size) return
    const c = context(), scope = key(c), turn = epoch
    if (!c?.owner || !c.detail || !online()) { state.blocked = true; state.error = '离线，尚未保存'; return }
    running = true; state.busy = true; controller = new AbortController()
    try {
      while (current(scope, turn) && desired.size && !state.blocked) {
        const now = context(), before = now.detail
        const batch = [...desired].map(([studentId, value]) => ({ studentId, ...value }))
        if (!before?.canMark || before.lesson.cancelled || batch.some(item => !before.entries.some(row => row.studentId === item.studentId && !row.leaveApproved) || item.status !== 'UNKNOWN' && !canSelectAttendanceStatus(before, item.status))) {
          state.blocked = true; state.error = '课程或点名权限已变化，请重新核对'; break
        }
        // An unchanged row needs a write only to settle an older, timed-out tap.
        const rows = new Map(before.entries.map(row => [row.studentId,row]))
        const unchangedToConfirm = new Set(batch.filter(item => item.uncertainWrite?.revision === before.lesson.revision &&
          sameAttendanceMark(rows.get(item.studentId), item)).map(item => item.studentId))
        const changed = batch.filter(item => !sameAttendanceMark(rows.get(item.studentId), item) || unchangedToConfirm.has(item.studentId))
        if (!changed.length) { accept({ ...now.roster, detail: before }, batch, scope, turn); continue }
        const remaining = before.lesson.counts.unknown + changed.reduce((sum, item) => sum + Number(item.status === 'UNKNOWN') - Number(before.entries.find(row => row.studentId === item.studentId).status === 'UNKNOWN'), 0)
        const payload = { revision: before.lesson.revision, marks: changed.map(({studentId,status,absencePeriods}) =>
          absencePeriods==null?{studentId,status}:{studentId,status,absencePeriods}), reason: '教师点选记录或更正考勤状态',
          finish: remaining === 0, ...(unchangedToConfirm.size ? { confirmUnchanged: true } : {}), ...(changed.some(item => item.preserveDeviceReviews) ? { preserveDeviceReviews: true } : {}) }
        try {
          const response = await write(now.id, payload, now.page, now.search, controller.signal)
          if (!current(scope, turn)) return
          const next = validatedDetailPage(response.data, now.id, now.page, now.search)
          validateMarkReceipt(next.detail, before, payload)
          accept(next, batch, scope, turn)
        } catch (error) {
          if (!current(scope, turn)) return
          const status = error.response?.status
          if ([401,403].includes(status)) {
            reset(); state.blocked = true; state.error = '点名权限已变化，请重新登录或核对授权'; apply(null); return
          }
          if (status === 409) {
            await reviewPending(before, scope, turn, controller.signal)
            break
          }
          if (!status || status === 408 || status >= 500) {
            await reviewPending(before, scope, turn, controller.signal, changed)
            break
          }
          state.blocked = true
          state.error = error.response?.data?.message || '未能确认保存，请核对后重试'
        }
      }
    } finally {
      if (current(scope, turn)) {
        running = false
        state.busy = false
        if (!desired.size && !state.blocked && !state.error) settled()
      }
    }
  }
  let sequence = 0
  function chooseMany(items, { preserveDeviceReviews = false } = {}) {
    const c = context()
    if (disposed || state.blocked || state.reconciling || !c?.owner || !c.detail?.canMark || !items.length || new Set(items.map(row => row.studentId)).size !== items.length) return false
    if (items.some(item => !Object.hasOwn(ATTENDANCE_STATUSES, item.status) || !c.detail.entries.some(row => row.studentId === item.studentId && !row.leaveApproved) || item.status !== 'UNKNOWN' && !canSelectAttendanceStatus(c.detail, item.status))) return false
    if (items.some(({status,absencePeriods})=>absencePeriods!=null&&
      (status!=='ABSENT'||!Number.isInteger(absencePeriods)||absencePeriods<1||!(absencePeriods<c.detail.plannedPeriods)))) return false
    onIntent()
    state.error = ''
    for (const {studentId,status,absencePeriods=null} of items) {
      const prior = desired.get(studentId)
      const observed = prior?.observed ?? c.detail.entries.find(row => row.studentId === studentId)
      desired.set(studentId, { status, absencePeriods, preserveDeviceReviews, sequence: ++sequence, observed, uncertainWrite: prior?.uncertainWrite })
    }
    publish(); void drain(); return true
  }
  async function retry() {
    if (disposed || state.busy || running || !state.blocked || !desired.size || !online()) return false
    const c = context(), scope = key(c), turn = epoch
    if (!c?.owner) return false
    onIntent(); state.busy = true; controller = new AbortController()
    try {
      if (!await reviewPending(c.detail, scope, turn, controller.signal) || !current(scope, turn)) return false
      state.blocked = false
      state.error = ''
    } finally {
      if (current(scope, turn)) state.busy = false
    }
    await drain(); return !state.blocked && !desired.size
  }
  return { choose: (studentId,status,absencePeriods) => chooseMany([{studentId,status,absencePeriods}]), chooseMany, retry, reset, dispose() { reset(); disposed = true } }
}
