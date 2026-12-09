<script>
const acknowledged = new Map()
</script>

<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, shallowRef, useId, watch } from 'vue'
import { absenceThresholds } from '@/utils/absenceThresholds'

const props = defineProps({ owner: String, warning: Object, enabled: Boolean, checking: Boolean })
const emit = defineEmits(['details'])
const dialog = ref(null)
const notice = shallowRef(null)
const titleId = useId()
const descriptionId = useId()

function seen(key) {
  let persisted = 0
  try { persisted = Number(localStorage.getItem(key)) } catch { /* Storage can be disabled. */ }
  return Math.max(acknowledged.get(key) ?? 0, absenceThresholds.includes(persisted) ? persisted : 0)
}

function close() {
  notice.value = null
  if (dialog.value?.open) dialog.value.close()
}

async function offer() {
  const warning = props.warning
  if (!props.enabled || !props.owner || !warning?.semester) { close(); return }
  if (props.checking) return
  const account = props.owner.split(':').slice(0, 2).join(':')
  const key = 'campthink-absence-reminder:' + JSON.stringify([account, warning.semester])
  const previous = seen(key)
  const levels = absenceThresholds.filter(level => level > previous && warning.reachedThresholds.includes(level))
  if (!levels.length) { close(); return }
  if (notice.value && notice.value.key !== key) close()
  const blocked = () => document.hidden || [...document.querySelectorAll('dialog[open]')].some(item => item !== dialog.value)
  if (blocked()) return
  const current = { key, levels, hours: warning.missedHours, semester: warning.semester }
  notice.value = current
  await nextTick()
  if (notice.value === current && dialog.value && !dialog.value.open
      && props.enabled && !props.checking && !blocked()) dialog.value.showModal()
}

function acknowledge() {
  const current = notice.value
  if (!current) return
  const level = Math.max(seen(current.key), current.levels.at(-1))
  acknowledged.set(current.key, level)
  try { localStorage.setItem(current.key, String(level)) } catch { /* The current window still remembers it. */ }
  close()
}

function showDetails() {
  acknowledge()
  emit('details')
}

function storageChanged(event) {
  if (notice.value?.key === event.key) void offer()
}

watch(() => [props.owner, props.warning, props.enabled, props.checking], offer, { flush: 'post' })
onMounted(() => {
  document.addEventListener('close', offer, true)
  window.addEventListener('storage', storageChanged)
  void offer()
})
onBeforeUnmount(() => {
  document.removeEventListener('close', offer, true)
  window.removeEventListener('storage', storageChanged)
  close()
})
</script>

<template>
  <dialog ref="dialog" class="absence-reminder-dialog" role="alertdialog"
    :aria-labelledby="titleId" :aria-describedby="descriptionId" @cancel.prevent="acknowledge" @keydown.stop>
    <div v-if="notice" class="absence-reminder-content">
      <p class="absence-reminder-term">{{ notice.semester }}</p>
      <h2 :id="titleId">旷课课时提醒</h2>
      <p :id="descriptionId">
        本学期已登记旷课 <strong>{{ notice.hours }} 课时</strong>，达到
        {{ notice.levels.join('、') }} 课时提醒线。
      </p>
      <div class="absence-reminder-actions">
        <button type="button" class="absence-reminder-primary" autofocus @click="showDetails">查看旷课明细</button>
        <button type="button" @click="acknowledge">知道了</button>
      </div>
    </div>
  </dialog>
</template>

<style scoped>
.absence-reminder-dialog {
  width: min(390px, calc(100vw - 32px)); max-height: calc(100dvh - 48px); box-sizing: border-box;
  padding: 22px; border: 1px solid var(--page-line, #ded7ce); border-radius: 18px;
  background: var(--page-raised, #fff); color: var(--page-ink, #202a38);
}
.absence-reminder-dialog:modal { overscroll-behavior: contain; }
.absence-reminder-dialog::backdrop {
  overflow: hidden; overscroll-behavior: contain; background: rgb(22 25 33 / 35%);
}
.absence-reminder-content h2 { margin: 5px 0 12px; font-size: 1.25rem; }
.absence-reminder-content p { margin: 0; font-size: .9375rem; line-height: 1.65; overflow-wrap: anywhere; }
.absence-reminder-content .absence-reminder-term { color: var(--page-muted, #515b68); font-size: .8125rem; }
.absence-reminder-content strong { color: var(--page-warning, #85431f); }
.absence-reminder-actions { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 18px; }
.absence-reminder-actions button {
  flex: 1 0 auto; min-height: 44px; padding-inline: 12px; border: 1px solid var(--page-line, #ded7ce);
  border-radius: 10px; background: transparent; color: var(--page-deep, #514573); font: inherit; cursor: pointer;
}
.absence-reminder-actions .absence-reminder-primary {
  background: var(--page-deep, #514573); border-color: var(--page-deep, #514573); color: var(--page-on-accent, #fff);
}
.absence-reminder-actions button:focus-visible { outline: 2px solid var(--page-deep, #514573); outline-offset: 2px; }
</style>
