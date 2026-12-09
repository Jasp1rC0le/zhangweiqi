import { adminHttp as http } from './http'
import { scanKnowledgeDocuments } from './knowledgeScan.js'

export async function getAiDailyCosts(from, until, options = {}) {
  return (await http.get('/api/admin/ai-budget/daily', { ...options, params: { from, until } })).data
}

export async function getAdminOverview() {
  const response = await http.get('/api/admin/overview')
  return response.data
}

export async function getWebsiteStatistics(days = 7, options = {}) {
  return (await http.get('/api/admin/website-statistics', { ...options, params: { days } })).data
}

export async function getFailedBackgroundJobs() {
  const { data } = await http.get('/api/admin/background-jobs/failure-groups')
  if (!Array.isArray(data) || data.some(item => item?.latestFailure?.status !== 'FAILED'
      || !Number.isSafeInteger(item.failureCount) || item.failureCount < 1
      || !Number.isSafeInteger(item.groupCount) || item.groupCount < data.length
      || item.groupCount !== data[0].groupCount)) throw new Error('同步历史格式异常')
  return data.map(({ latestFailure, reference, failureCount, groupCount }) => ({
    ...latestFailure, reference, failureCount, groupCount,
  }))
}

export async function getBackgroundJobRuntime(options = {}) {
  return (await http.get('/api/admin/background-jobs/runtime', options)).data
}

export async function getKnowledgeSourceChecks(ids, options = {}) {
  const params = new URLSearchParams()
  for (const id of ids) params.append('id', id)
  const { data } = await http.get('/api/admin/background-jobs/source-checks', { ...options, params })
  if (!Array.isArray(data) || data.some(item => !ids.includes(item?.jobId)
      || !Number.isSafeInteger(item.documentId) || item.documentId <= 0
      || !['PENDING', 'RUNNING', 'DONE', 'FAILED', 'CANCELLED'].includes(item.status))) throw new Error('来源检查回执格式异常')
  return data
}

export async function retryBackgroundJob(id, options = {}) {
  await http.post(`/api/admin/background-jobs/${id}/retry`, undefined, options)
}

export async function dismissFailedBackgroundJob(id, options = {}) {
  const { data } = await http.post(`/api/admin/background-jobs/${id}/dismiss`, undefined, options)
  return data
}

export async function clearResolvedBackgroundJobs(options = {}) {
  const { data } = await http.post('/api/admin/background-jobs/clear-resolved', undefined, options)
  return data
}

export async function getPendingKnowledgeSubmissions() {
  const response = await http.get('/api/admin/knowledge-submissions')
  return response.data
}

export async function approveKnowledgeSubmission(submissionId, options = {}) {
  const response = await http.post(`/api/admin/knowledge-submissions/${submissionId}/approve`, undefined, options)
  return response.data
}

export async function rejectKnowledgeSubmission(submissionId, reviewNote, options = {}) {
  const response = await http.post(`/api/admin/knowledge-submissions/${submissionId}/reject`, {
    reviewNote,
  }, options)
  return response.data
}

export async function mergeKnowledgeSubmission(submissionId, documentId, payload, options = {}) {
  const response = await http.post(`/api/admin/knowledge-submissions/${submissionId}/merge/${documentId}`, payload, options)
  return response.data
}

export async function getContactMessages() {
  const response = await http.get('/api/admin/contact-messages')
  return response.data
}

export async function markContactMessageHandled(messageId, options = {}) {
  const response = await http.post(`/api/admin/contact-messages/${messageId}/handled`, undefined, options)
  return response.data
}

export async function getMessageFeedback() {
  const response = await http.get('/api/admin/message-feedback')
  return response.data
}

export async function resolveMessageFeedback(id, note, documentId, options = {}) {
  const response = await http.post(`/api/admin/message-feedback/${id}/resolve`, {
    note, documentId: documentId ? Number(documentId) : null,
  }, options)
  return response.data
}

export async function getModelUsage() {
  const response = await http.get('/api/admin/model-usage')
  return response.data
}

export async function getAiBudget(options = {}) {
  return (await http.get('/api/admin/ai-budget', options)).data
}

export async function importKnowledgeDocument(payload, options = {}) {
  const response = await http.post('/api/admin/knowledge/documents', payload, options)
  return response.data
}

export async function previewKnowledgeUrl(url, options = {}) {
  const response = await http.post('/api/admin/knowledge/preview-url', { url }, options)
  return response.data
}

export async function previewKnowledgeSite(payload) {
  const response = await http.post('/api/admin/knowledge/preview-site', payload)
  return response.data
}

export async function previewKnowledgeFile(file, options = {}) {
  const results = await previewKnowledgeFiles([file], options)
  return results[0]
}

export async function previewKnowledgeFiles(files, options = {}) {
  const form = new FormData()
  for (const file of files) form.append('files', file)
  const response = await http.post('/api/admin/knowledge/preview-files', form, options)
  return response.data
}

