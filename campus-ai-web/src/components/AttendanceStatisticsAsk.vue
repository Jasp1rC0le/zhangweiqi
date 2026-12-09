<script setup>
import { computed, nextTick, onBeforeUnmount, ref, useId, watch } from 'vue'
import AttendanceAnswerEvidence from './AttendanceAnswerEvidence.vue'
import { askAttendance } from '@/api/attendanceAnswer'
import { renderMarkdown } from '@/utils/safeMarkdown'
import { statisticsQuestion } from '@/utils/attendanceStatistics'
import { isPublicAttendanceFallback, isPersonalScheduleHandoff } from '@/utils/attendanceReadRequest'

const props=defineProps({
  owner:{type:String,required:true}, scope:{type:Object,required:true},
  scopeLabel:{type:String,required:true}, disabled:Boolean,
})
const panelId=useId(), input=ref(), open=ref(false), question=ref('')
const busy=ref(false), partial=ref(''), error=ref(''), result=ref(null), prior=ref(null)
const answerHtml=computed(()=>result.value ? renderMarkdown(result.value.answer) : '')
const hourReport=computed(()=>['ABSENCE_REPORT','LEAVE_HOURS_REPORT'].includes(result.value?.facts?.type))
const evidenceFacts=computed(()=>{
  const facts=result.value?.facts
  return facts?.majorClassId ? {...facts,scope:props.scopeLabel} : facts
})
const scopeKey=computed(()=>JSON.stringify([props.owner,props.scope]))
const periodLabel=computed(()=>{
  const facts=result.value?.facts
  if(facts?.from && facts?.to){
    const dates=facts.from===facts.to ? facts.from : `${facts.from} 至 ${facts.to}`
    return [facts.semester,dates].filter(Boolean).join(' · ')
  }
  if(props.scope.lessonId)return '当前课次'
  if(props.scope.semester)return props.scope.semester
  if(props.scope.questionDates===false)return `${props.scope.from} 至 ${props.scope.to}`
  return '默认查当前学期'
})
const example=computed(()=>props.scope.semester&&!props.scope.majorClassId?'谁旷课超过 1/3？':prior.value?'那迟到呢？':props.scope.studentId?'这位学生迟到了几次？':
  props.scope.lessonId?'这节课还有多少人未点名？':props.scope.teacherKey||props.scope.classId?'缺勤有什么变化？':'哪个班缺勤最多？')
let controller

function stop() {
  controller?.abort()
  controller=undefined
  busy.value=false
  partial.value=''
}
watch(scopeKey,()=>{
  stop()
  question.value='';error.value='';result.value=null;prior.value=null
},{flush:'sync'})

async function toggle() {
  open.value=!open.value
  if(!open.value){stop();return}
  await nextTick()
  input.value?.focus({preventScroll:true})
}

async function submit() {
  if(busy.value||props.disabled||!props.owner||!question.value.trim())return
  const planned=statisticsQuestion(question.value,props.scope,{previous:prior.value})
  if(planned.error){error.value=planned.error;return}
  const run=new AbortController(),key=scopeKey.value
  const major=planned.request.statistics.majorClassId
  controller=run;error.value='';busy.value=true;partial.value='';result.value=null
  const current=()=>controller===run&&!run.signal.aborted&&scopeKey.value===key
  try{
    const answer=await askAttendance(planned.request,run.signal,{onDelta:delta=>{
      if(current()&&!major)partial.value+=delta
    }})
    if(!current())return
    if(isPublicAttendanceFallback(answer)||isPersonalScheduleHandoff(answer)){
      error.value='这里可查当前范围内的考勤。其他问题可以到校园助手继续问。'
      return
    }
    if(major&&answer.mode!=='clarification'&&answer.facts?.majorClassId!==major){
      prior.value=null
      error.value='暂时无法确认统计范围，请稍后重试。'
      return
    }
    result.value=answer
    if(answer.query)prior.value={
      type:answer.facts.type,
      ...(answer.facts.type==='CAMPUS_DATA' ? {reads:answer.facts.readContext} : {}),
      from:answer.facts.from||planned.request.from,
      to:answer.facts.to||planned.request.to,
      semester:answer.facts.semester||planned.request.semester,
      query:answer.query,
    }
    question.value=''
  }catch(failure){
    if(!current())return
    const code=failure.response?.status
    if([401,403,404,409].includes(code))prior.value=null
    error.value=failure.response?.data?.message||'统计暂时没读到，可以再试一次。'
  }finally{if(current())stop()}
}
onBeforeUnmount(stop)
</script>

