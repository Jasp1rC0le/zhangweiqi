import test from 'node:test'
import assert from 'node:assert/strict'
import {readVoiceConsent,storeVoiceConsent,voiceConsentOwner} from '../src/utils/voiceConsent.js'
function storage(){const values=new Map();return{values,getItem:k=>values.get(k)??null,setItem:(k,v)=>values.set(k,v),removeItem:k=>values.delete(k)}}
test('confirmed voice choice follows account/school but not conversation or model',()=>{
 const s=storage(),a=voiceConsentOwner('12:1:7:standard:9:true');assert.equal(a,'12:1');assert.equal(readVoiceConsent(s,a),false);assert.equal(storeVoiceConsent(s,a,true),true)
 assert.equal(readVoiceConsent(s,voiceConsentOwner('12:1:8:glm:10:true')),true);assert.equal(readVoiceConsent(s,'13:1'),false);assert.equal(readVoiceConsent(s,'12:2'),false)
 assert.deepEqual(JSON.parse(s.values.values().next().value),{version:2,allowed:true})
})
test('invalid owner, malformed/version-old data, and blocked storage never confer consent',()=>{
 const s=storage();for(const scope of ['undefined:1:7','0:1:7','-1:1:7','1:0:7','1:2evil',null])assert.equal(voiceConsentOwner(scope),'')
 assert.equal(storeVoiceConsent(s,'',true),false);assert.equal(s.values.size,0);storeVoiceConsent(s,'1:2',true);const k=s.values.keys().next().value
 for(const value of ['x','{"version":0,"allowed":true}','{"version":1,"allowed":false}','x'.repeat(200)]){s.values.set(k,value);assert.equal(readVoiceConsent(s,'1:2'),false)}
 const blocked={getItem(){throw Error('blocked')},setItem(){throw Error('blocked')}};assert.equal(readVoiceConsent(blocked,'1:2'),false);assert.equal(storeVoiceConsent(blocked,'1:2',true),false)
})
test('explicit revocation clears only this owners speech preference',()=>{
 const s=storage();storeVoiceConsent(s,'1:2',true);storeVoiceConsent(s,'3:2',true);storeVoiceConsent(s,'1:2',false);assert.equal(readVoiceConsent(s,'1:2'),false);assert.equal(readVoiceConsent(s,'3:2'),true)
})

test('explicit approval survives denied or silently dropped writes within this page',async()=>{
 const {currentVoiceConsent,rememberVoiceConsent,refreshVoiceConsent}=await import('../src/utils/voiceConsent.js')
 for(const [owner,s] of [['7101:1',{getItem(){throw Error('blocked')},setItem(){throw Error('blocked')},removeItem(){throw Error('blocked')}}],['7102:1',{getItem:()=>null,setItem(){},removeItem(){}}]]){
  assert.equal(currentVoiceConsent(s,owner),false)
  assert.equal(rememberVoiceConsent(s,owner,true),false)
  assert.equal(currentVoiceConsent(s,owner),true)
  assert.equal(currentVoiceConsent(s,owner.replace(':1',':2')),false)
  assert.equal(rememberVoiceConsent(s,owner,false),owner==='7102:1')
  assert.equal(currentVoiceConsent(s,owner),false)
  refreshVoiceConsent(s,owner)
 }
})
test('a storage event can clear remembered approval and successful writes survive a remount',async()=>{
 const {currentVoiceConsent,rememberVoiceConsent,refreshVoiceConsent,isVoiceConsentStorageEvent}=await import('../src/utils/voiceConsent.js'),s=storage(),owner='7103:1'
 assert.equal(rememberVoiceConsent(s,owner,true),true);assert.equal(refreshVoiceConsent(s,owner),true)
 const k=[...s.values.keys()][0];assert.equal(isVoiceConsentStorageEvent({key:k},owner),true);assert.equal(isVoiceConsentStorageEvent({key:null},owner),true);assert.equal(isVoiceConsentStorageEvent({key:'unrelated'},owner),false)
 s.removeItem(k);assert.equal(refreshVoiceConsent(s,owner),false);assert.equal(currentVoiceConsent(s,owner),false)
})

test('browser-provider consent does not silently authorize server transcription',()=>{
 const s=storage();s.setItem('campthink.voice.consent.v1:91:1',JSON.stringify({version:1,allowed:true}));assert.equal(readVoiceConsent(s,'91:1'),false)
})
