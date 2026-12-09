<script setup>
import ChatPromptPreview from './ChatPromptPreview.vue'
defineProps({
  disabled: Boolean, compact: Boolean,
  active: { type: Boolean, default: true }, exampleOwner: { type: String, default: '' },
  showExample: { type: Boolean, default: true },
  attendanceViews: { type: Array, default: () => [] },
})
const emit = defineEmits(['suggest'])
</script>

<template>
  <div class="chat-start" :class="{ 'is-typing': compact }">
    <h1 class="chat-start-title">今天有什么安排？</h1>
    <ChatPromptPreview v-if="!compact && showExample" :active="active && !disabled" :disabled="disabled"
      :owner="exampleOwner" :views="attendanceViews" @select="emit('suggest', $event)" />
  </div>
</template>

<style scoped>
:global(html:root body .workspace.chat-focused .welcome.welcome--expressive) { max-width: 760px; padding-top: 20px; padding-bottom: 20px; }
.chat-start {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 24px;
  text-align: center;
}
:global(html:root body .workspace.chat-focused .welcome--expressive .chat-start-title) {
  margin: 0;
  color: var(--assistant-ink);
  font-size: clamp(1.5rem, 2.4vw, 1.875rem);
  font-weight: 600;
  line-height: 1.35;
  letter-spacing: -.03em;
  text-wrap: balance;
}
@media (max-width: 760px), (max-height: 500px) and (pointer: coarse) {
  .chat-start { gap: 16px; }
}
</style>
