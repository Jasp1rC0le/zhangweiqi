<script setup>
import { computed } from 'vue'
import { addDays } from '@/utils/timetable'

const props = defineProps({ entries: { type: Array, default: () => [] }, monday: String, today: String, selectedDay: String, total: Number, page: { type: Number, default: 0 }, size: { type: Number, default: 50 }, disabled: Boolean, dateDisabled: Boolean, pending: Boolean, partialDay: Boolean, view: String })
const emit = defineEmits(['open', 'day'])
const days = computed(() => ['周一', '周二', '周三', '周四', '周五', '周六', '周日'].map((label, index) => {
  const date = addDays(props.monday, index)
  const entries = props.entries.filter(entry => entry.date === date)
    .sort((a, b) => a.startTime.localeCompare(b.startTime) || a.name.localeCompare(b.name, 'zh-CN'))
  return { date, label, entries }
}))
const agenda = computed(() => days.value.filter(day => day.entries.length && (!props.selectedDay || day.date === props.selectedDay)))
const heading = computed(() => props.selectedDay
  ? `${days.value.find(day => day.date === props.selectedDay)?.label || ''}课程`
  : props.view === 'SECRETARY' ? '学院课程总览' : '班级课程总览')
const emptyMessage = computed(() => {
  if (!props.selectedDay) return '本周暂无已发布课程'
  if (props.pending) return '正在读取当天课程…'
  return props.partialDay ? '本页无当天课程' : '当天暂无课程'
})
</script>
<template><section class="college-agenda" :aria-label="selectedDay ? '负责范围单日课程' : '负责范围全部课程'" :aria-busy="pending">
 <div v-if="selectedDay" class="agenda-date-tabs" role="group" aria-label="按星期查看">
  <button v-for="day in days" :key="day.date" type="button" :aria-label="`${day.date} ${day.label}`" :aria-pressed="selectedDay === day.date" :aria-current="day.date === today ? 'date' : undefined" :disabled="dateDisabled" @click="emit('day', day.date)">
   <strong>{{ day.label }}</strong><time :datetime="day.date">{{ day.date.slice(5).replace('-', '/') }}</time>
  </button>
 </div>
 <header><div><h2>{{ heading }}</h2><span v-if="!selectedDay">{{total}} 节课<template v-if="total>size"> · 当前 {{page*size+1}}–{{Math.min((page+1)*size,total)}} 节</template></span></div><span class="agenda-key">时间 · 课程 · 班级 · 教师</span></header>
 <p v-if="!agenda.length" class="agenda-empty">{{ emptyMessage }}</p>
 <section v-for="day in agenda" :key="day.date" class="agenda-day" :class="{'agenda-day-only': selectedDay}"><h3 v-if="!selectedDay"><button type="button" :aria-label="`${day.date} ${day.label}`" :disabled="dateDisabled" @click="emit('day', day.date)"><strong>{{day.label}}</strong><time :datetime="day.date">{{day.date.slice(5).replace('-','/')}}</time></button><span>{{day.entries.length}} 节</span></h3>
  <ul><li v-for="entry in day.entries" :key="entry.id"><button :disabled="disabled" @click="emit('open',entry)">
   <time class="agenda-time">{{entry.startTime}}<small>{{entry.endTime}}</small></time>
   <span class="agenda-course"><strong>{{entry.name}}</strong><small>{{entry.className||'班级待核对'}}</small></span>
   <span class="agenda-place"><strong>{{entry.room||'教室待补充'}}</strong><small>{{entry.teacher||'教师待关联'}}</small></span>
   <span class="agenda-status" :class="{'has-absence':entry.counts?.absent}">{{entry.cancelled?'已取消':entry.counts?.absent?`缺勤 ${entry.counts.absent}`:entry.counts?.unknown?'待点名':'已点名'}}<span aria-hidden="true"> ↗</span></span>
  </button></li></ul>
 </section>
