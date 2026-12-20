import {
  day,
  nextSlot,
  m1Permissions,
  type Application,
  type Booking,
  type Config,
  type Entry,
  type Order,
  type Role,
  type Room,
  type Seat,
  type User,
} from '../model'

export function seed() {
  const rooms: Room[] = []
  const seats: Seat[] = []
  const bookings: (Booking & { owner: string })[] = []
  const slot = nextSlot()
  const buildings = ['光华楼', '光华楼', '第二教学楼', '文科图书馆', '第三教学楼', '理科图书馆']
  const names = [
    '光华楼西辅楼 204',
    '光华楼西辅楼 206',
    '第二教学楼 310',
    '文科图书馆 302',
    '第三教学楼 102',
    '理科图书馆 201',
  ]
  names.forEach((name, i) => {
    const id = i + 1
    rooms.push({
      id,
      name,
      building: buildings[i],
      department: i === 3 ? '中文系' : '',
      openTime: i === 3 ? '09:00' : '08:00',
      closeTime: i === 3 ? '21:00' : '22:00',
      status: 1,
    })
    for (let j = 1; j <= [40, 32, 48, 24, 40, 56][i]; j++) {
      const seat = {
        id: seats.length + 1,
        roomId: id,
        seatNo: String(j).padStart(2, '0'),
        hasPower: [1, 2, 7, 0].includes(j % 8),
        status: 1,
      }
      seats.push(seat)
      if (i === 0 ? [3, 6, 10, 11, 15, 20, 21, 25, 28, 31, 38].includes(j) : j % (i + 1) === 0)
        bookings.push({
          id: bookings.length + 1,
          seatId: seat.id,
          seatNo: seat.seatNo,
          roomId: id,
          roomName: name,
          ...slot,
          status: 0,
          owner: 'guest' + seat.id,
        })
    }
  })
  bookings.push({
    id: bookings.length + 1,
    seatId: 2,
    seatNo: '02',
    roomId: 1,
    roomName: names[0],
    date: day(-1),
    startHour: 10,
    endHour: 12,
    status: 2,
    owner: '1',
  })
  const configs: Config[] = [
    ['booking.max-hours', '4', '单次预约上限（小时）'],
    ['remind.before-start-minutes', '15', '预约前提醒（分钟）'],
    ['remind.after-start-minutes', '10', '未签到提醒（分钟）'],
    ['noshow.cancel-after-minutes', '15', '违约取消窗口（分钟）'],
    ['checkin.code-rotate-seconds', '300', '签到码轮换周期（秒）'],
    ['checkin.pre-window-minutes', '60', '可提前签到（分钟）'],
  ].map(([configKey, configValue, description]) => ({ configKey, configValue, description }))
  const roles: Role[] = [
    {
      name: '学生',
      code: 'STUDENT',
      permissions: [
        'classroom:apply',
        'maintenance:report',
        'maintenance:read:self',
        'maintenance:evaluate',
      ],
    },
    { name: '初审员', code: 'REVIEWER', permissions: ['classroom:approve:l1'] },
    { name: '复审员', code: 'FINAL', permissions: ['classroom:approve:l2'] },
    {
      name: '管理员',
      code: 'ADMIN',
      permissions: [
        ...m1Permissions,
        'user:manage',
        'role:manage',
        'maintenance:read:all',
        'maintenance:dispatch',
        'maintenance:accept',
      ],
    },
    { name: '维修员', code: 'WORKER', permissions: ['maintenance:work', 'maintenance:read:assigned'] },
  ].map((r, i) => ({ ...r, id: String(i + 1), status: 'ACTIVE' }))
  const users: User[] = roles.map((role, i) => ({
    id: role.id,
    username: role.code.toLowerCase(),
    displayName: ['林同学', '周老师', '李老师', '陈老师', '王师傅'][i],
    departmentCode: '计算机学院',
    roles: [role],
    status: 'ACTIVE',
  }))
  users.push({ ...users[4], username: 'worker2', id: '6', displayName: '顾师傅' })
  return {
    rooms,
    seats,
    bookings,
    configs,
    roles,
    users,
    applications: [] as Application[],
    logs: {} as Record<string, Entry[]>,
    orders: [] as Order[],
  }
}
