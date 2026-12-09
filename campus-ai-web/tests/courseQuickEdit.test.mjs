import test from 'node:test'
import assert from 'node:assert/strict'
import { personalOperationsHarness } from './helpers/personalOperationsHarness.mjs'
import { domEnvironment, flush } from './helpers/controlHarness.mjs'
import { personalCourseTarget, resolvedPersonalCourses } from '../src/utils/personalCourseSelection.js'
import { planPersonalOperation } from '../src/utils/personalScheduleOperations.js'
import { courseKey } from '../src/utils/courseSchedule.js'
const course = {name:'合成课程',weekday:1,startTime:'18:20',endTime:'21:25',weeks:[1,2,3],room:'F1-110',teacher:'合成教师'}
const term = {revision:1,semester:'合成学期',firstMonday:'2026-12-21',remindDays:7,courses:[course],importedAt:'2026-11-01T00:00:00Z',checkedAt:'2026-11-01T00:00:00Z'}
const entry = {id:'synthetic',sources:['PERSONAL'],name:course.name,room:course.room,teacher:course.teacher,date:'2026-12-28',weekday:1,startTime:course.startTime,endTime:course.endTime}
test('calendar target requires one exact owned occurrence across terms, never a same-name substitute',()=>{
  assert.equal(personalCourseTarget([term],entry).course,course)
  for(const change of [{date:'2026-12-29'},{room:'F1-111'},{teacher:'别人'},{startTime:'18:25'},{sources:['TEACHING']},{date:'2026-02-30'}]) assert.throws(()=>personalCourseTarget([term],{...entry,...change}))
  assert.throws(()=>personalCourseTarget([term,{...term,firstMonday:'2026-12-14'}],entry),/重复/)
})
test('period courses resolve by exact period while clock courses retain special evening times',()=>{
  const p={...course,startTime:undefined,endTime:undefined,startPeriod:9,endPeriod:12}
  assert.equal(personalCourseTarget([{...term,courses:[p]}],{...entry,startPeriod:9,endPeriod:12}).course,p)
  assert.throws(()=>personalCourseTarget([{...term,courses:[p]}],{...entry,startPeriod:9,endPeriod:10}))
})
test('a merged formal label opens the unique original import without relaxing time or campus',()=>{
  const imported={...course,name:'大学物理Ⅱ（B）',room:'公共教学楼(D座)D-109（本校区）'}
  const shown={...entry,sources:['PERSONAL','TEACHING'],name:'大学物理 II(B)',room:'D-109'}
  const source={...term,courses:[imported]}
  assert.equal(personalCourseTarget([source],shown).course,imported)
  assert.throws(()=>personalCourseTarget([source],{...shown,sources:['PERSONAL']}))
  assert.throws(()=>personalCourseTarget([source],{...shown,room:'D-109(分校区)'}))
  assert.throws(()=>personalCourseTarget([source],{...shown,startTime:'18:25'}))
  assert.throws(()=>personalCourseTarget([source,{...source,firstMonday:'2026-12-14'}],shown),/重复/)
})
test('one lesson can be renamed and moved while all other weeks stay unchanged',()=>{
  const before=JSON.stringify(term),form={operation:'DATE',fromDate:entry.date,toDate:'2026-12-29',replaceFields:true,name:'更新课程',room:'',teacher:'',startTime:'',endTime:'',reason:'本人修改课程安排'}
  const result=planPersonalOperation(term,[courseKey(course)],form).payload.terms[0]
  assert.deepEqual(result.courses.find(c=>c.name===course.name).weeks,[1,3])
  const changed=result.courses.find(c=>c.name==='更新课程');assert.deepEqual(changed.weeks,[2]);assert.equal(changed.weekday,2);assert.equal(changed.room,'');assert.equal(changed.teacher||'','');assert.equal(changed.endTime,'21:25');assert.equal(JSON.stringify(term),before)
})
test('all-week changes preserve the original week set and unrelated courses',()=>{
  const other={...course,name:'另一门课',weekday:4},source={...term,courses:[course,other]}
  const result=planPersonalOperation(source,[courseKey(course)],{operation:'BATCH',weeks:'',weekday:'2',replaceFields:true,name:course.name,room:'新教室',teacher:'新教师',startTime:'',endTime:'',reason:'本人修改课程安排'}).payload.terms[0]
  const changed=result.courses.find(c=>c.name===course.name);assert.deepEqual(changed.weeks,[1,2,3]);assert.equal(changed.weekday,2);assert.equal(changed.room,'新教室');assert.deepEqual(result.courses.find(c=>c.name===other.name),other)
})
test('opening a clicked lesson selects its exact term and date without creating a dirty draft',async()=>{
  const restore=domEnvironment(),h=await personalOperationsHarness({scope:'101:1'},async()=>({terms:[{...term,firstMonday:'2027-01-18'},term],historyEnabled:true}))
  try{await h.state.openPanel({entry});await flush();assert.equal(h.state.error,'');assert.equal(h.state.sourceId,term.firstMonday);assert.deepEqual(h.state.keys,[courseKey(course)]);assert.equal(h.state.form.fromDate,entry.date);assert.equal(h.state.form.toDate,entry.date);assert.equal(h.state.quickChanged,false);assert.equal(h.state.dirty,false);assert.equal(await h.state.closePanel(),true)}finally{await h.close();restore()}
})
test('quick save writes once, keeps other weeks, and emits the changed date after a fresh read',async()=>{
  const restore=domEnvironment(),events=[];let current=structuredClone(term),writes=0
  const h=await personalOperationsHarness({scope:'101:1',onChanged:value=>events.push(value)},async(kind,id,payload)=>{
    if(kind==='terms')return{terms:[current],historyEnabled:true}
    if(kind==='save'){writes++;current={...payload.terms[0],revision:2,importedAt:term.importedAt,checkedAt:term.checkedAt};return{kind:'PERSONAL_SCHEDULE',requestId:id,result:{schedule:current}}}
  })
  try{await h.state.openPanel({entry});h.state.form.room='F1-111';h.state.form.toDate='2026-12-29';await flush();assert.equal(h.state.quickChanged,true);await h.state.saveQuick();await h.state.saveQuick();assert.equal(writes,1);assert.equal(h.state.pending,null);assert.equal(h.state.open,false);assert.deepEqual(events,[{quick:true,date:'2026-12-29'}]);assert.deepEqual(current.courses.find(c=>c.room==='F1-110').weeks,[1,3]);assert.deepEqual(current.courses.find(c=>c.room==='F1-111').weeks,[2])}finally{await h.close();restore()}
})
test('a lost save response locks the request until its receipt is read, without another write',async()=>{
  const restore=domEnvironment();let request,writes=0,current=structuredClone(term)
  const h=await personalOperationsHarness({scope:'101:1'},async(kind,id,payload)=>{
    if(kind==='terms')return{terms:[current],historyEnabled:true}
    if(kind==='save'){writes++;request=id;current={...payload.terms[0],revision:2,importedAt:term.importedAt,checkedAt:term.checkedAt};throw new Error('synthetic response lost')}
    if(kind==='receipt')return{requestId:request,kind:'PERSONAL_SCHEDULE',result:{schedule:current}}
  })
  try{await h.state.openPanel({entry});h.state.form.room='新教室';await h.state.saveQuick();assert.ok(h.state.pending);assert.equal(await h.state.closePanel(),false);await h.state.saveQuick();assert.equal(writes,1);await h.state.reconcile();assert.equal(h.state.pending,null);assert.equal(h.state.open,false);assert.equal(writes,1)}finally{await h.close();restore()}
})
test('same-account session changes discard an in-flight target and its late response',async()=>{
  const restore=domEnvironment();let release
  const h=await personalOperationsHarness({scope:'101:1'},()=>new Promise(resolve=>{release=resolve}))
  try{const work=h.state.openPanel({entry});await flush();h.bindings.userSessionGeneration.value++;await flush();release({terms:[term],historyEnabled:true});await work;assert.equal(h.state.quickTarget,null);assert.equal(h.state.open,false);assert.deepEqual(h.state.terms,[])}finally{await h.close();restore()}
})
test('a known save rejection preserves editable fields and retries only after another explicit save',async()=>{
 const restore=domEnvironment();let current=structuredClone(term),writes=0
 const h=await personalOperationsHarness({scope:'101:1'},async(kind,id,payload)=>{
  if(kind==='terms')return{terms:[current],historyEnabled:true}
  if(kind==='save'){writes++;if(writes===1)throw{response:{status:422,data:{message:'合成字段需核对'}}};current={...payload.terms[0],revision:2,importedAt:term.importedAt,checkedAt:term.checkedAt};return{kind:'PERSONAL_SCHEDULE',requestId:id,result:{schedule:current}}}
 })
 try{await h.state.openPanel({entry});h.state.form.room='新教室';await h.state.saveQuick();assert.equal(writes,1);assert.equal(h.state.pending,null);assert.equal(h.state.preview,null);assert.equal(h.state.locked,false);assert.equal(h.state.form.room,'新教室');h.state.form.room='已核对教室';await h.state.saveQuick();assert.equal(writes,2);assert.equal(h.state.open,false)}finally{await h.close();restore()}
})

