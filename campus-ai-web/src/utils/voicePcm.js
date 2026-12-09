export const VOICE_SECONDS = 30
export const VOICE_CONSENT = 'glm-asr-v1'

export function microphoneCapability({ secureContext, mediaDevices, AudioContext, microphoneAllowed = true } = {}) {
  if (!secureContext) return { available: false, message: '请通过 HTTPS 页面使用语音输入。' }
  if (!microphoneAllowed) return { available: false, message: '当前页面不能使用麦克风，请在系统浏览器中打开。' }
  if (typeof mediaDevices?.getUserMedia !== 'function' || typeof AudioContext !== 'function')
    return { available: false, message: '当前浏览器无法录音，请在 Safari 或系统浏览器中打开，也可使用输入法的麦克风。' }
  return { available: true, message: '' }
}

/** Mono PCM with area resampling, preserving short sounds when reducing 44.1/48 kHz to 16 kHz. */
export function encodeVoiceWav(chunks, sourceRate) {
  if (!Number.isFinite(sourceRate) || sourceRate < 8000 || sourceRate > 192000) throw new Error('录音采样率异常，请重试')
  const length = chunks.reduce((sum, chunk) => sum + chunk.length, 0)
  const samples = new Float32Array(length)
  let offset = 0
  for (const chunk of chunks) { samples.set(chunk, offset); offset += chunk.length }
  const count = Math.min(16000 * VOICE_SECONDS, Math.floor(length * 16000 / sourceRate))
  if (count < 4800) throw new Error('录音太短，请说完后再结束')
  const buffer = new ArrayBuffer(44 + count * 2), view = new DataView(buffer)
  const tag = (position, text) => [...text].forEach((ch, i) => view.setUint8(position + i, ch.charCodeAt(0)))
  tag(0, 'RIFF'); view.setUint32(4, 36 + count * 2, true); tag(8, 'WAVE'); tag(12, 'fmt ')
  view.setUint32(16, 16, true); view.setUint16(20, 1, true); view.setUint16(22, 1, true)
  view.setUint32(24, 16000, true); view.setUint32(28, 32000, true); view.setUint16(32, 2, true); view.setUint16(34, 16, true)
  tag(36, 'data'); view.setUint32(40, count * 2, true)
  const ratio = sourceRate / 16000
  let power = 0
  for (let i = 0; i < count; i++) {
    const start = i * ratio, end = Math.min(length, (i + 1) * ratio)
    let sum = 0
    for (let j = Math.floor(start); j < Math.ceil(end); j++) {
      const value = Number.isFinite(samples[j]) ? samples[j] : 0
      sum += value * (Math.min(j + 1, end) - Math.max(j, start))
    }
    const value = Math.max(-1, Math.min(1, sum / (end - start)))
    power += value * value
    view.setInt16(44 + i * 2, Math.round(value * (value < 0 ? 32768 : 32767)), true)
  }
  if (Math.sqrt(power / count) < 0.0003) throw new Error('没有听到声音，请检查麦克风后重试')
  return new Blob([buffer], { type: 'audio/wav' })
}

export function voiceError(error) {
  if (['NotAllowedError', 'SecurityError'].includes(error?.name)) return '麦克风未获授权，请在浏览器的网站设置中允许麦克风后重试。'
  if (['NotFoundError', 'DevicesNotFoundError'].includes(error?.name)) return '没有找到麦克风，请连接麦克风或使用输入法语音。'
  if (['NotReadableError', 'TrackStartError'].includes(error?.name)) return '麦克风被其他应用占用，请结束通话或录音后重试。'
  if (error?.name === 'AbortError' || error?.code === 'ERR_CANCELED') return ''
  if (error?.code === 'ECONNABORTED') return '识别等待超时，没有发送问题，请再试一次。'
  if (error?.response?.data?.message) return String(error.response.data.message).slice(0, 180)
  if (error?.message === 'Network Error') return '网络未连接，语音没有发送，请恢复网络后重试。'
  return error?.message || '语音未能启动，请重试。'
}

