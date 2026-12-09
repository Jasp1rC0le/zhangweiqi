/** Local-only component fixtures. No real auth, backend requests, or mutations. Not a build entry. */
import { createApp } from 'vue'
import SelectField from '../src/components/SelectField.vue'
import DateField from '../src/components/DateField.vue'
import TimeField from '../src/components/TimeField.vue'
import DateTimeField from '../src/components/DateTimeField.vue'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElButton, ElForm, ElFormItem, ElIcon, ElInput, ElOption, ElSelect } from 'element-plus'
import 'element-plus/es/components/base/style/css'
import 'element-plus/es/components/button/style/css'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/dropdown/style/css'
import 'element-plus/es/components/form/style/css'
import 'element-plus/es/components/form-item/style/css'
import 'element-plus/es/components/icon/style/css'
import 'element-plus/es/components/input/style/css'
import 'element-plus/es/components/message/style/css'
import 'element-plus/es/components/message-box/style/css'
import 'element-plus/es/components/option/style/css'
import 'element-plus/es/components/select/style/css'
import '../src/styles/campthink.css'
import '../src/styles/readability.css'
import '../src/styles/public-refinement.css'
import '../src/styles/site-depth.css'
import '../src/styles/zhongde-cinema.css'
import '../src/styles/campus-cinema.css'
import '../src/styles/cinema-controls.css'
import '../src/styles/surface-lighting.css'
// Keep the review harness on the same global style stack as src/main.js.
import '../src/styles/confirmation.css'
import '../src/styles/attendance-material.css'
import '../src/styles/control-motion.css'
import '../src/styles/warm-unified.css'
import '../src/styles/page-palettes.css'
import '../src/styles/tactile-feedback.css'
import '../src/styles/squircle.css'
import '../src/styles/campthink-system.css'
import '../src/styles/theme-modes.css'
import { installControlMotion } from '../src/utils/controlMotion.js'
import { applyThemeToDocument, installThemeMode } from '../src/utils/themeMode.js'
import App from '../src/App.vue'
import http, { adminHttp, userSessionEnded } from '../src/api/http.js'
import { createSessionSync } from '../src/api/sessionSync.js'
import { useAuthStore } from '../src/stores/auth.js'
import { useAdminAuthStore } from '../src/stores/adminAuth.js'
import LoginView from '../src/views/LoginView.vue'
import ConnectionIssueView from '../src/views/ConnectionIssueView.vue'
import AdminView from '../src/views/AdminView.vue'
import PrivacyView from '../src/views/PrivacyView.vue'
import ProjectStudioView from '../src/views/ProjectStudioView.vue'
import AccountView from '../src/views/AccountView.vue'
import ProjectReviewsView from '../src/views/ProjectReviewsView.vue'
import SafetyFixture from './SafetyFixture.vue'
import ReviewExit from './ReviewExit.vue'
import { createDemoLogout } from './demoLogout.js'
import { createProjectFixture } from './projectFixture.js'
import { createMaterialIntakeFixture } from './materialIntakeFixture.js'
import { createPrivateMaterialFixture } from './privateMaterialFixture.js'
import { installVoiceInputFixture } from './voiceInputFixture.js'
import { mergeWeeklyImage } from '../src/utils/weeklyImageMerge.js'
import ChatView from '../src/views/ChatView.vue'
import StudyView from '../src/views/StudyView.vue'
import TimetableView from '../src/views/TimetableView.vue'
import { createTimetableFixture } from './timetableFixture.js'
import {chinaDate,addDays} from '../src/utils/timetable.js'
import InstrumentView from '../src/views/InstrumentView.vue'
import FeedbackView from '../src/views/FeedbackView.vue'
import ProView from '../src/views/ProView.vue'
import { installPausedChatFixture } from './chatStreamFixture.js'
import { installChatAssistantFixture } from './chatAssistantFixture.js'
import { sessionDraftRecovery } from '../src/utils/sessionDraftRecovery.js'
import { createAdminFixture } from './adminFixture.js'
import TeachingView from '../src/views/TeachingView.vue'
import { createTeachingFixture } from './teachingFixture.js'
import { createTeachingFlowFixture } from './teachingFlowFixture.js'
import { prepareTeachingChangeDemo } from './teachingChangeDemo.js'
import { createTeachingAnalyticsFixture } from './teachingAnalyticsFixture.js'

