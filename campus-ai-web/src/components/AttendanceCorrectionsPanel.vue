<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, useId, watch } from 'vue'
import LeaveAttachmentField from './LeaveAttachmentField.vue'
import LeaveAttachmentList from './LeaveAttachmentList.vue'
import { readAttendanceCorrections, readAttendanceCorrection, requestAttendanceCorrection, reviewAttendanceCorrection } from '@/api/teaching'
import { LEAVE_TYPES, isCourseLeave, courseRequestLabel, courseRequestKind } from '@/utils/leaveTypes'
import { ATTENDANCE_STATUSES } from '@/utils/teaching'
import { createCorrectionResource, submittedReceiptNotice, LEAVE_REQUEST_STATUS } from '@/utils/attendanceCorrections'
import { attendanceRequestActions } from '@/utils/courseAttendance'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import { useTimetableClock } from '@/utils/useTimetableClock'
const props=defineProps({owner:{type:String,required:true},detail:{type:Object,required:true},view:{type:String,required:true},disabled:Boolean,compact:Boolean,initialLeave:Boolean,initialAppeal:Boolean,initialLeaveType:String})
const emit=defineEmits(['updated','busy','dirty'])
const state=reactive({data:null,loading:false,saving:false,error:'',notice:'',uncertain:null})
const scope=computed(()=>props.owner?`${props.owner}:${props.view}:${props.detail.lesson.id}`:'')
const student=computed(()=>props.view==='STUDENT')
const opened=ref(false),editing=ref(false),desired=ref(''),reason=ref(''),responses=reactive({}),requestKind=ref('CORRECTION'),leaveType=ref('')
const files=ref([])
const requestCollapsed = ref(false)
const requestFormId = useId()
const triedAppeal = ref(false)
const appealIssue = computed(() => {
  if (!triedAppeal.value || !editing.value || requestKind.value !== 'LEAVE_APPEAL') return ''
  if (!reason.value.trim()) return '请填写本段的申诉原因'
  return files.value.length ? '' : '请至少添加一份申诉佐证材料'
})
const now=useTimetableClock(() => [props.detail.lesson.startsAt,props.detail.lesson.endsAt])
const initialHandled=ref(false)
const hasDraft=computed(()=>editing.value&&!!(desired.value||reason.value.trim())||Object.values(responses).some(value=>typeof value==='string'&&!!value.trim()))
let requestId='',disposed=false,poll
const canReview=item=>(isCourseLeave(item.kind)||item.kind==='LEAVE_CANCEL')?props.view==='COUNSELOR':props.view==='TEACHER'
const canApprove = item => canReview(item) && (courseRequestKind(item)==='LEAVE_APPEAL' || now.value.getTime()<Date.parse(props.detail.lesson.endsAt))
const expiredOrdinary = item => courseRequestKind(item)==='LEAVE' && item.status==='PENDING' && now.value.getTime()>=Date.parse(props.detail.lesson.endsAt)
const recordLabel=item=>item.kind==='CORRECTION'?`${ATTENDANCE_STATUSES[item.oldStatus]} → ${ATTENDANCE_STATUSES[item.requestedStatus]}`:courseRequestLabel(item)
const leaveForm = computed(() => isCourseLeave(requestKind.value))
const locked=computed(()=>props.disabled||state.saving||state.loading||!!state.uncertain)
const choices=computed(()=>Object.entries(ATTENDANCE_STATUSES).filter(([value])=>!['UNKNOWN','EXCUSED'].includes(value)&&value!==props.detail.entries[0]?.status))
const eligibility=computed(()=>attendanceRequestActions(props.detail,now.value.getTime()))
const canStart=kind=>student.value&&state.data?.pendingTotal===0&&eligibility.value[{LEAVE:'leave',LEAVE_APPEAL:'appeal',CORRECTION:'correction'}[kind]]
const canRequest=computed(()=>canStart(requestKind.value))
const resource=createCorrectionResource({scope:()=>!disposed?scope.value:'',state,readPage:readAttendanceCorrections,readReceipt:readAttendanceCorrection,request:requestAttendanceCorrection,review:reviewAttendanceCorrection})
async function load(page=0){const loaded=await resource.load(props.detail.lesson.id,props.view,page);if(loaded)for(const item of state.data.items)if(item.status!=='PENDING'){delete responses[item.id];if(student.value && item.id===requestId)state.notice=submittedReceiptNotice(item)};return loaded}
async function toggleHistory(){opened.value=!opened.value;if(opened.value&&!locked.value&&!hasDraft.value&&await load()&&state.data.lessonRevision!==props.detail.lesson.revision)emit('updated')}
watch(scope,()=>{resource.reset();initialHandled.value=false;editing.value=false;opened.value=!student.value;desired.value='';reason.value='';files.value=[];requestKind.value='CORRECTION';leaveType.value='';requestId='';for(const key of Object.keys(responses))delete responses[key];if(scope.value)load()},{immediate:true,flush:'sync'})
watch([()=>state.data,locked,()=>props.initialLeave,()=>props.initialAppeal],()=>{
  if (!(props.initialLeave || props.initialAppeal) || initialHandled.value || !state.data || locked.value) return
  initialHandled.value=true
  opened.value=true
  const kind=props.initialAppeal || eligibility.value.appeal ? 'LEAVE_APPEAL' : 'LEAVE'
  if (canStart(kind)) edit(kind)
},{flush:'post'})
watch(()=>props.detail.lesson.revision,()=>{if(!state.saving&&!state.uncertain)load()})
watch(()=>state.saving||!!state.uncertain,value=>emit('busy',value),{flush:'sync'})
watch(hasDraft,value=>emit('dirty',value),{flush:'sync'})
function edit(kind='CORRECTION'){if(locked.value||!canStart(kind))return;triedAppeal.value=false;state.notice='';requestKind.value=kind;leaveType.value=isCourseLeave(kind)&&['PERSONAL','OFFICIAL','SICK'].includes(props.initialLeaveType)?props.initialLeaveType:'';requestCollapsed.value=false;editing.value=true;opened.value=true;desired.value=isCourseLeave(kind)?'EXCUSED':'';files.value=[];requestId=crypto.randomUUID()}
function convertDraft() {
  if (!editing.value || requestKind.value !== 'LEAVE' || locked.value || !canStart('LEAVE_APPEAL')) return
  requestKind.value='LEAVE_APPEAL'
  requestId=crypto.randomUUID()
  requestCollapsed.value=false
  triedAppeal.value=false
  state.error=''
  state.notice=''
}
async function submit(){
  if (requestKind.value === 'LEAVE_APPEAL' && !locked.value && canRequest.value) {
    triedAppeal.value = true
    if (appealIssue.value) {
      document.getElementById(requestFormId)?.querySelector(reason.value.trim() ? 'input[type=file]' : 'textarea')?.focus()
      return
    }
  }
  if(locked.value||!canRequest.value||!desired.value||!reason.value.trim()||leaveForm.value&&(!leaveType.value||!files.value.length))return
  if(await resource.write('request',props.detail.lesson.id,props.view,{requestId,lessonRevision:props.detail.lesson.revision,requestedStatus:desired.value,reason:reason.value.trim(),kind:requestKind.value,...(leaveForm.value?{leaveType:leaveType.value,files:files.value}:{})})){
    editing.value=false;reason.value='';desired.value='';files.value=[];await load();emit('updated')
  }
}
async function decide(item,approved){
  if(locked.value||!canReview(item)||approved&&!canApprove(item)||(!approved&&!responses[item.id]?.trim())||!state.data)return
  if(await resource.write('review',props.detail.lesson.id,props.view,{lessonRevision:state.data.lessonRevision,approved,response:responses[item.id]?.trim()||({LEAVE:'同意请假',LEAVE_APPEAL:'同意申诉请假',LEAVE_CANCEL:'同意销假'}[courseRequestKind(item)]||'同意更正')},item.id)){
    delete responses[item.id];await load();emit('updated')
  }
}
async function reconcile(){const job=state.uncertain;if(await resource.reconcile()){if(job?.kind==='review')delete responses[job.id];editing.value=false;reason.value='';files.value=[];await load();emit('updated')}}
function formatTime(value){return new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(value))}
async function pollResults(){if(!locked.value&&!hasDraft.value&&await load(state.data?.page||0)&&state.data.lessonRevision!==props.detail.lesson.revision)emit('updated')}
onMounted(()=>{if(typeof document==='undefined')return;poll=createForegroundPoll({interval:20000,run:pollResults});poll.start();document.addEventListener('visibilitychange',resume)})
function resume(){if(document.visibilityState==='visible')pollResults()}
onBeforeUnmount(()=>{disposed=true;poll?.stop();if(typeof document!=='undefined')document.removeEventListener('visibilitychange',resume);resource.dispose();emit('busy',false);emit('dirty',false)})
</script>

