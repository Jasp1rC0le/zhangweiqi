<script setup>
import { courseRequestKind } from '@/utils/leaveTypes'
import LeaveAttachmentList from './LeaveAttachmentList.vue'
import DayLeaveApplicationsPanel from './DayLeaveApplicationsPanel.vue'
import {computed,reactive,watch,onBeforeUnmount,nextTick} from 'vue'
import {readAttendanceReviewPreview,readAttendanceCorrection,reviewAttendanceCorrection} from '@/api/teaching'
import {createCorrectionResource,validateCorrection} from '@/utils/attendanceCorrections'
import {leaveTypeLabel} from '@/utils/leaveTypes'
import {useUnsavedChanges} from '@/utils/useUnsavedChanges'
const props=defineProps({owner:{type:String,required:true},facts:{type:Object,required:true},disabled:Boolean})
const emit=defineEmits(['busy','updated','denied'])
const state=reactive({data:null,loading:false,saving:false,error:'',notice:'',uncertain:null})
const responses=reactive({}),outcomes=reactive({}),dayBusy=reactive({busy:false,dirty:false})
const dayIds=computed(()=>['COUNSELOR','SECRETARY'].includes(props.facts.view)&&Array.isArray(props.facts.rows)?[...new Set(props.facts.rows.filter(r=>r.application_id&&r.can_review===true).map(r=>r.application_id))]:[])
const rows=computed(()=>props.facts.view==='COUNSELOR'&&props.facts.type==='LEAVE_REQUESTS'&&Array.isArray(props.facts.rows)?props.facts.rows.filter(r=>!r.application_id&&r.can_review===true&&r.status==='PENDING'):[])
const busy=computed(()=>dayBusy.busy||dayBusy.dirty||state.loading||state.saving||!!state.uncertain),dirty=computed(()=>Object.values(responses).some(v=>v?.trim()))
const writer=createCorrectionResource({scope:()=>props.owner,state,readReceipt:readAttendanceCorrection,review:reviewAttendanceCorrection})
let controller,version=0,lastJob=null,disposed=false
useUnsavedChanges(()=>dirty.value,()=>busy.value)
watch([busy,dirty],([saving,writing])=>emit('busy',saving||writing),{flush:'sync'})
watch(()=>props.owner,()=>{version++;controller?.abort();writer.reset();lastJob=null;for(const map of [responses,outcomes])for(const key of Object.keys(map))delete map[key]},{flush:'sync'})
const formatTime=value=>new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'long',day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(value))
function completed(row,status){outcomes[row.request_id]=status;delete responses[row.request_id];emit('updated',{student:row.student,status,kind:row.request_kind});lastJob=null}
async function decide(row,approved){
  if(props.disabled||busy.value||outcomes[row.request_id]||!props.owner)return
  state.error='';state.notice=''
  if(!approved&&!responses[row.request_id]?.trim()){state.error='写一句驳回原因，学生就知道如何补充。';await nextTick();document.getElementById('ai-review-reason-'+row.request_id)?.focus();return}
  controller?.abort();controller=new AbortController();const run=++version,owner=props.owner;state.loading=true
  const fresh=()=>!disposed&&run===version&&owner===props.owner&&!controller.signal.aborted
  try{
    const {data}=await readAttendanceReviewPreview(row.lesson_id,row.request_id,'COUNSELOR',controller.signal)
    if(!fresh())return
    const item=validateCorrection(data?.request,row.lesson_id)
    if(item.id!==row.request_id||!['LEAVE','LEAVE_APPEAL','LEAVE_CANCEL'].includes(item.kind)||courseRequestKind(item)!==(row.leave_appeal?'LEAVE_APPEAL':row.request_kind||'LEAVE')||!Number.isSafeInteger(data.lessonRevision)||data.lessonRevision<0||typeof data.canReview!=='boolean')throw new Error('审批对象不完整，请重新查询。')
    if(item.status!=='PENDING'){outcomes[row.request_id]=item.status;state.notice='这条申请已处理，请重新查询最新汇总。';delete responses[row.request_id];return}
    if(!data.canReview||data.cancelled)throw new Error('这条申请当前不可审批，请重新查询。')
    if(item.studentName!==row.student||item.reason!==row.reason||data.course!==row.course||data.className!==row.class_name||Date.parse(data.startsAt)!==Date.parse(row.starts_at)||Date.parse(data.endsAt)!==Date.parse(row.ends_at))throw new Error('课程或申请内容刚刚变化，请重新查询后核对。')
    const response=responses[row.request_id]?.trim()||(item.kind==='LEAVE_CANCEL'?'同意销假':courseRequestKind(item)==='LEAVE_APPEAL'?'同意申诉请假':'同意请假')
    // Refresh a shared lesson revision transparently; the exact request and displayed facts stay fixed.
    state.loading=false;lastJob={row,approved}
    if(await writer.write('review',row.lesson_id,'COUNSELOR',{lessonRevision:data.lessonRevision,approved,response},row.request_id))completed(row,approved?'APPROVED':'REJECTED')
    else if(/权限|授权|无权|登录|身份/.test(state.error))emit('denied')
  }catch(error){if(fresh()){state.error=error.response?.data?.message||error.message||'暂未读到审批状态，请重试。';if([401,403].includes(error.response?.status))emit('denied')}}
  finally{if(fresh())state.loading=false}
}
async function reconcile(){const job=lastJob;if(await writer.reconcile()){if(job)completed(job.row,job.approved?'APPROVED':'REJECTED')}}
onBeforeUnmount(()=>{disposed=true;version++;controller?.abort();writer.dispose();emit('busy',false)})
</script>
<template>
  <DayLeaveApplicationsPanel v-if="dayIds.length" :owner="owner" :view="facts.view" :ids="dayIds" :disabled="disabled||state.saving||!!state.uncertain" @busy="dayBusy.busy=$event" @dirty="dayBusy.dirty=$event" @updated="payload=>emit('updated',payload&&typeof payload==='object'?payload:{kind:'LEAVE',notice:payload})" />
  <section v-if="rows.length" class="ai-reviews" aria-label="在对话中审批请假" :aria-busy="busy">
    <h3>核对后，直接处理</h3>
    <p v-if="state.error" role="alert" class="review-error">{{state.error}}</p>
    <p v-if="state.notice" role="status">{{state.notice}}</p>
    <button v-if="state.uncertain" type="button" :disabled="state.saving" @click="reconcile">核对刚才的审批结果</button>
    <article v-for="row in rows" :key="row.request_id" class="ai-review-row">
      <header><strong>{{row.student}}</strong><span>{{row.request_kind==='LEAVE_CANCEL'?'销假申请':(row.leave_appeal||row.request_kind==='LEAVE_APPEAL')?'申诉请假 · '+leaveTypeLabel(row.leave_type):leaveTypeLabel(row.leave_type)}}</span><em v-if="outcomes[row.request_id]" :data-result="outcomes[row.request_id]">{{outcomes[row.request_id]==='APPROVED'?'已批准':'已驳回'}}</em></header>
      <p class="review-course">{{row.course}} · {{row.class_name}}</p>
      <p class="review-date">{{formatTime(row.starts_at)}} — {{formatTime(row.ends_at)}}</p>
      <p class="review-reason">{{row.reason}}</p>
      <LeaveAttachmentList v-if="row.request_kind!=='LEAVE_CANCEL'&&facts.view==='COUNSELOR'" :owner="owner" :view="facts.view" :request-id="row.request_id" :lesson-id="row.lesson_id" />
      <form v-if="!outcomes[row.request_id]" @submit.prevent="decide(row,true)">
        <label class="review-response">审批说明<input :id="'ai-review-reason-'+row.request_id" v-model="responses[row.request_id]" maxlength="300" autocomplete="off" @keydown.enter.prevent placeholder="选填；驳回时请说明原因" :disabled="disabled||busy" /></label>
        <div class="review-buttons"><button v-if="responses[row.request_id]?.trim()" type="button" :disabled="disabled||busy" @click="responses[row.request_id]=''">取消填写</button><button type="submit" class="approve" :disabled="disabled||busy">{{state.saving?'正在保存…':state.loading?'正在核对…':row.request_kind==='LEAVE_CANCEL'?'批准销假':'批准'+leaveTypeLabel(row.leave_type)}}</button><button type="button" :disabled="disabled||busy" @click="decide(row,false)">驳回</button></div>
      </form>
    </article>
    <p v-if="facts.truncated" class="review-date">先显示20条。可补充学生、班级或日期继续查。</p>
  </section>
  <p v-else-if="!dayIds.length && facts.view==='COUNSELOR' && Array.isArray(facts.rows) && facts.rows.some(row=>row.status==='PENDING')" class="review-date">{{facts.rows.every(row=>row.status!=='PENDING'||row.cancelled)?'相关课程已取消，请查看记录核对。':'这些申请需要其他辅导员处理，当前账号不能审批。'}}</p>
