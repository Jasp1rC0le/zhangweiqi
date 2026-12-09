import test from 'node:test'
import assert from 'node:assert/strict'
import {adminTeachingDestination,adminWorkbenchQuery} from '../src/utils/adminTeachingEntry.js'
import {calendarBackDestination,calendarBackQuery} from '../src/utils/calendarReturnContext.js'
test('administrator keeps their own identity when entering teacher or leadership work pages',()=>{
 const query={tool:'roll-call',from:'2026-11-03',to:'2026-11-09',lesson:'00000000-0000-4000-8000-000000000001',userId:'someone-else'}
 const target=adminTeachingDestination({role:'ADMIN'},query)
 assert.equal(target.path,'/zhongde-admin');assert.equal(target.query.mode,'TEACHER');assert.equal(target.query.from,query.from);assert.equal(target.query.lesson,query.lesson);assert.equal(target.query.userId,undefined)
 assert.equal(adminTeachingDestination({role:'ADMIN'},{view:'COUNSELOR'}).query.mode,'STATS')
 assert.equal(adminTeachingDestination({role:'ADMIN'},{view:'STUDENT'}).query.mode,'STUDENT')
})
test('ordinary roles and unrelated admin workflows retain their existing permission checks',()=>{
 for(const role of ['TEACHER','STUDENT','COUNSELOR',undefined])assert.equal(adminTeachingDestination({role},{tool:'roll-call',role:'ADMIN'}),null)
 assert.equal(adminTeachingDestination({role:'ADMIN'},{tool:'evidence',view:'COUNSELOR'}),null)
 assert.equal(adminTeachingDestination({role:'ADMIN'},{tool:'identity-review'}),null)
})
test('administering students and opening the signed-in account’s own attendance use distinct entry points',()=>{
 const admin={role:'ADMIN'}
 assert.equal(adminTeachingDestination(admin,{view:'STUDENT',self:'1'}),null)
 assert.equal(adminTeachingDestination(admin,{view:'TEACHER',self:'1'}).query.mode,'TEACHER')
 assert.equal(adminTeachingDestination(admin,{view:'STUDENT',self:'1',tool:'roll-call'}).query.mode,'TEACHER')
 assert.equal(adminWorkbenchQuery({mode:'CLAIMS'}).mode,'SOURCE')
})
test('a dated lesson opens on its own day and retains both calendar return modes', () => {
 const date = '2026-11-12', lesson = '00000000-0000-4000-8000-000000000001'
 for (const showWeek of [false, true]) {
  const back = calendarBackQuery({ date, view: 'TEACHER', classId: '', page: 0, showWeek })
  const { query } = adminTeachingDestination({ role: 'ADMIN' }, { view: 'TEACHER', lesson, date, return: 'timetable', ...back })
  assert.deepEqual(adminWorkbenchQuery(query, '2026-11-15'), { mode: 'TEACHER', from: date, to: date, lessonId: lesson })
  assert.equal(query.return, 'timetable')
  assert.deepEqual(calendarBackDestination(query).to, { path: '/timetable', query: back })
 }
})
test('admin calendar navigation preserves explicit ranges and discards malformed return parameters', () => {
 const input = { view: 'TEACHER', lesson: '00000000-0000-4000-8000-000000000001', date: '2026-11-12',
  from: '2026-11-09', to: '2026-11-15', return: 'timetable', back: '1', backView: 'ADMIN' }
 const { query } = adminTeachingDestination({ role: 'ADMIN' }, input)
 assert.deepEqual(adminWorkbenchQuery(query), { mode: 'TEACHER', from: input.from, to: input.to, lessonId: input.lesson })
 assert.equal(query.return, 'timetable')
 assert.equal(calendarBackDestination(query).to, '/timetable')
})
test('workbench route input is bounded and cannot select an account identity',()=>{
 assert.equal(adminWorkbenchQuery({mode:'ACCOUNTS'},'2026-11-03').mode,'ACCOUNTS')
 assert.deepEqual(adminWorkbenchQuery({mode:'STATS',from:'2026-11-03',to:'2026-11-09',userId:999},'2026-11-03'),{mode:'STATS',from:'2026-11-03',to:'2026-11-09',lessonId:null})
 assert.equal(adminWorkbenchQuery({mode:'ADMIN',from:'2026-02-30',to:'2027-01-01'},'2026-11-03').from,'2026-11-03')
 assert.equal(adminWorkbenchQuery({from:'2026-11-03',to:'2027-01-01'},'2026-11-03').to,'2026-11-09')
 assert.equal(adminWorkbenchQuery({lesson:'../../other',teacherId:42},'2026-11-03').lessonId,null)
})
