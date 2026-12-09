<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { isNavigationFailure, useRouter } from 'vue-router'
import { userSessionEnded, userSessionGeneration } from '@/api/http'
import SessionEnded from '@/components/SessionEnded.vue'
import PageRecovery from '@/components/PageRecovery.vue'
import { routeLoadFailure, clearRouteFailure, reloadFailedRoute } from '@/utils/routeRecovery'
import { retireRoutePage, activateRoutePage } from '@/utils/routeMotion'

const router = useRouter()
const arriving = ref(false)
watch(userSessionGeneration, clearRouteFailure, { flush: 'sync' })
function reloadRoute() {
  reloadFailedRoute(routeLoadFailure.value, { resolve: path => router.resolve(path),
    confirm: message => window.confirm(message), assign: path => window.location.assign(path) })
}

async function enterWorkspace(event) {
  const destination = event.detail?.to
  if (!destination || arriving.value) {
    event.detail?.reject?.(new Error('页面正在切换，请稍后重试'))
    return
  }
  arriving.value = true
  try {
    const result = await router.push(destination)
    if (isNavigationFailure(result)) throw new Error('页面未能打开，请重试')
    await nextTick()
    event.detail?.resolve?.()
  } catch (error) {
    event.detail?.reject?.(error)
  } finally {
    arriving.value = false
  }
}

onMounted(() => window.addEventListener('campus:navigate', enterWorkspace))
onBeforeUnmount(() => window.removeEventListener('campus:navigate', enterWorkspace))
</script>

<template>
  <div class="app-shell">
    <PageRecovery v-if="routeLoadFailure?.retainPage && !userSessionEnded" :kind="routeLoadFailure.kind" inline @reload="reloadRoute" @dismiss="clearRouteFailure" />
    <SessionEnded v-if="userSessionEnded && router.currentRoute.value.meta.requiresAuth" />
    <PageRecovery v-else-if="routeLoadFailure && !routeLoadFailure.retainPage" :kind="routeLoadFailure.kind" @reload="reloadRoute" />
    <RouterView v-else v-slot="{ Component, route }">
      <Transition :name="arriving ? 'workspace-arrival' : 'page'" @before-enter="activateRoutePage" @before-leave="retireRoutePage" @leave-cancelled="activateRoutePage">
        <div :key="route.matched[0]?.name || route.name || route.path" class="route-page">
          <component :is="Component" v-if="Component" />
          <PageRecovery v-else kind="loading" />
        </div>
      </Transition>
    </RouterView>
  </div>
</template>

<style>
:root {
  color-scheme: light dark;
  --ink-strong: #1d1d1f;
  --ink: #424245;
  --ink-soft: #6e6e73;
  --surface: #ffffff;
  --surface-soft: #f5f5f7;
  --line: rgba(29, 29, 31, 0.1);
  --blue: #3075c3;
  --el-color-primary: #3075c3;
  --el-border-radius-base: 12px;
  --el-font-family:
    -apple-system, BlinkMacSystemFont, 'SF Pro Display', 'SF Pro Text', 'Helvetica Neue',
    'PingFang SC', sans-serif;
}

* {
  box-sizing: border-box;
}

html,
body,
#app {
  width: 100%;
  min-height: 100%;
  margin: 0;
}

.app-shell {
  position: relative;
  min-height: 100svh;
  overflow-x: clip;
  background:
    radial-gradient(circle at 72% 12%, rgba(0, 122, 255, 0.07), transparent 28%),
    #f5f5f7;
}
.route-page { min-height:100svh; }
@media (prefers-reduced-motion: no-preference) {
  .workspace-arrival-enter-active { transition: opacity 180ms ease-out, transform 180ms cubic-bezier(.22,1,.36,1); }
  .workspace-arrival-enter-from { opacity: .8; transform: translateY(4px); }
}

.page-enter-active {
  will-change: opacity, transform;
  transition:
    opacity 240ms ease,
    transform 300ms cubic-bezier(0.22, 1, 0.36, 1);
}

.page-leave-active {
  position: absolute;
  inset: 0;
  pointer-events: none;
  transition: opacity 160ms ease;
}

.page-enter-from {
  opacity: 0;
  transform: translateX(12px);
}

.page-leave-to {
  opacity: 0;
  transform: none;
}

html {
  scroll-behavior: smooth;
}

body {
  font-family:
    -apple-system, BlinkMacSystemFont, 'SF Pro Display', 'SF Pro Text', 'Helvetica Neue',
    'PingFang SC', sans-serif;
  color: var(--ink-strong);
  background: var(--surface-soft);
  -webkit-font-smoothing: antialiased;
  text-rendering: optimizeLegibility;
}

button,
input,
textarea {
  font: inherit;
}

button,
a {
  -webkit-tap-highlight-color: transparent;
}

::selection {
  color: #fff;
  background: #3075c3;
}

@media (prefers-reduced-motion: reduce) {
  html {
    scroll-behavior: auto;
  }

  .page-enter-active,
  .page-leave-active {
    transition: opacity 120ms linear;
  }

  .page-enter-from,
  .page-leave-to {
    filter: none;
    transform: none;
  }
}

@media (max-width: 600px) and (prefers-reduced-motion: no-preference) {
  .page-enter-active,
  .page-leave-active {
    will-change: opacity, transform;
  }

  .page-enter-from,
  .page-leave-to {
    filter: none;
  }

  .page-enter-from {
    transform: translateX(16px);
  }
}
</style>
