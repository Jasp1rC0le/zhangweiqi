import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import {readFileSync} from 'node:fs'
import {randomUUID} from 'node:crypto'
import {parse as sfc} from '@vue/compiler-sfc'
import {parse} from '@babel/parser'
import {createChatRun} from '../src/utils/chatRun.js'
import {createChatReplyCheckpoint} from '../src/utils/chatReplyCheckpoint.js'
import {calendarScheduleFollowUp,previousScheduleQuery,clearDeniedScheduleResults} from '../src/utils/scheduleChat.js'
import {scheduleQuery} from '../src/utils/scheduleIntent.js'
import {containsAcademicCredential,containsCheckInCredential,resolveChatTeachingCommand} from '../src/utils/chatTeachingCommands.js'
import {attendanceReadRequest,classCheckInHandoff,isPublicAttendanceFallback,isPersonalScheduleHandoff,isDirectScheduleHandoff,routesNightRollCall} from '../src/utils/attendanceReadRequest.js'
import {checkInLessonId} from '../src/utils/checkInLink.js'
import {planScheduleFacts} from '../src/utils/naturalSchedule.js'
import {previousAttendanceQuestion} from '../src/utils/attendanceQuestion.js'
import {isCetResultGuidance} from '../src/utils/academicRecords.js'
const source=sfc(readFileSync(new URL('../src/views/ChatView.vue',import.meta.url),'utf8')).descriptor.scriptSetup.content
const declarations=parse(source,{sourceType:'module'}).program.body
const names=['submitPrompt','runPublicAnswer','readPublicReceipt','showUnfinishedPublicReply','applyPublicReply','removePublicPlaceholders','forgetInterruptedReply','runScheduleQuery','runAttendanceQuestion','cancelAnswer','setAnswerKind','startAnswer','revealQuestion','appendAnswer','answerTextStream','revealVerifiedAnswer','removePendingAnswer','finishAnswer','previousCheckInCommand']
const functions=names.map(name=>{const n=declarations.find(n=>n.type==='FunctionDeclaration'&&n.id.name===name);return source.slice(n.start,n.end)}).join('\n')
const ref=value=>({value})
const deferred=()=>{let resolve,reject;const promise=new Promise((a,b)=>{resolve=a;reject=b});return {promise,resolve,reject}}
async function until(check){for(let i=0;i<40&&!check();i++)await Promise.resolve();assert.ok(check(),'expected async phase was reached')}
function setup(){
 const scope='synthetic:school:session';const prior={...scheduleQuery('2026-11-02'),scope,naturalQuestion:'今天课表'}
 const context={scheduleScope:ref(scope),sending:ref(false),switchingWorkspace:ref(false),loadingMessages:ref(false),historyError:ref(''),deletingConversationId:ref(null),activeChatAction:ref(null),messages:ref([{id:'prior-user',role:'user',content:'今天课表',localSchedule:true,scheduleOwner:scope},{id:'prior-answer',role:'assistant',content:'原回答',localSchedule:true,scheduleQuery:prior}]),draft:ref('明天呢'),answerNotice:ref(''),waitingForAnswer:ref(false),scheduleRetry:ref(null),stickToBottom:ref(true),showJumpToLatest:ref(false),chatRuns:createChatRun(),crypto:{randomUUID},selectedModelKey:ref('standard'),activeConversationId:ref(3),workspaceDrafts:{clear(){}},isNearBottom:()=>true,nextTick:async()=>{},resizeComposer(){},scrollToBottom:async()=>{},scheduleStreamScroll(){},previousScheduleQuery,clearDeniedScheduleResults,deniedScheduleIntent:()=>null,validPendingSchedule:()=>false,scheduleFocusOrigin:()=>null,naturalScheduleNotice:()=>'',askOwnTimetableStream(){},queryOwnTimetable(){},readPrivateScheduleQuery:async()=>({answer:'本地结果'}),pendingDrafts:ref([]),draftRecoveryNotice:ref(''),materialRouteText:v=>v,resolveAcademicIntent:()=>null,attendanceReviewLocked:ref(false),attendanceReviewQuestion:()=>null,leaveApplicationQuestion:()=>null,attendanceQuestion:()=>null,managedDataQuestion:()=>null,previousAttendanceQuestion:()=>null,resolveMaterialIntake:()=>null,resolveAttendanceContinuation:()=>null,previousAttendanceClarification:()=>null,resolveChatAction:()=>null,resolveTeachingWorkflow:()=>null,previousTeachingWorkflow:()=>null,resolveScheduleQuestion:()=>null,chinaDate:()=> '2026-11-02',privateMaterialReason:()=>null,messageScroller:ref(null),loadConversationList:async()=>{},loadDailyQuota:async()=>{},authStore:{user:{id:1}},isCancel:()=>false,resolveErrorMessage:()=> '合成失败',ElMessage:{error(){},warning(){}},getMessages:async()=>[],readNaturalSchedule:async()=>{throw new Error('missing test control')}}
 Object.assign(context,{checkingInterruptedReply:ref(false),interruptedReply:ref(null),
  calendarScheduleFollowUp,chatReplyCheckpoint:createChatReplyCheckpoint({storage:()=>null,revision:()=>null})})
 Object.assign(context,{containsAcademicCredential,containsCheckInCredential,resolveChatTeachingCommand,attendanceReadRequest,routesNightRollCall,classCheckInHandoff,checkInLessonId,isPublicAttendanceFallback,isPersonalScheduleHandoff,isDirectScheduleHandoff,planScheduleFacts,previousAttendanceQuestion,isCetResultGuidance,isChatRoute:ref(true),askAttendance:async()=>({version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null})})
 context.pendingPublicReplies = new Map()
 const frames = new Map()
 let frame = 0
 context.document = { hidden: false }
 context.window = {
  requestAnimationFrame(callback) { frames.set(++frame, callback); return frame },
  cancelAnimationFrame(id) { frames.delete(id) },
  matchMedia: () => ({ matches: true }),
 }
 const paint = () => {
  const pending = [...frames.values()]
  frames.clear()
  pending.forEach(callback => callback())
 }
 const api=vm.runInNewContext(functions+'\n;({submitPrompt,runScheduleQuery,runAttendanceQuestion,cancelAnswer})',context)
 return {context,paint,...api}
}
const completed={query:scheduleQuery('2026-11-03'),result:{answer:'最终核对结果',focus:null,display:{entries:[]}},narration:{mode:'model',provider:'deepseek',model:'synthetic',reason:''}}
test('an explicit night roll-call roster question reaches the protected reader before classroom shortcuts',async()=>{
 const s=setup(),question='昨晚我们班晚点名还有谁待核实？'
 s.context.draft.value=question
 s.context.resolveChatTeachingCommand=()=>assert.fail('classroom shortcut must not handle a night roll-call query')
 s.context.askAttendance=async request=>{
  assert.equal(request.question,question)
  return {version:1,mode:'facts',answer:'待核实 1 人。',query:{view:'COUNSELOR'},facts:{type:'NIGHT_ROLL_CALL',from:'2026-11-01',to:'2026-11-01'}}
 }
 await s.submitPrompt()
 assert.equal(s.context.messages.value.at(-1).attendanceContext.type,'NIGHT_ROLL_CALL')
 assert.equal(s.context.messages.value.at(-1).content,'待核实 1 人。')
})
test('a private follow-up renders its question before waiting and preserves its previous query',async()=>{
 const s=setup(),d=deferred();let callbacks,prior
 s.context.readNaturalSchedule=(_text,previous,_signal,_ask,handlers)=>{prior=previous;callbacks=handlers;return d.promise}
 const waiting=s.runScheduleQuery(scheduleQuery('2026-11-03'),'明天呢','明天呢')
 assert.equal(s.context.messages.value.at(-2).role,'user');assert.equal(s.context.messages.value.at(-2).content,'明天呢');assert.equal(s.context.draft.value,'')
 await until(()=>callbacks);assert.equal(prior.from,'2026-11-02');assert.equal(prior.naturalQuestion,'今天课表')
 callbacks.onDelta('第一段');assert.equal(s.context.messages.value.at(-1).content,'第一段');assert.equal(s.context.messages.value.at(-1).streaming,true);assert.equal(s.context.messages.value.at(-1).pending,false)
 callbacks.onDelta('第二段');assert.equal(s.context.messages.value.at(-1).content,'第一段第二段')
 s.context.draft.value='下一条未发送草稿';d.resolve(completed);await waiting
 assert.equal(s.context.messages.value.filter(m=>m.role==='user'&&m.content==='明天呢').length,1)
 assert.equal(s.context.messages.value.at(-1).content,'最终核对结果');assert.equal(s.context.messages.value.at(-1).streaming,false);assert.equal(s.context.draft.value,'下一条未发送草稿')
})
test('stop preserves the visible question and partial output but blocks late private tokens',async()=>{
 const s=setup(),d=deferred();let cb;s.context.readNaturalSchedule=(_t,_p,_s,_a,h)=>{cb=h;return d.promise}
 const waiting=s.runScheduleQuery(scheduleQuery('2026-11-03'),'明天呢','明天呢');await until(()=>cb);cb.onDelta('已经生成')
 s.cancelAnswer();cb.onDelta('禁止迟到');d.resolve(completed);await waiting
 assert.equal(s.context.messages.value.at(-1).content,'已经生成');assert.equal(s.context.messages.value.at(-1).stopped,true);assert.equal(s.context.draft.value,'明天呢');assert.equal(s.context.sending.value,false)
})
test('a denied private stream removes prior course data and replaces its optimistic question only once',async()=>{
 const s=setup(),d=deferred();let cb;s.context.readNaturalSchedule=(_t,_p,_s,_a,h)=>{cb=h;return d.promise}
 const waiting=s.runScheduleQuery(scheduleQuery('2026-11-03'),'明天呢','明天呢');await until(()=>cb);cb.onDelta('临时课程文字');d.reject({response:{status:403}});await waiting
 assert.equal(s.context.messages.value.length,2);assert.equal(s.context.messages.value.filter(m=>m.role==='user').length,1);assert.ok(!JSON.stringify(s.context.messages.value).includes('临时课程文字'));assert.equal(s.context.draft.value,'明天呢')
})
test('ordinary chat renders the question before even creating its new conversation',async()=>{
 const s=setup(),conversation=deferred(),reply=deferred();let creating=false,cb
 s.context.messages.value=[];s.context.activeConversationId.value=null;s.context.draft.value='合成普通问题'
 s.context.ensureConversation=()=>{creating=true;return conversation.promise}
 s.context.sendMessageStream=(_id,_c,_model,handlers)=>{cb=handlers;return reply.promise}
 const waiting=s.submitPrompt();assert.equal(s.context.messages.value[0].content,'合成普通问题');assert.equal(s.context.draft.value,'');assert.equal(creating,false)
 await until(()=>creating);assert.equal(s.context.messages.value.length,2);assert.equal(s.context.messages.value.at(-1).pending,true);conversation.resolve(42);await until(()=>cb)
 cb.onDelta('增量');cb.onDelta('一');s.paint()
 assert.equal(s.context.messages.value.at(-1).content,'增量一');assert.equal(s.context.sending.value,true)
 cb.onDelta('增量二');reply.resolve({userMessage:{id:1,role:'user',content:'合成普通问题'},assistantMessage:{id:2,role:'assistant',content:'增量一增量二'},sources:[],webSources:[]});await waiting
 assert.equal(s.context.messages.value.length,2);assert.equal(s.context.messages.value[0].uiKey.startsWith('temporary-'),true);assert.equal(s.context.messages.value[1].content,'增量一增量二');assert.equal(s.context.sending.value,false)
})

