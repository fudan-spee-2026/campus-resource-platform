export interface Room {
  id: number
  name: string
  building: string
  department?: string
  openTime: string
  closeTime: string
  status: number
}
export interface Seat {
  id: number
  roomId: number
  seatNo: string
  hasPower: boolean
  unavailableReason?: 'RESERVED' | 'ROOM_BLOCKED' | 'MAINTENANCE'
  status: number
}
export interface Slot {
  date: string
  startHour: number
  endHour: number
}
export interface Booking extends Slot {
  id: number
  roomId: number
  seatId: number
  roomName: string
  seatNo: string
  status: number
  cancelReason?: string
  checkinTime?: string
  checkoutTime?: string
}
export interface Config {
  configKey: string
  configValue: string
  description: string
}
export interface Code {
  code: string
  validTo: string
}
export interface Role {
  id: string
  name: string
  code: string
  permissions: string[]
  status: string
}
export interface User {
  id: string
  username: string
  displayName: string
  departmentCode?: string
  email?: string
  status: string
  roles: Role[]
}
export interface Identity {
  user: User
  permissions: string[]
}
export interface Entry {
  type: string
  comment?: string
  createdAt: string
  operatorId: string
}
export interface Application extends Slot {
  id: string
  applicantId: string
  roomId: number
  roomName: string
  purpose: string
  status: string
  version: number
  expiresAt?: string
}
export interface ReviewQuery {
  room: string
  date: string
  decision: string
  page: number
  size: number
}
export interface Reviewed {
  application: Application
  level: number
  decision: 'APPROVE' | 'REJECT'
  reviewedAt: string
  comment?: string | null
}
export interface Order {
  id: string
  roomId: number
  roomName: string
  reporterId: string
  assigneeId?: string
  description: string
  status: string
  version: number
  createdAt: string
  deadlineAt?: string
  escalatedAt?: string
  rating?: number
  comment?: string
  history: Entry[]
}
export const m1Permissions = ['room:manage', 'seat:manage', 'reservation:read:all', 'config:manage']
export const permissions = [
  ...m1Permissions,
  'user:manage',
  'role:manage',
  'classroom:apply',
  'classroom:approve:l1',
  'classroom:approve:l2',
  'maintenance:report',
  'maintenance:read:self',
  'maintenance:read:assigned',
  'maintenance:read:all',
  'maintenance:dispatch',
  'maintenance:work',
  'maintenance:accept',
  'maintenance:evaluate',
]
export const pad = (n: number) => String(n).padStart(2, '0')
export const hour = (n: number) => pad(n) + ':00'
export const range = (slot: Slot) => hour(slot.startHour) + ' – ' + hour(slot.endHour)
export const stamp = (time?: string) => time?.replace('T', ' ').slice(0, 16)
// Campus time is UTC+8, independent of the device's local zone.
export const campusTime = (ms = Date.now()) => new Date(ms + 8 * 3600000).toISOString().slice(0, 19)
export const day = (offset = 0) => campusTime(Date.now() + offset * 86400000).slice(0, 10)
export const instant = (slot: Slot) => Date.parse(slot.date + 'T' + hour(slot.startHour) + ':00+08:00')
export const canCheckout = (booking: Booking, now = Date.now()) =>
  booking.status === 1 && now < instant({ ...booking, startHour: booking.endHour })
export const hours = Array.from({ length: 25 }, (_, i) => i)
export function nextSlot(): Slot {
  const next = Math.max(8, Number(campusTime().slice(11, 13)) + 1)
  const startHour = next >= 21 ? 9 : next
  return { date: day(next >= 21 ? 1 : 0), startHour, endHour: startHour + 2 }
}
export function within(room: Room, slot: Slot) {
  return (
    room.status === 1 &&
    hour(slot.startHour) >= room.openTime.slice(0, 5) &&
    (room.closeTime.startsWith('00:00') || hour(slot.endHour) <= room.closeTime.slice(0, 5))
  )
}
export const overlap = (a: Slot, b: Slot) =>
  a.date === b.date && a.startHour < b.endHour && b.startHour < a.endHour
export function validateSlot(slot: Slot, max = 24) {
  if (!slot.date || instant(slot) <= Date.now()) return '请选择未来的预约时间'
  if (slot.startHour >= slot.endHour) return '结束时间须晚于开始时间'
  if (slot.endHour - slot.startHour > max) return '单次预约最多 ' + max + ' 小时'
  return ''
}
export const cancelReasons: Record<string, string> = {
  USER: '主动取消',
  NOSHOW: '超时未签到 · 违约',
  REPAIR: '维修下架',
  ROOM_DISABLED: '教室停用',
  SEAT_DISABLED: '座位停用',
}
export const bookingLabels = ['待签到', '已签到', '已完成', '已取消']
export function releaseAction(a: Application, now = Date.now()) {
  if (a.status !== 'APPROVED') return ''
  if (now < instant(a)) return 'cancelBooking'
  return now < instant({ ...a, startHour: a.endHour }) ? 'endEarly' : ''
}

export const appLabels: Record<string, string> = {
  PENDING_L1: '待初审',
  PENDING_L2: '待复审',
  CONFIRMING: '占用确认中',
  APPROVED: '已通过',
  CANCELLING: '取消中，正在释放座位',
  ENDING_EARLY: '提前结束中，正在释放座位',
  ENDED_EARLY: '已提前结束',
  REJECTED: '已驳回',
  EXPIRED: '已超时撤销',
  CANCELLED: '已撤销',
  CONFLICT: '占用冲突',
}
export const orderLabels: Record<string, string> = {
  REPORTED: '待派单',
  ASSIGNED: '待开工',
  IN_PROGRESS: '维修中',
  PENDING_ACCEPTANCE: '待验收',
  ACCEPTED: '已验收',
}
