<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import SchoolAcademicImport from './SchoolAcademicImport.vue'
import { useCourseScheduleStore } from '@/stores/courseSchedule'

const props=defineProps({owner:{type:String,required:true},disabled:Boolean})
const emit=defineEmits(['lock','result'])
const store=useCourseScheduleStore()
const result=ref(null)
watch(()=>props.owner,()=>{result.value=null;void store.load(true)},{immediate:true,flush:'sync'})
function imported(receipt) {
  if(receipt?.owner!==props.owner||!store.adopt(receipt.schedule,store.principal))return
  result.value={message:receipt.message,linked:receipt.attendance?.state==='LINKED'}
  emit('result',result.value.message)
}
onBeforeUnmount(()=>emit('lock',false))
</script>

<template>
  <section class="chat-academic-actions" aria-label="在对话中连接教务">
    <p v-if="store.loading" role="status">正在读取课表状态…</p>
    <p v-else-if="store.error" role="alert">{{ store.error }} <button type="button" :disabled="disabled" @click="store.load(true)">重试</button></p>
    <template v-else-if="result">
      <p role="status">{{ result.message }}。</p>
      <div class="academic-result-links">
        <RouterLink to="/timetable">打开课表</RouterLink>
        <RouterLink v-if="result.linked" to="/zhongde-attendance?view=STUDENT">查看本人考勤</RouterLink>
      </div>
    </template>
    <SchoolAcademicImport v-else :scope="owner" :revision="store.schedule?.revision||0" :disabled="disabled"
      @busy="emit('lock',$event)" @imported="imported" />
  </section>
</template>

<style scoped>
.chat-academic-actions{min-width:0;color:var(--assistant-ink,#263a35)}
p{margin:8px 0}
.academic-result-links{display:flex;flex-wrap:wrap;gap:4px 20px}
.academic-result-links a{display:inline-flex;align-items:center;min-height:44px}
.chat-academic-actions :deep(.academic-connect){margin:0;padding:0;border:0;box-shadow:none;background:transparent}
</style>
