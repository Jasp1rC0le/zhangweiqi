import { LEAVE_TYPES, isCourseLeave, courseRequestKind } from './leaveTypes.js'
import { ATTENDANCE_STATUSES, validatedLesson } from './teaching.js'
const id=value=>typeof value==='string'&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value)
const integer=value=>Number.isSafeInteger(value)&&value>=0
const text=(value,max)=>typeof value==='string'&&value.length<=max
const timestamp=value=>typeof value==='string'&&Number.isFinite(Date.parse(value))
export const LEAVE_REQUEST_STATUS = {PENDING:'待审批',APPROVED:'已批准',REJECTED:'已驳回',WITHDRAWN:'已撤回',CANCELLED:'已销假',CLOSED:'已关闭'}
const isLeave=item=>['LEAVE','LEAVE_APPEAL','LEAVE_CANCEL'].includes(item.kind)
export function submittedReceiptNotice(item) {
  const kind = courseRequestKind(item)
  const label = {LEAVE_APPEAL:'申诉请假',LEAVE:'请假',LEAVE_CANCEL:'销假申请',CORRECTION:'更正申请'}[kind] || '申请'
  if (item.status === 'CLOSED') return item.response || '原申请已关闭'
  if (item.status !== 'PENDING') return label + LEAVE_REQUEST_STATUS[item.status]
  if (kind === 'LEAVE_APPEAL') return '申诉请假已提交，等待本班辅导员审批'
  if (kind === 'LEAVE_CANCEL') return '销假申请已提交，等待辅导员审批'
  return kind === 'LEAVE' ? '请假已提交，等待审批' : '已提交更正申请'
}
export function validateCorrection(item,lesson){
  if(!item||!id(item.id)||item.lessonId!==lesson||!id(item.studentId)||!text(item.studentName,100)||!text(item.studentNumber,40)||!Object.hasOwn(ATTENDANCE_STATUSES,item.oldStatus)||!Object.hasOwn(ATTENDANCE_STATUSES,item.requestedStatus)||!text(item.reason,300)||!text(item.response,300)||!Object.hasOwn(LEAVE_REQUEST_STATUS,item.status)||!timestamp(item.createdAt)||(item.status==='PENDING'?item.reviewedAt!==null:!timestamp(item.reviewedAt)))throw new Error('更正记录不完整，请重新读取')
  if(item.leaveAppeal != null && (typeof item.leaveAppeal !== 'boolean' || item.leaveAppeal && !isCourseLeave(item.kind))
      ||!['CORRECTION','LEAVE','LEAVE_APPEAL','LEAVE_CANCEL'].includes(item.kind??'CORRECTION')
      ||isCourseLeave(item.kind)&&item.requestedStatus!=='EXCUSED'
      ||item.kind==='LEAVE_CANCEL'&&(!id(item.parentLeaveId)||item.requestedStatus!=='UNKNOWN'||item.oldStatus!=='EXCUSED')
      ||item.kind!=='LEAVE_CANCEL'&&(item.parentLeaveId!=null||item.requestedStatus==='UNKNOWN')
      ||item.status==='CANCELLED'&&!isCourseLeave(item.kind)||item.status==='WITHDRAWN'&&!isLeave(item))throw new Error('申请类型与状态不一致，请重新读取')
  if (item.appealFrom != null && (!id(item.appealFrom) || item.appealFrom === item.id || courseRequestKind(item) !== 'LEAVE_APPEAL'))
    throw new Error('申诉来源不一致，请重新读取')
  if(isLeave(item)&&item.leaveType!=null&&!Object.hasOwn(LEAVE_TYPES,item.leaveType))throw new Error('请假分类无效，请重新读取')
  return item
}
export function validateCorrectionPage(data,lesson,page){
  if(!data||data.page!==page||data.size!==20||!integer(data.total)||!integer(data.pendingTotal)||data.pendingTotal>data.total||data.totalPages!==Math.ceil(data.total/20)||!integer(data.lessonRevision)||!Array.isArray(data.items)||data.items.length!==Math.min(20,Math.max(0,data.total-page*20))||new Set(data.items.map(i=>i?.id)).size!==data.items.length)throw new Error('更正列表不完整，请重新读取')
  data.items.forEach(item=>validateCorrection(item,lesson));return data
}
export function validateAttention(data,page,from,to){
  if(!data||data.page!==page||data.size!==20||data.from!==from||data.to!==to||!integer(data.total)||data.totalPages!==Math.ceil(data.total/20)||!integer(data.overdueLessons)||data.overdueLessons>data.total||!integer(data.pendingRequests)||!Array.isArray(data.items)||data.items.length!==Math.min(20,Math.max(0,data.total-page*20))||new Set(data.items.map(item=>item?.lesson?.id)).size!==data.items.length)throw new Error('待办数据不完整，请重新读取')
  for(const item of data.items){validatedLesson(item.lesson);if(!integer(item.pendingRequests)||typeof item.overdue!=='boolean'||(!item.pendingRequests&&!item.overdue)||item.lesson.cancelled)throw new Error('待办状态异常，请重新读取')}
  return data
}
export function validateRequestInbox(data,page,view){
  if(!data||data.page!==page||data.size!==20||!integer(data.total)||!integer(data.pendingTotal)||data.totalPages!==Math.ceil(data.total/20)||!Array.isArray(data.items)||data.items.length!==Math.min(20,Math.max(0,data.total-page*20))||new Set(data.items.map(row=>row?.request?.id)).size!==data.items.length)throw new Error('申请列表不完整，请刷新')
  for(const row of data.items){
    if(!row||!id(row.request?.lessonId))throw new Error('课程编号无效')
    validateCorrection(row.request,row.request.lessonId)
    const allowed=isLeave(row.request)?view==='COUNSELOR':view==='TEACHER'
    if(!text(row.course,200)||!text(row.className,200)||!timestamp(row.startsAt)||!integer(row.lessonRevision)||typeof row.cancelled!=='boolean'||typeof row.canReview!=='boolean'||row.canReview&&(!allowed||row.cancelled||row.request.status!=='PENDING'))throw new Error('申请状态不完整，请刷新')
    if (row.canReject != null && (typeof row.canReject !== 'boolean' || row.canReject && (!allowed || row.cancelled || row.request.status!=='PENDING')))
      throw new Error('驳回权限不完整，请刷新')
    if (row.canConvertToAppeal != null && (typeof row.canConvertToAppeal !== 'boolean' || row.canConvertToAppeal &&
        (view !== 'STUDENT' || !row.expiredOrdinaryLeave || !row.canWithdraw || row.cancelled || row.request.status !== 'PENDING' || courseRequestKind(row.request) !== 'LEAVE')))
      throw new Error('申诉操作权限不完整，请刷新')
    if(row.canWithdraw!=null&&(typeof row.canWithdraw!=='boolean'||row.canWithdraw&&(view!=='STUDENT'||!isLeave(row.request)||row.request.status!=='PENDING'))
        ||row.canCancelLeave!=null&&(typeof row.canCancelLeave!=='boolean'||row.canCancelLeave&&(view!=='STUDENT'||row.cancelled||!isCourseLeave(row.request.kind)||row.request.status!=='APPROVED')))throw new Error('请假操作权限不完整，请刷新')
  }
  return data
}
export async function readAfterTeachingCooldown(read, current) {
  try { return await read() }
  catch (error) {
    if (error.response?.status !== 429 || !current()) throw error
    const retryAfter = Number(error.response.headers?.['retry-after'] ?? 2)
    if (retryAfter > 10) throw error
    const seconds = Number.isFinite(retryAfter) ? Math.max(1, retryAfter) : 2
    await new Promise(resolve => setTimeout(resolve, seconds * 1000))
    if (!current()) throw error
    return read()
  }
}

