import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import vm from 'node:vm'
import postcss from 'postcss'
import { parse as parseSfc } from '@vue/compiler-sfc'
import { parse, parseExpression } from '@babel/parser'
import { baseParse } from '@vue/compiler-dom'

test('the phone curtain exists only during entry and never owns form layout', () => {
  const css = postcss.parse(readFileSync(new URL('../src/styles/auth-fullscreen.css', import.meta.url), 'utf8'))
  let initial = false, running = false, reduced = false, defaultHidden = false
  css.walkRules(rule => {
    if (!rule.selector.includes('.auth-entry-curtain')) return
    const values = Object.fromEntries(rule.nodes.filter(x => x.type === 'decl').map(x => [x.prop, x.value]))
    let parent = rule.parent, phone = false, reduce = false
    while (parent) {
      if (parent.type === 'atrule' && parent.name === 'media') {
        phone ||= parent.params.includes('max-width: 760px')
        reduce ||= parent.params.includes('prefers-reduced-motion: reduce')
      }
      parent = parent.parent
    }
    if (rule.selector === '.auth-entry-curtain') defaultHidden = values.display === 'none'
    if (rule.selector.includes('campus-modal-enter-from')) {
      initial ||= values.transform === 'translate3d(0,0,0)'
      assert.ok(phone)
    }
    if (values.display === 'block') {
      running = values.position === 'absolute' && values.transform === 'translate3d(0,-100%,0)'
      assert.equal(values.background, 'var(--cinema-night, #101b29)', 'the opening curtain uses the dark login palette')
      assert.ok(phone)
      assert.ok(rule.selector.includes('campus-modal-enter-active'))
    }
    if (reduce && values.display === 'none') reduced = true
  })
  assert.ok(initial && running && reduced && defaultHidden)
})

test('film camera does no layout reads while an overlay is open or motion is reduced', () => {
  const source = readFileSync(new URL('../src/views/LoginView.vue', import.meta.url), 'utf8')
  const script = parseSfc(source).descriptor.scriptSetup.content
  const node = parse(script, { sourceType: 'module' }).program.body.find(x => x.type === 'FunctionDeclaration' && x.id.name === 'trackFilm')
  let measurements = 0, callback
  const context = { disposed:false, filmFrame:null, filmActive:{value:false}, reducedMotion:{value:false},
    mobileAuth:{value:true}, filmProgress:{value:0}, innerHeight:800, requestAnimationFrame:fn=>{callback=fn;return 1},
    filmHero:{value:{getBoundingClientRect:()=>{measurements++;return {top:-100,bottom:1100,height:1200}}}} }
  const track = vm.runInNewContext(script.slice(node.start,node.end) + '\ntrackFilm', context)
  track(); assert.equal(callback,undefined)
  context.filmActive.value=true; context.reducedMotion.value=true
  track(); assert.equal(callback,undefined)
  context.reducedMotion.value=false; track(); callback()
  assert.equal(measurements,1)
})

test('keyboard shrinks only the phone dialog while an opaque layer covers the full layout viewport', () => {
  const css = postcss.parse(readFileSync(new URL('../src/styles/auth-fullscreen.css', import.meta.url), 'utf8'))
  const root = css.nodes.find(node => node.type === 'atrule' && node.params === '(max-width: 760px)')
  const rules = []
  root.walkRules(rule => rules.push(rule))
  const declarations = rule => Object.fromEntries(rule.nodes.filter(node => node.type === 'decl').map(node => [node.prop,node.value]))
  const cover = declarations(rules.find(rule => rule.selector === 'html:root body .campus-overlay.login-overlay.auth-fullscreen'))
  const dialog = declarations(rules.find(rule => rule.selector.includes('.auth-dialog.is-register')))
  assert.equal(cover.position, 'fixed'); assert.equal(cover.inset, '0'); assert.equal(cover.height, '100%')
  assert.match(cover.background, /--auth-surface/); assert.doesNotMatch(cover.background, /transparent|rgba/)
  assert.equal(dialog.position, 'absolute'); assert.equal(dialog.top, 'var(--auth-viewport-top, 0px)')
  assert.equal(dialog.height, 'var(--auth-viewport-height, 100dvh)')
  assert.ok(!rules.some(rule => rule.selector.includes('.login-overlay') && declarations(rule).background === 'transparent'))
  const hidden = declarations(rules.find(rule => rule.selector.endsWith('.auth-covered')))
  assert.equal(hidden.visibility,'hidden'); assert.equal(hidden.opacity,'0')
})

