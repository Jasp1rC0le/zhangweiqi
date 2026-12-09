import { calendarRangeForText } from './scheduleIntent.js'
const topic = /考勤|出勤|缺勤|缺课|缺席|没来(?:上课)?|没到课|未到课|到课|谁(?:还)?没到|旷课|旷了|翘课|翘了|逃课|逃了|没去上课|迟到|晚到|早退|提前走|请假|请的假|事假|公假|病假|销假|点名|还没签[到名]|没签到|待审批|待审核|审批记录|审批状态|审批结果|审核结果/
const mutation = /申请请假|我要请假|帮我请假|批准|审批|审核|修改|改成|改为|删除|清空|登记|标记|补签|导出|下载|点名操作|(?:开始|帮我|我要|进行)点名/
const namedSemester = /20\d{2}\s*[-—–至]\s*20\d{2}\s*(?:学年\s*)?(?:[·・]\s*)?第?\s*[一二12]\s*学期/
const currentSemester = /本学期|这(?:一|个)?学期|整个学期|当前学期/
const previousSemester = /上(?:一|个)?学期/
const recentSemester = /最近(?:一个|的)?学期/
const colloquialAbsence = /旷了|翘课|翘了|逃课|逃了|没去上课|没来上课/
const attendanceStatus = /已(?:经)?(?:获批|批准|通过|批了)|已驳回|获批|批下来的?|批了没|批了吗|批没批|通过了吗|批准了吗|批准了没|是否批准|待审批|还没审批|未审批|尚未审批|还没审核|未审核|已审批|已审核|审批结果|审批状态|审批情况|审批记录|审核状态|审核情况/
const ratioThreshold = /(?:超过|大于|多于|超|>=|[≥>]|达到|至少|不低于|不少于|占了?|(?:旷课|缺课|缺勤|缺席|翘课|逃课|请假|病假|事假|公假)了?|[旷缺翘逃]了)\s*(?:(?:课程|该课(?:程)?)?总(?:课时|学时)(?:的)?)?\s*(?:\d{1,5}\s*[/⁄]\s*\d{1,5}(?![\d./])|(?:\d{1,5}|[一二两三四五六七八九十百]+)分之(?:\d{1,5}|[一二两三四五六七八九十百]+)|\d{1,3}(?:\.\d+)?\s*%|百分之[一二两三四五六七八九十百零点\d.]+)/
const hoursThreshold = /(?:至少|达到|满|不低于|不少于|超过|大于|多于|超|>=|[≥>]|[旷缺翘逃]了)\s*(?:\d+|[一二两三四五六七八九十百零]+)\s*(?:课时|学时)|(?:\d+|[一二两三四五六七八九十百零]+)\s*(?:课时|学时)(?:及)?以上/
const studentDetailFollowup = /^(?:那|再看)?(?:(?:他们|她们|这些人|那些人|这几个人|这几个学生|这些学生|那些学生)(?:都是谁|是谁|都有谁|的?(?:名字|姓名|名单))|(?:具体)?(?:是)?哪些(?:学生|同学|人))(?:呢|吗)?[?？。！!]*$/
const metricFollowup = /^(?:那)?(?:旷课|缺勤|缺课|迟到|早退|请假|病假|事假|公假|按时|未点名|待点名)(?:的)?(?:呢|怎么样)[?？。！!]*$/
export const attendanceDateFollowup = /^(?:那|再看|换成)?(?:今天|昨天|前天|明天|本周|这周|上周|下周|本月|上月|上个月|本学期|这(?:个|一)?学期|上(?:个|一)?学期|\d{1,2}月\d{1,2}[日号]?)[呢吗?？。！!]*$/
export function absenceDateText(text) {
  return text.normalize('NFKC').replaceAll(new RegExp(ratioThreshold, 'g'), '')
}

export function absenceStatisticsDateText(text, semester) {
  text = text.normalize('NFKC')
  const requested = text.match(namedSemester)?.[0]
  const key = value => value.replace('第一','1').replace('第二','2').replace(/\D/g,'')
  if (previousSemester.test(text) || requested && key(requested) !== key(semester)) return null
  return absenceDateText(requested ? text.replace(requested, '') : text.replace(currentSemester, ''))
}

