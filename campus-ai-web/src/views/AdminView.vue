<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute,useRouter } from 'vue-router'
import AdminConsoleBar from '@/components/AdminConsoleBar.vue'
import TeachingIdentityPanel from '@/components/TeachingIdentityPanel.vue'
import OperationsCockpit from '@/components/OperationsCockpit.vue'
import WebsiteStatistics from '@/components/WebsiteStatistics.vue'
import { ElMessage } from 'element-plus'
import { isSessionExpired, userSessionGeneration } from '@/api/http'
import {
  Check,
  ChatDotRound,
  Collection,
  DataAnalysis,
  Message,
  Upload,
  User,
} from '@element-plus/icons-vue'
import {
  approveKnowledgeSubmission,
  applyKnowledgeUpdate,
  addKnowledgeEvaluationCase,
  changeKnowledgeStatus,
  checkKnowledgeDocumentUpdate,
  clearResolvedBackgroundJobs,
  deleteKnowledgeEvaluationCase,
  dismissFailedBackgroundJob,
  getContactMessages,
  getAdminOverview,
  getFailedBackgroundJobs,
  getBackgroundJobRuntime,
  getKnowledgeDocuments,
  getKnowledgeSourceChecks,
  getKnowledgeUpdateCandidates,
  getKnowledgeDocument,
  getKnowledgeDocumentVersions,
  getKnowledgeEvaluationCases,
  getMessageFeedback,
  getModelUsage,
  getPendingKnowledgeSubmissions,
  dismissKnowledgeUpdate,
  importKnowledgeDocument,
  mergeKnowledgeSubmission,
  previewKnowledgeFile,
  previewKnowledgeUrl,
  indexNextKnowledgeBatch,
  markContactMessageHandled,
  rejectKnowledgeSubmission,
  resolveMessageFeedback,
  reviseKnowledgeDocument,
  runKnowledgeEvaluation,
  retryBackgroundJob,
} from '@/api/admin'
import { useAdminAuthStore } from '@/stores/adminAuth'
import AdminBatchImportPanel from '@/views/AdminBatchImportPanel.vue'
import AdminCareerPanel from '@/views/AdminCareerPanel.vue'
import AiBudgetPanel from '@/components/AiBudgetPanel.vue'
import { createDraftCheckpoint } from '@/utils/draftCheckpoint'
import { useUnsavedChanges } from '@/utils/useUnsavedChanges'
import { canShowEmptySourceReview, filterAdminDocuments, formatAdminDate, knowledgeFormIssue, loadAdminSections } from '@/utils/adminWorkbench'
import { createAdminEditorScope, publishScopedKnowledge, snapshotKnowledgePublication } from '@/utils/adminEditorScope'
import { useScopedConfirmation } from '@/utils/useScopedConfirmation'
import { createScopedAdminActions } from '@/utils/scopedAdminActions'
import { evaluationTargetLabel } from '@/utils/evaluationTarget'
import '@/styles/admin-workbench.css'
import {focusWorkflowElement} from '@/utils/teachingWorkflows'
import { groupFailedKnowledgeJobs, failedKnowledgeReason, sourceRetryAt } from '@/utils/failedKnowledgeJobs'
import { createForegroundPoll } from '@/utils/foregroundPoll'

const router = useRouter()
const route = useRoute(),identityReviewElement=ref(),identityPanel=ref()
const adminAuth = useAdminAuthStore()
const activeTab = ref('overview')
const loading = ref(true)
const identityError = ref('')
const sectionErrors = reactive({})
const documentQuery = ref(''), documentStatus = ref('ALL')
const editorLoading = ref(false), importError = ref(''), importSuccess = ref('')
let disposed = false, inboxSequence = 0, jobHistorySequence = 0, updateSequence = 0, editorSequence = 0, mergeReadSequence = 0
const versionReads = new Map()
const sourceReads = new Map(), sourceComparisons = reactive({})
onBeforeUnmount(() => { disposed = true; inboxSequence++; editorSequence++ })
const processingKey = ref('')
const rejectionId = ref(null)
const mergeSubmissionId = ref(null)
const mergeDocumentId = ref('')
const mergeDraft = ref(null)
const submissions = ref([])
const contacts = ref([])
const feedback = ref([])
const modelUsage = ref([])
const overview = ref(null)
const overviewLoadFailed = ref(false)
const overviewUpdatedAt = ref(null)
const failedBackgroundJobs = ref([])
const showAllFailedJobs = ref(false)
const jobRuntime = ref(null)
const jobTypeLabel = type => ({ KNOWLEDGE_REFRESH: '官网资料更新', KNOWLEDGE_INDEX: '资料索引' })[type] || '后台任务'
const documents = ref([])
const failedJobGroups = computed(() => groupFailedKnowledgeJobs(failedBackgroundJobs.value, documents.value))
const unresolvedGroups = computed(() => failedJobGroups.value.filter(row => !row.recovered && !row.retired))
const unresolvedSources = computed(() => unresolvedGroups.value.length)
const checkingSources = computed(() => unresolvedGroups.value.filter(row => row.active && !row.retryAt).length)
const delayedSources = computed(() => unresolvedGroups.value.filter(row => row.retryAt).length)
const manualSourceReviews = computed(() => unresolvedGroups.value.filter(row => !row.active && row.requiresReview).length)
const totalFailureGroups = computed(() => failedBackgroundJobs.value[0]?.groupCount ?? failedJobGroups.value.length)
const syncHistoryKnown = computed(() => !sectionErrors.jobs && totalFailureGroups.value === failedJobGroups.value.length
  && failedJobGroups.value.every(row => row.retired || row.attemptKnown))
const syncSummary = computed(() => {
  if (!sectionErrors.jobs && totalFailureGroups.value > failedJobGroups.value.length)
    return `已读取 ${failedJobGroups.value.length} 组，共 ${totalFailureGroups.value} 组来源`
  if (!syncHistoryKnown.value) return '暂未核对完整的同步状态，请刷新重试'
  if (jobRuntime.value?.enabled === false) return '自动更新已暂停'
  if (jobRuntime.value?.enabled !== true) return '自动检查配置未读到'
  if (!unresolvedSources.value) return '自动检查已启用 · 暂无待处理来源'
  const ready = unresolvedSources.value - checkingSources.value - delayedSources.value - manualSourceReviews.value
  return [
    checkingSources.value ? `${checkingSources.value} 组检查中` : '',
    delayedSources.value ? `${delayedSources.value} 组等待官网重试` : '',
    ready ? `${ready} 组可重试` : '',
    manualSourceReviews.value ? `${manualSourceReviews.value} 组需核读来源` : '',
  ].filter(Boolean).join(' · ')
})
const visibleFailedJobs = computed(() => {
  const ordered = [...unresolvedGroups.value, ...failedJobGroups.value.filter(row => row.recovered || row.retired)]
  return showAllFailedJobs.value ? ordered : ordered.slice(0, 5)
})
const updateCandidates = ref([])
const sourceChecks = reactive({})
const sourceUpdateSection = ref(null)
const checkActive = check => ['PENDING', 'RUNNING'].includes(check?.status)
const checkBlocking = check => checkActive(check) && !sourceRetryAt(check)
const retryTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
})
const delayedSourceLabel = at => `官网暂缓检查 · 北京时间 ${retryTime.format(new Date(at))} 起重试`
const candidateForSource = id => updateCandidates.value.find(item => item.documentId === id)
const sourceReviewIsEmpty = computed(() => canShowEmptySourceReview({
  loading: loading.value, identityError: identityError.value,
  updatesError: sectionErrors.updates, updates: updateCandidates.value,
}))
const evaluationCases = ref([])
const evaluationReport = ref(null)
const evaluationForm = reactive({ question: '', expectedDocumentId: '' })
const qualityBusy = ref(false)
const revisionOf = ref(null), originalKnowledgeDates = ref(null)
const versionHistories = reactive({})
const resolutionDrafts = reactive({})
const usageLoadFailed = ref(false)
const rejectionNotes = reactive({})
const importLoading = ref(false)
const previewLoading = ref(false)
const previewUrl = ref('')
const previewResult = ref(null)
const importFileInput = ref(null)
const importForm = reactive({
  title: '',
  category: '校园事务',
  sourceDepartment: '',
  sourceUrl: '',
  publishedAt: '',
  effectiveAt: '',
  expiresAt: '',
  reviewedAt: '', reviewAfter: '', reviewNote: '', expectedRevisionTag: '',
  content: '',
})
const importCheckpoint = createDraftCheckpoint(() => ({ ...importForm, revisionOf: revisionOf.value }))
const editorOwner = computed(() => adminAuth.isLoggedIn && adminAuth.user?.schoolId
  ? `${adminAuth.user.id}:${adminAuth.user.schoolId}:${userSessionGeneration.value}` : '')
let lastIdentityWorkflow=''
async function focusIdentityWorkflow(){
  const owner=editorOwner.value,key=`${owner}:${route.query.tool}`
  if(!owner||route.query.tool!=='identity-review'||identityError.value||loading.value||key===lastIdentityWorkflow)return
  activeTab.value = 'identities'
  await nextTick();if(disposed||owner!==editorOwner.value||route.query.tool!=='identity-review'||loading.value)return
  if(focusWorkflowElement(identityReviewElement.value,()=>!disposed&&owner===editorOwner.value&&route.query.tool==='identity-review'&&!loading.value))lastIdentityWorkflow=key
}
watch(()=>route.query.tool,focusIdentityWorkflow,{flush:'post'})
const editorScope = createAdminEditorScope(() => editorOwner.value,
  () => ({ ...importForm, revisionOf: revisionOf.value, previewUrl: previewUrl.value }))
watch(() => ({ ...importForm, revisionOf: revisionOf.value, previewUrl: previewUrl.value }),
  editorScope.invalidateDraft, { flush: 'sync' })
const { confirming: importConfirming, confirm: confirmImport } = useScopedConfirmation(editorScope.key,
  () => !disposed && Boolean(editorOwner.value))
const actionRunning = ref(false)
const adminActions = createScopedAdminActions(() => editorOwner.value,
  () => !disposed && !loading.value && !processingKey.value && !qualityBusy.value && !importLoading.value && !previewLoading.value && !editorLoading.value && !importConfirming.value)
const { confirming: actionConfirming, confirm: confirmAction } = useScopedConfirmation(adminActions.key,
  () => !disposed && Boolean(editorOwner.value))
const actionBusy = computed(() => actionRunning.value || actionConfirming.value)
onBeforeUnmount(editorScope.dispose)
onBeforeUnmount(adminActions.dispose)
watch(editorOwner, () => {
  editorScope.invalidate(); inboxSequence++; editorSequence++
  adminActions.invalidate(); actionRunning.value = false; qualityBusy.value = false; processingKey.value = ''
  mergeReadSequence++; versionReads.clear(); sourceReads.clear()
  rejectionId.value = null; mergeSubmissionId.value = null; mergeDocumentId.value = ''; mergeDraft.value = null
  evaluationForm.question = ''; evaluationForm.expectedDocumentId = ''
  resetImportForm(); importSuccess.value = ''
  importLoading.value = false; previewLoading.value = false; editorLoading.value = false
  for (const target of [submissions, contacts, feedback, modelUsage, failedBackgroundJobs,
    documents, updateCandidates, evaluationCases]) target.value = []
  overview.value = null; jobRuntime.value = null; showAllFailedJobs.value = false; evaluationReport.value = null; overviewUpdatedAt.value = null
  for (const state of [sectionErrors, versionHistories, resolutionDrafts, rejectionNotes, sourceComparisons, sourceChecks]) {
    for (const key of Object.keys(state)) delete state[key]
  }
  loading.value = false
  identityError.value = '登录身份已变化，请刷新页面重新核验后加载后台'
}, { flush: 'sync' })
const batchImport = ref(null)
const careerPanel = ref(null)
const catalogMounted = reactive({ career: false, identities: false })
watch(activeTab, (tab) => {
  if (Object.hasOwn(catalogMounted, tab)) catalogMounted[tab] = true
}, { flush: 'sync' })
const catalogPanels = computed(() => [
  { tab: 'career', label: '企业与招聘', panel: careerPanel.value },
])
const catalogReturns = computed(() => catalogPanels.value.filter(item => item.tab !== activeTab.value && (item.panel?.dirty || item.panel?.busy)))
const catalogsDirty = () => catalogPanels.value.some(item => item.panel?.dirty)
const catalogsBusy = () => catalogPanels.value.some(item => item.panel?.busy)
const routeScope = () => editorOwner.value ? JSON.stringify([
  editorScope.key(), batchImport.value?.draftKey?.(), careerPanel.value?.draftKey?.(),
]) : null
const { confirming: leaveConfirming, confirm: confirmLeave } = useScopedConfirmation(routeScope,
  () => !disposed && Boolean(editorOwner.value))
// One aggregate route decision covers every mounted editor, including hidden modules.
useUnsavedChanges(() => importCheckpoint.isDirty() || Boolean(batchImport.value?.dirty) || catalogsDirty(),
  () => actionBusy.value || importLoading.value || previewLoading.value || editorLoading.value || importConfirming.value || Boolean(batchImport.value?.busy) || catalogsBusy() || leaveConfirming.value,
  () => false,
  () => confirmLeave('当前后台有未保存的填写。离开后会放弃单条资料、批量资料或招聘中的未保存内容；已经提交的记录不会撤销。',
    { title: '保留后台填写？', confirmText: '放弃填写并离开', cancelText: '继续编辑' }))
const filteredDocuments = computed(() => filterAdminDocuments(documents.value, documentQuery.value, documentStatus.value))
const tabSectionKeys = {
  overview: ['jobs', 'jobRuntime', 'usage'], knowledge: ['submissions'], contact: ['contacts'],
  feedback: ['feedback', 'documents'], documents: ['documents', 'updates'],
  evaluation: ['cases', 'documents'], import: ['documents'], usage: ['usage'],
}
const visibleLoadErrors = computed(() => (tabSectionKeys[activeTab.value] || [])
  .filter(key => sectionErrors[key]).map(key => sectionErrors[key]))

