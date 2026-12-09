<script setup>
import {ref,watch,onBeforeUnmount} from 'vue'
import {useAuthStore} from '@/stores/auth'
import {readTeachingAccess} from '@/api/teaching'
const props=defineProps({owner:{type:String,required:true}}),emit=defineEmits(['access']),auth=useAuthStore(),status=ref('loading')
let controller,version=0
async function load(){
  controller?.abort();controller=new AbortController();const run=++version;status.value='loading';emit('access',[])
  if(!props.owner||auth.user?.role==='ADMIN'){status.value='ready';emit('access',auth.user?.role==='ADMIN'?['ADMIN']:[]);return}
  try{const {data}=await readTeachingAccess(controller.signal);if(run!==version)return;if(!data||typeof data.enabled!=='boolean'||!Array.isArray(data.views))throw new Error('身份信息不完整');status.value=data.enabled&&!data.views.length?'unlinked':'ready';emit('access',data.views)}
  catch{if(run===version&&!controller.signal.aborted)status.value='error'}
}
watch(()=>props.owner,load,{immediate:true,flush:'sync'})
onBeforeUnmount(()=>{version++;controller?.abort()})
</script>
<template>
  <aside v-if="status==='unlinked'||status==='error'" class="identity-hint" aria-label="考勤身份关联">
    <span>{{status==='unlinked'?'先关联身份，就能查考勤、办请假。':'身份信息暂未读到。'}}</span>
    <RouterLink v-if="status==='unlinked'" to="/zhongde-attendance">去关联 →</RouterLink>
    <button v-else type="button" @click="load">重试</button>
  </aside>
</template>
<style scoped>
.identity-hint{display:flex;align-items:center;justify-content:center;gap:6px 14px;flex-wrap:wrap;margin:0 0 20px;font-size:13px;line-height:1.6;color:var(--assistant-muted,#5e6f85)}
a,button{display:inline-flex;align-items:center;min-height:44px;color:var(--assistant-accent,#245bba);text-underline-offset:4px}button{padding:0 8px;border:0;border-radius:10px;background:transparent;font:inherit;cursor:pointer}a:focus-visible,button:focus-visible{outline:2px solid currentColor;outline-offset:3px}
</style>
