import test from 'node:test'
import assert from 'node:assert/strict'
import {personalAttendanceIntent as plan} from '../src/utils/personalAttendanceIntent.js'
const context={today:'2026-11-06'}
test('own attendance uses explicit dates or the visible current-week default',()=>{
 for(const text of ['我的考勤情况','查看我的考勤记录','我这周迟到了几次','我这周旷课多少次','帮我查考勤']){const q=plan(text,context);assert.equal(q.from,'2026-11-02',text);assert.equal(q.to,'2026-11-08',text)}
 assert.equal(plan('我上周的出勤情况',context).from,'2026-10-26')
 assert.equal(plan('本人本月请假记录',context).to,'2026-11-30')
 assert.equal(plan('我想查看最近30天的考勤',context).from,'2026-10-08')
})
test('third-party, course-specific, policy and mutation requests never masquerade as own aggregate reads',()=>{
 for(const text of ['查张三的考勤','帮我查看张三考勤','我的英语考勤','查看全班考勤','帮我把考勤改成按时','我要请假','我明天请假','删除我的考勤记录','我的学号是12345678，查看考勤','我想知道考勤政策','编写查询考勤接口'])assert.equal(plan(text,context),null,text)
 assert.match(plan('我的本学期考勤',context)?.clarification||'',/./)
})
