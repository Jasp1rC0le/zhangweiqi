<script setup>
import { nextTick, onBeforeUnmount, ref, shallowRef, useId, watch } from 'vue'
import { Close, Paperclip } from '@element-plus/icons-vue'
import { downloadLeaveAttachment, readLeaveAttachments } from '@/api/leaveAttachments'

const props = defineProps({
  owner: { type: String, required: true },
  view: { type: String, required: true },
  requestId: { type: String, required: true },
  lessonId: String,
})
const expanded = ref(false)
const files = ref(null)
const error = ref('')
const loading = ref(false)
const downloading = ref('')
const previewDialog = ref(null)
const preview = shallowRef(null)
const previewTitleId = useId()
const imageTypes = { jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp' }
const hasModal = typeof globalThis.HTMLDialogElement?.prototype.showModal === 'function'
let controller

function clearPreview() {
  if (!preview.value) return
  controller?.abort()
  if (preview.value.url) URL.revokeObjectURL(preview.value.url)
  preview.value = null
}

function closePreview() {
  if (previewDialog.value?.open) previewDialog.value.close()
  clearPreview()
}

function reset() {
  closePreview()
  controller?.abort()
  controller = null
  files.value = null
  error.value = ''
  loading.value = false
  downloading.value = ''
}

function operation() {
  controller = new AbortController()
  return controller.signal
}

async function load() {
  if (loading.value || !props.owner) return
  const signal = operation()
  loading.value = true
  error.value = ''
  try {
    const list = await readLeaveAttachments(props.requestId, props.lessonId, props.view, signal)
    if (!signal.aborted) files.value = list
  } catch (failure) {
    if (!signal.aborted) error.value = failure.response?.data?.message || '暂时读不到材料，请重试'
  } finally {
    if (!signal.aborted) loading.value = false
  }
}

function previewType(file) {
  const extension = /\.(jpe?g|png|webp)$/i.exec(file.name)?.[1]
  return hasModal && extension ? imageTypes[extension.toLowerCase()] : null
}

function saveFile(data, filename) {
  const url = URL.createObjectURL(data)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.append(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 10000)
}

async function openAttachment(file) {
  if (downloading.value || preview.value || !props.owner) return
  const type = previewType(file)
  if (!type) return download(file)
  const signal = operation()
  preview.value = { file, loading: true }
  await nextTick()
  if (signal.aborted) return
  previewDialog.value.showModal()
  try {
    const blob = await downloadLeaveAttachment(props.requestId, props.lessonId, props.view, file, signal)
    if (signal.aborted || !previewDialog.value?.open) return
    const url = URL.createObjectURL(blob.slice(0, blob.size, type))
    preview.value = { file, blob, url, loading: false }
  } catch {
    if (!signal.aborted && previewDialog.value?.open) {
      preview.value = { file, loading: false, error: '暂时无法读取图片，请重试。' }
    }
  }
}

function imageUnavailable(event) {
  if (preview.value?.url !== event.currentTarget.getAttribute('src')) return
  preview.value = { ...preview.value, error: '当前浏览器无法预览，可下载原图。' }
}

function previewClosed() {
  if (!previewDialog.value?.open) clearPreview()
}

async function download(file) {
  if (downloading.value || !props.owner) return
  const signal = operation()
  downloading.value = file.id
  error.value = ''
  try {
    const data = await downloadLeaveAttachment(props.requestId, props.lessonId, props.view, file, signal)
    if (signal.aborted) return
    saveFile(data, file.name)
  } catch (failure) {
    if (!signal.aborted) error.value = failure.response ? '暂时无法下载，请重试' : failure.message
  } finally {
    if (!signal.aborted) downloading.value = ''
  }
}

function toggle(event) {
  expanded.value = event.currentTarget.open
  if (expanded.value) load()
  else reset()
}

watch(() => [props.owner, props.view, props.requestId, props.lessonId], () => {
  reset()
  if (expanded.value) load()
}, { flush: 'sync' })
onBeforeUnmount(reset)
</script>

<template>
  <details class="leave-attachment-list" @toggle="toggle">
    <summary><Paperclip aria-hidden="true" /> 查看佐证材料</summary>
    <p v-if="loading" role="status">正在读取材料…</p>
    <p v-else-if="files?.length === 0">这份申请没有历史附件。</p>
    <ul v-else-if="files?.length">
      <li v-for="file in files" :key="file.id">
        <span>{{ file.name }}</span>
        <button type="button" :disabled="!!downloading" :aria-haspopup="previewType(file) ? 'dialog' : undefined"
          :aria-label="(previewType(file) ? '预览 ' : '下载 ') + file.name" @click="openAttachment(file)">
          {{ downloading === file.id ? '下载中…' : previewType(file) ? '预览' : '下载' }}
        </button>
      </li>
    </ul>
    <p v-if="error" class="read-error" role="alert">{{ error }} <button v-if="!files" type="button" @click="load">重试</button></p>
    <dialog v-if="hasModal" ref="previewDialog" class="leave-image-preview" :aria-labelledby="previewTitleId" @close="previewClosed">
      <template v-if="preview">
        <header class="preview-header">
          <h3 :id="previewTitleId">{{ preview.file.name }}</h3>
          <button type="button" class="preview-close" aria-label="关闭预览" autofocus @click="closePreview">
            <Close aria-hidden="true" />
          </button>
        </header>
        <div class="preview-frame">
          <p v-if="preview.loading" role="status">正在读取图片…</p>
          <p v-else-if="preview.error" role="status">{{ preview.error }}</p>
          <img v-else :src="preview.url" :alt="preview.file.name" @error="imageUnavailable">
        </div>
        <footer v-if="preview.blob" class="preview-actions">
          <button type="button" @click="saveFile(preview.blob, preview.file.name)">下载原图</button>
        </footer>
      </template>
    </dialog>
  </details>
</template>

<style scoped>
.leave-attachment-list { margin-block: 4px 8px; min-width: 0; border-block: 1px solid var(--assistant-line, #dce7e1); }
summary { display: flex; align-items: center; gap: 7px; min-height: 44px; color: var(--assistant-accent, #245b94); font-size: 14px; font-weight: 600; cursor: pointer; list-style: none; }
summary::-webkit-details-marker { display: none; }
summary svg { width: 16px; height: 16px; flex: none; }
summary::after { content: ""; width: 6px; height: 6px; margin-inline: auto 3px; border-right: 1.5px solid; border-bottom: 1.5px solid; transform: rotate(45deg); }
.leave-attachment-list[open] summary::after { transform: rotate(225deg); }
:is(summary, button):focus-visible { outline: 2px solid var(--assistant-accent, #2563ad); outline-offset: 3px; }
ul { list-style: none; margin: 0; padding: 0; }
li { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding-block: 2px; border-top: 1px solid var(--assistant-line, #dce7e1); font-size: 14px; }
li span { min-width: 0; overflow-wrap: anywhere; }
button { min-width: 44px; min-height: 44px; flex: none; padding: 0 5px; border: 0; border-radius: 8px; color: var(--assistant-accent, #245b94); background: transparent; font: inherit; cursor: pointer; }
button:disabled { opacity: .55; cursor: default; }
p { margin: 4px 0 10px; color: var(--assistant-muted, #506477); font-size: 14px; line-height: 1.5; }
.read-error { color: var(--assistant-danger, #a12f40); }
.leave-image-preview {
  box-sizing: border-box;
  inline-size: min(42rem, calc(100% - 2rem));
  max-block-size: calc(100vh - 2rem);
  max-block-size: calc(100dvh - 2rem);
  padding: 14px;
  border: 0;
  border-radius: 24px;
  background: var(--page-raised, var(--assistant-surface, #fff));
  color: var(--assistant-ink, #263645);
  box-shadow: var(--shadow-dialog, 0 20px 60px rgb(0 0 0 / .26));
}
.leave-image-preview[open] { display: grid; gap: 12px; }
.leave-image-preview:modal { overscroll-behavior: contain; }
.leave-image-preview::backdrop { background: rgb(18 26 44 / .64); overflow: hidden; overscroll-behavior: contain; }
.preview-header { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; gap: 10px; }
.preview-header h3 { margin: 0; font-size: 1rem; line-height: 1.45; overflow-wrap: anywhere; }
.preview-close { display: grid; place-items: center; padding: 0; background: var(--page-recess, #edf0f5); color: inherit; }
.preview-close svg { width: 18px; height: 18px; }
.preview-frame {
  display: grid;
  place-items: center;
  min-block-size: 8rem;
  border-radius: 10px;
  background: var(--page-recess, #edf0f5);
  overflow: auto;
  text-align: center;
}
.preview-frame p { margin: 0; padding: 0 14px; }
.preview-frame img {
  display: block;
  max-inline-size: 100%;
  max-block-size: min(60vh, 36rem);
  max-block-size: min(60dvh, 36rem);
  object-fit: contain;
  outline: 1px solid oklch(0 0 0 / .1);
  outline-offset: -1px;
}
.preview-actions { display: flex; justify-content: flex-end; }
.preview-actions button { padding-inline: 14px; background: var(--page-soft, #eef0f8); font-weight: 600; }
</style>
