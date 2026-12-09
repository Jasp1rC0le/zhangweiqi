import test from 'node:test'
import assert from 'node:assert/strict'
import { knowledgeSourceStatus } from '../src/utils/knowledgeSourceStatus.js'
import { knowledgeFormIssue } from '../src/utils/adminWorkbench.js'
import { snapshotKnowledgePublication } from '../src/utils/adminEditorScope.js'
const form=()=>({title:'合成资料',category:'校园事务',content:'原文',sourceUrl:'',sourceDepartment:'',publishedAt:'',effectiveAt:'',expiresAt:'',reviewedAt:'',reviewAfter:'',reviewNote:'',expectedRevisionTag:'synthetic-revision'})
test('review due dates never become business expiration or inferred age warnings',()=>{
  assert.equal(knowledgeSourceStatus({publishedAt:'2001-01-01'}),'')
  assert.equal(knowledgeSourceStatus({}),'')
  assert.equal(knowledgeSourceStatus({businessStatus:'ACTIVE',reviewStatus:'DUE',reviewAfter:'2026-11-12T12:00:00'}),'待复核 · 2026/11/12')
  assert.doesNotMatch(knowledgeSourceStatus({businessStatus:'ACTIVE',reviewStatus:'DUE'}),/失效|有效期/)
})
test('current sources distinguish the site cutoff, applicability, review and archival',()=>{
  const dates={expiresAt:'2026-12-13T18:00:00',effectiveAt:'2026-12-01T08:00:00'}
  assert.equal(knowledgeSourceStatus({...dates,businessStatus:'ACTIVE',reviewedAt:'2026-11-14'}),
    '本站引用截止 · 2026/12/13 18:00 ｜ 已核读 · 2026/11/14')
  assert.match(knowledgeSourceStatus({...dates,businessStatus:'EXPIRED'}),/已过资料适用期 · 2026\/12\/13/)
  assert.match(knowledgeSourceStatus({...dates,businessStatus:'EXPIRY_UNVERIFIED'}),/收录期限待核/)
  assert.match(knowledgeSourceStatus({...dates,businessStatus:'NOT_YET_EFFECTIVE'}),/尚未生效 · 2026\/12\/01/)
  assert.match(knowledgeSourceStatus({...dates,documentStatus:'ARCHIVED',businessStatus:'EXPIRED'}),/^已归档 ｜ /)
})
test('date corrections require an explanation and preserve the exact revision and timestamp precision',()=>{
  const original={expiresAt:'2026-11-01T12:34:56',reviewedAt:'',reviewAfter:'',reviewNote:''}
  assert.match(knowledgeFormIssue({...form(),expiresAt:''},original),/核读依据/)
  const corrected={...form(),reviewedAt:'2026-11-13T10:20:31',reviewAfter:'2026-12-13T10:20:31',reviewNote:'已核对官网，旧期限是本站复核日'}
  assert.equal(knowledgeFormIssue(corrected,original),'')
  const snapshot=snapshotKnowledgePublication(corrected,135,1)
  assert.equal(snapshot.payload.reviewedAt,corrected.reviewedAt)
  assert.equal(snapshot.payload.reviewAfter,corrected.reviewAfter)
  assert.equal(snapshot.payload.expectedRevisionTag,'synthetic-revision')
  assert.match(knowledgeFormIssue({...corrected,expectedRevisionTag:''},original),/重新打开/)
})
test('opening and republishing without review edits preserves metadata instead of silently re-reviewing',()=>{
  const current={...form(),reviewedAt:'2026-11-01T12:34:56',reviewAfter:'2026-12-01T12:34:56',reviewNote:'核读原文'}
  assert.equal(knowledgeFormIssue(current,current),'')
  const payload=snapshotKnowledgePublication(current,135,1).payload
  assert.equal(payload.reviewedAt,'2026-11-01T12:34:56')
  assert.match(knowledgeFormIssue({...current,reviewAfter:'2026-10-01T00:00:00'},current),/必须晚于/)
  assert.match(knowledgeFormIssue({...current,reviewedAt:''},current),/请先填写/)
  assert.match(knowledgeFormIssue({...current,reviewNote:'字'.repeat(1001)},current),/1,000/)
  assert.match(knowledgeFormIssue({...current,content:'新正文'},current),/正文已变化或来源不同，请重新核读/)
  assert.match(knowledgeFormIssue({...current,sourceUrl:'https://example.invalid/changed'},current),/来源不同，请重新核读/)
  assert.equal(knowledgeFormIssue({...current,content:'新正文',reviewedAt:'',reviewAfter:'',reviewNote:'清除旧核读，待核对新正文'},current),'')
})
