<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, useId, watch } from 'vue'
import { ArrowLeft, CircleCheck, Close, Iphone, Refresh, Search } from '@element-plus/icons-vue'
import { approveCheckInDevice, approveNightDeviceReview, findCheckInDeviceReview, findNightDeviceReview,
  readCheckInDeviceApproval, readCheckInDeviceReviews, readNightDeviceApproval, readNightDeviceReviews } from '@/api/teaching'
import { isTeachingAdmissionRejection } from '@/api/teachingRetry'
import { userSessionGeneration } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import { checkInLessonId } from '@/utils/checkInLink'
import { deviceReviewRemainingMs, deviceReviewTime, sameDeviceReviewStudent } from '@/utils/deviceReview'
import { deviceApprovalReadbackFor } from '@/utils/deviceApprovalReadback'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import { teachingClock } from '@/utils/teaching'
import '@/styles/attendance-sheet-motion.css'

const reviewEffects = {
  ACTIVATE: { button: '启用并登记', summary: '启用这个浏览器，登记本次签到。' },
  KEEP: { button: '确认并登记', summary: '用已核验的浏览器登记本次签到。' },
  REPLACE: { button: '更换并登记', summary: '启用这个浏览器并停用原浏览器，登记本次签到。' },
}

const props = defineProps({
  lessonId: { type: String, default: '' },
  roundId: { type: String, required: true },
  count: { type: Number, required: true },
  nightRollCall: Boolean,
  disabled: Boolean,
  roundActive: { type: Boolean, default: true },
  entryTarget: { type: Object, default: null },
  inlineEntry: { type: Boolean, default: true },
  hideEntry: Boolean,
})
const emit = defineEmits(['approved', 'updated', 'opened', 'closed'])
const titleId = useId()
const dialog = ref()
const opened = ref(false)
const showingList = ref(false)
const chosenStudent = ref(null)
const rows = ref([])
const listReady = ref(false)
const listHeading = ref(null)
const query = ref('')
const selected = ref(null)
const confirmed = ref(null)
const waitingReceipt = ref(null)
const receiptMissing = ref(false)
const code = ref('')
const error = ref('')
const invalidCode = ref(false)
const loading = ref(false)
const saving = ref(false)
const reviewClock = ref(0)
const auth = useAuthStore()
const receiptScope = computed(() => props.nightRollCall ? props.roundId : props.lessonId)
const readbackForScope = () => deviceApprovalReadbackFor(auth.user, props.nightRollCall ? 'night' : 'classroom', receiptScope.value)
let readback = readbackForScope()
const pendingApproval = shallowRef(readback.load())
let read, write
let expiryTimer
let focusCodeOnEnter = false
let returnToList = false

const shownStudent = computed(() => selected.value ?? chosenStudent.value)
const effect = computed(() => selected.value ? reviewEffects[selected.value.change] : null)
const canReview = computed(() => props.roundActive && !props.disabled)
const listActive = computed(() => opened.value && showingList.value && canReview.value)
const hasMoreReviews = computed(() => props.roundActive && props.count > 0)
const showEntry = computed(() => !props.hideEntry && (pendingApproval.value || props.roundActive
  && (props.inlineEntry || props.entryTarget) && (props.nightRollCall || props.count > 0 || opened.value)))
const matchedExpired = computed(() => expired(selected.value))
const reviewMessage = computed(() => error.value || (expired(shownStudent.value) && !saving.value
  ? '核验码已过期，请让学生重新签到并出示新码。' : ''))

const matches = computed(() => {
  const term = query.value.trim().toLowerCase()
  return rows.value.filter(row => !term || row.name.toLowerCase().includes(term) || row.studentNumber.toLowerCase().includes(term))
})

function prepareRow(row, startedAt) {
  if (!checkInLessonId(row?.id) || typeof row.name !== 'string' || typeof row.studentNumber !== 'string'
      || !Object.hasOwn(reviewEffects, row.change) || row.studentId != null && !checkInLessonId(row.studentId)) return null
  const remaining = deviceReviewRemainingMs(row)
  return Number.isNaN(remaining) ? null : { ...row, deadline: startedAt + remaining }
}

