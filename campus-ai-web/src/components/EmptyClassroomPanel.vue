<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElDialog, ElMessage } from 'element-plus'
import DateField from '@/components/DateField.vue'
import { queryEmptyClassrooms, syncEmptyClassrooms } from '@/api/academicRecords'
import { chinaDate } from '@/utils/timetable'

const SLOTS = [
  { start: 1, end: 2, label: '第 1–2 节', time: '08:30–10:05' },
  { start: 3, end: 4, label: '第 3–4 节', time: '10:20–11:55' },
  { start: 5, end: 6, label: '第 5–6 节', time: '14:00–15:35' },
  { start: 7, end: 8, label: '第 7–8 节', time: '15:50–17:25' },
  { start: 9, end: 10, label: '第 9–10 节', time: '18:20–19:55' },
  { start: 11, end: 12, label: '第 11–12 节', time: '20:05–21:40' },
]

function addDaysIso(base, offset) {
  const [y, m, d] = base.split('-').map(Number)
  const dt = new Date(Date.UTC(y, m - 1, d + offset))
  return dt.toISOString().slice(0, 10)
}

const today = chinaDate()
const tomorrow = addDaysIso(today, 1)

const date = ref(today)
const selectedSlot = ref(null)
const building = ref('')
const loading = ref(false)
const error = ref('')
const result = ref(null)

const syncOpen = ref(false)
const syncBusy = ref(false)
const syncError = ref('')
const creds = reactive({ username: '', password: '' })

let controller = null
let disposed = false

const groupedFreeRooms = computed(() => {
  const list = result.value?.freeRooms || []
  const map = new Map()
  for (const item of list) {
    const key = item.building || '其他'
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(item)
  }
  return [...map.entries()].map(([name, rooms]) => ({ name, rooms }))
})

const currentPeriodKey = computed(() => {
  if (selectedSlot.value) return `${selectedSlot.value.start}-${selectedSlot.value.end}`
  if (result.value) return `${result.value.startPeriod}-${result.value.endPeriod}`
  return ''
})

async function loadRooms() {
  if (disposed) return
  controller?.abort()
  const run = new AbortController()
  controller = run
  loading.value = true
  error.value = ''
  try {
    const params = { date: date.value }
    if (selectedSlot.value) {
      params.startPeriod = selectedSlot.value.start
      params.endPeriod = selectedSlot.value.end
    }
    if (building.value) params.building = building.value
    const { data } = await queryEmptyClassrooms(params, run.signal)
    if (disposed || controller !== run) return
    result.value = data
  } catch (e) {
    if (disposed || run.signal.aborted) return
    error.value = e.response?.data?.message || e.message || '空教室读取失败，请重试'
  } finally {
    if (!disposed && controller === run) loading.value = false
  }
}

function chooseDate(target) {
  date.value = target
  if (target !== today && !selectedSlot.value) selectedSlot.value = SLOTS[0]
  void loadRooms()
}

function chooseSlot(slot) {
  selectedSlot.value = slot
  void loadRooms()
}

function chooseBuilding(name) {
  building.value = name
  void loadRooms()
}

async function submitLiveSync() {
  if (syncBusy.value) return
  syncError.value = ''
  if (!creds.username.trim() || !creds.password) {
    syncError.value = '请填写教务学号和密码'
    return
  }
  syncBusy.value = true
  try {
    const payload = {
      username: creds.username.trim(),
      password: creds.password,
      date: date.value,
      startPeriod: selectedSlot.value?.start ?? result.value?.startPeriod ?? null,
      endPeriod: selectedSlot.value?.end ?? result.value?.endPeriod ?? null,
      building: building.value || null,
    }
    const { data } = await syncEmptyClassrooms(payload)
    if (disposed) return
    result.value = data
    creds.password = ''
    syncOpen.value = false
    ElMessage.success('已刷新教务实时空教室')
  } catch (e) {
    if (!disposed) {
      syncError.value = e.response?.data?.message || e.message || '教务连接失败，请稍后重试'
    }
  } finally {
    if (!disposed) syncBusy.value = false
  }
}

onMounted(() => {
  void loadRooms()
})

onBeforeUnmount(() => {
  disposed = true
  controller?.abort()
})
</script>

