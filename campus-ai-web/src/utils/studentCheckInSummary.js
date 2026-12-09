import { checkInLessonId, matchingCheckInCourses, studentAttendanceUrl } from './checkInLink.js'
import { validDeviceReview } from './deviceReview.js'
import { ATTENDANCE_STATUSES, rollCallWindow, teachingClock, teachingDate } from './teaching.js'
import { chinaDate } from './timetable.js'

export const studentStatusText = { ON_TIME: '已到课', LATE: '已记迟到', EARLY_LEAVE: '已记早退', ABSENT: '已记旷课', EXCUSED: '请假已获批' }

export function validCurrentCheckIn(value, status) {
  return value === undefined || (typeof value === 'boolean' && (!value || status === 'ON_TIME'))
}

export const isCurrentStudentCheckIn = (status, current) => status === 'ON_TIME' && current !== false

export function studentReceiptTitle({ status, currentCheckIn }) {
  if (status === 'ON_TIME' && currentCheckIn !== undefined)
    return currentCheckIn ? '签到已保存' : '已登记到课'
  return studentStatusText[status] ?? '当前待点名'
}

export function studentCheckInChoiceStatus(lesson, now) {
  if (lesson.status !== 'UNKNOWN') return studentReceiptTitle(lesson)
  if (lesson.browserReserved === true) return '本轮请换用设备'
  if (lesson.deviceReviewComplete === true) return '设备已核验，待签到'
  if (!lesson.deviceReviewCode) return '待签到'
  return Date.parse(lesson.deviceReviewExpiresAt) <= now ? '核验码已过期' : '待老师核验'
}

export function validatedStudentCheckInReceipt(data, lessonId, roundEndsAt) {
  if (!checkInLessonId(lessonId) || data?.lessonId !== lessonId || typeof data.status !== 'string' || typeof data.recorded !== 'boolean'
      || !validCurrentCheckIn(data.currentCheckIn, data.status)
      || data.recorded && (data.status !== 'ON_TIME' || data.currentCheckIn === false)) {
    throw new Error('签到回执不完整')
  }
  if (data.status === 'UNKNOWN') {
    if (data.deviceReviewCode == null || !validDeviceReview(data, 'UNKNOWN', roundEndsAt))
      throw new Error('设备核验回执读取不完整')
  } else if (!Object.hasOwn(studentStatusText, data.status) || !validDeviceReview(data, 'UNKNOWN', roundEndsAt)) {
    throw new Error('签到回执不完整')
  }
  return data
}

function checkInOutcome(lesson, now) {
  const { cancelled, status, checkedInAt, currentCheckIn, startsAt } = lesson
  const saved = !cancelled && Boolean(checkedInAt) && isCurrentStudentCheckIn(status, currentCheckIn)
  const pending = !cancelled && status === 'UNKNOWN' && now >= Date.parse(startsAt) - 300_000
  let label
  if (cancelled) label = '已停课'
  else if (status === 'UNKNOWN') label = pending ? '仍待点名' : '还没到点名时间'
  else if (status === 'ON_TIME') label = saved ? '签到已保存' : '已登记到课'
  else label = studentStatusText[status]
  const detail = cancelled || !checkedInAt ? '' : teachingClock(checkedInAt) + (saved ? ' 自主签到' : ' 曾自主签到')
  return { label, detail, saved, pending }
}

export function scopedStudentCheckInSummary(data, query, selectedLessonId) {
  const now = Date.parse(data?.serverNow)
  if (!Number.isFinite(now) || data.from !== query.from || data.to !== query.to || !Array.isArray(data.lessons)
      || data.lessons.some(lesson => !checkInLessonId(lesson?.lessonId) || typeof lesson.course !== 'string'
        || !lesson.course.trim() || typeof lesson.cancelled !== 'boolean' || !Object.hasOwn(ATTENDANCE_STATUSES, lesson.status)
        || !Number.isFinite(Date.parse(lesson.startsAt)) || !(Date.parse(lesson.endsAt) > Date.parse(lesson.startsAt))
        || !validCurrentCheckIn(lesson.currentCheckIn, lesson.status)
        || (lesson.currentCheckIn === true && !lesson.checkedInAt)
        || (lesson.checkedInAt !== null && !Number.isFinite(Date.parse(lesson.checkedInAt))))) {
    throw new Error('签到记录读取不完整')
  }
  const matched = matchingCheckInCourses(data.lessons, query.courseName)
  let choices = matched
  if (query.current) {
    const inClass = choices.filter(lesson => !lesson.cancelled && Date.parse(lesson.startsAt) <= now && now < Date.parse(lesson.endsAt))
    choices = inClass.length ? inClass : choices.filter(lesson => rollCallWindow(lesson, now) === 'OPEN')
  }
  const selected = selectedLessonId ? matched.find(lesson => lesson.lessonId === selectedLessonId)
    : choices.length === 1 ? choices[0] : null
  const period = query.from === query.to ? query.from : query.from + ' 至 ' + query.to
  if (!selected && !choices.length) {
    const title = selectedLessonId ? '所选课次已无法核对' : query.current ? '当前没有可核对的本人课次'
      : query.courseName ? `没有查到《${query.courseName}》的本人课次` : '这段时间暂无本人课次'
    return { title, context: period, href: studentAttendanceUrl(), label: '查看本人考勤' }
  }
  if (!selected) {
    let saved = 0, registered = 0, pending = 0, historical = 0
    const rows = choices.map(lesson => {
      const result = checkInOutcome(lesson, now)
      if (result.saved) saved++
      else if (!lesson.cancelled && lesson.status === 'ON_TIME') registered++
      if (result.pending) pending++
      if (!result.saved && result.detail) historical++
      return { id: lesson.lessonId, course: lesson.course, startsAt: lesson.startsAt, endsAt: lesson.endsAt,
        resultLabel: result.label, resultDetail: result.detail }
    })
    const counts = [
      registered && `登记到课 ${registered} 节`,
      pending && `待点名 ${pending} 节`,
      historical && `曾自主签到 ${historical} 节`,
    ].filter(Boolean)
    const title = `自主签到 ${saved} 节`
    return {
      title: selectedLessonId ? '所选课次已无法核对' : title,
      context: period,
      detail: (selectedLessonId ? [title, ...counts] : counts).join(' · '),
      choices: rows,
    }
  }
  const { lessonId, course, startsAt, endsAt, status, cancelled } = selected
  const { label, detail } = checkInOutcome(selected, now)
  return {
    title: `《${course}》${label}`,
    context: `${teachingDate(startsAt)} · ${teachingClock(startsAt)}–${teachingClock(endsAt)}`,
    detail,
    success: !cancelled && status === 'ON_TIME',
    switchable: choices.length > 1,
    lessonId,
    receiptTarget: { lessonId, courseName: course, date: chinaDate(new Date(startsAt)) },
    href: studentAttendanceUrl(lessonId),
    label: '查看本节考勤',
  }
}

