import { test, expect } from '@playwright/test'

test('生产构建走网关，预约冲突不回退演示，401 退出登录', async ({ page }) => {
  await page.clock.setFixedTime(new Date('2026-12-21T09:30:00+08:00'))
  const auth = crypto.randomUUID()
  const calls: string[] = []
  await page.route('**/api/**', async (route) => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    calls.push(path)
    const ok = (data: unknown) => route.fulfill({ json: { code: 0, data } })
    if (path === '/api/auth/login') {
      expect(req.postDataJSON().username).toBe('student')
      return ok({
        accessToken: auth,
        expiresIn: 900,
        identity: { user: { displayName: '校园用户', id: '7', roles: [] }, permissions: [] },
      })
    }
    expect(req.headers().authorization).toBe('Bearer ' + auth)
    expect(req.headers()['x-user-id']).toBeUndefined()
    if (path === '/api/m1/reservations/policy') return ok({ maxHours: 3 })
    if (path === '/api/m1/rooms')
      return ok([
        {
          id: 1,
          name: 'HGX204',
          building: 'HGX',
          openTime: '08:00:00',
          closeTime: '22:00:00',
          status: 1,
        },
      ])
    if (path === '/api/m1/rooms/1/seats') {
      expect(Object.fromEntries(new URL(req.url()).searchParams)).toEqual({
        date: '2026-12-21',
        startHour: '10',
        endHour: '12',
      })
      return ok(
        calls.includes('/api/m1/reservations')
          ? []
          : [{ id: 9, roomId: 1, seatNo: '009', status: 1, hasPower: true }],
      )
    }
    if (path === '/api/m1/reservations' && req.method() === 'POST') {
      expect(req.postDataJSON()).toEqual({ seatId: 9, date: '2026-12-21', startHour: 10, endHour: 12 })
      return route.fulfill({ status: 409, json: { code: 409, message: '该座位时段已被占用' } })
    }
    return route.fulfill({ status: 401, json: { code: 401, message: '请登录' } })
  })
  await page.goto('http://127.0.0.1:5191')
  await page.getByLabel('校园账号').fill('student')
  await page.getByLabel('密码').fill(crypto.randomUUID())
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page.getByText('演示模式')).toHaveCount(0)
  await expect(page.getByRole('link', { name: '管理中心' })).toHaveCount(0)
  await page.getByRole('button', { name: /009 号/ }).click()
  await page.getByRole('button', { name: '预约座位' }).click()
  await page.getByRole('button', { name: '确认预约' }).click()
  await expect(page.getByRole('alert')).toHaveText('该座位时段已被占用')
  await expect(page.getByText('暂无可选座位')).toBeVisible()
  await page.getByText('我的预约').click()
  await expect(page.getByLabel('校园账号')).toBeVisible()
  expect(calls.filter((p) => p === '/api/m1/reservations')).toHaveLength(2)
})
