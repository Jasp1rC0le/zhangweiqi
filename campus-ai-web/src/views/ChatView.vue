<script setup>
import { computed,defineAsyncComponent,h, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { isNavigationFailure, loadRouteLocation, NavigationFailureType,onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { isCancel } from 'axios'
import { userSessionGeneration } from '@/api/http'
import { answerFormatting, loadAnswerFormatting } from '@/utils/answerFormatting'
import { streamInk as vStreamInk } from '@/utils/streamInk.js'
import { answerDisclosure, plainDisclosedAnswerText } from '@/utils/answerPresentation'
import { animateContentChange, installWorkspaceMotion, stopContentMotion } from '@/utils/interactionMotion'
import {
  ArrowDown,
  ArrowUp,
  Clock,
  Delete as DeleteIcon,
  DocumentCopy,
  EditPen,
  Search,
  SwitchButton,
  User,
} from '@element-plus/icons-vue'
import {
  createConversation,
  deleteConversation,
  getDailyAiQuota,
  getConversations,
  getMessageReceipt,
  getMessages,
  sendMessageStream,
  updateMessageFeedback,
} from '@/api/chat'
import { submitContactMessage } from '@/api/contact'
import { createKnowledgeSubmission, getMyKnowledgeSubmissions } from '@/api/knowledgeSubmission'
import { getSchools } from '@/api/school'
import { getModelOptions } from '@/api/model'
import { useAuthStore } from '@/stores/auth'
import WorkspaceIcon from '@/components/WorkspaceIcon.vue'
import NavigationIcon from '@/components/NavigationIcon.vue'
import SidebarToggleIcon from '@/components/SidebarToggleIcon.vue'
import MenuMorphIcon from '@/components/MenuMorphIcon.vue'
import { createBottomNavigationDrag, primaryNavigation } from '@/utils/workspaceNavigation.js'
import { calendarScheduleFollowUp, previousScheduleQuery, readPrivateScheduleQuery, scopeScheduleHistory, clearDeniedScheduleResults, deniedScheduleIntent, scheduleFocusOrigin } from '@/utils/scheduleChat.js'
import { validPendingSchedule } from '@/utils/scheduleIntent.js'
import { refineScheduleQuery } from '@/utils/scheduleRefinement.js'
import { queryOwnTimetable, askOwnTimetableStream } from '@/api/unifiedTimetable'
import { readNaturalSchedule, naturalScheduleNotice, planScheduleFacts } from '@/utils/naturalSchedule'
import { chinaDate } from '@/utils/timetable'
import CampMark from '@/components/CampMark.vue'
import ProDialog from '@/components/ProDialog.vue'
import ChatDraftRecovery from '@/components/ChatDraftRecovery.vue'
import AssistantAvatar from '@/components/AssistantAvatar.vue'
import ChatAttachmentPreview from '@/components/ChatAttachmentPreview.vue'
import ChatStart from '@/components/ChatStart.vue'
import HoldToTalk from '@/components/HoldToTalk.vue'
import ScheduleAnswerCard from '@/components/ScheduleAnswerCard.vue'
import { isCetResultGuidance, resolveAcademicIntent } from '@/utils/academicRecords'
import { appendChatAttachment, chatInputLimit, composerHeight, scrollBehavior, shouldSendOnEnter, followAfterScroll } from '@/utils/chatPresentation.js'
import { chatDraftRecovery, chatDraftRecoveryState } from '@/utils/chatDraftRecovery.js'
import { createWorkspaceDrafts } from '@/utils/workspaceDrafts.js'
import { chatReplyCheckpoint } from '@/utils/chatReplyCheckpoint.js'
import { createChatRun } from '@/utils/chatRun.js'
import { createLatestRequest } from '@/utils/latestRequest.js'
import { retireRoutePage, activateRoutePage } from '@/utils/routeMotion.js'
import MotionSelection from '@/components/MotionSelection.vue'
import ClassReminderHost from '@/components/ClassReminderHost.vue'
import StudentAbsenceReminderHost from '@/components/StudentAbsenceReminderHost.vue'
import { isAdministrator } from '@/utils/adminAccess.js'
import AnswerSources from '@/components/AnswerSources.vue'
import ChatAnswerText from '@/components/ChatAnswerText.vue'
import SourceOnlyAnswer from '@/components/SourceOnlyAnswer.vue'
import { quotaPresentation } from '@/utils/quotaPresentation.js'
import { resolveChatAction } from '@/utils/chatActions'
import { containsAcademicCredential, containsCheckInCredential, resolveChatTeachingCommand } from '@/utils/chatTeachingCommands'
import { checkInLessonId, studentAttendanceUrl } from '@/utils/checkInLink'
import { attendanceReviewQuestion, leaveApplicationQuestion, previousAttendanceQuestion } from '@/utils/attendanceQuestion'
import { attendanceReadRequest, classCheckInHandoff, isPublicAttendanceFallback, isPersonalScheduleHandoff, isDirectScheduleHandoff, routesNightRollCall } from '@/utils/attendanceReadRequest'
import { askAttendance } from '@/api/attendanceAnswer'
import { nightRollCallHousingGuide, nightRollCallUrl } from '@/utils/nightRollCallLink'
import { teachingClock, teachingDate } from '@/utils/teaching'
import { safeExternalUrl } from '@/utils/answerSource'
import { themeMode, resolvedTheme, setThemeMode } from '@/utils/themeMode'
import StudentLeaveAssistant from '@/components/StudentLeaveAssistant.vue'
import AttendanceReviewActions from '@/components/AttendanceReviewActions.vue'
import AttendanceIdentityHint from '@/components/AttendanceIdentityHint.vue'
import AttendanceAnswerEvidence from '@/components/AttendanceAnswerEvidence.vue'
import PersonalAttendanceAnswer from '@/components/PersonalAttendanceAnswer.vue'
import { materialRouteText, privateMaterialReason, resolveMaterialIntake } from '@/utils/materialIntake'
import {previousAttendanceClarification,resolveAttendanceContinuation} from '@/utils/attendanceActionIntent'
import { resolveTeachingWorkflow,previousTeachingWorkflow,TEACHING_WORKFLOWS } from '@/utils/teachingWorkflows'
const ChatActionPanel=defineAsyncComponent({loader:()=>import('@/components/ChatActionPanel.vue'),timeout:12000,errorComponent:{render:()=>h('p',{role:'alert'},'操作面板加载失败，请刷新重试。')}})
const MaterialIntakePanel=defineAsyncComponent({loader:()=>import('@/components/MaterialIntakePanel.vue'),timeout:12000,errorComponent:{render:()=>h('p',{role:'alert'},'资料整理面板加载失败，请刷新重试。')}})
const ChatWorkflowCard=defineAsyncComponent({loader:()=>import('@/components/ChatWorkflowCard.vue'),timeout:12000,errorComponent:{render:()=>h('p',{role:'alert'},'业务入口未加载，没有发给模型或执行修改。请刷新后重试。')}})
const ChatTeachingCommandCard=defineAsyncComponent({loader:()=>import('@/components/ChatTeachingCommandCard.vue'),timeout:12000,errorComponent:{render:()=>h('p',{role:'alert'},'操作没加载出来，刷新后可以再问一次。')}})
const OwnAcademicCard=defineAsyncComponent({loader:()=>import('@/components/OwnAcademicCard.vue'),timeout:12000,errorComponent:{render:()=>h('p',{role:'alert'},'本人学业工具未加载，没有将问题或资料发送模型。请刷新重试。')}})
import '@/styles/chat-tools.css'
import '@/styles/workspace-shell.css'
import '@/styles/chat-assistant.css'
import '@/styles/workspace-calm.css'
import '@/styles/workspace-navigation.css'
import '@/styles/apple-workspace.css'
import '@/styles/workspace-refinement.css'
import '@/styles/chat-refinement.css'
import '@/styles/workspace-composition.css'
import '@/styles/workspace-color.css'
import '@/styles/chat-viewport.css'
import '@/styles/workspace-motion.css'
import { isIOSDevice, observeVisualViewport } from '@/utils/visualViewport'
import { COMPOSER_VIEWPORT_WAIT_MS, createComposerDockMotion } from '@/utils/composerDockMotion'
import { installMobileDrawerSwipe } from '@/utils/mobileDrawerSwipe'

const router = useRouter()
let disposeWorkspaceMotion = () => {}
onMounted(() => { disposeWorkspaceMotion = installWorkspaceMotion(document) })
onBeforeUnmount(() => disposeWorkspaceMotion())
const route = useRoute()
const expandedWorkspace = ref(false)
// Keep the same sidebar state while switching between chat and workspaces.
const chatSidebarCollapsed = expandedWorkspace
const chatTools = ref()
const chatAttachment = ref()
const workspaceViewport = ref()
const composerDock = ref()
const compactChat = computed(() => mobileLayout.value && voiceMode.value)
const attachmentDrag = ref(false)
let chatViewportObserver
let lastViewportBox
let composerRestTimer = null
let keyboardOpeningTimer = null
let viewportScrollTimer = null
let viewportUserScrolled = false
const composerMotion = createComposerDockMotion({
  win: window,
  element: () => composerDock.value,
  companion: () => {
    const element = messageScroller.value
    if (!element) return null
    const title = workspaceScene.value?.querySelector('.chat-start-title')
    if (title) return { element, anchor: title, share: .5 }
    return messages.value.length && stickToBottom.value && (viewportScrollTimer === null || !viewportUserScrolled)
      ? { element, anchor: element, share: 1 } : null
  },
  viewport: () => lastViewportBox,
  active: () => mobileLayout.value && isChatRoute.value && !voiceMode.value,
  previewKeyboardReturn: isIOSDevice(window.navigator),
  returning: (open) => workspaceViewport.value?.toggleAttribute('data-composer-returning', open),
})
function clearKeyboardOpening() {
  window.clearTimeout(keyboardOpeningTimer)
  keyboardOpeningTimer = null
  workspaceViewport.value?.removeAttribute('data-chat-keyboard-opening')
}

function noteKeyboardOpening() {
  const surface = workspaceViewport.value
  if (!surface || !mobileLayout.value || !isChatRoute.value || voiceMode.value
    || lastViewportBox?.keyboardOpen || keyboardOpeningTimer !== null) return
  surface.setAttribute('data-chat-keyboard-opening', '')
  keyboardOpeningTimer = window.setTimeout(() => {
    clearKeyboardOpening()
    if (lastViewportBox && !lastViewportBox.keyboardOpen) updateChatViewport(lastViewportBox)
  }, COMPOSER_VIEWPORT_WAIT_MS)
}

function updateChatViewport(box) {
  const previous = lastViewportBox
  const recoveringKeyboard = previous?.keyboardOpen || composerRestTimer !== null
  window.clearTimeout(composerRestTimer)
  composerRestTimer = null
  lastViewportBox = box
  const surface = workspaceViewport.value
  if (!surface) return
  if (!mobileLayout.value || !isChatRoute.value) {
    clearKeyboardOpening()
    composerMotion.reset()
    surface.removeAttribute('data-chat-keyboard-open')
    surface.removeAttribute('data-chat-keyboard-restoring')
    window.clearTimeout(viewportScrollTimer)
    viewportScrollTimer = null
    return
  }
  const height = `${box.height}px`
  const top = `${box.top}px`
  const open = box.keyboardOpen && !voiceMode.value
  const heightChanged = surface.style.getPropertyValue('--chat-viewport-height') !== height
  const topChanged = surface.style.getPropertyValue('--chat-viewport-top') !== top
  const keyboardChanged = surface.hasAttribute('data-chat-keyboard-open') !== open
  const visible = heightChanged || topChanged || keyboardChanged ? composerMotion.measure(previous, box) : null
  const restHeight = surface.style.getPropertyValue('--chat-rest-height')
  const updateRest = !box.keyboardOpen && keyboardOpeningTimer === null && restHeight !== height
  const deferRest = updateRest && recoveringKeyboard && box.height < Number.parseFloat(restHeight)
  surface.toggleAttribute('data-chat-keyboard-restoring', deferRest)
  if (updateRest) {
    if (deferRest) {
      // An intermediate keyboard frame can already be tall enough to clear keyboardOpen.
      composerRestTimer = window.setTimeout(() => {
        composerRestTimer = null
        if (lastViewportBox === box && keyboardOpeningTimer === null) {
          composerMotion.reflow(box, () => {
            surface.style.setProperty('--chat-rest-height', height)
            alignMessagesForViewport()
          })
        }
        surface.removeAttribute('data-chat-keyboard-restoring')
      }, 100)
    } else {
      surface.style.setProperty('--chat-rest-height', height)
    }
  }
  if (heightChanged) surface.style.setProperty('--chat-viewport-height', height)
  if (topChanged) surface.style.setProperty('--chat-viewport-top', top)
  if (keyboardChanged) surface.toggleAttribute('data-chat-keyboard-open', open)
  if (box.keyboardOpen || voiceMode.value) clearKeyboardOpening()
  if ((heightChanged || keyboardChanged) && messages.value.length) {
    deferViewportScroll()
    if (heightChanged && (recoveringKeyboard || box.keyboardOpen)) alignMessagesForViewport()
  }
  if (visible !== null) composerMotion.move(visible, previous, box)
}
function deferViewportScroll() {
  // Keep the dock on the visual viewport without measuring and scrolling the transcript on each frame.
  if (viewportScrollTimer === null) viewportUserScrolled = false
  else window.clearTimeout(viewportScrollTimer)
  if (streamScrollFrame !== null) {
    window.cancelAnimationFrame(streamScrollFrame)
    streamScrollFrame = null
  }
  viewportScrollTimer = window.setTimeout(() => {
    viewportScrollTimer = null
    if (!viewportUserScrolled && isChatRoute.value) scheduleStreamScroll()
  }, 115)
}
function noteMessageScrollIntent() {
  if (viewportScrollTimer !== null) viewportUserScrolled = true
  composerMotion.stopCompanion()
}
function toggleChatSidebar() {
  if (mobileLayout.value) mobileSidebarOpen.value = !mobileSidebarOpen.value
  else chatSidebarCollapsed.value = !chatSidebarCollapsed.value
}
function closeChatTools() { if (chatTools.value) chatTools.value.open = false }
function dismissChatTools(event) { if (chatTools.value?.open && !chatTools.value.contains(event.target)) closeChatTools() }
function handleAttachmentDrag(event) {
  if (!Array.from(event.dataTransfer?.types || []).includes('Files')) return
  event.preventDefault()
  const available = Boolean(chatAttachment.value?.canAcceptDrop())
  event.dataTransfer.dropEffect = available ? 'copy' : 'none'
  attachmentDrag.value = available
}
function leaveAttachmentDrag(event) {
  if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) {
    attachmentDrag.value = false
  }
}
function dropChatAttachment(event) {
  attachmentDrag.value = false
  const files = event.dataTransfer?.files
  if (!files?.length) return
  event.preventDefault()
  if (files.length !== 1) return ElMessage.info('请每次拖入一个文件')
  if (!chatAttachment.value?.dropFile(files[0])) {
    return ElMessage.info('请先完成当前操作或关闭已打开的文件预览')
  }
  closeChatTools()
}
function addChatAttachment(payload) {
  if (activeChatAction.value || sending.value || loadingMessages.value || switchingWorkspace.value) { answerNotice.value='请先完成或取消当前操作；文件预览保留，没有发送。'; return }
  const privacy=privateMaterialReason(payload.text)
  if(privacy){answerNotice.value=privacy;return}
  if (payload.purpose === 'knowledge') {
    const combined=draft.value.trim()?`${draft.value}\n\n${payload.text}`:payload.text
    if(combined.length>50000){answerNotice.value='草稿和文件合计超过5万字符，请删减后重试；两份内容均保留，没有截断或提交。';return}
    if(openMaterialIntake({mode:payload.purpose,text:combined,fileName:payload.name},`整理文件：${payload.name}`))chatAttachment.value?.reset()
    return
  }
  try {
    draft.value = appendChatAttachment(draft.value, payload.name, payload.text, chatInputLimit(selectedModelKey.value))
    chatAttachment.value?.reset()
    nextTick(() => { resizeComposer(); composerInput.value?.focus({ preventScroll: true }) })
  } catch (error) { ElMessage.warning(error.message) }
}
function openMaterialIntake(seed, content) {
  if (!scheduleScope.value || activeChatAction.value || sending.value || loadingMessages.value || switchingWorkspace.value) return false
  const id=`local-intake-${crypto.randomUUID()}`
  messages.value.push({id:`${id}-request`,role:'user',content,sources:[],webSources:[],localAction:true,localMaterial:true,actionScope:scheduleScope.value})
  messages.value.push({id,role:'assistant',content:'本步只整理文字草稿，再核对用途和内容；没有调用模型或公开发布。原件保存状态以附件回执为准。',action:{kind:'MATERIAL_INTAKE',seed},actionScope:scheduleScope.value,sources:[],webSources:[],localAction:true,localMaterial:true})
  activeChatAction.value=id; draft.value=''; answerNotice.value='资料整理 · 仅人工确认后提交；商家与校园资料分开处理。'
  workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
  void nextTick(()=>{resizeComposer();if(stickToBottom.value)void scrollToBottom('smooth')})
  return true
}
function editAndRetry(message) {
  if (sending.value || loadingMessages.value || switchingWorkspace.value) return
  const question = questionForAnswer(message.id)
  if (!question) return
  if (draft.value.trim() && draft.value !== question) { ElMessage.info('输入框已有草稿，请先发送或保存它，再重试这条问题'); return }
  draft.value = question
  scheduleRetry.value = message.localSchedule && message.scheduleQuery?.resolved
    ? { ...message.scheduleQuery, question } : null
  answerNotice.value = '问题已放回输入框，改好后再点发送。'
  nextTick(() => { resizeComposer(); composerInput.value?.focus({ preventScroll: true }) })
}
const workspaceContent = ref()
const chatReminderTarget = ref()
const workspaceReminderTarget = ref()
let mobileTabTransition = null
let mobileTabIntent = 0
function resetWorkspaceScroll(){ workspaceContent.value?.scrollTo({top:0,left:0,behavior:'instant'}) }
function workspaceReady(element){element.dispatchEvent(new CustomEvent('campthink-workspace-ready'))}
function cancelWorkspaceFocus(element){element.dispatchEvent(new CustomEvent('campthink-workspace-cancelled'))}
const isChatRoute = computed(() => route.name === 'chat' || !route.name)
const classReminderTarget = computed(() => isChatRoute.value ? chatReminderTarget.value : workspaceReminderTarget.value)
const classReminderPaused = computed(() => logoutConfirmVisible.value || membershipVisible.value || membershipPresent.value
  || (mobileLayout.value && (mobileSidebarOpen.value || sidebarBlocking.value)))
const attendanceChildRoute = computed(() => ['zhongde-admin', 'night-roll-call'].includes(route.name))
const contentTitle = computed(() => ({campus:'校园资料',projects:'我的项目',reviews:'协作审阅',account:'账号与设置',admin:'管理后台',instruments:'仪器资料',study:'实验与作业',timetable:'我的课表',teaching:'考勤','night-roll-call':'考勤','zhongde-admin':'考勤管理',feedback:'问题反馈',pro:'Campthink Pro'})[route.name] || '工作区')
watch(() => route.name, async () => {
  const leavingDrawer = mobileLayout.value && mobileSidebarOpen.value
  drawerSwipe?.cancel()
  closeChatTools()
  chatAttachment.value?.reset()
  const transition = ++routeReadSequence
  if (!isChatRoute.value) {
    cancelAnswer()
    cancelInterruptedReplyCheck()
    if (historyRequests.cancel()) historyNeedsReload.value = true
  }
  mobileSidebarOpen.value = false
  profileMenuOpen.value = false
  await nextTick()
  if (disposed || transition !== routeReadSequence) return
  if (mobileLayout.value && !mobileTabTransition) animateContentChange(isChatRoute.value ? workspaceScene.value : workspaceContent.value, window, {
    axis: 'x', distance: 6, opacity: .96, duration: 340, delay: leavingDrawer ? 40 : 0,
  })
  if (isChatRoute.value) {
    resizeComposer()
    await Promise.all([
      loadConversationList(),
      historyNeedsReload.value && activeConversationId.value ? historyRequests.run(activeConversationId.value) : undefined,
    ])
  }
})
const authStore = useAuthStore()
const draft = ref('')
const showHomeExample = ref(true)
const conversations = ref([])
const historyQuery = ref('')
const historySearchInput = ref()
const historyShortcut = /Mac|iPhone|iPad|iPod/i.test(navigator.userAgentData?.platform || navigator.platform) ? '⌘ K' : 'Ctrl K'
const messages = ref([])
const activeChatAction=ref(null),chatActionBusy=ref(false),actionFollowupBusy=ref(false)
const chatActionPanels=new Map()
let actionFollowupSequence=0
const attendanceViews=ref([])
const attendanceReviewStates=reactive({})
const attendanceReviewLocked=computed(()=>Object.values(attendanceReviewStates).some(Boolean))
function attendanceReviewed(message,result){const label=result?.kind==='LEAVE_CANCEL'?'销假':'请假';const student=result?.student||'该学生';message.attendanceMode='facts';message.content=result?.status==='APPROVED'?`${student}的${label}已批准，考勤已同步。`:result?.status==='REJECTED'?`已驳回${student}的${label}。`:(result?.notice||`${label}状态已更新。`);message.attendanceContext=null;if(message.attendanceFacts)message.attendanceFacts={...message.attendanceFacts,stale:true}}
function attendanceReviewDenied(){for(const message of messages.value)if(message.localAttendance){message.attendanceFacts=null;message.attendanceContext=null;message.content='考勤权限已变化，请重新查询。'}}
function pendingChatAction(){if(attendanceReviewLocked.value){answerNotice.value='请先提交或取消当前的请假/审批操作。';return true}if(!activeChatAction.value)return false;answerNotice.value='当前操作还未结束：可以继续补字段或输入“预览”；切换任务或页面前请确认或取消，不会自动保存。';return true}
function bindChatActionPanel(id,panel){if(panel)chatActionPanels.set(id,panel);else chatActionPanels.delete(id)}
function finishChatAction(message,result){if(message.id!==activeChatAction.value)return;message.content=typeof result==='string'?result:result.message;message.savedAction=result?.saved===true;message.actionClosed=true;activeChatAction.value=null;chatActionBusy.value=false;answerNotice.value=message.savedAction?result?.verified===false?'已收到提交回执，最新记录仍需重新读取核对；不要重复提交。':'已保存，结果已核对。':'本次操作已收起，具体状态见上方结果。'}
function actionState(message,state){if(message.id===activeChatAction.value){message.actionReady=true;chatActionBusy.value=state.busy}}
async function submitActionFollowup(content){
  const id=activeChatAction.value,owner=scheduleScope.value,message=messages.value.find(m=>m.id===id),panel=chatActionPanels.get(id)
  if(!message||message.actionScope!==owner||!panel?.handleFollowup){answerNotice.value='操作面板或归属尚未就绪，请稍后重试；输入保留，没有发给模型。';return}
  if(actionFollowupBusy.value||chatActionBusy.value){answerNotice.value='当前操作正在读取或保存，补充暂未处理；输入保留。';return}
  if((message.actionFollowups?.length||0)>=20){answerNotice.value='本次补充已达20条，请先在原面板预览确认或取消；输入未发送模型。';return}
  const sequence=++actionFollowupSequence;actionFollowupBusy.value=true
  try{
    const result=await panel.handleFollowup(content,owner)
    if(disposed||sequence!==actionFollowupSequence||owner!==scheduleScope.value||activeChatAction.value!==id&&!result?.closed)return
    answerNotice.value=result?.message||'补充未应用，请核对原面板；没有保存。'
    if(result?.accepted&&(activeChatAction.value===id||result.closed&&message.actionClosed)){
      message.actionFollowups||=[];message.actionFollowups.push({content,notice:result.message})
      if(draft.value.trim()===content)draft.value=''
      workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
      await nextTick();resizeComposer()
    }
  }catch{if(sequence===actionFollowupSequence&&owner===scheduleScope.value)answerNotice.value='补充处理未完成，请核对原面板；输入保留，没有自动保存或发给模型。'}
  finally{if(sequence===actionFollowupSequence)actionFollowupBusy.value=false}
}
async function actionPrompt(text) {
  if (!['查课表','查考勤','我要请假'].includes(text) || pendingChatAction() || sending.value || loadingMessages.value || switchingWorkspace.value) return
  if (draft.value.trim()) { answerNotice.value='输入框还有草稿，先发送或收好再打开常用操作。'; return }
  closeChatTools()
  if (text === '查课表') { await navigatePrimary('/timetable'); return }
  if (text === '查考勤') { await navigatePrimary(attendanceWorkspaceRoute.value); return }
  if (!scheduleScope.value) { answerNotice.value='请先登录，再申请请假。'; return }
  await openLeaveForm(leaveApplicationQuestion('我要请假', {today:chinaDate()}))
}
onBeforeRouteUpdate((to,from)=>{if(to.path!==from.path&&authStore.user&&pendingChatAction())return false})
const activeConversationId = ref(null)
const loadingConversations = ref(false)
const loadingMessages = ref(false)
const conversationListError = ref('')
const historyError = ref('')
let disposed = false, routeReadSequence = 0
const historyNeedsReload = ref(false)
const conversationListRequests = createLatestRequest({
  load:getConversations,
  onStart:() => { loadingConversations.value=true; conversationListError.value='' },
  onSuccess:result => { conversations.value=result },
  onError:error => { if (!isCancel(error)) conversationListError.value=resolveErrorMessage(error, '对话列表暂时无法读取，请重试') },
  onFinish:() => { loadingConversations.value=false },
})
const historyRequests = createLatestRequest({
  load:getMessages,
  onStart:() => { loadingMessages.value=true; historyError.value=''; historyNeedsReload.value=false },
  onSuccess:(result, request) => {
    messages.value=scopeScheduleHistory(result, scheduleScope.value, chinaDate())
    void nextTick(() => {
      if (!request.isCurrent() || !isChatRoute.value) return
      const element=messageScroller.value
      element?.scrollTo({top:element.scrollHeight,behavior:'auto'})
      stickToBottom.value=true
      showJumpToLatest.value=false
      resizeComposer()
    })
  },
  onError:error => {
    if (isCancel(error)) return
    historyError.value=error.response?.status===404
      ? '这段对话不存在，或你已无权访问'
      : resolveErrorMessage(error, '历史消息暂时无法读取，请重试')
  },
  onFinish:() => { loadingMessages.value=false },
})
const sending = ref(false)
const answerNotice = ref('')
const chatRuns = createChatRun()
const pendingPublicReplies = new Map()
const interruptedReply = ref(null)
const checkingInterruptedReply = ref(false)
const checkReplyButton = ref(null)
let interruptedReplyRead
const messageScroller = ref()
function focusAfterClassReminder() {
  if (classReminderPaused.value) return
  const content = isChatRoute.value ? messageScroller.value : workspaceContent.value
  content?.focus({ preventScroll: true })
}
const composerInput = ref()
const composerComposing = ref(false)
const iosComposer = isIOSDevice(window.navigator)
function focusComposerOnPress(event) {
  const input = event.currentTarget
  if (!iosComposer || !mobileLayout.value || event.button !== 0 || input === document.activeElement) return
  // Focus inside the original gesture, before WebKit's automatic scroll.
  input.focus({ preventScroll: true })
  // Keep native caret placement for an existing draft.
  if (input === document.activeElement && !input.value) event.preventDefault()
}
function keepComposerFocusOnPress(event) {
  // Keep the dock still between a touch's compatibility mousedown and click.
  if (mobileLayout.value && event.button === 0 && document.activeElement === composerInput.value) event.preventDefault()
}
function handleComposerFocus() {
  noteKeyboardOpening()
  stopContentMotion(workspaceScene.value)
  if (mobileLayout.value && messages.value.length) deferViewportScroll()
  composerMotion.focus()
}
function handleFocusedComposerPress(event) {
  // The system Back action can dismiss the keyboard without firing blur.
  if (event.pointerType === 'touch' && event.currentTarget === document.activeElement
    && !lastViewportBox?.keyboardOpen && keyboardOpeningTimer === null) handleComposerFocus()
}
function handleComposerBlur(event) {
  clearKeyboardOpening()
  composerMotion.blur(event)
}
const voiceMode = ref(false)
function focusKeyboard(){nextTick(()=>composerInput.value?.focus({preventScroll:true}))}
function changeVoiceMode(value){
  voiceMode.value=value
  if(value){composerMotion.reset();closeChatTools();composerInput.value?.blur();if(lastViewportBox)updateChatViewport(lastViewportBox);chatViewportObserver?.refresh()}
}
function voiceQuestion(text) {
  if (sending.value || switchingWorkspace.value || loadingMessages.value || !isChatRoute.value) return
  if (draft.value.trim()) { answerNotice.value='输入框已有草稿，语音没有覆盖或发送。请先处理原草稿再按住说话。'; return }
  draft.value=text
  void submitPrompt()
}
const stickToBottom = ref(true)
const showJumpToLatest = ref(false)
const submittingContribution = ref(false)
const myKnowledgeSubmissions = ref([])
const currentSchoolName = ref('本校')
const contributionForm = reactive({
  messageId: null,
  question: '',
  content: '',
  sourceUrl: '',
})
const contactVisible = ref(false)
const contactLoading = ref(false)
const mobileSidebarOpen = ref(false), sidebarBlocking = ref(false)
const sidebarDragging = ref(false)
let drawerSwipe
const mobileLayout = ref(window.matchMedia('(max-width: 760px)').matches)
const mobilePrimarySection = computed(() => isChatRoute.value ? 'chat' : attendanceChildRoute.value ? 'teaching' : route.name)
const mobilePrimaryVisible = computed(() => mobileLayout.value && primaryNavigation.some(item => item.name === mobilePrimarySection.value))
const sidebarElement = ref()
const accountTrigger = ref()
const accountPanel = ref()
const menuTrigger = ref()
const mobileMedia = window.matchMedia('(max-width: 760px)')
function updateMobileLayout(event) {
  mobileLayout.value = event.matches
  if (!event.matches) {
    drawerSwipe?.cancel()
    mobileSidebarOpen.value = false
    sidebarBlocking.value = false
    workspaceViewport.value?.style.removeProperty('--drawer-drag-progress')
  }
  nextTick(resizeComposer)
}
function finishSidebarClose() {
  if (mobileSidebarOpen.value || sidebarDragging.value) return
  sidebarBlocking.value = false
  workspaceViewport.value?.style.removeProperty('--drawer-drag-progress')
  if (!mobileLayout.value || logoutConfirmVisible.value || membershipVisible.value || membershipPresent.value) return
  nextTick(() => { if (sidebarElement.value?.contains(document.activeElement) || document.activeElement === document.body) menuTrigger.value?.focus({ preventScroll: true }) })
}
watch(mobileSidebarOpen, async (open) => {
  if (open) sidebarBlocking.value = true
  else closeProfileMenu()
  if (!mobileLayout.value) return
  await nextTick()
  if (open !== mobileSidebarOpen.value) return
  if (open) sidebarElement.value?.focus({ preventScroll: true })
  else if (!sidebarBlocking.value && (sidebarElement.value?.contains(document.activeElement) || document.activeElement === document.body))
    menuTrigger.value?.focus({ preventScroll: true })
})
const pendingDeleteConversation = ref(null)
const deletingConversationId = ref(null)
const deleteDialog = ref()
let deleteTrigger
watch(pendingDeleteConversation, async conversation => {
  await nextTick()
  if (pendingDeleteConversation.value !== conversation) return
  if (conversation) deleteDialog.value?.querySelector('button')?.focus({ preventScroll: true })
  else {
    const target = deleteTrigger?.isConnected ? deleteTrigger : sidebarElement.value
    deleteTrigger = undefined
    target?.focus({ preventScroll: true })
  }
})
const feedbackSavingIds = ref([])
const feedbackDrafts = reactive({})
const modelOptions = ref([])
const dailyQuota = ref(null)
const quotaDisplay = computed(() => quotaPresentation(dailyQuota.value))
function savePreferredModel(model) {
  try { localStorage.setItem('preferredModel', model) } catch { /* Preference is optional. */ }
}
const selectedModelKey = ref('standard')
const scheduleRetry = ref(null)
const scheduleScope = computed(() => authStore.user
  ? `${authStore.user.id}:${authStore.user.schoolId}:${userSessionGeneration.value}:${selectedModelKey.value}:${activeConversationId.value ?? 'new'}:${isChatRoute.value}` : '')
watch(scheduleScope, () => { scheduleRetry.value = null;actionFollowupSequence++;actionFollowupBusy.value=false;chatActionPanels.clear();for(const message of messages.value)if(message.actionClarification){message.actionClarification=null;message.content='上次考勤澄清已因页面、账号或模式变化结束；请重新说明操作，没有继承旧目标或自动保存。'}if(activeChatAction.value){const message=messages.value.find(m=>m.id===activeChatAction.value);if(message){message.actionClosed=true;message.content='操作归属已变化，旧草稿已收起。未自动重发；如之前提交过请求，请在原业务页核对结果。'}activeChatAction.value=null;chatActionBusy.value=false} }, { flush: 'sync' })
watch(scheduleScope, () => { for(const message of messages.value)if(message.localMaterial&&message.actionScope!==scheduleScope.value){message.action=null;message.actionClosed=true;message.actionFollowups=[];message.content='之前的资料整理已因账号、页面或对话变化清除；不会在新归属显示旧资料或重发。'} }, { flush:'sync' })
watch(scheduleScope, () => {
  for (const message of messages.value) {
    if (!message.localAttendance || message.attendanceOwner === scheduleScope.value) continue
    message.leaveQuery = null
    message.chatTeaching = null
    message.checkInLessonId = null
    message.checkInPersonalContext = null
    message.attendanceFacts = null
    message.attendanceContext = null
    message.content = '考勤查询已因账号、页面或对话变化清除，请重新查询。'
    message.streaming = false
  }
  for(const message of messages.value)if(message.localSchedule && (message.scheduleQuery?.scope || message.scheduleOwner)!==scheduleScope.value){
    message.scheduleResult=null
    message.scheduleQuery=null
    message.content='上次本人课表查询已因账号、页面或对话变化清除；请重新查询。'
  }
  for (const message of messages.value) if (message.academicScope && message.academicScope !== scheduleScope.value) {
    message.academic = null
    message.content = '本人学业查询已收起，请重新查询。'
  }
}, { flush:'sync' })
onBeforeUnmount(()=>{actionFollowupSequence++;chatActionPanels.clear()})
const draftOwnerScope = computed(() => `${authStore.user?.id}:${authStore.user?.schoolId}:${userSessionGeneration.value}`)
watch(draftOwnerScope, async owner => {
  // Pause the post-flush checkpoint before changing any input or slot. It must
  // never copy the previous account's composer into the next account's recovery.
  draftsReady.value = false
  draft.value = ''
  workspaceDrafts.reset()
  pendingPublicReplies.clear()
  cancelInterruptedReplyCheck()
  interruptedReply.value = null
  pendingDrafts.value = []
  draftRecoveryNotice.value = ''
  chatAttachment.value?.reset()
  activeChatAction.value=null;chatActionBusy.value=false
  chatRuns.cancel()
  historyRequests.cancel()
  messages.value = []
  activeConversationId.value = null
  sending.value = false
  answerNotice.value = ''
  await nextTick()
  // The auth store binds recovery after its server-confirmed user assignment.
  // Never restore text automatically, and ignore a superseded/anonymous owner.
  if (disposed || owner !== draftOwnerScope.value || !authStore.user) return
  offerRecoveredDrafts()
  draftsReady.value = true
  resizeComposer()
}, { flush: 'sync' })
const membershipVisible = ref(false)
const membershipPresent = ref(false)
watch(() => route.query.pro, async (requested) => {
  if (requested !== '1') return
  await nextTick()
  membershipVisible.value = true
  const query = { ...route.query }
  delete query.pro
  await router.replace({ path: route.path, query, hash: route.hash })
}, { immediate: true })
const workspaceScene = ref()
const switchingWorkspace = ref(false)
const pendingWorkspaceKey = ref(null)
const workspaceDrafts = createWorkspaceDrafts()
const pendingDrafts = ref([])
const draftRecoveryNotice = ref('')
const draftsReady = ref(false)
function offerRecoveredDrafts() {
  const saved = chatDraftRecovery.snapshot()
  const owner = authStore.user ? `${authStore.user.id}:${authStore.user.schoolId}` : null
  pendingDrafts.value = saved?.owner === owner ? saved.entries : []
  // Offer only this verified owner's slots, without placing any text in input.
  if (saved?.owner === owner && saved.active) pendingDrafts.value.sort((a, b) =>
    Number(b.model === saved.active.model && b.conversationId === saved.active.conversationId)
    - Number(a.model === saved.active.model && a.conversationId === saved.active.conversationId))
}
const recoverableDraft = text => containsAcademicCredential(text) || containsCheckInCredential(text) ? '' : text
function checkpointDrafts() {
  if (!draftsReady.value || disposed || !authStore.user || pendingDrafts.value.length) return
  workspaceDrafts.save(selectedModelKey.value, activeConversationId.value, recoverableDraft(draft.value))
  chatDraftRecovery.save(workspaceDrafts.entries(), {model:selectedModelKey.value, conversationId:activeConversationId.value})
}
watch([draft, selectedModelKey, activeConversationId], checkpointDrafts, {flush:'post'})
function toggleDraftRecovery(enabled) {
  workspaceDrafts.save(selectedModelKey.value, activeConversationId.value, recoverableDraft(draft.value))
  const saved = chatDraftRecovery.setEnabled(enabled, workspaceDrafts.entries(), {model:selectedModelKey.value, conversationId:activeConversationId.value})
  draftRecoveryNotice.value = saved ? (enabled ? '已开启本标签页临时保存，不会自动发送' : '已关闭并清除暂存副本，当前输入仍保留') : ''
}
function discardRecoveredDrafts() {
  pendingDrafts.value = []
  toggleDraftRecovery(false)
}
async function restoreChatDraft(entry) {
  if (!entry || sending.value || switchingWorkspace.value || loadingMessages.value || deletingConversationId.value) return
  if (draft.value.trim()) { draftRecoveryNotice.value = '输入框已有文字，请先复制并清空输入框，或选择不恢复，避免覆盖'; return }
  const saved = chatDraftRecovery.snapshot()
  const target = saved?.entries.find(item => item.model === entry.model && item.conversationId === entry.conversationId)
  if (!target) {
    pendingDrafts.value = []
    draftRecoveryNotice.value = '暂存已过期或被清除，没有恢复任何内容'
    return
  }
  // Authentication has completed; the original conversation is still loaded
  // through its protected endpoint, never inferred from this local snapshot.
  historyRequests.cancel()
  for (const item of saved.entries) workspaceDrafts.save(item.model, item.conversationId, recoverableDraft(item.text))
  selectedModelKey.value = target.model
  activeConversationId.value = target.conversationId
  messages.value = []
  historyError.value = ''
  answerNotice.value = ''
  historyNeedsReload.value = false
  pendingDrafts.value = []
  draft.value = recoverableDraft(target.text)
  savePreferredModel(target.model)
  draftRecoveryNotice.value = modelOptions.value.some(model => model.key === target.model && model.available)
    ? '草稿已恢复，其他草稿仍按原模块和对话保留；核对后再发送'
    : '草稿已恢复；原模块暂时不可用，可以复制文字，或稍后重试'
  await nextTick()
  if (disposed || !isChatRoute.value || activeConversationId.value !== target.conversationId || selectedModelKey.value !== target.model) return
  resizeComposer()
  composerInput.value?.focus({ preventScroll: true })
  if (target.conversationId) await historyRequests.run(target.conversationId)
}
let workspaceTransitionId = 0
let workspaceAnimation
const profileMenuOpen = ref(false)
watch(profileMenuOpen, async open => {
  if (open) {
    closeChatTools()
    await nextTick()
    accountPanel.value?.querySelector('button')?.focus()
  }
})
function closeProfileMenu(returnFocus = false) {
  profileMenuOpen.value = false
  if (returnFocus) nextTick(() => accountTrigger.value?.focus())
}
function navigationCompleted(failure) {
  return !failure || isNavigationFailure(failure, NavigationFailureType.duplicated)
}
async function navigatePrimary(path) {
  if (disposed) return
  const openToday = path === '/timetable'
  const destination = openToday ? { path, query: { display: 'day', date: chinaDate() } } : path
  try {
    const failure = await router.push(destination)
    if (disposed) return
    if (navigationCompleted(failure)) {
      mobileSidebarOpen.value = false
      closeProfileMenu()
      if (openToday && route.name === 'timetable') resetWorkspaceScroll()
      return true
    }
  } catch {
    if (!disposed) ElMessage.error('页面暂时没能打开，请再试一次')
  }
}
function mobileTabSurface() {
  return workspaceViewport.value?.querySelector(isChatRoute.value ? '.chat-main' : '.workspace-pane')
}

async function fadeMobileTab(update, isCurrent) {
  const outgoing = mobileTabSurface()
  if (!outgoing?.animate) return update()
  let effect = outgoing.animate([{ opacity: 1 }, { opacity: .28 }], { duration: 135, easing: 'ease-in-out', fill: 'forwards' })
  const transition = { skipTransition: () => effect?.cancel() }
  mobileTabTransition = transition
  try {
    await effect.finished.catch(() => {})
    if (!isCurrent()) return
    await update()
    if (!isCurrent()) return
    effect.cancel()
    effect = mobileTabSurface()?.animate([{ opacity: .28 }, { opacity: 1 }], { duration: 225, easing: 'ease-in-out' })
    await effect?.finished.catch(() => {})
  } finally {
    effect?.cancel()
    if (mobileTabTransition === transition) mobileTabTransition = null
  }
}

async function selectMobileTab(item, event) {
  const intent = ++mobileTabIntent
  const keyboard = event?.detail === 0
  const isCurrent = () => !disposed && intent === mobileTabIntent
  const update = async () => {
    if (!isCurrent()) return
    if (await navigatePrimary(item.path)) {
      await nextTick()
      if (keyboard && isCurrent()) mobileTabSurface()?.focus({ preventScroll: true })
    }
  }
  mobileTabTransition?.skipTransition()
  if (item.name === mobilePrimarySection.value || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return update()
  try {
    await loadRouteLocation(router.resolve(item.path))
  } catch { return update() }
  if (!isCurrent()) return
  if (typeof document.startViewTransition !== 'function') return fadeMobileTab(update, isCurrent)
  const root = document.documentElement
  root.dataset.mobileTabTransition = ''
  let transition
  try {
    transition = document.startViewTransition(update)
  } catch {
    delete root.dataset.mobileTabTransition
    return fadeMobileTab(update, isCurrent)
  }
  mobileTabTransition = transition
  const cleanup = () => {
    if (mobileTabTransition !== transition) return
    mobileTabTransition = null
    delete root.dataset.mobileTabTransition
  }
  transition.ready.catch(() => {})
  transition.finished.then(cleanup, cleanup)
  return transition.updateCallbackDone.catch(() => {})
}
const mobileTabDrag = createBottomNavigationDrag(selectMobileTab, window)
async function navigateAccount(path) {
  if (disposed) return
  try {
    const failure = await router.push(path)
    if (disposed) return
    if (navigationCompleted(failure)) {
      closeProfileMenu()
      if (mobileLayout.value) mobileSidebarOpen.value = false
      await nextTick()
      if (mobileLayout.value && sidebarElement.value?.contains(document.activeElement)) menuTrigger.value?.focus({ preventScroll: true })
      else accountTrigger.value?.focus()
    }
  } catch { if (!disposed) ElMessage.error('页面暂时没能打开，请再试一次') }
}
const logoutConfirmVisible = ref(false)
const logoutBusy = ref(false)
const logoutError = ref('')
const logoutDialog = ref()
watch(logoutConfirmVisible, async open => {
  await nextTick()
  if (open) logoutDialog.value?.focus()
  else sidebarElement.value?.querySelector('.profile')?.focus()
})
watch(logoutBusy, async busy => {
  if (busy) { await nextTick(); logoutDialog.value?.focus() }
})
let streamScrollFrame = null
let messageSizeObserver
const contactForm = reactive({
  name: '',
  contact: '',
  subject: '',
  message: '',
})

const displayName = computed(() => authStore.user?.nickname || authStore.user?.username || '同学')
const isAdmin = computed(() => isAdministrator(authStore.user))
const filteredConversations = computed(() => {
  const query = historyQuery.value.trim().toLocaleLowerCase()
  if (!query) return conversations.value
  return conversations.value.filter((conversation) =>
    (conversation.title || '新对话').toLocaleLowerCase().includes(query),
  )
})

const workspaceDefinitions = [
  {
    key: 'standard',
    label: 'AI助手',
    provider: 'DeepSeek',
    subtitle: '查询校园资料、最新信息和日常问题',
    placeholder: '问课表、查考勤、办请假',
    waiting: '正在整理回答',
  },
  {
    key: 'kimi',
    label: '论文',
    provider: 'Kimi',
    subtitle: '阅读、梳理论文，完成提纲与长文本写作',
    placeholder: '粘贴论文内容，或描述选题、结构和写作要求',
    waiting: '正在梳理论文结构与证据',
    suggestions: [
      { title: '拆解论文', description: '提炼问题、方法与证据边界', icon: 'read', label: '粘贴论文开始', prompt: '请根据我提供的论文，整理研究问题、方法、数据、结论和局限。不要补造原文没有的信息。\n\n论文内容：\n' },
      { title: '搭建提纲', description: '从研究问题到清晰的章节结构', icon: 'outline', label: '填写选题信息', prompt: '请帮我搭建论文提纲。\n\n选题方向：\n研究问题：\n可用资料或数据：\n字数与格式要求：\n\n请指出还缺少哪些必要信息。' },
      { title: '梳理文献', description: '比较观点，找出值得追问的空白', icon: 'research', label: '整理阅读材料', prompt: '请根据以下文献材料，按主题、方法与结论整理比较框架，并标明证据出处。不要编造文献。\n\n研究主题：\n文献材料：\n' },
    ],
  },
  {
    key: 'glm',
    label: '代码',
    provider: 'GLM',
    subtitle: '生成、解释和调试代码，明确环境与验证方式',
    placeholder: '描述语言、运行环境、输入输出和报错信息',
    waiting: '正在分析代码与运行约束',
    suggestions: [
      { title: '排查报错', description: '先定位根因，再给最小修改', icon: 'debug', label: '填入错误现场', prompt: '请帮我定位报错根因，给出最小修改与验证步骤。\n\n语言及版本：\n预期行为：\n实际报错：\n相关代码：\n' },
      { title: '实现功能', description: '把输入输出和约束写清楚', icon: 'code', label: '描述功能需求', prompt: '请根据以下约束实现功能，并给出测试示例。\n\n语言及运行环境：\n功能需求：\n输入与预期输出：\n边界条件：\n' },
      { title: '读懂代码', description: '理清执行流程与关键边界', icon: 'explain', label: '粘贴代码分析', prompt: '请按执行顺序解释下面的代码，说明关键设计和边界情况。\n\n我的疑问：\n代码：\n' },
    ],
  },
]

const workspaceKeys = new Set(workspaceDefinitions.map((workspace) => workspace.key))
const activeWorkspace = computed(
  () => workspaceDefinitions.find((workspace) => workspace.key === selectedModelKey.value)
    || workspaceDefinitions[0],
)
const workspaceOptions = computed(() => workspaceDefinitions.map((workspace) => ({
  ...workspace,
  model: modelOptions.value.find((model) => model.key === workspace.key) || null,
})))
const attendanceWorkspaceRoute = computed(() => {
  if (isAdmin.value) return studentAttendanceUrl()
  const role = ['SECRETARY', 'COUNSELOR', 'TEACHER', 'STUDENT'].find(view => attendanceViews.value.includes(view))
  return role ? `/zhongde-attendance?view=${role}` : '/zhongde-attendance'
})
const composerPlaceholder = computed(() => {
  if (activeChatAction.value) return mobileLayout.value ? '补充或输入预览' : '补充当前操作，或输入「预览」'
  if (sending.value) return '正在生成回答…'
  if (mobileLayout.value) return selectedModelKey.value === 'standard' ? '问课表、考勤' : '继续当前对话'
  return selectedModelKey.value === 'standard' ? activeWorkspace.value.placeholder : '继续这段历史对话，或新建考勤问答'
})

function resolveErrorMessage(error, fallback) {
  if (error.code === 'ECONNABORTED') return '回答等待超时，请查看历史记录后重试'
  const response = error.response?.data
  const fieldError = response?.fieldErrors ? Object.values(response.fieldErrors)[0] : undefined
  return response?.message || fieldError || response?.error || fallback
}

function showKnowledgeGap(message) {
  if (message.role !== 'assistant' || message.streaming || message.interrupted
    || message.sources?.length || message.webSources?.length) return false
  const index = messages.value.findIndex(item => item.id === message.id)
  const question = messages.value.slice(0, index).findLast(item => item.role === 'user')?.content || ''
  return /学校|校内|本校|校园|食堂|宿舍|图书馆|教务|学工|中德/.test(question)
}

const copiedMessageId = ref(null)
let copiedResetTimer = null
function toggleQuickTheme() {
  setThemeMode(resolvedTheme.value === 'dark' ? 'light' : 'dark')
}

async function copyAnswer(message) {
  let formatting = answerFormatting.value
  const hasSources = Boolean(message.sources?.length || message.webSources?.length)
  const text = () => formatting?.disclosedAnswerText(message) ?? plainDisclosedAnswerText(message)
  try {
    const clipboard = navigator.clipboard
    if (hasSources && !formatting && clipboard.write && typeof ClipboardItem === 'function') {
      // Keep the click's activation while Safari waits for the formatting module.
      const data = loadAnswerFormatting().then(value => {
        formatting = value
        return new Blob([text()], { type: 'text/plain' })
      })
      await clipboard.write([new ClipboardItem({ 'text/plain': data })])
    } else {
      if (hasSources && !formatting) formatting = await loadAnswerFormatting()
      await clipboard.writeText(text())
    }
    copiedMessageId.value = message.id
    clearTimeout(copiedResetTimer)
    copiedResetTimer = setTimeout(() => {
      if (copiedMessageId.value === message.id) copiedMessageId.value = null
    }, 1800)
    ElMessage.success(hasSources && !formatting ? '已复制回答文字' : '回答已复制')
  } catch {
    ElMessage.error('复制失败，请手动选择内容')
  }
}

let lastMessageScrollTop = 0
function pinLatestMessage(element) {
  element.scrollTop = element.scrollHeight
  lastMessageScrollTop = element.scrollTop
  showJumpToLatest.value = false
}

function alignMessagesForViewport() {
  const element = messageScroller.value
  if (!element || !stickToBottom.value || viewportUserScrolled) return
  pinLatestMessage(element)
}

function handleMessageScroll() {
  if (viewportScrollTimer !== null && !viewportUserScrolled) return
  const element = messageScroller.value
  if (!element) return
  stickToBottom.value = followAfterScroll(stickToBottom.value, lastMessageScrollTop, element.scrollTop, element.scrollHeight, element.clientHeight)
  lastMessageScrollTop = element.scrollTop
  showJumpToLatest.value = !stickToBottom.value && messages.value.length > 0
}

async function scrollToBottom(behavior = 'smooth') {
  await nextTick()
  const element = messageScroller.value
  if (!element) return

  stickToBottom.value = true
  viewportUserScrolled = false
  showJumpToLatest.value = false
  lastMessageScrollTop = element.scrollTop
  element.scrollTo({ top: element.scrollHeight, behavior: scrollBehavior(behavior, window.matchMedia('(prefers-reduced-motion: reduce)').matches) })
}

function scheduleStreamScroll() {
  if (viewportScrollTimer !== null || !stickToBottom.value || streamScrollFrame !== null) return

  streamScrollFrame = window.requestAnimationFrame(async () => {
    streamScrollFrame = null
    await nextTick()
    const element = messageScroller.value
    if (!element || !stickToBottom.value || viewportScrollTimer !== null) return
    pinLatestMessage(element)
  })
}

watch(answerFormatting, () => {
  if (isChatRoute.value && messages.value.some(message => message.role === 'assistant')) scheduleStreamScroll()
})

function resizeComposer() {
  const element = composerInput.value
  if (!element) return

  if (mobileLayout.value && CSS.supports('field-sizing', 'content')) {
    element.style.removeProperty('height')
    element.style.removeProperty('overflow-y')
    return
  }
  element.style.height = 'auto'
  const size = composerHeight(element.scrollHeight, mobileLayout.value ? undefined : window.innerHeight)
  element.style.height = `${size.height}px`
  element.style.overflowY = mobileLayout.value ? 'auto' : size.overflowY
}

function handleComposerEnter(event) {
  // Enter confirms a Chinese IME candidate before it should send a message.
  if (!shouldSendOnEnter(event, composerComposing.value, mobileLayout.value)) return
  event.preventDefault()
  submitPrompt()
}

async function loadConversationList() {
  await conversationListRequests.run()
}

async function loadModelOptions() {
  try {
    modelOptions.value = await getModelOptions()
    const preferredModel = modelOptions.value.find(
      (model) => workspaceKeys.has(model.key)
        && model.key === selectedModelKey.value
        && model.available,
    )

    if (!preferredModel) {
      selectedModelKey.value = 'standard'
      savePreferredModel('standard')
    }
  } catch (error) {
    modelOptions.value = [
      {
        key: 'standard',
        name: '快速回答',
        description: '校园资料与日常问答',
        premium: false,
        available: true,
      },
    ]
    selectedModelKey.value = 'standard'
    savePreferredModel('standard')
    ElMessage.error(resolveErrorMessage(error, '模型列表加载失败，已使用默认模型'))
  }
}

async function loadDailyQuota() {
  try { dailyQuota.value = await getDailyAiQuota() }
  catch { dailyQuota.value = null }
}

async function chooseWorkspace(workspace) {
  if(pendingChatAction())return
  if (sending.value || loadingMessages.value || deletingConversationId.value) return
  const model = workspace.model
  if (!model) {
    ElMessage.warning(`${workspace.label}模块暂时不可用`)
    return
  }

  if (model.configured === false) {
    ElMessage.warning(`${workspace.provider} 尚未完成服务或成本配置，暂未开放`)
    return
  }

  if (!model.available) {
    membershipVisible.value = true
    return
  }

  if (model.key === (pendingWorkspaceKey.value || selectedModelKey.value)) return
  const transitionId = ++workspaceTransitionId
  pendingWorkspaceKey.value = model.key
  switchingWorkspace.value = true
  const currentOpacity = workspaceScene.value ? getComputedStyle(workspaceScene.value).opacity : 1
  workspaceAnimation?.cancel()
  const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches
  if (!reducedMotion && workspaceScene.value) {
    workspaceAnimation = workspaceScene.value.animate(
      [{ opacity: currentOpacity, transform: 'translateY(0)' }, { opacity: 0, transform: 'translateY(-7px)' }],
      { duration: 140, easing: 'ease-out', fill: 'forwards' },
    )
    await workspaceAnimation.finished.catch(() => {})
  }
  if (transitionId !== workspaceTransitionId) return
  workspaceDrafts.save(selectedModelKey.value, activeConversationId.value, recoverableDraft(draft.value))
  selectedModelKey.value = model.key
  savePreferredModel(model.key)
  activeConversationId.value = null
  historyError.value = ''
  answerNotice.value = ''
  messages.value = []
  draft.value = workspaceDrafts.read(model.key)
  showJumpToLatest.value = false
  stickToBottom.value = true
  await nextTick()
  if (transitionId !== workspaceTransitionId) return
  resizeComposer()
  messageScroller.value?.scrollTo({ top: 0, behavior: 'instant' })
  workspaceAnimation?.cancel()
  if (!reducedMotion && workspaceScene.value) {
    workspaceAnimation = workspaceScene.value.animate(
      [{ opacity: 0, transform: 'translateY(4px)' }, { opacity: 1, transform: 'translateY(0)' }],
      { duration: 200, easing: 'cubic-bezier(.22,1,.36,1)', fill: 'forwards' },
    )
    await workspaceAnimation.finished.catch(() => {})
  }
  if (transitionId !== workspaceTransitionId) return
  workspaceAnimation?.cancel()
  switchingWorkspace.value = false
  pendingWorkspaceKey.value = null
}

function openAdminConsole() {
  if (isAdmin.value) return navigateAccount('/admin')
}

async function selectConversation(conversationId) {
  if(pendingChatAction())return
  if (!isChatRoute.value) { await router.push('/chat'); if (!isChatRoute.value) return }
  if (disposed || sending.value || switchingWorkspace.value || deletingConversationId.value) return
  if (activeConversationId.value === conversationId && !historyError.value && !historyNeedsReload.value) {
    mobileSidebarOpen.value = false
    return
  }

  workspaceDrafts.save(selectedModelKey.value, activeConversationId.value, recoverableDraft(draft.value))
  activeConversationId.value = conversationId
  answerNotice.value = ''
  const conversation = conversations.value.find((item) => item.id === conversationId)
  const savedModel = modelOptions.value.find(
    (model) => workspaceKeys.has(model.key)
      && model.key === conversation?.model
      && model.available,
  )
  selectedModelKey.value = savedModel?.key || 'standard'
  draft.value = workspaceDrafts.read(selectedModelKey.value, conversationId)
  savePreferredModel(selectedModelKey.value)
  mobileSidebarOpen.value = false
  messages.value = []
  stickToBottom.value = true
  showJumpToLatest.value = false

  await historyRequests.run(conversationId)
}

async function startNewConversation() {
  if(pendingChatAction())return
  if (!isChatRoute.value) { await router.push('/chat'); if (!isChatRoute.value) return }
  if (disposed || sending.value || switchingWorkspace.value || deletingConversationId.value) return

  historyRequests.cancel()
  historyNeedsReload.value = false
  workspaceDrafts.save(selectedModelKey.value, activeConversationId.value, recoverableDraft(draft.value))
  answerNotice.value = ''
  activeConversationId.value = null
  historyError.value = ''
  messages.value = []
  draft.value = ''
  workspaceDrafts.clear(selectedModelKey.value)
  stickToBottom.value = true
  showJumpToLatest.value = false
  mobileSidebarOpen.value = false
  nextTick(() => { resizeComposer(); composerInput.value?.focus({ preventScroll: true }) })
}

async function ensureConversation(run) {
  if (activeConversationId.value) return activeConversationId.value

  const conversation = await createConversation('新对话', { signal: run.signal })
  if (!run.isCurrent()) return null
  // An older list snapshot must not remove the conversation just created.
  conversationListRequests.cancel()
  conversations.value.unshift(conversation)
  activeConversationId.value = conversation.id
  return conversation.id
}

function chooseSuggestion(prompt) {
  if (switchingWorkspace.value) return
  // Templates assist writing; never replace text the student has already typed.
  const nextDraft = draft.value.trim() ? `${draft.value.trimEnd()}\n\n${prompt}` : prompt
  if (nextDraft.length > (selectedModelKey.value === 'kimi' ? 50000 : 10000)) {
    ElMessage.warning('输入内容已接近上限，请先整理草稿再添加模板')
    return
  }
  draft.value = nextDraft
  composerInput.value?.focus({ preventScroll: true })
  nextTick(resizeComposer)
}

function questionForAnswer(messageId) {
  const answerIndex = messages.value.findIndex((message) => message.id === messageId)
  return messages.value
    .slice(0, answerIndex)
    .reverse()
    .find((message) => message.role === 'user')
    ?.content?.trim()
}

function submissionForMessage(messageId) {
  const question = questionForAnswer(messageId)
  if (!question) return null

  return myKnowledgeSubmissions.value.find((submission) => submission.question === question) || null
}

function submissionStatusLabel(messageId) {
  const status = submissionForMessage(messageId)?.status
  if (status === 'APPROVED') return '已加入知识库'
  if (status === 'PENDING') return '正在审核'
  return ''
}

function isFeedbackSaving(messageId) {
  return feedbackSavingIds.value.includes(messageId)
}

async function setMessageFeedback(message, helpful, reason = null) {
  if (isFeedbackSaving(message.id)) return

  const previousHelpful = message.helpful
  const previousReason = message.feedbackReason
  message.helpful = helpful
  if (reason !== null) message.feedbackReason = reason
  feedbackSavingIds.value = [...feedbackSavingIds.value, message.id]

  try {
    const updated = await updateMessageFeedback(
      message.conversationId,
      message.id,
      helpful,
      reason,
    )
    message.helpful = updated.helpful
    message.feedbackReason = updated.feedbackReason
    if (updated.feedbackReason) feedbackDrafts[message.id] = updated.feedbackReason
  } catch (error) {
    message.helpful = previousHelpful
    message.feedbackReason = previousReason
    ElMessage.error(resolveErrorMessage(error, '反馈保存失败，请稍后重试'))
  } finally {
    feedbackSavingIds.value = feedbackSavingIds.value.filter((id) => id !== message.id)
  }
}

async function saveFeedbackReason(message) {
  const reason = (feedbackDrafts[message.id] || '').trim()
  if (!reason) {
    ElMessage.warning('请简单说明哪里需要改进')
    return
  }

  await setMessageFeedback(message, false, reason)
}

function beginContribution(messageId) {
  const question = questionForAnswer(messageId)
  contributionForm.messageId = messageId
  contributionForm.question = question || '补充当前校园问题的相关信息'
  contributionForm.content = ''
  contributionForm.sourceUrl = ''

  nextTick(() => {
    document.getElementById(`contribution-${messageId}`)?.scrollIntoView({
      behavior: 'smooth',
      block: 'nearest',
    })
  })
}

function closeContribution() {
  if (submittingContribution.value) return
  contributionForm.messageId = null
  contributionForm.question = ''
  contributionForm.content = ''
  contributionForm.sourceUrl = ''
}

async function submitContribution() {
  const content = contributionForm.content.trim()

  if (!content) {
    ElMessage.warning('请填写你知道的校园信息')
    return
  }

  submittingContribution.value = true
  let submitted = false

  try {
    const submission = await createKnowledgeSubmission({
      question: contributionForm.question,
      content,
      sourceUrl: contributionForm.sourceUrl.trim() || null,
    })

    myKnowledgeSubmissions.value.unshift(submission)
    submitted = true
    ElMessage.success('补充内容已提交，管理员审核后会进入校园知识库')
  } catch (error) {
    ElMessage.error(resolveErrorMessage(error, '提交失败，请稍后重试'))
  } finally {
    submittingContribution.value = false
    if (submitted) closeContribution()
  }
}

async function loadMyKnowledgeSubmissions() {
  try {
    myKnowledgeSubmissions.value = await getMyKnowledgeSubmissions()
  } catch {
    // 审核状态不影响主聊天流程，失败时仍允许用户继续使用聊天。
  }
}

async function loadCurrentSchool() {
  try {
    const schools = await getSchools()
    const currentSchool = schools.find((school) => school.id === authStore.user?.schoolId)
    if (currentSchool?.name) currentSchoolName.value = currentSchool.name
  } catch {
    // 学校名称加载失败时保留“本校”，不阻塞聊天。
  }
}

function openContact() {
  return navigateAccount('/feedback')
}

function closeContact() {
  if (!contactLoading.value) contactVisible.value = false
}

async function submitContact() {
  const payload = {
    name: contactForm.name.trim(),
    contact: contactForm.contact.trim(),
    subject: contactForm.subject.trim(),
    message: contactForm.message.trim(),
  }

  if (!payload.name || !payload.contact || !payload.subject || !payload.message) {
    ElMessage.warning('请完整填写意见信息')
    return
  }

  contactLoading.value = true
  try {
    await submitContactMessage(payload)
    contactForm.subject = ''
    contactForm.message = ''
    contactVisible.value = false
    ElMessage.success('消息已提交，管理员会在后台收到')
  } catch (error) {
    ElMessage.error(resolveErrorMessage(error, '提交失败，请稍后重试'))
  } finally {
    contactLoading.value = false
  }
}

function handleEscape(event) {
  if (event.key === 'Tab' && (logoutConfirmVisible.value || pendingDeleteConversation.value)) {
    const dialog = logoutConfirmVisible.value ? logoutDialog.value : deleteDialog.value
    if (!dialog) return
    const items = [...dialog.querySelectorAll('button:not(:disabled)')]
    const first = items[0], last = items[items.length - 1]
    if (!first) { event.preventDefault(); dialog.focus() }
    else if (event.shiftKey && (document.activeElement === first || document.activeElement === dialog)) { event.preventDefault(); last.focus() }
    else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus() }
    return
  }
  if (event.key === 'Tab' && mobileLayout.value && mobileSidebarOpen.value) {
    const items = [...sidebarElement.value.querySelectorAll('button:not(:disabled), input, a[href]')]
      .filter((element) => element.getClientRects().length && !element.closest('[inert]'))
    const first = items[0]
    const last = items[items.length - 1]
    const active = document.activeElement
    if (active === sidebarElement.value || active === (event.shiftKey ? first : last)) {
      event.preventDefault()
      const target = event.shiftKey ? last : first
      target?.focus({ preventScroll: true })
    }
  }
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    chatSidebarCollapsed.value = false
    if (mobileLayout.value) mobileSidebarOpen.value = true
    nextTick(() => historySearchInput.value?.focus())
    return
  }
  if (event.key !== 'Escape') return
  drawerSwipe?.cancel()
  if (chatTools.value?.open) { closeChatTools(); chatTools.value.querySelector('summary')?.focus(); return }
  if (logoutConfirmVisible.value) { if (!logoutBusy.value) logoutConfirmVisible.value = false }
  else if (profileMenuOpen.value) closeProfileMenu(true)
  else if (membershipVisible.value) membershipVisible.value = false
  else if (contactVisible.value) closeContact()
  else if (pendingDeleteConversation.value) pendingDeleteConversation.value = null
  else mobileSidebarOpen.value = false
}

