<script setup>
import { computed, useId } from 'vue'

const props = defineProps({
  methods: { type: Object, required: true },
  exclude: { type: String, default: '' },
  description: { type: String, required: true },
  disabled: Boolean,
})
const selected = defineModel({ type: String, required: true })
const emit = defineEmits(['select'])
const id = useId()
const options = computed(() => Object.keys(props.methods).filter(key => key !== props.exclude))
</script>

<template>
  <fieldset class="check-in-method-field" :data-alternatives="Boolean(exclude)" :disabled="disabled" :aria-describedby="description">
    <legend>选择签到方式</legend>
    <div class="check-in-methods">
      <label v-for="key in options" :key="key" class="check-in-method" :data-selected="selected === key">
        <span class="method-icon" :data-method="key"><component :is="methods[key].icon" aria-hidden="true" /></span>
        <span class="method-copy">
          <strong :id="`${id}-${key}-label`">{{ methods[key].label }}</strong>
          <small :id="`${id}-${key}-hint`">{{ methods[key].hint }}</small>
        </span>
        <input v-model="selected" data-native-control type="radio" :name="`${id}-check-in-method`" :value="key"
          :aria-labelledby="`${id}-${key}-label`" :aria-describedby="`${id}-${key}-hint`" @change="emit('select', key)" />
      </label>
    </div>
  </fieldset>
</template>

<style scoped>
.check-in-method-field { min-inline-size: 0; margin: 0; padding: 0; border: 0; }
.check-in-method-field legend {
  padding: 0 0 .8rem;
  color: var(--check-ink);
  font-size: 1.25rem;
  font-weight: 700;
}
.check-in-methods { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: .5rem; }
.check-in-method-field[data-alternatives="true"] .check-in-methods { grid-template-columns: 1fr; }
.check-in-method-field[data-alternatives="true"] legend { font-size: .94rem; padding-block-end: .5rem; }
.check-in-method {
  min-height: 4rem;
  display: grid;
  grid-template-columns: 2rem minmax(0, 1fr) 1rem;
  align-items: center;
  gap: .5rem;
  padding: .55rem .65rem;
  border: 1px solid var(--page-control-line);
  border-radius: .75rem;
  background: var(--page-raised);
  color: var(--check-ink);
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.check-in-method[data-selected="true"] { background: var(--page-soft); border-color: var(--check-accent); }
.check-in-method:has(input:focus-visible) { outline: 2px solid var(--check-accent); outline-offset: 2px; }
@media (hover: hover) {
  .check-in-method-field:not(:disabled) .check-in-method:not([data-selected="true"]):hover { border-color: var(--check-accent); }
}
.check-in-method-field:disabled { opacity: .65; }
.check-in-method-field:disabled .check-in-method { cursor: wait; }
.check-in-method input { margin: 0; inline-size: 1rem; block-size: 1rem; accent-color: var(--check-accent); }
@supports not (accent-color: auto) {
  .check-in-method { position: relative; }
  .check-in-method input { position: absolute; inline-size: 1px; block-size: 1px; opacity: 0; }
  .check-in-method::after {
    content: ''; position: absolute; right: .65rem; inline-size: 1rem; block-size: 1rem;
    border: 1px solid var(--page-control-line, #788ba7); border-radius: 50%; background: #fff;
  }
  .check-in-method[data-selected="true"]::after { background: var(--check-accent); box-shadow: inset 0 0 0 3px #fff; }
}
.method-copy { display: grid; gap: .25rem; }
.method-copy small { color: var(--check-muted); font-size: .75rem; line-height: 1.3; }
.method-copy strong { font-size: .94rem; line-height: 1.25; }
.method-icon { display: grid; place-items: center; height: 2rem; border-radius: .5rem; color: var(--page-deep); background: var(--page-soft); }
.method-icon[data-method="LOCATION"] { color: var(--page-amber); background: var(--page-amber-soft); }
.method-icon[data-method="PATTERN"] { color: var(--page-plum); background: var(--page-plum-soft); }
.method-icon[data-method="PASSWORD"] { color: var(--page-muted); background: var(--page-recess); }
.method-icon :deep(svg) { width: 1.1rem; height: 1.1rem; }
@media (forced-colors: active) {
  .check-in-method[data-selected="true"] { outline: 2px solid Highlight; outline-offset: -2px; }
  .check-in-method:has(input:focus-visible) { outline-color: Highlight; outline-offset: 2px; }
}
@media (max-width: 390px) {
  .check-in-method { grid-template-columns: 1.65rem minmax(0, 1fr) .9rem; gap: .35rem; padding-inline: .45rem; }
  .check-in-method input { inline-size: .9rem; block-size: .9rem; }
  .method-icon { height: 1.65rem; }
  .method-copy strong { font-size: .84rem; }
}
</style>
