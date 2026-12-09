<script setup>
import { OFFLINE_LEAVE_LABELS } from '@/utils/teaching'
import {computed,nextTick,onBeforeUnmount,onMounted,ref,useId,watch} from 'vue'
import DateField from '@/components/DateField.vue'
import StudentCourseAbsenceDetails from '@/components/StudentCourseAbsenceDetails.vue'
import StudentAbsenceReminder from '@/components/StudentAbsenceReminder.vue'
import http from '@/api/http'
import { readTeachingRegisterOptions, readTeachingRegisterPage, readTeachingRegisterWarnings } from '@/api/teaching'
import {chinaDate,addDays} from '@/utils/timetable'
import {teachingDate,teachingClock,ATTENDANCE_STATUSES} from '@/utils/teaching'
import {LEAVE_TYPES,leaveTypeLabel} from '@/utils/leaveTypes'
import {resolveAttendanceExportPreset} from '@/utils/chatTeachingCommands'
import {validPickerDate} from '@/utils/datePicker'
import {createLatestRequest} from '@/utils/latestRequest'
import {absenceWarningAnchor,validatedAbsenceWarnings} from '@/utils/absenceThresholds'
import {focusWorkflowElement} from '@/utils/teachingWorkflows'
const props=defineProps({owner:{type:String,required:true},view:{type:String,required:true},disabled:Boolean,refresh:Number,cornerOnly:Boolean,preset:Object,initialFilter:Object,studentSemester:Boolean,expanded:Boolean,
 focusWarning:Boolean,warningActive:{type:Boolean,default:true}})
