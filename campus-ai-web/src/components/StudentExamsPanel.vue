<script setup>
import { computed, ref, watch } from 'vue'
import { chinaDate } from '@/utils/timetable'
import {
  computeGradeDistribution,
  computeGradeSummary,
  formatAcademicSyncTime,
  gradeScoreTone,
  partitionExams,
  resolveGradeScopes,
} from '@/utils/studentAcademic'

const props = defineProps({
  exams: { type: Object, default: null },
  grades: { type: Object, default: null },
  extras: { type: Object, default: null },
  loading: Boolean,
  error: { type: String, default: '' },
})
const emit = defineEmits(['sync', 'retry', 'open-grades'])
const otherExamGrades = computed(() => props.extras?.otherExamGrades || [])
const otherExamSignups = computed(() => props.extras?.otherExamSignups || [])
const unscheduledCourses = computed(() => props.extras?.unscheduledCourses || [])

const today = computed(() => chinaDate())
const partitioned = computed(() => partitionExams(props.exams?.items || [], today.value))
const nextExam = computed(() => partitioned.value.upcoming[0] || null)
const moreUpcoming = computed(() => partitioned.value.upcoming.slice(1))
const finishedExams = computed(() => partitioned.value.finished)
const hasSynced = computed(() => Boolean(props.exams?.syncedAt))
const syncLabel = computed(() => formatAcademicSyncTime(props.exams?.syncedAt))

const gradeScopes = computed(() =>
  resolveGradeScopes(props.grades, {
    currentSemesterName: props.exams?.semesterName || '',
    todayStr: today.value,
  }),
)
const selectedGradeScope = ref('')
watch(
  gradeScopes,
  (scopes) => {
    const validIds = scopes.companionOptions.map((item) => item.id)
    if (!selectedGradeScope.value || !validIds.includes(selectedGradeScope.value)) {
      selectedGradeScope.value = scopes.defaultScopeId
    }
  },
  { immediate: true },
)
const activeScopeOption = computed(
  () =>
    gradeScopes.value.companionOptions.find((item) => item.id === selectedGradeScope.value) ||
    gradeScopes.value.companionOptions[0] ||
    null,
)
const gradeOverview = computed(() => computeGradeSummary(props.grades, selectedGradeScope.value || 'ALL'))
const gradeDist = computed(() => computeGradeDistribution(gradeOverview.value.courses, gradeOverview.value.gp))
const ringCircumference = 2 * Math.PI * 29
const isFullRing = computed(() => gradeDist.value.totalCourses > 0 && gradeDist.value.passRate >= 100)
const ringOffset = computed(() => {
  if (gradeDist.value.totalCourses === 0) return ringCircumference
  if (isFullRing.value) return 0
  const ratio = Number.isFinite(gradeDist.value.passRate) ? gradeDist.value.passRate / 100 : 0
  return ringCircumference * (1 - Math.max(0, Math.min(1, ratio)))
})
const ringTone = computed(() => {
  if (gradeDist.value.totalCourses === 0) return 'idle'
  if (gradeDist.value.failedCourses > 0) return 'warn'
  if (gradeDist.value.passRate >= 100) return 'high'
  return 'normal'
})
const gpaHeadingLabel = computed(() => {
  const kind = activeScopeOption.value?.kind
  if (kind === 'current') return '本学期绩点 (GPA)'
  if (kind === 'previous') return '上学期绩点 (GPA)'
  return '总平均绩点 (GPA)'
})
const gpaSubLabel = computed(() => {
  const opt = activeScopeOption.value
  if (gradeOverview.value.unpublished) {
    return `${opt?.fullName || '本学期'} · 暂未出成绩`
  }
  const passText =
    gradeDist.value.failedCourses === 0
      ? '全部通过'
      : `${gradeDist.value.failedCourses} 门待重修`
  if (opt?.kind === 'previous' && !gradeScopes.value.currentSemester.hasGrades) {
    return `本学期未出分 · 共 ${gradeDist.value.totalCourses} 门 · ${passText}`
  }
  return `共 ${gradeDist.value.totalCourses} 门 · ${passText}`
})
const recentCourses = computed(() => gradeOverview.value.courses.slice(0, 4))
const hasGrades = computed(() => Boolean(props.grades?.syncedAt) && (props.grades?.semesters?.length > 0 || Boolean(props.grades?.totalGp)))
</script>

