<script setup>
import { ArrowRight } from '@element-plus/icons-vue'
import { CHECK_IN_METHOD_LABELS } from '@/utils/checkInLink'
import { teachingClock } from '@/utils/teaching'
import { studentCheckInChoiceStatus } from '@/utils/studentCheckInSummary'

defineProps({
  lessons: { type: Array, required: true },
  now: { type: Number, required: true },
  disabled: Boolean,
})
defineEmits(['select'])
</script>

<template>
  <ul class="student-check-in-choices" role="list" aria-label="可签到的课次">
    <li v-for="lesson in lessons" :key="lesson.lessonId">
      <button type="button" class="student-check-in-choice" :disabled="disabled"
              @click="$emit('select', lesson.lessonId, $event)">
        <span class="student-check-in-choice-copy">
          <span class="student-check-in-choice-heading">
            <strong>{{ lesson.course }}</strong>
            <span class="student-check-in-choice-status">{{ studentCheckInChoiceStatus(lesson, now) }}</span>
          </span>
          <small>
            {{ CHECK_IN_METHOD_LABELS[lesson.round.method] }}<template v-if="lesson.room"> · {{ lesson.room }}</template>
            · <time :datetime="lesson.round.expiresAt">{{ teachingClock(lesson.round.expiresAt) }}</time> 截止
          </small>
        </span>
        <ArrowRight aria-hidden="true" />
      </button>
    </li>
  </ul>
</template>

<style scoped>
.student-check-in-choices { display: grid; gap: .55rem; margin: 0; padding: 0; list-style: none; }
.student-check-in-choice {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  width: 100%;
  min-block-size: max(44px, 3rem);
  gap: .55rem;
  border: 1px solid var(--page-control-line);
  border-radius: .65rem;
  padding: .6rem .75rem;
  background: var(--check-wash);
  color: inherit;
  font: inherit;
  text-align: start;
  overflow-wrap: anywhere;
  cursor: pointer;
}
.student-check-in-choice-copy { min-inline-size: 0; }
.student-check-in-choice-heading { display: flex; flex-wrap: wrap; align-items: baseline; gap: .15rem .65rem; }
.student-check-in-choice-status { color: var(--check-accent); font-size: .8125rem; font-weight: 600; }
.student-check-in-choice small { display: block; }
.student-check-in-choice small { margin-top: .2rem; color: var(--check-muted); font-size: .8rem; font-variant-numeric: tabular-nums; }
.student-check-in-choice svg { width: 1rem; height: 1rem; color: var(--check-accent); }
.student-check-in-choice:hover:not(:disabled) { border-color: var(--page-control-line); }
.student-check-in-choice:focus-visible { outline: 2px solid var(--check-accent); outline-offset: 2px; }
.student-check-in-choice:disabled { opacity: .65; cursor: wait; }
</style>
