<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import AttendanceStatisticsAsk from './AttendanceStatisticsAsk.vue'
import http from '@/api/http'
import { readTeachingAbsenceReport } from '@/api/teaching'
import { absenceThresholds } from '@/utils/absenceThresholds'
import { createLatestRequest } from '@/utils/latestRequest'
import { teachingClock, teachingDate } from '@/utils/teaching'

const props = defineProps({
  owner: { type: String, required: true }, view: { type: String, required: true },
  initialClass: String, initialCourse: String, initialSemester: String, initialMinimumHours: Number,
  disabled: Boolean, refresh: Number,
})
const emit = defineEmits(['close', 'lesson'])
const heading = ref(), headingId = useId()
const filterButton = ref(), filterField = ref(), filtersOpen = ref(false)
const catalog = ref(null)
const filters = ref({ semester: '', classId: '', courseId: '', search: '', mode: props.view === 'TEACHER' ? 'RATIO' : 'ALL' })
const draft = ref({ ...filters.value })
const report = ref(null), applied = ref(null), selected = ref(null), records = ref(null)
const catalogBusy = ref(false), reportBusy = ref(false), detailBusy = ref(false)
const error = ref(''), detailError = ref('')
const term = computed(() => catalog.value?.semesters.find(item => item.name === filters.value.semester))
const courses = computed(() => catalog.value?.courses.filter(item => item.semester === draft.value.semester) || [])
const options = computed(() => [
  ['ALL', '全部旷课'],
  ...(props.view === 'TEACHER' ? [] : absenceThresholds.map(level => [String(level), `${level} 课时及以上`])),
  ['RATIO', '单科超 1/3'],
])
const locked = computed(() => props.disabled || catalogBusy.value)
const statsScope = computed(() => term.value && ({
  view: props.view, from: term.value.from, to: term.value.to, semester: filters.value.semester,
  classId: filters.value.classId || undefined, courseId: filters.value.courseId || undefined,
}))
const statsLabel = computed(() => [
  catalog.value?.classes.find(item => item.id === filters.value.classId)?.name,
  catalog.value?.courses.find(item => item.id === filters.value.courseId)?.name,
].filter(Boolean).join(' · ') || (props.view === 'TEACHER' ? '本人任课范围' : '全部授权班级'))
const filterLabel = computed(() => [
  options.value.find(([key]) => key === filters.value.mode)?.[1], statsLabel.value, filters.value.semester,
  filters.value.search,
].filter(Boolean).join(' · '))
const errorText = (failure, fallback) => failure.response?.data?.message || fallback
const isPage = value => Array.isArray(value?.items) && Number.isSafeInteger(value.total) &&
  Number.isSafeInteger(value.page) && Number.isSafeInteger(value.totalPages)

