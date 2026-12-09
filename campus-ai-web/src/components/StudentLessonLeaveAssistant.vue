<script setup>
import {computed,reactive,ref,useId,watch,onBeforeUnmount} from 'vue'
import {readTeachingLessonsPage} from '@/api/teaching'
import {validatedLessonPage} from '@/utils/teaching'
import {addDays,chinaDate} from '@/utils/timetable'
import {useUnsavedChanges} from '@/utils/useUnsavedChanges'
import CourseAttendancePanel from './CourseAttendancePanel.vue'
const props=defineProps({owner:{type:String,required:true},query:{type:Object,required:true},disabled:Boolean,standalone:Boolean}),emit=defineEmits(['lock','busy','dirty','updated'])
const state=reactive({data:null,range:'',searchedNextWeek:false,loading:false,error:''}),from=ref(props.query.from),to=ref(props.query.to),selected=ref(null),search=ref(''),childBusy=ref(false),childDirty=ref(false)
const busy=computed(()=>state.loading||childBusy.value)
const locked=computed(()=>busy.value||childDirty.value)
const filterId=useId()
const filtersOpen=ref(!props.standalone)
const lessons=computed(()=>state.data?.items.filter(row=>!row.cancelled&&Date.parse(row.endsAt)>Date.now())||[])
let controller,version=0,disposed=false
useUnsavedChanges(()=>childDirty.value,()=>childBusy.value||state.loading)
watch(locked,value=>emit('lock',value),{flush:'sync'})
watch(busy,value=>emit('busy',value),{flush:'sync'})
watch(childDirty,value=>emit('dirty',value),{flush:'sync'})
async function load(page=0){
  if(props.disabled||locked.value||!props.owner)return
  if(!from.value||!to.value||to.value<from.value||(Date.parse(to.value)-Date.parse(from.value))/86400000>30){state.error='选择开始和结束日期，一次最多31天。';return}
  controller?.abort();controller=new AbortController();const run=++version,owner=props.owner;state.loading=true;state.error=''
  try{
    const {data}=await readTeachingLessonsPage('STUDENT',from.value,to.value,controller.signal,page,search.value.trim())
    if(run!==version||owner!==props.owner||disposed)return
    state.data=validatedLessonPage(data,page)
    state.range=from.value===to.value?from.value:from.value+' 至 '+to.value
    state.searchedNextWeek=from.value===chinaDate()&&to.value===addDays(from.value,6)&&!search.value.trim()
  }
  catch(error){if(run===version&&!disposed){state.data=null;state.error=error.response?.data?.message||error.message||'课程没有读到，重试一下。'}}
  finally{if(run===version&&!disposed)state.loading=false}
}
const time=value=>new Intl.DateTimeFormat('zh-CN',{timeZone:'Asia/Shanghai',month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit',hour12:false}).format(new Date(value))
function nextSevenDays(){
  if(props.disabled||locked.value)return
  from.value=chinaDate()
  to.value=addDays(from.value,6)
  search.value=''
  void load()
}
watch(()=>props.owner,()=>{version++;controller?.abort();state.data=null;state.range='';state.searchedNextWeek=false;state.loading=false;state.error='';selected.value=null;childBusy.value=false;childDirty.value=false;if(props.owner&&!props.query.clarification)load()},{immediate:true,flush:'sync'})
onBeforeUnmount(()=>{disposed=true;version++;controller?.abort();emit('lock',false);emit('busy',false);emit('dirty',false)})
</script>
<template>
  <section class="student-lesson-leave" :class="standalone?'standalone-leave':'student-leave'" :aria-label="standalone?'按课程请假':'在对话中申请请假'" :aria-busy="state.loading">
    <p v-if="query.clarification" role="alert">{{query.clarification}}</p>
    <template v-else>
      <template v-if="!selected">
        <div v-if="standalone" class="leave-pick-heading">
          <div><h2>选择请假课程</h2><p>{{ state.range ? state.range + ' · ' : '' }}主专业辅导员审批</p></div>
          <button type="button" :aria-expanded="filtersOpen" :aria-controls="filterId" :disabled="disabled||locked" @click="filtersOpen=!filtersOpen">
            {{ filtersOpen ? '收起筛选' : '筛选课程' }}
            <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m5 8 5 5 5-5"/></svg>
          </button>
        </div>
        <p v-else>选择课程并填写假别和原因，提交后由主专业辅导员审批。</p>
        <div v-show="filtersOpen" :id="filterId" role="search" aria-label="请假课程筛选">
          <form class="leave-search" @submit.prevent="load()">
            <label>开始日期<DateField v-model="from" name="from" aria-label="请假课程开始日期" required :disabled="disabled||locked" /></label>
            <label>结束日期<DateField v-model="to" name="to" aria-label="请假课程结束日期" required :disabled="disabled||locked" /></label>
            <label class="course-search">课程名（选填）<input v-model="search" name="course" type="search" maxlength="100" :disabled="disabled||locked" /></label>
            <button type="submit" :disabled="disabled||locked">{{state.loading?'查找中…':'查找'}}</button>
          </form>
        </div>
        <p v-if="state.error" role="alert" class="leave-error">{{state.error}} <RouterLink to="/account#student-identity">核对学籍 →</RouterLink></p>
        <p v-else-if="state.loading" role="status">正在读取课程…</p>
        <div v-else-if="state.data&&!lessons.length" class="leave-empty">
          <p role="status">所选日期暂无可请假的课程</p>
          <button v-if="standalone&&!state.searchedNextWeek" type="button" :disabled="disabled||locked" @click="nextSevenDays">查未来 7 天</button>
        </div>
        <ul v-if="lessons.length" class="leave-course-list"><li v-for="lesson in lessons" :key="lesson.id"><button type="button" :disabled="disabled||locked" @click="selected=lesson"><span><strong>{{lesson.course}}</strong><small>{{time(lesson.startsAt)}} — {{time(lesson.endsAt)}}</small></span><span aria-hidden="true">选择 →</span></button></li></ul>
        <nav v-if="state.data?.totalPages>1" aria-label="请假课程分页"><button :disabled="disabled||locked||!state.data.page" @click="load(state.data.page-1)">上一页</button><span>{{state.data.page+1}} / {{state.data.totalPages}}</span><button :disabled="disabled||locked||state.data.page+1>=state.data.totalPages" @click="load(state.data.page+1)">下一页</button></nav>
      </template>
      <template v-else>
        <header><div><strong>{{selected.course}}</strong><p>{{time(selected.startsAt)}} — {{time(selected.endsAt)}}</p></div><button type="button" :disabled="disabled||locked" @click="selected=null">换一节</button></header>
        <CourseAttendancePanel :owner="owner" :lesson-id="selected.id" :disabled="disabled" initial-leave :initial-leave-type="query.leaveType" @busy="childBusy=$event" @dirty="childDirty=$event" @updated="emit('updated')" />
      </template>
    </template>
  </section>
</template>
<style scoped>
.student-lesson-leave { margin:14px 0; color:var(--assistant-ink); font-size:14px; line-height:1.6; container-type:inline-size; }
p { margin:8px 0; }
.leave-search { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:10px; margin-block:14px; }
label { display:grid; gap:5px; min-width:0; font-size:12px; color:var(--assistant-muted); }
input {
  box-sizing:border-box;
  width:100%;
  min-width:0;
  min-height:44px;
  padding:8px 10px;
  border:1px solid var(--control-line);
  border-radius:12px;
  background:var(--assistant-surface);
  color:var(--assistant-ink);
  font:inherit;
  font-size:16px;
}
button {
  min-height:44px;
  padding:8px 12px;
  border:1px solid var(--assistant-line);
  border-radius:10px;
  background:var(--assistant-surface);
  color:var(--assistant-ink);
  font:inherit;
  cursor:pointer;
}
button:disabled { opacity:.55; cursor:default; }
button:focus-visible,input:focus-visible,a:focus-visible { outline:2px solid var(--assistant-accent); outline-offset:3px; }
.leave-search > button { align-self:end; color:var(--page-deep); font-weight:650; }
.leave-course-list { list-style:none; padding:0; margin:0; }
.leave-course-list li { border-block-start:1px solid var(--assistant-line); }
.leave-course-list button { display:flex; align-items:center; justify-content:space-between; gap:12px; width:100%; padding:12px 0; border:0; background:transparent; text-align:left; }
.leave-course-list button > span:first-child { display:grid; gap:3px; min-width:0; overflow-wrap:anywhere; }
.leave-course-list button > span:last-child { flex:none; color:var(--page-deep); }
small,header p { font-size:13px; color:var(--assistant-muted); }
header,nav { display:flex; align-items:center; justify-content:space-between; gap:12px; }
.leave-error { color:var(--page-danger); }
a { color:var(--assistant-accent); text-underline-offset:4px; }
.student-lesson-leave :deep(.course-attendance) { margin-top:12px; padding-top:12px; }
.standalone-leave { margin:0; }
.leave-pick-heading { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:4px 10px; margin-bottom:12px; }
.leave-pick-heading h2 { margin:0; font-size:17px; font-weight:650; }
.leave-pick-heading p { margin:2px 0 0; font-size:13px; color:var(--assistant-muted); }
.leave-pick-heading button { display:inline-flex; align-items:center; gap:4px; color:var(--page-deep); }
.leave-pick-heading svg { width:16px; height:16px; fill:none; stroke:currentColor; stroke-width:1.6; }
.leave-pick-heading button[aria-expanded=true] svg { transform:rotate(180deg); }
.leave-empty { display:flex; align-items:center; flex-wrap:wrap; justify-content:space-between; gap:2px 8px; padding:6px 10px; border-radius:10px; background:var(--page-recess); color:var(--page-muted); }
.leave-empty button { padding-inline:8px; border-color:transparent; background:transparent; color:var(--page-deep); }
@container (min-width:520px) {
  .leave-search { grid-template-columns:minmax(0,1fr) minmax(0,1fr) minmax(0,1.1fr) auto; }
}
@container (max-width:280px) {
  .leave-search { grid-template-columns:minmax(0,1fr); }
}
</style>
