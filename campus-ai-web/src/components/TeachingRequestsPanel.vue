<script setup>
import LeaveAttachmentList from './LeaveAttachmentList.vue'
import DayLeaveApplicationsPanel from './DayLeaveApplicationsPanel.vue'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { readTeachingRequests, readAttendanceCorrection, reviewAttendanceCorrection, convertCourseLeaveToAppeal, withdrawLeaveRequest, requestLeaveCancellation } from '@/api/teaching'
import { createCorrectionResource, validateRequestInbox, LEAVE_REQUEST_STATUS } from '@/utils/attendanceCorrections'
import { createLatestRequest } from '@/utils/latestRequest'
import { createForegroundPoll } from '@/utils/foregroundPoll'
import {LEAVE_TYPES,courseRequestLabel,courseRequestKind,isCourseLeave} from '@/utils/leaveTypes'
import { teachingClock, teachingDate } from '@/utils/teaching'
const props=defineProps({owner:{type:String,required:true},view:{type:String,required:true},disabled:Boolean,refresh:{type:Number,default:0},preset:Object,simple:Boolean})
const emit=defineEmits(['open','updated','busy','dirty'])
const scope=computed(()=>`${props.owner}:${props.view}`)
const state=reactive({data:null,loading:false,error:''}),writeState=reactive({data:null,loading:false,saving:false,error:'',notice:'',uncertain:null})
const dayBusy=ref(false),dayDirty=ref(false)
const leaveType=ref('ALL')
const filter=ref('ALL'),expanded=ref(false),responses=reactive({})
const confirmation=ref(null),cancelReason=ref(''),search=ref('')
const title=computed(()=>({WITHDRAW:'撤回请假',WITHDRAW_CANCEL:'撤回销假申请',CANCEL:'申请销假',REVIEW:'销假审批',READ:'销假记录'}[props.preset?.action]||
  {STUDENT:'申请进度',COUNSELOR:'请假审批',TEACHER:'请假与更正',SECRETARY:'请假记录'}[props.view]))
