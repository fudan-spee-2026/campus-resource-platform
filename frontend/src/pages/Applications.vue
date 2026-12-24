<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { Landmark, Plus, RotateCw } from '@lucide/vue'
import { api, can, notify, useTask } from '../api'
import {
  nextSlot,
  validateSlot,
  within,
  range,
  stamp,
  appLabels,
  releaseAction,
  type Application,
  type Entry,
  type Room,
} from '../model'
import Modal from '../components/Modal.vue'
import TimeRange from '../components/TimeRange.vue'
import ApprovalTimeline from '../components/ApprovalTimeline.vue'
import ReviewedList from '../components/ReviewedList.vue'
const reviewer = can('classroom:approve:l1') || can('classroom:approve:l2')
type Tab = 'mine' | 'pending' | 'reviewed'
const tab = ref<Tab>(reviewer && !can('classroom:apply') ? 'pending' : 'mine')
const records = ref<Application[]>([])
const rooms = ref<Room[]>([])
const selected = ref<Application>()
const logs = ref<Entry[]>([])
const roomId = ref(0)
const slot = ref(nextSlot())
const purpose = ref('')
const comment = ref('')
const action = ref('')
const titles: Record<string, string> = {
  new: '申请整间教室',
  history: '审批记录',
  approve: '通过申请',
  reject: '驳回申请',
  cancel: '撤销申请',
  cancelBooking: '取消预约',
  endEarly: '提前结束',
}
const { run, busy, error } = useTask()
let key = ''
watch([roomId, slot, purpose], () => (key = ''), { deep: true })
async function fetchList() {
  if (tab.value !== 'reviewed') records.value = await api.applications(tab.value === 'pending')
}
function load(next: Tab) {
  run(async () => {
    tab.value = next
    records.value = []
    await fetchList()
  })
}
const now = ref(Date.now())
let timer: number
onMounted(() => {
  load(tab.value)
  timer = window.setInterval(() => {
    now.value = Date.now()
    if (
      tab.value === 'mine' &&
      !action.value &&
      !error.value &&
      !document.hidden &&
      records.value.some((a) => ['CANCELLING', 'ENDING_EARLY', 'CONFIRMING'].includes(a.status))
    ) {
      run(fetchList)
    }
  }, 3000)
})
onUnmounted(() => window.clearInterval(timer))
function open(type: string, a?: Application) {
  run(async () => {
    if (type === 'new') {
      rooms.value = await api.rooms()
      roomId.value = rooms.value[0]?.id || 0
      purpose.value = ''
      slot.value = nextSlot()
    }
    if (type === 'history') logs.value = await api.history(a!.id)
    selected.value = a
    action.value = type
    comment.value = ''
  })
}
function submit() {
  run(async () => {
    if (action.value === 'new') {
      const message = validateSlot(slot.value)
      if (message) throw new Error(message)
      const room = rooms.value.find((r) => r.id === roomId.value)
      if (!room || !within(room, slot.value)) throw new Error('请选择开放时段内的教室')
      if (!purpose.value) throw new Error('请填写用途')
      if (Array.from(purpose.value).length > 500) throw new Error('申请用途不能超过 500 个字符')
      key ||= crypto.randomUUID()
      await api.apply(roomId.value, slot.value, purpose.value, key)
      tab.value = 'mine'
    } else if (action.value === 'cancelBooking' || action.value === 'endEarly') {
      if (releaseAction(selected.value!) !== action.value) {
        now.value = Date.now()
        throw new Error('预约时段已变化，请关闭窗口后重新确认')
      }
      await api.decide(selected.value!, 'cancel', '')
    } else {
      if (action.value === 'reject' && !comment.value) throw new Error('请填写驳回意见')
      if (Array.from(comment.value).length > 500) throw new Error('审批意见不能超过 500 个字符')
      await api.decide(selected.value!, action.value, comment.value)
    }
    notify('操作已提交')
    action.value = ''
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
    <h1>教室申请</h1>
    <button v-if="can('classroom:apply')" class="primary" @click="open('new')" :disabled="busy">
      <Plus />新建申请
    </button>
  </div>
  <section class="card panel stack">
    <div class="row spread">
      <div class="tabs">
        <button :class="{ active: tab === 'mine' }" :disabled="busy" @click="load('mine')">
          我的申请
        </button>
        <button
          v-if="reviewer"
          :class="{ active: tab === 'pending' }"
          :disabled="busy"
          @click="load('pending')"
        >
          待我审批
        </button>
        <button
          v-if="reviewer"
          :class="{ active: tab === 'reviewed' }"
          :disabled="busy"
          @click="load('reviewed')"
        >
          我的已办
        </button>
      </div>
      <button v-if="tab !== 'reviewed'" class="icon" aria-label="刷新申请" @click="load(tab)">
        <RotateCw />
      </button>
    </div>
    <p v-if="error && !action" role="alert">{{ error }}</p>
    <ReviewedList v-if="tab === 'reviewed'" @history="open('history', $event)" />
    <div v-else-if="!records.length && !error && !busy" class="blank">
      <Landmark />
      <h3>{{ tab === 'pending' ? '暂无待审批申请' : '暂无教室申请' }}</h3>
      <p>整间教室需经两级审批，座位占用确认后方可使用。</p>
    </div>
    <article v-for="a in records" :key="a.id" class="record">
      <span class="tile"><Landmark /></span>
      <div class="grow">
        <h3>
          {{ a.roomName }} <small>{{ appLabels[a.status] }}</small>
        </h3>
        <p>{{ a.date }}　{{ range(a) }} · 申请人 {{ a.applicantId }}</p>
        <p v-if="a.expiresAt && a.status.startsWith('PENDING')">审批截止 {{ stamp(a.expiresAt) }}</p>
        <div class="detail">{{ a.purpose }}</div>
      </div>
      <div class="actions">
        <button class="text" @click="open('history', a)">审批记录</button>
        <template v-if="tab === 'pending'"
          ><button class="text danger" @click="open('reject', a)">驳回</button
          ><button class="outline" @click="open('approve', a)">通过</button></template
        >
        <button
          v-else-if="a.status.startsWith('PENDING')"
          class="text danger"
          @click="open('cancel', a)"
        >
          撤销
        </button>
        <button
          v-else-if="tab === 'mine' && releaseAction(a, now)"
          class="text danger"
          :disabled="busy"
          @click="open(releaseAction(a, now), a)"
        >
          {{ titles[releaseAction(a, now)] }}
        </button>
      </div>
    </article>
  </section>
  <Modal v-if="action" :title="titles[action]" :error="error" :busy="busy" @close="closeDialog">
    <div class="inset" v-if="selected">
      {{ selected.roomName }} · {{ selected.date }} {{ range(selected) }}
      <p>{{ selected.purpose }}</p>
    </div>
    <ApprovalTimeline v-if="action === 'history'" :items="logs" />
    <form v-else class="stack" @submit.prevent="submit">
      <template v-if="action === 'new'">
        <label
          >教室<select required v-model="roomId">
            <option v-for="r in rooms" :key="r.id" :value="r.id">
              {{ r.name }} · {{ r.department || '全校开放' }}
            </option>
          </select></label
        >
        <TimeRange v-model="slot" />
        <label
          >申请用途<textarea required v-model.trim="purpose" placeholder="请描述活动内容和使用需求" />
        </label>
        <p>整间教室需经两级审批，座位占用确认后方可使用。</p>
      </template>
      <p v-else-if="action === 'cancelBooking'">取消后，该时段将重新开放座位预约。此操作无法撤回。</p>
      <p v-else-if="action === 'endEarly'">
        请确认已停止使用教室。确认后将释放当前及后续时段，此操作无法撤回。
      </p>
      <label v-else-if="action !== 'cancel'"
        >审批意见<textarea :required="action === 'reject'" v-model.trim="comment" />
      </label>
      <button class="primary" :disabled="busy">
        {{ action === 'new' ? '提交申请' : '确认' + titles[action] }}
      </button>
    </form>
  </Modal>
</template>
