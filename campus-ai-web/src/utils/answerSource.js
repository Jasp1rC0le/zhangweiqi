import { Marked, Tokenizer } from 'marked'
import { cjkStrongExtension } from './cjkStrong.js'
import { referenceLabel, safeExternalUrl } from './answerPresentation.js'

export { referenceLabel, safeExternalUrl }

const citationPattern = /\[(资料|网络)[ \t]*(\d+)[ \t]*\]/g
const linkedCitationPattern = /^(资料|网络)[ \t]*(\d+)$/
const citationLikeLabel = /(?:资料|网络)[ \t]*\d+/
const bareUrlBoundary = /[，。！？；、：（）【】《》「」『』“”‘’…]|\[(?:资料|网络)[ \t]*\d+[ \t]*\]/u
const quotaNotice = /^(?:你今天的 AI 额度暂时不足。|今天的 AI 服务额度暂时不足。|本月的 AI 服务额度暂时不足。)/
const excerptHeading = /^> \*\*(资料摘录|官网原文节选)\*\* \[(资料|网络)([1-9]\d*)\]$/
const excerptUnavailable = /^\[(资料|网络)([1-9]\d*)\] (暂未定位到能回答这个问题的段落。)$/
const sourceIntroduction = /^(?:可以先从官网入口核对。|可以先看已找到的公开资料。) /
const citationList = /^\[(?:资料|网络)[1-9]\d*\](?: \[(?:资料|网络)[1-9]\d*\])*$/