</template>
<style scoped>
.ai-reviews {
  margin-block: 18px;
  color: var(--page-ink);
  font-size: 14px;
  line-height: 1.6;
}
h3 { margin: 0 0 12px; font-size: 16px; font-weight: 600; }
.ai-review-row { padding-block: 18px; border-block-start: 1px solid var(--page-line); }
header { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
header strong { font-size: 17px; }
header span {
  padding: 3px 9px;
  border-radius: 9px;
  background: var(--page-plum-soft);
  color: var(--page-plum);
  font-size: 12px;
}
em { font-style: normal; font-size: 13px; }
em[data-result="APPROVED"] { color: var(--page-success); }
em[data-result="REJECTED"], .review-error { color: var(--page-danger); }
p { margin: 7px 0; }
.review-course, .review-date { color: var(--page-muted); }
.review-date { font-size: 12px; }
.review-reason { white-space: pre-wrap; overflow-wrap: anywhere; }
.review-response { display: grid; gap: 6px; margin-top: 12px; font-size: 12px; color: var(--page-muted); }
input {
  box-sizing: border-box;
  width: 100%;
  min-height: 44px;
  padding: 10px 12px;
  border: 1px solid var(--page-control-line);
  border-radius: 12px;
  background: var(--page-raised);
  color: var(--page-ink);
  font: inherit;
  font-size: 16px;
}
.review-buttons { display: flex; gap: 10px; justify-content: flex-end; margin-top: 10px; }
button {
  min-height: 44px;
  padding: 10px 18px;
  border: 1px solid var(--page-control-line);
  border-radius: 12px;
  background: var(--page-raised);
  color: var(--page-ink);
  font: inherit;
  cursor: pointer;
}
button.approve {
  border-color: var(--page-deep);
  background: linear-gradient(155deg, var(--page-accent), var(--page-deep));
  color: var(--page-on-accent);
  box-shadow: var(--page-shadow-action);
}
button.approve:active:not(:disabled) { box-shadow: var(--page-shadow-inset); }
button:disabled { opacity: .5; cursor: default; }
button:focus-visible, input:focus-visible { outline: 2px solid var(--page-accent); outline-offset: 3px; }
@media (max-width: 360px) { .review-buttons button { flex: 1; padding-inline: 12px; } }
</style>
