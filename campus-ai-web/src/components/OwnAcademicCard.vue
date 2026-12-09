<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import http from '@/api/http'
import { readStudentAcademicRecords } from '@/api/academicRecords'
import { listPrivateMaterials, readPrivateMaterialText } from '@/api/privateMaterials'
import { parseAcademicRecords, academicSummary, ACADEMIC_TEMPLATE } from '@/utils/academicRecords'
import { academicGradeTerm, academicPeriodKey, academicPeriodLabel, academicPeriodRows, findAcademicCourseGrades, usesCurrentAcademicTerm } from '@/utils/academicGradeLookup'
import { captureAuditFocusIntent } from '@/utils/teachingAdministrativeAudit'
import { campusDirectory } from '@/utils/campusDirectory'
const props = defineProps({
  scope: String,
  owner: String,
  account: Object,
  kind: String,
  intent: Object,
  active: Boolean,
  foreground: Boolean,
})
const gradePortal = campusDirectory.entries.find(item=>item.title==='教务通知与课程事务')?.url
const identityQuery = computed(() => ['IDENTITY', 'NUMBER'].includes(props.kind))
const courseQuery = computed(() => props.kind === 'COURSE_GRADES')
const gpaQuery = computed(() => props.kind === 'GPA')
const busy = ref(false),
  resultElement = ref(),
  error = ref(''),
  identity = ref(null),
  files = ref(null),
  page = ref(0),
  records = ref([]),
  source = ref(null),
  semester = ref(''),
  semesterNotice = ref(''),
  comparison = ref([]),
  showGpaDetails = ref(false),
  selected = ref(''),
  filter = ref(''),
  showFiles = ref(false)
let sequence = 0,
  focusIntent,
  controller,
  disposed = false
const storageKey = () =>
  `${import.meta.env.DEV && window.location.pathname === '/design-review.html' ? 'campthink.demo' : 'campthink'}.academic-source.v1.${props.owner}`
const current = () => props.active && !disposed && props.owner && props.scope
const termRecords = computed(() => academicPeriodRows(records.value, semester.value))
const filtered = computed(() =>
  termRecords.value.filter(row =>
    !filter.value || `${row.name} ${row.code}`.includes(filter.value.trim()),
  ),
)
const semesterChoices = computed(() => {
  const options = new Map()
  for (const row of records.value) {
    const key = academicPeriodKey(row.semester) || row.semester
    if (!options.has(key)) options.set(key, row.semester)
  }
  return [...options].map(([key, label]) => ({ key, label }))
})
const academicYears = computed(() => [...new Set(semesterChoices.value.flatMap(({key}) =>
  /^20\d{2}-20\d{2}-[12]$/.test(key) ? [key.slice(0, 9)] : []))].filter(year =>
  !semesterChoices.value.some(({key}) => key === year),
))
const gpaResults = computed(() => {
  const selections = comparison.value.length ? comparison.value : [{
    selection: semester.value,
    label: semesterNotice.value ? '所问范围' : academicPeriodLabel(semester.value) || '全部已提供学期',
    notice: semesterNotice.value,
  }]
  return selections.map(item => {
    const rows = item.notice ? [] : academicPeriodRows(records.value, item.selection)
    const eligible = rows.filter(row => row.included && row.credits > 0)
    const terms = new Set(rows.map(row => academicPeriodKey(row.semester)))
    const academicYear = /^20\d{2}-20\d{2}$/.test(item.selection)
    const partialYear = academicYear && terms.size === 1 && !terms.has(item.selection)
    return {
      ...item, ...academicSummary(rows), subjectCount: eligible.length,
      coverage: partialYear ? `文件只含第${terms.has(`${item.selection}-1`) ? '一' : '二'}学期` : '',
      missingCourses: eligible.filter(row => row.points === null),
    }
  })
})
const courseResults = computed(() => semesterNotice.value
  ? { rows: [], abbreviated: false }
  : findAcademicCourseGrades(termRecords.value, filter.value.trim()))
