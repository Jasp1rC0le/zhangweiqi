<script setup>
import { computed, ref, useId } from 'vue'
import { Paperclip } from '@element-plus/icons-vue'

defineProps({ disabled: Boolean })
const files = defineModel({ type: Array, required: true })
const id = useId()
const issue = ref('')
const limit = 1024 * 1024
const extensions = '.jpg,.jpeg,.png,.webp,.heic,.heif,.pdf,.docx'
const canAdd = computed(() => files.value.length < 3)
const fileSize = (bytes) => bytes < limit ? `${Math.max(1, Math.ceil(bytes / 1024))} KB` : `${(bytes / limit).toFixed(1)} MB`

function select(event) {
  const selected = Array.from(event.target.files)
  event.target.value = ''
  issue.value = ''
  if (!selected.length) return
  const combined = [...files.value]
  for (const file of selected) {
    if (!combined.some(item => item.name === file.name && item.size === file.size && item.lastModified === file.lastModified)) {
      combined.push(file)
    }
  }
  if (selected.some(file => !/\.(jpe?g|png|webp|hei[cf]|pdf|docx)$/i.test(file.name) || !file.size)) {
    issue.value = '请选择非空的图片、PDF 或 Word（.docx）'
  } else if (combined.length > 3) {
    issue.value = '最多添加 3 份材料'
  } else if (combined.some(file => file.size > 8 * limit) || combined.reduce((sum, file) => sum + file.size, 0) > 10 * limit) {
    issue.value = '单份限 8 MB，合计限 10 MB'
  } else {
    files.value = combined
  }
}

function remove(index) {
  files.value = files.value.filter((_, i) => i !== index)
  issue.value = ''
}
</script>

<template>
  <fieldset class="leave-attachment-field" :disabled="disabled">
    <legend>佐证材料 <span v-if="!files.length">必填</span></legend>
    <p :id="id + '-help'">图片、PDF 或 Word（.docx），最多 3 份，单份 8 MB，合计 10 MB。</p>
    <ul v-if="files.length" aria-label="已选附件">
      <li v-for="(file, index) in files" :key="index">
        <Paperclip aria-hidden="true" />
        <div><strong>{{ file.name }}</strong><small>{{ fileSize(file.size) }}</small></div>
        <button type="button" :aria-label="'移除 ' + file.name" @click="remove(index)">移除</button>
      </li>
    </ul>
    <label v-if="canAdd" class="attach-control" :data-disabled="disabled">
      <Paperclip aria-hidden="true" />
      {{ files.length ? '再加一份' : '添加附件' }}
      <input type="file" :accept="extensions" multiple :aria-describedby="id + '-help'" @change="select">
    </label>
    <p v-if="issue" class="attach-error" role="alert">{{ issue }}</p>
  </fieldset>
</template>

<style scoped>
.leave-attachment-field { min-width: 0; margin: 18px 0 0; padding: 0; border: 0; }
legend { padding: 0; color: var(--assistant-ink, #29343d); font-size: 15px; font-weight: 650; }
legend span { margin-inline-start: 6px; color: var(--assistant-danger, #a12f40); font-size: 13px; font-weight: 500; }
p { margin: 6px 0 10px; line-height: 1.55; color: var(--assistant-muted, #506477); font-size: 14px; }
.attach-control { position: relative; display: inline-flex; align-items: center; gap: 8px; min-height: 44px; padding-inline: 14px; border: 1px solid var(--assistant-line, rgba(0, 0, 0, 0.1)); border-radius: 10px; background: var(--assistant-panel, #f2f2f7); color: var(--assistant-ink, #1d1d1f); font-weight: 600; cursor: pointer; transition: background-color 140ms ease, border-color 140ms ease; }
.attach-control:hover:not([data-disabled="true"]) { background: var(--assistant-hover, #e8e8ed); }
.attach-control svg { color: var(--assistant-accent, #3075c3); }
.attach-control input { position: absolute; inset: 0; width: 100%; height: 100%; opacity: 0; cursor: inherit; }
.attach-control:focus-within, button:focus-visible { outline: 2px solid var(--assistant-accent, #2563ad); outline-offset: 3px; }
.attach-control[data-disabled="true"] { opacity: .55; cursor: default; }
svg { width: 17px; height: 17px; flex: none; }
ul { list-style: none; margin: 0 0 8px; padding: 0; }
li { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; align-items: center; gap: 9px; min-height: 48px; padding: 4px 0; border-bottom: 1px solid var(--assistant-line, #dce7e1); color: var(--assistant-ink, #29343d); }
li strong { display: block; font-size: 14px; font-weight: 600; overflow-wrap: anywhere; }
li small { display: block; color: var(--assistant-muted, #506477); font-size: 13px; font-variant-numeric: tabular-nums; }
li button { min-width: 44px; min-height: 44px; padding-inline: 4px; border: 0; border-radius: 8px; color: var(--assistant-accent, #245b94); background: transparent; font: inherit; font-size: 14px; cursor: pointer; }
li button:disabled { opacity: .55; cursor: default; }
.attach-error { color: var(--assistant-danger, #a12f40); }
</style>
