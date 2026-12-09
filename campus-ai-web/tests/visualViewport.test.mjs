import test from 'node:test'
import assert from 'node:assert/strict'
import { visualViewportBox, observeVisualViewport } from '../src/utils/visualViewport.js'

test('overlay keyboard accounts for visible height and its layout-relative pan', () => {
  assert.deepEqual(visualViewportBox({layoutHeight:844,height:350,offsetTop:170,baselineHeight:844,focused:true}),{height:350,top:170,keyboardOpen:true})
})
test('resized layout keyboard still uses the pre-focus baseline', () => {
  assert.deepEqual(visualViewportBox({layoutHeight:350,height:350,offsetTop:400,baselineHeight:844,focused:true}),{height:350,top:400,keyboardOpen:true})
})
test('pinch zoom stays browser-owned instead of reflowing the keyboard shell', () => {
  assert.deepEqual(visualViewportBox({layoutHeight:844,height:350,offsetTop:170,scale:2,baselineHeight:844,focused:true}),{height:844,top:0,keyboardOpen:false})
})
test('invalid viewport data falls back, and temporary layout bounds do not clip the visual viewport', () => {
  assert.deepEqual(visualViewportBox({layoutHeight:NaN,height:0,offsetTop:Infinity}),{height:844,top:0,keyboardOpen:false})
  assert.deepEqual(visualViewportBox({layoutHeight:350,height:420,offsetTop:-10}),{height:420,top:-10,keyboardOpen:false})
})
function fixture(withVisual=true){
  const listeners=new Map(),frames=new Map();let sequence=0
  const target=name=>({addEventListener(type,fn){listeners.set(name+':'+type,fn)},removeEventListener(type,fn){assert.equal(listeners.get(name+':'+type),fn);listeners.delete(name+':'+type)}})
  const win={...target('window'),innerHeight:844,innerWidth:390,document:{documentElement:{clientHeight:844,clientWidth:390},activeElement:{matches:()=>false}},requestAnimationFrame(fn){const id=++sequence;frames.set(id,fn);return id},cancelAnimationFrame(id){frames.delete(id)}}
  if(withVisual)win.visualViewport={...target('visual'),height:844,offsetTop:0,scale:1}
  const flush=()=>{for(const [id,fn] of frames){frames.delete(id);fn()}}
  return{win,listeners,frames,flush,fire:name=>listeners.get(name)?.()}
}

function iosFixture() {
  const f = fixture()
  const timers = new Map()
  f.win.navigator = { userAgent: 'iPhone AppleWebKit' }
  f.win.setTimeout = (fn, delay) => {
    assert.ok(delay <= 75)
    const timer = Symbol()
    timers.set(timer, fn)
    return timer
  }
  f.win.clearTimeout = timer => timers.delete(timer)
  const setViewport = (height, pageTop) => {
    Object.assign(f.win.visualViewport, { height, pageTop })
    f.fire('visual:resize')
    f.flush()
  }
  return { ...f, timers, setViewport }
}

test('iPhone applies delayed keyboard height and document pan as a pair in either order', () => {
  for (const heightFirst of [true, false]) {
    const f = iosFixture(), seen = []
    const observer = observeVisualViewport(f.win, box => seen.push(box), { documentRelative: true })
    f.win.document.activeElement.matches = () => true
    f.setViewport(heightFirst ? 468 : 844, heightFirst ? 0 : 360)
    assert.equal(seen.length, 1)
    assert.equal(f.timers.size, 1)
    f.setViewport(468, 360)
    assert.deepEqual(seen.at(-1), { height: 468, top: 360, keyboardOpen: true })
    assert.equal(f.timers.size, 0)
    f.win.document.activeElement.matches = () => false
    f.setViewport(heightFirst ? 844 : 468, heightFirst ? 360 : 0)
    assert.equal(seen.length, 2)
    f.setViewport(844, 0)
    assert.deepEqual(seen.at(-1), { height: 844, top: 0, keyboardOpen: false })
    observer.stop()
  }
})

test('an iPhone keyboard that opens without panning applies the last height at the deadline', () => {
  const f = iosFixture(), seen = []
  const observer = observeVisualViewport(f.win, box => seen.push(box), { documentRelative: true })
  f.win.document.activeElement.matches = () => true
  f.setViewport(468, 0)
  f.setViewport(452, 0)
  assert.equal(f.timers.size, 1)
  f.timers.values().next().value()
  assert.deepEqual(seen.at(-1), { height: 452, top: 0, keyboardOpen: true })
  assert.equal(f.timers.size, 0)
  observer.stop()
})

