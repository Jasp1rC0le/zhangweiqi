import assert from 'node:assert/strict'
import test from 'node:test'
import { statisticsQuestion } from '../src/utils/attendanceStatistics.js'

const scope={view:'SECRETARY',from:'2026-11-02',to:'2026-11-08',classId:'class-a',studentId:'student-a',teacherKey:'teacher-a',courseId:'course-a'}
const previous={from:'2026-09-07',to:'2027-01-15',semester:'2026–2027 第一学期',query:{view:'SECRETARY',metric:'EXCUSED',records:'LEAVE_HOURS_REPORT',absenceCriteria:{courseNumerator:1,courseDenominator:5,inclusiveRatio:true}}}

test('statistics sends raw language, all selected subjects and the prior semester to the protected planner',()=>{
 for(const question of ['请假5分之一有没有','请假1/5有没有','请假达到百分之二十的','1月5日谁请病假','他们是哪些人','那上周呢','上学期呢']){
  const {request,error}=statisticsQuestion(question,scope,{previous})
  assert.equal(error,undefined);assert.equal(request.question,question)
  assert.equal(request.from,null);assert.equal(request.to,null);assert.equal(request.semester,null)
  assert.deepEqual(request.previous,previous.query)
  assert.deepEqual(request.previousPeriod,{from:previous.from,to:previous.to,semester:previous.semester})
  assert.deepEqual(request.statistics,{...scope,questionDates:true})
 }
})

test('a selected semester or lesson stays a server-enforced page constraint without front-end date guessing',()=>{
 for(const selected of [{...scope,semester:previous.semester,from:previous.from,to:previous.to},{...scope,lessonId:'lesson-a'},{...scope,questionDates:false}]){
  for(const question of ['谁旷课超1/3','2026–2027 第二学期谁请假','那上周呢']){
   const {request}=statisticsQuestion(question,selected,{previous})
   assert.deepEqual(request.statistics,selected)
   assert.equal(request.from,null);assert.equal(request.to,null);assert.equal(request.semester,null)
   assert.equal(request.question,question)
  }
 }
})

test('credential-shaped text and oversized questions never reach the planner',()=>{
 for(const question of ['教务密码：fake-0911，帮我查考勤','长'.repeat(50001)]){
  const result=statisticsQuestion(question,scope)
  assert.equal(result.request,undefined);assert.ok(result.error)
 }
})
