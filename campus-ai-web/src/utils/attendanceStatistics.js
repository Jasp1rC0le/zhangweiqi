import { attendanceReadRequest } from './attendanceReadRequest.js'

export function statisticsQuestion(text, scope, { previous = null } = {}) {
  // A selected date range, semester or lesson remains fixed. Other overview entry points provide context.
  const statistics = scope.semester || scope.lessonId || scope.questionDates === false
    ? scope : { ...scope, questionDates: true }
  return attendanceReadRequest(text, { previous, statistics })
}
