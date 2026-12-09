<script setup>
import { onBeforeUnmount, ref, useId, watch } from 'vue'
import { readTeachingAbsenceReport } from '@/api/teaching'
import { absenceThresholds, highestAbsenceThreshold } from '@/utils/absenceThresholds'
import { createLatestRequest } from '@/utils/latestRequest'

const props = defineProps({ owner: String, view: String, disabled: Boolean, refresh: Number })
const emit = defineEmits(['details'])
const threshold = ref(absenceThresholds[0])
const report = ref(null), busy = ref(false), error = ref('')
const headingId = useId()
let refreshPending = false

const reader = createLatestRequest({
  load: async (view, minimumHours, page, { signal }) => {
    const read = number => readTeachingAbsenceReport({ filter: { view, semester: 'CURRENT' },
      criteria: { minimumHours }, page: number }, signal)
    let response
    try { response = await read(page) }
    catch (failure) {
      if (!page || failure.response?.status !== 400 || signal.aborted) throw failure
      response = await read(0)
    }
    const { data } = response
    if (typeof data?.semester !== 'string' || !data.semester || data.criteria?.minimumHours !== minimumHours
      || !Array.isArray(data.items) || !Number.isSafeInteger(data.total) || data.total < 0
      || !Number.isSafeInteger(data.page) || !Number.isSafeInteger(data.totalPages)
      || data.items.some(row => typeof row.studentId !== 'string' || typeof row.name !== 'string'
        || typeof row.className !== 'string' || !Number.isSafeInteger(row.missedHours) || row.missedHours < minimumHours)) {
      throw new Error('旷课预警响应不完整，请重新读取')
    }
    return data
  },
  onStart: () => { busy.value = true; error.value = '' },
  onSuccess: value => { report.value = value },
  onError: failure => {
    report.value = null
    error.value = failure.response?.data?.message || failure.message || '旷课预警暂时无法读取'
  },
  onFinish: () => { busy.value = false },
})

function load(page = 0) {
  if (!props.owner || props.disabled || busy.value) return
  refreshPending = false
  return reader.run(props.view, threshold.value, page)
}
function refreshThresholds() {
  if (props.disabled || busy.value) { refreshPending = true; return }
  return load(report.value?.page ?? 0)
}
function choose(level) {
  if (props.disabled || busy.value || level === threshold.value) return
  threshold.value = level
  report.value = null
  void load()
}

watch(() => [props.owner, props.view], () => {
  reader.cancel()
  threshold.value = absenceThresholds[0]
  report.value = null
  error.value = ''
  refreshPending = false
  void load()
}, { immediate: true, flush: 'sync' })
watch(() => props.refresh, refreshThresholds)
watch([() => props.disabled, busy], ([disabled, loading]) => {
  if (!disabled && !loading && (refreshPending || (!report.value && !error.value))) void refreshThresholds()
})
onBeforeUnmount(() => reader.dispose())
defineExpose({ refresh: refreshThresholds })
</script>

<template>
  <section class="threshold-panel" :aria-labelledby="headingId" :aria-busy="busy">
    <header>
      <div>
        <h2 :id="headingId">旷课课时预警</h2>
        <p>{{ report?.semester || '本学期' }} · 全部授权班级</p>
      </div>
      <button type="button" :disabled="disabled || busy" @click="refreshThresholds">刷新</button>
    </header>
    <nav aria-label="旷课预警课时">
      <button v-for="level in absenceThresholds" :key="level" type="button"
        :aria-pressed="threshold === level" :disabled="disabled || busy" @click="choose(level)">{{ level }} 课时</button>
    </nav>
    <p v-if="busy && !report" role="status">正在读取旷课预警…</p>
    <p v-else-if="error" role="alert" class="threshold-error">{{ error }}</p>
    <template v-else-if="report">
      <p class="threshold-total" role="status">已确认旷课达到 {{ threshold }} 课时的学生 <strong>{{ report.total }} 人</strong></p>
      <p v-if="report.unknownAbsenceRecords">另有 {{ report.unknownAbsenceRecords }} 条旷课记录的课时待核对。</p>
      <ul v-if="report.items.length">
        <li v-for="row in report.items" :key="row.studentId">
          <div><strong>{{ row.name }}</strong><small>{{ row.className }}</small></div>
          <div class="threshold-hours"><strong>{{ row.missedHours }} 课时</strong><small>已达 {{ highestAbsenceThreshold(row.missedHours) }} 课时档</small></div>
        </li>
      </ul>
      <button v-if="report.total" type="button" :disabled="disabled || busy"
        @click="emit('details', $event, report.semester, threshold)">查看预警明细</button>
      <div v-if="report.totalPages > 1" class="threshold-pagination" aria-label="预警名单分页">
        <button type="button" :disabled="disabled || busy || !report.page" @click="load(report.page - 1)">上一页</button>
        <span>{{ report.page + 1 }} / {{ report.totalPages }}</span>
        <button type="button" :disabled="disabled || busy || report.page + 1 >= report.totalPages" @click="load(report.page + 1)">下一页</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.threshold-panel {
  margin-block: 16px; padding: 16px 18px 18px; box-sizing: border-box; min-width: 0;
  border: 1px solid var(--page-line, #d6dce7); border-radius: 16px;
  background: var(--page-raised, #fff); color: var(--page-ink, #19253a);
}
header, .threshold-pagination { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
header { align-items: flex-start; }
header > div { min-width: 0; }
h2 { margin: 0; font-size: 1rem; font-weight: 650; }
p, small { color: var(--page-muted, #4c5a71); font-size: .8125rem; line-height: 1.5; }
p { margin: 6px 0; }
nav { display: flex; gap: 2px; margin-block: 12px 8px; padding: 3px; border-radius: 10px; background: var(--page-recess, #eaedf4); }
nav button, .threshold-panel nav button { flex: 1; min-height: 34px; padding: 0 6px; border: 0; border-radius: 8px; background: transparent; font-size: .8125rem; color: var(--page-muted, #4c5a71); }
nav button[aria-pressed='true'], .threshold-panel nav button[aria-pressed='true'] { background: var(--page-raised, #fff); color: var(--page-ink, #19253a); font-weight: 600; box-shadow: 0 1px 2px #1a2a4414; }
button {
  min-height: 40px; padding: 0 12px; border: 1px solid var(--page-line, #d6dce7); white-space: nowrap;
  border-radius: 9px; background: var(--page-raised, #fff); color: inherit; font: inherit; font-size: .875rem; cursor: pointer;
}
header button { flex: none; min-height: 34px; font-size: .8125rem; }
button:disabled { opacity: .5; cursor: default; }
ul { padding: 0; margin: 10px 0; list-style: none; }
li { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 10px; border-top: 1px solid var(--page-line, #d6dce7); padding: 10px 0; }
li strong { font-size: .9375rem; font-weight: 600; }
li :is(strong,small) { display: block; overflow-wrap: anywhere; }
.threshold-total strong, .threshold-hours strong { color: #b4233a; }
.threshold-hours { text-align: end; }
.threshold-error { color: var(--page-danger, #982e43); }
.threshold-pagination { margin-top: 10px; font-size: .8125rem; font-variant-numeric: tabular-nums; }
</style>
