import test from 'node:test'
import assert from 'node:assert/strict'
import {groupFailedKnowledgeJobs} from '../src/utils/failedKnowledgeJobs.js'

test('authoritative source validity overrides a stale published document in sync history', () => {
  const [expired, external] = groupFailedKnowledgeJobs([
    { id: 12, type: 'KNOWLEDGE_REFRESH', refId: 1, referenceStatus: 'PUBLISHED', failureCount: 7,
      reference: { id: 1, title: '校内历史资料', lifecycle: 'EXPIRY_UNVERIFIED', refreshAllowed: true } },
    { id: 13, type: 'KNOWLEDGE_REFRESH', refId: 2, referenceStatus: 'PUBLISHED', failureCount: 2,
      reference: { id: 2, title: '校外权威原文', lifecycle: 'ACTIVE', refreshAllowed: false } },
  ], [{ id: 1, title: '旧列表名称', status: 'PUBLISHED' }])
  assert.equal(expired.historyCount, 7)
  assert.equal(expired.document.title, '校内历史资料')
  assert.equal(expired.retired, true)
  assert.equal(expired.retiredLabel, '资料有效期待核对')
  assert.equal(external.retired, false)
  assert.equal(external.requiresReview, true)
})
const done = {id: 2, status: 'DONE', createdAt: '2026-11-06T09:00:00Z', updatedAt: '2026-11-06T10:00:00Z'}
const failed = {id: 1, type: 'KNOWLEDGE_REFRESH', refId: 2, status: 'FAILED',
  updatedAt: '2026-11-05T10:00:00Z', latestAttempt: done, referenceUpdatedAt: '2026-11-04T10:00:00Z'}
const document = {id: 2, title: '合成来源', updatedAt: '2026-11-04T10:00:00Z'}

test('a successful check resolves a source and keeps its failure records', () => {
  const [group] = groupFailedKnowledgeJobs([failed, {...failed, id: 3}], [document])
  assert.equal(group.recovered, true)
  assert.equal(group.records.length, 2)
  assert.equal(group.checkedAt, done.updatedAt)
})

test('active checks and checks from before a document edit do not claim recovery', () => {
  for (const status of ['PENDING', 'RUNNING']) {
    const [group] = groupFailedKnowledgeJobs([{...failed, latestAttempt: {...done, status}}], [document])
    assert.equal(group.recovered, false)
    assert.equal(group.active, status)
  }
  const [edited] = groupFailedKnowledgeJobs([{...failed, referenceUpdatedAt: '2026-11-06T09:30:00Z'}], [document])
  assert.equal(edited.recovered, false)
  const [unknown] = groupFailedKnowledgeJobs([{...failed, latestAttempt: null}], [document])
  assert.equal(unknown.attemptKnown, false)
  assert.equal(unknown.recovered, false)
  const [unavailable] = groupFailedKnowledgeJobs([{...failed, referenceUpdatedAt: null}], [document])
  assert.equal(unavailable.recovered, false)
})

test('archived sources remain visible in the history', () => {
  const [row] = groupFailedKnowledgeJobs([failed], [{...document, status: 'ARCHIVED'}])
  assert.equal(row.retired, true)
  assert.equal(row.records.length, 1)
})