const emit=defineEmits(['lesson','absence'])
const open=ref(false),busy=ref(false),exporting=ref(false),error=ref(''),notice=ref(''),catalog=ref(null),data=ref(null),applied=ref(null),lessons=ref([]),selecting=ref(false)
const period=ref('DATES'),semester=ref(''),from=ref(addDays(chinaDate(),-6)),to=ref(chinaDate()),courseId=ref(''),classId=ref(''),status=ref('ALL'),leaveType=ref('ALL'),search=ref(''),selected=ref([]),includeFuture=ref(false)
const showFilters=ref(false), missing=ref([]), warnings=ref(null), warningError=ref(false), warningBusy=ref(false)
const recordsHeading=ref(null), warningPanel=ref(null)
const expandedWarnings=ref(new Set())
const warningRefresh=ref(0)
const warningNeedsForegroundRead=ref(true)
let warningVisibilityRevision=0
const datesOpen=ref(false),filterId=useId()
const selectionCount=computed(()=>[courseId.value,classId.value,leaveType.value!=='ALL',search.value.trim(),selected.value.length,includeFuture.value].filter(Boolean).length)
const periodLabel=computed(()=>applied.value?.semester||`${data.value?.filter.from||from.value} — ${data.value?.filter.to||to.value}`)
const latestThreshold=computed(()=>warnings.value?.reachedThresholds.at(-1))
const warningCoverage = computed(() => {
  const warning = warnings.value
  return [
    warning?.unmarkedLessons ? `${warning.unmarkedLessons} 次已开课待点名` : '',
    warning?.unknownAbsentLessons ? `${warning.unknownAbsentLessons} 次旷课的课时待核对` : '',
  ].filter(Boolean).join(' · ')
})
let controller,epoch=0,disposed=false,pendingRefresh=false
const courseOptions=computed(()=>catalog.value?.courses.filter(c=>period.value!=='SEMESTER'||c.semester===semester.value)||[])
const changed=computed(()=>applied.value&&JSON.stringify(filter())!==JSON.stringify(applied.value))
const summary=computed(()=>data.value?.summary)
const loadingLabel = computed(() => {
  if (props.preset) return '正在读取可导出的记录…'
  if (props.studentSemester && status.value !== 'ALL') return `正在读取${ATTENDANCE_STATUSES[status.value]}记录…`
  return '正在读取考勤…'
})
const rangeLabel=computed(()=>[
  data.value?.scope,
  catalog.value?.courses.find(course=>course.id===applied.value?.courseId)?.name,
  catalog.value?.classes.find(item=>item.id===applied.value?.classId)?.name,
].filter(Boolean).join(' · '))
function filter(){return{view:props.view,from:period.value==='DATES'?from.value:null,to:period.value==='DATES'?to.value:null,semester:period.value==='SEMESTER'?semester.value:'',classId:classId.value,courseId:courseId.value,lessonIds:[...selected.value],status:status.value,leaveType:leaveType.value,search:search.value.trim(),includeFuture:includeFuture.value}}
function clearSelection(){selected.value=[];lessons.value=[];selecting.value=false}
const warningReader = createLatestRequest({
  load: async (term, visibilityRevision, { signal }) => {
    const { data: value } = await readTeachingRegisterWarnings(term, signal, visibilityRevision)
    return validatedAbsenceWarnings(value, term)
  },
  onStart: () => { warningBusy.value = true },
  onSuccess: value => {
    const courseIds = new Set(value.courses.map(course => course.courseId))
    for (const id of expandedWarnings.value) if (!courseIds.has(id)) expandedWarnings.value.delete(id)
    warnings.value = value
    warningError.value = false
    warningNeedsForegroundRead.value = globalThis.document?.visibilityState === 'hidden'
    warningRefresh.value++
  },
  onError: () => { warnings.value = null; warningError.value = true; expandedWarnings.value.clear() },
  onFinish: () => { warningBusy.value = false },
})
function toggleWarningDetails(courseId,event) {
  if (event.currentTarget.open) expandedWarnings.value.add(courseId)
  else expandedWarnings.value.delete(courseId)
}
function loadWarnings() {
  if (props.studentSemester && open.value && semester.value && !props.disabled) return warningReader.run(semester.value, warningVisibilityRevision)
}
function invalidateWarningOnVisibilityChange() {
  if (document.visibilityState !== 'visible') warningNeedsForegroundRead.value = true
  if (warningNeedsForegroundRead.value) {
    // The next foreground read must not join a request from before the tab was hidden.
    warningVisibilityRevision++
    warningReader.cancel()
  }
}
async function focusWarningDetails() {
  await nextTick()
  warningPanel.value?.focus()
}
let focusedWarning = false
watch([() => props.focusWarning, () => props.owner, warningPanel], ([requested, owner, panel], previous) => {
  if (!requested || owner !== previous[1]) focusedWarning = false
  if (requested && props.warningActive && panel && !focusedWarning) {
    focusedWarning = focusWorkflowElement(panel, () => props.focusWarning && props.warningActive
      && props.owner === owner && warningPanel.value === panel)
  }
}, { flush: 'post' })
async function retryWarnings(event) {
  if (warningBusy.value || props.disabled) return
  const focused = event.currentTarget.matches(':focus-visible')
  const term = semester.value, owner = props.owner
  await loadWarnings()
  if (!focused || owner !== props.owner || term !== semester.value || !warnings.value) return
  await nextTick()
  if (document.activeElement === document.body) warningPanel.value?.focus({ preventScroll: true })
}
function applyInitialFilter(target,options){
 if(!target||!options)return false
 const allowed=new Set(['ALL','ON_TIME','LATE','EARLY_LEAVE','ABSENT','EXCUSED','UNKNOWN'])
 status.value=allowed.has(target.status)?target.status:'ALL'
 leaveType.value='ALL';courseId.value='';search.value='';includeFuture.value=false;clearSelection()
 if(target.semester){
  const matched=target.semester==='CURRENT'?options.currentSemester:options.semesters.find(term=>term.name===target.semester)?.name
  if(matched){period.value='SEMESTER';semester.value=matched}
 }else if(validPickerDate(target.from)&&validPickerDate(target.to)&&target.from<=target.to){
  period.value='DATES';from.value=target.from;to.value=target.to
 }
 classId.value=target.classId&&options.classes.some(item=>item.id===target.classId)?target.classId:''
 return true
}
async function initialize(){
 if(!open.value||props.disabled)return
 controller?.abort();controller=new AbortController();const n=++epoch;busy.value=true;error.value=''
 try{
  const {data:options}=await readTeachingRegisterOptions(props.view,controller.signal)
  if(n!==epoch||disposed)return
  catalog.value=options;semester.value=options.currentSemester||options.semesters[0]?.name||''
  if(!props.preset){
   period.value=semester.value?'SEMESTER':'DATES'
   if(classId.value&&!options.classes.some(item=>item.id===classId.value))classId.value=''
   if(props.initialFilter)applyInitialFilter(props.initialFilter,options)
  }
  if(props.preset){
   const preset=resolveAttendanceExportPreset(props.preset,options)
   period.value=props.preset.semester?'SEMESTER':'DATES';includeFuture.value=period.value==='SEMESTER'
   from.value=props.preset.from;to.value=props.preset.to
   if(props.preset.semester)semester.value=preset.semester
   courseId.value=preset.courseId;classId.value=preset.classId;missing.value=preset.missing
   showFilters.value=!!missing.value.length
  }
  busy.value=false
  if(props.disabled){pendingRefresh=true;return}
  if(!missing.value.length&&(!props.studentSemester||semester.value)){
   void loadWarnings()
   await load()
  }
 }catch(e){if(n===epoch){error.value=e.response?.data?.message||'可用范围读取失败，请重试';busy.value=false}}
}
async function load(page=0,background=false){
 if(busy.value||exporting.value||props.disabled||!open.value||missing.value.length||props.studentSemester&&!semester.value)return
 if(period.value==='DATES'&&(!validPickerDate(from.value)||!validPickerDate(to.value)||from.value>to.value)){error.value='请选择有效的起止日期，结束日期不能早于开始日期。';datesOpen.value=true;return}
 controller?.abort();controller=new AbortController()
 const n=++epoch,query=filter(),{signal}=controller
 if(!background){busy.value=true;error.value='';notice.value=''}
 try{
  const readPage = number => readTeachingRegisterPage({filter:query,page:number},signal)
  let response
  try{response=await readPage(page)}
  catch(failure){
   if(page===0||failure.response?.status!==400||signal.aborted)throw failure
   response=await readPage(0)
  }
  if(n!==epoch||disposed)return
  const received=response.data
  if(!Array.isArray(received?.items)||!received?.summary||!Number.isSafeInteger(received.total))throw new Error('记录响应不完整')
  data.value=received;applied.value=query;error.value=''
 }catch(e){
  if(n===epoch){
   if([401,403,404,409].includes(e.response?.status)){
    data.value=null
    if([401,403].includes(e.response?.status)){warningReader.cancel();warnings.value=null;warningError.value=false}
   }
   error.value=e.response?.data?.message||e.message||'记录读取失败'
  }
 }finally{if(n===epoch)busy.value=false}
}
async function applyFilters(){
 if(missing.value.some(field=>field==='课程'?!courseId.value:field==='班级'?!classId.value:period.value==='SEMESTER'&&!semester.value))return
 missing.value=[];clearSelection();await load()
 if(!error.value){showFilters.value=false;datesOpen.value=false}
}
async function chooseStatus(value) {
  if (props.studentSemester && value !== status.value) {
    data.value = null
    applied.value = null
  }
  status.value = value
  if (!missing.value.length) await load()
}
async function choosePeriod(value){period.value=value;includeFuture.value=false;courseId.value='';clearSelection();if(value==='DATES'){datesOpen.value=true;return}if(!missing.value.length)await load()}
async function recentRecords(){from.value=addDays(chinaDate(),-6);to.value=chinaDate();period.value='DATES';includeFuture.value=false;clearSelection();await load();if(!error.value)datesOpen.value=false}
async function resetFilters(){courseId.value='';classId.value='';status.value='ALL';leaveType.value='ALL';search.value='';includeFuture.value=false;clearSelection();await load();if(!error.value)showFilters.value=false}
function chooseStudentSemester(value){
 if(value===semester.value)return
 semester.value=value;courseId.value='';clearSelection()
 data.value=null;applied.value=null;warnings.value=null;warningError.value=false;expandedWarnings.value.clear()
 void loadWarnings()
 void load()
}
function recordStatus(row){
 if(!row.started)return '未开课'
 if(row.status!=='ABSENT')return ATTENDANCE_STATUSES[row.status]
 return row.absenceHours==null?'旷课 · 课时待核对':`旷课 ${row.absenceHours} 课时`
}
async function chooseLessons(){if(busy.value||props.disabled||missing.value.length)return;selecting.value=!selecting.value;if(!selecting.value)return;controller?.abort();controller=new AbortController();const n=++epoch;busy.value=true;error.value='';try{const r=await http.post('/api/teaching/register/lessons',{...filter(),lessonIds:[],status:'ALL',leaveType:'ALL',search:''},{signal:controller.signal});if(n===epoch)lessons.value=r.data}catch(e){if(n===epoch)error.value=e.response?.data?.message||'课次读取失败'}finally{if(n===epoch)busy.value=false}}
async function download(){if(busy.value||exporting.value||changed.value||!applied.value||props.disabled)return;exporting.value=true;error.value='';notice.value='';controller?.abort();controller=new AbortController();const n=++epoch;try{const r=await http.post('/api/teaching/register/export',applied.value,{responseType:'blob',signal:controller.signal,timeout:90000});if(n!==epoch||disposed)return;if(!(r.data instanceof Blob)||r.data.size===0||!r.headers['content-type']?.includes('spreadsheetml'))throw new Error('导出文件不完整');const url=URL.createObjectURL(r.data),link=document.createElement('a');link.href=url;link.download=`考勤点名册_${data.value.filter.from}_${data.value.filter.to}.xlsx`;link.click();setTimeout(()=>URL.revokeObjectURL(url),1000);notice.value='点名册已交给浏览器下载'}catch(e){if(n===epoch){let body=e.response?.data;if(body instanceof Blob){try{body=JSON.parse(await body.text())}catch{body=null}}error.value=body?.message||e.message||'导出未完成，请重试'}}finally{if(n===epoch)exporting.value=false}}
function toggle(){open.value=!open.value;if(open.value&&!catalog.value)initialize();else if(!open.value){epoch++;controller?.abort();warningReader.cancel();expandedWarnings.value.clear();busy.value=false;exporting.value=false}}
watch(()=>[props.owner,props.view],()=>{
 warningReader.cancel()
 warningNeedsForegroundRead.value=true
 expandedWarnings.value.clear()
 epoch++;controller?.abort();busy.value=false;exporting.value=false;catalog.value=null;data.value=null;warnings.value=null;warningError.value=false;applied.value=null;open.value=false
 status.value='ALL';leaveType.value='ALL';classId.value='';courseId.value='';search.value='';semester.value='';period.value='DATES';includeFuture.value=false;missing.value=[];showFilters.value=false;clearSelection()
 datesOpen.value=false
 if((props.preset||props.studentSemester||props.expanded)&&props.owner)toggle()
},{flush:'sync'})
function refreshRecords(background=false){
 if(!open.value||changed.value)return
 if(busy.value||props.disabled||exporting.value){if(!background)pendingRefresh=true;return}
 if(!catalog.value)return initialize()
 return Promise.all([loadWarnings(),load(data.value?.page||0,background)])
}
watch(()=>props.refresh,()=>refreshRecords())
watch(()=>[busy.value,exporting.value,props.disabled],()=>{
 if(!busy.value&&!exporting.value&&!props.disabled&&pendingRefresh){pendingRefresh=false;refreshRecords()}
})
watch(()=>props.disabled,disabled=>{if(!disabled&&open.value&&!catalog.value&&!busy.value)void initialize()})
watch(()=>[props.expanded,props.disabled,props.owner],()=>{
 if(!props.expanded||props.disabled||!props.owner||busy.value)return
 open.value=true
 if(!catalog.value)void initialize()
},{flush:'post'})
watch(()=>props.initialFilter,next=>{
 if(!next||props.preset||props.disabled||!open.value)return
 if(catalog.value){applyInitialFilter(next,catalog.value);void load()}
})
function showAbsences(initialClass){
 if(busy.value||exporting.value||props.disabled)return
 status.value='ABSENT';search.value='';courseId.value='';leaveType.value='ALL';includeFuture.value=false;clearSelection()
 classId.value=initialClass&&(!catalog.value||catalog.value.classes.some(item=>item.id===initialClass))?initialClass:''
 if(catalog.value){
  semester.value=catalog.value.currentSemester||catalog.value.semesters[0]?.name||''
  period.value=semester.value?'SEMESTER':'DATES'
  open.value=true;void load()
 }else if(!open.value)toggle()
 else void initialize()
}
defineExpose({
  show(){if(!open.value)toggle()},
  showAbsences,
  refreshInBackground:()=>refreshRecords(true),
  focusHeading:()=>recordsHeading.value?.focus(),
})
onMounted(()=>{
 if(props.studentSemester)globalThis.document?.addEventListener('visibilitychange',invalidateWarningOnVisibilityChange)
 if((props.preset||props.studentSemester||props.expanded)&&!open.value)toggle()
})
onBeforeUnmount(()=>{
 disposed=true;epoch++;controller?.abort();warningReader.dispose()
 globalThis.document?.removeEventListener('visibilitychange',invalidateWarningOnVisibilityChange)
})
</script>
<template>
 <section v-show="!cornerOnly || open" :id="preset?undefined:'attendance-register'" class="attendance-register" :class="{'chat-register':preset,'personal-register':studentSemester}" :aria-label="studentSemester?'我的学期考勤':'考勤记录与导出'">
  <StudentAbsenceReminder v-if="studentSemester" :owner="owner" :warning="warnings"
    :enabled="open && warningActive && !warningNeedsForegroundRead && !disabled && !busy && !exporting && !showFilters && !!catalog?.currentSemester && warnings?.semester === catalog.currentSemester"
    :checking="warningBusy" @details="focusWarningDetails" />
  <header v-if="studentSemester" class="register-heading">
    <h2 ref="recordsHeading" tabindex="-1">学期记录</h2>
    <SelectField v-if="catalog?.semesters.length" :value="semester" aria-label="考勤学期" :disabled="busy||disabled" @update:model-value="chooseStudentSemester"><option v-for="term in catalog.semesters" :key="term.name" :value="term.name">{{term.name}}</option></SelectField>
  </header>
  <header v-else-if="expanded" class="register-heading register-compact-heading"><h2>记录明细</h2></header>
  <button v-else-if="!preset" type="button" class="register-heading" :aria-expanded="open" :disabled="disabled" @click="toggle"><span><strong>记录与导出</strong><small>按状态查找 · 课次 / 学期汇总</small></span><svg viewBox="0 0 24 24" aria-hidden="true" :class="{opened:open}"><path d="m6 9 6 6 6-6"/></svg></button>
  <div v-if="open" class="register-content" :aria-busy="busy||exporting">
   
   <button v-if="preset&&catalog" type="button" :aria-expanded="showFilters" :disabled="busy||exporting||!!missing.length" @click="showFilters=!showFilters">{{showFilters?'收起筛选':'调整范围'}}</button>
   <p v-if="busy&&!data" :role="studentSemester?undefined:'status'" :class="{'register-hint':studentSemester}">{{loadingLabel}}</p>
   <p v-if="missing.length" class="register-hint">请从授权范围里确认{{missing.join('、')}}。</p>
   <p v-if="studentSemester&&catalog&&!semester&&!busy" class="register-hint">你的名单下还没有发布的考勤课程。</p>
   <div v-if="warningError" class="absence-warning-retry">
     <p class="register-error" role="status">旷课提醒暂时无法读取。</p>
     <button type="button" :aria-disabled="warningBusy||disabled" @click="retryWarnings">{{warningBusy?'正在重试…':'重试旷课提醒'}}</button>
   </div>
   <p v-else-if="warningBusy&&!warnings&&data" class="register-hint">正在核对旷课课时…</p>
   <section v-if="warnings" :id="absenceWarningAnchor" ref="warningPanel" tabindex="-1" class="absence-warning" :data-raised="!!latestThreshold||warnings.courses.some(course=>course.exceededDenominator)" aria-label="学期旷课提醒">
     <div role="status" aria-atomic="true">
       <div class="absence-overview">
         <div><span>{{ warningNeedsForegroundRead ? '上次核对旷课' : '学期已登记旷课' }}</span><p><strong>{{warnings.missedHours}}</strong> 课时</p></div>
         <div class="absence-threshold">
           <strong v-if="latestThreshold">已达 {{latestThreshold}} 课时提醒</strong>
           <span v-if="warnings.nextThreshold">下个提醒 {{warnings.nextThreshold}} 课时</span>
         </div>
       </div>
       <p v-if="warningCoverage" class="register-hint">{{warningCoverage}}</p>
     </div>
     <ul v-if="warnings.courses.length" class="absence-courses">
       <li v-for="course in warnings.courses" :key="course.courseId">
         <details :open="expandedWarnings.has(course.courseId)" @toggle="toggleWarningDetails(course.courseId,$event)">
           <summary class="absence-course-summary">
             <span class="absence-course-line">
               <strong>{{course.course}}</strong>
               <span v-if="course.missedHours===0 && course.unknownAbsentLessons">{{course.unknownAbsentLessons}} 次 · 课时待核对</span>
               <span v-else>{{course.scheduledHours==null?`${course.missedHours} 课时 · 总课时待核对`:`${course.missedHours} / ${course.scheduledHours} 课时`}}</span>
               <b v-if="course.exceededDenominator">超过 1/{{course.exceededDenominator}}</b>
             </span>
           </summary>
           <StudentCourseAbsenceDetails v-if="expandedWarnings.has(course.courseId)"
             :key="semester+'|'+course.courseId" :semester="semester" :course="course"
             :disabled="disabled" :refresh="warningRefresh" />
         </details>
       </li>
     </ul>
   </section>
   <nav v-if="studentSemester&&semester" class="register-tabs" aria-label="考勤状态"><button v-for="[value,label] in [['ALL','全部'],['ABSENT','旷课'],['EXCUSED','请假'],['ON_TIME','按时'],['LATE','迟到'],['EARLY_LEAVE','早退'],['UNKNOWN','待点名']]" :key="value" type="button" :data-status="value" :aria-pressed="status===value" :disabled="busy||disabled" @click="chooseStatus(value)">{{label}}</button></nav>
   <template v-if="!studentSemester&&(!preset||showFilters)">
   <nav class="register-tabs" aria-label="考勤状态"><button v-for="[value,label] in [['ALL','全部'],...Object.entries(ATTENDANCE_STATUSES)]" :key="value" type="button" :data-status="value" :aria-pressed="status===value" :disabled="busy||exporting||disabled" @click="chooseStatus(value)">{{label}}</button></nav>
   <div class="register-toolbar">
    <button type="button" class="register-range-button" :aria-expanded="datesOpen" :aria-controls="filterId+'-dates'" :disabled="busy||exporting||disabled" @click="datesOpen=!datesOpen"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 6h16v14H4zM8 3v6m8-6v6M4 11h16"/></svg><span>{{periodLabel}}</span><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m8 10 4 4 4-4"/></svg></button>
    <button type="button" :aria-expanded="showFilters" :aria-controls="filterId+'-more'" :disabled="busy||exporting||disabled" @click="showFilters=!showFilters">筛选<span v-if="selectionCount"> · {{selectionCount}}</span></button>
   </div>
   <form v-if="datesOpen" :id="filterId+'-dates'" class="register-date-panel" aria-label="记录时间范围" @submit.prevent="applyFilters">
    <nav class="register-period" aria-label="记录时间快捷选择"><button type="button" :aria-pressed="period==='SEMESTER'" :disabled="busy||exporting||disabled||!catalog?.semesters.length" @click="choosePeriod('SEMESTER')">整个学期</button><button type="button" :disabled="busy||exporting||disabled" @click="recentRecords">近七天</button><button type="button" :aria-pressed="period==='DATES'" :disabled="busy||exporting||disabled" @click="choosePeriod('DATES')">自选日期</button></nav>
    <div class="register-date-fields">
     <template v-if="period==='DATES'"><label>开始<DateField v-model="from" :disabled="busy||exporting||disabled" aria-label="考勤开始日期" required @change="clearSelection" /></label><label>结束<DateField v-model="to" :min="from" :disabled="busy||exporting||disabled" aria-label="考勤结束日期" required @change="clearSelection" /></label></template>
     <label v-else class="register-term">学期<SelectField v-model="semester" :disabled="busy||exporting||disabled" @change="courseId='';clearSelection()"><option v-for="term in catalog?.semesters" :key="term.name" :value="term.name">{{term.name}}</option></SelectField></label>
     <button type="submit" class="primary" :disabled="busy||exporting||disabled">应用</button>
    </div>
   </form>
   <form v-if="showFilters" :id="filterId+'-more'" class="register-filter-panel" aria-label="记录详细筛选" @submit.prevent="applyFilters">
    <div class="register-filters">
     <label>课程<SelectField v-model="courseId" :disabled="busy||exporting||disabled" @change="clearSelection"><option value="">全部授权课程</option><option v-for="course in courseOptions" :key="course.id" :value="course.id">{{course.name}} · {{course.teacher}} · {{course.className}}</option></SelectField></label>
     <label v-if="view!=='STUDENT'">班级<SelectField v-model="classId" :disabled="busy||exporting||disabled" @change="clearSelection"><option value="">全部授权班级</option><option v-for="item in catalog?.classes" :key="item.id" :value="item.id">{{item.name}}</option></SelectField></label>
     <label>请假分类<SelectField v-model="leaveType" :disabled="busy||exporting||disabled"><option value="ALL">全部类型</option><option v-for="[value,label] in Object.entries(LEAVE_TYPES)" :key="value" :value="value">{{label}}</option></SelectField></label>
     <label v-if="view!=='STUDENT'">学生<input v-model="search" maxlength="100" placeholder="姓名 / 学号" :disabled="busy||exporting||disabled"></label>
    </div>
    <div class="register-options"><label><input v-model="includeFuture" type="checkbox" :disabled="busy||exporting||disabled" @change="clearSelection">包含未开课安排</label><button type="button" :disabled="busy||exporting||disabled||!!missing.length" :aria-expanded="selecting" @click="chooseLessons">选择课次<span v-if="selected.length"> · {{selected.length}} 课次</span></button><button v-if="view==='TEACHER'" type="button" :disabled="busy||disabled" @click="emit('absence',$event)">超 1/3 名单</button></div>
    <div class="register-filter-actions"><button type="button" :disabled="busy||exporting||disabled" @click="resetFilters">重置筛选</button><button type="submit" class="primary" :disabled="busy||exporting||disabled">{{busy?'读取中…':'查询'}}</button></div>
   </form>
   <div v-if="selecting" class="register-lesson-picker"><p v-if="!lessons.length">此范围暂无课次</p><label v-for="item in lessons" :key="item.id"><input v-model="selected" type="checkbox" :value="item.id" :disabled="busy||exporting||selected.length>=250&&!selected.includes(item.id)"><span>{{teachingDate(item.startsAt)}} {{teachingClock(item.startsAt)}}<strong>{{item.course}}</strong><small>{{item.className}} · {{item.teacher}}</small></span></label><button v-if="lessons.length" type="button" class="primary" :disabled="busy||exporting" @click="selecting=false;load()">汇总所选 {{selected.length||'全部'}} 课次</button></div>
   </template>
   <p v-if="error" class="register-error" role="alert">{{error}} <button type="button" :disabled="busy||exporting||!!missing.length" @click="catalog?load():initialize()">重试</button></p>
   <p v-if="notice" class="register-notice" role="status">{{notice}}</p>
   <template v-if="data"><div class="register-result-heading"><div><strong>{{data.total}} 条记录</strong><small v-if="studentSemester||preset">{{data.filter.from}} — {{data.filter.to}}<span v-if="selected.length"> · 已选 {{selected.length}} 课次</span></small><small v-if="preset">{{rangeLabel}}</small></div><button type="button" class="register-export" :disabled="busy||exporting||changed||disabled" @click="download">{{exporting?'生成中…':'导出 Excel'}}</button></div>
   <p v-if="changed" class="register-hint">筛选尚未应用，请点“查询”或“应用”更新记录。</p>
   <template v-if="!preset">
   <dl v-if="summary&&!studentSemester&&status==='ALL'" class="register-summary"><div v-for="[key,label] in [['on_time','按时'],['absent','旷课'],['excused','请假'],['unmarked','未点名']]" :key="key"><dt>{{label}}</dt><dd>{{summary[key]}}</dd></div></dl>
   <ul v-if="studentSemester" class="personal-records">
     <li v-for="row in data.items" :key="row.lessonId">
       <button type="button" :disabled="busy||disabled" @click="emit('lesson',{lesson_id:row.lessonId})"><span><strong>{{row.course}}</strong><small>{{teachingDate(row.startsAt)}} {{teachingClock(row.startsAt)}}<template v-if="row.status==='EXCUSED'"> · {{ OFFLINE_LEAVE_LABELS[row.offlineLeaveState] || leaveTypeLabel(row.leaveType) }}</template></small></span><span class="register-status" :data-status="row.status">{{recordStatus(row)}}</span></button>
     </li>
     <li v-if="!data.total" class="register-hint">这个学期暂无符合条件的记录。</li>
   </ul>
   <div v-else class="register-table"><table><thead><tr><th>学生</th><th>课程 / 日期</th><th>状态</th><th>请假类型</th><th><span class="sr-only">操作</span></th></tr></thead><tbody><tr v-for="row in data.items" :key="row.lessonId+row.studentId"><td><strong>{{row.studentName}}</strong><small>{{row.studentNumber}} · {{row.className}}</small></td><td>{{row.course}}<small>{{teachingDate(row.startsAt)}} {{teachingClock(row.startsAt)}}</small></td><td><span class="register-status" :data-status="row.status">{{recordStatus(row)}}</span></td><td class="register-leave-type" :class="{empty:row.status!=='EXCUSED'}">{{ row.status==='EXCUSED' ? OFFLINE_LEAVE_LABELS[row.offlineLeaveState] || leaveTypeLabel(row.leaveType) : '—' }}</td><td><button type="button" :disabled="busy||exporting||disabled" @click="emit('lesson',{lesson_id:row.lessonId,studentNumber:row.studentNumber})">{{ row.offlineLeaveState && ['COUNSELOR','SECRETARY'].includes(view) ? '查看并复核' : '查看' }}</button></td></tr><tr v-if="!data.total"><td colspan="5">所选范围暂无记录</td></tr></tbody></table></div>
   <nav v-if="data.totalPages>1" class="register-pagination" aria-label="记录分页"><button type="button" :disabled="busy||exporting||changed||data.page===0" @click="load(data.page-1)">上一页</button><span>{{data.page+1}} / {{data.totalPages}}</span><button type="button" :disabled="busy||exporting||changed||data.page+1>=data.totalPages" @click="load(data.page+1)">下一页</button></nav>
   <p v-if="!studentSemester" class="register-hint">Excel 包含课程点名册与记录明细。</p></template></template>
  </div>
 </section>