export function attendanceDates(text, options, defaultSemester = '') {
  text = text.normalize('NFKC')
  const named = text.match(namedSemester)?.[0]
  const current = named ? '' : text.match(currentSemester)?.[0]
  const past = named || current ? '' : text.match(previousSemester)?.[0]
  const recent = named || current || past ? '' : text.match(recentSemester)?.[0]
  const term = named || current || past || recent
  const semester = named || (current ? 'CURRENT' : past ? 'PREVIOUS' : recent ? 'RECENT' : '')
  const range = calendarRangeForText(absenceDateText(term ? text.replace(term, '') : text), { ...options, maxDays: 366 })
  if (range.clarification) return { from: null, to: null, semester: '', clarification: range.clarification }
  if (range.explicit) return { from: range.from, to: range.to, semester, clarification: '' }
  if (!term && range.inherited) return { from: range.from, to: range.to, semester: options.previous?.semester || '', clarification: '' }
  const inherited = semester || defaultSemester || options.previous?.semester || ''
  if (inherited) return { from: null, to: null, semester: inherited, clarification: '' }
  return { from: range.from, to: range.to, semester: '', clarification: '' }
}

export function previousAttendanceQuestion(messages, owner) {
  const last = [...messages].reverse().find(message => message.role === 'assistant')
  return last?.localAttendance && last.attendanceOwner === owner && last.attendanceContext ? last.attendanceContext : null
}
export function attendanceSubjectFollowup(text, previous) {
  if (!previous?.query || /图书馆|食堂|天气|成绩|绩点|GPA|工资|密码|网站|政策|制度|考试|宿舍|缴费|校历|活动|比赛|邮箱/.test(text)) return false
  return /^(?:那)?(?:换(?:成|到)?|只看|改查|再查)\s*(?:学号[:：]?\s*)?[\p{Script=Han}A-Za-z0-9·（）()-]{2,30}(?:呢|怎么样)?[?？。！!]*$/u.test(text) ||
    /^(?:那)?[\p{Script=Han}A-Za-z0-9·（）()-]{1,24}(?:老师|同学|教师|学生|班)(?:呢|怎么样)[?？。！!]*$/u.test(text) ||
    /^(?:那)?[\p{Script=Han}]{2,4}呢[?？。！!]*$/u.test(text)
}
export function attendanceQuestion(text, { today, previous = null } = {}) {
  if (typeof text !== 'string' || !text.trim() || text.length > 500) return null
  text = text.normalize('NFKC').trim()
  const readText=text.replaceAll(new RegExp(attendanceStatus,'g'),'')
  if (mutation.test(readText) || /制度|政策|规定|接口|代码|开发/.test(text)) return null
  const warningFollowup=previous?.query?.records==='ABSENCE_WARNINGS' && /^(?:那|还有)?(?:下一档|下一个提醒|下个提醒|还有多少|差几课时|哪(?:几|一)?门课(?:超过|超标|触发|达到)).*/.test(text)
  const continuation = previous && text.length <= 120 && (
    /^(?:那|再|换)?(?:按|分)(?:班级|班|人|老师|教师|课程|课次|天|周)(?:分别)?(?:统计|汇总|看|列|整理|比较)?[呢吗?？。！!]*$/.test(text) ||
    attendanceDateFollowup.test(text) ||
    /^(?:那(?:看|只看)?|再看)?(?:具体|分别|哪些|谁|哪几节|哪几次|明细|前[一二两三四五六七八九十\d]+(?:名|个)|(?:只)?看最多)(?:学生|老师|班级|人|课)?[呢吗?？。！!]*$/.test(text) ||
    ['LEAVE_REQUESTS','LEAVE_CANCEL_REQUESTS'].includes(previous.query?.records) && /^(?:那|现在)?(?:批了没|批了吗|批没批|通过了吗|批准了吗|批准了没|审批结果)(?:呢)?[?？。！!]*$/.test(text) ||
    warningFollowup || studentDetailFollowup.test(text) || metricFollowup.test(text) || attendanceSubjectFollowup(text,previous)
  )
  const institutionalRead=/(?:我负责|我带|我任教|所属|本|我们)(?:的)?(?:学院|班级|班)/.test(text)&&/记录|名单|统计|汇总/.test(text)&&!/成绩|绩点|学分|档案|课程安排|课表/.test(text)
  const threshold = (hoursThreshold.test(text) || ratioThreshold.test(text)) && (/旷课|缺勤|缺课|缺席|缺了|请假|病假|事假|公假/.test(text) || colloquialAbsence.test(text) || ['ABSENT','EXCUSED'].includes(previous?.query?.metric))
  if (!topic.test(text) && !continuation && !institutionalRead && !threshold) return null
  const priorDates = !threshold || continuation || /^(?:那|再|其中|只看)/.test(text) ? previous : null
  return { ...attendanceDates(text, { today, previous: priorDates }, 'CURRENT'), previous: previous?.query || null }
}

