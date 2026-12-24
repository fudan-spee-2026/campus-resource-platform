// Loaded only by the development demo. No requests or credentials are stored.
import { reactive } from 'vue'
import {
  campusTime,
  canCheckout,
  type Booking,
  instant,
  releaseAction,
  overlap,
  permissions,
  validateSlot,
  within,
  type Slot,
  type Entry,
  type Application,
  type Reviewed,
  type Order,
} from '../model'
import { can, identity, type Api } from './http'
import { seed } from './fixtures'

const storageKey = 'campus-demo-v1'
const saved = localStorage.getItem(storageKey)
export const db = reactive<ReturnType<typeof seed>>(saved ? JSON.parse(saved) : seed())
function save() {
  localStorage.setItem(storageKey, JSON.stringify(db))
}
export function reset() {
  localStorage.removeItem(storageKey)
  sessionStorage.removeItem('campus-profile')
  location.reload()
}
// Role arrays can contain nested Vue proxies. Round-trip the same JSON shape as the HTTP adapter.
function copy<T>(value: T): T {
  return JSON.parse(JSON.stringify(value))
}
function requireThat(value: unknown, message = '当前身份无权操作'): asserts value {
  if (!value) throw new Error(message)
}
export function switchUser(id: string) {
  const user =
    db.users.find((u) => u.id === id && u.status === 'ACTIVE') ||
    db.users.find((u) => u.status === 'ACTIVE')!
  identity.value = { user, permissions: user.roles.flatMap((r) => r.permissions) }
  sessionStorage.setItem('campus-profile', user.id)
}
const actor = () => identity.value!.user.id
export const setting = (key: string) => Number(db.configs.find((c) => c.configKey === key)!.configValue)
function room(id: number) {
  const found = db.rooms.find((r) => r.id === id && r.status)
  requireThat(found, '教室已停用')
  return found
}
// 与 M1 一致，提前离开后仅保留已过去的整小时占用。
function bookingHours(b: Booking) {
  if (b.status === 3) return 0
  if (!b.checkoutTime) return b.endHour - b.startHour
  const elapsed = Date.parse(b.checkoutTime + '+08:00') - instant(b)
  return Math.max(0, Math.floor(elapsed / 3600000))
}
function occupies(b: Booking, slot: Slot) {
  const hours = bookingHours(b)
  return hours > 0 && overlap({ ...b, endHour: b.startHour + hours }, slot)
}
export function unavailable(roomId: number, slot: Slot, seatId?: number) {
  if (
    db.orders.some(
      (o) => o.roomId === roomId && ['IN_PROGRESS', 'PENDING_ACCEPTANCE'].includes(o.status),
    )
  )
    return '维修下架'
  if (db.applications.some((a) => a.roomId === roomId && a.status === 'APPROVED' && overlap(a, slot)))
    return '整室占用'
  if (seatId && db.bookings.some((b) => b.seatId === seatId && occupies(b, slot))) return '已预约'
  return ''
}
function cancel(reason: string, roomId: number, seatId?: number) {
  for (const b of db.bookings) {
    if (
      b.roomId === roomId &&
      (!seatId || seatId === b.seatId) &&
      b.status === 0 &&
      instant(b) > Date.now()
    ) {
      b.status = 3
      b.cancelReason = reason
    }
  }
}
function entry(type: string, comment = '', operatorId = actor()): Entry {
  return { type, comment, operatorId, createdAt: campusTime() }
}
export function sweep() {
  let changed = false
  for (const b of db.bookings) {
    const elapsed = (Date.now() - instant(b)) / 60000
    if (b.status === 0 && elapsed >= setting('noshow.cancel-after-minutes')) {
      b.status = 3
      b.cancelReason = 'NOSHOW'
      changed = true
    }
    if (b.status === 1 && elapsed >= (b.endHour - b.startHour) * 60) {
      b.status = 2
      changed = true
    }
  }
  for (const a of db.applications) {
    if (a.status.startsWith('PENDING') && a.expiresAt! <= campusTime()) {
      a.status = 'EXPIRED'
      a.version++
      db.logs[a.id].push(entry('超时撤销', '', '系统'))
      changed = true
    }
  }
  for (const o of db.orders) {
    if (
      o.deadlineAt &&
      o.deadlineAt <= campusTime() &&
      !o.escalatedAt &&
      ['ASSIGNED', 'IN_PROGRESS'].includes(o.status)
    ) {
      o.escalatedAt = campusTime()
      o.history.push(entry('超时升级', '', '系统'))
      changed = true
    }
  }
  if (changed) save()
}
function currentCode(id: number) {
  room(id)
  const interval = setting('checkin.code-rotate-seconds') * 1000
  const cycle = Math.floor(Date.now() / interval)
  return {
    code: String((cycle * 37 + id * 307) % 1000000).padStart(6, '0'),
    validTo: campusTime((cycle + 1) * interval),
  }
}
function own(id: number) {
  const found = db.bookings.find((b) => b.id === id && b.owner === actor())
  requireThat(found, '未找到本人预约')
  return found
}
function place(seatId: number, slot: Slot) {
  sweep()
  const seat = db.seats.find((s) => s.id === seatId && s.status)
  requireThat(seat, '座位不可用')
  const r = room(seat.roomId)
  const message = validateSlot(slot, setting('booking.max-hours')) || unavailable(r.id, slot, seatId)
  requireThat(!message, message)
  requireThat(!r.department || r.department === identity.value!.user.departmentCode, '仅限本院系预约')
  requireThat(within(r, slot), '不在开放时间内')
  requireThat(
    !db.bookings.some(
      (b) => b.owner === actor() && (b.status === 0 || b.status === 1) && overlap(b, slot),
    ),
    '你在该时段已有预约，请到「我的预约」查看',
  )
  const b = {
    ...slot,
    id: db.bookings.length + 1,
    owner: actor(),
    seatId,
    seatNo: seat.seatNo,
    roomId: r.id,
    roomName: r.name,
    status: 0,
  }
  db.bookings.unshift(b)
  save()
  return b
}
const stage = (a: Application) =>
  a.status === 'PENDING_L1' ? 'classroom:approve:l1' : 'classroom:approve:l2'