test('iPhone can position the keyboard dock when pageTop lags behind the layout scroll', () => {
  const f = iosFixture(), seen = []
  const observer = observeVisualViewport(f.win, box => seen.push(box), { documentRelative: true })
  f.win.document.activeElement.matches = () => true
  f.win.scrollY = 344
  f.win.visualViewport.offsetTop = 16
  f.setViewport(468, 0)
  assert.deepEqual(seen.at(-1), { height: 468, top: 360, keyboardOpen: true })
  assert.equal(f.timers.size, 0)
  f.setViewport(448, 0)
  assert.deepEqual(seen.at(-1), { height: 448, top: 360, keyboardOpen: true })
  f.setViewport(448, 360)
  assert.equal(seen.length, 3)
  observer.stop()
})
test('resize and visual pan coalesce; cleanup rejects late frames and removes all listeners', () => {
  const f=fixture(),seen=[],observer=observeVisualViewport(f.win,box=>seen.push(box));assert.equal(seen.length,1)
  f.win.document.activeElement.matches=()=>true;f.win.visualViewport.height=360;f.win.visualViewport.offsetTop=130
  f.fire('visual:resize');f.fire('visual:scroll');f.fire('window:focusin');assert.equal(f.frames.size,1);f.flush()
  assert.deepEqual(seen.at(-1),{height:360,top:130,keyboardOpen:true})
  f.win.visualViewport.offsetTop=180;f.fire('visual:scroll');f.flush();assert.equal(seen.at(-1).top,180)
  f.fire('visual:scroll');f.flush();assert.equal(seen.length,3)
  f.fire('visual:resize');const last=f.frames.values().next().value;observer.stop();assert.equal(f.listeners.size,0);assert.equal(f.frames.size,0);last();assert.equal(seen.length,3)
})
test('a document-positioned surface follows pageTop when Safari also moves the layout viewport', () => {
  const f=fixture(),seen=[]
  const observer=observeVisualViewport(f.win,box=>seen.push(box),{documentRelative:true})
  f.win.document.activeElement.matches=()=>true
  f.win.innerHeight=468
  Object.assign(f.win.visualViewport,{height:468,offsetTop:16,pageTop:360})
  f.fire('visual:resize');f.flush()
  assert.deepEqual(seen.at(-1),{height:468,top:360,keyboardOpen:true})
  delete f.win.visualViewport.pageTop
  f.win.scrollY=200
  f.fire('window:scroll');f.flush()
  assert.equal(seen.at(-1).top,216)
  observer.stop()
})
test('orientation refresh resets the baseline and missing VisualViewport keeps a working fallback', () => {
  const f=fixture(),seen=[],o=observeVisualViewport(f.win,x=>seen.push(x));f.win.document.activeElement.matches=()=>true
  f.win.innerWidth=844;f.win.innerHeight=390;f.win.visualViewport.height=390;f.fire('window:orientationchange');f.flush();assert.equal(seen.at(-1).keyboardOpen,false);o.stop()
  const g=fixture(false),values=[],p=observeVisualViewport(g.win,x=>values.push(x));g.win.innerHeight=620;g.fire('window:resize');g.flush();assert.equal(values.at(-1).height,620);p.stop()
})
test('keyboard closing keeps the input presentation until the visible height recovers after blur', () => {
  const f=fixture(),seen=[],observer=observeVisualViewport(f.win,box=>seen.push(box))
  f.win.document.activeElement.matches=()=>true
  f.win.visualViewport.height=360
  f.fire('window:focusin');f.fire('visual:resize');f.flush()
  assert.equal(seen.at(-1).keyboardOpen,true)
  f.win.document.activeElement.matches=()=>false
  f.win.innerHeight=360
  f.fire('window:focusout');f.flush()
  assert.equal(seen.at(-1).keyboardOpen,true,'blur must not reset the pre-keyboard baseline to the shrunken viewport')
  f.win.innerHeight=844
  f.win.visualViewport.height=844
  f.fire('visual:resize');f.flush()
  assert.deepEqual(seen.at(-1),{height:844,top:0,keyboardOpen:false})
  observer.stop()
})
