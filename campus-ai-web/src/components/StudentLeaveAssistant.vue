<script setup>
import {computed,reactive,ref,watch,onBeforeUnmount,useId} from 'vue'
import StudentLessonLeaveAssistant from './StudentLessonLeaveAssistant.vue'
import LeaveAttachmentField from './LeaveAttachmentField.vue'
import {previewDayLeave,submitDayLeave,readDayLeave} from '@/api/dayLeave'
import {leaveDays,leaveApprover,validDayLeave} from '@/utils/dayLeave'
import {LEAVE_TYPES,leaveTypeLabel} from '@/utils/leaveTypes'
import {useUnsavedChanges} from '@/utils/useUnsavedChanges'
const props=defineProps({owner:{type:String,required:true},query:{type:Object,required:true},disabled:Boolean,standalone:Boolean}),emit=defineEmits(['lock','busy','dirty','updated'])
const from=ref(props.query.from),to=ref(props.query.to||props.query.from),leaveType=ref(props.query.leaveType||'PERSONAL'),reason=ref('')
const dateHeading=useId()
const state=reactive({preview:null,loading:false,saving:false,error:'',receipt:null,uncertain:null})
const types=Object.fromEntries(Object.entries(LEAVE_TYPES).filter(([key])=>key!=='UNSPECIFIED'))
const mode=ref('DAY'),lessonBusy=ref(false),lessonDirty=ref(false)
const files=ref([])
const lessonQuery=computed(()=>({...props.query,from:from.value,to:to.value}))
const days=computed(()=>leaveDays(from.value,to.value)),busy=computed(()=>state.loading||state.saving||lessonBusy.value),locked=computed(()=>busy.value||!!state.uncertain)
const dirty=computed(()=>lessonDirty.value||((!!reason.value.trim()||files.value.length>0)&&!state.receipt))
function chooseStart(value) {
  const sameDay = from.value === to.value
  from.value = value
  if (sameDay || (value && to.value && value > to.value)) to.value = value
}
let controller,version=0,disposed=false,timer
useUnsavedChanges(()=>dirty.value,()=>state.saving||!!state.uncertain)
watch(locked,value=>emit('lock',value),{flush:'sync'});watch(busy,value=>emit('busy',value),{flush:'sync'});watch(dirty,value=>emit('dirty',value),{flush:'sync'})
function operation(){controller?.abort();controller=new AbortController();const run=++version,owner=props.owner;return{signal:controller.signal,current:()=>!disposed&&run===version&&owner===props.owner}}
async function preview(){
  if(mode.value!=='DAY'||props.disabled||state.saving||state.uncertain||!props.owner||!days.value)return
  const op=operation();state.loading=true;state.error='';state.preview=null
  try{const {data}=await previewDayLeave(from.value,to.value,op.signal);if(!op.current())return
    if(data?.from!==from.value||data?.to!==to.value||data?.days!==days.value||!Array.isArray(data.lessons)||!/^[a-f0-9]{64}$/.test(data.fingerprint||''))throw Error('课程预览不完整，请重新读取')
    state.preview=data
  }catch(e){if(op.current())state.error=e.response?.data?.message||e.message||'课程暂时没读到，重试一下。'}finally{if(op.current())state.loading=false}
}
function saveReceipt(data, id) {
  state.receipt = validDayLeave(data, id)
  state.uncertain = null
  state.error = ''
  files.value = []
  emit('updated')
}
async function send(job, op) {
  try {
    const { data } = await submitDayLeave(job, op.signal)
    if (op.current()) saveReceipt(data, job.requestId)
  } catch (failure) {
    if (!op.current()) return
    const status = failure.response?.status
    if (!status || status === 408 || status >= 500) {
      state.uncertain = job
      state.error = '提交结果待核对。'
      return
    }
    state.uncertain = null
    state.error = failure.response?.data?.message || '提交没有成功，请重试。'
    if (status === 409) state.preview = null
  }
}
async function submit() {
  if (props.disabled || locked.value || !state.preview || !reason.value.trim() || !files.value.length) return
  const job = {
    requestId: crypto.randomUUID(), from: from.value, to: to.value, leaveType: leaveType.value,
    reason: reason.value.trim(), fingerprint: state.preview.fingerprint, files: [...files.value],
  }
  const op = operation()
  state.saving = true
  state.error = ''
  try {
    await send(job, op)
  } finally {
    if (op.current()) state.saving = false
  }
}
async function reconcile() {
  const job = state.uncertain
  if (!job || props.disabled || state.saving) return
  const op = operation()
  state.saving = true
  state.error = ''
  try {
    const { data } = await readDayLeave(job.requestId, 'STUDENT', op.signal)
    if (op.current()) saveReceipt(data, job.requestId)
  } catch (failure) {
    if (!op.current()) return
    // A missing receipt does not prove the first upload failed. Reuse its ID and files.
    if (failure.response?.status === 404) await send(job, op)
    else state.error = failure.response?.data?.message || '暂时无法核对，请稍后再试。'
  } finally {
    if (op.current()) state.saving = false
  }
}
watch([from,to,()=>props.owner],()=>{clearTimeout(timer);version++;controller?.abort();state.loading=false;state.preview=null;state.error='';if(!state.receipt&&!state.uncertain&&days.value)timer=setTimeout(preview,180)},{immediate:true})
watch(()=>props.owner,()=>{state.receipt=null;state.uncertain=null;reason.value='';files.value=[];state.saving=false},{flush:'sync'})
onBeforeUnmount(()=>{disposed=true;version++;clearTimeout(timer);controller?.abort();emit('lock',false);emit('busy',false);emit('dirty',false)})
const time=value=>new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(value))
</script>
<template>
  <section class="student-leave" :class="{'leave-workspace':standalone}" aria-label="申请请假" :aria-busy="busy">
    <nav v-if="!state.receipt" class="leave-mode" aria-label="请假方式"><button type="button" :aria-pressed="mode==='DAY'" :disabled="disabled||locked||dirty" @click="mode='DAY';preview()">按天请假</button><button type="button" :aria-pressed="mode==='LESSON'" :disabled="disabled||locked||dirty" @click="mode='LESSON'">按课程请假</button></nav>
    <StudentLessonLeaveAssistant v-if="mode==='LESSON'" :owner="owner" :query="lessonQuery" :disabled="disabled" standalone @busy="lessonBusy=$event" @dirty="lessonDirty=$event" @updated="emit('updated')" />
    <template v-else>
    <p v-if="query.clarification" role="alert">{{query.clarification}}</p>
    <div v-else-if="state.receipt" class="leave-receipt" role="status">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m5 12 4 4L19 6"/></svg>
      <div><h2>请假已提交</h2><p>{{state.receipt.from}} — {{state.receipt.to}} · {{state.receipt.days}}天{{leaveTypeLabel(state.receipt.leaveType)}}</p><p>等待{{leaveApprover(state.receipt.days)}}审批，批准后自动同步课程点名。</p>
      <RouterLink to="/zhongde-attendance?view=STUDENT&tool=requests">查看申请进度 →</RouterLink></div>
    </div>
    <form v-else method="post" :aria-labelledby="dateHeading" @submit.prevent="submit">
      <header><h2 :id="dateHeading">请几天假？</h2><span v-if="days">{{days}} 天 · {{leaveApprover(days)}}审批</span></header>
      <div class="leave-dates"><label>开始日期<DateField :model-value="from" aria-label="请假开始日期" :disabled="disabled||locked" @update:model-value="chooseStart" /></label><label>结束日期<DateField v-model="to" :min="from" aria-label="请假结束日期" :disabled="disabled||locked" /></label></div>
      <label class="leave-field">请假类型<SelectField v-model="leaveType" :disabled="disabled||locked"><option v-for="(label,value) in types" :key="value" :value="value">{{label}}</option></SelectField></label>
      <label class="leave-field">请假原因<textarea v-model="reason" rows="3" maxlength="300" placeholder="简单说明一下原因" :disabled="disabled||locked" /></label>
      <LeaveAttachmentField v-model="files" :disabled="disabled||locked" />
      <div class="leave-coverage" aria-live="polite">
        <p v-if="state.loading">正在核对覆盖课程…</p>
        <template v-else-if="state.preview"><strong>{{state.preview.lessons.length?'覆盖 '+state.preview.lessons.length+' 次点名':'所选日期暂无已发布课程'}}</strong>
          <p v-if="state.preview.endedLessons">{{state.preview.endedLessons}} 次已结束，不会修改考勤。</p>
          <details v-if="state.preview.lessons.length"><summary>查看课程</summary><ul><li v-for="lesson in state.preview.lessons" :key="lesson.id"><span>{{lesson.course}}</span><small>{{time(lesson.startsAt)}} — {{time(lesson.endsAt)}}</small></li></ul></details>
        </template>
      </div>
      <p v-if="state.error" class="leave-error" role="alert">{{state.error}}</p>
      <div class="leave-submit">
        <button v-if="state.uncertain" type="button" :disabled="disabled||state.saving" @click="reconcile">
          {{ state.saving ? '正在核对…' : '核对并重试' }}
        </button>
        <button v-else-if="!state.preview" type="button" :disabled="disabled||busy||!days" @click="preview">
          {{ state.loading ? '读取中…' : '重新核对课程' }}
        </button>
        <button v-else type="submit" class="primary" :disabled="disabled||locked||!reason.trim()||!files.length">
          {{ state.saving ? '正在提交…' : '提交 '+days+' 天'+leaveTypeLabel(leaveType) }}
        </button>
        <small>首尾日期都计入，3天以内辅导员批，超过3天书记批。</small>
      </div>
    </form>
    </template>
  </section>