<template>
  <section class="apple-academic-grid" :class="{ 'has-companion': hasGrades }" aria-label="考试安排与学业速览">
    <div class="apple-exam-column">
      <div v-if="loading && !exams" class="apple-card apple-state-card" role="status">
        <p class="apple-muted">正在读取考试安排…</p>
      </div>

      <div v-else-if="error && !exams" class="apple-card apple-state-card" role="alert">
        <p class="apple-error-text">{{ error }}</p>
        <button type="button" class="apple-pill-action" @click="emit('retry')">重新读取</button>
      </div>

      <div v-else-if="!hasSynced && !partitioned.upcoming.length && !finishedExams.length" class="apple-card apple-empty-card">
        <div class="apple-empty-icon" aria-hidden="true">
          <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
            <rect x="3" y="4" width="18" height="17" rx="3" />
            <path d="M8 2v4M16 2v4M3 10h18M8 14h4M8 17h7" />
          </svg>
        </div>
        <h2>同步教务，查看考试安排</h2>
        <p>登录学校教务账号后，将自动拉取本学期考试科目、精确时间与考场地点。</p>
        <button type="button" class="apple-primary-pill" @click="emit('sync')">同步教务考试与成绩</button>
      </div>

      <template v-else>
        <div class="apple-section-bar">
          <div>
            <h2>{{ exams?.semesterName ? `${exams.semesterName} · 考试安排` : '本学期考试安排' }}</h2>
            <p v-if="syncLabel" class="apple-sync-meta">上次同步 {{ syncLabel }}</p>
          </div>
          <button type="button" class="apple-text-action" @click="emit('sync')">更新同步</button>
        </div>

        <article v-if="nextExam" class="apple-card apple-next-exam">
          <div class="apple-next-top">
            <span class="apple-kicker">最近一场考试</span>
            <span class="apple-countdown" :data-tone="nextExam.countdown.tone">{{ nextExam.countdown.label }}</span>
          </div>
          <h3>{{ nextExam.courseName }}</h3>
          <div class="apple-next-meta-grid" :class="{ 'is-single': !nextExam.place }">
            <div class="apple-next-meta-tile">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <circle cx="12" cy="12" r="9" />
                <path d="M12 7v5l3 2" />
              </svg>
              <div>
                <small>考试时间</small>
                <strong>{{ nextExam.dateLabel }} · {{ nextExam.timeRange }}</strong>
              </div>
            </div>
            <div v-if="nextExam.place" class="apple-next-meta-tile">
              <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <path d="M19 10c0 5-7 11-7 11S5 15 5 10a7 7 0 1 1 14 0Z" />
                <circle cx="12" cy="10" r="2.5" />
              </svg>
              <div>
                <small>考场地点</small>
                <strong>{{ nextExam.place }}</strong>
              </div>
            </div>
          </div>
          <div v-if="nextExam.examType" class="apple-next-tags">
            <span class="apple-tag">{{ nextExam.examType }}</span>
          </div>
        </article>

        <div v-else class="apple-card apple-state-card">
          <h3>当前暂无待考科目</h3>
          <p class="apple-muted">本学期未查询到尚未结束的考试安排。</p>
        </div>

        <div v-if="moreUpcoming.length" class="apple-group-block">
          <h3 class="apple-group-label">后续考试（{{ moreUpcoming.length }}）</h3>
          <ul class="apple-inset-list">
            <li v-for="(exam, idx) in moreUpcoming" :key="`${exam.courseName}-${exam.date}-${idx}`" class="apple-exam-row">
              <div class="apple-exam-main">
                <strong>{{ exam.courseName }}</strong>
                <p>
                  <span>{{ exam.dateLabel }}</span>
                  <span>{{ exam.timeRange }}</span>
                  <span v-if="exam.place">{{ exam.place }}</span>
                  <span v-if="exam.examType" class="apple-inline-type">{{ exam.examType }}</span>
                </p>
              </div>
              <span class="apple-countdown" :data-tone="exam.countdown.tone">{{ exam.countdown.label }}</span>
            </li>
          </ul>
        </div>

        <details v-if="finishedExams.length" class="apple-finished-disclosure">
          <summary>已结束考试（{{ finishedExams.length }}）</summary>
          <ul class="apple-inset-list apple-finished-list">
            <li v-for="(exam, idx) in finishedExams" :key="`done-${exam.courseName}-${exam.date}-${idx}`" class="apple-exam-row">
              <div class="apple-exam-main">
                <strong>{{ exam.courseName }}</strong>
                <p>
                  <span>{{ exam.dateLabel }}</span>
                  <span>{{ exam.timeRange }}</span>
                  <span v-if="exam.place">{{ exam.place }}</span>
                </p>
              </div>
              <span class="apple-countdown" data-tone="past">已结束</span>
            </li>
          </ul>
        </details>

        <div v-if="otherExamGrades.length || otherExamSignups.length" class="apple-group-block">
          <h3 class="apple-group-label">校外考试（四六级 / 等级考）</h3>
          <ul class="apple-inset-list">
            <li v-for="(item, idx) in otherExamSignups" :key="`signup-${idx}`" class="apple-exam-row">
              <div class="apple-exam-main">
                <strong>{{ item.examName }}</strong>
                <p><span v-if="item.batchName">{{ item.batchName }}</span></p>
              </div>
              <span class="apple-countdown" data-tone="upcoming">{{ item.status || '已报名' }}</span>
            </li>
            <li v-for="(item, idx) in otherExamGrades" :key="`other-${idx}`" class="apple-exam-row">
              <div class="apple-exam-main">
                <strong>{{ item.examName }}</strong>
                <p>
                  <span v-if="item.batchName">{{ item.batchName }}</span>
                  <span v-if="item.examDate">{{ item.examDate }}</span>
                </p>
              </div>
              <span class="apple-countdown" :data-tone="item.passed ? 'upcoming' : 'urgent'">{{ item.scoreText || '—' }}</span>
            </li>
          </ul>
        </div>

        <details v-if="unscheduledCourses.length" class="apple-finished-disclosure">
          <summary>本学期未排时间课程（{{ unscheduledCourses.length }}）</summary>
          <ul class="apple-inset-list">
            <li v-for="(item, idx) in unscheduledCourses" :key="`unsched-${idx}`" class="apple-exam-row">
              <div class="apple-exam-main">
                <strong>{{ item.courseName }}</strong>
                <p>
                  <span v-if="item.teacher">{{ item.teacher }}</span>
                  <span v-if="item.credits">{{ item.credits }} 学分</span>
                  <span v-if="item.remark">{{ item.remark }}</span>
                </p>
              </div>
            </li>
          </ul>
        </details>
      </template>
    </div>

    <aside v-if="hasGrades" class="apple-grade-companion" aria-label="成绩速览">
      <div class="apple-card apple-companion-card">
        <div class="apple-companion-head">
          <span>成绩速览</span>
          <button type="button" class="apple-text-action" @click="emit('open-grades')">完整成绩单 ›</button>
        </div>

        <div
          v-if="gradeScopes.companionOptions.length > 1"
          class="apple-companion-scope"
          role="group"
          aria-label="切换绩点统计范围"
        >
          <button
            v-for="opt in gradeScopes.companionOptions"
            :key="opt.id"
            type="button"
            :aria-pressed="selectedGradeScope === opt.id"
            @click="selectedGradeScope = opt.id"
          >
            {{ opt.label }}
          </button>
        </div>

        <div class="apple-companion-hero">
          <div class="apple-companion-gpa">
            <strong>{{ gradeOverview.gp }}</strong>
            <span>{{ gpaHeadingLabel }}</span>
            <small class="apple-companion-sub">{{ gpaSubLabel }}</small>
          </div>
          <div
            class="apple-gpa-ring"
            :data-tone="ringTone"
            :aria-label="gradeDist.totalCourses > 0 ? `通过率 ${gradeDist.passRate}%` : '暂未出分'"
          >
            <svg width="72" height="72" viewBox="0 0 72 72" aria-hidden="true">
              <circle class="apple-ring-track" cx="36" cy="36" r="29" />
              <circle
                v-if="gradeDist.totalCourses > 0"
                class="apple-ring-fill"
                cx="36"
                cy="36"
                r="29"
                :stroke-dasharray="isFullRing ? undefined : ringCircumference"
                :stroke-dashoffset="isFullRing ? undefined : ringOffset"
              />
            </svg>
            <div class="apple-ring-label">
              <b>{{ gradeDist.totalCourses > 0 ? `${gradeDist.passRate}%` : '—' }}</b>
              <span>{{ gradeDist.totalCourses > 0 ? '通过率' : '待出分' }}</span>
            </div>
          </div>
        </div>

        <p v-if="gradeOverview.unpublished" class="apple-companion-empty-note">
          {{ activeScopeOption?.fullName || '本学期' }}暂未发布课程成绩，出分后点击“更新同步”即可查看。
        </p>

        <dl v-else class="apple-companion-stats">
          <div>
            <dt>加权均分</dt>
            <dd>{{ gradeOverview.avgScore }}</dd>
          </div>
          <div>
            <dt>已修学分</dt>
            <dd>{{ gradeOverview.credits }}</dd>
          </div>
        </dl>

        <div v-if="gradeDist.activeBuckets.length" class="apple-dist-block" aria-label="成绩分布">
          <div class="apple-dist-head">
            <span>成绩分布</span>
            <small>{{ gradeDist.scoredCount }} 门已出分</small>
          </div>
          <div class="apple-dist-bar" role="img" :aria-label="gradeDist.activeBuckets.map(b => `${b.label}${b.count}门`).join('，')">
            <span
              v-for="bucket in gradeDist.activeBuckets"
              :key="bucket.key"
              class="apple-dist-seg"
              :style="{ width: `${bucket.share}%`, backgroundColor: bucket.color }"
            />
          </div>
          <ul class="apple-dist-legend">
            <li v-for="bucket in gradeDist.activeBuckets" :key="bucket.key">
              <i :style="{ backgroundColor: bucket.color }" aria-hidden="true"></i>
              <span>{{ bucket.label }}</span>
              <b>{{ bucket.count }}</b>
            </li>
          </ul>
        </div>

        <ul v-if="recentCourses.length" class="apple-companion-courses">
          <li v-for="(course, idx) in recentCourses" :key="course.id || `${course.courseName}-${idx}`">
            <div class="apple-companion-course-name">
              <span>{{ course.courseName }}</span>
              <small v-if="course.credits">{{ course.credits }} 学分</small>
            </div>
            <strong :data-tone="gradeScoreTone(course)">{{ course.scoreText || '—' }}</strong>
          </li>
        </ul>
      </div>
    </aside>
  </section>
