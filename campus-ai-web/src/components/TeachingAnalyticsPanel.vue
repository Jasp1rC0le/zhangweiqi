<script setup>
import {computed,nextTick,ref,watch,onBeforeUnmount,useId} from 'vue'
import DateField from '@/components/DateField.vue'
import AttendanceStatisticsAsk from './AttendanceStatisticsAsk.vue'
import {absenceRateColumns,rateScale} from '@/utils/attendanceInstruments'
import http from '@/api/http'
import {chinaDate,addDays} from '@/utils/timetable'
import {sourceText,metricState,validateMetrics,absenceRateLabel} from '@/utils/attendanceAnalytics'
const props=defineProps({owner:{type:String,required:true},view:{type:String,required:true},disabled:Boolean,refresh:{type:Number,default:0}})
const emit=defineEmits(['lesson','roster'])
const from=ref(addDays(chinaDate(),-6)),to=ref(chinaDate()),classId=ref(''),majorClassId=ref('')
const mode=ref('CLASSES'),options=ref([]),overview=ref(null),page=ref(null),applied=ref(null),context=ref(null),busy=ref(false),error=ref('')
const scopeKind=ref('ALL')
const pendingScope=ref(null)
const datesShown=computed(()=>pendingScope.value??applied.value)
const periodLabel=computed(()=>{
 const dates=datesShown.value
 if(dates?.semester)return dates.semester==='CURRENT'?'本学期':dates.semester
 return dates?.from&&dates?.to?`${dates.from} 至 ${dates.to}`:'本学期'
})
const scopes=[{value:'ALL',label:'全部'},{value:'CLASS',label:'按班级'},{value:'MAJOR',label:'按专业'}]
const majorOptions=computed(()=>{
 const groups=new Map()
 for(const row of options.value){
  if(!row.major)continue
  const key=JSON.stringify([row.college,row.major])
  if(!groups.has(key))groups.set(key,row)
 }
 const values=[...groups.values()]
 return values.map(row=>({...row,label:values.some(other=>other.id!==row.id&&other.major===row.major)
  ?`${row.college} · ${row.major}`:row.major}))
})
const personSearch=ref(''),appliedPersonSearch=ref(''),optionsReady=ref(false),chartId=useId()
const period=ref('CURRENT')
const filtersOpen=ref(false)
const dateButton=ref(null),detailNavigation=ref(null),trendOpen=ref(false)
const navigationTrail=ref([])
const trend=computed(()=>absenceRateColumns(overview.value?.trend||[]))
const trendUnit=computed(()=>overview.value?.trendUnit==='WEEK'?'每周':'每日')
// Highest absence rate first; classes without marked records follow, ordered by what still needs marking.
const rateOrder=row=>row.absence_rate===null?-1:row.absence_rate
const classRows=computed(()=>[...(overview.value?.classes||[])].sort((a,b)=>rateOrder(b)-rateOrder(a)||b.absent-a.absent||b.unmarked-a.unmarked||sourceText(a.class_name).localeCompare(sourceText(b.class_name),'zh-CN')))
const percent=(part,whole)=>whole?Math.round(part*1000/whole)/10:null
const percentText=value=>value===null?'—':`${value.toFixed(value>=99.95||value===0?0:1)}%`
const count=value=>Number(value||0).toLocaleString('zh-CN')
const summary=computed(()=>overview.value?.summary||null)
const attendanceRate=computed(()=>summary.value?percent(summary.value.on_time+summary.value.late+summary.value.early_leave,summary.value.marked):null)
const completionRate=computed(()=>summary.value?percent(summary.value.marked,summary.value.expected):null)
const statusMix=computed(()=>{
 const row=summary.value
 if(!row?.marked)return []
 return [
  {key:'on_time',status:'ON_TIME',label:'按时',tone:'present'},
  {key:'late',status:'LATE',label:'迟到',tone:'late'},
  {key:'early_leave',status:'EARLY_LEAVE',label:'早退',tone:'early'},
  {key:'excused',status:'EXCUSED',label:'请假',tone:'excused'},
  {key:'absent',status:'ABSENT',label:'旷课',tone:'absent'},
 ].map(item=>({...item,count:row[item.key],share:percent(row[item.key],row.marked)}))
})
function openRoster(status){
 if(busy.value||props.disabled||!applied.value)return
 emit('roster',{
  status,
  from:applied.value.from,
  to:applied.value.to,
  semester:applied.value.semester||undefined,
  classId:applied.value.classId||'',
 })
}
const classScale=computed(()=>rateScale([...classRows.value.map(row=>row.absence_rate),summary.value?.absence_rate]))
const barWidth=rate=>rate===null?0:Math.max(rate>0?1.5:0,rate*100/classScale.value)
function classTone(row){
 const average=summary.value?.absence_rate
 if(row.absence_rate===null||average===null||average===undefined||classRows.value.length<2)return ''
 if(row.absence_rate>=average*1.5&&row.absence_rate-average>=1)return 'high'
 return row.absence_rate>average?'above':''
}
const toneLabel={high:'明显高于平均',above:'高于平均'}
const modeTitle=computed(()=>({CLASSES:'各班旷课率',LESSONS:'课次记录',STUDENTS:'学生记录',TEACHERS:'任课教师'})[mode.value])
const detailTabs=[{id:'CLASSES',label:'班级对比'},{id:'LESSONS',label:'课次'},{id:'STUDENTS',label:'学生'},{id:'TEACHERS',label:'教师'}]
const presets=[{value:'WEEK',label:'近 7 天',days:7},{value:'MONTH',label:'近 30 天',days:30},{value:'CURRENT',label:'本学期'},{value:'DATES',label:'自定义'}]
const activePreset=computed(()=>{
 const dates=datesShown.value
 if(!dates||dates.semester)return 'CURRENT'
 const today=chinaDate()
 if(dates.to===today)for(const item of presets)if(item.days&&dates.from===addDays(today,1-item.days))return item.value
 return 'DATES'
})
let controller,revision=0,refreshPending=false,initializePending=false
const maxDate=computed(()=>{try{return addDays(from.value,30)}catch{return undefined}})
const filtersChanged=computed(()=>{
 const dates=datesShown.value
 if(!dates)return false
 const custom=period.value==='DATES'
 const appliedCustom=!dates.semester
 return custom!==appliedCustom||custom&&(from.value!==dates.from||to.value!==dates.to)
})
const statisticsScope=computed(()=>{
 if(!overview.value||error.value||!applied.value)return null
 const {semester,...scope}=applied.value
 const major=Boolean(scope.majorClassId)
 if(major && semester)scope.semester=semester
 if(scope.lessonId){
  const timestamp=new Date(context.value?.row?.starts_at)
  if(!Number.isFinite(timestamp.getTime()))return null
  const day=chinaDate(timestamp)
  return {...scope,from:day,to:day,questionDates:false}
 }
 return {...scope,questionDates:!major && Boolean(semester)}
})
const statisticsLabel=computed(()=>{
 const subject=context.value?.kind!=='CLASS'?context.value?.label:''
 return [scopeName(applied.value),subject].filter(Boolean).join(' · ')||'全部授权班级'
})
function scopeName(query){
 return options.value.find(item=>item.id===query?.classId)?.name
  ||majorOptions.value.find(item=>item.id===query?.majorClassId)?.label
}
const endpoint=value=>value==='STUDENTS'?'/students':value==='TEACHERS'?'/teachers':'/lessons'
const pageCache=new Map()
const cacheKey=(value,query)=>JSON.stringify([value,query])
function remember(key,data){if(pageCache.size>=24)pageCache.delete(pageCache.keys().next().value);pageCache.set(key,{data,at:Date.now()})}
function cached(key){const item=pageCache.get(key);return item&&Date.now()-item.at<30000?item.data:null}
function clear(){
 pageCache.clear()
 options.value=[];optionsReady.value=false;overview.value=null;page.value=null;applied.value=null;context.value=null
 pendingScope.value=null
 navigationTrail.value=[];filtersOpen.value=false;trendOpen.value=false
 error.value='';classId.value='';majorClassId.value='';scopeKind.value='ALL'
 personSearch.value='';appliedPersonSearch.value='';mode.value='CLASSES';period.value='CURRENT'
 to.value=chinaDate();from.value=addDays(to.value,-6);refreshPending=false
}
function selectedScope(){
 return {classId:scopeKind.value==='CLASS'?classId.value||undefined:undefined,
  majorClassId:scopeKind.value==='MAJOR'?majorClassId.value||undefined:undefined}
}
function selectedDates(){
 return period.value==='CURRENT'
  ?{semester:'CURRENT',from:undefined,to:undefined}
  :{semester:undefined,from:from.value,to:to.value}
}
function filters(){return {view:props.view,...selectedScope(),...selectedDates()}}
async function run(fn,replace=false){if(!props.owner||props.disabled||busy.value&&!replace)return;controller?.abort();controller=new AbortController();const request=++revision;busy.value=true;error.value='';try{return await fn(controller.signal,()=>request===revision)}catch(e){if(request===revision)error.value=e.response?.data?.message||(e.message?.startsWith('统计')?e.message:'统计读取未完成，请重试')}finally{if(request===revision)busy.value=false}}
function verifyOverview(data){
 if(!data||!Array.isArray(data.classes)||!Array.isArray(data.trend)
   ||!/^\d{4}-\d{2}-\d{2}$/.test(data.from)||!/^\d{4}-\d{2}-\d{2}$/.test(data.to)||data.from>data.to)
  throw new Error('统计数据不完整')
 validateMetrics(data.summary);data.classes.forEach(validateMetrics);data.trend.forEach(validateMetrics)
 return data
}
function verifyPage(data){if(!data||!Array.isArray(data.items)||!Number.isSafeInteger(data.total))throw new Error('统计列表不完整');data.items.forEach(validateMetrics);return data}
async function listFor(value,query,index,signal,search=appliedPersonSearch.value){
 if(value==='CLASSES')return null
 const params={
  ...query,
  page:index,
  search:value==='STUDENTS'?search:undefined,
  startedOnly:value==='LESSONS'?true:undefined,
 }
 const key=cacheKey(value,params)
 const hit=cached(key)
 if(hit)return hit
 const response=await http.get('/api/teaching/analytics'+endpoint(value),{params,signal})
 const data=verifyPage(response.data)
 if(!signal.aborted)remember(key,data)
 return data
}
async function load(query=filters(),nextMode=mode.value,nextContext=context.value,{
 replace=false,index=0,search=appliedPersonSearch.value,draft=personSearch.value,
}={}){
 return run(async(signal,fresh)=>{
  const response=await http.get('/api/teaching/analytics',{params:query,signal})
  const summary=verifyOverview(response.data)
  if(query.semester&&!summary.semester)throw new Error('统计学期未确认')
  if(!fresh())return
  const resolved={...query,from:summary.from,to:summary.to,semester:summary.semester||undefined}
  // A new total needs details from a new read, even when this scope was opened recently.
  pageCache.clear()
  const list=await listFor(nextMode,resolved,index,signal,search)
  if(!fresh())return false
  overview.value=summary;page.value=list;applied.value=resolved;mode.value=nextMode;context.value=nextContext
  pendingScope.value=null
  personSearch.value=draft;appliedPersonSearch.value=search
  return true
 },replace)
}
function changeScope(){
 if(!optionsReady.value||props.disabled)return
 if(scopeKind.value==='MAJOR'&&!majorClassId.value){
  const selected=options.value.find(row=>row.id===classId.value)
  const major=majorOptions.value.find(row=>row.college===selected?.college&&row.major===selected?.major)
  majorClassId.value=major?.id||majorOptions.value[0]?.id||''
 }
 const dates=datesShown.value
 const dateParams=dates&&{from:dates.from,to:dates.to,semester:dates.semester}
 const query={...filters(),...dateParams}
 // A failed scope change must keep the new scope when reading dates or refreshing.
 pendingScope.value=query
 overview.value=null;page.value=null;context.value=null;mode.value='CLASSES'
 navigationTrail.value=[]
 personSearch.value='';appliedPersonSearch.value=''
 void load(query,'CLASSES',null,{replace:true})
}
function resetDateDraft(){
 const dates=datesShown.value
 const custom=dates&&!dates.semester
 period.value=custom?'DATES':'CURRENT'
 to.value=custom?dates.to:chinaDate()
 from.value=custom?dates.from:addDays(to.value,-6)
}
function closeDateFilters(){
 filtersOpen.value=false
 resetDateDraft()
 dateButton.value?.focus({preventScroll:true})
}
function toggleDateFilters(){
 if(filtersOpen.value){closeDateFilters();return}
 resetDateDraft()
 filtersOpen.value=true
}
async function apply(){
 const query={...(pendingScope.value??applied.value??filters()),...selectedDates()}
 if(pendingScope.value)pendingScope.value=query
 pageCache.clear()
 if(await load(query,mode.value,context.value)){
  navigationTrail.value=navigationTrail.value.map(entry=>({...entry,index:0}))
  closeDateFilters()
 }
}
async function choose(value){if(busy.value||props.disabled||mode.value===value||!applied.value)return;if(value==='CLASSES'){mode.value=value;page.value=null;return}await run(async(signal,fresh)=>{const data=await listFor(value,applied.value,0,signal);if(fresh()){page.value=data;mode.value=value}})}
async function fetchPage(index,search=appliedPersonSearch.value){
 if(!applied.value)return
 await run(async(signal,fresh)=>{
  const data=await listFor(mode.value,applied.value,index,signal,search)
  if(fresh()){page.value=data;if(mode.value==='STUDENTS')appliedPersonSearch.value=search}
 })
}
async function focusDetails(){
 await nextTick()
 detailNavigation.value?.focus({preventScroll:true})
 detailNavigation.value?.scrollIntoView({block:'nearest'})
}
async function drillInto(changes,nextMode,nextContext){
 if(!applied.value||busy.value||props.disabled)return
 const {owner,view}=props
 const {from,to,semester,...scope}=applied.value
 const previous={scope,mode:mode.value,context:context.value,index:page.value?.page||0,
  search:appliedPersonSearch.value,draft:personSearch.value}
 if(await load({...scope,from,to,semester,...changes},nextMode,nextContext,{search:'',draft:''})
     && props.owner===owner&&props.view===view){
  navigationTrail.value=[...navigationTrail.value,previous]
  await focusDetails()
 }
}
function inspectClass(row){return drillInto({classId:row.class_id,lessonId:undefined,studentId:undefined,teacherKey:undefined},'LESSONS',{kind:'CLASS',label:row.class_name,row})}
function inspectLesson(row){return drillInto({lessonId:row.lesson_id,studentId:undefined,classId:row.class_id},'STUDENTS',{kind:'LESSON',label:row.course,row})}
function inspectStudent(row){return drillInto({studentId:row.student_id,lessonId:undefined},'LESSONS',{kind:'STUDENT',label:row.student_name,row})}
function inspectTeacher(row){return drillInto({teacherKey:row.teacher_key,studentId:undefined,lessonId:undefined},'LESSONS',{kind:'TEACHER',label:row.teacher,row})}
async function returnTo(index){
 const entry=navigationTrail.value[index]
 if(!entry||!applied.value||busy.value||props.disabled)return
 const {owner,view}=props
 const {from,to,semester}=applied.value
 if(await load({...entry.scope,from,to,semester},entry.mode,entry.context,
     {index:entry.index,search:entry.search,draft:entry.draft})&&props.owner===owner&&props.view===view){
  navigationTrail.value=navigationTrail.value.slice(0,index)
  await focusDetails()
 }
}
function clearContext(){return returnTo(0)}
async function choosePreset(value){
 if(busy.value||props.disabled)return
 if(value==='DATES'){
  if(filtersOpen.value&&period.value==='DATES'){closeDateFilters();return}
  if(!filtersOpen.value)toggleDateFilters()
  period.value='DATES'
  return
 }
 const preset=presets.find(item=>item.value===value)
 if(!preset||value===activePreset.value&&!filtersOpen.value)return
 if(preset.days){period.value='DATES';to.value=chinaDate();from.value=addDays(to.value,1-preset.days)}
 else period.value='CURRENT'
 const query={...(pendingScope.value??applied.value??filters()),...selectedDates()}
 if(pendingScope.value)pendingScope.value=query
 pageCache.clear()
 const loaded=await load(query,mode.value,context.value)
 if(loaded)navigationTrail.value=navigationTrail.value.map(entry=>({...entry,index:0}))
 filtersOpen.value=false
 resetDateDraft()
}
function findPerson(){if(!busy.value&&!props.disabled)return fetchPage(0,personSearch.value.trim())}
const dateLabel=value=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false})
function initializeWhenReady(){
 if(!initializePending||props.disabled||busy.value||!props.owner)return
 initializePending=false
 const currentOwner=props.owner,currentView=props.view
 return run(async(signal,fresh)=>{
  const r=await http.get('/api/teaching/analytics/options',{params:{view:props.view},signal})
  if(!Array.isArray(r.data))throw new Error('统计班级范围读取失败')
  if(fresh()){
   options.value=r.data
   classId.value=options.value[0]?.id||''
   optionsReady.value=true
  }
 }).then(()=>{
  if(props.owner!==currentOwner||props.view!==currentView||error.value)return
  if(props.disabled)initializePending=true
  else return load()
 })
}
async function retry(){
 if(!optionsReady.value){initializePending=true;return initializeWhenReady()}
 if(pendingScope.value){
  const closesDateFilters=filtersOpen.value&&!filtersChanged.value
  if(await load(pendingScope.value,'CLASSES',null)&&closesDateFilters)closeDateFilters()
  return
 }
 return overview.value?load(applied.value||filters()):changeScope()
}
watch(()=>[props.owner,props.view],()=>{revision++;controller?.abort();busy.value=false;clear();initializePending=!!props.owner;initializeWhenReady()},{immediate:true,flush:'sync'})
function refreshWhenReady(){
 if(initializePending){initializeWhenReady();return}
 const query=pendingScope.value??applied.value
 if(refreshPending&&!props.disabled&&!busy.value&&query&&props.owner){
  refreshPending=false
  void load({...query})
 }
}
watch(()=>props.refresh,()=>{pageCache.clear();refreshPending=true;refreshWhenReady()})
watch(()=>[props.disabled,busy.value],refreshWhenReady)
onBeforeUnmount(()=>{revision++;controller?.abort();clear()})
</script>
<template>
 <section class="leader-stats" aria-label="考勤统计" :aria-busy="busy">
  <div class="ls-toolbar">
   <fieldset class="ls-segment ls-scope" :disabled="disabled||!optionsReady">
    <legend class="ls-visually-hidden">统计范围</legend>
    <label v-for="item in scopes" :key="item.value">
     <input v-model="scopeKind" type="radio" :name="chartId+'-scope'" :value="item.value"
            :disabled="item.value==='CLASS'&&!options.length||item.value==='MAJOR'&&!majorOptions.length"
            data-native-control @change="changeScope">
     <span>{{ item.label }}</span>
    </label>
   </fieldset>
   <label v-if="scopeKind==='CLASS'" class="ls-select"><span class="ls-visually-hidden">班级</span>
    <SelectField v-model="classId" :name="chartId+'-class'" aria-label="选择班级" :disabled="disabled||!optionsReady" @change="changeScope">
     <option v-for="item in options" :key="item.id" :value="item.id">{{ sourceText(item.name,'班级待核验') }}</option>
    </SelectField>
   </label>
   <label v-else-if="scopeKind==='MAJOR'" class="ls-select"><span class="ls-visually-hidden">专业</span>
    <SelectField v-model="majorClassId" :name="chartId+'-major'" aria-label="选择专业" :disabled="disabled||!optionsReady" @change="changeScope">
     <option v-for="item in majorOptions" :key="item.id" :value="item.id">{{ item.label }}</option>
    </SelectField>
   </label>
   <div class="ls-segment ls-period" role="group" aria-label="统计时间">
    <button v-for="item in presets.filter(entry=>entry.value!=='DATES')" :key="item.value" type="button"
            :aria-pressed="activePreset===item.value&&!filtersOpen" :disabled="busy||disabled" @click="choosePreset(item.value)">{{ item.label }}</button>
    <button ref="dateButton" type="button" :aria-pressed="activePreset==='DATES'||filtersOpen" :aria-expanded="filtersOpen"
            :aria-controls="chartId+'-filters'" :disabled="busy||disabled" @click="choosePreset('DATES')">自定义</button>
   </div>
  </div>
  <form v-show="filtersOpen" :id="chartId+'-filters'" class="ls-dates" aria-label="自定义统计日期"
        @submit.prevent="apply" @keydown.esc.stop="closeDateFilters">
   <label>开始<DateField v-model="from" aria-label="统计开始日期" required :disabled="busy||disabled" /></label>
   <label>结束<DateField v-model="to" aria-label="统计结束日期" :min="from" :max="maxDate" required :disabled="busy||disabled" /></label>
   <div class="ls-date-actions">
    <button type="button" :disabled="busy" @click="closeDateFilters">取消</button>
    <button type="submit" class="ls-primary" :disabled="busy||disabled">查看</button>
   </div>
   <small>自定义日期最多 31 天；整学期请选“本学期”。</small>
  </form>
  <p class="ls-caption" role="status" aria-atomic="true">
   <strong>{{ statisticsLabel }}</strong>
   <span>{{ periodLabel }}<template v-if="datesShown?.semester&&datesShown.from&&datesShown.to">（{{ datesShown.from }} 至 {{ datesShown.to }}）</template></span>
   <span v-if="summary&&Number.isSafeInteger(summary.students)">{{ count(summary.students) }} 名学生</span>
   <span v-if="summary&&Number.isSafeInteger(summary.lessons)">{{ count(summary.lessons) }} 节已上课</span>
   <span v-if="overview&&busy" class="ls-updating">正在更新…</span>
  </p>
  <p v-if="filtersChanged" class="ls-note" role="status">日期已调整，点“查看”更新。</p>
  <p v-if="error" class="ls-error" role="alert">{{ error }} <button type="button" :disabled="busy||disabled" @click="retry">重试</button></p>

  <div v-if="!overview&&busy" class="ls-kpis ls-skeleton" role="status" aria-label="正在读取考勤统计">
   <article v-for="label in ['旷课率','到课率','迟到早退','请假','点名完成']" :key="label" class="ls-kpi" :class="{'ls-kpi-hero':label==='旷课率'}">
    <h3>{{ label }}</h3><strong><i>&nbsp;</i></strong><p><i>&nbsp;</i></p>
   </article>
  </div>

  <template v-if="overview">
   <nav v-if="context&&navigationTrail.length" class="ls-path" aria-label="统计路径">
    <ol>
     <li><button type="button" :disabled="busy||disabled" @click="clearContext">{{ scopeName(navigationTrail[0].scope) || '全部授权班级' }}</button></li>
     <li v-for="(entry,index) in navigationTrail.slice(1)" :key="index"><span aria-hidden="true">/</span>
      <button type="button" :disabled="busy||disabled" @click="returnTo(index+1)">{{ entry.context.label }}</button></li>
     <li><span aria-hidden="true">/</span><span aria-current="location">{{ context.label }}</span></li>
    </ol>
   </nav>

   <div class="ls-kpis" role="group" aria-label="核心考勤指标，点击查看对应名单">
    <button type="button" class="ls-kpi ls-kpi-hero" :class="{'has-absence':summary.absent>0}" :disabled="busy||disabled" @click="openRoster('ABSENT')">
     <span class="ls-kpi-top"><span class="ls-kpi-label"><i class="ls-dot" data-tone="absent" aria-hidden="true"></i>旷课率</span><span class="ls-kpi-action">名单<svg class="ls-chevron" viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3.5 4.5 4.5L6 12.5"/></svg></span></span>
     <strong>{{ summary.marked?absenceRateLabel(summary.absence_rate):'—' }}</strong>
     <p v-if="summary.marked">旷课 {{ count(summary.absent) }} 人次 · 已点名 {{ count(summary.marked) }} 人次</p>
     <p v-else>还没有点名记录</p>
    </button>
    <button type="button" class="ls-kpi" :disabled="busy||disabled" @click="openRoster('ON_TIME')">
     <span class="ls-kpi-top"><span class="ls-kpi-label"><i class="ls-dot" data-tone="present" aria-hidden="true"></i>到课率</span><svg class="ls-chevron" viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3.5 4.5 4.5L6 12.5"/></svg></span>
     <strong>{{ percentText(attendanceRate) }}</strong>
     <p>按时、迟到、早退都算到课</p>
    </button>
    <button type="button" class="ls-kpi" :disabled="busy||disabled" @click="openRoster(summary.late>0||!summary.early_leave?'LATE':'EARLY_LEAVE')">
     <span class="ls-kpi-top"><span class="ls-kpi-label"><i class="ls-dot" data-tone="late" aria-hidden="true"></i>迟到 / 早退</span><svg class="ls-chevron" viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3.5 4.5 4.5L6 12.5"/></svg></span>
     <strong>{{ count(summary.late+summary.early_leave) }}<small>人次</small></strong>
     <p>迟到 {{ count(summary.late) }} · 早退 {{ count(summary.early_leave) }}</p>
    </button>
    <button type="button" class="ls-kpi" :disabled="busy||disabled" @click="openRoster('EXCUSED')">
     <span class="ls-kpi-top"><span class="ls-kpi-label"><i class="ls-dot" data-tone="excused" aria-hidden="true"></i>请假</span><svg class="ls-chevron" viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3.5 4.5 4.5L6 12.5"/></svg></span>
     <strong>{{ count(summary.excused) }}<small>人次</small></strong>
     <p>已批准，不计旷课</p>
    </button>
    <button type="button" class="ls-kpi" :class="{'needs-marking':summary.unmarked>0}" :disabled="busy||disabled" @click="openRoster(summary.unmarked>0?'UNKNOWN':'ALL')">
     <span class="ls-kpi-top"><span class="ls-kpi-label"><i class="ls-dot" data-tone="accent" aria-hidden="true"></i>点名完成</span><svg class="ls-chevron" viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3.5 4.5 4.5L6 12.5"/></svg></span>
     <strong>{{ percentText(completionRate) }}</strong>
     <span class="ls-kpi-track" aria-hidden="true"><i :style="{width:(completionRate??0)+'%'}"></i></span>
     <p v-if="summary.unmarked>0">还有 {{ count(summary.unmarked) }} 人次未点名</p>
     <p v-else-if="summary.expected">已上课的都已点名</p>
     <p v-else>所选范围暂无已上课课次</p>
    </button>
   </div>


   <div class="ls-overview-row">
    <figure v-if="statusMix.length" class="ls-card ls-mix">
    <figcaption>已点名 {{ count(summary.marked) }} 人次的构成<small>点击任意一项看名单</small></figcaption>
    <div class="ls-mix-bar" role="img" :aria-label="statusMix.map(item=>`${item.label} ${percentText(item.share)}`).join('，')">
     <i v-for="item in statusMix.filter(entry=>entry.count)" :key="item.key" :data-tone="item.tone" :style="{flexGrow:item.count}"></i>
    </div>
    <ul>
     <li v-for="item in statusMix" :key="item.key" :data-tone="item.tone">
      <button type="button" :disabled="busy||disabled" @click="openRoster(item.status)">
       <i aria-hidden="true"></i><span>{{ item.label }}</span><b>{{ percentText(item.share) }}</b><small>{{ count(item.count) }}</small><svg class="ls-chevron" viewBox="0 0 16 16" aria-hidden="true"><path d="m6 3.5 4.5 4.5L6 12.5"/></svg>
      </button>
     </li>
    </ul>
    </figure>
     <section class="ls-card ls-trend" :aria-labelledby="chartId+'-trend-title'">
      <header class="ls-card-head"><h3 :id="chartId+'-trend-title'">旷课率走势</h3><span>{{ trendUnit }} · <i class="ls-average-key ls-average-dash" aria-hidden="true"></i>虚线为平均</span></header>
      <svg viewBox="0 0 560 200" role="img" :aria-labelledby="chartId+'-trend-title '+chartId+'-trend-desc'">
       <desc :id="chartId+'-trend-desc'">{{ trend.hasData?`纵轴最高 ${trend.max}%；没有点名记录的时段留空，具体数值见下方明细。`:'尚无点名记录，未生成走势。' }}</desc>
       <g aria-hidden="true">
        <g v-for="tick in trend.ticks" :key="tick.value" class="ls-tick">
         <line :x1="trend.left" :x2="trend.right" :y1="tick.y" :y2="tick.y" />
         <text :x="trend.left-6" :y="tick.y+4" text-anchor="end">{{ tick.value }}%</text>
        </g>
        <g v-for="column in trend.columns" :key="column.day">
         <rect v-if="column.rate!==null" class="ls-column"
               :x="column.x" :y="column.y" :width="column.width" :height="column.height" rx="3">
          <title>{{ column.day }}{{ column.to!==column.day?' 至 '+column.to:'' }}：旷课率 {{ absenceRateLabel(column.rate) }}（{{ column.absent }}/{{ column.marked }}）</title>
         </rect>
         <line v-else class="ls-column-gap" :x1="column.x" :x2="column.x+column.width" :y1="trend.baseline-1" :y2="trend.baseline-1" />
        </g>
        <g v-if="summary.absence_rate!==null&&trend.hasData" class="ls-average">
         <line :x1="trend.left" :x2="trend.right" :y1="trend.baseline-summary.absence_rate/trend.max*(trend.baseline-14)" :y2="trend.baseline-summary.absence_rate/trend.max*(trend.baseline-14)" />
        </g>
        <text v-for="label in trend.labels" :key="'l'+label.day" class="ls-axis" :x="label.center" :y="trend.baseline+20" text-anchor="middle">{{ label.day.slice(5).replace('-','/') }}</text>
       </g>
      </svg>
      <p v-if="!trend.hasData" class="ls-empty">还没有点名记录，有记录后显示走势。</p>
      <details class="ls-values">
       <summary>查看{{ trendUnit }}数值</summary>
       <ol>
        <li v-for="day in overview.trend" :key="day.day">
         <span><time :datetime="day.day">{{ day.day.slice(5) }}</time><template v-if="day.to&&day.to!==day.day"> 至 <time :datetime="day.to">{{ day.to.slice(5) }}</time></template></span>
         <b>{{ metricState(day) }}</b>
         <small>旷课 {{ day.absent }} / 已点 {{ day.marked }}</small>
        </li>
       </ol>
      </details>
     </section>
   </div>

   <div class="ls-grid" :class="{'ls-grid-single':!$slots.warnings}">
    <section class="ls-card ls-main" :aria-label="modeTitle">
     <header class="ls-card-head">
      <h3>{{ context ? context.label + ' · ' : '' }}{{ modeTitle }}</h3>
      <nav ref="detailNavigation" class="ls-tabs" aria-label="统计明细" tabindex="-1">
       <button v-for="tab in detailTabs" :key="tab.id" type="button" :aria-pressed="mode===tab.id" :disabled="busy||disabled" @click="choose(tab.id)">{{ tab.label }}</button>
      </nav>
     </header>

     <template v-if="mode==='CLASSES'">
      <p v-if="!classRows.length" class="ls-empty" role="status">所选范围暂无已上课记录</p>
      <template v-else>
       <p class="ls-legend"><span><i class="ls-average-key" aria-hidden="true"></i>竖线是所选范围平均 {{ summary.marked?absenceRateLabel(summary.absence_rate):'—' }}</span><span>点击班级看课次</span></p>
       <ol class="ls-rank">
        <li v-for="row in classRows" :key="row.class_id" :data-tone="classTone(row)">
         <button type="button" :disabled="busy||disabled" @click="inspectClass(row)">
          <span class="ls-rank-name"><strong>{{ sourceText(row.class_name,'班级待核验') }}</strong>
           <small>旷课 {{ count(row.absent) }} · 迟到 {{ count(row.late) }} · 请假 {{ count(row.excused) }}<template v-if="row.unmarked>0"> · 未点 {{ count(row.unmarked) }}</template></small></span>
          <span class="ls-rank-bar" aria-hidden="true">
           <i :style="{width:barWidth(row.absence_rate)+'%'}"></i>
           <b v-if="summary.absence_rate!==null" :style="{left:barWidth(summary.absence_rate)+'%'}"></b>
          </span>
          <span class="ls-rank-rate"><b>{{ row.marked?absenceRateLabel(row.absence_rate):'未点名' }}</b><small v-if="classTone(row)">{{ toneLabel[classTone(row)] }}</small></span>
         </button>
        </li>
       </ol>
       <p class="ls-scale" aria-hidden="true"><span>0</span><span>{{ classScale }}%</span></p>
      </template>
     </template>

     <template v-else-if="page">
      <form v-if="mode==='STUDENTS'" class="ls-search" @submit.prevent="findPerson">
       <label><span class="ls-visually-hidden">查找学生</span><input v-model="personSearch" type="search" maxlength="100" placeholder="输入姓名或学号" :disabled="busy||disabled"></label>
       <button type="submit" :disabled="busy||disabled">查找</button>
      </form>
      <p v-if="mode==='STUDENTS'&&appliedPersonSearch" class="ls-note">“{{ appliedPersonSearch }}”找到 {{ page.total }} 人</p>
      <p v-else-if="mode==='STUDENTS'&&page.items.length" class="ls-note">按旷课次数从多到少排列</p>
      <p v-if="!page.items.length" class="ls-empty">所选范围暂无{{ mode==='STUDENTS'?'学生':mode==='TEACHERS'?'教师':'课次' }}记录。</p>
      <ul v-if="mode==='LESSONS'" class="ls-rows">
       <li v-for="row in page.items" :key="row.lesson_id+row.class_id">
        <button type="button" class="ls-row" :disabled="busy||disabled" @click="inspectLesson(row)">
         <span class="ls-row-main"><strong>{{ sourceText(row.course,'课程待核验') }}</strong>
          <small>{{ dateLabel(row.starts_at) }} · {{ row.class_name }}</small>
          <small>{{ sourceText(row.teacher,'任课教师待确认') }} · {{ sourceText(row.room,'教室待确认') }}</small></span>
         <span v-if="row.started" class="ls-row-figure" :class="{'has-absence':row.absent>0}"><b>{{ metricState(row) }}</b><small>旷课 {{ row.absent }}<template v-if="row.unmarked"> · 未点 {{ row.unmarked }}</template></small></span>
         <span v-else class="ls-row-figure"><b>未上课</b></span>
        </button>
        <button type="button" class="ls-link" :disabled="busy||disabled" @click="emit('lesson',row)">打开名单</button>
       </li>
      </ul>
      <ul v-else-if="mode==='TEACHERS'" class="ls-rows">
       <li v-for="row in page.items" :key="row.teacher_key">
        <button type="button" class="ls-row" :disabled="busy||disabled" @click="inspectTeacher(row)">
         <span class="ls-row-main"><strong>{{ sourceText(row.teacher,'任课教师待确认') }}</strong><small>{{ row.classes }} 个班 · {{ row.lessons }} 节课 · 未点 {{ row.unmarked }}</small></span>
         <span class="ls-row-figure" :class="{'has-absence':row.absent>0}"><b>{{ metricState(row) }}</b><small>旷课 {{ row.absent }}</small></span>
        </button>
       </li>
      </ul>
      <ul v-else class="ls-rows">
       <li v-for="row in page.items" :key="row.student_id">
        <button type="button" class="ls-row" :disabled="busy||disabled" @click="inspectStudent(row)">
         <span class="ls-row-main"><strong>{{ row.student_name }}</strong><small>{{ sourceText(row.student_number,'学号待核对') }}<template v-if="row.class_name"> · {{ row.class_name }}</template></small></span>
         <span class="ls-row-figure" :class="{'has-absence':row.absent>0}"><b>旷课 {{ row.absent }}</b><small>迟到 {{ row.late }} · 请假 {{ row.excused }}</small></span>
        </button>
       </li>
      </ul>
      <nav v-if="page.totalPages>1" class="ls-pages" aria-label="统计分页">
       <button type="button" :disabled="busy||disabled||page.page===0" @click="fetchPage(page.page-1)">上一页</button>
       <span>{{ page.page+1 }} / {{ page.totalPages }}</span>
       <button type="button" :disabled="busy||disabled||page.page+1>=page.totalPages" @click="fetchPage(page.page+1)">下一页</button>
      </nav>
     </template>
    </section>

    <aside v-if="$slots.warnings" class="ls-side">
     <slot name="warnings" />
    </aside>
   </div>

   <AttendanceStatisticsAsk v-if="statisticsScope" :owner="owner" :scope="statisticsScope"
     :scope-label="statisticsLabel" :disabled="busy||disabled||filtersChanged" />
   <details class="ls-definition">
    <summary>这些数字怎么算</summary>
    <p>只统计已经上课的课次，一名学生上一节课记 1 人次。旷课率 = 旷课人次 ÷ 已点名人次；到课率 = （按时 + 迟到 + 早退）÷ 已点名人次。请假和未点名都不算旷课。班级条形图里的竖线是当前范围的平均旷课率。</p>
   </details>
  </template>
 </section>
