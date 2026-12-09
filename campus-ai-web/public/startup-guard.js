// A tiny independent bootstrap guard. Never render exception text, URLs or tokens.
(() => {
  try {
    const stored = window.localStorage?.getItem?.('campthink-theme')
    const mode = stored === 'light' || stored === 'dark' ? stored : 'system'
    const dark = mode === 'dark' || (mode === 'system' && Boolean(window.matchMedia?.('(prefers-color-scheme: dark)')?.matches))
    const resolved = dark ? 'dark' : 'light'
    const bg = dark ? '#000000' : '#f5f5f7'
    document.documentElement?.setAttribute?.('data-theme-mode', mode)
    document.documentElement?.setAttribute?.('data-theme', resolved)
    document.documentElement?.classList?.toggle?.('dark', dark)
    if (document.documentElement?.style) document.documentElement.style.backgroundColor = bg
    const metas = Array.from(document.querySelectorAll?.('meta[name="theme-color"]') || [])
    if (metas.length) {
      for (let i = 1; i < metas.length; i++) metas[i].remove?.()
      metas[0].removeAttribute('media')
      metas[0].setAttribute('content', bg)
    }
  } catch { /* Fallback to CSS prefers-color-scheme when storage is blocked. */ }
  if (/^\/(?:class-check-in|night-roll-call|teaching|zhongde-attendance(?:\/night-roll-call)?)\/?$/.test(window.location?.pathname)) {
    document.documentElement.setAttribute('data-attendance-startup', '')
  }
  function showRecovery(message) {
    const root = document.getElementById('campthink-startup')
    if (!root) return
    root.querySelector('[data-startup-title]').textContent = '页面暂时没有载入'
    root.querySelector('[data-startup-message]').textContent = message
    root.setAttribute('data-state', 'error')
    root.setAttribute('aria-labelledby', 'startup-title')
    root.setAttribute('role', 'alert')
  }
  function failed(event) {
    if (event.type === 'error' && event.target !== window && event.target?.tagName !== 'SCRIPT') return
    window.clearTimeout(timeout)
    showRecovery('页面文件未能正常加载。请检查网络后刷新浏览器，或返回首页重试。')
  }
  const timeout = window.setTimeout(() => {
    showRecovery('加载时间较长，请检查网络后刷新浏览器。')
  }, 12000)
  function mounted() {
    window.clearTimeout(timeout)
    window.removeEventListener('error', failed, true)
    window.removeEventListener('unhandledrejection', failed)
  }
  window.addEventListener('error', failed, true)
  window.addEventListener('unhandledrejection', failed)
  window.addEventListener('campthink:mounted', mounted, {once: true})
})()