const detailReader = createLatestRequest({
  load: async (filter, studentId, page, { signal }) => {
    const { data } = await http.post('/api/teaching/register/absences/records', { filter, studentId, page }, { signal })
    if (!isPage(data)) throw new Error('invalid records')
    return data
  },
  onStart: () => { detailBusy.value = true; detailError.value = '' },
  onSuccess: data => { records.value = data },
  onError: failure => { records.value = null; detailError.value = errorText(failure, '旷课明细暂时无法读取。') },
  onFinish: () => { detailBusy.value = false },
})
function closeDetail() {
  detailReader.cancel()
  selected.value = null; records.value = null; detailError.value = ''
}
const reader = createLatestRequest({
  load: async (filter, criteria, page, { signal }) => {
    const { data } = await readTeachingAbsenceReport({ filter, criteria, page }, signal)
    if (!isPage(data)) throw new Error('invalid report')
    return data
  },
  onStart: () => { reportBusy.value = true; error.value = ''; report.value = null; closeDetail() },
  onSuccess: (data, _request, filter) => { report.value = data; applied.value = filter },
  onError: failure => { error.value = errorText(failure, '旷课名单暂时无法读取。') },
  onFinish: () => { reportBusy.value = false },
})
function load(page = 0) {
  const { mode, semester, classId, courseId, search } = filters.value
  if (locked.value || !semester) return
  const filter = { view: props.view, semester, classId, courseId, search }
  const criteria = mode === 'RATIO' ? { courseDenominator: 3 } :
    mode === 'ALL' ? null : { minimumHours: Number(mode) }
  return reader.run(filter, criteria, page)
}
const catalogReader = createLatestRequest({
  load: async ({ signal }) => {
    const { data } = await http.get('/api/teaching/register/options', { params: { view: props.view }, signal })
    if (!Array.isArray(data?.semesters) || !Array.isArray(data?.classes) || !Array.isArray(data?.courses)) throw new Error('invalid catalog')
    return data
  },
  onStart: () => { catalogBusy.value = true; error.value = '' },
  onSuccess: data => {
    const selectedTerm = data.semesters.find(item => item.name === props.initialSemester)
    const selectedMode = props.initialMinimumHours == null ? null : String(props.initialMinimumHours)
    if ((props.initialSemester && !selectedTerm)
      || (selectedMode && !options.value.some(([value]) => value === selectedMode))) {
      error.value = '预警范围已变化，请刷新预警名单。'
      return
    }
    catalog.value = data
    const initialCourse = data.courses.find(item => item.id === props.initialCourse)
    const initialClass = data.classes.find(item => item.id === props.initialClass)
    filters.value = {
      ...filters.value, semester: selectedTerm?.name || initialCourse?.semester || data.currentSemester || data.semesters[0]?.name || '',
      mode: selectedMode || filters.value.mode,
      classId: initialClass?.id || '', courseId: initialCourse?.id || '',
    }
    catalogBusy.value = false
    if (props.initialCourse && !initialCourse) error.value = '该课程暂不在可查询范围，请选择已发布的任课课程。'
    else load()
  },
  onError: failure => { error.value = errorText(failure, '学期和课程暂时无法读取。') },
  onFinish: () => { catalogBusy.value = false },
})
async function toggleFilters() {
  if (filtersOpen.value) return closeFilters()
  draft.value = { ...filters.value }
  filtersOpen.value = true
  await nextTick()
  filterField.value?.focus({ preventScroll: true })
}
function closeFilters() {
  filtersOpen.value = false
  filterButton.value?.focus({ preventScroll: true })
}
function applyFilters() {
  if (locked.value) return
  filters.value = { ...draft.value, search: draft.value.search.trim() }
  closeFilters()
  load()
}
function readDetail(page = 0) {
  if (selected.value && applied.value && !props.disabled) detailReader.run(applied.value, selected.value, page)
}
function toggleRecords(person) {
  if (selected.value === person.studentId) { closeDetail(); return }
  closeDetail(); selected.value = person.studentId; readDetail()
}
let refreshPending = false
watch(() => props.refresh, () => { refreshPending = true; refreshWhenReady() })
watch(() => props.disabled, refreshWhenReady)
function refreshWhenReady() {
  if (refreshPending && !locked.value) { refreshPending = false; load() }
}
onMounted(() => catalogReader.run())
onBeforeUnmount(() => { catalogReader.dispose(); reader.dispose(); detailReader.dispose() })
defineExpose({ focus() { heading.value?.focus({ preventScroll: true }); heading.value?.scrollIntoView({ block: 'start' }) } })
</script>

