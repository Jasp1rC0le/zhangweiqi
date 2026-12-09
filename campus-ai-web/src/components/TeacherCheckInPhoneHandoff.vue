<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, useId, watch } from 'vue'
import { ArrowRight, CopyDocument, Iphone } from '@element-plus/icons-vue'
import { checkInLessonId, classCheckInUrl } from '@/utils/checkInLink'
import { createScopedTextCopy } from '@/utils/scopedTextCopy'

const props = defineProps({
  lessonId: { type: String, required: true },
  method: { type: String, required: true },
})
const expanded = ref(false)
const qrImage = ref('')
const qrUnavailable = ref(false)
const linkField = ref(null)
const linkId = useId()
const copyState = reactive({ busy: false, notice: '', manualText: '' })
const phoneUrl = computed(() => checkInLessonId(props.lessonId)
  ? new URL(classCheckInUrl(props.lessonId, props.method), window.location.origin).href : '')
const copyAvailable = () => expanded.value && !!phoneUrl.value
const copyResource = createScopedTextCopy({
  key: () => phoneUrl.value,
  available: copyAvailable,
  text: () => phoneUrl.value,
  state: copyState,
  write: url => navigator.clipboard.writeText(url),
  successNotice: '已复制发起链接',
  failureNotice: '可手动复制下方链接',
})
const supportsCommands = typeof CommandEvent === 'function' && 'commandForElement' in HTMLButtonElement.prototype

watch([expanded, phoneUrl], async ([open, url], _, onCleanup) => {
  copyResource.reset()
  qrImage.value = ''
  qrUnavailable.value = false
  if (!open || !url) return
  let current = true
  onCleanup(() => { current = false })
  try {
    const { default: encoder } = await import('qrcode')
    if (!current) return
    const image = await encoder.toDataURL(url, { width: 360, margin: 4, errorCorrectionLevel: 'M' })
    if (current) qrImage.value = image
  } catch {
    if (current) qrUnavailable.value = true
  }
})

watch(() => copyState.notice, (notice, _, onCleanup) => {
  if (!notice || copyState.manualText) return
  const timer = setTimeout(() => { copyState.notice = '' }, 3200)
  onCleanup(() => clearTimeout(timer))
})

async function copyPhoneLink() {
  const url = phoneUrl.value
  await copyResource.copy()
  await nextTick()
  if (copyAvailable() && url === phoneUrl.value && copyState.manualText) {
    linkField.value?.focus()
    linkField.value?.select()
  }
}

onBeforeUnmount(() => copyResource.dispose())
</script>

<template>
  <details v-if="phoneUrl" class="phone-handoff" @toggle="expanded = $event.currentTarget.open">
    <summary><Iphone aria-hidden="true" />用手机发起<ArrowRight class="handoff-chevron" aria-hidden="true" /></summary>
    <div v-if="expanded" class="handoff-card">
      <div v-if="!qrUnavailable" class="handoff-code" :aria-busy="!qrImage">
        <img v-if="qrImage" :src="qrImage" alt="教师发起签到入口二维码" width="144" height="144" decoding="async" />
      </div>
      <div class="handoff-copy">
        <strong>教师发起入口</strong>
        <p>{{ qrUnavailable ? '可复制链接到手机，登录任课账号后发起。' : '用手机相机扫码，登录任课账号后发起。' }}电脑会自动显示同一轮签到。</p>
        <button type="button" :command="supportsCommands ? '--copy' : undefined"
          :commandfor="supportsCommands ? linkId : undefined" @click="!supportsCommands && copyPhoneLink()">
          <CopyDocument aria-hidden="true" />复制发起链接
        </button>
        <p class="handoff-notice" role="status">{{ copyState.notice }}</p>
      </div>
      <div v-show="copyState.manualText" class="handoff-manual">
        <label :for="linkId">手机发起链接</label>
        <input :id="linkId" ref="linkField" type="text" :value="phoneUrl" readonly spellcheck="false"
          @command="$event.command === '--copy' && copyPhoneLink()" />
      </div>
    </div>
  </details>
</template>

<style scoped>
.phone-handoff { min-inline-size: 0; border-block-start: 1px solid var(--check-line); }
.phone-handoff summary {
  display: flex;
  align-items: center;
  gap: .5rem;
  min-block-size: 44px;
  padding-inline: .2rem;
  list-style: none;
  color: var(--check-accent);
  font-size: .9375rem;
  font-weight: 650;
  cursor: pointer;
}
.phone-handoff summary::-webkit-details-marker { display: none; }
.phone-handoff svg { inline-size: 1rem; block-size: 1rem; flex: none; }
.handoff-chevron { margin-inline-start: auto; color: var(--check-muted); }
.phone-handoff[open] .handoff-chevron { transform: rotate(90deg); }
.handoff-card {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: .85rem 1rem;
  padding: .85rem;
  border-radius: .75rem;
  background: var(--check-wash);
}
.handoff-code {
  inline-size: min(100%, 144px);
  aspect-ratio: 1;
  flex: none;
  background: #fff;
  border-radius: .55rem;
  overflow: hidden;
}
.handoff-code img { display: block; inline-size: 100%; block-size: auto; }
.handoff-copy { display: grid; gap: .35rem; flex: 1 1 9rem; min-inline-size: 0; }
.handoff-copy strong { color: var(--check-ink); line-height: 1.35; }
.handoff-copy p { margin: 0; color: var(--check-muted); line-height: 1.55; font-size: .875rem; }
.handoff-copy button {
  display: inline-flex;
  align-items: center;
  justify-self: start;
  gap: .45rem;
  min-block-size: 44px;
  max-inline-size: 100%;
  padding: .35rem .65rem;
  border: 1px solid var(--check-line);
  border-radius: .55rem;
  background: var(--page-raised);
  color: var(--check-accent);
  font: inherit;
  font-size: .875rem;
  font-weight: 650;
  cursor: pointer;
}
@media (hover: hover) {
  .phone-handoff summary:hover { text-decoration: underline; text-underline-offset: .2em; }
  .handoff-copy button:hover { background: var(--page-soft); }
}
.handoff-notice:empty { position: absolute; inline-size: 1px; block-size: 1px; overflow: hidden; clip-path: inset(50%); }
.handoff-manual { display: grid; gap: .3rem; flex: 1 1 100%; min-inline-size: 0; color: var(--check-muted); font-size: .875rem; }
.handoff-manual input {
  inline-size: 100%;
  min-block-size: 44px;
  padding: .35rem .55rem;
  box-sizing: border-box;
  border: 1px solid var(--check-line);
  border-radius: .55rem;
  background: var(--page-raised);
  color: var(--check-ink);
  font: inherit;
  font-size: 1rem;
}
</style>
