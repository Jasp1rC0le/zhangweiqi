<script setup>
import { computed, ref, watch } from 'vue'
import {
  computeGradeSummary,
  formatAcademicSyncTime,
  gradeScoreTone,
} from '@/utils/studentAcademic'

const props = defineProps({
  grades: { type: Object, default: null },
  loading: Boolean,
  error: { type: String, default: '' },
})
const emit = defineEmits(['sync', 'retry'])

const selectedSemester = ref('ALL')
const expandedCourseKey = ref('')

const semesters = computed(() =>
  Array.isArray(props.grades?.semesters) ? props.grades.semesters : [],
)
const hasSynced = computed(() => Boolean(props.grades?.syncedAt))
const syncLabel = computed(() => formatAcademicSyncTime(props.grades?.syncedAt))

watch(semesters, (list) => {
  if (selectedSemester.value !== 'ALL' && !list.some((s) => s.id === selectedSemester.value)) {
    selectedSemester.value = 'ALL'
  }
})

const summary = computed(() => computeGradeSummary(props.grades, selectedSemester.value))

function toggleCourse(key, hasDetails) {
  if (!hasDetails) return
  expandedCourseKey.value = expandedCourseKey.value === key ? '' : key
}
</script>

<template>
  <section class="apple-grades-wrap" aria-label="我的成绩单">
    <div v-if="loading && !grades" class="apple-card apple-state-card" role="status">
      <p class="apple-muted">正在读取成绩单…</p>
    </div>

    <div v-else-if="error && !grades" class="apple-card apple-state-card" role="alert">
      <p class="apple-error-text">{{ error }}</p>
      <button type="button" class="apple-primary-pill" @click="emit('retry')">重新读取</button>
    </div>

    <div v-else-if="!hasSynced && !semesters.length" class="apple-card apple-empty-card">
      <div class="apple-empty-icon" aria-hidden="true">
        <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
          <path d="M4 19h16M7 15v-4M12 15V7M17 15v-6" />
        </svg>
      </div>
      <h2>同步教务，查看历年成绩</h2>
      <p>登录学校教务账号后，将自动拉取各学期课程成绩、学分、绩点与平时/期末明细。</p>
      <button type="button" class="apple-primary-pill" @click="emit('sync')">同步教务成绩</button>
    </div>

    <template v-else>
      <div class="apple-grades-toolbar">
        <div class="apple-term-pills" role="tablist" aria-label="按学期筛选成绩">
          <button
            type="button"
            role="tab"
            :aria-selected="selectedSemester === 'ALL'"
            @click="selectedSemester = 'ALL'"
          >
            全部学期
          </button>
          <button
            v-for="sem in semesters"
            :key="sem.id"
            type="button"
            role="tab"
            :aria-selected="selectedSemester === sem.id"
            @click="selectedSemester = sem.id"
          >
            {{ sem.semesterName }}
          </button>
        </div>
        <div class="apple-sync-right">
          <span v-if="syncLabel" class="apple-sync-meta">同步于 {{ syncLabel }}</span>
          <button type="button" class="apple-text-action" @click="emit('sync')">更新</button>
        </div>
      </div>

      <dl class="apple-card apple-grade-metrics" aria-label="成绩总览">
        <div>
          <dt>平均绩点</dt>
          <dd>{{ summary.gp }}</dd>
        </div>
        <div>
          <dt>加权均分</dt>
          <dd>{{ summary.avgScore }}</dd>
        </div>
        <div>
          <dt>已修学分</dt>
          <dd>{{ summary.credits }}</dd>
        </div>
      </dl>

      <div v-if="!summary.semesters.length || !summary.totalCourses" class="apple-card apple-state-card">
        <h3>暂未查询到成绩记录</h3>
        <p class="apple-muted">如果学校刚公布成绩，可点击右上角“同步教务”重新获取。</p>
      </div>

      <div v-for="sem in summary.semesters" :key="sem.id" class="apple-semester-group">
        <header class="apple-semester-head">
          <h3>{{ sem.semesterName }}</h3>
          <span>
            <template v-if="sem.semesterGp">绩点 {{ sem.semesterGp }}</template>
            <template v-if="sem.semesterGp && sem.semesterCredits"> · </template>
            <template v-if="sem.semesterCredits">{{ sem.semesterCredits }} 学分</template>
          </span>
        </header>

        <ul class="apple-inset-list">
          <li
            v-for="(course, idx) in sem.courses"
            :key="course.id || `${sem.id}-${course.courseName}-${idx}`"
            class="apple-grade-item"
          >
            <button
              type="button"
              class="apple-grade-row"
              :class="{ expandable: course.details?.length }"
              :aria-expanded="course.details?.length ? expandedCourseKey === `${sem.id}:${course.id || idx}` : undefined"
              @click="toggleCourse(`${sem.id}:${course.id || idx}`, Boolean(course.details?.length))"
            >
              <span class="apple-course-info">
                <strong>{{ course.courseName }}</strong>
                <small>
                  <template v-if="course.credits">{{ course.credits }} 学分</template>
                  <template v-if="course.credits && course.gp"> · </template>
                  <template v-if="course.gp">绩点 {{ course.gp }}</template>
                  <template v-if="course.passed === false"> · 未通过</template>
                </small>
              </span>
              <span class="apple-course-score-wrap">
                <span class="apple-course-score" :data-tone="gradeScoreTone(course)">
                  {{ course.scoreText || '—' }}
                </span>
                <svg
                  v-if="course.details?.length"
                  class="apple-chevron"
                  :class="{ open: expandedCourseKey === `${sem.id}:${course.id || idx}` }"
                  width="14"
                  height="14"
                  viewBox="0 0 16 16"
                  fill="none"
                  aria-hidden="true"
                >
                  <path d="m6 4 4 4-4 4" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
                </svg>
              </span>
            </button>

            <div
              v-if="course.details?.length && expandedCourseKey === `${sem.id}:${course.id || idx}`"
              class="apple-grade-details"
            >
              <span v-for="(detail, dIdx) in course.details" :key="`${detail.type}-${dIdx}`" class="apple-detail-chip">
                <em>{{ detail.type }}</em>
                <b>{{ detail.scoreText || '—' }}</b>
              </span>
            </div>
          </li>
        </ul>
      </div>
    </template>
  </section>