test('a lost completion is restored by request ID and keeps the next draft and on-screen private results', async () => {
 const s = setup()
 const question = '合成普通问题'
 s.context.draft.value = question
 const existingRows = s.context.messages.value.slice()
 s.context.ensureConversation = async () => 3
 let postedId
 s.context.ElMessage.error = () => assert.fail('an automatically recovered reply needs no error toast')
 s.context.sendMessageStream = async (_, __, ___, handlers, {requestId}) => {
  postedId = requestId
  handlers.onDelta('临时片段')
  s.context.draft.value = '另一条草稿'
  throw new Error('connection lost')
 }
 s.context.getMessageReceipt = async (conversationId, requestId) => {
  assert.equal(conversationId, 3)
  assert.equal(requestId, postedId)
  return {state:'COMPLETED', response:{userMessage:{id:31,content:question},
   assistantMessage:{id:32,content:'完整回复'},sources:[],webSources:[]}}
 }
 await s.submitPrompt()
 assert.match(postedId, /^[0-9a-f-]{36}$/)
 assert.deepEqual(s.context.messages.value.slice(0, 2), existingRows)
 assert.equal(s.context.messages.value.at(-1).content, '完整回复')
 assert.equal(s.context.draft.value, '另一条草稿')
 assert.equal(s.context.pendingPublicReplies.size, 0)
})