function expired(row, at = reviewClock.value) {
  return (row?.deadline ?? Infinity) <= at
}

function syncReviewDeadline() {
  clearTimeout(expiryTimer)
  const now = performance.now()
  reviewClock.value = now
  if (!opened.value || document.visibilityState !== 'visible') return
  const candidates = showingList.value ? rows.value : [shownStudent.value]
  const next = Math.min(...candidates.map(row => row?.deadline ?? Infinity).filter(time => time > now))
  if (Number.isFinite(next)) expiryTimer = setTimeout(syncReviewDeadline, Math.ceil(next - now))
}

function stopRead() {
  read?.abort()
  read = null
  loading.value = false
}

async function load() {
  if (!listActive.value || saving.value || read || document.visibilityState !== 'visible' || navigator.onLine === false) return
  const request = new AbortController()
  const { lessonId, roundId } = props
  const isCurrent = () => read === request && !request.signal.aborted && listActive.value
    && props.lessonId === lessonId && props.roundId === roundId
  read = request
  loading.value = true
  const startedAt = performance.now()
  try {
    const { data } = await (props.nightRollCall ? readNightDeviceReviews(roundId, request.signal)
      : readCheckInDeviceReviews(lessonId, roundId, request.signal))
    if (!isCurrent()) return
    const current = Array.isArray(data) && data.map(row => prepareRow(row, startedAt))
    if (!current || current.some(row => !row)) throw new Error('核验名单读取不完整')
    const focused = document.activeElement
    const wasInList = focused?.closest('.review-list') && dialog.value?.contains(focused)
    rows.value = current
    listReady.value = true
    error.value = ''
    if (wasInList) {
      await nextTick()
      if (isCurrent() && !focused.isConnected && document.activeElement === document.body) {
        listHeading.value?.focus({ preventScroll: true })
      }
    }
  } catch (failure) {
    if (!isCurrent()) return
    if ([401, 403, 404].includes(failure.response?.status)) {
      rows.value = []
      listReady.value = false
    }
    error.value = failure.response?.data?.message || '核验名单暂未更新，请刷新'
  } finally {
    if (read === request) { read = null; loading.value = false }
  }
}

const listPoll = createForegroundPoll({ interval: 10_000, run: load })
watch(listActive, active => {
  if (active) listPoll.start()
  else listPoll.stop()
})

function reviewVisibilityChanged() {
  syncReviewDeadline()
  if (document.visibilityState === 'visible') void load()
  else if (showingList.value) stopRead()
}

async function findStudent(value) {
  if (!opened.value || showingList.value || !canReview.value || saving.value || read) return
  const request = new AbortController()
  read = request
  loading.value = true
  const startedAt = performance.now()
  const chosen = chosenStudent.value
  const input = { code: value, requestId: chosen?.id }
  try {
    const { data } = await (props.nightRollCall ? findNightDeviceReview(props.roundId, input, request.signal)
      : findCheckInDeviceReview(props.lessonId, { roundId: props.roundId, ...input }, request.signal))
    if (request.signal.aborted) return
    const row = prepareRow(data, startedAt)
    if (!row) throw new Error('核验信息不完整，请刷新页面后重试')
    if (chosen && (chosen.id !== row.id || !sameDeviceReviewStudent(chosen, row))) {
      invalidCode.value = true
      error.value = '核验目标已变化，请返回名单重新选择学生'
      return
    }
    selected.value = row
  } catch (failure) {
    if (!request.signal.aborted) {
      invalidCode.value = failure?.response?.status === 404
      error.value = failure?.response?.data?.message
        || (failure instanceof Error && !failure.isAxiosError ? failure.message : '暂未找到学生，请重新查找')
    }
  } finally {
    if (read === request) { read = null; loading.value = false }
  }
}

