<script setup>
import LeaveAttachmentList from './LeaveAttachmentList.vue'
import {computed,reactive,ref,watch,onBeforeUnmount} from 'vue'
import {readDayLeaves,readDayLeave,reviewDayLeave,withdrawDayLeave,cancelDayLeave} from '@/api/dayLeave'
import {useUnsavedChanges} from '@/utils/useUnsavedChanges'
import {validDayLeave,leaveApprover} from '@/utils/dayLeave'
import {leaveTypeLabel} from '@/utils/leaveTypes'
const props=defineProps({owner:{type:String,required:true},view:{type:String,required:true},refresh:{type:Number,default:0},disabled:Boolean,ids:Array})
const emit=defineEmits(['busy','dirty','updated'])
const reviewer=computed(()=>['COUNSELOR','SECRETARY'].includes(props.view))
const state=reactive({items:[],page:0,totalPages:0,loading:false,saving:false,error:'',notice:'',uncertain:null})
const mode=ref(reviewer.value?'PENDING':'ALL'),notes=reactive({}),cancelId=ref('')
const busy=computed(()=>state.saving||!!state.uncertain),dirty=computed(()=>!!cancelId.value||Object.values(notes).some(x=>!!x.trim()))
useUnsavedChanges(()=>dirty.value,()=>busy.value)
let reader,run=0,disposed=false
const labels={PENDING:'待审批',APPROVED:'已批准',REJECTED:'已驳回',WITHDRAWN:'已撤回',CANCELLED:'已销假'}
watch(busy,v=>emit('busy',v),{flush:'sync'});watch(dirty,v=>emit('dirty',v),{flush:'sync'})
function accept(row){validDayLeave(row);const i=state.items.findIndex(x=>x.id===row.id);if(i>=0)state.items.splice(i,1,row);else state.items.unshift(row);delete notes[row.id];cancelId.value=''}
async function load(page=0){
  if(disposed||!props.owner||busy.value||dirty.value)return
  reader?.abort();reader=new AbortController();const version=++run,scope=props.owner+props.view;state.loading=true;state.error=''
  try{
    let data
    if(props.ids){const items=await Promise.all([...new Set(props.ids)].slice(0,20).map(id=>readDayLeave(id,props.view,reader.signal).then(r=>validDayLeave(r.data,id))));data={items,page:0,totalPages:1}}
    else data=(await readDayLeaves(props.view,mode.value,page,reader.signal)).data
    if(disposed||version!==run||scope!==props.owner+props.view)return
    if(!Array.isArray(data?.items)||data.page!==page||!Number.isInteger(data.totalPages))throw Error('请假列表不完整，请重试')
    state.items=data.items.map(x=>validDayLeave(x));state.page=data.page;state.totalPages=data.totalPages
  }catch(e){if(!disposed&&version===run)state.error=e.response?.data?.message||e.message||'暂时没读到申请，请重试。'}
  finally{if(!disposed&&version===run)state.loading=false}
}
async function act(row,action,approved){
  if(props.disabled||busy.value||state.loading)return
  if(action==='review'&&(!row.canReview||approved&&!row.canApprove||(!approved&&!notes[row.id]?.trim()))){state.error='驳回前请简单说明原因。';return}
  if(action==='withdraw'&&!row.canWithdraw||action==='cancel'&&(!row.canCancel||!notes[row.id]?.trim()))return
  const owner=props.owner,view=props.view,version=run
  const job={id:action==='cancel'?crypto.randomUUID():row.id,source:row.id,action,approved}
  state.saving=true;state.error='';state.notice=''
  try{
    const response=notes[row.id]?.trim()||(row.kind==='LEAVE_CANCEL'?'同意销假':'同意请假')
    const result=action==='review'?await reviewDayLeave(row.id,{view,revision:row.revision,approved,response}):action==='withdraw'?await withdrawDayLeave(row.id):await cancelDayLeave(row.id,{requestId:job.id,reason:response})
    if(disposed||owner!==props.owner||view!==props.view||version!==run)return
    const receipt=validDayLeave(result.data,job.id);accept(receipt);delete notes[row.id]
    state.notice=action==='review'?(approved?'已批准，课程考勤已同步。':'已驳回，学生可以查看结果。'):action==='withdraw'?'申请已撤回。':'销假申请已提交，审批后恢复待点名。'
    emit('updated',{student:receipt.studentName,status:receipt.status,kind:receipt.kind,notice:state.notice})
  }catch(e){if(!disposed&&owner===props.owner&&view===props.view){if(!e.response?.status||e.response.status>=500){state.uncertain=job;state.error='结果待核对，请勿重复操作。'}else state.error=e.response?.data?.message||e.message||'未能保存，请重试。'}}
  finally{if(!disposed&&owner===props.owner&&view===props.view)state.saving=false}
}
async function reconcile(){
  const job=state.uncertain;if(!job||state.saving)return;const owner=props.owner,view=props.view;state.saving=true
  try{const {data}=await readDayLeave(job.id,view);if(disposed||owner!==props.owner||view!==props.view)return
    const receipt=validDayLeave(data,job.id);accept(receipt);state.uncertain=null;state.error='';state.notice='已核对服务器记录：'+labels[receipt.status]+'。';emit('updated',{student:receipt.studentName,status:receipt.status,kind:receipt.kind,notice:state.notice})
  }catch(e){if(!disposed&&owner===props.owner&&view===props.view){if(e.response?.status===404){state.uncertain=null;state.error='服务器未找到刚才的申请记录，请刷新后重试。'}else state.error=e.response?.data?.message||'尚不能确认，请稍后继续核对。'}}
  finally{if(!disposed&&owner===props.owner&&view===props.view)state.saving=false}
}
function choose(value){if(busy.value||dirty.value)return;mode.value=value;load()}
watch(()=>[props.owner,props.view,JSON.stringify(props.ids)],()=>{run++;reader?.abort();state.items=[];state.saving=false;state.uncertain=null;state.notice='';cancelId.value='';for(const k of Object.keys(notes))delete notes[k];mode.value=reviewer.value?'PENDING':'ALL';load()},{immediate:true})
watch(()=>props.refresh,()=>load(state.page))
onBeforeUnmount(()=>{disposed=true;run++;reader?.abort();emit('busy',false);emit('dirty',false)})
</script>
<template>
  <section class="day-applications" aria-label="日期请假申请" :aria-busy="state.loading||state.saving">
    <header><div><h2>{{reviewer?'按天请假审批':'按天请假'}}</h2><p v-if="reviewer">{{view==='COUNSELOR'?'负责班级 · 3天以内':'授权范围 · 超过3天'}}</p></div><button type="button" :disabled="disabled||busy||dirty||state.loading" @click="load(state.page)">刷新</button></header>
    <nav v-if="reviewer&&!ids" aria-label="日期请假筛选"><button v-for="[value,label] in [['PENDING','待我审批'],['ALL','全部记录']]" :key="value" :aria-pressed="mode===value" :disabled="disabled||busy||dirty" @click="choose(value)">{{label}}</button></nav>
    <p v-if="state.error" role="alert" class="day-error">{{state.error}}</p><p v-if="state.notice" role="status" class="day-success">{{state.notice}}</p>
    <button v-if="state.uncertain" :disabled="state.saving" @click="reconcile">核对刚才的操作</button>
    <p v-if="state.loading&&!state.items.length" role="status">读取申请中…</p><p v-else-if="!state.error&&!state.items.length" class="day-muted">{{mode==='PENDING'?'暂时没有需要你审批的请假。':'还没有按天请假记录。'}}</p>
    <article v-for="row in state.items" :key="row.id">
      <div class="day-title"><strong>{{view==='STUDENT'?leaveTypeLabel(row.leaveType):row.studentName}}<small v-if="row.kind==='LEAVE_CANCEL'"> · 销假</small></strong><span :data-status="row.status">{{labels[row.status]}}</span></div>
      <p v-if="view!=='STUDENT'" class="day-muted">{{row.className}} · {{row.studentNumber}} · {{leaveTypeLabel(row.leaveType)}}</p>
      <p class="day-range">{{row.from}} — {{row.to}} <b>{{row.days}}天</b></p>
      <p class="day-muted">{{leaveApprover(row.days)}}审批 · 覆盖{{row.lessons}}次点名<span v-if="row.closedLessons"> · {{row.closedLessons}}次已结束或取消，未修改</span></p>
      <p v-if="row.reason" class="day-reason">{{row.reason}}</p><p v-if="row.response" class="day-muted">{{row.response}}</p><p v-if="row.canReview&&!row.canApprove" class="day-muted">覆盖课程已结束或取消，不能再批准覆盖考勤；可驳回并说明原因。</p>
      <LeaveAttachmentList v-if="row.kind==='LEAVE'&&(view==='STUDENT'||view===row.approvalRole)" :owner="owner" :view="view" :request-id="row.id" />
      <form v-if="row.canReview||cancelId===row.id" @submit.prevent="act(row,row.canReview?'review':'cancel',true)">
        <label>{{row.canReview?'审批说明（驳回必填）':'销假原因'}}<textarea v-model="notes[row.id]" rows="2" maxlength="300" :disabled="disabled||busy" /></label>
        <div class="day-actions"><button v-if="row.canReview" type="button" :disabled="disabled||busy||!notes[row.id]?.trim()" @click="act(row,'review',false)">驳回</button><button v-else type="button" :disabled="busy" @click="cancelId='';delete notes[row.id]">取消</button><button class="day-primary" :disabled="disabled||busy||(row.canReview&&!row.canApprove)||(!row.canReview&&!notes[row.id]?.trim())">{{state.saving?'保存中…':row.canReview?(row.kind==='LEAVE_CANCEL'?'批准销假':'批准请假'):'提交销假'}}</button></div>
      </form>
      <div v-else class="day-actions"><button v-if="row.canWithdraw" :disabled="disabled||busy" @click="act(row,'withdraw')">撤回申请</button><button v-if="row.canCancel" :disabled="disabled||busy" @click="cancelId=row.id">申请销假</button></div>
    </article>
    <nav v-if="state.totalPages>1" aria-label="申请分页"><button :disabled="busy||dirty||state.loading||!state.page" @click="load(state.page-1)">上一页</button><span>{{state.page+1}} / {{state.totalPages}}</span><button :disabled="busy||dirty||state.loading||state.page+1>=state.totalPages" @click="load(state.page+1)">下一页</button></nav>
  </section>
