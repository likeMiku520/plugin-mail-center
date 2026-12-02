import { readFileSync, writeFileSync } from 'node:fs'
import { fileURLToPath, URL } from 'url'

import Vue from '@vitejs/plugin-vue'
import Icons from 'unplugin-icons/vite'
import { defineConfig } from 'vite'
import { configDefaults } from 'vitest/config'

/*
 * Shipped as an ES module with a ui-plugin.json manifest.
 *
 * The kit's default build is an iife bundle, which Halo concatenates with every other
 * legacy plugin and serves from one fixed url with a one year cache and no validator.
 * An upgrade then never reaches a browser that already loaded that url. The manifest
 * switches this plugin to its own bundle, addressed by plugin version.
 */
const pkg = JSON.parse(readFileSync(new URL('./package.json', import.meta.url), 'utf8'))

const EXTERNALS = [
  'vue',
  'vue-router',
  'axios',
  '@halo-dev/components',
  '@halo-dev/api-client',
  '@halo-dev/ui-shared',
  '@halo-dev/richtext-editor',
]

export default defineConfig({
  plugins: [
    Vue(),
    Icons({ compiler: 'vue3' }),
    {
      name: 'mail-center-ui-manifest',
      closeBundle() {
        const target = fileURLToPath(new URL('./build/dist/ui-plugin.json', import.meta.url))
        writeFileSync(
          target,
          JSON.stringify({ format: 'esm', entry: 'main.js', style: 'style.css' }, null, 2) + '\n',
          'utf8'
        )
      },
    },
  ],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  define: {
    __APP_VERSION__: JSON.stringify(pkg.version),
  },
  build: {
    outDir: './build/dist',
    emptyOutDir: true,
    lib: {
      entry: 'src/index.ts',
      formats: ['es'],
      fileName: () => 'main.js',
    },
    rollupOptions: {
      external: EXTERNALS,
    },
  },
  test: {
    environment: 'jsdom',
    exclude: [...configDefaults.exclude, 'e2e/**'],
    root: fileURLToPath(new URL('./', import.meta.url)),
  },
})