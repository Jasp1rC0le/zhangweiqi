import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import {
  THEME_COLORS,
  THEME_STORAGE_KEY,
  applyThemeToDocument,
  installThemeMode,
  normalizeThemeMode,
  resolveTheme,
  resolvedTheme,
  setThemeMode,
  themeMode,
} from '../src/utils/themeMode.js'

function mockEnv({ prefersDark = false, stored = null } = {}) {
  const store = new Map()
  if (stored !== null) store.set(THEME_STORAGE_KEY, stored)
  const storage = {
    getItem: (key) => (store.has(key) ? store.get(key) : null),
    setItem: (key, val) => { store.set(key, String(val)) },
    removeItem: (key) => { store.delete(key) },
  }
  const attrs = new Map()
  const classes = new Set()
  const metas = [{
    attrs: new Map([['name', 'theme-color'], ['media', '(prefers-color-scheme: dark)'], ['content', '#000000']]),
    setAttribute(k, v) { this.attrs.set(k, v) },
    removeAttribute(k) { this.attrs.delete(k) },
  }]
  const doc = {
    documentElement: {
      setAttribute(k, v) { attrs.set(k, v) },
      classList: {
        toggle(name, force) {
          if (force) classes.add(name)
          else classes.delete(name)
        },
      },
    },
    head: {},
    querySelectorAll: () => metas,
  }
  let changeHandler = null
  const mql = {
    matches: prefersDark,
    addEventListener(type, fn) { if (type === 'change') changeHandler = fn },
    removeEventListener(type, fn) { if (type === 'change' && changeHandler === fn) changeHandler = null },
  }
  const win = { matchMedia: () => mql }
  return {
    storage,
    doc,
    win,
    attrs,
    classes,
    metas,
    setSystemDark(next) {
      mql.matches = next
      changeHandler?.({ matches: next })
    },
  }
}

test('theme mode resolves system, light, and pure OLED dark cleanly', () => {
  assert.equal(normalizeThemeMode('dark'), 'dark')
  assert.equal(normalizeThemeMode('light'), 'light')
  assert.equal(normalizeThemeMode('invalid'), 'system')
  assert.equal(resolveTheme('system', true), 'dark')
  assert.equal(resolveTheme('system', false), 'light')
  assert.equal(resolveTheme('dark', false), 'dark')
  assert.equal(resolveTheme('light', true), 'light')
  assert.equal(THEME_COLORS.dark, '#000000')
  assert.equal(THEME_COLORS.light, '#f5f5f7')
})

test('installThemeMode tracks system changes and persists explicit overrides', () => {
  const env = mockEnv({ prefersDark: true })
  const stop = installThemeMode(env)
  assert.equal(themeMode.value, 'system')
  assert.equal(resolvedTheme.value, 'dark')
  assert.equal(env.attrs.get('data-theme'), 'dark')
  assert.equal(env.classes.has('dark'), true)
  assert.equal(env.metas[0].attrs.get('content'), '#000000')

  env.setSystemDark(false)
  assert.equal(resolvedTheme.value, 'light')
  assert.equal(env.attrs.get('data-theme'), 'light')
  assert.equal(env.classes.has('dark'), false)
  assert.equal(env.metas[0].attrs.get('content'), '#f5f5f7')

  setThemeMode('dark', env)
  assert.equal(themeMode.value, 'dark')
  assert.equal(resolvedTheme.value, 'dark')
  assert.equal(env.storage.getItem(THEME_STORAGE_KEY), 'dark')
  assert.equal(env.metas[0].attrs.get('content'), '#000000')

  // Explicit dark ignores system light updates
  env.setSystemDark(false)
  assert.equal(resolvedTheme.value, 'dark')

  setThemeMode('system', env)
  assert.equal(env.storage.getItem(THEME_STORAGE_KEY), null)
  assert.equal(resolvedTheme.value, 'light')

  applyThemeToDocument('light', env)
  stop()
})

test('HTML shells declare native light/dark color-scheme and pure black dark theme-color', () => {
  const appHtml = readFileSync(new URL('../app.html', import.meta.url), 'utf8')
  const indexHtml = readFileSync(new URL('../index.html', import.meta.url), 'utf8')
  assert.match(appHtml, /name="color-scheme" content="light dark"/)
  assert.match(appHtml, /name="theme-color" content="#000000" media="\(prefers-color-scheme: dark\)"/)
  assert.match(indexHtml, /name="theme-color" content="#000000" media="\(prefers-color-scheme: dark\)"/)
})
