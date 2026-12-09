<script setup>
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import http, { userSessionGeneration } from '@/api/http'
import { readTeachingAccess } from '@/api/teaching'
import { useCourseScheduleStore } from '@/stores/courseSchedule'
import { academicAttendanceAccessReport, academicAttendanceReport } from '@/utils/schoolAcademicAttendance'
import { validatedAcademicResult, academicStatusResult, academicProgress, academicLandingDate } from '@/utils/schoolAcademicSync'

const props=defineProps({scope:{type:String,required:true},revision:{type:Number,default:0},disabled:Boolean})
const emit=defineEmits(['busy','pending','imported','refresh'])
const store=useCourseScheduleStore(),form=reactive({username:'',password:''}),busy=ref(false),error=ref(''),unknown=ref(false),showPassword=ref(false)
const pending=computed(()=>Boolean(form.username||form.password)),identity=computed(()=>`${props.scope}:${userSessionGeneration.value}`)
const requestId=ref(''),progress=ref(''),checking=ref(false)
let controller,generation=0,disposed=false,timer,polls=0
function stopProgress(){clearInterval(timer);timer=undefined}
function reset(){generation++;controller?.abort();controller=null;stopProgress();requestId.value='';progress.value='';checking.value=false;form.username='';form.password='';error.value='';unknown.value=false;busy.value=false;showPassword.value=false;emit('busy',false)}
watch(identity,reset,{flush:'sync'})
watch(pending,value=>emit('pending',value),{immediate:true})
function finish(data,owner,recoveredAttendance){
 const result=validatedAcademicResult(data)
 const attendance=recoveredAttendance??academicAttendanceReport(result.attendance,result.occurrences)
 stopProgress();unknown.value=false;error.value='';requestId.value='';form.username='';busy.value=false;emit('busy',false)
 emit('imported',{...result,attendance,owner,message:`已同步 ${result.occurrences} 节课`,date:academicLandingDate(result)})
}
async function checkResult(recover=true){
 if(checking.value||!requestId.value||!props.scope)return
 const id=requestId.value,scope=identity.value,owner=props.scope,run=generation
 const current=()=>!disposed&&run===generation&&scope===identity.value&&id===requestId.value
 checking.value=true
 try{
  const {data}=await http.get(`/api/timetable/courses/academic/requests/${id}`,{timeout:15000})
  if(!current())return
  const result=academicStatusResult(data,id);progress.value=academicProgress(data)
  if(!recover)return
  if(result){
   // Use the saved reason only if the account still has no student attendance access.
   const access=await readTeachingAccess(AbortSignal.timeout(4000)).catch(()=>null)
   if(current())finish(result,owner,academicAttendanceAccessReport(access?.data,data.receipt?.attendanceIssue))
   return
  }
  if(data.state==='FAILED'||data.state==='NOT_SAVED'){stopProgress();unknown.value=false;error.value=data.message||'本次未保存，请重新连接';return}
  if(data.state==='SUPERSEDED'){stopProgress();unknown.value=false;error.value='同步已保存，课表后来有更新；请返回课表查看';await store.load(true);return}
  error.value=data.state==='UNCERTAIN'?'保存结果暂未确认，请稍后核对':'仍在同步，正在核对进度'
 }catch(failure){if(!disposed&&run===generation&&scope===identity.value&&recover)error.value=failure.response?.data?.message||'暂时无法核对保存结果，请稍后重试'}
 finally{if(!disposed&&run===generation&&scope===identity.value)checking.value=false}
}
function startProgress(){stopProgress();polls=0;timer=setInterval(()=>{if(++polls>70){stopProgress();return}if(busy.value||unknown.value)void checkResult(unknown.value)},1500)}
async function sync(){
 if(busy.value||props.disabled||!props.scope||!store.loaded||store.error||unknown.value)return
 if(!form.username.trim()||!form.password){error.value='输入教务账号和密码';return}
 const owner=props.scope,scope=identity.value,run=++generation
 controller=new AbortController();const signal=controller.signal
 const current=()=>!disposed&&!signal.aborted&&run===generation&&scope===identity.value
 busy.value=true;emit('busy',true);error.value=''
 requestId.value=crypto.randomUUID();progress.value='连接教务';startProgress()
 const password=form.password;form.password='';showPassword.value=false
 try{
  const {data}=await http.post('/api/timetable/courses/academic/sync',{username:form.username.trim(),password,revision:props.revision,requestId:requestId.value,noticeVersion:'2026-11-04'},{signal,timeout:100000})
  if(!current())return
  finish(data,owner)
 }catch(failure){if(!current())return;const status=failure.response?.status;unknown.value=!status||status>=500;error.value=typeof failure.response?.data?.message==='string'?failure.response.data.message:unknown.value?'正在核对同步结果':'教务暂未连接，请稍后重试';if(unknown.value)await checkResult(true);else stopProgress()}
 finally{if(current()){busy.value=false;emit('busy',false);if(!unknown.value)stopProgress()}}
}
function enter(event){if(event.target.tagName==='INPUT'&&event.key==='Enter'){event.preventDefault();event.stopPropagation();void sync()}}
onBeforeUnmount(()=>{disposed=true;reset();emit('pending',false)})
</script>
<template>
 <section class="academic-connect" :aria-busy="busy" @keydown="enter">
  <header><h2>同步本学期课表</h2></header>
  <div class="academic-fields"><label>教务账号<input v-model="form.username" type="text" autocomplete="off" autocapitalize="none" :spellcheck="false" maxlength="100" placeholder="学号" :disabled="busy||disabled" /></label><label>教务密码<span class="academic-password"><input v-model="form.password" :type="showPassword?'text':'password'" autocomplete="off" maxlength="128" :disabled="busy||disabled" placeholder="教务系统密码" /><button type="button" :disabled="busy" :aria-label="showPassword?'隐藏密码':'显示密码'" :aria-pressed="showPassword" @click="showPassword=!showPassword"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M2 12s3-7 10-7 10 7 10 7-3 7-10 7S2 12 2 12Z"/><circle cx="12" cy="12" r="3"/><path v-if="showPassword" d="m4 4 16 16"/></svg></button></span></label></div>
  <p class="academic-privacy">一次同步将联动更新本学期课表、考试安排、历年成绩与全校空教室，匹配有效学籍后自动开通考勤，全站无需重复登录；密码仅用于本次连接。 <RouterLink to="/privacy#school-academic" target="_blank" rel="noopener">隐私说明</RouterLink></p>
  <div class="academic-actions"><button type="button" class="work-button primary" :disabled="busy||disabled||unknown||checking||!form.username.trim()||!form.password" @click="sync">{{busy?'正在同步…':'连接并同步'}}</button><button v-if="unknown" type="button" class="work-button" :disabled="checking" @click="checkResult(true)">{{checking?'核对中…':'核对同步结果'}}</button></div>
  <p v-if="busy||unknown" class="academic-privacy">{{progress}}</p>
  <progress v-if="busy" class="academic-progress" aria-label="正在同步教务课表"></progress>
  <p v-if="error" class="academic-error" role="alert">{{error}}</p>
 </section>
