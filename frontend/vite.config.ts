import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig(({ mode }) => {
  const proxy = Object.fromEntries(
    ['m1', 'm2', 'm3', 'auth'].map((key, i) => [
      '/api/' + key + '/',
      {
        target:
          process.env[key.toUpperCase() + '_TARGET'] ||
          'http://127.0.0.1:' + [8081, 8082, 8083, 8082][i],
        rewrite: (path: string) => path.replace(key === 'auth' ? '/api' : '/api/' + key, ''),
      },
    ]),
  )
  return { plugins: [vue()], server: { proxy: mode === 'development' ? {} : proxy } }
})
