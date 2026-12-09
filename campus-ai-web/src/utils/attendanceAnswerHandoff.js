// Query intent only, never result rows. The opaque URL expires with this page/session.
const lifetime = 30 * 60 * 1000
const entries = new Map()
const views = new Set(['STUDENT','TEACHER','COUNSELOR','SECRETARY','ADMIN'])
const records = new Set(['ATTENDANCE','LEAVE_REQUESTS','LEAVE_CANCEL_REQUESTS','ABSENCE_REPORT','ABSENCE_WARNINGS','LEAVE_HOURS_REPORT'])
const subjectFields = ['className','student','teacher','course']
const groupPrompts = {STUDENTS:'按学生列出考勤',CLASSES:'按班级列出结果',TEACHERS:'按教师列出结果',COURSES:'按课程列出结果',TREND:'每天的考勤',LESSONS:'按课次列出明细'}
const day = value => typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value) && Number.isFinite(Date.parse(value+'T00:00:00Z')) && new Date(value+'T00:00:00Z').toISOString().slice(0,10) === value
const copy = value => JSON.parse(JSON.stringify(value))
function valid(query, facts) {
  return query && views.has(query.view) && records.has(query.records) && facts?.view === query.view &&
    subjectFields.every(field => typeof query[field] === 'string' && query[field].length <= 200) &&
    day(facts.from) && day(facts.to) && facts.to >= facts.from && Date.parse(facts.to)-Date.parse(facts.from) <= 365*86400000
}
export function rememberAttendanceQuery(owner, facts, query, now=Date.now()) {
  if (!owner || !valid(query,facts)) return null
  for (const [key,entry] of entries) if (entry.owner !== owner || now-entry.createdAt >= lifetime) entries.delete(key)
  while (entries.size >= 20) entries.delete(entries.keys().next().value)
  const id=crypto.randomUUID()
  entries.set(id,{owner,createdAt:now,query:copy(query),filters:copy(facts.filters||{}),metrics:Array.isArray(facts.metrics)?[...facts.metrics]:[],from:facts.from,to:facts.to,semester:typeof facts.semester==='string'?facts.semester:''})
  return {path:'/zhongde-attendance',query:{view:query.view,answer:id}}
}
export function resolveAttendanceQuery(id,owner,now=Date.now()) {
  const entry=typeof id==='string'?entries.get(id):null
  if (!entry || entry.owner!==owner || now-entry.createdAt>=lifetime) {if(entry)entries.delete(id);return null}
  return copy(entry)
}
export function attendanceHandoffRequest(entry) {
  const labels={ABSENT:'旷课',LATE:'迟到',EARLY_LEAVE:'早退',ON_TIME:'按时',EXCUSED:'请假',UNKNOWN:'未点名'}
  const combined=entry.metrics.length>1?entry.metrics.map(metric=>labels[metric]).filter(Boolean).join('、'):''
  const group = attendanceHandoffGrouping(entry)
  const prompt = groupPrompts[group] || groupPrompts.LESSONS
  const question=entry.query.records==='ABSENCE_WARNINGS'?'下一档提醒':entry.query.records==='ABSENCE_REPORT'?'那旷课明细呢':entry.query.records==='LEAVE_HOURS_REPORT'?'那请假明细呢':`那${prompt}${combined ? `，${combined}` : ''}`
  return {question,from:entry.from,to:entry.to,semester:entry.semester,previous:copy(entry.query),previousDomain:'ATTENDANCE',previousPeriod:{from:entry.from,to:entry.to,semester:entry.semester||null},purpose:'READ'}
}
export function attendanceHandoffGrouping(entry) {
  return entry.query.records === 'ATTENDANCE' && groupPrompts[entry.query.grouping] ? entry.query.grouping : 'LESSONS'
}
export function attendanceHandoffHeading(result) {
  if (result.facts.type === 'LEAVE_REQUESTS') return result.facts.requestKind === 'LEAVE_CANCEL' ? '销假记录' : '请假记录'
  if (result.facts.type === 'ABSENCE_REPORT') return '旷课名单'
  if (result.facts.type === 'LEAVE_HOURS_REPORT') return '获批请假课时明细'
  if (result.facts.type === 'ABSENCE_WARNINGS') return '各门课旷课情况'
  return {STUDENTS:'学生名单',CLASSES:'班级统计',TEACHERS:'教师统计',COURSES:'课程统计',TREND:'每日统计',LESSONS:'课次明细'}[result.query.grouping] || '考勤明细'
}
export function matchesAttendanceHandoff(entry,result) {
  const actual=result?.query, expected=entry.query, facts=result?.facts
  const detailValid=expected.records==='ABSENCE_WARNINGS'?facts?.type==='ABSENCE_WARNINGS'&&Array.isArray(facts.warning?.courses):
    actual?.grouping===attendanceHandoffGrouping(entry)&&(['ABSENCE_REPORT','LEAVE_HOURS_REPORT'].includes(expected.records)?facts?.type===expected.records&&Array.isArray(facts.report?.items)&&JSON.stringify(facts.report.criteria??null)===JSON.stringify(expected.absenceCriteria??null):
      facts?.type===(expected.records.startsWith('LEAVE')?'LEAVE_REQUESTS':'ATTENDANCE')&&Array.isArray(facts?.rows))
  return Boolean(actual && facts && detailValid && !facts.stale && actual.view===expected.view && facts.view===expected.view &&
    subjectFields.every(field=>actual[field]===expected[field]) &&
    ['metric','leaveType','records','requestState'].every(field=>actual[field]===expected[field]) &&
    JSON.stringify(actual.absenceCriteria??null)===JSON.stringify(expected.absenceCriteria??null) &&
    Boolean(actual.countPeople)===Boolean(expected.countPeople) &&
    Object.entries(entry.filters).every(([key,value])=>facts.filters?.[key]===value) &&
    (!entry.metrics.length || JSON.stringify(facts.metrics)===JSON.stringify(entry.metrics)) &&
    facts.from===entry.from && facts.to===entry.to && (!entry.semester || facts.semester===entry.semester))
}
export function attendanceHandoffScope(entry) {
  return [entry.semester,entry.from===entry.to?entry.from:`${entry.from} — ${entry.to}`,
    ...subjectFields.map(field=>entry.filters[field==='className'?'class':field]||entry.query[field])].filter(Boolean).join(' · ')
}
