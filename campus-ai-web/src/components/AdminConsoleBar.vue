<script setup>
import { useAuthStore } from '@/stores/auth'
import CampMark from '@/components/CampMark.vue'

defineProps({
  active: { type: String, default: 'operations' },
  nightRollCallAvailable: { type: Boolean, default: false },
  returnTimetable: { type: [String, Object], default: null },
  username: { type: String, default: '' },
})

const auth = useAuthStore()
</script>

<template>
  <header class="admin-console-bar" role="banner">
    <div class="admin-console-inner">
      <div class="admin-console-brand">
        <CampMark />
        <div class="admin-console-title">
          <strong>Campthink</strong>
          <span class="admin-console-pill">管理后台</span>
        </div>
      </div>

      <nav class="admin-console-nav" aria-label="后台分区">
        <RouterLink
          to="/zhongde-admin"
          class="admin-console-tab"
          :class="{ active: active === 'teaching' }"
          :aria-current="active === 'teaching' ? 'page' : undefined"
        >
          考勤与教学
        </RouterLink>
        <RouterLink
          to="/admin"
          class="admin-console-tab"
          :class="{ active: active === 'operations' }"
          :aria-current="active === 'operations' ? 'page' : undefined"
        >
          运营与内容
        </RouterLink>
        <RouterLink
          to="/zhongde-attendance?admin=1"
          class="admin-console-tab admin-console-tab--subtle"
          :class="{ active: active === 'settings' }"
          :aria-current="active === 'settings' ? 'page' : undefined"
        >
          审核与设置
        </RouterLink>
        <a
          v-if="nightRollCallAvailable"
          href="/zhongde-attendance/night-roll-call?view=ADMIN"
          class="admin-console-tab admin-console-tab--subtle"
        >
          晚点名统计
        </a>
      </nav>

      <div class="admin-console-actions">
        <RouterLink v-if="returnTimetable" class="admin-console-link" :to="returnTimetable">
          返回课表
        </RouterLink>
        <span v-if="username || auth.user?.username" class="admin-console-user">
          <i class="admin-console-dot" aria-hidden="true"></i>
          {{ username || auth.user?.username }}
        </span>
        <RouterLink to="/chat" class="admin-student-switch">
          返回学生端
        </RouterLink>
      </div>
    </div>
  </header>
</template>

<style scoped>
.admin-console-bar {
  position: sticky;
  top: 0;
  z-index: 30;
  background: rgba(255, 255, 255, 0.88);
  border-bottom: 1px solid rgba(0, 0, 0, 0.07);
  backdrop-filter: blur(20px) saturate(180%);
  -webkit-backdrop-filter: blur(20px) saturate(180%);
}

.admin-console-inner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  max-width: 1320px;
  min-height: 60px;
  margin: 0 auto;
  padding: 8px clamp(16px, 2.5vw, 28px);
}

.admin-console-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.admin-console-brand :deep(svg),
.admin-console-brand :deep(img) {
  width: 28px;
  height: 28px;
}

.admin-console-title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.admin-console-title strong {
  color: #18202c;
  font-size: 16px;
  font-weight: 660;
  letter-spacing: -0.025em;
}

.admin-console-pill {
  padding: 2px 9px;
  border-radius: 999px;
  background: rgba(48, 117, 195, 0.1);
  color: #3075c3;
  font-size: 11px;
  font-weight: 620;
  white-space: nowrap;
}

.admin-console-nav {
  display: flex;
  align-items: center;
  gap: 4px;
  overflow-x: auto;
  scrollbar-width: none;
}

.admin-console-nav::-webkit-scrollbar {
  display: none;
}

.admin-console-tab {
  display: inline-flex;
  align-items: center;
  min-height: 38px;
  padding: 0 13px;
  border-radius: 10px;
  color: #4f5b6e;
  font-size: 13.5px;
  font-weight: 540;
  text-decoration: none;
  white-space: nowrap;
  transition: background-color 140ms ease, color 140ms ease;
}

.admin-console-tab:hover {
  background: #f1f4f8;
  color: #18202c;
}

.admin-console-tab.active {
  background: #18202c;
  color: #ffffff;
  font-weight: 600;
}

.admin-console-tab--subtle {
  color: #5b6779;
}

.admin-console-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.admin-console-user {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #556173;
  font-size: 13px;
  white-space: nowrap;
}

.admin-console-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #34c759;
}

.admin-console-link {
  display: inline-flex;
  align-items: center;
  min-height: 38px;
  padding: 0 10px;
  color: #3075c3;
  font-size: 13px;
  font-weight: 560;
  text-decoration: none;
  white-space: nowrap;
}

.admin-console-link:hover {
  text-decoration: underline;
  text-underline-offset: 4px;
}

.admin-student-switch {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 38px;
  padding: 0 14px;
  border: 1px solid #d5dbe5;
  border-radius: 10px;
  background: #ffffff;
  color: #1f2937;
  font-size: 13px;
  font-weight: 580;
  text-decoration: none;
  white-space: nowrap;
  transition: background-color 140ms ease, border-color 140ms ease;
}

.admin-student-switch:hover {
  background: #f3f6fa;
  border-color: #bfc8d6;
}

.admin-console-tab:focus-visible,
.admin-student-switch:focus-visible,
.admin-console-link:focus-visible {
  outline: 2px solid #3075c3;
  outline-offset: 2px;
}

@media (max-width: 860px) {
  .admin-console-inner {
    flex-wrap: wrap;
    row-gap: 8px;
    padding: 10px 14px;
  }

  .admin-console-nav {
    order: 3;
    width: 100%;
    padding-top: 6px;
    border-top: 1px solid #eef1f5;
  }

  .admin-console-user {
    display: none;
  }

  .admin-console-tab,
  .admin-student-switch {
    min-height: 44px;
  }
}
</style>
