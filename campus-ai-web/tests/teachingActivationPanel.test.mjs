import test from 'node:test'
import assert from 'node:assert/strict'
import {harness,settle} from './helpers/teachingComponentHarness.mjs'
test('the actual activation component clears administrator data and never reads with an ordinary identity',async()=>{
 const previousWindow=globalThis.window,previousDocument=globalThis.document
 globalThis.window={location:{origin:'https://synthetic.invalid'},setInterval:()=>42,clearInterval(){}}
 globalThis.document={addEventListener(){},removeEventListener(){},hidden:false}
 let app
 try{app=await harness('src/components/TeachingActivationPanel.vue',async()=>({data:{enabled:true,items:[],page:0,total:0,totalPages:0}}),{owner:'admin:901'});await settle();assert.equal(app.state.state.queue.enabled,true);assert.equal(app.helper.calls.length,1);app.helper.auth.user={id:902,schoolId:1,role:'STUDENT'};await settle();assert.equal(app.state.state.queue,null);assert.equal(app.state.state.link,null);assert.equal(app.helper.calls.length,1)}finally{if(app)await app.close();globalThis.window=previousWindow;globalThis.document=previousDocument}
})
