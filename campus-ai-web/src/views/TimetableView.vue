<script setup>
import CourseSchedulePanel from '@/components/CourseSchedulePanel.vue'
import CourseTeacherLink from '@/components/CourseTeacherLink.vue'
import EmptyClassroomPanel from '@/components/EmptyClassroomPanel.vue'
import { useTimetableStore } from '@/stores/timetable'
import { useCourseScheduleStore } from '@/stores/courseSchedule'
import { useClassReminderStore } from '@/stores/classReminders'
import UnifiedWeekCalendar from '@/components/UnifiedWeekCalendar.vue'
import ScheduleExportPanel from '@/components/ScheduleExportPanel.vue'
import CalendarImportAction from '@/components/CalendarImportAction.vue'
import { computed, ref, nextTick, onMounted, watch, onBeforeUnmount } from 'vue'
import { ElDropdown, ElDropdownMenu, ElDropdownItem, ElMessage } from 'element-plus'
import { MoreFilled } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import { userSessionGeneration } from '@/api/http'
import { scheduleExportRoute } from '@/utils/scheduleFileIntent'
import { academicAttendanceLabel, academicAttendanceIssueText } from '@/utils/schoolAcademicAttendance'
import { studentAttendanceUrl } from '@/utils/checkInLink'
import { animateContentChange, stopContentMotion } from '@/utils/interactionMotion'
const legacy=useTimetableStore(),personal=useCourseScheduleStore(),reminders=useClassReminderStore()
const importPanel=ref(),scheduleExportPanel=ref(),calendarAction=ref(),teacherLink=ref(),pageHeading=ref()
const calendarPanel=ref(),refreshIntent=ref(null),pageSurface=ref()
const academicProfile=ref(null)
const academicReceipt=ref(null)
const academicSynced=computed(()=>academicReceipt.value!==null&&academicReceipt.value.revision===personal.schedule?.revision)
const academicAttendance=computed(()=>academicSynced.value?academicReceipt.value.attendance:null)
const academicIssue=computed(()=>academicAttendanceIssueText(academicAttendance.value))
const importOpen=ref(false),importAction=ref(false),operationsOpen=ref(false),exportOpen=ref(false),legacyOpen=ref(false)
const route=useRoute(),router=useRouter(),unifiedAvailable=ref(false),scope=ref('')
const emptyRoomsMode = ref(route.query.view === 'empty-rooms')
watch(() => route.query.view, val => { emptyRoomsMode.value = val === 'empty-rooms' })
const leadership=computed(()=>['COUNSELOR','SECRETARY'].includes(scope.value))
const firstImport=computed(()=>scope.value==='STUDENT'&&personal.loaded&&!personal.error&&!personal.schedule)
const calendarOwner=computed(()=>personal.principal?`${personal.principal}:${userSessionGeneration.value}`:'')
const editingSurface=computed(()=>importAction.value||operationsOpen.value)
const blocked=computed(()=>Boolean(importPanel.value?.dirty||importPanel.value?.unavailable||teacherLink.value?.dirty||teacherLink.value?.busy))
const title=computed(()=>importAction.value?'导入课表':operationsOpen.value?'修改安排':({TEACHER:'课表与点名',COUNSELOR:'班级考勤',SECRETARY:'学院考勤'})[scope.value]||'我的课表')
const calendarLayout=ref({owner:'',status:'waiting'}),calendarExportContext=ref(null)
const layoutReadiness=computed(()=>calendarLayout.value.owner===calendarOwner.value?calendarLayout.value.status:'waiting')
function calendarLayoutChanged(value){if(value?.owner===calendarOwner.value&&['waiting','ready','error'].includes(value.status))calendarLayout.value=value}
function calendarExportChanged(value){calendarExportContext.value=value?.owner===calendarOwner.value?value:null}
watch(calendarOwner,()=>{academicProfile.value=null;academicReceipt.value=null;refreshIntent.value=null;calendarExportContext.value=null;importAction.value=false;operationsOpen.value=false;exportOpen.value=false;legacyOpen.value=false},{flush:'sync'})
watch(()=>importPanel.value?.importing,active=>{if(!active){importAction.value=false;if(!operationsOpen.value)importOpen.value=false}})
const fileExportPreset=computed(()=>scheduleExportRoute(route.query))
watch(fileExportPreset,value=>{if(value)exportOpen.value=true},{immediate:true})
let disposed=false,routeGeneration=0
async function importedImage(value){
  if(value?.owner!==personal.principal)return
  if(value.academic){academicProfile.value=value.profile;academicReceipt.value={revision:value.revision,attendance:value.attendance}}
  else{academicProfile.value=null;academicReceipt.value=null}
  const date=value.academic&&refreshIntent.value?.owner===value.owner?refreshIntent.value.date||value.date:value.date
  refreshIntent.value=null
  const owner=value.owner;importAction.value=false;importOpen.value=false;operationsOpen.value=false
  ElMessage.success(value.message||'已导入')
  const destination={path:'/timetable',query:{queryView:'STUDENT',queryDate:date}}
  const alreadyOnDate=route.fullPath===router.resolve(destination).fullPath
  await router.replace(destination);await nextTick()
  // An identical timetable can retain its revision even if the student just gained attendance access.
  if(value.academic&&alreadyOnDate&&!disposed&&owner===personal.principal)void calendarPanel.value?.reloadScopes()
  if(!disposed&&owner===personal.principal&&route.query.queryDate===date)pageHeading.value?.focus({preventScroll:true})
}
async function openImport(mode='image'){if(blocked.value)return;if(mode!=='academic')refreshIntent.value=null;operationsOpen.value=false;importOpen.value=true;importAction.value=true;await nextTick();await importPanel.value?.openImport(mode);if(!importPanel.value?.importing)importAction.value=false}
async function synchronizeAcademic(){if(blocked.value)return;refreshIntent.value={owner:personal.principal,date:calendarPanel.value?.getSelectedDate()};await openImport('academic')}
async function openOperations(entry){if(blocked.value)return;refreshIntent.value=null;importAction.value=false;operationsOpen.value=true;importOpen.value=true;await nextTick();await importPanel.value?.openOperations(entry?.sources?{entry}:undefined)}
async function returnToTimetable(){if(!(await importPanel.value?.closeSurface()))return;refreshIntent.value=null;importAction.value=false;operationsOpen.value=false;importOpen.value=false}
async function courseEdited(value){if(value?.owner!==personal.principal)return;academicReceipt.value=null;operationsOpen.value=false;importOpen.value=false;ElMessage.success('课程已更新');if(value.date)await router.replace({path:'/timetable',query:{queryView:scope.value==='TEACHER'?'TEACHER':'STUDENT',queryDate:value.date}})}
async function associate(){await teacherLink.value?.open()}
async function openCalendarExport(){exportOpen.value=true;await nextTick();if(calendarExportContext.value?.owner===calendarOwner.value)await scheduleExportPanel.value?.open(calendarExportContext.value);else await scheduleExportPanel.value?.open()}
async function openCalendarReminder(minutes=reminders.state.minutes){exportOpen.value=true;await nextTick();await scheduleExportPanel.value?.openReminder(minutes)}
async function action(name){
  if(name==='import')return openImport()
  if(name==='academic')return synchronizeAcademic()
  if(name==='operations')return openOperations()
  if(name==='export')return openCalendarExport()
  if(name==='settings')return router.push('/account#class-reminder-preferences')
  if(name==='legacy'){legacyOpen.value=true;await legacy.load()}
}
const editingTools = new Set(['personal-manage', 'personal-operations', 'academic-connect'])
watch([() => route.query.tool, () => personal.principal], async ([tool, owner]) => {
  const run = ++routeGeneration
  if (!owner || (!editingTools.has(tool) && tool !== 'personal-export')) return
  await nextTick()
  if (disposed || run !== routeGeneration || owner !== personal.principal || route.name !== 'timetable') return
  if (tool === 'personal-export') return openCalendarExport()
  if (blocked.value) return

  // Consume the editor shortcut once and keep the calendar's date and display in the URL.
  const query = { ...route.query }
  delete query.tool
  const destination = { path: route.path, query, hash: route.hash }
  const calendarPath = router.resolve(destination).fullPath
  const failure = await router.replace(destination)
  if (failure || disposed || owner !== personal.principal || route.fullPath !== calendarPath) return
  if (tool === 'academic-connect') await synchronizeAcademic()
  else await openOperations()
},{immediate:true,flush:'post'})
watch(editingSurface,async()=>{await nextTick();if(!disposed)animateContentChange(pageSurface.value,globalThis,{distance:8,opacity:.7,duration:260})},{flush:'post'})
onMounted(()=>personal.load())
onBeforeUnmount(()=>{disposed=true;routeGeneration++;stopContentMotion(pageSurface.value)})
</script>
<template>
  <main ref="pageSurface" class="work-page timetable-page timetable-direct">
    <header class="timetable-heading">
      <div class="timetable-title-group">
        <h1 ref="pageHeading" tabindex="-1">{{ emptyRoomsMode && !editingSurface ? '空教室' : title }}</h1>
        <div v-if="!editingSurface" class="timetable-mode-switch" role="group" aria-label="课表与空教室切换">
          <button type="button" :aria-pressed="!emptyRoomsMode" @click="emptyRoomsMode = false">课表</button>
          <button type="button" :aria-pressed="emptyRoomsMode" @click="emptyRoomsMode = true">空教室</button>
        </div>
      </div>
      <div v-if="!editingSurface && !emptyRoomsMode" class="timetable-heading-actions">
        <button v-if="!leadership&&personal.error" type="button" class="work-button timetable-import-entry" :disabled="blocked||personal.loading" @click="personal.load(true)">重新读取课表</button>
        <button v-else-if="firstImport" type="button" class="work-button primary timetable-import-entry" :disabled="blocked" @click="openImport('academic')">连接教务</button>
        <CalendarImportAction v-else-if="!leadership&&personal.schedule" id="class-reminders" ref="calendarAction" :minutes="reminders.state.minutes" :revision="personal.schedule.revision" :active="!!calendarOwner&&personal.loaded" :disabled="blocked" @fallback="openCalendarReminder"/>
        <ElDropdown trigger="click" placement="bottom-end" :show-arrow="false" popper-class="timetable-action-menu" @command="action"><button type="button" class="timetable-more" :disabled="blocked" aria-label="更多课表操作"><MoreFilled/></button><template #dropdown><ElDropdownMenu><ElDropdownItem v-if="!leadership" command="academic">同步教务课表</ElDropdownItem><ElDropdownItem v-if="!leadership" command="import">图片 / 文件导入</ElDropdownItem><ElDropdownItem v-if="!leadership" command="operations">编辑课程安排</ElDropdownItem><ElDropdownItem command="export" :disabled="!calendarExportContext">导出课表</ElDropdownItem><ElDropdownItem command="settings">课前提醒设置</ElDropdownItem><ElDropdownItem divided command="legacy">历史课表原图</ElDropdownItem></ElDropdownMenu></template></ElDropdown>
      </div>
      <button v-else-if="editingSurface" type="button" class="timetable-return" :disabled="importPanel?.unavailable||teacherLink?.busy" @click="returnToTimetable">返回课表</button>
    </header>
    <Transition name="apple-stage-fade" mode="out-in">
      <EmptyClassroomPanel v-if="emptyRoomsMode && !editingSurface" key="empty-rooms" />
      <div v-else key="timetable-main" class="timetable-stage-body">
        <p v-if="academicProfile&&!editingSurface" class="timetable-academic-profile"><span>教务课表已同步</span>{{[academicProfile.name,academicProfile.studentNumber,academicProfile.college,academicProfile.className].filter(Boolean).join(' · ')}}</p>
        <div role="status" aria-atomic="true">
          <div v-if="academicAttendance&&!editingSurface" class="timetable-academic-attendance">
            <strong>{{academicAttendanceLabel(academicAttendance)}}</strong>
            <span v-if="academicAttendance.comparison">教务 {{academicAttendance.comparison.imported}} · 考勤 {{academicAttendance.comparison.attendance}} · 对应 {{academicAttendance.comparison.matched}}</span>
            <span v-if="academicAttendance.comparison?.importedOnly">其中 {{ academicAttendance.comparison.importedOnly }} 节教务课暂未对应正式考勤</span>
            <span v-if="academicAttendance.state==='CLASS_REVIEW'">教务班级与考勤名单有出入，教务课表已可使用。</span>
            <span v-else-if="academicIssue">{{ academicIssue }}</span>
            <RouterLink v-if="academicAttendance.state==='LINKED'" :to="studentAttendanceUrl()">查看考勤 <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M5 15 15 5M6 5h9v9"/></svg></RouterLink>
            <RouterLink v-else-if="academicAttendance.state==='UNLINKED'||academicAttendance.state==='UNAVAILABLE'" :to="studentAttendanceUrl()">核对考勤关联 <svg viewBox="0 0 20 20" aria-hidden="true"><path d="M5 15 15 5M6 5h9v9"/></svg></RouterLink>
          </div>
        </div>
        <UnifiedWeekCalendar ref="calendarPanel" v-show="!editingSurface" :academic-synced="academicSynced" @available="unifiedAvailable=$event" @scope="scope=$event" @layout="calendarLayoutChanged" @export-context="calendarExportChanged" @associate="associate" @import="openImport" @edit="openOperations" @connect-academic="synchronizeAcademic"/>
        <div v-if="!editingSurface&&personal.schedule&&!leadership" class="timetable-teacher-action"><button type="button" :disabled="blocked" @click="associate">补充任课教师</button></div>
        <section v-show="importOpen" class="timetable-edit-surface" aria-label="编辑本人课表"><CourseSchedulePanel ref="importPanel" :manage-only="true" :layout-ready="layoutReadiness" @imported="importedImage" @edited="courseEdited"/></section>
        <ScheduleExportPanel v-show="exportOpen&&!editingSurface" ref="scheduleExportPanel" :owner="calendarOwner" :preferred-view="scope" :preset="fileExportPreset" :calendar-context="calendarExportContext"/>
        <CourseTeacherLink ref="teacherLink" :owner="calendarOwner" :disabled="importPanel?.unavailable" @saved="ElMessage.success('已补充任课教师')"/>
        <section v-if="legacyOpen&&!editingSurface" class="timetable-legacy" aria-label="历史课表原图"><p v-if="legacy.loading" role="status">读取中…</p><p v-else-if="legacy.error" role="alert">{{legacy.error}}</p><a v-else-if="legacy.imageUrl" class="work-button" :href="legacy.imageUrl" download="我的旧课表原件.jpg">下载历史课表原图</a><p v-else>暂无历史课表原图</p></section>
      </div>
    </Transition>
  </main>
