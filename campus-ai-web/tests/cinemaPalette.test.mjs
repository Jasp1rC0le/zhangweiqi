import test from 'node:test'
import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'
const css=await readFile(new URL('../src/styles/campus-cinema.css',import.meta.url),'utf8')
const values=new Map([...css.matchAll(/(--cinema-[a-z-]+):\s*(#[0-9a-f]{6})/g)].map(x=>[x[1].slice(9),x[2]]))
function luminance(hex){const channels=[1,3,5].map(i=>parseInt(hex.slice(i,i+2),16)/255).map(v=>v<=.04045?v/12.92:((v+.055)/1.055)**2.4);return channels.reduce((sum,v,i)=>sum+v*[.2126,.7152,.0722][i],0)}
function contrast(a,b){a=luminance(values.get(a));b=luminance(values.get(b));return (Math.max(a,b)+.05)/(Math.min(a,b)+.05)}
test('reading, navigation and status text meet contrast across both cinema materials',()=>{
 for(const [ink,paper] of [['nav-ink','nav'],['nav-muted','nav'],['nav-ink','nav-hover'],['ink','paper'],['ink','paper-raised'],['muted','paper'],['muted','paper-raised'],['night-ink','night'],['night-muted','night-panel'],['on-sand','sand'],['accent','paper-raised'],['success','success-soft'],['warning','warning-soft'],['danger','danger-soft']])assert.ok(contrast(ink,paper)>=4.5,ink+' on '+paper)
})
test('field boundaries and focus colors remain distinguishable from their surfaces',()=>{
 for(const [line,paper] of [['nav-line','nav'],['line','paper'],['line','paper-raised'],['night-line','night-panel'],['on-sand','sand'],['accent','paper']])assert.ok(contrast(line,paper)>=3,line+' on '+paper)
})
