<script setup>
import {computed,reactive,watch,onBeforeUnmount,onMounted,useId,ref,nextTick} from 'vue'
import http,{userSessionGeneration} from '@/api/http'
import {useAuthStore} from '@/stores/auth'
import {adminTeacherActivationFlow} from '@/utils/adminTeacherActivationFlow'
import {teachingStaffRoleLabel as roleLabel,teachingStaffScopeHint} from '@/utils/teacherActivationFlow'
const props=defineProps({owner:String}),auth=useAuthStore()
const state=reactive({queue:null,selected:null,status:null,preview:null,evidence:'',identityVerified:false,link:null,reveal:false,busy:false,error:'',notice:'',uncertain:false})
const flow=adminTeacherActivationFlow({state,request:(method,url,body,options)=>method==='GET'?http.get(url,options):http.post(url,body,options),origin:window.location.origin})
const scope=computed(()=>props.owner&&auth.user?.role==='ADMIN'?`${props.owner}:${auth.user.id}:${userSessionGeneration.value}`:'')
const issueHint=computed(()=>flow.confirmBlockReason()),hintId=useId(),reviewHeading=ref(null)
watch(scope,value=>flow.setOwner(value),{immediate:true,flush:'sync'})
const labels={NONE:'待确认',READY:'待本人设密',EXPIRED:'已过期',REVOKED:'已撤销',ACTIVATED:'已启用',CONSUMED:'已使用'}
const stateLabel=value=>labels[value]||'待核对'
const expires=value=>value?new Date(value).toLocaleTimeString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false}):''
function hidden(){if(document.hidden)flow.clearSecret()}
function copy(){return flow.copy(navigator.clipboard?.writeText?.bind(navigator.clipboard))}
function copyTemporary(){return flow.copy(navigator.clipboard?.writeText?.bind(navigator.clipboard),'TEMPORARY')}
async function selectAccount(account){
 const principal=scope.value
 await flow.select(account)
 if(principal!==scope.value||state.error||state.selected?.userId!==account.userId||!state.preview)return
 await nextTick()
 if(principal===scope.value&&state.selected?.userId===account.userId){reviewHeading.value?.focus({preventScroll:true});reviewHeading.value?.scrollIntoView({block:'nearest',behavior:'auto'})}
}
let timer
onMounted(()=>{timer=window.setInterval(flow.tick,1000);document.addEventListener('visibilitychange',hidden)})
onBeforeUnmount(()=>{window.clearInterval(timer);document.removeEventListener('visibilitychange',hidden);flow.dispose()})
</script>
<template>
 <section v-if="scope" class="activation-workspace" aria-label="教学账号签发" :aria-busy="state.busy">
  <header><div><h2>教学账号签发</h2></div><button type="button" :disabled="state.busy" @click="flow.load(state.queue?.page||0)">刷新状态</button></header>
  <p v-if="state.error" role="alert" class="activation-feedback">{{ state.error }}</p><p v-if="state.notice" role="status" class="activation-feedback">{{ state.notice }}</p>
  <p v-if="state.queue&&!state.queue.enabled" role="status">激活待开放</p>
  <template v-if="state.queue?.enabled">
   <div class="activation-layout"><div class="activation-account-list" aria-label="已预建教学账号">
    <button v-for="account in state.queue.items" :key="account.userId" type="button" :disabled="state.busy" :aria-pressed="state.selected?.userId===account.userId" @click="selectAccount(account)"><strong>{{ account.sourceTeacher }}<small>{{ account.username }}</small></strong><span>{{ roleLabel(account.selection.teachingRole) }} · {{ stateLabel(account.state) }}</span></button>
    <p v-if="!state.queue.items.length">暂无待激活账号</p>
    <nav v-if="state.queue.totalPages>1" aria-label="账号分页"><button type="button" :disabled="state.busy||state.queue.page===0" @click="flow.load(state.queue.page-1)">上一页</button><span>{{ state.queue.page+1 }} / {{ state.queue.totalPages }}</span><button type="button" :disabled="state.busy||state.queue.page+1>=state.queue.totalPages" @click="flow.load(state.queue.page+1)">下一页</button></nav>
   </div>
   <section v-if="state.selected" class="activation-review" aria-label="激活范围核对">
    <header><h3 ref="reviewHeading" tabindex="-1">{{ state.selected.sourceTeacher }}<small>{{ state.selected.username }}</small></h3><span role="status">{{ stateLabel(state.status?.state) }}</span></header>
    <div class="activation-scope"><span v-for="clazz in state.selected.classes" :key="clazz.id">{{ clazz.name }}</span></div>
    <dl v-if="state.preview" :class="{'is-counselor':state.selected.selection.teachingRole!=='TEACHER'}"><template v-if="state.selected.selection.teachingRole!=='TEACHER'"><div><dt>负责班级</dt><dd>{{ state.selected.classes.length }}</dd></div></template><template v-else><div><dt>课程安排</dt><dd>{{ state.preview.arrangements }}</dd></div><div><dt>课次</dt><dd>{{ state.preview.lessons }}</dd></div></template><div><dt>学生</dt><dd>{{ state.preview.students }}</dd></div></dl>
    <p v-if="teachingStaffScopeHint(state.selected.selection.teachingRole)" class="activation-hint">{{ teachingStaffScopeHint(state.selected.selection.teachingRole) }}</p><p v-else class="activation-hint">{{ state.preview?.courses?.join(' · ')||state.selected.selection.teachingCodes.join(' · ') }}</p>
    <template v-if="state.status&&!state.status.active">
     <p v-if="state.status.revision>0" class="activation-hint">重签将停用旧口令</p>
     <p v-if="issueHint&&!state.busy" :id="hintId" class="activation-hint" role="status">{{ issueHint }}</p>
     <div class="activation-actions"><button type="button" class="activation-primary" :aria-label="`${state.status.revision?'重新确认':'确认'}${state.selected.sourceTeacher}（${state.selected.username}）的身份和范围并签发`" :aria-describedby="issueHint?hintId:undefined" :disabled="!!issueHint" @click="flow.confirmAndIssue">{{ state.busy?'正在签发…':state.status.revision?'重新确认并签发':'确认身份并签发' }}</button><button v-if="state.status.state==='READY'" type="button" :disabled="state.busy||state.uncertain" @click="flow.revoke">撤销链接</button></div>
    </template>
    <section v-if="state.link" class="activation-secret" aria-label="仅交本人激活的单次链接">
     <p><strong>单次激活</strong><span>{{ Math.ceil(state.link.remainingSeconds/60) }} 分钟内有效 · 北京时间 {{ expires(state.link.expiresAt) }}</span></p>
     <label>本人设密链接<input :type="state.reveal?'text':'password'" :value="state.link.href" readonly autocomplete="off" spellcheck="false" aria-label="单次激活链接，属于登录秘密"></label>
     <div class="activation-actions"><button type="button" @click="copyTemporary">复制临时口令</button><button type="button" @click="copy">复制设密链接</button><button type="button" :aria-pressed="state.reveal" @click="state.reveal=!state.reveal">{{ state.reveal?'隐藏':'显示' }}</button><button type="button" @click="flow.clearSecret">清除显示</button></div>
     <small>用户名＋临时口令登录，先设本人密码。北京时间当天有效，到次日零点失效；离开即清除显示。</small>
    </section>
   </section><p v-else class="activation-empty">选择账号，核对范围</p></div>
  </template>
 </section>
