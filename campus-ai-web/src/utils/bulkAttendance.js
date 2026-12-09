import { computed, onScopeDispose, ref, watch } from 'vue'
import { previewBulkAttendance, readBulkAttendanceReceipt } from '@/api/teaching'
import { ATTENDANCE_STATUSES } from '@/utils/teaching'

const recordedStatuses = Object.entries({
  excused: 'EXCUSED', absent: 'ABSENT', late: 'LATE', earlyLeave: 'EARLY_LEAVE', onTime: 'ON_TIME',
})
const scopeFingerprintValid = value => typeof value === 'string' && /^[a-f0-9]{64}$/.test(value)

export function bulkAttendanceImpact(preview) {
  if (!preview?.breakdown) return null
  const details = recordedStatuses.map(([key, status]) => ({
    status, label: ATTENDANCE_STATUSES[status], count: preview.breakdown[key],
  }))
  return {
    total: details.reduce((total, item) => total + item.count, 0),
    details: details.filter(item => item.count > 0),
  }
}

export function bulkAttendanceScopeLabel(classId, classes) {
  return classId ? classes.find(item => item.id === classId)?.name ?? '原选班级' : '全部班级'
}

export function bulkDeviceReviewNote(count) {
  return count > 0 ? `${count} 人正在核验设备，保留待点名` : ''
}

export function bulkAttendancePreviewMessage(className, count, deviceReviewCount) {
  const review = bulkDeviceReviewNote(deviceReviewCount)
  if (!count) return review || '当前范围没有待点名学生'
  return `将「${className}」的 ${count} 位待点名学生登记为按时到课。${review ? review + '。' : ''}`
}

export async function readBulkPreview(request, classId) {
  const { data } = await previewBulkAttendance(request.id, classId, request.signal)
  const reviewCount = data?.deviceReviewCount ?? 0
  if (!Number.isSafeInteger(data?.revision) || data.revision < 0
      || !Number.isSafeInteger(data?.count) || data.count < 0 || (data.classId ?? null) !== classId
      || !Number.isSafeInteger(reviewCount) || reviewCount < 0 || reviewCount > 0 && !data.breakdown
      || (data.scopeFingerprint != null && !scopeFingerprintValid(data.scopeFingerprint))) {
    throw new Error('待点名人数读取不完整')
  }
  if (data.breakdown != null) {
    const recorded = recordedStatuses.map(([key]) => data.breakdown[key])
    if (data.breakdown.unknown !== data.count + reviewCount || recorded.some(count => !Number.isSafeInteger(count) || count < 0)
        || !Number.isSafeInteger(recorded.reduce((total, count) => total + count, data.breakdown.unknown))) {
      throw new Error('考勤人数读取不完整')
    }
  }
  return data
}

export function createBulkAttendanceAttempt(preview) {
  return { revision: preview.revision, classId: preview.classId ?? null, count: preview.count,
    requestId: crypto.randomUUID(), scopeFingerprint: preview.scopeFingerprint ?? undefined }
}

export function validateBulkReceipt(data, attempt) {
  const revisionMatches = attempt.scopeFingerprint
    ? data?.scopeFingerprint === attempt.scopeFingerprint && data?.previewRevision === attempt.revision
      && Number.isSafeInteger(data.revision) && data.revision > attempt.revision
    : data?.scopeFingerprint == null && data?.previewRevision == null && data?.revision === attempt.revision + 1
  if (!revisionMatches || data?.count !== attempt.count
      || (data.classId ?? null) !== attempt.classId) throw new Error('保存回执不完整')
  const undone = data.undoneRevision != null
  if ((undone && (!Number.isSafeInteger(data.undoneRevision) || data.undoneRevision <= data.revision || data.reversible === true))
      || (attempt.undo && !undone)) throw new Error('撤销回执未确认')
  return { undone, revision: data.undoneRevision ?? data.revision }
}

export function needsBulkReadback(failure) {
  const status = failure.response?.status
  return !status || status === 408 || status === 429 || status >= 500
}

export async function readBulkReceipt(request, attempt) {
  const { data } = await readBulkAttendanceReceipt(request.id, attempt.requestId, request.signal, attempt.undo)
  if (attempt.undo && data?.undoneRevision == null) {
    validateBulkReceipt(data, { ...attempt, undo: false })
    return null
  }
  if (data == null) throw new Error('保存回执不完整')
  return data
}

export function useBulkReceiptRecheck(target, canRead, apply) {
  const scope = computed(target)
  const key = computed(() => scope.value && JSON.stringify([scope.value.owner, scope.value.id, scope.value.attempt.requestId]))
  const checkedThrough = ref(0)
  const failedAt = ref(0)
  const reading = ref(false)
  let controller
  const due = computed(() => {
    const receipt = scope.value
    return receipt && !receipt.attempt.undo && receipt.rosterRevision > Math.max(receipt.revision, checkedThrough.value)
      ? receipt.rosterRevision : 0
  })
  const pending = computed(() => due.value > 0)
  const failed = computed(() => pending.value && failedAt.value === due.value)

  async function check() {
    if (!pending.value || failed.value || controller || !canRead()) return
    const { id, owner, attempt } = scope.value
    const revision = due.value, identity = key.value
    const request = new AbortController()
    const { signal } = request
    controller = request
    reading.value = true
    const sameContext = () => !signal.aborted && key.value === identity
    const current = () => sameContext() && canRead()
    try {
      const data = await readBulkReceipt({ id, signal }, attempt)
      if (!current() || scope.value.attempt !== attempt) return
      await apply({ id, owner, signal, current }, attempt, data, { background: true })
      if (current()) checkedThrough.value = revision
    } catch {
      if (sameContext() && scope.value.attempt === attempt) failedAt.value = revision
    } finally {
      if (controller === request) {
        controller = undefined
        reading.value = false
      }
    }
  }

  // Wait for the roster's version to advance. A failed read can be retried explicitly or on the next version.
  watch([due, canRead, reading], check)
  watch(key, () => {
    controller?.abort()
    controller = undefined
    reading.value = false
    checkedThrough.value = failedAt.value = 0
  }, { flush: 'sync' })
  onScopeDispose(() => controller?.abort())
  return { pending, failed, retry() { failedAt.value = 0; void check() } }
}

export function unsavedBulkResult(attempt) {
  return attempt.undo ? '本次撤销未保存' : '本次批量登记未保存'
}

function bulkStorageKey(owner, lessonId) {
  const [userId, schoolId] = owner.split(':')
  return `campthink-bulk-attendance:${schoolId}:${userId}:${lessonId}`
}

export function loadBulkAttempt(owner, lessonId) {
  try {
    const value = JSON.parse(sessionStorage.getItem(bulkStorageKey(owner, lessonId)))
    if (value && typeof value.requestId === 'string' && Number.isSafeInteger(value.revision)
        && Number.isSafeInteger(value.count) && value.count > 0
        && (value.scopeFingerprint == null || scopeFingerprintValid(value.scopeFingerprint))
        && (value.classId === null || typeof value.classId === 'string')) return value
  } catch { /* Recovery is still available for a request in this view. */ }
  return null
}

export function storeBulkAttempt(owner, lessonId, attempt) {
  try {
    const key = bulkStorageKey(owner, lessonId)
    if (attempt) sessionStorage.setItem(key, JSON.stringify(attempt))
    else sessionStorage.removeItem(key)
  } catch { /* Keep the live request available in memory. */ }
}