test('an unconfirmed attempt is read again before any new public request', async () => {
 const s = setup()
 const question = '合成普通问题'
 s.context.draft.value = question
 s.context.ensureConversation = async () => 3
 let postedId
 let posts = 0
 let reads = 0
 s.context.sendMessageStream = async (_, __, ___, ____, {requestId}) => {
  postedId = requestId
  posts++
  throw new Error('connection lost')
 }
 s.context.getMessageReceipt = async (_, requestId) => {
  assert.equal(requestId, postedId)
  return ++reads === 1
   ? {state:'PROCESSING'}
   : {state:'COMPLETED', response:{userMessage:{id:31,content:question},
     assistantMessage:{id:32,content:'完整回复'},sources:[],webSources:[]}}
 }
 await s.submitPrompt()
 assert.equal(s.context.draft.value, question)
 assert.equal(s.context.messages.value.length, 2)
 await s.submitPrompt()
 assert.equal(posts, 1)
 assert.equal(reads, 2)
 assert.equal(s.context.messages.value.at(-1).content, '完整回复')
 assert.equal(s.context.draft.value, '')
})

test('attendance user question and real deltas are visible before scoped completion',async()=>{
 const s=setup(),d=deferred();let callbacks;s.context.askAttendance=(_r,_s,h)=>{callbacks=h;return d.promise}
 s.context.draft.value='学院本周谁缺勤'
 const query={from:'2026-11-02',to:'2026-11-08',previous:null}
 const waiting=s.runAttendanceQuestion(query,'学院本周谁缺勤','学院本周谁缺勤')
 assert.equal(s.context.messages.value.at(-2).content,'学院本周谁缺勤');assert.equal(s.context.draft.value,'')
 await until(()=>callbacks);callbacks.onDelta('已核对授权范围');s.paint();assert.equal(s.context.messages.value.at(-1).content,'已核对授权范围');assert.equal(s.context.messages.value.at(-1).streaming,true)
 d.resolve({answer:'正式核对结果',query:{view:'SECRETARY'},facts:{summary:{expected:5}},mode:'model'});await waiting
 const row=s.context.messages.value.at(-1);assert.equal(row.content,'正式核对结果');assert.equal(row.attendanceFacts.summary.expected,5);assert.equal(row.attendanceContext.query.view,'SECRETARY');assert.equal(s.context.sending.value,false)
})
test('denied attendance stream clears old private facts and provisional prose',async()=>{
 const s=setup(),d=deferred();let callbacks;s.context.askAttendance=(_r,_s,h)=>{callbacks=h;return d.promise}
 s.context.draft.value='查考勤'
 s.context.messages.value=[{role:'assistant',content:'旧私有数据',localAttendance:true,attendanceOwner:s.context.scheduleScope.value,attendanceFacts:{secret:1},attendanceContext:{query:{view:'SECRETARY'}}}]
 const waiting=s.runAttendanceQuestion({from:'2026-11-02',to:'2026-11-08'},'查考勤','查考勤');await until(()=>callbacks);callbacks.onDelta('临时私有数据');s.paint()
 d.reject({response:{status:403,data:{message:'权限已收回'}}});await waiting
 const output=JSON.stringify(s.context.messages.value);assert.ok(!output.includes('旧私有数据'));assert.ok(!output.includes('临时私有数据'));assert.ok(!output.includes('secret'));assert.equal(s.context.draft.value,'查考勤')
})

