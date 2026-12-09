<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { Microphone } from '@element-plus/icons-vue'
import { ElDialog } from 'element-plus'
import { createVoiceCaptureSession, decodeVoiceFile, microphoneCapability } from '@/utils/voicePcm'
import { createVoiceInput } from '@/utils/voiceInput'
import { transcribeVoice, voiceCapabilities } from '@/api/voice'
import { voiceConsentOwner, currentVoiceConsent, rememberVoiceConsent, refreshVoiceConsent, isVoiceConsentStorageEvent } from '@/utils/voiceConsent'
const props = defineProps({ scope: String, disabled: Boolean, compactEntry: Boolean })
const emit = defineEmits(['question', 'mode', 'keyboard'])
const enabled = ref(false), consent = ref(false), showSetup = ref(false)
const state = reactive({ phase: 'idle', text: '', message: '', seconds: 0, level: 0 })
let storage
try { storage = window.localStorage } catch { /* In-page consent remains available. */ }
const principal = computed(() => voiceConsentOwner(props.scope))
const active = computed(() => ['starting', 'listening', 'finishing'].includes(state.phase))
const service = ref(null)
const recordingFile = ref()
const fileSupported = typeof (window.AudioContext || window.webkitAudioContext) === 'function'
const capability = computed(() => {
  const policy = document.permissionsPolicy || document.featurePolicy
  const result = microphoneCapability({ secureContext: window.isSecureContext,
    mediaDevices: navigator.mediaDevices, AudioContext: window.AudioContext || window.webkitAudioContext,
    microphoneAllowed: typeof policy?.allowsFeature === 'function' ? policy.allowsFeature('microphone') : true })
  return result.available && service.value?.available === false ? { available: false, message: '语音服务暂不可用，请稍后重试。' } : result
})
const counter = computed(() => `00:${String(Math.min(30, Math.floor(state.seconds))).padStart(2, '0')}`)
let pointer = null, startY = 0
const sliding = ref(false)
const audioSession = createVoiceCaptureSession()
const resource = createVoiceInput({
  owner: () => !props.disabled && consent.value && enabled.value ? props.scope : '',
  capture: callbacks => audioSession.capture(callbacks),
  decodeFile: decodeVoiceFile,
  transcribe: transcribeVoice,
  update: value => Object.assign(state, value),
  submit: (text, scope) => { if (scope === props.scope && !props.disabled) emit('question', text) },
})
function cancel() { pointer = null; sliding.value = false; resource.cancel() }
function start() {
  if (props.disabled || !consent.value || !enabled.value) return
  if (!capability.value.available) { state.message = capability.value.message; state.phase = 'error'; return }
  resource.start()
}
function enter() {
  consent.value = currentVoiceConsent(storage, principal.value)
  if (consent.value && capability.value.available) enabled.value = true
  else showSetup.value = true
}
function accept() {
  if (props.disabled || !principal.value || !capability.value.available) return
  rememberVoiceConsent(storage, principal.value, true)
  consent.value = true; enabled.value = true; showSetup.value = false
}
function chooseFile() {
  if (props.disabled || !principal.value || !fileSupported) return
  rememberVoiceConsent(storage, principal.value, true); consent.value = true
  recordingFile.value?.click()
}
function selectedFile(event) {
  const file = event.target.files?.[0]; event.target.value = ''
  if (!file || props.disabled || !consent.value) return
  enabled.value = true; showSetup.value = false
  void resource.startFile(file)
}
function down(event) {
  if (event.button !== 0 || props.disabled || state.phase === 'finishing') return
  event.preventDefault()
  if (state.phase === 'listening') { void resource.finish(); return }
  if (state.phase === 'starting') return
  pointer = event.pointerId; startY = event.clientY
  sliding.value = false
  start()
  try { event.currentTarget.setPointerCapture?.(pointer) } catch { /* Window release is the fallback. */ }
}
function move(event) { if (pointer === event.pointerId) sliding.value = startY - event.clientY > 70 }
function up(event) {
  if (pointer !== event.pointerId) return
  pointer = null
  if (sliding.value) { cancel(); return }
  if (state.phase === 'listening') void resource.finish()
  else if (state.phase === 'starting') cancel()
  // Releasing during permission setup must never leave the microphone recording.
}
function pointerCancel(event) { if (pointer === event.pointerId) cancel() }
function accessibleClick(event) {
  if (event.detail !== 0) return
  if (state.phase === 'listening') void resource.finish()
  else if (!active.value) start()
}
function keyboard() { cancel(); enabled.value = false; showSetup.value = false; emit('keyboard') }
function settings() { cancel(); showSetup.value = true }
function revoke() { rememberVoiceConsent(storage, principal.value, false); consent.value = false; keyboard() }
function storageChanged(event) {
  if ((event.storageArea && event.storageArea !== storage) || !isVoiceConsentStorageEvent(event, principal.value)) return
  consent.value = refreshVoiceConsent(storage, principal.value)
  if (!consent.value) { cancel(); enabled.value = false; showSetup.value = false }
}
function visibility() { if (document.hidden) cancel() }
function blur() { if (state.phase !== 'starting') cancel() }
function escape(event) { if (event.key === 'Escape' && active.value) { event.preventDefault(); cancel() } }
const capabilitiesRequest = new AbortController()
onMounted(() => { voiceCapabilities(capabilitiesRequest.signal).then(value => { service.value = value }).catch(() => { /* Recording errors remain visible and retryable. */ }) })
watch(enabled, value => { if (!value) audioSession.close(); emit('mode', value) })
watch(() => props.scope, (scope, old) => {
  const keep = enabled.value && voiceConsentOwner(old) === voiceConsentOwner(scope)
  cancel(); showSetup.value = false
  consent.value = currentVoiceConsent(storage, principal.value)
  enabled.value = Boolean(keep && consent.value)
}, { immediate: true, flush: 'sync' })
watch(() => props.disabled, value => { if (value) cancel() }, { flush: 'sync' })
window.addEventListener('pointerup', up)
window.addEventListener('pointermove', move, { passive: true })
window.addEventListener('pointercancel', pointerCancel)
window.addEventListener('blur', blur)
window.addEventListener('pagehide', cancel)
window.addEventListener('storage', storageChanged)
window.addEventListener('keydown', escape)
document.addEventListener('visibilitychange', visibility)
onBeforeUnmount(() => {
  capabilitiesRequest.abort(); resource.dispose(); audioSession.close(); emit('mode', false)
  window.removeEventListener('pointerup', up); window.removeEventListener('pointermove', move)
  window.removeEventListener('pointercancel', pointerCancel); window.removeEventListener('blur', blur)
  window.removeEventListener('pagehide', cancel); window.removeEventListener('storage', storageChanged)
  window.removeEventListener('keydown', escape)
  document.removeEventListener('visibilitychange', visibility)
})
</script>
<template>
  <div class="hold-talk" :class="{ 'compact-entry': compactEntry && !enabled, 'voice-enabled': enabled }">
    <button v-if="!enabled" type="button" class="voice-entry" :disabled="disabled" :aria-expanded="showSetup" aria-label="语音输入" @click="enter">
      <el-icon><Microphone /></el-icon><span class="voice-entry-label">语音输入</span>
    </button>
    <ElDialog v-model="showSetup" title="语音输入" width="min(420px, calc(100vw - 24px))" append-to-body>
      <div class="voice-setup">
        <p>录音由智谱转为文字，本站不保存录音。每段最长30秒。</p>
        <p v-if="!capability.available" role="status">{{ capability.message }}</p>
        <template v-else>
          <button type="button" class="voice-accept" :disabled="disabled" @click="accept">{{ consent ? '启用语音' : '同意并启用语音' }}</button>
          <p class="voice-hint">按住说话，松开发送，上滑取消。</p>
        </template>
        <button v-if="fileSupported" type="button" class="voice-file" :disabled="disabled" @click="chooseFile">{{ consent ? '选择录音文件' : '同意并选择录音文件' }}</button>
        <button v-if="consent" type="button" class="voice-revoke" @click="revoke">关闭语音授权</button>
        <button v-if="!capability.available" type="button" @click="keyboard">返回键盘输入</button>
      </div>
    </ElDialog>
    <input ref="recordingFile" class="voice-file-input" type="file" accept="audio/*,.m4a,.mp3,.wav,.aac,.ogg,.webm" capture="user" tabindex="-1" aria-hidden="true" @change="selectedFile" />
    <template v-if="enabled">
      <Teleport to="body"><div v-if="state.phase === 'starting' || state.phase === 'listening'" class="voice-recording-scene" :class="{ cancelling: sliding }" aria-hidden="true">
        <span>{{ sliding ? '松开取消' : state.phase === 'starting' ? '正在开启麦克风…' : '松开发送，上移取消' }}</span>
        <div class="voice-wave"><i v-for="n in 37" :key="n" :style="{ height: `${3 + state.level * (8 + 20 * Math.abs(Math.sin(n * 1.7)))}px` }" /></div>
      </div></Teleport>
      <div class="voice-toolbar">
        <button type="button" class="voice-utility" :aria-label="active ? '取消录音' : '键盘输入'" @click="active ? cancel() : keyboard()">
          <svg v-if="active" viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
          <svg v-else viewBox="0 0 24 24" aria-hidden="true"><rect x="2" y="5" width="20" height="14" rx="3"/><path d="M6 9h1m4 0h1m4 0h1M6 12h1m4 0h1m4 0h1M7 15h10"/></svg>
        </button>
        <button type="button" class="hold-button" :class="{ recording: state.phase === 'listening', cancel: sliding }"
          :disabled="disabled || state.phase === 'finishing'" :aria-pressed="state.phase === 'listening'"
          :aria-label="state.phase === 'listening' ? '结束录音并发送' : '开始语音输入'"
          @pointerdown="down" @pointerup="up" @pointercancel="pointerCancel" @click="accessibleClick" @contextmenu.prevent>
          <span v-if="state.phase === 'listening'" class="voice-level" aria-hidden="true"><i v-for="n in 5" :key="n" :style="{ transform: `scaleY(${0.25 + state.level * (n % 2 ? .65 : .95)})` }"/></span>
          <el-icon v-else><Microphone /></el-icon>
          <span>{{ sliding ? '松开取消' : state.phase === 'starting' ? '正在开启…' : state.phase === 'finishing' ? '正在识别…' : state.phase === 'listening' ? '松开发送' : disabled ? '语音暂不可用' : '按住说话' }}</span>
          <span v-if="state.phase === 'listening'" class="voice-counter">{{ counter }}</span>
        </button>
        <button type="button" class="voice-utility voice-settings" :disabled="active" aria-label="语音设置" @click="settings"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M4 17h16"/><circle cx="9" cy="7" r="3"/><circle cx="15" cy="17" r="3"/></svg></button>
      </div>
      <div v-if="state.message" class="voice-readout" :class="{ error: state.phase === 'error', covered: state.phase === 'starting' || state.phase === 'listening' }" :role="state.phase === 'error' ? 'alert' : 'status'">
        {{ sliding ? '松开取消，这段录音不会发送' : state.message }}<span v-if="state.phase === 'listening'" class="voice-limit">最长30秒 · 上滑取消</span>
      </div>
    </template>
  </div>