export async function importKnowledgeBatch(payloads) {
  const response = await http.post('/api/admin/knowledge/documents/batch', payloads)
  return response.data
}

export async function reviseKnowledgeBatch(revisions) {
  const response = await http.post('/api/admin/knowledge/documents/revisions/batch', revisions)
  return response.data
}

export async function getKnowledgeUpdateCandidates(options = {}) {
  const response = await http.get('/api/admin/knowledge/update-candidates', options)
  return response.data
}

export async function checkKnowledgeDocumentUpdate(id, options = {}) {
  return (await http.post(`/api/admin/knowledge/documents/${id}/check-update`, undefined, options)).data
}

export async function applyKnowledgeUpdate(id, options = {}) {
  const response = await http.post(`/api/admin/knowledge/update-candidates/${id}/apply`, undefined, options)
  return response.data
}

export async function dismissKnowledgeUpdate(id, options = {}) {
  await http.post(`/api/admin/knowledge/update-candidates/${id}/dismiss`, undefined, options)
}

export async function getCareerEmployers(options = {}) {
  const response = await http.get('/api/admin/career/employers', options)
  return response.data
}

export async function getEmployerCandidates(status = 'PENDING', options = {}) {
  const response = await http.get('/api/admin/career/employer-candidates', { ...options, params: { status } })
  return response.data
}

export async function discoverEmployerCandidates(keyword = '', options = {}) {
  const response = await http.post('/api/admin/career/employer-candidates/discover', { keyword }, options)
  return response.data
}

export async function importEmployerCandidate(id, payload, options = {}) {
  const response = await http.post(`/api/admin/career/employer-candidates/${id}/import`, payload, options)
  return response.data
}

export async function rejectEmployerCandidate(id, options = {}) {
  const response = await http.post(`/api/admin/career/employer-candidates/${id}/reject`, undefined, options)
  return response.data
}

export async function saveCareerEmployer(payload, id = null, options = {}) {
  const response = id
    ? await http.put(`/api/admin/career/employers/${id}`, payload, options)
    : await http.post('/api/admin/career/employers', payload, options)
  return response.data
}

export async function setCareerEmployerPublished(id, published, options = {}) {
  const response = await http.put(`/api/admin/career/employers/${id}/status`, { published }, options)
  return response.data
}

export async function getCareerJobs(options = {}) {
  const response = await http.get('/api/admin/career/jobs', options)
  return response.data
}

export async function saveCareerJob(payload, id = null, options = {}) {
  const response = id
    ? await http.put(`/api/admin/career/jobs/${id}`, payload, options)
    : await http.post('/api/admin/career/jobs', payload, options)
  return response.data
}

export async function setCareerJobPublished(id, published, options = {}) {
  const response = await http.put(`/api/admin/career/jobs/${id}/status`, { published }, options)
  return response.data
}

export async function getKnowledgeDocuments(options = {}) {
  let generation
  return scanKnowledgeDocuments(async (beforeId, signal) => {
    const response = await http.get('/api/admin/knowledge/documents/scan', {
      params: { beforeId }, signal, _sessionGeneration: generation,
    })
    // Pin every page to the session that returned the first page.
    generation = response.config._sessionGeneration
    return response.data
  }, options)
}

export async function getKnowledgeDocument(id, options = {}) {
  const response = await http.get(`/api/admin/knowledge/documents/${id}`, options)
  return response.data
}
export async function getEditableKnowledgePage(page=0,search='',signal) {
  return (await http.get('/api/admin/knowledge/documents/page',{params:{page,size:25,search},signal})).data
}

export async function getKnowledgeDocumentVersions(id, options = {}) {
  const response = await http.get(`/api/admin/knowledge/documents/${id}/versions`, options)
  return response.data
}

export async function reviseKnowledgeDocument(id, payload, options = {}) {
  const response = await http.post(`/api/admin/knowledge/documents/${id}/revisions`, payload, options)
  return response.data
}

export async function changeKnowledgeStatus(id, published, note, options = {}) {
  const response = await http.put(`/api/admin/knowledge/documents/${id}/status`, { published, note }, options)
  return response.data
}

export async function getKnowledgeEvaluationCases() {
  const response = await http.get('/api/admin/knowledge/evaluation-cases')
  return response.data
}

export async function addKnowledgeEvaluationCase(question, expectedDocumentId, options = {}) {
  const response = await http.post('/api/admin/knowledge/evaluation-cases', {
    question, expectedDocumentId,
  }, options)
  return response.data
}

export async function deleteKnowledgeEvaluationCase(id, options = {}) {
  await http.delete(`/api/admin/knowledge/evaluation-cases/${id}`, options)
}

export async function runKnowledgeEvaluation(options = {}) {
  const response = await http.post('/api/admin/knowledge/evaluate', undefined, options)
  return response.data
}

export async function indexNextKnowledgeBatch(options = {}) {
  const response = await http.post('/api/admin/knowledge/semantic-index/next', undefined, options)
  return response.data
}