test('oversized attendance questions keep the draft and never enter public conversation creation',async()=>{
 const s=setup();s.context.messages.value=[];s.context.draft.value='问'.repeat(50001);let created=false
 s.context.ensureConversation=async()=>{created=true;return 1}
 await s.submitPrompt();assert.equal(created,false);assert.equal(s.context.messages.value.length,0);assert.equal(s.context.draft.value,'问'.repeat(50001));assert.match(s.context.answerNotice.value,/50000字/)
})

test('a 501-character public question reaches protected planning and then public chat with its full original text',async()=>{
 const s=setup(),question='公共问题'+'甲'.repeat(497);let planned,publicText
 assert.equal(question.length,501)
 s.context.messages.value=[];s.context.draft.value=question
 s.context.askAttendance=async request=>{planned=request;return {version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null}}
 s.context.ensureConversation=async()=>3
 s.context.sendMessageStream=async(_id,content)=>{publicText=content;return {userMessage:{id:11,role:'user',content},assistantMessage:{id:12,role:'assistant',content:'合成公共回答'},sources:[],webSources:[]}}
 await s.submitPrompt()
 assert.equal(planned.question,question);assert.equal(publicText,question)
 assert.equal(s.context.messages.value.at(-1).content,'合成公共回答')
})

test('oral read questions always send the original sentence and prior resolved conditions to the protected planner',async()=>{
 for(const question of ['请假5分之一有没有','请假1/5有没有','一百节有二十节不在的都有谁','他们是哪些人','1月5日有哪些人休病假']){
  const s=setup(),period={from:'2026-11-02',to:'2026-11-08',semester:'2026–2027 第一学期',query:{view:'SECRETARY',metric:'EXCUSED',className:'合成一班',studentName:'合成甲',teacherName:'合成老师',courseName:'合成课程'}}
  s.context.messages.value=[{role:'assistant',localAttendance:true,attendanceOwner:s.context.scheduleScope.value,attendanceContext:period}]
  s.context.draft.value=question;let sent
  s.context.askAttendance=async request=>{sent=request;return {version:1,mode:'clarification',answer:'请补充要核对的条件',query:null,facts:{},clarification:'请补充要核对的条件'}}
  s.context.ensureConversation=()=>{throw new Error('private query must not reach public chat')}
  await s.submitPrompt()
  assert.equal(sent.question,question);assert.equal(sent.from,null);assert.equal(sent.to,null);assert.equal(sent.semester,null)
  assert.deepEqual(sent.previous,period.query);assert.deepEqual(JSON.parse(JSON.stringify(sent.previousPeriod)),{from:period.from,to:period.to,semester:period.semester})
  assert.equal(s.context.messages.value.at(-1).attendanceContext,period)
 }
})

