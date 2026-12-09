/* global AudioWorkletProcessor, registerProcessor */
class VoiceCapture extends AudioWorkletProcessor {
  constructor() {
    super()
    this.samples = new Float32Array(2048)
    this.used = 0
    this.port.onmessage = event => {
      if (event.data === 'flush') { this.flush(); this.port.postMessage({ flushed: true }) }
    }
  }
  flush() {
    if (!this.used) return
    const buffer = this.samples.slice(0, this.used)
    this.port.postMessage(buffer, [buffer.buffer]); this.used = 0
  }
  process(inputs) {
    const channels = inputs[0]
    if (!channels?.length) return true
    for (let i = 0; i < channels[0].length; i++) {
      let value = 0
      for (const channel of channels) value += channel[i] || 0
      this.samples[this.used++] = value / channels.length
      if (this.used === this.samples.length) this.flush()
    }
    return true
  }
}
registerProcessor('campthink-voice-capture', VoiceCapture)
