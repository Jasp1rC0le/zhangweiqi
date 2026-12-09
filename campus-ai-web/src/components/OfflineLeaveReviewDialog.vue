<script setup>
import { onBeforeUnmount, ref, useId, watch } from 'vue'
import { reviewOfflineLeave } from '@/api/teaching'
import { teachingClock, teachingDate } from '@/utils/teaching'

const props = defineProps({ review: Object })
const emit = defineEmits(['close', 'saved', 'stale', 'busy'])
const dialog = ref(null), reasonField = ref(null)
const reason = ref(''), saving = ref(false), invalidReason = ref(false)
const error = ref(''), uncertain = ref(false), stale = ref(false)
const titleId = useId(), reasonId = useId(), errorId = useId()
let controller

watch(saving, value => emit('busy', value), { flush: 'sync' })
watch(() => props.review, review => {
  controller?.abort()
  saving.value = invalidReason.value = uncertain.value = stale.value = false
  reason.value = error.value = ''
  if (review && !dialog.value?.open) dialog.value?.showModal()
  if (!review && dialog.value?.open) dialog.value.close()
}, { flush: 'post' })

function close() {
  if (!saving.value && dialog.value?.open) dialog.value.close()
}

async function submit() {
  const target = props.review
  if (!target || saving.value || stale.value) return
  const absent = target.decision === 'ABSENT'
  const note = absent ? reason.value.trim().replace(/\s+/g, ' ') : ''
  if (absent && !note) {
    invalidReason.value = true
    reasonField.value?.focus()
    return
  }
  const request = new AbortController()
  controller = request
  const current = () => props.review === target && !request.signal.aborted
  saving.value = true
  error.value = ''
  try {
    const { data } = await reviewOfflineLeave(target.lessonId, target.studentId, {
      view: target.view, revision: target.revision, decision: target.decision, reason: note, requestId: target.requestId,
    }, request.signal)
    if (!current()) return
    if (data?.lessonId !== target.lessonId || data.studentId !== target.studentId ||
        !Number.isInteger(data.revision) || data.revision <= target.revision ||
        data.status !== (absent ? 'ABSENT' : 'EXCUSED') ||
        (data.offlineLeaveState ?? null) !== (absent ? null : 'CONFIRMED')) {
      throw new Error('复核回执不完整')
    }
    saving.value = false
    dialog.value?.close()
    emit('saved', target, data)
  } catch (failure) {
    if (!current()) return
    const status = failure.response?.status
    stale.value = [401, 403, 404, 409].includes(status)
    uncertain.value = !status || status === 408 || status === 429 || status >= 500
    error.value = uncertain.value ? '保存结果待核对，请重试核对。' : failure.response?.data?.message || '暂时无法保存复核结果'
    if (stale.value) emit('stale', target)
  } finally {
    if (current()) saving.value = false
  }
}

function onCancel(event) {
  if (saving.value) event.preventDefault()
}
onBeforeUnmount(() => { controller?.abort(); emit('busy', false) })
</script>

<template>
  <dialog ref="dialog" class="offline-review-dialog" :aria-labelledby="titleId" @cancel="onCancel"
    @close="!dialog?.open && emit('close')">
    <form v-if="review" class="offline-review-form" novalidate @submit.prevent="submit">
      <h2 :id="titleId">{{ review.decision === 'ABSENT' ? '更正为旷课' : '核实线下请假' }}</h2>
      <p class="offline-review-context">
        <strong>{{ review.studentName }} · {{ review.course }}</strong>
        <span>{{ teachingDate(review.startsAt) }} · {{ teachingClock(review.startsAt) }}—{{ teachingClock(review.endsAt) }}</span>
      </p>
      <p>{{ review.decision === 'ABSENT' ? '核实没有请假后，将这节课的考勤改为旷课。' : '确认任课教师登记的这节课线下请假属实。' }}</p>
      <template v-if="review.decision === 'ABSENT'">
        <label :for="reasonId">更正原因</label>
        <textarea :id="reasonId" ref="reasonField" v-model="reason" maxlength="240" rows="3" required
          :readonly="uncertain" :disabled="saving || stale" :aria-invalid="invalidReason"
          :aria-describedby="invalidReason ? errorId : undefined" @input="invalidReason=false" />
        <p v-if="invalidReason" :id="errorId" class="offline-review-error" role="alert">请填写核实未请假的原因。</p>
      </template>
      <p v-if="error" class="offline-review-error" role="alert">{{ error }}</p>
      <div class="offline-review-actions">
        <button type="button" :disabled="saving" autofocus @click="close">取消</button>
        <button type="submit" class="offline-review-confirm" :data-absence="review.decision==='ABSENT'"
          :disabled="saving || stale">{{ saving ? '正在保存…' : uncertain ? '重试核对' : review.decision==='ABSENT' ? '确认改为旷课' : '确认请假属实' }}</button>
      </div>
    </form>
  </dialog>
</template>

<style scoped>
.offline-review-dialog{width:min(440px,calc(100vw - 28px));max-height:min(85dvh,560px);padding:0;overflow:auto;overscroll-behavior:contain;box-sizing:border-box;border:1px solid #d8d3df;border-radius:16px;background:#fff;color:#273044}
.offline-review-dialog::backdrop{overflow:hidden;overscroll-behavior:contain;background:#18213859}
.offline-review-form{display:grid;gap:12px;padding:20px;font:inherit}
h2,p{margin:0}h2{font-size:20px;line-height:1.4}p,label{font-size:14px;line-height:1.6}
.offline-review-context{display:grid;gap:3px;padding:10px 12px;border-radius:10px;background:#f4f1f8;overflow-wrap:anywhere}
.offline-review-context span{color:#536074;font-size:13px}
textarea{box-sizing:border-box;width:100%;padding:10px;border:1px solid #a39aaf;border-radius:8px;color:inherit;font:inherit;font-size:16px;resize:vertical}
textarea[aria-invalid="true"]{border-color:#a33139}
.offline-review-error{color:#a33139}
.offline-review-actions{display:flex;flex-wrap:wrap;justify-content:flex-end;gap:8px}
.offline-review-actions button{min-height:44px;padding:8px 14px;border:1px solid #dbd6e1;border-radius:9px;background:#fff;color:#273044;font:inherit;cursor:pointer}
button:focus-visible,textarea:focus-visible{outline:2px solid #625082;outline-offset:2px}
.offline-review-actions .offline-review-confirm{border-color:transparent;background:#55416e;color:#fff}
.offline-review-actions .offline-review-confirm[data-absence="true"]{background:#91343b}
button:disabled{opacity:.55;cursor:default}
</style>
