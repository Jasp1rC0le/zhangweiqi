<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { readAttendanceAttention } from '@/api/teaching'
import { createLatestRequest } from '@/utils/latestRequest'
import { validateAttention } from '@/utils/attendanceCorrections'
import { teachingClock,teachingDate } from '@/utils/teaching'
import { addDays,chinaDate } from '@/utils/timetable'
import { createForegroundPoll } from '@/utils/foregroundPoll'
const props=defineProps({owner:{type:String,required:true},view:{type:String,required:true},disabled:Boolean,refresh:{type:Number,default:0}})
const emit=defineEmits(['open'])
const state=reactive({data:null,loading:false,error:''}),expanded=ref(false)
const scope=computed(()=>`${props.owner}:${props.view}`)
let disposed=false,poll
const reader=createLatestRequest({load:async(page,owner,{signal})=>{const to=chinaDate(),from=addDays(to,-6);const {data}=await readAttendanceAttention({view:props.view,from,to,page},signal);return{data:validateAttention(data,page,from,to),owner}},onStart:()=>{state.loading=true;state.error=''},onSuccess:({data,owner})=>{if(owner===scope.value)state.data=data},onError:error=>{state.data=null;state.error=error.response?.data?.message||error.message||'待办读取失败'},onFinish:()=>{state.loading=false}})
function load(page=0){if(!disposed&&props.owner&&!props.disabled)return reader.run(page,scope.value)}
watch(scope,()=>{reader.cancel();state.data=null;state.error='';expanded.value=false;load()},{immediate:true,flush:'sync'})
watch(()=>props.refresh,()=>load())
watch(()=>props.disabled,value=>{if(!value&&!state.data&&!state.loading)load()})
onMounted(()=>{poll=createForegroundPoll({interval:60000,run:()=>!state.loading&&load()});poll.start()})
onBeforeUnmount(()=>{disposed=true;reader.dispose();poll?.stop()})
</script>

<template>
  <section v-if="state.error || state.data?.total" class="attendance-attention" aria-label="近七天考勤待办">
    <header><h2>待处理</h2><span>近7天</span><button type="button" :disabled="disabled || state.loading" @click="load()" aria-label="刷新考勤待办"><svg viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M20 7v5h-5M4 17v-5h5M19 12a7 7 0 0 0-12-5L4 10m16 4-3 3A7 7 0 0 1 5 12" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" /></svg></button></header>
    <p v-if="state.error" class="attention-error" role="alert">{{ state.error }}</p>
    <template v-else-if="state.data">
      <p class="attention-totals"><span v-if="state.data.overdueLessons"><strong>{{ state.data.overdueLessons }}</strong> 节待完成</span><span v-if="state.data.pendingRequests"><strong>{{ state.data.pendingRequests }}</strong> 条更正</span></p>
      <ul class="attention-list"><li v-for="item in (expanded?state.data.items:state.data.items.slice(0,3))" :key="item.lesson.id"><div><strong>{{ item.lesson.course }}</strong><span>{{ item.lesson.className }}</span><small>{{ teachingDate(item.lesson.startsAt) }} {{ teachingClock(item.lesson.startsAt) }}</small></div><div class="attention-action"><span v-if="item.pendingRequests">更正 {{ item.pendingRequests }}</span><span v-else>{{ item.lesson.counts.unknown?`待点 ${item.lesson.counts.unknown}`:'待完成' }}</span><button type="button" :disabled="disabled || state.loading" @click="emit('open',item.lesson)">{{ view==='TEACHER'?(item.pendingRequests?'处理':'去点名'):'查看' }}<svg viewBox="0 0 16 16" fill="none" aria-hidden="true"><path d="m6 4 4 4-4 4" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" /></svg></button></div></li></ul>
      <button v-if="state.data.total>3 && !expanded" type="button" class="attention-more" @click="expanded=true">查看全部 {{ state.data.total }}</button>
      <nav v-if="expanded && state.data.totalPages>1" class="attention-pagination" aria-label="考勤待办分页"><button type="button" :disabled="disabled || state.loading || !state.data.page" @click="load(state.data.page-1)">上一页</button><span>{{ state.data.page+1 }} / {{ state.data.totalPages }}</span><button type="button" :disabled="disabled || state.loading || state.data.page+1>=state.data.totalPages" @click="load(state.data.page+1)">下一页</button></nav>
    </template>
  </section>
</template>

<style scoped>
.attendance-attention { margin-block:24px 28px;padding-block:20px;border-block:1px solid var(--assistant-line,#dce3eb);min-width:0; }
.attendance-attention header { display:flex;align-items:center;gap:10px; }.attendance-attention h2 { font-size:18px;font-weight:600;margin:0; }.attendance-attention header>span { margin-left:auto;font-size:12px;color:var(--assistant-muted,#5d6876); }
.attendance-attention button { display:inline-flex;align-items:center;justify-content:center;gap:4px;min-height:44px;padding:8px 10px;border:0;border-radius:10px;font:inherit;font-size:14px;font-weight:500;background:transparent;color:var(--assistant-accent,#0b62db);cursor:pointer;transition:background-color 180ms ease,color 180ms ease; }.attendance-attention header button { width:44px;padding:10px; }.attendance-attention svg { width:18px;height:18px;flex:none; }
.attention-totals { display:flex;flex-wrap:wrap;gap:18px;margin:8px 0 10px;font-size:14px;color:var(--assistant-muted,#5d6876); }.attention-totals strong { color:var(--assistant-ink,#29323c);font-weight:600;font-variant-numeric:tabular-nums; }
.attention-list { list-style:none;margin:0;padding:0; }.attention-list li { display:flex;justify-content:space-between;align-items:center;gap:12px;padding:14px 0;border-bottom:1px solid var(--assistant-line,#dce3eb); }.attention-list li:last-child { border-bottom:0; }.attention-list li>div:first-child { display:grid;gap:5px;min-width:0; }.attention-list strong { font-size:15px;font-weight:600;overflow-wrap:anywhere; }.attention-list li>div:first-child>span,.attention-list small { font-size:13px;color:var(--assistant-muted,#5d6876);overflow-wrap:anywhere; }
.attention-action { display:grid;justify-items:end;gap:4px;flex:none; }.attention-action>span { color:var(--assistant-warning,#9a5400);font-size:12px; }.attention-action button { background:var(--assistant-soft,#eaf2ff); }.attention-pagination { display:flex;align-items:center;justify-content:space-between;margin-top:12px;font-size:13px;font-variant-numeric:tabular-nums; }.attention-error { color:var(--assistant-danger,#bf303d);font-size:14px; }
.attendance-attention button:hover:not(:disabled) { background:var(--assistant-soft,#eaf2ff); }.attendance-attention button:focus-visible { outline:2px solid var(--assistant-accent,#0b62db);outline-offset:3px; }.attendance-attention button:disabled { opacity:.5;cursor:default; }
@media(prefers-reduced-motion:reduce) { .attendance-attention button { transition:none; } }
</style>