function requestDeleteConversation(conversation, trigger = document.activeElement) {
  if(pendingChatAction())return
  if (pendingDeleteConversation.value || sending.value || loadingMessages.value || switchingWorkspace.value || deletingConversationId.value) return
  deleteTrigger = trigger
  pendingDeleteConversation.value = conversation
}

function conversationDeleteShortcut(event, conversation) {
  if (!mobileLayout.value || event.key !== 'Delete' || event.repeat) return
  event.preventDefault()
  requestDeleteConversation(conversation, event.currentTarget)
}

async function confirmDeleteConversation() {
  if(pendingChatAction())return
  const conversation = pendingDeleteConversation.value
  if (!conversation || deletingConversationId.value || loadingMessages.value || sending.value || switchingWorkspace.value) return

  deletingConversationId.value = conversation.id
  try {
    await deleteConversation(conversation.id)
    conversationListRequests.cancel()
    workspaceDrafts.forgetConversation(conversation.id)
    const checkpoint = chatReplyCheckpoint.read(authStore.user)
    if (checkpoint?.conversationId === conversation.id) forgetInterruptedReply(checkpoint.id)
    for (const [id, attempt] of pendingPublicReplies) {
      if (attempt.conversationId === conversation.id) pendingPublicReplies.delete(id)
    }
    pendingDrafts.value = pendingDrafts.value.filter(entry => entry.conversationId !== conversation.id)
    if (pendingDrafts.value.length) chatDraftRecovery.save(pendingDrafts.value, null)
    conversations.value = conversations.value.filter((item) => item.id !== conversation.id)

    if (activeConversationId.value === conversation.id) {
      activeConversationId.value = null
      historyError.value = ''
      messages.value = []
      draft.value = ''
      stickToBottom.value = true
      showJumpToLatest.value = false
    }

    pendingDeleteConversation.value = null
    checkpointDrafts()
    ElMessage.success('对话已删除')
  } catch (error) {
    ElMessage.error(resolveErrorMessage(error, '删除失败，请稍后重试'))
  } finally {
    deletingConversationId.value = null
  }
}

