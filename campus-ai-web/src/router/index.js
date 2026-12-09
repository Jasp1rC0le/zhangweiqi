import { createRouter, createWebHistory } from 'vue-router'
import { getUserAccessToken, refreshUserAccess, isSessionExpired, isSessionStale } from '@/api/http'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { adminDestination } from '@/utils/adminAccess'
import {adminTeachingDestination} from '@/utils/adminTeachingEntry'
import PageRecovery from '@/components/PageRecovery.vue'
import { recordRouteFailure, clearRouteFailure } from '@/utils/routeRecovery'
import { classCheckInPath, rememberCheckInLink, sessionReauthenticationPath } from '@/utils/checkInLink'
import { nightRollCallAlias, nightRollCallPath } from '@/utils/nightRollCallLink'

const LoginView = () => import('@/views/LoginView.vue')
const ChatView = () => import('@/views/ChatView.vue')
const AdminView = () => import('@/views/AdminView.vue')
const AccountView = () => import('@/views/AccountView.vue')
const AccountActionView = () => import('@/views/AccountActionView.vue')
const PrivacyView = () => import('@/views/PrivacyView.vue')

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),

  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition
    return { top: 0 }
  },

  routes: [
    ...(import.meta.env.DEV ? [{ path: '/zhongde-demo', name: 'zhongde-demo', component: () => import('@/views/ZhongdeDemoView.vue') }] : []),
    { path: '/connection-error', name: 'connection-error', component: () => import('@/views/ConnectionIssueView.vue') },
    {
      path: classCheckInPath,
      name: 'class-check-in',
      component: () => import('@/views/ClassCheckInView.vue'),
      meta: { requiresAuth: true },
    },
    {
      path: '/',
      name: 'home',
      component: LoginView,
    },
    {
      path: '/login',
      name: 'login',
      component: LoginView,
      meta: {
        guestOnly: true,
      },
    },
    {
      path: '/chat',
      name: 'workspace',
      component: ChatView,
      meta: {
        requiresAuth: true,
      },
      children: [
        { path: '', name: 'chat', component: { render: () => null } },
        { path: '/canteens', name: 'canteens', redirect: '/chat' },
        { path: '/campus', name: 'campus', redirect: '/chat' },
        { path: '/projects/:id?', name: 'projects', redirect: '/chat' },
        { path: '/reviews/:id?', name: 'reviews', redirect: '/chat' },
        { path: '/account', name: 'account', component: AccountView },
        { path: '/wall', name: 'wall', redirect: '/chat' },
        { path: '/instruments', name: 'instruments', redirect: '/chat' },
        { path: '/study', name: 'study', redirect: '/chat' },
        { path: '/timetable', name: 'timetable', component: () => import('@/views/TimetableView.vue') },
        { path: '/zhongde-attendance', alias: '/teaching', name: 'teaching', component: () => import('@/views/TeachingView.vue') },
        { path: nightRollCallPath, alias: nightRollCallAlias, name: 'night-roll-call', component: () => import('@/views/NightRollCallView.vue') },
        { path: '/feedback', name: 'feedback', component: () => import('@/views/FeedbackView.vue') },
        { path: '/pro', name: 'pro', redirect: '/chat' },
      ],
    },
    {
      path: '/zhongde-admin',
      name: 'zhongde-admin',
      component: () => import('@/views/TeachingAdminWorkbenchView.vue'),
      meta: { requiresAuth: true, requiresAdmin: true },
    },
    {
      path: '/admin',
      name: 'admin',
      component: AdminView,
      meta: { requiresAuth: true, requiresAdmin: true },
    },
    { path: '/teacher-activation', name: 'teacher-activation', component: () => import('@/views/TeacherActivationView.vue') },
    { path: '/forgot-password', name: 'forgot-password', component: AccountActionView },
    { path: '/reset-password', name: 'reset-password', component: AccountActionView },
    { path: '/verify-email', name: 'verify-email', component: AccountActionView },
    { path: '/privacy', name: 'privacy', component: PrivacyView },
    { path: '/:pathMatch(.*)*', name: 'not-found', component: PageRecovery },
    {
      path: '/admin/login',
      name: 'admin-login',
      redirect: '/admin',
    },
  ],
})

const removeFailureHandler = router.onError((error, to, from) => recordRouteFailure(error, to, from, path => router.resolve(path)))
const removeRecoveryHandler = router.afterEach((_to, _from, failure) => { if (!failure) clearRouteFailure() })
if (import.meta.hot) import.meta.hot.dispose(() => { removeFailureHandler(); removeRecoveryHandler() })

router.beforeEach(async (to, from) => {
  const checkIn = to.name === 'class-check-in'
  if (checkIn && to.hash) {
    rememberCheckInLink(to.hash)
    return { name: to.name, query: to.query, replace: true }
  }
  const hasToken = Boolean(getUserAccessToken())
  const unavailable = error => {
    if (isSessionExpired(error) || isSessionStale(error)) {
      return sessionReauthenticationPath(new URL(to.fullPath, window.location.origin))
    }
    if (!from.matched.length || from.name === 'connection-error') {
      return { name: 'connection-error', query: { retry: to.fullPath } }
    }
    ElMessage.error('暂时无法连接服务，当前页面和内容已保留，请稍后重试')
    return false
  }

  if (to.meta.requiresAuth && !hasToken) {
    try { await refreshUserAccess() }
    catch (error) { return unavailable(error) }
  }

  if (to.meta.guestOnly && to.query.reauth !== '1') {
    if (hasToken) return '/chat'
    try { await refreshUserAccess(); return '/chat' }
    catch { /* No active login session. */ }
  }

  const auth = useAuthStore()
  if (to.meta.requiresAdmin) {
    try {
      const destination = await adminDestination(() => auth.loadCurrentUser())
      return destination === '/login' ? '/login?reauth=1' : destination || undefined
    } catch (error) { return unavailable(error) }
  }
  if (to.meta.requiresAuth && !auth.user) {
    try { await auth.loadCurrentUser() }
    catch (error) { return unavailable(error) }
  }
  if (to.name === 'teaching') {
    if (auth.user?.role === 'ADMIN' && Object.keys(to.query).length === 0) {
      return { path: '/zhongde-attendance', query: { view: 'STUDENT', self: '1' } }
    }
    const destination = adminTeachingDestination(auth.user, to.query)
    if (destination) return destination
  }
})

export default router