test('the semantic check-in handoff opens the protected reader with the confirmed lesson', async () => {
 const s = setup(), lessonId = '90a7a28c-941e-4725-8a7c-721cbc4f7400'
 const courseName = '无需交给模型的合成课程'
 s.context.messages.value = [{
  role:'assistant', localAttendance:true, attendanceOwner:s.context.scheduleScope.value,
  checkInLessonId:lessonId, chatTeaching:{workflow:'CLASS_CHECK_IN',action:'STATUS',focus:'CURRENT'},
  content:courseName,
 }]
 s.context.draft.value = '刚才用手机打卡的同学有几位'
 s.context.askAttendance = async request => {
  assert.equal(request.previousDomain, 'CLASS_CHECK_IN')
  assert.ok(!JSON.stringify(request).includes(lessonId))
  assert.ok(!JSON.stringify(request).includes(courseName))
  return {version:1,mode:'class_check_in',answer:'',clarification:null,query:null,facts:{focus:'CURRENT'}}
 }
 s.context.ensureConversation = () => { throw new Error('private check-in must not reach public chat') }
 await s.submitPrompt()
 const reply = s.context.messages.value.at(-1)
 assert.equal(reply.localAttendance, true)
 assert.equal(reply.attendanceOwner, s.context.scheduleScope.value)
 assert.deepEqual(JSON.parse(JSON.stringify(reply.chatTeaching)),
  { workflow:'CLASS_CHECK_IN', action:'STATUS', focus:'CURRENT', lessonId })
})

