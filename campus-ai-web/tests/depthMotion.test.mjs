import test from 'node:test'
import assert from 'node:assert/strict'
import {createDepthMotion} from '../src/utils/depthMotion.js'
function setup(){
 const queue=new Map(),styles={},writes=[];let id=0,allowed=true
 const motion=createDepthMotion({element:{style:{setProperty(k,v){styles[k]=v;writes.push([k,v])}}},bounds:()=>({left:100,top:100,width:400,height:300}),enabled:()=>allowed,frame:fn=>{queue.set(++id,fn);return id},cancel:id=>queue.delete(id)})
 const step=()=>{const items=[...queue];queue.clear();for(const [,fn] of items)fn()}
 return {motion,queue,styles,writes,step,allow:value=>{allowed=value}}
}
test('pointer storms schedule one frame and settle without an idle rendering loop',()=>{
 const s=setup();for(let i=0;i<1000;i++)s.motion.move(999,-200)
 assert.equal(s.queue.size,1);let frames=0
 while(s.queue.size&&frames++<200)s.step()
 assert.ok(frames<80);assert.equal(s.queue.size,0);assert.equal(s.styles['--depth-x'],'0.5000');assert.equal(s.styles['--depth-y'],'-0.5000')
})
test('hidden or reduced-motion transitions reset and cancel pending work',()=>{
 const s=setup();s.motion.move(500,400);s.step();assert.notEqual(s.styles['--depth-x'],'0.0000')
 s.allow(false);s.motion.reset(false);assert.equal(s.queue.size,0);assert.equal(s.styles['--depth-x'],'0.0000');s.motion.move(500,400);assert.equal(s.queue.size,0)
})
test('dispose suppresses queued late frames and any subsequent pointer input',()=>{
 const s=setup();s.motion.move(500,400);const late=[...s.queue.values()][0];s.motion.dispose();const count=s.writes.length
 late();s.motion.move(300,200);assert.equal(s.writes.length,count);assert.equal(s.queue.size,0)
})
