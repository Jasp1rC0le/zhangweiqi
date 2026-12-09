import test from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import vm from 'node:vm'
import {parse} from '@babel/parser'
import {parse as parseSfc} from '@vue/compiler-sfc'
import {baseParse} from '@vue/compiler-dom'
import {canSelectAttendanceStatus,sameAttendanceMark} from '../src/utils/teaching.js'

const {descriptor} = parseSfc(readFileSync(new URL('../src/components/ChatRollCall.vue',import.meta.url),'utf8'))
const script = descriptor.scriptSetup.content
const body = parse(script,{sourceType:'module'}).program.body
const template = baseParse(descriptor.template.content)
const flag = value => ({value})
const computed = read => ({get value(){return read()}})

function definition(name) {
  const node = body.find(node => node.id?.name === name || node.declarations?.some(part => part.id.name === name))
  assert.ok(node, name)
  return script.slice(node.start,node.end)
}

function disabledExpression(vnode, predicate) {
  if (predicate(vnode)) return vnode.props.find(p => p.name==='bind' && p.arg?.content==='disabled').exp.content
  for(const child of vnode.children || []) {
    const found=disabledExpression(child,predicate)
    if(found) return found
  }
}

const fullDisabled=disabledExpression(template,node=>node.tag==='button' && node.props.some(p=>p.name==='for' && p.exp?.content.includes('ROLL_CALL_MARKS')))
const partialDisabled=disabledExpression(template,node=>node.tag==='PartialAbsenceControl')

function card() {
  const calls=[], A={studentId:'A',status:'ON_TIME'}, B={studentId:'B',status:'UNKNOWN'}
  const writeState={busy:true,pending:1,blocked:false,reconciling:false,choices:{A:'EXCUSED'},periodChoices:{A:null}}
  const bindings={computed,props:{disabled:false},state:{loading:false,detail:{canMark:true,canRecordAbsence:true}},writeState,
    bulkBusy:flag(false),bulkBlocksMarks:flag(false),canMark:flag(true),bulk:flag(null),
    canSelectAttendanceStatus,sameAttendanceMark,writer:{choose(studentId,status,absencePeriods=null){
      calls.push({studentId,status,absencePeriods});writeState.choices[studentId]=status;writeState.periodChoices[studentId]=absencePeriods;return true
    }}}
  const names=['saving','working','locked','marksLocked','shownStatus','shownPeriods','mark']
  const methods=vm.runInNewContext(names.map(definition).join('\n')+'\n;({mark,marksLocked,locked})',bindings)
  const disabled=(expression,status='ABSENT')=>vm.runInNewContext(expression,{
    ...bindings,locked:methods.locked.value,marksLocked:methods.marksLocked.value,bulkBlocksMarks:bindings.bulkBlocksMarks.value,status
  })
  return {...bindings,...methods,fullDisabled:()=>disabled(fullDisabled),partialDisabled:()=>disabled(partialDisabled),A,B,calls}
}

test('a second student and a partial absence stay selectable while the preceding chat mark is saving',()=>{
  const f=card()
  assert.equal(f.locked.value,true)
  assert.equal(f.fullDisabled(),false)
  assert.equal(f.partialDisabled(),false)
  f.mark(f.B,'ABSENT',1)
  f.mark(f.A,'ON_TIME')
  f.mark(f.B,'ABSENT',1)
  assert.deepEqual(f.calls,[{studentId:'B',status:'ABSENT',absencePeriods:1},{studentId:'A',status:'ON_TIME',absencePeriods:null}])
})

test('both chat mark controls wait during readback and bulk operations and preserve approved leave',()=>{
  for(const block of [
    f=>{f.props.disabled=true},f=>{f.state.loading=true},f=>{f.bulkBusy.value=true},
    f=>{f.bulkBlocksMarks.value=true},f=>{f.writeState.blocked=true},f=>{f.writeState.reconciling=true}
  ]){
    const f=card();block(f)
    assert.equal(f.fullDisabled(),true);assert.equal(f.partialDisabled(),true)
    f.mark(f.B,'ABSENT',1);assert.equal(f.calls.length,0)
  }
  const f=card();f.mark({...f.B,leaveApproved:true},'ON_TIME');assert.equal(f.calls.length,0)
  f.state.detail.canRecordAbsence=false
  assert.equal(f.fullDisabled(),true);f.mark(f.B,'ABSENT',1);assert.equal(f.calls.length,0)
})