test('public handoff keeps the same question, status and run without forwarding protected context',async()=>{
 const s=setup(),planning=deferred(),replying=deferred();let sent,publicContent,planningSignal
 const privateContext={from:'2026-09-07',to:'2027-01-15',semester:'合成学期',query:{view:'SECRETARY',studentName:'不得外传的合成姓名',className:'合成一班'}}
 s.context.messages.value=[{role:'assistant',content:'不得外传的名单',localAttendance:true,attendanceOwner:s.context.scheduleScope.value,attendanceContext:privateContext,attendanceFacts:{rows:[{name:'不得外传的合成姓名'}]}}]
 s.context.draft.value='图书馆周末几点开门';s.context.askAttendance=async (request,signal)=>{sent=request;planningSignal=signal;return planning.promise}
 s.context.ensureConversation=async()=>3
 s.context.sendMessageStream=async(...args)=>{publicContent=args;return replying.promise}
 const waiting=s.submitPrompt();await until(()=>sent);s.context.draft.value='下一条尚未发送'
 const question=s.context.messages.value.at(-2),reply=s.context.messages.value.at(-1), questionId=question.id,replyId=reply.id
 assert.equal(reply.pending,true)
 planning.resolve({version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null});await until(()=>publicContent)
 assert.equal(s.context.messages.value.at(-2),question);assert.equal(s.context.messages.value.at(-1),reply)
 assert.equal(reply.pending,true);assert.equal(s.context.sending.value,true)
 assert.equal(reply.localAttendance,false);assert.equal(reply.attendanceOwner,undefined)
 assert.equal(publicContent[4].signal,planningSignal);assert.equal(planningSignal.aborted,false)
 assert.deepEqual(sent.previous,privateContext.query)
 assert.equal(publicContent[1],'图书馆周末几点开门');assert.doesNotMatch(JSON.stringify(publicContent),/不得外传|previousPeriod|合成学期|合成一班/)
 publicContent[3].onDelta('周末开放时间')
 s.paint()
 assert.equal(s.context.messages.value.at(-1),reply);assert.equal(reply.pending,false)
 replying.resolve({userMessage:{id:31,role:'user',content:publicContent[1]},assistantMessage:{id:32,role:'assistant',content:'周末开放时间请看校方公告'},sources:[],webSources:[]})
 await waiting
 assert.equal(question.uiKey,questionId);assert.equal(reply.uiKey,replyId)
 assert.equal(s.context.draft.value,'下一条尚未发送')
 assert.equal(s.context.messages.value.filter(m=>m.role==='user'&&m.content==='图书馆周末几点开门').length,1)
})

test('private denial, unknown domain and provisional private deltas never fall through to public chat',async()=>{
 for(const mode of ['denied','clarification','partial-other']){
  const s=setup();let publicCalls=0;s.context.draft.value='他们呢';s.context.ensureConversation=async()=>{publicCalls++;return 1}
  s.context.askAttendance=async(_r,_s,h)=>{
   if(mode==='denied')throw {response:{status:403,data:{message:'没有查询权限'}}}
   if(mode==='clarification')return {version:1,mode:'clarification',answer:'你指的是哪批学生？',query:null,facts:{},clarification:'你指的是哪批学生？'}
   h.onDelta('临时私有结果');return {version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null}
  }
  await s.submitPrompt();assert.equal(publicCalls,0,mode)
  assert.doesNotMatch(s.context.messages.value.at(-1).content,/临时私有结果/)
 }
})

test('changing identity while domain planning cannot fall back into a different public session',async()=>{
 const s=setup(),pending=deferred();let started=false,publicCalls=0
 s.context.draft.value='图书馆开放时间';s.context.askAttendance=()=>{started=true;return pending.promise}
 s.context.ensureConversation=async()=>{publicCalls++;return 1}
 const waiting=s.submitPrompt();await until(()=>started);s.context.scheduleScope.value='another:session'
 pending.resolve({version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null});await waiting
 assert.equal(publicCalls,0)
})

test('a legacy attendance-query form suggestion cannot swallow a custom planner question',async()=>{
 const s=setup();let sent
 s.context.draft.value='统计这个学期谁旷课超过三分之一'
 s.context.resolveChatAction=()=>({kind:'ATTENDANCE_QUERY',seed:{search:'',student:''}})
 s.context.askAttendance=async request=>{sent=request;return {version:1,mode:'clarification',answer:'请选择要核对的课程',query:null,facts:{},clarification:'请选择要核对的课程'}}
 await s.submitPrompt()
 assert.equal(sent.question,'统计这个学期谁旷课超过三分之一')
 assert.equal(s.context.messages.value.at(-1).action,undefined)
})

