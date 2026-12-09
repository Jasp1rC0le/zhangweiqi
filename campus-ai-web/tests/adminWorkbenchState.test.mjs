import test from 'node:test'
import assert from 'node:assert/strict'
import {harness,settle} from './helpers/teachingComponentHarness.mjs'
const options={classes:[{id:'class2',name:'合成2班',members:30}],students:[{id:'studentA',name:'合成甲',user_id:null},{id:'studentB',name:'合成乙',user_id:null}],teachers:[{id:4,username:'qa_teacher'}]}
const handler=async url=>({data:url.endsWith('/options')?options:url.includes('/workbench/lessons/')?{items:[],page:0,total:0}:[]})
test('view changes and edited filters retain the actual applied student until a new query',async()=>{
 const app=await harness('src/views/TeachingAdminWorkbenchView.vue',handler);try{await settle();await app.state.chooseMode('STUDENT');app.state.studentId='studentA';await app.state.load();assert.equal(app.state.currentStudent.name,'合成甲');app.state.studentId='studentB';assert.equal(app.state.currentStudent.name,'合成甲');assert.equal(app.state.filtersChanged,true);await app.state.openLesson({id:'lesson'});assert.equal(app.helper.calls.findLast(c=>c.url.endsWith('/workbench/lessons/lesson')).params.studentId,'studentA');await app.state.load();assert.equal(app.state.currentStudent.name,'合成乙');for(const mode of ['STATS','SOURCE','TEACHER']){await app.state.chooseMode(mode);assert.equal(app.state.mode,mode)}}finally{await app.close()}
})
test('uncertain correction preserves the reviewed version, request id and reason for a safe retry',async()=>{
 let fail=true;const app=await harness('src/views/TeachingAdminWorkbenchView.vue',async(url,method)=>{if(method==='POST'&&fail)throw new Error('synthetic uncertain write');return {data:url.endsWith('/options')?options:url.endsWith('/correction')?{revision:7,status:'UNKNOWN'}:url.includes('/workbench/lessons/')?{items:[],page:0,total:1}:[]}})
 try{await settle();await app.state.openLesson({id:'lesson'});await app.state.edit({student_id:'studentA',student_name:'合成甲'});app.state.editor.status='ON_TIME';app.state.editor.reason='合成核验依据';const requestId=app.state.editor.requestId;await app.state.save();assert.equal(app.state.editor.requestId,requestId);assert.ok(app.state.error);fail=false;await app.state.save();const writes=app.helper.calls.filter(c=>c.method==='POST');assert.equal(writes.length,2);assert.deepEqual(writes[0].body,writes[1].body);assert.equal(writes[1].body.revision,7);assert.equal(writes[1].body.previousStatus,'UNKNOWN');assert.equal(writes[1].body.reason,'合成核验依据');assert.equal(app.state.editor,null);assert.match(app.state.notice,/qa_admin/)}finally{await app.close()}
})
test('ordinary identity clears the administrator data and does not reload privileged options',async()=>{
 const app=await harness('src/views/TeachingAdminWorkbenchView.vue',handler);try{await settle();assert.equal(app.state.options.students.length,2);const n=app.helper.calls.length;app.helper.auth.user={id:902,schoolId:1,role:'STUDENT',username:'qa_student'};await settle();assert.deepEqual(app.state.options.students,[]);assert.deepEqual(app.state.lessons,[]);assert.equal(app.state.detail,null);assert.equal(app.helper.calls.length,n)}finally{await app.close()}
})
test('intake course and sports filter changes clear previous teacher authorization fields',async()=>{
 const app=await harness('src/components/TeachingIntakePanel.vue',async url=>({data:url.endsWith('/intake-status')?{enabled:true,active:30,pending:2,published:0,sourceVerified:1}:url.endsWith('/candidates')?[{id:'ordinary',course:'合成概率',first_period:1,last_period:2},{id:'sport',course:'体育',first_period:3,last_period:4}]:[]}));try{await settle();assert.equal(app.state.ordinaryCount,1);assert.equal(app.state.sportCount,1);assert.equal(app.state.visibleCandidates.length,1);app.state.form.teacherId=4;app.state.form.evidenceRef='旧依据';app.state.chosen='ordinary';await app.state.choose();assert.equal(app.state.form.teacherId,'');assert.equal(app.state.form.evidenceRef,'');app.state.form.teacherId=5;app.state.form.evidenceRef='其他依据';app.state.courseFilter='SPORT';await settle();assert.equal(app.state.chosen,'');assert.equal(app.state.form.teacherId,'');assert.equal(app.state.visibleCandidates[0].id,'sport')}finally{await app.close()}
})