function setAnswerKind(run, kind, scope) {
  run.kind = kind
  for (const message of [run.question, run.reply]) {
    message.localAction = message.localAttendance = kind === 'attendance'
    message.attendanceOwner = message.localAttendance ? scope : undefined
    message.localSchedule = kind === 'schedule'
    message.scheduleOwner = message.localSchedule ? scope : undefined
  }
}

function startAnswer(content, kind, { preserveDraft = false } = {}) {
  const id = crypto.randomUUID()
  const run = chatRuns.start({ content, follow: stickToBottom.value })
  const conversationId = activeConversationId.value
  const createdAt = new Date().toISOString()
  sending.value = true
  answerNotice.value = ''
  messages.value.push(
    { id: `temporary-${id}`, conversationId, role: 'user', content, sources: [], webSources: [], createdAt },
    { id: `streaming-${id}`, conversationId, role: 'assistant', content: '', pending: true, streaming: true, sources: [], webSources: [], createdAt },
  )
  run.question = messages.value.at(-2)
  run.reply = messages.value.at(-1)
  setAnswerKind(run, kind, scheduleScope.value)
  if (!preserveDraft && (!draft.value || draft.value.trim() === content)) {
    draft.value = ''
    workspaceDrafts.clear(selectedModelKey.value, conversationId)
  }
  return run
}

async function revealQuestion(run) {
  await nextTick()
  if (!run.isCurrent()) return
  resizeComposer()
  if (run.follow && stickToBottom.value) await scrollToBottom('auto')
}

function appendAnswer(run, delta) {
  if (!delta) return
  run.reply.pending = false
  run.reply.content += delta
  scheduleStreamScroll()
}

function answerTextStream(run, current) {
  let buffer = ''
  let frame = null
  let received = false
  return {
    get received() { return received },
    append(text) {
      if (!text || !current()) return
      received = true
      buffer += text
      frame ??= window.requestAnimationFrame(() => {
        frame = null
        if (current()) appendAnswer(run, buffer)
        buffer = ''
      })
    },
    stop() {
      if (frame != null) window.cancelAnimationFrame(frame)
      frame = null
      buffer = ''
    },
  }
}

async function revealVerifiedAnswer(run, text, current) {
  if (!text || !current()) return
  if (document.hidden || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    appendAnswer(run, text)
    return
  }
  const characters = Array.from(text)
  const step = Math.max(10, Math.ceil(characters.length / 8))
  for (let offset = 0; offset < characters.length && current(); offset += step) {
    appendAnswer(run, characters.slice(offset, offset + step).join(''))
    if (offset + step < characters.length) await new Promise(resolve => window.setTimeout(resolve, 28))
  }
}

function removePendingAnswer(run) {
  if (run.reply.pending) messages.value = messages.value.filter(message => message.id !== run.reply.id)
}

function finishAnswer(run) {
  if (!run.isCurrent()) return
  removePendingAnswer(run)
  run.finish()
  sending.value = false
}

function cancelAnswer() {
  const run = chatRuns.cancel()
  if (!run) return
  sending.value = false
  if (run.completed) return
  if (run.publicAttempt || (run.kind === 'public' && run.reply.pending)) removePublicPlaceholders(run)
  else if (run.reply.pending) removePendingAnswer(run)
  else Object.assign(run.reply, { streaming: false, interrupted: true, stopped: true })
  // Recovery is opt-in and bound to a server-confirmed account, never automatic resending.
  const restoreDraft = !draft.value
  if (restoreDraft) draft.value = run.content
  const stopped = run.kind === 'attendance' ? '已停止查询。' : run.kind === 'schedule'
    ? '已停止接收。课表查询可能仍计入额度。'
    : run.publicAttempt ? '已停止接收。再次发送可核对回复。' : '已停止接收。'
  answerNotice.value = stopped + (restoreDraft ? ' 问题已放回输入框。' : '')
  nextTick(resizeComposer)
}

async function runAttendanceQuestion(query, content, question, { routeQuestion = false } = {}) {
  const owner = scheduleScope.value
  const prior = query.previous ? previousAttendanceQuestion(messages.value, owner) : null
  const priorSchedule = routeQuestion ? previousScheduleQuery(messages.value, owner) : null
  const priorCheckIn = routeQuestion ? previousCheckInCommand() : null
  const directSchedule = routeQuestion ? planScheduleFacts(question, { today: chinaDate(), previous: priorSchedule }) : null
  const directScheduleCandidate = !!directSchedule && (!directSchedule.clarification || !!directSchedule.pendingSchedule || directSchedule.cancelled === true)
  const run = startAnswer(content, 'attendance')
  const current = () => run.isCurrent() && scheduleScope.value === owner
  const stream = answerTextStream(run, current)
  let destination
  const show = (answer) => {
    Object.assign(run.reply, { content: answer, pending: false, streaming: false })
    scheduleStreamScroll()
  }
  try {
    await revealQuestion(run)
    if (!current()) return
    if (query.clarification) { show(query.clarification); run.completed = true; return }
    const result = await askAttendance({
      ...query, question, purpose: query.purpose || 'READ',
      ...(directScheduleCandidate ? { directScheduleCandidate: true } : {}),
    },run.signal,{
      onDelta: stream.append,
    })
    if (!current()) return
    const checkIn = classCheckInHandoff(result)
    if (checkIn) {
      if (!routeQuestion || stream.received) throw new Error('未能确认要查的签到课次，请重试。')
      run.reply.chatTeaching = { workflow: 'CLASS_CHECK_IN', action: 'STATUS', ...checkIn,
        lessonId: checkIn.courseName ? undefined : priorCheckIn?.lessonId }
      show('正在核对签到…')
      run.completed = true
      return
    }
    if (isPublicAttendanceFallback(result) || isPersonalScheduleHandoff(result)) {
      // Only an empty read completion may transfer this turn to another service.
      const direct = isDirectScheduleHandoff(result)
      if (!routeQuestion || stream.received || (direct && !directScheduleCandidate))
        throw new Error('查询范围未能确认，请重新说明要查的对象。')
      destination = isPersonalScheduleHandoff(result) ? 'schedule' : 'public'
      return { destination, run, priorSchedule, directSchedule, useDirectSchedule: direct }
    }
    const row = run.reply
    stream.stop()
    if (!row.content) await revealVerifiedAnswer(run, result.answer, current)
    if (!current()) return
    show(result.answer)
    row.attendanceMode=result.mode
    row.attendanceFacts = result.query ? result.facts : null
    row.attendanceContext = result.query ? {
      type: result.facts.type,
      ...(result.facts.type === 'CAMPUS_DATA' ? { reads: result.facts.readContext } : {}),
      from: result.facts.from || query.from,
      to: result.facts.to || query.to,
      semester: result.facts.semester || query.semester || '',
      asOf: result.facts.asOf,
      query: result.query,
    } : result.mode === 'clarification' ? prior : null
    run.completed = true
    answerNotice.value = '仅当前授权范围 · 考勤查询不写入AI历史'
  } catch (error) {
    if (!current()) return
    // Provisional prose must not survive a revoked grant, changed data or failed stream.
    Object.assign(run.reply, { content: '', attendanceFacts: null, attendanceContext: null })
    if ([401,403].includes(error.response?.status)) for(const m of messages.value)if(m.localAttendance&&m.attendanceOwner===owner&&m.id!==run.question.id){m.attendanceFacts=null;m.attendanceContext=null;m.content='考勤权限已变化，请重新查询。'}
    const denial=error.response?.data?.message || error.message || '考勤读取未完成，请重试'
    show(denial)
    run.reply.attendanceNeedsIdentity=error.response?.status===403&&/尚未绑定|关联学籍/.test(denial)
    if([400,404].includes(error.response?.status))run.reply.attendanceContext=prior
    if (!draft.value) draft.value = content
  } finally {
    stream.stop()
    if (!destination) {
      finishAnswer(run)
      if (scheduleScope.value === owner) nextTick(resizeComposer)
    }
  }
}