async function run(task) {
  if (busy.value || !current()) return
  controller?.abort()
  controller = new AbortController()
  const epoch = ++sequence,
    owner = props.scope,
    op = {
      signal: controller.signal,
      valid: () =>
        current() && props.scope === owner && sequence === epoch && !controller.signal.aborted,
    }
  busy.value = true
  error.value = ''
  try {
    await task(op)
  } catch (e) {
    if (op.valid())
      error.value = e.response?.data?.message || e.message || '读取未完成；没有改用模型猜测。'
  } finally {
    if (op.valid()) busy.value = false
  }
}
async function list() {
  showFiles.value = true
  await run(async (op) => {
    const result = await listPrivateMaterials(page.value, op.signal)
    if (op.valid()) files.value = result
  })
}
async function requestedSemesters(rows, op) {
  const requests = props.intent?.terms || [props.intent?.term || 'ALL']
  let currentTerm = ''
  if (requests.some(usesCurrentAcademicTerm)) {
    try {
      const { data } = await http.get('/api/teaching/register/options', { params: { view: 'STUDENT' }, signal: op.signal })
      currentTerm = data?.currentSemester
    } catch {
      if (op.signal.aborted) return []
    }
  }
  const outcomes = requests.map(request => {
    if (request === 'ALL') return { selection: '', label: '全部已提供学期', notice: '' }
    const key = academicGradeTerm(request, currentTerm)
    const label = academicPeriodLabel(key) || {
      CURRENT: '本学期', PREVIOUS: '上学期', NEXT: '下学期',
      CURRENT_YEAR: '本学年', PREVIOUS_YEAR: '上学年', NEXT_YEAR: '下学年',
    }[request] || '所问范围'
    const notice = !key ? '暂时无法确认所问学期，请选择文件中的学期。'
      : academicPeriodRows(rows, key).length ? '' : '这份文件没有所问学期的记录，可以选择其他学期。'
    return { selection: notice ? '' : key, label, notice }
  })
  return [...new Map(outcomes.map(period => [period.label, period])).values()]
}
async function readFile(id, op) {
  focusIntent?.dispose()
  const focus = (focusIntent = captureAuditFocusIntent(document))
  if (!/^[a-f0-9-]{36}$/.test(id)) throw new Error('已选资料编号无效，请重新选择本人原件。')
  const result = await readPrivateMaterialText(id, op.signal),
    parsed = parseAcademicRecords(result.text)
  if (!op.valid()) return
  const periods = await requestedSemesters(parsed, op)
  if (!op.valid()) return
  records.value = parsed
  source.value = id
  showFiles.value = false
  semester.value = periods[0].selection
  semesterNotice.value = periods[0].notice
  comparison.value = periods.length > 1 ? periods : []
  showGpaDetails.value = false
  filter.value = courseQuery.value ? props.intent?.course || '' : ''
  try {
    localStorage.setItem(storageKey(), id)
  } catch {
    /* Query still works; source selection will not survive reload. */
  }
  await nextTick()
  if (op.valid() && props.foreground && focus.current()) {
    resultElement.value?.focus({ preventScroll: true })
    resultElement.value?.scrollIntoView({ block: 'start', behavior: 'auto' })
  }
  focus.dispose()
}
async function readSyncedGrades(op) {
  try {
    const { data } = await readStudentAcademicRecords(op.signal)
    if (!op.valid()) return false
    const semesters = data?.grades?.semesters
    if (!Array.isArray(semesters) || !semesters.length) return false
    const parsed = []
    for (const sem of semesters) {
      const semName = sem.semesterName || '已同步学期'
      for (const course of sem.courses || []) {
        const credits = Number(course.credits)
        const gp = course.gp !== null && course.gp !== '' && course.gp !== undefined ? Number(course.gp) : null
        parsed.push({
          semester: semName,
          code: course.id || course.courseName,
          name: course.courseName,
          credits: Number.isFinite(credits) ? credits : 0,
          grade: course.scoreText || '—',
          points: gp !== null && Number.isFinite(gp) ? gp : null,
          included: true,
        })
      }
    }
    if (!parsed.length) return false
    const periods = await requestedSemesters(parsed, op)
    if (!op.valid()) return false
    records.value = parsed
    source.value = 'academic-sync'
    showFiles.value = false
    semester.value = periods[0].selection
    semesterNotice.value = periods[0].notice
    comparison.value = periods.length > 1 ? periods : []
    showGpaDetails.value = false
    filter.value = courseQuery.value ? props.intent?.course || '' : ''
    return true
  } catch {
    return false
  }
}
async function choose() {
  await run((op) => readFile(selected.value, op))
}
function template() {
  const url = URL.createObjectURL(
      new Blob(['\uFEFF' + ACADEMIC_TEMPLATE], { type: 'text/csv;charset=utf-8' }),
    ),
    a = document.createElement('a')
  a.href = url
  a.download = '本人成绩导入模板.csv'
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
function nextPage(value) {
  page.value = value
  void list()
}
watch(
  () => props.scope,
  () => {
    sequence++
    controller?.abort()
    busy.value = false
    identity.value = files.value = source.value = null
    records.value = []
    selected.value = filter.value = semester.value = ''
    semesterNotice.value = ''
    comparison.value = []
    showGpaDetails.value = false
    error.value = ''
  },
  { flush: 'sync' },
)
onMounted(async () => {
  if (['DENIED', 'READ_ONLY'].includes(props.kind) || props.intent?.component) return
  if (identityQuery.value)
    await run(async (op) => {
      const response = await http.get('/api/account/student-identity', { signal: op.signal })
      if (op.valid()) identity.value = response.data
    })
  else {
    let loaded = false
    await run(async (op) => {
      loaded = await readSyncedGrades(op)
    })
    if (loaded || disposed) return
    let id
    try {
      id = localStorage.getItem(storageKey())
    } catch {
      /* source must be selected again */
    }
    if (id) await run((op) => readFile(id, op))
    else await list()
  }
})
onBeforeUnmount(() => {
  focusIntent?.dispose()
  disposed = true
  sequence++
  controller?.abort()
})
</script>
<template>
  <section class="own-academic" aria-label="本人的学业资料" :aria-busy="busy">
    <p v-if="kind === 'DENIED'">
      此工具只查询本人的绑定学号和本人选定的成绩资料，不能按姓名查询其他同学。
    </p>
    <p v-else-if="kind === 'READ_ONLY'">
      学业工具只查询和试算，不修改教务成绩。本人文件有误时，可上传并私有保存新原件，再选择新的成绩来源；官方成绩更正须走学校流程。
    </p>
    <template v-else-if="intent?.component">
      <p>成绩文件只有一列课程成绩。卷面分、平时分和补考分请在教务管理平台核对。</p>
      <a v-if="owner?.startsWith('1:')&&gradePortal" class="grade-portal" :href="gradePortal" target="_blank" rel="noopener noreferrer">打开学校教务处</a>
    </template>
    <template v-else
      ><p v-if="busy" role="status">正在读取本人资料，不调用模型…</p>
      <p v-if="error" class="failure" role="alert">{{ error }}</p>
      <template v-if="identityQuery">
        <p v-if="kind === 'IDENTITY' && account">
          Campthink 账号：<strong>{{ account.nickname || account.username }}</strong>
          <template v-if="account.nickname && account.nickname !== account.username"><br />登录用户名：{{ account.username }}</template>
        </p>
        <p v-if="identity?.bound">
          <template v-if="kind === 'IDENTITY' && identity.name">已关联姓名：<strong>{{ identity.name }}</strong><br /></template>
          <template v-if="kind === 'NUMBER'">本人绑定学号：<strong>{{ identity.studentNumber }}</strong><br /></template>
          行政班：{{ identity.className }}
          <template v-if="identity.college"><br />学院：{{ identity.college }}</template>
        </p>
        <p v-else-if="identity">{{ identity.message }}</p></template
      >
      <template v-else>
        <p v-if="!courseQuery && !source">选择本人的成绩文件，就能查询和试算绩点。</p>
        <p v-if="courseQuery && !source && !busy && !error">选一份你保存的成绩文件，查{{ intent?.course ? `「${intent.course}」` : '这门课' }}。</p>
        <template v-if="source && courseQuery">
          <div ref="resultElement" class="academic-result" tabindex="-1">
            <p v-if="semesterNotice" role="status">{{ semesterNotice }}</p>
            <p v-else-if="!filter.trim()" role="status">输入课程名或代码。</p>
            <p v-else-if="!courseResults.rows.length" role="status">所选成绩文件里没有找到「{{ filter }}」。</p>
            <template v-else>
              <p class="course-result-context" role="status">{{ courseResults.abbreviated ? '按简称匹配 · ' : '' }}本人所选文件 · {{ courseResults.rows.length }} 条</p>
              <ul class="course-grade-results" aria-label="匹配的课程成绩">
                <li v-for="row in courseResults.rows" :key="row.semester + row.code">
                  <div class="course-grade-name"><strong>{{ row.name }}</strong><small>{{ row.semester }} · {{ row.code }}</small></div>
                  <dl><dt>成绩</dt><dd>{{ row.grade }}</dd></dl>
                </li>
              </ul>
            </template>
          </div>
          <div class="filters course-grade-filters">
            <label>学期<SelectField v-model="semester" aria-label="学期" @change="semesterNotice=''">
              <option v-if="semesterNotice" value="" disabled>请选择学期</option>
              <option v-else value="">全部已提供学期</option>
              <option v-for="term in semesterChoices" :key="term.key" :value="term.key">{{ term.label }}</option>
              <optgroup v-if="academicYears.length" label="按学年"><option v-for="year in academicYears" :key="year" :value="year">{{ academicPeriodLabel(year) }}</option></optgroup>
            </SelectField></label>
            <label>课程<input v-model="filter" type="search" maxlength="100" placeholder="课程名或代码" /></label>
          </div>
        </template>
        <template v-else-if="source">
          <div ref="resultElement" class="academic-result" tabindex="-1">
            <template v-if="gpaQuery">
              <ul class="gpa-results" aria-label="绩点试算结果" :class="{ 'gpa-compare': comparison.length > 1 }">
                <li v-for="result in gpaResults" :key="result.label" :aria-label="result.label" :data-available="result.gpa !== null">
                  <span class="gpa-period">{{ result.label }}</span>
                  <template v-if="result.gpa !== null">
                    <p class="gpa-value"><strong>{{ result.gpa }}</strong><span>试算绩点</span></p>
                  </template>
                  <p v-else class="gpa-issue" role="status">
                    {{ result.notice || (result.missing ? `还缺 ${result.missing} 门课的绩点。`
                      : result.records ? '这个范围没有计入绩点的学分。' : '这个范围没有成绩记录。') }}
                  </p>
                  <span v-if="result.subjectCount" class="gpa-inputs">{{ result.subjectCount }} 门计入 · {{ result.credits }} 学分</span>
                  <span v-if="result.coverage" class="gpa-inputs gpa-coverage">{{ result.coverage }}</span>
                  <details v-if="result.missingCourses.length">
                    <summary>查看缺绩点的课程</summary>
                    <ul><li v-for="row in result.missingCourses" :key="row.semester + ':' + row.code">{{ row.name }}</li></ul>
                  </details>
                </li>
              </ul>
              <p v-if="gpaResults.some(result => result.subjectCount)" class="gpa-basis">按所选文件的计入标记和学分加权。</p>
            </template>
            <p v-else-if="semesterNotice" role="status">{{ semesterNotice }}</p>
            <p v-else>{{ academicPeriodLabel(semester) || '全部已提供学期' }} · {{ filtered.length }} 门课程</p>
          </div>
          <div v-if="!comparison.length" class="filters" :class="{ 'gpa-filter': gpaQuery }">
            <label
              >学期<SelectField v-model="semester" aria-label="学期" @change="semesterNotice=''">
                <option v-if="semesterNotice" value="" disabled>请选择学期</option>
                <option v-else value="">全部已提供学期</option>
                <option v-for="term in semesterChoices" :key="term.key" :value="term.key">{{ term.label }}</option>
                <optgroup v-if="academicYears.length" label="按学年"><option v-for="year in academicYears" :key="year" :value="year">{{ academicPeriodLabel(year) }}</option></optgroup>
              </SelectField></label
            ><label v-if="!gpaQuery">查找课程<input v-model="filter" type="search" maxlength="100" /></label>
          </div>
          <button v-if="gpaQuery && !comparison.length && !semesterNotice && filtered.length" type="button" :aria-expanded="showGpaDetails" @click="showGpaDetails=!showGpaDetails">{{ showGpaDetails ? '收起成绩明细' : '查看成绩明细' }}</button>
          <template v-if="!semesterNotice && (!gpaQuery || showGpaDetails)">
          <div class="grade-scroll">
            <table>
              <caption>
                本人选定文件的原始成绩
              </caption>
              <thead>
                <tr>
                  <th>课程</th>
                  <th>成绩</th>
                  <th>学分</th>
                  <th>绩点</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in filtered" :key="row.semester + row.code">
                  <th scope="row">
                    {{ row.name }}<small>{{ row.semester }} · {{ row.code }}</small>
                  </th>
                  <td>{{ row.grade }}</td>
                  <td>{{ row.credits }}</td>
                  <td>{{ row.points ?? '未提供' }}{{ !row.included ? '（不计入）' : '' }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <ul class="grade-records" aria-label="本人选定文件的原始成绩">
            <li v-for="row in filtered" :key="row.semester + row.code">
              <strong>{{ row.name }}</strong>
              <small>{{ row.semester }} · {{ row.code }}</small>
              <dl>
                <div>
                  <dt>成绩</dt>
                  <dd>{{ row.grade }}</dd>
                </div>
                <div>
                  <dt>学分</dt>
                  <dd>{{ row.credits }}</dd>
                </div>
                <div>
                  <dt>绩点</dt>
                  <dd>{{ row.points ?? '未提供' }}</dd>
                </div>
              </dl>
              <p v-if="!row.included" class="grade-exclusion">此项不计入GPA</p>
            </li>
          </ul>
          </template>
        </template>
        <div class="grade-source-actions">
          <button v-if="!showFiles || source || error" type="button" :disabled="busy || !active" @click="list">
            {{ source ? '更换成绩文件' : error && showFiles ? '重试读取文件' : '选择成绩文件' }}
          </button>
          <a v-if="owner?.startsWith('1:')&&gradePortal" class="grade-portal" :href="gradePortal" target="_blank" rel="noopener noreferrer">查官方成绩</a>
        </div>
        <div v-if="showFiles">
          <p>
            把核对过的本人成绩填进模板，在「上传资料」中选择「保留原件」，再回到这里选文件。
          </p>
          <button type="button" @click="template">下载本人成绩CSV模板</button
          ><label
            >选择准确文件<SelectField v-model="selected" :disabled="busy" aria-label="选择准确文件">
              <option value="">选择本人已保存的文件</option>
              <option v-for="item in files?.items || []" :key="item.id" :value="item.id">
                {{ item.name }}
              </option>
            </SelectField></label
          ><button type="button" :disabled="busy || !selected" @click="choose">
            使用这份文件
          </button>
          <nav v-if="files?.total > 25">
            <button type="button" :disabled="busy || page === 0" @click="nextPage(page - 1)">
              上一页</button
            ><span>{{ page + 1 }} / {{ Math.ceil(files.total / 25) }}</span
            ><button
              type="button"
              :disabled="busy || (page + 1) * 25 >= files.total"
              @click="nextPage(page + 1)"
            >
              下一页
            </button>
          </nav>
        </div>
      </template>
    </template>
  </section>
</template>
<style scoped>
.own-academic {
  max-width: 70ch;
  color: var(--assistant-ink, #29323c);
  font-size: 16px;
  line-height: 1.75;
}
.own-academic p {
  margin: 14px 0;
}
.own-academic :is(button, input, select) {
  font: inherit;
  box-sizing: border-box;
  max-width: 100%;
  min-width: 0;
  min-height: 46px;
  border: 1px solid var(--assistant-line, #e2e7ec);
  border-radius: 12px;
  padding: 10px 12px;
  color: inherit;
  background: var(--assistant-surface, #fff);
}
.own-academic button {
  cursor: pointer;
  margin: 8px 0;
}
.own-academic button:hover {
  background: var(--assistant-soft, #eaf2ff);
}
.own-academic label {
  display: grid;
  gap: 8px;
  margin: 14px 0;
}
.filters {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.academic-result {
  scroll-margin-top: 92px;
}
.own-academic .course-result-context {
  margin: 0 0 8px;
  color: var(--assistant-muted, #5d6876);
  font-size: 13px;
}
.course-grade-filters label { margin: 8px 0; gap: 4px; }
.gpa-results {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.gpa-results.gpa-compare { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.gpa-results > li {
  min-width: 0;
  padding: 14px 16px;
  border: 1px solid var(--assistant-line, #e2e7ec);
  border-radius: 14px;
  background: var(--assistant-surface, #fff);
  overflow-wrap: anywhere;
}
.gpa-results > li[data-available='true'] { background: var(--assistant-soft, #eaf2ff); }
.gpa-period, .gpa-inputs, .own-academic .gpa-basis { color: var(--assistant-muted, #5d6876); font-size: 13px; }
.gpa-coverage { display: block; }
.own-academic .gpa-value { display: flex; align-items: baseline; flex-wrap: wrap; gap: 8px; margin: 6px 0; }
.gpa-value strong { color: var(--assistant-accent, #0b62db); font-size: clamp(1.875rem, 6vw, 2.5rem); font-weight: 650; font-variant-numeric: tabular-nums; line-height: 1.2; }
.gpa-value span { font-size: 14px; }
.own-academic .gpa-issue { margin: 6px 0; font-weight: 550; }
.own-academic .gpa-basis { margin: 8px 0; }
.gpa-results details { margin-top: 6px; font-size: 13px; }
.gpa-results summary { display: list-item; min-height: 44px; padding-block: 10px; cursor: pointer; }
.gpa-results details ul { margin: 0; padding-left: 20px; }
.gpa-filter { grid-template-columns: minmax(0, 1fr); max-width: 26rem; }
.course-grade-results {
  display: grid;
  gap: 8px;
  padding: 0;
  margin: 0;
  list-style: none;
}
.course-grade-results li {
  display: grid;
  grid-template-columns: minmax(0, 3fr) minmax(3ch, 1fr);
  gap: 8px 16px;
  align-items: center;
  padding: 12px 16px;
  border: 1px solid var(--assistant-line, #e2e7ec);
  border-radius: 14px;
  background: var(--assistant-surface, #fff);
  overflow-wrap: anywhere;
}
.course-grade-name small {
  display: block;
  color: var(--assistant-muted, #5d6876);
  font-size: 13px;
}
.course-grade-results dl { margin: 0; text-align: right; }
.course-grade-results dt { font-size: 13px; }
.course-grade-results dd {
  margin: 0;
  font-size: clamp(1.125rem, 4vw, 1.625rem);
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  line-height: 1.25;
}
.grade-source-actions { display: flex; flex-wrap: wrap; gap: 8px 16px; align-items: center; }
.grade-portal { display: inline-flex; min-height: 44px; align-items: center; color: var(--assistant-accent, #0b62db); }
.grade-records {
  display: none;
}
.grade-scroll {
  overflow: auto;
  max-height: 400px;
}
.grade-scroll table {
  border-collapse: collapse;
  width: 100%;
  text-align: left;
  font-variant-numeric: tabular-nums;
}
.grade-scroll :is(th, td) {
  padding: 10px 8px;
  border-bottom: 1px solid var(--assistant-line, #e2e7ec);
  font-weight: 400;
}
.grade-scroll thead th {
  font-weight: 600;
}
.grade-scroll small {
  display: block;
  font-size: 13px;
  color: var(--assistant-muted, #5d6876);
}
.failure {
  color: var(--assistant-danger, #bf303d);
}
.own-academic :disabled {
  opacity: 0.6;
}
.own-academic :focus-visible {
  outline: 2px solid var(--assistant-accent, #0b62db);
  outline-offset: 3px;
}
@media (max-width: 600px) {
  .gpa-results.gpa-compare { grid-template-columns: minmax(0, 1fr); }
  .filters {
    grid-template-columns: 1fr;
    gap: 0;
  }
  .grade-scroll {
    display: none;
  }
  .grade-records {
    display: block;
    list-style: none;
    margin: 0;
    padding: 0;
  }
  .grade-records li {
    padding: 16px 0;
    border-bottom: 1px solid var(--assistant-line, #e2e7ec);
  }
  .grade-records :is(strong, small) {
    display: block;
    overflow-wrap: anywhere;
  }
  .grade-records small {
    font-size: 13px;
    color: var(--assistant-muted, #5d6876);
  }
  .grade-records dl {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 12px;
    margin: 12px 0 0;
    font-variant-numeric: tabular-nums;
  }
  .grade-records dt {
    color: var(--assistant-muted, #5d6876);
  }
  .grade-records dd {
    margin: 0;
    overflow-wrap: anywhere;
  }
  .grade-records .grade-exclusion {
    margin: 8px 0 0;
    color: var(--assistant-muted, #5d6876);
  }
}
@media (max-width: 360px) {
  .gpa-filter :deep(.select-trigger) { gap: 8px; padding-inline: 10px; font-size: 14px; }
}
</style>
