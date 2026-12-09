<script setup>
import { onBeforeUnmount, onMounted, ref, watch, useId } from 'vue'
import NavigationIcon from '@/components/NavigationIcon.vue'
import { createDepthMotion } from '@/utils/depthMotion'

const props = defineProps({ active: Boolean })
const stage = ref(), camera = ref()
const shade = `camp-depth-${useId()}`
const shapes = [
  [[4,13],[21,3],[21,14],[14,18],[14,28],[4,34]],
  [[36,27],[19,37],[19,26],[26,22],[26,12],[36,6]],
]
const walls = shapes.flatMap((polygon, shape) => polygon.map(([x,y], index) => {
  const next = polygon[(index + 1) % polygon.length], dx = next[0] - x, dy = next[1] - y
  return { key: `${shape}-${index}`, style: {
    width: `${Math.hypot(dx,dy)*8}px`,
    transform: `translate3d(${x*8}px,${y*8}px,0) rotateZ(${Math.atan2(dy,dx)*180/Math.PI}deg) rotateX(90deg)`,
    background: dy > 0 ? '#174988' : dx > 0 ? '#337ed0' : '#103660',
  } }
}))
let motion, preference
const allowed = () => props.active && preference?.matches && !navigator.connection?.saveData
function reset() { if (!allowed()) motion?.reset(false) }
function move(event) { if (event.pointerType !== 'touch') motion?.move(event.clientX,event.clientY) }
watch(() => props.active, reset, { flush: 'sync' })
onMounted(() => {
  preference = window.matchMedia('(hover: hover) and (pointer: fine) and (prefers-reduced-motion: no-preference)')
  motion = createDepthMotion({ element: camera.value, bounds: () => stage.value.getBoundingClientRect(), enabled: allowed })
  preference.addEventListener('change', reset)
})
onBeforeUnmount(() => { preference?.removeEventListener('change', reset); motion?.dispose() })
</script>

<template>
  <div ref="stage" class="depth-scene" :class="{'depth-scene--active':active}" role="img" aria-label="Campthink立体标志与课表、考勤的功能示意" @pointermove="move" @pointerleave="motion?.reset()">
    <div ref="camera" class="depth-camera" aria-hidden="true">
      <span class="depth-contact-shadow"></span>
      <div class="depth-platform"><span></span></div>
      <div class="depth-object">
        <svg class="depth-mark-back" viewBox="0 0 40 40"><path d="M4 13 21 3v11l-7 4v10L4 34V13Zm32 14-17 10V26l7-4V12l10-6v21Z"/></svg>
        <span v-for="wall in walls" :key="wall.key" class="depth-mark-wall" :style="wall.style"></span>
        <svg class="depth-mark-face" viewBox="0 0 40 40">
          <defs><linearGradient :id="shade" x1="0" y1="0" x2="1" y2="1"><stop stop-color="#c8e5ff"/><stop offset=".3" stop-color="#579ced"/><stop offset=".7" stop-color="#2168c7"/><stop offset="1" stop-color="#123c80"/></linearGradient></defs>
          <path d="M4 13 21 3v11l-7 4v10L4 34V13Zm32 14-17 10V26l7-4V12l10-6v21Z" :fill="`url(#${shade})`" stroke="#7fb2ff" stroke-width=".12"/>
        </svg>
      </div>
      <div class="depth-vignette depth-vignette--calendar">
        <div class="depth-vignette-title"><NavigationIcon name="timetable"/><strong>我的课表</strong></div>
        <div class="depth-week-labels"><span>周一</span><span>周二</span><span>周三</span></div>
        <div class="depth-week-blocks"><i></i><i></i><i></i><i></i><i></i></div>
        <span class="depth-vignette-caption">把下一节课放在眼前</span>
      </div>
      <div class="depth-vignette depth-vignette--attendance">
        <div class="depth-vignette-title"><NavigationIcon name="attendance"/><strong>教学考勤</strong></div>
        <div class="depth-record"><span>按时到课</span><b>✓</b></div>
        <div class="depth-record depth-record--leave"><span>请假获批</span><b>已同步</b></div>
        <span class="depth-vignette-caption">每一课，都有记录</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.depth-scene{position:relative;width:100%;height:100%;min-height:300px;perspective:1200px;pointer-events:auto;touch-action:pan-y}
