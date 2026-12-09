<script setup>
import { computed } from 'vue'
import { scheduleDateLabel } from '@/utils/scheduleDisplay'
import { rememberAttendanceQuery } from '@/utils/attendanceAnswerHandoff'
import { attendanceHourReport, attendanceCourseHoursText } from '@/utils/attendanceHourReport'

const props = defineProps({ facts: { type: Object, required: true }, query: Object, owner:String, showLink:{type:Boolean,default:true} })
const facts = computed(() => props.facts)
const kind = computed(() => facts.value.type || 'ATTENDANCE')
const hourReport = computed(() => attendanceHourReport(facts.value, props.query))
const reportPreview = computed(() => hourReport.value ? (facts.value.report?.items || []).slice(0,3) : [])
const personal = computed(() => facts.value.view === 'STUDENT')
const attendanceUnit = computed(() => personal.value?'节':facts.value.unit==='人数（去重）'?'人':'人次')
const selectedScope = computed(() => [...new Set(['class','student','teacher','course'].map(key=>facts.value.filters?.[key]).filter(Boolean))].join(' · '))
const badgeUnit = computed(() => kind.value==='ABSENCE_WARNINGS'?'课时':kind.value==='LEAVE_REQUESTS'?'人':attendanceUnit.value)
const dateLabel = computed(() => {
  const { from, to } = facts.value
  return from === to ? scheduleDateLabel(from) : [from, to].map(date => scheduleDateLabel(date, false)).filter(Boolean).join(' — ')
})
const leaveMetrics = [
  ['approved', '已获批', 'green'], ['pending', '待审批', 'amber'], ['rejected', '已驳回', 'rose'],
]
const marks = {
  ABSENT: ['absent', '缺勤', 'rose'],
  LATE: ['late', '迟到', 'amber'],
  EARLY_LEAVE: ['early_leave', '早退', 'amber'],
  EXCUSED: ['excused', '获批请假', 'violet'],
  UNKNOWN: ['unmarked', '未点名', 'amber'],
  ON_TIME: ['on_time', '按时到课', 'green'],
}
const directories = {
  STUDENTS: ['students', '名学生'], CLASSES: ['classes', '个班级'],
  TEACHERS: ['teacher_archives', '份任课档案'], LESSONS: ['courses', '个教学班课程'],
}
const leaveCounts = computed(() => leaveMetrics.map(([key, label, tone]) => ({ label, tone, value: facts.value.leaveCounts?.[key] }))
  .filter(stat => typeof stat.value === 'number' && (stat.value > 0 || stat.tone !== 'rose')))