async function open() {
  if (opened.value || props.hideEntry) return
  pendingApproval.value = readback.load()
  if (!pendingApproval.value && !canReview.value) return
  rows.value = []
  listReady.value = false
  if (pendingApproval.value) {
    const { requestId, roundId } = pendingApproval.value
    waitingReceipt.value = { id: requestId, roundId }
  }
  opened.value = true
  emit('opened', props.roundId)
  await nextTick()
  if (!opened.value || !dialog.value?.isConnected) return
  dialog.value.showModal()
  if (waitingReceipt.value) void checkApprovalReceipt()
}

function close() {
  dialog.value?.close()
}

function afterClose() {
  if (dialog.value?.open) return
  opened.value = false
  startCodeEntry()
  if (saving.value) {
    // The server might still finish an in-flight write. Recheck the attendance desk.
    write?.abort()
    write = null
    saving.value = false
    emit('updated')
  }
  emit('closed')
}

function select(row, event) {
  if (!canReview.value || error.value || expired(row, performance.now())) {
    syncReviewDeadline()
    return
  }
  stopRead()
  returnToList = true
  focusCodeOnEnter = event.detail === 0 && event.currentTarget.matches(':focus-visible')
  showingList.value = false
  chosenStudent.value = row
  selected.value = null
  code.value = error.value = ''
  invalidCode.value = false
}

function focusReviewStep(section) {
  if (focusCodeOnEnter) {
    focusCodeOnEnter = false
    section.querySelector('input[name=code]')?.focus({ preventScroll: true })
  } else if (dialog.value?.open && !dialog.value.contains(document.activeElement)) {
    section.querySelector('h2')?.focus({ preventScroll: true })
  }
}

function showList(keepSearch = false) {
  showingList.value = true
  chosenStudent.value = selected.value = confirmed.value = null
  if (!keepSearch) query.value = ''
  error.value = ''
  invalidCode.value = false
  void load()
}

function startCodeEntry() {
  stopRead()
  focusCodeOnEnter = false
  returnToList = false
  showingList.value = invalidCode.value = false
  chosenStudent.value = selected.value = confirmed.value = null
  waitingReceipt.value = null
  receiptMissing.value = false
  code.value = error.value = ''
}

function continueReview() {
  if (!hasMoreReviews.value) close()
  else if (returnToList) showList(true)
  else startCodeEntry()
}

function fillCode(event) {
  const next = event.target.value.normalize('NFKC').replace(/[^0-9]/g, '').slice(0, 6)
  event.target.value = next
  if (next === code.value) return
  code.value = next
  error.value = ''
  invalidCode.value = false
  stopRead()
  selected.value = null
  if (next.length === 6) void findStudent(next)
}

function retryLookup() {
  if (loading.value || code.value.length !== 6 || selected.value) return
  error.value = ''
  invalidCode.value = false
  void findStudent(code.value)
}

function clearApproval(requestId) {
  readback.resolve(requestId)
  if (pendingApproval.value?.requestId === requestId) pendingApproval.value = null
}

function leaveReceipt() {
  if (!receiptMissing.value || !waitingReceipt.value || loading.value) return
  clearApproval(waitingReceipt.value.id)
  if (canReview.value) startCodeEntry()
  else close()
}

function showApproved(row, recordedAt = null) {
  clearApproval(row.id)
  confirmed.value = { ...row, recordedAt }
  chosenStudent.value = selected.value = waitingReceipt.value = null
  rows.value = rows.value.filter(item => item.id !== row.id)
  code.value = error.value = ''
  emit('approved')
}