const draft=computed(()=>!!confirmation.value||Object.values(responses).some(value=>!!value?.trim()))
const canReview = row => row.canReview && (row.request.kind==='CORRECTION' ? props.view==='TEACHER' : props.view==='COUNSELOR')
const canReject = row => (row.canReject || row.canReview) && (row.request.kind==='CORRECTION' ? props.view==='TEACHER' : props.view==='COUNSELOR')
function pendingLabel(row) {
  if (!row.expiredOrdinaryLeave) return row.request.kind==='CORRECTION' ? '任课教师处理中' : '辅导员审批中'
  if (props.view!=='STUDENT') return '课程已结束，普通请假不能再批准'
  return row.canConvertToAppeal ? '课程已结束，可沿用原材料申请课后申诉' : '课程已结束，请先核对本节考勤。需要补交时可撤回原申请'
}
const locked=computed(()=>dayBusy.value||dayDirty.value||props.disabled||state.loading||writeState.saving||!!writeState.uncertain)
let disposed=false,poll,retryTimer
const writer=createCorrectionResource({
  scope:()=>disposed?'':scope.value,state:writeState,readReceipt:readAttendanceCorrection,
  review:reviewAttendanceCorrection,withdraw:withdrawLeaveRequest,cancelLeave:requestLeaveCancellation,convertToAppeal:convertCourseLeaveToAppeal,
})
const reader=createLatestRequest({
  load:async(page,key,view,mode,retry,{signal})=>{
    const type=leaveType.value,term=search.value.trim()
    const params={view,state:mode,page,leaveType:type,
      ...(props.preset?{kind:props.preset.kind,from:props.preset.from,to:props.preset.to,search:term}:{}),
    }
    try {
      const {data}=await readTeachingRequests(params,signal)
      return {data:validateRequestInbox(data,page,view),key}
    } catch(error) {
      if(error.response?.status===429&&!retry&&!signal.aborted){
        const seconds=Number(error.response.headers?.['retry-after'])||2
        retryTimer=setTimeout(()=>{
          if(!signal.aborted&&key===scope.value&&mode===filter.value&&type===leaveType.value&&term===search.value.trim()&&!draft.value)load(page,true)
        },Math.min(30,Math.max(1,seconds))*1000)
      }
      throw error
    }
  },
  onStart:()=>{state.loading=true;state.error=''},
  onSuccess:({data,key})=>{if(key===scope.value){state.data=data;for(const row of data.items)if(row.request.status!=='PENDING')delete responses[row.request.id]}},
  onError:error=>{
    const status=error.response?.status
    if(status!==429)state.data=null
    state.error=status===429?'读取过于频繁，稍后刷新。':error.response?.data?.message||error.message||'读取失败'
  },
  onFinish:()=>{state.loading=false},
})
function load(page=0,retry=false){
  clearTimeout(retryTimer)
  if(!disposed&&props.owner&&!props.disabled&&!writeState.saving&&!writeState.uncertain)
    return reader.run(page,scope.value,props.view,filter.value,retry)
}
function choose(mode){if(locked.value||draft.value)return;filter.value=mode;expanded.value=false;load()}
watch(scope,()=>{
  clearTimeout(retryTimer);reader.cancel();writer.reset();state.data=null;state.error='';leaveType.value='ALL';closeConfirmation()
  filter.value=props.preset?.state || 'ALL'
  search.value=props.preset?.search||'';expanded.value=!!props.preset
  for(const key of Object.keys(responses))delete responses[key]
  load()
},{immediate:true,flush:'sync'})
watch(()=>props.refresh,()=>{if(!draft.value)load()})
watch(()=>props.disabled,value=>{if(!value&&!state.data&&!state.loading)load()})
watch(()=>draft.value||dayDirty.value,value=>emit('dirty',value),{flush:'sync'})
watch(()=>dayBusy.value||writeState.saving||!!writeState.uncertain,value=>emit('busy',value),{flush:'sync'})
async function decide(row,approved){
  if(locked.value||!(approved?canReview(row):canReject(row))||(!approved&&!responses[row.request.id]?.trim()))return
  const response=responses[row.request.id]?.trim()||({LEAVE:'同意请假',LEAVE_APPEAL:'同意申诉请假',LEAVE_CANCEL:'同意销假'}[courseRequestKind(row.request)]||'同意更正')
  if(await writer.write('review',row.request.lessonId,props.view,{lessonRevision:row.lessonRevision,approved,response},row.request.id)){
    delete responses[row.request.id];await load();emit('updated',writeState.notice)
  }
}
function closeConfirmation(){confirmation.value=null;cancelReason.value=''}
function confirmLeave(row,kind){
  if(locked.value||draft.value||!(kind==='withdraw'?row.canWithdraw:kind==='convert'?row.canConvertToAppeal:row.canCancelLeave))return
  confirmation.value={id:row.request.id,kind,requestId:kind==='withdraw'?undefined:crypto.randomUUID()}
}
async function changeLeave(row){
  const target=confirmation.value
  if(locked.value||target?.id!==row.request.id)return
  const reason=cancelReason.value.trim()
  if(target.kind==='cancel'&&!reason)return
  const input=target.kind==='convert'?{requestId:target.requestId,lessonRevision:row.lessonRevision}:{requestId:target.requestId,reason}
  if(await writer.write(target.kind,row.request.lessonId,'STUDENT',input,row.request.id)){
    closeConfirmation();await load();emit('updated',writeState.notice)
  }
}
async function reconcile(){const job=writeState.uncertain;if(await writer.reconcile()){if(job)delete responses[job.id];closeConfirmation();await load();emit('updated',writeState.notice)}}
const requestLabel = courseRequestLabel
function refreshResults(){if(!locked.value&&!draft.value)load(state.data?.page||0)}
function resume(){if(document.visibilityState==='visible')refreshResults()}
onMounted(()=>{if(typeof document==='undefined')return;poll=createForegroundPoll({interval:20000,run:refreshResults});poll.start();document.addEventListener('visibilitychange',resume)})
onBeforeUnmount(()=>{disposed=true;clearTimeout(retryTimer);reader.dispose();writer.dispose();poll?.stop();if(typeof document!=='undefined')document.removeEventListener('visibilitychange',resume);emit('busy',false);emit('dirty',false)})
</script>
<template>
  <DayLeaveApplicationsPanel :owner="owner" :view="view" :refresh="refresh" :disabled="disabled||writeState.saving||!!writeState.uncertain||draft" @busy="dayBusy=$event" @dirty="dayDirty=$event" @updated="emit('updated',$event)" />
  <section v-if="state.loading||state.error||writeState.error||state.data?.total||filter==='PENDING'" :id="preset?undefined:'teaching-requests'" class="teaching-requests" :class="{'chat-requests':preset}" :aria-label="title">
    <header class="requests-heading"><h2>{{title}} <span v-if="state.data?.pendingTotal">{{state.data.pendingTotal}}</span></h2><button type="button" :disabled="locked" @click="load()" aria-label="刷新申请"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 7v5h-5M4 17v-5h5M19 12a7 7 0 0 0-12-5L4 10m16 4-3 3A7 7 0 0 1 5 12"/></svg></button></header>
    <nav v-if="!preset&&['COUNSELOR','TEACHER'].includes(view)" class="request-filters" aria-label="申请筛选"><button type="button" :aria-pressed="filter==='PENDING'" :disabled="locked||draft" @click="choose('PENDING')">{{view==='TEACHER'?'待处理更正':'待审批'}}</button><button type="button" :aria-pressed="filter==='ALL'" :disabled="locked||draft" @click="choose('ALL')">全部</button></nav>
    <label v-if="!preset&&!simple" class="request-type-filter">假别<SelectField v-model="leaveType" :disabled="locked||draft" @change="load()"><option value="ALL">全部类型</option><option v-for="[value,label] in Object.entries(LEAVE_TYPES)" :key="value" :value="value">{{label}}</option></SelectField></label>
    <form v-else-if="preset?.search" class="request-review" @submit.prevent="load()"><input v-model="search" aria-label="搜索申请" maxlength="100" :disabled="locked||draft"><button :disabled="locked||draft">查找</button></form>
    <p v-if="state.error || writeState.error" class="request-error" role="alert">{{state.error || writeState.error}}</p>
    <p v-if="writeState.notice" class="request-success" role="status">{{writeState.notice}}</p>
    <button v-if="writeState.uncertain" type="button" :disabled="disabled||writeState.saving" @click="reconcile">核对结果</button>
    <p v-if="!state.data && state.loading" role="status" class="request-empty">读取中…</p>
    <p v-else-if="state.data?.total===0" class="request-empty">{{preset?.action==='CANCEL'?'没有找到可销假的获批申请。':preset?.action==='WITHDRAW'?'没有找到待审批的请假。已获批的请假可申请销假。':filter==='PENDING'?(view==='TEACHER'?'暂无待处理更正':'暂无待审批'):'暂无申请'}}</p>
    <ol v-if="state.data?.total" class="request-list">
      <li v-for="row in (expanded?state.data.items:state.data.items.slice(0,3))" :key="row.request.id">
        <div class="request-title"><strong>{{row.course}}</strong><span class="request-status" :data-status="row.request.status">{{row.request.status==='CLOSED'?LEAVE_REQUEST_STATUS.CLOSED:row.cancelled?'课程已取消':LEAVE_REQUEST_STATUS[row.request.status]}}</span></div>
        <p class="request-meta"><span v-if="view!=='STUDENT'">{{row.request.studentName}} · {{row.request.studentNumber}} · {{row.className}}</span><span>{{teachingDate(row.startsAt)}} {{teachingClock(row.startsAt)}} · {{requestLabel(row.request)}}</span></p>
        <p v-if="!simple" class="request-reason">{{row.request.reason}}</p>
        <p v-if="row.request.response" class="request-response">{{row.request.response}}</p>
        <LeaveAttachmentList v-if="isCourseLeave(row.request.kind)&&['STUDENT','COUNSELOR'].includes(view)" :owner="owner" :view="view" :request-id="row.request.id" :lesson-id="row.request.lessonId" />
        <div class="request-footer">
          <small v-if="row.request.status==='PENDING'&&!row.cancelled&&!canReview(row)">{{ pendingLabel(row) }}</small>
          <button v-if="!preset && row.request.status!=='CLOSED'" type="button" :disabled="locked||draft" @click="emit('open',{id:row.request.lessonId})">查看课程 <span aria-hidden="true">↗</span></button>
          <button v-if="row.canConvertToAppeal && confirmation?.id!==row.request.id" type="button" :disabled="locked||draft" @click="confirmLeave(row,'convert')">用原材料申诉</button>
          <button v-if="row.canWithdraw&&confirmation?.id!==row.request.id" type="button" :disabled="locked||draft" @click="confirmLeave(row,'withdraw')">撤回申请</button>
          <button v-if="row.canCancelLeave&&confirmation?.id!==row.request.id" type="button" :disabled="locked||draft" @click="confirmLeave(row,'cancel')">申请销假</button>
        </div>
        <form v-if="confirmation?.id===row.request.id" class="leave-confirm" @submit.prevent="changeLeave(row)">
          <p>{{ confirmation.kind==='convert'?'保留原申请记录，沿用假别、原因和佐证材料，提交给本班辅导员审批。':confirmation.kind==='withdraw'?'确认撤回这条申请？':'辅导员同意后，这节课会恢复待点名。' }}</p>
          <label v-if="confirmation.kind==='cancel'">销假原因<input v-model="cancelReason" :disabled="locked" maxlength="300" required></label>
          <button class="request-approve" :disabled="locked||confirmation.kind==='cancel'&&!cancelReason.trim()">{{ confirmation.kind==='convert'?'确认转为申诉':confirmation.kind==='withdraw'?'确认撤回':'提交销假' }}</button>
          <button type="button" :disabled="locked" @click="closeConfirmation">取消</button>
        </form>
        <form v-if="canReview(row) || canReject(row)" class="request-review" @submit.prevent="decide(row,true)">
          <input v-model="responses[row.request.id]" :aria-label="`${row.request.studentName}的审批备注`" placeholder="备注 / 驳回原因" maxlength="300" :disabled="locked">
          <div><button v-if="canReview(row)" type="submit" class="request-approve" :disabled="locked">{{row.request.kind==='LEAVE_CANCEL'?'批准销假':row.request.kind==='CORRECTION'?'同意更正':'批准'}}</button><button type="button" :disabled="locked||!responses[row.request.id]?.trim()" @click="decide(row,false)">驳回</button></div>
        </form>
      </li>
    </ol>
    <button v-if="state.data?.total>3&&!expanded" type="button" class="request-more" :disabled="locked" @click="expanded=true">查看全部 {{state.data.total}}</button>
    <nav v-if="expanded&&state.data?.totalPages>1" class="request-pagination" aria-label="申请分页"><button type="button" :disabled="locked||draft||!state.data.page" @click="load(state.data.page-1)">上一页</button><span>{{state.data.page+1}} / {{state.data.totalPages}}</span><button type="button" :disabled="locked||draft||state.data.page+1>=state.data.totalPages" @click="load(state.data.page+1)">下一页</button></nav>
  </section>
