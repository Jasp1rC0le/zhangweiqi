import test from 'node:test'
import assert from 'node:assert/strict'
import {adminTeacherActivationFlow} from '../src/utils/adminTeacherActivationFlow.js'
const code='A'.repeat(43),base='/api/admin/teaching/teacher-activation'
const account=()=>({userId:801,username:'synthetic_teacher',sourceTeacher:'合成教师',selection:{username:'synthetic_teacher',teacherProfileId:'10000000-0000-4000-8000-000000000001',teachingCodes:['SYN.01'],teachingRole:'TEACHER',classIds:['10000000-0000-4000-8000-000000000002']},classes:[{id:'10000000-0000-4000-8000-000000000002',name:'合成2班'}],state:'NONE',revision:0,active:false})
function fixture(handler,origin='https://synthetic.invalid'){
 const a=account(),calls=[],state={queue:null,selected:null,status:null,preview:null,evidence:'',identityVerified:false,link:null,reveal:false,busy:false,error:'',notice:'',uncertain:false};let clock=0
 const response=(method,url,body)=>url===base?{enabled:true,items:[a],page:0,total:1,totalPages:1}:url.endsWith('/preview')?{username:a.username,scopeHash:'a'.repeat(64),students:30,lessons:16,arrangements:1}:url.endsWith('/issue')?{code,username:a.username,revision:body.revision+1,serverNow:'2040-01-01T00:00:00Z',expiresAt:'2040-01-01T00:20:00Z'}:url.endsWith('/revoke')?{username:a.username,state:'REVOKED',revision:body.revision+1,active:false}:{username:a.username,state:'NONE',revision:0,active:false}
 const request=async(method,url,body,config)=>{calls.push({method,url,body,config});return{data:await(handler?handler(method,url,body,config,response):response(method,url,body))}}
 const flow=adminTeacherActivationFlow({state,request,origin,now:()=>clock})
 return{a,state,flow,calls,setClock:v=>clock=v,ready:async()=>{await flow.setOwner('admin:901');await flow.select(a);state.evidence='合成当面核验记录';state.identityVerified=true}}
}
test('existing prepared scopes are read and no link is issued until an explicit reviewed admin action',async()=>{
 const f=fixture();await f.flow.setOwner('admin:901');assert.equal(f.calls.length,1);await f.flow.select(f.a);await f.flow.issue();assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,0);f.state.evidence='合成核验';f.state.identityVerified=true;await f.flow.issue();assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,1);assert.deepEqual(Object.keys(f.calls.at(-1).body).sort(),['evidenceRef','identityVerified','revision','scopeHash']);assert.equal(f.state.link.href,'https://synthetic.invalid/teacher-activation#code='+code);assert.equal(new URL(f.state.link.href).search,'');assert.equal(f.state.reveal,false);assert.equal(f.state.identityVerified,false);assert.equal(f.state.queue.items[0].state,'READY')
})
test('one explicit confirmation records only the actual administrator attestation without typed evidence',async()=>{
 const f=fixture();await f.flow.confirmAndIssue();assert.equal(f.calls.length,0);await f.flow.setOwner('admin:901');await f.flow.select(f.a);assert.equal(f.state.evidence,'');assert.equal(f.state.identityVerified,false);assert.equal(f.flow.confirmBlockReason(),'');assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,0);await f.flow.confirmAndIssue();const writes=f.calls.filter(c=>c.url.endsWith('/issue'));assert.equal(writes.length,1);assert.deepEqual(writes[0].body,{scopeHash:'a'.repeat(64),revision:0,identityVerified:true,evidenceRef:'页面操作：管理员确认身份及授权范围'});assert.equal(f.state.status.state,'READY');assert.equal(f.state.identityVerified,false);assert.match(f.state.notice,/已记录管理员确认/)
})
test('one-click confirmation cannot duplicate an in-flight issue or recover an uncertain write by itself',async()=>{
 let release;const pending=new Promise(r=>release=r);const f=fixture(async(m,u,b,c,next)=>{if(u.endsWith('/issue'))await pending;return next(m,u,b)});await f.flow.setOwner('admin:901');await f.flow.select(f.a);const first=f.flow.confirmAndIssue();await f.flow.confirmAndIssue();assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,1);release();await first;f.state.uncertain=true;await f.flow.confirmAndIssue();assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,1);await f.flow.setOwner('');await f.flow.confirmAndIssue();assert.equal(f.state.link,null)
})
test('one-click confirmation rejects missing active-state evidence instead of treating it as an inactive account',async()=>{
 const f=fixture((m,u,b,c,next)=>u.endsWith('/801')?{username:'synthetic_teacher',revision:0}:next(m,u,b));await f.flow.setOwner('admin:901');await f.flow.select(f.a);await f.flow.confirmAndIssue();assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,0);assert.match(f.flow.confirmBlockReason(),/待核对/)
})
test('expiry uses server TTL and monotonic time rather than the device wall clock',async()=>{
 const f=fixture();await f.ready();await f.flow.issue();f.setClock(1199000);f.flow.tick();assert.equal(f.state.link.remainingSeconds,1);f.setClock(1200000);f.flow.tick();assert.equal(f.state.link,null);assert.equal(f.state.status.state,'EXPIRED')
})
test('double-click issue and selection changes cannot dispatch another write while an issue is pending',async()=>{
 let release;const pending=new Promise(r=>release=r);const f=fixture(async(m,u,b,c,next)=>{if(u.endsWith('/issue'))await pending;return next(m,u,b)});await f.ready();const first=f.flow.issue();await f.flow.issue();await f.flow.select({...f.a,userId:802});assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,1);assert.equal(f.state.selected.userId,801);release();await first
})
test('hidden or explicitly cleared secrets cannot reappear from a late issuance response',async()=>{
 let release;const pending=new Promise(r=>release=r);const f=fixture(async(m,u,b,c,next)=>{if(u.endsWith('/issue'))await pending;return next(m,u,b)});await f.ready();const first=f.flow.issue();f.flow.clearSecret();release();await first;assert.equal(f.state.link,null);assert.equal(f.state.status.state,'READY');assert.match(f.state.notice,/显示已清除/)
})
test('unknown write results clear secrets and block retries until manual status refresh',async()=>{
 const f=fixture((m,u,b,c,next)=>{if(u.endsWith('/issue'))throw Error('synthetic lost response');return next(m,u,b)});await f.ready();await f.flow.issue();await f.flow.issue();assert.equal(f.state.uncertain,true);assert.equal(f.state.link,null);assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,1);assert.match(f.state.error,/刷新状态/);await f.flow.load();assert.equal(f.state.uncertain,false);assert.equal(f.state.selected,null)
})
test('revocation uses the reviewed version and immediately clears the displayed secret',async()=>{
 const f=fixture();await f.ready();await f.flow.issue();await f.flow.revoke();assert.equal(f.state.link,null);assert.equal(f.state.status.state,'REVOKED');assert.equal(f.calls.at(-1).body.revision,1);assert.equal(f.state.queue.items[0].state,'REVOKED');assert.equal(f.state.identityVerified,false)
})
test('ownership changes erase all prepared account data and ignore late responses',async()=>{
 let release;const pending=new Promise(r=>release=r);const f=fixture(async(m,u,b,c,next)=>{if(u.endsWith('/issue'))await pending;return next(m,u,b)});await f.ready();const first=f.flow.issue();await f.flow.setOwner('');release();await first;assert.equal(f.state.link,null);assert.equal(f.state.selected,null);assert.equal(f.state.queue,null);assert.equal(f.state.evidence,'');assert.equal(f.state.identityVerified,false)
})
test('an activated account cannot issue or revoke a link and does not run a scope preview',async()=>{
 const f=fixture((m,u,b,c,next)=>u===base||u.endsWith('/preview')?next(m,u,b):{username:'synthetic_teacher',revision:2,state:'ACTIVATED',active:true});await f.ready();await f.flow.issue();await f.flow.revoke();assert.equal(f.calls.length,2);assert.equal(f.state.link,null);assert.equal(f.state.preview,null)
})
test('administrator access rejection clears the whole queue and any previously shown secret',async()=>{
 let denied=false;const f=fixture((m,u,b,c,next)=>{if(denied)throw{response:{status:403}};return next(m,u,b)});await f.ready();await f.flow.issue();denied=true;await f.flow.load();assert.equal(f.state.queue,null);assert.equal(f.state.link,null);assert.match(f.state.error,/重新登录/)
})
test('copy requires an explicit call and expired or disposed links are never copied',async()=>{
 const copied=[],f=fixture();await f.ready();await f.flow.issue();assert.equal(copied.length,0);assert.equal(await f.flow.copy(async value=>copied.push(value)),true);assert.equal(copied.length,1);f.setClock(1200001);assert.equal(await f.flow.copy(async value=>copied.push(value)),false);f.flow.dispose();assert.equal(copied.length,1)
})
test('unsupported clipboard access offers a manual path without exposing the link automatically',async()=>{
 const f=fixture();await f.ready();await f.flow.issue();assert.equal(await f.flow.copy(),false);assert.match(f.state.error,/手动复制/);assert.equal(f.state.reveal,false)
})
test('a private temporary credential is copied only explicitly and expires with its one-use link',async()=>{
 const f=fixture(),copied=[];await f.ready();await f.flow.issue();assert.equal(copied.length,0);await f.flow.copy(async value=>copied.push(value),'TEMPORARY');assert.deepEqual(copied,[code]);assert.match(f.state.notice,/临时口令/);assert.equal(f.state.reveal,false);f.setClock(1200000);assert.equal(await f.flow.copy(async value=>copied.push(value),'TEMPORARY'),false);assert.equal(copied.length,1)
})
test('disabled activation has an explicit read-only empty state',async()=>{
 const f=fixture(()=>({enabled:false,items:[],page:0,total:0,totalPages:0}));await f.flow.setOwner('admin:901');assert.equal(f.state.queue.enabled,false);assert.equal(f.calls.length,1);assert.equal(f.calls[0].method,'GET');assert.equal(f.state.link,null)
})
test('an insecure public origin is rejected before the server can issue a secret',async()=>{
 const f=fixture(undefined,'http://synthetic.invalid');await f.ready();await f.flow.issue();assert.match(f.state.error,/HTTPS/);assert.equal(f.calls.filter(c=>c.url.endsWith('/issue')).length,0);assert.equal(f.state.link,null)
})