async function runScheduleQuery(privateQuery, content, interpretText = null, { preserveDraft = false, handoff } = {}) {
  if (!scheduleScope.value || (!handoff && sending.value) || switchingWorkspace.value || loadingMessages.value || historyError.value || deletingConversationId.value || activeChatAction.value) {
    if (handoff) finishAnswer(handoff.run)
    return
  }
  const scope = scheduleScope.value
  const prior = handoff ? handoff.priorSchedule : previousScheduleQuery(messages.value, scope)
  const run = handoff?.run || startAnswer(content, 'schedule', { preserveDraft })
  const isCurrent = () => run.isCurrent() && scope === scheduleScope.value
  if (handoff) {
    setAnswerKind(run, 'schedule', scope)
    if (handoff.useDirectSchedule) privateQuery = handoff.directSchedule
  }
  const onDelta = delta => {
    if (isCurrent()) appendAnswer(run, delta)
  }
  try {
    if (!handoff) await revealQuestion(run)
    if (!isCurrent()) return
    let result, narration = null, interpreted = false
    if (interpretText && !privateQuery.cancelled && !handoff?.useDirectSchedule) {
      const natural = await readNaturalSchedule(interpretText, prior, run.signal, askOwnTimetableStream, { onDelta })
      if (!isCurrent()) return
      if (natural.directFacts) {
        if (run.reply.content) {
          run.reply.content = ''
          throw new Error('课表回答读取中断，请重新查询。')
        }
        privateQuery = handoff?.directSchedule || {
          clarification: '想查哪天或哪周的课？可以说“明天有哪些课”，指定课程时可以用《》标出课名。',
        }
      } else {
        privateQuery = natural.query; result = natural.result; narration = natural.narration; interpreted = true
      }
    }
    if (!interpreted) result = privateQuery.clarification ? null : await readPrivateScheduleQuery(privateQuery, run.signal, queryOwnTimetable)
    const answer = privateQuery.clarification || result.answer
    if (!isCurrent()) return
    const priorQuery = privateQuery.cancelled ? null : prior
    const returnedNames = result?.display ? [...new Set(result.display.entries.map(row => row.name))] : []
    const focusName = returnedNames.length === 1 ? returnedNames[0] : null
    const pendingSchedule=validPendingSchedule(privateQuery.pendingSchedule)?privateQuery.pendingSchedule:priorQuery?.pendingSchedule
    const naturalQuestion = privateQuery.cancelled ? null : interpretText || priorQuery?.naturalQuestion
    const scheduleQuery = { ...(result ? privateQuery : priorQuery),...(!result&&validPendingSchedule(pendingSchedule)?{pendingSchedule:{...pendingSchedule}}:{}), ...(naturalQuestion ? { naturalQuestion } : {}), focus: result ? result.focus : priorQuery?.focus || null, focusOrigin: result ? scheduleFocusOrigin(privateQuery, result.focus, priorQuery) : priorQuery?.focusOrigin || null, focusName: result ? focusName : priorQuery?.focusName || null, scope, awaiting: !result&&!privateQuery.cancelled, resolved: !!result }
    Object.assign(run.reply, { content: answer, scheduleQuery, scheduleNarration: narration, scheduleResult: result?.display ? result : null, pending: false, streaming: false })
    if (privateQuery.calendarDateReply) run.reply.calendarDateReply = privateQuery.calendarDateReply
    scheduleRetry.value = null
    run.completed = true
    answerNotice.value = interpreted
      ? `${naturalScheduleNotice(narration)} · 计入AI额度，不写入AI历史`
      : result ? '本人课表 · 私有查询不写入 AI 历史' : ''
    await nextTick(); resizeComposer()
    if (!isCurrent()) return
    if (stickToBottom.value) await scrollToBottom('smooth')
    else showJumpToLatest.value = true
  } catch (failure) {
    if (isCurrent()) {
      if (!draft.value) draft.value = content
      if (!run.reply.pending) Object.assign(run.reply, { streaming: false, interrupted: true })
      const status=failure.response?.status
      if(![401,403].includes(status) && run.reply.pending) {
        messages.value = messages.value.filter(message => message.id !== run.reply.id && message.id !== run.question?.id)
      }
      if([401,403].includes(status)){
        const otherMessages = messages.value.filter(message => message.id !== run.question.id && message.id !== run.reply.id)
        const remaining = clearDeniedScheduleResults(otherMessages,scope,status)
        scheduleRetry.value=null
        const intent=deniedScheduleIntent(privateQuery)
        const reason=status===401?'登录状态已失效，请重新登录。':'当前账号没有此课表查询范围，请核对任课绑定或查看权限。'
        Object.assign(run.reply, {
          content: `${reason}\n\n已收起本对话的旧课表结果。核对权限后可以再试。`,
          scheduleQuery: { ...intent, scope, awaiting: true, resolved: false },
          scheduleResult: null, pending: false, streaming: false, interrupted: false,
        })
        messages.value = [...remaining, run.question, run.reply]
        answerNotice.value='权限核对未通过，旧课表结果已收起；未修改任何已保存课程。'
        await nextTick();resizeComposer()
        if(isCurrent() && stickToBottom.value)await scrollToBottom('smooth')
      }else answerNotice.value = interpretText && status === 404
        ? '本机后端尚未加载课表语义查询能力，请更新后端后重试；问题已保留。'
        : `${failure.response?.data?.message || failure.message || '模型理解或本人课表读取暂时未完成'}${String(failure.response?.data?.message || failure.message || '').includes('问题已保留') ? '' : '。问题已保留，可编辑后重试。'}`
    }
  } finally { finishAnswer(run) }
}

async function chooseScheduleCourse(message, name) {
  if (sending.value || switchingWorkspace.value || loadingMessages.value || activeChatAction.value || !isChatRoute.value) return
  try {
    const query = refineScheduleQuery(message, name, scheduleScope.value)
    const range = query.from === query.to ? query.from : `${query.from}至${query.to}`
    await runScheduleQuery(query, `查${range}的${name ? `《${name}》课表` : '课表（不限课程名称）'}`, null, { preserveDraft: true })
  } catch (error) { answerNotice.value = error.message || '候选课程已失效，请重新查询。' }
}

async function openLeaveForm(leaveQuery, content) {
  const id=`local-leave-${crypto.randomUUID()}`
  if(content){
    messages.value.push({id:id+'-request',role:'user',content,sources:[],webSources:[],localAction:true,localAttendance:true,attendanceOwner:scheduleScope.value})
    draft.value=''
    workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
  }
  messages.value.push({id,role:'assistant',content:'选一下要请假的课。',leaveQuery,localAttendance:true,attendanceOwner:scheduleScope.value,localAction:true,sources:[],webSources:[]})
  answerNotice.value=''
  await nextTick()
  resizeComposer()
  if(stickToBottom.value)await scrollToBottom('smooth')
}

async function openChatTeachingCommand(command, content) {
  const id=`local-teaching-${crypto.randomUUID()}`,owner=scheduleScope.value
  if(content){
    messages.value.push({id:id+'-request',role:'user',content,sources:[],webSources:[],localAction:true,localAttendance:true,attendanceOwner:owner})
    draft.value='';workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
  }
  messages.value.push({
    id,role:'assistant',content:command.clarification||'可以再问一句，打开最新结果。',
    chatTeaching:command,localAttendance:true,attendanceOwner:owner,localAction:true,sources:[],webSources:[],
  })
  answerNotice.value=''
  await nextTick();resizeComposer()
  if(owner===scheduleScope.value&&stickToBottom.value)await scrollToBottom('smooth')
}

function previousCheckInCommand() {
  const message = messages.value.at(-1)
  const lessonId = checkInLessonId(message?.checkInLessonId)
  if (lessonId && message.attendanceOwner === scheduleScope.value && message.chatTeaching?.workflow === 'CLASS_CHECK_IN'
      && !message.chatTeaching.personalReceipt && !message.checkInPersonalContext)
    return { lessonId, focus: message.chatTeaching.focus }
  return null
}

function showTeachingCommandResult(message, text, lessonId, personalContext) {
  if (message.attendanceOwner !== scheduleScope.value) return
  message.content = text
  message.checkInLessonId = checkInLessonId(lessonId)
  message.checkInPersonalContext = personalContext || null
  if (message.id === messages.value.at(-1)?.id) scheduleStreamScroll()
}

async function submitPrompt() {
  if (pendingDrafts.value.length) {
    draftRecoveryNotice.value = '请先恢复或清除暂存草稿，再发送当前问题；输入框内容会保留'
    return
  }
  const content = draft.value.trim()

  if (!content) {
    ElMessage.warning('先输入你想了解的问题')
    return
  }

  if (sending.value || checkingInterruptedReply.value || switchingWorkspace.value || loadingMessages.value || historyError.value || deletingConversationId.value || attendanceReviewLocked.value) return

  if (containsCheckInCredential(content)) {
    draft.value = ''
    workspaceDrafts.clear(selectedModelKey.value, activeConversationId.value)
    if (scheduleScope.value && !activeChatAction.value)
      await openChatTeachingCommand({ workflow: 'CLASS_CHECK_IN', action: 'OPEN' })
    answerNotice.value = '签到密码和二维码请在签到页使用。'
    return
  }

  if(containsAcademicCredential(content)){
    draft.value='';workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
    if(scheduleScope.value&&!activeChatAction.value)
      await openChatTeachingCommand({workflow:/同步|刷新|导入|课表/.test(content)?'ACADEMIC_SYNC':'ACADEMIC_VERIFY'})
    answerNotice.value='请把教务密码填在核验表单里。'
    return
  }
  if(activeChatAction.value){await submitActionFollowup(content);return}

  const pendingReply = [...pendingPublicReplies.values()].find(attempt =>
    attempt.conversationId === activeConversationId.value && attempt.model === selectedModelKey.value
    && attempt.content === content)
  if (pendingReply) {
    await runPublicAnswer(content, { previousAttempt: pendingReply })
    return
  }

  const routeText=materialRouteText(content)
  const previousCheckIn = previousCheckInCommand()
  const lastReply = messages.value.at(-1)
  const cetResultGuidance = isCetResultGuidance(routeText, lastReply?.role === 'assistant' ? lastReply.webSources : [])
  const previousPersonalCheckIn = lastReply?.attendanceOwner === scheduleScope.value
    ? lastReply.checkInPersonalContext ?? lastReply.chatTeaching?.personalReceipt : null
  const previousAttendance = previousAttendanceQuestion(messages.value, scheduleScope.value)
  if (scheduleScope.value && routesNightRollCall(routeText)) {
    const planned = attendanceReadRequest(routeText, { previous: previousAttendance })
    if (planned.error) { answerNotice.value = planned.error; return }
    await runAttendanceQuestion(planned.request, content, routeText)
    return
  }
  const command=scheduleScope.value?resolveChatTeachingCommand(routeText,{today:chinaDate(),previousCheckIn,previousPersonalCheckIn,previousAttendance}):null
  if(command){await openChatTeachingCommand(command,routeText);return}
  const leaveQuery=scheduleScope.value?leaveApplicationQuestion(routeText,{today:chinaDate()}):null
  if(leaveQuery){await openLeaveForm(leaveQuery,content);return}

  const attendanceOptions={today:chinaDate(),previous:previousAttendance}
  const reviewQuery = scheduleScope.value ? attendanceReviewQuestion(routeText, attendanceOptions) : null
  if (reviewQuery) { await runAttendanceQuestion(reviewQuery, content, routeText); return }
  const latest = messages.value.at(-1)
  const previousAcademic = latest?.academicScope === scheduleScope.value ? latest.academic : null
  const academic = cetResultGuidance ? null : resolveAcademicIntent(routeText, previousAcademic)
  if(academic && scheduleScope.value){
    const id=`local-academic-${crypto.randomUUID()}`
    messages.value.push({id:`${id}-request`,role:'user',content,academicScope:scheduleScope.value,sources:[],webSources:[],localAction:true})
    messages.value.push({id,role:'assistant',content:'使用本人授权资料核对，不调用公共模型。',academic,academicScope:scheduleScope.value,sources:[],webSources:[],localAction:true})
    draft.value='';answerNotice.value='';workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
    await nextTick();resizeComposer();if(stickToBottom.value)await scrollToBottom('smooth');return
  }
  const intake=resolveMaterialIntake(routeText)
  if(intake){if(content!==routeText){answerNotice.value='这份附件当前选的是“本次问答”。请重新选择文件用途为校园资料或商家资料后整理；没有将附件指令当作操作执行。';return}openMaterialIntake(intake.seed,content);return}
  let action=scheduleScope.value?(resolveAttendanceContinuation(routeText,{scope:scheduleScope.value,previous:previousAttendanceClarification(messages.value,scheduleScope.value)})||resolveChatAction(routeText)):null
  // Legacy read shortcuts must not replace a custom question with a search form.
  if(action?.kind==='ATTENDANCE_QUERY')action=null
  let workflow=scheduleScope.value?resolveTeachingWorkflow(routeText,{today:chinaDate(),scope:scheduleScope.value,previous:previousTeachingWorkflow(messages.value,scheduleScope.value)}):null
  if(['TEACHING_LESSON_CHANGE','PERSONAL_COURSE_EDIT'].includes(workflow?.handoff)){action={kind:workflow.handoff,seed:{instructions:workflow.instructions}};workflow=null}
  else if(action?.kind==='TEACHING_LESSON_CHANGE'&&!['PERSONAL_MANAGE','SCHEDULE_SOURCE'].includes(workflow?.workflow))workflow=null
  if(workflow){
    const id=`local-workflow-${crypto.randomUUID()}`
    messages.value.push({id:`${id}-request`,role:'user',content,sources:[],webSources:[],localAction:true})
    messages.value.push({id,role:'assistant',content:workflow.clarification||`${TEACHING_WORKFLOWS[workflow.workflow].title}通过本地业务入口处理；没有提交修改。`,workflow,workflowContext:{...workflow,scope:scheduleScope.value},sources:[],webSources:[],localAction:true})
    draft.value='';answerNotice.value='本地业务路由 · 未调用模型；仍由原业务接口检查权限、目标和确认。'
    workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
    await nextTick();resizeComposer();if(stickToBottom.value)await scrollToBottom('smooth');return
  }
  if(action){
    const id=`local-action-${crypto.randomUUID()}`
    const clarify=action.kind==='CLARIFY_ACTION'
    messages.value.push({id:`${id}-request`,role:'user',content,sources:[],webSources:[],localAction:true})
    messages.value.push({id,role:'assistant',content:clarify?(action.seed?.message||'先明确要改哪类记录：本人的课表、班级教学安排、考勤，还是本校知识资料？请重新说明一种操作和具体对象。这条请求没有执行，也没有发给模型；不会把他人的课表当作你的课表修改。'):'请核对操作对象与变更内容；确认之前不会保存。',action:clarify?null:action,actionScope:scheduleScope.value,actionClarification:clarify&&action.seed?.pendingAttendance?{...action.seed.pendingAttendance,scope:scheduleScope.value}:null,sources:[],webSources:[],localAction:true})
    activeChatAction.value=clarify?null:id;draft.value='';answerNotice.value='本地操作 · 确认后保存'
    workspaceDrafts.clear(selectedModelKey.value,activeConversationId.value)
    await nextTick();resizeComposer();if(stickToBottom.value)await scrollToBottom('smooth');return
  }

  const privateContentWarning=privateMaterialReason(content)
  if(privateContentWarning){answerNotice.value=`${privateContentWarning} 可只保留私有原件，再使用本人学业或教学工具。`;return}
  if (cetResultGuidance) { await runPublicAnswer(content); return }
  const calendarDay = calendarScheduleFollowUp(routeText, {
    messages: messages.value, scope: scheduleScope.value, conversationId: activeConversationId.value, today: chinaDate(),
  })
  if (calendarDay) { await runScheduleQuery(calendarDay, content); return }

  // Every custom question reaches the protected domain planner as written.
  // Only explicit OTHER can continue to the existing public/personal-schedule paths.
  let handoff
  if (scheduleScope.value) {
    const planned=attendanceReadRequest(routeText,{previous:previousAttendance,previousSchedule:previousScheduleQuery(messages.value,scheduleScope.value),previousCheckIn})
    if(planned.error){answerNotice.value=planned.error;return}
    const readOwner = scheduleScope.value
    handoff = await runAttendanceQuestion(planned.request, content, routeText, { routeQuestion: true })
    if (!handoff) return
    if (!handoff.run.isCurrent() || scheduleScope.value !== readOwner || !isChatRoute.value) {
      finishAnswer(handoff.run)
      return
    }
    // Personal schedule answers remain factual and ephemeral.
    // Use the semantic timetable service when available.
    if (handoff.destination === 'schedule') {
      await runScheduleQuery({}, content, routeText, { handoff })
      return
    }
  }

  await runPublicAnswer(content, { handoff })
}

function removePublicPlaceholders(run) {
  messages.value = messages.value.filter(message => message !== run.question && message !== run.reply)
}

function cancelInterruptedReplyCheck() {
  interruptedReplyRead?.abort()
  interruptedReplyRead = null
  checkingInterruptedReply.value = false
}

function stopChatPageRequests() {
  cancelInterruptedReplyCheck()
  cancelAnswer()
}

watch(() => sending.value || checkingInterruptedReply.value, active => {
  if (active) window.addEventListener('beforeunload', stopChatPageRequests)
  else window.removeEventListener('beforeunload', stopChatPageRequests)
}, { flush: 'sync' })

function forgetInterruptedReply(id) {
  chatReplyCheckpoint.forget(authStore.user, id)
  if (interruptedReply.value?.id === id) interruptedReply.value = null
}

async function recoverInterruptedReply(automatic = false) {
  const attempt = interruptedReply.value
  if (!attempt || checkingInterruptedReply.value || sending.value || switchingWorkspace.value
    || loadingMessages.value || deletingConversationId.value || !isChatRoute.value || pendingChatAction()) return
  const owner = draftOwnerScope.value, previousConversation = activeConversationId.value
  if (automatic && (previousConversation || draft.value.trim() || pendingDrafts.value.length)) return
  const returnFocus = !automatic && document.activeElement === checkReplyButton.value
  const read = new AbortController()
  interruptedReplyRead = read
  checkingInterruptedReply.value = true
  const current = () => !disposed && interruptedReplyRead === read && !read.signal.aborted
    && draftOwnerScope.value === owner && isChatRoute.value && interruptedReply.value?.id === attempt.id

  try {
    const receipt = await getMessageReceipt(attempt.conversationId, attempt.id, { signal: read.signal })
    if (!current() || activeConversationId.value !== previousConversation || sending.value || pendingChatAction()) return
    if (receipt.state === 'PROCESSING') {
      answerNotice.value = '上次回复仍在生成，请稍后核对。'
      return
    }
    if (receipt.state === 'FAILED') {
      forgetInterruptedReply(attempt.id)
      if (returnFocus) focusKeyboard()
      answerNotice.value = '上次回复未保存。'
      return
    }
    if (automatic && draft.value.trim()) {
      answerNotice.value = '上次回复已保存，可打开查看。'
      return
    }

    if (previousConversation === attempt.conversationId) await historyRequests.run(attempt.conversationId)
    else await selectConversation(attempt.conversationId)
    if (!current() || activeConversationId.value !== attempt.conversationId) return
    const saved = [receipt.response.userMessage.id, receipt.response.assistantMessage.id]
    if (historyError.value || !saved.every(id => messages.value.some(message => message.id === id))) {
      answerNotice.value = '已找到回执，对话暂未读取完整。'
      return
    }
    forgetInterruptedReply(attempt.id)
    answerNotice.value = '已取回保存的回复。'
    if (returnFocus) focusKeyboard()
  } catch (error) {
    if (current() && activeConversationId.value === previousConversation) {
      answerNotice.value = error.response?.status === 404 ? '暂未找到上次回复。' : '暂时无法核对上次回复。'
    }
  } finally {
    if (interruptedReplyRead === read) cancelInterruptedReplyCheck()
  }
}

function applyPublicReply(run, response) {
  const update = (placeholder, message) => {
    const existing = messages.value.find(item => item.id === message.id)
    const target = existing ?? placeholder
    Object.assign(target, message, {
      uiKey: target.uiKey ?? target.id, pending: false, streaming: false,
    })
    if (existing) messages.value = messages.value.filter(item => item !== placeholder)
  }
  update(run.question, response.userMessage)
  update(run.reply, {
    ...response.assistantMessage,
    sources: response.sources || [],
    webSources: response.webSources || [],
  })
  pendingPublicReplies.delete(run.publicAttempt.id)
  forgetInterruptedReply(run.publicAttempt.id)
  run.completed = true
}

async function readPublicReceipt(run) {
  const attempt = run.publicAttempt
  try {
    const receipt = await getMessageReceipt(attempt.conversationId, attempt.id, { signal: run.signal })
    if (receipt.state === 'COMPLETED' && receipt.response.userMessage.content !== attempt.content) {
      return 'UNVERIFIED'
    }
    if (run.isCurrent() && receipt.state === 'COMPLETED') {
      applyPublicReply(run, receipt.response)
      answerNotice.value = '已取回保存的回复。'
    }
    return receipt.state
  } catch (error) {
    return error.response?.status === 404 ? 'MISSING' : 'UNVERIFIED'
  }
}

function showUnfinishedPublicReply(run, state, error) {
  if (state === 'FAILED') {
    pendingPublicReplies.delete(run.publicAttempt.id)
    forgetInterruptedReply(run.publicAttempt.id)
  }
  removePublicPlaceholders(run)
  if (!draft.value) draft.value = run.content
  const message = error ? resolveErrorMessage(error, '回复暂时无法接收') : ''
  if (state === 'PROCESSING') answerNotice.value = '回复仍在生成。稍后点发送核对。'
  else if (state === 'UNVERIFIED') answerNotice.value = '暂时无法核对回复。恢复连接后再点发送。'
  else if (state === 'FAILED') answerNotice.value = message || '回复未保存，可重新发送。'
  else answerNotice.value = message || '回复尚未收到，可再次发送。'
  nextTick(resizeComposer)
}

async function runPublicAnswer(content, { handoff, previousAttempt } = {}) {
  const run = handoff?.run || startAnswer(content, 'public')
  if (handoff) setAnswerKind(run, 'public')
  const modelKey = selectedModelKey.value
  const stream = answerTextStream(run, () => run.isCurrent())
  try {
    if (!handoff) await revealQuestion(run)
    if (!run.isCurrent()) return
    const conversationId = await ensureConversation(run)
    if (!run.isCurrent()) return
    if (!draft.value) workspaceDrafts.clear(modelKey, conversationId)
    run.question.conversationId = conversationId
    run.reply.conversationId = conversationId
    const attempt = previousAttempt ?? { id: crypto.randomUUID(), conversationId, model: modelKey, content }
    run.publicAttempt = attempt
    pendingPublicReplies.set(attempt.id, attempt)
    chatReplyCheckpoint.save(authStore.user, attempt)
    if (previousAttempt) {
      const state = await readPublicReceipt(run)
      if (!run.isCurrent() || state === 'COMPLETED') return
      if (state !== 'MISSING') {
        showUnfinishedPublicReply(run, state)
        return
      }
    }
    const response = await sendMessageStream(
      conversationId,
      content,
      modelKey,
      {
        onDelta: stream.append,
      },
      { signal: run.signal, requestId: attempt.id },
    )

    if (!run.isCurrent()) return
    if (response.userMessage.content !== content) throw new Error('回复与提交的问题不一致')
    stream.stop()
    if (!run.reply.content) await revealVerifiedAnswer(run, response.assistantMessage.content, () => run.isCurrent())
    if (!run.isCurrent()) return
    applyPublicReply(run, response)
  } catch (error) {
    if (!run.isCurrent() || isCancel(error)) return
    const state = run.publicAttempt ? await readPublicReceipt(run) : 'MISSING'
    if (run.isCurrent() && state !== 'COMPLETED') showUnfinishedPublicReply(run, state, error)
  } finally {
    stream.stop()
    if (run.isCurrent() && run.completed) {
      await nextTick()
      if (run.isCurrent()) {
        if (stickToBottom.value) await scrollToBottom('smooth')
        else showJumpToLatest.value = true
      }
    }
    if (run.isCurrent()) {
      finishAnswer(run)
      // Updating sidebar metadata must not hold the send button after completion.
      if (run.completed) void loadConversationList()
      if (authStore.user) void loadDailyQuota()
    }
  }
}

function requestLogout() {
  logoutError.value = ''
  profileMenuOpen.value = false
  logoutConfirmVisible.value = true
}

async function confirmLogout() {
  if (logoutBusy.value) return
  logoutBusy.value = true
  logoutError.value = ''
  try {
    const result = await authStore.logout()
    if (result?.navigationHandled !== true) window.location.replace('/login')
  } catch {
    logoutError.value = '未能确认退出成功，请检查网络后重试。在公共设备上，请勿直接离开'
  } finally { logoutBusy.value = false }
}

watch([isChatRoute, mobileLayout], () => {
  attachmentDrag.value = false
  if (lastViewportBox) updateChatViewport(lastViewportBox)
  chatViewportObserver?.refresh()
  nextTick(resizeComposer)
})
watch([compactChat, () => messages.value.length], ([active, count]) => {
  if (active && count === 0) nextTick(() => messageScroller.value?.scrollTo({ top: 0, left: 0, behavior: 'instant' }))
})
const drawerSwipeAvailable = computed(() => mobileLayout.value && !logoutConfirmVisible.value && !contactVisible.value
  && !membershipVisible.value && !membershipPresent.value && !pendingDeleteConversation.value && !voiceMode.value)
