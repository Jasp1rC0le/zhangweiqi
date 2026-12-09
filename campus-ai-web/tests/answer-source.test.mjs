import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { lexer, Parser } from 'marked'
import { answerReferences, linkAnswerCitations, messageMarkdown, referenceLabel, sourceOnlyPresentation } from '../src/utils/answerSource.js'
import { answerDisclosure, disclosedAnswerText } from '../src/utils/answerDisclosure.js'

const library = { documentId: 35, title: '图书馆咨询电话', sourceUrl: 'https://school.example/library' }
const admissions = { documentId: 12, title: '学校招生电话', sourceUrl: 'https://school.example/admissions' }
const message = content => ({ role: 'assistant', content, sources: [library, admissions] })
const sources = content => answerReferences(message(content)).map(item => item.source)
test('selects cited admissions source instead of first retrieved library record', () => {
  assert.deepEqual(sources('招生电话见[资料2]'), [admissions])
})
test('does not label unused search results as answer references', () => {
  assert.deepEqual(sources('招生咨询电话'), [])
  assert.deepEqual(sources('网络资料[网络1]和列表[1]'), [])
})

test('Chinese prose and source markers remain outside bare campus links', () => {
  const url = 'https://jwc.tsguas.edu.cn/info/2036/5196.htm'
  for (const content of [
    `从课程资源页面（${url}）进去，该页指向超星[资料1]。`,
    `入口 ${url}，课程安排见[资料1]。`,
    `入口 ${url}[资料1]。`,
  ]) {
    const m = message(content)
    assert.deepEqual(answerReferences(m).map(item => item.source), [library])
    const tokens = messageMarkdown.lexer(content)
    linkAnswerCitations(tokens, m, value => value)
    const html = Parser.parse(tokens)
    assert.ok(html.includes(`<a href="${url}">${url}</a>`))
    assert.ok(html.includes(`<a href="${library.sourceUrl}" title="${library.title}">[资料1]</a>`))
    assert.equal((html.match(/<a /g) || []).length, 2)
  }
})

