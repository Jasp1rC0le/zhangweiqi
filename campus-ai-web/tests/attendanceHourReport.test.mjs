import test from 'node:test'
import assert from 'node:assert/strict'
import {attendanceHourReport,attendanceCourseHoursText,attendanceStudentHoursText} from '../src/utils/attendanceHourReport.js'

const query={metric:'EXCUSED',records:'LEAVE_HOURS_REPORT',leaveType:'ALL',absenceCriteria:{minimumHours:null,courseNumerator:1,courseDenominator:5,inclusiveRatio:true,either:false}}
const facts={type:'LEAVE_HOURS_REPORT',metric:'EXCUSED',summary:{students:1},report:{total:1,criteria:query.absenceCriteria,unknownHourRecords:0,unknownSchedules:0}}

test('the leave-ratio card states the actual threshold, people and course-semester denominator',()=>{
  const report=attendanceHourReport(facts,query)
  assert.equal(report.count,1)
  assert.equal(report.condition,'单门课获批请假达到学期计划课时的 1/5')
  assert.equal(report.basis,'已开课获批请假课时 / 该生单门课学期计划课时')
  assert.equal(attendanceCourseHoursText({hours:8,scheduledHours:40},facts,query),'获批请假 8 / 学期计划 40 课时 · 20%')
  assert.doesNotMatch(JSON.stringify(report),/旷课|提交/)
})

test('non-unit numerators, strict comparison and classified approved leave keep their meaning',()=>{
  const classified={...query,leaveType:'SICK',absenceCriteria:{...query.absenceCriteria,courseNumerator:2,courseDenominator:5,inclusiveRatio:false}}
  const result={...facts,report:{...facts.report,criteria:classified.absenceCriteria}}
  assert.equal(attendanceHourReport(result,classified).condition,'单门课获批病假超过学期计划课时的 2/5')
  assert.equal(attendanceStudentHoursText({hours:16,unknownHourRecords:2},result,classified),'获批病假 16 课时 · 2 条课时待核对')
  assert.equal(attendanceCourseHoursText({hours:16,scheduledHours:40},result,classified),'获批病假 16 / 学期计划 40 课时 · 40%')
})

test('unknown or zero planned hours never invent a percentage',()=>{
  for(const scheduledHours of [null,undefined,0,NaN,-1]){
    const line=attendanceCourseHoursText({hours:8,scheduledHours},facts,query)
    assert.doesNotMatch(line,/%|Infinity|NaN/)
  }
  assert.equal(attendanceHourReport({type:'LEAVE_REQUESTS',studentsTotal:1},query),null)
})

test('imported semester denominators disclose the unresolved completeness limit',()=>{
  const imported={...facts,denominatorBasis:'IMPORTED_SEMESTER_SCHEDULE',denominatorComplete:false}
  const report=attendanceHourReport(imported,query)
  assert.match(report.condition,/已导入学期计划/)
  assert.match(report.basis,/已导入/)
  assert.match(report.completeness,/学期总课时待核验/)
  assert.match(report.completeness,/不作为正式达线提醒/)
  assert.equal(report.ratioUnverified,true)
  assert.equal(attendanceCourseHoursText({hours:8,scheduledHours:40},imported,query),'获批请假 8 / 已导入学期计划 40 课时 · 20%')
})

test('existing absence reports keep absence wording and old numerator defaults',()=>{
  const absence={...facts,type:'ABSENCE_REPORT',report:{...facts.report,criteria:{courseDenominator:3,inclusiveRatio:false},unknownAbsenceRecords:2}}
  const result=attendanceHourReport(absence,{metric:'ABSENT'})
  assert.equal(result.condition,'单门课旷课超过学期计划课时的 1/3')
  assert.equal(result.unknownHours,2)
  assert.equal(attendanceCourseHoursText({missedHours:16,scheduledHours:48},absence),'旷课 16 / 学期计划 48 课时 · 33.33%')
})