.depth-scene::before{position:absolute;inset:0 -12% 10%;content:'';background:radial-gradient(ellipse at 54% 43%,#b9d1ff4d,transparent 65%);pointer-events:none}
.depth-camera{--depth-x:0;--depth-y:0;position:absolute;inset:0;transform-style:preserve-3d;transform:translate3d(calc(var(--depth-x)*4px),calc(var(--depth-y)*3px),0)}
.depth-object{position:absolute;left:50%;top:36%;width:320px;height:320px;transform-style:preserve-3d;transform:translate(-50%,-50%) rotateX(18deg) rotateY(-24deg) rotateZ(-10deg)}
.depth-mark-face,.depth-mark-back{position:absolute;inset:0;width:320px;height:320px;overflow:visible}.depth-mark-face{transform:translateZ(24px)}.depth-mark-back{fill:#12375f;transform:translateZ(-.5px)}
.depth-mark-wall{position:absolute;left:0;top:0;height:24px;transform-origin:left top;backface-visibility:visible}
.depth-contact-shadow{position:absolute;left:50%;top:56%;width:260px;height:46px;border-radius:50%;background:#254f9b24;filter:blur(12px);transform:translate(-50%,0) rotateX(25deg)}
.depth-platform{position:absolute;left:50%;top:56%;width:290px;height:200px;border-radius:54px;transform:translate(-50%,-20%) rotateX(65deg) rotateZ(-24deg);transform-style:preserve-3d;background:linear-gradient(125deg,#fff 15%,#edf4ff 100%);box-shadow:inset 0 2px 1px #fff,0 18px 0 #d2e1f7,0 36px 42px -12px #234d952e}
.depth-platform span{position:absolute;inset:22px;border:1px solid #dbe7fb;border-radius:38px}
.depth-vignette{position:absolute;padding:16px;border:1px solid #ffffffd9;border-radius:18px;color:#243c61;background:linear-gradient(140deg,#fffffffb,#edf4fff5);box-shadow:var(--shadow-floating);transform-style:preserve-3d}
.depth-vignette--calendar{width:164px;left:-1%;top:19%;transform:translateZ(46px) rotateY(18deg) rotateZ(-9deg)}
.depth-vignette--attendance{width:178px;right:-2%;top:32%;transform:translateZ(62px) rotateY(-16deg) rotateZ(8deg)}
.depth-vignette-title{display:flex;gap:8px;align-items:center;font-size:12px}.depth-vignette-title svg{width:20px;height:20px;color:#0b62db}.depth-vignette-title strong{font-weight:600}
.depth-week-labels{display:grid;grid-template-columns:repeat(3,1fr);gap:5px;margin-top:15px;font-size:9px;color:#60738d;text-align:center}.depth-week-blocks{display:grid;grid-template-columns:repeat(3,1fr);grid-template-rows:25px 19px;gap:4px;margin:7px 0 10px}.depth-week-blocks i{border-radius:5px;background:#99bbf3}.depth-week-blocks i:first-child{grid-row:span 2;background:#5f92e9}.depth-week-blocks i:nth-child(3){background:#a6d4c4}.depth-week-blocks i:nth-child(4){background:#e5ba9c}.depth-week-blocks i:nth-child(5){background:#bdb5e5}.depth-vignette-caption{font-size:9px;color:#60738d;white-space:nowrap}
.depth-record{display:flex;align-items:center;justify-content:space-between;gap:10px;margin:16px 0 10px;padding-bottom:10px;border-bottom:1px solid #d9e7e0;font-size:11px;color:#324c48}
.depth-record b{font-weight:600;color:#17765d}
.depth-record--leave{margin-top:0;border:0}.depth-record--leave b{font-size:10px;color:#63716f}
@media(min-width:768px) and (prefers-reduced-motion:no-preference){.depth-scene--active .depth-object{animation:depth-unfold 850ms cubic-bezier(.22,1,.36,1) both}.depth-scene--active .depth-vignette--calendar{animation:depth-calendar-in 800ms 100ms cubic-bezier(.22,1,.36,1) both}.depth-scene--active .depth-vignette--attendance{animation:depth-attendance-in 800ms 180ms cubic-bezier(.22,1,.36,1) both}}
@keyframes depth-unfold{from{transform:translate(-50%,calc(-50% + 14px)) rotateX(12deg) rotateY(-15deg) rotateZ(-5deg) scale(.96)}to{transform:translate(-50%,-50%) rotateX(18deg) rotateY(-24deg) rotateZ(-10deg)}}
@keyframes depth-calendar-in{from{transform:translateZ(20px) translate(12px,16px) rotateY(12deg) rotateZ(-4deg)}to{transform:translateZ(46px) rotateY(18deg) rotateZ(-9deg)}}
@keyframes depth-attendance-in{from{transform:translateZ(25px) translate(-12px,14px) rotateY(-8deg) rotateZ(3deg)}to{transform:translateZ(62px) rotateY(-16deg) rotateZ(8deg)}}
/* A restrained touch-screen drift, without asking for sensor permission. */
@media (max-width:767px) and (prefers-reduced-motion:no-preference) {
 .depth-scene--active .depth-camera { animation:depth-mobile-drift 7s cubic-bezier(.45,0,.55,1) infinite; }
}
@keyframes depth-mobile-drift { 0%,100%{translate:0 0} 50%{translate:0 -5px} }
@media(max-width:1100px) and (min-width:768px){.depth-object{scale:.83}.depth-vignette--calendar{left:-3%;scale:.85}.depth-vignette--attendance{right:-3%;scale:.86}.depth-platform{scale:.85}}
@media(max-width:767px){
  .depth-scene{min-height:0;overflow:clip;perspective:800px}
  .depth-scene::before{inset:0}
  .depth-camera{transform:none}
  .depth-object{top:41%;scale:1;transform:translate(-50%,-50%) rotateX(14deg) rotateY(-20deg) rotateZ(-8deg) scale(.54)}
  .depth-platform{top:58%;width:180px;height:120px;border-radius:32px;transform:translate(-50%,-30%) rotateX(65deg) rotateZ(-20deg)}
  .depth-platform span{inset:14px;border-radius:22px}
  .depth-contact-shadow{top:58%;width:170px}
  .depth-vignette{box-sizing:border-box;padding:11px;border-radius:14px;scale:1;transform-style:flat}
  .depth-vignette--calendar{width:clamp(112px,32vw,132px);left:8px;top:auto;bottom:12px;transform:rotateZ(-5deg)}
  .depth-vignette--attendance{width:clamp(116px,33vw,138px);right:8px;top:auto;bottom:24px;transform:rotateZ(5deg)}
  .depth-vignette-caption{font-size:8px}
  .depth-vignette-title{font-size:11px;gap:6px}
  .depth-vignette-title svg{width:17px;height:17px}
  .depth-week-labels{margin-top:9px}
  .depth-week-blocks{grid-template-rows:18px 14px}
  .depth-record{margin:10px 0 8px;padding-bottom:8px;font-size:10px}
  .depth-record--leave{margin-top:0}
}
@media(prefers-reduced-motion:reduce){.depth-object,.depth-vignette{animation:none}.depth-camera{transform:none}}
</style>
