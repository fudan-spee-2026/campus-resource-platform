// Run only against the assembled stack. No mocked responses or authentication data.
import { chromium, expect } from '@playwright/test'

const browser = await chromium.launch({ channel: process.env.CI ? 'chromium' : 'chrome' })
try {
  const page = await browser.newPage()
  const errors = []
  page.on('pageerror', (error) => errors.push(error.message))
  for (const route of ['/', '/bookings']) {
    const url = new URL(route, process.env.CAMPUS_URL || 'http://127.0.0.1')
    const response = await page.goto(url.href)
    expect(response.status()).toBe(200)
    await expect(page.getByRole('heading', { name: '登录校园资源平台' })).toBeVisible()
    await expect(page.getByText('演示模式')).toHaveCount(0)
    expect(page.url()).toBe(url.href)
  }
  const rooms = await page.request.get(new URL('/api/m1/rooms', page.url()).href)
  expect(rooms.status()).toBe(200)
  expect(await rooms.json()).toMatchObject({ code: 0, data: expect.any(Array) })
  expect(errors).toEqual([])
  console.log('nginx 首页、子路由直达、生产登录页与同源 M1 接口通过')
} finally {
  await browser.close()
}
