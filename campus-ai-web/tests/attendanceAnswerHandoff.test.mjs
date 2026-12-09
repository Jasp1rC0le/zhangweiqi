import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {parse,compileScript,compileTemplate} from '@vue/compiler-sfc'
import {rememberAttendanceQuery,resolveAttendanceQuery,attendanceHandoffRequest,matchesAttendanceHandoff,attendanceHandoffScope,attendanceHandoffGrouping,attendanceHandoffHeading} from '../src/utils/attendanceAnswerHandoff.js'
const owner='synthetic:school:session'
const query={view:'SECRETARY',className:'合成甲班',student:'SYN-001',teacher:'合成老师',course:'合成课程',grouping:'STUDENTS',metric:'ABSENT',leaveType:'ALL',records:'ATTENDANCE',requestState:'ALL',absenceCriteria:null,countPeople:null}
const facts={type:'ATTENDANCE',view:'SECRETARY',from:'2026-09-01',to:'2027-01-17',semester:'2026–2027 第一学期',filters:{class:'合成甲班',student:'合成学生（SYN-001）',teacher:'合成老师',course:'合成课程',leaveType:'ALL'},summary:{marked:4,expected:4,absent:4}}
function remember(){const route=rememberAttendanceQuery(owner,facts,query,1000);return {route,entry:resolveAttendanceQuery(route.query.answer,owner,1000)}}
const response=()=>({query:{...query},facts:{...facts,rows:[{label:'合成学生',absent:4}],rowTotal:1}})
test('a semester query retains every subject and normalized filter without writing names or facts to the URL',()=>{
  const {route,entry}=remember(),request=attendanceHandoffRequest(entry)
  assert.equal(route.path,'/zhongde-attendance');assert.deepEqual(Object.keys(route.query),['view','answer'])
  assert.doesNotMatch(JSON.stringify(route),/合成|SYN-001|2026/)
  assert.equal(request.semester,facts.semester);assert.equal(request.from,facts.from);assert.equal(request.to,facts.to)
  assert.deepEqual(request.previous,query);assert.equal(request.purpose,'READ');assert.equal(request.question,'那按学生列出考勤')
  assert.ok(matchesAttendanceHandoff(entry,response()));assert.match(attendanceHandoffScope(entry),/合成学生（SYN-001）/)
  assert.equal(Object.hasOwn(entry,'summary'),false);assert.equal(Object.hasOwn(entry,'rows'),false)
})
test('another owner, an expired lookup or malformed identifier cannot recover the original conditions',()=>{
  const first=remember();assert.equal(resolveAttendanceQuery(first.route.query.answer,'another:school:session',1000),null)
  assert.equal(resolveAttendanceQuery(first.route.query.answer,owner,1000),null)
  const second=remember();assert.equal(resolveAttendanceQuery(second.route.query.answer,owner,1000+30*60*1000),null)
  assert.equal(resolveAttendanceQuery(['invalid'],owner),null)
})
test('a detail response cannot silently broaden the date, semester, role, student, teacher, course or class scope',()=>{
  const {entry}=remember()
  for(const field of ['view','className','student','teacher','course','metric','leaveType','records','requestState']){
    const changed=response();changed.query[field]='';assert.equal(matchesAttendanceHandoff(entry,changed),false,field)
  }
  for(const field of ['from','to','semester']){const changed=response();changed.facts[field]='2026-11-13';assert.equal(matchesAttendanceHandoff(entry,changed),false,field)}
  const changed=response();changed.facts={...changed.facts,filters:{...facts.filters,teacher:'另一位合成老师'}};assert.equal(matchesAttendanceHandoff(entry,changed),false)
  assert.equal(matchesAttendanceHandoff(entry,{mode:'clarification',query:null}),false)
  const summary=response();summary.query.grouping='SUMMARY';summary.facts.rows=[];assert.equal(matchesAttendanceHandoff(entry,summary),false)
})
test('the saved query is a defensive copy and accepts only a bounded valid date range',()=>{
  const {route,entry}=remember();entry.query.student='mutated';assert.equal(resolveAttendanceQuery(route.query.answer,owner,1000).query.student,'SYN-001')
  for(const range of [{from:'2026-99-99'},{to:'2026-02-30'},{to:'2026-01-01'},{to:'2028-01-01'}])assert.equal(rememberAttendanceQuery(owner,{...facts,...range},query),null)
})
test('combined metrics and absence criteria remain part of the inherited read scope',()=>{
  const combinedFacts={...facts,metrics:['ABSENT','LATE']},combinedQuery={...query,absenceCriteria:{minimumHours:30,courseDenominator:3,inclusiveRatio:false,either:true}}
  const route=rememberAttendanceQuery(owner,combinedFacts,combinedQuery,1000),entry=resolveAttendanceQuery(route.query.answer,owner,1000)
  assert.equal(attendanceHandoffRequest(entry).question,'那按学生列出考勤，旷课、迟到')
  assert.equal(matchesAttendanceHandoff(entry,response()),false)
})
test('the query destination and answer card compile without inserting server strings as HTML',()=>{
  for(const file of ['TeachingView.vue','../components/AttendanceAnswerEvidence.vue']){
    const text=readFileSync(new URL('../src/views/'+file,import.meta.url),'utf8'),{descriptor}=parse(text)
    compileScript(descriptor,{id:'handoff'})
    assert.deepEqual(compileTemplate({source:descriptor.template.content,filename:file,id:'handoff'}).errors,[])
  }
})

