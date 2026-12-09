import { voiceError } from './voicePcm.js'

/** One recording/request per gesture, bound to the account, conversation and model that started it. */
export function createVoiceInput({ owner, capture, decodeFile, transcribe, update, submit,
  timer = setTimeout, clear = clearTimeout }) {
  let current = null, disposed = false
  const reset = (message = '') => update({ phase: message ? 'error' : 'idle', text: '', message, seconds: 0, level: 0 })
  const valid = run => !disposed && current === run && run.owner === owner()
  function cancel(message = '') {
    const old = current; current = null
    if (old) { clear(old.wait); old.controller.abort(); old.capture?.cancel() }
    reset(message)
  }
  async function finish() {
    const run = current
    if (!run || run.finishing || !valid(run)) return
    if (!run.ready) return // Permission prompts never submit an empty recording.
    run.finishing = true; clear(run.wait)
    update({ phase: 'finishing', message: '正在识别…', level: 0 })
    try {
      const audio = await run.capture.finish()
      if (!valid(run)) return
      const text = await transcribe(audio, run.controller.signal)
      if (!valid(run)) return
      current = null; reset()
      submit(text, run.owner)
    } catch (error) { if (valid(run)) cancel(voiceError(error)) }
  }
  return {
    async startFile(file) {
      if (disposed || current || !owner() || !decodeFile) return false
      const run = { owner: owner(), controller: new AbortController(), finishing: true }
      current = run
      update({ phase: 'finishing', message: '正在读取录音…', seconds: 0, level: 0, text: '' })
      try {
        const audio = await decodeFile(file, run.controller.signal)
        if (!valid(run)) return false
        update({ message: '正在识别…' })
        const text = await transcribe(audio, run.controller.signal)
        if (!valid(run)) return false
        current = null; reset(); submit(text, run.owner)
        return true
      } catch (error) { if (valid(run)) cancel(voiceError(error)); return false }
    },
    start() {
      if (disposed || current || !owner()) return false
      const run = { owner: owner(), controller: new AbortController(), ready: false, finishing: false }
      current = run
      update({ phase: 'starting', message: '正在开启麦克风…', seconds: 0, level: 0, text: '' })
      run.wait = timer(() => { if (valid(run)) cancel('等待麦克风授权超时，请允许麦克风后再试') }, 40000)
      try {
        run.capture = capture({
          update: value => { if (valid(run) && !run.finishing) update(value) },
          ended: error => { if (valid(run)) cancel(voiceError(error)) },
          limit: () => { if (valid(run)) void finish() },
        })
        run.capture.ready.then(() => {
          if (!valid(run)) { run.capture.cancel(); return }
          clear(run.wait); run.ready = true
          update({ phase: 'listening', message: '正在听，松开发送，上滑取消' })
        }).catch(error => { if (valid(run)) cancel(voiceError(error)) })
      } catch (error) { cancel(voiceError(error)); return false }
      return true
    },
    finish,
    cancel,
    dispose() { cancel(); disposed = true },
  }
}
