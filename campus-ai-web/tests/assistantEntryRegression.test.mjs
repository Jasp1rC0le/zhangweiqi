import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import vm from 'node:vm'
import {parse as parseSfc} from '@vue/compiler-sfc'
import {parse} from '@babel/parser'
import {attendanceHourReport} from '../src/utils/attendanceHourReport.js'

const readScript = file => parseSfc(readFileSync(new URL(file, import.meta.url), 'utf8')).descriptor.scriptSetup.content
const chat = readScript('../src/views/ChatView.vue')
const action = parse(chat, {sourceType:'module'}).program.body.find(node => node.type==='FunctionDeclaration' && node.id.name==='actionPrompt')
function quickAction() {
  const calls=[], ref=value=>({value})
  const state={pendingChatAction:()=>false,sending:ref(false),loadingMessages:ref(false),switchingWorkspace:ref(false),draft:ref(''),answerNotice:ref(''),scheduleScope:ref('synthetic:school:session'),attendanceWorkspaceRoute:ref('/zhongde-attendance?view=SECRETARY'),closeChatTools:()=>calls.push(['close']),navigatePrimary:async path=>calls.push(['route',path]),chinaDate:()=> '2026-11-13',leaveApplicationQuestion:()=>({from:'2026-11-13',to:'2026-11-19'}),openLeaveForm:async query=>calls.push(['leave',query])}
  return {state,calls,run:vm.runInNewContext(chat.slice(action.start,action.end)+'\nactionPrompt',state)}
}
test('chat tools open the timetable and the authorized attendance view without inserting prompts',async()=>{
  for(const [text,path] of [['查课表','/timetable'],['查考勤','/zhongde-attendance?view=SECRETARY']]){
    const s=quickAction();await s.run(text)
    assert.deepEqual(s.calls,[['close'],['route',path]])
    assert.equal(s.state.draft.value,'')
  }
})
test('the leave shortcut opens the existing form immediately and does not submit a leave request',async()=>{
  const s=quickAction();await s.run('我要请假')
  assert.equal(s.calls[1][0],'leave');assert.equal(s.calls[1][1].from,'2026-11-13')
  assert.equal(s.state.draft.value,'')
})
test('shortcut requests preserve unsent drafts and cannot interrupt a locked action or running answer',async()=>{
  const s=quickAction();s.state.draft.value='尚未发送的内容';await s.run('我要请假')
  assert.equal(s.state.draft.value,'尚未发送的内容');assert.deepEqual(s.calls,[]);assert.match(s.state.answerNotice.value,/草稿/)
  for(const field of ['sending','loadingMessages','switchingWorkspace']){
    const busy=quickAction();busy.state[field].value=true;await busy.run('查课表');assert.deepEqual(busy.calls,[])
  }
  const locked=quickAction();locked.state.pendingChatAction=()=>true;await locked.run('查考勤');assert.deepEqual(locked.calls,[])
})
test('unknown shortcut text cannot become a model prompt, and anonymous sessions cannot open leave forms',async()=>{
  const s=quickAction();await s.run('未配置操作');assert.deepEqual(s.calls,[])
  s.state.scheduleScope.value='';await s.run('我要请假');assert.equal(s.calls.length,1);assert.match(s.state.answerNotice.value,/登录/)
})
test('a four-period scheduled occurrence is counted as one class meeting, never one period',()=>{
  const source=readScript('../src/components/AttendanceAnswerEvidence.vue').replace(/^import .*\n/gm,'')
  const facts={type:'CALENDAR',view:'TEACHER',rowTotal:1,from:'2026-11-09',to:'2026-11-09',rows:[{period_start:1,period_end:4}]}
  const result=vm.runInNewContext(source+'\nconclusion.value',{defineProps:()=>({facts}),computed:fn=>({get value(){return fn()}}),scheduleDateLabel:value=>value,attendanceHourReport})
  assert.equal(result.count,1);assert.equal(result.text,'次课')
})

test('an unverified course denominator never becomes a formal match or no-match conclusion',()=>{
 const source=readScript('../src/components/AttendanceAnswerEvidence.vue').replace(/^import .*\n/gm,'')
 for(const count of [0,1]){
  const facts={type:'LEAVE_HOURS_REPORT',denominatorComplete:false,summary:{students:count},report:{criteria:{courseNumerator:1,courseDenominator:5}}}
  const result=vm.runInNewContext(source+'\nconclusion.value',{defineProps:()=>({facts}),computed:fn=>({get value(){return fn()}}),scheduleDateLabel:value=>value,attendanceHourReport})
  assert.equal(result.text,count?'人待核对请假比例':'请假比例暂不能确认')
  assert.doesNotMatch(result.text,/符合|无人|暂无/)
 }
})
