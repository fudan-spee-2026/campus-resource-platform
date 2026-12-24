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
        includeUnavailable: 'true',
        startHour: '10',
        endHour: '12',
      })
      return ok([
        { id: 8, roomId: 1, seatNo: '008', status: 1, hasPower: false, unavailableReason: 'RESERVED' },
        {
          id: 9,
          roomId: 1,
          seatNo: '009',
          status: 1,
          hasPower: true,
          unavailableReason: calls.includes('/api/m1/reservations') ? 'RESERVED' : undefined,
        },
      ])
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
  const seats = page.locator('button.seat')
  await expect(seats).toHaveText(['008', '009'])
  await expect(seats.first()).toBeDisabled()
  await expect(seats.first()).toHaveAccessibleName(/已预约/)
  await expect(seats.first()).toHaveCSS('background-color', 'rgb(229, 233, 239)')
  await page.getByRole('button', { name: /009 号/ }).click()
  await page.getByRole('button', { name: '预约座位' }).click()
  await page.getByRole('button', { name: '确认预约' }).click()
  await expect(page.getByRole('alert')).toHaveText('该座位时段已被占用')
  await expect(seats).toHaveText(['008', '009'])
  await expect(seats.last()).toBeDisabled()
  await expect(seats.last()).toHaveAttribute('aria-pressed', 'false')
  await expect(page.getByRole('button', { name: '预约座位' })).toBeDisabled()
  await page.getByText('我的预约').click()
  await expect(page.getByLabel('校园账号')).toBeVisible()
  expect(calls.filter((p) => p === '/api/m1/reservations')).toHaveLength(2)
})

test('已办按处理日期、教室和本人决定分页，时间线展示系统结果', async ({ page }) => {
  const auth = crypto.randomUUID()
  const queries: Record<string, string>[] = []
  await page.route('**/api/**', async (route) => {
    const req = route.request()
    const { pathname, searchParams } = new URL(req.url())
    const ok = (data: unknown) => route.fulfill({ json: { code: 0, data } })
    if (pathname === '/api/auth/login')
      return ok({
        accessToken: auth,
        expiresIn: 900,
        identity: {
          user: { id: '7', displayName: '初审员', roles: [] },
          permissions: ['classroom:approve:l1'],
        },
      })
    expect(req.headers().authorization).toBe('Bearer ' + auth)
    if (pathname === '/api/m1/rooms') return ok([])
    if (pathname === '/api/m1/reservations/policy') return ok({ maxHours: 4 })
    if (pathname === '/api/m2/approvals/pending') return ok({ total: 0, records: [] })
    if (pathname === '/api/m2/approvals/reviewed') {
      queries.push(Object.fromEntries(searchParams))
      const second = searchParams.get('page') === '2'
      const records = Array.from({ length: second ? 1 : 10 }, (_, i) => ({
        application: {
          id: String(second ? 11 : i + 1),
          roomName: '教学楼 A',
          applicantId: '9',
          date: '2026-12-23',
          startHour: 9,
          endHour: 11,
          status: 'EXPIRED',
          purpose: '班会',
        },
        level: 1,
        decision: 'APPROVE',
        comment: '同意',
        reviewedAt: '2026-12-21T09:30:00',
      }))
      return ok({ total: 11, records })
    }
    if (pathname === '/api/m2/applications/11/history')
      return ok(
        ['SUBMITTED', 'LEVEL_ONE_APPROVED', 'EXPIRED'].map((type, i) => ({
          type,
          operatorId: ['9', '7', 'SYSTEM'][i],
          createdAt: '2026-12-21T09:30:00',
        })),
      )
    return route.abort()
  })
  await page.goto('http://127.0.0.1:5191')
  await page.getByLabel('校园账号').fill('reviewer')
  await page.getByLabel('密码').fill(crypto.randomUUID())
  await page.getByRole('button', { name: '登录' }).click()
  await page.getByRole('link', { name: '教室申请' }).click()
  const click = (name: string) => page.getByRole('button', { name, exact: true }).click()
  await click('我的已办')
  await expect(page.locator('article')).toHaveCount(10)
  await page.getByLabel('教室名称').fill('教学楼 A')
  await page.getByLabel('处理日期').fill('2026-12-21')
  await page.getByLabel('我的处理结果').selectOption('APPROVE')
  await click('查询')
  await click('下一页')
  await expect(page.locator('article')).toHaveCount(1)
  const filters = { size: '10', room: '教学楼 A', date: '2026-12-21', decision: 'APPROVE' }
  expect(queries).toEqual([
    { page: '1', size: '10' },
    { ...filters, page: '1' },
    { ...filters, page: '2' },
  ])
  await click('审批记录')
  await expect(page.locator('.history section b')).toHaveText(['提交申请', '初审通过', '超时自动撤销'])
  await expect(page.locator('.history section').last()).toContainText('系统')
})