</template>
<style scoped>
.activation-workspace{min-width:0;color:var(--cinema-ink,#243746);background:var(--cinema-paper,#e7dfd3);border-radius:20px;padding:clamp(18px,2.5vw,28px);box-sizing:border-box}.activation-workspace header{display:flex;align-items:center;justify-content:space-between;gap:16px;flex-wrap:wrap}.activation-workspace header p{margin:0 0 6px;color:var(--cinema-muted,#536273);font-size:12px}.activation-workspace h2{margin:0;font-size:24px;font-weight:600}.activation-workspace button,.activation-workspace input{font:inherit;font-size:16px;min-height:44px;border-radius:12px;border:1px solid var(--cinema-line,#80909e);color:inherit;background:var(--cinema-paper-raised,#f5f0e8);padding:10px 14px}.activation-workspace button{cursor:pointer}.activation-workspace button:disabled{cursor:default;opacity:.55}.activation-workspace :focus-visible{outline:3px solid var(--cinema-accent,#795438);outline-offset:3px}.activation-feedback{padding:12px 0;line-height:1.6;overflow-wrap:anywhere}.activation-layout{display:grid;grid-template-columns:minmax(190px,.8fr) minmax(0,1.6fr);gap:24px;margin-top:24px}.activation-account-list{display:grid;align-content:start;gap:8px;min-width:0}.activation-account-list>button{display:grid;gap:9px;text-align:left;min-width:0;padding:16px}.activation-account-list strong{display:flex;flex-wrap:wrap;gap:8px;justify-content:space-between}.activation-account-list small,.activation-account-list>button>span,.activation-hint{font-size:12px;color:var(--cinema-muted,#536273);overflow-wrap:anywhere}.activation-account-list button[aria-pressed=true]{border-color:var(--cinema-accent,#795438);box-shadow:inset 3px 0 var(--cinema-accent,#795438)}.activation-account-list nav{display:flex;align-items:center;justify-content:space-between;gap:10px}.activation-review{min-width:0;border:1px solid var(--cinema-line,#80909e);border-radius:20px;padding:24px}.activation-review h3{margin:0;min-width:0;overflow-wrap:anywhere;display:grid;gap:8px;font-size:21px}.activation-review h3 small{font-size:13px;font-weight:400;color:var(--cinema-muted,#536273)}.activation-scope{display:flex;gap:8px;flex-wrap:wrap;margin:20px 0}.activation-scope span{border-radius:8px;padding:8px 10px;background:var(--cinema-paper,#e8e2d9);font-size:13px}.activation-review dl{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:10px;margin:20px 0}.activation-review dl.is-counselor{grid-template-columns:repeat(2,minmax(0,1fr))}.activation-review dt{font-size:12px;color:var(--cinema-muted,#536273)}.activation-review dd{margin:8px 0 0;font-size:26px;font-variant-numeric:tabular-nums}.activation-evidence,.activation-secret label{display:grid;gap:8px;margin-top:20px;font-size:13px}.activation-evidence input,.activation-secret input{width:100%;min-width:0;box-sizing:border-box}.activation-verified{display:flex;align-items:center;gap:10px;min-height:48px;margin:12px 0;font-size:13px;line-height:1.5}.activation-verified input{width:20px;height:20px;min-height:20px;flex-shrink:0;accent-color:var(--cinema-accent,#795438)}.activation-actions{display:flex;flex-wrap:wrap;gap:10px}.activation-primary{background:var(--cinema-night-panel,#23313f)!important;color:var(--cinema-night-ink,#f0ede6)!important;border-color:transparent!important}.activation-secret{margin-top:24px;border-top:1px solid var(--cinema-line,#80909e);padding-top:18px}.activation-secret>p{display:flex;flex-wrap:wrap;gap:8px;justify-content:space-between;line-height:1.6}.activation-secret>p>span,.activation-secret small{font-size:12px;color:var(--cinema-muted,#536273)}.activation-secret input{font-size:16px}.activation-secret .activation-actions{margin:14px 0}.activation-empty{align-self:center;text-align:center;color:var(--cinema-muted,#536273);padding:36px 12px}@media(max-width:720px){.activation-layout{grid-template-columns:minmax(0,1fr);gap:18px}.activation-account-list{grid-template-columns:repeat(auto-fit,minmax(180px,1fr))}.activation-account-list nav{grid-column:1/-1}.activation-review{padding:18px}.activation-workspace header>button{flex-shrink:0}}@media(prefers-reduced-motion:reduce){.activation-workspace *{transition:none!important;animation:none!important}}
</style>