</template>
<style scoped>
.chat-register.attendance-register{margin:0;border:0;border-radius:0;background:transparent;box-shadow:none}.chat-register .register-content{padding:0}.chat-register .register-result-heading{margin-block:10px}
.personal-register .register-heading{cursor:default;flex-wrap:wrap}
.register-heading h2{font-size:19px;line-height:1.3;margin:0}
.register-heading .select-field{min-width:0;max-width:100%}
.absence-warning-retry{display:flex;align-items:center;flex-wrap:wrap;gap:4px 10px;margin-block:8px 12px}
.absence-warning-retry p{margin:0}
.absence-warning-retry button[aria-disabled=true]{opacity:.6;cursor:default}
.absence-warning{padding:15px 17px;border:1px solid var(--page-line);border-radius:14px;background:var(--page-face);color:var(--page-ink);box-shadow:var(--page-shadow-inset)}
.absence-warning[data-raised=true]{border-color:var(--page-warning);background:var(--page-warning-soft);color:var(--page-warning);box-shadow:none}
.absence-overview{display:flex;justify-content:space-between;align-items:center;gap:8px 14px;flex-wrap:wrap;font-size:13px}
.absence-overview p{margin:3px 0 0}
.absence-overview p strong{font-size:34px;line-height:1;font-variant-numeric:tabular-nums;letter-spacing:-.04em}
.absence-threshold{display:grid;gap:4px;font-size:13px}
.absence-threshold strong{font-weight:660}
.absence-courses,.personal-records{margin:0;padding:0;list-style:none}
.absence-courses{margin-top:12px;border-top:1px solid currentColor}
.absence-courses>li+li{border-top:1px solid var(--page-line)}
.absence-course-summary{cursor:pointer;min-block-size:44px;padding-block:11px;font-size:13px}
.absence-course-summary:focus-visible{outline:2px solid currentColor;outline-offset:3px;border-radius:4px}
.absence-course-line{display:inline-grid;width:calc(100% - 1.5em);vertical-align:baseline;grid-template-columns:minmax(0,1fr) auto auto;gap:4px 10px;align-items:baseline}
.absence-courses strong{overflow-wrap:anywhere;font-weight:600}
.absence-courses b{font-weight:660;color:#8e3b3b}
.personal-records li{border-top:1px solid var(--assistant-line)}
.register-content .personal-records button{display:flex;width:100%;justify-content:space-between;align-items:center;gap:10px;padding:11px 4px;text-align:left;background:transparent}
.personal-records button:hover:not(:disabled){background:var(--assistant-panel)}
.personal-records button>span:first-child{min-width:0;overflow-wrap:anywhere}
.personal-records small{display:block;margin-top:4px;color:var(--assistant-muted);font-size:12px}
.personal-records .register-status{white-space:normal;flex-shrink:0;max-width:44%}
@media(max-width:420px){.absence-course-line{grid-template-columns:minmax(0,1fr) auto}.absence-course-line b{grid-column:2}}
.attendance-register{--assistant-accent:var(--page-accent,#187765);--assistant-ink:var(--page-ink,#263645);--assistant-muted:var(--page-muted,#61716b);--assistant-panel:var(--page-soft,#edf4ee);--assistant-line:var(--page-line,#d9e4dc);margin:20px 0;border-radius:20px;background:var(--assistant-surface,#fff);box-shadow:0 2px 4px #183c2f05,0 10px 26px -18px #183c2f35;color:var(--assistant-ink,#263645);min-width:0}.register-heading{display:flex;justify-content:space-between;align-items:center;gap:14px;width:100%;padding:20px 24px;text-align:left;background:transparent;border:0;color:inherit;cursor:pointer}.register-heading strong{font-size:18px;font-weight:650}.register-heading small{display:block;font-size:12px;margin-top:5px;color:var(--assistant-muted,#617186)}.register-heading svg{width:20px;height:20px;fill:none;stroke:currentColor;stroke-width:1.6;transition:transform 180ms ease}.register-heading svg.opened{transform:rotate(180deg)}.register-content{padding:0 24px 20px}.register-tabs,.register-period,.register-options{display:flex;gap:6px;flex-wrap:wrap;align-items:center;margin:10px 0}.register-content button{min-height:44px;border:0;border-radius:11px;background:var(--assistant-panel,#edf4ee);color:var(--assistant-ink,#263645);padding:9px 14px;font:inherit;font-size:13px;cursor:pointer;transition:background-color 160ms ease,box-shadow 160ms ease}.register-content button[aria-pressed=true],.register-content .primary{background:var(--assistant-accent,#187765);color:white;box-shadow:inset 0 1px 0 #fff5,0 3px 6px #183c2f12}.register-period button{background:transparent}.register-content :is(button,input):focus-visible{outline:2px solid var(--assistant-accent);outline-offset:3px}.register-content button:disabled{opacity:.5;cursor:default}.register-filters{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px;margin:16px 0}.register-filters label{display:grid;gap:6px;align-content:start;font-size:12px;color:var(--assistant-muted)}.register-filters input{min-width:0;width:100%;box-sizing:border-box;height:44px;border:1px solid var(--assistant-line,#d9e3db);border-radius:12px;padding:9px 12px;background:var(--assistant-surface);color:var(--assistant-ink);font:inherit;font-size:16px}.register-filters>button{align-self:end}.register-options label{display:flex;gap:8px;align-items:center;min-height:44px;font-size:13px}.register-content input[type=checkbox]{width:18px;height:18px;accent-color:var(--assistant-accent)}.register-lesson-picker{display:flex;flex-direction:column;max-height:320px;overflow:auto;background:var(--assistant-panel);padding:12px;border-radius:14px}.register-lesson-picker>label{display:flex;align-items:center;gap:10px;padding:10px 4px;font-size:13px;border-bottom:1px solid var(--assistant-line)}.register-lesson-picker strong,.register-lesson-picker small{display:block;margin-top:4px}.register-lesson-picker>button{position:sticky;bottom:0;margin-top:8px}.register-result-heading{display:flex;justify-content:space-between;align-items:center;gap:12px;margin:22px 0 12px}.register-result-heading small{display:block;margin-top:5px;font-size:12px;color:var(--assistant-muted)}.register-summary{display:flex;gap:28px;flex-wrap:wrap;margin:18px 0}.register-summary dt{font-size:12px;color:var(--assistant-muted)}.register-summary dd{margin:4px 0 0;font-size:24px;font-weight:600;font-variant-numeric:tabular-nums}.register-table{overflow:auto;max-height:520px;border-radius:12px;border:1px solid var(--assistant-line)}table{border-collapse:collapse;width:100%;min-width:620px;font-size:13px}th,td{text-align:left;padding:11px 14px;border-bottom:1px solid var(--assistant-line);vertical-align:middle}th{position:sticky;top:0;background:var(--assistant-panel);font-weight:550;z-index:1}td strong{font-weight:550}td small{display:block;font-size:12px;color:var(--assistant-muted);margin-top:5px}.register-status{display:inline-flex;padding:5px 8px;border-radius:7px;background:var(--assistant-panel);white-space:nowrap}.register-status[data-status=ABSENT]{background:#fbe7eb;color:#9c3549}.register-status[data-status=ON_TIME]{background:#e3f2ea;color:#225d48}.register-status[data-status=EXCUSED]{background:#edf0ee;color:#5c6861}.register-pagination{display:flex;justify-content:space-between;align-items:center;gap:10px;margin-top:12px;font-size:13px}.register-error{color:#a63e50;font-size:14px}.register-notice{color:#227355;font-size:14px}.register-hint{font-size:12px;color:var(--assistant-muted);line-height:1.6}.sr-only{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%)}
@media(max-width:600px){.register-heading{padding:16px}.register-content{padding:0 16px 16px}.register-filters{grid-template-columns:repeat(2,minmax(0,1fr))}.register-filters label:has(.select-field){grid-column:auto}.register-summary{justify-content:space-between;gap:12px}.register-tabs{gap:4px}.register-tabs button{padding:8px 11px}.register-result-heading{align-items:flex-start}.register-result-heading .primary{flex:none}.register-content{overflow:hidden}.register-table{max-height:580px;border:0}table{min-width:0}thead{display:none}tbody{display:block}tbody tr{display:grid;grid-template-columns:minmax(0,1fr) auto;grid-template-areas:"person status" "course course" "type action";gap:4px 8px;padding:14px 0;border-bottom:1px solid var(--assistant-line)}td{border:0;padding:0;overflow-wrap:anywhere}td:nth-child(1){grid-area:person}td:nth-child(2){grid-area:course;margin-top:5px}td:nth-child(3){grid-area:status;align-self:start}td:nth-child(4){grid-area:type;align-self:center;color:var(--assistant-muted)}td:nth-child(5){grid-area:action;justify-self:end}.register-leave-type.empty{visibility:hidden}td small{line-height:1.5}}
@media(prefers-reduced-motion:reduce){.register-heading svg,.register-content button{transition:none}}

/* Records lead; range and detailed filters are disclosed only when needed. */
.attendance-register{container-type:inline-size;border-radius:16px;margin-block:12px}
.register-heading{padding:16px 20px;gap:12px}
.register-content{padding:0 20px 20px}
.register-content button{display:inline-flex;align-items:center;justify-content:center;gap:6px;line-height:1.35;border-radius:10px;min-height:44px;box-sizing:border-box;font-weight:550}
.register-content button:not(:disabled):hover{filter:brightness(.97)}
.register-toolbar{display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin-block:12px}
.register-toolbar .register-range-button{background:transparent;border:1px solid var(--assistant-line);padding-inline:10px;font-size:13px;font-variant-numeric:tabular-nums;max-width:100%;min-width:0}
.register-range-button span{min-width:0;overflow-wrap:anywhere;text-align:left}
.register-range-button svg{width:16px;height:16px;flex:none;fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round}
.register-toolbar .register-threshold-link{margin-left:auto;background:transparent;color:var(--assistant-accent);font-size:12px;padding-inline:6px}
.register-date-panel,.register-filter-panel{padding:12px;margin-block:12px;background:var(--assistant-panel);border-radius:12px}
.register-date-panel .register-period{margin:0 0 10px;gap:4px}
.register-content .register-period button{padding:8px 10px;background:transparent}
.register-content .register-period button[aria-pressed=true]{background:var(--assistant-surface,#fff);color:var(--assistant-accent);box-shadow:0 2px 4px #183c2f12}
.register-date-fields{display:flex;align-items:end;flex-wrap:wrap;gap:8px}
.register-date-fields label{display:grid;gap:5px;font-size:12px;color:var(--assistant-muted);flex:0 1 172px;min-width:144px;max-width:100%}
.register-date-fields .register-term{flex-basis:260px}
.register-date-fields :deep(.date-field){height:46px;border-radius:10px}
.register-date-fields :deep(.date-field input){font-size:16px}
.register-date-fields>button{margin-left:auto}
.register-filter-panel .register-filters{margin:0;gap:10px}
.register-filters :deep(.select-field){width:100%;min-width:0}
.register-filter-actions{display:flex;justify-content:flex-end;gap:8px;margin-top:8px}
.register-filter-actions button:first-child{background:transparent}
.register-tabs{flex-wrap:wrap;gap:4px;margin:0;padding:3px 1px 6px}
.register-tabs button{flex:none;background:transparent;color:var(--assistant-muted);padding:9px 12px;white-space:nowrap}
.register-tabs button[aria-pressed=true]{color:var(--assistant-accent);background:var(--assistant-panel);box-shadow:inset 0 -2px 0 var(--assistant-accent)}
.register-tabs button[data-status=ABSENT][aria-pressed=true]{background:#fbe7eb;color:#943747;box-shadow:inset 0 -2px 0 #943747}
.register-tabs button[data-status=EXCUSED][aria-pressed=true]{background:#eee8f8;color:#67448c;box-shadow:inset 0 -2px 0 #67448c}
.register-result-heading{margin:16px 0 10px;font-size:14px}
.register-result-heading .register-export{background:transparent;border:1px solid var(--assistant-line);color:var(--assistant-accent);font-size:12px;flex:none;padding:8px 10px}
.register-summary{margin:8px 0 14px;gap:10px 22px;font-size:12px}
.register-summary>div{display:flex;gap:6px;align-items:baseline}
.register-summary dd{font-size:16px;margin:0}
.register-status[data-status=LATE],.register-status[data-status=EARLY_LEAVE]{background:#fff1d8;color:#815319}
.register-status[data-status=EXCUSED]{background:#eee8f8;color:#67448c}
.absence-warning{padding:12px 14px;margin-bottom:12px;border-radius:12px}
.absence-overview p strong{font-size:24px}
.personal-register .register-heading{align-items:center}
.personal-register .register-heading .select-field{flex:0 1 240px}
.personal-register .register-heading :deep(.select-trigger){padding:8px 10px;min-height:44px;font-size:14px}
.register-content .personal-records button{border-radius:0;min-height:68px;padding:12px 0;box-shadow:none}
@container(max-width:520px){.register-filters{grid-template-columns:1fr}.register-toolbar .register-threshold-link{margin-left:0}.register-date-fields label{flex:1 1 144px}.register-date-fields>button{margin-left:0}.register-summary{justify-content:flex-start}}
@media(max-width:600px){.register-heading{padding:14px}.register-content{padding:0 14px 14px}.register-heading h2{font-size:17px}.register-tabs button{padding-inline:10px}.register-summary{gap:8px 16px}.register-table{max-height:none}.personal-register .register-heading .select-field{flex:1 1 180px}}
</style>
