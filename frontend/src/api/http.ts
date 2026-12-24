import { shallowRef } from 'vue'
import type {
  Application,
  ReviewQuery,
  Reviewed,
  Booking,
  Code,
  Config,
  Entry,
  Identity,
  Order,
  Role,
  Room,
  Seat,
  Slot,
  User,
} from '../model'
export const demo = import.meta.env.DEV && import.meta.env.MODE === 'development'
export const m1Only = import.meta.env.DEV && import.meta.env.MODE === 'm1'
export const identity = shallowRef<Identity>()
export const can = (permission: string) => identity.value?.permissions.includes(permission) ?? false
let token = ''
let timeout: number
export function logout() {
  clearTimeout(timeout)
  token = ''
  identity.value = undefined
}
export async function request<T>(
  path: string,
  method = 'GET',
  body?: unknown,
  key?: string,
): Promise<T> {
  const headers: Record<string, string> = {}
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (token) headers.Authorization = 'Bearer ' + token
  if (key) headers['Idempotency-Key'] = key
  if (m1Only && path.startsWith('/m1/')) headers['X-User-Id'] = identity.value!.user.id
  let response: Response
  try {
    response = await fetch('/api' + path, {
      headers,
      method,
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(15000),
    })
  } catch {
    throw new Error('无法连接服务，请检查网络或后端运行状态。写入前请先核对记录。')
  }
  if (response.status === 401 && token && headers.Authorization === 'Bearer ' + token) logout()
  const result = await response.json().catch(() => null)
  if (!response.ok || result?.code !== 0)
    throw new Error(result?.message || '服务暂不可用，请检查接口（HTTP ' + response.status + '）')
  return result.data
}
export async function login(username: string, password: string) {
  const data = await request<{ accessToken: string; identity: Identity; expiresIn: number }>(
    '/auth/login',
    'POST',
    { username, password },
  )
  if (
    !data?.accessToken ||
    !data.identity?.user?.id ||
    !Array.isArray(data.identity.permissions) ||
    !Array.isArray(data.identity.user.roles) ||
    !(data.expiresIn > 0)
  )
    throw new Error('登录响应不完整，请核对身份接口')
  token = data.accessToken
  identity.value = data.identity
  timeout = window.setTimeout(logout, data.expiresIn * 1000)
}

async function pages<T>(path: string) {
  const rows: T[] = []
  for (let page = 1; ; page++) {
    const result = await request<{ records?: T[]; items?: T[]; total: number }>(
      path + (path.includes('?') ? '&' : '?') + 'size=50&page=' + page,
    )
    const records = result?.records ?? result?.items
    if (!Array.isArray(records) || !Number.isSafeInteger(result.total))
      throw new Error('分页响应不完整，请核对接口')
    rows.push(...records)
    if (!records.length || rows.length >= result.total) return rows
  }
}

