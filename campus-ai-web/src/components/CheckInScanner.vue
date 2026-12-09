<script setup>
import { computed, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import { FullScreen } from '@element-plus/icons-vue'
import { scannedCheckInHash } from '@/utils/checkInLink'

const props = defineProps({
  disabled: Boolean,
  livePair: Boolean,
  scanRejection: Function,
  connectionMessage: String,
  reconnecting: Boolean,
})
const emit = defineEmits(['scan', 'reload', 'reconnect', 'connection-pause'])
const trigger = ref(null)
const dialog = ref(null)
const video = ref(null)
const guide = ref(null)
const heading = useId()
const status = ref('')
const unavailable = ref(false)
const decoderUnavailable = ref(false)
const opening = ref(false)
const scanning = ref(false)
const interrupted = ref(false)
const cameraHelp = computed(() => props.livePair
  ? '请用系统浏览器扫码，或请老师现场点名' : '可用微信扫一扫')
const connectionPaused = computed(() => Boolean(props.connectionMessage))
const captureBlocked = computed(() => props.disabled || connectionPaused.value)
const showRecovery = computed(() => connectionPaused.value || decoderUnavailable.value
  || !opening.value && (!scanning.value || interrupted.value))
const recoveryDisabled = computed(() => props.disabled || connectionPaused.value && props.reconnecting)
const recoveryLabel = computed(() => {
  if (connectionPaused.value) return props.reconnecting ? '正在核对…' : '重试连接'
  return decoderUnavailable.value ? '刷新签到页' : '重新开启相机'
})
const SCAN_INTERVAL_MS = 160
const PREVIEW_TIMEOUT_MS = 8000
let stream, timer, previewTimer, cancelFrame, cameraEvents, generation = 0

function ownsFocus() {
  return dialog.value?.open || trigger.value === document.activeElement
}

function focusTrigger() {
  trigger.value?.focus({ preventScroll: true })
}

defineExpose({ ownsFocus, focusTrigger })

function stopFrames() {
  clearTimeout(timer)
  clearTimeout(previewTimer)
  cancelFrame?.()
  timer = undefined
  previewTimer = undefined
  cancelFrame = undefined
}

function stop() {
  generation++
  stopFrames()
  cameraEvents?.abort()
  cameraEvents = undefined
  stream?.getTracks().forEach(track => track.stop())
  stream = undefined
  if (video.value) video.value.srcObject = null
  opening.value = false
  scanning.value = false
  interrupted.value = false
}

function pauseCapture() {
  stop()
  status.value = '扫描已暂停'
}

watch(connectionPaused, paused => {
  if (!dialog.value?.open) return
  if (paused) {
    stop()
    emit('connection-pause')
  } else status.value = '已核对签到状态，请重新扫码'
}, { flush: 'sync' })

function recoverCapture() {
  if (recoveryDisabled.value) return
  if (connectionPaused.value) emit('reconnect')
  else if (decoderUnavailable.value) emit('reload')
  else void openCamera()
}

function cameraUnavailable(error) {
  stop()
  status.value = error?.name === 'NotAllowedError'
    ? `未获相机权限，${cameraHelp.value}`
    : `相机不可用，${cameraHelp.value}`
}

function pauseFrames() {
  stopFrames()
  opening.value = false
  interrupted.value = true
  status.value = '相机已暂停，重新开启可继续扫课堂码'
}

function waitForPreview(stamp) {
  clearTimeout(previewTimer)
  previewTimer = setTimeout(() => {
    if (stamp !== generation || !dialog.value?.open || document.hidden) return
    stop()
    status.value = `未收到相机画面，${cameraHelp.value}`
  }, PREVIEW_TIMEOUT_MS)
}

function cameraCrop(source) {
  const preview = source.getBoundingClientRect()
  const frame = guide.value?.getBoundingClientRect()
  if (!preview.width || !preview.height || !frame?.width || !frame.height) return null

  // Map the guide back through the centered object-fit: cover preview.
  const scale = Math.max(preview.width / source.videoWidth, preview.height / source.videoHeight)
  const left = preview.left + (preview.width - source.videoWidth * scale) / 2
  const top = preview.top + (preview.height - source.videoHeight * scale) / 2
  const x = Math.max(0, (Math.max(preview.left, frame.left) - left) / scale)
  const y = Math.max(0, (Math.max(preview.top, frame.top) - top) / scale)
  const right = Math.min(source.videoWidth, (Math.min(preview.right, frame.right) - left) / scale)
  const bottom = Math.min(source.videoHeight, (Math.min(preview.bottom, frame.bottom) - top) / scale)
  return { x, y, width: right - x, height: bottom - y }
}

function createFrameScanner(decode, stamp, player, canReadFrames) {
  const canvas = document.createElement('canvas')
  const context = canvas.getContext('2d', { willReadFrequently: true })
  if (!context) throw new Error('Camera frames are unavailable')
  const hasFrameCallback = typeof player.requestVideoFrameCallback === 'function'
    && typeof player.cancelVideoFrameCallback === 'function'
  let lastFrame

  function active() {
    if (connectionPaused.value || !dialog.value?.open || stamp !== generation || document.hidden) return false
    if (!canReadFrames()) {
      pauseFrames()
      return false
    }
    return true
  }

  function nextFrame() {
    timer = undefined
    if (!active()) return
    if (hasFrameCallback) {
      const id = player.requestVideoFrameCallback(() => {
        if (cancelFrame !== cancel) return
        cancelFrame = undefined
        scanFrame()
      })
      const cancel = () => player.cancelVideoFrameCallback(id)
      cancelFrame = cancel
    } else {
      scanFrame()
    }
  }

  function hasNewFrame() {
    if (player.readyState < 2 || !player.videoWidth || !player.videoHeight) return false
    if (hasFrameCallback) return true
    const quality = player.getVideoPlaybackQuality?.()
    const presented = quality ? quality.totalVideoFrames - quality.droppedVideoFrames : 0
    const frame = presented > 0 ? presented : player.currentTime
    if (frame === lastFrame) return false
    lastFrame = frame
    return true
  }

  function scanFrame() {
    if (!active()) return
    try {
      let crop = null
      if (hasNewFrame()) {
        waitForPreview(stamp)
        if (opening.value || interrupted.value) {
          opening.value = false
          interrupted.value = false
          status.value = '把课堂码放进取景框'
        }
        crop = cameraCrop(player)
      }
      if (crop && crop.width > 0 && crop.height > 0) {
        const scale = Math.min(1, 640 / Math.max(crop.width, crop.height))
        const width = Math.max(1, Math.round(crop.width * scale))
        const height = Math.max(1, Math.round(crop.height * scale))
        if (canvas.width !== width || canvas.height !== height) {
          canvas.width = width
          canvas.height = height
        }
        context.drawImage(player, crop.x, crop.y, crop.width, crop.height, 0, 0, width, height)
        const image = context.getImageData(0, 0, width, height)
        const result = decode(image.data, width, height, { inversionAttempts: 'dontInvert' })
        if (result) {
          const hash = scannedCheckInHash(result.data, window.location.origin)
          const rejection = hash ? props.scanRejection?.(hash) : '请扫描课堂签到码'
          if (!rejection) {
            stop()
            dialog.value.close()
            emit('scan', hash)
            return
          }
          status.value = rejection
        }
      }
      timer = setTimeout(nextFrame, SCAN_INTERVAL_MS)
    } catch (error) {
      cameraUnavailable(error)
    }
  }
  return nextFrame
}

async function openCamera() {
  if (captureBlocked.value || decoderUnavailable.value || !dialog.value?.open || document.hidden
    || opening.value || (scanning.value && !interrupted.value)) return
  if (stream) stop()
  const stamp = ++generation
  opening.value = true
  status.value = '正在开启相机…'
  try {
    if (!navigator.mediaDevices?.getUserMedia) {
      cameraUnavailable()
      return
    }
    const camera = await navigator.mediaDevices.getUserMedia({
      audio: false,
      video: { facingMode: { ideal: 'environment' }, width: { ideal: 960 }, height: { ideal: 720 } },
    })
    if (connectionPaused.value || !dialog.value?.open || stamp !== generation) {
      camera.getTracks().forEach(track => track.stop())
      return
    }
    stream = camera
    if (document.hidden) {
      pauseCapture()
      return
    }
    const tracks = camera.getVideoTracks()
    if (!tracks.length) throw new Error('Camera returned no video')
    cameraEvents = new AbortController()
    const { signal } = cameraEvents
    tracks.forEach(track => track.addEventListener('ended', () => {
      if (stamp === generation) cameraUnavailable()
    }, { once: true, signal }))
    let decode
    try {
      ({ default: decode } = await import('jsqr'))
    } catch {
      if (stamp === generation) {
        stop()
        decoderUnavailable.value = true
      }
      return
    }
    if (!dialog.value?.open || stamp !== generation) return
    const player = video.value
    const liveVideo = () => tracks.some(track => track.readyState === 'live' && !track.muted)
    const canReadFrames = () => liveVideo() && !player.paused
    const nextFrame = createFrameScanner(decode, stamp, player, canReadFrames)
    const updateCapture = () => {
      if (stamp !== generation || !dialog.value?.open || document.hidden) return
      if (!canReadFrames()) {
        pauseFrames()
        return
      }
      if (timer !== undefined || cancelFrame) return
      waitForPreview(stamp)
      nextFrame()
    }
    for (const track of tracks) {
      track.addEventListener('mute', updateCapture, { signal })
      track.addEventListener('unmute', updateCapture, { signal })
    }
    player.addEventListener('pause', updateCapture, { signal })
    player.addEventListener('playing', updateCapture, { signal })
    player.muted = true
    player.srcObject = stream
    scanning.value = true
    if (!liveVideo()) pauseFrames()
    else waitForPreview(stamp)
    await player.play()
    updateCapture()
  } catch (error) {
    if (stamp !== generation) return
    cameraUnavailable(error)
  }
}

function open() {
  if (captureBlocked.value || !dialog.value || dialog.value.open) return
  if (typeof dialog.value.showModal !== 'function') {
    unavailable.value = true
    return
  }
  stop()
  dialog.value.showModal()
  void openCamera()
}

function stopWhenClosed() {
  // The native close event can arrive after the scanner has been reopened.
  if (!dialog.value?.open) stop()
}

function pauseInBackground() {
  // An OS permission dialog can briefly hide the page before a stream exists.
  if (document.hidden && stream) pauseCapture()
}
onMounted(() => {
  document.addEventListener('visibilitychange', pauseInBackground)
  window.addEventListener('pagehide', pauseCapture)
})
onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', pauseInBackground)
  window.removeEventListener('pagehide', pauseCapture)
  stop()
  if (dialog.value?.open) dialog.value.close()
})
</script>

