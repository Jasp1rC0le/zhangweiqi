import test from 'node:test'
import { setImmediate } from 'node:timers'
import assert from 'node:assert/strict'
import { createVoiceInput } from '../src/utils/voiceInput.js'
import { encodeVoiceWav, microphoneCapability, voiceError, decodeVoiceFile } from '../src/utils/voicePcm.js'
const tick = () => new Promise(resolve => setImmediate(resolve))
function pending() { let resolve, reject; const promise = new Promise((a,b) => {resolve=a;reject=b}); return {promise,resolve,reject} }
function setup() {
  let owner='1:1:chat', state={}, cancelled=0, uploads=0, options
  const ready=pending(), response=pending(), sent=[], timers=[]
  const input=createVoiceInput({ owner:()=>owner, update:value=>Object.assign(state,value), submit:(text,scope)=>sent.push({text,scope}),
    timer:fn=>{timers.push(fn);return timers.length}, clear:()=>{},
    capture:args=>{options=args;return {ready:ready.promise,finish:async()=>new Blob(['audio']),cancel:()=>cancelled++}},
    transcribe:async(audio,signal)=>{uploads++;assert.equal(audio.size,5);assert.equal(signal.aborted,false);return response.promise},
  })
  return {input,ready,response,sent,timers,state,owner:v=>{owner=v},options:()=>options,cancelled:()=>cancelled,uploads:()=>uploads}
}
test('tap capture can finish once and sends only the service transcript',async()=>{
 const f=setup();assert.equal(f.input.start(),true);assert.equal(f.state.phase,'starting');assert.equal(f.input.start(),false)
 f.ready.resolve();await tick();assert.equal(f.state.phase,'listening')
 const a=f.input.finish(),b=f.input.finish();await tick();assert.equal(f.uploads(),1);f.response.resolve('明天下午三点半的课');await Promise.all([a,b]);assert.deepEqual(f.sent,[{text:'明天下午三点半的课',scope:'1:1:chat'}]);assert.equal(f.state.phase,'idle')
})
test('permission prompt does not consume the first recording gesture',async()=>{
 const f=setup();f.input.start();await f.input.finish();assert.equal(f.uploads(),0);f.ready.resolve();await tick();assert.equal(f.state.phase,'listening');f.input.cancel()
})
test('cancel before permission stops a late granted microphone and never uploads',async()=>{
 const f=setup();f.input.start();f.input.cancel();f.ready.resolve();await tick();assert.equal(f.uploads(),0);assert.equal(f.sent.length,0);assert.ok(f.cancelled()>=1)
})
test('cancel during transcription drops late server result',async()=>{
 const f=setup();f.input.start();f.ready.resolve();await tick();const finishing=f.input.finish();await tick();f.input.cancel();f.response.resolve('不可发送');await finishing;assert.equal(f.sent.length,0);assert.equal(f.state.phase,'idle')
})
test('conversation or account changes cannot receive the old recording',async()=>{
 const f=setup();f.input.start();f.ready.resolve();await tick();const finishing=f.input.finish();await tick();f.owner('2:1:other');f.input.cancel();f.response.resolve('不可串号');await finishing;assert.equal(f.sent.length,0)
})
test('service failures are visible and allow a new recording',async()=>{
 const f=setup();f.input.start();f.ready.resolve();await tick();const finishing=f.input.finish();await tick();f.response.reject({response:{data:{message:'语音服务繁忙，请稍后重试'}}});await finishing;assert.equal(f.state.phase,'error');assert.match(f.state.message,/繁忙/);assert.equal(f.sent.length,0);assert.equal(f.input.start(),true);f.input.cancel()
})
test('permission denial and waiting timeout release recording and never send',async()=>{
 const f=setup();f.input.start();f.ready.reject({name:'NotAllowedError'});await tick();assert.match(f.state.message,/授权/);assert.equal(f.sent.length,0)
 const g=setup();g.input.start();g.timers[0]();g.ready.resolve();await tick();assert.match(g.state.message,/超时/);assert.equal(g.uploads(),0)
})
test('30-second limit stops and transcribes exactly once',async()=>{
 const f=setup();f.input.start();f.ready.resolve();await tick();f.options().limit();f.options().limit();await tick();assert.equal(f.uploads(),1);f.response.resolve('时间到了');await tick();assert.equal(f.sent.length,1)
})
test('unmount ignores readiness, error and upload callbacks',async()=>{
 const f=setup();f.input.start();f.input.dispose();f.ready.reject(new Error('late'));await tick();assert.equal(f.state.phase,'idle');assert.equal(f.sent.length,0);assert.equal(f.input.start(),false)
})
for (const rate of [16000,44100,48000]) test(`PCM ${rate}Hz is canonical 16kHz mono with preserved amplitude`,async()=>{
 const samples=Float32Array.from({length:rate},(_,i)=>.3*Math.sin(2*Math.PI*440*i/rate))
 const wav=await encodeVoiceWav([samples.subarray(0,4000),samples.subarray(4000)],rate).arrayBuffer();const v=new DataView(wav)
 assert.equal(wav.byteLength,32044);assert.equal(v.getUint32(24,true),16000);assert.equal(v.getUint16(22,true),1);assert.equal(v.getUint32(40,true),32000)
 let power=0;for(let i=44;i<wav.byteLength;i+=2)power+=(v.getInt16(i,true)/32768)**2;assert.ok(Math.sqrt(power/16000)>.2)
})
test('silent, extremely short, and invalid sample rates do not produce uploads',()=>{
 assert.throws(()=>encodeVoiceWav([new Float32Array(16000)],16000),/没有听到/)
 assert.throws(()=>encodeVoiceWav([new Float32Array(1000)],16000),/太短/)
 assert.throws(()=>encodeVoiceWav([],NaN),/采样率/)
})
test('browser recording does not require SpeechRecognition',()=>{
 const options={secureContext:true,mediaDevices:{getUserMedia(){}},AudioContext:class{}}
 assert.equal(microphoneCapability(options).available,true);assert.equal(microphoneCapability({...options,secureContext:false}).available,false)
 assert.equal(microphoneCapability({...options,microphoneAllowed:false}).available,false)
 assert.equal(microphoneCapability({...options,mediaDevices:{}}).available,false)
 assert.match(voiceError({name:'NotReadableError'}),/占用/)
})
test('fallback file result is scope-bound and cannot send after cancellation',async()=>{
 let scope='1:1:chat',upload=0,sent=0
 const reading=pending()
 const input=createVoiceInput({owner:()=>scope,capture:()=>{},decodeFile:()=>reading.promise,
  transcribe:async()=>{upload++;return 'text'},update:()=>{},submit:()=>sent++})
 const work=input.startFile({name:'voice.m4a'});scope='2:1:new';input.cancel();reading.resolve(new Blob(['wav']));await work
 assert.equal(upload,0);assert.equal(sent,0)
})
test('uploaded audio rejects oversize and non-audio before creating a decoder',async()=>{
 let opened=0;class Context{constructor(){opened++}}
 await assert.rejects(decodeVoiceFile({name:'voice.wav',size:9*1024*1024},null,Context),/8MB/)
 await assert.rejects(decodeVoiceFile({name:'page.html',size:100},null,Context),/录音文件/)
 assert.equal(opened,0)
})
test('uploaded audio duration is checked instead of silently truncating a sentence',async()=>{
 let closed=0
 class Context{async decodeAudioData(){return {duration:31}}async close(){closed++}}
 await assert.rejects(decodeVoiceFile({name:'long.m4a',size:100,arrayBuffer:async()=>new ArrayBuffer(100)},null,Context),/超过30秒/)
 assert.equal(closed,1)
})
