import {readFile,mkdir,writeFile,rm} from 'node:fs/promises'
import {fileURLToPath,pathToFileURL} from 'node:url'
import path from 'node:path'
import {parse,compileScript} from '@vue/compiler-sfc'
import {createRenderer,nextTick,markRaw} from 'vue'
const root=fileURLToPath(new URL('../../',import.meta.url))
export async function controlHarness(name,props={},handler){
 const dir=path.join(root,'.local','component-unit',crypto.randomUUID());await mkdir(dir,{recursive:true})
 await writeFile(path.join(dir,'mock.mjs'),`import {reactive,ref} from 'vue';export const userSessionGeneration=ref(0),store=reactive({loaded:true,error:'',load:async()=>{}});export const useCourseScheduleStore=()=>store;let handler;export const handle=fn=>handler=fn;export const http={post:(...args)=>Promise.resolve().then(()=>handler(...args)),get:(...args)=>Promise.resolve().then(()=>handler(...args))};`)
 const helper=await import(pathToFileURL(path.join(dir,'mock.mjs')));helper.handle(handler)
 const source=await readFile(path.join(root,'src/components',name+'.vue'),'utf8')
 let code=compileScript(parse(source).descriptor,{id:'control-test'}).content
 code=code.replace(/import http, \{ userSessionGeneration \} from '@\/api\/http'/,"import {http,userSessionGeneration} from './mock.mjs'").replace(/import \{ useCourseScheduleStore \} from '@\/stores\/courseSchedule'/,"import {useCourseScheduleStore} from './mock.mjs'")
 code=code.replace(/import \{ readTeachingAccess \} from '@\/api\/teaching'/,"const readTeachingAccess=signal=>http.get('/api/teaching/access',{signal})")
 code=code.replace(/import (\w+) from ['"][^'"]+\.vue['"]/g,(_,name)=>`const ${name}={render:()=>null}`).replace(/from ['"]@\/utils\/([^'"]+)['"]/g,(_,name)=>`from '${pathToFileURL(path.join(root,'src/utils',name+'.js'))}'`)
 await writeFile(path.join(dir,'component.mjs'),code)
 const component=(await import(pathToFileURL(path.join(dir,'component.mjs')))).default;component.render=()=>null
 const app=createRenderer({createElement:()=>({}),createText:()=>({}),createComment:()=>({}),insert(){},remove(){},setText(){},setElementText(){},patchProp(){},parentNode:()=>null,nextSibling:()=>null}).createApp(component,props);app.mount({})
 return {helper,state:app._instance.setupState,props:app._instance.props,exposed:app._instance.exposed,close:async()=>{app.unmount();await rm(dir,{recursive:true,force:true})}}
}
export async function flush(){for(let n=0;n<5;n++){await Promise.resolve();await nextTick()}}
export function fieldMock(){return markRaw({isConnected:true,matches:()=>false,closest:()=>null,focuses:0,focus(){this.focuses++},blur(){},setCustomValidity(value){this.validation=value},getBoundingClientRect:()=>({left:20,top:100,bottom:146,width:240,height:46})})}
export function domEnvironment(){
 const names=['document','window','requestAnimationFrame','cancelAnimationFrame'],saved=Object.fromEntries(names.map(k=>[k,Object.getOwnPropertyDescriptor(globalThis,k)]))
 const document=new EventTarget(),window=new EventTarget();document.getElementById=()=>null;Object.assign(window,{innerWidth:393,innerHeight:760,visualViewport:Object.assign(new EventTarget(),{height:420,offsetTop:30,scale:1})})
 Object.assign(globalThis,{document,window,requestAnimationFrame:fn=>setTimeout(fn,0),cancelAnimationFrame:clearTimeout})
 return ()=>{for(const name of names){if(saved[name])Object.defineProperty(globalThis,name,saved[name]);else delete globalThis[name]}}
}
export function nativeSelect(values,selected=0){
 class Source extends EventTarget {
  isConnected=true;labels=[];_index=selected
  constructor(){super();this.options=values.map((value,index)=>({label:typeof value==='object'?value.label:String(value),value:String(typeof value==='object'?value.value:value),_value:typeof value==='object'?value.value:value,selected:index===selected,disabled:typeof value==='object'&&Boolean(value.disabled),parentElement:typeof value==='object'&&value.group?{tagName:'OPTGROUP',label:value.group,disabled:value.groupDisabled}:null}))}
  matches(){return false}closest(){return null}
  get selectedIndex(){return this._index}set selectedIndex(value){this._index=value;this.options.forEach((o,i)=>{o.selected=i===value})}
  get selectedOptions(){return this.options.filter(o=>o.selected)}get value(){return this.options[this._index]?.value??''}
 }
 return markRaw(new Source())
}