</template>
<style scoped>
.hold-talk{position:relative;width:min(760px,100%);min-width:0;margin:8px auto;color:var(--assistant-ink,#3d352a);font-size:14px;line-height:1.5}
.hold-talk.compact-entry{width:auto;margin:0;flex:none}.hold-talk.voice-enabled{width:100%;margin:0}
.hold-talk button,.voice-setup button{min-height:44px;border:1px solid var(--assistant-line,#d4c9b4);border-radius:14px;padding:10px 16px;font:inherit;background:var(--assistant-surface,#fffaf0);color:inherit;cursor:pointer;transition:background-color 140ms ease,color 140ms ease,box-shadow 140ms ease}
.voice-entry{display:inline-flex;align-items:center;justify-content:center;min-width:44px}.voice-entry-label{position:absolute;width:1px;height:1px;overflow:hidden;clip-path:inset(50%);white-space:nowrap}
.voice-toolbar{display:flex;align-items:center;gap:6px;min-height:48px;width:100%}
.hold-talk .hold-button{flex:1;min-width:0;height:48px;min-height:48px;display:flex;align-items:center;justify-content:center;gap:8px;padding:8px 10px;touch-action:none;user-select:none;-webkit-user-select:none;-webkit-touch-callout:none;white-space:nowrap;background:linear-gradient(165deg,#ffffff,#edf3ff);box-shadow:inset 0 1px 0 #ffffffd9,0 2px 5px #57431a12;color:#315777}
.hold-talk .hold-button:is(:hover,:active){transform:none;translate:none;scale:1}
.hold-talk .recording{background:linear-gradient(150deg,#4b8af0,#245bba);border-color:#245bba;box-shadow:inset 0 1px 0 #fff8df,0 2px 6px #73501d1a;color:#ffffff}
.hold-talk .cancel{background:#f5e3df;border-color:#b8796d;color:#7d332c}
.hold-talk .voice-utility{flex:none;display:grid;place-items:center;min-width:44px;width:44px;height:48px;margin:0;padding:8px;border:0;background:transparent;box-shadow:none}.voice-utility svg{width:22px;height:22px;fill:none;stroke:currentColor;stroke-width:1.6;stroke-linecap:round;stroke-linejoin:round}.voice-utility circle{fill:var(--assistant-surface,#fffaf0)}
.hold-talk button:disabled,.voice-setup button:disabled{opacity:.55;cursor:default}.hold-talk button:focus-visible,.voice-setup button:focus-visible{outline:2px solid #936619;outline-offset:3px}
.voice-recording-scene{position:fixed;z-index:90;bottom:0;left:0;right:0;height:210px;pointer-events:none;display:flex;flex-direction:column;align-items:center;justify-content:flex-end;gap:28px;padding:0 20px max(54px,env(safe-area-inset-bottom));color:#fff;background:linear-gradient(to top,#137bf4 0%,#2089f8f2 28%,#4ba3fb80 60%,#7abaff00 100%);font-size:14px;transition:background 140ms ease}.voice-recording-scene.cancelling{background:linear-gradient(to top,#aa3b62 0%,#d45877f2 28%,#df8e9e80 60%,#df8e9e00 100%)}.voice-wave{height:30px;display:flex;align-items:center;gap:3px}.voice-wave i{width:3px;min-height:3px;background:#fff;border-radius:3px;transition:height 80ms linear}@media(min-width:761px){.voice-recording-scene{left:50%;right:auto;width:min(760px,calc(100vw - 340px));transform:translateX(-30%);border-radius:40px 40px 0 0}}
.voice-readout.covered{opacity:0}
.voice-readout{position:absolute;z-index:4;inset:auto 0 calc(100% + 10px);max-height:112px;overflow:auto;box-sizing:border-box;padding:12px 14px;background:var(--assistant-surface,#fffaf0);border:1px solid var(--assistant-line,#d4c9b4);border-radius:16px;box-shadow:0 6px 22px #60471d14;pointer-events:none;overflow-wrap:anywhere;color:var(--assistant-ink,#3d352a)}
.voice-limit{display:block;font-size:12px;color:var(--assistant-muted,#756b5d);margin-top:3px}.voice-counter{font-variant-numeric:tabular-nums;font-size:12px;min-width:34px}.voice-level{display:flex;align-items:center;gap:2px;height:18px;width:22px}.voice-level i{display:block;width:3px;height:18px;border-radius:2px;background:currentColor;transform-origin:center;transition:transform 80ms linear}.error{color:#963f35}
.voice-setup p{font-size:14px;line-height:1.7;color:var(--assistant-muted,#6e6252);margin:0 0 18px}.voice-setup .voice-accept{width:100%;background:linear-gradient(150deg,#4b8af0,#245bba);border-color:#245bba;color:#ffffff;font-weight:600;box-shadow:inset 0 1px 0 #fff8df,0 3px 10px #73501d12}.voice-setup .voice-hint{font-size:12px;text-align:center;margin:12px 0 0}.voice-setup .voice-revoke{border:0;background:transparent;display:block;margin:12px auto 0;color:#756b5d}
.voice-file-input{display:none}.voice-setup .voice-file{display:block;width:100%;margin-top:14px;background:transparent;color:#315777}
@media(prefers-reduced-motion:reduce){.voice-level i,.voice-wave i,.voice-recording-scene,.hold-talk button,.voice-setup button{transition:none}}
</style>