watch(drawerSwipeAvailable, available => { if (!available) drawerSwipe?.cancel() })
onMounted(async () => {
  const surface = workspaceViewport.value
  drawerSwipe = installMobileDrawerSwipe(surface, {
    enabled: () => drawerSwipeAvailable.value && (!sidebarBlocking.value || mobileSidebarOpen.value || sidebarDragging.value)
      && !surface.matches('[data-chat-keyboard-open], [data-chat-keyboard-opening], [data-chat-keyboard-restoring]'),
    isOpen: () => mobileSidebarOpen.value,
    hold(target) {
      const conversation = filteredConversations.value.find(item => String(item.id) === target.dataset.conversationHold)
      if (conversation) requestDeleteConversation(conversation, target)
    },
    preview(progress) {
      surface.style.setProperty('--drawer-drag-progress', progress.toFixed(3))
      sidebarDragging.value = true
    },
    settle(open) {
      mobileSidebarOpen.value = open
      sidebarDragging.value = false
      if (open) nextTick(() => {
        if (mobileSidebarOpen.value && !sidebarDragging.value) surface.style.removeProperty('--drawer-drag-progress')
      })
    },
  })
  chatViewportObserver = observeVisualViewport(window, updateChatViewport, { documentRelative: true })
  if (typeof ResizeObserver === 'function' && messageScroller.value) {
    // Draft growth, attachments and status text change the scroller size even with a still keyboard.
    messageSizeObserver = new ResizeObserver(() => {
      if (isChatRoute.value && messages.value.length) scheduleStreamScroll()
    })
    messageSizeObserver.observe(messageScroller.value)
  }
  window.addEventListener('keydown', handleEscape)
  window.addEventListener('pointerdown', dismissChatTools)
  window.addEventListener('pagehide', stopChatPageRequests)
  mobileMedia.addEventListener('change', updateMobileLayout)
  try {
    await authStore.loadCurrentUser()
  } catch {
    return
  }

  if (disposed) return

  const owner = draftOwnerScope.value
  offerRecoveredDrafts()

  await Promise.all([
    loadConversationList(),
    loadModelOptions(),
    loadDailyQuota(),
    loadMyKnowledgeSubmissions(),
    loadCurrentSchool(),
  ])
  if (!disposed && owner === draftOwnerScope.value && authStore.user) {
    draftsReady.value = true
    if (draft.value.trim()) checkpointDrafts()
    interruptedReply.value = chatReplyCheckpoint.read(authStore.user)
    if (interruptedReply.value) void recoverInterruptedReply(true)
  }
})

onBeforeUnmount(() => {
  drawerSwipe?.dispose()
  mobileTabIntent++
  mobileTabDrag.cancel()
  mobileTabTransition?.skipTransition()
  stopContentMotion(workspaceContent.value)
  stopContentMotion(workspaceScene.value)
  chatViewportObserver?.stop()
  messageSizeObserver?.disconnect()
  composerMotion.dispose()
  window.clearTimeout(composerRestTimer)
  window.clearTimeout(viewportScrollTimer)
  clearKeyboardOpening()
  viewportScrollTimer = null
  disposed = true
  routeReadSequence++
  window.removeEventListener('pagehide', stopChatPageRequests)
  window.removeEventListener('beforeunload', stopChatPageRequests)
  stopChatPageRequests()
  historyRequests.dispose()
  conversationListRequests.dispose()
  workspaceTransitionId += 1
  workspaceAnimation?.cancel()
  window.removeEventListener('keydown', handleEscape)
  window.removeEventListener('pointerdown', dismissChatTools)
  mobileMedia.removeEventListener('change', updateMobileLayout)
  if (streamScrollFrame !== null) window.cancelAnimationFrame(streamScrollFrame)
})
</script>

<template>
  <div ref="workspaceViewport" :data-section="isChatRoute ? selectedModelKey : route.name" class="workspace persistent-workspace" :class="{ 'workspace-expanded': !isChatRoute && expandedWorkspace, 'chat-focused': isChatRoute, 'chat-composer-active': isChatRoute && compactChat, 'calm-workspace': !isChatRoute && route.name !== 'pro', 'chat-sidebar-collapsed': isChatRoute && chatSidebarCollapsed && !mobileLayout }"
    :data-sidebar-active="mobileLayout && mobileSidebarOpen && !logoutConfirmVisible ? '' : undefined" :data-sidebar-dragging="sidebarDragging ? '' : undefined"
    :inert="membershipVisible || membershipPresent">
    <ClassReminderHost :paused="classReminderPaused" :target="classReminderTarget" @focus-return="focusAfterClassReminder" />
    <StudentAbsenceReminderHost v-if="isChatRoute || route.name === 'timetable'" :surface="workspaceViewport"
      :paused="classReminderPaused || contactVisible || !!pendingDeleteConversation || switchingWorkspace || loadingMessages
        || (isChatRoute && (sending || attendanceReviewLocked || !!activeChatAction || voiceMode))" />
    <aside ref="sidebarElement" id="campus-sidebar" class="sidebar" :class="{ 'mobile-open': mobileSidebarOpen }"
      :role="mobileLayout && mobileSidebarOpen ? 'dialog' : undefined" :aria-modal="mobileLayout && mobileSidebarOpen ? 'true' : undefined" :tabindex="mobileLayout ? -1 : undefined"
      :inert="logoutConfirmVisible || !!pendingDeleteConversation || (mobileLayout && !mobileSidebarOpen) || (!mobileLayout && (isChatRoute ? chatSidebarCollapsed : expandedWorkspace))" aria-label="校园导航">
      <button v-if="mobileLayout" class="mobile-sidebar-return" type="button" @click="mobileSidebarOpen = false">返回当前页面</button>
      <div class="sidebar-top">
        <div class="brand">
          <CampMark />
          <span class="brand-copy">
            <strong>Campthink</strong>
            <small>{{ currentSchoolName }}</small>
          </span>
        </div>

        <button class="compose-button" type="button" @click="startNewConversation">
          <el-icon><EditPen /></el-icon>
          <span>新对话</span>
        </button>
      </div>

      <nav class="sidebar-nav" aria-label="主要功能与对话">
        <p class="nav-label">我的校园</p>
        <div class="primary-navigation">
          <MotionSelection :active-key="route.name" selector="button[aria-current='page']" />
          <button v-for="item in primaryNavigation" :key="item.name" class="nav-item"
            :data-destination="item.name"
            :class="{active: route.name === item.name || (item.name === 'teaching' && attendanceChildRoute) || (item.name === 'chat' && isChatRoute)}"
            :aria-current="route.name === item.name || (item.name === 'teaching' && attendanceChildRoute) || (item.name === 'chat' && isChatRoute) ? 'page' : undefined"
            type="button" @click="navigatePrimary(item.path)">
            <WorkspaceIcon v-if="item.icon === 'assistant'" mode="standard" />
            <NavigationIcon v-else :name="item.icon" />
            <span>{{ item.label }}</span>
          </button>
        </div>

        <p class="nav-label recent-label">最近对话</p>
        <label class="history-search">
          <el-icon aria-hidden="true"><Search /></el-icon>
          <input
            ref="historySearchInput"
            v-model="historyQuery"
            type="search"
            aria-label="搜索历史对话"
            aria-keyshortcuts="Control+K Meta+K"
            placeholder="搜索对话"
            autocomplete="off"
          />
          <kbd v-if="!historyQuery" aria-hidden="true">{{ historyShortcut }}</kbd>
        </label>
        <div class="conversation-list">
          <div v-if="isChatRoute && !activeConversationId && !loadingMessages && Boolean(draft.trim())" class="fresh-conversation" aria-current="true">
            <WorkspaceIcon :mode="selectedModelKey" /><span>{{ activeWorkspace.label }} · 新对话</span><small>草稿</small>
          </div>
          <span v-if="loadingConversations" class="sidebar-status" role="status">正在加载对话…</span>
          <div v-if="conversationListError" class="history-load-error" role="alert">
            <p>{{ conversationListError }}</p>
            <button type="button" :disabled="loadingConversations" @click="loadConversationList">重新读取列表</button>
          </div>
          <div
            v-for="conversation in filteredConversations"
            :key="conversation.id"
            class="conversation-row"
            :class="{ active: conversation.id === activeConversationId }"
          >
            <button
              class="conversation-item"
              type="button"
              :data-conversation-hold="mobileLayout ? conversation.id : undefined"
              :aria-keyshortcuts="mobileLayout ? 'Delete' : undefined"
              @click="selectConversation(conversation.id)"
              @contextmenu="mobileLayout && $event.preventDefault()"
              @keydown="conversationDeleteShortcut($event, conversation)"
            >
              <el-icon><Clock /></el-icon>
              <span>{{ conversation.title || '新对话' }}</span>
            </button>
            <button
              v-if="!mobileLayout"
              class="conversation-delete"
              type="button"
              :aria-label="`删除对话：${conversation.title || '新对话'}`"
              :disabled="sending || loadingMessages || switchingWorkspace || Boolean(deletingConversationId)"
              @click="requestDeleteConversation(conversation)"
            >
              <el-icon><DeleteIcon /></el-icon>
            </button>
          </div>
          <span v-if="!loadingConversations && !conversationListError && conversations.length === 0" class="sidebar-status">
            还没有历史对话
          </span>
          <span v-else-if="!loadingConversations && !conversationListError && filteredConversations.length === 0" class="sidebar-status">
            没有匹配的对话
          </span>
        </div>
      </nav>

      <div class="sidebar-account">
        <Transition name="profile-menu">
          <button
            v-if="profileMenuOpen"
            class="profile-menu-scrim"
            type="button"
            aria-label="关闭账户菜单"
            @click="closeProfileMenu(true)"
          ></button>
        </Transition>
        <Transition name="profile-menu">
          <section v-if="profileMenuOpen" id="workspace-account-menu" ref="accountPanel" class="profile-menu" aria-label="账户菜单">
            <div class="profile-menu-user">
              <span class="avatar">{{ displayName.slice(0, 1) }}</span>
              <div>
                <strong>{{ displayName }}</strong>
                <span v-if="authStore.user?.username" class="profile-username" :title="authStore.user.username">@{{ authStore.user.username }}</span>
                <small>{{ isAdmin ? '学校管理员' : '校园用户' }}</small>
              </div>
            </div>
            <div class="profile-theme-row">
              <span>外观</span>
              <div class="theme-mode-switch" role="group" aria-label="快捷切换外观">
                <button type="button" :aria-pressed="themeMode === 'system'" @click="setThemeMode('system')">自动</button>
                <button type="button" :aria-pressed="themeMode === 'light'" @click="setThemeMode('light')">浅色</button>
                <button type="button" :aria-pressed="themeMode === 'dark'" @click="setThemeMode('dark')">深色</button>
              </div>
            </div>
            <button type="button" class="profile-entry" :aria-current="route.name === 'account' ? 'page' : undefined" @click="navigateAccount('/account')">
              <el-icon><User /></el-icon>
              <span>账号与设置</span>
            </button>
            <button v-if="isAdmin" type="button" class="profile-entry" :aria-current="route.name === 'admin' ? 'page' : undefined" @click="openAdminConsole">
              <NavigationIcon name="admin" /><span>进入管理后台</span>
            </button>
            <button type="button" class="profile-entry" :aria-current="route.name === 'feedback' ? 'page' : undefined" @click="openContact">
              <NavigationIcon name="feedback" /><span>问题反馈</span>
            </button>
            <button type="button" class="logout-entry" @click="requestLogout">
              <el-icon><SwitchButton /></el-icon>
              <span>退出登录</span>
            </button>
          </section>
        </Transition>

        <button
          ref="accountTrigger"
          class="profile"
          type="button"
          :aria-expanded="profileMenuOpen"
          aria-controls="workspace-account-menu"
          @click="profileMenuOpen = !profileMenuOpen"
        >
          <span class="avatar">{{ displayName.slice(0, 1) }}</span>
          <span class="profile-copy">
            <strong>{{ displayName }}</strong>
            <small>{{ isAdmin ? '管理员' : '账号与设置' }}</small>
          </span>
          <el-icon class="profile-chevron" aria-hidden="true"><ArrowUp /></el-icon>
        </button>
      </div>
    </aside>

    <Transition name="sidebar-mask" @before-enter="sidebarBlocking=true" @after-leave="finishSidebarClose">
      <div
        v-if="mobileLayout && (mobileSidebarOpen || sidebarDragging) && !logoutConfirmVisible"
        class="mobile-sidebar-mask"
        aria-hidden="true"
        @click="mobileSidebarOpen = false"
      ></div>
    </Transition>

    <main v-show="isChatRoute" class="chat-main" tabindex="-1" aria-label="AI 助手" :class="{'workspace-reveal':isChatRoute}" :inert="logoutConfirmVisible || (mobileLayout && (mobileSidebarOpen || sidebarBlocking))">
      <header class="chat-header">
        <button
          ref="menuTrigger"
          class="mobile-menu-button chat-menu-button"
          type="button"
          :aria-label="mobileLayout ? '打开菜单' : chatSidebarCollapsed ? '展开侧栏' : '收起侧栏'"
          :aria-expanded="mobileLayout ? mobileSidebarOpen : !chatSidebarCollapsed"
          aria-controls="campus-sidebar"
          @click="toggleChatSidebar"
        >
          <MenuMorphIcon v-if="mobileLayout" :open="mobileSidebarOpen" /><SidebarToggleIcon v-else />
        </button>
        <div class="assistant-identity">
          <AssistantAvatar />
          <div><strong>Campthink</strong><span>{{ selectedModelKey === 'standard' ? '校园助手' : '历史对话' }}</span></div>
        </div>
        <div class="workspace-header-actions">
          <button
            class="theme-quick-toggle"
            type="button"
            :aria-label="resolvedTheme === 'dark' ? '切换为浅色外观' : '切换为深色外观'"
            :title="resolvedTheme === 'dark' ? '切换浅色' : '切换深色'"
            @click="toggleQuickTheme"
          >
            <svg v-if="resolvedTheme === 'dark'" width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="4" /><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41m11.32-11.32 1.41-1.41" />
            </svg>
            <svg v-else width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79Z" />
            </svg>
          </button>
          <button v-if="mobileLayout || chatSidebarCollapsed" class="chat-new-button" type="button" aria-label="开始新对话" :disabled="sending || loadingMessages || switchingWorkspace" @click="startNewConversation"><el-icon><EditPen /></el-icon><span>新对话</span></button>
        </div>
      </header>

      <section ref="messageScroller" class="message-scroller" tabindex="0" aria-label="对话内容"
        @wheel.passive="noteMessageScrollIntent" @touchmove.passive="noteMessageScrollIntent" @scroll="handleMessageScroll">
        <div ref="workspaceScene" class="workspace-scene" :aria-busy="switchingWorkspace" :inert="switchingWorkspace">
        <div v-if="loadingMessages" class="loading-state" role="status">
          <span></span>
          <p>正在加载对话…</p>
        </div>

        <section v-else-if="historyError" class="history-recovery" aria-labelledby="history-recovery-title">
          <h2 id="history-recovery-title">暂时打不开这段对话</h2>
          <p role="alert">{{ historyError }}</p>
          <p>输入框里的内容还在，点重新加载再试一次就行。</p>
          <button class="work-button primary" type="button" @click="selectConversation(activeConversationId)">重新加载</button>
          <button class="work-button" type="button" @click="startNewConversation">新开对话</button>
        </section>
        <section v-else-if="messages.length === 0" :key="selectedModelKey" class="welcome welcome--expressive">
          <AttendanceIdentityHint v-show="!compactChat" :owner="scheduleScope" @access="attendanceViews=$event" />
          <ChatStart :active="isChatRoute" :compact="compactChat"
            :show-example="showHomeExample"
            :example-owner="authStore.user ? `${authStore.user.id}:${authStore.user.schoolId}:${userSessionGeneration}` : ''"
            :attendance-views="attendanceViews" :disabled="sending || switchingWorkspace || loadingMessages || Boolean(activeChatAction)"
            @suggest="chooseSuggestion" />
        </section>

        <div v-else class="message-list">
          <article
            v-for="message in messages"
            :key="message.uiKey || message.id"
            class="message-row"
            :class="message.role"
          >
            <AssistantAvatar v-if="message.role === 'assistant'" />
            <div class="message-content">
              <span class="message-role">{{
                message.role === 'assistant' ? 'Campthink' : '你'
              }}</span>
              <span v-if="!message.pending && answerDisclosure(message)" class="content-origin-label">{{ answerDisclosure(message) }}</span>
              <p v-if="message.interrupted" class="answer-interrupted" role="status">
                {{ message.stopped ? '已停止生成' : '连接中断，回答可能不完整，请重试' }}
              </p>
              <p v-if="message.role === 'user'">{{ message.content }}</p>
              <div v-else class="answer-bubble" :class="{ 'is-streaming': message.streaming, 'is-sources-only': message.sourcesOnly }">
              <div v-if="message.pending" class="thinking-bubble" role="status">
                <span class="typing-indicator" aria-hidden="true"><b></b><b></b><b></b></span>
                <span>思考中…</span>
              </div>
              <template v-else-if="message.localSchedule && message.scheduleQuery?.scope===scheduleScope && message.scheduleResult">
                <ScheduleAnswerCard :result="message.scheduleResult" :active="!sending && !switchingWorkspace && !loadingMessages && !activeChatAction && isChatRoute" @select-course="chooseScheduleCourse(message, $event)" />
                <details v-if="message.scheduleNarration?.mode==='model' && !['EMPTY','UNRESOLVED'].includes(message.scheduleResult.display.state) && message.scheduleResult.count>1 && !['COUNT','COURSES','PERIODS'].includes(message.scheduleResult.detail)" class="answer-explanation">
                  <summary>更多说明</summary><ChatAnswerText class="answer-markdown" :content="message.content" />
                </details>
              </template>
              <template v-else-if="message.localAttendance && message.attendanceOwner===scheduleScope && message.attendanceFacts?.type==='PERSONAL_COURSE_PROXIMITY' && !message.streaming">
                <div class="answer-markdown attendance-answer-text">{{ message.content }}</div>
                <details v-if="!message.attendanceFacts.recordsListed && message.attendanceFacts.absenceRecords?.items.length" class="answer-explanation course-absence-evidence">
                  <summary>核对旷课课次（{{ message.attendanceFacts.absenceRecords.total }} 次）</summary>
                  <ul>
                    <li v-for="row in message.attendanceFacts.absenceRecords.items" :key="row.lessonId">
                      <strong>{{ row.course }}</strong>
                      <time :datetime="row.startsAt">{{ teachingDate(row.startsAt) }} {{ teachingClock(row.startsAt) }}</time>
                      <span>{{ row.absenceHours == null ? '课时待核对' : `旷课 ${row.absenceHours} 课时` }}</span>
                    </li>
                  </ul>
                  <p v-if="message.attendanceFacts.absenceRecords.total > message.attendanceFacts.absenceRecords.items.length">
                    显示最近 {{ message.attendanceFacts.absenceRecords.items.length }} 次
                  </p>
                </details>
                <ul v-if="message.attendanceFacts.assessmentSources?.length" class="course-assessment-sources" role="list">
                  <li v-for="source in message.attendanceFacts.assessmentSources" :key="source.url">
                    <a v-if="safeExternalUrl(source.url)" :href="safeExternalUrl(source.url)" target="_blank" rel="noopener noreferrer">
                      {{ source.title }} <span aria-hidden="true">↗</span>
                    </a>
                  </li>
                </ul>
              </template>
              <template v-else-if="message.localAttendance && message.attendanceOwner===scheduleScope && message.attendanceFacts?.type==='CAMPUS_DATA' && !message.streaming">
                <div class="answer-markdown attendance-answer-text">{{ message.content }}</div>
                <ul v-if="message.attendanceFacts.sources.length" class="course-assessment-sources" aria-label="校园资料来源">
                  <li v-for="source in message.attendanceFacts.sources" :key="source.title + source.url">
                    <a v-if="safeExternalUrl(source.url)" :href="safeExternalUrl(source.url)" target="_blank" rel="noopener noreferrer">{{ source.title }}</a>
                    <span v-else>{{ source.title }}</span>
                  </li>
                </ul>
              </template>
              <template v-else-if="message.localAttendance && message.attendanceOwner===scheduleScope && message.attendanceFacts?.type==='NIGHT_ROLL_CALL' && !message.streaming">
                <div class="answer-markdown attendance-answer-text">{{ message.content }}</div>
                <div class="night-answer-links">
                  <a v-if="nightRollCallUrl(message.attendanceFacts.nightRollCall)" :href="nightRollCallUrl(message.attendanceFacts.nightRollCall)" class="attendance-record-link">
                    {{ !message.attendanceFacts.nightRollCall.date ? '打开晚点名' : message.attendanceFacts.view === 'STUDENT' ? '查看本人晚点名' : '查看班级晚点名' }} →
                  </a>
                  <a v-if="nightRollCallHousingGuide(message.attendanceFacts.nightRollCall)" :href="nightRollCallHousingGuide(message.attendanceFacts.nightRollCall)"
                    class="attendance-record-link" target="_blank" rel="noopener noreferrer">2026 级新生住宿指南 ↗</a>
                </div>
              </template>
              <template v-else-if="message.localAttendance && message.attendanceOwner===scheduleScope && message.attendanceFacts && !message.streaming">
                <div v-if="message.attendanceFacts.stale" class="answer-markdown attendance-answer-text">{{ message.content }}</div>
                <AttendanceAnswerEvidence v-else :facts="message.attendanceFacts" :query="message.attendanceContext?.query" :owner="`${authStore.user?.id}:${authStore.user?.schoolId}:${userSessionGeneration}`" />
                <details v-if="!message.attendanceFacts.stale && !message.attendanceFacts.compact && message.content" class="answer-explanation" :open="message.attendanceFacts.type==='ABSENCE_WARNINGS' || ['TREND','LESSONS','STUDENTS','CLASSES','TEACHERS','COURSES'].includes(message.attendanceContext?.query?.grouping) && message.attendanceFacts.type!=='LEAVE_REQUESTS'">
                  <summary>查看说明与明细</summary><div class="answer-markdown attendance-answer-text">{{ message.content }}</div>
                </details>
                <AttendanceReviewActions v-if="message.attendanceFacts.type==='LEAVE_REQUESTS' && ['COUNSELOR','SECRETARY'].includes(message.attendanceFacts.view) && !message.attendanceFacts.compact" :owner="scheduleScope" :facts="message.attendanceFacts" :disabled="sending || loadingMessages || switchingWorkspace || attendanceReviewLocked && !attendanceReviewStates[message.id]" @busy="attendanceReviewStates[message.id]=$event" @updated="attendanceReviewed(message,$event)" @denied="attendanceReviewDenied" />
              </template>
              <template v-else-if="message.chatTeaching && message.attendanceOwner===scheduleScope">
                <ChatTeachingCommandCard v-if="messages.at(-1)?.id===message.id" :key="`${scheduleScope}:${message.id}`" :owner="scheduleScope"
                  :intent="message.chatTeaching" :admin="authStore.user?.role==='ADMIN'" :disabled="sending||loadingMessages||switchingWorkspace||attendanceReviewLocked&&!attendanceReviewStates[message.id]"
                  @lock="attendanceReviewStates[message.id]=$event" @result="(text, lessonId, personalContext) => showTeachingCommandResult(message, text, lessonId, personalContext)" />
                <p v-else>{{ message.content }}</p>
              </template>
              <PersonalAttendanceAnswer v-else-if="message.attendanceQuery && message.attendanceScope===scheduleScope" :query="message.attendanceQuery" :owner="scheduleScope" />
              <OwnAcademicCard v-else-if="message.academic && message.academicScope===scheduleScope" :scope="scheduleScope" :owner="`${authStore.user?.schoolId}:${authStore.user?.id}`" :account="authStore.user" :kind="message.academic.kind" :intent="message.academic" :active="message.academicScope===scheduleScope" :foreground="messages.at(-1)?.id===message.id" />
              <ChatWorkflowCard v-else-if="message.workflow && message.workflowContext?.scope===scheduleScope" :intent="message.workflow" :user="authStore.user" />
              <MaterialIntakePanel v-else-if="message.action?.kind==='MATERIAL_INTAKE' && !message.actionClosed" :ref="panel=>bindChatActionPanel(message.id,panel)" :seed="message.action.seed" :scope="scheduleScope" :user="authStore.user" :active="activeChatAction===message.id" @state="actionState(message,$event)" @done="finishChatAction(message,$event)" />
              <ChatActionPanel v-else-if="message.action && !message.actionClosed" :ref="panel=>bindChatActionPanel(message.id,panel)" :intent="message.action" :scope="scheduleScope" :user="authStore.user" :active="activeChatAction===message.id" @state="actionState(message,$event)" @done="finishChatAction(message,$event)" />
              <div v-else-if="message.localAttendance && message.streaming" class="answer-markdown attendance-answer-text"
                v-stream-ink="message.content" v-text="message.content"></div>
              <div v-else-if="message.localAttendance" class="answer-markdown attendance-answer-text">{{ message.content }}</div>
              <div v-else-if="message.streaming" class="answer-markdown is-live-streaming">
                <ChatAnswerText v-stream-ink="message.content" :content="message.content" />
                <span class="stream-cursor" aria-hidden="true"></span>
              </div>
              <SourceOnlyAnswer v-else-if="message.sourcesOnly === true" :message="message">
                <ChatAnswerText class="answer-markdown" :content="message.content" :message="message" />
              </SourceOnlyAnswer>
              <ChatAnswerText v-else class="answer-markdown" :content="message.content" :message="message" />
              <RouterLink v-if="message.attendanceNeedsIdentity && message.attendanceOwner===scheduleScope" class="attendance-identity-action" to="/zhongde-attendance">去关联考勤身份 →</RouterLink>
              <StudentLeaveAssistant v-if="message.leaveQuery && message.localAttendance && message.attendanceOwner===scheduleScope" :owner="scheduleScope" :query="message.leaveQuery" :disabled="sending || loadingMessages || switchingWorkspace || attendanceReviewLocked && !attendanceReviewStates[message.id]" @lock="attendanceReviewStates[message.id]=$event" />
              <details v-if="message.actionFollowups?.length" class="chat-action-followups"><summary>本次操作的 {{ message.actionFollowups.length }} 条补充</summary><ol><li v-for="(followup,index) in message.actionFollowups" :key="index"><p>你：{{ followup.content }}</p><p>{{ followup.notice }}</p></li></ol></details>
              <RouterLink v-if="message.savedAction" :to="message.action.kind==='KNOWLEDGE'?'/admin':['ATTENDANCE','TEACHING_COURSE','TEACHING_LESSON_CHANGE'].includes(message.action.kind)?'/zhongde-attendance?admin=1':'/timetable'">{{ ['TEACHING_COURSE','TEACHING_LESSON_CHANGE'].includes(message.action.kind)?'查看教学配置':message.action.kind==='KNOWLEDGE'?'查看知识库管理':message.action.kind==='ATTENDANCE'?'查看考勤记录':'查看我的课表' }}</RouterLink>
              <button v-if="message.action && !message.actionClosed && !message.actionReady" type="button" class="work-button" @click="finishChatAction(message,'操作面板已取消，没有提交修改。')">取消操作面板</button>
              </div>

              <AnswerSources v-if="message.sourcesOnly !== true" :message="message" />

              <div
                v-if="!message.localAction && showKnowledgeGap(message)"
                class="knowledge-gap"
              >
                <div>
                  <strong>这条回答暂未引用本校资料</strong>
                  <span>有可靠的公开资料？可通过下方入口主动提交审核</span>
                </div>
                <span v-if="submissionStatusLabel(message.id)" class="submission-status">
                  {{ submissionStatusLabel(message.id) }}
                </span>
                <button v-else type="button" @click="beginContribution(message.id)">
                  {{
                    submissionForMessage(message.id)?.status === 'REJECTED'
                      ? '重新补充'
                      : '我知道相关信息'
                  }}
                </button>
              </div>

              <Transition name="contribution">
                <form
                  v-if="contributionForm.messageId === message.id"
                  :id="`contribution-${message.id}`"
                  class="contribution-form"
                  @submit.prevent="submitContribution"
                >
                  <div class="contribution-heading">
                    <div>
                      <strong>补充校园信息</strong>
                      <span>{{ contributionForm.question }}</span>
                    </div>
                    <button type="button" @click="closeContribution">取消</button>
                  </div>

                  <textarea
                    v-model="contributionForm.content"
                    rows="4"
                    maxlength="100000"
                    placeholder="写下你确认的信息，例如开放时间、办理地点或具体流程"
                  ></textarea>

                  <input
                    v-model="contributionForm.sourceUrl"
                    type="url"
                    maxlength="1000"
                    placeholder="来源链接（可选，官网或公众号文章）"
                  />

                  <div class="contribution-actions">
                    <span>仅提交公开资料，不要填写私人课表或个人信息。审核通过后才进入公共知识库，普通聊天不会自动提交。</span>
                    <button type="submit" :disabled="submittingContribution">
                      {{ submittingContribution ? '正在提交…' : '提交审核' }}
                    </button>
                  </div>
                </form>
              </Transition>

              <div v-if="message.role === 'assistant' && !message.streaming && !message.localAction" class="answer-actions" role="group" aria-label="回答操作">
                <button v-if="!message.interrupted && !message.localSchedule" class="copy-answer" :class="{ 'is-copied': copiedMessageId === message.id }" type="button" aria-label="复制回答" @click="copyAnswer(message)">
                  <el-icon aria-hidden="true"><DocumentCopy /></el-icon><span>{{ copiedMessageId === message.id ? '已复制' : '复制' }}</span>
                </button>
                <button class="retry-answer" type="button" :disabled="sending || loadingMessages || switchingWorkspace" title="编辑问题并重试" @click="editAndRetry(message)">
                  <el-icon aria-hidden="true"><EditPen /></el-icon><span>修改问题</span>
                </button>
                <div v-if="!message.interrupted && !message.localSchedule" class="feedback-buttons">
                  <button
                    type="button"
                    :class="{ active: message.helpful === true }"
                    :disabled="isFeedbackSaving(message.id)"
                    aria-label="回答有帮助"
                    :aria-pressed="message.helpful === true"
                    @click="setMessageFeedback(message, true)"
                  >
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                      <path d="M7.8 10.4 11 3.8c.5-1 1.8-.8 2.1.2.3 1 .2 2.1-.2 3.1l-.7 1.8h5.5c1.4 0 2.4 1.3 2 2.7l-1.7 7c-.2.9-1 1.5-2 1.5H7.8V10.4ZM4 10.4h3.8v9.7H4v-9.7Z" />
                    </svg>
                  </button>
                  <button
                    type="button"
                    :class="{ active: message.helpful === false }"
                    :disabled="isFeedbackSaving(message.id)"
                    aria-label="回答需要改进"
                    :aria-pressed="message.helpful === false"
                    @click="setMessageFeedback(message, false)"
                  >
                    <svg viewBox="0 0 24 24" aria-hidden="true">
                      <path d="M7.8 13.6 11 20.2c.5 1 1.8.8 2.1-.2.3-1 .2-2.1-.2-3.1l-.7-1.8h5.5c1.4 0 2.4-1.3 2-2.7l-1.7-7c-.2-.9-1-1.5-2-1.5H7.8v9.7ZM4 3.9h3.8v9.7H4V3.9Z" />
                    </svg>
                  </button>
                  <small v-if="message.helpful !== null && message.helpful !== undefined" role="status">
                    已记录
                  </small>
                </div>
              </div>

              <Transition name="feedback-detail">
                <form
                  v-if="
                    message.role === 'assistant' && !message.streaming && message.helpful === false
                  "
                  class="feedback-detail"
                  @submit.prevent="saveFeedbackReason(message)"
                >
                  <input
                    v-model="feedbackDrafts[message.id]"
                    aria-label="反馈需要改进的地方"
                    maxlength="500"
                    :placeholder="message.feedbackReason || '哪里不准确？简单说一句即可'"
                  />
                  <button type="submit" :disabled="isFeedbackSaving(message.id)">
                    {{ message.feedbackReason ? '更新' : '提交' }}
                  </button>
                </form>
              </Transition>
            </div>
          </article>

        </div>
        </div>
      </section>

      <section class="composer-wrap">
        <div ref="chatReminderTarget" class="chat-reminder-target"></div>
        <Transition name="jump">
          <button
            v-if="showJumpToLatest && !activeChatAction"
            class="jump-latest"
            type="button"
            @mousedown="keepComposerFocusOnPress"
            @click="scrollToBottom('smooth')"
          >
            <el-icon><ArrowDown /></el-icon>
            回到最新回答
          </button>
        </Transition>
        <ChatAttachmentPreview ref="chatAttachment" :scope="`${authStore.user?.id}:${authStore.user?.schoolId}:${userSessionGeneration}:${selectedModelKey}:${activeConversationId}:${isChatRoute}`" :disabled="sending || switchingWorkspace || loadingMessages || Boolean(activeChatAction)" :limit="chatInputLimit(selectedModelKey)" @apply="addChatAttachment" />
        <div class="composer" ref="composerDock" :class="{ disabled: sending || switchingWorkspace, 'composer--voice': voiceMode && !draft.trim(), 'composer--drop': attachmentDrag }"
          @dragenter="handleAttachmentDrag" @dragover="handleAttachmentDrag" @dragleave="leaveAttachmentDrag" @drop="dropChatAttachment">
          <span v-if="attachmentDrag" class="composer-drop-message" role="status">松开添加文件</span>
          <textarea
            v-show="!voiceMode || !!draft.trim()"
            ref="composerInput"
            v-model="draft"
            aria-label="输入消息"
            aria-describedby="chat-composer-help"
            rows="1"
            :maxlength="selectedModelKey === 'kimi' ? 50000 : 10000"
            :disabled="sending || switchingWorkspace || loadingMessages"
            :placeholder="composerPlaceholder"
            @pointerdown="handleFocusedComposerPress"
            @mousedown="focusComposerOnPress"
            @focus="handleComposerFocus"
            @blur="handleComposerBlur"
            @input="resizeComposer"
            @compositionstart="composerComposing = true"
            @compositionend="composerComposing = false"
            @keydown.enter.exact="handleComposerEnter"
          ></textarea>
          <div class="composer-controls">
          <details v-show="!voiceMode || !!draft.trim()" ref="chatTools" class="chat-tools-menu">
            <summary aria-label="聊天工具" title="聊天工具"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg><span>{{ activeWorkspace.label }}</span><el-icon><ArrowDown /></el-icon></summary>
            <section class="chat-tools-panel" aria-label="聊天工具">
              <header><strong>聊天工具</strong><button type="button" @click="closeChatTools">收起</button></header>
              <button class="composer-upload" type="button" aria-describedby="chat-upload-hint" :disabled="sending || switchingWorkspace || loadingMessages || Boolean(activeChatAction)" @click="closeChatTools(); chatAttachment.open()"><el-icon><DocumentCopy /></el-icon><span>上传资料<small>最大 10MB</small></span></button>
              <button class="composer-upload" type="button" :disabled="sending || switchingWorkspace || loadingMessages || Boolean(activeChatAction)" @click="closeChatTools(); chatAttachment.openLibrary()"><el-icon><Clock /></el-icon><span>我的原件<small>已上传文件</small></span></button>
              <span id="chat-upload-hint" class="composer-upload-hint">图片、视频文字、文档 · 核对后使用</span>
              <template v-if="selectedModelKey==='standard'"><p>常用操作</p><div class="chat-mode-options"><button v-for="prompt in ['查课表','查考勤','我要请假']" :key="prompt" type="button" :disabled="sending || loadingMessages || switchingWorkspace || chatActionBusy || !!activeChatAction" @click="actionPrompt(prompt)">{{ prompt }}</button></div></template>
              <p v-if="selectedModelKey !== 'standard' && activeConversationId">历史对话模式</p>
              <div v-if="selectedModelKey !== 'standard' && activeConversationId" class="chat-mode-options">
                <button v-for="workspace in workspaceOptions" :key="workspace.key" type="button" :disabled="sending || loadingMessages || switchingWorkspace" :aria-pressed="workspace.key === selectedModelKey" @click="closeChatTools(); chooseWorkspace(workspace)"><WorkspaceIcon :mode="workspace.key" /><span>{{ workspace.label }}<small>{{ workspace.model?.configured === false || !workspace.model ? '暂未配置' : workspace.provider }}</small></span></button>
              </div>
              <details class="chat-draft-settings"><summary>草稿设置</summary><ChatDraftRecovery :state="chatDraftRecoveryState" :busy="!draftsReady || pendingDrafts.length > 0 || sending || switchingWorkspace || loadingMessages || Boolean(deletingConversationId)" @toggle="toggleDraftRecovery" /></details>
              <label v-if="!messages.length" class="chat-example-setting">
                <input v-model="showHomeExample" type="checkbox" /> 显示推荐问题
              </label>
              <p v-if="quotaDisplay" :title="quotaDisplay.hint">{{ quotaDisplay.label }}</p>
            </section>
          </details>
          <span id="chat-composer-help" class="composer-key-hint">{{ mobileLayout ? '换行继续写' : 'Enter 发送 · Shift + Enter 换行' }}</span>
          <HoldToTalk compact-entry :scope="`${authStore.user?.id}:${authStore.user?.schoolId}:${userSessionGeneration}:${selectedModelKey}:${activeConversationId}:${isChatRoute}`" :disabled="sending||switchingWorkspace||loadingMessages||attendanceReviewLocked||!isChatRoute||!!draft.trim()" @question="voiceQuestion" @mode="changeVoiceMode" @keyboard="focusKeyboard" />
          <button
            v-if="sending"
            class="send-button"
            type="button"
            aria-label="停止接收回答"
            title="停止接收回答；服务端可能仍在处理，请勿立即重复提交"
            @mousedown="keepComposerFocusOnPress"
            @click="cancelAnswer"
          >
            <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><rect x="6" y="6" width="12" height="12" rx="3" fill="currentColor" /></svg>
          </button>
          <button
            v-else
            v-show="!voiceMode || !!draft.trim()"
            class="send-button"
            type="button"
            aria-label="发送"
            :disabled="sending || checkingInterruptedReply || switchingWorkspace || loadingMessages || chatActionBusy || actionFollowupBusy || Boolean(historyError) || Boolean(deletingConversationId) || !draft.trim()"
            @mousedown="keepComposerFocusOnPress"
            @click="submitPrompt"
          >
            <el-icon><ArrowUp /></el-icon>
          </button>
          </div>
        </div>
        <div role="status"><p v-if="answerNotice" class="answer-notice">{{ answerNotice }}</p></div>
        <button v-if="interruptedReply && !sending" ref="checkReplyButton" type="button" class="work-button interrupted-reply-action"
          :aria-disabled="checkingInterruptedReply || loadingMessages || switchingWorkspace || Boolean(deletingConversationId)"
          @click="recoverInterruptedReply()">{{ checkingInterruptedReply ? '正在核对…' : '核对上次回复' }}</button>
        <ChatDraftRecovery v-if="pendingDrafts.length || draftRecoveryNotice || chatDraftRecoveryState.error" :settings="false" :state="chatDraftRecoveryState" :pending="pendingDrafts" :notice="draftRecoveryNotice"
          :busy="!draftsReady || sending || switchingWorkspace || loadingMessages || Boolean(deletingConversationId)"
          @toggle="toggleDraftRecovery" @restore="restoreChatDraft" @discard="discardRecoveredDrafts" />
      </section>
    </main>
    <section v-if="!isChatRoute" class="workspace-pane workspace-reveal" tabindex="-1" :inert="logoutConfirmVisible || (mobileLayout && (mobileSidebarOpen || sidebarBlocking))" :aria-label="contentTitle">
      <header class="workspace-toolbar">
        <button ref="menuTrigger" class="workspace-menu-button" type="button" :aria-label="mobileLayout ? '打开菜单' : expandedWorkspace ? '展开侧栏' : '收起侧栏'" :aria-expanded="mobileLayout ? mobileSidebarOpen : !expandedWorkspace" aria-controls="campus-sidebar" @click="mobileLayout ? mobileSidebarOpen=true : expandedWorkspace=!expandedWorkspace"><MenuMorphIcon v-if="mobileLayout" :open="mobileSidebarOpen" /><SidebarToggleIcon v-else /></button>
        <span class="workspace-location">{{ contentTitle }}</span>
      </header>
      <div ref="workspaceContent" class="workspace-content" tabindex="-1">
        <div ref="workspaceReminderTarget" class="workspace-reminder-target"></div>
        <RouterView v-slot="{Component}">
          <Transition name="workspace-content" @before-enter="resetWorkspaceScroll" @after-enter="workspaceReady" @enter-cancelled="cancelWorkspaceFocus" @before-leave="cancelWorkspaceFocus" @leave="retireRoutePage" @leave-cancelled="activateRoutePage">
            <div :key="route.name" class="workspace-page"><component :is="Component" /></div>
          </Transition>
        </RouterView>
      </div>
    </section>
    <nav v-if="mobilePrimaryVisible" class="mobile-primary-nav" aria-label="底部导航" data-motion-static :data-active="mobilePrimarySection"
      :inert="logoutConfirmVisible || mobileSidebarOpen || sidebarBlocking"
      @touchstart.stop.passive
      @pointerdown.passive="mobileTabDrag.start" @pointermove.passive="mobileTabDrag.move"
      @pointerup.passive="mobileTabDrag.end" @pointercancel.passive="mobileTabDrag.cancel"
      @pointerleave.passive="mobileTabDrag.cancel" @lostpointercapture.passive="mobileTabDrag.lostCapture" @click.capture="mobileTabDrag.click">
      <span class="mobile-primary-selection" aria-hidden="true"></span>
      <button v-for="item in primaryNavigation" :key="item.name" type="button"
        :data-section="item.name" :aria-label="item.label" :aria-current="mobilePrimarySection === item.name ? 'page' : undefined"
        @click="selectMobileTab(item, $event)">
        <span class="mobile-primary-icon" aria-hidden="true">
          <WorkspaceIcon v-if="item.icon === 'assistant'" mode="standard" />
          <NavigationIcon v-else :name="item.icon" />
        </span>
      </button>
    </nav>
  </div>

  <Teleport to="body">
    <Transition name="contact-modal">
      <div v-if="contactVisible" class="contact-overlay" @mousedown.self="closeContact">
        <section
          class="chat-contact-dialog"
          role="dialog"
          aria-modal="true"
          aria-labelledby="chat-contact-title"
        >
          <button class="contact-close" type="button" aria-label="关闭" @click="closeContact">
            ×
          </button>
          <p class="contact-eyebrow">PRODUCT FEEDBACK</p>
          <h2 id="chat-contact-title">提交意见</h2>
          <p class="contact-description">直接告诉我们哪里需要改进，内容会进入管理员后台。</p>

          <form @submit.prevent="submitContact">
            <div class="contact-grid">
              <input v-model="contactForm.name" maxlength="80" placeholder="你的称呼" />
              <input
                v-model="contactForm.contact"
                maxlength="120"
                placeholder="手机号、邮箱或微信"
              />
            </div>
            <input v-model="contactForm.subject" maxlength="120" placeholder="意见主题" />
            <textarea
              v-model="contactForm.message"
              rows="5"
              maxlength="5000"
              placeholder="请描述问题、建议或希望增加的能力"
            ></textarea>
            <button type="submit" :disabled="contactLoading">
              {{ contactLoading ? '正在提交…' : '提交意见' }}
            </button>
          </form>
          <small>意见仅用于改进产品，不会公开展示。Campus AI 全站无广告。</small>
        </section>
      </div>
    </Transition>

    <Transition name="contact-modal">
      <div
        v-if="logoutConfirmVisible"
        class="contact-overlay"
        @mousedown.self="!logoutBusy && (logoutConfirmVisible = false)"
      >
        <section ref="logoutDialog" class="delete-dialog logout-dialog" role="alertdialog" aria-modal="true" tabindex="-1" aria-labelledby="logout-title" :aria-busy="logoutBusy">
          <button
            class="contact-close"
            type="button"
            aria-label="关闭退出确认"
            :disabled="logoutBusy"
            @click="logoutConfirmVisible = false"
          >
            ×
          </button>
          <h2 id="logout-title">退出 Campthink？</h2>
          <p>退出后需要重新登录才能继续访问历史对话与校园资料。</p>
          <p v-if="logoutError" class="work-error" role="alert">{{ logoutError }}</p>
          <div>
            <button type="button" :disabled="logoutBusy" @click="logoutConfirmVisible = false">取消</button>
            <button type="button" :disabled="logoutBusy" @click="confirmLogout">{{ logoutBusy ? '正在退出…' : '确认退出' }}</button>
          </div>
        </section>
      </div>
    </Transition>

    <Transition name="contact-modal">
      <div
        v-if="pendingDeleteConversation"
        class="contact-overlay"
        @click.self="pendingDeleteConversation = null"
      >
        <section ref="deleteDialog" class="delete-dialog" role="alertdialog" aria-modal="true" aria-labelledby="conversation-delete-title" tabindex="-1">
          <span class="delete-icon"
            ><el-icon><DeleteIcon /></el-icon
          ></span>
          <h2 id="conversation-delete-title">删除这段对话？</h2>
          <p>“{{ pendingDeleteConversation.title || '新对话' }}”及其中的全部消息将永久删除。</p>
          <div>
            <button type="button" @click="pendingDeleteConversation = null">取消</button>
            <button
              type="button"
              :disabled="Boolean(deletingConversationId)"
              @click="confirmDeleteConversation"
            >
              {{ deletingConversationId ? '正在删除…' : '确认删除' }}
            </button>
          </div>
        </section>
      </div>
    </Transition>

  </Teleport>
  <ProDialog v-model="membershipVisible" @present-change="membershipPresent = $event" />
