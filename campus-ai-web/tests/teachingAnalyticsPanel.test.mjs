import test from 'node:test'
import assert from 'node:assert/strict'
import {harness,settle} from './helpers/teachingComponentHarness.mjs'
const pending=(count=30)=>({expected:count,marked:0,unmarked:count,absent:0,on_time:0,late:0,excused:0,early_leave:0,absence_rate:null})
const marked=()=>({expected:1,marked:1,unmarked:0,absent:1,on_time:0,late:0,excused:0,early_leave:0,absence_rate:100})
function handler(url,method,body,config={}){
 const query=config.params||{},metric=query.studentId?marked():pending()
 if(url.endsWith('/options'))return {data:[{id:'classA',name:'合成甲班',college:'合成学院',major:'物联网工程'},{id:'classB',name:'合成乙班',college:'合成学院',major:'自动化'}]}
 if(url.endsWith('/students'))return {data:{items:[{...marked(),student_id:'studentA',student_name:'合成学生',student_number:'SYN-1'}],total:1,page:0,totalPages:1}}
 if(url.endsWith('/lessons'))return {data:{items:[{...metric,lesson_id:'lessonA',class_id:query.classId||'classA',class_name:'合成甲班',course:'合成课程',teacher:'合成教师',room:'合成教室',starts_at:'2026-11-04T00:30:00Z',started:true}],total:1,page:query.page||0,totalPages:1}}
 const semester=query.semester?'2026–2027 第一学期':undefined
 const from=query.from||(semester?'2026-09-07':undefined),to=query.to||(semester?'2027-01-15':undefined)
 return {data:{summary:metric,classes:[{...metric,class_id:'classA',class_name:'合成甲班'}],trend:[{...metric,day:from}],from,to,semester,trendUnit:semester?'WEEK':'DAY'}}
}
const props={owner:'synthetic:1',view:'COUNSELOR'}
test('statistics starts with the total across the authorized view',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,props)
 try {
  await settle()
  const query=app.helper.calls.find(call=>call.url==='/api/teaching/analytics')
  assert.equal(app.state.scopeKind,'ALL')
  assert.equal(app.state.statisticsLabel,'全部授权班级')
  assert.equal(query.params.classId,undefined)
  assert.equal(query.params.majorClassId,undefined)
  assert.equal(app.state.overview.summary.absence_rate,null)
  assert.equal(app.state.overview.summary.unmarked,30)
  assert.ok(app.helper.calls.every(call=>call.params.view==='COUNSELOR'))
 } finally {await app.close()}
})
test('class and major filters narrow the total without retaining a previous class key',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,props)
 try {
  await settle()
  app.state.scopeKind='CLASS'
  app.state.classId='classB'
  app.state.changeScope()
  await settle()
  assert.equal(app.state.statisticsLabel,'合成乙班')
  assert.equal(app.helper.calls.at(-1).params.classId,'classB')
  assert.equal(app.helper.calls.at(-1).params.majorClassId,undefined)
  app.state.scopeKind='MAJOR'
  app.state.changeScope()
  await settle()
  assert.equal(app.state.statisticsLabel,'自动化')
  assert.equal(app.helper.calls.at(-1).params.classId,undefined)
  assert.equal(app.helper.calls.at(-1).params.majorClassId,'classB')
  assert.equal(app.state.statisticsScope.majorClassId,'classB')
  assert.equal(app.state.statisticsScope.semester,app.state.applied.semester)
  assert.equal(app.state.statisticsScope.questionDates,false)
  app.state.scopeKind='ALL'
  app.state.changeScope()
  await settle()
  assert.equal(app.state.statisticsLabel,'全部授权班级')
  assert.equal(app.helper.calls.at(-1).params.classId,undefined)
  assert.equal(app.helper.calls.at(-1).params.majorClassId,undefined)
 } finally {await app.close()}
})
test('semester defaults are resolved by the server and explicit dates bind the panel and its assistant', async () => {
 const app = await harness('src/components/TeachingAnalyticsPanel.vue', handler, props)
 try {
  await settle()
  const termQuery = app.helper.calls.find(call => call.url === '/api/teaching/analytics')
  assert.equal(termQuery.params.semester, 'CURRENT')
  assert.equal(termQuery.params.from, undefined)
  assert.equal(app.state.applied.from, '2026-09-07')
  assert.equal(app.state.trendUnit, '每周')
  assert.equal(app.state.statisticsScope.questionDates, true)

  app.state.period = 'DATES'
  app.state.from = '2026-11-08'
  app.state.to = '2026-11-14'
  assert.equal(app.state.filtersChanged, true)
  assert.equal(app.helper.calls.at(-1), termQuery)
  await app.state.apply()
  await app.state.choose('STUDENTS')
  assert.equal(app.helper.calls.at(-1).params.from, '2026-11-08')
  assert.equal(app.helper.calls.at(-1).params.to, '2026-11-14')
  assert.equal(app.state.statisticsScope.questionDates, false)
  assert.equal(app.state.trendUnit, '每日')

  app.state.period = 'CURRENT'
  await app.state.apply()
  assert.equal(app.helper.calls.at(-1).params.semester, '2026–2027 第一学期')
  assert.equal(app.state.applied.to, '2027-01-15')
  assert.equal(app.state.statisticsScope.questionDates, true)
 } finally {
  await app.close()
 }
})
test('lesson and person drilldowns use stable identifiers while draft filters remain unapplied',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,props)
 try{await settle();const originalTo=app.state.applied.to;app.state.period='DATES';app.state.to='2026-11-03';assert.equal(app.state.filtersChanged,true);await app.state.inspectLesson({lesson_id:'lessonA',class_id:'classA',course:'合成课程',starts_at:'2026-11-03T23:50:00Z'});assert.equal(app.state.applied.to,originalTo);assert.equal(app.state.statisticsScope.from,'2026-11-04');assert.equal(app.state.statisticsScope.questionDates,false);assert.equal(app.state.applied.lessonId,'lessonA');assert.equal(app.state.mode,'STUDENTS');const person=app.state.page.items[0];await app.state.inspectStudent(person);assert.equal(app.state.applied.studentId,'studentA');assert.equal(app.state.applied.lessonId,undefined);assert.equal(app.state.mode,'LESSONS');await app.state.clearContext();assert.equal(app.state.applied.studentId,undefined);assert.equal(app.state.context,null)}finally{await app.close()}
})
test('view and owner changes clear privileged records even if an older read later completes',async()=>{
 let release;const delayed=new Promise(resolve=>{release=resolve})
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',async (...args)=>args[0].endsWith('/options')?handler(...args):delayed,props)
 try{await settle();app.props.owner='';await settle();assert.equal(app.state.overview,null);assert.equal(app.state.page,null);assert.deepEqual(app.state.options,[]);release(handler('/api/teaching/analytics','GET',null,{params:{from:'2026-11-04',to:'2026-11-04'}}));await settle();assert.equal(app.state.overview,null);assert.equal(app.state.page,null)}finally{await app.close()}
})
test('refresh waits for the parent editing lock to clear',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,{...props,disabled:false,refresh:0})
 try{await settle();const previous=app.helper.calls.length;app.props.disabled=true;await settle();app.props.refresh=1;await settle();assert.equal(app.helper.calls.length,previous);app.props.disabled=false;await settle();assert.ok(app.helper.calls.length>previous)}finally{await app.close()}
})
test('malformed source ratios produce an error rather than a zero-valued chart',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',(...args)=>{const r=handler(...args);if(args[0]==='/api/teaching/analytics')r.data.summary.absence_rate='#N/A';return r},props)
 try{await settle();assert.equal(app.state.overview,null);assert.match(app.state.error,/统计/)}finally{await app.close()}
})

