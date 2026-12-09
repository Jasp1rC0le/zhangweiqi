<script setup>
import { onMounted, onBeforeUnmount, ref, watch } from 'vue'
import CampMark from '@/components/CampMark.vue'
import { createCampusCinema } from '@/utils/campusCinema'
import cinemaStill from '@/assets/campus-cinema-still.webp'

const props = defineProps({ active: Boolean, progress: { type: Number, default: 0 }, reduced: Boolean, compact: Boolean })
const canvas = ref(), host = ref(), ready = ref(false)
const requestStill = ref(false), stillLoaded = ref(false)
let scene, sizeObserver, visibilityObserver, frame, setupTimer, bounds
let visible = false, attempted = false, disposed = false

function render() {
  if (disposed || !props.active || !visible || !bounds?.width || !bounds.height) return
  if (!scene) {
    if (attempted || setupTimer != null) return
    setupTimer = window.setTimeout(() => {
      setupTimer = undefined
      if (disposed || !props.active || !visible) return
      attempted = true
      scene = createCampusCinema(canvas.value)
      if (!scene) requestStill.value = true
      render()
    }, 100)
    return
  }
  if (frame != null) return
  frame = requestAnimationFrame(() => {
    frame = undefined
    if (!props.active || !visible || !scene) return
    scene.draw({ progress: props.progress, width: bounds.width, height: bounds.height, reduced: props.reduced, compact: props.compact })
    ready.value = true
  })
}
function lost(event) {
  event.preventDefault()
  scene = undefined
  ready.value = false
  requestStill.value = true
}
function restore() {
  attempted = false
  render()
}
watch(() => [props.active, props.progress, props.reduced, props.compact], render)
onMounted(() => {
  sizeObserver = new ResizeObserver(([entry]) => { bounds = entry.contentRect; render() })
  sizeObserver.observe(host.value)
  visibilityObserver = new IntersectionObserver(([entry]) => { visible = entry.isIntersecting; render() })
  visibilityObserver.observe(host.value)
})
onBeforeUnmount(() => {
  disposed = true
  window.clearTimeout(setupTimer)
  if (frame != null) cancelAnimationFrame(frame)
  sizeObserver?.disconnect()
  visibilityObserver?.disconnect()
  scene?.dispose()
})
</script>
<template>
 <div ref="host" class="campus-cinema" :data-renderer="ready ? 'webgl' : stillLoaded ? 'static' : 'vector'" role="img" aria-label="Campthink 立体金属标志">
  <canvas ref="canvas" aria-hidden="true" :class="{'scene-ready':ready}" @webglcontextlost="lost" @webglcontextrestored="restore"></canvas>
  <img v-if="requestStill && !ready" :src="cinemaStill" class="cinema-still" :class="{'still-ready':stillLoaded}" width="780" height="860" alt="" aria-hidden="true" decoding="async" fetchpriority="low" @load="stillLoaded = true" @error="stillLoaded = false" />
  <div v-if="!ready && !stillLoaded" class="cinema-fallback" aria-hidden="true"><CampMark/><span></span></div>
 </div>
</template>
<style scoped>
.campus-cinema {
  --metal-face: #9ab9ed;
  --metal-bevel: #c6d9f2;
  --metal-side: #49638c;
  --metal-base: #1c2539;
  --metal-rim: #b38c64ba;
  --metal-key-glow: #92b8ff66;
  --metal-warm-glow: #dba57561;
  --metal-floor: #283b5d;
  --metal-shadow: #050a16b3;
  position: relative;
  width: 100%;
  height: 100%;
  pointer-events: none;
}
.campus-cinema canvas{display:block;width:100%;height:100%;opacity:0}
.campus-cinema canvas.scene-ready{opacity:1}
.cinema-still { position:absolute; inset:0; width:100%; height:100%; object-fit:contain; opacity:0; }
.cinema-still.still-ready { opacity:1; }
.cinema-fallback {
  position: absolute;
  inset: 8% 9%;
  display: grid;
  place-items: center;
  perspective: 900px;
}
.cinema-fallback svg {
  z-index: 1;
  width: min(62%, 48vh, 370px);
  height: auto;
  color: var(--metal-face);
  transform: translateY(-10%) rotateY(-22deg) rotateZ(-8deg);
  filter: drop-shadow(2px 1px 0 var(--metal-bevel))
          drop-shadow(7px 5px 0 var(--metal-side))
          drop-shadow(3px 3px 0 var(--metal-base))
          drop-shadow(12px 19px 15px var(--metal-shadow));
}
.cinema-fallback span {
  position: absolute;
  bottom: -1%;
  width: min(87%, 620px);
  height: 35%;
  border: 1px solid var(--metal-rim);
  border-radius: 50%;
  transform: rotateX(66deg) rotateZ(-10deg);
  background: radial-gradient(ellipse at 52% 45%, var(--metal-shadow), transparent 50%),
              radial-gradient(ellipse at 21% 13%, var(--metal-key-glow), transparent 53%),
              radial-gradient(ellipse at 84% 89%, var(--metal-warm-glow), transparent 54%),
              var(--metal-floor);
  box-shadow: 0 7px 0 var(--metal-side), 0 9px 0 var(--metal-rim), 0 18px 0 var(--metal-base), 0 30px 42px var(--metal-shadow);
}
@media (max-width: 760px) {
  .cinema-fallback { inset: 3% 7% 4%; }
  .cinema-fallback svg { width: min(65%, 34vh, 310px); transform: translateY(-8%) rotateY(-21deg) rotateZ(-8deg); }
}
</style>