const pendingContactCount = computed(
  () => contacts.value.filter((item) => item.status === 'NEW').length,
)
const negativeFeedbackCount = computed(
  () => feedback.value.filter((item) => item.helpful === false && !item.resolutionNote).length,
)
const adminModules = computed(() => [
  { id: 'overview', group: '核心运营', label: '运营总览', icon: DataAnalysis },
  { id: 'identities', group: '核心运营', label: '身份审核', icon: User },
  { id: 'usage', group: '核心运营', label: '模型用量', icon: DataAnalysis },
  { id: 'documents', group: '知识与内容', label: '资料管理', icon: Collection, badge: sectionErrors.documents ? '—' : (documents.value.length || undefined) },
  { id: 'import', group: '知识与内容', label: '导入资料', icon: Upload },
  { id: 'knowledge', group: '知识与内容', label: '知识审核', icon: Collection, badge: sectionErrors.submissions ? '—' : (submissions.value.length || undefined) },
  { id: 'evaluation', group: '知识与内容', label: '检索评测', icon: DataAnalysis, badge: sectionErrors.cases ? '—' : (evaluationCases.value.length || undefined) },
  { id: 'contact', group: '反馈与拓展', label: '意见收件箱', icon: Message, badge: sectionErrors.contacts ? '—' : (pendingContactCount.value || undefined) },
  { id: 'feedback', group: '反馈与拓展', label: '回答反馈', icon: ChatDotRound, badge: sectionErrors.feedback ? '—' : (negativeFeedbackCount.value || undefined) },
  { id: 'career', group: '反馈与拓展', label: '企业与招聘', icon: Collection },
])
const adminModuleGroups = computed(() => {
  const order = ['核心运营', '知识与内容', '反馈与拓展']
  return order.map(name => ({
    name,
    items: adminModules.value.filter(item => item.group === name),
  }))
})
const overviewActions = computed(() => overview.value ? [
  { label: '待审核资料', count: overview.value.pendingSubmissions, tab: 'knowledge', hint: '来自学生的资料补充' },
  { label: '待跟进差评', count: overview.value.unresolvedFeedback, tab: 'feedback', hint: '需要核实的回答' },
  { label: '未处理意见', count: overview.value.openContactMessages, tab: 'contact', hint: '本校意见与建议' },
  { label: '待核验企业', count: overview.value.pendingEmployerCandidates, tab: 'career', hint: '联网发现的企业线索' },
] : [])

function resolveErrorMessage(error, fallback) {
  const response = error.response?.data
  const fieldError = response?.fieldErrors ? Object.values(response.fieldErrors)[0] : undefined
  return response?.message || fieldError || response?.error || fallback
}

const formatDate = formatAdminDate

function providerName(provider) {
  return { deepseek: 'DeepSeek', kimi: 'Kimi', glm: 'GLM' }[provider] || provider
}

function formatCount(value) {
  return Number(value || 0).toLocaleString('zh-CN')
}

function formatTokens(value) {
  return value === null || value === undefined ? '未返回' : formatCount(value)
}

function formatCost(value) {
  return value === null || value === undefined ? '暂无法估算' : `¥${Number(value).toFixed(4)}`
}

function safeExternalUrl(value) {
  if (!value) return null
  try {
    const url = new URL(value)
    return ['http:', 'https:'].includes(url.protocol) ? url.href : null
  } catch {
    return null
  }
}

async function loadInbox() {
  if (disposed || actionBusy.value) return
  const { current } = editorScope.capture()
  const sequence = ++inboxSequence
  const updateRead = ++updateSequence
  jobHistorySequence++
  loading.value = true
  jobRuntime.value = null
  const results = await loadAdminSections({
    submissions: getPendingKnowledgeSubmissions, contacts: getContactMessages,
    feedback: getMessageFeedback, usage: getModelUsage, documents: getKnowledgeDocuments,
    cases: getKnowledgeEvaluationCases, overview: getAdminOverview,
    jobs: getFailedBackgroundJobs, jobRuntime: getBackgroundJobRuntime, updates: getKnowledgeUpdateCandidates,
  })
  if (disposed || sequence !== inboxSequence || !current()) return
  const targets = { submissions, contacts, feedback, usage: modelUsage, documents,
    cases: evaluationCases, overview, jobs: failedBackgroundJobs, jobRuntime, updates: updateCandidates }
  const labels = { submissions: '待审核资料', contacts: '意见收件箱', feedback: '回答反馈', usage: '模型用量',
    documents: '资料列表', cases: '检索题集', overview: '运营统计', jobs: '后台任务', jobRuntime: '任务执行状态', updates: '官网更新' }
  for (const [key, result] of Object.entries(results)) {
    if (key === 'updates' && updateRead !== updateSequence) continue
    targets[key].value = result.data
    sectionErrors[key] = result.error ? `${labels[key]}读取失败，请重试；未将失败当作空数据` : ''
  }
  feedback.value.forEach(item => { resolutionDrafts[item.id] ||= { note: '', documentId: '' } })
  usageLoadFailed.value = Boolean(results.usage.error)
  overviewLoadFailed.value = Boolean(results.overview.error)
  if (!overviewLoadFailed.value) overviewUpdatedAt.value = new Date()
  loading.value = false
}

async function runInboxAction(key, execute, committed, { refresh = refreshOverview, targetCurrent = () => true, confirm, label = '操作' } = {}) {
  return adminActions.run({
    confirm, targetCurrent, execute, committed, refresh,
    outdated: () => ElMessage.warning('待处理记录已变化，请重新读取后核对'),
    failed: error => ElMessage.error(resolveErrorMessage(error, `${label}结果未确认，请重新读取核对后再操作`)),
    refreshFailed: () => ElMessage.warning(`${label}已提交，但列表或统计刷新失败；不要重复提交，请重新读取`),
    pending: value => { actionRunning.value = value; processingKey.value = value ? key : '' },
  })
}

async function retryJob(item) {
  if (jobRuntime.value?.enabled !== true) return
  const id = item.id
  const sourceCheck = item.type === 'KNOWLEDGE_REFRESH' && item.refId != null
  const currentTarget = () => jobRuntime.value?.enabled === true
    && unresolvedGroups.value.some(group => group.records[0]?.id === id && canRetryJob(group))
  await runInboxAction(`retry-job-${id}`, signal => sourceCheck
    ? checkKnowledgeDocumentUpdate(item.refId, { signal }) : retryBackgroundJob(id, { signal }),
  result => {
    if (sourceCheck) rememberSourceCheck(result, item.refId)
    ElMessage.success('任务已进入队列')
  }, {
    label: '任务重试', targetCurrent: currentTarget,
    refresh: refreshSourceState,
  })
}

async function dismissFailedJob(item) {
  const id = item?.id
  if (!id) return
  await runInboxAction(`dismiss-job-${id}`, signal => dismissFailedBackgroundJob(id, { signal }),
    result => {
      ElMessage.success(`已忽略 ${result?.dismissed ?? 1} 条失败记录`)
    }, {
      label: '忽略失败记录',
      refresh: refreshSourceState,
    })
}

async function clearResolvedJobs() {
  await runInboxAction('clear-resolved-jobs', signal => clearResolvedBackgroundJobs({ signal }),
    result => {
      const count = result?.cleared ?? 0
      ElMessage.success(count > 0 ? `已清理 ${count} 条已恢复或失效的历史失败记录` : '当前没有可自动清理的记录')
    }, {
      label: '清理历史失败记录',
      refresh: refreshSourceState,
    })
}

function canRetryJob(group) {
  return !group.recovered && !group.retired && (!group.active || !!group.retryAt)
    && !group.requiresReview && !checkBlocking(sourceChecks[group.refId])
}

async function refreshFailedJobs(current = editorScope.capture().current) {
  const sequence = ++jobHistorySequence
  try {
    const latest = await getFailedBackgroundJobs()
    if (!Array.isArray(latest)) throw new Error('任务历史格式异常')
    if (current() && sequence === jobHistorySequence) {
      failedBackgroundJobs.value = latest
      sectionErrors.jobs = ''
    }
  } catch (error) {
    if (current() && sequence === jobHistorySequence) sectionErrors.jobs = '后台任务读取失败，请重试。'
    throw error
  }
}
async function refreshSourceState(current) {
  await refreshFailedJobs(current)
  await refreshOverview(current)
}

function rememberSourceCheck(receipt, documentId) {
  if (!Number.isSafeInteger(receipt?.jobId) || receipt.jobId <= 0 || receipt.documentId !== documentId) return
  sourceChecks[documentId] = { ...receipt, status: 'PENDING' }
}

function sourceCheckLabel(check) {
  if (check.readFailed) return '暂未读到本次检查回执'
  const retryAt = sourceRetryAt(check)
  if (retryAt) return delayedSourceLabel(retryAt)
  if (check.status === 'FAILED') return failedKnowledgeReason({ type: 'KNOWLEDGE_REFRESH', lastError: check.lastError })
  if (check.status === 'DONE' && candidateForSource(check.documentId)?.status === 'WITHDRAWN') return '官网已撤销，引用已暂停'
  return {
    PENDING: '等待检查来源',
    RUNNING: '正在检查来源',
    DONE: '来源检查已完成',
    CANCELLED: '资料状态已变化，本次检查已结束',
  }[check.status]
}

async function refreshSourceUpdates(current, signal) {
  const sequence = ++updateSequence
  try {
    const candidates = await getKnowledgeUpdateCandidates({ signal })
    if (!Array.isArray(candidates)) throw new Error('官网更新格式异常')
    if (current() && sequence === updateSequence) {
      updateCandidates.value = candidates
      sectionErrors.updates = ''
    }
  } catch {
    if (current() && sequence === updateSequence) sectionErrors.updates = '官网更新暂时没读到，请重新读取'
  }
}

async function refreshSourceDocuments(current, signal) {
  try {
    const latest = await getKnowledgeDocuments({ signal })
    if (!Array.isArray(latest)) throw new Error('资料列表格式异常')
    if (current()) { documents.value = latest; sectionErrors.documents = '' }
  } catch {
    if (current()) sectionErrors.documents = '资料状态暂未更新，请重新读取'
  }
}

let readingSourceChecks = false
async function pollSourceChecks() {
  if (navigator.onLine === false || readingSourceChecks) return
  readingSourceChecks = true
  const ticket = editorScope.capture({ abortable: true })
  const pending = Object.values(sourceChecks).filter(checkActive)
  const activeHistory = new Set(failedJobGroups.value.filter(row => row.active && row.type === 'KNOWLEDGE_REFRESH').map(row => row.key))
  let completed = false
  try {
    for (let offset = 0; offset < pending.length && ticket.current(); offset += 20) {
      const batch = pending.slice(offset, offset + 20)
      let receipts
      try { receipts = await getKnowledgeSourceChecks(batch.map(item => item.jobId), { signal: ticket.signal }) }
      catch { receipts = null }
      if (!ticket.current()) return
      for (const check of batch) {
        if (sourceChecks[check.documentId]?.jobId !== check.jobId) continue
        const receipt = receipts?.find(item => item.jobId === check.jobId && item.documentId === check.documentId)
        if (!receipt) { sourceChecks[check.documentId] = { ...check, readFailed: true }; continue }
        sourceChecks[check.documentId] = receipt
        completed ||= receipt.status === 'DONE'
      }
    }
    if (activeTab.value === 'overview' && (pending.length || checkingSources.value || delayedSources.value)) {
      await refreshFailedJobs(ticket.current).catch(() => {})
      completed ||= failedJobGroups.value.some(row => row.recovered && activeHistory.has(row.key))
    }
    if (completed && ticket.current()) {
      await refreshSourceUpdates(ticket.current, ticket.signal)
      const held = new Set(updateCandidates.value.filter(item => ['WITHDRAWN', 'RESTORE_READY'].includes(item.status))
        .map(item => item.documentId))
      if (ticket.current() && documents.value.some(item => held.has(item.id) && item.status !== 'SOURCE_WITHDRAWN'))
        await refreshSourceDocuments(ticket.current, ticket.signal)
    }
  } finally {
    readingSourceChecks = false
    ticket.release()
  }
}

async function openSourceCandidate(id) {
  const item = candidateForSource(id)
  if (!item || sectionErrors.updates) return
  activeTab.value = 'documents'
  await nextTick()
  if (activeTab.value !== 'documents' || !updateCandidates.value.some(row => row.id === item.id)) return
  if (sourceUpdateSection.value) sourceUpdateSection.value.open = true
  document.getElementById(`source-update-${item.id}`)?.focus()
}

async function rereadSourceUpdates() {
  const ticket = editorScope.capture({ abortable: true })
  try { await refreshSourceUpdates(ticket.current, ticket.signal) }
  finally { ticket.release() }
}

const sourceCheckPoll = createForegroundPoll({ interval: 2500, run: pollSourceChecks })
const delayedSourcePoll = createForegroundPoll({ interval: 30_000, run: pollSourceChecks })
watch(() => {
  if (!['overview', 'documents'].includes(activeTab.value) || loading.value || actionBusy.value
      || jobRuntime.value?.enabled !== true) return ''
  const checks = Object.values(sourceChecks)
  const overviewReady = activeTab.value === 'overview' && !sectionErrors.jobs
  if (checks.some(checkBlocking) || overviewReady && checkingSources.value > 0) return 'checking'
  if (checks.some(checkActive) || overviewReady && delayedSources.value > 0) return 'delayed'
  return ''
}, mode => {
  sourceCheckPoll.stop()
  delayedSourcePoll.stop()
  if (mode === 'checking') sourceCheckPoll.start()
  if (mode === 'delayed') delayedSourcePoll.start()
})
onBeforeUnmount(() => {
  sourceCheckPoll.stop()
  delayedSourcePoll.stop()
})

async function refreshOverview(current = editorScope.capture().current) {
  try {
    const latest = await getAdminOverview()
    if (!current()) return
    overview.value = latest
    overviewLoadFailed.value = false
    overviewUpdatedAt.value = new Date()
  } catch {
    if (current()) overviewLoadFailed.value = true
  }
}

async function refreshDocumentsAfterImport() {
  const { current } = editorScope.capture()
  try {
    const latest = await getKnowledgeDocuments()
    if (!Array.isArray(latest)) throw new Error('资料列表格式异常')
    if (!current()) return
    documents.value = latest; sectionErrors.documents = ''
  }
  catch { if (current()) { sectionErrors.documents = '资料已发布，但列表刷新失败，请重新读取'; ElMessage.warning(sectionErrors.documents) } }
  if (current()) await refreshOverview(current)
}