test('catalog exposes configured course and roster relations without treating them as account authority',async()=>{
 const course={id:'course1',name:'合成课程',teaching_code:'SYN.01'}
 const app=await harness('src/components/TeachingSourceCatalogPanel.vue',async url=>({data:url.endsWith('/catalog')?{items:[{...course,classes:['合成2班'],teachers:['合成教师'],arrangements:2,members:30}],total:1,page:0,totalPages:1}: {course,arrangements:[{teacher_label:'合成教师',classes:['合成2班'],weekday:3,first_period:1,last_period:4,weeks:'1-16',room:'合成教室'}],students:[{id:'studentA',name:'合成甲',classes:['合成2班'],student_number:'QA-1',account_bound:false}],total:1,page:0,totalPages:1,accountAccessGranted:false}}),{owner:'901:1:ADMIN',classes:[]})
 try{await settle();assert.equal(app.state.data.total,1);await app.state.openCourse(course,0);assert.equal(app.state.detail.total,1);assert.equal(app.state.detail.accountAccessGranted,false);assert.equal(app.state.detail.students[0].account_bound,false);await app.state.closeCourse();assert.equal(app.state.detail,null)}finally{await app.close()}
})

test('catalog roster navigation retains the applied class while a new filter is still a draft',async()=>{
 const app=await harness('src/components/TeachingSourceCatalogPanel.vue',async url=>({data:url.endsWith('/catalog')?{items:[],total:0,page:0,totalPages:0}:{course:{id:'course1'},arrangements:[],students:[],total:0,page:0,totalPages:0}}),{owner:'901:1:ADMIN'})
 try{await settle();app.state.classId='class2';await app.state.load();app.state.classId='class3';assert.equal(app.state.filtersChanged,true);await app.state.openCourse({id:'course1'});assert.equal(app.helper.calls.findLast(c=>c.url.endsWith('/catalog/course1')).params.classId,'class2')}finally{await app.close()}
})

test('administrator total and delegated attendance records use the selected teacher with the actual admin session',async()=>{
 const app=await harness('src/views/TeachingAdminWorkbenchView.vue',async url=>({data:url.endsWith('/options')?options:url.endsWith('/summary')?{subjects:12,teachingGroups:30,arrangements:99,activeStudents:123,teacherProfiles:22,formalCourses:0}:url.endsWith('/records')?{items:[{id:'audit1',actor_id:901,teacher_id:4,delegated:true}],page:0,total:1,totalPages:1}:[]}))
 try{await settle();assert.equal(app.state.overview.subjects,12);app.state.teacherId='4';await app.state.chooseMode('RECORDS');assert.equal(app.state.records.total,1);await app.state.recordKind(true);const call=app.helper.calls.findLast(c=>c.url.endsWith('/records'));assert.equal(call.params.teacherId,'4');assert.equal(call.params.delegated,true);assert.equal(app.helper.auth.user.id,901);assert.equal(app.state.records.items[0].actor_id,901)}finally{await app.close()}
})

test('source teachers and numeric authenticated accounts use distinct filters',async()=>{
 const app=await harness('src/views/TeachingAdminWorkbenchView.vue')
 try{await settle();app.state.mode='TEACHER';app.state.teacherId=4;assert.equal(app.state.params().teacherId,4);assert.equal(app.state.params().sourceTeacherId,undefined);app.state.teacherId='source:source-teacher';assert.equal(app.state.params().teacherId,undefined);assert.equal(app.state.params().sourceTeacherId,'source-teacher')}finally{await app.close()}
})

test('a statistics lesson opens the actual admin roll-call view with its Beijing date and captured class',async()=>{
 const lesson={id:'lessonFromStats',course:'合成课程',starts_at:'2026-11-03T23:30:00Z',class_name:'合成2班'}
 const app=await harness('src/views/TeachingAdminWorkbenchView.vue',async url=>({data:url.endsWith('/options')?options:url.includes('/workbench/lessons/')?{items:[],page:0,total:30}:url.endsWith('/workbench/lessons')?[lesson]:{}}))
 try{await settle();app.state.teacherId='source:oldTeacher';app.state.studentId='oldStudent';await app.state.chooseMode('STATS');await app.state.openAnalyticsLesson({lesson_id:lesson.id,class_id:'class2',starts_at:lesson.starts_at});const request=app.helper.calls.findLast(call=>call.url.endsWith('/workbench/lessons'));assert.equal(request.params.from,'2026-11-04');assert.equal(request.params.to,'2026-11-04');assert.equal(request.params.classId,'class2');assert.equal(request.params.teacherId,undefined);assert.equal(request.params.sourceTeacherId,undefined);assert.equal(app.state.mode,'TEACHER');assert.equal(app.state.activeLesson.id,lesson.id);assert.equal(app.state.detail.total,30);assert.equal(app.helper.auth.user.id,901)}finally{await app.close()}
})

