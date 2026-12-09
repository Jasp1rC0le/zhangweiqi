<script setup>
import { computed, watch } from 'vue'
import { answerFormatting, loadAnswerFormatting } from '@/utils/answerFormatting'

const props = defineProps({
  content: { type: String, default: '' },
  message: { type: Object, default: null },
})

watch(() => Boolean(props.content), hasContent => {
  if (hasContent) void loadAnswerFormatting()
}, { immediate: true })

const body = computed(() => answerFormatting.value
  ? { innerHTML: answerFormatting.value.renderMarkdown(props.content, props.message) }
  : { textContent: props.content })
</script>

<template>
  <div :class="{ 'answer-plain-text': !answerFormatting }" v-bind="body"></div>
</template>

<style scoped>
.answer-plain-text {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
