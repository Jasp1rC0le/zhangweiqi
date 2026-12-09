<script setup>
import { computed } from 'vue'
import AnswerSources from '@/components/AnswerSources.vue'
import { referenceLabel } from '@/utils/answerPresentation'
import { answerFormatting } from '@/utils/answerFormatting'

const props = defineProps({ message: { type: Object, required: true } })
const layout = computed(() => answerFormatting.value?.sourceOnlyPresentation(props.message))
</script>

<template>
  <div v-if="layout" class="source-answer-reading">
    <div
      v-for="section in layout.sections"
      :key="referenceLabel(section.reference)"
      class="source-answer-section"
    >
      <blockquote v-if="section.paragraphs.length" class="source-answer-excerpt" :aria-label="section.label">
        <p v-for="(line, index) in section.paragraphs" :key="index">{{ line }}</p>
      </blockquote>
      <p v-else-if="section.note" class="source-answer-gap">{{ section.note }}</p>
      <AnswerSources
        :message="message"
        :references="[section.reference]"
        :featured="{ kind: section.reference.kind, number: section.reference.numbers[0] }"
      />
    </div>
    <AnswerSources v-if="layout.additional.length" :message="message" :references="layout.additional" additional />
    <p class="source-answer-notice">{{ layout.notice }}</p>
  </div>
  <template v-else>
    <slot />
    <AnswerSources :message="message" />
  </template>
</template>

<style scoped>
.source-answer-reading, .source-answer-section {
  display: grid;
  min-width: 0;
}
.source-answer-reading { gap: 10px; }
.source-answer-section { gap: 4px; }
.source-answer-section + .source-answer-section {
  padding-block-start: 12px;
  border-block-start: 1px solid var(--assistant-line);
}
.source-answer-excerpt {
  margin: 0;
  padding: 2px 0 2px 12px;
  border-inline-start: 1px solid var(--assistant-accent);
  color: var(--assistant-ink);
  font-size: var(--assistant-body, 16px);
  line-height: 1.75;
  overflow-wrap: anywhere;
}
.source-answer-excerpt p { margin: 0; text-wrap: pretty; }
.source-answer-excerpt p + p { margin-block-start: 8px; }
.source-answer-gap {
  margin: 0;
  color: var(--assistant-muted);
  font-size: 14px;
  line-height: 1.55;
}
.source-answer-notice {
  margin: 0;
  color: var(--assistant-muted);
  font-size: 12px;
  line-height: 1.5;
}
</style>
