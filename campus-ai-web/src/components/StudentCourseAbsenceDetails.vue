<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import http from '@/api/http'
import { createLatestRequest } from '@/utils/latestRequest'
import { teachingClock, teachingDate } from '@/utils/teaching'

const props = defineProps({
  semester: { type: String, required: true },
  course: { type: Object, required: true },
  refresh: { type: Number, required: true },
  disabled: Boolean,
})
const result = ref(null)
const totals = computed(() => `${props.course.missedHours}/${props.course.unknownAbsentLessons}`)
const records = computed(() => result.value?.totals === totals.value ? result.value.data : null)
const busy = ref(false)
const error = ref('')
let requestedPage = 0
const pageSize = 20
const reader = createLatestRequest({
  load: async ({ page }, { signal }) => {
    const path = `/api/teaching/register/absence-warnings/${encodeURIComponent(props.course.courseId)}/records`
    const request = async number => {
      const { data } = await http.get(path, { params: { semester: props.semester, page: number }, signal })
      if (data?.page !== number || !Number.isSafeInteger(data.total) || data.total < 0
        || data.totalPages !== Math.ceil(data.total / pageSize)
        || !Array.isArray(data.items) || data.items.length !== Math.min(pageSize, Math.max(0, data.total - number * pageSize))
        || data.items.some(row => typeof row?.lessonId !== 'string' || typeof row.startsAt !== 'string'
          || !Number.isFinite(Date.parse(row.startsAt)) || (row.absenceHours != null
            && (!Number.isSafeInteger(row.absenceHours) || row.absenceHours < 1)))) {
        throw new Error('旷课明细响应不完整')
      }
      return data
    }
    try { return await request(page) }
    catch (failure) {
      if (page > 0 && failure.response?.status === 400 && !signal.aborted) return request(0)
      throw failure
    }
  },
  onStart: () => { busy.value = true; error.value = '' },
  onSuccess: (data, _request, query) => {
    requestedPage = data.page
    result.value = { data, totals: query.totals }
  },
  onError: failure => { result.value = null; error.value = failure.response?.data?.message || '暂时无法读取旷课明细。' },
  onFinish: () => { busy.value = false },
})

function load(page = requestedPage) {
  if (props.disabled) return
  requestedPage = page
  void reader.run({ page, totals: totals.value })
}
watch(() => [props.refresh, props.disabled], ([, disabled]) => {
  if (disabled) reader.cancel()
  else load()
})
onMounted(() => load(0))
onBeforeUnmount(() => reader.dispose())
</script>

<template>
  <div class="student-absence-details" :aria-busy="busy">
    <p v-if="error" role="status">{{ error }} <button type="button" :disabled="disabled" @click="load()">重试</button></p>
    <p v-else-if="busy && !records">正在核对旷课明细…</p>
    <template v-else-if="records">
      <p v-if="!records.total" role="status">当前没有这门课的旷课记录。</p>
      <ul v-else aria-label="本课程旷课明细">
        <li v-for="row in records.items" :key="row.lessonId">
          <time :datetime="row.startsAt">{{ teachingDate(row.startsAt) }} {{ teachingClock(row.startsAt) }}</time>
          <span>{{ row.absenceHours == null ? '课时待核对' : `${row.absenceHours} 课时` }}</span>
        </li>
      </ul>
      <nav v-if="records.totalPages > 1" aria-label="旷课明细分页">
        <button type="button" :disabled="disabled || busy || records.page === 0" @click="load(records.page - 1)">上一页</button>
        <span>{{ records.page + 1 }} / {{ records.totalPages }}</span>
        <button type="button" :disabled="disabled || busy || records.page + 1 >= records.totalPages" @click="load(records.page + 1)">下一页</button>
      </nav>
    </template>
  </div>
</template>

<style scoped>
.student-absence-details { padding: 0 0 .65rem 1rem; font-size: .875rem; }
.student-absence-details p { margin: .25rem 0; color: var(--page-muted); }
.student-absence-details ul { margin: 0; padding: 0; list-style: none; }
.student-absence-details li, .student-absence-details nav { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; gap: .25rem .75rem; }
.student-absence-details li { padding: .4rem 0; border-block-start: 1px solid var(--page-line); }
.student-absence-details nav { margin-block-start: .4rem; }
</style>
