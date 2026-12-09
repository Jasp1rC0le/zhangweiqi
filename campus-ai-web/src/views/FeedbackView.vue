<script setup>
import { reactive, ref, watch, onBeforeUnmount } from 'vue'
import { submitContactMessage } from '@/api/contact'
import { useAuthStore } from '@/stores/auth'
import { createDraftCheckpoint } from '@/utils/draftCheckpoint'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'
import FormDraftRecovery from '@/components/FormDraftRecovery.vue'
import { feedbackFormRecovery } from '@/utils/formDraftRecovery'
import { useFormDraftRecovery } from '@/utils/useFormDraftRecovery'
import { feedbackPayload } from '@/utils/feedbackForm'

const auth = useAuthStore()
const busy = ref(false), error = ref(''), status = ref(''), conflict = ref(false)
const form = reactive({ name: auth.user?.nickname || auth.user?.username || '', contact: '', subject: '', message: '' })
const checkpoint = createDraftCheckpoint(() => form)
const requestId = ref(crypto.randomUUID())
const initialName = form.name
const drafts = useFormDraftRecovery(feedbackFormRecovery, () => form.subject || form.message
  ? [{id:requestId.value,subject:form.subject,message:form.message}] : [])
const {state:draftState,pending:draftPending,notice:draftNotice} = drafts
useUnsavedChanges(checkpoint.isDirty, () => busy.value,
  () => form.name === initialName && !form.contact && drafts.hasCurrent())
watch(() => [form.subject,form.message], () => drafts.save(), {flush:'sync'})
let disposed = false
const lifetime = new AbortController()
onBeforeUnmount(() => { disposed = true; lifetime.abort() })
function startSupplement() {
  if(busy.value || !conflict.value)return
  requestId.value=crypto.randomUUID();conflict.value=false;error.value='';drafts.save()
  status.value='已按新反馈准备，尚未提交；原反馈保持不变'
}
function restoreDraft() {
  if (busy.value) return
  if (form.subject || form.message) { draftNotice.value = '当前已填写内容，请先自行保留或清空，恢复不会覆盖你的输入'; return }
  const value = drafts.peek()
  if (!value) return
  requestId.value = value.id; form.subject = value.subject; form.message = value.message
  drafts.restored()
  draftNotice.value = '已恢复主题和正文；称呼、联系方式需要重新确认，不会自动提交'
}

async function submit() {
  if (busy.value) return
  status.value = ''; error.value = ''
  const payload = feedbackPayload(form, auth.user?.nickname || auth.user?.username)
  if (Object.values(payload).some(value => !value)) {
    error.value = payload.name ? '请填写联系方式和具体意见' : '请在更多选项补充称呼'
    return
  }
  busy.value = true
  try {
    await submitContactMessage({...payload,requestId:requestId.value},{signal:lifetime.signal})
    if (disposed) return
    form.subject = ''; form.message = ''
    requestId.value = crypto.randomUUID()
    drafts.save()
    checkpoint.accept()
    status.value = '意见已送达管理员，谢谢你的反馈'
  } catch (e) {
    if (!disposed) {
      conflict.value=e.response?.status===409
      error.value = e.response?.data?.message || (e.code==='COMPAT_REQUIRED'?e.message:'未能确认提交成功，内容已保留，请稍后重试')
    }
  } finally { if (!disposed) busy.value = false }
}
</script>

