import test from 'node:test'
import assert from 'node:assert/strict'
import {createVoiceInput} from '../src/utils/voiceInput.js'
import {createVoiceCaptureSession,createPcmCapture} from '../src/utils/voicePcm.js'
const tick=()=>new Promise(r=>setTimeout(r,0))
function audioWorld({silent=false,hungModule=false,pendingPermission=false}={}) {
 const contexts=[],tracks=[];let grant
 class Context {
  constructor(){this.state='running';this.sampleRate=16000;this.destination={};this.processors=[];contexts.push(this);if(hungModule)this.audioWorklet={addModule:()=>new Promise(()=>{})}}
  resume(){return new Promise(()=>{})} // Safari can leave this pending even though capture is working.
  async close(){this.state='closed'}
  createMediaStreamSource(){return {connect(){},disconnect(){}}}
  createGain(){return {gain:{value:1},connect(){},disconnect(){}}}
  createScriptProcessor(){const node={connect(){if(!silent)queueMicrotask(()=>node.onaudioprocess?.({inputBuffer:{getChannelData:()=>Float32Array.from({length:8000},(_,i)=>.2*Math.sin(i))}}))},disconnect(){}};this.processors.push(node);return node}
  addEventListener(){} removeEventListener(){}
 }
 const stream=()=>{const t={stopped:false,stop(){this.stopped=true}};tracks.push(t);return {getTracks:()=>[t]}}
 const mediaDevices={getUserMedia:()=>pendingPermission?new Promise(r=>{grant=()=>r(stream())}):Promise.resolve(stream())}
 const options={AudioContext:Context,WorkletNode:class{},mediaDevices,moduleMs:5,startupMs:20}
 return {options,contexts,tracks,grant:()=>grant()}
}
test('three successful recordings reuse audio engine, never wait on stale resume, release each microphone and submit once',async()=>{
 const world=audioWorld(),session=createVoiceCaptureSession(world.options),sent=[];let state={}
 const input=createVoiceInput({owner:()=> 'same-chat',capture:opts=>session.capture(opts),update:s=>Object.assign(state,s),transcribe:async blob=>{assert.equal(blob.type,'audio/wav');return `语音${sent.length+1}`},submit:t=>sent.push(t)})
 for(let i=0;i<3;i++){assert.equal(input.start(),true);await tick();assert.equal(state.phase,'listening');await input.finish();assert.equal(state.phase,'idle');assert.ok(world.tracks.every(t=>t.stopped))}
 assert.deepEqual(sent,['语音1','语音2','语音3']);assert.equal(world.contexts.length,1);session.close();assert.equal(world.contexts[0].state,'closed');input.dispose()
})
test('worklet loading stall uses fallback and then yields real PCM readiness',async()=>{
 const w=audioWorld({hungModule:true}),capture=createPcmCapture(w.options);await capture.ready;assert.ok((await capture.finish()).size>44);assert.ok(w.tracks.every(t=>t.stopped))
})
test('permission success with no packets cannot remain stuck in starting',async()=>{
 const w=audioWorld({silent:true}),capture=createPcmCapture(w.options);await assert.rejects(capture.ready,/未能开始录音/);assert.ok(w.tracks.every(t=>t.stopped))
})
test('cancelled permission request never connects late microphone or interferes with next session',async()=>{
 const w=audioWorld({pendingPermission:true}),capture=createPcmCapture(w.options);const rejected=assert.rejects(capture.ready,{name:'AbortError'});capture.cancel();w.grant();await rejected;await tick();assert.ok(w.tracks.every(t=>t.stopped));assert.equal(w.contexts[0].processors.length,0)
})
test('a cancelled old capture cannot close the reused context of a new recording',async()=>{
 const w=audioWorld(),session=createVoiceCaptureSession(w.options);const a=session.capture({});await a.ready;a.cancel();const b=session.capture({});a.cancel();await b.ready;await b.finish();assert.equal(w.contexts[0].state,'running');session.close()
})