<template>
  <section class="absence-panel" :aria-labelledby="headingId" :aria-busy="catalogBusy || reportBusy">
    <header class="absence-heading">
      <div class="absence-title">
        <h2 :id="headingId" ref="heading" tabindex="-1">旷课名单</h2>
        <p v-if="term" class="absence-scope" :title="filterLabel">{{ filterLabel }}</p>
      </div>
      <div class="absence-heading-actions">
        <button v-if="term" ref="filterButton" type="button" class="absence-filter-toggle" :aria-expanded="filtersOpen"
          :aria-controls="headingId + '-filters'" :disabled="locked" @click="toggleFilters">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M7 12h10m-7 5h4"/></svg>筛选
        </button>
        <button type="button" class="absence-close" aria-label="收起旷课名单" @click="emit('close')">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
        </button>
      </div>
      <form v-if="filtersOpen" :id="headingId + '-filters'" class="absence-filters"
            aria-label="旷课筛选条件" @submit.prevent="applyFilters" @keydown.esc.stop="closeFilters">
        <label>门槛<SelectField ref="filterField" v-model="draft.mode" :disabled="locked">
          <option v-for="[value, label] in options" :key="value" :value="value">{{ label }}</option>
        </SelectField></label>
        <label>学期<SelectField v-model="draft.semester" :disabled="locked" @update:model-value="draft.courseId = ''">
          <option v-for="option in catalog.semesters" :key="option.name" :value="option.name">{{ option.name }}</option>
        </SelectField></label>
        <label>班级<SelectField v-model="draft.classId" :disabled="locked">
          <option value="">全部授权班级</option>
          <option v-for="item in catalog.classes" :key="item.id" :value="item.id">{{ item.name }}</option>
        </SelectField></label>
        <label>课程<SelectField v-model="draft.courseId" :disabled="locked">
          <option value="">全部授权课程</option>
          <option v-for="item in courses" :key="item.id" :value="item.id">{{ item.name }} · {{ item.className }}</option>
        </SelectField></label>
        <label class="absence-search">姓名或学号
          <input v-model="draft.search" type="search" maxlength="100" placeholder="输入姓名或学号" :disabled="locked">
        </label>
        <div class="absence-filter-actions">
          <button type="button" @click="closeFilters">取消</button>
          <button type="submit" class="absence-apply" :disabled="locked">应用筛选</button>
        </div>
      </form>
    </header>

    <p v-if="catalogBusy || reportBusy" class="absence-note" role="status">正在读取旷课记录…</p>
    <p v-else-if="error" class="absence-error" role="alert">{{ error }}
      <button type="button" :disabled="locked" @click="catalog ? load() : catalogReader.run()">重试</button>
    </p>
    <p v-else-if="catalog && !term" class="absence-note">此范围还没有已发布的考勤学期。</p>

    <template v-if="report">
      <div class="absence-result">
        <div role="status"><strong>{{ report.total }} 人</strong><span>{{ report.criteria.minimumHours || report.criteria.courseDenominator ? '符合筛选' : '有旷课记录' }}</span></div>
        <AttendanceStatisticsAsk :owner="owner" :scope="statsScope" :scope-label="statsLabel" :disabled="locked" />
      </div>
      <p v-if="report.unknownAbsenceRecords || report.unknownSchedules" class="absence-note">
        <span v-if="report.unknownAbsenceRecords">{{ report.unknownAbsenceRecords }} 条旷课记录的课时待核对。</span>
        <span v-if="report.unknownSchedules">{{ report.unknownSchedules }} 项学生课程的计划课时待核对。</span>
      </p>
      <p v-if="!report.total" class="absence-note">暂无符合条件的学生</p>
      <ul v-else class="absence-people">
        <li v-for="person in report.items" :key="person.studentId">
          <button class="absence-person" type="button" :disabled="disabled" :aria-expanded="selected === person.studentId"
            :aria-controls="selected === person.studentId ? headingId + '-records' : undefined" @click="toggleRecords(person)">
            <span><strong>{{ person.name }}</strong><small>{{ person.studentNumber }} · {{ person.className }}</small></span>
            <span class="absence-total"><b>{{ person.missedHours }}</b> 课时<small v-if="person.unknownAbsenceRecords">{{ person.unknownAbsenceRecords }} 条待核对</small></span>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m9 5 7 7-7 7"/></svg>
          </button>
          <ul v-if="person.courses.length" class="absence-courses" aria-label="超过门槛的课程">
            <li v-for="(course, index) in person.courses" :key="course.courseId + ':' + index">
              <span>{{ course.course }}</span><strong>{{ course.missedHours }} / {{ course.scheduledHours }} 课时</strong>
            </li>
          </ul>
          <div v-if="selected === person.studentId" :id="headingId + '-records'" class="absence-detail">
            <p v-if="detailBusy" class="absence-note" role="status">正在读取旷课明细…</p>
            <p v-else-if="detailError" class="absence-error" role="alert">{{ detailError }} <button type="button" :disabled="disabled" @click="readDetail()">重试</button></p>
            <template v-else-if="records">
              <p v-if="!records.total" class="absence-note">这个范围内暂无旷课课次。</p>
              <ul v-else aria-label="旷课课次">
                <li v-for="row in records.items" :key="row.lessonId">
                  <button type="button" :disabled="disabled" @click="emit('lesson', row)">
                    <span><strong>{{ row.course }}</strong><small>{{ teachingDate(row.startsAt) }} {{ teachingClock(row.startsAt) }} · {{ row.className }}</small></span>
                    <span>{{ row.absenceHours === null ? '课时待核对' : row.absenceHours + ' 课时' }}</span>
                  </button>
                </li>
              </ul>
              <nav v-if="records.totalPages > 1" class="absence-pages" aria-label="旷课明细分页">
                <button type="button" :disabled="disabled || records.page === 0" @click="readDetail(records.page - 1)">上一页</button>
                <span>{{ records.page + 1 }} / {{ records.totalPages }}</span>
                <button type="button" :disabled="disabled || records.page + 1 >= records.totalPages" @click="readDetail(records.page + 1)">下一页</button>
              </nav>
            </template>
          </div>
        </li>
      </ul>
      <nav v-if="report.totalPages > 1" class="absence-pages" aria-label="旷课名单分页">
        <button type="button" :disabled="disabled || report.page === 0" @click="load(report.page - 1)">上一页</button>
        <span>{{ report.page + 1 }} / {{ report.totalPages }}</span>
        <button type="button" :disabled="disabled || report.page + 1 >= report.totalPages" @click="load(report.page + 1)">下一页</button>
      </nav>
    </template>
  </section>
