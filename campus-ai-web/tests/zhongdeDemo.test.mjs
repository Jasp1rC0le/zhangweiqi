import test from 'node:test'
import assert from 'node:assert/strict'
import { demoLessons, demoRoster } from '../src/utils/zhongdeDemo.js'
import { readFileSync } from 'node:fs'
test('synthetic roles only see their own lessons', () => {
  assert.deepEqual(demoLessons('teacher-a').map(x=>x.id), ['demo-one'])
  assert.deepEqual(demoLessons('teacher-b').map(x=>x.id), ['demo-two'])
  assert.equal(demoLessons('unknown').length, 0)
  assert.equal(demoRoster('teacher-a', 'demo-two').length, 0)
  assert.equal(demoLessons('counselor').length, 2)
})
test('unregistered students are present and demo resets cleanly', () => {
  const first=demoRoster('teacher-a','demo-one')
  assert.ok(first.every(x=>!x.registered))
  first[0].status='到课'
  assert.equal(demoRoster('teacher-a','demo-one')[0].status,'待点名')
})
test('legacy attendance URL remains an alias and demo is development only',()=>{
  const source=readFileSync(new URL('../src/router/index.js',import.meta.url),'utf8')
  assert.match(source,/path: '\/zhongde-attendance', alias: '\/teaching', name: 'teaching'/)
  assert.match(source,/import\.meta\.env\.DEV \? \[\{ path: '\/zhongde-demo'/)
})