/** Native recorder/file fallback for WebViews that expose no microphone API. Decode locally. */
export async function decodeVoiceFile(file, signal, AudioContext = window.AudioContext || window.webkitAudioContext) {
  if (!file || file.size === 0 || file.size > 8 * 1024 * 1024) throw new Error('请选择8MB以内、最长30秒的录音')
  if (!/\.(wav|mp3|m4a|aac|ogg|webm|mp4)$/i.test(file.name || '') && !/^audio\//i.test(file.type || ''))
    throw new Error('请选择录音文件，支持 M4A、MP3、WAV 等常见格式')
  if (typeof AudioContext !== 'function') throw new Error('当前浏览器无法读取录音，请在系统浏览器中打开')
  signal?.throwIfAborted()
  const context = new AudioContext()
  let timeout, abort
  try {
    const buffer = await Promise.race([
      file.arrayBuffer().then(data => context.decodeAudioData(data)),
      new Promise((_, reject) => {
        timeout = setTimeout(() => reject(new Error('读取录音超时，请选择较短的录音')), 10000)
        abort = () => reject(new DOMException('Cancelled', 'AbortError'))
        signal?.addEventListener('abort', abort, { once: true })
        if (signal?.aborted) abort() 
      }),
    ])
    signal?.throwIfAborted()
    if (buffer.duration > VOICE_SECONDS + 0.01) throw new Error('这段录音超过30秒，请裁剪后再选择')
    const samples = new Float32Array(buffer.length)
    for (let c = 0; c < buffer.numberOfChannels; c++) {
      const values = buffer.getChannelData(c)
      for (let i = 0; i < samples.length; i++) samples[i] += values[i] / buffer.numberOfChannels
    }
    return encodeVoiceWav([samples], buffer.sampleRate)
  } catch (error) {
    if (error?.name === 'EncodingError' || error?.name === 'NotSupportedError') throw new Error('当前浏览器读不了这种录音，请换成 M4A、MP3 或 WAV', { cause: error })
    throw error
  } finally { clearTimeout(timeout); signal?.removeEventListener('abort', abort); void context.close().catch(() => {}) }
}

/** Keep the audio engine across gestures; every recording still gets fresh microphone tracks.
 * Safari can leave a second context.resume() pending after the prior context closes. */
export function createVoiceCaptureSession(options = {}) {
  let context, active
  return {
    capture(callbacks) {
      active?.cancel()
      const Audio = options.AudioContext || window.AudioContext || window.webkitAudioContext
      if (!context || context.state === 'closed') context = new Audio()
      active = createPcmCapture({ ...options, ...callbacks, context })
      return active
    },
    close() {
      active?.cancel(); active = null
      const old = context; context = null
      if (old && old.state !== 'closed') void old.close().catch(() => {})
    },
  }
}

/** Readiness is the first PCM packet, not a browser permission or unresolved resume promise. */
export function createPcmCapture({ mediaDevices = navigator.mediaDevices,
  AudioContext = window.AudioContext || window.webkitAudioContext,
  WorkletNode = window.AudioWorkletNode,
  workletUrl = new URL('./voiceCapture.worklet.js?no-inline', import.meta.url).href,
  context: sharedContext,
  update = () => {}, ended = () => {}, limit = () => {},
  startupMs = 8000, moduleMs = 1800 } = {}) {
  let closed = false, finishing = false, started = false, stream, source, processor, output, deadline, startup, moduleTimer, frames = 0, flush
  let resolveReady, rejectReady
  const ready = new Promise((resolve, reject) => { resolveReady = resolve; rejectReady = reject })
  const chunks = [], context = sharedContext || new AudioContext()
  const abort = () => new DOMException('Cancelled', 'AbortError')
  const cleanup = () => {
    if (closed) return
    closed = true; clearTimeout(deadline); clearTimeout(startup); clearTimeout(moduleTimer)
    flush?.(); flush = null
    context.removeEventListener?.('statechange', stateChanged)
    if (processor?.port) { processor.port.onmessage = null; processor.port.close() }
    if (processor) processor.onaudioprocess = null
    for (const track of stream?.getTracks() || []) { track.onended = null; track.stop() }
    for (const node of [source, processor, output]) { try { node?.disconnect() } catch { /* Already closed. */ } }
    if (!sharedContext && context.state !== 'closed') void context.close().catch(() => {})
    rejectReady(abort())
  }
  const fail = error => {
    if (closed) return
    rejectReady(error); cleanup()
    if (started && !finishing) ended(error)
  }
  function stateChanged() {
    if (started && !closed && !finishing && context.state !== 'running') fail(new Error('录音被系统中断，请重试'))
  }
  const wake = () => {
    // Invoke in the gesture and again after attaching the capture graph. Do not await
    // resume(): Safari may deliver audio while its earlier resume promise is pending.
    try { const result = context.resume(); result?.catch(error => { if (!closed && context.state !== 'running') fail(error) }) } catch (error) { fail(error) }
  }
  const receive = buffer => {
    if (closed || !(buffer instanceof Float32Array) || !buffer.length) return
    if (!started) {
      started = true; clearTimeout(startup); resolveReady()
      deadline = setTimeout(() => { if (!closed && !finishing) limit() }, VOICE_SECONDS * 1000)
    }
    const remaining = Math.max(0, Math.floor(context.sampleRate * VOICE_SECONDS) - frames)
    const chunk = buffer.slice(0, remaining)
    chunks.push(chunk); frames += chunk.length
    let power = 0
    for (const value of chunk) power += value * value
    update({ seconds: frames / context.sampleRate, level: Math.min(1, Math.sqrt(power / Math.max(1, chunk.length)) * 8) })
    if (frames >= context.sampleRate * VOICE_SECONDS && !finishing) limit()
  }
  let permission
  try {
    permission = mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true }, video: false })
  } catch (error) { fail(error); return { ready, cancel: cleanup, finish: async () => { throw error } } }
  wake()
  Promise.resolve(permission).then(async value => {
    if (closed) { value.getTracks().forEach(track => track.stop()); return }
    stream = value
    startup = setTimeout(() => fail(new Error('麦克风未能开始录音，请松开后重试；也可在语音设置中选择录音文件')), startupMs)
    source = context.createMediaStreamSource(stream)
    output = context.createGain(); output.gain.value = 0; output.connect(context.destination)
    if (context.audioWorklet && WorkletNode) {
      try {
        await Promise.race([context.audioWorklet.addModule(workletUrl), new Promise((_, reject) => { moduleTimer = setTimeout(() => reject(new Error('worklet timeout')), moduleMs) })])
        clearTimeout(moduleTimer)
        if (closed) return
        processor = new WorkletNode(context, 'campthink-voice-capture')
        processor.port.onmessage = event => {
          if (event.data?.flushed) flush?.()
          else receive(event.data)
        }
      } catch { /* CSP/older WebView/loading failure uses the PCM fallback below. */ }
    }
    if (closed) return
    if (!processor) {
      processor = context.createScriptProcessor(2048, 1, 1)
      processor.onaudioprocess = event => receive(new Float32Array(event.inputBuffer.getChannelData(0)))
    }
    source.connect(processor); processor.connect(output)
    for (const track of stream.getTracks()) track.onended = () => fail(new Error('麦克风已断开，录音没有发送'))
    context.addEventListener?.('statechange', stateChanged)
    wake()
  }).catch(fail)
  return {
    ready,
    async finish() {
      if (closed || finishing) throw abort()
      finishing = true
      try {
        await ready
        if (closed) throw abort()
        if (processor?.port) await new Promise(resolve => {
          let timer
          flush = () => { clearTimeout(timer); resolve() }
          timer = setTimeout(resolve, 150)
          processor.port.postMessage('flush')
        })
        if (closed) throw abort()
        return encodeVoiceWav(chunks, context.sampleRate)
      } finally { cleanup(); chunks.length = 0 }
    },
    cancel() { cleanup(); chunks.length = 0 },
  }
}