<template>
  <section class="empty-rooms-wrap" aria-label="空教室查询">
    <div class="er-card er-controls">
      <div class="er-row">
        <div class="er-date-group" role="group" aria-label="选择日期">
          <div class="er-date-switch">
            <button type="button" class="er-pill" :aria-pressed="date === today" @click="chooseDate(today)">今天</button>
            <button type="button" class="er-pill" :aria-pressed="date === tomorrow" @click="chooseDate(tomorrow)">明天</button>
          </div>
          <DateField v-model="date" class="er-date-input" aria-label="自定义日期" @update:model-value="loadRooms" />
        </div>
        <div class="er-actions">
          <button type="button" class="er-btn" :disabled="loading" @click="loadRooms">{{ loading ? '查询中…' : '刷新' }}</button>
        </div>
      </div>

      <div class="er-slots" role="group" aria-label="选择节次">
        <button
          v-for="slot in SLOTS"
          :key="slot.label"
          type="button"
          class="er-slot"
          :aria-pressed="currentPeriodKey === `${slot.start}-${slot.end}`"
          @click="chooseSlot(slot)"
        >
          <strong>{{ slot.label }}</strong>
          <span>{{ slot.time }}</span>
        </button>
      </div>

      <div v-if="result?.buildings?.length" class="er-buildings" role="group" aria-label="筛选教学楼">
        <button type="button" class="er-chip" :aria-pressed="building === ''" @click="chooseBuilding('')">
          全部 <span>{{ result.buildings.reduce((s, b) => s + (Number(b.freeCount) || 0), 0) }}</span>
        </button>
        <button
          v-for="b in result.buildings"
          :key="b.name"
          type="button"
          class="er-chip"
          :aria-pressed="building === b.name"
          @click="chooseBuilding(b.name)"
        >
          {{ b.name }} <span>{{ Number(b.freeCount) || 0 }}</span>
        </button>
      </div>
    </div>

    <Transition name="apple-stage-fade" mode="out-in">
      <div v-if="loading && !result" key="loading" class="er-card er-state" role="status">正在查询空闲教室…</div>
      <div v-else-if="error" key="error" class="er-card er-state er-error" role="alert">
        <p>{{ error }}</p>
        <button type="button" class="er-btn" @click="loadRooms">重试</button>
      </div>

      <div
        v-else-if="result"
        :key="`${result.date}:${result.startPeriod}-${result.endPeriod}:${building}:${result.dataSource}`"
        class="er-results-stage"
      >
        <div class="er-summary-bar">
          <div class="er-summary-left">
            <strong>{{ result.date }} {{ result.weekdayLabel }} · {{ result.periodLabel }}</strong>
            <span>{{ result.timeRange }} · 空闲 {{ result.freeRooms.length }} 间</span>
          </div>
          <span class="er-source-tag" :data-live="result.dataSource === 'ZDJW_LIVE'">
            {{ result.dataSource === 'ZDJW_LIVE' ? '教务实时数据' : '校内排课推算' }}
          </span>
        </div>
        <div class="er-note-row">
          <p class="er-note">{{ result.note }}</p>
          <button type="button" class="er-calibrate-link" @click="syncError = ''; syncOpen = true">
            {{ result.dataSource === 'ZDJW_LIVE' ? '重新校准实时快照' : '校准教务实时快照' }}
          </button>
        </div>

        <div v-if="!groupedFreeRooms.length" class="er-card er-state">
          当前时段暂未查到空闲教室，可切换教学楼或时段查看。
        </div>

        <div v-else class="er-building-list">
          <section v-for="group in groupedFreeRooms" :key="group.name" class="er-card er-group">
            <header class="er-group-head">
              <h3>{{ group.name }}</h3>
              <span>{{ group.rooms.length }} 间空闲</span>
            </header>
            <ul class="er-room-grid">
              <li v-for="item in group.rooms" :key="item.room" class="er-room-pill">
                <i class="er-dot" aria-hidden="true"></i>
                <strong>{{ item.room }}</strong>
                <small v-if="item.seats">{{ item.seats }}座</small>
              </li>
            </ul>
          </section>
        </div>

        <details v-if="result.occupiedRooms?.length" class="er-occupied">
          <summary>同时段上课教室（{{ result.occupiedRooms.length }} 间）</summary>
          <ul class="er-occupied-list">
            <li v-for="item in result.occupiedRooms" :key="item.room">
              <strong>{{ item.room }}</strong>
              <span>{{ item.detail }}</span>
            </li>
          </ul>
        </details>
      </div>
    </Transition>

    <ElDialog v-model="syncOpen" title="校准教务实时数据" width="min(420px, calc(100vw - 24px))" append-to-body>
      <form class="er-sync-form" @submit.prevent="submitLiveSync">
        <p class="er-sync-hint">在课表或考勤页同步过一次教务后，课表、考试、成绩与全校空教室会自动联动更新，平时无需重复登录。如需立即校准临时教室借用，可在此刷新，密码不保存。</p>
        <label>
          <span>学号</span>
          <input v-model="creds.username" type="text" autocomplete="username" placeholder="教务系统学号" required />
        </label>
        <label>
          <span>教务密码</span>
          <input v-model="creds.password" type="password" autocomplete="current-password" placeholder="教务系统密码" required />
        </label>
        <p v-if="syncError" class="er-error-inline" role="alert">{{ syncError }}</p>
        <div class="er-sync-foot">
          <button type="button" class="er-btn" :disabled="syncBusy" @click="syncOpen = false">取消</button>
          <button type="submit" class="er-btn er-btn-primary" :disabled="syncBusy">{{ syncBusy ? '正在查询…' : '立即同步' }}</button>
        </div>
      </form>
    </ElDialog>
  </section>
