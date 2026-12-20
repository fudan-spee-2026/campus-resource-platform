<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { Plus, Wrench, RotateCw } from '@lucide/vue'
import { api, can, identity, notify, useTask } from '../api'
import { orderLabels, stamp, type Room, type Order, type User } from '../model'
import HistoryList from '../components/HistoryList.vue'
import Modal from '../components/Modal.vue'
const titles: Record<string, string> = {
  report: '上报故障',
  detail: '工单详情',
  assignment: '派单',
  start: '开始维修',
  completion: '提交完工',
  accept: '验收通过',
  reject: '驳回返工',
  evaluation: '提交评价',
}
const scopes = [
  ['ALL', '全部工单'],
  ['ASSIGNED', '指派给我'],
  ['SELF', '我的报修'],
].filter(([key]) => can('maintenance:read:' + key.toLowerCase()))
const scope = ref(scopes[0]?.[0] || '')
const { run, busy, error } = useTask()
const rows = ref<Order[]>([])
const rooms = ref<Room[]>([])
const staff = ref<Pick<User, 'id' | 'displayName'>[]>([])
const record = ref<Order>()
const action = ref('')
const text = ref('')
const rating = ref(5)
const assignee = ref('')
const roomId = ref(0)
const status = ref('')
const actor = identity.value!.user.id
let key = ''
watch([roomId, text], () => (key = ''))
async function fetchList() {
  rows.value = scope.value ? await api.orders(scope.value) : []
}
function load(next: string) {
  run(async () => {
    scope.value = next
    rows.value = []
    await fetchList()
  })
}
onMounted(() => load(scope.value))
function open(name: string, o?: Order) {
  run(async () => {
    record.value = o
    text.value = ''
    rating.value = 5
    if (name === 'report') {
      rooms.value = await api.rooms()
      roomId.value = rooms.value[0]?.id || 0
    }
    if (name === 'detail') record.value = await api.detail(o!.id)
    if (name === 'assignment') {
      staff.value = (await api.assignees()).filter((u) => u.id !== o?.assigneeId)
      assignee.value = staff.value[0]?.id || ''
    }
    action.value = name
  })
}
function submit() {
  run(async () => {
    const o = record.value!
    const message = text.value
    if (action.value === 'report') {
      if (!message || !roomId.value) throw new Error('请选择教室并描述故障')
      key ||= crypto.randomUUID()
      await api.report(roomId.value, message, key)
      if (can('maintenance:read:self')) scope.value = 'SELF'
    } else {
      const fields: Record<string, string | number> = {}
      let endpoint = action.value
      switch (endpoint) {
        case 'assignment':
          if (!assignee.value) throw new Error('暂无可派单的维修员')
          fields.assigneeId = assignee.value
          if (o.assigneeId) fields.reason = message
          break
        case 'completion':
          fields.completionSummary = message
          break
        case 'accept':
        case 'reject':
          fields.decision = endpoint === 'accept' ? 'ACCEPT' : 'REJECT'
          if (message) fields.reason = message
          endpoint = 'acceptance'
          break
        case 'evaluation':
          fields.rating = rating.value
          fields.comment = message
          break
      }
      await api.process(o, endpoint, fields)
    }
    notify(titles[action.value] + '成功')
    action.value = ''
    status.value = ''
    await fetchList()
  })
}
function closeDialog() {
  action.value = ''
  error.value = ''
}
</script>
<template>
  <div class="heading row spread">
    <h1>物业报修</h1>
    <button class="primary" v-if="can('maintenance:report')" @click="open('report')" :disabled="busy">
      <Plus />上报故障
    </button>
  </div>
  <section class="card panel stack">
    <div class="row spread">
      <div class="tabs">
        <button
          v-for="[id, label] in scopes"
          :key="id"
          :class="{ active: scope === id }"
          @click="load(id)"
        >
          {{ label }}
        </button>
      </div>
      <div class="row">
        <select aria-label="工单状态" v-model="status">
          <option value="">全部状态</option>
          <option v-for="(name, id) in orderLabels" :key="id" :value="id">{{ name }}</option>
        </select>
        <button class="icon" aria-label="刷新工单" @click="load(scope)"><RotateCw /></button>
      </div>
    </div>
    <p v-if="error && !action" role="alert">{{ error }}</p>
    <div class="blank" v-if="!rows.some((o) => !status || o.status === status) && !error && !busy">
      <Wrench />
      <h3>暂无相关工单</h3>
      <p v-if="can('maintenance:report')">发现设施故障时，请选择教室并说明故障位置和现象。</p>
    </div>
    <article v-for="o in rows.filter((o) => !status || o.status === status)" :key="o.id" class="record">
      <span class="tile"><Wrench /></span>
      <div class="grow">
        <h3>
          {{ o.roomName }} <small>{{ orderLabels[o.status] }}</small>
          <small class="danger" v-if="o.escalatedAt">已升级</small>
        </h3>
        <p>
          #{{ o.id }} · {{ stamp(o.createdAt) }} {{ o.assigneeId ? ' · 维修员 ' + o.assigneeId : '' }}
        </p>
        <div class="detail">{{ o.description }}</div>
        <p v-if="o.rating">{{ o.rating }} 星 · {{ o.comment }}</p>
      </div>
      <div class="actions">
        <button class="text" @click="open('detail', o)">详情</button>
        <button
          v-if="
            can('maintenance:dispatch') && ['REPORTED', 'ASSIGNED', 'IN_PROGRESS'].includes(o.status)
          "
          class="outline"
          @click="open('assignment', o)"
        >
          {{ o.assigneeId ? '改派' : '派单' }}
        </button>
        <template v-if="can('maintenance:work') && actor === o.assigneeId">
          <button v-if="o.status === 'ASSIGNED'" class="outline" @click="open('start', o)">
            开始维修
          </button>
          <button v-if="o.status === 'IN_PROGRESS'" class="outline" @click="open('completion', o)">
            提交完工
          </button>
        </template>
        <template
          v-if="can('maintenance:accept') && o.status === 'PENDING_ACCEPTANCE' && actor !== o.assigneeId"
        >
          <button class="text danger" @click="open('reject', o)">驳回返工</button
          ><button class="outline" @click="open('accept', o)">验收通过</button>
        </template>
        <button
          v-if="
            can('maintenance:evaluate') && o.status === 'ACCEPTED' && actor === o.reporterId && !o.rating
          "
          class="outline"
          @click="open('evaluation', o)"
        >
          评价
        </button>
      </div>
    </article>
  </section>
  <Modal v-if="action" :title="titles[action]" :busy="busy" :error="error" @close="closeDialog">
    <div class="inset" v-if="record">
      <h3>{{ record.roomName }} · {{ orderLabels[record.status] }}</h3>
      <p>{{ record.description }}</p>
      <p v-if="record.deadlineAt">维修期限 {{ stamp(record.deadlineAt) }}</p>
    </div>
    <HistoryList v-if="action === 'detail' && record" :items="record.history" />
    <form v-else class="stack" @submit.prevent="submit">
      <template v-if="action === 'report'">
        <label
          >故障教室<select required v-model="roomId">
            <option v-for="r in rooms" :key="r.id" :value="r.id">{{ r.name }}</option>
          </select></label
        >
        <label
          >故障描述<textarea
            required
            maxlength="2000"
            v-model.trim="text"
            placeholder="例如，靠窗第二排的插座松动"
          />
        </label>
      </template>
      <template v-if="action === 'assignment'">
        <label
          >维修员<select required v-model="assignee">
            <option v-for="u in staff" :key="u.id" :value="u.id">{{ u.displayName }}</option>
          </select></label
        >
        <p v-if="!staff.length">暂无可派单的维修员</p>
        <label v-if="record?.assigneeId"
          >改派原因<textarea v-model.trim="text" required maxlength="500" />
        </label>
      </template>
      <p v-if="action === 'start'">开工将触发整间教室的座位下架，可能影响已有预约。</p>
      <label v-if="action === 'completion' || action === 'reject'"
        >{{ action === 'completion' ? '完工说明' : '返工原因'
        }}<textarea required maxlength="500" v-model.trim="text" />
      </label>
      <template v-if="action === 'evaluation'">
        <label
          >维修评分<select v-model="rating">
            <option v-for="n in 5" :key="n" :value="n">{{ n }} 星</option>
          </select></label
        >
        <label>评价内容<textarea v-model.trim="text" maxlength="500" /></label>
      </template>
      <button class="primary" :disabled="busy">确认{{ titles[action] }}</button>
    </form>
  </Modal>
</template>
