<script setup>
import NavigationIcon from '@/components/NavigationIcon.vue'
</script>

<template>
  <div class="life-scene" role="img" aria-label="请假流程示意，学生提交，辅导员审批，学生和任课教师同步结果">
    <div class="scene-request">
      <div class="scene-role"><span class="scene-avatar">学</span><span>学生<small>发起请假</small></span></div>
      <div class="scene-paper"><NavigationIcon name="updates" /><strong>课程请假</strong><span>课程 · 假别 · 原因</span></div>
    </div>
    <span class="scene-connector" aria-hidden="true"></span>
    <div class="scene-review">
      <div class="scene-role"><span class="scene-avatar">辅</span><span>所属辅导员<small>审核申请</small></span></div>
      <div class="scene-decision"><NavigationIcon name="attendance" /><span>审批结果</span><strong>已批准</strong></div>
    </div>
    <div class="scene-receipt"><span class="receipt-dot" aria-hidden="true"></span><strong>考勤已同步</strong><span>学生与任课教师可查看</span></div>
    <p class="scene-caption">请假流程示意</p>
  </div>
</template>

<style scoped>
.life-scene {
  position:relative; min-height:530px; overflow:hidden; isolation:isolate;
  background:radial-gradient(ellipse at 25% 10%,#e0ebf7,transparent 65%),#eaf0ee;
  color:#243c40; perspective:1000px;
}
.life-scene::before {
  content:''; position:absolute; width:72%; aspect-ratio:1; border-radius:50%;
  inset:9% auto auto 14%; border:1px solid #fff9; box-shadow:0 0 0 36px #ffffff25,0 0 0 72px #ffffff18;
  pointer-events:none;
}
.scene-request,.scene-review {
  position:absolute; box-sizing:border-box; width:58%; padding:22px;
  border:1px solid #ffffffda; border-radius:22px; background:linear-gradient(140deg,#ffffff,#f8faf9);
  box-shadow:0 2px 3px #1c394b08,0 24px 48px -24px #183b5048; backface-visibility:hidden;
}
.scene-request { top:10%;left:9%;transform:rotateY(8deg) rotateZ(-5deg); }
.scene-review { top:43%;right:8%;transform:translateZ(24px) rotateY(-5deg) rotateZ(3deg); }
.scene-role { display:flex;align-items:center;gap:12px;font-size:14px;font-weight:600; }
.scene-role small { display:block;margin-top:3px;font-size:11px;font-weight:400;color:#697b7c; }
.scene-avatar { display:grid;place-items:center;width:40px;height:40px;border-radius:13px;background:#e6ecfb;color:#3960a7; }
.scene-review .scene-avatar { background:#e3f0eb;color:#247965; }
.scene-paper { margin-top:20px;padding-top:16px;border-top:1px solid #e6ecea;display:grid;grid-template-columns:26px 1fr;gap:5px 10px; }
.scene-paper svg { width:23px;height:23px;grid-row:span 2;color:#557fb5; }
.scene-paper strong { font-size:15px;font-weight:600; }.scene-paper>span { font-size:11px;color:#6b7d80; }
.scene-connector { position:absolute;top:40%;left:32%;width:42%;height:13%;border-left:1px solid #819f98;border-bottom:1px solid #819f98;border-radius:0 0 0 24px; }
.scene-decision { display:flex;align-items:center;gap:8px;border-top:1px solid #e6ecea;padding-top:17px;margin-top:18px;font-size:12px; }
.scene-decision svg { width:20px;height:20px;color:#247965; }.scene-decision strong { margin-left:auto;padding:5px 9px;border-radius:7px;background:#e4f2eb;color:#237258;font-weight:500; }
.scene-receipt { position:absolute;bottom:14%;left:13%;display:grid;grid-template-columns:10px auto;align-items:center;gap:5px 10px;font-size:13px; }
.scene-receipt>span:last-child { grid-column:2;font-size:11px;color:#637c76; }.receipt-dot { width:7px;height:7px;border-radius:50%;background:#27836c;box-shadow:0 0 0 4px #27836c15; }
.scene-caption { position:absolute;bottom:24px;inset-inline:24px;text-align:center;font-size:11px;color:#617b78; }
@media(max-width:760px) {
  .life-scene { min-height:400px; }
  .scene-request,.scene-review { width:66%;padding:17px;border-radius:18px; }
  .scene-request { top:7%;left:7%; }.scene-review { top:46%;right:7%; }
  .scene-paper { margin-top:14px;padding-top:12px; }.scene-decision { margin-top:13px;padding-top:12px; }
  .scene-receipt { bottom:8%;left:11%; }.scene-caption { bottom:12px; }
}
@media(forced-colors:active) {
  .life-scene { background:Canvas;color:CanvasText; }
  .scene-request,.scene-review { background:Canvas;border-color:CanvasText;box-shadow:none; }
}
</style>
