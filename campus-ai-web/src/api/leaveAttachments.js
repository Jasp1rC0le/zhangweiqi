import http from './http'

export function postLeaveApplication(path, input, signal) {
  const { files, ...application } = input
  if (!files?.length) return http.post(path, application, { signal })
  const body = new FormData()
  body.append('application', JSON.stringify(application))
  for (const file of files) body.append('files', file)
  return http.post(path, body, { signal, timeout: 90000 })
}

function attachmentPath(requestId, lessonId) {
  const id = encodeURIComponent(requestId)
  return lessonId
    ? `/api/teaching/lessons/${encodeURIComponent(lessonId)}/corrections/${id}/attachments`
    : `/api/teaching/leave-applications/${id}/attachments`
}

export async function readLeaveAttachments(requestId, lessonId, view, signal) {
  const { data } = await http.get(attachmentPath(requestId, lessonId), { params: { view }, signal })
  if (!Array.isArray(data) || data.length > 3 || data.some(file =>
    !/^[a-f0-9-]{36}$/.test(file.id) || typeof file.name !== 'string' ||
    !Number.isInteger(file.bytes) || file.bytes < 1 || !/^[a-f0-9]{64}$/.test(file.sha256)
  )) throw new Error('材料列表不完整，请重新读取')
  return data
}

export async function downloadLeaveAttachment(requestId, lessonId, view, file, signal) {
  const route = attachmentPath(requestId, lessonId) + '/' + encodeURIComponent(file.id)
  const { data } = await http.get(route, { params: { view }, signal, responseType: 'blob', timeout: 90000 })
  const buffer = await data.arrayBuffer()
  const hash = await crypto.subtle.digest('SHA-256', buffer)
  const hex = Array.from(new Uint8Array(hash), byte => byte.toString(16).padStart(2, '0')).join('')
  if (buffer.byteLength !== file.bytes || hex !== file.sha256) throw new Error('下载不完整，请重新下载')
  return data
}
