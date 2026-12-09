<script setup>
import { onBeforeUnmount } from 'vue'
const props=defineProps({expanded:Boolean,dismissLocked:Boolean})
const emit=defineEmits(['update:expanded','drag','close'])
let gesture=null,suppressClick=false
function reset(){gesture=null;emit('drag',null)}
function down(event){
 if(event.button!==0||event.isPrimary===false)return
 const height=event.currentTarget.closest('.el-dialog')?.getBoundingClientRect().height
 if(!height)return
 suppressClick=false;gesture={id:event.pointerId,y:event.clientY,height,expanded:props.expanded}
 event.currentTarget.setPointerCapture(event.pointerId)
}
function move(event){
 if(!gesture||event.pointerId!==gesture.id)return
 const delta=event.clientY-gesture.y
 if(Math.abs(delta)>8)suppressClick=true
 const viewport=window.visualViewport?.height||window.innerHeight
 emit('drag',Math.max(180,Math.min(viewport*.92,gesture.height-delta)))
}
function up(event){
 if(!gesture||event.pointerId!==gesture.id)return
 const state=gesture,delta=event.clientY-state.y;reset()
 if(delta < -55)emit('update:expanded',true)
 else if(delta>80){
  if(state.expanded)emit('update:expanded',false)
  else if(!props.dismissLocked)emit('close')
 }
}
function click(event){if(suppressClick&&event.detail!==0){suppressClick=false;return}suppressClick=false;emit('update:expanded',!props.expanded)}
onBeforeUnmount(()=>{gesture=null})
</script>
<template>
  <button type="button" class="sheet-handle" data-motion-static
    :aria-expanded="expanded" :aria-label="expanded ? '收起为课程预览' : '展开课程详情'" aria-keyshortcuts="ArrowUp ArrowDown"
    @pointerdown="down" @pointermove="move" @pointerup="up" @pointercancel="reset" @lostpointercapture="reset"
    @click="click" @keydown.up.prevent="$emit('update:expanded',true)" @keydown.down.prevent="$emit('update:expanded',false)">
    <span aria-hidden="true"></span>
  </button>
</template>
<style scoped>
.sheet-handle{display:none}@media(max-width:600px){.sheet-handle{display:grid;place-items:center;box-sizing:border-box;width:100%;height:44px;min-height:44px;margin:0;padding:0;border:0;background:transparent;color:var(--assistant-muted,#627082);touch-action:none;-webkit-user-select:none;user-select:none;cursor:ns-resize;flex:none}.sheet-handle>span{width:36px;height:4px;border-radius:3px;background:currentColor;opacity:.4}.sheet-handle:focus-visible{outline:2px solid var(--assistant-accent,#795438);outline-offset:-5px;border-radius:16px}}
</style>
