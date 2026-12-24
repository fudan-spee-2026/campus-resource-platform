<script setup lang="ts">
import { appLabels, stamp, type Entry } from '../model'

defineProps<{ items: Entry[] }>()
const events: Record<string, string> = {
  SUBMITTED: '提交申请',
  LEVEL_ONE_APPROVED: '初审通过',
  LEVEL_TWO_APPROVED: '复审通过',
  CONFIRMED: '教室占用已确认',
  CANCELLED: '申请人撤销',
  CANCELLING: '申请人取消预约',
  ENDING_EARLY: '申请人提前结束使用',
  RESERVATION_CANCELLED: '预约已取消，座位已释放',
  ENDED_EARLY: '使用已结束，剩余时段已释放',
  EXPIRED: '超时自动撤销',
  CONFLICT: '教室占用冲突',
}
function label(type: string, index: number) {
  if (type === 'REJECTED') return index === 1 ? '初审驳回' : '复审驳回'
  return events[type] || appLabels[type] || type
}
</script>
<template>
  <div class="history" aria-label="审批时间线">
    <section
      v-for="(event, index) in items"
      :key="index"
      :class="{ negative: ['REJECTED', 'CONFLICT'].includes(event.type) }"
    >
      <b>{{ label(event.type, index) }}</b>
      <p>
        {{ stamp(event.createdAt) }} ·
        {{ ['SYSTEM', '系统'].includes(event.operatorId) ? '系统' : '操作人 ' + event.operatorId }}
      </p>
      <div v-if="event.comment" class="detail">{{ event.comment }}</div>
    </section>
  </div>
</template>
<style scoped>
.negative b {
  color: #b33a32;
}
.history .negative::before {
  background: #b33a32;
}
.detail {
  margin-top: 6px;
  padding: 8px 12px;
  background: var(--light);
  border-radius: 8px;
}
</style>
