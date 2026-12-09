import { fileURLToPath, URL } from 'node:url'

import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueDevTools from 'vite-plugin-vue-devtools'
import { localOcrAssets } from './build/localOcrAssets.js'
import { uiRuntimeGroup } from './build/uiRuntimeChunks.js'
import { publicPages } from './build/publicPages.js'

// https://vite.dev/config/
export default defineConfig(({ mode }) => ({
  cacheDir: '../.local/vite-cache',
  plugins: [vue(), localOcrAssets(), publicPages(), mode === 'development' && vueDevTools()].filter(Boolean),
  build: {
    modulePreload: {
      resolveDependencies(filename, dependencies, { hostId, hostType }) {
        const checkInPage = hostType === 'js' && /(?:^|\/)ClassCheckInView-[\w-]+\.js$/.test(hostId)
        const qrModule = /(?:^|\/)(?:browser|jsQR)-[\w-]+\.js$/.test(filename)
        // The imports load these modules on demand. Older WebKit keeps failed preloads across reloads.
        return checkInPage && qrModule ? dependencies.filter(dependency => dependency !== filename) : dependencies
      },
    },
    rolldownOptions: {
      input: ['index.html', 'app.html', 'privacy.html'].map(name => fileURLToPath(new URL(name, import.meta.url))),
      output: { codeSplitting: { groups: [uiRuntimeGroup] } },
    },
  },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
}))
