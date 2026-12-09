import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'
import { composerHeight } from '../src/utils/chatPresentation.js'

const read = path => readFileSync(new URL('../' + path, import.meta.url), 'utf8')
const view = read('src/views/ChatView.vue'), css = read('src/styles/chat-refinement.css')

test('one flex scroller owns spare height so every chat state uses the bottom dock', () => {
  assert.doesNotMatch(view + css, /chat-main--fresh|composer-upload-row|margin-bottom: auto/)
  assert.match(css, /\.message-scroller \{ flex: 1 1 0; min-height: 0;/)
  assert.match(css, /\.composer-wrap \{ margin-top: auto;/)
  assert.match(css, /padding-bottom: max\(12px, env\(safe-area-inset-bottom\)\)/)
  assert.match(css, /\.chat-attachment \{ max-height: clamp\(64px, calc\(var\(--chat-viewport-height/)
})

test('text, consent-gated voice and send share one surface without hiding the voice control', () => {
  const filename = 'ChatView.vue', { descriptor } = parse(view)
  compileScript(descriptor, { id: 'chat-dock' })
  assert.deepEqual(compileTemplate({ source: descriptor.template.content, filename, id: 'chat-dock' }).errors, [])
  const start = view.indexOf('<div class="composer"'), end = view.indexOf('<p v-if="answerNotice"', start)
  const surface = view.slice(start, end)
  assert.ok(start > 0)
  for (const text of ['<textarea', '<details', '<HoldToTalk compact-entry', 'aria-label="发送"', 'aria-label="停止接收回答"']) assert.ok(surface.includes(text), text)
  assert.doesNotMatch(surface, /<div v-show=/)
  assert.match(surface, /@mode="changeVoiceMode" @keyboard="focusKeyboard"/)
  assert.match(read('src/components/HoldToTalk.vue'), /disabled \|\| !consent/)
})

test('plus menu retains uploads, private originals, all mode and draft boundaries', () => {
  const menu = view.slice(view.indexOf('<details v-show="!voiceMode'), view.indexOf('</details>', view.indexOf('<details v-show="!voiceMode')))
  for (const text of ['上传资料', '我的原件', 'chatAttachment.open()', 'chatAttachment.openLibrary()', 'Boolean(activeChatAction)', '<ChatDraftRecovery', 'chooseWorkspace(workspace)', 'closeChatTools()']) assert.ok(menu.includes(text), text)
  assert.ok(view.includes('aria-label="聊天工具"'))
  assert.equal((view.match(/id="chat-upload-hint"/g) || []).length, 1)
})

test('text uses one dock row and keeps voice recording in its own layout', () => {
  const layout = read('src/styles/chat-viewport.css').split('@media')[0]
  assert.match(layout, /\.composer:not\(\.composer--voice\) \{[\s\S]*?grid-template-columns: 44px minmax\(0, 1fr\) auto 44px/)
  assert.match(layout, /\.chat-tools-menu \{ grid-area: 1 \/ 1; \}/)
  assert.match(layout, /textarea \{[\s\S]*?grid-area: 1 \/ 2;/)
  assert.match(layout, /\.hold-talk \{ grid-area: 1 \/ 3; \}/)
  assert.match(layout, /\.send-button \{[\s\S]*?grid-area: 1 \/ 4;/)
  assert.match(css, /\.composer\.composer--voice \.composer-controls\{display:grid/)
})

test('long drafts grow only within their viewport allowance and never truncate content', () => {
  assert.deepEqual(composerHeight(20, 844), { height: 44, overflowY: 'hidden' })
  assert.deepEqual(composerHeight(500, 844), { height: 138, overflowY: 'auto' })
  assert.deepEqual(composerHeight(500, 360), { height: 90, overflowY: 'auto' })
  assert.deepEqual(composerHeight(90, 360), { height: 90, overflowY: 'hidden' })
  assert.deepEqual(composerHeight(500, 100), { height: 44, overflowY: 'auto' })
  for (const viewport of [undefined, NaN, 0, -1, Infinity]) assert.equal(composerHeight(500, viewport).height, 138)
})

test('keyboard movement resizes only the visible workspace and leaves the editor mounted', () => {
  assert.ok(view.includes('observeVisualViewport(window, updateChatViewport, { documentRelative: true })'))
  assert.ok(view.includes('chatViewportObserver?.stop()'))
  const observer = read('src/utils/visualViewport.js')
  assert.ok(observer.includes("[viewport, 'resize'], [viewport, 'scroll']"))
  const viewportUpdate = view.slice(view.indexOf('function updateChatViewport('), view.indexOf('function toggleChatSidebar()'))
  assert.match(viewportUpdate, /style.setProperty\('--chat-viewport-height'/)
  assert.match(viewportUpdate, /style.setProperty\('--chat-viewport-top'/)
  assert.match(viewportUpdate, /deferViewportScroll\(\)/)
  assert.match(viewportUpdate, /viewportScrollTimer = window\.setTimeout\(/)
  assert.match(view, /viewportScrollTimer !== null && !viewportUserScrolled/)
  assert.doesNotMatch(viewportUpdate, /resizeComposer|scrollHeight/)
  assert.doesNotMatch(view, /composerFocused|composerSession/)
  const viewportCss = read('src/styles/chat-viewport.css')
  assert.match(viewportCss, /\.workspace\.chat-focused \{\s*position: absolute;\s*top: var\(--chat-viewport-top/)
  const adaptiveEditor = [...viewportCss.matchAll(/textarea\s*\{([^}]*)\}/g)].find(([, css]) => css.includes('field-sizing: content'))
  assert.ok(adaptiveEditor)
  assert.match(adaptiveEditor[1], /inline-size:\s*100%/)
  assert.match(adaptiveEditor[1], /(?:^|[;\s])block-size:\s*auto/)
  assert.match(adaptiveEditor[1], /max-block-size: clamp\(44px, calc\(var\(--chat-viewport-height/)
})
