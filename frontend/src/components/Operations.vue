<script setup lang="ts">
import { ref, onMounted, onUnmounted } from 'vue'
import { Maximize } from '@lucide/vue'
import { api, notify, useTask } from '../api'
import { day, campusTime, type Code, type Config, type Room } from '../model'
const props = defineProps<{ tab: string }>()
const rooms = ref<Room[]>([])
const id = ref(0)
const code = ref<Code>()
const board = ref<HTMLElement>()
const from = ref(day(-6)),
  to = ref(day())
const configs = ref<Config[]>([])
const stats = ref<Record<string, number>>({})
const labels: Record<string, string> = {
  total: '预约总量',
  pending: '待签到',
  checkedIn: '已签到',
  cancelled: '已取消',
  completed: '已完成',
  violations: '违约次数',
  capacityHours: '可用座位小时数',
  utilization: '座位利用率',
  occupiedHours: '占用小时数',
  activeSeats: '启用座位数',
}
const { run, error, busy } = useTask()
let timer: number
let disposed = false
let retryAt = 0
async function query() {
  stats.value = {}
  if (from.value > to.value) throw new Error('结束日期须晚于或等于开始日期')
  const [start, end, roomId] = [from.value, to.value, id.value] as const
  const result = await api.stats(start, end, roomId)
  if (start === from.value && end === to.value && roomId === id.value) stats.value = result
}
async function refresh() {
  code.value = undefined
  if (!id.value) return
  try {
    code.value = await api.code(id.value)
    retryAt = 0
  } catch (err) {
    retryAt = Date.now() + 15000
    throw err
  }
}
onMounted(() =>
  run(async () => {
    if (props.tab === '系统参数') {
      configs.value = await api.configs()
      return
    }
    if (props.tab === '运营统计') {
      rooms.value = await api.statsRooms()
      await query()
      return
    }
    rooms.value = (await api.rooms(true)).filter((r) => r.status)
    id.value = rooms.value[0]?.id || 0
    if (disposed) return
    timer = window.setInterval(() => {
      if (Date.now() >= retryAt && (!code.value || code.value.validTo <= campusTime())) run(refresh)
    }, 1000)
    await refresh()
  }),
)
onUnmounted(() => {
  disposed = true
  clearInterval(timer)
})
function save(config: Config) {
  run(async () => {
    await api.saveConfig(config.configKey, String(config.configValue))
    notify('参数已保存')
  })
}
</script>
<template>
  <p v-if="error" role="alert">{{ error }}</p>
  <template v-if="tab === '系统参数'">
    <form v-for="c in configs" :key="c.configKey" class="record" @submit.prevent="save(c)">
      <div class="grow">
        <h3>{{ c.description }}</h3>
        <p>{{ c.configKey }}</p>
      </div>
      <input
        style="max-width: 110px"
        type="number"
        :min="
          ['booking.max-hours', 'checkin.code-rotate-seconds', 'noshow.cancel-after-minutes'].includes(
            c.configKey,
          )
            ? 1
            : 0
        "
        :max="c.configKey === 'booking.max-hours' ? 24 : 2147483647"
        required
        :aria-label="c.description"
        v-model="c.configValue"
      />
      <button class="outline" :disabled="busy">保存</button>
    </form>
  </template>
  <template v-else-if="tab === '签到大屏'">
    <div class="row">
      <select aria-label="展示教室" v-model="id" :disabled="busy" @change="run(refresh)">
        <option v-for="r in rooms" :key="r.id" :value="r.id">{{ r.name }}</option>
      </select>
      <button v-if="board?.requestFullscreen" class="outline" @click="board?.requestFullscreen()">
        <Maximize />全屏
      </button>
    </div>
    <div class="board" ref="board">
      <h2>{{ rooms.find((r) => r.id === id)?.name }} · 动态签到码</h2>
      <strong>{{ code?.code || '------' }}</strong>
      <p>{{ code ? '有效至 ' + code.validTo.slice(11, 19) + '，到期自动刷新' : '暂无有效签到码' }}</p>
    </div>
  </template>
  <template v-else>
    <form class="actions" @submit.prevent="run(query)" @change="stats = {}">
      <label class="grow">开始日期<input required type="date" v-model="from" /></label
      ><label class="grow">结束日期<input required type="date" v-model="to" /></label>
      <label class="grow"
        >教室<select aria-label="统计教室" v-model="id">
          <option :value="0">全部教室</option>
          <option v-for="r in rooms" :key="r.id" :value="r.id">{{ r.name }}</option>
        </select></label
      >
      <button class="primary" style="align-self: end" :disabled="busy">查询统计</button>
    </form>
    <div class="stats">
      <div class="inset" v-for="(label, key) in labels" :key="key">
        <p>{{ label }}</p>
        <h1>
          {{
            stats[key] == null
              ? '—'
              : key === 'utilization'
                ? (stats[key] * 100).toFixed(1) + '%'
                : stats[key]
          }}
        </h1>
      </div>
    </div>
    <p>
      违约次数按所选日期和教室统计。利用率为个人预约占用小时数除以按当前开放时间和启用座位计算的可用座位小时数。
    </p>
  </template>
</template>
<style scoped>
.stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(145px, 1fr));
  gap: 12px;
}
.stats h1 {
  color: var(--blue);
  margin-top: 10px;
}
.board {
  text-align: center;
  padding: 60px 0;
  border-radius: 12px;
  background: var(--light);
  display: grid;
  place-content: center;
}
.board strong {
  font-size: clamp(35px, 10vw, 160px);
  letter-spacing: 0.12em;
  color: var(--blue);
}
.board:fullscreen strong {
  font-size: 16vw;
}
.actions label {
  min-width: 145px;
}
</style>