<template>
  <section v-if="student || state.loading || state.error || state.uncertain || state.data?.total" class="attendance-corrections" :class="{compact}" aria-label="请假与考勤更正">
    <header class="correction-toolbar">
      <button type="button" class="correction-toggle" :aria-expanded="opened" :disabled="state.saving" @click="toggleHistory">
        <span>{{ compact?'申请记录':'请假与更正' }}</span><span v-if="state.data?.pendingTotal" class="correction-badge">{{ state.data.pendingTotal }} 待审批</span>
        <svg viewBox="0 0 16 16" fill="none" aria-hidden="true" :class="{rotated:opened}"><path d="m4 6 4 4 4-4" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" /></svg>
      </button>
      <div v-if="student" class="correction-student-actions">
        <button v-if="editing" type="button" class="correction-apply" :aria-expanded="!requestCollapsed" :aria-controls="requestFormId"
          @click="requestCollapsed = !requestCollapsed">{{ requestCollapsed ? '继续填写' : '收起申请' }}</button>
        <template v-else>
          <button v-if="eligibility.leave" type="button" class="correction-apply" :disabled="locked || !canStart('LEAVE')" @click="edit('LEAVE')">申请请假</button>
          <button v-if="eligibility.appeal" type="button" class="correction-apply" :disabled="locked || !canStart('LEAVE_APPEAL')" @click="edit('LEAVE_APPEAL')">申诉请假</button>
          <button v-if="eligibility.correction" type="button" class="correction-apply" :disabled="locked || !canStart('CORRECTION')" @click="edit()">申请更正</button>
        </template>
        <button v-if="editing && requestKind==='LEAVE' && eligibility.appeal" type="button" class="correction-apply"
          :disabled="locked || !canStart('LEAVE_APPEAL')" @click="convertDraft">转为申诉请假</button>
        <button v-if="editing && requestKind==='CORRECTION' && eligibility.appeal" type="button" class="correction-apply"
          :disabled="locked || !canStart('LEAVE_APPEAL')" @click="edit('LEAVE_APPEAL')">申诉请假</button>
      </div>
    </header>
    <p v-if="state.notice" class="correction-notice" role="status">{{ state.notice }}</p>
    <p v-if="state.error" class="correction-error" role="alert">{{ state.error }} <button v-if="!state.uncertain" type="button" :disabled="locked" @click="load()">刷新</button></p>
    <button v-if="state.uncertain" type="button" class="correction-apply" :disabled="state.saving || disabled" @click="reconcile">核对结果</button>
    <form v-if="editing" v-show="!requestCollapsed" :aria-describedby="appealIssue ? requestFormId+'-error' : undefined" :id="requestFormId" class="correction-request-form" :class="{'is-leave':leaveForm}" :aria-label="requestKind==='LEAVE_APPEAL'?'申诉请假':leaveForm?'申请请假':'申请考勤更正'" @submit.prevent="submit">
      <p v-if="requestKind==='LEAVE' && eligibility.appeal" class="correction-notice" role="status">本节已点名或已下课。转为申诉请假可继续使用已填的原因和材料。</p>
      <p v-if="requestKind==='LEAVE_APPEAL'" class="correction-notice">由本班辅导员审批。批准后，本段考勤将更新为请假。</p>
      <fieldset v-if="leaveForm" class="leave-type-choices"><legend>请假类型</legend><label v-for="[value,label] in Object.entries(LEAVE_TYPES).filter(([value])=>value!=='UNSPECIFIED')" :key="value"><input v-model="leaveType" type="radio" name="leaveType" :value="value" :disabled="locked" required>{{label}}</label></fieldset>
      <label v-if="!leaveForm">更正为<SelectField v-model="desired" :disabled="locked" required><option disabled value="">选择状态</option><option v-for="[value,label] in choices" :key="value" :value="value">{{ label }}</option></SelectField></label>
      <label>{{leaveForm?'请假原因':'原因'}}<textarea v-model="reason" rows="2" maxlength="300" placeholder="说明实际情况" :disabled="locked" required /></label>
      <LeaveAttachmentField v-if="leaveForm" v-model="files" :disabled="locked" />
      <p v-if="appealIssue" :id="requestFormId+'-error'" class="correction-error" role="alert">{{ appealIssue }}</p>
      <div class="correction-actions"><button type="submit" class="correction-primary" :disabled="locked || !canRequest || (requestKind!=='LEAVE_APPEAL' && (!desired || !reason.trim() || leaveForm&&(!leaveType||!files.length)))">{{ state.saving?'提交中':'提交申请' }}</button><button type="button" :disabled="state.saving || !!state.uncertain" @click="editing=false;files=[]">取消</button></div>
    </form>
    <div v-if="opened" class="correction-records">
      <p v-if="state.loading" role="status">读取中…</p>
      <p v-else-if="state.data?.total===0" class="correction-empty">暂无申请</p>
      <ol v-if="state.data?.total" class="correction-list">
        <li v-for="item in state.data.items" :key="item.id">
          <div class="correction-record-title"><strong>{{ student?recordLabel(item):item.studentName }}</strong><span class="correction-status" :data-status="item.status">{{ LEAVE_REQUEST_STATUS[item.status] }}</span></div>
          <div v-if="!student" class="correction-meta">{{ item.studentNumber }}<span>{{ recordLabel(item) }}</span></div>
          <small v-if="(isCourseLeave(item.kind)||item.kind==='LEAVE_CANCEL') && item.status==='PENDING' && !canReview(item)">{{ expiredOrdinary(item) ? '本节已结束，原普通请假不能再批准' : '辅导员审批中' }}</small>
          <a v-if="student && expiredOrdinary(item)"
            href="/zhongde-attendance?view=STUDENT&tool=requests">到申请进度处理</a>
          <p class="correction-reason">{{ item.reason }}</p>
          <LeaveAttachmentList v-if="isCourseLeave(item.kind)&&(student||view==='COUNSELOR')" :owner="owner" :view="view" :request-id="item.id" :lesson-id="item.lessonId" />
          <p v-if="item.response" class="correction-response">{{ item.response }}</p>
          <small>{{ formatTime(item.reviewedAt || item.createdAt) }}</small>
          <form v-if="canReview(item) && item.status==='PENDING' && !detail.lesson.cancelled" class="correction-review" @submit.prevent="decide(item,true)">
            <input :id="`correction-response-${item.id}`" v-model="responses[item.id]" :aria-label="`${item.studentName}的处理依据`" maxlength="300" placeholder="备注 / 驳回原因" :disabled="locked">
            <div class="correction-actions"><button v-if="canApprove(item)" type="submit" class="correction-primary" :disabled="locked">{{ item.kind==='CORRECTION'?'同意更正':'批准' }}</button><button type="button" :disabled="locked || !responses[item.id]?.trim()" @click="decide(item,false)">驳回</button></div>
          </form>
        </li>
      </ol>
      <nav v-if="state.data?.totalPages>1" class="correction-pagination" aria-label="更正申请分页"><button type="button" :disabled="locked || hasDraft || !state.data.page" @click="load(state.data.page-1)">上一页</button><span>{{ state.data.page+1 }} / {{ state.data.totalPages }}</span><button type="button" :disabled="locked || hasDraft || state.data.page+1>=state.data.totalPages" @click="load(state.data.page+1)">下一页</button></nav>
    </div>
  </section>