export function studentCheckInTarget(lessons, selectedLessonId, requireChoice = false) {
  if (selectedLessonId) return lessons.find(lesson => lesson.lessonId === selectedLessonId) ?? null
  if (requireChoice) return null
  const pending = lessons.filter(lesson => lesson.status === 'UNKNOWN')
  if (pending.length > 1) return null
  return pending[0] ?? lessons[0] ?? null
}

export async function refreshStudentCheckInReceipt(previous, desk, readLesson, { quiet = false, now = Date.now() } = {}) {
  // A blocked signing device can still read the authenticated student's own record.
  const active = desk?.deviceBlocked ? null : desk?.lessons?.find(item => item.lessonId === previous.lessonId)
  if (!active && quiet && now < previous.checkAfter) return previous
  let current = active
  if (!current) {
    try {
      current = await readLesson(previous.lessonId)
    } catch (failure) {
      if ([403, 404].includes(failure.response?.status)) return null
      throw failure
    }
  }
  if (!current) return null
  if (current.lessonId !== previous.lessonId || !Object.hasOwn(ATTENDANCE_STATUSES, current.status)
      || typeof current.course !== 'string' || !validCurrentCheckIn(current.currentCheckIn, current.status)) {
    throw new Error('本节考勤记录读取不完整')
  }
  // The open round already includes the student's mark. A closed round needs a separate read.
  const attendanceChanged = current.status !== previous.status
  const checkInReplaced = current.status === 'ON_TIME' && current.currentCheckIn === false
    && ['签到成功', '签到已保存'].includes(previous.title)
  const useVerifiedTitle = current.status === 'ON_TIME' && current.currentCheckIn !== undefined
    && (current.currentCheckIn === false || previous.title !== '签到成功')
  return {
    lessonId: current.lessonId,
    course: current.course,
    status: current.status,
    title: attendanceChanged || useVerifiedTitle ? studentReceiptTitle(current) : previous.title,
    corrected: Boolean(previous.corrected || attendanceChanged || checkInReplaced),
    checkAfter: active ? 0 : now + 60_000,
  }
}

export function recentStudentCheckIn(latest, recorded) {
  if (latest === null) return recordedAttendanceSummary(recorded, null)
  if (!checkInLessonId(latest?.lessonId) || typeof latest.course !== 'string' || !latest.course.trim()
      || !validCurrentCheckIn(latest.currentCheckIn, latest.attendanceStatus)
      || !Number.isFinite(Date.parse(latest.recordedAt)) || !Object.hasOwn(ATTENDANCE_STATUSES, latest.attendanceStatus)) {
    throw new Error('签到回执读取不完整')
  }
  const success = isCurrentStudentCheckIn(latest.attendanceStatus, latest.currentCheckIn)
  const selfCheckIn = {
    title: success ? '最近签到已保存' : latest.attendanceStatus === 'ON_TIME'
      ? '已登记到课' : '当前考勤为' + ATTENDANCE_STATUSES[latest.attendanceStatus],
    success,
    historical: !success,
    status: latest.attendanceStatus,
    course: latest.course,
    recordedAt: latest.recordedAt,
    href: studentAttendanceUrl(latest.lessonId),
  }
  const latestMarkedLesson = recordedAttendanceSummary(recorded, latest)
  return latestMarkedLesson ? { ...latestMarkedLesson, selfCheckIn } : selfCheckIn
}

/** A recorded attendance result is distinct from a student's self check-in receipt. */
export function recordedAttendanceSummary(recorded, latest) {
  if (recorded == null) return null
  if (!checkInLessonId(recorded.lessonId) || typeof recorded.course !== 'string' || !recorded.course.trim()
      || !Number.isFinite(Date.parse(recorded.startsAt)) || recorded.status === 'UNKNOWN'
      || !Object.hasOwn(ATTENDANCE_STATUSES, recorded.status)) throw new Error('考勤记录读取不完整')
  if (recorded.lessonId === latest?.lessonId) return null
  return {
    title: '《' + recorded.course + '》' + (recorded.status === 'ON_TIME'
      ? '已登记到课' : '已记为' + ATTENDANCE_STATUSES[recorded.status]),
    detail: '今天 ' + teachingClock(recorded.startsAt) + ' 的课',
    success: recorded.status === 'ON_TIME',
    href: studentAttendanceUrl(recorded.lessonId),
    label: '查看本节考勤',
  }
}
