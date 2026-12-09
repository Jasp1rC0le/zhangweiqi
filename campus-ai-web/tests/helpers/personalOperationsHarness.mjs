import { readFile, mkdir, writeFile, rm } from 'node:fs/promises'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'
import { parse, compileScript } from '@vue/compiler-sfc'
import { createRenderer } from 'vue'
const root = fileURLToPath(new URL('../../', import.meta.url))
export async function personalOperationsHarness(props, handler) {
  const directory = path.join(root, '.local/component-unit', crypto.randomUUID())
  await mkdir(directory, { recursive: true })
  await writeFile(path.join(directory, 'bindings.mjs'), `
    import {ref} from 'vue'
    export const userSessionGeneration=ref(0),confirming=ref(false),calls=[]
    let handler;export const handle=value=>handler=value
    const send=(kind,...args)=>{calls.push({kind,args});return handler(kind,...args)}
    export const readPersonalTerms=signal=>send('terms',signal),readPersonalHistory=(page,signal)=>send('history',page,signal),readPersonalRevision=(id,signal)=>send('revision',id,signal)
    export const savePersonalEdits=(id,payload,signal)=>send('save',id,payload,signal),readPersonalEditReceipt=(id,signal)=>send('receipt',id,signal)
    export const useUnsavedChanges=()=>{},useScopedConfirmation=()=>({confirming,confirm:async()=>true})
    export const captureAuditFocusIntent=()=>({current:()=>true,dispose(){}})
  `)
  const bindings = await import(pathToFileURL(path.join(directory, 'bindings.mjs')))
  bindings.handle(handler)
  let code = compileScript(parse(await readFile(path.join(root, 'src/components/PersonalScheduleOperations.vue'), 'utf8')).descriptor, { id: 'personal-quick-test' }).content
  code = code.replace(/^import (\w+) from ['"][^'"]+\.vue['"]\s*$/gm, 'const $1={}')
    .replace(/from ['"]@\/(?:api\/(?:personalScheduleEditing|http)|utils\/(?:useUnsavedChanges|useScopedConfirmation|teachingAdministrativeAudit))['"]/g, "from './bindings.mjs'")
    .replace(/from ['"]@\/utils\/([^'"]+)['"]/g, (_, name) => `from '${pathToFileURL(path.join(root, 'src/utils', name+'.js'))}'`)
  await writeFile(path.join(directory, 'component.mjs'), code)
  const component = (await import(pathToFileURL(path.join(directory, 'component.mjs')))).default
  component.render = () => null
  const app = createRenderer({ createElement:()=>({}),createText:()=>({}),createComment:()=>({}),insert(){},remove(){},setText(){},setElementText(){},patchProp(){},parentNode:()=>null,nextSibling:()=>null }).createApp(component, props)
  app.mount({})
  return { state:app._instance.setupState,props:app._instance.props,bindings,async close(){app.unmount();await rm(directory,{recursive:true,force:true})} }
}
