import {addDays,chinaDate,dayNumber} from './timetable.js'
import { calendarBackPreset, calendarBackQuery } from './calendarReturnContext.js'
const roleModes=Object.freeze({TEACHER:'TEACHER',STUDENT:'STUDENT',COUNSELOR:'STATS',SECRETARY:'STATS'})
const date=value=>typeof value==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(value)&&Number.isFinite(Date.parse(value+'T00:00:00Z'))&&new Date(value+'T00:00:00Z').toISOString().slice(0,10)===value
const lesson=value=>typeof value==='string'&&/^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/.test(value)
export function adminTeachingDestination(user,query={}){
 if(user?.role!=='ADMIN'||query.tool&&query.tool!=='roll-call')return null
 if(query.self==='1'&&query.view==='STUDENT'&&!query.tool)return null
 const mode=query.tool==='roll-call'?'TEACHER':roleModes[query.view]
 if(!mode)return null
 const next={mode}
 if(date(query.from))next.from=query.from
 if(date(query.to))next.to=query.to
 if(lesson(query.lesson)){
  next.lesson=query.lesson
  if(!next.from&&!next.to&&date(query.date)){
   next.from=query.date
   next.to=query.date
  }
 }
 if(query.return==='timetable'){
  next.return='timetable'
  const back=calendarBackPreset(query)
  if(back&&!back.error)Object.assign(next,calendarBackQuery(back))
 }
 return {path:'/zhongde-admin',query:next}
}
export function adminWorkbenchQuery(query={},today=chinaDate()){
 const mode=['TEACHER','STUDENT','STATS','SOURCE','RECORDS','ACCOUNTS'].includes(query.mode)?query.mode:'SOURCE'
 const from=date(query.from)?query.from:today
 const to=date(query.to)&&dayNumber(query.to)>=dayNumber(from)&&dayNumber(query.to)-dayNumber(from)<=30?query.to:addDays(from,6)
 return {mode,from,to,lessonId:lesson(query.lesson)?query.lesson:null}
}
