import test from 'node:test'
import assert from 'node:assert/strict'
import {absenceTrendGeometry,attendanceDistribution} from '../src/utils/attendanceInstruments.js'
const metric=(date,marked=0,absent=0)=>({day:date,expected:10,marked,unmarked:10-marked,on_time:marked-absent,absent,late:0,early_leave:0,excused:0,absence_rate:marked?absent*100/marked:null})
test('unknown denominators leave trend gaps; a measured zero stays at baseline',()=>{const shape=absenceTrendGeometry([metric('2026-11-01',10,2),metric('2026-11-02'),metric('2026-11-03',10),metric('2026-11-04',10,5)]);assert.equal(shape.segments.length,2);assert.equal(shape.points[1].y,null);assert.equal(shape.points[2].y,152);assert.equal(shape.hasData,true);assert.equal(shape.segments[1].split(' ').length,2)})
test('empty or unmarked periods produce no invented line or absence',()=>{assert.equal(absenceTrendGeometry([]).hasData,false);const shape=absenceTrendGeometry([metric('2026-11-01')]);assert.deepEqual(shape.segments,[]);assert.equal(shape.hasData,false);assert.ok(shape.points.every(p=>Number.isFinite(p.x)));const distribution=attendanceDistribution(metric('2026-11-01'));assert.equal(distribution.find(i=>i.key==='unmarked').percent,100);assert.equal(distribution.find(i=>i.key==='absent').percent,0)})
test('distribution preserves all six states without double counting',()=>{const row={expected:12,marked:10,unmarked:2,on_time:5,absent:2,late:1,early_leave:1,excused:1,absence_rate:20};const result=attendanceDistribution(row);assert.equal(result.reduce((sum,i)=>sum+i.count,0),12);assert.ok(Math.abs(result.reduce((sum,i)=>sum+i.percent,0)-100)<0.00001);assert.equal(result.find(i=>i.key==='absent').count,2)})
test('invalid metrics cannot become plausible zero-valued instruments',()=>{const invalid=metric('2026-11-01');invalid.absence_rate='#N/A';assert.throws(()=>absenceTrendGeometry([invalid]));assert.throws(()=>attendanceDistribution(invalid));assert.throws(()=>absenceTrendGeometry(Array.from({length:55},()=>metric('2026-11-01'))))})

test('absence rate columns use a readable ceiling and leave unmarked periods empty',async()=>{
  const {absenceRateColumns,rateScale}=await import('../src/utils/attendanceInstruments.js')
  const day=(date,absent,marked)=>({day:date,expected:marked,marked,unmarked:0,absent,on_time:marked-absent,late:0,excused:0,early_leave:0,absence_rate:marked?Math.round(absent*1000/marked)/10:null})
  assert.equal(rateScale([0.4,4.2,null]),5)
  assert.equal(rateScale([]),1)
  const chart=absenceRateColumns([day('2026-11-02',2,50),day('2026-11-03',0,0),day('2026-11-04',3,60)])
  assert.equal(chart.max,5)
  assert.equal(chart.columns[1].rate,null)
  assert.equal(chart.columns[1].height,0)
  assert.ok(chart.columns[2].height>chart.columns[0].height)
  assert.equal(chart.labels.at(-1).day,'2026-11-04')
  assert.throws(()=>absenceRateColumns([{...day('2026-11-02',2,50),marked:3}]),/统计/)
})