// A names query has no single-student filter: replacing it with lesson totals loses the answer.
test('a multi-student names handoff keeps its grouping and rejects unnamed lesson aggregates',()=>{
  const previous={...query,student:''},source={...facts,filters:{...facts.filters,student:''}}
  const route=rememberAttendanceQuery(owner,source,previous,1000),entry=resolveAttendanceQuery(route.query.answer,owner,1000)
  const result={query:previous,facts:{...source,rows:[{label:'合成学生甲',absent:3},{label:'合成学生乙',absent:2}],rowTotal:2}}
  assert.equal(attendanceHandoffRequest(entry).question,'那按学生列出考勤')
  assert.equal(attendanceHandoffHeading(result),'学生名单')
  assert.ok(matchesAttendanceHandoff(entry,result))
  assert.equal(matchesAttendanceHandoff(entry,{query:{...previous,grouping:'LESSONS'},facts:{...source,rows:[{label:'合成课程 · 合成甲班',absent:5}]}}),false)
})
test('all existing non-summary dimensions survive while summary expands to lesson detail',()=>{
  for(const grouping of ['STUDENTS','CLASSES','TEACHERS','COURSES','TREND','LESSONS','SUMMARY']){
    const entry={query:{...query,grouping},metrics:[],filters:facts.filters,from:facts.from,to:facts.to,semester:facts.semester}
    const expected=grouping==='SUMMARY'?'LESSONS':grouping
    assert.equal(attendanceHandoffGrouping(entry),expected)
    const result={query:{...query,grouping:expected},facts:{...facts,rows:[]}}
    assert.ok(matchesAttendanceHandoff(entry,result),grouping)
    if(grouping!=='LESSONS'&&grouping!=='SUMMARY')assert.doesNotMatch(attendanceHandoffRequest(entry).question,/明细/)
  }
})

test('approved-leave ratio details retain the semester, all subjects, classification and exact numerator',()=>{
  const criteria={minimumHours:null,courseNumerator:2,courseDenominator:5,inclusiveRatio:true,either:false}
  const prior={...query,records:'LEAVE_HOURS_REPORT',metric:'EXCUSED',leaveType:'SICK',absenceCriteria:criteria}
  const source={...facts,type:'LEAVE_HOURS_REPORT',metric:'EXCUSED',filters:{...facts.filters,leaveType:'SICK'},report:{criteria,items:[{name:'合成学生',hours:16,courses:[{course:'合成课程',hours:16,scheduledHours:40}]}],total:1}}
  const route=rememberAttendanceQuery(owner,source,prior,1000),entry=resolveAttendanceQuery(route.query.answer,owner,1000)
  const request=attendanceHandoffRequest(entry)
  assert.equal(request.question,'那请假明细呢')
  assert.equal(request.semester,facts.semester)
  assert.equal(request.from,facts.from)
  assert.equal(request.to,facts.to)
  assert.deepEqual(request.previousPeriod,{from:facts.from,to:facts.to,semester:facts.semester})
  assert.deepEqual(request.previous,prior)
  const result={query:{...prior,grouping:'LESSONS'},facts:{...source,hourRecords:{items:[{lessonId:'synthetic-lesson',hours:4}],total:1}}}
  assert.equal(attendanceHandoffHeading(result),'获批请假课时明细')
  assert.ok(matchesAttendanceHandoff(entry,result))
  for(const field of ['courseNumerator','courseDenominator','inclusiveRatio']){
    const changed=structuredClone(result)
    changed.query.absenceCriteria[field]=field==='inclusiveRatio'?false:99
    assert.equal(matchesAttendanceHandoff(entry,changed),false,field)
    const ignored=structuredClone(result)
    ignored.facts.report.criteria[field]=field==='inclusiveRatio'?false:99
    assert.equal(matchesAttendanceHandoff(entry,ignored),false,'report '+field)
  }
  assert.equal(matchesAttendanceHandoff(entry,{query:{...prior,grouping:'LESSONS'},facts:{...source,type:'LEAVE_REQUESTS',rows:[]}}),false)
})