if (!import.meta.env.DEV) throw new Error('Design fixtures are development-only')
if(new URLSearchParams(window.location.search).has('voiceDemo'))installVoiceInputFixture(window)
if (new URLSearchParams(window.location.search).get('stream') === 'paused') installPausedChatFixture()
const chatAssistantFixture = new URLSearchParams(window.location.search).has('assistant') ? installChatAssistantFixture({messageSpacing:new URLSearchParams(window.location.search).has('spacing')}) : null
const projectFixture = createProjectFixture({reviewDraft:new URLSearchParams(window.location.search).get('page')==='reviews'})
const timetableFixture=createTimetableFixture({saved:new URLSearchParams(window.location.search).get('timetable')==='saved', coursesSaved:new URLSearchParams(window.location.search).get('courses')==='saved'})

const draftFixture = new URLSearchParams(window.location.search).has('draftRecovery')
const materialDemo = new URLSearchParams(window.location.search).get('materialIntake') === '1'
const requested = new URLSearchParams(window.location.search).get('page') || 'login'
const exitedDemo = requested === 'exit'
const privateEditDemoRequested=['workspace','timetable'].includes(requested)&&new URLSearchParams(window.location.search).get('privateEditDemo')==='1'
const changeDemoRequested=['teaching','timetable','workspace'].includes(requested)&&new URLSearchParams(window.location.search).get('changeDemo')==='1'
// Keep old bookmarked teaching URLs on the current permission-aware/paged fixture too.
const teachingFlowRequested=!exitedDemo&&(new URLSearchParams(window.location.search).has('teachingFlow')||requested==='teaching'||changeDemoRequested||privateEditDemoRequested)
const adminFixturePage = ['admin','workspace-admin'].includes(requested)
const adminFixture = createAdminFixture({schoolId:teachingFlowRequested?1:-1})
const teachingFixture = createTeachingFixture(new URLSearchParams(window.location.search).get('view') || 'TEACHER')
const teachingFlow = teachingFlowRequested ? createTeachingFlowFixture({ largeScope: new URLSearchParams(window.location.search).has('paging'),largeClass:new URLSearchParams(window.location.search).has('bigClass'),legacyCourse:new URLSearchParams(window.location.search).has('legacyCourse'),managementHistory:new URLSearchParams(window.location.search).has('managementAudit'),responsibilities:new URLSearchParams(window.location.search).has('responsibilities'),calendarDelayMs:new URLSearchParams(window.location.search).has('calendarDelay')?600:0,privateReadFailure:new URLSearchParams(window.location.search).get('privateReadFailure')||'',privateEditDemo:privateEditDemoRequested,dualRoleDemo:new URLSearchParams(window.location.search).get('dualRoleDemo')==='1',sourceDemo:new URLSearchParams(window.location.search).get('sourceDemo')||'' }) : null
if(teachingFlow&&requested==='teaching'&&!changeDemoRequested&&!new URLSearchParams(window.location.search).has('teachingFlow'))teachingFlow.setActor(({STUDENT:2,TEACHER:4,COUNSELOR:5,SECRETARY:6})[new URLSearchParams(window.location.search).get('view')]||4)
let changeDemoState=null
const analyticsFixture=requested==='teaching'?createTeachingAnalyticsFixture({today:chinaDate()}):null
if(changeDemoRequested){try{changeDemoState={ready:true,...await prepareTeachingChangeDemo(teachingFlow)}}catch(error){changeDemoState={ready:false,message:error.response?.data?.message||error.message||'示例准备未核对，没有自动重发'}}}
const student = { id: materialDemo ? 900019 : draftFixture ? 900001 : -1, username: 'design-fixture', nickname: '设计验收', role: adminFixturePage || new URLSearchParams(window.location.search).has('teachingAdmin') ? 'ADMIN' : 'STUDENT', schoolId: materialDemo ? 900019 : draftFixture ? 900001 : -1 }
const materialFixture = materialDemo ? createMaterialIntakeFixture({ principal: () => fixtureAuth.user }) : null
const privateMaterialFixture = materialDemo ? createPrivateMaterialFixture({principal:()=>fixtureAuth.user}) : null
const canteens = [{ id: 1, name: '第一食堂（设计示例）', status: 'PUBLISHED' }, { id: 2, name: '第二食堂（设计示例）', status: 'DRAFT' }]