test('explicit links, encoded punctuation and code preserve their original destinations or text', () => {
  const file = 'https://school.example/资源（中文版）.pdf'
  const encodedFile = encodeURI(file)
  const query = 'https://school.example/file(2).pdf?q=%EF%BC%89'
  const rendered = messageMarkdown.parse(`[入口](${file})。<${file}>。\n\n${query}。\n\n\`${file}。\``)
  assert.equal(rendered.split(`href="${encodedFile}"`).length, 3)
  assert.ok(rendered.includes(`href="${query}"`))
  assert.ok(rendered.includes(`<code>${file}。</code>`))
  assert.deepEqual(sources(`[链接](https://school.example/?q=[资料1])`), [])
})
test('multiple cited documents keep their original citation ordering', () => {
  assert.deepEqual(sources('本科电话[资料2]，图书馆电话[资料1]'), [library, admissions])
})
test('repeated citations and chunks of the same document count once', () => {
  const m = { ...message('信息[资料2][资料3][资料2]'), sources: [library, admissions, { ...admissions, chunkId: 22 }] }
  assert.deepEqual(answerReferences(m), [{ source: admissions, kind: '资料', numbers: [2, 3] }])
  assert.match(disclosedAnswerText(m), /\[资料2、3\] 学校招生电话 https:\/\/school.example\/admissions/)
  assert.equal(disclosedAnswerText(m).split('https://school.example/admissions').length, 2)
})
test('a sources-only reply keeps its provenance in the interface and copied text', () => {
  const m = { ...message('可以先看已找到的公开资料。[资料1]'), tokenCount: 0 }
  assert.equal(answerDisclosure(m), 'AI生成')
  const fallback = { ...m, sourcesOnly: true }
  assert.equal(answerDisclosure(fallback), '资料查询')
  const copied = disclosedAnswerText(fallback)
  assert.ok(copied.startsWith('【Campthink 资料查询结果】'))
  assert.ok(copied.includes(`[资料1] ${library.title} ${library.sourceUrl}`))
})
test('quota presentation keeps every cited paragraph and features the exact source', () => {
  const first = '教职工无人预约可续借一次，延长90天。'
  const second = '学生无人预约可续借一次，延长15天。'
  const notice = '今天的 AI 服务额度暂时不足。'
  const m = { ...message(`${notice}\n\n> **资料摘录** [资料2]\n>\n> ${first}\n>\n> ${second}\n\n[资料1]`),
    sourcesOnly: true }
  assert.deepEqual(sourceOnlyPresentation(m), {
    notice,
    sections: [{
      label: '资料摘录', paragraphs: [first, second], note: '',
      reference: { kind: '资料', numbers: [2], source: admissions },
    }],
    additional: [{ kind: '资料', numbers: [1], source: library }],
  })
  assert.deepEqual(answerReferences(m).map(entry => entry.source), [library, admissions])
  assert.ok(disclosedAnswerText(m).includes(m.content))
})
test('quota presentation uses the real web citation for an official excerpt', () => {
  const notice = '你今天的 AI 额度暂时不足。'
  const m = { role: 'assistant', sourcesOnly: true, webSources: [{ title: '官网通知', url: 'https://school.example/notice' }],
    content: `${notice}\n\n> **官网原文节选** [网络1]\n>\n> 见教务处通知。` }
  assert.deepEqual(sourceOnlyPresentation(m), {
    notice,
    sections: [{
      label: '官网原文节选', paragraphs: ['见教务处通知。'], note: '',
      reference: { kind: '网络', numbers: [1], source: m.webSources[0] },
    }],
    additional: [],
  })
})
test('quota presentation keeps an unmatched web citation alongside a local excerpt', () => {
  const notice = '今天的 AI 服务额度暂时不足。'
  const original = { title: '官网通知', url: 'https://school.example/notice' }
  const gap = '暂未定位到能回答这个问题的段落。'
  const content = [notice, '[网络1] ' + gap, '> **资料摘录** [资料1]\n>\n> 学校今天开放图书馆。'].join('\n\n')
  const layout = sourceOnlyPresentation({ ...message(content), sourcesOnly: true, webSources: [original] })
  assert.deepEqual(layout.sections.map(section => section.reference.kind), ['网络', '资料'])
  assert.deepEqual(layout.sections[0], {
    note: gap, label: '', paragraphs: [], reference: { kind: '网络', numbers: [1], source: original },
  })
  assert.deepEqual(layout.sections[1].paragraphs, ['学校今天开放图书馆。'])
})
test('an entry-only quota reply makes the first safe cited link discoverable', () => {
  const notice = '本月的 AI 服务额度暂时不足。'
  const m = { role: 'assistant', sourcesOnly: true, content: notice + '可以先从官网入口核对。 [网络1] [资料1]',
    webSources: [{ url: '/account' }], sources: [library] }
  assert.deepEqual(sourceOnlyPresentation(m), {
    notice, sections: [{
      label: '', paragraphs: [], note: '',
      reference: { kind: '资料', numbers: [1], source: library },
    }], additional: [{ kind: '网络', numbers: [1], source: m.webSources[0] }],
  })
})
test('multiple quota excerpts keep each reference with its text and respect the response order', () => {
  const notice = '今天的 AI 服务额度暂时不足。'
  const first = '> **资料摘录** [资料2]\n>\n> 招生开放时间见通知。'
  const second = '> **资料摘录** [资料1]\n>\n> 图书馆准时开放。'
  const m = { ...message([notice, first, second].join('\n\n')), sourcesOnly: true }
  const layout = sourceOnlyPresentation(m)
  assert.equal(layout.notice, notice)
  assert.deepEqual(layout.sections.map(({ reference, paragraphs }) => [reference.source.title, ...paragraphs]), [
    [admissions.title, '招生开放时间见通知。'],
    [library.title, '图书馆准时开放。'],
  ])
  assert.deepEqual(layout.additional, [])
  assert.ok(disclosedAnswerText(m).includes(m.content))
  assert.equal(sourceOnlyPresentation({ ...m, content: [notice, first, first].join('\n\n') }), null)
})
test('an unavailable excerpt stays next to its own source without hiding another excerpt', () => {
  const notice = '今天的 AI 服务额度暂时不足。'
  const first = '> **资料摘录** [资料1]\n>\n> 图书馆准时开放。'
  const gap = '暂未定位到能回答这个问题的段落。'
  const m = { ...message([notice, first, '[资料2] ' + gap].join('\n\n')), sourcesOnly: true }
  const layout = sourceOnlyPresentation(m)
  assert.deepEqual(layout.sections[0].paragraphs, ['图书馆准时开放。'])
  assert.deepEqual(layout.sections[1], {
    label: '', paragraphs: [], note: gap, reference: { kind: '资料', numbers: [2], source: admissions },
  })
  assert.deepEqual(layout.additional, [])
  assert.equal(sourceOnlyPresentation({ ...m, sources: [library] }), null)
})
test('presentation leaves streaming, model and unsupported or unlinked historical replies unchanged', () => {
  const notice = '今天的 AI 服务额度暂时不足。'
  const content = notice + '\n\n> **资料摘录** [资料1]\n>\n> 学生可到图书馆咨询。'
  const m = { ...message(content), sourcesOnly: true }
  for (const changes of [
    { streaming: true }, { interrupted: true }, { role: 'user' }, { sourcesOnly: false }, { sources: [] },
    { content: content + '\n\n这段历史说明应保留。' },
    { content: notice + '[资料1] ' },
  ]) assert.equal(sourceOnlyPresentation({ ...m, ...changes }), null)
})
test('out-of-range references leave valid references readable without a fallback', () => {
  for (const text of ['[资料0]', '[资料99]']) assert.deepEqual(sources(text), [])
  assert.deepEqual(sources('[资料2][资料99]'), [admissions])
})
test('literal examples and unrelated links do not acquire provenance', () => {
  for (const text of ['`[资料1]`', '```txt\n[资料1]\n```', '[资料1](https://example.com)', '![资料1](x)']) {
    assert.deepEqual(sources(text), [])
  }
})
test('same title and URL do not collapse different document IDs', () => {
  const other = { ...admissions, documentId: 99 }
  assert.deepEqual(answerReferences({ ...message('[资料1][资料2]'), sources: [admissions, other] }).map(item => item.source), [admissions, other])
  const oldUrl = { ...admissions, sourceUrl: 'https://school.example/old-admissions' }
  assert.deepEqual(answerReferences({ ...message('[资料1][资料2]'), sources: [admissions, oldUrl] }).map(item => item.source), [admissions, oldUrl])
})
test('partial, interrupted and user messages never receive finished citations', () => {
  for (const change of [{ streaming: true }, { interrupted: true }, { role: 'user' }, { sources: null }]) {
    assert.deepEqual(answerReferences({ ...message('[资料2]'), ...change }), [])
  }
})

