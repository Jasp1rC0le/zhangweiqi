import test from 'node:test'
import assert from 'node:assert/strict'
import {teacherActivationLocation,teacherActivationFlow,teachingStaffRoleLabel,teachingStaffScopeHint,teachingStaffActivationNext} from '../src/utils/teacherActivationFlow.js'
const code='A'.repeat(43),origin='https://synthetic.invalid'
test('secretaries see a read-only scope while counselors retain leave management and teachers retain roll call',()=>{
 assert.equal(teachingStaffRoleLabel('SECRETARY'),'书记');assert.match(teachingStaffScopeHint('SECRETARY'),/只读/);assert.match(teachingStaffScopeHint('COUNSELOR'),/请假/);assert.doesNotMatch(teachingStaffScopeHint('COUNSELOR'),/只读/);assert.match(teachingStaffActivationNext('SECRETARY'),/统计/);assert.doesNotMatch(teachingStaffActivationNext('SECRETARY'),/点名/);assert.match(teachingStaffActivationNext('TEACHER'),/点名/)
})
function fixture(request){const state={code:'',preview:null,busy:false,done:false,uncertain:false,error:''},form={password:'',confirm:'',privacyAccepted:false};return{state,form,flow:teacherActivationFlow({state,form,request})}}
test('activation secrets are accepted only from the same origin fragment, never from query strings',()=>{
 assert.equal(teacherActivationLocation(origin+'/teacher-activation#code='+code,origin).code,code);assert.equal(teacherActivationLocation(origin+'/teacher-activation?code='+code,origin).code,'');assert.equal(teacherActivationLocation('https://other.invalid/teacher-activation#code='+code,origin).code,'');assert.equal(teacherActivationLocation(origin+'/teacher-activation#code=姓名工号',origin).code,'')
})
test('the teacher sets a private password while profile and course selection never enter the public request',async()=>{
 const calls=[],a=fixture(async(url,body)=>{calls.push({url,body});return{data:{username:'hechenglaoshi',policyVersion:'synthetic-policy'}}});await a.flow.initialize(code);a.form.password=a.form.confirm='Synthetic-private-51';a.form.privacyAccepted=true;await a.flow.submit();assert.equal(a.state.done,true);assert.equal(a.state.code,'');assert.equal(a.form.password,'');assert.equal(a.form.confirm,'');assert.deepEqual(Object.keys(calls[1].body).sort(),['code','password','policyVersion','privacyAccepted']);assert.equal(calls.length,2);await a.flow.submit();assert.equal(calls.length,2)
})
test('double clicks never send two activation writes',async()=>{
 let release;const done=new Promise(r=>{release=r});let writes=0;const a=fixture(async url=>{if(url.endsWith('/preview'))return{data:{username:'hechenglaoshi',policyVersion:'synthetic'}};writes++;await done;return{}});await a.flow.initialize(code);a.form.password=a.form.confirm='Synthetic-private-51';a.form.privacyAccepted=true;const first=a.flow.submit();await a.flow.submit();assert.equal(writes,1);release();await first
})
test('an uncertain activation result clears secrets and directs normal login without an automatic retry',async()=>{
 let writes=0;const a=fixture(async url=>{if(url.endsWith('/preview'))return{data:{username:'hechenglaoshi',policyVersion:'synthetic'}};writes++;throw new Error('network')});await a.flow.initialize(code);a.form.password=a.form.confirm='Synthetic-private-51';a.form.privacyAccepted=true;await a.flow.submit();assert.equal(a.state.uncertain,true);assert.equal(a.state.code,'');assert.equal(a.form.password,'');assert.match(a.state.error,/登录核对/);await a.flow.submit();assert.equal(writes,1)
})
test('late preview responses cannot restore a disposed secret or identity',async()=>{
 let release;const response=new Promise(r=>{release=r});const a=fixture(()=>response);const pending=a.flow.initialize(code);a.flow.dispose();release({data:{username:'hechenglaoshi',policyVersion:'synthetic'}});await pending;assert.equal(a.state.code,'');assert.equal(a.state.preview,null)
})
