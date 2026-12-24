<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import {
  MapPin,
  Search,
  Zap,
  Clock3,
  Building2,
  LibraryBig,
  ArrowRight,
  ChevronRight,
  BookOpen,
  Check,
  RotateCw,
  PlugZap,
  Info,
} from '@lucide/vue'
import { api, sandbox, demo, identity, notify, useTask } from '../api'
import { nextSlot, range, validateSlot, within, type Room, type Seat } from '../model'
import TimeRange from '../components/TimeRange.vue'
import Campus from '../components/Campus.vue'
import Modal from '../components/Modal.vue'
const router = useRouter()
const slot = ref(nextSlot())
const building = ref('')
const power = ref(false)
const search = ref('')
const rooms = ref<Room[]>([])
const seats = ref<Record<number, Seat[]>>({})
const current = ref(0)
const selected = ref<Seat>()
const modal = ref(false)
const { run, busy, error } = useTask()
const { run: submit, busy: sending, error: failure } = useTask()
const max = ref(4)
const invalid = computed(() => validateSlot(slot.value, max.value))
const buildings = computed(() => [...new Set(rooms.value.map((r) => r.building))])
const filtered = computed(() =>
  rooms.value.filter(
    (r) =>
      (!building.value || r.building === building.value) &&
      (r.name + r.building).toLowerCase().includes(search.value.toLowerCase()),
  ),
)
const room = computed(() => filtered.value.find((r) => r.id === current.value) || filtered.value[0])
const visible = computed(() => seats.value[room.value?.id] || [])
function blocked(r: Room) {
  if (!within(r, slot.value)) return '非开放时段'
  if (r.department && r.department !== identity.value?.user.departmentCode) return '限' + r.department
  return ''
}
const reasons = { RESERVED: '已预约', ROOM_BLOCKED: '整室占用', MAINTENANCE: '维修下架' }
function roomHold(r: Room) {
  if (sandbox) return sandbox.unavailable(r.id, slot.value)
  const code = seats.value[r.id]?.[0]?.unavailableReason
  return code && code !== 'RESERVED' ? reasons[code] : ''
}
function reason(s: Seat) {
  if (s.unavailableReason) return reasons[s.unavailableReason] || '不可选'
  return sandbox?.unavailable(s.roomId, slot.value, s.id) || (power.value && !s.hasPower ? '无插座' : '')
}
function count(r: Room) {
  return seats.value[r.id]?.filter((s) => !reason(s)).length
}
watch([slot, power, room], () => (selected.value = undefined), { deep: true })
function load() {
  selected.value = undefined
  run(async () => {
    sandbox?.sweep()
    const [directory, policy] = await Promise.all([api.rooms(), api.policy()])
    max.value = policy.maxHours
    rooms.value = directory
    seats.value = {}
    if (!demo) void fetchSeats(room.value)
    if (demo) for (const r of rooms.value) seats.value[r.id] = await api.seats(r.id)
  })
}
const seatError = ref('')
let sequence = 0
async function fetchSeats(r?: Room) {
  if (demo) return
  const version = ++sequence
  seatError.value = ''
  seats.value = {}
  if (!r || invalid.value || blocked(r)) return
  try {
    const data = await api.seats(r.id, false, slot.value)
    if (version === sequence) seats.value[r.id] = data
  } catch (e) {
    if (version === sequence) seatError.value = (e as Error).message
  }
}
watch(
  [() => room.value?.id, slot],
  () => {
    if (!busy.value) void fetchSeats(room.value)
  },
  { deep: true },
)
onMounted(load)
function reserve() {
  submit(async () => {
    const message = validateSlot(slot.value, max.value)
    if (message) throw new Error(message)
    try {
      await api.book(selected.value!.id, slot.value)
    } catch (e) {
      if (!demo) {
        modal.value = false
        selected.value = undefined
        await fetchSeats(room.value)
        error.value = (e as Error).message
        return
      }
      throw e
    }
    modal.value = false
    notify('预约成功，可在我的预约中签到')
    await router.push('/bookings')
  })
}
function showConfirmation() {
  failure.value = ''
  modal.value = true
}
</script>
<template>
  <div class="banner">
    <Campus />
    <div>
      <h1>自习座位预约</h1>
      <p>
        同一时段只能预约一个座位。
        {{
          demo
            ? '单次最多预约 ' +
              max +
              ' 小时，请在开始后 ' +
              sandbox?.setting('noshow.cancel-after-minutes') +
              ' 分钟内签到。'
            : '按整点预约，单次最多 ' + max + ' 小时。到达教室后请使用大屏上的动态码签到。'
        }}
      </p>
    </div>
  </div>
  <section class="filters card">
    <TimeRange v-model="slot" />
    <label class="field"
      ><MapPin /><select v-model="building" aria-label="楼栋">
        <option value="">全部楼栋</option>
        <option v-for="b in buildings" :key="b">{{ b }}</option>
      </select></label
    >
    <label class="toggle row"
      ><PlugZap />仅看带插座<input type="checkbox" v-model="power" role="switch"
    /></label>
    <button class="primary" @click="load" :disabled="busy"><Search />查询座位</button>
  </section>
  <p v-if="invalid || error" role="alert">{{ invalid || error }}</p>
  <div class="workspace">
    <aside class="card directory">
      <div class="row spread">
        <h2>
          自习室列表 <small>{{ filtered.length }}</small>
        </h2>
        <button class="icon" aria-label="刷新自习室" @click="load" :disabled="busy"><RotateCw /></button>
      </div>
      <label class="field search"
        ><Search /><input
          type="search"
          placeholder="搜索自习室名称"
          aria-label="搜索自习室"
          v-model.trim="search"
      /></label>
      <div class="rooms">
        <button
          v-for="r in filtered"
          :key="r.id"
          class="room row"
          :aria-pressed="room?.id === r.id"
          @click="current = r.id"
        >
          <span class="tile"
            ><LibraryBig v-if="r.building.includes('图书馆')" /><Building2 v-else
          /></span>
          <span class="room-title"
            ><b>{{ r.name }}</b>
            <span class="row meta"
              ><span v-if="blocked(r) || roomHold(r)" class="muted">{{
                blocked(r) || roomHold(r)
              }}</span>
              <span v-else-if="demo" :class="count(r) ? 'green' : 'muted'"
                >余 {{ count(r) }} / {{ seats[r.id]?.length }} 座</span
              >
              <span v-else>{{ r.department || '全校开放' }}</span>
              <span>{{ r.openTime.slice(0, 5) }}–{{ r.closeTime.slice(0, 5) }}</span>
            </span> </span
          ><ChevronRight class="arrow" />
        </button>
        <p class="empty" v-if="!filtered.length">{{ busy ? '正在加载…' : '没有匹配的自习室' }}</p>
      </div>
    </aside>
    <section class="card map" v-if="room">
      <div class="map-top row spread">
        <div>
          <h2>{{ room.name }}</h2>
          <div class="meta row">
            <span><Clock3 />{{ room.openTime.slice(0, 5) }} – {{ room.closeTime.slice(0, 5) }}</span
            ><span><BookOpen />{{ room.department || '全校开放' }}</span>
          </div>
        </div>
        <div class="legend row">
          <span><i />{{ demo ? '可预约' : '可选' }}</span
          ><span><i class="chosen" />已选</span><span><i class="taken" />不可选</span
          ><span><Zap class="bolt" />有插座</span>
        </div>
      </div>
      <p v-if="visible.length && !invalid && !blocked(room)" class="hint row">
        <Info />
        <template v-if="roomHold(room)">{{ roomHold(room) }}，本教室暂不可预约。</template>
        <template v-else>已预约的座位显示为灰色，提交时会再次检查是否可约。</template>
      </p>
      <div class="empty" v-if="seatError || blocked(room) || !visible.length || invalid">
        {{
          seatError ||
          invalid ||
          blocked(room) ||
          (busy || !seats[room.id] ? '正在加载…' : '暂无启用座位')
        }}
      </div>
      <div v-else class="plan">
        <div class="front">{{ demo ? '讲 台' : '座位编号' }}</div>
        <div class="seat-grid" :class="{ wide: visible.some((s) => s.seatNo.length > 3) }">
          <button
            v-for="s in visible"
            :key="s.id"
            class="seat"
            :class="{ chosen: selected?.id === s.id, filtered: power && !s.hasPower }"
            :disabled="!!reason(s)"
            :title="reason(s) || s.seatNo + ' 号座位'"
            :aria-label="
              [s.seatNo + ' 号座位', s.hasPower ? '有插座' : '', reason(s)].filter(Boolean).join(' ')
            "
            :aria-pressed="selected?.id === s.id"
            @click="selected = selected?.id === s.id ? undefined : s"
          >
            {{ s.seatNo }}<Zap v-if="s.hasPower" class="bolt" /><Check
              v-if="selected?.id === s.id"
              class="tick"
            />
          </button>
        </div>
        <p v-if="!roomHold(room) && !count(room)" class="hint">
          当前条件下没有可选座位，请更换时段或自习室。
        </p>
      </div>
      <div class="row spread summary">
        <div>
          <b>{{
            selected
              ? selected.seatNo + ' 号座位' + (selected.hasPower ? ' · 有插座' : '')
              : '请选择座位'
          }}</b>
          <p>
            {{ slot.date }}　{{ range(slot) }}
            {{ invalid ? '' : ' · ' + (slot.endHour - slot.startHour) + ' 小时' }}
          </p>
        </div>
        <button
          class="primary"
          :disabled="!selected || !!invalid || !!blocked(room)"
          @click="showConfirmation"
        >
          预约座位 <ArrowRight />
        </button>
      </div>
    </section>
    <section class="card empty" v-else>请选择自习室</section>
  </div>
  <Modal
    v-if="modal && selected && room"
    title="确认预约"
    @close="modal = false"
    :error="failure"
    :busy="sending"
  >
    <div class="inset stack">
      <h3>{{ room.name }} · {{ selected.seatNo }} 号座位</h3>
      <span>{{ slot.date }}　{{ range(slot) }}</span>
    </div>
    <p>到达教室后，请在「我的预约」输入签到码。未签到可在开始前取消预约，签到后可选择提前离开。</p>
    <button class="primary" @click="reserve" :disabled="sending">确认预约</button>
  </Modal>
</template>