test('initial editing/loading lock defers initialization and then loads the real dashboard',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,{...props,disabled:true})
 try{await settle();assert.equal(app.helper.calls.length,0);assert.equal(app.state.overview,null);app.props.disabled=false;await settle();assert.equal(app.state.overview.summary.unmarked,30);assert.equal(app.state.mode,'CLASSES');assert.ok(!app.helper.calls.some(call=>call.url.endsWith('/lessons')))}finally{await app.close()}
})
test('personal search is a paged authorized read and does not change the scope totals',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,props)
 try{await settle();const summary=app.state.overview.summary;await app.state.choose('STUDENTS');app.state.personSearch=' 合成 ';await app.state.findPerson();const call=app.helper.calls.at(-1);assert.equal(call.method,'GET');assert.equal(call.url,'/api/teaching/analytics/students');assert.equal(call.params.view,'COUNSELOR');assert.equal(call.params.search,'合成');assert.equal(call.params.page,0);assert.equal(app.state.overview.summary,summary)}finally{await app.close()}
})

test('retry restores class options after their first read fails instead of bypassing the missing selector',async()=>{
 let fail=true
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',(...args)=>{if(args[0].endsWith('/options')&&fail){fail=false;throw new Error('synthetic options read failure')}return handler(...args)},props)
 try{await settle();assert.equal(app.state.overview,null);assert.equal(app.state.optionsReady,false);assert.ok(app.state.error);await app.state.retry();await settle();assert.equal(app.state.optionsReady,true);assert.equal(app.state.options.length,2);assert.equal(app.state.overview.summary.unmarked,30);assert.equal(app.helper.calls.filter(call=>call.url.endsWith('/options')).length,2)}finally{await app.close()}
})
test('a denied options retry stays denied and never falls through to a broader overview request',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',()=>{throw {response:{status:403,data:{message:'合成范围未授权'}}}},props)
 try{await settle();await app.state.retry();await settle();assert.equal(app.state.optionsReady,false);assert.equal(app.state.overview,null);assert.equal(app.state.error,'合成范围未授权');assert.ok(app.helper.calls.every(call=>call.url.endsWith('/options')))}finally{await app.close()}
})