test('personal schedule domain uses the existing protected interpreter without a student binding or frontend keyword/date parsing',async()=>{
 for(const question of ['我今天有课吗','下节在哪里上','那明天呢','那节算法课呢']){
  const s=setup();let interpreted,prior,publicCalls=0,questionRow,replyRow,planningSignal
  s.context.draft.value=question;s.context.resolveScheduleQuestion=()=>{throw new Error('frontend semantic parser must not run')}
  s.context.askAttendance=async (request,signal)=>{
   assert.equal(request.previousDomain,'PERSONAL_SCHEDULE');assert.equal(request.previous,null);assert.equal(request.previousPeriod.from,'2026-11-02')
   questionRow=s.context.messages.value.at(-2);replyRow=s.context.messages.value.at(-1);planningSignal=signal
   return {version:1,mode:'personal_schedule',answer:'',query:null,facts:{},clarification:null}
  }
  s.context.ensureConversation=()=>{publicCalls++;throw new Error('personal timetable must stay private')}
  s.context.readNaturalSchedule=async(text,previous,signal)=>{
   interpreted=text;prior=previous;assert.equal(signal,planningSignal)
   assert.equal(s.context.messages.value.at(-2),questionRow);assert.equal(s.context.messages.value.at(-1),replyRow)
   assert.equal(replyRow.pending,true);assert.equal(replyRow.localSchedule,true)
   return completed
  }
  await s.submitPrompt()
  assert.equal(interpreted,question);assert.equal(prior.naturalQuestion,'今天课表')
  assert.equal(publicCalls,0);assert.equal(s.context.messages.value.at(-1).localSchedule,true)
  assert.equal(s.context.messages.value.at(-1),replyRow);assert.equal(replyRow.pending,false)
  assert.equal(s.context.messages.value.filter(m=>m.role==='user'&&m.content===question).length,1)
 }
})

test('stopping during domain selection removes the waiting row and suppresses the next request',async()=>{
 const s=setup(),planning=deferred();let signal,publicCalls=0
 s.context.draft.value='图书馆能借几本书'
 s.context.askAttendance=(_request,lease)=>{signal=lease;return planning.promise}
 s.context.ensureConversation=()=>{publicCalls++;return 1}
 const waiting=s.submitPrompt();await until(()=>signal)
 assert.equal(s.context.messages.value.at(-1).pending,true)
 s.cancelAnswer()
 assert.equal(signal.aborted,true);assert.equal(s.context.sending.value,false)
 assert.equal(s.context.messages.value.at(-1).role,'user')
 assert.equal(s.context.draft.value,'图书馆能借几本书')
 planning.resolve({version:1,mode:'not_applicable',answer:'',query:null,facts:{},clarification:null});await waiting
 assert.equal(publicCalls,0)
})

test('both model failure stages can use the existing private query and keep the verified followup date',async()=>{
 const s=setup(),calls=[]
 s.context.messages.value=[]
 s.context.ensureConversation=()=>{throw new Error('private reads must stay out of public history')}
 const empty=mode=>({version:1,mode,answer:'',clarification:null,query:null,facts:{}})
 s.context.askAttendance=async request=>{
  assert.equal(request.directScheduleCandidate,true)
  if(request.question==='今儿有啥课'){
   assert.equal(request.previousDomain,null)
   return empty('personal_schedule_direct')
  }
  assert.equal(request.previousDomain,'PERSONAL_SCHEDULE')
  assert.equal(request.previousPeriod.from,'2026-11-02')
  return empty('personal_schedule')
 }
 s.context.readNaturalSchedule=async question=>{
  assert.equal(question,'那明天呢')
  return {directFacts:true}
 }
 s.context.readPrivateScheduleQuery=async query=>{
  calls.push(query.from)
  return {answer:'已读取本人保存课程',focus:null,display:{entries:[]}}
 }
 for(const question of ['今儿有啥课','那明天呢']){
  s.context.draft.value=question
  await s.submitPrompt()
  assert.equal(s.context.messages.value.at(-1).content,'已读取本人保存课程')
  assert.equal(s.context.messages.value.at(-1).localSchedule,true)
 }
 assert.deepEqual(calls,['2026-11-02','2026-11-03'])
})
