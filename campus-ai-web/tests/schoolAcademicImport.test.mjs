import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {controlHarness,domEnvironment,flush} from './helpers/controlHarness.mjs'
const snapshot={revision:1,semester:'合成学期',firstMonday:'2026-12-21',remindDays:7,importedAt:'2026-11-04T10:00:00Z',checkedAt:'2026-11-04T10:00:00Z',courses:[{name:'合成晚课',weekday:5,startTime:'18:20',endTime:'21:25',weeks:[1,2,3],room:'F1-110',teacher:'合成老师'}]}
const receipt={schedule:snapshot,occurrences:3,weeks:3,firstDate:'2026-12-25',profile:{name:'合成同学',studentNumber:'synthetic'},warnings:[]}
test('explicit academic action sends one scoped request, clears the password and adopts a checked receipt',async()=>{
 const restore=domEnvironment(),calls=[],events=[];let resolve
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1',revision:0,onImported:v=>events.push(v)},(...args)=>{calls.push(args);return new Promise(done=>{resolve=done})})
 try{h.state.form.username=' student ';h.state.form.password='synthetic-password';const task=h.state.sync();await flush();assert.equal(h.state.form.password,'');assert.equal(h.state.busy,true);await h.state.sync();assert.equal(calls.length,1);assert.match(calls[0][1].requestId,/^[0-9a-f-]{36}$/);assert.deepEqual(calls[0].slice(0,2),['/api/timetable/courses/academic/sync',{username:'student',password:'synthetic-password',revision:0,requestId:h.state.requestId,noticeVersion:'2026-11-04'}]);resolve({data:receipt});await task;assert.equal(events.length,1);assert.equal(events[0].owner,'101:1');assert.equal(events[0].date,'2026-12-25');assert.equal(h.state.busy,false);assert.equal(h.state.form.username,'')}finally{await h.close();restore()}
})
test('late school response cannot appear after account or session changes',async()=>{
 const restore=domEnvironment(),events=[];let resolve
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1',onImported:v=>events.push(v)},()=>new Promise(done=>{resolve=done}))
 try{h.state.form.username='student';h.state.form.password='synthetic-password';const task=h.state.sync();await flush();h.helper.userSessionGeneration.value++;await flush();assert.equal(h.state.form.username,'');assert.equal(h.state.busy,false);resolve({data:receipt});await task;assert.equal(events.length,0)}finally{await h.close();restore()}
})
test('a malformed optional attendance diagnostic cannot discard a valid committed timetable',async()=>{
 const restore=domEnvironment(),events=[]
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1',onImported:v=>events.push(v)},()=>({data:{...receipt,attendance:{state:'LINKED',comparison:{imported:999,attendance:1,matched:1,importedOnly:998,attendanceOnly:0}}}}))
 try{h.state.form.username='student';h.state.form.password='synthetic';await h.state.sync();assert.equal(events.length,1);assert.equal(h.state.unknown,false);assert.equal(events[0].attendance.state,'UNAVAILABLE');assert.equal(events[0].schedule.revision,1)}finally{await h.close();restore()}
})
test('uncertain commit and invalid receipts require a read before any resubmission',async()=>{
 const restore=domEnvironment(),events=[];let count=0
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1',onImported:v=>events.push(v)},path=>{if(path.includes('/requests/'))throw{response:{status:503}};count++;return{data:{...receipt,firstDate:'2026-12-24'}}})
 try{h.state.form.username='student';h.state.form.password='synthetic-password';await h.state.sync();assert.equal(h.state.unknown,true);assert.equal(events.length,0);h.state.form.password='synthetic-password';await h.state.sync();assert.equal(count,1)}finally{await h.close();restore()}
})
test('a lost POST response recovers the exact committed schedule and current student access without resending credentials',async()=>{
 const restore=domEnvironment(),events=[],reads=[];let posts=0,id
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1',onImported:v=>events.push(v)},(path,input)=>{
  if(path.endsWith('/sync')){posts++;id=input.requestId;throw new Error('synthetic lost response')}
  reads.push(path)
  if(path==='/api/teaching/access')return {data:{enabled:true,views:['STUDENT']}}
  return{data:{requestId:id,state:'SAVED',phase:'DONE',receipt:{requestId:id,revision:1,occurrences:3,weeks:3,firstDate:'2026-12-25',attendanceIssue:'ACTIVE_ROSTER_MISSING'},schedule:snapshot}}
 })
 try{h.state.form.username='student';h.state.form.password='synthetic';await h.state.sync();assert.equal(posts,1);assert.deepEqual(reads,[`/api/timetable/courses/academic/requests/${id}`,'/api/teaching/access']);assert.equal(events.length,1);assert.equal(events[0].schedule.revision,1);assert.deepEqual(events[0].attendance,{state:'LINKED',comparison:null});assert.equal(h.state.unknown,false);assert.equal(h.state.form.password,'')}finally{await h.close();restore()}
})
test('a saved receipt cannot transfer an attendance outcome into a new account session',async()=>{
 const restore=domEnvironment(),events=[];let id,resolveAccess,accessStarted
 const requesting=new Promise(resolve=>{accessStarted=resolve})
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1',onImported:value=>events.push(value)},(path,input)=>{
  if(path.endsWith('/sync')){id=input.requestId;throw new Error('synthetic lost response')}
  if(path==='/api/teaching/access'){accessStarted();return new Promise(resolve=>{resolveAccess=resolve})}
  return{data:{requestId:id,state:'SAVED',receipt:{requestId:id,revision:1,occurrences:3,weeks:3,firstDate:'2026-12-25'},schedule:snapshot}}
 })
 try{
  h.state.form.username='student';h.state.form.password='synthetic'
  const task=h.state.sync();await requesting
  h.helper.userSessionGeneration.value++
  resolveAccess({data:{enabled:true,views:['STUDENT']}})
  await task;assert.deepEqual(events,[]);assert.equal(h.state.checking,false)
 }finally{await h.close();restore()}
})
test('an explicit unsaved result unlocks another attempt and retains the precise failure reason',async()=>{
 const restore=domEnvironment();let id,posts=0
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1'},(path,input)=>{if(path.endsWith('/sync')){id=input.requestId;posts++;throw new Error('synthetic transport')}return{data:{requestId:id,state:'FAILED',phase:'COURSES',message:'合成课程读取超时，本次未保存'}}})
 try{h.state.form.username='student';h.state.form.password='synthetic';await h.state.sync();assert.equal(h.state.unknown,false);assert.match(h.state.error,/本次未保存/);const first=id;h.state.form.password='synthetic';await h.state.sync();assert.equal(posts,2);assert.notEqual(first,id)}finally{await h.close();restore()}
})
test('a running sync can be reconciled repeatedly by GET and never repeats the school POST',async()=>{
 const restore=domEnvironment(),events=[];let id,posts=0,reads=0
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1',onImported:v=>events.push(v)},(path,input)=>{if(path.endsWith('/sync')){posts++;id=input.requestId;throw new Error('synthetic response timeout')}if(path==='/api/teaching/access')throw new Error('合成权限查询超时');reads++;return{data:reads===1?{requestId:id,state:'RUNNING',phase:'COURSES',completedWeeks:2,totalWeeks:3}:{requestId:id,state:'SAVED',receipt:{requestId:id,revision:1,occurrences:3,weeks:3,firstDate:'2026-12-25'},schedule:snapshot}}})
 try{h.state.form.username='student';h.state.form.password='synthetic';await h.state.sync();assert.equal(h.state.unknown,true);assert.match(h.state.progress,/2\/3/);await h.state.checkResult(true);assert.equal(posts,1);assert.equal(reads,2);assert.equal(events.length,1);assert.equal(events[0].attendance.state,'UNAVAILABLE');assert.equal(h.state.unknown,false)}finally{await h.close();restore()}
})
test('credential errors permit correction while disabled and incomplete forms do not send',async()=>{
 const restore=domEnvironment();let count=0
 const h=await controlHarness('SchoolAcademicImport',{scope:'101:1'},()=>{count++;throw{response:{status:422,data:{message:'教务账号或密码错误'}}}})
 try{await h.state.sync();assert.equal(count,0);h.state.form.username='student';h.state.form.password='synthetic';h.props.disabled=true;await h.state.sync();assert.equal(count,0);h.props.disabled=false;await h.state.sync();assert.equal(h.state.unknown,false);assert.equal(h.state.error,'教务账号或密码错误');assert.equal(h.state.form.password,'')}finally{await h.close();restore()}
})
test('registration rejects non-ASCII usernames before sending and permits Chinese nicknames',()=>{
 const source=readFileSync(new URL('../src/views/LoginView.vue',import.meta.url),'utf8'),method=source.slice(source.indexOf('async function submitRegistration'),source.indexOf('async function openContact'))
 assert.ok(method.indexOf('/^[A-Za-z0-9_]+$/')<method.indexOf('await authStore.register'));assert.match(source,/placeholder="3–50 位英文、数字或下划线"/);assert.doesNotMatch(method,/nickname.*A-Za-z/)
 const school=readFileSync(new URL('../src/components/SchoolAcademicImport.vue',import.meta.url),'utf8');assert.doesNotMatch(school,/localStorage|sessionStorage|console\./)
})

test('school synchronization opens the current teaching week instead of the first week of term',async()=>{
 const {academicLandingDate}=await import('../src/utils/schoolAcademicSync.js')
 assert.equal(academicLandingDate(receipt,'2027-01-01'),'2027-01-01')
 assert.equal(academicLandingDate(receipt,'2027-01-10'),'2027-01-10')
 assert.equal(academicLandingDate(receipt,'2027-01-11'),'2026-12-25')
 assert.equal(academicLandingDate(receipt,'2026-12-20'),'2026-12-25')
})