async function checkDocumentUpdate(item) {
  if (jobRuntime.value?.enabled !== true || item.automaticRefreshAllowed !== true || checkBlocking(sourceChecks[item.id])) return
  const id = item.id
  await runInboxAction(`check-update-${id}`, signal => checkKnowledgeDocumentUpdate(id, { signal }), result => {
    rememberSourceCheck(result, id)
    ElMessage.success('已加入更新检查队列')
  }, { label: '更新检查', refresh: refreshSourceState, targetCurrent: () => documents.value.some(doc => doc.id === id && doc.automaticRefreshAllowed === true) })
}

async function recheckSourceCandidate(item) {
  if (jobRuntime.value?.enabled !== true || checkBlocking(sourceChecks[item.documentId])) return
  const id = item.id, documentId = item.documentId, sourceUrl = item.sourceUrl
  await runInboxAction(`check-candidate-${id}`, signal => checkKnowledgeDocumentUpdate(documentId, { signal }), result => {
    rememberSourceCheck(result, documentId)
    ElMessage.success('已加入重新检查队列')
  }, { label: '重新检查来源', refresh: refreshSourceState, targetCurrent: () => updateCandidates.value.some(entry => entry.id === id && entry.documentId === documentId && entry.sourceUrl === sourceUrl) })
}


async function applyDetectedUpdate(item) {
  if (item.canApply !== true) {
    ElMessage.warning(item.reviewHint || '此候选尚未核验提取完整性，请重新检查官网来源')
    return
  }
  const id = item.id, original = JSON.stringify(item), restoring = item.status === 'RESTORE_READY'
  await adminActions.run({
    confirm: () => confirmAction(restoring ? '请核对官网恢复的正文和适用日期。确认后恢复这份资料的引用。'
      : `请先核对「${item.detectedTitle || item.currentTitle}」的新正文和官网来源。确认后发布新版，并保留旧版。`, {
      title: restoring ? '恢复资料引用？' : '采用官网更新？', confirmText: restoring ? '恢复引用' : '发布新版本', cancelText: '继续核对',
    }),
    targetCurrent: () => updateCandidates.value.some(entry => entry.id === id && JSON.stringify(entry) === original),
    outdated: () => ElMessage.warning('这项更新已变化，请重新读取并核对'),
    execute: signal => applyKnowledgeUpdate(id, { signal }),
    committed: () => {
      updateSequence++
      updateCandidates.value = updateCandidates.value.filter(entry => entry.id !== id)
      ElMessage.success(restoring ? '资料引用已恢复' : '官网更新已发布为新版本')
    },
    refresh: async current => {
      const latest = await getKnowledgeDocuments()
      if (!Array.isArray(latest)) throw new Error('资料列表格式异常')
      if (!current()) return
      documents.value = latest; sectionErrors.documents = ''
      await refreshOverview(current)
    },
    refreshFailed: () => {
      sectionErrors.documents = '官网更新已发布，但列表刷新失败；无需再次发布，请重新读取'
      ElMessage.warning(sectionErrors.documents)
    },
    failed: error => ElMessage.error(resolveErrorMessage(error, '未能确认更新是否发布，请重新读取核对后再操作')),
    pending: value => { actionRunning.value = value },
  })
}

async function dismissDetectedUpdate(item) {
  const id = item.id
  await runInboxAction(`dismiss-update-${id}`, signal => dismissKnowledgeUpdate(id, { signal }), () => {
    updateSequence++
    updateCandidates.value = updateCandidates.value.filter(entry => entry.id !== id)
    ElMessage.success('已忽略本次变化')
  }, { label: '忽略更新', refresh: async () => {}, targetCurrent: () => updateCandidates.value.some(entry => entry.id === id) })
}

async function comparePublishedSource(item) {
  const id = item.id
  if (sourceReads.has(id)) return
  const ticket = editorScope.capture({ abortable: true }), operation = Symbol('source-comparison')
  sourceReads.set(id, operation)
  const current = () => ticket.current() && sourceReads.get(id) === operation
    && updateCandidates.value.some(entry => entry.id === id && entry.documentId === item.documentId && entry.sourceUrl === item.sourceUrl)
  sourceComparisons[id] = { loading: true }
  try {
    const document = await getKnowledgeDocument(item.documentId, { signal: ticket.signal })
    if (!current()) return
    if (document.id !== item.documentId || document.sourceUrl !== item.sourceUrl
        || !['PUBLISHED', 'SOURCE_WITHDRAWN'].includes(document.status) || !document.rawContent) {
      throw new Error('对应资料或来源已变化，请重新读取后核对')
    }
    sourceComparisons[id] = { title: document.title, content: document.rawContent, version: document.versionNumber || 1, status: document.status }
  } catch (error) {
    if (current()) sourceComparisons[id] = { error: resolveErrorMessage(error, error.message || '读取已发布资料失败，请重试') }
  } finally {
    if (sourceReads.get(id) === operation) sourceReads.delete(id)
    ticket.release()
  }
}

async function approve(item) {
  const id = item.id
  await runInboxAction(`approve-${id}`, signal => approveKnowledgeSubmission(id, { signal }), () => {
    submissions.value = submissions.value.filter(submission => submission.id !== id)
    ElMessage.success('资料已加入本校知识库')
  }, { label: '审核通过', targetCurrent: () => submissions.value.some(submission => submission.id === id) })
}

async function reject(item) {
  if (actionBusy.value) return
  const reviewNote = rejectionNotes[item.id]?.trim()
  if (!reviewNote) {
    ElMessage.warning('请填写拒绝原因')
    return
  }

  const id = item.id
  await runInboxAction(`reject-${id}`, signal => rejectKnowledgeSubmission(id, reviewNote, { signal }), () => {
    submissions.value = submissions.value.filter(submission => submission.id !== id)
    rejectionId.value = null
    ElMessage.success('已拒绝该条资料')
  }, { label: '拒绝审核', targetCurrent: () => submissions.value.some(submission => submission.id === id) })
}

async function prepareMerge(item) {
  if (!mergeDocumentId.value || actionBusy.value) return
  const ticket = editorScope.capture({ abortable: true }), sequence = ++mergeReadSequence
  const selectedId = mergeDocumentId.value, submissionId = item.id, schoolId = adminAuth.user?.schoolId
  const originalDraft = JSON.stringify(mergeDraft.value), question = item.question, content = item.content
  const current = () => ticket.current() && sequence === mergeReadSequence && selectedId === mergeDocumentId.value
    && submissionId === mergeSubmissionId.value && originalDraft === JSON.stringify(mergeDraft.value)
  try {
    const original = await getKnowledgeDocument(Number(selectedId), { signal: ticket.signal })
    if (!current()) return
    if (!original.rawContent) {
      ElMessage.warning('所选资料没有保存原文，无法安全合并')
      return
    }
    mergeDraft.value = {
      schoolId,
      title: original.title,
      category: original.category,
      sourceDepartment: original.sourceDepartment || null,
      sourceUrl: original.sourceUrl || null,
      publishedAt: original.publishedAt || null,
      effectiveAt: original.effectiveAt || null,
      expiresAt: original.expiresAt || null,
      content: `${original.rawContent.trim()}\n\n补充：${question}\n${content.trim()}`,
    }
  } catch (error) {
    if (current()) ElMessage.error(resolveErrorMessage(error, '读取旧资料失败'))
  } finally { ticket.release() }
}

async function confirmMerge(item) {
  if (!mergeDraft.value?.content?.trim()) return
  const id = item.id, targetId = Number(mergeDocumentId.value), payload = Object.freeze({ ...mergeDraft.value })
  const draft = JSON.stringify(mergeDraft.value)
  await runInboxAction(`merge-${id}`, signal => mergeKnowledgeSubmission(id, targetId, payload, { signal }), () => {
    submissions.value = submissions.value.filter(submission => submission.id !== id)
    mergeSubmissionId.value = null
    mergeDraft.value = null
    mergeDocumentId.value = ''
    ElMessage.success('投稿已合并为资料新版本，旧版保留')
  }, {
    label: '合并发布',
    confirm: () => confirmAction(`将投稿合并为「${payload.title}」的新版本；原 #${targetId} 将保留并下架。请确认已核读全文和来源。`, {
      title: '发布合并后的资料？', confirmText: '合并并发布', cancelText: '继续编辑',
    }),
    targetCurrent: () => submissions.value.some(submission => submission.id === id)
      && targetId === Number(mergeDocumentId.value) && draft === JSON.stringify(mergeDraft.value),
    refresh: async current => {
      const latest = await getKnowledgeDocuments()
      if (!Array.isArray(latest)) throw new Error('资料列表格式异常')
      if (!current()) return
      documents.value = latest; sectionErrors.documents = ''
      await refreshOverview(current)
    },
  })
}

async function markHandled(item) {
  if (item.status === 'HANDLED') return
  const id = item.id
  await runInboxAction(`contact-${id}`, signal => markContactMessageHandled(id, { signal }), updated => {
    contacts.value = contacts.value.map(contact => contact.id === id ? updated : contact)
    ElMessage.success('已标记为已处理')
  }, { label: '意见处理', targetCurrent: () => contacts.value.some(contact => contact.id === id && contact.status !== 'HANDLED') })
}
function resetImportForm() {
  revisionOf.value = null
  originalKnowledgeDates.value = null
  previewResult.value = null
  previewUrl.value = ''
  if (importFileInput.value) importFileInput.value.value = ''
  Object.assign(importForm, {
    title: '',
    category: '校园事务',
    sourceDepartment: '',
    sourceUrl: '',
    publishedAt: '',
    effectiveAt: '',
    expiresAt: '',
    reviewedAt: '', reviewAfter: '', reviewNote: '', expectedRevisionTag: '',
    content: '',
  })
  importError.value = ''
  importCheckpoint.accept()
}

async function mayReplaceImport(discard = false) {
  if (!editorOwner.value || disposed || actionBusy.value) return false
  if (!importCheckpoint.isDirty()) return true
  return confirmImport(discard ? '当前未发布的修改将被清空，已发布资料不会被删除。' : '当前未发布的编辑会被替换。可先返回编辑页保留或复制正文。', {
    title: discard ? '放弃未发布的修改？' : '替换未发布的内容？',
    confirmText: discard ? '放弃修改' : '替换内容', cancelText: '保留编辑',
  })
}

async function cancelImport() {
  if (importLoading.value || previewLoading.value || editorLoading.value || importConfirming.value) return
  const ticket = editorScope.capture()
  if (await mayReplaceImport(true) && ticket.unchanged()) { resetImportForm(); importSuccess.value = '' }
}

async function applyPreview(preview, ticket) {
  if (!ticket.unchanged() || revisionOf.value) return
  previewLoading.value = false
  if (!await mayReplaceImport()) return
  if (!ticket.unchanged() || revisionOf.value) return
  previewResult.value = preview
  Object.assign(importForm, {
    title: preview.title || '',
    category: '校园事务',
    sourceDepartment: '',
    sourceUrl: preview.sourceUrl || '',
    publishedAt: '',
    effectiveAt: '',
    expiresAt: '',
    reviewedAt: '', reviewAfter: '', reviewNote: '', expectedRevisionTag: '',
    content: preview.content || '',
  })
  ElMessage.success('解析完成，请核对正文和有效期后再发布')
}

async function previewFromUrl() {
  if (actionBusy.value) return
  const url = previewUrl.value.trim()
  if (!url || previewLoading.value || importLoading.value || editorLoading.value || importConfirming.value || !editorOwner.value) return
  const ticket = editorScope.capture({ abortable: true })
  previewLoading.value = true
  try {
    await applyPreview(await previewKnowledgeUrl(url, { signal: ticket.signal }), ticket)
  } catch (error) {
    if (ticket.unchanged()) ElMessage.error(resolveErrorMessage(error, '网页解析失败，请检查链接'))
  } finally {
    if (ticket.current()) previewLoading.value = false
    ticket.release()
  }
}

async function previewFromFile(event) {
  if (actionBusy.value) return
  const file = event.target.files?.[0]
  event.target.value = ''
  if (!file || previewLoading.value || importLoading.value || editorLoading.value || importConfirming.value || !editorOwner.value) return
  const ticket = editorScope.capture({ abortable: true })
  previewLoading.value = true
  try {
    await applyPreview(await previewKnowledgeFile(file, { signal: ticket.signal }), ticket)
  } catch (error) {
    if (ticket.unchanged()) ElMessage.error(resolveErrorMessage(error, '文件解析失败，请检查格式'))
  } finally {
    if (ticket.current()) previewLoading.value = false
    ticket.release()
  }
}

async function submitImport() {
  if (actionBusy.value) return
  if (importLoading.value || previewLoading.value || editorLoading.value || importConfirming.value) return
  importError.value = knowledgeFormIssue(importForm, originalKnowledgeDates.value)
  importSuccess.value = ''
  if (importError.value) return

  const schoolId = editorOwner.value && adminAuth.user?.schoolId
  if (!schoolId) {
    ElMessage.error('当前账户没有绑定学校，无法导入资料')
    return
  }

  const ticket = editorScope.capture({ abortable: true })
  const { payload, editingId } = snapshotKnowledgePublication(importForm, revisionOf.value, schoolId)
  await publishScopedKnowledge({
    ticket,
    confirm: () => confirmImport(
      editingId ? '正文变更会发布新版本并保留旧版；仅更正日期会更新原资料并记录审计，不重复入库。请核对来源、正文与官方日期，核读记录单独保存。'
        : '确认后资料会进入本校知识库并可能被用于回答，请确保可以公开使用。',
      { title: editingId ? '发布修订版本？' : '发布本校资料？', confirmText: '确认发布', cancelText: '继续编辑' },
    ),
    pending: value => { importLoading.value = value },
    publish: () => editingId ? reviseKnowledgeDocument(editingId, payload, { signal: ticket.signal })
      : importKnowledgeDocument(payload, { signal: ticket.signal }),
    committed: response => {
        resetImportForm()
        importSuccess.value = response.metadataUpdated ? `资料日期与核读信息已更新 · 资料 #${response.documentId} · 未重复入库`
          : response.duplicate ? '这份资料已存在，没有重复发布'
          : `${editingId ? '新版本' : '资料'}已发布 · 资料 #${response.documentId} · ${response.chunkCount} 个检索片段`
        ElMessage.success(importSuccess.value)
    },
    refresh: async current => {
        const latest = await getKnowledgeDocuments()
        if (!Array.isArray(latest)) throw new Error('资料列表格式异常')
        if (current()) { documents.value = latest; sectionErrors.documents = '' }
    },
    refreshFailed: () => { sectionErrors.documents = '发布已成功，但列表刷新失败。无需再次发布，请重试读取' },
    failed: error => { importError.value = resolveErrorMessage(error, '未能确认发布成功，编辑内容已保留，请核对资料列表后重试') },
  })
}

