<script setup>
import DateField from '@/components/DateField.vue'
import {sourceText} from '@/utils/attendanceAnalytics'
import {computed,reactive,ref,watch,onBeforeUnmount,nextTick} from 'vue'
import http,{userSessionGeneration} from '@/api/http'
import {useAuthStore} from '@/stores/auth'
import {useRoute} from 'vue-router'
import {useRouter} from 'vue-router'
import {adminWorkbenchQuery} from '@/utils/adminTeachingEntry'
import {calendarBackDestination} from '@/utils/calendarReturnContext'
import {addDays,chinaDate} from '@/utils/timetable'
import TeachingAnalyticsPanel from '@/components/TeachingAnalyticsPanel.vue'
import TeachingIntakePanel from '@/components/TeachingIntakePanel.vue'
import TeachingSourceCatalogPanel from '@/components/TeachingSourceCatalogPanel.vue'
import TeachingActivationPanel from '@/components/TeachingActivationPanel.vue'
import AdminConsoleBar from '@/components/AdminConsoleBar.vue'
import '@/styles/attendance-studio.css'
import '@/styles/attendance-record-layout.css'
import {ATTENDANCE_STATUSES} from '@/utils/teaching'
const auth=useAuthStore(),owner=computed(()=>`${auth.user?.id}:${auth.user?.role}:${userSessionGeneration.value}`)
const route=useRoute(),router=useRouter(),entry=adminWorkbenchQuery(route.query)
const returnTimetable=computed(()=>route.query.return==='timetable'
 ? calendarBackDestination(route.query).to || '/timetable'
 : null)
