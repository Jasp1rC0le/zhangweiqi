import test from 'node:test'
import assert from 'node:assert/strict'
import {harness,settle} from './helpers/teachingComponentHarness.mjs'
const initial=()=>({enabled:true,bound:false,nameClaimsAvailable:true,claimName:'',claimNumber:'',claimRevision:0,claimStatus:'NONE',options:[],selected:'',changeRequests:[]})
test('a blocked initial read resumes after the parent operation ends without resetting an existing draft',async()=>{
 const app=await harness('src/components/TeachingSelectionPanel.vue',async()=>({data:initial()}),{identityOnly:true,disabled:true})
 try{await settle();assert.equal(app.helper.calls.length,0);app.props.disabled=false;await settle();assert.equal(app.helper.calls.length,1);assert.equal(app.state.state.enabled,true);app.state.academic.username='SYN-DRAFT';app.state.academic.password='fixture-password';app.props.disabled=true;await settle();app.props.disabled=false;await settle();assert.equal(app.helper.calls.length,1);assert.equal(app.state.academic.username,'SYN-DRAFT');assert.equal(app.state.dirty,true)}finally{await app.close()}
})
test('a verified school reply binds the current student without a review request',async()=>{
 let current=initial()
 const app=await harness('src/components/TeachingSelectionPanel.vue',async(url,method)=>{
  if(method==='POST'){
   assert.ok(url.endsWith('/academic/verify-identity'))
   current={ ...current,bound:true,identity:{name:'合成同学',student_number:'SYN-12'} }
   return {data:{bound:true}}
  }
  return {data:current}
 })
 try{
  await settle()
  Object.assign(app.state.academic,{username:' SYN-12 ',password:'fixture-password'})
  await app.state.verifyAcademic()
  const writes=app.helper.calls.filter(c=>c.method==='POST')
  assert.equal(writes.length,1)
  assert.deepEqual(writes[0].body,{username:'SYN-12',password:'fixture-password',noticeVersion:'2026-11-04'})
  assert.equal(app.state.state.bound,true)
  assert.equal(app.state.academic.password,'')
 }finally{await app.close()}
})
test('missing credentials and repeated submits do not dispatch extra school requests',async()=>{
 let release;const pending=new Promise(r=>release=r)
 const app=await harness('src/components/TeachingSelectionPanel.vue',async(url,method)=>{
  if(method==='POST')await pending
  return {data:initial()}
 })
 try{
  await settle()
  app.state.academic.username='SYN-12'
  await app.state.verifyAcademic()
  assert.ok(!app.helper.calls.some(c=>c.method==='POST'))
  app.state.academic.password='fixture-password'
  const first=app.state.verifyAcademic()
  await app.state.verifyAcademic()
  assert.equal(app.helper.calls.filter(c=>c.method==='POST').length,1)
  release()
  await first
 }finally{await app.close()}
})
test('changing account clears an earlier identity even if its old read completes later',async()=>{
 let release,reads=0;const pending=new Promise(r=>release=r);const app=await harness('src/components/TeachingSelectionPanel.vue',async()=>{reads++;if(reads===1)return pending;return{data:initial()}},{identityOnly:true})
 try{await settle();app.helper.auth.user={id:902,schoolId:1,role:'STUDENT'};await settle();release({data:{enabled:true,bound:true,identity:{name:'合成旧账号',student_number:'SYN-OLD',class_name:'合成旧班'}}});await settle();assert.equal(app.state.state.identity,null);assert.equal(app.state.academic.username,'');assert.equal(app.state.academic.password,'');assert.equal(app.state.state.bound,false)}finally{await app.close()}
})
test('administrator unbinding clears displayed private identity on the next actual read',async()=>{
 let bound=true;const app=await harness('src/components/TeachingSelectionPanel.vue',async()=>({data:bound?{enabled:true,bound:true,identity:{name:'合成本人',student_number:'SYN-12',class_name:'合成2班'},options:[],selected:''}:initial()}),{identityOnly:true})
 try{await settle();assert.equal(app.state.state.identity.name,'合成本人');bound=false;await app.state.load();assert.equal(app.state.state.identity,null);assert.equal(app.state.state.bound,false);assert.ok(app.helper.calls.every(c=>c.method==='GET'))}finally{await app.close()}
})
test('closing the feature clears an earlier binding and renders an explicit unavailable state',async()=>{
 let enabled=true;const app=await harness('src/components/TeachingSelectionPanel.vue',async()=>({data:enabled?{enabled:true,bound:true,identity:{name:'合成本人',student_number:'SYN-12',class_name:'合成2班'},options:[],selected:''}:{enabled:false}}),{identityOnly:true})
 try{await settle();assert.equal(app.state.state.bound,true);enabled=false;await app.state.load();assert.equal(app.state.state.loaded,true);assert.equal(app.state.state.enabled,false);assert.equal(app.state.state.identity,null);assert.equal(app.state.state.bound,false);assert.equal(app.state.academic.username,'');assert.equal(app.state.academic.password,'')}finally{await app.close()}
})
test('a denied refresh clears private identity and all pending matching fields',async()=>{
 let denied=false;const app=await harness('src/components/TeachingSelectionPanel.vue',async()=>{if(denied)throw{response:{status:403}};return{data:{enabled:true,bound:true,identity:{name:'合成本人',student_number:'SYN-12',class_name:'合成2班'},options:[],selected:''}}},{identityOnly:true})
 try{await settle();assert.equal(app.state.state.identity.name,'合成本人');denied=true;await app.state.load();assert.equal(app.state.state.identity,null);assert.equal(app.state.state.bound,false);assert.equal(app.state.academic.username,'');assert.equal(app.state.academic.password,'');assert.match(app.state.state.error,/重新登录/)}finally{await app.close()}
})

test('the administrator personal identity reads only its own binding',async()=>{
 const app=await harness('src/components/TeachingSelectionPanel.vue',async()=>({data:initial()}))
 try{
  await settle()
  app.helper.auth.user={id:902,schoolId:1,role:'ADMIN'}
  await settle()
  assert.ok(app.helper.calls.length>0)
  assert.ok(app.helper.calls.every(c=>c.url==='/api/teaching/selection'&&c.method==='GET'))
 }finally{await app.close()}
})
