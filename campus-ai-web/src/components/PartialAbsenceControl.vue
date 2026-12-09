<script setup>
import SelectField from './SelectField.vue'

defineProps({ name:{type:String,required:true}, planned:{type:Number,required:true}, selected:Number, disabled:Boolean })
const emit=defineEmits(['mark'])
</script>

<template>
  <button v-if="planned===2" type="button" class="partial-absence" :aria-label="`${name}：缺 1 课时`"
    :aria-pressed="selected===1" :disabled="disabled" @click="emit('mark',1)">缺1节</button>
  <div v-else class="partial-absence-picker" :class="{selected:selected!=null}">
    <SelectField :aria-label="`${name}：部分旷课课时`" :value="selected??''" :disabled="disabled"
      @update:model-value="emit('mark',Number($event))">
      <option value="" disabled>部分</option>
      <option v-for="period in planned-1" :key="period" :value="period">缺{{period}}节</option>
    </SelectField>
  </div>
</template>

<style scoped>
.partial-absence,.partial-absence-picker{width:max-content;max-width:100%;font-size:13px}
.partial-absence,.partial-absence-picker :deep(.select-trigger){min-height:48px;padding:6px;border:1px solid #eac5ca;border-radius:11px;background:#fff6f6;color:#873045;font:inherit;cursor:pointer}
.partial-absence[aria-pressed=true],.partial-absence-picker.selected :deep(.select-trigger){background:#a9364f;color:#fff}
.partial-absence-picker .select-field{display:block;width:100%}
.partial-absence-picker :deep(.select-trigger){gap:1px;justify-content:center;padding-inline:3px}
.partial-absence-picker :deep(.select-trigger>span){white-space:nowrap}
.partial-absence-picker :deep(.select-trigger>svg){width:10px;height:10px}
.partial-absence:disabled{opacity:.55;cursor:default}
.partial-absence:focus-visible{outline:2px solid #a9364f;outline-offset:2px}
</style>
