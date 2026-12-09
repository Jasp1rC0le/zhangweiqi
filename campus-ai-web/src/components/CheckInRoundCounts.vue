<script setup>
defineProps({
  signed: { type: Number, default: null },
  onTime: { type: Number, required: true },
  pending: { type: Number, required: true },
})
</script>

<template>
  <dl class="round-counts">
    <div class="round-count is-current">
      <dt>本轮签到</dt>
      <dd v-if="signed !== null">{{ signed }} <span>人</span></dd>
      <dd v-else class="round-count-unavailable">未记录</dd>
    </div>
    <div class="round-count">
      <dt>本课按时</dt>
      <dd>{{ onTime }} <span>人</span></dd>
    </div>
    <div class="round-count">
      <dt>待点名</dt>
      <dd>{{ pending }} <span>人</span></dd>
    </div>
  </dl>
</template>

<style scoped>
.round-counts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: .3rem;
  min-inline-size: 0;
  margin: 0;
}
.round-count {
  min-inline-size: 0;
  padding: .36rem .48rem;
}
.round-count.is-current {
  border-radius: .55rem;
  background: var(--check-wash);
}
dt { color: var(--check-muted); font-size: .78rem; line-height: 1.4; }
dd {
  margin: .18rem 0 0;
  color: var(--check-ink);
  font-size: 1.28rem;
  font-variant-numeric: tabular-nums;
  font-weight: 650;
  overflow-wrap: anywhere;
}
dd span { color: var(--check-muted); font-size: .72rem; font-weight: 400; }
.round-count-unavailable { color: var(--check-muted); font-size: .86rem; font-weight: 500; }
</style>
