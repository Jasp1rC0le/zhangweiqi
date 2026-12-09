const id=value=>typeof value==='string'&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value)
export function leaveDays(from,to){
  if(!/^\d{4}-\d{2}-\d{2}$/.test(from||'')||!/^\d{4}-\d{2}-\d{2}$/.test(to||''))return 0
  if([from,to].some(v=>!Number.isFinite(Date.parse(v+'T00:00:00Z'))||new Date(v+'T00:00:00Z').toISOString().slice(0,10)!==v))return 0
  const days=(Date.parse(to+'T00:00:00Z')-Date.parse(from+'T00:00:00Z'))/86400000+1
  return Number.isInteger(days)&&days>=1&&days<=366?days:0
}
export const leaveApprover=days=>days>3?'书记':'所属辅导员'
export function validDayLeave(value,expectedId){
  if(!value||!id(value.id)||(expectedId&&value.id!==expectedId)||!leaveDays(value.from,value.to)||value.days!==leaveDays(value.from,value.to)
      ||value.approvalRole!==(value.days<=3?'COUNSELOR':'SECRETARY')||!['PERSONAL','SICK','OFFICIAL'].includes(value.leaveType)
      ||!['LEAVE','LEAVE_CANCEL'].includes(value.kind)||!['PENDING','APPROVED','REJECTED','WITHDRAWN','CANCELLED'].includes(value.status)
      ||!Number.isInteger(value.revision)||value.revision<0||['lessons','synchronizedLessons','closedLessons'].some(k=>!Number.isInteger(value[k])||value[k]<0)
      ||['canReview','canWithdraw','canCancel','canApprove'].some(k=>typeof value[k]!=='boolean')
      ||['studentName','studentNumber','className','reason','response'].some(k=>typeof value[k]!=='string'))throw Error('请假回执不完整，请重新核对')
  return value
}