async function editDocument(item) {
  if (actionBusy.value) return
  if (importLoading.value || previewLoading.value || editorLoading.value || importConfirming.value || !editorOwner.value) return
  const ticket = editorScope.capture({ abortable: true })
  if (!await mayReplaceImport() || !ticket.unchanged()) {
    ticket.release()
    return
  }
  editorLoading.value = true
  const sequence = ++editorSequence
  try {
    const original = await getKnowledgeDocument(item.id, { signal: ticket.signal })
    if (disposed || sequence !== editorSequence) return
    if (!ticket.unchanged()) return
    if (!original.rawContent) {
      ElMessage.warning('这份旧资料没有保存原文，暂时不能直接修订')
      return
    }
    revisionOf.value = item.id
    originalKnowledgeDates.value = { content: original.rawContent, sourceUrl: original.sourceUrl || '', reviewedAt: original.reviewedAt || '', reviewAfter: original.reviewAfter || '', reviewNote: original.reviewNote || '', expiresAt: original.expiresAt || '' }
    previewResult.value = null
    importError.value = ''; importSuccess.value = ''
    Object.assign(importForm, {
      title: original.title, category: original.category,
      sourceDepartment: original.sourceDepartment || '', sourceUrl: original.sourceUrl || '',
      publishedAt: original.publishedAt || '',
      effectiveAt: original.effectiveAt || '',
      expiresAt: original.expiresAt || '',
      reviewedAt: original.reviewedAt || '', reviewAfter: original.reviewAfter || '', reviewNote: original.reviewNote || '',
      expectedRevisionTag: original.revisionTag || '',
      content: original.rawContent,
    })
    importCheckpoint.accept()
    activeTab.value = 'import'
  } catch (error) {
    if (ticket.unchanged()) ElMessage.error(resolveErrorMessage(error, '读取资料失败'))
  } finally {
    if (ticket.current() && sequence === editorSequence) editorLoading.value = false
    ticket.release()
  }
}

async function showVersions(item) {
  if (versionHistories[item.id]) {
    delete versionHistories[item.id]
    return
  }
  const id = item.id
  if (versionReads.has(id)) return
  const ticket = editorScope.capture({ abortable: true }), operation = Symbol('versions')
  versionReads.set(id, operation)
  const current = () => ticket.current() && versionReads.get(id) === operation
  try {
    const versions = await getKnowledgeDocumentVersions(id, { signal: ticket.signal })
    if (current()) versionHistories[id] = versions
  } catch (error) {
    if (current()) ElMessage.error(resolveErrorMessage(error, '读取版本失败'))
  } finally {
    if (versionReads.get(id) === operation) versionReads.delete(id)
    ticket.release()
  }
}

async function toggleDocument(item) {
  if (item.status === 'SOURCE_WITHDRAWN') return
  const id = item.id, status = item.status, version = item.versionNumber, publishing = status !== 'PUBLISHED'
  await adminActions.run({
    confirm: () => confirmAction(`「${item.title}」${publishing ? '重新发布后会再次参与回答检索。' : '下架后，新回答将不再引用这份资料。'}`, {
      title: publishing ? '重新发布资料？' : '确认下架资料？',
      confirmText: publishing ? '重新发布' : '确认下架', cancelText: '取消，保持原状态',
    }),
    targetCurrent: () => documents.value.some(doc => doc.id === id && doc.status === status && doc.versionNumber === version && (doc.status === 'PUBLISHED' || !doc.hasSuccessor)),
    outdated: () => ElMessage.warning('资料版本或状态已变化，请重新读取后核对'),
    execute: signal => changeKnowledgeStatus(id, publishing, null, { signal }),
    committed: updated => {
      documents.value = documents.value.map(doc => doc.id === id ? { ...doc, ...updated } : doc)
      ElMessage.success(publishing ? '资料已发布' : '资料已下架')
    },
    refresh: refreshOverview,
    refreshFailed: () => ElMessage.warning('状态已更新，但统计刷新失败，请重新读取'),
    failed: error => ElMessage.error(resolveErrorMessage(error, '未能确认资料状态，请重新读取核对后再操作')),
    pending: value => { actionRunning.value = value },
  })
}

async function addEvaluation() {
  if (qualityBusy.value || actionBusy.value) return
  const question = evaluationForm.question.trim()
  if (!question || !evaluationForm.expectedDocumentId) {
    ElMessage.warning('请选择标准资料并填写问题')
    return
  }
  const expectedDocumentId = Number(evaluationForm.expectedDocumentId)
  await runInboxAction('add-evaluation', signal => addKnowledgeEvaluationCase(question, expectedDocumentId, { signal }), saved => {
    evaluationCases.value = [...evaluationCases.value, saved]
    if (evaluationForm.question.trim() === question && Number(evaluationForm.expectedDocumentId) === expectedDocumentId) {
      evaluationForm.question = ''; evaluationForm.expectedDocumentId = ''
    }
    evaluationReport.value = null
  }, { label: '题集保存', refresh: async () => {}, targetCurrent: () => documents.value.some(doc => doc.id === expectedDocumentId && doc.status === 'PUBLISHED') })
}

async function removeEvaluation(item) {
  const id = item.id
  await runInboxAction(`remove-evaluation-${id}`, signal => deleteKnowledgeEvaluationCase(id, { signal }), () => {
    evaluationCases.value = evaluationCases.value.filter(entry => entry.id !== id)
    evaluationReport.value = null
  }, { label: '题集移除', refresh: async () => {}, targetCurrent: () => evaluationCases.value.some(entry => entry.id === id) })
}

async function evaluateKnowledge() {
  if (!evaluationCases.value.length) return
  const original = JSON.stringify(evaluationCases.value)
  await adminActions.run({
    confirm: () => confirmAction(`运行当前 ${evaluationCases.value.length} 道固定题会逐题检索；启用语义检索时会调用 GLM API 并产生费用。`, {
      title: '运行检索评测？', confirmText: '开始评测', cancelText: '取消，不运行',
    }),
    targetCurrent: () => original === JSON.stringify(evaluationCases.value),
    outdated: () => ElMessage.warning('题集已变化，请重新核对后运行'),
    execute: signal => runKnowledgeEvaluation({ signal }),
    committed: result => { evaluationReport.value = result },
    failed: error => ElMessage.error(resolveErrorMessage(error, '未能确认评测结果，不代表未产生调用费用；请先核对用量')),
    refreshFailed: () => ElMessage.warning('评测已返回，但结果显示失败，请重新读取'),
    pending: value => { actionRunning.value = value },
  })
}

async function indexKnowledge() {
  await adminActions.run({
    confirm: () => confirmAction('这会处理下一批待索引片段；启用语义检索时会调用 GLM API 并产生费用。取消后不会提交本次索引。', {
      title: '建立下一批向量索引？', confirmText: '开始这一批', cancelText: '取消，不运行',
    }),
    execute: signal => indexNextKnowledgeBatch({ signal }),
    committed: result => ElMessage.success(result.indexedChunks
      ? `已建立 ${result.indexedChunks} 个片段的向量索引，可继续处理下一批`
      : '当前已无待建立索引的片段'),
    failed: error => ElMessage.error(resolveErrorMessage(error, '未能确认索引结果，请核对后端配置和用量；取消请求不等于服务端未处理')),
    refreshFailed: () => ElMessage.warning('索引已返回，但结果显示失败，请重新读取'),
    pending: value => { actionRunning.value = value },
  })
}

async function resolveFeedback(item) {
  if (qualityBusy.value || actionBusy.value) return
  const draft = resolutionDrafts[item.id]
  if (!draft?.note?.trim()) {
    ElMessage.warning('请填写核实与处理结果')
    return
  }
  const id = item.id, note = draft.note.trim(), documentId = draft.documentId
  await runInboxAction(`resolve-feedback-${id}`, signal => resolveMessageFeedback(id, note, documentId, { signal }), updated => {
    feedback.value = feedback.value.map((entry) => entry.id === id
      ? { ...entry, resolutionNote: updated.resolutionNote,
          resolvedDocumentId: updated.resolvedDocumentId, resolvedAt: updated.resolvedAt } : entry)
    ElMessage.success('纠错处理已记录')
  }, { label: '反馈处理', targetCurrent: () => feedback.value.some(entry => entry.id === id) })
}

async function initializeAdmin() {
  const generation = userSessionGeneration.value
  loading.value = true; identityError.value = ''
  try {
    await adminAuth.loadCurrentUser()
  } catch (error) {
    if (disposed || generation !== userSessionGeneration.value) return
    if (isSessionExpired(error)) await router.replace('/login?reauth=1')
    else identityError.value = '管理员身份核验未完成。权限来自服务器，重试不会修改账号角色'
    loading.value = false
    return
  }
  if (disposed || generation !== userSessionGeneration.value) return
  identityError.value = ''
  await loadInbox()
  await focusIdentityWorkflow()
}
onMounted(initializeAdmin)

const logoutBusy = ref(false)
async function exitAdmin() {
  if (logoutBusy.value) return
  logoutBusy.value = true
  try {
    await adminAuth.logout()
    await router.replace('/login')
  } catch { ElMessage.error('未能确认退出成功，请检查网络后重试') }
  finally { logoutBusy.value = false }
}
</script>

