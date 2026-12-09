import {addDays,chinaDate,dayNumber} from './timetable.js'
export const TEACHING_VIEWS = Object.freeze({
  STUDENT: '学生', TEACHER: '教师', COUNSELOR: '辅导员', SECRETARY: '书记',
})
export const ATTENDANCE_STATUSES = Object.freeze({
  UNKNOWN: '待点名', ON_TIME: '按时', LATE: '迟到', ABSENT: '旷课', EXCUSED: '请假', EARLY_LEAVE:'早退',
})
export const ROLL_CALL_FILTERS = Object.freeze({
  UNKNOWN: '待点名', PRESENT: '已到课', ABSENT: '旷课', EXCUSED: '请假', ALL: '全部',
})
export const ROLL_CALL_MARKS = Object.freeze(['ON_TIME', 'LATE', 'ABSENT', 'EARLY_LEAVE', 'EXCUSED'])
export const OFFLINE_LEAVE_LABELS = Object.freeze({ PENDING: '老师登记 · 待核实', CONFIRMED: '线下请假已核实' })
const presentStatuses = new Set(['ON_TIME', 'LATE', 'EARLY_LEAVE'])
export function matchesRollCallStatus(status, filter) {
  return filter === 'ALL' || (filter === 'PRESENT' ? presentStatuses.has(status) : status === filter)
}
export const QUICK_ATTENDANCE=Object.freeze([{value:'ON_TIME',label:'按时'},{value:'ABSENT',label:'旷课'},{value:'EARLY_LEAVE',label:'早退'}])
export const MORE_ATTENDANCE=Object.freeze([{value:'LATE',label:'迟到'}])
export const TEACHER_PERIODS=Object.freeze({TODAY:'今天',FUTURE:'未来课程',HISTORY:'历史记录'})
export const TEACHER_ROSTER_SIZE = 2000

export function rollCallWindow(lesson, now) {
  if (lesson.cancelled) return 'CANCELLED'
  if (now >= Date.parse(lesson.endsAt)) return 'CLOSED'
  return now >= Date.parse(lesson.startsAt) - 300_000 ? 'OPEN' : 'UPCOMING'
}

