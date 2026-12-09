export const sourceRetryAt = attempt => attempt?.status === 'PENDING' && Number.isFinite(Date.parse(attempt.retryAt))
  ? attempt.retryAt : ''

export function groupFailedKnowledgeJobs(jobs, documents = []) {
  const byId = new Map(documents.map(document => [String(document.id), document]))
  const groups = new Map()
  for (const job of jobs) {
    const ref = job.refId == null ? '' : String(job.refId)
    const key = `${job.type}:${ref || `job-${job.id}`}`
    if (!groups.has(key)) groups.set(key, {
      key, type: job.type, refId: job.refId,
      document: Object.hasOwn(job, 'reference') ? job.reference : byId.get(ref) || null,
      records: [],
    })
    groups.get(key).records.push(job)
  }
  return [...groups.values()].map(group => {
    const failure = group.records[0]
    const { latestAttempt: attempt, referenceStatus, referenceUpdatedAt, reference, failureCount } = failure
    const started = Date.parse(attempt?.createdAt)
    const finished = Date.parse(attempt?.updatedAt)
    const edited = Date.parse(referenceUpdatedAt)
    const lifecycle = reference?.lifecycle ?? referenceStatus ?? group.document?.status
    const retiredLabel = {
      EXPIRED: '资料有效期已结束', EXPIRY_UNVERIFIED: '资料有效期待核对', NOT_YET_EFFECTIVE: '资料尚未生效',
      SUPERSEDED: '已有新版资料', ARCHIVED: '资料已归档', DRAFT: '资料为草稿', PENDING: '资料待审核',
    }[lifecycle] || (group.refId != null && reference === null ? '原资料已不可查' : '')
    return {
      ...group,
      retired: Boolean(retiredLabel),
      retiredLabel,
      historyCount: failureCount ?? group.records.length,
      requiresReview: needsSourceReview(failure) || failure.type === 'KNOWLEDGE_REFRESH' && reference?.refreshAllowed === false,
      attemptKnown: group.refId == null || Boolean(attempt && Number.isFinite(started)),
      active: ['PENDING', 'RUNNING'].includes(attempt?.status) ? attempt.status : '',
      retryAt: sourceRetryAt(attempt),
      recovered: attempt?.status === 'DONE' && Number.isFinite(edited) && started >= edited
        && Number.isFinite(finished) && finished >= started,
      checkedAt: attempt?.updatedAt || null,
    }
  })
}

export function failedKnowledgeReason(job) {
  const error = String(job?.lastError || '')
  if (/连接官网超时/.test(error)) return '连接官网超时'
  if (/官网响应超时/.test(error)) return '官网响应超时，未取得内容'
  if (/正文读取超时/.test(error)) return '官网正文读取超时'
  if (/域名解析失败/.test(error)) return '官网域名解析失败'
  if (/安全连接校验失败/.test(error)) return '官网安全连接校验失败'
  if (/无法连接官网|官网连接中断/.test(error)) return '官网连接中断'
  if (/网页返回状态/.test(error)) return error.replace(/^官网读取失败[：:]\s*/, '')
  if (/仅允许已配置的学校官网HTTPS链接/.test(error)) return '来源地址不在自动同步范围内'
  if (/未定位独立正文/.test(error)) return '未找到独立正文，待人工核对'
  if (/官网读取失败|网页读取失败/.test(error)) return '历史读取失败，未记录具体原因'
  if (/索引/.test(error)) return '上次索引失败'
  return error || '未返回错误原因'
}

export function needsSourceReview(job) {
  return job?.type === 'KNOWLEDGE_REFRESH' &&
    /仅允许已配置的学校官网HTTPS链接|未定位独立正文|网页返回状态 (?:403|404|410)\b/.test(job.lastError || '')
}
