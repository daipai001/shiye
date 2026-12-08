import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

const rootDir = path.dirname(fileURLToPath(import.meta.url))
const elementComponentsDir = path.join(rootDir, 'node_modules/element-plus/es/components')
const elementStyleDeps = fs.existsSync(elementComponentsDir)
  ? fs
      .readdirSync(elementComponentsDir, { withFileTypes: true })
      .filter(
        (entry) =>
          entry.isDirectory() &&
          fs.existsSync(path.join(elementComponentsDir, entry.name, 'style/css.mjs')),
      )
      .map((entry) => `element-plus/es/components/${entry.name}/style/css`)
  : []

export default defineConfig({
  plugins: [
    vue(),
    Components({
      resolvers: [ElementPlusResolver({ importStyle: 'css' })],
      dts: false,
    }),
  ],
  optimizeDeps: {
    include: ['element-plus/es', ...elementStyleDeps],
  },
  server: {
    port: 15174,
  },
})