const conclusion = computed(() => {
  const data = facts.value
  const stats = data.summary || {}
  if (kind.value==='ABSENCE_WARNINGS') return { count:data.warning.missedHours, text:'课时已登记旷课', tone:'rose' }
  if (hourReport.value && personal.value) {
    if (hourReport.value.ratioUnverified) return { text:'你的课程课时待核对', tone:'amber' }
    return { text:hourReport.value.count?'你的课程符合查询条件':'暂无课程达到所查条件',tone:hourReport.value.count?'rose':'blue' }
  }
  if (hourReport.value?.ratioUnverified) return hourReport.value.count > 0
    ? { count:hourReport.value.count, text:`人待核对${hourReport.value.leave?'请假':'旷课'}比例`, tone:hourReport.value.leave?'violet':'rose' }
    : { text:`${hourReport.value.leave?'请假':'旷课'}比例暂不能确认`, tone:hourReport.value.leave?'violet':'blue' }
  if (hourReport.value) return hourReport.value.count > 0
    ? { count:hourReport.value.count, text:`人符合${hourReport.value.leave?'请假':'旷课'}筛选`, tone:hourReport.value.leave?'violet':'rose' }
    : { text:hourReport.value.count===0?'暂无符合条件的学生':'课时条件查询', tone:hourReport.value.leave?'violet':'blue' }
  if (data.headline) return { text:data.headline, tone:'blue' }
  if (kind.value === 'LEAVE_REQUESTS') {
    const type = data.requestKind === 'LEAVE_CANCEL' ? '销假' : {SICK:'病假',PERSONAL:'事假',OFFICIAL:'公假',UNSPECIFIED:'未分类请假'}[props.query?.leaveType] || '请假'
    if (data.scheduledLessons === 0) return { text: '这段时间没有匹配的正式课程', tone: 'violet' }
    const state = props.query?.requestState
    if (state && state !== 'ALL') {
      const outcome = { APPROVED:'已获批', PENDING:'待审批', REJECTED:'已驳回' }[state]
      return data.studentsTotal ? { count:data.studentsTotal, text:`人${type}${outcome}`, tone:'violet' }
        : { text:`暂无${outcome}的${type}记录`, tone:'violet' }
    }
    return data.studentsTotal ? { count:data.studentsTotal, text:`人提交${type}`, tone:'violet' }
      : { text:`暂无${type}申请`, tone:'violet' }
  }
  if (kind.value === 'CALENDAR') return data.rowTotal ? { count:data.rowTotal, text:'次课', tone:'blue' }
    : { text:'这段时间没有匹配的正式课程', tone:'blue' }
  if (kind.value === 'DIRECTORY') {
    const [key, unit] = directories[props.query?.grouping] || directories.STUDENTS
    return stats[key] ? { count:stats[key], text:unit, tone:'blue' } : { text:'这段时间没有匹配的资料', tone:'blue' }
  }
  if (!stats.expected) return { text:'这段时间暂无已开课考勤', tone:'blue' }
  const metric = marks[props.query?.metric]
  if (!stats.marked && props.query?.metric!=='UNKNOWN') return { count:stats.expected, text:attendanceUnit.value+'待点名', tone:'amber' }
  if (personal.value && props.query?.metric==='ABSENT' && !stats.absent) return { text:'暂无已确认缺勤', tone:'blue' }
  if (props.query?.metric==='ABSENCE_RATE') return { count:`${stats.absence_rate}%`, text:'缺勤率', tone:'rose' }
  if (metric) return { count:stats[metric[0]] || 0, text:attendanceUnit.value+metric[1], tone:metric[2] }
  return { count:stats.marked, text:attendanceUnit.value+'已点名', tone:'blue' }
})
const highlights = computed(() => {
  const data = facts.value
  const summary = data.headline && data.rows?.length ? data.rows[0] : data.summary
  if (kind.value==='ABSENCE_WARNINGS') {
    const reached=data.warning.reachedThresholds.at(-1), next=data.warning.nextThreshold
    return [{label:'已达提醒',tone:'rose',value:reached},{label:'下一档提醒',tone:'amber',value:next}].filter(item=>typeof item.value==='number')
  }
  if (kind.value === 'LEAVE_REQUESTS') return data.rowTotal && (!props.query?.requestState || props.query.requestState === 'ALL') ? leaveCounts.value : []
  if (kind.value !== 'ATTENDANCE' || !summary?.marked) return []
  if (data.metrics?.length > 1) return data.metrics.flatMap(metric => {
    if (metric === 'ABSENCE_RATE') return []
    const mark = marks[metric]
    return mark ? [{ label:mark[1], tone:mark[2], value:summary[mark[0]] }] : []
  })
  if (props.query?.metric && props.query.metric !== 'ALL') return props.query.metric!=='UNKNOWN'&&summary.unmarked>0
    ? [{label:'未点名',tone:'amber',value:summary.unmarked}] : []
  return [marks.ABSENT, marks.LATE, marks.EXCUSED, marks.UNKNOWN]
    .map(([key,label,tone])=>({label,tone,value:summary[key]})).filter(item=>item.value>0)
})
const destination = computed(() => {
  const data = facts.value
  const handoff=props.showLink && rememberAttendanceQuery(props.owner,data,props.query)
  if(handoff)return handoff
  if(hourReport.value||kind.value==='ABSENCE_WARNINGS')return null
  if (data.view === 'ADMIN') return {path:'/zhongde-admin'}
  if (kind.value === 'CALENDAR') return {path:'/timetable',query:{queryView:data.view,queryDate:data.from}}
  const query = {view:data.view}
  if (kind.value === 'LEAVE_REQUESTS') query.tool = 'requests'
  else if (data.from && data.to && Date.parse(data.to)-Date.parse(data.from) <= 30*86400000) Object.assign(query,{tool:'evidence',from:data.from,to:data.to})
  return {path:'/zhongde-attendance',query}
})
const linkLabel = computed(() => {
  if (hourReport.value) return '查看筛选明细'
  if (kind.value === 'CALENDAR') return '查看课表'
  if (kind.value === 'LEAVE_REQUESTS') return '查看请假记录'
  if (kind.value === 'ABSENCE_WARNINGS') return '查看各门课旷课'
  return '查看考勤'
})
</script>

