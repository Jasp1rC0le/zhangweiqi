// Deliberately synthetic; no API, session, storage, or imported personal data.
export const demoRoles = Object.freeze([
  { id: 'teacher-a', label: '模拟教师 A' },
  { id: 'teacher-b', label: '模拟教师 B' },
  { id: 'counselor', label: '模拟辅导员' },
])
const lessons = [
  { id: 'demo-one', teacher: 'teacher-a', title: '程序设计 · 模拟一班', period: '第 1–2 节 · 模拟课次', classId: 1 },
  { id: 'demo-two', teacher: 'teacher-b', title: '网络基础 · 模拟二班', period: '第 3–4 节 · 模拟课次', classId: 2 },
]
export const demoStatuses = Object.freeze(['待点名', '到课', '迟到', '缺勤', '请假', '早退'])
export function demoLessons(role) {
  return lessons.filter(item => role === 'counselor' || item.teacher === role).map(item => ({ ...item }))
}
export function demoRoster(role, lessonId) {
  const lesson = demoLessons(role).find(item => item.id === lessonId)
  if (!lesson) return []
  return Array.from({ length: 6 }, (_, i) => ({
    id: `${lesson.id}-${i + 1}`, number: `DEMO-${lesson.classId}-${String(i + 1).padStart(2, '0')}`,
    name: `模拟学生 ${String(i + 1).padStart(2, '0')}`, registered: false, status: '待点名',
  }))
}