</template>

<style scoped>
.chat-example-setting { display: flex; align-items: center; gap: 8px; min-height: 44px; font-size: .875rem; }
.attendance-answer-text { white-space: pre-wrap; overflow-wrap: anywhere; }
.chat-action-followups{margin-top:16px;font-size:14px;color:var(--assistant-muted,#5d6876)}.chat-action-followups summary{min-height:44px;align-content:center;cursor:pointer}.chat-action-followups ol{padding-left:22px}.chat-action-followups p{font-size:14px;margin:8px 0;overflow-wrap:anywhere}.chat-action-followups li{margin-bottom:14px}
.history-recovery { max-width: 660px; margin: 48px auto; padding: 28px; color: #273344; }
.history-recovery h2 { font-size: 25px; margin: 0 0 16px; }
.history-recovery p { font-size: 16px; line-height: 1.8; color: #596454; overflow-wrap: anywhere; }
.history-recovery button { margin: 8px 12px 0 0; }
.history-load-error { margin: 10px 0; padding: 12px; border: 1px solid #d4dacd; border-radius: 16px; font-size: 14px; color: #52604a; }
.history-load-error p { margin: 0 0 8px; line-height: 1.6; overflow-wrap: anywhere; }
.history-load-error button { min-height: 36px; padding: 6px 10px; border-radius: 12px; background: #fffefa; color: #3544b7; }
.workspace {
  display: grid;
  grid-template-columns: 258px minmax(0, 1fr);
  height: 100svh;
  overflow: hidden;
  background: #fcfcfe;
}

button {
  color: inherit;
  border: 0;
  cursor: pointer;
}

button:focus-visible,
a:focus-visible {
  outline: 2px solid #3075c3;
  outline-offset: 3px;
}

.sidebar {
  display: flex;
  min-height: 0;
  padding: 22px 16px 16px;
  flex-direction: column;
  background: #f4f5f8;
  border-right: 1px solid rgba(29, 29, 31, 0.08);
}

.sidebar-top {
  padding: 0 4px;
}

.brand {
  display: flex;
  gap: 10px;
  align-items: center;
  height: 38px;
  padding: 0 8px;
  font-size: 17px;
  font-weight: 650;
  letter-spacing: -0.02em;
}

.brand-mark {
  display: block;
  flex: 0 0 30px;
  width: 30px;
  height: 26px;
  object-fit: contain;
  filter: none;
}

.brand-copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.brand-copy strong {
  font-size: 16px;
  font-weight: 650;
  line-height: 1.05;
}

.brand-copy small {
  max-width: 180px;
  margin-top: 4px;
  overflow: hidden;
  color: #86868b;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.02em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.compose-button {
  display: flex;
  gap: 9px;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 42px;
  margin-top: 18px;
  color: #fff;
  font-size: 14px;
  font-weight: 600;
  background: #1d1d1f;
  border-radius: 12px;
  transition:
    transform 180ms ease,
    background 180ms ease;
}

.compose-button:hover {
  background: #000;
  transform: translateY(-1px);
}

.sidebar-nav {
  min-height: 0;
  margin-top: 28px;
  flex: 1;
  overflow: hidden;
}

.nav-label {
  margin: 0 12px 8px;
  color: #696e79;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
}

.recent-label {
  margin-top: 26px;
}

.history-search {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  margin: 0 4px 10px;
  padding: 0 10px;
  border: 1px solid #e1e4eb;
  border-radius: 10px;
  color: #6e7380;
  background: #fff;
  transition: border-color 180ms ease, box-shadow 180ms ease;
}

.history-search:focus-within {
  border-color: #6c9cda;
  box-shadow: 0 0 0 3px rgba(35, 102, 188, 0.1);
}

.history-search .el-icon { flex: none; font-size: 15px; }
.history-search input {
  min-width: 0;
  width: 100%;
  border: 0;
  outline: 0;
  color: #1d2636;
  background: transparent;
  font: inherit;
  font-size: 12px;
}
.history-search input::placeholder { color: #737b89; }
.history-search input::-webkit-search-cancel-button { cursor: pointer; }
.history-search kbd {
  flex: none;
  color: #858b96;
  font-family: inherit;
  font-size: 10px;
  line-height: 1.2;
  white-space: nowrap;
}

.nav-item,
.conversation-item {
  display: flex;
  gap: 11px;
  align-items: center;
  width: 100%;
  height: 42px;
  margin: 2px 0;
  padding: 0 12px;
  color: #424245;
  font-size: 14px;
  text-align: left;
  background: transparent;
  border-radius: 11px;
  transition:
    background 160ms ease,
    color 160ms ease;
}

.nav-item:hover,
.nav-item.active,
.conversation-row:hover .conversation-item,
.conversation-row.active .conversation-item {
  color: #1d1d1f;
  background: rgba(255, 255, 255, 0.9);
  box-shadow: 0 1px 5px rgba(0, 0, 0, 0.04);
}

.nav-item .workspace-icon,
.nav-item .navigation-icon {
  width: 18px;
  height: 18px;
}

.membership-entry small {
  margin-left: auto;
  padding: 3px 6px;
  color: #38608d;
  font-size: 8px;
  font-weight: 700;
  letter-spacing: 0.04em;
  background: #e8eef6;
  border-radius: 999px;
}

.conversation-list {
  max-height: calc(100svh - 398px);
  overflow-y: auto;
  scrollbar-width: none;
}

.conversation-list::-webkit-scrollbar {
  display: none;
}

.conversation-item {
  padding-right: 38px;
  color: #6e6e73;
  font-size: 12px;
}

.conversation-row {
  position: relative;
}

.conversation-delete {
  position: absolute;
  top: 50%;
  right: 7px;
  display: grid;
  width: 28px;
  height: 28px;
  color: #86868b;
  background: transparent;
  border-radius: 8px;
  opacity: 0;
  place-items: center;
  transform: translateY(-50%) scale(0.9);
  transition:
    opacity 160ms ease,
    color 160ms ease,
    background 160ms ease,
    transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
}

.conversation-row:hover .conversation-delete,
.conversation-row.active .conversation-delete,
.conversation-delete:focus-visible {
  opacity: 1;
  transform: translateY(-50%) scale(1);
}

.conversation-delete:hover {
  color: #d70015;
  background: rgba(215, 0, 21, 0.08);
}

.conversation-item span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sidebar-status {
  display: block;
  padding: 10px 12px;
  color: #6e7380;
  font-size: 11px;
}

.profile {
  display: flex;
  gap: 11px;
  align-items: center;
  width: 100%;
  padding: 10px;
  background: transparent;
  border-radius: 13px;
}

.sidebar-account {
  position: relative;
}

.profile-menu-scrim {
  position: fixed;
  inset: 0;
  padding: 0;
  background: transparent;
  cursor: default;
  z-index: 10;
}

.profile-menu {
  position: absolute;
  bottom: calc(100% + 10px);
  left: 0;
  width: 240px;
  padding: 10px;
  background: rgba(255, 255, 255, 0.94);
  border: 1px solid rgba(29, 29, 31, 0.09);
  border-radius: 18px;
  box-shadow: 0 22px 60px rgba(0, 0, 0, 0.14);
  backdrop-filter: blur(28px) saturate(150%);
  z-index: 11;
}

.profile-menu-user {
  display: flex;
  gap: 11px;
  align-items: center;
  padding: 8px 8px 12px;
}

.profile-menu-user > div {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.profile-menu-user strong {
  overflow: hidden;
  font-size: 15px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.profile-menu-user small {
  margin-top: 3px;
  color: #596551;
  font-size: 14px;
}

.profile-username {
  margin-top: 4px;
  overflow: hidden;
  color: #596551;
  font-size: 14px;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pure-service {
  display: flex;
  gap: 8px;
  align-items: center;
  margin: 0 4px 7px;
  padding: 9px 10px;
  color: #596551;
  font-size: 12px;
  background: #f5f5f7;
  border-radius: 10px;
}

.pure-service i {
  width: 6px;
  height: 6px;
  flex: 0 0 6px;
  background: #30a14e;
  border-radius: 50%;
  box-shadow: 0 0 0 3px rgba(48, 161, 78, 0.1);
}

.profile-entry,
.logout-entry {
  display: flex;
  gap: 10px;
  align-items: center;
  width: 100%;
  min-height: 44px;
  padding: 0 11px;
  color: #d70015;
  font-size: 14px;
  background: transparent;
  border-radius: 10px;
  transition: background 160ms ease;
}

.logout-entry:hover {
  background: rgba(215, 0, 21, 0.07);
}
.profile-entry { color: #344238; }
.profile-entry:hover { background: #edf0e7; }

.profile-menu-enter-active,
.profile-menu-leave-active {
  transition:
    opacity 180ms ease,
    transform 240ms cubic-bezier(0.22, 1, 0.36, 1);
}

.profile-menu-enter-from,
.profile-menu-leave-to {
  opacity: 0;
  transform: translateY(7px) scale(0.97);
}

.profile:hover {
  background: rgba(255, 255, 255, 0.86);
}

.avatar {
  display: grid;
  flex: 0 0 34px;
  width: 34px;
  height: 34px;
  color: #fff;
  font-size: 14px;
  font-weight: 650;
  background: linear-gradient(145deg, #1d1d1f, #626266);
  border-radius: 50%;
  place-items: center;
}

.profile-copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
}

.profile-copy strong {
  max-width: 150px;
  overflow: hidden;
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.profile-copy small {
  margin-top: 2px;
  color: #86868b;
  font-size: 10px;
}

.chat-main {
  position: relative;
  display: flex;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
}

.chat-header {
  position: relative;
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  align-items: center;
  flex: 0 0 64px;
  padding: 0 30px;
  color: #6e6e73;
  font-size: 12px;
  background: rgba(252, 252, 254, 0.94);
  border-bottom: 1px solid #e9ebf0;
  backdrop-filter: blur(14px);
  z-index: 5;
}

.mobile-menu-button,
.mobile-sidebar-mask {
  display: none;
}

.connection-state {
  display: flex;
  gap: 8px;
  align-items: center;
}

.header-center {
  position: relative;
  display: flex;
  align-items: center;
  flex-direction: column;
}

.workspace-switcher {
  position: relative;
  display: grid;
  grid-template-columns: repeat(3, minmax(104px, 1fr));
  gap: 3px;
  align-items: center;
  min-height: 46px;
  padding: 3px;
  background: #f0f2f6;
  border: 1px solid #e2e5ec;
  border-radius: 15px;
}

.workspace-switcher::before {
  content: '';
  position: absolute;
  top: 3px;
  bottom: 3px;
  left: 3px;
  width: calc((100% - 12px) / 3);
  border: 1px solid rgba(48, 117, 195, 0.1);
  border-radius: 11px;
  background: #fff;
  box-shadow: 0 3px 12px rgba(20, 35, 56, 0.1);
  transition: transform 340ms cubic-bezier(0.22, 1, 0.36, 1);
}
.workspace-switcher.is-kimi::before { transform: translateX(calc(100% + 3px)); }
.workspace-switcher.is-glm::before { transform: translateX(calc(200% + 6px)); }

.workspace-switcher button {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: 22px auto;
  grid-template-rows: auto auto;
  column-gap: 7px;
  align-items: center;
  min-width: 0;
  min-height: 40px;
  padding: 5px 10px;
  color: #68686d;
  text-align: left;
  background: transparent;
  border: 1px solid transparent;
  border-radius: 11px;
  transition:
    color 180ms ease,
    background 180ms ease,
    box-shadow 220ms ease;
}

.workspace-switcher button:hover {
  color: #1d1d1f;
  background: rgba(255, 255, 255, 0.58);
}

.workspace-switcher button.active {
  color: #075fb8;
  background: transparent;
}

.workspace-switcher button.unavailable:not(.active) {
  opacity: 0.52;
}

.workspace-switcher .workspace-icon {
  grid-row: 1 / 3;
  display: grid;
  width: 21px;
  height: 21px;
  color: currentColor;
  place-items: center;
}

.workspace-switcher button.active .workspace-icon {
  color: #075fb8;
}

.workspace-switcher span {
  overflow: hidden;
  font-size: 12px;
  font-weight: 680;
  line-height: 1.1;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workspace-switcher small {
  overflow: hidden;
  color: #6f7480;
  font-size: 10px;
  line-height: 1.1;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.source-button {
  display: inline-flex;
  gap: 7px;
  align-items: center;
  justify-self: end;
  padding: 8px 12px;
  color: #424245;
  font-size: 12px;
  background: rgba(255, 255, 255, 0.76);
  border: 1px solid rgba(29, 29, 31, 0.08);
  border-radius: 999px;
  transition:
    border-color 180ms ease,
    background 180ms ease,
    opacity 180ms ease;
}

.source-button .navigation-icon { width: 16px; height: 16px; }

.source-button:hover {
  background: #fff;
  border-color: rgba(48, 117, 195, 0.24);
}

.source-button.muted {
  opacity: 0.5;
  cursor: not-allowed;
}

.message-scroller {
  min-height: 0;
  flex: 1;
  overflow-y: auto;
  overscroll-behavior: contain;
  scroll-behavior: smooth;
}

.welcome {
  width: min(710px, calc(100% - 56px));
  min-height: 100%;
  margin: 0 auto;
  padding: clamp(66px, 11vh, 120px) 0 80px;
  text-align: left;
  animation: workspace-enter 360ms cubic-bezier(0.22, 1, 0.36, 1) both;
}
@keyframes workspace-enter { from { opacity: 0; transform: translateY(9px); } to { opacity: 1; transform: translateY(0); } }

.welcome-heading {
  display: flex;
  gap: 22px;
  align-items: center;
}

.welcome-mode-icon {
  display: grid;
  flex: 0 0 62px;
  width: 62px;
  height: 62px;
  place-items: center;
  color: #1769bd;
  background: #edf4fd;
  border: 1px solid #dbe8f7;
  border-radius: 17px;
}

.welcome-mode-icon .workspace-icon {
  width: 31px;
  height: 31px;
}

.welcome h1 {
  margin: 0;
  font-size: clamp(36px, 4vw, 50px);
  font-weight: 650;
  letter-spacing: -0.04em;
}

.welcome-subtitle {
  margin: 8px 0 0;
  color: #626b79;
  font-size: 15px;
  line-height: 1.55;
}

.suggestion-grid {
  display: grid;
  grid-template-columns: 1fr;
  gap: 0;
  margin-top: 44px;
  border-top: 1px solid #e5e8ee;
}

.suggestion-card {
  position: relative;
  display: flex;
  min-height: 86px;
  padding: 17px 42px 17px 4px;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  text-align: left;
  background: transparent;
  border-bottom: 1px solid #e5e8ee;
  border-radius: 0;
  box-shadow: none;
  transition:
    color 180ms ease,
    background 180ms ease;
}

.suggestion-card:hover {
  color: #075fb8;
  background: #f5f9fe;
}

.suggestion-copy {
  display: flex;
  flex-direction: column;
}

.suggestion-copy strong {
  font-size: 16px;
  font-weight: 650;
}

.suggestion-copy small {
  margin-top: 5px;
  color: #626b79;
  font-size: 12px;
  line-height: 1.45;
}

.card-arrow {
  position: absolute;
  top: 50%;
  right: 10px;
  color: #788393;
  font-size: 14px;
  transform: translateY(-50%);
}

.loading-state {
  display: grid;
  height: 100%;
  color: #86868b;
  font-size: 12px;
  place-content: center;
  text-align: center;
}

.loading-state span {
  width: 28px;
  height: 28px;
  margin: 0 auto;
  border: 2px solid rgba(29, 29, 31, 0.1);
  border-top-color: #1d1d1f;
  border-radius: 50%;
  animation: spin 800ms linear infinite;
}

.message-list {
  width: min(850px, calc(100% - 48px));
  margin: 0 auto;
  padding: 50px 0 70px;
}

.message-row {
  display: flex;
  gap: 14px;
  margin: 0 0 38px;
}

.message-row.user {
  justify-content: flex-end;
}

.assistant-avatar {
  flex: 0 0 30px;
  width: 30px;
  height: 28px;
  margin-top: 21px;
  object-fit: contain;
  box-shadow: none;
}

.message-content {
  max-width: min(720px, 85%);
}

.message-row.user .message-content {
  display: flex;
  align-items: flex-end;
  flex-direction: column;
}

.message-role {
  display: block;
  margin: 0 0 7px;
  color: #a1a1a6;
  font-size: 10px;
  font-weight: 650;
  letter-spacing: 0.05em;
}

.message-content > p {
  margin: 0;
  color: #1d1d1f;
  font-size: 15px;
  line-height: 1.82;
  letter-spacing: -0.01em;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.answer-markdown {
  color: #1d1d1f;
  font-size: 15px;
  line-height: 1.82;
  letter-spacing: -0.01em;
  overflow-wrap: anywhere;
}

.answer-markdown :deep(> :first-child) {
  margin-top: 0;
}

.answer-markdown :deep(> :last-child) {
  margin-bottom: 0;
}

.schedule-response-prose {
  margin-block-end: 20px;
}

.answer-markdown :deep(p) {
  margin: 0 0 14px;
}

.answer-markdown :deep(h1),
.answer-markdown :deep(h2),
.answer-markdown :deep(h3),
.answer-markdown :deep(h4) {
  margin: 24px 0 10px;
  font-weight: 650;
  line-height: 1.3;
  letter-spacing: -0.025em;
}

.answer-markdown :deep(h1) {
  font-size: 24px;
}

.answer-markdown :deep(h2) {
  font-size: 20px;
}

.answer-markdown :deep(h3),
.answer-markdown :deep(h4) {
  font-size: 16px;
}

.answer-markdown :deep(ul),
.answer-markdown :deep(ol) {
  margin: 10px 0 16px;
  padding-left: 22px;
}

.answer-markdown :deep(li) {
  margin: 5px 0;
}

.answer-markdown :deep(a) {
  color: #3075c3;
  text-decoration: none;
}

.answer-markdown :deep(a:hover) {
  text-decoration: underline;
}

.answer-markdown :deep(.inline-answer-citation) {
  white-space: nowrap;
}

.answer-markdown :deep(blockquote) {
  margin: 16px 0;
  padding: 2px 0 2px 16px;
  color: #6e6e73;
  border-left: 1px solid rgba(48, 117, 195, 0.35);
}

.answer-markdown :deep(code) {
  padding: 2px 6px;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 0.88em;
  background: #f2f2f4;
  border-radius: 6px;
}

.answer-markdown :deep(pre) {
  margin: 16px 0;
  padding: 16px;
  overflow-x: auto;
  color: #f5f5f7;
  background: #1d1d1f;
  border-radius: 14px;
}

.answer-markdown :deep(pre code) {
  padding: 0;
  color: inherit;
  background: transparent;
}

.answer-streaming {
  color: #1d1d1f;
  line-height: 1.78;
  white-space: pre-wrap;
}

.answer-interrupted {
  margin: 10px 0;
  padding: 10px 13px;
  border: 1px solid #e7c5a4;
  border-radius: 10px;
  color: #71461b;
  background: #fff8f0;
  font-size: 13px;
  line-height: 1.5;
}

.answer-streaming i {
  display: inline-block;
  width: 2px;
  height: 1.05em;
  margin-left: 3px;
  vertical-align: -0.12em;
  background: #3075c3;
  border-radius: 999px;
  animation: stream-caret 920ms ease-in-out infinite;
}

@keyframes stream-caret {
  0%,
  100% {
    opacity: 0.18;
  }

  50% {
    opacity: 1;
  }
}

.answer-markdown :deep(table) {
  width: 100%;
  margin: 16px 0;
  overflow: hidden;
  font-size: 13px;
  border-collapse: collapse;
  border: 1px solid rgba(29, 29, 31, 0.09);
  border-radius: 12px;
}

.answer-markdown :deep(th),
.answer-markdown :deep(td) {
  padding: 10px 12px;
  text-align: left;
  border-bottom: 1px solid rgba(29, 29, 31, 0.07);
}

.answer-markdown :deep(th) {
  background: #f5f5f7;
  font-weight: 650;
}

.campus-service-result {
  overflow: hidden;
  margin-top: 2px;
  background: #fff;
  border: 1px solid #dce6f2;
  border-radius: 16px;
  box-shadow: 0 6px 24px rgba(30, 58, 96, 0.04);
}

.campus-service-result > header {
  display: flex;
  gap: 11px;
  align-items: center;
  padding: 16px 17px 13px;
}

.service-result-icon {
  display: grid;
  width: 36px;
  height: 36px;
  flex: 0 0 36px;
  color: #1269d3;
  background: #eaf3fd;
  border-radius: 10px;
  place-items: center;
}

.service-result-icon svg {
  width: 19px;
  height: 19px;
  fill: currentColor;
}

.campus-service-result > header > div {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.campus-service-result > header small {
  color: #78889a;
  font-size: 9px;
  font-weight: 750;
  letter-spacing: 0.04em;
}

.campus-service-result > header strong {
  margin-top: 3px;
  overflow: hidden;
  color: #172a42;
  font-size: 13px;
  font-weight: 680;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.service-result-state {
  display: flex;
  gap: 5px;
  align-items: center;
  margin-left: auto;
  padding: 5px 8px;
  flex: 0 0 auto;
  color: #1d7141;
  font-size: 9px;
  font-weight: 650;
  background: rgba(52, 199, 89, 0.09);
  border-radius: 999px;
}

.service-result-state i {
  width: 5px;
  height: 5px;
  background: #34a853;
  border-radius: 50%;
}

.service-result-state.caution {
  color: #946200;
  background: rgba(255, 159, 10, 0.11);
}

.service-result-state.caution i {
  background: #ff9f0a;
}

.campus-service-result > p {
  margin: 0;
  padding: 2px 17px 16px;
  color: #273b52;
  font-size: 13px;
  line-height: 1.7;
}

.service-result-meta {
  display: grid;
  grid-template-columns: 1.15fr 0.9fr 0.9fr;
  margin: 0 17px;
  overflow: hidden;
  background: #f7f9fc;
  border-radius: 10px;
}

.service-result-meta > span {
  display: flex;
  min-width: 0;
  padding: 10px 11px;
  flex-direction: column;
}

.service-result-meta > span + span {
  border-left: 1px solid rgba(25, 89, 166, 0.08);
}

.service-result-meta small {
  color: #8390a0;
  font-size: 8px;
}

.service-result-meta strong {
  margin-top: 4px;
  overflow: hidden;
  color: #30455e;
  font-size: 10px;
  font-weight: 620;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.campus-service-result > footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 13px;
  padding: 11px 17px 13px;
  color: #8692a0;
  font-size: 9px;
  border-top: 1px solid rgba(25, 89, 166, 0.07);
}

.campus-service-result > footer a,
.campus-service-result > footer button {
  display: inline-flex;
  gap: 5px;
  align-items: center;
  padding: 0;
  color: #1269d3;
  font: inherit;
  font-size: 10px;
  font-weight: 650;
  text-decoration: none;
  background: transparent;
}

.service-answer-detail {
  margin-top: 17px;
}

.message-row.user .message-content > p {
  padding: 13px 17px;
  background: #1d1d1f;
  color: #fff;
  border-radius: 20px 20px 5px 20px;
}

.copy-answer {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 28px;
  margin-right: 12px;
  padding: 0 8px;
  color: #4d5a6c;
  background: #f1f4f8;
  border-radius: 8px;
  font-size: 11px;
  transition: color 180ms ease, background 180ms ease;
}

.copy-answer:hover {
  color: #075fb8;
  background: #e8f1fc;
}

.feedback-buttons {
  display: flex;
  gap: 5px;
  align-items: center;
}

.feedback-buttons button {
  display: grid;
  width: 28px;
  height: 28px;
  padding: 0;
  place-items: center;
  color: #86868b;
  background: rgba(245, 245, 247, 0.82);
  border: 1px solid rgba(29, 29, 31, 0.06);
  border-radius: 999px;
  transition:
    color 180ms ease,
    background 180ms ease,
    border-color 180ms ease,
    transform 180ms ease;
}

.feedback-buttons button:hover:not(:disabled) {
  color: #1d1d1f;
  background: #fff;
  border-color: rgba(29, 29, 31, 0.12);
  transform: translateY(-1px);
}

.feedback-buttons button.active {
  color: #3075c3;
  background: rgba(48, 117, 195, 0.09);
  border-color: rgba(48, 117, 195, 0.18);
}

.feedback-buttons button:disabled {
  cursor: wait;
  opacity: 0.5;
}

.feedback-buttons svg {
  width: 14px;
  height: 14px;
  fill: currentColor;
}

.feedback-buttons small {
  margin-left: 3px;
  color: #86868b;
  font-size: 9px;
}

.feedback-detail {
  display: flex;
  gap: 8px;
  max-width: 460px;
  margin-top: 8px;
}

.feedback-detail input {
  min-width: 0;
  flex: 1;
  padding: 9px 12px;
  color: #1d1d1f;
  font: inherit;
  font-size: 11px;
  background: rgba(245, 245, 247, 0.86);
  border: 1px solid transparent;
  border-radius: 11px;
  outline: none;
  transition:
    background 180ms ease,
    border-color 180ms ease,
    box-shadow 180ms ease;
}

.feedback-detail input:focus {
  background: #fff;
  border-color: rgba(48, 117, 195, 0.38);
  box-shadow: 0 0 0 3px rgba(48, 117, 195, 0.08);
}

.feedback-detail button {
  padding: 8px 12px;
  color: #fff;
  font-size: 10px;
  font-weight: 650;
  background: #1d1d1f;
  border-radius: 10px;
}

.feedback-detail-enter-active,
.feedback-detail-leave-active {
  transition:
    opacity 200ms ease,
    transform 200ms ease;
}

.feedback-detail-enter-from,
.feedback-detail-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

.knowledge-gap {
  display: flex;
  gap: 18px;
  align-items: center;
  justify-content: space-between;
  margin-top: 20px;
  padding: 13px 14px;
  background: rgba(245, 245, 247, 0.78);
  border: 1px solid rgba(29, 29, 31, 0.07);
  border-radius: 14px;
}

.knowledge-gap > div {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.knowledge-gap strong {
  font-size: 11px;
  font-weight: 650;
}

.knowledge-gap span {
  margin-top: 3px;
  color: #86868b;
  font-size: 10px;
  line-height: 1.4;
}

.knowledge-gap button {
  flex: 0 0 auto;
  padding: 7px 10px;
  color: #3075c3;
  font-size: 10px;
  font-weight: 650;
  background: rgba(48, 117, 195, 0.08);
  border-radius: 999px;
  transition:
    background 180ms ease,
    transform 180ms ease;
}

.knowledge-gap button:hover {
  background: rgba(48, 117, 195, 0.13);
  transform: translateY(-1px);
}

.knowledge-gap .submission-status {
  flex: 0 0 auto;
  margin: 0;
  padding: 7px 10px;
  color: #248a3d;
  font-size: 10px;
  font-weight: 650;
  background: rgba(52, 199, 89, 0.1);
  border-radius: 999px;
}

.contribution-form {
  margin-top: 10px;
  padding: 16px;
  background: rgba(255, 255, 255, 0.86);
  border: 1px solid rgba(48, 117, 195, 0.14);
  border-radius: 16px;
  box-shadow: 0 12px 34px rgba(20, 54, 92, 0.07);
}

.contribution-heading,
.contribution-actions {
  display: flex;
  gap: 16px;
  align-items: center;
  justify-content: space-between;
}

.contribution-heading > div {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.contribution-heading strong {
  font-size: 12px;
  font-weight: 650;
}

.contribution-heading span {
  margin-top: 4px;
  overflow: hidden;
  color: #86868b;
  font-size: 10px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.contribution-heading > button {
  flex: 0 0 auto;
  padding: 5px 8px;
  color: #86868b;
  font-size: 10px;
  background: transparent;
}

.contribution-form textarea,
.contribution-form input {
  width: 100%;
  margin-top: 12px;
  padding: 12px 13px;
  color: #1d1d1f;
  font-size: 12px;
  line-height: 1.55;
  background: #f5f5f7;
  border: 1px solid transparent;
  border-radius: 12px;
  outline: none;
  transition:
    background 180ms ease,
    border-color 180ms ease,
    box-shadow 180ms ease;
}

.contribution-form textarea {
  min-height: 104px;
  resize: vertical;
}

.contribution-form textarea:focus,
.contribution-form input:focus {
  background: #fff;
  border-color: rgba(48, 117, 195, 0.5);
  box-shadow: 0 0 0 4px rgba(48, 117, 195, 0.08);
}

.contribution-actions {
  margin-top: 12px;
}

.contribution-actions > span {
  color: #a1a1a6;
  font-size: 9px;
}

.contribution-actions > button {
  flex: 0 0 auto;
  padding: 8px 13px;
  color: #fff;
  font-size: 10px;
  font-weight: 650;
  background: #1d1d1f;
  border-radius: 999px;
  transition:
    background 180ms ease,
    transform 180ms ease,
    opacity 180ms ease;
}

.contribution-actions > button:hover:not(:disabled) {
  background: #3075c3;
  transform: translateY(-1px);
}

.contribution-actions > button:disabled {
  cursor: default;
  opacity: 0.5;
}

.contribution-enter-active,
.contribution-leave-active {
  overflow: hidden;
  transition:
    opacity 260ms ease,
    transform 420ms cubic-bezier(0.22, 1, 0.36, 1);
}

.contribution-enter-from,
.contribution-leave-to {
  opacity: 0;
  transform: translateY(-8px) scale(0.985);
}

.source-panel-header {
  display: flex;
  gap: 10px;
  align-items: center;
}

.source-panel-mark {
  display: grid;
  width: 34px;
  height: 34px;
  flex: 0 0 34px;
  color: #345b7c;
  background: #eaf1f7;
  border-radius: 10px;
  place-items: center;
}

.source-panel-mark svg {
  width: 19px;
  height: 19px;
  fill: currentColor;
}

.source-panel-header > div {
  display: flex;
  min-width: 0;
  flex-direction: column;
}

.source-panel-header small {
  color: #738084;
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.12em;
}

.source-panel-header strong {
  margin-top: 3px;
  color: #173643;
  font-size: 13px;
  font-weight: 680;
}

.source-count {
  margin-left: auto;
  padding: 5px 8px;
  color: #51666d;
  font-size: 9px;
  font-weight: 650;
  background: rgba(255, 255, 255, 0.72);
  border: 1px solid rgba(20, 62, 80, 0.07);
  border-radius: 999px;
}

.source-summary-grid {
  display: grid;
  grid-template-columns: 1.2fr 0.9fr 0.9fr;
  overflow: hidden;
  background: #fff;
  border: 1px solid #e7ecf1;
  border-radius: 10px;
}

.source-summary-grid > div {
  display: flex;
  min-width: 0;
  padding: 11px 12px;
  flex-direction: column;
}

.source-summary-grid > div + div {
  border-left: 1px solid rgba(20, 62, 80, 0.07);
}

.source-summary-grid small {
  color: #8a9497;
  font-size: 9px;
}

.source-summary-grid strong {
  margin-top: 4px;
  overflow: hidden;
  color: #344b54;
  font-size: 11px;
  font-weight: 620;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.source-panel-actions {
  display: flex;
  gap: 8px;
  align-items: center;
}

.source-panel-actions button,
.source-panel-actions a {
  padding: 7px 10px;
  color: #244754;
  font: inherit;
  font-size: 10px;
  font-weight: 650;
  text-decoration: none;
  background: #fff;
  border: 1px solid #dfe7ee;
  border-radius: 9px;
  transition:
    background 180ms ease,
    transform 180ms ease;
}

.source-panel-actions button:hover,
.source-panel-actions a:hover {
  background: #fff;
  transform: translateY(-1px);
}

.source-reference-list {
  display: grid;
  gap: 6px;
  padding-top: 3px;
  border-top: 1px solid rgba(20, 62, 80, 0.07);
}

.source-reference-list a,
.source-reference-list > div {
  display: flex;
  gap: 8px;
  align-items: center;
  min-width: 0;
  color: #53666d;
  font-size: 10px;
  text-decoration: none;
}

.source-reference-list span {
  display: grid;
  width: 18px;
  height: 18px;
  flex: 0 0 18px;
  color: #fff;
  font-size: 8px;
  background: #557b84;
  border-radius: 6px;
  place-items: center;
}

.source-reference-list strong {
  overflow: hidden;
  font-weight: 560;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.thinking {
  display: flex;
  gap: 5px;
  align-items: center;
  min-height: 34px;
  color: #86868b;
  font-size: 11px;
}

.thinking i {
  width: 5px;
  height: 5px;
  background: #86868b;
  border-radius: 50%;
  animation: thinking 1.25s ease-in-out infinite;
}

.thinking i:nth-child(2) {
  animation-delay: 140ms;
}

.thinking i:nth-child(3) {
  margin-right: 5px;
  animation-delay: 280ms;
}

.composer-wrap {
  flex: 0 0 auto;
  padding: 16px 32px 18px;
  background: linear-gradient(180deg, rgba(251, 251, 253, 0), #fbfbfd 26%);
  z-index: 4;
}

.chat-reminder-target {
  inline-size: min(760px, 100%);
  margin-inline: auto;
}
.workspace-reminder-target {
  inline-size: min(760px, calc(100% - 28px));
  margin-inline: auto;
}

.composer {
  display: flex;
  gap: 14px;
  align-items: flex-end;
  width: min(790px, 100%);
  min-height: 62px;
  margin: 0 auto;
  padding: 9px 10px 9px 22px;
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid rgba(29, 29, 31, 0.1);
  border-radius: 24px;
  box-shadow: 0 14px 44px rgba(0, 0, 0, 0.08);
  backdrop-filter: blur(22px) saturate(150%);
  transition:
    border-color 180ms ease,
    box-shadow 180ms ease,
    opacity 180ms ease;
}

.composer:focus-within {
  border-color: rgba(48, 117, 195, 0.42);
  box-shadow: 0 16px 48px rgba(48, 117, 195, 0.1);
}

.composer.disabled {
  opacity: 0.72;
}

.composer textarea {
  min-width: 0;
  height: 38px;
  max-height: 138px;
  overflow-y: hidden;
  padding: 7px 0;
  flex: 1;
  resize: none;
  color: #1d1d1f;
  font-size: 15px;
  line-height: 1.5;
  background: transparent;
  border: 0;
  outline: 0;
}

.composer textarea::placeholder {
  color: #a1a1a6;
}

.send-button {
  display: grid;
  flex: 0 0 42px;
  width: 42px;
  height: 42px;
  color: #fff;
  font-size: 18px;
  background: #1d1d1f;
  border-radius: 50%;
  place-items: center;
  transition:
    transform 180ms ease,
    background 180ms ease,
    opacity 180ms ease;
}

.send-button:hover:not(:disabled) {
  background: #3075c3;
  transform: scale(1.04);
}

.send-button:disabled {
  cursor: default;
  opacity: 0.42;
}

.composer-meta {
  display: flex;
  gap: 18px;
  justify-content: center;
  margin: 9px 0 0;
  color: #a1a1a6;
  font-size: 10px;
  text-align: center;
}

.answer-notice {
  width: min(790px, 100%);
  margin: 10px auto 0;
  color: #515d51;
  font-size: 14px;
  line-height: 1.55;
  overflow-wrap: anywhere;
}

.interrupted-reply-action {
  min-height: 44px;
  margin-top: 4px;
  font-size: 13px;
}
.interrupted-reply-action[aria-disabled="true"] { opacity: .62; cursor: default; }

.jump-latest {
  position: absolute;
  right: 28px;
  bottom: 112px;
  display: inline-flex;
  gap: 7px;
  align-items: center;
  padding: 9px 13px;
  color: #1d1d1f;
  font-size: 11px;
  font-weight: 600;
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid rgba(29, 29, 31, 0.09);
  border-radius: 999px;
  box-shadow: 0 9px 30px rgba(0, 0, 0, 0.11);
  backdrop-filter: blur(18px);
  z-index: 6;
}

.jump-enter-active,
.jump-leave-active {
  transition:
    opacity 220ms ease,
    transform 300ms cubic-bezier(0.22, 1, 0.36, 1);
}

.jump-enter-from,
.jump-leave-to {
  opacity: 0;
  transform: translateY(9px);
}

.contact-overlay {
  position: fixed;
  inset: 0;
  display: grid;
  padding: 20px;
  overflow-y: auto;
  background: rgba(15, 15, 17, 0.52);
  backdrop-filter: blur(22px) saturate(125%);
  place-items: center;
  z-index: 999;
}

.chat-contact-dialog {
  position: relative;
  width: min(620px, 100%);
  max-height: calc(100svh - 40px);
  padding: 48px 52px 40px;
  overflow-y: auto;
  background:
    radial-gradient(circle at 100% 0%, rgba(10, 132, 255, 0.1), transparent 36%),
    rgba(255, 255, 255, 0.98);
  border: 1px solid rgba(255, 255, 255, 0.76);
  border-radius: 28px;
  box-shadow: 0 45px 130px rgba(0, 0, 0, 0.28);
}

.contact-close {
  position: absolute;
  top: 17px;
  right: 17px;
  display: grid;
  width: 34px;
  height: 34px;
  color: #6e6e73;
  font-size: 20px;
  line-height: 1;
  background: rgba(118, 118, 128, 0.1);
  border-radius: 50%;
  place-items: center;
}

.contact-eyebrow {
  margin: 0 0 12px;
  color: #3075c3;
  font-size: 9px;
  font-weight: 750;
  letter-spacing: 0.17em;
}

.chat-contact-dialog h2 {
  margin: 0;
  font-size: 40px;
  font-weight: 650;
  letter-spacing: -0.055em;
}

.contact-description {
  margin: 10px 0 26px;
  color: #6e6e73;
  font-size: 13px;
  line-height: 1.65;
}

.chat-contact-dialog form {
  display: grid;
  gap: 11px;
}

.contact-grid {
  display: grid;
  grid-template-columns: 0.8fr 1.2fr;
  gap: 11px;
}

.chat-contact-dialog input,
.chat-contact-dialog textarea {
  width: 100%;
  padding: 0 15px;
  color: #1d1d1f;
  font: inherit;
  font-size: 13px;
  background: #f5f5f7;
  border: 1px solid transparent;
  border-radius: 13px;
  outline: none;
  box-sizing: border-box;
  transition:
    background 180ms ease,
    border-color 180ms ease,
    box-shadow 180ms ease;
}

.chat-contact-dialog input {
  height: 50px;
}

.chat-contact-dialog textarea {
  min-height: 128px;
  padding-top: 14px;
  resize: none;
  line-height: 1.6;
}

.chat-contact-dialog input:focus,
.chat-contact-dialog textarea:focus {
  background: #fff;
  border-color: #3075c3;
  box-shadow: 0 0 0 4px rgba(48, 117, 195, 0.1);
}

.chat-contact-dialog form > button {
  min-height: 50px;
  margin-top: 3px;
  color: #fff;
  font-size: 13px;
  font-weight: 650;
  background: #1d1d1f;
  border-radius: 999px;
}

.chat-contact-dialog form > button:disabled {
  cursor: wait;
  opacity: 0.55;
}

.chat-contact-dialog > small {
  display: block;
  margin-top: 15px;
  color: #a1a1a6;
  font-size: 9px;
  text-align: center;
}

.delete-dialog {
  width: min(430px, 100%);
  padding: 38px 38px 32px;
  color: #1d1d1f;
  text-align: center;
  background: rgba(255, 255, 255, 0.98);
  border: 1px solid rgba(255, 255, 255, 0.76);
  border-radius: 26px;
  box-shadow: 0 45px 130px rgba(0, 0, 0, 0.28);
}

.delete-icon {
  display: grid;
  width: 48px;
  height: 48px;
  margin: 0 auto 20px;
  color: #d70015;
  font-size: 20px;
  background: rgba(215, 0, 21, 0.08);
  border-radius: 50%;
  place-items: center;
}

.delete-dialog h2 {
  margin: 0;
  font-size: 25px;
  font-weight: 650;
  letter-spacing: -0.04em;
}

.delete-dialog p {
  margin: 12px 0 26px;
  color: #6e6e73;
  font-size: 13px;
  line-height: 1.65;
}

.delete-dialog > div {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.delete-dialog button {
  min-height: 44px;
  font-size: 12px;
  font-weight: 650;
  background: #ededf0;
  border-radius: 999px;
}

.delete-dialog button:last-child {
  color: #fff;
  background: #d70015;
}

.delete-dialog .contact-close {
  top: 16px;
  right: 16px;
  width: 32px;
  height: 32px;
  min-height: 32px;
  padding: 0;
  color: #6e6e73;
  font-size: 19px;
  font-weight: 400;
  background: rgba(118, 118, 128, 0.1);
  border-radius: 50%;
}

.logout-dialog {
  position: relative;
  padding-top: 48px;
}
.logout-dialog:focus { outline: none; }
.delete-dialog.logout-dialog p { font-size: 15px; color: #596457; }
.delete-dialog.logout-dialog p.work-error { color: #933c2c; }
.delete-dialog.logout-dialog > div button { font-size: 15px; min-height: 46px; }
.delete-dialog.logout-dialog > div button:last-child { background: #3547e1; }

.delete-dialog button:disabled {
  cursor: wait;
  opacity: 0.55;
}

.contact-modal-enter-active,
.contact-modal-leave-active {
  transition: opacity 200ms ease;
}

.contact-modal-enter-active .chat-contact-dialog,
.contact-modal-leave-active .chat-contact-dialog,
.contact-modal-enter-active .delete-dialog,
.contact-modal-leave-active .delete-dialog,
.contact-modal-enter-active .membership-dialog,
.contact-modal-leave-active .membership-dialog {
  transition:
    opacity 320ms ease,
    transform 460ms cubic-bezier(0.22, 1, 0.36, 1);
}

.contact-modal-enter-from,
.contact-modal-leave-to,
.contact-modal-enter-from .chat-contact-dialog,
.contact-modal-leave-to .chat-contact-dialog,
.contact-modal-enter-from .delete-dialog,
.contact-modal-leave-to .delete-dialog,
.contact-modal-enter-from .membership-dialog,
.contact-modal-leave-to .membership-dialog {
  opacity: 0;
}

.contact-modal-enter-from .chat-contact-dialog,
.contact-modal-enter-from .delete-dialog,
.contact-modal-enter-from .membership-dialog {
  transform: translateY(28px) scale(0.96);
}

.contact-modal-leave-to .chat-contact-dialog,
.contact-modal-leave-to .delete-dialog,
.contact-modal-leave-to .membership-dialog {
  transform: translateY(14px) scale(0.98);
}

@keyframes pulse-orb {
  0%,
  100% {
    transform: translateY(0) rotate(0deg);
  }
  50% {
    border-radius: 54% 46% 58% 42%;
    transform: translateY(-5px) rotate(8deg);
  }
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

@keyframes thinking {
  0%,
  60%,
  100% {
    opacity: 0.35;
    transform: translateY(0);
  }
  30% {
    opacity: 1;
    transform: translateY(-4px);
  }
}

@media (prefers-reduced-motion: reduce) {
  .welcome { animation: none; }
  .workspace-switcher::before { transition: none; }
  .thinking i,
  .loading-state span {
    animation: none;
  }

  .message-scroller {
    scroll-behavior: auto;
  }
}

@media (max-width: 960px) {
  .workspace {
    display: block;
  }

  .sidebar {
    position: fixed;
    inset: 0 auto 0 0;
    display: flex;
    width: min(286px, calc(100vw - 48px));
    padding: 22px 16px 16px;
    transform: translateX(-105%);
    transition: transform 300ms cubic-bezier(0.22, 1, 0.36, 1);
    z-index: 30;
  }

  .sidebar.mobile-open {
    transform: translateX(0);
  }

  .sidebar .brand,
  .sidebar .compose-button,
  .sidebar .nav-item,
  .sidebar .profile {
    justify-content: flex-start;
  }

  .sidebar .compose-button span,
  .sidebar .nav-item span,
  .sidebar .conversation-item span {
    display: inline;
  }

  .sidebar .brand-copy {
    display: flex;
  }

  .sidebar .nav-label,
  .sidebar .sidebar-status {
    display: block;
  }

  .sidebar .membership-entry small {
    display: inline;
  }

  .sidebar .profile-copy {
    display: flex;
  }

  .sidebar .profile-menu {
    right: 0;
    width: auto;
  }

  .sidebar .compose-button {
    width: 100%;
  }

  .sidebar .conversation-item {
    justify-content: flex-start;
    padding: 0 38px 0 12px;
  }

  .sidebar .conversation-delete {
    display: grid;
  }

  .mobile-sidebar-mask {
    position: fixed;
    inset: 0;
    display: block;
    background: rgba(15, 15, 17, 0.35);
    border-radius: 0;
    backdrop-filter: none;
    z-index: 25;
  }

  .sidebar-mask-enter-active,
  .sidebar-mask-leave-active {
    transition: opacity 280ms ease;
  }

  .sidebar-mask-enter-from,
  .sidebar-mask-leave-to {
    opacity: 0;
  }

  .chat-main {
    height: 100svh;
  }

  .chat-header {
    grid-template-columns: auto 1fr auto;
    height: 56px;
    padding: 0 15px;
  }

  .mobile-menu-button {
    display: grid;
    width: 34px;
    height: 34px;
    padding: 0;
    color: #515154;
    background: transparent;
    place-items: center;
  }

  .connection-state {
    display: none;
  }

  .connection-state span:last-child,
  .source-button span {
    display: none;
  }

  .header-center {
    position: absolute;
    left: 50%;
    transform: translateX(-50%);
  }

  .workspace-switcher {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    width: min(250px, calc(100vw - 112px));
    min-height: 40px;
  }

  .workspace-switcher button {
    grid-template-columns: 18px auto;
    min-height: 34px;
    padding: 5px 6px;
  }

  .workspace-switcher .workspace-icon {
    width: 18px;
    height: 18px;
  }

  .workspace-switcher span {
    font-size: 11px;
  }

  .workspace-switcher small {
    display: none;
  }

  .source-button {
    padding: 8px;
  }

  .membership-dialog {
    padding: 40px 24px 28px;
    border-radius: 24px;
  }

  .welcome {
    width: calc(100% - 32px);
    padding: 42px 0 50px;
  }

  .welcome h1 {
    font-size: clamp(30px, 5vw, 38px);
  }

  .welcome-subtitle {
    font-size: 14px;
  }

  .suggestion-grid {
    margin-top: 30px;
  }

  .message-list {
    width: calc(100% - 28px);
    padding: 32px 0 48px;
  }

  .message-content {
    max-width: 88%;
  }

  .source-summary-grid {
    grid-template-columns: 1fr;
  }

  .service-result-meta {
    grid-template-columns: 1fr;
  }

  .service-result-meta > span + span {
    border-top: 1px solid rgba(25, 89, 166, 0.08);
    border-left: 0;
  }

  .campus-service-result > footer {
    gap: 10px;
    align-items: flex-start;
    flex-direction: column;
  }

  .source-summary-grid > div + div {
    border-top: 1px solid rgba(20, 62, 80, 0.07);
    border-left: 0;
  }

  .source-panel-actions {
    flex-wrap: wrap;
  }

  .knowledge-gap,
  .contribution-actions {
    align-items: flex-start;
    flex-direction: column;
  }

  .knowledge-gap button,
  .knowledge-gap .submission-status,
  .contribution-actions > button {
    align-self: flex-end;
  }

  .composer-wrap {
    padding: 12px 12px 10px;
  }

  .composer-wrap > .composer-meta {
    display: none;
  }

  .jump-latest {
    right: 14px;
    bottom: 90px;
  }

  .contact-overlay {
    padding: 12px;
  }

  .chat-contact-dialog {
    padding: 44px 20px 28px;
    border-radius: 24px;
  }

  .chat-contact-dialog h2 {
    font-size: 34px;
  }

  .contact-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 600px) {
  .welcome-heading {
    gap: 14px;
    align-items: flex-start;
  }

  .welcome-mode-icon {
    width: 48px;
    height: 48px;
    flex-basis: 48px;
    border-radius: 14px;
  }

  .welcome-mode-icon .workspace-icon {
    width: 25px;
    height: 25px;
  }

  .welcome-heading > div { min-width: 0; }
  .welcome h1 { font-size: 30px; overflow-wrap: anywhere; }
  .suggestion-card { min-height: 82px; }
}

/* Conversation surfaces: the outgoing bubble carries the color, not the whole page. */
.workspace { background:#eef1f6; }
.sidebar { background:radial-gradient(ellipse at 0 95%,#dfe9f680,transparent 55%),radial-gradient(ellipse at 100% 65%,#e9dfeb70,transparent 50%),#e9edf2; border-right:1px solid #d8dee7; }
.sidebar .nav-item.active,.sidebar .conversation-row.active { color:#23364b; background:#d8dfe9; box-shadow:inset 0 1px 0 #ffffff70; }
.sidebar .nav-item:hover,.sidebar .conversation-row:hover { background:#dde3ec; }
.sidebar .history-search { background:#ffffff80; border-color:#d5dde7; }
.chat-main { background:#f8f9fc; }
.chat-header { border-bottom:1px solid #ebedf2; background:#ffffffed; backdrop-filter:blur(18px); -webkit-backdrop-filter:blur(18px); }
.message-scroller { background:#f8f9fc; scrollbar-color:#c8d4e6 transparent; scrollbar-width:thin; }
.message-list { width:min(780px,calc(100% - 48px)); padding-top:58px; }
.message-row { gap:11px; margin-bottom:29px; animation:conversation-appear .42s cubic-bezier(.22,1,.36,1) both; }
.message-content { max-width:min(650px,84%); }
.message-role { margin:0 0 6px 5px; color:#737f90; font-size:11px; font-weight:600; letter-spacing:0; }
.message-row.user .message-role { margin-right:7px; }
.message-row.user .message-content > p { max-width:100%; padding:11px 16px 12px; border-radius:19px 19px 5px 19px; color:#fff; background:#0b76e8; box-shadow:0 5px 16px #075cb323; font-size:15px; line-height:1.62; }
.message-row.assistant .message-content { padding:0 0 0 1px; }
.assistant-avatar { width:28px; flex-basis:28px; margin-top:22px; }
.answer-markdown,.answer-streaming { color:#273142; font-size:15px; line-height:1.72; }
.answer-bubble { min-width:64px; padding:16px 20px; border:1px solid #e1e5ec; border-radius:5px 22px 22px 22px; background:#fff; box-shadow:0 2px 3px #24365004,0 6px 20px #24365005; overflow-wrap:anywhere; }
.answer-bubble .answer-markdown :deep(> :first-child) { margin-top:0; }
.answer-bubble .answer-markdown :deep(> :last-child) { margin-bottom:0; }
.answer-bubble .campus-service-result { margin:0; border:0; background:transparent; box-shadow:none; }
.answer-bubble .service-answer-detail { margin-top:14px; }
.answer-bubble .answer-streaming { margin:0; }
.typing-indicator { display:flex; align-items:center; gap:5px; min-height:24px; padding:0 3px; }
.typing-indicator b { width:6px; height:6px; border-radius:50%; background:#8091aa; animation:typing-pulse 1.2s ease-in-out infinite; }
.typing-indicator b:nth-child(2) { animation-delay:120ms; }
.typing-indicator b:nth-child(3) { animation-delay:240ms; }
.thinking-bubble { display:flex; align-items:center; gap:12px; color:#64748b; font-size:12px; }
@keyframes typing-pulse { 0%,65%,100% { opacity:.45; transform:translateY(0); } 30% { opacity:1; transform:translateY(-3px); } }
@media (prefers-reduced-motion:reduce) { .typing-indicator b { animation:none; } }
.answer-markdown :deep(p) { margin-bottom:12px; }
.answer-markdown :deep(h1),.answer-markdown :deep(h2),.answer-markdown :deep(h3) { color:#171d2a; }
.answer-markdown :deep(blockquote) { border-left:1px solid #b5cceb; color:#526273; }
.is-sources-only .answer-markdown :deep(blockquote) {
  margin-block-start: 12px;
  padding: 0 0 0 12px;
  color: inherit;
}
.is-sources-only .answer-markdown :deep(blockquote p:not(:last-child)) { margin-bottom: 6px; }
.is-sources-only .answer-markdown :deep(blockquote p:last-child) { margin-bottom: 0; }
.answer-markdown :deep(pre) { border-radius:15px; }
.composer-wrap { padding:16px 28px 20px; background:linear-gradient(180deg,#f8f9fc00,#f8f9fc 30%); }
.composer { border:1px solid #d9e0eb; border-radius:24px; background:#fff; box-shadow:0 8px 28px #233b6010,inset 0 1px 0 #fff; }
.composer:focus-within { background:#fff; border-color:#8ebbf0; box-shadow:0 14px 36px #2363a71f,0 0 0 3px #0b76e814; }
.send-button { background:#0b76e8; }
.send-button:hover:not(:disabled) { background:#005fc6; }
.composer-meta { color:#768293; font-size:11px; }
.knowledge-gap { gap:12px; margin-top:14px; padding:10px 0 0; border:0; border-top:1px solid #edf1f5; border-radius:0; background:transparent; }
.knowledge-gap strong { color:#657487; font-size:11px; font-weight:600; }
.knowledge-gap span { color:#8792a1; }
.knowledge-gap button { padding:6px 0; border-radius:0; background:transparent; }
.knowledge-gap button:hover { background:transparent; text-decoration:underline; }
@keyframes conversation-appear { from { opacity:0; transform:translateY(12px); } to { opacity:1; transform:translateY(0); } }
@media (max-width:760px) { .chat-header { grid-template-columns:auto 1fr; }.message-list { width:calc(100% - 28px); padding-top:30px; }.message-row { margin-bottom:24px; }.message-content { max-width:calc(100% - 39px); }.answer-bubble { padding:13px 15px; border-radius:5px 18px 18px 18px; }.composer-wrap { padding:11px 12px 14px; }.composer textarea { font-size:16px; } }
@media (prefers-reduced-motion:reduce) { .message-row { animation:none; } }
.attendance-identity-action,.attendance-record-link{display:inline-flex;align-items:center;min-block-size:44px;margin-top:8px;color:var(--assistant-accent,#245bba);text-underline-offset:4px}
.attendance-record-link:focus-visible{outline:2px solid currentColor;outline-offset:2px}
.night-answer-links { display: flex; flex-wrap: wrap; column-gap: 1rem; }
</style>

<style scoped>
.answer-explanation{margin-top:8px;max-width:70ch;color:#425773}
.answer-explanation summary{min-height:44px;align-content:center;padding-inline:3px;color:#315681;font-size:13px;cursor:pointer}
.answer-explanation summary:focus-visible{outline:2px solid currentColor;outline-offset:3px}
.course-absence-evidence ul { padding: 0; margin: 0; list-style: none; }
.course-absence-evidence li {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  column-gap: 10px;
  padding: 6px 3px;
  border-block-start: 1px solid var(--page-line, #e2e7ed);
  font-size: .84rem;
  font-variant-numeric: tabular-nums;
}
.course-absence-evidence li strong { min-inline-size: 0; overflow-wrap: break-word; }
.course-absence-evidence li span { margin-inline-start: auto; }
.course-absence-evidence p { margin: 7px 3px 2px; font-size: .82rem; }
.course-assessment-sources { margin: 10px 0 0; padding: 0; list-style: none; }
.course-assessment-sources a {
  display: block;
  min-block-size: 44px;
  align-content: center;
  border-block-start: 1px solid var(--page-line, #e2e7ed);
  color: var(--assistant-accent, #315681);
  font-size: .84rem;
  overflow-wrap: break-word;
  padding-block: 5px;
  text-underline-offset: 3px;
}
.course-assessment-sources a:focus-visible { outline: 2px solid currentColor; outline-offset: 2px; }
@media(max-width:480px){.message-content :deep(.student-leave .leave-search){grid-template-columns:minmax(0,1fr)}}
.answer-explanation[open] .answer-markdown{padding:2px 5px 8px}
</style>
