import test from 'node:test'
import assert from 'node:assert/strict'
import {studentRegistrationAccount,studentRegistrationOutcomeUncertain} from '../src/utils/studentRegistration.js'
const uuid=()=> '00000000-0000-4000-8000-000000000100'
test('student registration uses a private claim and keeps academic identifiers out of public account fields',()=>{
 const data=studentRegistrationAccount({studentNumber:' SYN-12 ',studentName:' 合成甲 '},uuid)
 assert.equal(data.username,'student_00000000000040008000000000000100');assert.equal(data.nickname,'同学');assert.deepEqual(data.studentIdentity,{studentNumber:'SYN-12',studentName:'合成甲'});assert.ok(!data.username.includes('SYN-12'));assert.ok(!data.nickname.includes('合成甲'))
})
test('an uncertain retry reuses the same nonacademic username rather than creating another account',()=>{
 const first=studentRegistrationAccount({studentNumber:'SYN-12',studentName:'合成甲'},uuid);const next=studentRegistrationAccount({studentNumber:'SYN-12',studentName:'合成甲',studentAlias:first.username},()=>{throw Error('must not allocate another alias')});assert.equal(first.username,next.username)
})
test('missing, oversized or control-character matching fields never dispatch registration data',()=>{
 for(const form of [{studentNumber:'',studentName:'合成甲'},{studentNumber:'SYN-12',studentName:''},{studentNumber:'SYN-12',studentName:'甲'.repeat(101)},{studentNumber:'SYN\n12',studentName:'合成甲'}])assert.throws(()=>studentRegistrationAccount(form,uuid))
})
test('a confirmed unavailable registration is distinct from an unknown network outcome',()=>{
 assert.equal(studentRegistrationOutcomeUncertain({response:{status:503,data:{message:'学籍注册尚未开放，本次未创建账号'}}}),false)
 assert.equal(studentRegistrationOutcomeUncertain({response:{status:409}}),false);assert.equal(studentRegistrationOutcomeUncertain({response:{status:400}}),false)
 assert.equal(studentRegistrationOutcomeUncertain(Error('network')),true);assert.equal(studentRegistrationOutcomeUncertain({response:{status:502}}),true)
})