</template>
<style scoped>
.leave-mode{display:flex;flex-wrap:wrap;gap:4px;margin-bottom:18px;padding:4px;background:var(--page-recess);border-radius:12px;width:fit-content}.leave-mode button{min-height:44px;padding:8px 14px;border:0;background:transparent;color:var(--page-muted);font-size:14px}.leave-mode button[aria-pressed="true"]{background:var(--page-raised);box-shadow:var(--page-shadow-control);color:var(--page-deep);font-weight:650}
.leave-workspace {
  box-sizing:border-box;
  padding:clamp(16px,2.8vw,24px);
  border:1px solid var(--page-line);
  border-radius:18px;
  background:var(--page-raised);
}

.student-leave{max-width:680px;color:var(--assistant-ink,#263747);font-size:16px;line-height:1.55}header{display:flex;gap:12px;align-items:center;justify-content:space-between;flex-wrap:wrap;margin-bottom:22px}h2{font-size:20px;font-weight:600;margin:0}header span{color:var(--page-muted);font-size:14px}.leave-dates{display:grid;grid-template-columns:1fr 1fr;gap:16px}.leave-dates label,.leave-field{display:grid;gap:8px;min-width:0}.leave-field{margin-top:18px}textarea{box-sizing:border-box;width:100%;padding:12px 14px;border:1px solid var(--assistant-line,#c4d3e2);border-radius:12px;background:var(--assistant-surface,#fff);color:inherit;font:inherit;resize:vertical;min-height:96px}p{margin:8px 0}.leave-coverage{margin-block:20px;color:var(--page-muted);font-size:14px}.leave-coverage strong{font-weight:600}.leave-coverage summary{cursor:pointer;padding-block:10px;width:fit-content;min-height:24px}.leave-coverage ul{margin:0;padding:0;list-style:none}.leave-coverage li{display:grid;gap:3px;padding:10px 0;border-top:1px solid var(--page-line)}small{font-size:14px}.leave-submit{display:flex;align-items:center;gap:12px;flex-wrap:wrap}.leave-submit small{flex-basis:100%;color:var(--assistant-muted,#617186)}button{min-height:46px;padding:11px 20px;border:1px solid var(--assistant-line,#c4d3e2);border-radius:12px;background:var(--assistant-surface,#fff);color:inherit;font:inherit;cursor:pointer}.primary{background:linear-gradient(165deg,var(--page-accent),var(--page-deep));color:var(--page-on-accent);border-color:var(--page-deep);box-shadow:var(--page-shadow-action)}button:disabled{opacity:.55;cursor:default}button:focus-visible,textarea:focus-visible,summary:focus-visible,a:focus-visible{outline:2px solid var(--assistant-accent,#245bba);outline-offset:3px}.leave-error{color:#a33344}.leave-receipt{display:flex;align-items:flex-start;gap:14px;padding-block:16px}.leave-receipt svg{width:30px;height:30px;flex:none;fill:none;stroke:var(--page-success);stroke-width:2.5;stroke-linecap:round;stroke-linejoin:round}.leave-receipt a{display:inline-block;margin-top:14px;color:var(--page-accent);text-underline-offset:4px}@media(max-width:380px){.leave-dates{gap:10px}.leave-submit>button{width:100%}}
</style>
