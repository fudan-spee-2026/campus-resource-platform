import { defineConfig } from '@playwright/test'
export default defineConfig({
  testDir: './tests',
  use: {
    baseURL: 'http://127.0.0.1:5190',
    channel: process.env.CI ? 'chromium' : 'chrome',
    timezoneId: 'Asia/Shanghai',
  },
  webServer: [
    {
      command: 'npm run dev -- --host 127.0.0.1 --port 5190 --strictPort',
      url: 'http://127.0.0.1:5190',
    },
    {
      command: 'npm run preview -- --host 127.0.0.1 --port 5191 --strictPort',
      url: 'http://127.0.0.1:5191',
    },
  ],
  expect: { timeout: 4000 },
  timeout: 20000,
})
