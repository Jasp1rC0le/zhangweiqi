// Use the stored retrieval cutoff independently of the source's publication and review dates.
function date(value) {
  if (!value || !Number.isFinite(Date.parse(value))) return ''
  return String(value).slice(0, 10).replaceAll('-', '/')
}
export function knowledgeSourceStatus(source) {
  const states = []
  const withDate = (label, value) => [label, date(value)].filter(Boolean).join(' · ')
  const cutoffDate = date(source.expiresAt)
  const cutoffTime = typeof source.expiresAt === 'string' ? source.expiresAt.match(/T(\d{2}:\d{2})/)?.[1] : ''
  if (source.documentStatus === 'ARCHIVED') states.push('已归档')
  if (source.documentStatus === 'SOURCE_WITHDRAWN') states.push('官网已撤销')
  if (source.businessStatus === 'NOT_YET_EFFECTIVE') states.push(withDate('尚未生效', source.effectiveAt))
  else if (source.businessStatus === 'EXPIRED') states.push(withDate('已过资料适用期', source.expiresAt))
  else if (source.businessStatus === 'EXPIRY_UNVERIFIED') states.push(withDate('收录期限待核', source.expiresAt))
  else if (source.businessStatus === 'ACTIVE' && cutoffDate) {
    states.push(`本站引用截止 · ${[cutoffDate, cutoffTime].filter(Boolean).join(' ')}`)
  }
  if (source.reviewStatus === 'DUE') states.push(withDate('待复核', source.reviewAfter))
  else if (source.reviewedAt) states.push(withDate('已核读', source.reviewedAt))
  return states.join(' ｜ ')
}