const login = parseSfc(readFileSync(new URL('../src/views/LoginView.vue', import.meta.url), 'utf8')).descriptor
const declarations = parse(login.scriptSetup.content, { sourceType: 'module' }).program.body
function actualFunction(name, context) {
  const node = declarations.find(node => node.type === 'FunctionDeclaration' && node.id.name === name)
  return vm.runInNewContext(login.scriptSetup.content.slice(node.start,node.end) + '\n' + name, context)
}
test('underlying phone landing stays hidden through modal exit and is restored after closing', async () => {
  const main = baseParse(login.template.content).children.find(node => node.tag === 'main')
  const binding = main.props.find(prop => prop.name === 'bind' && prop.arg.content === 'class').exp.content
  const property = parseExpression(binding).properties.find(prop => prop.key.value === 'auth-covered')
  const expression = binding.slice(property.value.start,property.value.end)
  const context = { loginPresent:{value:true}, authStageHeight:{value:400}, mobileAuth:{value:true}, previousBodyOverflow:'auto',
    document:{body:{style:{overflow:'hidden'}}}, nextTick:async()=>{}, measureChapters(){}, pendingRecovery:false,returnFocusElement:null }
  const covered = () => vm.runInNewContext(expression,{mobileAuth:context.mobileAuth.value,loginPresent:context.loginPresent.value})
  assert.equal(covered(),true)
  context.mobileAuth.value=false; assert.equal(covered(),false)
  context.mobileAuth.value=true
  await actualFunction('finishLoginClose',context)()
  assert.equal(covered(),false); assert.equal(context.document.body.style.overflow,'auto')
})
function focusFixture({fieldTop,fieldBottom,viewportTop=0,viewportHeight=360,bodyTop=60,bodyBottom=360,actionBottom,scrollTop=200,mobile=true}={}) {
  let documentScrolls=0
  const body={scrollTop,getBoundingClientRect:()=>({top:bodyTop,bottom:bodyBottom})}
  const action=actionBottom==null?null:{getBoundingClientRect:()=>({bottom:actionBottom}),scrollIntoView(){documentScrolls++}}
  const input={matches:()=>true,closest:selector=>selector==='.auth-body'?body:selector==='.auth-form'?{querySelector:()=>action}:{},getBoundingClientRect:()=>({top:fieldTop,bottom:fieldBottom}),scrollIntoView(){documentScrolls++}}
  const context={loginPresent:{value:true},window:{matchMedia:()=>({matches:mobile})},document:{activeElement:input},authViewport:{value:{top:viewportTop,height:viewportHeight}}}
  return {body,run:actualFunction('keepAuthInputVisible',context),documentScrolls:()=>documentScrolls}
}
test('focusing a field below the keyboard scrolls only the form, preserving the document', () => {
  const fixture=focusFixture({fieldTop:410,fieldBottom:460});fixture.run()
  assert.equal(fixture.body.scrollTop,312);assert.equal(fixture.documentScrolls(),0)
})
test('viewport pan reveals a field above the visible area using the form scroll container', () => {
  const fixture=focusFixture({fieldTop:170,fieldBottom:220,viewportTop:180,viewportHeight:350,bodyTop:240,bodyBottom:530});fixture.run()
  assert.equal(fixture.body.scrollTop,118);assert.equal(fixture.documentScrolls(),0)
})
test('a fitting submit action stays visible without pushing the field away or changing desktop focus', () => {
  const fitting=focusFixture({fieldTop:240,fieldBottom:290,actionBottom:380});fitting.run();assert.equal(fitting.body.scrollTop,232)
  const tooFar=focusFixture({fieldTop:100,fieldBottom:150,actionBottom:600});tooFar.run();assert.equal(tooFar.body.scrollTop,200)
  const desktop=focusFixture({fieldTop:410,fieldBottom:460,mobile:false});desktop.run();assert.equal(desktop.body.scrollTop,200)
  assert.equal(fitting.documentScrolls()+tooFar.documentScrolls()+desktop.documentScrolls(),0)
})

test('a protected entry opens the login form on arrival and the public home remains browsable', () => {
  const mounted = declarations.find(node => node.expression?.callee?.name === 'onMounted')
  const opening = mounted.expression.arguments[0].body.body.find(node =>
    node.type === 'IfStatement' && node.consequent.expression?.argument?.callee?.name === 'openLogin')
  assert.ok(opening, 'login entry should be decided at mount')
  const operation = login.scriptSetup.content.slice(opening.start, opening.end)
  for (const [name, query, expected] of [
    ['login', {reauth:'1'}, 1], ['login', {checkIn:'1'}, 1],
    ['login', {open:'1'}, 1], ['login', {}, 0], ['home', {reauth:'1'}, 0],
  ]) {
    let calls = 0
    vm.runInNewContext(operation, {route:{name,query}, openLogin:() => { calls++ }})
    assert.equal(calls, expected)
  }
})