<template>
  <section class="attendance-evidence" :data-tone="conclusion.tone" aria-label="查询结论">
    <header>
      <span class="reply-symbol" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
          <path v-if="kind==='CALENDAR'" d="M7 3v4m10-4v4M4 9h16M5 5h14a1 1 0 0 1 1 1v14H4V6a1 1 0 0 1 1-1Zm3 8h3m3 0h2m-8 3h2"/>
          <path v-else-if="kind==='LEAVE_REQUESTS'" d="M6 3h9l4 4v14H6V3Zm8 0v5h5M9 13h7m-7 4h4"/>
          <path v-else d="M9 5H6v16h12V5h-3m-6-1h6v4H9zM9 14l2 2 4-4"/>
        </svg>
      </span>
      <div>
        <h3><b v-if="conclusion.count!==undefined">{{ conclusion.count }}</b>{{ conclusion.text }}</h3>
        <p v-if="selectedScope">{{ selectedScope }}</p>
        <p v-if="dateLabel"><template v-if="facts.semester">{{ facts.semester }} · </template>{{ dateLabel }}</p>
        <p v-if="facts.absenceHours || facts.unknownAbsenceLessons">
          <span v-if="facts.absenceHours">已确认缺勤 {{ facts.absenceHours }} 课时</span>
          <span v-if="facts.unknownAbsenceLessons"> {{ facts.unknownAbsenceLessons }} 条缺勤课时未核定</span>
        </p>
      </div>
    </header>
    <template v-if="hourReport">
      <p v-if="hourReport.condition" class="reply-condition">{{hourReport.condition}}</p>
      <p class="reply-basis">{{hourReport.basis}}</p>
      <p v-if="hourReport.completeness" class="reply-basis">{{hourReport.completeness}}</p>
      <ul v-if="reportPreview.length" class="reply-report-list" :aria-label="personal?'我的课时明细':hourReport.ratioUnverified?'请假或旷课比例待核对的学生':'符合筛选的学生'">
        <li v-for="(student,index) in reportPreview" :key="student.studentId||index">
          <strong v-if="!personal">{{student.name}}<span v-if="student.className"> · {{student.className}}</span></strong>
          <p v-for="(course,courseIndex) in (student.courses||[]).slice(0,2)" :key="course.courseId||courseIndex">{{course.course}} · {{attendanceCourseHoursText(course,facts,query)}}</p>
          <p v-if="student.courses?.length>2">另有 {{student.courses.length-2}} 门课，可在明细中查看。</p>
        </li>
      </ul>
      <p v-if="!personal&&hourReport.count>reportPreview.length" class="reply-basis">先列 {{reportPreview.length}} 人，共 {{hourReport.count}} 人。</p>
      <p v-if="hourReport.unknownHours>0||hourReport.unknownSchedules>0" class="reply-basis">有课时待核对，未用于判定门槛。</p>
    </template>
    <ul v-if="highlights.length" class="reply-metrics" :aria-label="kind==='ABSENCE_WARNINGS'?'旷课课时提醒':kind==='LEAVE_REQUESTS'?'按审批状态分别统计人数':'考勤'+attendanceUnit">
      <li v-for="item in highlights" :key="item.label" :data-tone="item.tone"><span>{{item.label}}</span><strong>{{item.value}}</strong><small>{{badgeUnit}}</small></li>
    </ul>
    <footer><span>{{ facts.scope }}<template v-if="kind==='ATTENDANCE'"> · 已开课</template></span><RouterLink v-if="showLink&&destination" :to="destination">{{ linkLabel }} <span aria-hidden="true">↗</span></RouterLink><span v-else-if="showLink&&(hourReport||kind==='ABSENCE_WARNINGS')">{{ hourReport?'请重新查询后打开筛选明细。':'请重新查询后打开明细。' }}</span></footer>
  </section>