</template>

<style scoped>
.apple-academic-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}
@media (min-width: 920px) {
  .apple-academic-grid.has-companion {
    grid-template-columns: minmax(0, 1.48fr) minmax(280px, 0.92fr);
  }
}
.apple-exam-column {
  display: grid;
  gap: 16px;
  min-width: 0;
}
.apple-card {
  background: #ffffff;
  border-radius: 18px;
  border: 1px solid rgba(0, 0, 0, 0.06);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03), 0 4px 16px rgba(0, 0, 0, 0.035);
}
.apple-section-bar {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  padding: 2px 4px 0;
}
.apple-section-bar h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 650;
  letter-spacing: -0.02em;
  color: #1d1d1f;
}
.apple-sync-meta {
  margin: 3px 0 0;
  font-size: 12px;
  color: #86868b;
  font-variant-numeric: tabular-nums;
}
.apple-text-action {
  min-height: 36px;
  padding: 0 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #3075c3;
  font: inherit;
  font-size: 14px;
  font-weight: 560;
  cursor: pointer;
  white-space: nowrap;
}
.apple-text-action:hover {
  background: rgba(48, 117, 195, 0.08);
}
.apple-next-exam {
  padding: 20px 22px;
  background: #ffffff;
}
.apple-next-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}
.apple-kicker {
  font-size: 12px;
  font-weight: 600;
  color: #6e6e73;
  letter-spacing: 0.01em;
}
.apple-next-exam h3 {
  margin: 0;
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.025em;
  color: #1d1d1f;
  line-height: 1.3;
}
.apple-next-meta-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-top: 14px;
}
.apple-next-meta-grid.is-single {
  grid-template-columns: minmax(0, 1fr);
}
.apple-next-meta-tile {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 11px 13px;
  border-radius: 12px;
  background: #f5f5f7;
  color: #1d1d1f;
  min-width: 0;
}
.apple-next-meta-tile svg {
  flex: none;
  margin-top: 2px;
  color: #3075c3;
}
.apple-next-meta-tile div {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.apple-next-meta-tile small {
  font-size: 11.5px;
  font-weight: 500;
  color: #86868b;
}
.apple-next-meta-tile strong {
  font-size: 13.5px;
  font-weight: 600;
  color: #1d1d1f;
  line-height: 1.35;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
@media (max-width: 560px) {
  .apple-next-meta-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
.apple-next-tags {
  margin-top: 12px;
  display: flex;
  gap: 8px;
}
.apple-tag {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  background: #f2f2f7;
  color: #6e6e73;
  font-size: 12px;
  font-weight: 550;
}
.apple-countdown {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 4px 11px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  flex: none;
}
.apple-countdown[data-tone='urgent'] {
  background: rgba(255, 59, 48, 0.12);
  color: #d70015;
}
.apple-countdown[data-tone='soon'] {
  background: rgba(255, 149, 0, 0.14);
  color: #b25000;
}
.apple-countdown[data-tone='normal'] {
  background: rgba(48, 117, 195, 0.1);
  color: #3075c3;
}
.apple-countdown[data-tone='past'] {
  background: #f2f2f7;
  color: #86868b;
}
.apple-group-block {
  display: grid;
  gap: 8px;
}
.apple-group-label {
  margin: 0;
  padding-left: 6px;
  font-size: 13px;
  font-weight: 600;
  color: #6e6e73;
}
.apple-inset-list {
  list-style: none;
  margin: 0;
  padding: 0 18px;
  background: #ffffff;
  border-radius: 18px;
  border: 1px solid rgba(0, 0, 0, 0.06);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03), 0 4px 16px rgba(0, 0, 0, 0.035);
}
.apple-exam-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 15px 0;
  border-bottom: 1px solid rgba(0, 0, 0, 0.06);
}
.apple-exam-row:last-child {
  border-bottom: 0;
}
.apple-exam-main {
  min-width: 0;
}
.apple-exam-main strong {
  display: block;
  font-size: 15px;
  font-weight: 600;
  color: #1d1d1f;
  line-height: 1.35;
}
.apple-exam-main p {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  margin: 4px 0 0;
  font-size: 13px;
  color: #6e6e73;
  font-variant-numeric: tabular-nums;
}
.apple-inline-type {
  color: #86868b;
}
.apple-finished-disclosure {
  margin-top: 2px;
}
.apple-finished-disclosure summary {
  list-style: none;
  cursor: pointer;
  padding: 10px 6px;
  font-size: 13px;
  font-weight: 600;
  color: #6e6e73;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.apple-finished-disclosure summary::-webkit-details-marker {
  display: none;
}
.apple-finished-disclosure summary::after {
  content: '›';
  font-size: 16px;
  line-height: 1;
  transition: transform 160ms ease;
}
.apple-finished-disclosure[open] summary::after {
  transform: rotate(90deg);
}
.apple-finished-list {
  margin-top: 6px;
  opacity: 0.78;
}
.apple-empty-card,
.apple-state-card {
  padding: 36px 24px;
  text-align: center;
}
.apple-empty-icon {
  width: 36px;
  height: 36px;
  margin: 0 auto 12px;
  color: #86868b;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.apple-empty-card h2,
.apple-state-card h3 {
  margin: 0;
  font-size: 18px;
  font-weight: 650;
  color: #1d1d1f;
}
.apple-empty-card p,
.apple-muted {
  margin: 8px auto 0;
  max-width: 340px;
  font-size: 14px;
  line-height: 1.55;
  color: #6e6e73;
}
.apple-error-text {
  margin: 0 0 12px;
  color: #d70015;
  font-size: 14px;
}
.apple-primary-pill,
.apple-pill-action {
  margin-top: 18px;
  min-height: 44px;
  padding: 0 20px;
  border: 0;
  border-radius: 999px;
  background: #3075c3;
  color: #ffffff;
  font: inherit;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}
.apple-primary-pill:hover,
.apple-pill-action:hover {
  background: #2763a8;
}
.apple-companion-card {
  padding: 20px;
}
.apple-companion-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: #6e6e73;
}
.apple-companion-scope {
  display: grid;
  grid-auto-flow: column;
  grid-auto-columns: minmax(0, 1fr);
  gap: 2px;
  margin-top: 10px;
  padding: 3px;
  border-radius: 10px;
  background: #f2f2f7;
}
.apple-companion-scope button {
  min-height: 30px;
  height: 30px;
  padding: 0 8px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: #6e6e73;
  font: inherit;
  font-size: 12.5px;
  font-weight: 560;
  cursor: pointer;
  white-space: nowrap;
  transition: color 140ms ease, background-color 140ms ease;
}
.apple-companion-scope button[aria-pressed='true'] {
  background: #ffffff;
  color: #1d1d1f;
  font-weight: 640;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
}
.apple-companion-empty-note {
  margin: 14px 0 0;
  padding: 12px 13px;
  border-radius: 12px;
  background: #f5f5f7;
  font-size: 12.5px;
  line-height: 1.55;
  color: #6e6e73;
}
.apple-companion-hero {
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}
.apple-companion-gpa {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.apple-companion-gpa strong {
  font-size: 38px;
  font-weight: 700;
  letter-spacing: -0.04em;
  line-height: 1.05;
  color: #1d1d1f;
  font-variant-numeric: tabular-nums;
}
.apple-companion-gpa span {
  font-size: 12.5px;
  color: #6e6e73;
}
.apple-companion-sub {
  margin-top: 4px;
  font-size: 12px;
  color: #86868b;
  font-variant-numeric: tabular-nums;
}
.apple-gpa-ring {
  position: relative;
  width: 72px;
  height: 72px;
  flex: none;
  display: grid;
  place-items: center;
}
.apple-gpa-ring svg {
  transform: rotate(-90deg);
}
.apple-ring-track {
  fill: none;
  stroke: #efeff4;
  stroke-width: 6;
}
.apple-ring-fill {
  fill: none;
  stroke: #3075c3;
  stroke-width: 6;
  stroke-linecap: round;
  transition: stroke-dashoffset 480ms cubic-bezier(0.22, 1, 0.36, 1);
}
.apple-gpa-ring[data-tone='high'] .apple-ring-fill {
  stroke: #248a3d;
}
.apple-gpa-ring[data-tone='warn'] .apple-ring-fill {
  stroke: #ff9500;
}
.apple-ring-label {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  line-height: 1.1;
}
.apple-ring-label b {
  font-size: 14px;
  font-weight: 700;
  color: #1d1d1f;
  font-variant-numeric: tabular-nums;
}
.apple-ring-label span {
  margin-top: 1px;
  font-size: 10px;
  color: #86868b;
}
.apple-companion-stats {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin: 16px 0 0;
}
.apple-companion-stats > div {
  padding: 12px;
  border-radius: 14px;
  background: #f5f5f7;
}
.apple-companion-stats dt {
  font-size: 12px;
  color: #6e6e73;
}
.apple-companion-stats dd {
  margin: 4px 0 0;
  font-size: 19px;
  font-weight: 650;
  color: #1d1d1f;
  font-variant-numeric: tabular-nums;
}
.apple-dist-block {
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
  display: grid;
  gap: 9px;
}
.apple-dist-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.apple-dist-head span {
  font-size: 12.5px;
  font-weight: 600;
  color: #3a3a3c;
}
.apple-dist-head small {
  font-size: 11.5px;
  color: #86868b;
  font-variant-numeric: tabular-nums;
}
.apple-dist-bar {
  display: flex;
  gap: 2px;
  height: 7px;
  border-radius: 999px;
  overflow: hidden;
  background: #f2f2f7;
}
.apple-dist-seg {
  min-width: 4px;
  border-radius: 999px;
  transition: width 360ms cubic-bezier(0.22, 1, 0.36, 1);
}
.apple-dist-legend {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-wrap: wrap;
  gap: 6px 12px;
}
.apple-dist-legend li {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  color: #6e6e73;
  font-variant-numeric: tabular-nums;
}
.apple-dist-legend i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}
.apple-dist-legend b {
  font-weight: 650;
  color: #1d1d1f;
}
.apple-companion-courses {
  list-style: none;
  margin: 16px 0 0;
  padding: 12px 0 0;
  border-top: 1px solid rgba(0, 0, 0, 0.06);
  display: grid;
  gap: 10px;
}
.apple-companion-courses li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  font-size: 14px;
}
.apple-companion-course-name {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.apple-companion-course-name span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #1d1d1f;
  font-weight: 500;
}
.apple-companion-course-name small {
  font-size: 11.5px;
  color: #86868b;
  font-variant-numeric: tabular-nums;
}
.apple-companion-courses strong {
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  color: #1d1d1f;
  flex: none;
}
.apple-companion-courses strong[data-tone='high'] {
  color: #248a3d;
}
.apple-companion-courses strong[data-tone='fail'] {
  color: #d70015;
}
@media (prefers-reduced-motion: reduce) {
  .apple-ring-fill,
  .apple-dist-seg {
    transition: none;
  }
}
</style>
