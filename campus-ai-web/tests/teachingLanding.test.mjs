import test from 'node:test'
import assert from 'node:assert/strict'
import {teachingLanding} from '../src/utils/teachingLanding.js'
test('authenticated teaching views select their own landing without claiming another account',async()=>{
 for(const view of ['TEACHER','STUDENT','COUNSELOR','SECRETARY']){const target=await teachingLanding({user:{role:'STUDENT'},readAccess:async()=>({enabled:true,views:[view]})});assert.ok(target.includes('view='+view));assert.ok(!target.includes('userId'))}
 assert.equal(await teachingLanding({user:{role:'ADMIN'},readAccess:async()=>{throw Error('not needed')}}),'/zhongde-admin')
})
test('unbound teacher identity, disabled feature and read failure do not grant or fake a point-taking home',async()=>{
 for(const response of [{enabled:true,views:[]},{enabled:false,views:['TEACHER']},{}])assert.equal(await teachingLanding({user:{role:'TEACHER'},readAccess:async()=>response}),'/chat')
 assert.equal(await teachingLanding({readAccess:async()=>{throw Error('offline')}}),'/chat')
})
test('an explicit requested workspace page is preserved',async()=>{
 assert.equal(await teachingLanding({destination:'/timetable',user:{role:'ADMIN'},readAccess:async()=>{throw Error('must not call')}}),'/timetable')
})