test('a source occurrence resolves its saved 1–4 block; editing either slice preserves the sibling and other weeks', () => {
  const sourceId='40a694b0-4db4-4830-8aa1-370c63bf2c26'
  const parts=[
    {startTime:'08:30',endTime:'10:05',startPeriod:1,endPeriod:2},
    {startTime:'10:20',endTime:'11:55',startPeriod:3,endPeriod:4},
  ]
  for (const timed of [true,false]) for (const index of [0,1]) {
    const all={...course,startTime:'08:30',endTime:'11:55',weeks:[1,2,3]}
    if(!timed){delete all.startTime;delete all.endTime;Object.assign(all,{startPeriod:1,endPeriod:4})}
    const saved={...term,courses:[all]},shown={...entry,...parts[index],name:'正式展示名',originIds:[sourceId,'formal'],lessonId:'formal'}
    const match={originId:sourceId,firstMonday:term.firstMonday,revision:term.revision,course:all,
      whole:{startTime:'08:30',endTime:'11:55',startPeriod:1,endPeriod:4},parts}
    const [target]=resolvedPersonalCourses([saved],shown,[match])
    assert.equal(target.segment.index,index)
    assert.deepEqual(resolvedPersonalCourses([saved],shown,[]),[])
    for (const operation of ['DATE','BATCH']) {
      const plan=planPersonalOperation(saved,[courseKey(all)],{operation,fromDate:entry.date,toDate:entry.date,
        weeks:operation==='BATCH'?'1-3':'',weekday:'1',reason:'更新本段',replaceFields:true,name:'新课程名',room:'新教室',teacher:'合成教师',
        startTime:'',endTime:''},null,target.segment)
      const rows=plan.payload.terms[0].courses
      const selected=rows.find(c=>c.name==='新课程名'),sibling=rows.find(c=>c.name===all.name&&(timed?c.startTime===parts[1-index].startTime:c.startPeriod===parts[1-index].startPeriod))
      assert.ok(selected && sibling)
      assert.deepEqual(selected.weeks,operation==='DATE'?[2]:[1,2,3])
      assert.equal(sibling.room,all.room);assert.deepEqual(sibling.weeks,selected.weeks)
      assert.equal(timed?selected.endTime:selected.endPeriod,timed?parts[index].endTime:parts[index].endPeriod)
      if(operation==='DATE')assert.ok(rows.some(c=>c.name===all.name&&c.weeks.join(',')==='1,3'))
    }
    assert.throws(()=>resolvedPersonalCourses([saved],shown,[{...match,revision:99}]),/更新|变化/)
    const other={...saved,firstMonday:'2026-12-14'}
    assert.equal(resolvedPersonalCourses([saved,other],shown,[match,{...match,firstMonday:other.firstMonday}]).length,2)
  }
})

test('a second quick-save click cannot adopt a newer term revision behind the open draft', async () => {
  const restore=domEnvironment()
  let current=term, writes=0
  const h=await personalOperationsHarness({scope:'owner'},async kind=>{
    if(kind==='terms')return {historyEnabled:true,terms:[current]}
    if(kind==='save')writes++
    throw new Error('Unexpected write or receipt')
  })
  try {
    await h.state.openPanel({entry});await flush()
    h.state.form.room='旧草稿教室'
    current={...term,revision:2,courses:[course,{...course,name:'其他标签页的新课程',weekday:2}]}
    await h.state.saveQuick()
    await h.state.saveQuick()
    assert.equal(writes,0)
    assert.equal(h.state.form.room,'旧草稿教室')
    assert.match(h.state.error,/重新打开/)
  } finally {await h.close();restore()}
})