</template>
<style scoped>
.leader-stats{
 --ls-ink:var(--page-ink,#19253a);--ls-muted:var(--page-muted,#4c5a71);--ls-line:var(--page-line,#d6dce7);
 --ls-face:var(--page-raised,#fff);--ls-recess:var(--page-recess,#eaedf4);--ls-accent:var(--page-accent,#2858ac);
 --ls-absent:#b4233a;--ls-absent-soft:#fbe9ec;--ls-late:#b26a00;--ls-early:#d9a24a;--ls-excused:#7c8db0;--ls-present:#c9d3e3;
 --ls-amber-soft:#fdf3e2;
 position:relative;min-width:0;max-width:100%;color:var(--ls-ink);container:leader-stats/inline-size;font-variant-numeric:tabular-nums;
}
.leader-stats *{box-sizing:border-box}
.leader-stats :is(button,input){font:inherit;color:inherit}
.leader-stats button{cursor:pointer}
.leader-stats button:disabled{cursor:not-allowed;opacity:.55}
.leader-stats :focus-visible{outline:2px solid var(--ls-accent);outline-offset:2px}
.ls-visually-hidden{position:absolute!important;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0 0 0 0);white-space:nowrap;border:0}

.ls-toolbar{display:flex;flex-wrap:wrap;align-items:center;gap:10px 12px;margin:0 0 14px}
.ls-segment{display:inline-flex;gap:2px;margin:0;padding:3px;border:1px solid var(--ls-line);border-radius:12px;background:var(--ls-recess);min-width:0}
.ls-segment label,.ls-segment>button{position:relative;display:inline-flex;align-items:center;justify-content:center;min-height:38px;padding:0 14px;border:0;border-radius:9px;background:transparent;font-size:14px;color:var(--ls-muted);white-space:nowrap}
.ls-segment label{cursor:pointer}
.ls-segment input{position:absolute;inset:0;opacity:0;margin:0;cursor:inherit}
.ls-segment label:has(input:checked),.ls-segment>button[aria-pressed=true]{background:var(--ls-face);color:var(--ls-ink);font-weight:600;box-shadow:0 1px 2px #1a2a4414,0 0 0 1px #1a2a440d}
.ls-segment label:has(input:disabled){opacity:.5;cursor:default}
.ls-segment label:has(input:focus-visible){outline:2px solid var(--ls-accent);outline-offset:1px}
.ls-period{margin-inline-start:auto}
.ls-select{flex:0 1 260px;min-width:180px}
.ls-select :deep(.select-trigger){width:100%;min-height:44px}

.ls-dates{display:flex;flex-wrap:wrap;align-items:end;gap:10px 12px;margin:0 0 14px;padding:14px 16px;border:1px solid var(--ls-line);border-radius:14px;background:var(--ls-face)}
.ls-dates label{display:grid;gap:6px;font-size:13px;color:var(--ls-muted);flex:1 1 160px;min-width:0}
.ls-dates :deep(.date-field){width:100%}
.ls-dates small{flex-basis:100%;font-size:12px;color:var(--ls-muted)}
.ls-date-actions{display:flex;gap:8px}
.ls-date-actions button,.ls-search button,.ls-pages button,.ls-error button{min-height:42px;padding:0 16px;border:1px solid var(--ls-line);border-radius:10px;background:var(--ls-face)}
.ls-primary{background:var(--ls-accent)!important;border-color:var(--ls-accent)!important;color:#fff!important;font-weight:600}

.ls-caption{display:flex;flex-wrap:wrap;align-items:baseline;gap:4px 14px;margin:0 0 16px;font-size:13px;color:var(--ls-muted)}
.ls-caption strong{font-size:15px;color:var(--ls-ink);font-weight:650}
.ls-caption span+span::before{content:'';display:inline-block;width:3px;height:3px;margin:0 12px 3px 0;border-radius:50%;background:currentColor;opacity:.5}
.ls-updating{color:var(--ls-accent)}
.ls-note,.ls-empty{margin:8px 0;font-size:13px;line-height:1.6;color:var(--ls-muted)}
.ls-error{margin:8px 0 14px;font-size:14px;color:var(--ls-absent);overflow-wrap:anywhere}
.ls-error button{margin-inline-start:8px;min-height:36px;font-size:13px}

.ls-path ol{display:flex;flex-wrap:wrap;align-items:center;gap:2px 6px;margin:0 0 12px;padding:0;list-style:none;font-size:13px;color:var(--ls-muted)}
.ls-path button{min-height:36px;padding:0 4px;border:0;background:none;color:var(--ls-accent)}
.ls-path [aria-current]{font-weight:650;color:var(--ls-ink)}

.ls-kpis{display:grid;grid-template-columns:1.35fr repeat(4,minmax(0,1fr));gap:12px;margin:0 0 14px}
.ls-kpi{display:flex;flex-direction:column;align-items:stretch;min-width:0;padding:16px 18px;border:1px solid color-mix(in srgb,var(--ls-line) 78%,transparent);border-radius:20px;background:var(--ls-face);text-align:start;box-shadow:0 1px 2px rgba(24,20,38,.03),0 6px 18px -12px rgba(24,20,38,.09);transition:transform 180ms cubic-bezier(.22,.8,.24,1),border-color 180ms ease,box-shadow 180ms ease,background-color 180ms ease}
button.ls-kpi:hover:not(:disabled){transform:translateY(-1px);border-color:color-mix(in srgb,var(--ls-accent) 42%,var(--ls-line));box-shadow:0 4px 12px -4px rgba(24,20,38,.08),0 12px 24px -14px rgba(24,20,38,.12)}
button.ls-kpi:active:not(:disabled){transform:scale(.988)}
.ls-kpi-top{display:flex;align-items:center;justify-content:space-between;gap:8px;width:100%}
.ls-kpi-label{display:inline-flex;align-items:center;gap:7px;font-size:13px;font-weight:580;color:var(--ls-muted)}
.ls-kpi h3{margin:0;font-size:13px;font-weight:580;color:var(--ls-muted)}
.ls-dot{width:7px;height:7px;border-radius:50%;flex:none}
.ls-dot[data-tone=absent]{background:var(--ls-absent)}
.ls-dot[data-tone=present]{background:#2e855e}
.ls-dot[data-tone=late]{background:var(--ls-late)}
.ls-dot[data-tone=excused]{background:var(--ls-excused)}
.ls-dot[data-tone=accent]{background:var(--ls-accent)}
.ls-kpi-action{display:inline-flex;align-items:center;gap:2px;font-size:12px;font-weight:550;color:var(--ls-muted)}
.ls-chevron{width:14px;height:14px;flex:none;fill:none;stroke:var(--ls-muted);stroke-width:1.9;stroke-linecap:round;stroke-linejoin:round;opacity:.7;transition:transform 160ms ease,opacity 160ms ease,stroke 160ms ease}
button.ls-kpi:hover:not(:disabled) .ls-chevron,.ls-mix li button:hover:not(:disabled) .ls-chevron{transform:translateX(2px);opacity:1;stroke:var(--ls-accent)}
.ls-kpi strong{display:flex;align-items:baseline;gap:4px;margin-top:10px;font-size:clamp(22px,2.3vw,29px);line-height:1.12;font-weight:680;letter-spacing:-.025em;white-space:nowrap}
.ls-kpi strong small{font-size:12px;font-weight:480;color:var(--ls-muted);letter-spacing:0}
.ls-kpi-track{display:block;width:100%;height:5px;margin-top:10px;border-radius:999px;background:var(--ls-recess);overflow:hidden}
.ls-kpi-track i{display:block;height:100%;border-radius:inherit;background:var(--ls-accent);transition:width 240ms ease}
.ls-kpi.needs-marking .ls-kpi-track i{background:var(--ls-late)}
.ls-kpi p{margin:8px 0 0;font-size:12px;line-height:1.45;color:var(--ls-muted)}
.ls-kpi-hero{background:color-mix(in srgb,var(--page-soft,#f0e8f7) 52%,var(--ls-face));border-color:color-mix(in srgb,var(--ls-accent) 24%,var(--ls-line))}
.ls-kpi-hero.has-absence{background:color-mix(in srgb,var(--ls-absent-soft) 55%,var(--ls-face));border-color:color-mix(in srgb,var(--ls-absent) 22%,var(--ls-line))}
.ls-kpi-hero strong{font-size:clamp(34px,3.6vw,46px);letter-spacing:-.038em}
.ls-kpi-hero.has-absence strong{color:var(--ls-absent)}
.ls-kpi-hero.has-absence .ls-kpi-action{color:var(--ls-absent)}
.ls-kpi.needs-marking p{color:var(--ls-late)}
.ls-skeleton i{display:inline-block;width:4ch;height:1em;border-radius:6px;background:var(--ls-recess);animation:ls-pulse 1.3s ease-in-out infinite alternate}
.ls-skeleton p i{width:12ch;height:.8em}
@keyframes ls-pulse{to{opacity:.45}}

.ls-overview-row{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.35fr);gap:14px;margin:0 0 14px;align-items:stretch}
.ls-mix{margin:0;display:flex;flex-direction:column}
.ls-mix figcaption{display:flex;align-items:baseline;justify-content:space-between;gap:8px;font-size:16px;font-weight:650;margin-bottom:14px}
.ls-mix figcaption small{font-size:12px;font-weight:450;color:var(--ls-muted)}
.ls-mix-bar{display:flex;gap:2px;height:11px;border-radius:999px;overflow:hidden;background:var(--ls-recess)}
.ls-mix-bar i{display:block;min-width:3px;flex-basis:0}
.ls-mix ul{display:grid;gap:0;margin:12px 0 0;padding:0;list-style:none;font-size:13px}
.ls-mix li+li{border-top:1px solid color-mix(in srgb,var(--ls-line) 65%,transparent)}
.ls-mix li button{display:grid;grid-template-columns:auto minmax(0,1fr) auto 58px 14px;align-items:center;gap:8px;width:100%;min-height:40px;padding:6px 6px;border:0;border-radius:10px;background:transparent;text-align:start;transition:background-color 140ms ease}
.ls-mix li button:hover:not(:disabled){background:var(--ls-recess)}
.ls-mix li button small{text-align:end;font-size:12px;color:var(--ls-muted)}
.ls-mix li button>i{width:8px;height:8px;border-radius:50%;align-self:center}
.ls-mix li button b{font-weight:650}
[data-tone=present]>button>i,.ls-mix-bar i[data-tone=present]{background:var(--ls-present)}
[data-tone=late]>button>i,.ls-mix-bar i[data-tone=late]{background:var(--ls-late)}
[data-tone=early]>button>i,.ls-mix-bar i[data-tone=early]{background:var(--ls-early)}
[data-tone=excused]>button>i,.ls-mix-bar i[data-tone=excused]{background:var(--ls-excused)}
[data-tone=absent]>button>i,.ls-mix-bar i[data-tone=absent]{background:var(--ls-absent)}
.ls-mix li[data-tone=absent] b{color:var(--ls-absent)}

.ls-grid{display:grid;grid-template-columns:minmax(0,1.5fr) minmax(320px,1fr);gap:14px;align-items:start}
.ls-grid-single{grid-template-columns:minmax(0,1fr)}
.ls-side{display:grid;gap:14px;min-width:0}
.ls-side :deep(.threshold-panel){margin:0;border-radius:20px;box-shadow:0 1px 2px rgba(24,20,38,.03),0 6px 18px -12px rgba(24,20,38,.09)}
.ls-card{min-width:0;padding:18px 20px 20px;border:1px solid color-mix(in srgb,var(--ls-line) 78%,transparent);border-radius:20px;background:var(--ls-face);box-shadow:0 1px 2px rgba(24,20,38,.03),0 6px 18px -12px rgba(24,20,38,.09)}
.ls-card-head{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px;margin-bottom:12px}
.ls-card-head h3{margin:0;font-size:16px;font-weight:650;overflow-wrap:anywhere}
.ls-card-head>span{font-size:12px;color:var(--ls-muted)}
.ls-tabs{display:inline-flex;gap:2px;padding:3px;border-radius:10px;background:var(--ls-recess)}
.ls-tabs button{min-height:34px;padding:0 12px;border:0;border-radius:8px;background:transparent;font-size:13px;color:var(--ls-muted)}
.ls-tabs button[aria-pressed=true]{background:var(--ls-face);color:var(--ls-ink);font-weight:600;box-shadow:0 1px 2px #1a2a4414}

.ls-legend{display:flex;flex-wrap:wrap;justify-content:space-between;gap:4px 12px;margin:0 0 6px;font-size:12px;color:var(--ls-muted)}
.ls-average-key{display:inline-block;width:2px;height:12px;margin-inline-end:6px;vertical-align:-2px;background:var(--ls-ink)}
.ls-average-dash{width:14px;height:0;margin-inline:2px 4px;vertical-align:3px;background:none;border-top:2px dashed var(--ls-ink)}
.ls-rank{margin:0;padding:0;list-style:none}
.ls-rank li+li{border-top:1px solid color-mix(in srgb,var(--ls-line) 70%,transparent)}
.ls-rank button{display:grid;grid-template-columns:minmax(150px,1.2fr) minmax(90px,1.3fr) 92px;align-items:center;gap:14px;width:100%;min-height:58px;padding:9px 6px;border:0;border-radius:10px;background:transparent;text-align:start}
.ls-rank button:hover:not(:disabled){background:var(--ls-recess)}
.ls-rank-name{display:grid;gap:3px;min-width:0}
.ls-rank-name strong{font-size:14px;font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.ls-rank-name small{font-size:12px;line-height:1.45;color:var(--ls-muted)}
.ls-rank-bar{position:relative;height:10px;border-radius:5px;background:var(--ls-recess)}
.ls-rank-bar i{position:absolute;inset:0 auto 0 0;border-radius:5px;background:color-mix(in srgb,var(--ls-accent) 62%,#b9c2d6)}
.ls-rank-bar b{position:absolute;top:-5px;bottom:-5px;width:2px;margin-left:-1px;background:var(--ls-ink);border-radius:1px}
.ls-rank li[data-tone=above] .ls-rank-bar i{background:var(--ls-late)}
.ls-rank li[data-tone=high] .ls-rank-bar i{background:var(--ls-absent)}
.ls-rank-rate{display:grid;justify-items:end;gap:2px}
.ls-rank-rate b{font-size:16px;font-weight:650}
.ls-rank-rate small{font-size:11px;color:var(--ls-late);white-space:nowrap}
.ls-rank li[data-tone=high] .ls-rank-rate :is(b,small){color:var(--ls-absent)}
.ls-scale{display:grid;grid-template-columns:minmax(150px,1.2fr) minmax(90px,1.3fr) 92px;gap:14px;margin:4px 0 0;padding:0 6px;font-size:11px;color:var(--ls-muted)}
.ls-scale span{grid-column:2;grid-row:1}
.ls-scale span:last-child{justify-self:end}

.ls-search{display:flex;gap:8px;margin:0 0 6px}
.ls-search label{flex:1;min-width:0}
.ls-search input{width:100%;min-height:42px;padding:0 12px;border:1px solid var(--ls-line);border-radius:10px;background:var(--ls-face);font-size:16px}
.ls-rows{margin:0;padding:0;list-style:none}
.ls-rows li{display:flex;align-items:center;gap:8px;border-top:1px solid color-mix(in srgb,var(--ls-line) 70%,transparent)}
.ls-rows li:first-child{border-top:0}
.ls-row{flex:1;display:flex;align-items:center;justify-content:space-between;gap:14px;min-width:0;min-height:56px;padding:10px 6px;border:0;border-radius:10px;background:transparent;text-align:start}
.ls-row:hover:not(:disabled){background:var(--ls-recess)}
.ls-row-main{display:grid;gap:3px;min-width:0}
.ls-row-main strong{font-size:14px;font-weight:600;overflow-wrap:anywhere}
.ls-row-main small,.ls-row-figure small{font-size:12px;color:var(--ls-muted);line-height:1.5}
.ls-row-figure{display:grid;justify-items:end;gap:2px;flex:none;text-align:end}
.ls-row-figure b{font-size:14px;font-weight:650}
.ls-row-figure.has-absence b{color:var(--ls-absent)}
.ls-link{flex:none;min-height:40px;padding:0 10px;border:1px solid var(--ls-line);border-radius:9px;background:var(--ls-face);font-size:13px!important;color:var(--ls-accent)}
.ls-pages{display:flex;align-items:center;justify-content:center;gap:12px;padding:14px 0 0;font-size:13px}

.ls-trend svg{display:block;width:100%;height:auto;overflow:visible}
.ls-tick line{stroke:var(--ls-line);stroke-dasharray:2 4}
.ls-tick:first-child line{stroke-dasharray:none}
.ls-trend text{font-size:15px;fill:var(--ls-muted)}
.ls-column{fill:color-mix(in srgb,var(--ls-accent) 62%,#b9c2d6);transition:fill 140ms ease}
.ls-column:hover{fill:var(--ls-accent)}
.ls-average line{stroke:var(--ls-ink);stroke-width:1.5;stroke-dasharray:6 5}
.ls-trend .ls-card-head>span{display:inline-flex;align-items:center}
.ls-column-gap{stroke:var(--ls-muted);stroke-width:2;opacity:.35}
.ls-values{margin-top:6px;font-size:13px}
.ls-values summary{min-height:40px;align-content:center;cursor:pointer;color:var(--ls-accent)}
.ls-values ol{margin:0;padding:0;list-style:none;max-height:16rem;overflow:auto}
.ls-values li{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:2px 12px;padding:8px 0;border-top:1px solid var(--ls-line)}
.ls-values li small{grid-column:1/-1;font-size:12px;color:var(--ls-muted)}

.ls-definition{margin-top:16px;font-size:13px;color:var(--ls-muted);line-height:1.8}
.ls-definition summary{min-height:44px;align-content:center;cursor:pointer;color:var(--ls-ink)}
.ls-definition p{margin:0;max-width:70ch}
.leader-stats :deep(.statistics-ask),.leader-stats>:deep(section:not(.ls-card)){margin-top:16px}

@container leader-stats (max-width:880px){
 .ls-kpis{grid-template-columns:repeat(2,minmax(0,1fr))}
 .ls-kpi-hero{grid-column:1/-1}
 .ls-grid,.ls-overview-row{grid-template-columns:minmax(0,1fr)}
}
@container leader-stats (max-width:560px){
 .ls-period{margin-inline-start:0;width:100%}
 .ls-period>button{flex:1;padding:0 6px}
 .ls-scope{width:100%}
 .ls-scope label{flex:1;padding:0 6px}
 .ls-select{flex-basis:100%}
 .ls-kpi{padding:14px}
 .ls-rank button{grid-template-columns:minmax(0,1fr) auto;gap:6px 12px}
 .ls-rank-bar{grid-column:1/-1;grid-row:2}
 .ls-scale{display:none}
 .ls-card{padding:14px}
 .ls-card-head{align-items:stretch}
 .ls-trend text{font-size:22px}
 .ls-tabs{width:100%}
 .ls-tabs button{flex:1;padding:0 4px}
}
@media(prefers-reduced-motion:reduce){.ls-skeleton i{animation:none}.ls-kpi,.ls-chevron,.ls-kpi-track i{transition:none}}
@media(forced-colors:active){
 .ls-mix-bar i,.ls-rank-bar i,.ls-column{forced-color-adjust:none;background:CanvasText;fill:CanvasText}
 .ls-segment label:has(input:checked),.ls-segment>button[aria-pressed=true],.ls-tabs button[aria-pressed=true]{outline:2px solid Highlight}
}
</style>