test('full answer comes before secondary references and never becomes a service summary card', () => {
  const view = readFileSync(new URL('../src/views/ChatView.vue', import.meta.url), 'utf8')
  const sources = readFileSync(new URL('../src/components/AnswerSources.vue', import.meta.url), 'utf8')
  const answer = view.indexOf('<ChatAnswerText v-else class="answer-markdown" :content="message.content" :message="message" />')
  const references = view.indexOf('<AnswerSources v-if="message.sourcesOnly !== true" :message="message"')
  assert.ok(answer >= 0 && references > answer)
  assert.doesNotMatch(view, /v-else-if="campusServiceResult\(message\)"/)
  assert.doesNotMatch(view, /<small>校内事务<\/small>/)
  assert.match(sources, /safeExternalUrl\(source\.sourceUrl\)/)
  assert.match(sources, /source\.sourceDepartment/)
  assert.match(sources, /published: source\.publishedAt/)
  assert.match(sources, /formatSourceDate\(entry\.published\)/)
})

test('the reference list shows the labels of sources actually cited', () => {
  const view = readFileSync(new URL('../src/components/AnswerSources.vue', import.meta.url), 'utf8')
  assert.match(view, /answerReferences\(props\.message\)/)
  assert.match(view, /referenceLabel\(reference\)/)
  assert.doesNotMatch(view, /已验证|已核实/)
  assert.equal(referenceLabel({ kind: '资料', numbers: [1, 3] }), '资料1、3')
})

test('web citations keep original source numbers and ignore code and link examples', () => {
  const sources = [{title:'wrong'}, {title:'right'}, {title:'third'}]
  assert.deepEqual(answerReferences({role:'assistant',webSources:sources,
    content:'`[网络1]` 参考[网络2]。 [网络3](https://example.org)'}), [{source:sources[1],kind:'网络',numbers:[2]}])
  assert.deepEqual(answerReferences({role:'assistant',webSources:sources,content:'[网络9][网络0]'}), [])
})

test('citation lexer supports lists, emphasis and tables without treating literal examples as evidence', () => {
  for (const content of ['```md\n[网络1]\n```', '~~~\n[网络1]\n~~~', '    [网络1]', '``[网络1]``', '\\[网络1]', '<code>[网络1]</code>', '<pre>[网络1]</pre>', '![网络1](https://example.org/image)', '[网络1][ref]\n\n[ref]: https://example.org']) {
    assert.deepEqual(answerReferences({role:'assistant', content, webSources:[{title:'网页'}]}), [], content)
  }
  const webSources = Array.from({length:4}, (_, index) => ({title:`网页${index + 1}`}))
  assert.deepEqual(answerReferences({role:'assistant',webSources,content:'- **[网络2]**\n- [网络3]\n\n|标题|\n|---|\n|[网络4]|'}).flatMap(item => item.numbers), [2,3,4])
  assert.deepEqual(sources('[资料2][资料2][资料1]'), [library, admissions])
  assert.deepEqual(sources('[其他1]'), [])
})