export const http = {
  rooms: (admin = false) => request<Room[]>(admin ? '/m1/admin/rooms' : '/m1/rooms'),
  statsRooms: () => request<Room[]>('/m1/stats/rooms'),
  policy: () => request<{ maxHours: number }>('/m1/reservations/policy'),
  seats: (id: number, admin = false, slot?: Slot) => {
    const query = slot
      ? '?' +
        new URLSearchParams({
          includeUnavailable: 'true',
          date: slot.date,
          startHour: String(slot.startHour),
          endHour: String(slot.endHour),
        })
      : ''
    return request<Seat[]>((admin ? '/m1/admin/rooms/' : '/m1/rooms/') + id + '/seats' + query)
  },
  book: (seatId: number, slot: Slot) =>
    request<Booking>('/m1/reservations', 'POST', { seatId, ...slot }),
  bookings: () => request<Booking[]>('/m1/reservations'),
  cancel: (id: number) => request<Booking>('/m1/reservations/' + id, 'DELETE'),
  checkout: (id: number) => request<Booking>('/m1/reservations/' + id + '/checkout', 'POST'),
  repeat: (id: number, date: string) =>
    request<Booking>('/m1/reservations/' + id + '/repeat', 'POST', { date }),
  checkin: (code: string) => request<void>('/m1/checkins', 'POST', { code }),
  code: (roomId: number) => request<Code>('/m1/rooms/' + roomId + '/checkin-code'),
  saveRoom: (room: Room) => {
    const { id, name, status, ...fields } = room
    return id
      ? request<Room>('/m1/admin/rooms/' + id, 'PATCH', { status, ...fields })
      : request<Room>('/m1/rooms', 'POST', { name, ...fields })
  },
  addSeats: (roomId: number, seats: Pick<Seat, 'seatNo' | 'hasPower'>[]) =>
    request<Seat[]>('/m1/admin/rooms/' + roomId + '/seats', 'POST', { seats }),
  saveSeat: ({ id, status, hasPower }: Seat) =>
    request<Seat>('/m1/admin/seats/' + id, 'PATCH', { status, hasPower }),
  configs: () => request<Config[]>('/m1/admin/configs'),
  saveConfig: (key: string, value: string) =>
    request<Config>('/m1/admin/configs/' + encodeURIComponent(key), 'PUT', { value }),
  async stats(dateFrom: string, dateTo: string, roomId: number) {
    const query = '?dateFrom=' + dateFrom + '&dateTo=' + dateTo + (roomId ? '&roomId=' + roomId : '')
    const [counts, seats] = await Promise.all(
      ['bookings', 'seats/utilization'].map((p) =>
        request<Record<string, number>>('/m1/stats/' + p + query),
      ),
    )
    return { ...counts, ...seats }
  },
  // Candidate M2 and M3 DTOs. Keep unreviewed paths at this boundary.
  reviewed: ({ page, size, room, date, decision }: ReviewQuery) => {
    const query = new URLSearchParams({ page: String(page), size: String(size) })
    if (room) query.set('room', room)
    if (date) query.set('date', date)
    if (decision) query.set('decision', decision)
    return request<{ total: number; records: Reviewed[] }>('/m2/approvals/reviewed?' + query)
  },
  applications: (review: boolean) =>
    pages<Application>(review ? '/m2/approvals/pending' : '/m2/applications/mine'),
  apply: (roomId: number, slot: Slot, purpose: string, key: string) =>
    request<unknown>('/m2/applications', 'POST', { roomId, ...slot, purpose }, key),
  decide: (record: Application, action: string, comment: string) =>
    request<unknown>('/m2/applications/' + record.id + '/' + action, 'POST', {
      expectedVersion: record.version,
      comment,
    }),
  history: (id: string) => request<Entry[]>('/m2/applications/' + id + '/history'),
  assignees: () => request<Pick<User, 'id' | 'displayName'>[]>('/m3/maintenance/assignees'),
  orders: (scope: string) => pages<Order>('/m3/work-orders?scope=' + scope),
  async detail(id: string) {
    const data = await request<Order | { order: Order; history: Entry[] }>('/m3/work-orders/' + id)
    return 'order' in data ? { ...data.order, history: data.history } : data
  },
  report: (roomId: number, description: string, clientRequestId: string) =>
    request<unknown>('/m3/work-orders', 'POST', { roomId, description, clientRequestId }),
  process: (order: Order, action: string, fields: Record<string, string | number>) =>
    request<unknown>('/m3/work-orders/' + order.id + '/' + action, 'POST', {
      expectedVersion: order.version,
      ...fields,
    }),
  users: () => pages<User>('/m2/users'),
  roles: () => request<Role[]>('/m2/roles'),
  permissions: async () => (await request<{ code: string }[]>('/m2/permissions')).map((p) => p.code),
  saveUser: ({ id, username, displayName, departmentCode, email }: User, password: string) => {
    const info = { displayName, departmentCode: departmentCode || null, email: email || null }
    return id
      ? request<User>('/m2/users/' + id, 'PATCH', info)
      : request<User>('/m2/users', 'POST', { username, password, ...info })
  },
  setStatus: (id: string, status: string) =>
    request<unknown>('/m2/users/' + id + '/status', 'PUT', { status }),
  assignRoles: (id: string, roleIds: string[]) =>
    request<unknown>('/m2/users/' + id + '/roles', 'PUT', { roleIds }),
  addRole: (name: string, code: string) => request<Role>('/m2/roles', 'POST', { name, code }),
  grant: (id: string, permissionCodes: string[]) =>
    request<unknown>('/m2/roles/' + id + '/permissions', 'PUT', { permissionCodes }),
}
export type Api = typeof http
