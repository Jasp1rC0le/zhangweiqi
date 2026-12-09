<script setup>
import { computed } from 'vue'
import { Clock } from '@element-plus/icons-vue'

const props = defineProps({
  totals: { type: Object, required: true },
  classCount: { type: Number, required: true },
  date: { type: String, required: true },
  openRound: Boolean,
  checkingCutoff: Boolean,
  emptyMessage: { type: String, required: true },
})
const attentionLabel = computed(() => props.openRound && !props.totals.unconfirmed ? '待打卡' : '待核实')
const attentionCount = computed(() => attentionLabel.value === '待打卡' ? props.totals.waiting : props.totals.unconfirmed)
const metrics = computed(() => [
  ['已打卡', props.totals.signed], ['已请假', props.totals.excused],
  props.openRound && props.totals.unconfirmed ? ['待打卡', props.totals.waiting] : ['已联系', props.totals.contacted],
])
</script>

<template>
  <section class="night-overview" aria-labelledby="night-scope-title" :class="{ 'night-overview-empty': !totals.rounds }">
    <header>
      <h2 id="night-scope-title">打卡概况</h2>
      <span><time :datetime="date">{{ date }}</time> · {{ classCount }} 个授权班级<span v-if="totals.rounds"> · 名单 {{ totals.expected }} 人</span></span>
    </header>
    <template v-if="totals.rounds">
      <dl class="overview-measures">
        <div class="attention" :data-status="attentionLabel"><dt>{{ attentionLabel }}</dt><dd>{{ checkingCutoff ? '—' : attentionCount }}<small>人</small></dd></div>
        <div v-for="[label, value] in metrics" :key="label"><dt>{{ label }}</dt><dd>{{ value }}<small>人</small></dd></div>
      </dl>
      <p v-if="checkingCutoff" role="status">正在核对截止时的名单</p>
      <p v-if="totals.includesPreviousDate">包含跨零点轮次，班级名单内标明实际日期。</p>
    </template>
    <p v-else class="empty-window"><Clock aria-hidden="true" /><span>{{ classCount ? emptyMessage : '当前没有已授权的班级' }}</span></p>
  </section>
</template>

<style scoped>
.night-overview { margin: 0 0 18px; padding: 20px 24px; color: var(--page-ink); background: linear-gradient(110deg, var(--page-soft, #e9f0fd) 0%, var(--page-raised, #fff) 62%); border: 1px solid var(--night-line); border-radius: 17px; }
header { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 5px 16px; }
h2, p, dl, dd { margin: 0; }
h2 { font-size: 1rem; line-height: 1.45; font-weight: 680; }
header > span, dt, p { font-size: .83rem; color: var(--page-muted); line-height: 1.5; }
.overview-measures { display: grid; grid-template-columns: 1.25fr repeat(3, minmax(0, 1fr)); gap: 12px; align-items: end; margin-top: 17px; }
.overview-measures > div:not(:first-child) { padding-inline-start: 16px; border-inline-start: 1px solid var(--night-line); }
dd { margin-top: 4px; font-size: 1.68rem; font-weight: 650; line-height: 1.18; font-variant-numeric: tabular-nums; }
dd small { margin-inline-start: 4px; font-size: .75rem; font-weight: 500; color: var(--page-muted); }
.attention dd { font-size: 2.18rem; color: var(--night-deep); }
.attention[data-status='待核实'] dd { color: #b26a00; }
p:not(.empty-window) { margin-top: 10px; }
.empty-window { display: flex; align-items: center; gap: 10px; margin-top: 15px; color: var(--night-deep); font-size: 1rem; font-weight: 560; }
.empty-window svg { flex: none; width: 18px; height: 18px; }
@container night-shell (max-width: 32rem) {
  .night-overview { padding: 16px; margin-bottom: 12px; }
  .overview-measures { grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 5px; }
  .overview-measures > div:not(:first-child) { padding-inline-start: 8px; }
  dd, .attention dd { font-size: 1.48rem; }
}
@container night-shell (max-width: 19rem) {
  .overview-measures { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
  .overview-measures > div:nth-child(3) { border: 0; padding: 0; }
}
</style>

