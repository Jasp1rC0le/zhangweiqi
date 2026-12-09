<script setup>
defineProps({ open: Boolean })
</script>
<template><span class="menu-morph" :class="{open}" aria-hidden="true"><i></i><i></i><i></i></span></template>
<style scoped>
.menu-morph{position:relative;display:inline-block;flex:none;width:22px;height:22px}.menu-morph i{position:absolute;left:2px;top:10px;width:18px;height:1.6px;border-radius:2px;background:currentColor;transition:transform 260ms cubic-bezier(.22,.8,.24,1),opacity 130ms ease}.menu-morph i:first-child{transform:translateY(-6px)}.menu-morph i:last-child{transform:translateY(6px)}.menu-morph.open i:first-child{transform:rotate(45deg)}.menu-morph.open i:nth-child(2){opacity:0;transform:scaleX(.3)}.menu-morph.open i:last-child{transform:rotate(-45deg)}@media(prefers-reduced-motion:reduce){.menu-morph i{transition:none}}
</style>
