import { readFile, writeFile } from 'node:fs/promises'
import { resolve } from 'node:path'
import { createServer } from 'vite'
import vue from '@vitejs/plugin-vue'
import { h } from 'vue'
import { renderToString } from 'vue/server-renderer'

export function publicPages() {
  let config
  return {
    name: 'campthink-public-pages',
    apply: 'build',
    configResolved(value) { config = value },
    async writeBundle({ dir }) {
      const renderer = await createServer({
        root: config.root,
        mode: config.mode,
        envDir: config.envDir,
        configFile: false,
        plugins: [vue()],
        resolve: { alias: config.resolve.alias },
        appType: 'custom',
        server: { middlewareMode: true, hmr: false, watch: null },
      })
      try {
        const { default: PrivacyView } = await renderer.ssrLoadModule('/src/views/PrivacyView.vue')
        const content = await renderToString(h(PrivacyView))
        const path = resolve(dir, 'privacy.html')
        const template = await readFile(path, 'utf8')
        const placeholder = '<!-- campthink-public-privacy -->'
        if (!template.includes(placeholder)) throw new Error('Missing privacy page placeholder')
        await writeFile(path, template.replace(placeholder, () => content))
      } finally {
        await renderer.close()
      }
    },
  }
}