</template>

<style scoped>
.apple-grades-wrap {
  display: grid;
  gap: 16px;
}
.apple-card {
  background: #ffffff;
  border-radius: 18px;
  border: 1px solid rgba(0, 0, 0, 0.06);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.03), 0 4px 16px rgba(0, 0, 0, 0.035);
}
.apple-grades-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.apple-term-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  overflow-x: auto;
  max-width: 100%;
  padding-bottom: 2px;
  scrollbar-width: none;
}
.apple-term-pills::-webkit-scrollbar {
  display: none;
}
.apple-term-pills button {
  min-height: 36px;
  padding: 0 14px;
  border-radius: 999px;
  border: 1px solid rgba(0, 0, 0, 0.07);
  background: #ffffff;
  color: #3a3a3c;
  font: inherit;
  font-size: 13px;
  font-weight: 560;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 140ms ease, color 140ms ease, border-color 140ms ease;
}
.apple-term-pills button[aria-selected='true'] {
  background: #1d1d1f;
  border-color: #1d1d1f;
  color: #ffffff;
}
.apple-sync-right {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
}
.apple-sync-meta {
  font-size: 12px;
  color: #86868b;
  font-variant-numeric: tabular-nums;
}
.apple-text-action {
  min-height: 34px;
  padding: 0 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #0071e3;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.apple-text-action:hover {
  background: rgba(0, 113, 227, 0.08);
}
.apple-grade-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  margin: 0;
  padding: 20px 8px;
}
.apple-grade-metrics > div {
  text-align: center;
  padding: 0 12px;
  position: relative;
}
.apple-grade-metrics > div + div::before {
  content: '';
  position: absolute;
  left: 0;
  top: 14%;
  bottom: 14%;
  width: 1px;
  background: rgba(0, 0, 0, 0.07);
}
.apple-grade-metrics dt {
  font-size: 12px;
  font-weight: 550;
  color: #6e6e73;
}
.apple-grade-metrics dd {
  margin: 6px 0 0;
  font-size: clamp(24px, 4vw, 32px);
  font-weight: 700;
  letter-spacing: -0.03em;
  line-height: 1.08;
  color: #1d1d1f;
  font-variant-numeric: tabular-nums;
}
.apple-semester-group {
  display: grid;
  gap: 8px;
}
.apple-semester-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  padding: 4px 6px 0;
}
.apple-semester-head h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 650;
  color: #3a3a3c;
}
.apple-semester-head span {
  font-size: 12px;
  color: #86868b;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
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
.apple-grade-item {
  border-bottom: 1px solid rgba(0, 0, 0, 0.06);
}
.apple-grade-item:last-child {
  border-bottom: 0;
}
.apple-grade-row {
  width: 100%;
  min-height: 62px;
  padding: 13px 0;
  border: 0;
  background: transparent;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  text-align: left;
  font: inherit;
  color: inherit;
  cursor: default;
}
.apple-grade-row.expandable {
  cursor: pointer;
}
.apple-course-info {
  min-width: 0;
}
.apple-course-info strong {
  display: block;
  font-size: 15px;
  font-weight: 600;
  color: #1d1d1f;
  line-height: 1.35;
}
.apple-course-info small {
  display: block;
  margin-top: 3px;
  font-size: 12px;
  color: #86868b;
  font-variant-numeric: tabular-nums;
}
.apple-course-score-wrap {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
}
.apple-course-score {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  color: #1d1d1f;
}
.apple-course-score[data-tone='high'] {
  color: #248a3d;
}
.apple-course-score[data-tone='fail'] {
  color: #d70015;
}
.apple-chevron {
  color: #aeaeb2;
  transition: transform 160ms ease;
}
.apple-chevron.open {
  transform: rotate(90deg);
}
.apple-grade-details {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 0 0 14px;
}
.apple-detail-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border-radius: 10px;
  background: #f5f5f7;
  font-size: 12px;
}
.apple-detail-chip em {
  font-style: normal;
  color: #6e6e73;
}
.apple-detail-chip b {
  font-weight: 650;
  color: #1d1d1f;
  font-variant-numeric: tabular-nums;
}
.apple-empty-card,
.apple-state-card {
  padding: 36px 24px;
  text-align: center;
}
.apple-empty-icon {
  width: 52px;
  height: 52px;
  margin: 0 auto 14px;
  border-radius: 15px;
  background: rgba(52, 199, 89, 0.12);
  color: #248a3d;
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
.apple-primary-pill {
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
.apple-primary-pill:hover {
  background: #0064c9;
}
</style>
