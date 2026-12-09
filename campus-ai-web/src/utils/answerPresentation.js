export function answerDisclosure(message) {
  if (message?.role !== 'assistant') return ''
  if (message.sourcesOnly === true) return '资料查询'
  if (message.localSchedule) return message.scheduleNarration?.mode === 'model' ? 'AI辅助表述' : '课表查询'
  if (message.leaveQuery) return '请假申请'
  if (message.localAttendance) return message.attendanceMode === 'model' ? 'AI考勤答复' : message.attendanceFacts?.type === 'LEAVE_REQUESTS' && message.attendanceFacts?.view === 'COUNSELOR' ? '请假审批' : '考勤查询'
  if (message.localAction || message.action || message.academic || message.workflow) return '业务工具'
  return 'AI生成'
}

export function plainDisclosedAnswerText(message) {
  const disclosure = answerDisclosure(message)
  const marker = disclosure.startsWith('AI') ? 'Campthink AI 生成内容，请核实'
    : disclosure === '资料查询' ? 'Campthink 资料查询结果' : 'Campthink 业务查询结果'
  return `【${marker}】\n\n${message.content || ''}`
}

export function safeExternalUrl(value) {
  if (!value) return null
  try {
    const url = new URL(value)
    return ['http:', 'https:'].includes(url.protocol) && !url.username && !url.password ? url.href : null
  } catch { return null }
}

export function referenceLabel({ kind, numbers }) {
  return `${kind}${numbers.join('、')}`
}