</template>

<style scoped>
.leave-type-choices{display:flex;flex-wrap:wrap;gap:8px;margin:0;padding:0;border:0}.leave-type-choices legend{margin-bottom:8px;font-size:13px}.leave-type-choices label{display:flex;align-items:center;gap:7px;min-height:44px;padding:0 13px;border-radius:12px;background:var(--assistant-panel,#f2f5f1);font-size:14px}.leave-type-choices input[type=radio]{flex:0 0 22px;min-width:22px;min-height:22px;padding:0;margin:0;accent-color:var(--assistant-accent,#187765);width:22px;height:22px}

.attendance-corrections { margin-top:24px;padding-top:18px;border-top:1px solid var(--assistant-line,#dce3eb);min-width:0; }
.correction-toolbar,.correction-record-title,.correction-actions,.correction-meta,.correction-pagination { display:flex;align-items:center;justify-content:space-between;gap:12px; }
.attendance-corrections button { min-height:44px;padding:9px 14px;border:0;border-radius:10px;font:inherit;font-size:14px;font-weight:500;cursor:pointer;color:var(--assistant-ink,#29323c);background:var(--assistant-panel,#f2f5fa);transition:background-color 180ms ease,color 180ms ease; }
.attendance-corrections .correction-toggle { display:flex;align-items:center;gap:8px;padding-inline:0;background:transparent;min-width:0;text-align:left; }
.correction-toggle svg { width:16px;height:16px;flex:none;transition:transform 180ms ease; }.correction-toggle svg.rotated { transform:rotate(180deg); }
.attendance-corrections .correction-apply { color:var(--assistant-accent,#0b62db);background:var(--assistant-soft,#eaf2ff);white-space:nowrap; }
.correction-badge { font-size:12px;color:var(--assistant-warning,#9a5400);font-variant-numeric:tabular-nums; }
.correction-request-form { display:grid;grid-template-columns:minmax(110px,.4fr) minmax(0,1fr);gap:14px;margin-top:16px; }
.correction-request-form>label { display:grid;gap:7px;min-width:0;font-size:14px;font-weight:500; }
.correction-request-form.is-leave{grid-template-columns:minmax(0,1fr)}.correction-student-actions{display:flex;align-items:center;flex-wrap:wrap;gap:8px;justify-content:flex-end}.compact .correction-toolbar{align-items:flex-start}.compact .correction-student-actions{margin-left:auto}
.attendance-corrections :is(input:not([type=radio]),select,textarea) { box-sizing:border-box;width:100%;min-width:0;min-height:44px;border:1px solid var(--assistant-line,#dce3eb);border-radius:10px;padding:10px 12px;font:inherit;font-size:16px;color:var(--assistant-ink,#29323c);background:var(--assistant-surface,#fff); }
.attendance-corrections textarea { resize:vertical; }.correction-request-form .correction-actions { grid-column:1/-1;justify-content:flex-end; }
.attendance-corrections .correction-primary { color:#fff;background:var(--assistant-accent,#0b62db); }
.correction-list { list-style:none;margin:12px 0 0;padding:0; }.correction-list li { padding:18px 0;border-bottom:1px solid var(--assistant-line,#dce3eb);overflow-wrap:anywhere; }
.correction-record-title strong { font-size:15px;font-weight:600; }.correction-status { font-size:12px;flex:none;color:var(--assistant-muted,#5d6876); }.correction-status[data-status='PENDING'] { color:var(--assistant-warning,#9a5400); }.correction-status[data-status='APPROVED'] { color:var(--assistant-success,#187248); }
.correction-meta { justify-content:flex-start;flex-wrap:wrap;font-size:13px;margin-top:6px;color:var(--assistant-muted,#5d6876); }.correction-reason,.correction-response { margin:10px 0 6px;font-size:14px;line-height:1.6;white-space:pre-wrap; }.correction-response { color:var(--assistant-muted,#5d6876); }
.correction-review { display:grid;grid-template-columns:minmax(0,1fr) auto;gap:10px;margin-top:14px; }.correction-review .correction-actions { gap:8px; }
.correction-list small,.correction-empty,.correction-pagination { font-size:13px;color:var(--assistant-muted,#5d6876); }.correction-pagination { margin-top:14px;font-variant-numeric:tabular-nums; }
.correction-error,.correction-notice { font-size:14px;line-height:1.6;margin:10px 0; }.correction-error { color:var(--assistant-danger,#bf303d); }.correction-notice { color:var(--assistant-success,#187248); }
.attendance-corrections button:hover:not(:disabled) { filter:brightness(.96); }.attendance-corrections button:disabled { opacity:.5;cursor:default; }.attendance-corrections :is(button,input,select,textarea):focus-visible { outline:2px solid var(--assistant-accent,#0b62db);outline-offset:3px; }
@media(max-width:600px) { .correction-request-form,.correction-review { grid-template-columns:minmax(0,1fr); }.correction-review .correction-actions { justify-content:flex-end; }.correction-toolbar { gap:8px; }.correction-toggle { flex-wrap:wrap; }.correction-record-title { align-items:baseline; } }
@media(prefers-reduced-motion:reduce) { .attendance-corrections button,.correction-toggle svg { transition:none; } }
</style>