<template>
  <section class="statistics-assistant" aria-label="考勤统计 AI">
    <button type="button" class="statistics-toggle" :disabled="disabled&&!open" :aria-expanded="open" :aria-controls="panelId" @click="toggle">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3v3m0 12v3M3 12h3m12 0h3m-13-4 4 2 4-2-2 4 2 4-4-2-4 2 2-4z"/></svg>
      {{ open?'收起 AI':'问 AI' }}
    </button>
    <div v-if="open" :id="panelId" class="statistics-panel">
      <p class="statistics-scope">{{ scopeLabel }} · {{ periodLabel }}</p>
      <form @submit.prevent="submit">
        <label class="statistics-label">想了解什么？
          <input ref="input" v-model="question" type="text" maxlength="500" autocomplete="off"
            :disabled="disabled||busy" :placeholder="`例如：${example}`">
        </label>
        <button v-if="busy" type="button" @click="stop">停止</button>
        <button v-else type="submit" class="statistics-primary" :disabled="disabled||!question.trim()">提问</button>
      </form>
      <p v-if="error" class="statistics-error" role="alert">{{ error }}</p>
      <div v-if="busy" class="statistics-answer" :aria-busy="busy">
        <p v-if="partial">{{ partial }}</p><p v-else role="status">正在读取考勤统计…</p>
      </div>
      <div v-if="result" class="statistics-answer" aria-live="polite">
        <template v-if="hourReport">
          <AttendanceAnswerEvidence :facts="evidenceFacts" :query="result.query" :show-link="false" />
          <details class="statistics-evidence"><summary>查看完整结果</summary><p class="statistics-report-details">{{result.answer}}</p></details>
        </template>
        <div v-else class="statistics-reply" v-html="answerHtml"></div>
        <details v-if="!hourReport&&result.query&&result.facts?.summary" class="statistics-evidence">
          <summary>核对数据</summary>
          <AttendanceAnswerEvidence :facts="evidenceFacts" :query="result.query" :show-link="false" />
          <ol v-if="result.facts.rows?.length && !result.facts.metrics?.length" class="statistics-rows">
            <li v-for="(row,index) in result.facts.rows" :key="index">
              <span>{{ row.label }}</span>
              <strong>{{ row.value }}{{ result.query.metric==='ABSENCE_RATE'?'%':result.facts.unit==='人数（去重）'?' 人':' 人次' }}</strong>
            </li>
          </ol>
          <p v-if="result.facts.truncated" class="statistics-scope">显示 {{ result.facts.rows.length }} 项，共 {{ result.facts.rowTotal }} 项。</p>
        </details>
      </div>
    </div>
  </section>
</template>

<style scoped>
.statistics-assistant{margin:0 0 16px;color:var(--an-ink,var(--assistant-ink,#263645));min-width:0}
.statistics-assistant :is(button,input){box-sizing:border-box;min-height:44px;max-width:100%;border:1px solid var(--assistant-line,#cfdad3);border-radius:12px;background:var(--assistant-surface,#fff);padding:9px 13px;font:inherit;color:inherit}
.statistics-assistant button{cursor:pointer}.statistics-assistant button:disabled{cursor:default;opacity:.55}
.statistics-assistant :is(input,button,summary):focus-visible{outline:2px solid var(--an-accent,var(--assistant-accent,#217460));outline-offset:3px}
.statistics-toggle{display:inline-flex;align-items:center;gap:8px;font-size:14px!important;font-weight:600!important}
.statistics-toggle svg{width:18px;height:18px;fill:none;stroke:currentColor;stroke-width:1.6;stroke-linecap:round;stroke-linejoin:round}
.statistics-panel{margin-top:8px;padding:14px;border:1px solid var(--assistant-line,#d7e2da);border-radius:16px;background:var(--assistant-panel,#edf4ef)}
.statistics-scope{margin:0 0 10px;color:var(--an-muted,var(--assistant-muted,#52625d));font-size:12px;overflow-wrap:anywhere}
.statistics-panel form{display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:end;gap:8px}
.statistics-label{display:grid;gap:6px;min-width:0;font-size:13px}.statistics-label input{width:100%;font-size:16px}
.statistics-assistant .statistics-primary{background:var(--assistant-accent,#216b58);border-color:transparent;color:#fff;font-weight:600}
.statistics-error{margin:10px 0 0;color:var(--assistant-danger,#943b45);font-size:14px;overflow-wrap:anywhere}
.statistics-answer{margin-top:12px;line-height:1.65;font-size:14px;overflow-wrap:anywhere}
.statistics-answer>p{margin:0;white-space:pre-wrap}.statistics-reply :deep(p){margin:0 0 8px}.statistics-reply :deep(:first-child){margin-top:0}
.statistics-evidence summary{min-height:44px;align-content:center;cursor:pointer;color:var(--an-muted,var(--assistant-muted,#52625d))}
.statistics-report-details{white-space:pre-wrap;margin:0}
.statistics-rows{list-style:none;margin:8px 0 0;padding:0}.statistics-rows li{display:flex;justify-content:space-between;gap:8px;padding:6px 0;border-bottom:1px solid var(--assistant-line,#d7e2da)}.statistics-rows strong{flex:none;font-variant-numeric:tabular-nums}
@media(max-width:360px){.statistics-panel{padding:12px}}
</style>
