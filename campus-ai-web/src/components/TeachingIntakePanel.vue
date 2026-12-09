<script setup>
import {sourceText} from '@/utils/attendanceAnalytics'
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import http, { userSessionGeneration } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
const auth = useAuthStore()
const owner = computed(() => `${auth.user?.id || ''}:${auth.user?.schoolId || ''}:${auth.user?.role || ''}:${userSessionGeneration.value}`)
const admin = computed(() => auth.user?.role === 'ADMIN')
const state = reactive({ enabled: false, busy: false, error: '', notice: '', published: 0, sourceVerified: 0 })
const candidates = ref([]), members = ref([]), chosen = ref(''), selected = ref([])
const courseFilter = ref('ORDINARY')
const visibleCandidates = computed(() => candidates.value.filter(item => courseFilter.value==='ALL' || (courseFilter.value==='SPORT' ? item.course.includes('体育') : !item.course.includes('体育'))))
const ordinaryCount = computed(() => candidates.value.filter(item => !item.course.includes('体育')).length)
const sportCount = computed(() => candidates.value.filter(item => item.course.includes('体育')).length)
const linkedTeachers = computed(() => new Set(candidates.value.map(item => item.teacher_user_id).filter(Boolean)).size)
const selectedCandidate = computed(() => candidates.value.find(item => item.id === chosen.value))
const form = reactive({ teacherId: '', employeeNumber: '', evidenceRef: '', firstMonday: '2026-09-07', startTime: '', endTime: '', semester: '2026–2027 第一学期', enrollmentConfirmed: false, practiceWeekConfirmed: false, continuousPractice: false, jointClassConfirmed: false })
let controller, version = 0
function clear() { candidates.value = []; members.value = []; chosen.value = ''; selected.value = []; state.enabled = false; state.notice = ''; state.error = ''; for (const key of Object.keys(form)) form[key] = typeof form[key] === 'boolean' ? false : ''; form.firstMonday = '2026-09-07'; form.semester = '2026–2027 第一学期' }
async function perform(action) {
  controller?.abort(); controller = new AbortController(); const current = ++version; state.busy = true; state.error = ''
  try { await action(controller.signal, () => current === version) }
  catch { if (current === version) state.error = '操作未确认完成，请重新读取核对；不要重复发布。' }
  finally { if (current === version) state.busy = false }
}
async function load() {
  await perform(async (signal, fresh) => {
    const { data } = await http.get('/api/teaching/intake-status', { signal })
    if (!fresh()) return
    Object.assign(state, data)
    if (admin.value && data.enabled) { const result = await http.get('/api/admin/teaching/intake/candidates', { signal }); if (fresh()) candidates.value = result.data }
  })
}
const bellStarts = ['08:30','09:20','10:20','11:10','14:00','14:50','15:50','16:40','18:20','19:10','20:00','20:50']
const bellEnds = ['09:15','10:05','11:05','11:55','14:45','15:35','16:35','17:25','19:05','19:55','20:45','21:35']
async function choose() {
  const candidate = candidates.value.find(c => c.id === chosen.value)
  form.startTime = bellStarts[candidate?.first_period - 1] || ''; form.endTime = bellEnds[candidate?.last_period - 1] || ''
  form.teacherId = ''; form.employeeNumber = ''; form.evidenceRef = ''
  form.jointClassConfirmed = false; form.practiceWeekConfirmed = false; form.continuousPractice = false
  members.value = []; selected.value = []; form.enrollmentConfirmed = false
  if (!chosen.value) return
  await perform(async (signal, fresh) => { const result = await http.get(`/api/admin/teaching/intake/${chosen.value}/members`, { signal }); if (fresh()) members.value = result.data })
}
async function importFile(event) {
  const file = event.target.files?.[0]; event.target.value = ''
  if (!file) return
  if (file.size > 100000) { state.error = '每批资料限100KB，请使用本地最小化导出文件。'; return }
  await perform(async (signal, fresh) => {
    const payload = JSON.parse(await file.text()); if (!fresh()) return
    const { data } = await http.post('/api/admin/teaching/intake', payload, { signal }); if (!fresh()) return
    Object.assign(state, data); state.notice = '导入已完成。候选尚未获得任课权限。'
  })
  if (!state.error) await load()
}
async function publish() {
  if (form.continuousPractice) form.endTime = '21:25'
  await perform(async (signal, fresh) => {
    await http.post(`/api/admin/teaching/intake/${chosen.value}/publish`, { ...form, teacherId: Number(form.teacherId), studentIds: [...selected.value] }, { signal })
    if (fresh()) { state.notice = '已发布为正式课次。教师可在自己的课次中点名。'; chosen.value = ''; members.value = []; selected.value = [] }
  })
  if (!state.error) await load()
}
watch(courseFilter, () => { chosen.value=''; members.value=[]; selected.value=[]; form.teacherId=''; form.employeeNumber=''; form.evidenceRef=''; form.enrollmentConfirmed=false })
watch(owner, () => { version++; controller?.abort(); clear(); if (admin.value) load() }, { immediate: true, flush: 'sync' })
onBeforeUnmount(() => { version++; controller?.abort(); clear() })
</script>
<template>
  <section class="intake-panel" aria-label="中德资料核验" :aria-busy="state.busy">
    <p v-if="state.error" role="alert">{{ state.error }} <button :disabled="state.busy" @click="load">重新读取</button></p>
    <p v-if="state.busy && !state.enabled" role="status">正在读取候选课次…</p>
    <p v-else-if="!state.enabled && !state.error">原表核验未启用。</p>
    <template v-if="state.enabled && admin">
        <dl class="intake-counts">
          <div><dt>非体育原表已核对</dt><dd>{{ state.sourceVerified }}</dd></div>
          <div><dt>已发布</dt><dd>{{ state.published }}</dd></div>
          <div><dt>任课账号</dt><dd>{{ linkedTeachers }}</dd></div>
        </dl>
        <details class="intake-help"><summary>核验说明与导入</summary><p>首周为2026-09-07，作息已核验。学生导入教务课表即可看到本人已选的体育课。点名名单以教务教学班为准，核对名单和任课教师后发布。</p><label>导入最小化资料<input type="file" accept="application/json,.json" :disabled="state.busy" @change="importFile" /></label></details>
        <template v-if="candidates.length">
          <label>课程范围<SelectField v-model="courseFilter" :disabled="state.busy"><option value="ORDINARY">非体育课程 · {{ ordinaryCount }}</option><option value="SPORT">体育候选 · {{ sportCount }}</option><option value="ALL">全部安排</option></SelectField></label>
          <label>候选课次<SelectField v-model="chosen" :disabled="state.busy" @change="choose"><option value="">选择待核验课次</option><option v-for="item in visibleCandidates" :key="item.id" :value="item.id">{{ item.class_name }} · {{ item.course }} · {{ item.teaching_code }} · {{ item.teacher_label }}（{{ item.published_course_id ? (item.teacher_user_id ? '已发布' : '课次已发布·账号待绑定') : (item.source_checked_at ? '原表已核对' : '待核验') }}）</option></SelectField></label>
        </template>
        <p v-else-if="!state.busy && !state.error" class="intake-brief" role="status">暂无候选课次。</p>
        <section v-if="selectedCandidate" class="source-details" aria-label="课表原始关联">
          <strong>{{ selectedCandidate.teacher_label }} · {{ selectedCandidate.course }}</strong>
          <p>{{ selectedCandidate.class_name }} · {{ selectedCandidate.room }}</p>
          <p>周{{ selectedCandidate.weekday }} · {{ selectedCandidate.first_period }}–{{ selectedCandidate.last_period }}节 · 第{{ selectedCandidate.weeks }}周</p>
          <p v-if="selectedCandidate.source_checked_at" class="source-verified">原表已核对</p>
          <p>教师账号：{{ selectedCandidate.teacher_username || '待核验绑定' }}</p>
          <details v-if="selectedCandidate.evidence_ref"><summary>关联依据</summary>{{ selectedCandidate.evidence_ref }}</details>
        </section>
        <form v-if="chosen" @submit.prevent="publish">
          <div class="intake-fields">
            <label>已审核教师账号编号<input v-model="form.teacherId" type="number" min="1" required :disabled="state.busy" /></label>
            <label>工号（可选）<input v-model="form.employeeNumber" maxlength="50" :disabled="state.busy" /></label>
            <p class="intake-brief">无工号可用其他可信实名证据。</p><label>实名与任课核验记录<input v-model="form.evidenceRef" maxlength="200" required :disabled="state.busy" /></label>
            <label>学期<input v-model="form.semester" maxlength="100" required :disabled="state.busy" /></label>
            <label>第1周周一<DateField v-model="form.firstMonday"  required :disabled="state.busy"  /></label>
            <label>开始钟点<TimeField v-model="form.startTime"  required :disabled="state.busy"  /></label>
            <label>结束钟点<TimeField v-model="form.endTime"  required :disabled="state.busy"  /></label>
          </div>
          <fieldset :disabled="state.busy"><legend>按教务名单核对学生</legend><label v-for="member in members" :key="member.id" class="intake-member"><input v-model="selected" type="checkbox" :value="member.id" :disabled="member.status !== 'active'" />{{ member.class_name }} · {{ member.name }} · {{ sourceText(member.student_number,'学号待核对') }} · {{ member.bound_username ? `已绑定：${member.bound_username}` : '账号待绑定' }} <span v-if="member.status !== 'active'">已转出</span></label></fieldset>
          <details class="intake-help">
            <summary>合班与实践专周</summary>
            <p class="intake-brief">合班须同课程代码、同教师标签、同时间地点。</p>
            <label class="intake-member"><input v-model="form.jointClassConfirmed" type="checkbox" :disabled="state.busy">已核验合班范围</label>
            <p class="intake-brief">第 11–12 节限实践专周。第 9–12 节连续上课时 21:25 下课。</p>
            <label class="intake-member"><input v-model="form.practiceWeekConfirmed" type="checkbox" :disabled="state.busy">已核验为实践专周课程</label>
            <label class="intake-member"><input v-model="form.continuousPractice" type="checkbox" :disabled="state.busy">第 9–12 节连排不休小课间</label>
          </details>
          <label class="intake-member"><input v-model="form.enrollmentConfirmed" type="checkbox" required :disabled="state.busy" />已核验任课身份、时间和教务名单</label>
          <button :disabled="state.busy || !selected.length || !form.enrollmentConfirmed">确认发布正式课次</button>
        </form>
      <p v-if="state.notice" role="status">{{ state.notice }}</p>
    </template>
  </section>
