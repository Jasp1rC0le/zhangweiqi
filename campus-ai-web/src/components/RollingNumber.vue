<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
const props=defineProps({value:{type:Number,required:true},disabled:Boolean})
const shown=ref(props.value),moving=ref(false)
let frame=null
const media=window.matchMedia('(prefers-reduced-motion: reduce)')
const format=value=>Number.isFinite(value)?Math.round(value).toLocaleString('zh-CN'):'—'
const final=computed(()=>format(props.value))
function stop(){if(frame!==null)cancelAnimationFrame(frame);frame=null;moving.value=false}
watch(()=>[props.value,props.disabled],([value,disabled])=>{
 const previous=shown.value;stop()
 if(disabled||!Number.isFinite(value)||!Number.isFinite(previous)||value===previous||media.matches){shown.value=value;return}
 const start=performance.now();moving.value=true
 function tick(now){const t=Math.min(1,(now-start)/480);shown.value=previous+(value-previous)*(1-(1-t)**3);if(t<1)frame=requestAnimationFrame(tick);else{shown.value=value;frame=null;moving.value=false}}
 frame=requestAnimationFrame(tick)
})
function settle(){if(media.matches||document.hidden){stop();shown.value=props.value}}
onMounted(()=>{media.addEventListener?.('change',settle);document.addEventListener('visibilitychange',settle)})
onBeforeUnmount(()=>{stop();media.removeEventListener?.('change',settle);document.removeEventListener('visibilitychange',settle)})
</script>
<template><span class="rolling-number"><span :class="{'rolling-final-hidden':moving}">{{final}}</span><span v-if="moving" class="rolling-paint" aria-hidden="true">{{format(shown)}}</span></span></template>
<style scoped>
.rolling-number{display:inline-grid;position:relative;font-variant-numeric:tabular-nums;white-space:nowrap;min-width:1ch}.rolling-number>span{grid-area:1/1}.rolling-final-hidden{opacity:0}.rolling-paint{position:absolute;inset:0;text-align:inherit;pointer-events:none}
</style>