const overview = { pendingSubmissions: 0, unresolvedFeedback: 0, openContactMessages: 0, pendingEmployerCandidates: 0, searchableDocuments: 0, recentModelCalls: 0, recentModelTokens: 0, pendingBackgroundJobs: 0, failedBackgroundJobs: 0 }
const feedbackReceipts=new Map()
let failFeedback=new URLSearchParams(window.location.search).has('failFeedback')
const adapter = async (config) => {
  if(config.url==='/api/timetable/calendar-link')return{data:{active:false,minutes:30,from:chinaDate(),to:addDays(chinaDate(),27)},status:200,statusText:'OK',headers:{},config}
  if(config.url==='/api/teaching/intake-status')return{data:{enabled:true,pending:2,published:1,active:6},status:200,statusText:'OK',headers:{},config}
  if(config.url==='/api/admin/teaching/intake/candidates')return{data:[],status:200,statusText:'OK',headers:{},config}
  // Explicitly synthetic local OCR review; never calls a provider.
  if(config.url==='/api/timetable/courses/image-capabilities')return{data:{version:2,provider:'local-ocr',engine:'synthetic-local',external:false,automaticImport:true,maxBytes:2097152,available:true},status:200,statusText:'OK',headers:{},config}
  if(config.url==='/api/teaching/selection')return{data:{enabled:false},status:200,statusText:'OK',headers:{},config}
  if(config.url==='/api/timetable/courses/import-image'){
    document.documentElement.dataset.autoImageImports=String(Number(document.documentElement.dataset.autoImageImports||0)+1)
    if(new URLSearchParams(window.location.search).has('visionFailure')||!teachingFlow)throw{response:{status:503,data:{message:'模拟识别失败，未自动保存'}},config}
    const old=(await teachingFlow.adapter({url:'/api/timetable/courses',method:'get'})).data.schedule
    const courses=[{name:'合成自动课程A',weekday:1,startPeriod:1,endPeriod:4,weeks:[9],room:'合成教室A',teacher:''},{name:'合成自动课程B川',weekday:3,startPeriod:5,endPeriod:6,weeks:[9],room:'合成教室B',teacher:''}]
    const merged=mergeWeeklyImage(old,courses,{semester:'合成自动导入学期',firstMonday:'2026-09-07',week:9})
    const saved=await teachingFlow.adapter({url:'/api/timetable/courses',method:'put',data:JSON.stringify({revision:config.params.revision,semester:merged.metadata.semester,firstMonday:merged.metadata.firstMonday,remindDays:7,courses:merged.courses})})
    return{data:{schedule:saved.data.schedule,importedRows:2,week:9,keptOtherWeeks:old?.firstMonday==='2026-09-07',bellVersion:'user-supplied-2026-10-14',warnings:['合成课程名称符号可能有误'],recognized:[]},status:200,statusText:'OK',headers:{},config}
  }
  if(config.url==='/api/timetable/courses/recognize-image'){
    document.documentElement.dataset.visionRequests=String(Number(document.documentElement.dataset.visionRequests||0)+1)
    if(new URLSearchParams(window.location.search).has('visionFailure'))throw{response:{status:503,data:{message:'模拟识别失败，请保留图片后重试'}},config}
    return{data:{version:2,provider:'local-ocr',engine:'synthetic-local',external:false,semester:'2026秋（合成课表）',firstMonday:'2026-09-07',week:9,warnings:[],rows:[{name:'合成课程A',teacher:'',weekday:1,startPeriod:1,endPeriod:2,weeks:[9],room:'合成教室A'},{name:'合成课程B川',teacher:'',weekday:3,startTime:'14:00',endTime:'15:35',weeks:[9],room:'',reviewNote:'名称中的符号需对照原图核对'}]},status:200,statusText:'OK',headers:{},config}
  }
  if (config.url === '/api/academic/records') {
    const syncedAt = '2026-12-09T20:15:00+08:00'
    return {
      data: {
        exams: {
          semesterName: '2026-2027学年第一学期',
          syncedAt,
          items: [
            { courseName: '计算机原理与组成', date: '2026-12-16', timeRange: '09:00–11:00', place: 'D座 304 教室', examType: '闭卷笔试' },
            { courseName: '大学英语 III（专业认知）', date: '2026-12-21', timeRange: '14:00–16:00', place: 'B座 201 阶梯教室', examType: '闭卷笔试' },
            { courseName: '数据结构与算法设计', date: '2026-12-25', timeRange: '09:00–11:00', place: 'E座 108 机房', examType: '上机考核' },
          ],
        },
        grades: {
          totalGp: '3.68',
          totalCredits: '42.5',
          syncedAt,
          semesters: [
            {
              id: '2025-2026-2',
              semesterName: '2025-2026学年第二学期',
              semesterGp: '3.82',
              semesterCredits: '22.0',
              courses: [
                { id: 'c1', courseName: '高等数学（下）', credits: '5.0', gp: '4.0', scoreText: '93', passed: true, details: [{ type: '平时成绩', scoreText: '96' }, { type: '期末成绩', scoreText: '91' }] },
                { id: 'c2', courseName: '面向对象程序设计', credits: '4.0', gp: '3.9', scoreText: '91', passed: true, details: [{ type: '平时成绩', scoreText: '92' }, { type: '实验成绩', scoreText: '95' }, { type: '期末成绩', scoreText: '88' }] },
                { id: 'c3', courseName: '离散数学', credits: '3.5', gp: '3.6', scoreText: '86', passed: true, details: [{ type: '平时成绩', scoreText: '88' }, { type: '期末成绩', scoreText: '85' }] },
                { id: 'c4', courseName: '大学物理（上）', credits: '3.0', gp: '3.4', scoreText: '82', passed: true },
              ],
            },
            {
              id: '2025-2026-1',
              semesterName: '2025-2026学年第一学期',
              semesterGp: '3.52',
              semesterCredits: '20.5',
              courses: [
                { id: 'c5', courseName: '高等数学（上）', credits: '5.0', gp: '3.7', scoreText: '88', passed: true, details: [{ type: '平时成绩', scoreText: '90' }, { type: '期末成绩', scoreText: '87' }] },
                { id: 'c6', courseName: 'C 语言程序设计', credits: '4.0', gp: '3.8', scoreText: '90', passed: true },
              ],
            },
          ],
        },
        extras: { syncedAt, earlyWarnings: [], otherExamGrades: [], otherExamSignups: [], unscheduledCourses: [], textbooks: [] },
      },
      status: 200,
      statusText: 'OK',
      headers: {},
      config,
    }
  }
  if (config.url === '/api/timetable/empty-rooms') {
    return {
      data: {
        date: chinaDate(),
        weekdayLabel: '周三',
        startPeriod: 5,
        endPeriod: 6,
        periodLabel: '第 5–6 节',
        timeRange: '14:00–15:35',
        dataSource: 'ZDJW_LIVE',
        note: '基于教务实时排课快照，可直接前往自习。',
        buildings: [
          { name: 'D座教学楼', freeCount: 6 },
          { name: 'B座教学楼', freeCount: 4 },
        ],
        freeRooms: [
          { building: 'D座教学楼', room: 'D-201', seats: 60 },
          { building: 'D座教学楼', room: 'D-205', seats: 80 },
          { building: 'D座教学楼', room: 'D-302', seats: 60 },
          { building: 'D座教学楼', room: 'D-308', seats: 120 },
          { building: 'B座教学楼', room: 'B-104', seats: 90 },
          { building: 'B座教学楼', room: 'B-206', seats: 60 },
        ],
      },
      status: 200,
      statusText: 'OK',
      headers: {},
      config,
    }
  }
  if(privateMaterialFixture){const response=await privateMaterialFixture(config);if(response)return response}
  if (materialFixture) { const response = await materialFixture.adapter(config); if (response) return response }
  if (analyticsFixture) { const response = analyticsFixture.adapter(config); if (response) return response }
  if (teachingFlow) { const response = await teachingFlow.adapter(config); if (response) return response }
  if(new URLSearchParams(window.location.search).has('chatActions')&&config.url.startsWith('/api/admin/knowledge/')){
    if(teachingFlow?.principal().role!=='ADMIN')throw{response:{status:403,data:{message:'只有模拟管理员会话可维护知识库'}}}
    const response=await adminFixture.adapter(config);if(response)return response
  }
  if (config.url.startsWith('/api/teaching/') || config.url.startsWith('/api/admin/teaching/')) return teachingFixture.adapter(config)
  if (chatAssistantFixture) { const response = chatAssistantFixture.adapter(config); if (response) return response }
  if(adminFixturePage||student.role==='ADMIN'||teachingFlow?.principal().role==='ADMIN') { const response = await adminFixture.adapter(config); if(response) return response }
  if(config.url==='/api/contact-messages/capabilities')return{data:{requestIdVersion:1},status:200,statusText:'OK',headers:{},config}
  if(config.url==='/api/contact-messages'&&config.method==='post'){
    if(failFeedback)throw{response:{status:503,data:{message:'模拟发送失败：内容仍在本页，请重试'}},config}
    const body=typeof config.data==='string'?JSON.parse(config.data):config.data
    const existing=feedbackReceipts.get(body.requestId)
    if(existing&&JSON.stringify(existing)!==JSON.stringify(body))throw{response:{status:409,data:{message:'示例提交编号已使用，内容发生变化'}},config}
    feedbackReceipts.set(body.requestId,body)
    return{data:{id:1},status:201,statusText:'Created',headers:{},config}
  }
  if(new URLSearchParams(window.location.search).has('failSave')&&config.url==='/api/projects'&&config.method==='post')throw{response:{status:503,data:{message:'模拟保存失败：字段仍保留，可稍后重试'}},config}
  if(config.url==='/api/conversations'&&config.method==='post')return{data:{id:901,title:'示例学习辅导'},status:200,statusText:'OK',headers:{},config}
  if(config.url==='/api/conversations/901/messages'&&config.method==='post')return{data:{assistantMessage:{content:'## 模拟辅导结果\n这是设计验收内容，不是实际 AI 回复。\n\n先核对题目给出的单位，再逐项记录原始数据。\n\n- [ ] 对照教师材料核验\n- [ ] 记录真实测量结果'}},status:200,statusText:'OK',headers:{},config}
  if (config.url === '/api/timetable' || config.url.startsWith('/api/timetable/')) return timetableFixture.adapter(config)
  if (config.url.startsWith('/api/projects') || config.url.startsWith('/api/project-reviews')) return projectFixture.adapter(config)
  if (config.method !== 'get') throw new Error('设计验收模式不执行保存、发布或其他写入')
  let data = []
  if (config.url === '/api/auth/me') data = student
  else if (config.url === '/api/models') data = draftFixture
    ? ['standard','kimi','glm'].map(key => ({key,name:key,available:true,configured:true}))
    : [{key:'standard',name:'问答',available:true,configured:true}]
  else if (config.url === '/api/account/profile' || config.url === '/api/account/email') data = {}
  else if(config.url === '/api/ai/quota') data={remaining:58400,limit:60000,used:1600,unit:'tokens'}
  else if(config.url === '/api/ai/quota/activity') data=[{createdAt:'2026-09-23T18:00:00',reservedTokens:2000,actualTokens:600,state:'SETTLED'},{createdAt:'2026-09-23T17:00:00',reservedTokens:1000,actualTokens:0,state:'RELEASED'},{createdAt:'2026-09-23T16:00:00',reservedTokens:1000,actualTokens:null,state:'RESERVED'}]
  else if (config.url === '/api/account/sessions') data = [{createdAt:'2026-09-23T10:00:00',expiresAt:'2026-10-23T10:00:00',current:true},{createdAt:'2026-09-22T10:00:00',expiresAt:'2026-10-22T10:00:00',current:false}]
  else if (config.url === '/api/schools') data = [{ id: student.schoolId, name: '天津中德应用技术大学（示例）' }]
  else if (config.url.endsWith('/overview')) data = overview
  else if (config.url.endsWith('/canteens')) data = canteens
  return { data, status: 200, statusText: 'OK', headers: {}, config }
}
http.defaults.adapter = adapter
adminHttp.defaults.adapter = adapter

