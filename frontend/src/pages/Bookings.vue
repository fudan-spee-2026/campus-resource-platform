<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { ScanLine, CalendarDays, RotateCw } from '@lucide/vue'
import { api, useTask, notify } from '../api'
import { bookingLabels, cancelReasons, day, instant, range, stamp, type Booking } from '../model'
import Modal from '../components/Modal.vue'
const items = ref<Booking[]>([])
const filter = ref(-1)
const active = ref<Booking>()
const action = ref('')
const date = ref('')
const code = ref('')
const { busy, error, run } = useTask()
const tabs = ['全部', '待签到', '已签到', '已完成', '已取消', '违约记录']
const rows = computed(() =>
  items.value.filter(
    (b) =>
      filter.value === -1 ||
      b.status === filter.value ||
      (filter.value === 4 && b.cancelReason === 'NOSHOW'),
  ),
)
function load() {
  run(async () => {
    items.value = await api.bookings()
  })
}
onMounted(load)
function open(name: string, b?: Booking) {
  error.value = ''
  active.value = b
  action.value = name
  date.value = day(1)
  code.value = ''
}
function confirm() {
  run(async () => {
    if (action.value === '取消预约') await api.cancel(active.value!.id)
    else if (action.value === '再次预约') {
      if (instant({ ...active.value!, date: date.value }) <= Date.now())
        throw new Error('请选择未来的时段')
      await api.repeat(active.value!.id, date.value)
    } else await api.checkin(code.value)
    notify(action.value + '成功')
    action.value = ''
    filter.value = -1
    items.value = await api.bookings()
  })
}
function closeDialog() {
  action.value = ''
  error.value = ''
}
</script>
<template>
  <div class="heading row spread">
    <h1>我的预约</h1>
    <button class="primary" @click="open('录码签到')"><ScanLine />录码签到</button>
  </div>
  <section class="card panel stack">
    <div class="row spread">
      <div class="tabs">
        <button
          v-for="(t, i) in tabs"
          :key="t"
          :class="{ active: i === filter + 1 }"
          @click="filter = i - 1"
        >
          {{ t }}
        </button>
      </div>
      <button class="icon" aria-label="刷新预约" @click="load"><RotateCw /></button>
    </div>
    <p v-if="error && !action" role="alert">{{ error }}</p>
    <article v-for="b in rows" :key="b.id" class="record">
      <span class="tile"><CalendarDays /></span>
      <div class="grow">
        <h3>
          {{ b.roomName }} · {{ b.seatNo }} 号座位
          <small :class="{ muted: b.status > 1 }">{{ bookingLabels[b.status] }}</small>
        </h3>
        <p>
          {{ b.date }}　{{ range(b) }}　{{
            b.cancelReason ? cancelReasons[b.cancelReason] || b.cancelReason : stamp(b.checkinTime)
          }}
        </p>
      </div>
      <div class="actions">
        <button
          class="text danger"
          v-if="!b.status && instant(b) > Date.now()"
          @click="open('取消预约', b)"
        >
          取消预约
        </button>
        <button class="outline" @click="open('再次预约', b)">再次预约</button>
      </div>
    </article>
    <div class="empty" v-if="!rows.length && !error">
      {{ busy ? '正在加载…' : '暂无相关预约' }} <RouterLink to="/">去选座</RouterLink>
    </div>
  </section>
  <Modal v-if="action" :title="action" :error="error" :busy="busy" @close="closeDialog">
    <form class="stack" @submit.prevent="confirm">
      <div v-if="active" class="inset">
        {{ active.roomName }} · {{ active.seatNo }} 号座位
        <p>{{ action === '取消预约' ? active.date : '' }} {{ range(active) }}</p>
      </div>
      <label v-if="action === '再次预约'"
        >预约日期<input type="date" :min="day()" required v-model="date"
      /></label>
      <label v-if="action === '录码签到'"
        >请输入教室大屏上的六位动态码<input
          inputmode="numeric"
          maxlength="6"
          required
          pattern="[0-9]{6}"
          placeholder="六位签到码"
          v-model.trim="code"
      /></label>
      <p v-if="action === '取消预约'">取消后座位将立即释放。</p>
      <button class="primary" :disabled="busy">确认{{ action }}</button>
    </form>
  </Modal>
</template>