function reviewable(a: Application) {
  return (
    a.status.startsWith('PENDING') &&
    a.applicantId !== actor() &&
    can(stage(a)) &&
    !db.logs[a.id].some((e) => e.operatorId === actor())
  )
}
function processOrder(o: Order, action: string, f: Record<string, string | number>) {
  const mine = o.assigneeId === actor() && can('maintenance:work')
  switch (action) {
    case 'assignment': {
      requireThat(
        can('maintenance:dispatch') && ['REPORTED', 'ASSIGNED', 'IN_PROGRESS'].includes(o.status),
      )
      const user = db.users.find(
        (u) =>
          u.id === f.assigneeId &&
          u.status === 'ACTIVE' &&
          u.roles.some((r) => r.permissions.includes('maintenance:work')),
      )
      requireThat(user && user.id !== o.assigneeId, '请选择其他在岗维修员')
      if (o.assigneeId) requireThat(f.reason, '请说明改派原因')
      if (o.status === 'REPORTED') o.status = 'ASSIGNED'
      o.assigneeId = user.id
      o.deadlineAt ??= campusTime(Date.now() + 86400000)
      o.history.push(entry('派单给' + user.displayName, String(f.reason || '')))
      break
    }
    case 'start':
      requireThat(mine && o.status === 'ASSIGNED')
      o.status = 'IN_PROGRESS'
      cancel('REPAIR', o.roomId)
      o.history.push(entry('开始维修'))
      break
    case 'completion':
      requireThat(mine && o.status === 'IN_PROGRESS' && f.completionSummary)
      o.status = 'PENDING_ACCEPTANCE'
      o.history.push(entry('提交完工', String(f.completionSummary)))
      break
    case 'acceptance': {
      const accepted = f.decision === 'ACCEPT'
      requireThat(
        can('maintenance:accept') &&
          o.status === 'PENDING_ACCEPTANCE' &&
          actor() !== o.assigneeId &&
          (accepted || f.reason),
      )
      o.status = accepted ? 'ACCEPTED' : 'IN_PROGRESS'
      o.history.push(entry(accepted ? '验收通过' : '驳回返工', String(f.reason || '')))
      break
    }
    case 'evaluation':
      requireThat(
        can('maintenance:evaluate') && o.reporterId === actor() && o.status === 'ACCEPTED' && !o.rating,
      )
      o.rating = Number(f.rating)
      o.comment = String(f.comment)
      o.history.push(entry('评价 ' + o.rating + ' 星', o.comment))
      break
    default:
      throw new Error('未知工单操作')
  }
  o.version++
  save()
}