const pinia = createPinia()
const app = createApp(App)
app.use(pinia)
const fixtureAuth = useAuthStore(pinia)
fixtureAuth.user = exitedDemo ? null : student
if (teachingFlow) fixtureAuth.user = teachingFlow.principal()
// Only this DEV entry uses an in-memory principal. Never read or renew a real
// session to render synthetic fixtures; every request uses the adapter above.
fixtureAuth.token = exitedDemo ? '' : 'design-fixture-only'
fixtureAuth.loadCurrentUser = async () => fixtureAuth.user
fixtureAuth.logout = createDemoLogout({ auth: fixtureAuth, navigate: path => window.location.replace(path) })
if (draftFixture && !exitedDemo) sessionDraftRecovery.bind(student)
const admin = useAdminAuthStore(pinia)
admin.loadCurrentUser = async () => { await fixtureAuth.loadCurrentUser(); return admin.user }
const pages = { login: LoginView, exit: ReviewExit, admin: AdminView, projects: ProjectStudioView, account: AccountView, safety: SafetyFixture }
const workspaceFixture=['workspace','study','instruments','workspace-admin','feedback','reviews','timetable','teaching'].includes(requested)
const initialQuery = {}
for (const key of ['display', 'tool', 'view', 'date']) {
  const val = new URLSearchParams(window.location.search).get(key)
  if (val) initialQuery[key] = val
}
const router = createRouter({
  history: createMemoryHistory(),
  routes: workspaceFixture ? [
    {path:'/',redirect:{path:requested==='workspace-admin'?'/admin':requested==='workspace'?'/chat':`/${requested}`,query:initialQuery}},
    {path:'/connection-error',name:'connection-error',component:ConnectionIssueView},
    {path:'/chat',name:'workspace',component:ChatView,meta:{requiresAuth:true},children:[
      {path:'',name:'chat',component:{render:()=>null}},
      {path:'/study',name:'study',component:StudyView},
      {path:'/timetable',name:'timetable',component:TimetableView},
      {path:'/zhongde-attendance',alias:'/teaching',name:'teaching',component:TeachingView},
      {path:'/instruments',name:'instruments',component:InstrumentView},
      {path:'/projects/:id?',name:'projects',component:ProjectStudioView},
      {path:'/reviews/:id?',name:'reviews',component:ProjectReviewsView},
      {path:'/account',name:'account',component:AccountView},
      {path:'/feedback',name:'feedback',component:FeedbackView},
      {path:'/pro',name:'pro',component:ProView},
      {path:'/admin',name:'admin',component:AdminView},
    ]},
    {path:'/privacy',component:PrivacyView},
  ] : [
    requested === 'projects' ? {path:'/',redirect:'/projects'} : { path: '/', component: pages[requested] || LoginView },
    { path: '/login', component: LoginView },
    { path: '/privacy', component: PrivacyView },
    { path: '/projects/:id?', name: 'projects', component: ProjectStudioView },
    { path: '/reviews/:id?', name: 'reviews', component: ProjectReviewsView },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})
app.use(router)
for (const component of [ElButton, ElForm, ElFormItem, ElIcon, ElInput, ElOption, ElSelect]) app.component(component.name, component)
for (const [name,component] of Object.entries({SelectField,DateField,TimeField,DateTimeField})) app.component(name,component)
await router.isReady()
const qaRoute=new URLSearchParams(window.location.search).get('qaRoute')
if(['/account','/projects','/admin'].includes(qaRoute))await router.replace(qaRoute)
app.mount('#app')
installControlMotion(document)
const requestedTheme = new URLSearchParams(window.location.search).get('theme')
if (requestedTheme === 'dark' || requestedTheme === 'light') applyThemeToDocument(requestedTheme)
else installThemeMode()
const label = document.createElement('div')
label.textContent = exitedDemo ? '模拟验收已退出 · 正式账号未受影响' : materialDemo ? '资料验收 · 合成人员与店铺 · 仅本页内存保存，刷新重置' : draftFixture ? '草稿验收 · 假账号 · 独立浏览器暂存 · 不连接后台' : ['projects','canteens','admin','workspace-admin','timetable'].includes(requested) ? '设计验收 · 修改只在本页内存中，刷新即重置' : '设计验收 · 模拟数据 · 不连接后台、不执行写入'
Object.assign(label.style, { position: 'fixed', left: '10px', bottom: '5px', zIndex: '10000', fontSize: '9px', padding: '4px 8px', background: '#283144', color: '#fff', borderRadius: '4px', pointerEvents: 'none' })
document.body.append(label)
if (teachingFlow) {
  label.textContent = changeDemoState ? changeDemoState.ready ? '调课通知示例已核对 · 仅本页模拟，刷新可重验' : `示例未核对：${changeDemoState.message}` : privateEditDemoRequested?'四周个人课表源（模拟） · 仅本页内存，刷新重置':'教学闭环模拟 · 分账号权限 · 全部数据只在本页内存'
  if(new URLSearchParams(window.location.search).has('voiceDemo'))label.textContent='语音手势使用合成转写，不录音 · 本页模拟数据'
  if(changeDemoState&&!changeDemoState.ready)label.setAttribute('role','alert')
  const controls = document.createElement('div'), select = document.createElement('select'), clock = document.createElement('select')
  Object.assign(controls.style,{position:'fixed',right:'10px',bottom:'6px',zIndex:'10000',display:'flex',gap:'8px',padding:'4px',background:'#fff',borderRadius:'8px'})
  select.setAttribute('aria-label','切换模拟账号')
  for(const actor of teachingFlow.actors()){const o=document.createElement('option');o.value=String(actor.id);o.textContent=actor.nickname;select.append(o)}
  select.value=String(teachingFlow.principal().id)
  select.onchange=()=>{fixtureAuth.user=teachingFlow.setActor(select.value)}
  clock.setAttribute('aria-label','模拟课堂时间')
  for(const [time,text] of [['13:00','学生课前1小时'],['13:55','教师课前5分钟'],['14:02','上课后2分钟']]){const o=document.createElement('option');o.value=time;o.textContent=text;clock.append(o)}
  clock.onchange=()=>{teachingFlow.advanceTo(clock.value);window.dispatchEvent(new Event('campthink-demo-clock'))}
  controls.append(select,clock);document.body.append(controls)
}
if (adminFixturePage) {
  const controls = document.createElement('div')
  Object.assign(controls.style, { position:'fixed', right:'10px', bottom:'5px', zIndex:'10000', display:'flex', flexWrap:'wrap', gap:'6px', maxWidth:'90vw' })
  for (const [text, run] of [['模拟发布失败',adminFixture.failPublication],['模拟发布后列表失败',adminFixture.failNextList],['恢复模拟服务',adminFixture.restore]]) {
    const button = document.createElement('button'); button.textContent = text
    Object.assign(button.style,{fontSize:'11px',padding:'6px',borderRadius:'8px'})
    button.onclick = run; controls.append(button)
  }
  document.body.append(controls)
}
if (workspaceFixture && new URLSearchParams(window.location.search).has('sessionSync')) {
  // Separate test channel: cannot log out the user's real work tabs or touch cookies.
  const fixtureSync = createSessionSync({
    channel: new BroadcastChannel('campthink-design-session-v1'),
    changed: () => { userSessionEnded.value = true },
  })
  const invalidate = document.createElement('button')
  invalidate.textContent = '模拟退出并通知其他设计测试页'
  Object.assign(invalidate.style, {position:'fixed',right:'12px',bottom:'12px',zIndex:'10000',padding:'10px',borderRadius:'16px'})
  invalidate.onclick = () => { userSessionEnded.value = true; fixtureSync.publish(); invalidate.remove() }
  document.body.append(invalidate)
  window.addEventListener('pagehide', () => fixtureSync.close(), {once:true})
}
if (requested === 'projects') {
  const conflict = document.createElement('button')
  conflict.textContent = '模拟下次保存冲突'
  Object.assign(conflict.style, { position: 'fixed', right: '10px', bottom: '5px', zIndex: '10000', fontSize: '10px' })
  conflict.onclick = () => { projectFixture.conflictNextSave(); conflict.textContent = '下次保存将返回冲突' }
  document.body.append(conflict)
}
if(requested==='reviews'||requested==='feedback'){
  const simulate=document.createElement('button')
  simulate.textContent=requested==='reviews'?'模拟其他页面更新意见':'模拟反馈服务恢复'
  Object.assign(simulate.style,{position:'fixed',right:'10px',bottom:'30px',zIndex:'10000',padding:'10px',borderRadius:'16px'})
  simulate.onclick=()=>{if(requested==='reviews')projectFixture.changeReviewNote();else failFeedback=false;simulate.textContent='模拟操作已执行'}
  document.body.append(simulate)
}