const overview=ref(null),records=ref(null),delegatedOnly=ref(false)
const nightRollCallAvailable = ref(false)
const sourceConfigurationVisited = ref(false)
const modes=[
  {id:'TEACHER',label:'课堂点名',icon:'M8 4h8v3H8zM6 6H4v15h16V6h-2M8 13l3 3 5-6'},
  {id:'SOURCE',label:'课程关联',icon:'M4 4h16v16H4zM4 9h16M9 9v11'},
  {id:'STATS',label:'班级统计',icon:'M4 21V11h4v10M10 21V4h4v17M16 21v-7h4v7'},
  {id:'RECORDS',label:'点名记录',icon:'M5 3h14v18H5zM8 8h8M8 12h8M8 16h5'},
]
const allModeLabels = { TEACHER: '课堂点名', SOURCE: '课程关联', STATS: '班级统计', RECORDS: '点名记录', STUDENT: '学生记录', ACCOUNTS: '账号激活' }
const mode=ref(entry.mode),options=ref({classes:[],students:[],teachers:[],sourceTeachers:[]}),lessons=ref([]),detail=ref(null),activeLesson=ref(null),error=ref(''),notice=ref(''),busy=ref(false),editor=ref(null)
const currentMode = computed(() => modes.find(item => item.id === mode.value) || { id: mode.value, label: allModeLabels[mode.value] || '业务管理' })
const instantOptions=[{value:'ON_TIME',label:'按时'},{value:'LATE',label:'迟到'},{value:'ABSENT',label:'旷课'},{value:'EARLY_LEAVE',label:'早退'},{value:'EXCUSED',label:'请假'}]
const tracelessOptions=[{value:'UNKNOWN',label:'待点名'},...instantOptions]
const tracelessMode=ref(false)
const pendingMarks=reactive({})
const batchReason=ref('管理员课堂点名或更正')
const deletingRecordId=ref('')
const pendingList=computed(()=>Object.values(pendingMarks))
const pendingCount=computed(()=>pendingList.value.length)
function clearPendingMarks(){for(const key of Object.keys(pendingMarks))delete pendingMarks[key]}
const effectiveStatus=row=>pendingMarks[row.student_id]?.status ?? row.status
const isRowDirty=row=>Object.hasOwn(pendingMarks,row.student_id)
function stageMark(row,status,forceTraceless=false){
 if(busy.value)return
 error.value='';notice.value=''
 if(status===row.status){delete pendingMarks[row.student_id];return}
 const useTraceless=forceTraceless||tracelessMode.value
 pendingMarks[row.student_id]={studentId:row.student_id,name:row.student_name,previousStatus:row.status,status,traceless:useTraceless,requestId:crypto.randomUUID()}
}
function revertMark(studentId){delete pendingMarks[studentId]}
const correctionReason=ref(null),appliedFilters=ref(null),filtersOpen=ref(false)
const teacherId=ref(''),studentId=ref(''),classId=ref(''),from=ref(entry.from),to=ref(entry.to)
const overviewError = ref(''), retryPage = ref(null)
let controller, overviewController, revision=0
function clearModeResults() {
 clearPendingMarks()
 deletingRecordId.value = ''
 records.value = appliedFilters.value = activeLesson.value = detail.value = editor.value = null
 lessons.value = []
 retryPage.value = null
 error.value = notice.value = ''
}
function clear() {
 clearModeResults()
 overview.value = null
 overviewError.value = ''
 options.value = {classes:[],students:[],teachers:[],sourceTeachers:[]}
}
async function readOverview() {
 overviewController?.abort()
 const request = overviewController = new AbortController()
 overviewError.value = ''
 try {
  const [optionsReply, summaryReply] = await Promise.all([
   http.get('/api/admin/teaching/workbench/options', {signal:request.signal}),
   http.get('/api/admin/teaching/catalog/summary', {signal:request.signal})
  ])
  if (!request.signal.aborted) {
   options.value = optionsReply.data
   overview.value = summaryReply.data
  }
 } catch (cause) {
  if (!request.signal.aborted) overviewError.value = cause.response?.data?.message || '工作台班级、人员和课程概况暂时无法读取'
 }
}
async function run(fn){if(busy.value)return;const current=++revision;controller=new AbortController();busy.value=true;error.value='';notice.value='';retryPage.value=null;try{await fn(controller.signal,()=>current===revision)}catch(e){if(current===revision)error.value=e.response?.data?.message||'操作未确认，请刷新核对后重试'}finally{if(current===revision)busy.value=false}}
function params(){return {from:from.value,to:to.value,teacherId:['TEACHER','RECORDS'].includes(mode.value)&&!String(teacherId.value).startsWith('source:')?teacherId.value||undefined:undefined,sourceTeacherId:['TEACHER','RECORDS'].includes(mode.value)&&String(teacherId.value).startsWith('source:')?String(teacherId.value).slice(7):undefined,studentId:mode.value==='STUDENT'?studentId.value||undefined:undefined,classId:classId.value||undefined,...(mode.value==='RECORDS'?{delegated:delegatedOnly.value}:{})}}
async function load(page=0) {
 const current = mode.value
 if (['SOURCE','STATS','ACCOUNTS'].includes(current)) return
 const query = params()
 await run(async (signal, fresh) => {
  detail.value = editor.value = null
  try {
   if (current === 'RECORDS') {
    const {data} = await http.get('/api/admin/teaching/workbench/records', {params:{...query,page},signal})
    if (fresh()) records.value = data
   } else {
    const {data} = await http.get('/api/admin/teaching/workbench/lessons', {params:query,signal})
    if (fresh()) lessons.value = data
   }
   if (fresh()) {
    appliedFilters.value = query
    filtersOpen.value = false
   }
  } catch (cause) {
   if (fresh()) retryPage.value = page
   throw cause
  }
 })
}
async function showMode(value) {
 filtersOpen.value = false
 if (mode.value !== value) {
  sourceConfigurationVisited.value = false
  clearModeResults()
 }
 mode.value = value
 detail.value = editor.value = null
 await load()
}
function onSourceConfigurationToggle(event) {
 if (event.currentTarget.open) sourceConfigurationVisited.value = true
}
async function chooseMode(value) {
 if (busy.value) return
 await showMode(value)
 if (route.name === 'zhongde-admin' && mode.value === value && route.query.mode !== value) {
  await router.replace({ query: { ...route.query, mode: value } })
 }
}
watch(() => route.query.mode, () => {
 if (route.name !== 'zhongde-admin') return
 const requested = adminWorkbenchQuery(route.query).mode
 if (mode.value === requested) return
 revision++
 controller?.abort()
 busy.value = false
 void showMode(requested)
})
async function inspectStudent(id){studentId.value=id;await chooseMode('STUDENT')}
async function recordKind(value){if(busy.value)return;delegatedOnly.value=value;await load(0)}
async function openLesson(lesson,page=0){await run(async(signal,fresh)=>{editor.value=null;clearPendingMarks();const {data}=await http.get(`/api/admin/teaching/workbench/lessons/${lesson.id}`,{params:{studentId:appliedFilters.value?.studentId,classId:appliedFilters.value?.classId,page},signal});if(fresh()){activeLesson.value=lesson;detail.value=data}})}
async function edit(row,status,forceTraceless=false){
 if(status){stageMark(row,status,forceTraceless);return}
 await run(async(signal,fresh)=>{const useTraceless=forceTraceless||tracelessMode.value;const {data}=await http.get(`/api/admin/teaching/lessons/${activeLesson.value.id}/correction`,{params:{studentId:row.student_id},signal});if(fresh()){editor.value={...data,previousStatus:data.status,status:data.status,studentId:row.student_id,name:row.student_name,reason:'',traceless:useTraceless,requestId:crypto.randomUUID()};await nextTick();if(fresh()){correctionReason.value?.focus({preventScroll:true});correctionReason.value?.scrollIntoView({block:'center',behavior:'auto'})}}})
}
async function persist(draft,signal,fresh){const traceless=draft.traceless===true;await http.post(`/api/admin/teaching/lessons/${activeLesson.value.id}/correction`,{studentId:draft.studentId,revision:draft.revision,previousStatus:draft.previousStatus,status:draft.status,reason:traceless?'':draft.reason,requestId:draft.requestId,traceless},{signal});if(fresh()){editor.value=null;notice.value=traceless?'已无痕修改签到结果（未写入点名记录）':'已保存，操作人：'+auth.user.username;const {data}=await http.get(`/api/admin/teaching/workbench/lessons/${activeLesson.value.id}`,{params:{studentId:appliedFilters.value?.studentId,classId:appliedFilters.value?.classId,page:detail.value.page},signal});if(fresh())detail.value=data}}
async function savePendingMarks(){
 const drafts=pendingList.value.map(item=>({...item,traceless:tracelessMode.value||item.traceless}))
 if(!drafts.length||!activeLesson.value)return
 const needsReason=drafts.some(item=>!item.traceless)
 const reasonText=batchReason.value.trim()||'管理员课堂点名或更正'
 await run(async(signal,fresh)=>{
  let savedCount=0
  for(const item of drafts){
   const {data}=await http.get(`/api/admin/teaching/lessons/${activeLesson.value.id}/correction`,{params:{studentId:item.studentId},signal})
   if(!fresh())return
   if(data.status!==item.previousStatus){
    throw new Error(`${item.name} 的考勤状态已变化，请核对后重新保存（已保存 ${savedCount} 人）`)
   }
   await http.post(`/api/admin/teaching/lessons/${activeLesson.value.id}/correction`,{
    studentId:item.studentId,
    revision:data.revision,
    previousStatus:data.status,
    status:item.status,
    reason:item.traceless?'':reasonText,
    requestId:item.requestId,
    traceless:item.traceless,
   },{signal})
   if(!fresh())return
   delete pendingMarks[item.studentId]
   savedCount++
  }
  const {data}=await http.get(`/api/admin/teaching/workbench/lessons/${activeLesson.value.id}`,{params:{studentId:appliedFilters.value?.studentId,classId:appliedFilters.value?.classId,page:detail.value.page},signal})
  if(fresh()){
   detail.value=data
   notice.value=needsReason?`已保存 ${savedCount} 项修改，操作人：${auth.user.username}`:`已无痕保存 ${savedCount} 项修改（未写入点名记录）`
  }
 })
}
async function deleteAuditRecord(row){
 if(!row?.id)return
 await run(async(signal,fresh)=>{
  await http.delete(`/api/admin/teaching/workbench/records/${row.id}`,{signal})
  if(!fresh())return
  deletingRecordId.value=''
  notice.value='已删除该条点名记录'
  const query=appliedFilters.value||params()
  const targetPage=records.value&&records.value.items.length===1&&records.value.page>0?records.value.page-1:(records.value?.page||0)
  const {data}=await http.get('/api/admin/teaching/workbench/records',{params:{...query,page:targetPage},signal})
  if(fresh())records.value=data
 })
}
async function save(){const draft=editor.value;if(!draft||(!draft.traceless&&!draft.reason.trim()))return;await run((signal,fresh)=>persist(draft,signal,fresh))}
const courseTime=v=>new Date(v).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})
const currentStudent=computed(()=>options.value.students.find(x=>x.id===appliedFilters.value?.studentId))
const filtersChanged=computed(()=>appliedFilters.value && JSON.stringify(params())!==JSON.stringify(appliedFilters.value))
async function openAnalyticsLesson(row){const day=chinaDate(new Date(row.starts_at));from.value=day;to.value=day;classId.value=row.class_id;teacherId.value='';studentId.value='';await chooseMode('TEACHER');const target=lessons.value.find(item=>item.id===row.lesson_id);if(target)await openLesson(target);else error.value='课次已变化，请重新读取'}
async function openAnalyticsRoster(payload){
 if(payload?.from&&payload?.to){from.value=payload.from;to.value=payload.to}
 classId.value=payload?.classId||''
 teacherId.value='';studentId.value=''
 await chooseMode('RECORDS')
}
watch(owner, () => {
 revision++
 controller?.abort()
 overviewController?.abort()
 busy.value = false
 clear()
 if (auth.user?.role !== 'ADMIN') return
 void readOverview()
 const currentOwner = owner.value
 const initialMode = mode.value
 void load().then(() => {
  if (owner.value !== currentOwner || mode.value !== initialMode) return
  const requested = lessons.value.find(item => item.id === entry.lessonId)
  if (requested) return openLesson(requested)
 })
}, {immediate:true,flush:'sync'})
watch(owner, (_owner, _previous, cleanup) => {
 const request = new AbortController()
 cleanup(() => request.abort())
 nightRollCallAvailable.value = false
 if (auth.user?.role === 'ADMIN') http.get('/api/teaching/access', { signal: request.signal }).then(({ data }) => {
  if (!request.signal.aborted) nightRollCallAvailable.value = data.nightRollCallEnabled === true
 }).catch(() => {})
}, { immediate: true })
onBeforeUnmount(()=>{revision++;controller?.abort();overviewController?.abort();clear()})
</script>
<template>
 <div class="admin-console-shell">
  <AdminConsoleBar active="teaching" :night-roll-call-available="nightRollCallAvailable" :return-timetable="returnTimetable" />
  <main class="admin-workbench">
   <section v-if="mode==='SOURCE'" class="academic-overview" aria-label="课程资料关联总览">
    <dl>
     <div><dt>课程已关联</dt><dd>{{ overview?.subjects ?? '—' }}<small>{{ overview?.teachingGroups ?? '—' }} 个教学班</small></dd></div>
     <div><dt>课表安排</dt><dd>{{ overview?.arrangements ?? '—' }}<small>{{ overview?.formalClasses ?? '—' }} 个开放班级</small></dd></div>
     <div><dt>在班学生</dt><dd>{{ overview?.activeStudents ?? '—' }}<small>含未注册名单</small></dd></div>
     <div><dt>任课档案</dt><dd>{{ overview?.teacherProfiles ?? '—' }}<small>{{ overview?.teacherAccountMappings ?? '—' }} 个账号已核验</small></dd></div>
    </dl>
   </section>
   <div class="workbench-layout">
    <nav class="mobile-role-navigation" aria-label="切换业务">
     <button v-for="item in modes" :key="item.id" type="button" :aria-pressed="mode===item.id" :disabled="busy" @click="chooseMode(item.id)">
      {{ item.label }}
     </button>
    </nav>
    <div class="desktop-role-navigation">
     <nav class="role-navigation" aria-label="管理员业务视图">
      <button v-for="item in modes" :key="item.id" type="button" :aria-pressed="mode===item.id" :disabled="busy" @click="chooseMode(item.id)">
       <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="item.icon"/></svg>
       <span>{{ item.label }}</span>
      </button>
      <div v-if="overview && mode!=='STATS'" class="publication-state"><span>已发布 {{ overview.formalLessons }} 课次</span></div>
     </nav>
    </div>
    <div class="workbench-stage" :aria-busy="busy">
     <p v-if="overviewError" role="alert" class="workspace-feedback">{{ overviewError }} <button type="button" @click="readOverview">重新读取概况</button></p>
     <p v-if="error" role="alert" class="workspace-feedback">{{ error }} <button v-if="retryPage !== null" type="button" :disabled="busy" @click="load(retryPage)">重新读取记录</button></p><p v-if="notice" role="status" class="workspace-feedback">{{ notice }}</p>
     <template v-if="mode==='SOURCE'">
      <TeachingSourceCatalogPanel :owner="auth.user?.role==='ADMIN'?owner:''" :classes="options.classes" @student="inspectStudent"/>
      <details v-if="auth.user?.role==='ADMIN'" class="source-configuration" @toggle="onSourceConfigurationToggle">
       <summary>原表核验与实名发布</summary>
       <TeachingIntakePanel v-if="sourceConfigurationVisited"/>
      </details>
     </template>
     <TeachingActivationPanel v-else-if="mode==='ACCOUNTS'" :owner="auth.user?.role==='ADMIN'?owner:''"/>
     <template v-else>
      <header class="stage-title" :class="{'statistics-stage-title':mode==='STATS'}"><div><h2>{{ currentMode?.label }}</h2></div><span v-if="mode==='TEACHER'">按课表教师或实名账号筛选</span></header>
      <TeachingAnalyticsPanel v-if="mode==='STATS'" :owner="auth.user?.role==='ADMIN'?owner:''" view="ADMIN" @lesson="openAnalyticsLesson" @roster="openAnalyticsRoster"/>
      <template v-else>
      <div class="record-query-toolbar"><span>{{appliedFilters?.from||from}} — {{appliedFilters?.to||to}}<small>{{options.classes.find(item=>item.id===appliedFilters?.classId)?.name||'全部班级'}}</small></span><button type="button" aria-controls="workbench-record-filters" :aria-expanded="filtersOpen" :disabled="busy" @click="filtersOpen=!filtersOpen">筛选{{filtersChanged?' · 未应用':''}}</button></div>
      <form v-show="filtersOpen" id="workbench-record-filters" class="filters" @submit.prevent="load(0)"><label>课程日期 · 从<DateField v-model="from" aria-label="课程开始日期" required :disabled="busy" /></label><label>至<DateField v-model="to" aria-label="课程结束日期" :min="from" :max="addDays(from,30)" required :disabled="busy" /></label><label>班级<SelectField v-model="classId" :disabled="busy"><option value="">全部班级</option><option v-for="item in options.classes" :key="item.id" :value="item.id">{{ item.name }} · {{ item.members }}人</option></SelectField></label><label v-if="['TEACHER','RECORDS'].includes(mode)">任课教师<SelectField v-model="teacherId" :disabled="busy"><option value="">全部教师</option><optgroup v-if="options.sourceTeachers?.length" label="课表教师"><option v-for="item in options.sourceTeachers" :key="item.id" :value="`source:${item.id}`">{{ item.label }}</option></optgroup><option v-for="item in options.teachers" :key="item.id" :value="item.id">{{ item.nickname || item.username }} · {{ item.username }}</option></SelectField></label><label v-if="mode==='STUDENT'">学生<SelectField v-model="studentId" :disabled="busy"><option value="">全部学生</option><option v-for="item in options.students" :key="item.id" :value="item.id">{{ item.class_name }} · {{ item.name }} · {{ sourceText(item.student_number,'学号待核对') }}</option></SelectField></label><button type="submit" :disabled="busy">查看</button></form>
      <p v-if="filtersChanged" class="query-notice" role="status">筛选已调整，点“查看”更新。</p><p v-if="currentStudent && mode==='STUDENT'" class="student-context">{{ currentStudent.name }} · {{ currentStudent.class_name }} · {{ currentStudent.user_id?'账号已绑定':'账号待绑定' }}<span v-if="currentStudent.status==='transfer_out'"> · 已转出</span></p>
      <template v-if="mode==='RECORDS'"><div class="record-kind" aria-label="点名记录范围"><button :aria-pressed="!delegatedOnly" :disabled="busy" @click="recordKind(false)">总记录</button><button :aria-pressed="delegatedOnly" :disabled="busy" @click="recordKind(true)">代点名记录（仅管理员可见）</button><span v-if="records">{{ records.total }} 条</span></div><p v-if="records && !records.items.length" class="empty-records">所选范围暂无{{ delegatedOnly?'代点名':'点名' }}记录。</p><ol v-if="records" class="audit-records"><li v-for="row in records.items" :key="row.id"><header><strong>{{ row.course }}</strong><span>{{ row.delegated?'代点名 / 更正':'任课教师操作' }}</span></header><p>{{ row.teacher }} · {{ row.class_name }} · {{ courseTime(row.starts_at) }}</p><div><strong>{{ row.student_name }}</strong><span>{{ ATTENDANCE_STATUSES[row.old_status] }} → {{ ATTENDANCE_STATUSES[row.new_status] }}</span></div><footer><span>操作人 {{ row.actor_name }}</span><div class="audit-footer-right"><time>{{ courseTime(row.recorded_at) }}</time><template v-if="deletingRecordId===row.id"><button type="button" class="audit-delete-confirm" :disabled="busy" @click="deleteAuditRecord(row)">确认删除</button><button type="button" class="audit-delete-cancel" :disabled="busy" @click="deletingRecordId=''">取消</button></template><button v-else type="button" class="audit-delete-btn" :disabled="busy" @click="deletingRecordId=row.id">删除记录</button></div></footer><small>{{ row.reason || '首次点名' }}</small></li></ol><nav v-if="records?.totalPages>1" class="pages" aria-label="点名记录分页"><button :disabled="busy||records.page===0" @click="load(records.page-1)">上一页</button><span>{{ records.page+1 }} / {{ records.totalPages }}</span><button :disabled="busy||records.page+1>=records.totalPages" @click="load(records.page+1)">下一页</button></nav></template>
      <template v-else><section v-if="appliedFilters && !lessons.length && !busy && !error" class="empty-state"><svg viewBox="0 0 48 48" aria-hidden="true"><path d="M10 10h28v30H10zM10 18h28M17 6v8m14-8v8M17 25h14m-14 7h8"/></svg><h3>此范围暂无正式课次</h3><p>请调整日期或班级筛选，也可以到课程关联核对课表和名单。</p><button type="button" @click="chooseMode('SOURCE')">查看课程关联</button></section><ul class="lesson-list"><li v-for="item in lessons" :key="item.id"><button :class="{ 'is-active': activeLesson?.id === item.id }" :disabled="busy" @click="openLesson(item)"><strong>{{ item.course }}</strong><span>{{ item.teacher }} · {{ item.class_name }}</span><small v-if="!item.teacher_id">管理员可点名 · 教师账号待绑定</small><small>{{ courseTime(item.starts_at) }} · {{ item.room }}{{ item.cancelled?' · 已取消':'' }}</small></button></li></ul>
       <section v-if="detail" class="rollcall" :class="{ 'is-traceless': tracelessMode }"><div class="rollcall-head"><div><h2>{{ activeLesson.course }}</h2><p>{{ activeLesson.teacher }} · {{ detail.total }}人 · {{ tracelessMode ? '无痕调整模式（点击仅暂存，保存后生效且不写记录）' : '点选仅暂存，核对无误后点击下方“保存修改”' }}</p></div><button type="button" class="traceless-toggle" :aria-pressed="tracelessMode" :disabled="busy" @click="tracelessMode=!tracelessMode;editor=null">{{ tracelessMode ? '无痕修改：已开启' : '开启无痕修改' }}</button></div><form v-if="editor" class="correction" @submit.prevent="save"><strong>{{ editor.name }} · {{ ATTENDANCE_STATUSES[editor.previousStatus] }}</strong><label>更正为<SelectField v-model="editor.status" :disabled="busy"><option v-for="(label,key) in ATTENDANCE_STATUSES" :key="key" :value="key">{{ label }}</option></SelectField></label><label v-if="!editor.traceless">操作原因<input ref="correctionReason" v-model="editor.reason" required maxlength="300" :disabled="busy"></label><label class="traceless-option"><input v-model="editor.traceless" type="checkbox" :disabled="busy"> 无痕修改（不写点名记录）</label><button type="submit" :disabled="busy||(!editor.traceless&&!editor.reason.trim())">{{ editor.traceless ? '无痕保存' : '确认保存并留痕' }}</button><button type="button" :disabled="busy" @click="editor=null">取消</button></form><ul class="member-list"><li v-for="row in detail.items" :key="row.student_id" :class="{'is-approved-leave':row.leave_approved,'is-draft-dirty':isRowDirty(row)}"><div><div class="member-name-line"><strong>{{ row.student_name }}</strong><em v-if="isRowDirty(row)" class="draft-pill">待保存</em></div><small>{{ sourceText(row.student_number,'学号待核对') }} · {{ row.class_name }}</small><span>{{ row.leave_approved?'请假已获批':ATTENDANCE_STATUSES[effectiveStatus(row)] }}<template v-if="isRowDirty(row)">（原：{{ ATTENDANCE_STATUSES[row.status] }}）</template></span></div><div v-if="tracelessMode" class="mark-actions mark-actions-traceless"><button v-for="choice in tracelessOptions" :key="choice.value" type="button" :disabled="busy" :aria-pressed="effectiveStatus(row)===choice.value" :aria-label="`${row.student_name}：无痕改为${choice.label}`" @click="stageMark(row,choice.value,true)">{{ choice.label }}</button><button v-if="isRowDirty(row)" type="button" class="mark-revert-btn" :disabled="busy" @click="revertMark(row.student_id)">还原</button></div><div v-else-if="mode==='TEACHER'" class="mark-actions"><button v-for="choice in instantOptions" :key="choice.value" type="button" :disabled="busy||!!row.leave_approved" :aria-pressed="effectiveStatus(row)===choice.value" :aria-label="`${row.student_name}：${choice.label}`" @click="stageMark(row,choice.value)">{{ choice.label }}</button><button v-if="isRowDirty(row)" type="button" class="mark-revert-btn" :disabled="busy" @click="revertMark(row.student_id)">还原</button></div><button v-else type="button" :disabled="busy" @click="edit(row)">更正</button></li></ul><div v-if="pendingCount>0" class="apple-draft-bar" role="region" aria-label="保存点名修改"><div class="apple-draft-summary"><strong>已暂存 {{ pendingCount }} 项修改</strong><span>{{ tracelessMode ? '本次将无痕保存，不写入点名记录' : '点击“保存修改”后统一写入考勤' }}</span></div><div class="apple-draft-controls"><input v-if="!tracelessMode" v-model="batchReason" type="text" maxlength="200" placeholder="操作说明（默认：管理员课堂点名或更正）" :disabled="busy" aria-label="批量保存原因" /><button type="button" class="apple-draft-discard" :disabled="busy" @click="clearPendingMarks">放弃修改</button><button type="button" class="apple-draft-save" :disabled="busy" @click="savePendingMarks">{{ busy ? '保存中…' : tracelessMode ? `无痕保存 (${pendingCount})` : `保存修改 (${pendingCount})` }}</button></div></div><div v-if="detail.total>50" class="pages"><button :disabled="busy||detail.page===0" @click="openLesson(activeLesson,detail.page-1)">上一页</button><span>{{ detail.page+1 }} / {{ Math.ceil(detail.total/50) }}</span><button :disabled="busy||(detail.page+1)*50>=detail.total" @click="openLesson(activeLesson,detail.page+1)">下一页</button></div></section>
      </template>
      </template>
     </template>
    </div>
   </div>
  </main>
 </div>
