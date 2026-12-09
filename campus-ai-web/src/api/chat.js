import http, { requestWithUserSession } from '@/api/http'
import { readChatStream } from './chatStream.js'
import { isChatCompletion } from './chatResponse.js'

export async function getDailyAiQuota() {
  const response = await http.get('/api/ai/quota')
  return response.data
}

export async function getConversations(options = {}) {
  const response = await http.get('/api/conversations', options)
  return response.data
}

export async function createConversation(title = '新对话', options = {}) {
  const response = await http.post('/api/conversations', { title }, options)
  return response.data
}

export async function getMessages(conversationId, options = {}) {
  const response = await http.get(`/api/conversations/${conversationId}/messages`, options)
  return response.data
}

export async function getMessageReceipt(conversationId, requestId, options = {}) {
  const { data } = await http.get(
    `/api/conversations/${conversationId}/messages/receipts/${requestId}`,
    { timeout: 6000, ...options },
  )
  if (data?.state === 'PROCESSING' || data?.state === 'FAILED') return data
  if (data?.state === 'COMPLETED' && isChatCompletion(data.response, conversationId)) return data
  throw new Error('回复回执格式无效')
}

export async function sendMessage(conversationId, content, model = 'standard', options = {}) {
  const response = await http.post(
    `/api/conversations/${conversationId}/messages`,
    { content, model },
    { timeout: 120000, ...options },
  )
  return response.data
}

export async function sendMessageStream(
  conversationId,
  content,
  model = 'standard',
  handlers = {},
  options = {},
) {
  const apiBase = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/$/, '')
  const request = (token, signal) => fetch(
    `${apiBase}/api/conversations/${conversationId}/messages/stream`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream, application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: JSON.stringify({ content, model, requestId: options.requestId }),
      credentials: 'include',
      signal,
    },
  )
  return requestWithUserSession(request, (response, lease) => readChatStream(response, handlers, {
    ...lease, expectedConversationId: conversationId,
  }), {
    signal: options.signal,
    timeoutMs: 190000,
  })
}

export async function updateMessageFeedback(
  conversationId,
  messageId,
  helpful,
  reason = null,
) {
  const response = await http.put(
    `/api/conversations/${conversationId}/messages/${messageId}/feedback`,
    { helpful, reason },
  )
  return response.data
}

export async function deleteConversation(conversationId) {
  await http.delete(`/api/conversations/${conversationId}`)
}
