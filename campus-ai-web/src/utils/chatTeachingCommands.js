import { calendarDayLexeme, calendarRangeForText } from './scheduleIntent.js'
import { addDays } from './timetable.js'
import { CHECK_IN_METHOD_LABELS, checkInCourseName, checkInLessonId } from './checkInLink.js'

const lessonDate = /20\d{2}[-/.年]\d{1,2}[-/.月]\d{1,2}日?|\d{1,2}月\d{1,2}日|(?:下下周|下周|上周|本周|这周)(?:[一二三四五六日天])?|今天|今日|明天|明日|后天|昨天|昨日|前天|(?:周|星期)[一二三四五六日天]/g
const semesterName = /20\d{2}[-—–至]20\d{2}(?:学年)?\s*第?[一二12]学期/
const currentTerm = /本学期|这(?:一)?学期|整个学期|当前学期/
const quote = /[《“「"]([^》”」"]{1,100})[》”」"]/
const classToken = /[\d一二三四五六七八九十]{1,3}班/
const approvedLeave = /(?:已(?:经)?(?:获批|批准|审批)|获批)/
const checkInStatusQuestion = /(?:(?:有没有|有没|是否)(?:签到(?:成功)?|签上|签成功)(?:了)?|(?:还)?没(?:签到|签上)吗|(?:签到(?:成功|保存)?|签上|签成功)(?:了)?(?:吗|没有|没)|签了(?:吗|没有|没)|(?:课堂)?签到(?:结果|回执|状态))$/
const checkInAvailabilityQuestion = /(?:(?:还(?:能|可以|在|需要|要)|能不能|可不可以|能否|可以|能|需不需要|要不要)(?:课堂)?签到(?:了)?(?:吗|没|没有)?|(?:课堂)?签到(?:现在)?(?:还开着|还开放|已开放|开放)(?:了)?(?:吗|没有|没))$/
const openLessonsQuestion = /^(?:我(?:的)?\s*)?(?:(?:现在|今天|目前)\s*)?(?:还有|有没有|是否有|有)(?:可以|可|能|待)签到的(?:课程|课)(?:吗|没有|没)?$/
const teacherOpenedQuestion = /^(?:现在|这节课)?老师(?:现在|这节课)?(?:已(?:经)?)?(?:开|发起|开启|开始)(?:了)?(?:课堂)?签到(?:了)?(?:吗|没有|没)$/
const ownSubject = /^(?:我(?:本人|自己)?|本人|自己)(?:的)?\s*/
const currentCheckInLesson = /这(?:一)?节课|这堂课|本节课|当前(?:这)?节课|当前课次/
const otherCheckInSubject = /我们|我班|我(?:教|任课|任教|带班|带的班|负责)|本人任课|全班|全校|学院|班级|老师|教师|同学|同桌|室友|别人|[他她]的|谁|学号|人数/
const trimCheckInRecency = text => text.trim()
  .replace(/^(?:刚才|刚刚|现在|目前|这会儿?|此刻|眼下)(?:的)?\s*|\s*(?:刚才|刚刚|现在|目前|这会儿?|此刻|眼下)$/g, '')
  .trim()
const checkInDateParts = new RegExp(lessonDate.source
  + '|(?:最近|过去|近)[\\d一二两三四五六七八九十]+(?:个)?(?:天|日|周|星期)|本月|这个月|上个月|下个月|上月|下月|本学期|上学期|这学期', 'g')
const receiptDateParts = new RegExp(calendarDayLexeme + '|' + checkInDateParts.source, 'g')
const receiptTimeQuestion = /(?:(?:几点(?:钟)?|几时|什么时候)(?:签的|签到(?:成功)?的|签上的)|签到(?:的)?时间)$/

export function resolveChatTeachingCommand(input, { today, previousCheckIn, previousPersonalCheckIn, previousAttendance } = {}) {
  if (typeof input !== 'string' || !input.trim() || input.length > 500) return null
  const text = input.normalize('NFKC').trim()
  const lead = text.replace(/^(?:(?:请问|请|帮我|替我|给我|麻烦你?|我想要?|我要(?!不要)|我需要)\s*)+/, '')
  if (/^(?:别|不要|不用|不必|假如|如果|怎么|如何|为什么|什么是)/.test(lead)
      || /(?:接口|代码|制度|政策|规定|开发)(?:是什么|怎么|实现|$)/.test(text)) return null

  const command = lead.replace(/[。.!！?？~～]+$/, '').trimEnd()
  const courseReference = quote.exec(command)
  const courseName = checkInCourseName(courseReference?.[1])
  const progressText = courseReference ? command.replace(courseReference[0], '').trim() : command
  const progress = courseReference && (!courseName || quote.test(progressText))
    ? null : roundProgressQuestion(progressText, previousCheckIn, previousAttendance, courseName)
  if (progress) return progress
  const checkInEntry = /^(?:(打开|进入|去|发起|开始)(?:一下)?\s*)?(?:(课堂|上课|扫码|位置|手势|密码)?签到(?:一下)?|(?:课堂)?签到(?:入口|页面|页))$/.exec(command)
  if (checkInEntry) {
    const action = ['发起', '开始'].includes(checkInEntry[1]) ? 'START' : 'OPEN'
    const method = action === 'START' && Object.keys(CHECK_IN_METHOD_LABELS)
      .find(key => CHECK_IN_METHOD_LABELS[key] === checkInEntry[2] + '签到')
    return { workflow: 'CLASS_CHECK_IN', action, ...(method ? { method } : {}) }
  }
  const availability = checkInAvailabilityQuestion.exec(progressText)
  if (availability || openLessonsQuestion.test(progressText) || teacherOpenedQuestion.test(progressText)) {
    if (courseReference && (!courseName || quote.test(progressText))) return null
    const prefix = availability ? progressText.slice(0, availability.index).trim() : ''
    return studentCheckInAvailability(prefix, { today, courseName })
  }
  const personalFollowup = studentReceiptFollowup(progressText, { today, prior: previousPersonalCheckIn, courseReference, courseName })
  if (personalFollowup) return personalFollowup
  const ownCheckIn = studentCheckInQuestion(progressText, {
    today, courseReference, courseName, asksForSelf: /^(?:请)?(?:帮我|替我|给我)(?:查|看|核对|确认)/.test(text),
  })
  if (ownCheckIn) return ownCheckIn

  if (/^(?:核验|关联|绑定)(?:一下)?(?:我的|本人|自己的)?(?:学籍|教务身份)[。！!？?]*$/.test(lead))
    return { workflow: 'ACADEMIC_VERIFY' }
  if (/^(?:刷新|同步|更新|连接|导入)(?:一下)?(?:我的|本人|本学期)?(?:教务课表|学校课表|教务系统课表)[。！!？?]*$/.test(lead))
    return { workflow: 'ACADEMIC_SYNC' }

  const isCancellation = /销假/.test(lead) || /^(?:撤回|撤销|取消)/.test(lead)&&approvedLeave.test(lead)&&/请假/.test(lead)
  const isWithdrawal = /^(?:撤回|撤销|取消)/.test(lead) && /请假|销假/.test(lead)
  if (isWithdrawal || isCancellation && /^(?:销假|撤回|撤销|取消|申请|办理|查|看|审批|审核|批准|同意|驳回|处理)/.test(lead)) {
    const reading = /^(?:查|看)|记录|状态|结果|了吗|几条|几个|多少/.test(lead)
    const reviewer = /^(?:审批|审核|批准|同意|驳回|处理)/.test(lead)
    const range = calendarRangeForText(text, { today, maxDays: 366 })
    const action = reviewer ? 'REVIEW' : reading ? 'READ' : isWithdrawal && /撤回.{0,12}销假/.test(lead) ? 'WITHDRAW_CANCEL' : isCancellation ? 'CANCEL' : 'WITHDRAW'
    const target = quote.exec(text)?.[1] || /(?:批准|同意|驳回|处理)\s*([^\s，,。]{1,24}?)(?:的)?销假/.exec(lead)?.[1] || ''
    return {
      workflow:'LEAVE_MANAGE', action,
      view: action === 'REVIEW' ? 'COUNSELOR' : 'STUDENT',
      kind: isCancellation && ['REVIEW','READ','WITHDRAW_CANCEL'].includes(action) ? 'LEAVE_CANCEL' : 'LEAVE',
      state: action === 'CANCEL' ? 'APPROVED' : action === 'READ' ? 'ALL' : 'PENDING',
      from: range.explicit ? range.from : null, to: range.explicit ? range.to : null,
      search: target, clarification: range.clarification || '',
    }
  }

  const exporting = /导出|下载|生成/.test(lead) && /考勤|点名册/.test(lead)
  if (exporting && !/CSV|PDF|JSON/i.test(lead)) {
    const semester = semesterName.exec(text)?.[0] || (currentTerm.test(text) ? 'CURRENT' : '')
    const range = semester ? {} : calendarRangeForText(text, { today, maxDays: 366 })
    const selected = quote.exec(text)?.[1]
    const view = /本人考勤|我的考勤|我自己的考勤/.test(text) ? 'STUDENT'
      : /我教|我任教|我任课|本人任课/.test(text) ? 'TEACHER'
        : /我带的班|我带班|辅导员/.test(text) ? 'COUNSELOR'
          : /学院|书记/.test(text) ? 'SECRETARY' : ''
    const target = (selected || lead.replace(lessonDate,'').replace(semesterName,'').replace(currentTerm,'')
      .replace(/导出|下载|生成|Excel|xlsx|考勤记录|考勤表|考勤|点名册|我负责的|我带的班|我带班|我任课的|我任教的|我教的|我自己的|本人任课|本人|我的|学院|全班|整班|全部|一份|表格|的|[\s，,。！!？?]/gi,'')).trim()
    return {
      workflow:'ATTENDANCE_EXPORT',view,semester,
      from:range.explicit ? range.from : addDays(today,-6), to:range.explicit ? range.to : today,
      className: target.endsWith('班') ? target.slice(0,100) : '',
      courseName: target.endsWith('班') ? '' : target.slice(0,100),
      clarification:range.clarification || '',
    }
  }

  const bulk = /(?:全班|剩余|所有|全部|待点名)/.test(lead) && /(?:记|标|设|登记)(?:为|成)?(?:按时|出勤)/.test(lead)
  if ((!/点名/.test(lead) && !bulk) || /点名记录|有没有点名|谁点名|还没点名|未点名的|几个人|人数|点名情况|导出|下载/.test(lead)
      || (!bulk && !/^(?:打开|开始|进行|点名|给|为|今|明|昨|本周|上周|《)/.test(lead))) return null
  const range = calendarRangeForText(text, { today, maxDays: 31 })
  const named = quote.exec(text)?.[1]
  const rawTarget = bulk ? /(?:把|将)(.{1,60}?)(?:全班|剩余|所有|全部|待点名)/.exec(lead)?.[1]
    : /(?:给|为)?(?:今天|今日|明天|昨天)?的?(.+?)点名/.exec(lead)?.[1]
  const target = named || rawTarget?.replace(lessonDate,'').replace(/^(?:打开|开始|进行|给|为|的)+/,'').replace(/(?:课程|课)$/,'').trim() || ''
  const generic = /^(?:这节|本节|下一节|全班|整班|课程|那节|名单)$/
  return {
    workflow:'ROLL_CALL_INLINE',from:range.explicit ? range.from : today,to:range.explicit ? range.to : today,
    search:(generic.test(target)?'':target || classToken.exec(text)?.[0] || '').slice(0,100),bulk,
    clarification:range.clarification || '',
  }
}

function studentReceiptFollowup(text, { today, prior, courseReference, courseName }) {
  if (!prior || courseReference && (!courseName || quote.test(text))) return null
  const clean = text.replace(/[\s，,]/g, '')
  const continuation = /^(?:那么|那|再(?:查|核对|看看)(?:一下|下)?)/.exec(clean)
  const body = clean.slice(continuation?.[0].length || 0).replace(/[呢吧]$/, '')
  const timeQuery = receiptTimeQuestion.test(body)
  const recheck = continuation?.[0].startsWith('再') && /^(?:本节课|这节课|签到(?:结果|回执|状态))?$/.test(body)
  const scope = body.replace(ownSubject, '').replace(/^(?:本节课|这节课)(?=几时|几点|什么时候|签到时间)/, '')
    .replace(receiptTimeQuestion, '').replace(checkInStatusQuestion, '').replace(/的$/, '')
  const withoutDates = scope.replace(receiptDateParts, '')
  const hasDate = withoutDates !== scope && !withoutDates.replace(/[到至—–~和与及、-]/g, '')
  if (!continuation && !timeQuery && !/[呢吧]$/.test(clean) && !(hasDate && scope === body)) return null
  if (!hasDate && !recheck && (scope || !timeQuery && !courseName)) return null

  const target = prior.selected
  const base = { from: target?.date || prior.from || today, to: target?.date || prior.to || today }
  const span = hasDate ? calendarRangeForText(scope, { today, previous: base }) : base
  const command = { workflow: 'CLASS_CHECK_IN', action: 'STATUS' }
  if (span.clarification || hasDate && !span.explicit)
    return { ...command, clarification: span.clarification || '请说要核对的签到日期。' }
  const lessonId = !hasDate && !courseName ? checkInLessonId(target?.lessonId) : ''
  return {
    ...command,
    ...(lessonId ? { lessonId } : {}),
    personalReceipt: {
      from: span.from, to: span.to, current: false,
      courseName: courseName || checkInCourseName(target?.courseName || prior.courseName),
    },
  }
}

function studentCheckInAvailability(prefix, { today, courseName }) {
  if (otherCheckInSubject.test(prefix)) return null
  const scope = prefix.replace(/^(?:那(?:么)?\s*)?/, '')
    .replace(/^(?:查(?:看|询)?|核对|确认|看)(?:一下|下|看)?\s*/, '')
  const withoutDates = scope.replace(checkInDateParts, '').trim()
  const command = { workflow: 'CLASS_CHECK_IN', action: 'AVAILABILITY' }
  if (scope !== withoutDates) {
    const range = calendarRangeForText(scope, { today, maxDays: 31 })
    if (range.clarification) return { ...command, clarification: range.clarification }
    if (!range.explicit || range.from !== today || range.to !== today) return {
      ...command, clarification: '签到页显示当前开放的轮次。指定日期的签到结果可以在本人考勤核对。',
    }
  }
  const rest = trimCheckInRecency(withoutDates.replace(ownSubject, '').replace(currentCheckInLesson, '')
    .replace(/(?:我|本人|自己)(?:的)?$/, '').replace(/^[\s的]+|[\s的]+$/g, ''))
  if (courseName && rest && !/^(?:课|课程)$/.test(rest)) return null
  if (!courseName && rest) {
    const unquotedCourse = ownSubject.test(withoutDates) || /(?:课程|课)$/.test(rest)
    if (!unquotedCourse || /[，,、?？]|上午|下午|晚上/.test(rest)) return null
  }
  const target = courseName || checkInCourseName(rest.replace(/(?:课程|课)$/, ''))
  return { ...command, ...(target ? { courseName: target } : {}) }
}

function studentCheckInQuestion(text, { today, courseReference, courseName, asksForSelf }) {
  if (courseReference && (!courseName || quote.test(text))) return null
  const question = text.replace(/^(?:查(?:看|询)?|核对|确认|看)(?:一下|下|看)?\s*/, '')
  const match = checkInStatusQuestion.exec(question)
  if (!match) return null
  const prefix = question.slice(0, match.index).trim()
  if (otherCheckInSubject.test(prefix)) return null

  const current = currentCheckInLesson.test(prefix)
  const withoutDates = prefix.replace(checkInDateParts, '').trim()
  const self = asksForSelf || ownSubject.test(prefix) || ownSubject.test(withoutDates) || /(?:我|本人|自己)(?:的)?$/.test(withoutDates)
  const rest = trimCheckInRecency(withoutDates.replace(ownSubject, '').replace(currentCheckInLesson, '')
    .replace(/(?:我|本人|自己)(?:的)?$/, '').replace(/^[\s的到至—–~-]+|[\s的]+$/g, ''))
  if (courseReference && (!self || (rest && !/^(?:上了?|课程|课)$/.test(rest)))) return null
  if (rest && !courseReference && (!self || /[，,、?？]|上午|下午|晚上/.test(rest))) return null
  const course = courseName || checkInCourseName(rest.replace(/(?:课程|课)$/, ''))
  if (rest && !course && !courseReference) return null

  const command = { workflow: 'CLASS_CHECK_IN', action: 'STATUS' }
  const scopeText = prefix.replace(ownSubject, '')
  const hasDate = scopeText.replace(checkInDateParts, '') !== scopeText
  if (!current && !course && !hasDate) return command
  const range = calendarRangeForText(scopeText, { today, maxDays: 31 })
  if (range.clarification) return { ...command, clarification: range.clarification }
  if (current && range.explicit && (range.from !== today || range.to !== today))
    return { ...command, clarification: '历史签到请指定日期和课名。' }
  return {
    ...command,
    personalReceipt: {
      from: range.explicit ? range.from : today,
      to: range.explicit ? range.to : today,
      current,
      courseName: course,
    },
  }
}

function roundProgressQuestion(command, previous, previousAttendance, courseName) {
  const text = command.replace(/\s/g, '').replace(/^(?:查(?:看)?|核对|看)(?:一下|下|看)?/, '').replace(/[呢呀啊了吗]+$/, '')
  const lessonId = checkInLessonId(previous?.lessonId)
  const followup = lessonId && text.startsWith('那')
  const round = /^(?:那)?(本轮|这(?:一)?轮|当前(?:这)?轮|这一场|上一轮|上轮|前一轮)(?:的)?(.*)$/.exec(text)
  let focus
  if (round && (/^(?:签到(?:人数|进度|情况|结果)|(?:已(?:经)?|有)?签(?:到)?(?:了)?(?:多少|几)(?:个人|个|人|位)?|有(?:多少|几)(?:个人|个|人|位)?签到)$/.test(round[2])
    || (!round[2] && (lessonId || courseName)))) {
    focus = /上|前/.test(round[1]) ? 'PREVIOUS' : 'CURRENT'
  } else if ((courseName || !previousAttendance || /^(?:那)?(?:这节课|这堂课|本节课|当前课次)/.test(text))
    && /^(?:那)?(?:(?:这节课|这堂课|本节课|当前课次)(?:的)?)?(?:(?:还)?有谁(?:还)?(?:没点名|未点名|待点名|没登记|未登记)|(?:待点名|未点名)(?:的)?(?:学生|同学|名单))$/.test(text)) {
    focus = 'PENDING'
  } else if (lessonId && previous.focus !== 'PREVIOUS' && /^(?:那)?(?:还有谁|还剩谁)$/.test(text)) {
    focus = 'PENDING'
  }
  if (!focus) return null
  const reuseLesson = lessonId && (followup || focus === 'PREVIOUS' || /^(?:还有谁|还剩谁)$/.test(text))
  return { workflow: 'CLASS_CHECK_IN', action: 'STATUS', focus,
    ...(courseName ? { courseName } : reuseLesson ? { lessonId } : {}) }
}

export function resolveAttendanceExportPreset(intent, catalog) {
  const normalized = value => String(value || '').normalize('NFKC').toLowerCase().replace(/\s+/g,'')
  const termKey = value => normalized(value).replace(/第一/g,'1').replace(/第二/g,'2').replace(/\D/g,'')
  const match = (list, name) => {
    if (!name) return ''
    const target = normalized(name)
    const exact = list.filter(item => normalized(item.name) === target)
    const options = exact.length ? exact : list.filter(item => normalized(item.name).includes(target))
    return options.length === 1 ? options[0].id : ''
  }
  const semester = intent.semester === 'CURRENT' ? catalog.currentSemester
    : intent.semester ? catalog.semesters.find(term => termKey(term.name) === termKey(intent.semester))?.name || '' : ''
  const courses = semester ? catalog.courses.filter(course=>course.semester===semester) : catalog.courses
  const courseId = match(courses,intent.courseName), classId = match(catalog.classes,intent.className)
  const missing = []
  if (intent.semester&&!semester) missing.push('学期')
  if (intent.courseName&&!courseId) missing.push('课程')
  if (intent.className&&!classId) missing.push('班级')
  return {semester,courseId,classId,missing}
}

export const containsAcademicCredential = text =>
  /(?:教务密码|登录密码|验证码)(?:\s*(?:是|为|[:：=])\s*(?!(?:多少|什么|啥)[\s?？。!！吗呢]*$)\S+|\s+[A-Z0-9][^\s，,。]{2,})|(?:教务账号|学号)\s*(?:是|为|[:：=])?\s*[A-Z0-9_.@-]{3,}[^\n]{0,40}(?:\bpassword\b|密码)\s*(?:是|为|[:：=])?\s*\S+/i.test(text)

export const containsCheckInCredential = text =>
  /(?:签到密码|密码签到)\s*(?:是|为|[:=])?\s*[0-9]{6}(?![0-9])|#checkin=[a-f0-9-]{36}\.[a-f0-9-]{36}\.[A-Za-z0-9_-]{43}/.test(text.normalize('NFKC'))
