<script setup>
import {ref,watch,onBeforeUnmount} from 'vue'
import http from '@/api/http'
import {validateMetrics} from '@/utils/attendanceAnalytics'
const props=defineProps({query:{type:Object,required:true},owner:{type:String,required:true}})
const data=ref(null),busy=ref(false),error=ref(''),unbound=ref(false)
let controller,serial=0
async function load(){controller?.abort();controller=new AbortController();const run=++serial;busy.value=true;error.value='';unbound.value=false
 try{const access=await http.get('/api/teaching/access',{signal:controller.signal});if(run!==serial)return;if(!access.data?.enabled||!access.data.views?.includes('STUDENT')){data.value=null;unbound.value=true;return}
 const result=await http.get('/api/teaching/analytics',{params:{view:'STUDENT',from:props.query.from,to:props.query.to},signal:controller.signal});validateMetrics(result.data?.summary);if(run===serial)data.value=result.data
 }catch(e){if(run===serial){data.value=null;error.value=e.response?.data?.message||'考勤读取未完成'}}finally{if(run===serial)busy.value=false}}
watch(()=>[props.owner,props.query],()=>{serial++;controller?.abort();data.value=null;if(props.owner&&!props.query.clarification)load()},{immediate:true})
onBeforeUnmount(()=>{serial++;controller?.abort();data.value=null})
</script>
<template><section class="personal-attendance-answer" aria-label="本人考勤查询" :aria-busy="busy">
 <p v-if="query.clarification">{{query.clarification}}</p>
 <p v-else-if="busy&&!data" role="status">正在查询本人考勤…</p>
 <template v-else-if="unbound"><p>关联本人学籍后即可查询考勤</p><RouterLink to="/zhongde-attendance?view=STUDENT">关联学籍 →</RouterLink></template>
 <p v-else-if="error" role="alert">{{error}} <button @click="load">重试</button></p>
 <template v-else-if="data"><header><strong>我的考勤</strong><time>{{data.from}} — {{data.to}}</time></header>
 <p v-if="!data.summary.expected">这段时间暂无已开课的考勤记录</p>
 <template v-else><p>已点名 {{data.summary.marked}} / {{data.summary.expected}} 节<small v-if="data.summary.unmarked"> · {{data.summary.unmarked}} 节待点名</small></p><dl><div v-for="item in [['on_time','按时'],['absent','缺勤'],['late','迟到'],['early_leave','早退'],['excused','请假']]" :key="item[0]"><dt>{{item[1]}}</dt><dd>{{data.summary[item[0]]}}</dd></div></dl></template>
 <footer><RouterLink :to="{path:'/zhongde-attendance',query:{view:'STUDENT',tool:'evidence',from:data.from,to:data.to}}">查看明细 →</RouterLink><button :disabled="busy" @click="load">刷新</button></footer>
 </template></section></template>
<style scoped>
.personal-attendance-answer{padding:20px;border:1px solid var(--cinema-line);border-radius:16px;background:linear-gradient(135deg,#fffdf8,#f5e9ce);color:var(--cinema-ink);max-width:620px}.personal-attendance-answer header,.personal-attendance-answer footer{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}.personal-attendance-answer header strong{font-size:18px}.personal-attendance-answer time,.personal-attendance-answer small{font-size:12px;color:var(--cinema-muted)}.personal-attendance-answer p{font-size:14px;line-height:1.7}.personal-attendance-answer dl{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));gap:8px;margin:20px 0}.personal-attendance-answer dt{font-size:12px;color:var(--cinema-muted)}.personal-attendance-answer dd{font-size:27px;margin:8px 0 0;font-variant-numeric:tabular-nums}.personal-attendance-answer a,.personal-attendance-answer button{display:inline-flex;align-items:center;min-height:44px;color:var(--cinema-accent);font-size:13px;text-decoration:none;background:transparent;border:0;cursor:pointer}.personal-attendance-answer button:focus-visible,.personal-attendance-answer a:focus-visible{outline:2px solid currentColor;outline-offset:3px}@media(max-width:500px){.personal-attendance-answer{padding:16px}.personal-attendance-answer dd{font-size:24px}}
</style>