</template>
<style scoped>
.academic-connect{min-width:0;padding:24px;border:1px solid #fff9;border-radius:22px;background:var(--surface-sheen-paper),var(--cinema-paper-raised,#f2ece3);box-shadow:var(--shadow-surface);margin-block:14px}.academic-connect header{display:flex;align-items:center;justify-content:space-between;gap:18px;margin-bottom:22px}.academic-connect h2{font-size:22px;font-weight:600;letter-spacing:-.025em;margin:4px 0 0;color:var(--cinema-ink,#263645)}.academic-fields{display:grid;grid-template-columns:1fr 1fr;gap:16px}.academic-fields label{display:grid;gap:8px;min-width:0;font-size:14px}.academic-fields input{box-sizing:border-box;width:100%;min-width:0;min-height:48px;border:1px solid var(--control-line,#a59c8f);border-radius:14px;padding:11px 13px;background:var(--control-face,#f5f1eb);box-shadow:var(--control-shadow);color:var(--control-ink,#263645);font:inherit;font-size:16px}.academic-password{position:relative;display:flex;min-width:0}.academic-password input{padding-right:48px}.academic-password button{position:absolute;right:2px;top:2px;width:44px;height:44px;display:grid;place-items:center;padding:11px;border:0;border-radius:12px;background:transparent;color:var(--control-muted,#58616a);cursor:pointer}.academic-password svg{width:21px;height:21px;fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round}.academic-privacy{font-size:12px;line-height:1.6;color:var(--cinema-muted,#58616a);margin:14px 0 18px}.academic-privacy a{display:inline-flex;align-items:center;min-height:44px;color:var(--cinema-accent,#795438);margin-left:6px}.academic-actions{display:flex;gap:8px;flex-wrap:wrap}.academic-actions button{min-height:48px}.academic-error{font-size:14px;line-height:1.6;color:var(--cinema-danger,#9b3543);margin:12px 0 0;overflow-wrap:anywhere}.academic-progress{display:block;width:100%;height:6px;accent-color:var(--cinema-accent,#795438);margin-top:12px}.academic-connect :focus-visible{outline:2px solid var(--control-accent,#795438);outline-offset:3px}.academic-connect button:disabled{opacity:.5;cursor:default}@media(max-width:600px){.academic-connect{padding:20px 16px}.academic-fields{grid-template-columns:1fr;gap:16px}.academic-actions>button:first-child{flex:1}.academic-connect header{margin-bottom:18px}}
</style>
