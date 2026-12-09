<script setup>
import { computed } from 'vue'
import { chinaDate } from '@/utils/timetable'
import {
  computeGradeSummary,
  formatAcademicSyncTime,
  gradeScoreTone,
  partitionExams,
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

const gradeOverview = computed(() => computeGradeSummary(props.grades, 'ALL'))
const recentCourses = computed(() => gradeOverview.value.courses.slice(0, 4))
const hasGrades = computed(() => Boolean(props.grades?.syncedAt) && gradeOverview.value.totalCourses > 0)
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
          <div class="apple-next-meta">
            <span>{{ nextExam.dateLabel }} · {{ nextExam.timeRange }}</span>
            <span v-if="nextExam.place">{{ nextExam.place }}</span>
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
        <div class="apple-companion-gpa">
          <strong>{{ gradeOverview.gp }}</strong>
          <span>平均绩点 (GPA)</span>
        </div>
        <dl class="apple-companion-stats">
          <div>
            <dt>加权均分</dt>
            <dd>{{ gradeOverview.avgScore }}</dd>
          </div>
          <div>
            <dt>已修学分</dt>
            <dd>{{ gradeOverview.credits }}</dd>
          </div>
        </dl>
        <ul v-if="recentCourses.length" class="apple-companion-courses">
          <li v-for="(course, idx) in recentCourses" :key="course.id || `${course.courseName}-${idx}`">
            <span>{{ course.courseName }}</span>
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
  color: #0071e3;
  font: inherit;
  font-size: 14px;
  font-weight: 560;
  cursor: pointer;
  white-space: nowrap;
}
.apple-text-action:hover {
  background: rgba(0, 113, 227, 0.08);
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
.apple-next-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  margin-top: 10px;
  font-size: 14px;
  color: #3a3a3c;
  font-variant-numeric: tabular-nums;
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
  background: rgba(0, 113, 227, 0.1);
  color: #0071e3;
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
  background: #0071e3;
  color: #ffffff;
  font: inherit;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
}
.apple-primary-pill:hover,
.apple-pill-action:hover {
  background: #0064c9;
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
.apple-companion-gpa {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 2px;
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
  font-size: 12px;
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
.apple-companion-courses span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #3a3a3c;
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
</style>
