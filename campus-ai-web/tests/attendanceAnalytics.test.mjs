import test from 'node:test'
import assert from 'node:assert/strict'
import {sourceText,absenceRateLabel,metricState,validateMetrics} from '../src/utils/attendanceAnalytics.js'
const unmarked={expected:30,marked:0,unmarked:30,absent:0,on_time:0,late:0,excused:0,early_leave:0,absence_rate:null}
test('no attendance denominator stays unknown while a real zero absence rate stays zero',()=>{
 assert.equal(absenceRateLabel(null),'—');assert.equal(absenceRateLabel(0),'0.0%');assert.equal(metricState(unmarked),'尚未点名');assert.equal(metricState({...unmarked,expected:0,unmarked:0}),'无课次数据');assert.equal(absenceRateLabel('#N/A'),'待核验');assert.equal(absenceRateLabel(NaN),'待核验');assert.equal(absenceRateLabel(Infinity),'待核验');assert.equal(absenceRateLabel(-1),'待核验')
})
test('source errors have a contextual Chinese label and do not overwrite meaningful zero or codes',()=>{
 for(const value of [null,undefined,'','#N/A','n/a'])assert.equal(sourceText(value,'教室待确认'),'教室待确认')
 assert.equal(sourceText(0),'0');assert.equal(sourceText('43B103056.02'),'43B103056.02');assert.equal(sourceText('正常教室'),'正常教室')
 assert.equal(sourceText('#N/A','学号待核对'),'学号待核对')
})
test('inconsistent count or malformed ratio responses fail rather than silently rendering fabricated values',()=>{
 assert.equal(validateMetrics(unmarked),unmarked);assert.throws(()=>validateMetrics({...unmarked,absence_rate:0}));assert.throws(()=>validateMetrics({...unmarked,marked:1}));assert.throws(()=>validateMetrics({...unmarked,absent:1}));assert.throws(()=>validateMetrics({...unmarked,expected:NaN}));assert.throws(()=>validateMetrics({...unmarked,absence_rate:'#N/A'}))
})