export function preferredRollCallLesson(lessons, now) {
  const active = lessons.filter(lesson => !lesson.cancelled)
  const start = lesson => Date.parse(lesson.startsAt)
  const inProgress = active.find(lesson => !lesson.finalized && rollCallWindow(lesson, now) === 'OPEN')
  const unfinished = active.filter(lesson => !lesson.finalized && start(lesson) <= now).sort((a,b) => start(b)-start(a))
  const upcoming = active.filter(lesson => start(lesson) > now).sort((a,b) => start(a)-start(b))
  return inProgress || unfinished[0] || upcoming[0] || active.sort((a,b) => start(b)-start(a))[0]
}
export function teacherPeriodRange(period,today,from='',to='') {
  if(!Object.hasOwn(TEACHER_PERIODS,period))throw new Error('课程范围无效')
  dayNumber(today)
  if(period==='TODAY')return {from:today,to:today}
  if(!from&&!to)return period==='FUTURE'?{from:addDays(today,1),to:addDays(today,30)}:{from:addDays(today,-30),to:addDays(today,-1)}
  const first=dayNumber(from),last=dayNumber(to)
  if(last<first||last-first>30)throw new Error('每次查询限31天')
  if(period==='FUTURE'&&from<=today)throw new Error('未来课程请从明天开始查询；今天的课程在“今天”查看')
  if(period==='HISTORY'&&to>=today)throw new Error('历史记录请查询今天之前的日期；当天记录在“今天”查看')
  return {from,to}
}
export function canSelectAttendanceStatus(detail, status) {
  return Boolean(detail?.canMark && ROLL_CALL_MARKS.includes(status)
    && (detail.canRecordAbsence || status === 'ON_TIME' || status === 'EXCUSED'))
}
export function sameAttendanceMark(entry,mark) {
  return !!entry&&!!mark&&entry.status===mark.status&&(entry.absencePeriods??null)===(mark.absencePeriods??null)
}
export function rollCallClasses(entries) {
  const classes=new Map(entries.filter(row=>row.classId&&row.className).map(row=>[row.classId,row.className]))
  return [...classes].map(([id,name])=>({id,name})).sort((a,b)=>a.name.localeCompare(b.name,'zh-CN'))
}
export function attendanceMarkLabel(status,partial,planned) {
  if(status!=='ABSENT')return ATTENDANCE_STATUSES[status]
  const periods=partial??planned
  return periods==null?'旷课':`旷课 ${periods} 课时`
}
export function attendanceSummary(lessons) {
  const counts = { unknown: 0, onTime: 0, late: 0, absent: 0, excused: 0,earlyLeave:0 }
  for (const lesson of lessons.filter(l => !l.cancelled))
    for (const key of Object.keys(counts)) counts[key] += lesson.counts[key] || 0
  const confirmed = counts.onTime + counts.late + counts.absent+counts.earlyLeave
  return { ...counts, confirmed, rate: confirmed ? (counts.onTime + counts.late) / confirmed : null }
}
const validId = value => typeof value === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(value)
const validText = (value, max = 100) => typeof value === 'string' && value.length <= max
const validTime = value => typeof value === 'string' && Number.isFinite(Date.parse(value))
export function validatedLesson(l) {
  if (!l || !validId(l.id) || !['course', 'className', 'college', 'teacher', 'room'].every(k => validText(l[k])) ||
      !validTime(l.startsAt) || !validTime(l.endsAt) || Date.parse(l.endsAt) <= Date.parse(l.startsAt) ||
      !Number.isInteger(l.revision) || l.revision < 0 || typeof l.finalized !== 'boolean' || typeof l.cancelled !== 'boolean' ||
      !l.counts || !['unknown', 'onTime', 'late', 'absent', 'excused'].every(k => Number.isInteger(l.counts[k]) && l.counts[k] >= 0 && l.counts[k] <= 2000))
    throw new Error('课程响应不完整，请重新读取')
  if (Object.values(l.counts).filter(Number.isInteger).reduce((sum, n) => sum + n, 0) > 2000)
    throw new Error('名单人数超出范围，请重新读取')
  if(l.counts.earlyLeave!=null && (!Number.isInteger(l.counts.earlyLeave) || l.counts.earlyLeave<0 || l.counts.earlyLeave>2000))throw new Error('早退统计响应异常')
  return l
}
export function validatedDetail(value, expectedId, limit=300) {
  if (!value || validatedLesson(value.lesson).id !== expectedId || !Array.isArray(value.entries) || value.entries.length > limit ||
      (value.serverNow != null && !validTime(value.serverNow)) ||
      (value.rollCallOpensAt != null && (!validTime(value.rollCallOpensAt) || Date.parse(value.rollCallOpensAt) > Date.parse(value.lesson.startsAt))) ||
      value.entries.some(e => !e || !validId(e.studentId) || !validText(e.studentNumber, 40) || !validText(e.name) || !Object.hasOwn(ATTENDANCE_STATUSES, e.status) || e.leaveApproved!=null&&(typeof e.leaveApproved!=='boolean'||e.leaveApproved&&e.status!=='EXCUSED')) ||
      new Set(value.entries.map(e => e.studentId)).size !== value.entries.length)
    throw new Error('点名名单响应异常，未覆盖已有内容')
  if (value.plannedPeriods!=null && (!Number.isInteger(value.plannedPeriods)||value.plannedPeriods<1||value.plannedPeriods>12) ||
      value.entries.some(e=>e.absencePeriods!=null&&(e.status!=='ABSENT'||!Number.isInteger(e.absencePeriods)||e.absencePeriods<1||e.absencePeriods>11) ||
        e.classId!=null&&(!validId(e.classId)||!validText(e.className))))
    throw new Error('点名课时或班级响应异常，请重新读取')
  if (value.entries.some(entry => entry.currentCheckIn != null
    && (typeof entry.currentCheckIn !== 'boolean' || entry.currentCheckIn && (entry.status !== 'ON_TIME' || value.lesson.cancelled)))) {
    throw new Error('签到来源响应异常，请重新读取')
  }
  if (value.entries.some(entry => entry.deviceReviewPending != null
    && (typeof entry.deviceReviewPending !== 'boolean'
      || entry.deviceReviewPending && (entry.status !== 'UNKNOWN' || value.lesson.cancelled)))) {
    throw new Error('设备核验状态响应异常，请重新读取')
  }
  if (value.entries.some(entry => entry.offlineLeaveState != null
    && (!Object.hasOwn(OFFLINE_LEAVE_LABELS, entry.offlineLeaveState) || entry.status !== 'EXCUSED' || entry.leaveApproved))) {
    throw new Error('线下请假状态响应异常，请重新读取')
  }
  return value
}
export function validatedDetailPage(value,id,page,search='') {
  const size=value?.size
  if (size!==50 && !(size===TEACHER_ROSTER_SIZE && page===0)) throw new Error('点名分页大小不正确')
  const detail=validatedDetail(value?.detail,id,size)
  if(value.page!==page || value.search!==search.trim() || !Number.isSafeInteger(value.total) || value.total<0 || value.total>TEACHER_ROSTER_SIZE || value.totalPages!==Math.ceil(value.total/size) || detail.entries.length!==Math.min(size,Math.max(0,value.total-page*size)) || (page>0 && page>=value.totalPages) || typeof detail.canMark!=='boolean' || typeof detail.canRecordAbsence!=='boolean')throw new Error('点名分页响应异常，未覆盖当前选择')
  return value
}
export function validatedLessonPage(value,page) {
  const integer=n=>Number.isSafeInteger(n)&&n>=0
  if(!value || value.page!==page || value.size!==50 || !integer(value.total) || value.total>10000000 || value.totalPages!==Math.ceil(value.total/50) || (page>0&&page>=value.totalPages) || !Array.isArray(value.items) || value.items.length!==Math.min(50,Math.max(0,value.total-page*50)) || new Set(value.items.map(l=>l?.id)).size!==value.items.length)
    throw new Error('课程分页响应异常，未返回不完整列表')
  value.items.forEach(validatedLesson)
  const counts=value.summary?.counts
  if(!counts || !['unknown','onTime','late','absent','excused','earlyLeave'].every(k=>integer(counts[k])) || Object.values(counts).some(n=>!integer(n)) || Object.values(counts).reduce((a,b)=>a+b,0)>value.total*2000 || !integer(value.summary.absentStudents) || value.summary.absentStudents>counts.absent || !['planned','today','conflicts'].every(k=>integer(value[k])&&value[k]<=value.total) || value.today>value.planned || !Array.isArray(value.conflictIds) || new Set(value.conflictIds).size!==value.conflictIds.length || value.conflictIds.some(id=>!value.items.some(l=>l.id===id)))
    throw new Error('完整范围统计响应异常，未用当前页冒充汇总')
  return value
}
/** The school day and reminder window come from the server, never the device calendar. */
export function validatedTeacherDay(value,page=0) {
  if(!value || !/^\d{4}-\d{2}-\d{2}$/.test(value.date) || !validTime(value.serverNow) || chinaDate(new Date(value.serverNow))!==value.date || !Array.isArray(value.reminders) || value.reminders.length>500)
    throw new Error('今日课程响应异常')
  validatedLessonPage(value.page,page)
  const now=Date.parse(value.serverNow)
  const today=l=>chinaDate(new Date(l.startsAt))===value.date
  if(value.page.items.some(l=>!today(l)) || new Set(value.reminders.map(l=>l?.id)).size!==value.reminders.length)
    throw new Error('今日课程范围异常')
  value.reminders.forEach(l=>{
    validatedLesson(l)
    if(!today(l)||l.cancelled||l.finalized||Date.parse(l.startsAt)<=now||Date.parse(l.startsAt)>now+600000)throw new Error('课前提醒时间异常')
  })
  return value
}
export const isMyDayQuestion = text => typeof text === 'string' && text.length <= 100 &&
  /(?:我|我的).*(?:今天|明天).*(?:课|上课|教室|老师)|(?:今天|明天).*(?:我|我的).*(?:课|上课|教室|老师)/.test(text)