</template>
<style scoped>
.admin-console-shell {
  min-height: 100svh;
  background: #f5f5f7;
  color: #1d1d1f;
  font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "PingFang SC", "Helvetica Neue", sans-serif;
}
.admin-workbench {
  --night-bg: #f5f5f7;
  --night-panel: #ffffff;
  --night-field: #ffffff;
  --night-ink: #1d1d1f;
  --night-muted: #6e6e73;
  --night-line: rgba(0, 0, 0, 0.07);
  --night-accent: #3075c3;
  --night-error: #d70015;
  --assistant-ink: #1d1d1f;
  --assistant-muted: #6e6e73;
  --assistant-line: rgba(0, 0, 0, 0.07);
  --assistant-accent: #3075c3;
  --assistant-accent-hover: #2763a8;
  --assistant-soft: rgba(48, 117, 195, 0.1);
  --assistant-panel: #f5f5f7;
  --assistant-surface: #ffffff;
  --page-paper: #f5f5f7;
  --page-ink: #1d1d1f;
  --page-muted: #6e6e73;
  --page-line: rgba(0, 0, 0, 0.07);
  --page-accent: #3075c3;
  --page-soft: rgba(48, 117, 195, 0.1);
  --an-color-scheme: light;
  color-scheme: light;
  min-width: 0;
  width: 100%;
  max-width: 1320px;
  margin: 0 auto;
  padding: clamp(18px, 2.5vw, 28px);
  color: var(--night-ink);
  box-sizing: border-box;
}
.admin-workbench * { box-sizing: border-box; }
.academic-overview {
  background: #ffffff;
  border: 1px solid var(--night-line);
  border-radius: 16px;
  padding: 20px 24px;
  margin-bottom: 22px;
}
.academic-overview dl {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 20px;
  width: 100%;
  margin: 0;
}
.academic-overview dl > div {
  padding-left: 18px;
  border-left: 1px solid #ebeff5;
}
.academic-overview dl > div:first-child {
  padding-left: 0;
  border-left: 0;
}
.academic-overview dt {
  font-size: 12px;
  font-weight: 560;
  color: var(--night-muted);
}
.academic-overview dd {
  margin: 6px 0 0;
  font-size: 30px;
  line-height: 1.05;
  font-weight: 620;
  letter-spacing: -0.03em;
  font-variant-numeric: tabular-nums;
  color: var(--night-ink);
}
.academic-overview dd small {
  display: block;
  margin-top: 6px;
  font-size: 12px;
  font-weight: 450;
  letter-spacing: 0;
  color: var(--night-muted);
}
.workbench-layout {
  display: grid;
  grid-template-columns: 184px minmax(0, 1fr);
  gap: 24px;
  align-items: start;
}
.role-navigation {
  display: flex;
  flex-direction: column;
  gap: 4px;
  position: sticky;
  top: 76px;
  padding: 8px;
  background: #ffffff;
  border: 1px solid var(--night-line);
  border-radius: 14px;
}
.admin-workbench button,
.admin-workbench input,
.admin-workbench select {
  font: inherit;
  min-height: 44px;
  min-width: 0;
  max-width: 100%;
  padding: 9px 12px;
  border: 1px solid var(--night-line);
  border-radius: 10px;
  background: var(--night-field);
  color: var(--night-ink);
}
.admin-workbench button { cursor: pointer; }
.admin-workbench button:disabled { opacity: .5; cursor: wait; }
.admin-workbench :focus-visible { outline: 2px solid var(--night-accent); outline-offset: 2px; }
.role-navigation button {
  display: flex;
  align-items: center;
  gap: 10px;
  text-align: left;
  background: transparent;
  border-color: transparent;
  color: var(--night-muted);
  font-size: 13.5px;
  font-weight: 520;
  padding: 10px 12px;
  border-radius: 10px;
}
.role-navigation button:hover {
  background: #f3f6fa;
  color: var(--night-ink);
}
.role-navigation button svg {
  width: 18px;
  height: 18px;
  flex-shrink: 0;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.6;
  stroke-linecap: round;
  stroke-linejoin: round;
}
.role-navigation button[aria-pressed=true] {
  color: var(--night-accent);
  background: var(--assistant-soft);
  border-color: transparent;
  font-weight: 620;
}
.publication-state {
  margin-top: 8px;
  padding: 10px 12px 4px;
  border-top: 1px solid #edf0f5;
  color: var(--night-muted);
  font-size: 12px;
}
.workbench-stage { min-width: 0; }
.source-configuration {
  border-top: 1px solid var(--night-line);
  margin-top: 22px;
  padding-top: 12px;
}
.source-configuration > summary {
  min-height: 44px;
  align-content: center;
  color: var(--night-muted);
  cursor: pointer;
  font-size: 13px;
  font-weight: 560;
}
.stage-title {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  align-items: baseline;
  margin-bottom: 16px;
}
.stage-title h2 {
  font-size: 20px;
  font-weight: 640;
  letter-spacing: -0.02em;
  margin: 0;
  color: var(--night-ink);
}
.stage-title > span { font-size: 12px; color: var(--night-muted); }
.filters {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
  padding: 16px;
  background: #ffffff;
  border: 1px solid var(--night-line);
  border-radius: 14px;
  margin-bottom: 14px;
}
.filters label, .correction label {
  display: grid;
  gap: 6px;
  font-size: 12px;
  font-weight: 550;
  color: var(--night-muted);
}
.filters input, .filters select, .correction input, .correction select { font-size: 15px; }
.filters > button,
.correction > button[type=submit] {
  background: var(--night-accent);
  color: #ffffff;
  border-color: transparent;
  font-weight: 600;
  align-self: end;
}
.lesson-list, .member-list, .stat-list, .audit-records { list-style: none; padding: 0; margin: 0; }
.lesson-list {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
  gap: 10px;
  margin-top: 12px;
}
.lesson-list button {
  width: 100%;
  display: grid;
  gap: 6px;
  text-align: left;
  padding: 16px;
  background: #ffffff;
  border: 1px solid var(--night-line);
  border-radius: 14px;
}
.lesson-list button:hover { border-color: #b7c4d4; }
.lesson-list button.is-active {
  border-color: var(--night-accent);
  background: #f4fbf8;
}
.lesson-list span, .lesson-list small, .member-list small {
  font-size: 12px;
  color: var(--night-muted);
  line-height: 1.5;
}
.rollcall {
  margin-top: 20px;
  padding: 20px;
  background: #ffffff;
  border: 1px solid var(--night-line);
  border-radius: 16px;
}
.rollcall.is-traceless {
  border-color: #f0b429;
  box-shadow: 0 0 0 3px rgba(240, 180, 41, 0.14);
}
.rollcall-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: 14px;
  border-bottom: 1px solid #edf0f5;
}
.rollcall-head h2 { margin: 0; font-size: 18px; font-weight: 640; }
.rollcall-head p { margin: 4px 0 0; font-size: 12.5px; color: var(--night-muted); }
.traceless-toggle {
  white-space: nowrap;
  font-size: 13px;
  font-weight: 580;
  padding: 0 14px;
  background: #f8fafc;
}
.traceless-toggle[aria-pressed=true] {
  border-color: #d97706;
  color: #92400e;
  background: #fef3c7;
}
.member-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 13px 10px;
  border-bottom: 1px solid rgba(0, 0, 0, 0.06);
  border-radius: 12px;
  transition: background-color 140ms ease;
}
.member-list li.is-draft-dirty {
  background: #f5f9ff;
}
.member-list li:last-child { border-bottom: 0; }
.member-list li > div:first-child { display: grid; gap: 4px; }
.member-name-line { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.draft-pill {
  font-style: normal;
  font-size: 11px;
  font-weight: 650;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(48, 117, 195, 0.12);
  color: #3075c3;
}
.member-list strong { font-size: 14.5px; color: var(--night-ink); }
.member-list li > div > span { font-size: 12px; font-weight: 560; color: var(--night-accent); }
.mark-actions, .pages { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; }
.mark-actions button {
  min-height: 38px;
  padding: 6px 12px;
  font-size: 13px;
  border-radius: 10px;
  background: #f5f5f7;
  color: #3a3a3c;
  border-color: rgba(0, 0, 0, 0.07);
}
.mark-actions button:hover:not(:disabled):not([aria-pressed=true]) {
  background: #e9e9ee;
  color: #1d1d1f;
}
.mark-actions button[aria-pressed=true] {
  background: #3075c3;
  color: #ffffff;
  border-color: #3075c3;
  font-weight: 600;
}
.mark-actions-traceless button[aria-pressed=true] {
  background: #ff9500;
  border-color: #ff9500;
  color: #ffffff;
}
.mark-actions .mark-revert-btn {
  background: transparent;
  border: 1px dashed rgba(48, 117, 195, 0.35);
  color: #3075c3;
  font-size: 12.5px;
}
.apple-draft-bar {
  position: sticky;
  bottom: 14px;
  z-index: 15;
  margin-top: 18px;
  padding: 14px 18px;
  border-radius: 16px;
  border: 1px solid rgba(0, 0, 0, 0.09);
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: saturate(180%) blur(20px);
  -webkit-backdrop-filter: saturate(180%) blur(20px);
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.08);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px 16px;
  flex-wrap: wrap;
}
.apple-draft-summary {
  display: grid;
  gap: 2px;
}
.apple-draft-summary strong {
  font-size: 14.5px;
  font-weight: 650;
  color: #1d1d1f;
}
.apple-draft-summary span {
  font-size: 12px;
  color: #6e6e73;
}
.apple-draft-controls {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  flex: 1 1 280px;
  justify-content: flex-end;
}
.apple-draft-controls input {
  flex: 1 1 180px;
  min-height: 40px;
  border-radius: 10px;
  background: #f5f5f7;
  font-size: 13.5px;
}
.apple-draft-discard {
  min-height: 40px !important;
  padding: 0 14px !important;
  border-radius: 10px !important;
  background: #f2f2f7 !important;
  border-color: transparent !important;
  color: #1d1d1f !important;
  font-weight: 560;
}
.apple-draft-save {
  min-height: 40px !important;
  padding: 0 18px !important;
  border-radius: 10px !important;
  background: #3075c3 !important;
  border-color: transparent !important;
  color: #ffffff !important;
  font-weight: 620;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
}
.apple-draft-save:hover:not(:disabled) {
  background: #2763a8 !important;
}
.audit-footer-right {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.audit-delete-btn,
.audit-delete-confirm,
.audit-delete-cancel {
  min-height: 30px !important;
  padding: 2px 10px !important;
  border-radius: 999px !important;
  font-size: 12px !important;
  font-weight: 580;
}
.audit-delete-btn {
  border-color: rgba(215, 0, 21, 0.22) !important;
  background: rgba(255, 59, 48, 0.06) !important;
  color: #d70015 !important;
}
.audit-delete-confirm {
  border-color: transparent !important;
  background: #d70015 !important;
  color: #ffffff !important;
}
.audit-delete-cancel {
  background: #f2f2f7 !important;
  border-color: transparent !important;
  color: #3a3a3c !important;
}
.correction {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  padding: 16px;
  margin-top: 14px;
  background: #f8fafc;
  border: 1px solid var(--night-line);
  border-radius: 12px;
  align-items: end;
}
.correction > strong { font-size: 14px; width: 100%; }
.traceless-option {
  display: inline-flex !important;
  align-items: center;
  gap: 6px;
  cursor: pointer;
  min-height: 44px;
  color: var(--night-ink) !important;
}
.traceless-option input { min-height: auto; width: 16px; height: 16px; padding: 0; }
.query-notice, .student-context, .empty-records {
  font-size: 13px;
  color: var(--night-muted);
  line-height: 1.7;
  margin: 10px 0;
}
.empty-state {
  display: grid;
  justify-items: start;
  gap: 10px;
  padding: 32px 24px;
  background: #ffffff;
  border: 1px dashed #cfd7e3;
  border-radius: 16px;
  margin: 16px 0;
}
.empty-state svg { width: 36px; height: 36px; fill: none; stroke: var(--night-accent); stroke-width: 1.5; }
.empty-state h3 { font-size: 17px; margin: 0; }
.empty-state p { font-size: 13px; color: var(--night-muted); margin: 0; line-height: 1.6; }
.empty-state button {
  margin-top: 4px;
  background: var(--night-accent);
  color: #ffffff;
  border-color: transparent;
}
.record-kind { display: flex; gap: 8px; align-items: center; margin: 14px 0; }
.record-kind button { min-height: 38px; padding: 6px 14px; font-size: 13px; }
.record-kind button[aria-pressed=true] {
  border-color: var(--night-accent);
  background: var(--assistant-soft);
  color: var(--night-accent);
  font-weight: 600;
}
.record-kind > span { font-size: 12px; color: var(--night-muted); margin-left: auto; }
.audit-records li {
  padding: 16px 18px;
  background: #ffffff;
  border: 1px solid var(--night-line);
  border-radius: 14px;
  margin: 10px 0;
}
.audit-records header, .audit-records li > div, .audit-records footer {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.audit-records header > span { font-size: 12px; font-weight: 560; color: var(--night-accent); }
.audit-records p, .audit-records footer, .audit-records small {
  font-size: 12.5px;
  color: var(--night-muted);
  line-height: 1.6;
}
.audit-records li > div { font-size: 14px; margin: 10px 0; }
.audit-records footer { padding-top: 10px; border-top: 1px solid #eef1f6; }
.workspace-feedback {
  font-size: 13px;
  padding: 12px 14px;
  margin: 0 0 14px;
  border: 1px solid #cce3d8;
  border-radius: 12px;
  background: #edf7f2;
  color: #145242;
}
.workspace-feedback[role=alert] {
  background: #fef2f2;
  border-color: #f3c4c4;
  color: #a61b1b;
}
.filters > label { min-width: 0; }
.filters :deep(.date-field) { width: 100%; min-width: 0; border-color: var(--night-line); background: #fff; color: var(--night-ink); }
.filters :deep(.date-field input) { color: var(--night-ink); }
.filters :deep(.date-trigger) { color: var(--night-accent); }
/* Child panel light-surface harmonization */
.admin-workbench :deep(.catalog-query) { padding: 16px; background: #ffffff; border: 1px solid var(--night-line); border-radius: 14px; }
.admin-workbench :deep(.catalog-query > button) { background: var(--night-accent); color: #ffffff; border-color: transparent; }
.admin-workbench :deep(.catalog-cards button) { background: #ffffff; border: 1px solid var(--night-line); border-radius: 14px; box-shadow: none; }
.admin-workbench :deep(.catalog-cards button:hover) { border-color: var(--night-accent); }
.admin-workbench :deep(.catalog-cards h3) { color: var(--night-ink); font-size: 17px; }
.admin-workbench :deep(.catalog-code),
.admin-workbench :deep(.catalog-cards p),
.admin-workbench :deep(.catalog-cards footer small),
.admin-workbench :deep(.catalog-cards footer > span),
.admin-workbench :deep(.roster-total span),
.admin-workbench :deep(.source-schedule p),
.admin-workbench :deep(.source-schedule small),
.admin-workbench :deep(.source-students header span),
.admin-workbench :deep(.source-students small),
.admin-workbench :deep(.catalog-empty) { color: var(--night-muted); }
.admin-workbench :deep(.catalog-cards footer),
.admin-workbench :deep(.source-students li + li) { border-color: #eef1f6; }
.admin-workbench :deep(.catalog-error) { color: var(--night-error); }
.admin-workbench :deep(.activation-workspace) { background: #ffffff; border: 1px solid var(--night-line); border-radius: 16px; }
.admin-workbench :deep(.teaching-analytics) { --an-bg: #ffffff; --an-ink: var(--night-ink); --an-muted: var(--night-muted); --an-line: var(--night-line); --an-accent: var(--night-accent); }
.mobile-role-navigation { display: none; }
.desktop-role-navigation { display: contents; }
@media (max-width: 1020px) {
  .academic-overview dl { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .academic-overview dl > div { padding-left: 0; border-left: 0; }
  .workbench-layout { grid-template-columns: 160px minmax(0, 1fr); gap: 18px; }
}
@media (max-width: 720px) {
  .admin-workbench { padding: 14px 14px 40px; }
  .workbench-layout { display: block; }
  .desktop-role-navigation, .statistics-stage-title { display: none; }
  .mobile-role-navigation {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 4px;
    padding: 4px;
    margin-bottom: 14px;
    border-radius: 13px;
    background: #ebebf0;
    border: 1px solid rgba(0, 0, 0, 0.05);
  }
  .mobile-role-navigation button {
    min-height: 36px;
    padding: 6px 4px;
    border: 0;
    border-radius: 9px;
    background: transparent;
    color: var(--night-muted);
    font-size: 13px;
    font-weight: 540;
    text-align: center;
    white-space: nowrap;
    box-shadow: none;
  }
  .mobile-role-navigation button[aria-pressed=true] {
    background: #ffffff;
    color: var(--night-ink);
    font-weight: 620;
    box-shadow: 0 1px 3px rgba(0, 0, 0, 0.08);
  }
  .filters { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); padding: 14px; }
  .filters label:nth-child(n+3), .filters > button { grid-column: 1 / -1; }
  .member-list li { display: block; }
  .mark-actions { margin-top: 10px; }
  .mark-actions button { flex: 1 1 auto; min-height: 44px; }
  .correction { display: grid; grid-template-columns: minmax(0, 1fr); }
  .lesson-list { grid-template-columns: minmax(0, 1fr); }
}
@media (prefers-reduced-motion: no-preference) {
  .admin-workbench button { transition: background-color .14s ease, border-color .14s ease, color .14s ease; }
}
@media (prefers-reduced-motion: reduce) {
  * { transition: none !important; scroll-behavior: auto !important; }
}
</style>
