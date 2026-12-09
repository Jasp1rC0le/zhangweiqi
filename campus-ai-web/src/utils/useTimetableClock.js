import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

export function useTimetableClock(boundaries) {
  const now = ref(new Date())
  let timer, mounted = false
  function update() {
    if (!mounted) return
    clearTimeout(timer)
    now.value = new Date()
    const sampled = now.value.getTime()
    const upcoming = (boundaries?.() || []).map(Date.parse).filter(time => time > sampled)
    timer = setTimeout(update,Math.min(60000,...upcoming.map(time => time - sampled)))
  }
  if (boundaries) watch(boundaries,update)
  onMounted(() => {
    mounted = true
    update()
    document.addEventListener('visibilitychange',update)
  })
  onBeforeUnmount(() => {
    mounted = false
    clearTimeout(timer)
    document.removeEventListener('visibilitychange',update)
  })
  return now
}
