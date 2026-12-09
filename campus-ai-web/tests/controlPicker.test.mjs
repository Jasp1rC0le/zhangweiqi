import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync,readdirSync} from 'node:fs'
import {parse as parseSFC} from '@vue/compiler-sfc'
import {parse as parseDOM} from '@vue/compiler-dom'
import {controlPopupPosition,pickerViewport,nextEnabledOption,nativeOptions,rawOptionValue,timeMinutes,timeAllowed,scrollOptionIntoView,claimPicker,releasePicker} from '../src/utils/controlPicker.js'
import {controlHarness,fieldMock,flush,domEnvironment,nativeSelect} from './helpers/controlHarness.mjs'

test('floating choices stay inside phones, keyboards and desktop viewport boundaries',()=>{
 for(const width of [320,360,393,600,760,1024])for(const height of [200,420,760])for(const top of [0,35,140])for(const left of [0,width-160]){
  const pos=controlPopupPosition({left,top:100,bottom:146,width:160},{width,height,top},488,352),p=Object.fromEntries(Object.entries(pos).map(([k,v])=>[k,parseFloat(v)]))
  assert.ok(p.left>=12);assert.ok(p.left+p.width<=width-12);assert.ok(p.top>=top+12);assert.ok(p.top+Math.min(488,height-24)<=top+height-12)
 }
 assert.deepEqual(pickerViewport({innerWidth:393,innerHeight:760,visualViewport:{height:350,offsetTop:50,scale:1}}),{width:393,height:350,top:50})
 assert.deepEqual(pickerViewport({innerWidth:393,innerHeight:760,visualViewport:{height:200,offsetTop:50,scale:2}}),{width:393,height:760,top:0})
})
test('metadata preserves grouped disabled choices and typed values',()=>{
 const source=nativeSelect([{value:'',label:'请选择',disabled:true},{value:2,label:'课程二',group:'课表教师'},{value:false,label:'否'},{value:'bad',label:'停用',group:'停用组',groupDisabled:true}],1),options=nativeOptions(source)
 assert.deepEqual(options.map(x=>[x.label,x.group,x.disabled]),[['请选择','',true],['课程二','课表教师',false],['否','',false],['停用','停用组',true]])
 assert.equal(rawOptionValue(source.options[1]),2);assert.equal(rawOptionValue(source.options[2]),false)
 assert.equal(nextEnabledOption(options,1,1),2);assert.equal(nextEnabledOption(options,2,1),1);assert.equal(nextEnabledOption([{disabled:true}],0,1),-1)
})
test('strict times handle inclusive ranges, overnight windows and relative steps',()=>{
 for(const v of ['8:30','24:00','12:60','08:3','08:30:00','-1:00','12:ab',null])assert.equal(timeMinutes(v),null)
 assert.equal(timeMinutes('23:59'),1439)
 for(const v of ['08:30','10:00'])assert.ok(timeAllowed(v,{min:'08:30',max:'10:00',step:300}))
 for(const v of ['08:29','10:01','08:31'])assert.equal(timeAllowed(v,{min:'08:30',max:'10:00',step:300}),false)
 for(const v of ['22:30','00:30','02:00'])assert.ok(timeAllowed(v,{min:'22:00',max:'02:00'}))
 assert.equal(timeAllowed('12:00',{min:'22:00',max:'02:00'}),false);assert.ok(timeAllowed('08:31',{step:'any'}))
})
test('only internal lists scroll and claiming a picker closes the prior owner',()=>{
 const list={offsetTop:10,clientHeight:100,scrollTop:0};scrollOptionIntoView(list,{offsetTop:200,offsetHeight:44});assert.equal(list.scrollTop,134)
 scrollOptionIntoView(list,{offsetTop:20,offsetHeight:44});assert.equal(list.scrollTop,10)
 const calls=[];claimPicker('a',v=>calls.push(['a',v]));claimPicker('b',v=>calls.push(['b',v]));releasePicker('a');claimPicker('c',()=>{});releasePicker('c');assert.deepEqual(calls,[['a',false],['b',false]])
})
test('Vue select emits numeric and boolean models with the native event target immediately',async()=>{
 const restore=domEnvironment(),updates=[],changes=[],h=await controlHarness('SelectField',{modelValue:2,'onUpdate:modelValue':v=>updates.push(v),onChange:e=>changes.push(e.target.value)})
 try{const s=h.state;s.source=nativeSelect([2,false,'all']);s.trigger=fieldMock();s.source.addEventListener('change',s.nativeChange);await flush();s.choose(1);assert.deepEqual(updates,[false]);assert.deepEqual(changes,['false']);assert.equal(s.draft,false);s.choose(2);assert.equal(updates.at(-1),'all');h.exposed.focus({preventScroll:true});assert.equal(s.trigger.focuses,3)}finally{await h.close();restore()}
})
test('direct model bindings retain the current option before any interaction', async () => {
 const variants = [
  [{ 'model-value': 'STATS', value: 'SOURCE' }, 'STATS'],
  [{ modelValue: 'STATS', value: 'SOURCE' }, 'STATS'],
  [{ value: 'SOURCE' }, 'SOURCE'],
  [{ 'model-value': undefined, value: 'SOURCE' }, undefined],
 ]
 for (const [bindings, initial] of variants) {
  const restore = domEnvironment()
  const harness = await controlHarness('SelectField', bindings)
  try {
   assert.equal(harness.state.draft, initial)
   if (Object.hasOwn(bindings, 'model-value')) {
    harness.props.modelValue = 'RECORDS'
    await flush()
    assert.equal(harness.state.draft, 'RECORDS')
   }
  } finally {
   await harness.close()
   restore()
  }
 }
})
test('select updates labels, respects disabled groups and closes when disabled',async()=>{
 const restore=domEnvironment(),updates=[],h=await controlHarness('SelectField',{modelValue:'a','onUpdate:modelValue':v=>updates.push(v)})
 try{const s=h.state;s.source=nativeSelect([{value:'a',label:'旧名称'},{value:'b',label:'禁用',disabled:true},{value:'c',label:'组禁用',group:'组',groupDisabled:true},{value:'d',label:'可选'}]);s.root={contains:()=>false};s.trigger=fieldMock();s.source.addEventListener('change',s.nativeChange);await flush();s.readLabel();assert.equal(s.label,'旧名称');s.source.options[0].label='新名称';s.readLabel();assert.equal(s.label,'新名称');s.choose(1);s.choose(2);assert.deepEqual(updates,[]);await s.show();assert.equal(s.open,true);s.search='可选';await flush();assert.equal(s.active,3);h.props.disabled=true;await flush();assert.equal(s.open,false);s.choose(3);assert.deepEqual(updates,[]);h.props.disabled=false;await flush();s.invalid({preventDefault(){}});assert.equal(s.error,true)}finally{await h.close();restore()}
})
test('manual time keeps incomplete drafts and rejects out-of-range or disabled updates',async()=>{
 const restore=domEnvironment(),updates=[];let h;h=await controlHarness('TimeField',{modelValue:'08:30',min:'08:30',max:'23:59','onUpdate:modelValue':v=>{updates.push(v);h.props.modelValue=v}})
 try{const s=h.state;s.input=fieldMock();s.trigger=fieldMock();s.root=fieldMock();s.type({target:{value:'09:'}});await flush();assert.equal(s.draft,'09:');assert.equal(updates.at(-1),'');assert.ok(s.input.validation);s.type({target:{value:'18:20'}});await flush();assert.equal(updates.at(-1),'18:20');assert.equal(s.input.validation,'');s.choose('08:29');assert.equal(updates.at(-1),'18:20');s.choose('19:55');await flush();assert.equal(updates.at(-1),'19:55');h.props.disabled=true;await flush();s.choose('20:00');assert.equal(updates.at(-1),'19:55');h.props.disabled=false;h.props.modelValue='';await flush();assert.equal(s.draft,'')}finally{await h.close();restore()}
})
test('calendar year/month stay inline and choosing restores button without reopening keyboard',async()=>{
 const restore=domEnvironment(),updates=[],h=await controlHarness('DateField',{modelValue:'2026-11-02',min:'2026-10-01',max:'2027-02-28','onUpdate:modelValue':v=>updates.push(v)})
 try{const s=h.state;s.input=fieldMock();s.trigger=fieldMock();s.root=fieldMock();await s.show();await s.chooseMode('years');const selectors=[],target=fieldMock();s.popup={getBoundingClientRect:()=>({height:400}),querySelector:selector=>{selectors.push(selector);return target}};s.keyboard({key:'ArrowRight',target:{dataset:{year:'2026'}},preventDefault(){}});assert.ok(selectors.at(-1).includes('2027'));assert.equal(s.year,2026);s.selectYear(2027);assert.equal(s.mode,'months');assert.equal(s.month,1);await flush();assert.ok(selectors.some(v=>v.includes('data-month="1"')));assert.equal(s.monthAllowed(2027,3),false);s.selectMonth(2);await flush();s.choose('2027-02-28');assert.equal(updates.at(-1),'2027-02-28');assert.equal(s.trigger.focuses,1);assert.equal(s.input.focuses,0);s.choose('2027-03-01');assert.equal(updates.length,1)}finally{await h.close();restore()}
})
test('date time retains the other half, applies boundary limits and accepts a parent reset',async()=>{
 const restore=domEnvironment(),updates=[];let h;h=await controlHarness('DateTimeField',{modelValue:'2026-11-02T18:20',min:'2026-11-02T08:30',max:'2026-11-03T21:35','onUpdate:modelValue':v=>{updates.push(v);h.props.modelValue=v}})
 try{const s=h.state;assert.equal(s.timeMin,'08:30');assert.equal(s.dateRequired,true);assert.equal(s.timeRequired,true);s.update('time','');await flush();assert.equal(s.date,'2026-11-02');assert.equal(s.dateRequired,false);assert.equal(s.timeRequired,true);assert.equal(updates.at(-1),'');s.update('time','19:10');await flush();assert.equal(updates.at(-1),'2026-11-02T19:10');s.update('date','2026-11-03');await flush();assert.equal(s.timeMax,'21:35');assert.equal(s.timeMin,'');h.props.modelValue='';await flush();assert.equal(s.date,'');assert.equal(s.time,'');assert.equal(s.dateRequired,false);assert.equal(s.timeRequired,false);h.props.required=true;await flush();assert.equal(s.dateRequired,true);assert.equal(s.timeRequired,true)}finally{await h.close();restore()}
})
test('application choices use shared fields, leaving only the inaccessible native select backing',()=>{
 const native=[];function visit(dir){for(const e of readdirSync(dir,{withFileTypes:true})){const file=new URL(e.name+(e.isDirectory()?'/':''),dir);if(e.isDirectory()){visit(file);continue}if(!e.name.endsWith('.vue'))continue;const {descriptor}=parseSFC(readFileSync(file,'utf8'));if(!descriptor.template)continue;function walk(n){if(n.type===1&&(n.tag==='select'||n.tag==='input'&&n.props.some(p=>p.type===6&&p.name==='type'&&['date','time','datetime-local'].includes(p.value?.content))))native.push([file.pathname,n.tag]);for(const c of n.children||[])walk(c)}walk(parseDOM(descriptor.template.content))}}visit(new URL('../src/',import.meta.url));assert.equal(native.length,1);assert.ok(native[0][0].endsWith('/SelectField.vue'));const css=readFileSync(new URL('../src/styles/cinema-controls.css',import.meta.url),'utf8');for(const text of ['prefers-reduced-motion','forced-colors','backdrop-filter','font-size:16px'])assert.ok(css.includes(text))
})
