import test from 'node:test'
import assert from 'node:assert/strict'
import {staffTemporarySetup,staffSetupDestination} from '../src/utils/staffTemporaryLogin.js'
import {readFileSync} from 'node:fs'
import {parse as parseSfc} from '@vue/compiler-sfc'
import {parse} from '@babel/parser'
import vm from 'node:vm'
const code='A'.repeat(43),name='hechenglaoshi'
const response=()=>({status:202,data:{requiresPasswordSetup:true,username:name,serverNow:'2040-01-01T00:00:00Z',expiresAt:'2040-01-01T00:20:00Z'}})
test('temporary setup accepts only a bounded setup-only response for the entered account',()=>{
 assert.equal(staffTemporarySetup(response(),name).requiresPasswordSetup,true)
 for(const mutate of [r=>r.status=200,r=>r.data.username='another',r=>r.data.expiresAt='invalid',r=>r.data.expiresAt=r.data.serverNow,r=>r.data.expiresAt='2040-01-01T16:00:01Z',r=>r.data.token='forbidden',r=>r.data.user={id:1}]){const r=response();mutate(r);assert.throws(()=>staffTemporarySetup(r,name))}
 assert.equal(staffTemporarySetup({status:200,data:{token:'normal'}},name),null)
 assert.equal(staffSetupDestination(code),'/teacher-activation#code='+code)
 assert.throws(()=>staffSetupDestination('default123'))
})
const script=parseSfc(readFileSync(new URL('../src/views/LoginView.vue',import.meta.url),'utf8')).descriptor.scriptSetup.content
const node=parse(script,{sourceType:'module'}).program.body.find(n=>n.type==='FunctionDeclaration'&&n.id.name==='submitLogin')
function fixture(result){
 const navigations=[],context={authBusy:{value:false},loginError:{value:''},loading:{value:false},form:{username:name,password:code},identifierType:{value:'USERNAME'},route:{query:{}},disposed:false,userSessionGeneration:{value:2},authStore:{login:async()=>result,user:null},staffSetupDestination,router:{push:async to=>navigations.push(to)},teachingLanding:()=>{throw Error('Business landing must not run before setup')},loginFailureMessage:()=> 'denied'}
 return{context,navigations,run:vm.runInNewContext(script.slice(node.start,node.end)+'\nsubmitLogin',context)}
}
test('the actual login action clears the credential and enters setup without querying business pages',async()=>{
 const f=fixture({requiresPasswordSetup:true,sessionGeneration:2});await f.run();assert.deepEqual(f.navigations,['/teacher-activation#code='+code]);assert.equal(f.context.form.password,'');assert.equal(f.context.loading.value,false);assert.equal(f.context.loginError.value,'')
})
test('a delayed setup response cannot navigate after disposal or another identity change',async()=>{
 for(const state of ['disposed','changed']){const f=fixture({requiresPasswordSetup:true,sessionGeneration:2});if(state==='disposed')f.context.disposed=true;else f.context.userSessionGeneration.value=3;await f.run();assert.equal(f.navigations.length,0);assert.equal(f.context.form.password,'')}
})
