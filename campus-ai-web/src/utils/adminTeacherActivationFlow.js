import { validActivationExpiry } from './activationExpiry.js'
const base='/api/admin/teaching/teacher-activation'
export function adminTeacherActivationFlow({state,request,origin,now=()=>performance.now()}){
 let owner='',generation=0,controller,disposed=false,deadline=0,secretEpoch=0
 function clearSecret(){secretEpoch++;state.link=null;deadline=0;state.reveal=false}
 function clearReview(){clearSecret();state.selected=null;state.status=null;state.preview=null;state.evidence='';state.identityVerified=false;state.uncertain=false}
 function clear(){clearReview();state.queue=null;state.error='';state.notice='';state.busy=false}
 function fresh(id){return !disposed&&owner&&id===generation}
 function updateStatus(value){state.status=value;if(state.selected){Object.assign(state.selected,value);const item=state.queue?.items.find(a=>a.userId===state.selected.userId);if(item)Object.assign(item,value)}}
 function errorStatus(error){return error?.response?.status}
 async function run(task,message){
  if(disposed||!owner||state.busy)return false
  const id=++generation;controller=new AbortController();state.busy=true;state.error='';state.notice=''
  try{await task(controller.signal,()=>fresh(id));return fresh(id)}catch(e){if(fresh(id)){if([401,403].includes(errorStatus(e))){clear();state.error='管理员身份已变化，请重新登录'}else state.error=message}return false}finally{if(fresh(id))state.busy=false}
 }
 async function load(page=0){
  if(state.busy||!Number.isInteger(page)||page<0)return
  clearReview()
  await run(async(signal,valid)=>{const {data}=await request('GET',base,null,{signal,params:{page,size:25}});if(!valid())return;if(typeof data?.enabled!=='boolean'||!Array.isArray(data.items))throw Error('invalid queue');state.queue=data},'账号读取失败，请重试')
 }
 async function setOwner(value){
  if(disposed||value===owner)return
  generation++;controller?.abort();owner=value||'';clear();if(owner)await load()
 }
 async function select(account){
  if(state.busy||!Number.isSafeInteger(account?.userId)||account.userId<1)return
  clearReview();state.selected=account
  await run(async(signal,valid)=>{
   const {data:status}=await request('GET',`${base}/${account.userId}`,null,{signal});if(!valid())return
   if(status?.username!==account.username||!Number.isInteger(status.revision))throw Error('invalid status')
   updateStatus(status);if(status.active)return
   const {data:preview}=await request('POST',`${base}/preview`,account.selection,{signal});if(!valid())return
   if(preview?.username!==account.username||!/^[a-f0-9]{64}$/.test(preview.scopeHash))throw Error('invalid preview')
   state.preview=preview
  },'范围读取失败，请刷新核对；现有链接仍可撤销')
 }
 function confirmBlockReason(){
  if(!owner)return '请以管理员身份登录'
  if(state.busy)return '正在核对账号范围'
  if(state.uncertain)return '请先刷新核对签发结果'
  if(!state.queue?.enabled||!state.selected||!state.preview||!state.status)return '请先读取账号范围'
  if(typeof state.status.active!=='boolean')return '账号状态待核对'
  if(state.status.active)return '账号已激活'
  return ''
 }
 function issueBlockReason(){
  const blocked=confirmBlockReason();if(blocked)return blocked
  if(!state.evidence.trim())return '请填写核验依据'
  const control=Array.from(state.evidence).some(character=>{const code=character.codePointAt(0);return code<32||code>=127&&code<=159})
  if(state.evidence.trim().length>140||control)return '核验依据请使用140字以内的单行文字'
  if(!state.identityVerified)return '请确认已核对本人'
  return ''
 }
 function canIssue(){return !issueBlockReason()}
 async function confirmAndIssue(){
  if(confirmBlockReason())return
  // This is an administrator attestation made by this action, not an invented external record.
  state.identityVerified=true
  state.evidence='页面操作：管理员确认身份及授权范围'
  return issue()
 }
 async function issue(){
  if(!canIssue())return
  const selected=state.selected,scope=state.preview,status=state.status
  let url
  try{url=new URL('/teacher-activation',origin);if(url.protocol!=='https:'&&!(url.protocol==='http:'&&['localhost','127.0.0.1','[::1]'].includes(url.hostname)))throw Error('insecure origin')}catch{state.error='请在 HTTPS 网站签发激活链接';return}
  clearSecret();const revealEpoch=secretEpoch
  await run(async(signal,valid)=>{
   let data
   try{({data}=await request('POST',`${base}/${selected.userId}/issue`,{scopeHash:scope.scopeHash,revision:status.revision,identityVerified:true,evidenceRef:state.evidence.trim()},{signal}))}
   catch(e){if(valid()&&(!errorStatus(e)||errorStatus(e)>=500))state.uncertain=true;throw e}
   if(!valid())return
   const ttl=Date.parse(data?.expiresAt)-Date.parse(data?.serverNow)
   if(data?.username!==selected.username||!/^[A-Za-z0-9_-]{43}$/.test(data?.code||'')||!Number.isFinite(ttl)||!validActivationExpiry(data.expiresAt,data.serverNow)||data.revision!==status.revision+1){state.uncertain=true;throw Error('invalid issued response')}
   updateStatus({...status,revision:data.revision,state:'READY',expiresAt:data.expiresAt,serverNow:data.serverNow});state.identityVerified=false
   if(revealEpoch!==secretEpoch){state.notice='链接已签发，显示已清除；可撤销后重新签发';return}
   url.hash='code='+data.code;deadline=now()+ttl;state.link={href:url.href,expiresAt:data.expiresAt,remainingSeconds:Math.ceil(ttl/1000)};state.notice='已记录管理员确认，仅交账号本人设置密码'
  },'签发未完成或结果未确认，请刷新状态核对，不要重复签发')
 }
 async function revoke(){
  if(!owner||state.busy||state.uncertain||!state.selected||state.status?.active||state.status?.state!=='READY')return
  const selected=state.selected,status=state.status;clearSecret()
  await run(async(signal,valid)=>{
   let data
   try{({data}=await request('POST',`${base}/${selected.userId}/revoke`,{revision:status.revision,evidenceRef:'管理员撤销未使用激活链接'},{signal}))}
   catch(e){if(valid()&&(!errorStatus(e)||errorStatus(e)>=500))state.uncertain=true;throw e}
   if(!valid())return
   if(data?.username!==selected.username||data.state!=='REVOKED'||data.revision!==status.revision+1){state.uncertain=true;throw Error('invalid revoke response')}
   updateStatus(data);state.identityVerified=false;state.notice='链接已撤销'
  },'撤销结果未确认，请刷新状态核对')
 }
 function tick(){if(!state.link)return;const seconds=Math.max(0,Math.ceil((deadline-now())/1000));if(!seconds){clearSecret();if(state.status?.state==='READY')updateStatus({...state.status,state:'EXPIRED'});state.notice='链接已到期'}else state.link.remainingSeconds=seconds}
 async function copy(writeText,kind='LINK'){
  tick();if(!state.link||!owner||disposed)return false
  if(typeof writeText!=='function'){state.error='当前浏览器不支持复制，可显示链接后手动复制';return false}
  const id=generation,href=state.link.href,value=kind==='TEMPORARY'?new URL(href).hash.slice('#code='.length):href
  if(kind==='TEMPORARY'&&!/^[A-Za-z0-9_-]{43}$/.test(value))return false
  try{await writeText(value);if(fresh(id)&&state.link?.href===href)state.notice=kind==='TEMPORARY'?'临时口令已复制，仅交本人首次设密':'已复制，仅交账号本人';return true}catch{if(fresh(id))state.error='无法复制，可显示链接后手动复制';return false}
 }
 function dispose(){disposed=true;generation++;controller?.abort();owner='';clear()}
 return{setOwner,load,select,issue,revoke,canIssue,issueBlockReason,confirmBlockReason,confirmAndIssue,clearSecret,tick,copy,dispose}
}