async function checkApprovalReceipt() {
  const row = waitingReceipt.value
  if (!row || read || !opened.value) return
  const request = new AbortController()
  const roundId = row.roundId
  read = request
  loading.value = true
  receiptMissing.value = false
  error.value = ''
  try {
    const { data } = await (props.nightRollCall ? readNightDeviceApproval(roundId, row.id, request.signal)
      : readCheckInDeviceApproval(props.lessonId, row.id, request.signal))
    if (request.signal.aborted || waitingReceipt.value !== row) return
    if (data?.requestId !== row.id || data.roundId !== roundId || typeof data.recordedAt !== 'string'
        || !Number.isFinite(Date.parse(data.recordedAt)))
      throw new Error('核验回执读取不完整')
    showApproved(row, data.recordedAt)
  } catch (failure) {
    if (request.signal.aborted || waitingReceipt.value !== row) return
    const status = failure?.response?.status
    receiptMissing.value = status === 404
    error.value = receiptMissing.value ? '暂未读到这次核验回执。可以再次核对，或先查看本轮考勤名单。'
      : failure?.response?.data?.message || '暂时无法核对登记结果，请重试'
  } finally {
    if (read === request) { read = null; loading.value = false }
  }
}

async function approve() {
  if (!selected.value || code.value.length !== 6 || loading.value || saving.value || invalidCode.value || !canReview.value) return
  const roundId = props.roundId
  const row = { ...selected.value, roundId }
  if (expired(row, performance.now())) {
    syncReviewDeadline()
    return
  }
  const input = { code: code.value, change: row.change }
  const request = new AbortController()
  pendingApproval.value = readback.remember(row.id, roundId)
  write = request
  error.value = ''
  saving.value = true
  try {
    const { data } = await (props.nightRollCall ? approveNightDeviceReview(roundId, row.id, input, request.signal)
      : approveCheckInDevice(props.lessonId, row.id, { roundId, ...input }, request.signal))
    if (request.signal.aborted) return
    const recorded = props.nightRollCall ? data?.round?.id === roundId && data.status === 'SIGNED'
      : data?.lessonId === props.lessonId && data.status === 'ON_TIME' && data.recorded === true
    if (!recorded) throw new Error('未确认本次登记，请刷新考勤')
    showApproved(row)
  } catch (failure) {
    if (!request.signal.aborted) {
      const status = failure?.response?.status
      if (!isTeachingAdmissionRejection(failure) && (!status || status === 408 || status >= 500)) {
        waitingReceipt.value = row
        chosenStudent.value = selected.value = null
        code.value = ''
        void checkApprovalReceipt()
        emit('updated')
        return
      }
      clearApproval(row.id)
      error.value = failure?.response?.data?.message || '结果暂未确认，请核对本轮考勤'
      invalidCode.value = status === 400
      if (!invalidCode.value) {
        chosenStudent.value = selected.value = null
        emit('updated')
      }
    }
  } finally {
    if (write === request) { write = null; saving.value = false }
  }
}

watch([() => props.roundId, () => props.count, canReview], ([roundId, , allowed], [previousRound]) => {
  if (roundId !== previousRound) {
    rows.value = []
    listReady.value = false
    if (showingList.value) stopRead()
  }
  if (!showingList.value) return
  if (allowed) void load()
  else stopRead()
})
watch([receiptScope, () => props.nightRollCall, () => auth.user?.id, () => auth.user?.schoolId, userSessionGeneration], () => {
  opened.value = false
  write?.abort()
  write = null
  saving.value = false
  startCodeEntry()
  rows.value = []
  listReady.value = false
  close()
  readback = readbackForScope()
  pendingApproval.value = readback.load()
}, { flush: 'sync' })
watch([opened, showingList, rows, shownStudent], syncReviewDeadline)
onMounted(() => document.addEventListener('visibilitychange', reviewVisibilityChanged))
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', reviewVisibilityChanged)
  listPoll.stop()
  clearTimeout(expiryTimer)
  read?.abort()
  write?.abort()
})
</script>

