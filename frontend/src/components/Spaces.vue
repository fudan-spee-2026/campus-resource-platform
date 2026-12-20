<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Plus, Building2 } from '@lucide/vue'
import { api, useTask, notify, can, demo } from '../api'
import type { Room, Seat } from '../model'
import Modal from './Modal.vue'
const rooms = ref<Room[]>([])
const seats = ref<Seat[]>([])
const active = ref<Room>()
const dialog = ref('')
const list = ref('')
const power = ref(false)
const search = ref('')
const { run, busy, error } = useTask()
const blank = (): Room => ({
  id: 0,
  building: '',
  name: '',
  department: '',
  openTime: '08:00',
  closeTime: '22:00',
  status: 1,
})
const draft = ref<Room>(blank())
const seat = ref<Seat>()
// M1 currently lists enabled seats only. Retain confirmed deactivations within this management session.
const disabled = new Map<number, Seat>()
async function refreshSeats(r: Room) {
  const rows = await api.seats(r.id, true)
  for (const s of rows) disabled.delete(s.id)
  seats.value = [...rows, ...Array.from(disabled.values()).filter((s) => s.roomId === r.id)]
}
async function load() {
  rooms.value = await api.rooms(can('room:manage'))
}
onMounted(() => run(load))
function edit(r?: Room) {
  draft.value = r
    ? { ...r, openTime: r.openTime.slice(0, 5), closeTime: r.closeTime.slice(0, 5) }
    : blank()
  error.value = ''
  dialog.value = r ? '编辑教室' : '登记教室'
}
function inspect(r: Room) {
  run(async () => {
    await refreshSeats(r)
    active.value = r
    search.value = ''
  })
}
function openSeat(s?: Seat) {
  seat.value = s ? { ...s } : undefined
  list.value = ''
  power.value = false
  error.value = ''
  dialog.value = s ? '编辑座位' : '批量登记座位'
}
function submit() {
  run(async () => {
    let message = '保存成功'
    if (active.value) {
      if (seat.value) {
        const updated = await api.saveSeat(seat.value)
        if (!updated.status) disabled.set(updated.id, updated)
        else disabled.delete(updated.id)
      } else {
        const numbers = [...new Set(list.value.split(/[\s,，]+/).filter(Boolean))]
        if (!numbers.length || numbers.some((n) => n.length > 16))
          throw new Error('请输入编号，每个编号不超过 16 个字符')
        const added = await api.addSeats(
          active.value.id,
          numbers.map((seatNo) => ({ seatNo, hasPower: power.value })),
        )
        message = '已登记 ' + added.length + ' 个座位，重复编号已跳过'
      }
      dialog.value = ''
      notify(message)
      await refreshSeats(active.value)
    } else {
      const d = draft.value
      if (!d.name || !d.building || (d.openTime >= d.closeTime && d.closeTime !== '00:00'))
        throw new Error('请检查名称、楼栋及开放时间')
      await api.saveRoom(d)
      dialog.value = ''
      notify(message)
      await load()
    }
  })
}
function backToRooms() {
  active.value = undefined
  error.value = ''
}
function closeDialog() {
  dialog.value = ''
  error.value = ''
}
</script>
<template>
  <div class="stack">
    <p v-if="!dialog && error" role="alert">{{ error }}</p>
    <template v-if="!active">
      <div class="row spread">
        <h2>教室列表</h2>
        <button class="primary" @click="edit()" v-if="can('room:manage')"><Plus />登记教室</button>
      </div>
      <article v-for="r in rooms" :key="r.id" class="record">
        <span class="tile"><Building2 /></span>
        <div class="grow">
          <h3>
            {{ r.name }} <small>{{ r.status ? '已启用' : '已停用' }}</small>
          </h3>
          <p>
            {{ r.building }} · {{ r.department || '全校开放' }} · {{ r.openTime.slice(0, 5) }} –
            {{ r.closeTime.slice(0, 5) }}
          </p>
        </div>
        <div class="actions">
          <button class="text" v-if="can('room:manage')" @click="edit(r)">编辑教室</button
          ><button class="outline" v-if="can('seat:manage') && r.status" @click="inspect(r)">
            管理座位
          </button>
        </div>
      </article>
    </template>
    <template v-else>
      <div class="row spread">
        <button class="text" @click="backToRooms">返回列表</button>
        <h2>{{ active.name }}</h2>
        <button class="primary" @click="openSeat()">批量登记座位</button>
      </div>
      <p v-if="!demo">接口只返回启用座位。本次管理中停用的座位可直接恢复，离开此管理页后将无法查询。</p>
      <input v-model.trim="search" placeholder="搜索座位编号" type="search" />
      <article v-for="s in seats.filter((s) => s.seatNo.includes(search))" :key="s.id" class="record">
        <div class="grow">
          <h3>
            {{ s.seatNo }} 号座位 <small>{{ s.status ? '已启用' : '已停用' }}</small>
          </h3>
          <p>ID {{ s.id }} · {{ s.hasPower ? '有插座' : '无插座' }}</p>
        </div>
        <button class="outline" @click="openSeat(s)">编辑座位</button>
      </article>
    </template>
  </div>
  <Modal v-if="dialog" :title="dialog" :error="error" :busy="busy" @close="closeDialog">
    <form class="stack" @submit.prevent="submit">
      <template v-if="!active">
        <label
          >教室名称<input required maxlength="64" v-model.trim="draft.name" :disabled="!!draft.id"
        /></label>
        <label>楼栋<input required maxlength="64" v-model.trim="draft.building" /></label>
        <label
          >院系<input maxlength="64" placeholder="留空则全校开放" v-model.trim="draft.department"
        /></label>
        <div class="pair">
          <label>开放时间<input required type="time" v-model="draft.openTime" /></label
          ><label>关闭时间<input required type="time" v-model="draft.closeTime" /></label>
        </div>
        <label v-if="draft.id" class="row"
          ><input
            type="checkbox"
            :true-value="1"
            :false-value="0"
            v-model="draft.status"
          />启用教室</label
        >
      </template>
      <template v-else-if="seat">
        <h3>{{ active.name }} · {{ seat.seatNo }} 号座位</h3>
        <label class="row"><input type="checkbox" v-model="seat.hasPower" />有插座</label>
        <label class="row"
          ><input
            type="checkbox"
            :true-value="1"
            :false-value="0"
            v-model="seat.status"
          />启用座位</label
        >
      </template>
      <template v-else>
        <label
          >座位编号<textarea v-model.trim="list" required placeholder="用逗号或换行分隔多个编号" />
        </label>
        <label class="row"><input type="checkbox" v-model="power" />本批座位均有插座</label>
      </template>
      <p v-if="active ? seat?.status === 0 : !draft.status" class="danger">
        停用将取消相关待签到预约，重新启用无法恢复已取消的预约。
      </p>
      <button class="primary" :disabled="busy">确认保存</button>
    </form>
  </Modal>
</template>
