import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

const source = readFileSync(new URL('../src/views/AdminView.vue', import.meta.url), 'utf8')
const handler = source.match(/async function applyDetectedUpdate\(item\) \{[\s\S]*?\n\}/)[0]

test('partial and legacy candidates cannot invoke confirmation or publication', async () => {
  const messages = []
  let actions = 0
  const context = {
    ElMessage: { warning: message => messages.push(message) },
    adminActions: { run: async () => actions++ },
  }
  vm.createContext(context)
  vm.runInContext(handler, context)
  await context.applyDetectedUpdate({ id: 1, status: 'INCOMPLETE', canApply: false, reviewHint: '附件尚未核读' })
  await context.applyDetectedUpdate({ id: 2, status: 'PENDING' })
  await context.applyDetectedUpdate({ id: 3, status: 'WITHDRAWN', canApply: false, reviewHint: '官网已撤销' })
  assert.equal(actions, 0)
  assert.deepEqual(messages, ['附件尚未核读', '此候选尚未核验提取完整性，请重新检查官网来源', '官网已撤销'])
})

test('complete candidates still go through the existing reviewed publication action', async () => {
  let action
  const context = { ElMessage: { warning: () => assert.fail('unexpected warning') }, adminActions: { run: async value => { action = value } } }
  vm.createContext(context)
  vm.runInContext(handler, context)
  await context.applyDetectedUpdate({ id: 3, status: 'READY', canApply: true })
  assert.equal(typeof action.confirm, 'function')
  assert.equal(typeof action.execute, 'function')
})

test('legacy candidates explain the fresh-source check and publishing stays disabled', () => {
  assert.match(source, /v-if="item\.reviewHint"[^>]*role="status"/)
  assert.match(source, /v-if="\['PENDING', 'WITHDRAWN', 'RESTORE_READY'\]\.includes\(item\.status\)"[^>]*recheckSourceCandidate\(item\)/)
  assert.match(source, /:disabled="Boolean\(processingKey\) \|\| actionBusy \|\| item\.canApply !== true"/)
})

test('candidate recheck uses the live candidate rather than the paginated document list', async () => {
  const candidate = { id: 2, documentId: 5, sourceUrl: 'https://school.example/notice' }
  let options, requested
  const context = {
    jobRuntime: { value: { enabled: true } }, updateCandidates: { value: [candidate] },
    sourceChecks: {}, checkBlocking: () => false,
    refreshSourceState: async () => {},
    runInboxAction: async (_key, execute, _done, value) => { options = value; await execute('signal') },
    checkKnowledgeDocumentUpdate: async (id, opts) => { requested = [id, opts.signal] },
  }
  vm.createContext(context)
  vm.runInContext(source.match(/async function recheckSourceCandidate\(item\) \{[\s\S]*?\n\}/)[0], context)
  await context.recheckSourceCandidate(candidate)
  assert.equal(options.refresh, context.refreshSourceState)
  assert.deepEqual(requested, [5, 'signal'])
  assert.equal(options.targetCurrent(), true)
  context.updateCandidates.value = []
  assert.equal(options.targetCurrent(), false)
})
