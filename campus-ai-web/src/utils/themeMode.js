import { ref } from 'vue'

export const THEME_STORAGE_KEY = 'campthink-theme'
export const THEME_MODES = ['system', 'light', 'dark']
export const THEME_COLORS = {
  light: '#f5f5f7',
  dark: '#000000',
}

export const themeMode = ref('system')
export const resolvedTheme = ref('light')

let mediaQuery = null
let mediaListener = null

export function normalizeThemeMode(value) {
  return THEME_MODES.includes(value) ? value : 'system'
}

export function readStoredThemeMode(storage = globalThis.localStorage) {
  try {
    return normalizeThemeMode(storage?.getItem?.(THEME_STORAGE_KEY))
  } catch {
    return 'system'
  }
}

export function resolveTheme(mode, systemPrefersDark) {
  const normalized = normalizeThemeMode(mode)
  if (normalized === 'dark') return 'dark'
  if (normalized === 'light') return 'light'
  return systemPrefersDark ? 'dark' : 'light'
}

function updateThemeColorMeta(doc, resolved) {
  if (!doc?.head) return
  const color = THEME_COLORS[resolved] || THEME_COLORS.light
  const existing = [...doc.querySelectorAll('meta[name="theme-color"]')]
  if (existing.length) {
    // Keep a single authoritative meta[name="theme-color"] (iOS Safari ignores updates when duplicate media metas remain)
    const primary = existing[0]
    for (let i = 1; i < existing.length; i++) {
      existing[i].remove?.()
    }
    primary.removeAttribute('media')
    primary.setAttribute('content', color)
    return
  }
  if (typeof doc.createElement === 'function') {
    const meta = doc.createElement('meta')
    meta.setAttribute('name', 'theme-color')
    meta.setAttribute('content', color)
    doc.head.appendChild(meta)
  }
}

export function applyThemeToDocument(mode, {
  doc = globalThis.document,
  win = globalThis.window,
} = {}) {
  const normalized = normalizeThemeMode(mode)
  const prefersDark = Boolean(win?.matchMedia?.('(prefers-color-scheme: dark)')?.matches)
  const resolved = resolveTheme(normalized, prefersDark)
  const surfaceColor = THEME_COLORS[resolved] || THEME_COLORS.light
  themeMode.value = normalized
  resolvedTheme.value = resolved
  const root = doc?.documentElement
  if (root) {
    root.setAttribute('data-theme-mode', normalized)
    root.setAttribute('data-theme', resolved)
    root.classList?.toggle('dark', resolved === 'dark')
    if (root.style) root.style.backgroundColor = surfaceColor
  }
  if (doc?.body?.style) {
    doc.body.style.backgroundColor = surfaceColor
  }
  updateThemeColorMeta(doc, resolved)
  return resolved
}

export function setThemeMode(mode, {
  storage = globalThis.localStorage,
  doc = globalThis.document,
  win = globalThis.window,
} = {}) {
  const normalized = normalizeThemeMode(mode)
  try {
    if (normalized === 'system') storage?.removeItem?.(THEME_STORAGE_KEY)
    else storage?.setItem?.(THEME_STORAGE_KEY, normalized)
  } catch {
    /* Theme still applies in memory when storage is unavailable. */
  }
  const root = doc?.documentElement
  if (root && typeof win?.requestAnimationFrame === 'function') {
    root.setAttribute('data-theme-switching', 'true')
    const result = applyThemeToDocument(normalized, { doc, win })
    win.requestAnimationFrame(() => {
      win.requestAnimationFrame(() => {
        root.removeAttribute('data-theme-switching')
      })
    })
    return result
  }
  return applyThemeToDocument(normalized, { doc, win })
}

export function installThemeMode({
  storage = globalThis.localStorage,
  doc = globalThis.document,
  win = globalThis.window,
} = {}) {
  const initial = readStoredThemeMode(storage)
  applyThemeToDocument(initial, { doc, win })

  if (mediaQuery && mediaListener) {
    mediaQuery.removeEventListener?.('change', mediaListener)
  }
  mediaQuery = win?.matchMedia?.('(prefers-color-scheme: dark)') || null
  mediaListener = () => {
    if (themeMode.value === 'system') applyThemeToDocument('system', { doc, win })
  }
  mediaQuery?.addEventListener?.('change', mediaListener)

  return () => {
    if (mediaQuery && mediaListener) {
      mediaQuery.removeEventListener?.('change', mediaListener)
    }
    mediaQuery = null
    mediaListener = null
  }
}