test('leadership defaults to classes and prioritizes absences without mutating the server summary',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',(...args)=>{const r=handler(...args);if(args[0]==='/api/teaching/analytics')r.data.classes=[{...pending(3),class_id:'pending',class_name:'待点班'},{...marked(),class_id:'absent',class_name:'缺勤班'},{...pending(0),class_id:'empty',class_name:'未开班'}];return r},props)
 try{await settle();assert.equal(app.state.mode,'CLASSES');assert.equal(app.state.filtersOpen,false);assert.deepEqual(app.state.classRows.map(r=>r.class_id),['absent','pending','empty']);assert.deepEqual(app.state.overview.classes.map(r=>r.class_id),['pending','absent','empty']);assert.equal(app.state.overview.summary.absence_rate,null);assert.equal(app.state.overview.summary.absent,0)}finally{await app.close()}
})
test('class drilldown preserves authorized scope and supports returning to the class list',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,props)
 try{await settle();await app.state.inspectClass(app.state.classRows[0]);assert.equal(app.state.mode,'LESSONS');assert.equal(app.state.applied.classId,'classA');assert.equal(app.helper.calls.at(-1).params.classId,'classA');await app.state.choose('CLASSES');assert.equal(app.state.mode,'CLASSES');assert.equal(app.state.classRows.length,1);assert.ok(app.helper.calls.every(c=>c.params.view==='COUNSELOR'))}finally{await app.close()}
})

test('closing the date controls restores the applied period and clears the unconfirmed filter',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,props)
 try{
  await settle()
  const reads=app.helper.calls.length
  app.state.toggleDateFilters()
  app.state.period='DATES'
  assert.equal(app.state.filtersChanged,true)
  app.state.closeDateFilters()
  assert.equal(app.state.period,'CURRENT')
  assert.equal(app.state.filtersOpen,false)
  assert.equal(app.state.filtersChanged,false)
  assert.equal(app.helper.calls.length,reads)
 }finally{await app.close()}
})

