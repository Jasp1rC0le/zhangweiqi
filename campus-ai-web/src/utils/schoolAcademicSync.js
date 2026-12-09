import { validatedCourseSnapshot } from './privateCourseSchedule.js'
import {addDays,chinaDate} from './timetable.js'

export function academicLandingDate(result,today=chinaDate()) {
  const first=result.schedule.firstMonday
  const weeks=Math.max(...result.schedule.courses.flatMap(course=>course.weeks))
  return today>=first&&today<=addDays(first,weeks*7-1)?today:result.firstDate
}

export function validatedAcademicResult(data) {
  const schedule=validatedCourseSnapshot(data?.schedule)
  if(!schedule||!Number.isInteger(data.occurrences)||data.occurrences<1||!Number.isInteger(data.weeks)||data.weeks<1||data.weeks>30||!/^\d{4}-\d{2}-\d{2}$/.test(data.firstDate||''))throw new Error('同步回执格式异常，请核对保存结果')
  const dates=schedule.courses.flatMap(course=>course.weeks.map(week=>{const day=new Date(`${schedule.firstMonday}T00:00:00Z`);day.setUTCDate(day.getUTCDate()+7*(week-1)+course.weekday-1);return day.toISOString().slice(0,10)})).sort()
  if(dates.length!==data.occurrences||dates[0]!==data.firstDate)throw new Error('同步课程与保存回执不一致，请核对结果')
  return {...data,schedule}
}
export function academicStatusResult(data,requestId) {
  if(data?.requestId!==requestId||!['RUNNING','UNCERTAIN','FAILED','NOT_SAVED','SAVED','SUPERSEDED'].includes(data.state))throw new Error('同步结果编号不一致，请重新核对')
  if(data.state!=='SAVED')return null
  const receipt=data.receipt
  if(receipt?.requestId!==requestId||receipt.revision!==data.schedule?.revision)throw new Error('保存版本与同步回执不一致')
  return validatedAcademicResult({schedule:data.schedule,occurrences:receipt.occurrences,weeks:receipt.weeks,firstDate:receipt.firstDate,profile:null,warnings:[],attendance:{state:'UNAVAILABLE',comparison:null}})
}
export function academicProgress(data) {
  if(data?.phase==='COURSES')return `读取课程 ${data.completedWeeks||0}/${data.totalWeeks||0}`
  return {LOGIN:'连接教务',SEMESTER:'读取学期',PROFILE:'读取基本资料',SAVE:'保存课表',DONE:'核对结果'}[data?.phase]||'连接教务'
}
