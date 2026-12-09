// Local, bounded extraction of user-supplied facts. This is not an LLM or an
// authorization decision. Source text is never interpreted as an instruction.
export const MATERIAL_TEXT_LIMIT = 50000
export const MATERIAL_HELP = {
  knowledge: {
    title: '提交校园资料',
    required: '准备正文或文字版文件；有原文链接就一起发来。',
    optional: '标题会从首行整理，可修改；来源不明请如实说明。',
    result: '只进入管理员待审核列表，不直接公开。',
  },
}

export function materialRouteText(text) {
  // Appended documents are data, not another chance to dispatch a write action.
  return String(text || '')
    .split(/(?:^|\n)【附件：/)[0]
    .trim()
}
export function resolveMaterialIntake(text) {
  const input = materialRouteText(text).slice(0, 3000)
  if (!input || /^(?:如何|怎么|为什么|不要|别|取消)|(?:如何|怎么)(?:上传|提交|添加)/.test(input))
    return null
  const command =
    /^(?:(?:请|帮我|麻烦你?|我想|我要|现在|先)\s*)*(?:上传|提交|新增|添加|录入|补充|整理|发一份|提供)/.test(
      input,
    )
  if (!command || !/校园资料|学校资料|上传资料|提交资料|补充校园信息|资料审核/.test(input)) return null
  return { kind: 'MATERIAL_INTAKE', seed: { mode: 'knowledge', text: input } }
}