<template>
  <div v-if="identityError" class="admin-identity-error" role="alert">
    <h1>暂时无法进入后台</h1><p>{{ identityError }}</p>
    <button type="button" @click="initializeAdmin">重新核验</button>
    <RouterLink to="/account">查看账号身份</RouterLink>
  </div>
  <div v-else class="admin-console-shell">
    <AdminConsoleBar active="operations" :username="adminAuth.user?.nickname || adminAuth.user?.username || ''" />
    <div class="admin-page">
      <aside class="admin-sidebar">
        <label class="mobile-admin-modules">
          <span>切换模块</span>
          <SelectField v-model="activeTab" aria-label="切换后台模块">
            <option v-for="item in adminModules" :key="item.id" :value="item.id">{{ item.label }}</option>
          </SelectField>
        </label>
        <div class="desktop-admin-modules">
          <nav aria-label="后台模块">
            <div v-for="group in adminModuleGroups" :key="group.name" class="admin-nav-group">
              <span class="admin-nav-group-label">{{ group.name }}</span>
              <button v-for="item in group.items" :key="item.id" type="button" :class="{ active: activeTab === item.id }"
                :aria-pressed="activeTab === item.id" @click="activeTab = item.id">
                <el-icon><component :is="item.icon" /></el-icon>
                <span>{{ item.label }}</span><i v-if="item.badge !== undefined">{{ item.badge }}</i>
              </button>
            </div>
          </nav>
        </div>

        <div class="admin-user">
          <strong>{{ adminAuth.user?.nickname || adminAuth.user?.username }}</strong>
          <small>管理员会话</small>
          <button type="button" class="admin-exit" :disabled="logoutBusy" @click="exitAdmin">{{ logoutBusy ? '正在退出…' : '退出登录' }}</button>
        </div>
      </aside>

      <main>
        <header>
          <h1>
            {{
              activeTab === 'identities' ? '身份审核' : activeTab === 'overview'
                ? '运营总览'
                : activeTab === 'knowledge'
                ? '知识审核'
                : activeTab === 'contact'
                  ? '意见收件箱'
                  : activeTab === 'feedback'
                    ? '回答反馈'
                    : activeTab === 'documents'
                      ? '资料管理'
                    : activeTab === 'evaluation'
                        ? '检索评测'
                    : activeTab === 'career'
                      ? '企业与招聘'
                    : activeTab === 'usage'
                      ? '模型用量'
                    : '导入资料'
            }}
          </h1>
          <span>
            {{
              activeTab === 'identities' ? '核实教师、辅导员和书记的身份申请' : activeTab === 'overview'
                ? '待办队列、访问概况与同步状态'
                : activeTab === 'knowledge'
                ? '审核用户补充的校园信息并入库'
                : activeTab === 'contact'
                  ? '集中处理来自网站的反馈与建议'
                  : activeTab === 'feedback'
                    ? '跟进用户对回答的评价与待修内容'
                    : activeTab === 'documents'
                      ? '管理本校资料发布状态与官网来源核对'
                      : activeTab === 'evaluation'
                        ? '维护固定评测题集并检验召回命中率'
                    : activeTab === 'career'
                      ? '核实并管理企业与岗位目录'
                    : activeTab === 'usage'
                      ? '全站日/月预算与近 24 小时模型用量'
                    : '解析官网链接、PDF 或 Word 后发布入库'
            }}
          </span>
        </header>

      <div v-if="!loading && visibleLoadErrors.length" class="admin-load-error" role="alert">
        <div><p v-for="message in visibleLoadErrors" :key="message">{{ message }}</p></div>
        <button type="button" :disabled="actionBusy" @click="loadInbox">重新读取</button>
      </div>
      <p v-if="actionRunning" class="editor-return" role="status">正在处理本次操作，请勿重复提交。关闭页面或取消请求不保证撤销服务端已提交的处理。</p>
      <div v-if="activeTab !== 'import' && (importCheckpoint.isDirty() || batchImport?.dirty || batchImport?.busy)" class="editor-return" role="status">
        <span>{{ batchImport?.busy ? '批量资料仍在处理中，可返回查看结果' : '有未发布的资料填写，仅保留在当前页面' }}</span>
        <button type="button" @click="activeTab = 'import'">继续编辑</button>
      </div>
      <div v-for="item in catalogReturns" :key="item.tab" class="editor-return" role="status">
        <span>{{ item.panel.busy ? `${item.label}仍在处理中，可返回查看结果` : `${item.label}有未保存的填写，仅保留在当前页面` }}</span>
        <button type="button" @click="activeTab = item.tab">返回{{ item.label }}</button>
      </div>
      <div v-if="activeTab !== 'identities' && (identityPanel?.dirty || identityPanel?.busy)" class="editor-return" role="status"><span>{{ identityPanel?.busy ? '身份审核仍在处理中' : '身份审核有未保存的核验说明' }}</span><button type="button" @click="activeTab = 'identities'">返回身份审核</button></div>

      <section v-if="loading" class="empty-state loading-state">
        <i></i><strong>正在读取审核任务</strong>
      </section>

      <section v-else-if="activeTab === 'overview'" class="overview-panel">
        <div class="overview-toolbar">
          <span>{{ overviewUpdatedAt ? `读取于 ${formatDate(overviewUpdatedAt)}` : '尚未读取' }} · 仅本校授权数据</span>
          <button type="button" @click="loadInbox">刷新数据</button>
        </div>
        <div v-if="overviewLoadFailed || !overview" class="empty-state overview-unavailable">
          <strong>暂时无法读取统计数据</strong>
          <span>其他管理功能仍可使用。请确认服务已更新后重试。</span>
          <button type="button" @click="refreshOverview()">重试</button>
        </div>
        <template v-else>
          <WebsiteStatistics :owner="editorOwner" @navigate="activeTab = $event" />
          <OperationsCockpit :overview="overview" :actions="overviewActions" :usage="modelUsage"
            :usage-unavailable="usageLoadFailed" :unresolved-sources="syncHistoryKnown ? unresolvedSources : null" :failed-details-available="!sectionErrors.jobs && failedBackgroundJobs.length > 0" @navigate="activeTab = $event" />
          <section class="overview-section failed-jobs" aria-labelledby="failed-jobs-title">
            <div class="overview-section-heading">
              <div><h2 id="failed-jobs-title">资料同步历史</h2></div>
              <div class="failed-jobs-head-actions">
                <small v-if="!sectionErrors.jobs">{{ totalFailureGroups }} 组来源曾有失败记录</small>
                <button v-if="failedBackgroundJobs.length && !sectionErrors.jobs" type="button" class="clear-resolved-btn"
                  :disabled="Boolean(processingKey) || actionBusy" @click="clearResolvedJobs">
                  {{ processingKey === 'clear-resolved-jobs' ? '清理中…' : '清理已恢复/失效记录' }}
                </button>
              </div>
            </div>
            <p class="job-runtime" :class="{ paused: jobRuntime?.enabled === false }" role="status">{{ syncSummary }}</p>
            <div id="failed-job-history">
              <div v-for="item in visibleFailedJobs" :key="item.key" class="overview-queue-row failed-job-row">
                <details class="failed-job-details">
                  <summary>
                    <span class="failed-job-heading"><b>{{ item.document?.title || `${jobTypeLabel(item.type)} #${item.refId || '—'}` }}</b><small>{{ item.historyCount }} 条失败记录</small></span>
                    <span :id="`source-job-${item.key}`" class="failed-job-reason" :class="{ 'deferred-source': item.retryAt }">
                      {{ item.retired ? item.retiredLabel : item.type === 'KNOWLEDGE_REFRESH' && sourceChecks[item.refId]
                        ? sourceCheckLabel(sourceChecks[item.refId]) : item.recovered ? '来源检查已完成 · '+formatAdminDate(item.checkedAt)
                        : item.retryAt ? delayedSourceLabel(item.retryAt)
                        : item.active ? (item.active === 'PENDING' ? '等待检查来源' : '正在检查来源')
                        : failedKnowledgeReason(item.records[0]) }}
                    </span>
                    <svg viewBox="0 0 20 20" fill="none" stroke="currentColor" stroke-width="1.6" aria-hidden="true"><path d="m7 5 5 5-5 5" /></svg>
                  </summary>
                  <p>最后失败：{{ formatAdminDate(item.records[0].updatedAt) }}</p>
                  <a v-if="safeExternalUrl(item.document?.sourceUrl)" :href="safeExternalUrl(item.document.sourceUrl)" target="_blank" rel="noopener noreferrer">打开来源 ↗</a>
                  <button v-if="!item.retired && !sectionErrors.updates && candidateForSource(item.refId)"
                    type="button" @click="openSourceCandidate(item.refId)">查看待核读稿</button>
                  <button v-if="item.document" type="button" :disabled="actionBusy || editorLoading" @click="editDocument(item.document)">核对资料</button>
                  <button v-if="jobRuntime?.enabled === true && canRetryJob(item)" type="button"
                    :aria-describedby="item.retryAt ? `source-job-${item.key}` : undefined"
                    :aria-label="!processingKey && item.retryAt && item.document ? `立即检查 ${item.document.title}` : undefined"
                    :disabled="processingKey || actionBusy" @click="retryJob(item.records[0])">
                    {{ processingKey === `retry-job-${item.records[0].id}` ? '入队中…' : item.retryAt ? '立即检查' : '重试' }}
                  </button>
                  <button type="button" :disabled="Boolean(processingKey) || actionBusy" @click="dismissFailedJob(item.records[0])">
                    {{ processingKey === `dismiss-job-${item.records[0].id}` ? '处理中…' : '忽略记录' }}
                  </button>
                </details>
              </div>
            </div>
            <button v-if="failedJobGroups.length > 5" type="button" class="failed-jobs-more" :aria-expanded="showAllFailedJobs" aria-controls="failed-job-history" @click="showAllFailedJobs = !showAllFailedJobs">{{ showAllFailedJobs ? '收起' : `展开 ${failedJobGroups.length} 组` }}</button>
            <p v-if="!failedBackgroundJobs.length && !sectionErrors.jobs">本次没有失败记录。</p>
          </section>
        </template>
      </section>

      <section v-else-if="activeTab === 'knowledge'" class="review-list">
        <div v-if="sectionErrors.submissions" class="empty-state"><strong>待审核资料尚未读取成功</strong><span>这不表示审核队列为空，请重试</span></div>
        <div v-else-if="submissions.length === 0" class="empty-state">
          <el-icon><Check /></el-icon>
          <strong>待审核内容已经清空</strong>
          <span>新的用户补充会自动出现在这里</span>
        </div>

        <article v-for="item in submissions" v-else :key="item.id" class="review-card">
          <div class="card-meta">
            <span>待审核</span><time>{{ formatDate(item.createdAt) }}</time>
          </div>
          <h2>{{ item.question }}</h2>
          <p>{{ item.content }}</p>
          <a
            v-if="safeExternalUrl(item.sourceUrl)"
            :href="safeExternalUrl(item.sourceUrl)"
            target="_blank"
            rel="noopener noreferrer"
            >查看用户提供的来源 ↗</a
          >

          <div v-if="rejectionId === item.id" class="reject-panel">
            <textarea
              v-model="rejectionNotes[item.id]"
              :disabled="actionBusy"
              maxlength="500"
              rows="3"
              placeholder="填写拒绝原因，便于后续追踪"
            ></textarea>
            <div>
              <button type="button" :disabled="actionBusy" @click="rejectionId = null">取消</button>
              <button type="button" :disabled="Boolean(processingKey) || actionBusy" @click="reject(item)">
                {{ processingKey === `reject-${item.id}` ? '处理中…' : '确认拒绝' }}
              </button>
            </div>
          </div>
          <div v-else-if="mergeSubmissionId === item.id" class="reject-panel merge-panel">
            <label>选择本校已发布资料
              <SelectField v-model="mergeDocumentId" :disabled="actionBusy" @change="mergeDraft = null">
                <option value="">请选择资料</option>
                <option v-for="doc in documents.filter((entry) => entry.status === 'PUBLISHED')"
                  :key="doc.id" :value="doc.id">#{{ doc.id }} {{ doc.title }}</option>
              </SelectField>
            </label>
            <button type="button" :disabled="!mergeDocumentId || actionBusy" @click="prepareMerge(item)">读取并预览合并内容</button>
            <template v-if="mergeDraft">
              <p>请核对合并后的全文；确认后新版本发布，旧版本保留并下架。</p>
              <label>新版本标题<input v-model="mergeDraft.title" :disabled="actionBusy" maxlength="200" /></label>
              <label>新版本正文<textarea v-model="mergeDraft.content" :disabled="actionBusy" maxlength="100000" rows="9"></textarea></label>
            </template>
            <div>
              <button type="button" :disabled="actionBusy" @click="mergeSubmissionId = null; mergeDraft = null; mergeDocumentId = ''">取消</button>
              <button type="button" :disabled="!mergeDraft || Boolean(processingKey) || actionBusy" @click="confirmMerge(item)">
                {{ processingKey === `merge-${item.id}` ? '正在合并…' : '确认合并并发布' }}
              </button>
            </div>
          </div>
          <div v-else class="card-actions">
            <button type="button" :disabled="actionBusy" @click="rejectionId = item.id">拒绝</button>
            <button type="button" :disabled="actionBusy" @click="mergeSubmissionId = item.id; mergeDocumentId = ''; mergeDraft = null; mergeReadSequence++">合并到现有资料</button>
            <button type="button" :disabled="Boolean(processingKey) || actionBusy" @click="approve(item)">
              {{ processingKey === `approve-${item.id}` ? '正在写入…' : '通过并加入知识库' }}
            </button>
          </div>
        </article>
      </section>

      <section v-else-if="activeTab === 'contact'" class="review-list contact-list">
        <div v-if="sectionErrors.contacts" class="empty-state"><strong>意见收件箱尚未读取成功</strong><span>不会将读取失败当作没有意见，请重试</span></div>
        <div v-else-if="contacts.length === 0" class="empty-state">
          <el-icon><ChatDotRound /></el-icon>
          <strong>暂时没有新意见</strong>
          <span>用户提交的意见会直接汇总在这里</span>
        </div>

        <article
          v-for="item in contacts"
          v-else
          :key="item.id"
          class="review-card contact-card"
          :class="{ handled: item.status === 'HANDLED' }"
        >
          <div class="card-meta">
            <span>{{ item.status === 'HANDLED' ? '已处理' : '新消息' }}</span>
            <time>{{ formatDate(item.createdAt) }}</time>
          </div>
          <h2>{{ item.subject }}</h2>
          <p>{{ item.message }}</p>
          <dl>
            <div>
              <dt>称呼</dt>
              <dd>{{ item.name }}</dd>
            </div>
            <div>
              <dt>联系方式</dt>
              <dd>{{ item.contact }}</dd>
            </div>
          </dl>
          <div class="card-actions">
            <span v-if="item.status === 'HANDLED'">这条消息已完成跟进</span>
            <button
              v-else
              type="button"
              :disabled="Boolean(processingKey) || actionBusy"
              @click="markHandled(item)"
            >
              {{ processingKey === `contact-${item.id}` ? '正在更新…' : '标记已处理' }}
            </button>
          </div>
        </article>
      </section>

      <section v-else-if="activeTab === 'import'" class="import-panel">
        <form class="import-form" :aria-busy="importLoading || previewLoading || importConfirming" @submit.prevent="submitImport">
          <div class="import-form-heading">
            <div>
              <h2>{{ revisionOf ? `修订资料 #${revisionOf}` : '编辑本校资料' }}</h2>
            </div>
            <el-icon><Upload /></el-icon>
          </div>
          <p v-if="importError" class="editor-error" role="alert">{{ importError }}</p>
          <div v-if="importSuccess && !importCheckpoint.isDirty()" class="editor-success" role="status"><p>{{ importSuccess }}</p><button type="button" @click="activeTab = 'documents'">查看资料列表</button></div>
          <p class="import-notice">
            可从学校官网链接、PDF 或 Word 解析，也可直接填写。发布前请核对正文、来源和有效期。
          </p>

          <fieldset class="editor-fields" :disabled="importLoading || previewLoading || editorLoading || importConfirming">
          <legend class="visually-hidden">资料内容与来源</legend>
          <div v-if="!revisionOf" class="import-source" :aria-busy="previewLoading">
            <div class="import-source-heading">
              <strong>从已有资料开始</strong>
              <span>只解析，不会自动发布</span>
            </div>
            <div class="import-source-actions">
              <label class="import-source-url">
                <span>学校官网链接</span>
                <input
                  v-model="previewUrl"
                  type="url"
                  inputmode="url"
                  placeholder="https://www.tsguas.edu.cn/…"
                  @keydown.enter.prevent="previewFromUrl"
                />
              </label>
              <button type="button" :disabled="previewLoading || !previewUrl.trim()" @click="previewFromUrl">
                {{ previewLoading ? '解析中…' : '预览链接' }}
              </button>
              <label class="import-source-file">
                <span>上传 PDF / Word</span>
                <input
                  ref="importFileInput"
                  type="file"
                  accept=".pdf,.doc,.docx"
                  :disabled="previewLoading"
                  @change="previewFromFile"
                />
              </label>
            </div>
            <p v-for="warning in previewResult?.warnings || []" :key="warning" class="import-preview-status" role="status">{{ warning }}</p>
            <p v-if="previewResult" class="import-preview-status" role="status">
              已解析 {{ previewResult.sourceType === 'URL' ? '网页' : '文件' }}，正文约
              {{ previewResult.content.length.toLocaleString('zh-CN') }} 字。
              <template v-if="previewResult.duplicateDocumentId">
                与资料 #{{ previewResult.duplicateDocumentId }} 正文相同，请勿重复发布。
              </template>
              <template v-else-if="previewResult.conflictingDocumentIds?.length">
                与资料 #{{ previewResult.conflictingDocumentIds.join('、#') }} 标题或来源冲突，请先核对并修订旧版。
                <button type="button" class="import-conflict-link" @click="activeTab = 'documents'">
                  查看资料管理
                </button>
              </template>
            </p>
          </div>

          <div class="import-grid">
            <label>
              <span>资料标题</span>
              <input v-model="importForm.title" maxlength="200" placeholder="例如：图书馆开放时间" />
            </label>
            <label>
              <span>资料分类</span>
              <input v-model="importForm.category" maxlength="50" placeholder="校园事务" />
            </label>
            <label>
              <span>发布部门</span>
              <input v-model="importForm.sourceDepartment" maxlength="100" placeholder="例如：图书馆" />
            </label>
            <label>
              <span>原始链接</span>
              <input v-model="importForm.sourceUrl" maxlength="1000" placeholder="https://…" />
            </label>
          </div>

          <section class="knowledge-dates" aria-labelledby="official-dates-title">
            <h3 id="official-dates-title">来源日期与适用期</h3>
            <p>发布时间和生效时间按原文填写。到达引用截止时间后，本站停止将资料用于当前问题的回答。</p>
            <div class="import-grid">
            <label>
              <span>官方发布时间</span>
              <DateTimeField v-model="importForm.publishedAt" aria-label="官方发布时间" />
            </label>
            <label>
              <span>官方生效时间</span>
              <DateTimeField v-model="importForm.effectiveAt" aria-label="官方生效时间" />
            </label>
            <label>
              <span>本站引用截止</span>
              <DateTimeField v-model="importForm.expiresAt" aria-label="本站引用截止" />
            </label>
            </div>
          </section>
          <section class="knowledge-dates" aria-labelledby="review-dates-title">
            <h3 id="review-dates-title">本站核读</h3>
            <p>核对原文后填写；复核到期不代表官方资料失效。</p>
            <div class="import-grid">
              <label><span>已核读时间</span><DateTimeField v-model="importForm.reviewedAt" aria-label="已核读时间" /></label>
              <label><span>下次复核时间</span><DateTimeField v-model="importForm.reviewAfter" aria-label="下次复核时间" /></label>
            </div>
            <label class="import-content-field"><span>核读依据</span><textarea v-model="importForm.reviewNote" maxlength="1000" rows="2" placeholder="例如：已核对学校官网原文，确认开放时间未变。"></textarea></label>
          </section>

          <label class="import-content-field">
            <span>资料正文</span>
            <textarea
              v-model="importForm.content"
              maxlength="100000"
              rows="14"
              placeholder="粘贴学校通知、办事流程或场馆规则正文…"
            ></textarea>
            <small class="editor-meta">{{ importForm.content.length.toLocaleString('zh-CN') }} / 100,000 字 · {{ importCheckpoint.isDirty() ? '有未发布修改' : '尚无未发布修改' }} · 不自动发布</small>
          </label>
          </fieldset>

          <div class="import-form-actions">
            <span>{{ revisionOf ? '请核实修改后的正文；旧版本将保留并下架' : '同一学校、相同正文不会重复写入' }}</span>
            <button v-if="revisionOf || importCheckpoint.isDirty()" type="button" :disabled="importLoading || previewLoading || editorLoading || importConfirming" @click="cancelImport">{{ revisionOf ? '取消修订' : '清空编辑' }}</button>
            <button type="submit" :disabled="importLoading || previewLoading || editorLoading || importConfirming">
              {{ importLoading ? '正在保存…' : revisionOf ? '发布新版本' : '确认发布' }}
            </button>
          </div>
        </form>
      </section>

      <section v-else-if="activeTab === 'usage'" class="usage-panel">
        <AiBudgetPanel />
        <p class="usage-estimate-note">已取消个人每日 Token 额度限制，全员账号均不设每日个人上限，实际用量照常记录；仍遵循已配置的限流、并发及全站日/月预算保护规则。</p>
        <div v-if="usageLoadFailed" class="empty-state">
          <strong>模型用量暂时无法读取</strong>
          <span>请确认后端已重启并创建 ai_model_usage 表</span>
        </div>
        <div v-else-if="modelUsage.length === 0" class="empty-state">
          <el-icon><DataAnalysis /></el-icon>
          <strong>本校最近 24 小时没有已保存回答的用量记录</strong>
          <span>失败和重试请看上方全站预算，本区不是完整费用账单</span>
        </div>
        <article v-for="item in modelUsage" v-else :key="`${item.provider}-${item.model}`" class="usage-card">
          <span>{{ providerName(item.provider) }} · {{ item.model || '模型未知' }}</span>
          <strong>{{ formatTokens(item.totalTokens) }} <small>Token</small></strong>
          <dl>
            <div><dt>已保存回答</dt><dd>{{ formatCount(item.requestCount) }}</dd></div>
            <div><dt>输入</dt><dd>{{ formatTokens(item.promptTokens) }}</dd></div>
            <div><dt>输出</dt><dd>{{ formatTokens(item.completionTokens) }}</dd></div>
            <div><dt>估算费用</dt><dd>{{ formatCost(item.estimatedCostCny) }}</dd></div>
          </dl>
          <p class="usage-estimate-note">按当前配置单价估算，非供应商账单；单价未配置或供应商未返回 Token 时不显示金额。</p>
        </article>
      </section>


      <section v-else-if="activeTab === 'documents'" class="review-list">
        <div class="document-toolbar">
          <label>查找资料<input v-model="documentQuery" type="search" maxlength="200" placeholder="标题、分类、部门或编号" /></label>
          <label>发布状态<SelectField v-model="documentStatus"><option value="ALL">全部状态</option><option value="PUBLISHED">已发布</option><option value="SOURCE_WITHDRAWN">官网已撤销</option><option value="ARCHIVED">已下架 / 历史</option></SelectField></label>
          <button type="button" @click="activeTab = 'import'">{{ importCheckpoint.isDirty() || revisionOf ? '继续编辑资料' : '新增资料' }}</button>
        </div>
        <p v-if="!sectionErrors.documents" class="document-results" role="status">当前列表 {{ documents.length }} 份 · 符合筛选 {{ filteredDocuments.length }} 份</p>
        <p v-if="sourceReviewIsEmpty" class="document-results source-review-empty" role="status">本次加载暂无待核对的来源变化。仅代表已检查的来源，不代表全站资料已收齐。</p>
        <div v-if="sectionErrors.updates" class="source-update-readback">
          <p role="status">{{ sectionErrors.updates }}</p>
          <button type="button" @click="rereadSourceUpdates">重新读取官网更新</button>
        </div>
        <details v-if="updateCandidates.length" ref="sourceUpdateSection" class="source-update-section">
          <summary class="source-update-heading">
            <div><h2 id="source-update-title">官网来源核对</h2></div>
            <small>{{ updateCandidates.length }} 项</small>
          </summary>
          <div class="source-update-list">
          <p class="document-results">完整网页与知识摘要不同，不等于官网修订。先对照已发布资料，核对正文、年份和附件。</p>
          <article v-for="item in updateCandidates" :key="item.id" class="review-card source-update-card">
            <div class="card-meta"><span>{{ item.status === 'WITHDRAWN' ? '官网已撤销' : item.status === 'RESTORE_READY' ? '待核对恢复' : '待核对来源' }}</span><time>{{ formatDate(item.detectedAt) }}</time></div>
            <h2 :id="`source-update-${item.id}`" tabindex="-1">{{ item.detectedTitle || item.currentTitle }}</h2>
            <p v-if="item.reviewHint" class="import-preview-status" role="status">{{ item.reviewHint }}</p>
            <a v-if="safeExternalUrl(item.sourceUrl)" :href="safeExternalUrl(item.sourceUrl)" target="_blank" rel="noopener noreferrer">查看官网来源 ↗</a>
            <details><summary>{{ item.status === 'WITHDRAWN' ? '查看撤销说明' : '预览官网正文' }}</summary><p>{{ item.detectedContent }}</p></details>
            <button type="button" class="source-compare-button" :disabled="sourceComparisons[item.id]?.loading" @click="comparePublishedSource(item)">{{ sourceComparisons[item.id]?.loading ? '正在读取…' : '对照库内资料' }}</button>
            <p v-if="sourceComparisons[item.id]?.error" role="alert">{{ sourceComparisons[item.id].error }}</p>
            <details v-if="sourceComparisons[item.id]?.content" open class="source-published-comparison">
              <summary>{{ sourceComparisons[item.id].status === 'SOURCE_WITHDRAWN' ? '暂停引用' : '已发布' }} · v{{ sourceComparisons[item.id].version }} · {{ sourceComparisons[item.id].title }}</summary>
              <p>{{ sourceComparisons[item.id].content }}</p>
            </details>
            <div class="card-actions">
              <button v-if="['PENDING', 'READY', 'INCOMPLETE'].includes(item.status)" type="button" :disabled="Boolean(processingKey) || actionBusy" @click="dismissDetectedUpdate(item)">忽略本次变化</button>
              <button v-if="['PENDING', 'WITHDRAWN', 'RESTORE_READY'].includes(item.status)" type="button" :disabled="Boolean(processingKey) || actionBusy || jobRuntime?.enabled !== true || checkBlocking(sourceChecks[item.documentId])" @click="recheckSourceCandidate(item)">重新检查官网来源</button>
              <button v-if="item.status === 'INCOMPLETE'" type="button" :disabled="Boolean(processingKey) || actionBusy" @click="editDocument({ id: item.documentId })">核读后修订资料</button>
              <button v-if="item.status !== 'WITHDRAWN'" type="button" :disabled="Boolean(processingKey) || actionBusy || item.canApply !== true" @click="applyDetectedUpdate(item)">{{ item.canApply !== true ? '需完整核读后修订' : actionRunning ? '正在处理…' : item.status === 'RESTORE_READY' ? '核对后恢复引用' : '核对后发布新版本' }}</button>
            </div>
          </article>
          </div>
        </details>
        <div v-if="sectionErrors.documents" class="empty-state"><strong>资料列表尚未读取成功</strong><span>请使用上方「重新读取」，不会用空列表覆盖已有资料</span></div>
        <div v-else-if="documents.length === 0" class="empty-state">
          <strong>还没有本校资料</strong><span>导入资料或审核用户补充后会显示在这里</span>
        </div>
        <div v-else-if="filteredDocuments.length === 0" class="empty-state"><strong>没有符合筛选的资料</strong><span>尝试更短的关键词或切换发布状态</span><button type="button" @click="documentQuery = ''; documentStatus = 'ALL'">清除筛选</button></div>
        <article v-for="item in filteredDocuments" v-else :key="item.id" class="review-card">
          <div class="card-meta"><span class="document-state" :class="item.status === 'PUBLISHED' ? 'is-published' : 'is-archived'">{{ item.status === 'PUBLISHED' ? '已发布' : item.status === 'SOURCE_WITHDRAWN' ? '官网已撤销' : '已下架' }}</span>
            <time>v{{ item.versionNumber || 1 }} · #{{ item.id }}</time></div>
          <h2>{{ item.title }}</h2>
          <p>{{ item.category }} · {{ item.sourceDepartment || '来源未填写' }}</p>
          <p v-if="item.expiresAt">{{ item.reviewedAt ? '本站引用截止' : '收录期限待核' }} {{ formatDate(item.expiresAt, true) }}</p>
          <p v-if="item.reviewedAt || item.reviewAfter" class="document-review-dates"><template v-if="item.reviewedAt">上次核读 {{ formatDate(item.reviewedAt, true) }}</template><template v-if="item.reviewAfter"> · 下次复核 {{ formatDate(item.reviewAfter, true) }}</template></p>
          <p v-if="sourceChecks[item.id]" role="status" class="document-results">{{ sourceCheckLabel(sourceChecks[item.id]) }}</p>
          <div class="card-actions">
            <button type="button" @click="showVersions(item)">版本记录</button>
            <button v-if="item.automaticRefreshAllowed === true"
              type="button" :disabled="Boolean(processingKey) || actionBusy || jobRuntime?.enabled !== true || checkBlocking(sourceChecks[item.id])" @click="checkDocumentUpdate(item)">
              {{ jobRuntime?.enabled === false ? '自动更新已暂停' : processingKey === `check-update-${item.id}` ? '正在安排…' : '检查官网更新' }}
            </button>
            <button v-if="!sectionErrors.updates && sourceChecks[item.id]?.status === 'DONE' && candidateForSource(item.id)"
              type="button" @click="openSourceCandidate(item.id)">查看待核读稿</button>
            <button v-if="item.status === 'PUBLISHED'" type="button" :disabled="editorLoading || importLoading || previewLoading || importConfirming" @click="editDocument(item)">{{ editorLoading ? '正在读取…' : '编辑并发布新版本' }}</button>
            <button v-if="item.status === 'PUBLISHED' || (item.status === 'ARCHIVED' && !item.hasSuccessor)"
              type="button" :disabled="qualityBusy || actionBusy" @click="toggleDocument(item)">
              {{ item.status === 'PUBLISHED' ? '下架资料' : '重新发布' }}
            </button>
          </div>
          <p v-for="version in versionHistories[item.id] || []" :key="version.id">
            v{{ version.versionNumber }} · {{ version.title }} ·
            {{ version.status === 'PUBLISHED' ? '当前发布' : '历史版本' }}
          </p>
        </article>
      </section>

      <section v-else-if="activeTab === 'evaluation'" class="review-list">
        <div class="review-card quality-controls">
          <h2>固定问题评测集</h2>
          <p>先选本校已核实资料，再写用户可能提出的问法。命中率只衡量资料召回，不等于最终答案正确率。</p>
          <p>资料修订后，评测会沿版本记录核对当前有效版本，原题保留；资料下架或过期仍计为未命中。</p>
          <form class="quality-form" @submit.prevent="addEvaluation">
            <input v-model="evaluationForm.question" aria-label="评测问题" :disabled="qualityBusy || actionBusy" maxlength="500" placeholder="例如：图书馆周末几点关门？" />
            <SelectField v-model="evaluationForm.expectedDocumentId" aria-label="标准资料" :disabled="qualityBusy || actionBusy">
              <option value="">选择标准资料</option>
              <option v-for="item in documents.filter((doc) => doc.status === 'PUBLISHED')"
                :key="item.id" :value="item.id">#{{ item.id }} {{ item.title }}</option>
            </SelectField>
            <button type="submit" :disabled="qualityBusy || actionBusy">加入题集</button>
          </form>
          <div class="card-actions">
            <button type="button" :disabled="qualityBusy || actionBusy || evaluationCases.length === 0"
              @click="evaluateKnowledge">运行固定题集</button>
            <button type="button" :disabled="qualityBusy || actionBusy" @click="indexKnowledge">建立下一批向量索引</button>
          </div>
          <p v-if="evaluationReport">
            命中 {{ evaluationReport.hitsAtFive }}/{{ evaluationReport.total }} ·
            Recall@5 {{ (evaluationReport.recallAtFive * 100).toFixed(1) }}% ·
            MRR {{ evaluationReport.meanReciprocalRank.toFixed(2) }}
          </p>
        </div>
        <article v-for="item in evaluationCases" :key="item.id" class="review-card">
          <div class="card-meta"><span>固定问题 #{{ item.id }}</span>
            <span v-if="evaluationReport">{{ evaluationReport.cases.find((entry) => entry.id === item.id)?.rank
              ? `第 ${evaluationReport.cases.find((entry) => entry.id === item.id).rank} 位` : '未命中' }}</span></div>
          <h2>{{ item.question }}</h2><p>{{ evaluationTargetLabel(item, evaluationReport) }}</p>
          <div class="card-actions"><button type="button" :disabled="qualityBusy || actionBusy"
            @click="removeEvaluation(item)">移除</button></div>
        </article>
      </section>

      <section v-else-if="activeTab === 'feedback'" class="review-list feedback-list">
        <div v-if="sectionErrors.feedback" class="empty-state"><strong>回答反馈尚未读取成功</strong><span>请重试读取，其他后台模块仍可使用</span></div>
        <div v-else-if="feedback.length === 0" class="empty-state">
          <el-icon><Check /></el-icon>
          <strong>暂时没有回答反馈</strong>
          <span>用户在聊天中评价回答后会显示在这里</span>
        </div>

        <article
          v-for="item in feedback"
          v-else
          :key="item.id"
          class="review-card feedback-card"
          :class="{ helpful: item.helpful }"
        >
          <div class="card-meta">
            <span>{{ item.helpful ? '有帮助' : '需要改进' }}</span>
            <time>{{ formatDate(item.updatedAt) }}</time>
          </div>
          <h2>{{ item.questionContent || '未找到对应问题' }}</h2>
          <p class="answer-preview">{{ item.answerContent }}</p>
          <blockquote v-if="item.reason">{{ item.reason }}</blockquote>
          <p v-if="item.resolutionNote" class="resolution-note">
            已处理：{{ item.resolutionNote }}
            <span v-if="item.resolvedDocumentId"> · 关联资料 #{{ item.resolvedDocumentId }}</span>
          </p>
          <form v-else-if="!item.helpful" class="quality-form feedback-resolution"
            @submit.prevent="resolveFeedback(item)">
            <input v-model="resolutionDrafts[item.id].note" :disabled="actionBusy" maxlength="500"
              placeholder="核实结果或具体修复说明" />
            <SelectField v-model="resolutionDrafts[item.id].documentId" :disabled="actionBusy">
              <option value="">不关联资料</option>
              <option v-for="doc in documents.filter((entry) => entry.status === 'PUBLISHED')"
                :key="doc.id" :value="doc.id">#{{ doc.id }} {{ doc.title }}</option>
            </SelectField>
            <button type="submit" :disabled="qualityBusy || actionBusy">标记已处理</button>
          </form>
          <div class="feedback-user">
            来自 {{ item.nickname || item.username }} · 消息 #{{ item.messageId }}
          </div>
        </article>
      </section>
      <!-- Keep this in-memory editor mounted across admin module switches. -->
      <section v-if="adminAuth.user && catalogMounted.identities" v-show="!loading && activeTab === 'identities'" ref="identityReviewElement" class="identity-review-workspace"><TeachingIdentityPanel ref="identityPanel" admin /></section>
      <AdminBatchImportPanel v-if="adminAuth.user" v-show="!loading && activeTab === 'import'"
        ref="batchImport" :school-id="adminAuth.user.schoolId" @published="refreshDocumentsAfterImport" />
      <AdminCareerPanel v-if="adminAuth.user && catalogMounted.career" v-show="!loading && activeTab === 'career'" ref="careerPanel" />
    </main>
    </div>
  </div>
