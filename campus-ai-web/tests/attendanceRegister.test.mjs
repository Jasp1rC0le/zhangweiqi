import test from 'node:test'
import assert from 'node:assert/strict'
import {harness,settle} from './helpers/teachingComponentHarness.mjs'
const options={currentSemester:'2026–2027 第一学期',semesters:[{name:'2026–2027 第一学期'}],courses:[{id:'c1',name:'合成课程',semester:'2026–2027 第一学期'}],classes:[{id:'b1',name:'合成班级'}]}
function handler(url,method,body){
 if(url.endsWith('/options'))return {data:options}
 if(url.endsWith('/absence-warnings'))return {data:{missedHours:0,reachedThresholds:[],courses:[]}}
 if(url.endsWith('/lessons'))return {data:[{id:'l1'}]}
 return {data:{items:[],total:0,totalPages:0,page:body?.page||0,summary:{on_time:0,absent:0,excused:0,unmarked:0},filter:{...body?.filter,from:'2026-09-01',to:'2027-01-24'}}}
}
const props={owner:'synthetic:2',view:'TEACHER',expanded:true}
test('direct records opens current semester with compact filters and no future marks',async()=>{
 const app=await harness('src/components/AttendanceRegisterPanel.vue',handler,props)
 try{await settle();assert.equal(app.state.open,true);assert.equal(app.state.period,'SEMESTER');assert.equal(app.state.datesOpen,false);assert.equal(app.state.showFilters,false);const q=app.helper.calls.find(c=>c.url.endsWith('/page')).body.filter;assert.equal(q.view,'TEACHER');assert.equal(q.semester,options.currentSemester);assert.equal(q.from,null);assert.equal(q.includeFuture,false)}finally{await app.close()}
})
test('status changes and filter application keep role scope and close controls only after confirmed results',async()=>{
 const app=await harness('src/components/AttendanceRegisterPanel.vue',handler,props)
 try{await settle();await app.state.chooseStatus('ABSENT');assert.equal(app.state.applied.status,'ABSENT');app.state.showFilters=true;app.state.classId='b1';app.state.search='合成学生';await app.state.applyFilters();assert.equal(app.state.applied.classId,'b1');assert.equal(app.state.applied.search,'合成学生');assert.equal(app.state.applied.view,'TEACHER');assert.equal(app.state.showFilters,false);assert.equal(app.state.changed,false)}finally{await app.close()}
})
test('invalid or inverted dates do not request records or discard displayed results',async()=>{
 const app=await harness('src/components/AttendanceRegisterPanel.vue',handler,props)
 try{await settle();const data=app.state.data;await app.state.choosePeriod('DATES');app.state.from='2026-11-05';app.state.to='2026-11-04';const count=app.helper.calls.length;await app.state.applyFilters();assert.equal(app.helper.calls.length,count);assert.equal(app.state.data,data);assert.ok(app.state.error);assert.equal(app.state.datesOpen,true);app.state.from='2026-02-30';await app.state.applyFilters();assert.equal(app.helper.calls.length,count)}finally{await app.close()}
})
test('failed filter requests preserve controls for retry and block stale exports',async()=>{
 let fail=false;const app=await harness('src/components/AttendanceRegisterPanel.vue',(...args)=>{if(fail&&args[0].endsWith('/page'))throw new Error('合成断网');return handler(...args)},props)
 try{await settle();app.state.showFilters=true;app.state.classId='b1';fail=true;await app.state.applyFilters();assert.equal(app.state.showFilters,true);assert.equal(app.state.changed,true);assert.ok(app.state.error);fail=false;await app.state.applyFilters();assert.equal(app.state.changed,false);assert.equal(app.state.showFilters,false)}finally{await app.close()}
})
test('reset clears selected lessons and detailed filters while retaining semester',async()=>{
 const app=await harness('src/components/AttendanceRegisterPanel.vue',handler,props)
 try{await settle();app.state.classId='b1';app.state.courseId='c1';app.state.selected=['l1'];app.state.search='合成';app.state.leaveType='SICK';await app.state.resetFilters();assert.deepEqual(app.state.applied.lessonIds,[]);assert.equal(app.state.applied.classId,'');assert.equal(app.state.applied.search,'');assert.equal(app.state.applied.leaveType,'ALL');assert.equal(app.state.applied.semester,options.currentSemester)}finally{await app.close()}
})
test('role changes clear results even when an old request completes late',async()=>{
 let release;let wait=false;const app=await harness('src/components/AttendanceRegisterPanel.vue',async(...args)=>{if(wait&&args[0].endsWith('/page'))await new Promise(r=>{release=r});return handler(...args)},props)
 try{await settle();wait=true;const task=app.state.load();await settle();app.props.disabled=true;app.props.owner='synthetic:4';app.props.view='STUDENT';await settle();assert.equal(app.state.data,null);release();await task;assert.equal(app.state.data,null);assert.equal(app.state.applied,null)}finally{await app.close()}
})
test('a reused closed panel opens and reads when direct records navigation expands it',async()=>{
 const app=await harness('src/components/AttendanceRegisterPanel.vue',handler,{...props,expanded:false,disabled:true})
 try{await settle();assert.equal(app.state.data,null);app.props.expanded=true;await settle();app.props.disabled=false;await settle();assert.equal(app.state.open,true);assert.ok(app.state.data);assert.equal(app.state.applied.view,'TEACHER')}finally{await app.close()}
})
test('parent loading during options fetch defers the first page instead of leaving blank records',async()=>{
 let release;const app=await harness('src/components/AttendanceRegisterPanel.vue',async(...args)=>{if(args[0].endsWith('/options'))await new Promise(r=>{release=r});return handler(...args)},props)
 try{await settle();app.props.disabled=true;release();await settle();assert.ok(app.state.catalog);assert.equal(app.state.data,null);app.props.disabled=false;await settle();assert.ok(app.state.data);assert.equal(app.state.applied.semester,options.currentSemester)}finally{await app.close()}
})