function bounded(text) {
  if (typeof text !== 'string' || !text.trim()) throw new Error('先发一段资料，或选择文字版文件。')
  if (text.length > MATERIAL_TEXT_LIMIT)
    throw new Error('资料超过5万字符，请分成几份；不会截断后提交。')
  return text.replace(/\r\n?/g, '\n').trim()
}
const aliases = {
  name: '店名|商家名称|商家名|店铺名称',
  canteenName: '所属食堂|食堂名称|所在食堂|食堂',
  location: '位置|地址|楼层档口|档口位置|档口|地点',
  description: '介绍|简介|主营|主要卖|卖什么',
  question: '资料标题|标题|对应问题',
  sourceUrl: '原文链接|来源链接|来源网址',
  contactName: '申请人称呼|申请人|联系人|称呼',
  contact: '回复方式|回复邮箱|联系邮箱|联系方式|邮箱',
}
function fields(text) {
  const labels = Object.values(aliases).join('|'),
    values = {},
    conflicts = []
  for (const [key, label] of Object.entries(aliases)) {
    const pattern = new RegExp(
      `(?:^|[\n，,；;。])\\s*(?:${label})\\s*(?:[:：]|改为|改成|是|叫)\\s*([\\s\\S]*?)(?=\\n|[；;]|[，,。]\\s*(?:${labels})\\s*(?:[:：]|改为|改成|是|叫)|$)`,
      'g',
    )
    const found = [...text.matchAll(pattern)]
    const matches = found.map((m) => m[1].trim()).filter(Boolean)
    const distinct = [...new Set(matches)]
    if (distinct.length > 1) conflicts.push(key)
    else if (distinct.length) values[key] = distinct[0]
  }
  return { values, conflicts }
}
export function privateMaterialReason(text) {
  if (
    /(?:学号|身份证(?:号)?)\s*[:：]\s*\d{8,}/.test(text) ||
    /(?:^|\n)[^\n]{0,30}学号[^\n]{0,30}姓名[^\n]*(?:成绩|分数|考勤|旷课|手机号)/.test(text) ||
    /(?:^|\n)[^\n]{0,150}学分(?!绩点)[^\n]{0,100}(?:成绩|绩点)/.test(text) ||
    /(?:^|\n)[^\n]{0,150}(?:姓名|课程代码|课程名称)\s*[,，\t|][^\n]{0,100}学分绩点/.test(text)
  )
    return '资料中可能有已填写的学生身份、成绩或考勤。请移除个人记录，或改用本人课表/教学管理；不要提交公共资料。'
  return ''
}
function sourceUrl(value) {
  const text = String(value || '').trim()
  if (!text) return ''
  let url
  try {
    url = new URL(text)
  } catch {
    throw new Error('来源链接须是完整的 http 或 https 地址。')
  }
  if (
    !['http:', 'https:'].includes(url.protocol) ||
    url.username ||
    url.password ||
    text.length > 1000 ||
    /\s/.test(text)
  )
    throw new Error('来源链接须是无账号密码的 http 或 https 地址。')
  return text
}
export function organizeMaterial(text, mode, { fileName = '', patch = false } = {}) {
  const content = bounded(text),
    parsed = fields(content)
  if (mode !== 'knowledge') throw new Error('资料用途不明确。')
  if (parsed.conflicts.some((key) => ['question', 'sourceUrl'].includes(key)))
    throw new Error('同一字段出现不同内容，请一次整理一份资料，或在预览中明确修改。')
  const values = parsed.values
  const first =
    content.split('\n').find((line) => line.trim() && !/^https?:\/\//.test(line.trim())) || ''
  const draft = {
    ...(!patch
      ? {
          question:
            values.question ||
            fileName.replace(/\.[^.]+$/, '') ||
            first.replace(/^#+\s*/, '').slice(0, 200),
          content,
        }
      : {}),
    ...(values.question ? { question: values.question } : {}),
  }
  const link =
    values.sourceUrl || (!patch ? content.match(/https?:\/\/[^\s<>"，。；）)]+/)?.[0] : '')
  if (link) draft.sourceUrl = sourceUrl(link)
  return { draft, content, missing: [] }
}
const id = (value) => Number.isSafeInteger(value) && value > 0
function collection(rows) {
  if (
    !Array.isArray(rows) ||
    rows.length > 2000 ||
    rows.some((r) => !r || !id(r.id)) ||
    new Set(rows.map((r) => r.id)).size !== rows.length
  )
    throw new Error('列表响应不完整或异常，请重新读取；没有提交。')
  return rows
}
const trim = (value, max, label, required = false) => {
  const text = String(value || '').trim()
  if ((required && !text) || text.length > max)
    throw new Error(`${label}${required && !text ? '还没填写' : `不能超过${max}字符`}。`)
  return text
}
export function planMaterial(form, user, context = {}) {
  if (!id(user?.id) || !id(user?.schoolId)) throw new Error('请先正常登录本校账号。')
  if (!form.publicConsent)
    throw new Error('请先确认资料可交管理员核实，且没有私人名单、成绩、考勤或课表。')
  const privacy = privateMaterialReason(form.content || '')
  if (privacy) throw new Error(privacy)
  if (form.mode !== 'knowledge') throw new Error('资料用途不明确。')
  const payload = {
    question: trim(form.question, 1000, '资料标题', true),
    content: trim(form.content, 100000, '资料正文', true),
    sourceUrl: sourceUrl(form.sourceUrl) || null,
  }
  if (
    collection(context.mine).some(
      (r) =>
        r.question === payload.question &&
        r.content === payload.content &&
        (r.sourceUrl || null) === payload.sourceUrl &&
        r.status !== 'REJECTED',
    )
  )
    throw new Error('这份资料已经提交过，请查看原审核记录，不要重复提交。')
  return {
    kind: 'KNOWLEDGE_SUBMISSION',
    payload,
    title: '提交校园资料审核',
    lines: [
      payload.question,
      `${payload.content.length.toLocaleString()}字符；${payload.sourceUrl || '未填写来源链接，管理员仍需核实'}`,
      '提交后为待审核，不等于已经公开或可以检索。',
    ],
  }
}

const same = (row, payload) =>
  row && Object.entries(payload).every(([k, v]) => (row[k] ?? null) === (v ?? null))
export function createMaterialResource({
  owner,
  state,
  api,
  now = Date.now,
  uuid = () => crypto.randomUUID(),
  journal,
  receiptOwner = owner,
}) {
  let sequence = 0,
    controller,
    frozen,
    receipt,
    disposed = false
  const active = () => !disposed && owner()
  const fingerprint = (form, user) => JSON.stringify([form, user?.id, user?.schoolId, user?.role])
  function reset() {
    sequence++
    controller?.abort()
    frozen = receipt = null
    Object.assign(state, {
      busy: false,
      phase: 'editing',
      preview: null,
      error: '',
      notice: '',
      verified: false,
    })
  }
  function invalidate() {
    if (!state.busy && !['uncertain', 'saved'].includes(state.phase)) {
      frozen = null
      state.preview = null
      state.phase = 'editing'
      state.error = ''
    }
  }
  function operation() {
    controller?.abort()
    controller = new AbortController()
    const key = active(),
      epoch = ++sequence
    return {
      signal: controller.signal,
      current: () =>
        Boolean(key && active() === key && epoch === sequence && !controller.signal.aborted),
      key,
    }
  }
  const failure = (error) =>
    error?.response?.data?.message || error?.message || '操作未完成，请核对后重试。'
  async function prepare(form, user) {
    if (!active() || state.busy || ['uncertain', 'saved'].includes(state.phase)) return false
    const input = JSON.parse(JSON.stringify(form)),
      tag = fingerprint(input, user),
      op = operation()
    state.busy = true
    state.error = ''
    state.preview = null
    frozen = null
    try {
      const context = { mine: await api.mine(op.signal) }
      if (api.capabilities && !(await api.capabilities(op.signal))?.durableReceipts)
        throw new Error('当前服务器尚未启用可靠资料提交，请先更新服务与回执存储；没有提交。')
      if (!op.current() || fingerprint(form, user) !== tag) return false
      const plan = planMaterial(input, user, context)
      const prior = api.execute ? journal?.list(receiptOwner()).filter((item) => item.kind === 'KNOWLEDGE_SUBMISSION').at(-1) : null
      let payloadHash
      if (api.execute && journal) {
        if (!globalThis.crypto?.subtle)
          throw new Error('请使用HTTPS或localhost完成提交校验；没有发送。')
        payloadHash = [
          ...new Uint8Array(
            await crypto.subtle.digest(
              'SHA-256',
              new TextEncoder().encode(JSON.stringify(plan.payload)),
            ),
          ),
        ]
          .map((b) => b.toString(16).padStart(2, '0'))
          .join('')
        if (!op.current() || fingerprint(form, user) !== tag) return false
        if (prior && (prior.kind !== plan.kind || prior.payloadHash !== payloadHash))
          throw new Error(
            '有一份未确认提交。请先恢复并核对原回执；若重试，须整理与原请求完全一致的内容。不会用新编号重复提交。',
          )
      }
      const requestId = prior?.id || uuid()
      frozen = {
        ...plan,
        payload: Object.freeze(plan.payload),
        tag,
        key: op.key,
        until: now() + 300000,
        requestId,
        payloadHash,
      }
      state.preview = { title: plan.title, lines: plan.lines }
      state.phase = 'preview'
      return true
    } catch (error) {
      if (op.current()) {
        state.phase = 'editing'
        state.error = failure(error)
      }
      return false
    } finally {
      if (op.current()) state.busy = false
    }
  }
  async function readBack(op) {
    if (!receipt) {
      state.error = '保存结果仍未知。请到原管理入口核对；为避免重复，本页不会重发。'
      return false
    }
    const rows = await api.mine(op.signal)
    if (!op.current()) return false
    const row = collection(rows).find((r) => r.id === receipt.id)
    if (!same(row, receipt.payload))
      throw new Error('已收到提交回执，但最新记录与本次内容不一致；请到原入口核对，不要重发。')
    state.verified = true
    state.notice = `资料 #${receipt.id} 已提交并回读核对，审核状态以管理员最新处理为准。`
    return true
  }
  async function execute(form, user) {
    if (!active() || state.busy || !frozen || state.phase !== 'preview') return false
    if (frozen.key !== active() || fingerprint(form, user) !== frozen.tag || now() > frozen.until) {
      invalidate()
      state.error = '内容、身份或预览时效已变化，请重新预览；没有提交。'
      return false
    }
    const plan = frozen,
      op = operation()
    state.busy = true
    state.error = ''
    state.phase = 'sending'
    let dispatched = false
    try {
      if (api.execute)
        journal?.save({
          owner: receiptOwner(),
          id: plan.requestId,
          kind: plan.kind,
          at: now(),
          payloadHash: plan.payloadHash,
        })
      dispatched = true
      const envelope = api.execute
        ? await api.execute(plan.kind, plan.requestId, plan.payload, op.signal)
        : null
      if (api.execute && (envelope?.requestId !== plan.requestId || envelope.kind !== plan.kind))
        throw new Error('请求回执目标异常，请先核对原请求。')
      const result = api.execute
        ? envelope.result
        : await api.submitKnowledge(plan.payload, op.signal)
      if (!op.current()) return false
      const expected = plan.payload
      if (
        !id(result?.id) ||
        !same(result, expected) ||
        result.status !== 'PENDING'
      )
        throw new Error('提交回执内容异常，结果暂不能确认；不要重复提交。')
      receipt = { kind: plan.kind, payload: expected, id: result.id }
      state.phase = 'saved'
      state.preview = null
      frozen = null
      state.notice = `已收到 #${result.id} 提交回执；正在核对。`
      await readBack(op)
      if (state.verified) journal?.remove(receiptOwner(), plan.requestId)
      return true
    } catch (error) {
      if (op.current()) {
        state.error = failure(error)
        if (state.phase === 'saved')
          state.notice = `已收到 #${receipt.id} 回执，但最新记录尚未核对；只重新读取，不重复提交。`
        else if (
          !dispatched ||
          error?.code === 'COMPAT_REQUIRED' ||
          [400, 401, 403, 422].includes(error?.response?.status)
        ) {
          state.phase = 'editing'
          frozen = null
          state.preview = null
        } else {
          state.phase = 'uncertain'
          state.preview = null
          frozen = null
          state.notice = api.execute
            ? '提交结果未知，原请求编号已保留。点击核对回执；刷新后仍可继续核对，不会自动重复提交。'
            : '提交结果未知；本页已锁定重发，请先到原入口核对。'
        }
      }
      return false
    } finally {
      if (op.current()) state.busy = false
    }
  }
  async function verify() {
    if (!receipt && api.receipt) return resume()
    if (!active() || state.busy || !receipt) return false
    const op = operation()
    state.busy = true
    state.error = ''
    try {
      return await readBack(op)
    } catch (error) {
      if (op.current()) state.error = failure(error)
      return false
    } finally {
      if (op.current()) state.busy = false
    }
  }
  async function resume() {
    if (!active() || state.busy || !api.receipt || !journal) return false
    const op = operation()
    let item
    state.busy = true
    try {
      item = journal.list(receiptOwner()).filter((entry) => entry.kind === 'KNOWLEDGE_SUBMISSION').at(-1)
      if (!item) return false
      state.phase = 'uncertain'
      const value = await api.receipt(item.id, op.signal)
      if (!op.current()) return false
      if (value?.requestId !== item.id || value.kind !== item.kind || !id(value.result?.id))
        throw new Error('原请求回执目标不一致，请到原入口核对。')
      const keys = ['question', 'content', 'sourceUrl']
      receipt = {
        kind: item.kind,
        id: value.result.id,
        payload: Object.fromEntries(keys.map((k) => [k, value.result[k] ?? null])),
      }
      state.phase = 'saved'
      state.preview = null
      state.error = ''
      await readBack(op)
      if (state.verified) journal.remove(receiptOwner(), item.id)
      return true
    } catch (error) {
      if (op.current()) {
        state.error = failure(error)
        if (error?.response?.status === 404 && item?.payloadHash) {
          state.phase = 'editing'
          state.notice =
            '还未查到原回执。可重新整理同一份内容、预览并人工重试；仍沿用原请求编号。内容不一致会被阻止，不会重复创建。'
        }
      }
      return false
    } finally {
      if (op.current()) state.busy = false
    }
  }
  function dispose() {
    reset()
    disposed = true
  }
  return { prepare, execute, verify, resume, invalidate, reset, dispose }
}
