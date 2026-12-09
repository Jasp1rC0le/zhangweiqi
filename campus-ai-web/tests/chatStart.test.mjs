import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {parse,compileScript,compileTemplate,compileStyle} from '@vue/compiler-sfc'

test('the empty chat compiles with a single draft suggestion and no shortcut row',()=>{
  const filename='src/components/ChatStart.vue'
  const source=readFileSync(new URL('../'+filename,import.meta.url),'utf8')
  const {descriptor,errors}=parse(source)
  assert.deepEqual(errors,[])
  compileScript(descriptor,{id:filename})
  assert.deepEqual(compileTemplate({source:descriptor.template.content,filename,id:filename}).errors,[])
  assert.match(source,/v-if="!compact && showExample"/)
  assert.match(source,/@select="emit\('suggest', \$event\)"/)
  assert.match(source,/:disabled="disabled"/)
  assert.doesNotMatch(source,/<nav|chat-start-action|emit\('activate'/)
  assert.doesNotMatch(source,/fetch\(|axios|sendMessage|onMounted|localStorage|Math.random|gradient|backdrop-filter/)
  const css=compileStyle({source:descriptor.styles[0].content,filename,id:'data-v-check',scoped:true})
  assert.deepEqual(css.errors,[])
  const broad=[]
  css.rawResult.root.walkRules(rule=>{
    if(rule.selectors?.some(selector=>selector.trim()==='html:root body .workspace.chat-focused'))broad.push(rule.selector)
  })
  assert.deepEqual(broad,[],'global scoping must not drop the title selector and restyle the whole workspace')
  assert.match(css.code,/\.welcome--expressive \.chat-start-title/)
})
test('empty chat connects recommendations to the draft and keeps task actions in the tool menu',()=>{
  const source=readFileSync(new URL('../src/views/ChatView.vue',import.meta.url),'utf8')
  assert.match(source,/<ChatStart :active="isChatRoute"/)
  assert.match(source,/@suggest="chooseSuggestion"/)
  assert.match(source,/v-else-if="messages.length === 0"/)
  assert.match(source,/@click="actionPrompt\(prompt\)"/)
  const choose=source.slice(source.indexOf('function chooseSuggestion('),source.indexOf('function questionForAnswer('))
  assert.match(choose,/draft.value = nextDraft/)
  assert.match(choose,/composerInput.value\?\.focus/)
  assert.doesNotMatch(choose,/sendMessageStream|submitPrompt/)
})