export const messageMarkdown = new Marked(cjkStrongExtension(), {
  tokenizer: {
    url(source) {
      const token = Tokenizer.prototype.url.call(this, source)
      if (!token) return false
      if (!/^https?:\/\//i.test(token.href)) return token
      const boundary = token.raw.search(bareUrlBoundary)
      if (boundary === -1) return token
      // Keep adjacent prose available to the lexer, including any source markers.
      return Tokenizer.prototype.url.call(this, token.raw.slice(0, boundary)) || token
    },
  },
})

function linkedSource(message, kind, value) {
  const number = Number(value)
  const local = kind === '资料'
  const source = (local ? message.sources : message.webSources)?.[number - 1]
  return safeExternalUrl(local ? source?.sourceUrl : source?.url) ? { kind, numbers: [number], source } : null
}

function sourceSection(message, block) {
  const unavailable = excerptUnavailable.exec(block)
  if (unavailable) {
    const [, kind, number, note] = unavailable
    const reference = linkedSource(message, kind, number)
    return reference && { reference, label: '', paragraphs: [], note }
  }
  const [heading, separator, ...lines] = block.split('\n')
  const header = excerptHeading.exec(heading)
  if (!header || separator !== '>' || !lines.length) return null
  const paragraphs = lines.join('\n').split('\n>\n')
  if (paragraphs.some(line => !/^> [^\n]+$/.test(line))) return null
  const [, label, kind, number] = header
  const reference = linkedSource(message, kind, number)
  return reference && { reference, label, paragraphs: paragraphs.map(line => line.slice(2)), note: '' }
}

export function sourceOnlyPresentation(message) {
  if (message?.role !== 'assistant' || message.sourcesOnly !== true || message.streaming || message.interrupted
    || typeof message.content !== 'string') return null
  const normalized = message.content.replaceAll('\r\n', '\n')
  const notice = quotaNotice.exec(normalized)?.[0]
  if (!notice) return null
  const body = normalized.slice(notice.length)
  let sections

  // The server writes a fixed envelope for these replies. Older or unfamiliar content keeps its Markdown.
  if (body.startsWith('\n\n')) {
    const blocks = body.slice(2).trimEnd().split('\n\n')
    if (citationList.test(blocks.at(-1))) blocks.pop()
    sections = blocks.map(block => sourceSection(message, block))
    if (!sections.length || sections.some(section => !section)) return null
  } else {
    if (!sourceIntroduction.test(body)) return null
    const citations = body.replace(sourceIntroduction, '').trimEnd()
    if (!citationList.test(citations)) return null
    const reference = Array.from(citations.matchAll(citationPattern), ([, kind, number]) => linkedSource(message, kind, number))
      .find(Boolean)
    if (!reference) return null
    sections = [{ reference, label: '', paragraphs: [], note: '' }]
  }

  const visible = new Set(sections.map(({ reference }) => referenceLabel(reference)))
  if (visible.size !== sections.length) return null
  const additional = answerReferences(message).flatMap(reference => {
    const numbers = reference.numbers.filter(number => !visible.has(`${reference.kind}${number}`))
    return numbers.length ? [{ ...reference, numbers }] : []
  })
  return { notice, sections, additional }
}

// Escapes, code and existing links retain their Markdown meaning.
function visitProse(tokens, read, readLink) {
  let literalTag = null
  for (const token of tokens || []) {
    if (token.type === 'html') {
      const tag = token.raw.match(/^<\s*(\/?)\s*(code|pre|kbd|samp|a)\b/i)
      if (tag) {
        if (!tag[1] && !literalTag) literalTag = tag[2].toLowerCase()
        else if (tag[1] && literalTag === tag[2].toLowerCase()) literalTag = null
      }
      continue
    }
    if (literalTag || ['code', 'codespan', 'image', 'escape'].includes(token.type)) continue
    if (token.type === 'link') readLink?.(token)
    else if (token.type === 'table') {
      for (const cell of [...token.header, ...token.rows.flat()]) visitProse(cell.tokens, read, readLink)
    } else if (token.type === 'list') {
      for (const item of token.items) visitProse(item.tokens, read, readLink)
    } else if (token.tokens) visitProse(token.tokens, read, readLink)
    else if (token.type === 'text') read(token)
  }
}

export function linkAnswerCitations(tokens, message, safeUrl) {
  if (message?.role !== 'assistant' || message.streaming || message.interrupted) return
  if (!message.sources?.length && !message.webSources?.length) return
  visitProse(tokens, token => {
    const parts = []
    let end = 0
    const asText = text => ({ type: 'text', raw: text, text, escaped: token.escaped })
    for (const match of token.text.matchAll(citationPattern)) {
      const [label, kind, number] = match
      const index = match.index
      const position = Number(number) - 1
      const source = kind === '资料' ? message.sources?.[position] : message.webSources?.[position]
      const url = safeUrl(kind === '资料' ? source?.sourceUrl : source?.url)
      if (!url) continue
      if (index > end) parts.push(asText(token.text.slice(end, index)))
      parts.push({ type: 'html', raw: '<span class="inline-answer-citation">',
        text: '<span class="inline-answer-citation">' })
      parts.push({ type: 'link', raw: label, href: url, title: source.title || null,
        text: label, tokens: [asText(label)] })
      parts.push({ type: 'html', raw: '</span>', text: '</span>' })
      end = index + label.length
    }
    if (!parts.length) return
    if (end < token.text.length) parts.push(asText(token.text.slice(end)))
    token.tokens = parts
  })
}

export function answerReferences(message) {
  if (message?.role !== 'assistant' || message.streaming || message.interrupted) return []
  const { sources, webSources } = message
  if (!sources?.length && !webSources?.length) return []

  const cited = { 资料: new Set(), 网络: new Set() }
  const directLinks = new Set()
  const lists = [['资料', sources], ['网络', webSources]]
  const urlOf = (kind, source) => safeExternalUrl(kind === '资料' ? source?.sourceUrl : source?.url)
  visitProse(messageMarkdown.lexer(String(message.content || '')), token => {
    for (const [, kind, number] of token.text.matchAll(citationPattern)) cited[kind].add(Number(number))
  }, token => {
    const link = safeExternalUrl(token.href)
    if (!link) return
    const label = token.text.trim()
    const match = linkedCitationPattern.exec(label)
    if (!match) {
      if (!citationLikeLabel.test(label)) directLinks.add(link)
      return
    }
    const [, kind, number] = match
    const index = Number(number) - 1
    const source = kind === '资料' ? sources?.[index] : webSources?.[index]
    if (link === urlOf(kind, source)) cited[kind].add(index + 1)
  })
  // An exact source URL can be linked by name. Numbered citations take precedence.
  for (const [kind, list] of lists) {
    if (!Array.isArray(list)) continue
    for (const number of cited[kind]) directLinks.delete(urlOf(kind, list[number - 1]))
  }
  const entries = []
  for (const [kind, list] of lists) {
    if (!Array.isArray(list)) continue
    const documents = new Map()
    list.forEach((source, index) => {
      if (!source || (!cited[kind].has(index + 1) && !directLinks.delete(urlOf(kind, source)))) return
      // A document ID alone does not justify merging incompatible historical links.
      const key = kind === '资料' && source.documentId != null && source.sourceUrl
        ? JSON.stringify([source.documentId, source.sourceUrl]) : index
      const existing = documents.get(key)
      if (existing) existing.numbers.push(index + 1)
      else documents.set(key, { source, kind, numbers: [index + 1] })
    })
    entries.push(...documents.values())
  }
  return entries
}