</template>

<style scoped>
.empty-rooms-wrap { display: flex; flex-direction: column; gap: 14px; }
.er-card { background: #ffffff; border: 1px solid rgba(0, 0, 0, 0.06); border-radius: 16px; }
.er-controls { padding: 16px 18px; display: flex; flex-direction: column; gap: 14px; }
.er-row { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 10px; }
.er-date-group, .er-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.er-date-switch {
  display: inline-flex; padding: 3px; border-radius: 11px; background: #e9e9ee; gap: 2px;
}
.er-date-switch .er-pill {
  min-height: 32px; padding: 4px 14px; border: 0; border-radius: 8px; background: transparent;
  color: #3a3a3c; font-weight: 560;
}
.er-date-switch .er-pill[aria-pressed='true'] {
  background: #ffffff; color: #1d1d1f; font-weight: 640; box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
}
.er-results-stage { display: flex; flex-direction: column; gap: 14px; }
.er-pill, .er-btn, .er-chip {
  min-height: 36px; padding: 6px 14px; border-radius: 10px; border: 1px solid rgba(0, 0, 0, 0.08);
  background: #f5f5f7; color: #1d1d1f; font: inherit; font-size: 13.5px; font-weight: 500; cursor: pointer;
  transition: background-color 140ms ease, border-color 140ms ease, color 140ms ease;
}
.er-chip[aria-pressed='true'] {
  background: #1d1d1f; border-color: #1d1d1f; color: #ffffff;
}
.er-chip:hover:not([aria-pressed='true']), .er-btn:hover:not(:disabled) {
  background: #ebebef;
}
.er-btn-primary { background: #3075c3; border-color: #3075c3; color: #ffffff; }
.er-btn-primary:hover:not(:disabled) { background: #2763a8; border-color: #2763a8; }
.er-btn:disabled { opacity: 0.55; cursor: not-allowed; }
.er-date-input {
  width: 164px; flex: none; min-height: 38px; padding: 0; border-radius: 10px;
  border: 1px solid rgba(0, 0, 0, 0.09); background: #ffffff; color: #1d1d1f; font: inherit; font-size: 13.5px;
}
.er-slots {
  display: grid; grid-template-columns: repeat(auto-fit, minmax(128px, 1fr)); gap: 4px;
  padding: 4px; border-radius: 14px; background: #f2f2f7;
}
.er-slot {
  display: flex; flex-direction: column; align-items: flex-start; gap: 2px; padding: 9px 12px;
  border-radius: 11px; border: 1px solid transparent; background: transparent; color: #1d1d1f;
  font: inherit; cursor: pointer; text-align: left; font-variant-numeric: tabular-nums;
  transition: color 140ms ease, background-color 140ms ease;
}
.er-slot:hover:not([aria-pressed='true']) { background: rgba(255, 255, 255, 0.55); }
.er-slot strong { font-size: 13.5px; font-weight: 600; }
.er-slot span { font-size: 12px; color: #6e6e73; }
.er-slot[aria-pressed='true'] { background: #ffffff; border-color: rgba(48, 117, 195, 0.24); color: #3075c3; }
.er-slot[aria-pressed='true'] span { color: #3075c3; }
.er-buildings { display: flex; flex-wrap: wrap; gap: 8px; padding-top: 4px; border-top: 1px solid rgba(0, 0, 0, 0.06); }
.er-chip { display: inline-flex; align-items: center; gap: 6px; border-radius: 999px; font-size: 13px; }
.er-chip span { font-size: 12px; opacity: 0.72; font-variant-numeric: tabular-nums; }
.er-summary-bar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; padding: 2px 4px; }
.er-summary-left { display: flex; flex-wrap: wrap; align-items: baseline; gap: 8px; font-variant-numeric: tabular-nums; }
.er-summary-left strong { font-size: 15px; font-weight: 600; color: #1d1d1f; }
.er-summary-left span { font-size: 13px; color: #6e6e73; }
.er-source-tag {
  padding: 3px 10px; border-radius: 999px; font-size: 12px; font-weight: 500;
  background: rgba(0, 0, 0, 0.05); color: #6e6e73;
}
.er-source-tag[data-live='true'] { background: rgba(52, 199, 89, 0.14); color: #1d7a36; }
.er-note-row { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 6px 12px; margin: -6px 4px 0; }
.er-note { margin: 0; font-size: 12.5px; color: #6e6e73; line-height: 1.5; }
.er-calibrate-link {
  padding: 2px 6px; border: 0; border-radius: 6px; background: transparent;
  color: #3075c3; font: inherit; font-size: 12.5px; font-weight: 560; cursor: pointer;
}
.er-calibrate-link:hover { background: rgba(48, 117, 195, 0.08); }
.er-state { padding: 28px 20px; text-align: center; color: #6e6e73; font-size: 14px; }
.er-error { color: #c9342a; display: flex; flex-direction: column; align-items: center; gap: 10px; }
.er-building-list { display: flex; flex-direction: column; gap: 12px; }
.er-group { padding: 16px 18px; }
.er-group-head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 12px; }
.er-group-head h3 { margin: 0; font-size: 15px; font-weight: 600; color: #1d1d1f; }
.er-group-head span { font-size: 12.5px; color: #6e6e73; font-variant-numeric: tabular-nums; }
.er-room-grid { list-style: none; margin: 0; padding: 0; display: flex; flex-wrap: wrap; gap: 8px; }
.er-room-pill {
  display: inline-flex; align-items: center; gap: 6px; padding: 7px 12px; border-radius: 10px;
  background: #f5f5f7; border: 1px solid rgba(0, 0, 0, 0.05); font-size: 13.5px; color: #1d1d1f;
  font-variant-numeric: tabular-nums;
}
.er-room-pill strong { font-weight: 560; }
.er-room-pill small { font-size: 11.5px; color: #6e6e73; }
.er-dot { width: 7px; height: 7px; border-radius: 50%; background: #34c759; flex: none; }
.er-occupied { padding: 12px 16px; background: #ffffff; border: 1px solid rgba(0, 0, 0, 0.06); border-radius: 14px; }
.er-occupied summary { cursor: pointer; font-size: 13.5px; font-weight: 500; color: #6e6e73; }
.er-occupied-list { list-style: none; margin: 10px 0 0; padding: 0; display: grid; gap: 6px; }
.er-occupied-list li {
  display: flex; justify-content: space-between; gap: 12px; padding-top: 6px;
  border-top: 1px solid rgba(0, 0, 0, 0.05); font-size: 13px;
}
.er-occupied-list strong { color: #1d1d1f; font-weight: 500; }
.er-occupied-list span { color: #6e6e73; }
.er-sync-form { display: flex; flex-direction: column; gap: 14px; }
.er-sync-hint { margin: 0; font-size: 13px; color: #6e6e73; line-height: 1.5; }
.er-sync-form label { display: flex; flex-direction: column; gap: 6px; font-size: 13.5px; font-weight: 500; color: #1d1d1f; }
.er-sync-form input {
  min-height: 40px; padding: 8px 12px; border-radius: 10px; border: 1px solid rgba(0, 0, 0, 0.14);
  font: inherit; font-size: 15px; color: #1d1d1f;
}
.er-error-inline { margin: 0; font-size: 13px; color: #c9342a; }
.er-sync-foot { display: flex; justify-content: flex-end; gap: 8px; margin-top: 4px; }
</style>
