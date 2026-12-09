<script setup>
import { computed, nextTick, ref, useAttrs, watch } from 'vue'
import DateField from './DateField.vue'
import TimeField from './TimeField.vue'
import { validPickerDate } from '@/utils/datePicker'
import { timeMinutes } from '@/utils/controlPicker'

defineOptions({ inheritAttrs: false })
const props = defineProps({ modelValue: { type: String, default: '' }, disabled: Boolean, required: Boolean,
  min: { type: String, default: '' }, max: { type: String, default: '' }, step: { type: [String, Number], default: 60 } })
const emit = defineEmits(['update:modelValue', 'input', 'change'])
const attrs = useAttrs(), date = ref(''), time = ref(''), dateField = ref()
const dateRequired = computed(() => props.required || Boolean(time.value))
const timeRequired = computed(() => props.required || Boolean(date.value))
let emittedValue
function read(value) { date.value = value?.slice(0, 10) || ''; time.value = value?.slice(11, 16) || '' }
read(props.modelValue)
const timeMin = computed(() => date.value === props.min.slice(0, 10) ? props.min.slice(11, 16) : '')
const timeMax = computed(() => date.value === props.max.slice(0, 10) ? props.max.slice(11, 16) : '')
function update(part, value) {
  if (part === 'date') date.value = value; else time.value = value
  emittedValue = validPickerDate(date.value) && timeMinutes(time.value) !== null ? `${date.value}T${time.value}` : ''
  emit('update:modelValue', emittedValue); emit('input', emittedValue); emit('change', emittedValue)
  void nextTick(() => { emittedValue = undefined })
}
watch(() => props.modelValue, value => { if (value !== emittedValue) read(value) })
defineExpose({ focus: options => dateField.value?.focus(options) })
</script>

<template>
  <span class="datetime-field" :class="attrs.class" :style="attrs.style">
    <DateField :id="attrs.id" ref="dateField" :model-value="date" :disabled="disabled" :required="dateRequired" :min="min.slice(0,10)" :max="max.slice(0,10)" :aria-label="`${attrs['aria-label'] || '日期时间'} · 日期`" :aria-describedby="attrs['aria-describedby']" @update:model-value="update('date',$event)" />
    <TimeField :model-value="time" :disabled="disabled" :required="timeRequired" :min="timeMin" :max="timeMax" :step="step" :aria-label="`${attrs['aria-label'] || '日期时间'} · 时间`" @update:model-value="update('time',$event)" />
    <input v-if="attrs.name" type="hidden" :name="attrs.name" :form="attrs.form" :value="modelValue" :disabled="disabled" />
  </span>
</template>