<template>
  <div class="device-review">
    <Teleport v-if="showEntry"
      :to="entryTarget || 'body'" :disabled="!entryTarget">
      <button class="device-entry" :class="{ 'is-inline-receipt': pendingApproval && !entryTarget && !inlineEntry }"
        type="button" :disabled="!pendingApproval && !canReview" aria-haspopup="dialog" @click="open">
        <Iphone aria-hidden="true" /> {{ pendingApproval ? '核对上次核验' : '核验设备' }}
        <span v-if="!pendingApproval && count > 0">{{ count }}</span>
      </button>
    </Teleport>
    <dialog ref="dialog" class="device-review-sheet attendance-action-sheet" :aria-labelledby="titleId" @close="afterClose">
      <header class="sheet-heading">
        <div class="sheet-symbol"><Iphone aria-hidden="true" /></div>
        <div><h1 :id="titleId">设备核验</h1><p>{{ nightRollCall ? '晚点名' : '课堂签到' }}</p></div>
        <button class="sheet-close" type="button" aria-label="关闭设备核验" autofocus @click="close"><Close aria-hidden="true" /></button>
      </header>
      <Transition name="review-content" mode="out-in" @after-enter="focusReviewStep">
        <section v-if="confirmed" key="confirmed" class="device-body final-state" role="status">
          <CircleCheck aria-hidden="true" />
          <h2 tabindex="-1">核验完成</h2>
          <p>
            {{ confirmed.name || '上次核验' }}<template v-if="confirmed.recordedAt"> · <time :datetime="confirmed.recordedAt">{{ teachingClock(confirmed.recordedAt) }}</time> 已登记</template>
            <template v-else>{{ nightRollCall ? '已打卡' : '已签到' }}</template>
          </p>
          <button class="confirm-review" type="button" @click="continueReview">{{ hasMoreReviews ? '继续核验' : '完成' }}</button>
        </section>
        <section v-else-if="waitingReceipt" key="receipt" class="device-body">
          <h2 class="receipt-title" tabindex="-1">登记结果待核对</h2>
          <p :id="titleId + '-receipt-status'" class="sheet-hint" role="status" aria-atomic="true">
            {{ loading ? '正在读取这次核验回执…' : error }}
          </p>
          <button class="confirm-review" type="button" :aria-disabled="loading" :aria-describedby="titleId + '-receipt-status'"
            @click="checkApprovalReceipt">核对登记结果</button>
          <button v-if="receiptMissing" class="return-list" type="button" @click="leaveReceipt">
            {{ canReview ? '重新匹配核验码' : '关闭待核对提示' }}
          </button>
        </section>
        <section v-else-if="!roundActive && !saving" key="ended" class="device-body">
          <h2 class="receipt-title" tabindex="-1">本轮已结束</h2>
          <p class="sheet-hint" role="status">可在考勤名单核对已登记的结果</p>
          <button class="confirm-review" type="button" @click="close()">完成</button>
        </section>
        <section v-else-if="!showingList" key="code" class="device-body">
          <form class="review-code" method="post" @submit.prevent="retryLookup">
            <label :for="titleId + '-code'">学生手机上的核验码</label>
            <input :id="titleId + '-code'" :value="code" name="code" type="text" inputmode="numeric" enterkeyhint="done"
              autocomplete="off" autocorrect="off" spellcheck="false" pattern="[0-9]{6}" maxlength="6" required
              :aria-invalid="invalidCode || matchedExpired"
              :aria-describedby="titleId + '-hint' + (reviewMessage ? ` ${titleId}-error` : '')" :disabled="saving || disabled"
              placeholder="6 位数字" @input="fillCode">
          </form>
          <div class="review-student" role="status" aria-atomic="true">
            <template v-if="shownStudent"><strong>{{ shownStudent.name }}</strong><span>{{ shownStudent.studentNumber }}</span></template>
            <span v-else>{{ loading ? '正在匹配学生…' : '输满六位后显示姓名和学号' }}</span>
          </div>
          <p :id="titleId + '-hint'" class="sheet-hint review-effect" :data-change="selected?.change">
            {{ effect?.summary || '请当面核对学生姓名、学号和 6 位核验码。' }}
            <span v-if="selected?.expiresAt && !matchedExpired" class="review-deadline">
              核验码有效至 <time :datetime="selected.expiresAt">{{ deviceReviewTime(selected.expiresAt) }}</time>
            </span>
          </p>
          <p :id="titleId + '-error'" class="review-error" :class="{ 'sr-only': !reviewMessage }" role="status" aria-atomic="true">{{ reviewMessage }}</p>
          <button class="confirm-review" type="button" :aria-describedby="titleId + '-hint'"
            :disabled="!selected || code.length !== 6 || loading || saving || disabled || invalidCode"
            :aria-disabled="matchedExpired || undefined" @click="approve">
            <CircleCheck aria-hidden="true" />
            {{ saving ? '正在登记…' : loading ? '正在匹配…' : matchedExpired ? '核验码已过期' : effect?.button || '确认并登记' }}
          </button>
          <div class="review-tools">
            <button type="button" class="return-list" :disabled="saving || disabled" @click="showList(returnToList)"><Search aria-hidden="true" /> 按姓名找学生</button>
            <button v-if="error && !selected && code.length === 6" type="button" class="return-list"
              :disabled="loading || saving || disabled" @click="retryLookup">重新匹配</button>
          </div>
        </section>
        <section v-else key="list" class="device-body review-list" :aria-labelledby="titleId + '-list'">
          <div class="review-list-heading">
            <h2 :id="titleId + '-list'" ref="listHeading" class="receipt-title" tabindex="-1">待核验学生</h2>
            <button type="button" class="return-list" aria-label="刷新核验名单" :aria-disabled="loading || !canReview || undefined"
              @click="load()"><Refresh aria-hidden="true" /> 刷新</button>
          </div>
          <button type="button" class="return-list" @click="startCodeEntry"><ArrowLeft aria-hidden="true" /> 返回核验码</button>
          <p v-if="loading && !listReady" class="sheet-hint">正在读取核验名单</p>
          <p v-else-if="error" class="review-error" role="alert">{{ error }}</p>
          <p v-else-if="listReady && !rows.length" class="sheet-hint" role="status">当前没有待核验的学生</p>
          <label v-if="rows.length || query" class="review-code"><span>姓名或学号</span>
            <input v-model="query" type="search" autocomplete="off">
          </label>
          <ul v-if="matches.length" class="device-list" role="list">
            <li v-for="row in matches" :key="row.id">
              <button type="button" :aria-label="expired(row) ? row.name + ' 的核验码已过期' : '核验 ' + row.name"
                :aria-disabled="!canReview || Boolean(error) || expired(row) || undefined" @click="select(row, $event)">
                <strong>{{ row.name }}</strong>
                <span>{{ row.studentNumber }}<small v-if="expired(row)">码已过期</small></span>
                <Iphone aria-hidden="true" />
              </button>
            </li>
          </ul>
          <p v-else-if="rows.length && query" class="sheet-hint">没有匹配的学生</p>
        </section>
      </Transition>
    </dialog>
  </div>