</section></template>
<style scoped>
.agenda-date-tabs{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:4px;margin-bottom:18px;font-variant-numeric:tabular-nums}
.agenda-date-tabs button,.agenda-day h3 button{display:grid;justify-items:center;align-content:center;gap:3px;min-height:48px;min-width:0;padding:4px;border:0;border-radius:10px;background:transparent;color:inherit;font:inherit;cursor:pointer}
.agenda-date-tabs button{padding-inline:0;font-size:12px;line-height:1.4;white-space:nowrap}
.agenda-date-tabs time{font-size:11px;color:var(--assistant-muted,#5b656d)}
.agenda-date-tabs button[aria-current='date'] strong{text-decoration:underline;text-underline-offset:3px}
.agenda-date-tabs button[aria-pressed='true']{background:var(--assistant-ink,#263645);color:var(--assistant-surface,#fff)}
.agenda-date-tabs button[aria-pressed='true'] time{color:inherit}
.agenda-date-tabs button:focus-visible,.agenda-day h3 button:focus-visible{outline:2px solid var(--assistant-accent,#087f7b);outline-offset:-2px}
.agenda-date-tabs button[aria-pressed='true']:focus-visible{outline-color:currentColor}
.agenda-date-tabs button:disabled,.agenda-day h3 button:disabled{cursor:default;opacity:.65}
.college-agenda{margin-top:30px;min-width:0}.college-agenda>header{display:flex;align-items:center;justify-content:space-between;gap:16px;margin-bottom:22px}.college-agenda h2{font-size:22px;font-weight:600;margin:0 0 8px;color:var(--cinema-ink);letter-spacing:-.02em}.college-agenda>header span{font-size:12px;color:var(--cinema-muted)}.agenda-day{display:grid;grid-template-columns:100px minmax(0,1fr);gap:20px;padding:22px 0;border-top:1px solid var(--cinema-line)}.agenda-day h3{margin:2px 0;display:flex;flex-direction:column;gap:6px}.agenda-day h3 strong{font-size:17px;font-weight:600}.agenda-day h3 time{font-size:13px;font-weight:400;color:var(--cinema-muted)}.agenda-day h3>span{font-size:11px;color:var(--cinema-muted);font-weight:400;margin-top:6px}.agenda-day ul{padding:0;margin:0;list-style:none;display:grid;gap:10px}.agenda-day li{min-width:0}.agenda-day button{width:100%;display:grid;grid-template-columns:64px minmax(0,1.5fr) minmax(0,1fr) auto;align-items:center;gap:18px;text-align:left;min-height:92px;padding:16px 20px;border:1px solid #e4d8c2;border-radius:16px;background:linear-gradient(130deg,#fffdf8,#fcf7eb);color:var(--cinema-ink);box-shadow:var(--warm-shadow);font:inherit;cursor:pointer}.agenda-time{font-size:16px;font-weight:600;font-variant-numeric:tabular-nums}.agenda-day button small{display:block;font-size:12px;font-weight:400;color:var(--cinema-muted);margin-top:6px;line-height:1.6;overflow-wrap:anywhere}.agenda-course strong{font-size:16px;font-weight:550;line-height:1.5}.agenda-place strong{font-size:13px;font-weight:400;line-height:1.6}.agenda-status{font-size:12px;white-space:nowrap;color:var(--cinema-accent)}.agenda-status.has-absence{color:var(--cinema-danger)}.agenda-empty{min-height:100px;align-content:center;text-align:center;color:var(--cinema-muted);font-size:14px}.agenda-day button:focus-visible{outline:2px solid var(--cinema-accent);outline-offset:3px}.agenda-day button:disabled{cursor:progress;opacity:.75}@media(max-width:760px){.college-agenda>header{margin-bottom:16px}.agenda-key{display:none}.agenda-day{grid-template-columns:minmax(0,1fr);gap:12px;padding:18px 0}.agenda-day h3{flex-direction:row;align-items:center;gap:10px}.agenda-day h3>span{margin:0 0 0 auto}.agenda-day button{grid-template-columns:52px minmax(0,1fr);gap:4px 12px;padding:14px}.agenda-time{grid-row:1/3;align-self:start;margin-top:2px;font-size:14px}.agenda-course strong{font-size:15px}.agenda-place{grid-column:2}.agenda-place strong{font-size:12px}.agenda-place small{display:inline;margin:0 0 0 8px}.agenda-status{grid-column:2;margin-top:6px}.agenda-day button .agenda-time small{font-size:11px}}
.agenda-day.agenda-day-only{grid-template-columns:minmax(0,1fr);padding-top:0;border-top:0}
.agenda-day h3 button{width:max-content;grid-template-columns:auto;justify-items:start;gap:3px;padding:4px 8px;margin-inline-start:-8px;box-shadow:none}
@media(hover:hover){.agenda-date-tabs button[aria-pressed='false']:hover,.agenda-day h3 button:hover{background:var(--assistant-soft,#e9eff4)}}
@media(max-width:760px){.agenda-day h3 button{grid-template-columns:auto auto;align-items:center;gap:8px}}
@media(forced-colors:active){.agenda-date-tabs button[aria-pressed='true']{forced-color-adjust:none;background:Highlight;color:HighlightText}}
</style>