export function teachingClock(value) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', hour: '2-digit', minute: '2-digit', hour12: false }).format(new Date(value))
}
export function teachingDate(value) {
  return new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', month: 'numeric', day: 'numeric', weekday: 'short' }).format(new Date(value))
}
export function rollCallProgress(detail, marks) {
  const entries=detail?.entries || []
  let changed=0,pending=0,unknownDelta=0
  for(const entry of entries) {
    const status=Object.hasOwn(marks,entry.studentId)?marks[entry.studentId]:entry.status
    if(status!==entry.status)changed++
    if(status==='UNKNOWN')pending++
    unknownDelta+=Number(status==='UNKNOWN')-Number(entry.status==='UNKNOWN')
  }
  return {total:entries.length,recorded:entries.length-pending,pending,changed,
    remaining:Math.max(0,(detail?.lesson.counts.unknown || 0)+unknownDelta)}
}
export function validateMarkReceipt(detail, before, payload) {
  const rows = new Map(detail.entries.map(entry => [entry.studentId,entry]))
  if(!Array.isArray(payload.marks) || ![payload.revision,payload.revision+1].includes(detail.lesson.revision) ||
    (payload.confirmUnchanged && detail.lesson.revision !== payload.revision+1) ||
    detail.lesson.cancelled || (payload.finish && !detail.lesson.finalized) ||
    detail.entries.length!==before.entries.length ||
    before.entries.some(entry=>rows.get(entry.studentId)?.studentNumber!==entry.studentNumber) ||
    payload.marks.some(mark=>!sameAttendanceMark(rows.get(mark.studentId),mark)))
    throw new Error('点名回执与提交的名单或状态不一致；先重新核对，不要重复提交')
}
// Requests and results share an account boundary. No localStorage or credential access.
export function createTeachingResource({ owner, readAccess, readLessons, readLessonsPage, readTeacherDay, readDetail, readDetailPage, save, savePage, state }) {
  let generation = 0, controller, pollController
  function reset() {
    generation++; controller?.abort();pollController?.abort()
    Object.assign(state, { access: null, lessons: [], lessonPage:null, lessonQuery:null, teacherDay:null, summaryStale:false, detail: null, rosterPage:null, loading: false, saving: false, writeBlocked:false, error: '' })
  }
  function operation() {
    controller?.abort();pollController?.abort(); controller = new AbortController()
    const revision = ++generation, principal = owner(), signal = controller.signal
    return { signal, current: () => !!principal && owner() === principal && generation === revision && !signal.aborted }
  }
  async function readPage(query,signal,{rollover=false}={}) {
    if(readTeacherDay && query.view==='TEACHER') {
      const period=query.teacherPeriod||'TODAY',todayOnly=period==='TODAY'
      const response=await readTeacherDay(signal,todayOnly?query.page:0,todayOnly?query.search:'')
      const day=validatedTeacherDay(response.data,todayOnly?query.page:0)
      let from=query.from,to=query.to
      if(rollover&&period==='FUTURE'&&from&&from<=day.date){from=addDays(day.date,1);if(to<from)to=addDays(from,29)}
      const range=teacherPeriodRange(period,day.date,from,to)
      if(todayOnly)return {page:day.page,day,query:{...query,...range,teacherPeriod:period}}
      const result=await readLessonsPage(query.view,range.from,range.to,signal,query.page,query.search)
      const page=validatedLessonPage(result.data,query.page)
      if(page.items.some(l=>{const date=chinaDate(new Date(l.startsAt));return date<range.from||date>range.to}))throw new Error('课程日期超出查询范围')
      return {page,day,query:{...query,...range,teacherPeriod:period}}
    }
    const response=await readLessonsPage(query.view,query.from,query.to,signal,query.page,query.search)
    return {page:validatedLessonPage(response.data,query.page),day:null,query}
  }
  function applyPage(result){state.lessonPage=result.page;state.lessons=result.page.items;state.teacherDay=result.day;state.lessonQuery=result.query}
  async function readRoster(id, view, page, search, signal) {
    const { data } = await (readDetailPage ? readDetailPage(id, view, page, search.trim(), signal) : readDetail(id, view, signal))
    const rosterPage = readDetailPage ? validatedDetailPage(data, id, page, search) : null
    return { rosterPage, detail: rosterPage?.detail ?? validatedDetail(data, id) }
  }
  async function refreshSelectedRoster(view, unlocked, minimumRevision = 0) {
    const principal = owner(), turn = generation
    const previous = state.detail, page = state.rosterPage
    const idle = () => !state.loading && !state.saving && !state.writeBlocked && unlocked()
    if (!principal || !previous || !idle()) return false
    pollController?.abort()
    pollController = new AbortController()
    const { signal } = pollController
    const current = () => !signal.aborted && owner() === principal && generation === turn && idle()
      && state.detail === previous && state.rosterPage === page
    try {
      const next = await readRoster(previous.lesson.id, view, page?.page ?? 0, page?.search ?? '', signal)
      if (!current() || next.detail.lesson.revision < Math.max(previous.lesson.revision, minimumRevision)) return false
      state.detail = next.detail
      state.rosterPage = next.rosterPage
      state.error = ''
      return true
    } catch (error) {
      if (current() && [401, 403, 404].includes(error.response?.status)) {
        state.detail = null
        state.rosterPage = null
        state.error = '这节课已无法点名，请重新选择任课课程。'
      }
      return false
    }
  }
  async function refreshTeacherDay(unlocked=()=>true){
    const query=state.lessonQuery,principal=owner(),turn=generation
    if(!readTeacherDay||query?.view!=='TEACHER'||state.loading||state.saving||!principal||!unlocked())return false
    pollController?.abort();pollController=new AbortController();const signal=pollController.signal
    const current=()=>!signal.aborted&&turn===generation&&principal===owner()&&unlocked()
    try{
      let result
      try{result=await readPage(query,signal,{rollover:true})}catch(error){
        // A new day may have fewer pages. Read its first page once, without retrying any write.
        if(error.response?.status!==400||query.page===0||!current())throw error
        result=await readPage({...query,page:0},signal,{rollover:true})
      }
      if(!current())return false
      let roster,detail
      const changedDay=state.teacherDay?.date!==result.day.date,id=state.detail?.lesson.id,q=state.rosterPage
      const clearDetail=changedDay&&(query.teacherPeriod||'TODAY')==='TODAY'
      if(!clearDetail&&id&&!state.writeBlocked){
        try{
          const response=await(readDetailPage?readDetailPage(id,'TEACHER',q?.page||0,q?.search||'',signal):readDetail(id,'TEACHER',signal))
          roster=readDetailPage?validatedDetailPage(response.data,id,q?.page||0,q?.search||''):null
          detail=roster?roster.detail:validatedDetail(response.data,id)
        }catch(error){if(![403,404].includes(error.response?.status))throw error;detail=null;roster=null}
      }
      if(!current())return false
      if(clearDetail){state.detail=null;state.rosterPage=null}
      else if(detail!==undefined){state.detail=detail;state.rosterPage=roster}
      applyPage(result);return true
    }catch(error){
      if(current()&&[401,403].includes(error.response?.status)){
        state.lessons=[];state.lessonPage=null;state.teacherDay=null;state.detail=null;state.rosterPage=null
        state.error='任课权限已变化，请重新读取'
      }
      return false
    }
  }
  async function load(view, from, to, page=0, search='', {requireView=false,teacherPeriod='TODAY',studentRange=null,teacherLessonId=null}={}) {
    const op = operation(); state.loading = true; state.error = ''; state.detail = null;state.rosterPage=null;state.writeBlocked=false
    // Never leave an earlier scope visible after changing view/date/account.
    state.lessons = [];state.lessonPage=null;state.lessonQuery=null;state.teacherDay=null;state.summaryStale=false
    try {
      if(!Number.isSafeInteger(page)||page<0||!validText(search,100))throw new Error('课程页码或搜索内容无效')
      const { data: access } = await readAccess(op.signal)
      if (!op.current()) return
      if (!access || typeof access.enabled !== 'boolean' || !Array.isArray(access.views) || access.views.some(v => !Object.hasOwn(TEACHING_VIEWS, v))) throw new Error('教学权限响应异常')
      state.access = access
      if (!access.enabled || !access.views.length) return
      if(requireView && !access.views.includes(view))throw new Error('当前账号没有已确认的任课权限，未读取学生视图冒充点名名单；请联系管理员核对教师身份及课程绑定。')
      const selected = access.views.includes(view) ? view : readTeacherDay ? ['SECRETARY','COUNSELOR','TEACHER','STUDENT'].find(role=>access.views.includes(role)) : access.views[0]
      const range=selected==='STUDENT'&&studentRange?studentRange:{from,to}
      const query={view:selected,...range,page,search:search.trim(),...(selected==='TEACHER'?{teacherPeriod}:{})}
      if (selected === 'TEACHER' && readLessonsPage && validId(teacherLessonId)) {
        const [lessons, roster] = await Promise.allSettled([
          readPage(query, op.signal),
          readRoster(teacherLessonId, selected, 0, '', op.signal),
        ])
        if (!op.current()) return
        if ([lessons, roster].some(result => result.status === 'rejected' && [401, 403].includes(result.reason?.response?.status))) {
          state.access = null
          state.error = '任课权限已变化，请重新读取'
          return
        }
        if (lessons.status === 'fulfilled') applyPage(lessons.value)
        if (roster.status === 'fulfilled') {
          let latestRoster = roster.value
          const listing = state.lessons.find(lesson => lesson.id === teacherLessonId)
          if (listing && listing.revision > latestRoster.detail.lesson.revision) {
            latestRoster = await readRoster(teacherLessonId, selected, 0, '', op.signal)
            if (!op.current()) return
            if (latestRoster.detail.lesson.revision < listing.revision) throw new Error('名单刚更新，请重新读取')
          }
          Object.assign(state, latestRoster)
          if (lessons.status === 'rejected') state.error = '课程列表暂时没读到，当前名单已加载'
        } else {
          state.error = roster.reason?.response?.data?.message || roster.reason?.message || '名单读取失败，请重试'
        }
        return selected
      }
      const result=readLessonsPage?await readPage(query,op.signal):await readLessons(selected,range.from,range.to,op.signal)
      if (!op.current()) return
      if(readLessonsPage) {
        applyPage(result)
      } else {
        const {data}=result
        if (!Array.isArray(data) || data.length > 500 || new Set(data.map(l => l?.id)).size !== data.length) throw new Error('课程列表响应异常')
        state.lessons = data.map(validatedLesson)
      }
      return selected
    } catch (failure) {
      if (op.current()) state.error = failure.response?.status === 404 ? '当前后端还未加载教学模块。需要先完成迁移和新版本启用；个人课表不受影响。' : failure.response?.data?.message || failure.message || '读取失败，请重试'
    } finally { if (op.current()) state.loading = false }
  }
  async function select(id, view, page=0, search='') {
    const op = operation(); state.loading = true; state.error = ''; state.detail = null;state.rosterPage=null;state.writeBlocked=false
    try {
      const roster = await readRoster(id, view, page, search, op.signal)
      if (op.current()) Object.assign(state, roster)
    } catch (failure) {
      if (op.current()) state.error = failure.response?.data?.message || failure.message || '名单读取失败，请重试'
    } finally { if (op.current()) state.loading = false }
  }
  async function saveMarks(id, payload) {
    if (state.saving || state.writeBlocked || !state.detail || state.detail.lesson.id !== id) return false
    const op = operation(); state.saving = true; state.error = ''
    const query=state.rosterPage,before=state.detail
    try {
      const { data } = await (savePage && query?savePage(id,payload,query.page,query.search,op.signal):save(id, payload, op.signal))
      if (!op.current()) return false
      const next=savePage && query?validatedDetailPage(data,id,query.page,query.search):null
      const detail=next?next.detail:validatedDetail(data,id)
      validateMarkReceipt(detail,before,payload)
      state.detail=detail;if(next)state.rosterPage=next
      state.lessons = state.lessons.map(l => l.id === id ? state.detail.lesson : l)
      if(readLessonsPage&&state.lessonQuery) {
        // A lesson delta cannot derive distinct absent people across other pages. Refresh the actual scope.
        state.summaryStale=true
        const q=state.lessonQuery
        try {
          const result=await readPage(q,op.signal)
          if(!op.current())return false
          const refreshed=result.page
          if(refreshed.items.some(l=>l.id===id&&l.revision<detail.lesson.revision))throw new Error('课程统计版本未更新')
          applyPage(result);state.summaryStale=false
        } catch(failure) {
          if(!op.current())return false
          state.error=`点名已保存，完整统计未刷新：${failure.response?.data?.message||failure.message||'连接失败'}。请重新读取，不要重复提交。`
        }
      }
      return true
    } catch (failure) {
      if (op.current()) {
        const status=failure.response?.status
        state.writeBlocked=status===409 || !status || status>=500
        state.error=status===409
          ? '考勤已在另一页面更新。你的选择已保留，请重新读取后核对；不会自动覆盖或重发。'
          : state.writeBlocked
            ? `${failure.response?.data?.message || failure.message || '连接中断'}。保存结果尚未确认，你的选择已保留；先重新核对，不要重复提交。`
            : failure.response?.data?.message || failure.message || '保存失败，你的选择已保留'
      }
      return false
    } finally { if (op.current()) state.saving = false }
  }
  async function refreshAfterCorrection(id,view){
    if(state.loading||state.saving||state.writeBlocked||state.detail?.lesson.id!==id)return false
    const op=operation(),query=state.rosterPage,applied=state.lessonQuery;state.loading=true;state.error='';state.summaryStale=true
    try{
      const result=await(readDetailPage?readDetailPage(id,view,query?.page||0,query?.search||'',op.signal):readDetail(id,view,op.signal))
      if(!op.current())return false
      const next=readDetailPage?validatedDetailPage(result.data,id,query?.page||0,query?.search||''):null
      const detail=next?next.detail:validatedDetail(result.data,id)
      // Keep the same component mounted: other completed forms and the open history stay in place.
      state.detail=detail;if(next)state.rosterPage=next
      state.lessons=state.lessons.map(lesson=>lesson.id===id?detail.lesson:lesson)
      if(readLessonsPage&&applied){
        const result=await readPage(applied,op.signal)
        if(!op.current())return false
        const page=result.page
        if(page.items.some(lesson=>lesson.id===id&&lesson.revision<detail.lesson.revision))throw new Error('统计版本尚未更新')
        applyPage(result)
      }
      state.summaryStale=false;return true
    }catch(error){if(op.current()){state.detail=null;state.rosterPage=null;state.error=error.response?.data?.message||error.message||'更正已处理，请重新读取名单'}return false}
    finally{if(op.current())state.loading=false}
  }
  return { reset, load, select, saveMarks,refreshAfterCorrection,refreshTeacherDay,refreshSelectedRoster,
    invalidateTeacherRefresh:()=>pollController?.abort() }
}