test('linked citation labels count only when their destination matches that numbered source', () => {
  const official = { title: '天津市招考公告', url: 'https://www.tj.gov.cn/notice' }
  const base = { role: 'assistant', webSources: [official], sources: [library, admissions] }
  const content = '- 公告见[网络1](' + official.url + ')。\n- 咨询见[资料2](' + admissions.sourceUrl + ')。另有[资料2]。'
  assert.deepEqual(answerReferences({ ...base, content }), [
    { source: admissions, kind: '资料', numbers: [2] },
    { source: official, kind: '网络', numbers: [1] },
  ])
  for (const text of [
    '[网络2](' + official.url + ')', '[网络1](' + official.url + '?other=1)',
    '[其他网络1](' + official.url + ')', '\x60[网络1](' + official.url + ')\x60',
  ]) assert.deepEqual(answerReferences({ ...base, content: text }), [], text)
})

test('a named or bare link to a retrieved official entry appears as a source without a numbered citation', () => {
  const entry = { title: '学生奖励栏目', url: 'https://school.example/awards#applications', evidence: 'OFFICIAL_INDEX_LINK' }
  const unused = { title: '未引用的通知', url: 'https://school.example/old' }
  const base = { role: 'assistant', webSources: [unused, entry] }
  for (const content of [`入口见[学生奖励栏目](${entry.url})。`, `入口 ${entry.url}。`, `入口 <${entry.url}>。`]) {
    assert.deepEqual(answerReferences({ ...base, content }), [{ source: entry, kind: '网络', numbers: [2] }])
  }
  for (const content of [`\`[入口](${entry.url})\``, `![示意](${entry.url})`,
    '[不同章节](https://school.example/awards#results)', `[网络1](${entry.url})`]) {
    assert.deepEqual(answerReferences({ ...base, content }), [])
  }
})

test('numbered citations retain provenance when a direct link matches two returned sources', () => {
  const webSource = { title: '原文', url: admissions.sourceUrl, evidence: 'OFFICIAL_ARTICLE' }
  const base = { role: 'assistant', webSources: [webSource], sources: [admissions] }
  const linked = `[学校招生](${admissions.sourceUrl})`
  assert.deepEqual(answerReferences({ ...base, content: linked + '。[网络1]' }),
    [{ source: webSource, kind: '网络', numbers: [1] }])
  assert.deepEqual(answerReferences({ ...base, content: linked + '。[资料1]' }),
    [{ source: admissions, kind: '资料', numbers: [1] }])
  assert.deepEqual(answerReferences({ ...base, content: linked + '，重复入口 ' + linked }),
    [{ source: admissions, kind: '资料', numbers: [1] }])
})

test('unfinished or user messages do not acquire web-source evidence', () => {
  const msg={role:'assistant',content:'[网络1]',webSources:[{title:'source'}]}
  for (const change of [{role:'user'},{streaming:true},{interrupted:true},{webSources:null}]) assert.deepEqual(answerReferences({...msg,...change}), [])
})

test('inline citations resolve to their exact source after unsupported and literal references', () => {
  const body = '未知[网络9]。\\[网络2]和`[网络2]`是示例。**见[网络2]**，另见[资料1]。'
  const message = { role: 'assistant', content: body, sources: [{sourceUrl:'https://school.example/handbook'}],
    webSources: [{url:'https://wrong.example/'}, {url:'https://right.example/notice'}] }
  const tokens = lexer(body)
  linkAnswerCitations(tokens, message, url => url || null)
  const html = Parser.parse(tokens)
  assert.match(html, /<strong>见<span class="inline-answer-citation"><a href="https:\/\/right\.example\/notice">\[网络2\]<\/a><\/span><\/strong>/)
  assert.match(html, /<a href="https:\/\/school\.example\/handbook">\[资料1\]<\/a>/)
  assert.match(html, /\[网络9\]。\[网络2\]和<code>\[网络2\]<\/code>/)
  assert.doesNotMatch(html, /wrong\.example/)
  assert.equal((html.match(/<a /g) || []).length, 2)
})
