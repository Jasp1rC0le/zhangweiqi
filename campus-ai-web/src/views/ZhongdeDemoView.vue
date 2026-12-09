<script setup>
import { computed, ref, watch } from 'vue'
import { demoRoles, demoLessons, demoRoster, demoStatuses } from '@/utils/zhongdeDemo'
const role = ref('teacher-a')
const lessons = computed(() => demoLessons(role.value))
const lessonId = ref(lessons.value[0].id)
const roster = ref(demoRoster(role.value, lessonId.value))
const notice = ref('')
const marked = computed(() => roster.value.filter(row => row.status !== '待点名').length)
const current = computed(() => lessons.value.find(item => item.id === lessonId.value))
const canMark = computed(() => role.value !== 'counselor')
function reset() { roster.value = demoRoster(role.value, lessonId.value); notice.value = '' }
watch(role, () => { lessonId.value = lessons.value[0]?.id || ''; reset() })
watch(lessonId, reset)
function submit() { notice.value = `模拟提交完成：已点名 ${marked.value} 人。仅保留在当前页面。` }
</script>

<template>
  <main class="zhongde-demo">
    <header class="zhongde-cover">
      <nav aria-label="演示导航"><RouterLink to="/login?reauth=1">Campthink</RouterLink><span>本地模拟</span></nav>
      <div><p class="zhongde-eyebrow">课堂，从这里开始</p><h1>中德考勤</h1><p>本地模拟 · 合成名单，不写入真实考勤</p></div>
    </header>
    <section class="zhongde-console" aria-label="模拟点名">
      <div class="zhongde-controls">
        <label>模拟身份<SelectField v-model="role"><option v-for="item in demoRoles" :key="item.id" :value="item.id">{{ item.label }}</option></SelectField></label>
        <label>我的课次<SelectField v-model="lessonId"><option v-for="lesson in lessons" :key="lesson.id" :value="lesson.id">{{ lesson.title }}</option></SelectField></label>
      </div>
      <div class="zhongde-lesson-heading"><div><p>{{ current?.period }}</p><h2>{{ current?.title }}</h2></div><p class="zhongde-count"><strong>{{ marked }}</strong> / {{ roster.length }} 已点名</p></div>
      <p class="zhongde-hint">学生未注册也显示在本课名单。{{ canMark ? '仅当前模拟教师可点名。' : '辅导员只读查看。' }}</p>
      <ul class="zhongde-roster" aria-label="合成学生名单">
        <li v-for="row in roster" :key="row.id"><div><strong>{{ row.name }}</strong><small>{{ row.number }} · 未注册</small></div><label><span class="zhongde-sr-only">{{ row.name }} 的考勤状态</span><SelectField v-model="row.status" :disabled="!canMark"><option v-for="status in demoStatuses" :key="status">{{ status }}</option></SelectField></label></li>
      </ul>
      <footer class="zhongde-actions"><button type="button" @click="reset">重置模拟</button><button type="button" class="zhongde-submit" :disabled="!canMark || !marked" @click="submit">模拟提交</button></footer>
      <p role="status" aria-live="polite" class="zhongde-notice">{{ notice }}</p>
      <details class="zhongde-boundary"><summary>真实使用前需完成什么？</summary><p>管理员核验教师身份、任课范围、选课分组和课次时间后，真实账号才能查看自己的名单。姓名相同不授予权限；此演示不创建账号。</p></details>
    </section>
  </main>
</template>