</template>
<style scoped>
.timetable-academic-profile{font-size:13px;line-height:1.6;color:var(--assistant-muted);margin:0 0 12px;overflow-wrap:anywhere}.timetable-academic-profile span{display:inline-block;margin-right:10px;font-weight:600;color:var(--assistant-accent)}
.timetable-direct{max-width:1080px;margin-inline:auto}
.timetable-heading{display:flex;align-items:center;justify-content:space-between;gap:12px 16px;margin:0 0 18px;flex-wrap:wrap}
.timetable-title-group{display:flex;align-items:center;gap:14px;flex-wrap:wrap;min-width:0}
.timetable-mode-switch{display:inline-flex;align-items:center;padding:3px;border-radius:10px;background:rgba(0,0,0,.055);gap:2px}
.timetable-mode-switch button{min-height:32px;height:32px;padding:0 14px;border:0;border-radius:8px;background:transparent;color:#6e6e73;font:inherit;font-size:13.5px;font-weight:560;cursor:pointer;transition:background-color 140ms ease,color 140ms ease}
.timetable-mode-switch button[aria-pressed='true']{background:#fff;color:#1d1d1f;font-weight:640;box-shadow:0 1px 2px rgba(0,0,0,.08)}
.timetable-heading h1{font-size:clamp(24px,3vw,28px);font-weight:700;letter-spacing:-.028em;line-height:1.15;margin:0;flex-shrink:0;white-space:nowrap}
.timetable-heading h1:focus{outline:none}
.timetable-heading-actions{display:flex;align-items:center;gap:8px;min-width:0}
.timetable-more{display:inline-flex;align-items:center;justify-content:center;width:38px;height:38px;min-width:38px;min-height:38px;padding:0;border:1px solid rgba(0,0,0,.08);border-radius:10px;background:#fff;color:#3a3a3c;font:inherit;cursor:pointer;box-shadow:0 1px 2px rgba(0,0,0,.025);transition:background-color 140ms ease,border-color 140ms ease,color 140ms ease}
.timetable-more:hover:not(:disabled){background:#f2f2f7;border-color:rgba(0,0,0,.12);color:#1d1d1f}
.timetable-more svg{width:18px;height:18px}
.timetable-return{display:inline-flex;align-items:center;justify-content:center;min-height:38px;padding:0 14px;border:1px solid rgba(0,0,0,.08);border-radius:10px;background:#fff;color:var(--assistant-accent,#3075c3);font:inherit;font-size:13.5px;font-weight:600;cursor:pointer}
.timetable-teacher-action{display:flex;justify-content:flex-end;margin-top:10px}
.timetable-teacher-action button{min-height:36px;padding:6px 10px;border:0;border-radius:8px;background:transparent;color:var(--assistant-accent,#3075c3);font:inherit;font-size:13px;font-weight:560;cursor:pointer;transition:background-color 140ms ease}
.timetable-teacher-action button:hover:not(:disabled){background:rgba(48,117,195,.08)}
.timetable-direct button:focus-visible{outline:2px solid var(--assistant-accent,#3075c3);outline-offset:2px}
.timetable-direct button:disabled{opacity:.55;cursor:default}
.timetable-edit-surface{min-width:0}
.timetable-legacy{margin-top:18px;font-size:14px}
.timetable-import-entry{min-height:38px;height:38px;padding:0 15px;border-radius:10px;font-size:13.5px;font-weight:600;white-space:nowrap}
.timetable-heading-actions :deep(.calendar-import-compact){flex-basis:auto;padding:0;align-items:flex-end}
.timetable-heading-actions :deep(.calendar-import-primary){min-height:38px;height:38px;padding:0 15px;border-radius:10px;font-size:13.5px;font-weight:600;white-space:nowrap}
@media(max-width:600px){
  .timetable-heading{margin-bottom:14px;gap:10px}
  .timetable-title-group{gap:10px}
  .timetable-heading h1{font-size:22px}
  .timetable-heading-actions{gap:6px}
  .timetable-direct{padding-inline:0}
}
</style>

<style scoped>
.timetable-academic-attendance{display:flex;align-items:center;flex-wrap:wrap;gap:4px 16px;margin:0 0 14px;padding:10px 0;border-bottom:1px solid rgba(0,0,0,.08);font-size:13px;line-height:1.7;color:var(--assistant-muted,#6e6e73)}
.timetable-academic-attendance strong{font-weight:600;color:var(--assistant-ink,#263645)}
.timetable-academic-attendance a{display:inline-flex;align-items:center;gap:5px;min-height:44px;margin-left:auto;color:var(--assistant-accent,#795438);text-underline-offset:4px}
.timetable-academic-attendance svg{width:16px;height:16px;fill:none;stroke:currentColor;stroke-width:1.5;stroke-linecap:round;stroke-linejoin:round}
@media(max-width:600px){.timetable-academic-attendance{gap:2px 12px;font-size:12px}.timetable-academic-attendance a{font-size:13px}}
</style>