</template>
<style scoped>
.intake-panel{font-size:14px;line-height:1.7;margin:18px 0;color:var(--night-ink,#29323c)}
.intake-panel summary{min-height:44px;align-content:center;cursor:pointer}
.intake-panel details{padding:16px 20px;background:var(--night-panel,#e9e2d7);border:1px solid var(--night-line,#bdb8ae);border-radius:14px}
.intake-panel label:not(.intake-member){display:grid;gap:7px;margin:12px 0}
.intake-panel :is(input:not([type=checkbox]),select,button){min-height:44px;max-width:100%;min-width:0;padding:9px 12px;background:var(--night-field,#f1ebe1);border:1px solid var(--night-line,#aaa69e);border-radius:9px;color:inherit;font:inherit}
.intake-panel :is(input:not([type=checkbox]),select){font-size:16px}
.intake-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:0 20px}
.intake-member{display:flex;align-items:center;gap:10px;min-height:44px;overflow-wrap:anywhere}
.intake-panel fieldset{max-height:300px;overflow:auto;border:1px solid var(--night-line,#bdb8ae)}
.intake-panel :focus-visible{outline:3px solid var(--night-accent,#94663e);outline-offset:3px}
.source-details{padding:14px 16px;border-left:2px solid #bf976f;background:var(--night-field,#eee7dc);border-radius:8px}
.source-details p{margin:5px 0}
.intake-counts{display:flex;flex-wrap:wrap;gap:4px 14px;margin:0 0 8px;font-size:13px}
.intake-counts>div{display:flex;align-items:baseline;gap:5px}
.intake-counts dt{color:var(--night-muted,#505b63)}
.intake-counts dd{margin:0;font-weight:600;font-variant-numeric:tabular-nums}
.intake-brief{font-size:12px;color:var(--night-muted,#505b63)}
.intake-help{border:0!important;padding:4px 0!important;background:transparent!important}
.source-verified{color:var(--night-accent,#785431);font-size:12px}
.intake-panel [role=alert]{color:var(--night-error,#9f3541)}
@media(max-width:600px){.intake-fields{grid-template-columns:1fr}
.intake-panel details{padding:12px}
.intake-member{align-items:flex-start}}
</style>
