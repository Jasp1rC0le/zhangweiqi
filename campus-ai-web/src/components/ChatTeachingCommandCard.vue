<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import ChatRollCall from './ChatRollCall.vue'
import ChatAcademicActions from './ChatAcademicActions.vue'
import ChatClassCheckIn from './ChatClassCheckIn.vue'
import TeachingRequestsPanel from './TeachingRequestsPanel.vue'
import AttendanceRegisterPanel from './AttendanceRegisterPanel.vue'
import { readTeachingAccess } from '@/api/teaching'
import { TEACHING_VIEWS } from '@/utils/teaching'

const props=defineProps({owner:{type:String,required:true},intent:{type:Object,required:true},admin:Boolean,disabled:Boolean})
const emit=defineEmits(['lock','result'])
const exportView=ref(''),views=ref([]),loading=ref(false),error=ref('')
const requestBusy=ref(false),requestDirty=ref(false)
const controller=new AbortController()
const kind=computed(()=>props.intent.workflow)
const labels={...TEACHING_VIEWS,ADMIN:'本校管理范围'}
function requestLock(type,value) {
  if(type==='busy')requestBusy.value=value
  else requestDirty.value=value
  emit('lock',requestBusy.value||requestDirty.value)
}
async function loadExportAccess() {
  if(loading.value)return
  loading.value=true;error.value=''
  try {
    const {data}=await readTeachingAccess(controller.signal)
    if(controller.signal.aborted)return
    const allowed=data?.enabled&&Array.isArray(data.views)?data.views.filter(role=>Object.hasOwn(TEACHING_VIEWS,role)):[]
    views.value=props.admin&&data?.enabled?['ADMIN',...allowed]:allowed
    if(props.intent.view){
      if(!views.value.includes(props.intent.view))throw new Error('当前账号没有所请求的考勤范围。')
      exportView.value=props.intent.view
    }else if(views.value.length===1)exportView.value=views.value[0]
    else if(!views.value.length)throw new Error('关联学籍或核验教学身份后，就可以导出授权记录。')
  } catch(failure) {
    if(!controller.signal.aborted)error.value=failure.response?.data?.message||failure.message||'暂时没读到导出权限。'
  } finally {if(!controller.signal.aborted)loading.value=false}
}
onMounted(()=>{if(kind.value==='ATTENDANCE_EXPORT'&&!props.intent.clarification)void loadExportAccess()})
onBeforeUnmount(()=>{controller.abort();emit('lock',false)})
</script>

<template>
  <p v-if="intent.clarification" role="alert">{{ intent.clarification }}</p>
  <ChatRollCall v-else-if="kind==='ROLL_CALL_INLINE'" :owner="owner" :intent="intent" :disabled="disabled" @lock="emit('lock',$event)" @result="emit('result',$event)" />
  <ChatAcademicActions v-else-if="kind==='ACADEMIC_VERIFY'||kind==='ACADEMIC_SYNC'" :owner="owner" :disabled="disabled" @lock="emit('lock',$event)" @result="emit('result',$event)" />
  <ChatClassCheckIn v-else-if="kind==='CLASS_CHECK_IN'" :action="intent.action" :method="intent.method"
    :focus="intent.focus" :lesson-id="intent.lessonId" :course-name="intent.courseName" :personal-receipt="intent.personalReceipt" :disabled="disabled"
    @result="(text, lessonId, personalContext) => emit('result', text, lessonId, personalContext)" />
  <TeachingRequestsPanel v-else-if="kind==='LEAVE_MANAGE'" :owner="owner" :view="intent.view" :preset="intent" :disabled="disabled"
    @busy="requestLock('busy',$event)" @dirty="requestLock('dirty',$event)" @updated="emit('result',$event)" />
  <section v-else-if="kind==='ATTENDANCE_EXPORT'" class="chat-export" aria-label="在对话中导出考勤 Excel">
    <h3>导出考勤 Excel</h3>
    <p v-if="loading" role="status">正在核对导出权限…</p>
    <p v-else-if="error" role="alert">{{ error }} <RouterLink to="/zhongde-attendance">查看考勤权限</RouterLink></p>
    <template v-else>
      <label v-if="views.length>1&&!intent.view">导出范围<SelectField v-model="exportView" :disabled="disabled">
        <option value="" disabled>选择一个授权范围</option>
        <option v-for="role in views" :key="role" :value="role">{{ labels[role] }}</option>
      </SelectField></label>
      <AttendanceRegisterPanel v-if="exportView" :key="exportView" :owner="owner" :view="exportView" :preset="intent" :disabled="disabled" />
    </template>
  </section>
</template>

<style scoped>
.chat-export{min-width:0;color:var(--assistant-ink,#263a35)}
h3{margin:0 0 9px;font-size:18px}p{margin:7px 0}
label{display:grid;gap:5px;max-width:280px;font-size:14px;margin-bottom:10px}
</style>
