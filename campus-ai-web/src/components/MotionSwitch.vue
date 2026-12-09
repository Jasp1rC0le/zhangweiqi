<script setup>
import { ref, watch } from 'vue'
defineOptions({ inheritAttrs: false })
const props = defineProps({ checked: Boolean, disabled: Boolean })
defineEmits(['change'])
const touched = ref(false)
watch(() => props.checked, () => { touched.value = true })
</script>
<template>
  <span class="motion-switch" :class="{ touched }">
    <input v-bind="$attrs" type="checkbox" role="switch" :checked="checked" :disabled="disabled" @change="$emit('change', $event)" />
    <span class="switch-track" aria-hidden="true"><span class="switch-knob"><i></i></span></span>
  </span>
</template>
<style scoped>
.motion-switch{position:relative;display:inline-grid;place-items:center;flex:none;width:44px;height:44px;vertical-align:middle}
.motion-switch>input{position:absolute;inset:0;box-sizing:border-box;width:44px!important;height:44px!important;margin:0!important;opacity:0;cursor:pointer;z-index:1}
.switch-track{display:block;box-sizing:border-box;width:44px;height:26px;border:1px solid #b6c2c8;border-radius:15px;background:#dce3e7;box-shadow:inset 0 1px 3px #26344718;transition:background-color 220ms,border-color 220ms;pointer-events:none}
.switch-knob{display:block;width:20px;height:20px;margin:2px;transform:translateX(0);transition:transform 360ms cubic-bezier(.2,.9,.25,1)}
.switch-knob i{display:block;width:20px;height:20px;border-radius:50%;background:#fff;box-shadow:0 1px 2px #26344725,0 3px 7px #26344718}
input:checked+.switch-track{background:var(--assistant-accent,#245bba);border-color:var(--assistant-accent,#245bba)}
input:checked+.switch-track .switch-knob{transform:translateX(18px)}
.touched input:checked+.switch-track i{animation:switch-on 360ms ease-out}
.touched input:not(:checked)+.switch-track i{animation:switch-off 360ms ease-out}
@keyframes switch-on{0%,100%{transform:scaleX(1)}45%{transform:scaleX(1.25)}}
@keyframes switch-off{0%,100%{transform:scaleX(1)}45%{transform:scaleX(1.25)}}
input:focus-visible+.switch-track{outline:2px solid var(--assistant-accent,#245bba);outline-offset:4px}
input:disabled+.switch-track{opacity:.5}input:disabled{cursor:not-allowed}
@media(prefers-reduced-motion:reduce){.switch-track,.switch-knob{transition:none}.touched .switch-knob i{animation:none!important}}
@media(forced-colors:active){.switch-track{background:Canvas;border-color:ButtonText}input:checked+.switch-track{background:Highlight}.switch-knob i{background:ButtonText}input:checked+.switch-track i{background:HighlightText}}
</style>