test('date changes preserve a drilled class, and returning from a lesson restores that class with the applied dates',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,props)
 try{
  await settle()
  await app.state.inspectClass(app.state.classRows[0])
  app.state.toggleDateFilters()
  app.state.period='DATES'
  app.state.from='2026-11-01'
  app.state.to='2026-11-09'
  await app.state.apply()
  assert.equal(app.state.applied.classId,'classA')
  assert.equal(app.state.applied.semester,undefined)
  assert.equal(app.state.context.kind,'CLASS')
  await app.state.inspectLesson({lesson_id:'lessonA',class_id:'classA',course:'合成课程',starts_at:'2026-11-04T00:00:00Z'})
  await app.state.returnTo(1)
  assert.equal(app.state.applied.classId,'classA')
  assert.equal(app.state.applied.lessonId,undefined)
  assert.equal(app.state.applied.from,'2026-11-01')
  assert.equal(app.state.applied.to,'2026-11-09')
  assert.equal(app.state.mode,'LESSONS')
  assert.equal(app.state.context.kind,'CLASS')
 }finally{await app.close()}
})

test('switching tabs retains current content until the next list is ready and caches repeat reads',async()=>{
 let release;let delay=true
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',async(...args)=>{if(args[0].endsWith('/students')&&delay)await new Promise(r=>{release=r});return handler(...args)},props)
 try{await settle();const previous=app.state.overview;const wait=app.state.choose('STUDENTS');await settle();assert.equal(app.state.mode,'CLASSES');assert.equal(app.state.overview,previous);release();await wait;assert.equal(app.state.mode,'STUDENTS');delay=false;await app.state.choose('CLASSES');const calls=app.helper.calls.length;await app.state.choose('STUDENTS');assert.equal(app.helper.calls.length,calls);assert.equal(app.state.page.items[0].student_id,'studentA')}finally{await app.close()}
})
test('reopening a class reads its lesson details after refreshing the total',async()=>{
 let recorded=false
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',(url,method,body,config)=>{
  const response=handler(url,method,body,config)
  if(config?.params?.classId!=='classA')return response
  const counts=recorded?marked():pending(1)
  if(url.endsWith('/lessons'))Object.assign(response.data.items[0],counts)
  else Object.assign(response.data.summary,counts)
  return response
 },props)
 try{
  await settle()
  await app.state.inspectClass(app.state.classRows[0])
  assert.equal(app.state.page.items[0].unmarked,1)
  await app.state.returnTo(0)
  recorded=true
  await app.state.inspectClass(app.state.classRows[0])
  assert.equal(app.state.overview.summary.unmarked,0)
  assert.equal(app.state.page.items[0].unmarked,0)
  assert.equal(app.helper.calls.filter(call=>call.url.endsWith('/lessons')&&call.params.classId==='classA').length,2)
 }finally{await app.close()}
})

test('teacher drilldown sends the stable teacher key and updates the corresponding trend',async()=>{
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',(...args)=>args[0].endsWith('/teachers')?{data:{items:[{...pending(),teacher_key:'account:2',teacher:'合成教师',lessons:2,classes:1}],total:1,totalPages:1,page:0}}:handler(...args),props)
 try{await settle();await app.state.choose('TEACHERS');assert.equal(app.state.mode,'TEACHERS');await app.state.inspectTeacher(app.state.page.items[0]);assert.equal(app.state.applied.teacherKey,'account:2');assert.equal(app.state.context.kind,'TEACHER');assert.equal(app.state.mode,'LESSONS');assert.ok(app.helper.calls.filter(c=>c.url==='/api/teaching/analytics').at(-1).params.teacherKey);await app.state.clearContext();assert.equal(app.state.applied.teacherKey,undefined)}finally{await app.close()}
})

test('kpi tiles emit roster drilldown with the applied scope and requested status',async()=>{
 const received=[]
 const app=await harness('src/components/TeachingAnalyticsPanel.vue',handler,{...props,onRoster:payload=>received.push(payload)})
 try{
  await settle()
  app.state.openRoster('ABSENT')
  assert.equal(received.length,1)
  assert.equal(received[0].status,'ABSENT')
  assert.equal(received[0].semester,'2026–2027 第一学期')
  assert.equal(received[0].classId,'')
  app.state.scopeKind='CLASS'
  app.state.classId='classB'
  app.state.changeScope()
  await settle()
  app.state.openRoster('UNKNOWN')
  assert.equal(received.length,2)
  assert.equal(received[1].status,'UNKNOWN')
  assert.equal(received[1].classId,'classB')
 }finally{await app.close()}
})