</template>

<style scoped>
.identity-review-workspace:focus-visible{outline:2px solid var(--assistant-accent,#2b63cf);outline-offset:4px}
.admin-staff-issue{display:flex;align-items:center;justify-content:space-between;gap:10px;min-height:44px;padding:9px 12px;border-radius:10px;background:var(--assistant-soft,#e5edf9);color:var(--assistant-accent,#214b85);font-size:14px;font-weight:650;text-decoration:none}
.admin-staff-issue:focus-visible{outline:2px solid currentColor;outline-offset:2px}
.resolution-note {
  padding: 12px 14px;
  color: #27623c;
  background: #f0f8f1;
  border-radius: 12px;
}
.quality-form {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(170px, 0.65fr) auto;
  gap: 10px;
  margin: 20px 0;
}
.quality-form input,
.quality-form select {
  min-width: 0;
  padding: 11px 14px;
  border: 1px solid #d9dce3;
  border-radius: 12px;
  background: #fff;
  font: inherit;
}
.quality-form button {
  padding: 11px 18px;
  color: #fff;
  background: #1769c2;
  border-radius: 12px;
}
@media (max-width: 720px) {
  .quality-form { grid-template-columns: 1fr; }
}
.admin-console-shell {
  min-height: 100svh;
  background: #f6f7f9;
  color: #1c2433;
}
.admin-page {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr);
  gap: 24px;
  max-width: 1320px;
  margin: 0 auto;
  padding: clamp(18px, 2.5vw, 28px);
  color: #1c2433;
  background: transparent;
  align-items: start;
}
button {
  color: inherit;
  border: 0;
  cursor: pointer;
}
.admin-sidebar {
  position: sticky;
  top: 76px;
  display: flex;
  padding: 12px 10px;
  flex-direction: column;
  background: #ffffff;
  border: 1px solid #dfe4ec;
  border-radius: 14px;
}
.admin-nav-group + .admin-nav-group {
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid #edf0f5;
}
.admin-nav-group-label {
  display: block;
  padding: 0 10px 6px;
  color: #7c8799;
  font-size: 11px;
  font-weight: 620;
  letter-spacing: 0.04em;
}
.admin-user {
  display: flex;
  flex-direction: column;
}
.admin-user small {
  margin-top: 2px;
  color: #7c8799;
  font-size: 11px;
}
.admin-sidebar nav {
  display: flex;
  gap: 2px;
  flex-direction: column;
}
.admin-sidebar nav button {
  display: grid;
  grid-template-columns: 18px 1fr auto;
  gap: 9px;
  align-items: center;
  width: 100%;
  min-height: 40px;
  padding: 0 10px;
  color: #505c70;
  font-size: 13.5px;
  font-weight: 520;
  text-align: left;
  background: transparent;
  border-radius: 9px;
  transition: background-color 140ms ease, color 140ms ease;
}
.admin-sidebar nav button:hover {
  background: #f3f6fa;
  color: #1c2433;
}
.admin-sidebar nav button.active {
  color: #176653;
  background: #eaf5f0;
  font-weight: 620;
}
.admin-sidebar nav i {
  min-width: 20px;
  padding: 2px 6px;
  color: #176653;
  font-size: 11px;
  font-weight: 640;
  font-style: normal;
  text-align: center;
  background: #dff0e8;
  border-radius: 999px;
}
.admin-user {
  gap: 2px;
  margin-top: 14px;
  padding: 12px 10px 4px;
  border-top: 1px solid #edf0f5;
}
.admin-user strong {
  font-size: 13px;
  color: #1c2433;
}
.admin-exit {
  align-self: flex-start;
  margin-top: 8px;
  padding: 4px 0;
  color: #6b7280;
  font-size: 12px;
  background: transparent;
}
.admin-exit:hover { color: #b42318; }
main {
  width: 100%;
  max-width: 980px;
  margin: 0;
  padding: 2px 0 72px;
  min-width: 0;
}
header h1 {
  margin: 0;
  font-size: 24px;
  font-weight: 650;
  letter-spacing: -0.025em;
  color: #18202c;
}
header > span {
  display: block;
  max-width: 640px;
  margin-top: 6px;
  color: #5c677a;
  font-size: 13.5px;
  line-height: 1.55;
}
.overview-panel { margin-top: 22px; }
.overview-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  margin-bottom: 18px;
  color: #777980;
  font-size: 12px;
}
.overview-toolbar button,
.overview-section-heading button {
  padding: 7px 0;
  color: #0069d4;
  font-size: 12px;
  font-weight: 650;
  background: transparent;
}
.overview-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.overview-metric {
  display: flex;
  min-width: 0;
  min-height: 168px;
  flex-direction: column;
  align-items: flex-start;
  padding: 24px;
  text-align: left;
  background: #fff;
  border: 1px solid #e9eaed;
  border-radius: 20px;
  box-shadow: 0 8px 30px rgba(29, 29, 31, 0.025);
}
.overview-metric-action { transition: border-color 180ms ease, transform 180ms ease, box-shadow 180ms ease; }
.overview-metric-action:hover {
  border-color: #c7dafa;
  box-shadow: 0 12px 30px rgba(25, 82, 152, 0.065);
  transform: translateY(-2px);
}
.overview-metric > span { color: #65676e; font-size: 13px; font-weight: 600; }
.overview-metric strong {
  margin: 15px 0 10px;
  font-size: clamp(31px, 3vw, 42px);
  font-variant-numeric: tabular-nums;
  font-weight: 680;
  letter-spacing: -0.055em;
  line-height: 1;
}
.overview-metric small { margin-top: auto; color: #898b91; font-size: 11px; line-height: 1.5; }
.overview-metric-action small span { margin-left: 4px; color: #3075c3; }
.overview-metric-secondary { background: #f6f8fb; box-shadow: none; }
.overview-bottom {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
  margin-top: 14px;
}
.overview-section {
  min-width: 0;
  padding: 26px;
  background: #fff;
  border: 1px solid #e9eaed;
  border-radius: 22px;
}
.overview-section-heading {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 24px;
}
.overview-section-heading h2 { margin: 7px 0 0; font-size: 21px; font-weight: 660; letter-spacing: -.035em; }
.overview-section-heading small { color: #8d8f96; font-size: 11px; }
.overview-queue-row {
  display: grid;
  grid-template-columns: 1fr auto 15px;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 13px 0;
  text-align: left;
  background: transparent;
  border-top: 1px solid #f0f0f2;
}
.overview-queue-row span { color: #484a51; font-size: 13px; }
.overview-queue-row strong { font-size: 14px; font-variant-numeric: tabular-nums; }
.overview-queue-row i { color: #a0a2a8; font-size: 14px; font-style: normal; }
.failed-jobs { margin-top: 14px; }.failed-job-row { grid-template-columns: minmax(0,1fr) auto; }.failed-job-row button { min-height: 44px; padding: 0 12px; color: #8a3f13; font-size: 14px; font-weight: 500; background: #fff1e8; border-radius: 9px; }.failed-job-row button:disabled { opacity: .55; cursor: not-allowed; }
.failed-job-details { min-width: 0; }.failed-job-details summary { display: grid; grid-template-columns: minmax(0,1fr) 16px; gap: 4px 12px; min-height: 44px; cursor: pointer; list-style: none; }.failed-job-details summary::-webkit-details-marker { display: none; }.failed-job-heading { display: flex; align-items: baseline; justify-content: space-between; flex-wrap: wrap; gap: 4px 12px; }.failed-job-reason { grid-column: 1; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }.failed-job-details summary svg { grid-column: 2; grid-row: 1 / span 2; width: 16px; height: 16px; align-self: center; color: #596550; }.failed-job-details[open] summary svg { transform: rotate(90deg); }.failed-job-details p { margin: 12px 0 0; color: #596550; font-size: 14px; line-height: 1.6; overflow-wrap: anywhere; }.failed-jobs-more { min-height: 44px; padding: 8px 0; border: 0; background: transparent; color: var(--assistant-accent-hover, #4e387f); font: inherit; font-size: 14px; cursor: pointer; }
.failed-job-reason.deferred-source { white-space: normal; line-height: 1.45; }
@media (max-width: 760px) {
  .failed-jobs .overview-section-heading { flex-direction: column; align-items: flex-start; gap: 8px; }
  .failed-jobs .overview-section-heading > div { flex-shrink: 0; }
}
.overview-hint { margin: 0; color: #888b92; font-size: 13px; line-height: 1.7; }
.overview-provider + .overview-provider { margin-top: 19px; }
.overview-provider > div:first-child { display: flex; justify-content: space-between; gap: 10px; margin-bottom: 9px; font-size: 12px; }
.overview-provider strong { font-variant-numeric: tabular-nums; font-weight: 650; }
.overview-provider-track { height: 6px; overflow: hidden; background: #eef0f4; border-radius: 99px; }
.overview-provider-track span { display: block; height: 100%; background: #4089d7; border-radius: inherit; }
.overview-unavailable { min-height: 300px; }
.overview-unavailable button { margin-top: 20px; padding: 9px 18px; color: #fff; background: #3075c3; border-radius: 9px; }
.overview-panel button:focus-visible,
.admin-exit:focus-visible { outline: 2px solid #3075c3; outline-offset: 3px; }
.review-list {
  display: grid;
  gap: 14px;
  margin-top: 22px;
}

.usage-panel {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr));
  gap: 18px;
  margin-top: 56px;
}
.usage-panel .empty-state {
  grid-column: 1 / -1;
}
.usage-card {
  padding: 28px;
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid rgba(29, 29, 31, 0.08);
  border-radius: 24px;
  box-shadow: 0 18px 42px rgba(29, 29, 31, 0.035);
}
.usage-card > span {
  display: block;
  color: #6e6e73;
  font-size: 13px;
  font-weight: 650;
}
.usage-card > strong {
  display: block;
  margin: 18px 0 26px;
  font-size: clamp(28px, 3vw, 40px);
  letter-spacing: -0.05em;
}
.usage-estimate-note { margin: 18px 0 0; color: #86868b; font-size: 11px; line-height: 1.5; }
.usage-card > strong small {
  color: #86868b;
  font-size: 13px;
  font-weight: 500;
  letter-spacing: 0;
}
.usage-card dl {
  display: grid;
  gap: 11px;
  margin: 0;
  padding-top: 18px;
  border-top: 1px solid rgba(29, 29, 31, 0.08);
}
.usage-card dl div {
  display: flex;
  justify-content: space-between;
  gap: 16px;
}
.usage-card dt,
.usage-card dd {
  margin: 0;
  font-size: 12px;
}
.usage-card dt {
  color: #86868b;
}
.usage-card dd {
  color: #1d1d1f;
  font-variant-numeric: tabular-nums;
}

.import-panel {
  margin-top: 56px;
}

.import-form {
  padding: 30px 32px 28px;
  background: rgba(255, 255, 255, 0.9);
  border: 1px solid rgba(29, 29, 31, 0.07);
  border-radius: 24px;
  box-shadow: 0 16px 55px rgba(0, 0, 0, 0.055);
}

.import-form-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
}

.import-form-heading span {
  color: #3075c3;
  font-size: 9px;
  font-weight: 750;
  letter-spacing: 0.15em;
}

.import-form-heading h2 {
  margin: 10px 0 0;
  font-size: 28px;
  font-weight: 650;
  letter-spacing: -0.04em;
}

.import-form-heading > .el-icon {
  padding: 10px;
  color: #3075c3;
  font-size: 21px;
  background: rgba(48, 117, 195, 0.08);
  border-radius: 12px;
}

.import-notice {
  margin: 14px 0 25px;
  color: #6e6e73;
  font-size: 12px;
  line-height: 1.65;
}

.import-source {
  margin: 22px 0 26px;
  padding: 18px;
  background: #f7f8fa;
  border: 1px solid rgba(29, 29, 31, 0.08);
  border-radius: 16px;
}

.import-source-heading {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 6px 16px;
  margin-bottom: 14px;
}

.import-source-heading strong {
  color: #1d1d1f;
  font-size: 14px;
}

.import-source-heading > span,
.import-preview-status {
  color: #63636a;
  font-size: 12px;
  line-height: 1.55;
}

.import-source-actions {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(180px, 0.55fr);
  align-items: end;
  gap: 10px;
}

.import-source-actions > button {
  min-height: 43px;
  padding: 0 18px;
  color: #fff;
  font: inherit;
  font-size: 12px;
  font-weight: 650;
  background: #1d1d1f;
  border: 0;
  border-radius: 11px;
  cursor: pointer;
  transition: background 180ms ease, opacity 180ms ease;
}

.import-source-actions > button:hover:not(:disabled) {
  background: #3075c3;
}

.import-source-actions > button:disabled {
  cursor: not-allowed;
  opacity: 0.45;
}

.import-source-file input[type='file'] {
  min-height: 43px;
  min-width: 0;
  max-width: 100%;
  padding: 9px 10px;
  cursor: pointer;
}

.import-preview-status {
  margin: 14px 0 0;
  padding: 11px 12px;
  background: #edf4ff;
  border-radius: 10px;
}

.import-conflict-link {
  padding: 0 2px;
  color: #005fc2;
  font: inherit;
  font-weight: 650;
  background: none;
  border: 0;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 3px;
}

.import-conflict-link:focus-visible {
  outline: 2px solid #3075c3;
  outline-offset: 3px;
}

@media (max-width: 760px) {
  .import-source-actions {
    grid-template-columns: 1fr;
  }
}

.knowledge-dates { margin-block: 24px; }
.knowledge-dates h3 { margin: 0 0 6px; font-size: 16px; }
.knowledge-dates > p { margin: 0 0 14px; color: var(--text-muted); font-size: 13px; line-height: 1.6; }
.knowledge-dates .import-content-field { margin-top: 14px; }
.import-form .knowledge-dates textarea { min-height: 84px; }
.import-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 15px;
}

.import-form label {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 7px;
}

.import-form label > span {
  color: #6e6e73;
  font-size: 10px;
  font-weight: 650;
}

.import-form input,
.import-form textarea {
  width: 100%;
  padding: 11px 12px;
  color: #1d1d1f;
  font: inherit;
  font-size: 12px;
  background: #f5f5f7;
  border: 1px solid transparent;
  border-radius: 11px;
  outline: none;
  box-sizing: border-box;
  transition: background 180ms ease, border-color 180ms ease, box-shadow 180ms ease;
}

.import-form input:focus,
.import-form textarea:focus {
  background: #fff;
  border-color: rgba(48, 117, 195, 0.45);
  box-shadow: 0 0 0 4px rgba(48, 117, 195, 0.08);
}

.import-content-field {
  margin-top: 16px;
}

.import-form textarea {
  min-height: 230px;
  resize: vertical;
  line-height: 1.65;
}

.import-form-actions {
  display: flex;
  gap: 16px;
  align-items: center;
  justify-content: space-between;
  margin-top: 18px;
  padding-top: 18px;
  border-top: 1px solid rgba(29, 29, 31, 0.07);
}

.import-form-actions > span {
  color: #86868b;
  font-size: 10px;
}

.import-form-actions > button {
  min-height: 40px;
  padding: 0 17px;
  color: #fff;
  font-size: 12px;
  font-weight: 650;
  background: #1d1d1f;
  border-radius: 999px;
  transition: background 180ms ease, transform 180ms ease, opacity 180ms ease;
}

.import-form-actions > button:hover:not(:disabled) {
  background: #3075c3;
  transform: translateY(-1px);
}

.import-form-actions > button:disabled {
  cursor: wait;
  opacity: 0.5;
}

.review-card {
  padding: 30px 32px;
  background: rgba(255, 255, 255, 0.88);
  border: 1px solid rgba(29, 29, 31, 0.07);
  border-radius: 24px;
  box-shadow: 0 16px 55px rgba(0, 0, 0, 0.055);
}
.card-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.card-meta span {
  padding: 5px 9px;
  color: #9a6700;
  font-size: 10px;
  font-weight: 650;
  background: #fff3cd;
  border-radius: 999px;
}
.card-meta time {
  color: #a1a1a6;
  font-size: 11px;
}
.review-card h2 {
  margin: 23px 0 12px;
  font-size: 23px;
  font-weight: 650;
  letter-spacing: -0.035em;
}
.review-card > p {
  margin: 0;
  color: #515154;
  font-size: 14px;
  line-height: 1.8;
  white-space: pre-wrap;
}
.review-card > a {
  display: inline-block;
  margin-top: 16px;
  color: #3075c3;
  font-size: 12px;
  text-decoration: none;
}
.card-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  align-items: center;
  justify-content: flex-end;
  margin-top: 26px;
  padding-top: 20px;
  border-top: 1px solid rgba(29, 29, 31, 0.07);
}
.card-actions button,
.reject-panel button {
  min-height: 38px;
  padding: 0 16px;
  font-size: 12px;
  font-weight: 600;
  background: #ededf0;
  border-radius: 999px;
}
.card-actions button {
  flex: 0 0 auto;
  min-height: 44px;
  font-size: 14px;
  white-space: nowrap;
}
.card-actions button:last-child,
.reject-panel button:last-child {
  color: #fff;
  background: #1d1d1f;
}
.card-actions button:disabled,
.reject-panel button:disabled {
  cursor: wait;
  opacity: 0.5;
}
.reject-panel {
  margin-top: 24px;
  padding: 18px;
  background: #f5f5f7;
  border-radius: 16px;
}
.reject-panel textarea {
  width: 100%;
  padding: 13px 14px;
  resize: none;
  font: inherit;
  font-size: 13px;
  background: #fff;
  border: 1px solid transparent;
  border-radius: 12px;
  outline: none;
  box-sizing: border-box;
}
.reject-panel textarea:focus {
  border-color: #3075c3;
  box-shadow: 0 0 0 4px rgba(48, 117, 195, 0.1);
}
.merge-panel label { display: block; margin: 10px 0; color: #575a62; font-size: 12px; }
.merge-panel select,.merge-panel input {
  box-sizing: border-box; display: block; width: 100%; margin-top: 7px; padding: 10px 12px;
  color: #1d1d1f; font: inherit; background: #fff; border: 1px solid #d9dce3; border-radius: 10px;
}
.merge-panel p { color: #6e6e73; font-size: 12px; line-height: 1.6; }
.reject-panel div {
  display: flex;
  gap: 9px;
  justify-content: flex-end;
  margin-top: 12px;
}
.contact-card.handled {
  opacity: 0.66;
}
.contact-card.handled .card-meta span {
  color: #248a3d;
  background: #e8f7ec;
}
.contact-card dl {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin: 22px 0 0;
}
.contact-card dl div {
  padding: 12px 14px;
  background: #f5f5f7;
  border-radius: 12px;
}
.contact-card dt {
  color: #86868b;
  font-size: 9px;
  font-weight: 650;
  letter-spacing: 0.08em;
}
.contact-card dd {
  margin: 5px 0 0;
  font-size: 13px;
  overflow-wrap: anywhere;
}
.feedback-card .card-meta span {
  color: #b42318;
  background: #fff0ee;
}
.feedback-card.helpful .card-meta span {
  color: #248a3d;
  background: #e8f7ec;
}
.feedback-card .answer-preview {
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 5;
}
.feedback-card blockquote {
  margin: 20px 0 0;
  padding: 14px 16px;
  color: var(--assistant-ink, #29323c);
  font-size: 14px;
  line-height: 1.7;
  background: var(--assistant-panel, #f2f5fa);
  border: 1px solid var(--assistant-line, #e2e7ec);
  border-radius: 12px;
}
.feedback-user {
  margin-top: 20px;
  padding-top: 16px;
  color: #86868b;
  font-size: 10px;
  border-top: 1px solid rgba(29, 29, 31, 0.07);
}
.card-actions > span {
  margin-right: auto;
  color: #86868b;
  font-size: 11px;
}
.empty-state {
  display: flex;
  min-height: 280px;
  align-items: center;
  justify-content: center;
  flex-direction: column;
  color: #86868b;
  background: rgba(255, 255, 255, 0.7);
  border: 1px solid rgba(29, 29, 31, 0.06);
  border-radius: 24px;
}
.empty-state .el-icon {
  margin-bottom: 16px;
  color: #248a3d;
  font-size: 28px;
}
.empty-state strong {
  color: #1d1d1f;
  font-size: 16px;
}
.empty-state span {
  margin-top: 8px;
  font-size: 12px;
}
.source-update-section {
  margin-bottom: 28px;
  padding: 22px;
  background: #f4f8ff;
  border: 1px solid #d8e8fb;
  border-radius: 22px;
}
.source-update-heading {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  cursor: pointer;
  list-style: none;
}
.source-update-heading::-webkit-details-marker { display: none; }
.source-update-heading:focus-visible { outline: 2px solid #3348e7; outline-offset: 6px; border-radius: 10px; }
.source-update-list {
  display: grid;
  gap: 14px;
  margin-top: 18px;
}
.source-update-heading h2 {
  margin: 6px 0 0;
  color: #1d1d1f;
  font-size: 22px;
  letter-spacing: -.035em;
}
.source-update-heading small {
  color: #5e6875;
  font-size: 12px;
}
.source-update-card {
  margin: 0;
  box-shadow: none;
}
.source-compare-button {
  min-height: 44px;
  margin-top: 10px;
  padding: 10px 14px;
  border: 0;
  border-radius: 10px;
  background: var(--assistant-soft, #eef2f5);
  color: var(--assistant-accent, #526b86);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}
.source-published-comparison p {
  max-width: 72ch;
}
.source-update-card details {
  margin-top: 15px;
  padding: 13px 15px;
  background: #f7f7f8;
  border-radius: 12px;
}
.source-update-card summary {
  color: #3f4650;
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
}
.source-update-card details p {
  max-height: 300px;
  margin: 12px 0 0;
  overflow: auto;
  color: #525862;
  font-size: 13px;
  line-height: 1.75;
  white-space: pre-wrap;
}
.loading-state {
  margin-top: 56px;
}
.loading-state i {
  width: 24px;
  height: 24px;
  margin-bottom: 17px;
  border: 2px solid #e5e5ea;
  border-top-color: #3075c3;
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
.mobile-admin-modules { display: none; }
.desktop-admin-modules { display: contents; }
@media (max-width: 760px), (max-height: 500px) and (pointer: coarse) {
  .desktop-admin-modules { display: none; }
  .mobile-admin-modules {
    display: grid;
    grid-template-columns: auto minmax(0, 1fr);
    align-items: center;
    gap: 12px;
    margin-block-start: 12px;
    color: var(--assistant-muted, #526075);
    font-size: .875rem;
  }
}
@media (max-width: 760px) {
  .admin-page {
    grid-template-columns: 1fr;
    gap: 14px;
    padding: 14px 14px 48px;
  }
  .admin-sidebar {
    position: relative;
    top: 0;
    height: auto;
    padding: 12px 14px;
  }
  .admin-user {
    flex-direction: row;
    align-items: center;
    justify-content: space-between;
    margin-top: 10px;
    padding: 10px 2px 0;
  }
  .admin-user small { display: none; }
  .admin-exit { margin-top: 0; }
  main {
    width: 100%;
    padding: 4px 0 48px;
  }
  header h1 {
    font-size: 22px;
  }
  .review-list {
    margin-top: 18px;
  }
  .source-update-section { padding: 16px; border-radius: 18px; }
  .source-update-heading { align-items: flex-start; flex-direction: column; }
  .overview-panel { margin-top: 34px; }
  .overview-metrics { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .overview-metric { min-height: 150px; padding: 19px; }
  .overview-bottom { grid-template-columns: 1fr; }
  .import-panel {
    margin-top: 38px;
  }
  .import-form {
    padding: 24px 20px;
    border-radius: 20px;
  }
  .import-form-heading h2 {
    font-size: 24px;
  }
  .import-grid {
    grid-template-columns: 1fr;
  }
  .import-form-actions {
    align-items: stretch;
    flex-direction: column;
  }
  .import-form-actions > button {
    width: 100%;
  }
  .review-card {
    padding: 24px 20px;
    border-radius: 20px;
  }
  .contact-card dl {
    grid-template-columns: 1fr;
  }
  .card-actions {
    align-items: stretch;
    flex-direction: column;
  }
  .card-actions button {
    width: 100%;
  }
}
@media (max-width: 480px) {
  .overview-metrics { grid-template-columns: 1fr 1fr; gap: 9px; }
  .overview-metric { min-height: 140px; padding: 17px; border-radius: 17px; }
  .overview-metric strong { font-size: 30px; }
  .overview-metric > span { font-size: 12px; }
  .overview-metric small { font-size: 10px; }
}
@media (prefers-reduced-motion: reduce) {
  .overview-metric-action { transition: none; }
  .overview-metric-action:hover { transform: none; }
}
</style>