export const local: Api = {
  async rooms(admin = false) {
    return db.rooms.filter((r) => admin || r.status).map(copy)
  },
  async statsRooms() {
    return db.rooms.map(copy)
  },
  async policy() {
    return { maxHours: setting('booking.max-hours') }
  },
  async seats(id, admin = false) {
    return db.seats.filter((s) => s.roomId === id && (admin || s.status)).map(copy)
  },
  async book(id, slot) {
    return place(id, slot)
  },
  async bookings() {
    sweep()
    return db.bookings.filter((b) => b.owner === actor()).map(copy)
  },
  async cancel(id) {
    const b = own(id)
    requireThat(!b.status && instant(b) > Date.now(), '预约已开始或已取消')
    b.status = 3
    b.cancelReason = 'USER'
    save()
    return b
  },
  async checkout(id) {
    const b = own(id)
    if (b.checkoutTime) return copy(b)
    const now = Date.now()
    requireThat(canCheckout(b, now), '仅已签到且未结束的预约可以提前离开')
    b.status = 2
    b.checkoutTime = campusTime(now)
    save()
    return copy(b)
  },
  async repeat(id, date) {
    const { seatId, startHour, endHour } = own(id)
    return place(seatId, { date, startHour, endHour })
  },
  async code(id) {
    return currentCode(id)
  },
  async checkin(code) {
    sweep()
    const b = db.bookings.find(
      (b) =>
        b.owner === actor() &&
        !b.status &&
        currentCode(b.roomId).code === code &&
        instant(b) - Date.now() <= setting('checkin.pre-window-minutes') * 60000,
    )
    requireThat(b, '签到码无效或没有匹配的待签到预约')
    b.status = 1
    b.checkinTime = campusTime()
    save()
  },
  async saveRoom(r) {
    requireThat(!db.rooms.some((x) => x.id !== r.id && x.name === r.name), '教室名称重复')
    if (r.id) {
      Object.assign(
        db.rooms.find((x) => x.id === r.id)!,
        r,
      )
      if (!r.status) cancel('ROOM_DISABLED', r.id)
    } else {
      r.id = db.rooms.length + 1
      db.rooms.push(copy(r))
    }
    save()
    return r
  },
  async addSeats(roomId, items) {
    const created = []
    for (const item of items) {
      if (db.seats.some((s) => s.roomId === roomId && s.seatNo === item.seatNo)) continue
      const seat = { id: db.seats.length + 1, roomId, status: 1, ...item }
      db.seats.push(seat)
      created.push(seat)
    }
    save()
    return created
  },
  async saveSeat(s) {
    Object.assign(
      db.seats.find((x) => x.id === s.id)!,
      s,
    )
    if (!s.status) cancel('SEAT_DISABLED', s.roomId, s.id)
    save()
    return s
  },
  async configs() {
    return copy(db.configs)
  },
  async saveConfig(key, value) {
    const c = db.configs.find((x) => x.configKey === key)!
    c.configValue = value
    save()
    return c
  },
  async stats(from, to, id) {
    sweep()
    const all = db.bookings.filter((b) => b.date >= from && b.date <= to)
    const rows = all.filter((b) => !id || id === b.roomId)
    const days = (Date.parse(to) - Date.parse(from)) / 86400000 + 1
    const enabled = db.rooms.filter((r) => r.status && (!id || id === r.id))
    const seats = db.seats.filter((s) => s.status && enabled.some((r) => r.id === s.roomId))
    const capacityHours = enabled.reduce(
      (n, r) =>
        n +
        days *
          seats.filter((s) => s.roomId === r.id).length *
          ((Number(r.closeTime.slice(0, 2)) || 24) - Number(r.openTime.slice(0, 2))),
      0,
    )
    const occupiedHours = rows.reduce(
      (n, b) => n + (seats.some((s) => s.id === b.seatId) ? bookingHours(b) : 0),
      0,
    )
    const count = (status: number) => rows.filter((b) => b.status === status).length
    return {
      total: rows.length,
      pending: count(0),
      checkedIn: count(1),
      cancelled: count(3),
      completed: count(2),
      violations: rows.filter((b) => b.cancelReason === 'NOSHOW').length,
      activeSeats: seats.length,
      occupiedHours,
      capacityHours,
      utilization: capacityHours ? occupiedHours / capacityHours : 0,
    }
  },
  async reviewed({ room, date, decision, page, size }) {
    requireThat(can('classroom:approve:l1') || can('classroom:approve:l2'))
    sweep()
    const rows: Reviewed[] = []
    for (const application of db.applications) {
      if (!application.roomName.toLowerCase().includes(room.toLowerCase())) continue
      const events = db.logs[application.id]
      const level = events.findIndex((event) => event.operatorId === actor())
      if (level < 1 || level > 2 || !can('classroom:approve:l' + level)) continue
      const event = events[level]
      // Existing local demo sessions stored the resulting status as the event type.
      if (
        ![
          'LEVEL_ONE_APPROVED',
          'LEVEL_TWO_APPROVED',
          'PENDING_L2',
          'APPROVED',
          'CONFLICT',
          'REJECTED',
        ].includes(event.type)
      )
        continue
      const result = event.type === 'REJECTED' ? 'REJECT' : 'APPROVE'
      if (decision && decision !== result) continue
      if (date && !event.createdAt.startsWith(date)) continue
      rows.push({
        application,
        level,
        decision: result,
        reviewedAt: event.createdAt,
        comment: event.comment,
      })
    }
    rows.sort(
      (a, b) =>
        b.reviewedAt.localeCompare(a.reviewedAt) || Number(b.application.id) - Number(a.application.id),
    )
    return { total: rows.length, records: copy(rows.slice((page - 1) * size, page * size)) }
  },
  async applications(review) {
    sweep()
    return db.applications.filter((a) => (review ? reviewable(a) : a.applicantId === actor())).map(copy)
  },
  async apply(roomId, slot, purpose) {
    requireThat(can('classroom:apply'))
    const r = room(roomId)
    requireThat(
      within(r, slot) && (!r.department || r.department === identity.value!.user.departmentCode),
      '不符合教室开放条件',
    )
    const id = String(db.applications.length + 1)
    db.applications.unshift({
      ...slot,
      id,
      roomId,
      roomName: r.name,
      applicantId: actor(),
      purpose,
      status: 'PENDING_L1',
      version: 1,
      expiresAt: campusTime(Math.min(instant(slot), Date.now() + 86400000)),
    })
    db.logs[id] = [entry('提交申请')]
    save()
  },
  async decide(record, action, comment) {
    sweep()
    const a = db.applications.find((a) => a.id === record.id)!
    requireThat(a.version === record.version, '申请已更新，请刷新')
    if (action === 'cancel' && a.status === 'APPROVED') {
      requireThat(a.applicantId === actor())
      const type = releaseAction(a)
      requireThat(type, '预约已结束，不能取消')
      const early = type === 'endEarly'
      a.status = early ? 'ENDED_EARLY' : 'CANCELLED'
      a.version += 2
      db.logs[a.id].push(
        entry(early ? 'ENDING_EARLY' : 'CANCELLING', comment),
        entry(early ? 'ENDED_EARLY' : 'RESERVATION_CANCELLED', '', 'SYSTEM'),
      )
      save()
      return
    }
    requireThat(a.status.startsWith('PENDING'), '申请已更新，请刷新')
    if (action === 'cancel') {
      requireThat(a.applicantId === actor())
      a.status = 'CANCELLED'
    } else {
      requireThat(reviewable(a))
      if (action === 'reject') {
        requireThat(comment, '请填写驳回理由')
        a.status = 'REJECTED'
      } else if (a.status === 'PENDING_L1') a.status = 'PENDING_L2'
      else {
        const conflict =
          unavailable(a.roomId, a) ||
          db.bookings.some((b) => b.roomId === a.roomId && occupies(b, a)) ||
          !within(room(a.roomId), a)
        a.status = conflict ? 'CONFLICT' : 'APPROVED'
      }
    }
    a.version++
    const logs = db.logs[a.id]
    if (a.status === 'APPROVED' || a.status === 'CONFLICT') {
      logs.push(
        entry('LEVEL_TWO_APPROVED', comment),
        entry(a.status === 'APPROVED' ? 'CONFIRMED' : 'CONFLICT', '', 'SYSTEM'),
      )
    } else {
      logs.push(entry(a.status === 'PENDING_L2' ? 'LEVEL_ONE_APPROVED' : a.status, comment))
    }
    save()
  },
  async history(id) {
    return copy(db.logs[id])
  },
  async assignees() {
    return db.users
      .filter(
        (u) => u.status === 'ACTIVE' && u.roles.some((r) => r.permissions.includes('maintenance:work')),
      )
      .map(({ id, displayName }) => ({ id, displayName }))
  },
  async orders(scope) {
    sweep()
    return db.orders
      .filter((o) =>
        scope === 'ALL'
          ? can('maintenance:read:all')
          : scope === 'ASSIGNED'
            ? o.assigneeId === actor()
            : o.reporterId === actor(),
      )
      .map(copy)
  },
  async detail(id) {
    return copy(db.orders.find((o) => o.id === id)!)
  },
  async report(roomId, description) {
    requireThat(can('maintenance:report'))
    db.orders.unshift({
      id: String(db.orders.length + 1),
      roomId,
      roomName: room(roomId).name,
      reporterId: actor(),
      description,
      status: 'REPORTED',
      version: 1,
      createdAt: campusTime(),
      history: [entry('提交报修')],
    })
    save()
  },
  async process(record, action, fields) {
    const o = db.orders.find((o) => o.id === record.id)!
    requireThat(o.version === record.version, '工单已更新，请刷新')
    processOrder(o, action, fields)
  },
  async users() {
    return copy(db.users)
  },
  async roles() {
    return copy(db.roles)
  },
  async permissions() {
    return permissions
  },
  async saveUser(u) {
    requireThat(!db.users.some((x) => x.id !== u.id && x.username === u.username), '账号已存在')
    if (u.id)
      Object.assign(
        db.users.find((x) => x.id === u.id)!,
        u,
      )
    else {
      u.id = String(db.users.length + 1)
      db.users.push(copy(u))
    }
    save()
    return u
  },
  async setStatus(id, status) {
    requireThat(id !== actor())
    db.users.find((u) => u.id === id)!.status = status
    save()
  },
  async assignRoles(id, ids) {
    requireThat(id !== actor())
    db.users.find((u) => u.id === id)!.roles = db.roles.filter((r) => ids.includes(r.id))
    save()
  },
  async addRole(name, code) {
    requireThat(!db.roles.some((r) => r.code === code), '角色编码已存在')
    const r = { id: String(db.roles.length + 1), name, code, status: 'ACTIVE', permissions: [] }
    db.roles.push(r)
    save()
    return r
  },
  async grant(id, codes) {
    requireThat(!identity.value!.user.roles.some((r) => r.id === id), '不能修改自己的角色权限')
    const role = db.roles.find((r) => r.id === id)!
    role.permissions = codes
    for (const u of db.users) u.roles = u.roles.map((r) => (r.id === id ? role : r))
    save()
  },
}
