import {readFile,mkdir,writeFile,rm} from 'node:fs/promises'
import {fileURLToPath,pathToFileURL} from 'node:url'
import path from 'node:path'
import {parse,compileScript} from '@vue/compiler-sfc'
import {createRenderer,nextTick} from 'vue'
const root=fileURLToPath(new URL('../../',import.meta.url))
export async function harness(file,handler,props={}){
 const dir=path.join(root,'.local','component-unit',crypto.randomUUID());await mkdir(dir,{recursive:true})
 await writeFile(path.join(dir,'harness.mjs'),`import {reactive,ref} from 'vue';export const auth=reactive({user:{id:901,schoolId:1,role:'ADMIN',username:'qa_admin'}});export const useRoute=()=>({query:{}});export const userSessionGeneration=ref(0),useAuthStore=()=>auth,calls=[];let handler;export const handle=fn=>handler=fn;export const http={get:(url,config={})=>{calls.push({url,method:'GET',...config});return Promise.resolve().then(()=>handler(url,'GET',null,config))},post:(url,body,config={})=>{calls.push({url,method:'POST',body,...config});return Promise.resolve().then(()=>handler(url,'POST',body,config))}};`)
 let code=compileScript(parse(await readFile(path.join(root,file),'utf8')).descriptor,{id:'qa-state'}).content
 code=code.replace(/import\s+['"][^'"]+\.css['"];?/g,'')
 code=code.replace(/import RollingNumber from ['"][^'"]+['"]/g,'const RollingNumber={render:()=>null}')
 code=code.replace(/import AttendanceStatisticsAsk from ['"][^'"]+['"]/g,'const AttendanceStatisticsAsk={render:()=>null}')
 code=code.replace(/import StudentCourseAbsenceDetails from ['"][^'"]+['"]/g,'const StudentCourseAbsenceDetails={render:()=>null}')
 code=code.replace(/import StudentAbsenceReminder from ['"][^'"]+['"]/g,'const StudentAbsenceReminder={render:()=>null}').replace(/import AdminConsoleBar from ['"][^'"]+['"]/g,'const AdminConsoleBar={render:()=>null}')
 code=code.replace(/import \{\s*readTeachingRegisterOptions,\s*readTeachingRegisterPage,\s*readTeachingRegisterWarnings\s*\} from ['"]@\/api\/teaching['"]/g,`
 const readTeachingRegisterOptions=(view,signal)=>http.get('/api/teaching/register/options',{params:{view},signal});
 const readTeachingRegisterWarnings=(semester,signal)=>http.get('/api/teaching/register/absence-warnings',{params:{semester},signal});
 const readTeachingRegisterPage=(body,signal)=>http.post('/api/teaching/register/page',body,{signal});
 `)
 code=code.replace(/import DateField from ['"][^'"]+['"]/g,'const DateField={render:()=>null}').replace(/import http from ['"]@\/api\/http['"]/g,"import {http} from './harness.mjs'").replace(/import \{useRoute\} from 'vue-router'/,"import {useRoute} from './harness.mjs'").replace(/import http,\s*\{[^}]*\}\s*from ['"]@\/api\/http['"]/g,"import {http,userSessionGeneration} from './harness.mjs'").replace(/import \{\s*useAuthStore\s*\} from ['"]@\/stores\/auth['"]/g,"import {useAuthStore} from './harness.mjs'").replace(/import TeachingSourceCatalogPanel from ['"][^'"]+['"]/g,'const TeachingSourceCatalogPanel={render:()=>null}').replace(/import TeachingAnalyticsPanel from ['"][^'"]+['"]/g,'const TeachingAnalyticsPanel={render:()=>null}').replace(/import TeachingIntakePanel from ['"][^'"]+['"]/g,'const TeachingIntakePanel={render:()=>null}').replace(/import TeachingSelectionPanel from ['"][^'"]+['"]/g,'const TeachingSelectionPanel={render:()=>null}').replace(/import TeachingActivationPanel from ['"][^'"]+['"]/g,'const TeachingActivationPanel={render:()=>null}').replace(/import \{\s*useUnsavedChanges\s*\} from ['"]@\/utils\/useUnsavedChanges['"]/g,'const useUnsavedChanges=()=>{}').replace(/from ['"]@\/utils\/([^'"]+)['"]/g,(_,name)=>`from '${pathToFileURL(path.join(root,'src/utils',name+'.js'))}'`)
 await writeFile(path.join(dir,'component.mjs'),code)
 const helper=await import(pathToFileURL(path.join(dir,'harness.mjs')));helper.handle(handler)
 const component=(await import(pathToFileURL(path.join(dir,'component.mjs')))).default;component.render=()=>null
 const app=createRenderer({createElement:()=>({}),createText:()=>({}),createComment:()=>({}),insert(){},remove(){},setText(){},setElementText(){},patchProp(){},parentNode:()=>null,nextSibling:()=>null}).createApp(component,props);app.mount({})
 return {state:app._instance.setupState,props:app._instance.props,helper,close:async()=>{app.unmount();await rm(dir,{recursive:true,force:true})}}
}
export async function settle(){for(let n=0;n<12;n++){await Promise.resolve();await nextTick()}}