// Writes are never automatically retried. An uncertain outcome must be reconciled by its exact id.
export function createCorrectionResource({scope,state,readPage,readReceipt,request,review,withdraw,cancelLeave,convertToAppeal}){
  let generation=0,controller,disposed=false
  const reset=()=>{generation++;controller?.abort();Object.assign(state,{data:null,loading:false,saving:false,error:'',notice:'',uncertain:null})}
  const operation=()=>{controller?.abort();controller=new AbortController();const token=++generation,owner=scope();return{signal:controller.signal,current:()=>!disposed&&!!owner&&owner===scope()&&token===generation&&!controller.signal.aborted}}
  async function load(lesson,view,page=0){
    if(state.saving||state.uncertain||!scope())return false
    const op=operation();state.loading=true;state.error=''
    try{const {data}=await readAfterTeachingCooldown(()=>readPage(lesson,{view,state:'ALL',page},op.signal),op.current);if(!op.current())return false;state.data=validateCorrectionPage(data,lesson,page);return true}
    catch(error){if(op.current()){state.data=null;state.error=error.response?.data?.message||error.message||'更正读取失败'}return false}
    finally{if(op.current())state.loading=false}
  }
  function verify(item,job){
    validateCorrection(item,job.lesson)
    if(item.id!==job.id)throw new Error('更正回执不匹配，请核对结果')
    if(job.kind==='request'&&(item.requestedStatus!==job.input.requestedStatus||item.reason!==job.input.reason||(courseRequestKind(item)??'CORRECTION')!==(job.input.kind??'CORRECTION')||isCourseLeave(job.input.kind)&&(item.leaveType??'UNSPECIFIED')!==(job.input.leaveType??'UNSPECIFIED')))throw new Error('申请回执与提交内容不同')
    if(job.kind==='review'&&(item.status!==(job.input.approved?'APPROVED':'REJECTED')||item.response!==job.input.response))throw new Error('处理结果已变化，请重新读取')
    if(job.kind==='withdraw'&&(!isLeave(item)||item.status!=='WITHDRAWN'))throw new Error('撤回结果已变化，请重新读取')
    if(job.kind==='convert' && (courseRequestKind(item)!=='LEAVE_APPEAL' || item.appealFrom!==job.originalId))
      throw new Error('申诉回执与原申请不一致，请核对')
    if(job.kind==='cancel'&&(item.kind!=='LEAVE_CANCEL'||item.parentLeaveId!==job.originalId||item.reason!==job.input.reason))throw new Error('销假回执与提交内容不同')
    return item
  }
  function checkReceipt(job, op) {
    return readAfterTeachingCooldown(() => readReceipt(job.lesson, job.id, job.view, op.signal), op.current)
  }
  async function write(kind,lesson,view,input,idValue=input.requestId){
    if(state.saving||state.loading||state.uncertain||!scope())return false
    const op=operation(),job={kind,lesson,view,id:['cancel','convert'].includes(kind)?input.requestId:idValue,originalId:idValue,input:{...input}}
    state.saving=true;state.error='';state.notice=''
    let acknowledged=false
    try{
      const result=await (kind==='request'?request(lesson,input,op.signal)
        :kind==='convert'?convertToAppeal(lesson,idValue,input,op.signal)
          :kind==='withdraw'?withdraw(lesson,idValue,op.signal)
          :kind==='cancel'?cancelLeave(lesson,idValue,input,op.signal):review(lesson,idValue,{...input,view},op.signal))
      if(!op.current())return false;verify(result.data,job);acknowledged=true
      const receipt=await checkReceipt(job,op)
      if(!op.current())return false;verify(receipt.data,job)
      state.notice=receipt.data.status==='CLOSED'?(receipt.data.response||'原申请已关闭'):kind==='withdraw'?'已撤回申请':['request','cancel','convert'].includes(kind)?submittedReceiptNotice(receipt.data)
          :input.approved?(receipt.data.kind==='LEAVE_CANCEL'?'销假已批准，已恢复待点名':'申请已批准'):'已驳回申请';return true
    }catch(error){
      if(op.current()){
        const status=error.response?.status
        if(acknowledged||!status||status>=500){state.uncertain=job;state.error='结果待核对，请勿重复提交'}else state.error=error.response?.data?.message||error.message||'提交失败'
      }return false
    }finally{if(op.current())state.saving=false}
  }
  async function reconcile(){
    const job=state.uncertain;if(!job||state.saving||!scope())return false
    const op=operation();state.saving=true;state.error=''
    try{
      const result=await checkReceipt(job,op);if(!op.current())return false
      const item=validateCorrection(result.data,job.lesson)
      if(job.kind==='review'&&item.status==='PENDING'){state.uncertain=null;state.error='尚未处理，请重新核对后提交';return false}
      if(job.kind==='review'&&(item.status!==(job.input.approved?'APPROVED':'REJECTED')||item.response!==job.input.response)){state.uncertain=null;state.error='申请已由其他操作处理，请刷新记录';return false}
      if(job.kind==='withdraw'&&item.status!=='WITHDRAWN'){state.uncertain=null;state.error='尚未确认撤回，请刷新申请';return false}
      verify(item,job);state.uncertain=null
      state.notice=item.status==='CLOSED'?(item.response||'原申请已关闭'):job.kind==='withdraw'?'已撤回申请':['cancel','request','convert'].includes(job.kind)?submittedReceiptNotice(item):job.input.approved?(item.kind==='LEAVE_CANCEL'?'销假已批准，已恢复待点名':isCourseLeave(item.kind)?'请假已批准':'更正已批准'):'申请已驳回';return true
    }catch(error){if(op.current()){if(error.response?.status===404){state.uncertain=null;state.error='未查到申请，请重新读取后提交'}else state.error=error.response?.data?.message||error.message||'暂时无法核对，请稍后重试'}return false}
    finally{if(op.current())state.saving=false}
  }
  return{reset,load,write,reconcile,dispose(){disposed=true;reset()}}
}
