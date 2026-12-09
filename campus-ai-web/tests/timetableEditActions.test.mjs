import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile, writeFile, mkdir, rm } from 'node:fs/promises'
import { setImmediate } from 'node:timers/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'
import { parse, compileScript, compileTemplate } from '@vue/compiler-sfc'
import { createRenderer, nextTick } from 'vue'
const root=fileURLToPath(new URL('../',import.meta.url))
async function harness(){
 const dir=path.join(root,'.local/component-unit',crypto.randomUUID());await mkdir(dir,{recursive:true})
 await writeFile(path.join(dir,'bindings.mjs'),`import { reactive, ref } from 'vue'
export const calls = [], userSessionGeneration = ref(0)
export const personal = reactive({ principal: '101:1', schedule: { revision: 1 }, loaded: true, error: '', load: async () => {} })
export const route = reactive({ name: 'timetable', path: '/timetable', fullPath: '/timetable', query: {}, hash: '' })
function resolve(location) {
  const search = new URLSearchParams(location.query).toString()
  return { fullPath: location.path + (search ? '?' + search : '') + (location.hash || '') }
}
export const useCourseScheduleStore = () => personal, useTimetableStore = () => ({ load: async () => {} })
export const useClassReminderStore = () => ({ state: { minutes: 30 } }), useRoute = () => route
export const useRouter = () => ({ resolve, replace: async location => {
  calls.push(location)
  Object.assign(route, location, resolve(location))
}, push: async () => {} })
export const ElDropdown = {}, ElDropdownMenu = {}, ElDropdownItem = {}, MoreFilled = {}, ElMessage = { success() {} }
`)
 const source=await readFile(path.join(root,'src/views/TimetableView.vue'),'utf8'),descriptor=parse(source).descriptor
 assert.deepEqual(compileTemplate({source:descriptor.template.content,id:'edit-actions',filename:'TimetableView.vue'}).errors,[])
 let code=compileScript(descriptor,{id:'edit-actions'}).content
 code=code.replace(/^import (\w+) from ['"][^'"]+\.vue['"]\s*$/gm,'const $1={}')
  .replace(/from ['"](?:@\/stores\/(?:timetable|courseSchedule|classReminders)|@\/api\/http|vue-router|element-plus|@element-plus\/icons-vue)['"]/g,"from './bindings.mjs'")
  .replace(/from ['"]@\/utils\/([^'"]+)['"]/g,(_,name)=>`from '${pathToFileURL(path.join(root,'src/utils',name+'.js'))}'`)
 await writeFile(path.join(dir,'component.mjs'),code);const bindings=await import(pathToFileURL(path.join(dir,'bindings.mjs'))),component=(await import(pathToFileURL(path.join(dir,'component.mjs')))).default;component.render=()=>null
 const app=createRenderer({createElement:()=>({}),createText:()=>({}),createComment:()=>({}),insert(){},remove(){},setText(){},setElementText(){},patchProp(){},parentNode:()=>null,nextSibling:()=>null}).createApp(component);app.mount({});await nextTick()
 return{state:app._instance.setupState,bindings,async close(){app.unmount();await rm(dir,{recursive:true,force:true})}}
}
test('academic refresh opens the credential form directly and preserves the visible date on success',async()=>{
 const h=await harness(),modes=[]
 try{h.state.importPanel={importing:true,dirty:false,unavailable:false,openImport:async mode=>modes.push(mode)};h.state.calendarPanel={getSelectedDate:()=> '2026-12-29'};await h.state.synchronizeAcademic();assert.deepEqual(modes,['academic']);await h.state.importedImage({owner:'101:1',academic:true,date:'2026-12-21',revision:1,profile:{},attendance:null});assert.equal(h.bindings.calls.at(-1).query.queryDate,'2026-12-29');assert.equal(h.state.refreshIntent,null)}finally{await h.close()}
})
test('ordinary imports retain first-course navigation and do not inherit a previous refresh intent',async()=>{
 const h=await harness()
 try{h.state.importPanel={importing:true,dirty:false,unavailable:false,openImport:async()=>{}};h.state.refreshIntent={owner:'101:1',date:'2026-12-29'};await h.state.openImport();await h.state.importedImage({owner:'101:1',academic:true,date:'2026-12-21',revision:1,profile:{},attendance:null});assert.equal(h.bindings.calls.at(-1).query.queryDate,'2026-12-21')}finally{await h.close()}
})
test('an academic sync on the same date and revision refreshes attendance access',async()=>{
 const h=await harness();let reloads=0
 try{
  const date='2026-12-29'
  h.bindings.route.fullPath='/timetable?queryView=STUDENT&queryDate='+date
  h.state.calendarPanel={reloadScopes:()=>{reloads++}}
  await h.state.importedImage({owner:'101:1',academic:true,date,revision:1,attendance:{state:'LINKED'}})
  assert.equal(reloads,1)
  assert.equal(h.state.academicSynced,true)
 }finally{await h.close()}
})
test('the first import action waits for a confirmed empty student schedule', async () => {
  const h = await harness()
  try {
    h.state.scope = 'STUDENT'
    assert.equal(h.state.firstImport, false)
    Object.assign(h.bindings.personal, { schedule: null, loaded: false })
    assert.equal(h.state.firstImport, false)
    h.bindings.personal.loaded = true
    assert.equal(h.state.firstImport, true)
    h.bindings.personal.error = '暂时无法读取'
    assert.equal(h.state.firstImport, false)
    h.bindings.personal.error = ''
    for (const role of ['TEACHER', 'COUNSELOR', 'SECRETARY']) {
      h.state.scope = role
      assert.equal(h.state.firstImport, false)
    }
  } finally {
    await h.close()
  }
})
test('clicked course metadata reaches the scoped editor without choosing a different course',async()=>{
 const h=await harness();let options
 try{h.state.importPanel={dirty:false,unavailable:false,openOperations:async value=>{options=value}};const entry={date:'2026-12-29',name:'合成课',sources:['PERSONAL']};await h.state.openOperations(entry);assert.deepEqual(options,{entry});assert.equal(h.state.operationsOpen,true)}finally{await h.close()}
})
test('returning honors child draft protection and cannot leave stale import state hidden',async()=>{
 const h=await harness();let close=false
 try{h.state.importPanel={dirty:false,unavailable:false,closeSurface:async()=>close};h.state.importAction=true;h.state.importOpen=true;await h.state.returnToTimetable();assert.equal(h.state.importOpen,true);close=true;await h.state.returnToTimetable();assert.equal(h.state.importOpen,false);assert.equal(h.state.importAction,false)}finally{await h.close()}
})
test('editing shortcuts open once and returning keeps the chosen single day', async () => {
  const h = await harness()
  const selected = { display: 'day', date: '2026-12-29', queryView: 'STUDENT', queryDate: '2026-12-28' }
  const opened = []
  try {
    h.state.importPanel = {
      importing: true,
      closeSurface: async () => true,
      openImport: async mode => opened.push(mode),
      openOperations: async () => opened.push('operations'),
    }
    for (const tool of ['personal-manage', 'personal-operations', 'academic-connect']) {
      h.bindings.route.query = { ...selected, tool }
      await setImmediate()
      assert.equal(h.state.editingSurface, true)
      assert.deepEqual(h.bindings.route.query, selected)
      await h.state.returnToTimetable()
      assert.equal(h.state.editingSurface, false)
    }
    assert.deepEqual(opened, ['operations', 'operations', 'academic'])
    assert.equal(h.bindings.calls.length, 3)
  } finally {
    await h.close()
  }
})
test('account changes clear pending refresh navigation and reject a late prior-account result',async()=>{
 const h=await harness()
 try{h.state.refreshIntent={owner:'101:1',date:'2026-12-29'};h.bindings.personal.principal='202:1';await nextTick();await h.state.importedImage({owner:'101:1',academic:true,date:'2026-12-21'});assert.equal(h.state.refreshIntent,null);assert.equal(h.bindings.calls.length,0)}finally{await h.close()}
})