</template>

<style scoped>
.absence-panel{min-width:0;padding:14px 16px;margin:0 0 16px;border:1px solid var(--assistant-line,#d7e3dc);border-radius:14px;background:var(--assistant-surface,#fff);color:var(--assistant-ink,#263645)}
.absence-heading{position:relative;display:flex;justify-content:space-between;gap:8px;align-items:flex-start}
.absence-title{flex:1;min-width:0}
.absence-heading h2{margin:0;scroll-margin-top:88px;font-size:1.1rem;line-height:1.35}
.absence-scope,.absence-note{margin:4px 0 0;color:var(--assistant-muted,#50655d);font-size:.8125rem;line-height:1.5}
.absence-scope{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.absence-heading-actions{display:flex;flex:none;align-items:center;gap:4px}
.absence-panel button{cursor:pointer;font:inherit;color:inherit;min-height:44px;padding:8px 12px;border:1px solid var(--assistant-line,#d7e3dc);border-radius:10px;background:var(--assistant-surface,#fff)}
.absence-panel button:not(:disabled):hover{border-color:var(--assistant-accent,#216b58)}
.absence-panel button:disabled{opacity:.55;cursor:default}
.absence-panel :is(button,input,h2):focus-visible{outline:2px solid var(--assistant-accent,#216b58);outline-offset:2px}
.absence-panel .absence-close{display:grid;place-items:center;min-width:44px;padding:0;border-color:transparent;background:transparent}
.absence-panel .absence-filter-toggle{display:flex;align-items:center;gap:4px;padding-inline:8px;font-size:.875rem;border-color:transparent;background:var(--assistant-panel,#edf4ef)}
.absence-panel svg{width:18px;height:18px;fill:none;stroke:currentColor;stroke-width:1.7;stroke-linecap:round;stroke-linejoin:round}
.absence-filters{position:absolute;inset-block-start:calc(100% + 8px);inset-inline-end:0;z-index:12;display:grid;width:min(100%, 26rem);max-height:min(26rem,64dvh);overflow:auto;grid-template-columns:repeat(2,minmax(0,1fr));align-items:start;gap:8px;padding:12px;border:1px solid var(--assistant-line,#d7e3dc);border-radius:12px;background:var(--assistant-surface,#fff);box-shadow:0 12px 28px #253a3524}
.absence-filters label{display:grid;gap:4px;min-width:0;color:var(--assistant-muted,#50655d);font-size:.8125rem}
.absence-filters :deep(.select-field){min-width:0;width:100%;font-size:.875rem}
.absence-filters :deep(.select-trigger){min-height:44px;padding:6px 8px}
.absence-filters :deep(.select-trigger > span){min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;overflow-wrap:normal}
.absence-search,.absence-filter-actions{grid-column:1/-1}
.absence-search input{min-width:0;width:100%;min-height:44px;border:1px solid var(--assistant-line,#d7e3dc);border-radius:10px;padding:6px 9px;font:inherit;font-size:1rem;background:var(--assistant-surface,#fff);color:var(--assistant-ink,#263645)}
.absence-filter-actions{display:flex;justify-content:flex-end;gap:6px}
.absence-panel .absence-apply{background:var(--assistant-accent,#216b58);color:var(--assistant-accent-ink,#fff)}
.absence-result{display:flex;flex-wrap:wrap;gap:4px 12px;align-items:center;justify-content:space-between;margin-top:6px;padding-top:6px;border-top:1px solid var(--assistant-line,#d7e3dc)}
.absence-result>div[role=status]{display:flex;align-items:baseline;gap:6px}
.absence-result :deep(.statistics-assistant){margin:0}
.absence-result :deep(.statistics-assistant:has(.statistics-panel)){flex:1 1 100%}
.absence-result :deep(.statistics-panel){max-width:44rem}
.absence-result strong,.absence-total,.absence-courses strong{font-variant-numeric:tabular-nums}
.absence-result span,.absence-person small,.absence-detail small{font-size:.8125rem;color:var(--assistant-muted,#50655d)}
.absence-people,.absence-courses,.absence-detail ul{list-style:none;padding:0;margin:0}
.absence-people>li{border-bottom:1px solid var(--assistant-line,#d7e3dc)}
.absence-panel .absence-person{display:grid;grid-template-columns:minmax(0,1fr) auto auto;gap:10px;align-items:center;width:100%;padding:10px 0;text-align:left;border:0;border-radius:0}
.absence-person :is(strong,small),.absence-detail small{display:block;overflow-wrap:anywhere}
.absence-person[aria-expanded=true] svg{transform:rotate(90deg)}
.absence-total{text-align:right;font-size:.875rem;white-space:nowrap;color:var(--assistant-danger,#8c3744)}
.absence-total b{font-size:1.125rem}
.absence-courses{padding:0 26px 8px 0;color:var(--assistant-danger,#8c3744)}
.absence-courses li{display:flex;flex-wrap:wrap;justify-content:space-between;gap:4px 10px;padding:4px 0;font-size:.875rem;overflow-wrap:anywhere}
.absence-detail{margin:0 0 8px;padding:6px 10px;background:var(--assistant-panel,#edf4ef);border-radius:10px}
.absence-detail li+li{border-top:1px solid var(--assistant-line,#d7e3dc)}
.absence-detail li button{display:flex;justify-content:space-between;align-items:center;width:100%;gap:10px;padding:8px 0;text-align:left;overflow-wrap:anywhere;background:transparent;border:0}
.absence-detail li button>span+span{white-space:nowrap;font-size:.875rem}
.absence-pages{display:flex;align-items:center;justify-content:center;flex-wrap:wrap;gap:8px;margin-top:10px;font-size:.875rem}
.absence-error{margin:8px 0;color:var(--assistant-danger,#8c3744);overflow-wrap:anywhere}
@media(max-width:760px){.absence-panel{padding:10px 12px}}
</style>