test('admin stages an unknown row in draft and saves explicitly with actor and retry key',async()=>{
 const app=await harness('src/views/TeachingAdminWorkbenchView.vue',async (url,method)=>({data:url.endsWith('/options')?options:url.endsWith('/summary')?{}:url.endsWith('/correction')&&method==='GET'?{revision:0,status:'UNKNOWN'}:url.includes('/workbench/lessons/')?{items:[{student_id:'studentA',student_name:'合成甲',status:'UNKNOWN'}],page:0,total:1}:[]}))
 try{
  await settle();await app.state.openLesson({id:'lesson'});
  app.state.stageMark({student_id:'studentA',student_name:'合成甲',status:'UNKNOWN'},'ON_TIME');
  assert.equal(app.helper.calls.filter(c=>c.method==='POST').length,0,'clicking a status must stage locally without auto-saving');
  assert.equal(app.state.pendingCount,1);
  // Misclick can be changed freely or reverted before saving
  app.state.stageMark({student_id:'studentA',student_name:'合成甲',status:'UNKNOWN'},'LATE');
  assert.equal(app.state.effectiveStatus({student_id:'studentA',status:'UNKNOWN'}),'LATE');
  app.state.stageMark({student_id:'studentA',student_name:'合成甲',status:'UNKNOWN'},'ON_TIME');
  await app.state.savePendingMarks();
  const write=app.helper.calls.find(c=>c.method==='POST');
  assert.equal(write.body.reason,'管理员课堂点名或更正');assert.equal(write.body.previousStatus,'UNKNOWN');assert.equal(write.body.status,'ON_TIME');assert.ok(write.body.requestId);assert.equal(app.state.pendingCount,0);assert.match(app.state.notice,/qa_admin/)
 }finally{await app.close()}
})

test('a failed student lookup cannot display the teacher list, and can be retried in place', async () => {
  let fail = false
  const app = await harness('src/views/TeachingAdminWorkbenchView.vue', async url => {
    if (!url.endsWith('/workbench/lessons')) return {data:url.endsWith('/options') ? options : {}}
    if (fail) throw new Error('lookup failed')
    return {data:[{id:'lesson'}]}
  })
  try {
    await settle()
    await app.state.chooseMode('TEACHER')
    assert.equal(app.state.lessons.length, 1)
    fail = true
    await app.state.chooseMode('STUDENT')
    assert.equal(app.state.lessons.length, 0)
    assert.equal(app.state.appliedFilters, null)
    assert.equal(app.state.retryPage, 0)
    assert.ok(app.state.error)
    fail = false
    await app.state.load(app.state.retryPage)
    assert.equal(app.state.lessons.length, 1)
    assert.equal(app.state.error, '')
    fail = true
    await app.state.chooseMode('RECORDS')
    await app.state.chooseMode('TEACHER')
    assert.ok(app.state.error)
    await app.state.chooseMode('SOURCE')
    assert.equal(app.state.error, '')
    assert.equal(app.state.retryPage, null)
  } finally { await app.close() }
})

test('a failed overview read stays recoverable independently of a successful lesson query', async () => {
  let fail = true
  const app = await harness('src/views/TeachingAdminWorkbenchView.vue', async url => {
    if (url.endsWith('/summary') && fail) throw new Error('summary unavailable')
    return {data:url.endsWith('/summary') ? {subjects:0} : url.endsWith('/options') ? options : []}
  })
  try {
    await settle()
    await app.state.chooseMode('TEACHER')
    assert.equal(app.state.overview, null)
    assert.ok(app.state.overviewError)
    fail = false
    await app.state.readOverview()
    assert.equal(app.state.overview.subjects, 0)
    assert.equal(app.state.options.students.length, 2)
    assert.equal(app.state.overviewError, '')
  } finally { await app.close() }
})

test('admin traceless edit stages locally and submits traceless=true on explicit save', async () => {
  const app = await harness('src/views/TeachingAdminWorkbenchView.vue', async (url, method) => ({
    data: url.endsWith('/options') ? options
      : url.endsWith('/summary') ? {}
      : url.endsWith('/correction') && method === 'GET' ? { revision: 3, status: 'ABSENT' }
      : url.includes('/workbench/lessons/') ? { items: [{ student_id: 'studentA', student_name: '合成甲', status: 'ABSENT' }], page: 0, total: 1 }
      : [],
  }))
  try {
    await settle()
    app.state.tracelessMode = true
    await app.state.openLesson({ id: 'lesson' })
    app.state.stageMark({ student_id: 'studentA', student_name: '合成甲', status: 'ABSENT' }, 'ON_TIME', true)
    assert.equal(app.helper.calls.filter(c => c.method === 'POST').length, 0)
    await app.state.savePendingMarks()
    const write = app.helper.calls.find(c => c.method === 'POST')
    assert.equal(write.body.traceless, true)
    assert.equal(write.body.reason, '')
    assert.equal(write.body.previousStatus, 'ABSENT')
    assert.equal(write.body.status, 'ON_TIME')
    assert.match(app.state.notice, /无痕/)
  } finally { await app.close() }
})
