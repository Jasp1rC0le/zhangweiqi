import { passwordIssue } from './accountCredentials.js'

export function teachingStaffRoleLabel(role){return {TEACHER:'教师',COUNSELOR:'辅导员',SECRETARY:'书记'}[role]||'待核验'}
export function teachingStaffScopeHint(role){return {COUNSELOR:'班级考勤与请假',SECRETARY:'班级统计与查询 · 只读'}[role]||''}
export function teachingStaffActivationNext(role){return role==='TEACHER'?'现在可以用本人密码登录，查看课程并点名。':'现在可以用本人密码登录，查看班级统计。'}
export function teacherActivationLocation(href,origin){
 const cleanPath='/teacher-activation'
 try{const url=new URL(href);if(url.origin!==origin||url.pathname!==cleanPath)return{code:'',cleanPath};const value=new URLSearchParams(url.hash.slice(1)).get('code')||'';return{code:/^[A-Za-z0-9_-]{43}$/.test(value)?value:'',cleanPath}}catch{return{code:'',cleanPath}}
}
export function teacherActivationFlow({state,form,request}){
 let generation=0,disposed=false,controller
 function clearPasswords(){form.password='';form.confirm=''}
 async function initialize(code){const current=++generation;controller?.abort();controller=new AbortController();state.preview=null;state.done=false;state.uncertain=false;state.error='';clearPasswords();state.code=code||'';if(!/^[A-Za-z0-9_-]{43}$/.test(state.code)){state.code='';state.error='激活链接无效或不完整，请联系管理员';state.busy=false;return}state.busy=true;try{const {data}=await request('/api/auth/teacher-activation/preview',{code:state.code},{signal:controller.signal});if(!disposed&&current===generation){if(!data?.username||!data.policyVersion)throw new Error('激活资料读取失败');state.preview=data}}catch(e){if(!disposed&&current===generation){state.code='';state.error=e.response?.data?.message||'激活资料读取失败，请重新打开链接'}}finally{if(!disposed&&current===generation)state.busy=false}}
 async function submit(){if(disposed||state.busy||!state.preview||!state.code||state.uncertain)return;const issue=passwordIssue(form.password,form.confirm);if(issue){state.error=issue;return}if(!form.privacyAccepted){state.error='请先阅读并同意隐私说明';return}const current=generation;state.busy=true;state.error='';try{await request('/api/auth/teacher-activation/activate',{code:state.code,password:form.password,privacyAccepted:true,policyVersion:state.preview.policyVersion},{signal:controller.signal});if(!disposed&&current===generation){state.done=true;state.code=''}}catch(e){if(!disposed&&current===generation){const status=e.response?.status;if(!status||status>=500){state.uncertain=true;state.code='';state.error='结果尚未确认，请用刚设置的密码登录核对，不要重复激活'}else{state.error=e.response?.data?.message||'激活未完成，请联系管理员';if(status===409)state.code=''}}}finally{clearPasswords();if(!disposed&&current===generation)state.busy=false}}
 function dispose(){disposed=true;generation++;controller?.abort();state.code='';state.preview=null;clearPasswords()}
 return {initialize,submit,dispose}
}