<template>
  <button ref="trigger" type="button" class="scan-entry" :disabled="captureBlocked" @click="open">
    <FullScreen aria-hidden="true" />扫一扫
  </button>
  <p v-if="unavailable" class="scan-unavailable" role="status">相机不可用，{{ cameraHelp }}</p>
  <dialog ref="dialog" class="scan-dialog" :aria-labelledby="heading" @cancel="stop" @close="stopWhenClosed">
    <header>
      <h2 :id="heading">扫一扫</h2>
      <form method="dialog" @submit="stop">
        <button type="submit" autofocus>关闭</button>
      </form>
    </header>
    <div v-show="scanning" class="scan-camera">
      <video ref="video" autoplay muted playsinline aria-hidden="true"></video>
      <span ref="guide" aria-hidden="true"></span>
    </div>
    <p role="status" aria-atomic="true">{{ connectionMessage || (decoderUnavailable ? `扫码组件加载失败，${cameraHelp}` : status) }}</p>
    <button v-if="showRecovery" type="button" :aria-disabled="recoveryDisabled" @click="recoverCapture">
      {{ recoveryLabel }}
    </button>
  </dialog>
</template>

<style scoped>
.scan-entry,.scan-dialog button {
  min-block-size: 44px;
  border: 1px solid var(--check-accent,#20549f);
  border-radius: 11px;
  padding: .5rem .8rem;
  font: inherit;
  font-weight: 650;
  cursor: pointer;
}
.scan-entry {
  display: inline-flex;
  align-items: center;
  gap: .4rem;
  background: var(--check-accent,#20549f);
  color: #fff;
}
.scan-entry:disabled { opacity: .6; cursor: default; }
.scan-entry svg { inline-size: 1.05rem; block-size: 1.05rem; }
.scan-unavailable { flex-basis: 100%; margin: 0; font-size: .875rem; }
.scan-dialog {
  inline-size: min(28rem,calc(100% - 2rem));
  max-block-size: calc(100% - 2rem);
  box-sizing: border-box;
  padding: clamp(14px,4vw,22px);
  border: 1px solid var(--page-line,#d5dcea);
  border-radius: 20px;
  background: var(--page-panel,#fff);
  color: var(--page-ink,#213047);
  overscroll-behavior: contain;
}
.scan-dialog::backdrop { background: #0e1b2db3; overflow: hidden; overscroll-behavior: contain; }
.scan-dialog header { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; }
.scan-dialog h2 { margin: 0; font-size: 1.25rem; }
.scan-dialog button { background: transparent; color: var(--check-accent,#20549f); }
.scan-dialog button[aria-disabled=true] { opacity: .62; cursor: default; }
.scan-dialog p { line-height: 1.55; margin: 12px 0; }
.scan-dialog p:last-child { margin-block-end: 0; }
.scan-camera {
  position: relative;
  margin-block-start: 12px;
  overflow: hidden;
  border-radius: 12px;
  background: #172436;
}
.scan-camera video { display: block; inline-size: 100%; aspect-ratio: 4/3; object-fit: cover; object-position: center; }
.scan-camera span {
  position: absolute;
  inset: 13% auto;
  left: 50%;
  translate: -50%;
  aspect-ratio: 1;
  border: 2px solid #fff;
  border-radius: 12px;
  box-shadow: 0 0 0 100vmax #0e1b2d4d;
  pointer-events: none;
}
</style>