// Institutional data never falls through to public document retrieval or another user's private draft.
export function managedDataQuestion(text, {today, previous = null} = {}) {
  if(typeof text!=='string'||!text.trim()||text.length>500)return null
  text=text.normalize('NFKC').trim()
  if(topic.test(text)||mutation.test(text)||/制度|政策|规定|接口|代码|开发|成绩|绩点|学分|资格证|教师资格|招聘|应聘|职称评定|教学方法/.test(text))return null
  const namedTeacher=/[\p{Script=Han}A-Za-z0-9·]{1,24}(?:老师|教师)(?:的|今|明|后|昨|前|本|这|上|下|有|教|授|课|几|哪|什么)/u.test(text)
  const managed=namedTeacher||/学院|全院|全校|本校|院系|班级|我们班|本班|班上|班里|教学班|学生|学号|(?:[一二三四五六七八九十\d]+)班|我(?:负责|带的|教的|任教)|任课(?:教师|老师)|教师(?:名单|档案|人数)/.test(text)
  const calendar=/课表|课程表|课程安排|上课|教课|授课|哪些课(?!程)|什么课|啥课|上啥|几节课|教室|教学安排/.test(text)||namedTeacher&&/哪些课程|什么课程|啥课程/.test(text)
  const directory=/名单|名册|人数|多少|几位|几人|有哪些|什么人|谁|课程目录|任课档案|教师档案/.test(text)
  if(!managed||!calendar&&!directory)return null
  return {
    ...attendanceDates(text, { today, previous }, directory && !calendar ? 'CURRENT' : ''),
    previous: previous?.query || null,
  }
}

// This prepares a scoped candidate lookup. Text never executes a review.
export function attendanceReviewQuestion(text, options = {}) {
  if(typeof text!=='string'||!text.trim()||text.length>500)return null
  const value=text.normalize('NFKC').trim()
  if(attendanceStatus.test(value) || /谁批准/.test(value))return null
  const leave = /请假|事假|公假|病假|销假/.test(value)
  const continuingLeave = ['LEAVE_REQUESTS','LEAVE_CANCEL_REQUESTS'].includes(options.previous?.query?.records)
    && /^(?:那|就)?(?:请|帮我|我要|现在)?(?:批准|同意|驳回|拒绝|审批|审核|处理)(?:这|那|该)?(?:份|条|个)?申请[。！!？?]*$/.test(value)
  if ((!leave && !continuingLeave) || !/批准|同意|驳回|拒绝|审批|审核|处理/.test(value)
      || /制度|政策|规定|接口|代码|开发|怎么|如何|流程/.test(value)) return null
  return {
    ...attendanceDates(value, options, 'CURRENT'),
    previous: options.previous?.query || null,
    purpose: value.includes('销假') || continuingLeave && options.previous.query.records === 'LEAVE_CANCEL_REQUESTS' ? 'REVIEW_CANCEL' : 'REVIEW',
  }
}

export function leaveApplicationQuestion(text, {today} = {}) {
  if(typeof text!=='string'||!text.trim()||text.length>500)return null
  text=text.normalize('NFKC').trim()
  if(/审批|审核|批准|驳回|拒绝|记录|制度|政策|规定|怎么|如何|接口|代码|统计|多少|几次|情况|状态|结果|查询/.test(text))return null
  const asksAboutLeave = /(?:要不要|需不需要|是否需要).{0,24}(?:请|申请).{0,12}假|(?:请.{0,12}假|事假|公假|病假)(?:了|后)?[，,、\s]*(?:还(?:要|需要)|是否|能不能|可以(?!帮我)|会不会|算不算|就(?:能|可以|不用))/
  if (asksAboutLeave.test(text)) return null
  const shortcut = /^(?:申请|办理|提交|发起)?(?:请假|事假|公假|病假)(?:申请)?[。！!？?]*$/.test(text)
  const request = text.split(/[，,。；;\n]/).some(part => {
    const clause = part.trim()
    const completed = /(?:已(?:经)?|刚才|之前|上次)(?:[在向].{1,16}?)?(?:请|申请|提交).{0,16}假/.test(clause)
    return !completed && /(?:我.{0,30}(?:想|要|申请|办理|请)|^(?:想|打算|准备|申请|办理|提交|发起)).{0,20}假/.test(clause)
  })
  if (!shortcut && !request) return null
  const range=calendarRangeForText(text,{today,maxDays:31})
  const types=[['事假','PERSONAL'],['公假','OFFICIAL'],['病假','SICK']].filter(([word])=>text.includes(word))
  return {from:range.explicit?range.from:today,to:range.explicit?range.to:today,leaveType:types.length===1?types[0][1]:'',clarification:range.clarification||''}
}
