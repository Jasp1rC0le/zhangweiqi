import test from 'node:test'
import assert from 'node:assert/strict'
import { readCalendarNavigation, rememberCalendarNavigation } from '../src/utils/calendarNavigationState.js'
const path='/timetable',owner='synthetic:school:session',target={date:'2026-10-23',view:'STUDENT',classId:'',page:0}
function history(){return{state:{position:3,current:path,back:'/chat'},calls:[],replaceState(state,title,url){this.calls.push({state,title,url});this.state=state}}}
test('calendar history retains exact day, scope, page and scroll without adding a browser entry',()=>{
 const h=history();assert.equal(rememberCalendarNavigation(h,owner,path,target,640),true);const saved=readCalendarNavigation(h.state,owner,path)
 assert.deepEqual(saved,{...target,monday:'2026-10-19',scrollTop:640});assert.equal(h.state.position,3);assert.equal(h.state.back,'/chat');assert.equal(h.calls.length,1);assert.equal(h.calls[0].url,path)
 rememberCalendarNavigation(h,owner,path,target,640);assert.equal(h.calls.length,1)
})
test('a different login or entry never restores the previous calendar scope',()=>{
 const h=history();rememberCalendarNavigation(h,owner,path,target,640)
 for(const [who,url]of[['another-session',path],[owner,'/timetable?queryDate=2026-10-14'],['',path]])assert.equal(readCalendarNavigation(h.state,who,url),null)
 assert.equal(readCalendarNavigation({},owner,path),null)
})
test('calendar history restores both display modes for the same session',()=>{
 const h=history()
 for(const showWeek of [false,true]){
  assert.equal(rememberCalendarNavigation(h,owner,path,{...target,showWeek},0),true)
  assert.equal(readCalendarNavigation(h.state,owner,path).showWeek,showWeek)
 }
 assert.equal(readCalendarNavigation(h.state,'another-session',path),null)
 h.state.campthinkCalendar.showWeek='untrusted'
 assert.equal(readCalendarNavigation(h.state,owner,path).showWeek,undefined)
})
test('a display selection before scopes load can restore without supplying a scope', () => {
 const h = history()
 assert.equal(rememberCalendarNavigation(h, owner, path, { showWeek: false }), true)
 assert.deepEqual(readCalendarNavigation(h.state, owner, path), { showWeek: false, scrollTop: 0 })
 assert.equal(readCalendarNavigation(h.state, 'another-session', path), null)
 h.state.campthinkCalendar.showWeek = 'invalid'
 assert.equal(readCalendarNavigation(h.state, owner, path), null)
})
test('a pending URL update restores a valid date for this session only', () => {
 const h = history()
 rememberCalendarNavigation(h, owner, path, { showWeek: false, pendingDate: target.date })
 assert.deepEqual(readCalendarNavigation(h.state, owner, path), { showWeek: false, scrollTop: 0, pendingDate: target.date })
 assert.equal(readCalendarNavigation(h.state, 'another-session', path), null)
 h.state.campthinkCalendar.pendingDate = '2026-02-30'
 assert.deepEqual(readCalendarNavigation(h.state, owner, path), { showWeek: false, scrollTop: 0 })
 rememberCalendarNavigation(h, owner, path, { ...target, showWeek: false, pendingDate: '2026-10-24' })
 assert.equal(readCalendarNavigation(h.state, owner, path).pendingDate, undefined)
})
test('untrusted or partial history is rejected rather than widening class access',()=>{
 const h=history();rememberCalendarNavigation(h,owner,path,target,0)
 for(const extra of[{query:{back:'1'}},{scrollTop:-1},{scrollTop:Infinity},{scrollTop:10000001},{query:{...h.state.campthinkCalendar.query,backView:'ADMIN'}},{query:{...h.state.campthinkCalendar.query,backClass:'forged'}}])assert.equal(readCalendarNavigation({...h.state,campthinkCalendar:{...h.state.campthinkCalendar,...extra}},owner,path),null)
 for(const value of[{...target,date:'2026-02-30'},{...target,page:-1},{...target,view:'ADMIN'}])assert.equal(rememberCalendarNavigation(h,owner,path,value),false)
 for(const url of['/account','//example.test','/timetable-fake'])assert.equal(rememberCalendarNavigation(h,owner,url,target),false)
})
test('history errors keep the current usable calendar and do not leak extra payload',()=>{
 const h=history();rememberCalendarNavigation(h,owner,path,{...target,names:['PRIVATE'],token:'SECRET'},0);assert.doesNotMatch(JSON.stringify(h.state),/PRIVATE|SECRET/)
 assert.equal(rememberCalendarNavigation({state:{},replaceState(){throw new Error('rate limited')}},owner,path,target,0),false)
 assert.equal(rememberCalendarNavigation(null,owner,path,target),false)
})