</template>
<style scoped>
.day-applications{margin-bottom:28px;color:var(--page-ink,#263747);font-size:14px;line-height:1.6}.day-applications>header,.day-title,.day-actions,nav{display:flex;gap:12px;align-items:center;justify-content:space-between;flex-wrap:wrap}h2{font-size:20px;margin:0}header p,p{margin:8px 0}article{padding:20px 0;border-bottom:1px solid var(--page-line,#d9e2ed)}.day-title strong{font-size:18px}.day-title>span{font-size:12px;padding:3px 10px;border-radius:8px;background:var(--page-warning-soft);color:var(--page-warning)}.day-title>[data-status=APPROVED]{background:var(--page-success-soft);color:var(--page-success)}.day-title>[data-status=REJECTED]{background:var(--page-danger-soft);color:var(--page-danger)}.day-muted{color:var(--page-muted,#667586);font-size:13px}.day-range{font-variant-numeric:tabular-nums}.day-range b{margin-left:8px;color:var(--page-accent)}.day-reason{white-space:pre-wrap;overflow-wrap:anywhere}label{display:grid;gap:6px;font-size:13px}textarea{resize:vertical;width:100%;box-sizing:border-box;min-height:72px;padding:12px;border:1px solid var(--page-control-line);border-radius:12px;background:var(--page-raised);color:inherit;font:inherit;font-size:16px}.day-actions{justify-content:flex-end;margin-top:12px}button{min-height:44px;padding:9px 16px;border-radius:12px;border:1px solid var(--page-line,#ccd8e3);background:var(--page-raised);font:inherit;color:inherit;cursor:pointer}.day-primary{background:linear-gradient(165deg,var(--page-accent),var(--page-deep));color:var(--page-on-accent);border-color:var(--page-deep);box-shadow:var(--page-shadow-action)}
nav button[aria-pressed=true]{background:var(--page-soft);color:var(--page-deep);border-color:var(--page-accent);box-shadow:var(--page-shadow-inset)}button:disabled{opacity:.5;cursor:default}button:focus-visible,textarea:focus-visible{outline:2px solid var(--page-accent);outline-offset:3px}nav{justify-content:flex-start;margin:14px 0}.day-error{color:#a33344}.day-success{color:var(--page-success)}button{transition:transform 150ms ease,box-shadow 180ms ease}button:active:not(:disabled){transform:scale(.98)}@media(prefers-reduced-motion:reduce){button{transition:none}}
</style>