</template>
<style scoped>
.request-type-filter{display:flex;align-items:center;gap:10px;margin:8px 0 12px;font-size:13px}.request-type-filter .select-field{min-width:140px}
.teaching-requests.chat-requests{padding:0;margin:0;border:0;background:transparent;box-shadow:none}
.leave-confirm{margin-block:10px;padding:10px 12px;background:#eaf2ed;border-radius:12px}
.leave-confirm p{margin:0 0 8px}.leave-confirm label{display:grid;gap:4px;margin-bottom:8px}
.leave-confirm input{box-sizing:border-box;width:100%;min-height:44px;padding:8px 10px;border:1px solid #adc5b7;border-radius:10px;font:inherit;font-size:16px}

.teaching-requests{min-width:0;margin:20px 0;padding:20px 24px;border:1px solid #fff9;border-radius:24px;background:var(--surface-sheen-field),var(--assistant-surface,#fff);box-shadow:0 1px 2px #34291708,0 8px 24px -16px #34291724;color:var(--assistant-ink,#263645)}
.requests-heading,.request-title,.request-footer,.request-pagination{display:flex;align-items:center;justify-content:space-between;gap:12px}.requests-heading h2{display:flex;align-items:center;gap:8px;margin:0;font-size:18px;font-weight:650;letter-spacing:-.02em}.requests-heading h2 span{min-width:24px;padding:3px 7px;border-radius:8px;background:var(--assistant-soft);color:var(--assistant-accent);font-size:13px;text-align:center;font-variant-numeric:tabular-nums}
.teaching-requests button{display:inline-flex;align-items:center;justify-content:center;gap:6px;min-height:44px;padding:10px 14px;border:0;border-radius:12px;background:transparent;color:var(--assistant-accent,#76573d);font:inherit;font-size:14px;font-weight:550;cursor:pointer;transition:background-color 160ms ease,transform 160ms ease}.requests-heading>button{width:44px;padding:12px}.requests-heading svg{width:20px;height:20px;fill:none;stroke:currentColor;stroke-width:1.6;stroke-linecap:round;stroke-linejoin:round}.request-filters{display:inline-flex;gap:4px;padding:3px;border-radius:15px;background:var(--assistant-panel,#f3efe8);margin:10px 0}.request-filters button[aria-pressed=true]{background:var(--assistant-surface,#fff);box-shadow:0 1px 4px #35281912;color:var(--assistant-ink)}
.request-list{margin:0;padding:0;list-style:none}.request-list>li{padding:18px 0;border-top:1px solid var(--assistant-line,#e8e2d9)}.request-list>li:first-child{border-top:0}.request-title{align-items:baseline}.request-title strong{min-width:0;font-size:16px;font-weight:600;overflow-wrap:anywhere}.request-status{flex:none;font-size:12px;color:var(--assistant-muted)}.request-status[data-status=PENDING]{color:#946019}.request-status[data-status=APPROVED]{color:#227355}.request-status[data-status=REJECTED]{color:#a63e50}.request-meta{display:flex;flex-wrap:wrap;gap:4px 14px;margin:6px 0;color:var(--assistant-muted);font-size:13px;line-height:1.5;overflow-wrap:anywhere}.request-reason,.request-response{margin:8px 0;line-height:1.6;font-size:14px;white-space:pre-wrap;overflow-wrap:anywhere}.request-response{color:var(--assistant-muted)}.request-footer small{font-size:12px;color:var(--assistant-muted)}.request-footer button{margin-left:auto;padding-right:0}.request-review{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;gap:12px;margin-top:8px}.request-review input{width:100%;min-width:0;box-sizing:border-box;min-height:44px;padding:10px 12px;border:1px solid var(--assistant-line,#e8e2d9);border-radius:12px;color:var(--assistant-ink);background:var(--assistant-surface,#fff);font:inherit;font-size:16px}.request-review>div{display:flex;gap:8px}.teaching-requests .request-approve{color:#fff;background:var(--assistant-accent,#76573d);box-shadow:0 2px 3px #35281912,0 5px 12px -6px #35281940}.request-more{width:100%}.request-pagination{font-size:13px;font-variant-numeric:tabular-nums}.request-empty{margin:12px 0 0;font-size:14px;color:var(--assistant-muted)}.request-error,.request-success{font-size:14px;line-height:1.5;overflow-wrap:anywhere}.request-error{color:#a63e50}.request-success{color:#227355}.teaching-requests button:hover:not(:disabled){background-color:var(--assistant-soft)}.teaching-requests .request-approve:hover:not(:disabled){background-color:var(--assistant-accent);filter:brightness(1.08)}.teaching-requests button:active:not(:disabled){transform:scale(.96)}.teaching-requests button:disabled{opacity:.45;cursor:default}.teaching-requests :is(button,input):focus-visible{outline:2px solid var(--assistant-accent);outline-offset:3px}
@media(max-width:600px){.teaching-requests{padding:16px;border-radius:20px}.request-review{grid-template-columns:minmax(0,1fr)}.request-review>div{justify-content:flex-end}.request-meta{display:grid;gap:3px}}
@media(prefers-reduced-motion:reduce){.teaching-requests button{transition:none}.teaching-requests button:active:not(:disabled){transform:none}}
</style>