</template>

<style scoped>
.device-review{display:contents}
.review-list-heading{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:.25rem .75rem}
.device-review,.device-entry{--review-accent:#554078;--review-ink:#242039;--review-tint:#f0eaf7;--review-edge:#e3dcea}
.device-entry,.sheet-close,.return-list,.confirm-review,.device-list button{
  min-height:44px;display:inline-flex;gap:7px;align-items:center;justify-content:center;font:inherit;cursor:pointer
}
.device-entry{padding:6px 10px;border:1px solid #d9cbe9;border-radius:12px;color:var(--review-accent);background:var(--review-tint);font-weight:650;white-space:nowrap}
.device-entry.is-inline-receipt{margin-block-start:.75rem}
.device-entry svg,.return-list svg{width:17px;height:17px;flex:none}
.device-entry span{border-radius:12px;background:#fff8;padding:2px 7px;font-variant-numeric:tabular-nums}
.device-review-sheet{
  width:min(calc(100% - 36px),468px);max-height:85dvh;margin:auto;padding:0;border:1px solid var(--review-edge);
  border-radius:23px;background:#fff;color:var(--review-ink);box-shadow:0 20px 70px #241b4630;overflow:auto;
}
.sheet-heading{
  display:grid;grid-template-columns:44px minmax(0,1fr) 44px;gap:12px;align-items:center;
  padding:20px 20px 15px;border-bottom:1px solid var(--review-edge)
}
.sheet-heading h1{margin:0;font-size:1.15rem;line-height:1.25}
.sheet-heading p{margin:3px 0 0;color:#635970;font-size:.82rem;line-height:1.35}
.sheet-symbol,.sheet-close{display:grid;width:44px;height:44px;place-items:center;border-radius:13px}
.sheet-symbol{background:var(--review-tint);color:var(--review-accent)}
.sheet-symbol svg,.sheet-close svg{width:22px;height:22px}
.sheet-close{border:0;border-radius:50%;background:#f4f2f7;color:#514762}
.device-body{display:grid;align-content:start;gap:12px;min-block-size:min(276px,calc(84dvh - 85px));min-width:0;padding:18px 20px max(20px,env(safe-area-inset-bottom))}
.review-student{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:6px 14px;min-height:46px;padding:10px 14px;background:#f7f4fa;border-radius:12px}
.review-student strong{font-size:1.02rem;overflow-wrap:anywhere}
.review-student span,.device-list span{color:#5d566d;font-size:.85rem;font-variant-numeric:tabular-nums}
.review-code{display:grid;gap:6px;font-size:.9rem;font-weight:640}
.review-code input{min-height:49px;width:100%;padding:8px 13px;border:1px solid #c9bbc9;border-radius:11px;background:#fff;color:var(--review-ink);font-size:16px}
.review-code input[aria-invalid=true]{border-color:#994247}
.sheet-hint,.review-error{margin:0;font-size:.84rem;line-height:1.55}
.sheet-hint{color:#625972}
.review-effect{min-block-size:3em;padding:8px 10px;border-radius:9px;background:#f7f4fa}
.review-effect[data-change=REPLACE]{background:#f9f0e3;color:#704c1d}
.review-deadline{display:block;margin-block-start:3px;font-variant-numeric:tabular-nums}
.review-error{color:#9a3540}
.review-error.sr-only{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap}
.confirm-review{width:100%;min-height:50px;margin-top:3px;padding:8px;border:0;border-radius:12px;background:var(--review-accent);color:#fff;font-weight:650}
.confirm-review svg{width:19px;height:19px}
.return-list{justify-self:start;min-height:44px;padding:0;border:0;background:transparent;color:var(--review-accent)}
.review-tools{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;column-gap:12px}
.device-list{list-style:none;display:grid;gap:6px;margin:0;padding:0}
.device-list button{display:grid;grid-template-columns:minmax(0,1fr) auto 17px;justify-content:start;text-align:left;width:100%;padding:10px;border:1px solid var(--review-edge);border-radius:11px;background:#fff;color:inherit}
.device-list svg{width:17px;height:17px;color:var(--review-accent)}
.device-list strong{overflow-wrap:anywhere}
.device-list small{display:block}
.final-state{text-align:center;justify-items:center}
.final-state > svg{width:44px;height:44px;color:#27715d}
.final-state h2,.final-state p{margin:0}
.receipt-title{margin:0;font-size:1.1rem;line-height:1.4}
button:disabled,button[aria-disabled=true]{cursor:default;opacity:.57}
:where(button,input):focus-visible{outline:2px solid #6c5291;outline-offset:2px}
@media(max-width:600px){
  .device-review-sheet{inset:auto 0 0;width:100%;max-width:none;margin:0;max-height:84dvh;border-radius:24px 24px 0 0}
  .device-body{padding-bottom:calc(20px + env(safe-area-inset-bottom))}
}
@media(prefers-reduced-motion:no-preference){
  .review-content-enter-active{transition:opacity 235ms ease,translate 235ms cubic-bezier(.2,0,0,1)}
  .review-content-leave-active{transition:opacity 135ms ease,translate 135ms ease}
  .review-content-enter-from{opacity:0;translate:0 5px}
  .review-content-leave-to{opacity:0;translate:0 -4px}
}
</style>