</template>

<style scoped>
.attendance-evidence {
  --reply-tint: var(--page-soft);
  --reply-ink: var(--page-deep);
  width: min(100%, 680px);
  box-sizing: border-box;
  padding: 18px 20px 8px;
  border: 1px solid var(--page-line);
  border-radius: 16px;
  background: linear-gradient(155deg, var(--page-face), var(--page-raised) 68%);
  color: var(--page-ink);
  box-shadow: var(--page-shadow-surface);
}
.attendance-evidence[data-tone=violet]{--reply-tint:var(--page-plum-soft);--reply-ink:var(--page-plum)}
.attendance-evidence[data-tone=amber]{--reply-tint:var(--page-warning-soft);--reply-ink:var(--page-warning)}
.attendance-evidence[data-tone=rose]{--reply-tint:var(--page-danger-soft);--reply-ink:var(--page-danger)}
.attendance-evidence[data-tone=green]{--reply-tint:var(--page-success-soft);--reply-ink:var(--page-success)}
header{display:flex;gap:12px;align-items:center}
.reply-symbol{display:grid;place-items:center;flex:none;width:38px;height:38px;border-radius:12px;color:var(--reply-ink);background:var(--reply-tint)}
.reply-symbol svg{width:23px;height:23px}
h3{margin:0;font-size:clamp(17px,3vw,24px);line-height:1.35;font-weight:650;letter-spacing:-.02em;color:var(--reply-ink);overflow-wrap:anywhere}
h3 b{margin-right:.22em;font-size:1.28em;font-variant-numeric:tabular-nums}
header p{margin:5px 0 0;color:#46556a;font-size:13px}
.reply-condition{margin:12px 0 4px;color:var(--reply-ink);font-size:14px;font-weight:600;line-height:1.5;overflow-wrap:anywhere}
.reply-basis{margin:4px 0 8px;color:#46556a;font-size:12px;line-height:1.55;overflow-wrap:anywhere}
.reply-report-list{list-style:none;margin:10px 0 0;padding:0}.reply-report-list li{padding:10px 0;border-top:1px solid color-mix(in srgb,var(--reply-ink) 14%,transparent)}
.reply-report-list strong{font-size:14px}.reply-report-list strong span{font-weight:400;color:#46556a}.reply-report-list p{margin:5px 0 0;font-size:13px;line-height:1.55;overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
.reply-metrics{display:flex;flex-wrap:wrap;gap:6px 8px;padding:0;margin:15px 0 0;list-style:none}
.reply-metrics li{display:inline-flex;align-items:baseline;gap:4px;padding:5px 9px;border-radius:8px;font-size:12px;background:#edf2f8;color:#35526e}
.reply-metrics li[data-tone=green]{background:#e3f1e8;color:#245743}
.reply-metrics li[data-tone=amber]{background:#f9eed6;color:#69470e}
.reply-metrics li[data-tone=violet]{background:#eee6f9;color:#53337c}
.reply-metrics li[data-tone=rose]{background:#f9e5eb;color:#862a46}
.reply-metrics strong{font-size:14px;font-variant-numeric:tabular-nums}.reply-metrics small{font-size:11px}
footer{display:flex;align-items:center;justify-content:space-between;gap:4px 12px;flex-wrap:wrap;margin-top:8px;color:#46556a;font-size:12px}
a{display:inline-flex;align-items:center;gap:4px;min-height:44px;color:var(--reply-ink);text-decoration:none;font-weight:600}a:hover{text-decoration:underline}a:focus-visible{outline:2px solid currentColor;outline-offset:3px}
@media(max-width:390px){.attendance-evidence{padding:14px 12px 4px}header{gap:9px}.reply-symbol{width:32px;height:32px}.reply-symbol svg{width:19px;height:19px}}
</style>
