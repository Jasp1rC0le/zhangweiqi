import http from './http'
import { VOICE_CONSENT } from '../utils/voicePcm.js'
export const voiceCapabilities = async signal => (await http.get('/api/voice/capabilities', { signal })).data
export const transcribeVoice = async (audio, signal) => {
  const { data } = await http.post('/api/voice/transcriptions', audio, {
    signal, timeout: 35000, headers: { 'Content-Type': 'audio/wav', 'X-Voice-Consent': VOICE_CONSENT },
  })
  if (typeof data?.text !== 'string' || !data.text.trim()) throw new Error('没有听清，请靠近麦克风再试一次')
  return data.text.trim()
}
