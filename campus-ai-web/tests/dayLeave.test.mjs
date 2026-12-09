import test from 'node:test'
import assert from 'node:assert/strict'
import {leaveDays,leaveApprover,validDayLeave} from '../src/utils/dayLeave.js'
import {validActivationExpiry} from '../src/utils/activationExpiry.js'
test('leave duration is inclusive across months and leap years',()=>{
  assert.equal(leaveDays('2026-11-01','2026-11-03'),3)
  assert.equal(leaveApprover(3),'所属辅导员');assert.equal(leaveApprover(4),'书记')
  assert.equal(leaveDays('2028-02-28','2028-03-01'),3)
  assert.equal(leaveDays('2026-12-31','2027-01-01'),2)
  for(const [from,to] of [['2026-02-29','2026-03-01'],['2026-11-04','2026-11-03'],['2026-01-01','2027-01-02'],['','']])assert.equal(leaveDays(from,to),0)
})
test('receipts must match the application, duration, approver and known states',()=>{
  const value={id:'10000000-0000-4000-8000-000000000001',from:'2026-11-01',to:'2026-11-04',days:4,approvalRole:'SECRETARY',leaveType:'SICK',kind:'LEAVE',status:'PENDING',revision:0,lessons:2,synchronizedLessons:0,closedLessons:0,canReview:true,canApprove:true,canWithdraw:false,canCancel:false,studentName:'合成',studentNumber:'SYN-1',className:'合成班',reason:'合成原因',response:''}
  assert.equal(validDayLeave(value,value.id),value)
  for(const patch of [{days:3},{approvalRole:'COUNSELOR'},{status:'UNKNOWN'},{revision:-1},{lessons:-1},{canReview:'true'}])assert.throws(()=>validDayLeave({...value,...patch}))
  assert.throws(()=>validDayLeave(value,'20000000-0000-4000-8000-000000000001'))
})
test('activation links remain valid until Beijing midnight and never into the next day',()=>{
  assert.equal(validActivationExpiry('2040-01-01T16:00:00Z','2040-01-01T00:00:00Z'),true)
  assert.equal(validActivationExpiry('2040-01-01T16:00:00Z','2040-01-01T15:59:59Z'),true)
  assert.equal(validActivationExpiry('2040-01-01T16:00:00Z','2040-01-01T16:00:00Z'),false)
  assert.equal(validActivationExpiry('2040-01-01T16:00:01Z','2040-01-01T00:00:00Z'),false)
  assert.equal(validActivationExpiry('2040-01-01T00:20:00Z','2040-01-01T00:00:00Z'),true)
  assert.equal(validActivationExpiry('invalid','2040-01-01T00:00:00Z'),false)
})