<template>
  <div class="work-page feedback-page">
    <header class="feedback-head">
      <h1>问题反馈</h1>
      <p>遇到页面异常、数据不准或功能建议，可直接提交给管理员处理。</p>
    </header>
    <form class="feedback-work" :aria-busy="busy" @submit.prevent="submit" @input="status = ''; error = ''">
      <fieldset class="feedback-fields" :disabled="busy">
        <legend class="sr-only">问题反馈</legend>
        <label>问题描述或建议<textarea v-model="form.message" required maxlength="5000" rows="5" placeholder="请描述遇到的问题、所在页面或改进建议"></textarea></label>
        <label>联系方式<input v-model="form.contact" required maxlength="120" placeholder="邮箱或微信号，便于回复处理结果" /></label>
        <details class="feedback-options" :open="Boolean(draftPending)">
          <summary>更多选项</summary>
          <label>称呼<input v-model="form.name" maxlength="80" autocomplete="name" /></label>
          <label>主题<input v-model="form.subject" maxlength="120" placeholder="默认使用正文第一行" /></label>
          <FormDraftRecovery :state="draftState" :pending="Boolean(draftPending)" :busy="busy" :enabled-allowed="Boolean(auth.user?.id)"
            scope="反馈" :notice="draftNotice" storage-description="保留主题、正文和提交编号，不保存称呼和联系方式；正文内自行填写的个人信息也会暂存"
            @toggle="drafts.toggle" @restore="restoreDraft" @discard="drafts.discard" />
        </details>
        <div class="feedback-foot">
          <small>仅管理员可见 · <a href="mailto:contact@campthinkhub.cn">contact@campthinkhub.cn</a></small>
          <button class="work-button primary" :disabled="busy||conflict">{{ busy ? '正在提交…' : '提交反馈' }}</button>
        </div>
        <p v-if="status" class="work-status" role="status">{{ status }}</p>
        <p v-if="error" class="work-error" role="alert">{{ error }}</p>
        <p v-if="conflict" class="work-status">原反馈已经收到，当前修改没有覆盖它。确需补充时，可<button type="button" class="work-button" @click="startSupplement">把修改作为新反馈</button></p>
      </fieldset>
    </form>
  </div>
</template>

<style scoped>
.feedback-page { max-width: 660px; margin-inline: auto; padding-bottom: 48px; }
.feedback-head { margin-bottom: 20px; }
.feedback-head h1 { margin: 0; font-size: 28px; font-weight: 700; letter-spacing: -0.025em; color: #1d1d1f; line-height: 1.2; }
.feedback-head p { margin: 6px 0 0; font-size: 14px; color: #6e6e73; line-height: 1.5; }
.feedback-work { padding: 24px; border-radius: 16px; background: #ffffff; border: 1px solid rgba(0, 0, 0, 0.06); }
.feedback-fields { display: grid; gap: 20px; border: 0; padding: 0; margin: 0; min-width: 0; }
.feedback-fields label { display: grid; gap: 8px; font-size: 14px; font-weight: 500; color: #1d1d1f; }
.feedback-fields input, .feedback-fields textarea { box-sizing: border-box; width: 100%; padding: 11px 14px; border: 1px solid rgba(0, 0, 0, 0.12); border-radius: 10px; background: #ffffff; color: #1d1d1f; font: inherit; font-size: 15px; transition: border-color 140ms ease, box-shadow 140ms ease; }
.feedback-fields textarea { min-height: 148px; resize: vertical; line-height: 1.6; }
.feedback-fields :is(input,textarea):focus-visible { outline: none; border-color: #0071e3; box-shadow: 0 0 0 3px rgba(0, 113, 227, 0.14); }
.feedback-foot { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; padding-top: 8px; border-top: 1px solid rgba(0, 0, 0, 0.06); }
.feedback-fields small { color: #6e6e73; font-size: 13px; }
.feedback-fields a { display: inline-flex; align-items: center; color: #0071e3; text-decoration: none; }
.feedback-fields a:hover { text-decoration: underline; text-underline-offset: 3px; }
.feedback-options summary { min-height: 40px; align-content: center; cursor: pointer; font-size: 14px; color: #6e6e73; }
.feedback-options label { margin-block: 14px; }
.sr-only { position: absolute; width: 1px; height: 1px; padding: 0; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
@media (max-width: 600px) { .feedback-work { padding: 18px; } .feedback-head h1 { font-size: 24px; } }
</style>
