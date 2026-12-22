<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ClipboardCheck, RotateCw } from '@lucide/vue'
import { api, useTask } from '../api'
import { appLabels, range, stamp, type Application, type Reviewed } from '../model'

defineEmits<{ history: [application: Application] }>()
const { run, busy, error } = useTask()
const empty = () => ({ room: '', date: '', decision: '' })
const filters = ref(empty())
let applied = empty()
const page = ref(1)
const size = 10
const result = ref<{ records: Reviewed[]; total: number }>({ records: [], total: 0 })
function load(next: number, query = applied) {
  run(async () => {
    const params = { ...query }
    const data = await api.reviewed({ ...params, page: next, size })
    applied = params
    page.value = next
    result.value = data
  })
}
function clear() {
  filters.value = empty()
  load(1, filters.value)
}
onMounted(() => load(1))
</script>

<template>
  <form class="filters" @submit.prevent="load(1, filters)">
    <label
      >教室名称<input v-model.trim="filters.room" maxlength="64" placeholder="输入教室名称"
    /></label>
    <label>处理日期<input v-model="filters.date" type="date" /></label>
    <label
      >我的处理结果<select v-model="filters.decision">
        <option value="">全部结果</option>
        <option value="APPROVE">通过</option>
        <option value="REJECT">驳回</option>
      </select></label
    >
    <div class="actions">
      <button class="primary" :disabled="busy">查询</button>
      <button type="button" class="text" :disabled="busy" @click="clear">重置</button>
      <button type="button" class="icon" aria-label="刷新已办" :disabled="busy" @click="load(page)">
        <RotateCw />
      </button>
    </div>
  </form>
  <p v-if="error" role="alert">{{ error }}</p>
  <p v-else-if="busy" role="status">正在查询已办记录…</p>
  <div v-else-if="!result.total" class="blank">
    <ClipboardCheck />
    <h3>暂无符合条件的已办记录</h3>
    <p>你通过或驳回的教室申请会显示在这里。</p>
  </div>
  <template v-else>
    <article v-for="r in result.records" :key="r.application.id" class="record">
      <div class="grow">
        <h3>
          {{ r.application.roomName }} <small>当前状态 · {{ appLabels[r.application.status] }}</small>
        </h3>
        <p>
          {{ r.application.date }}　{{ range(r.application) }} · 申请人 {{ r.application.applicantId }}
        </p>
        <p>
          <strong :class="{ declined: r.decision === 'REJECT' }"
            >{{ r.level === 1 ? '初审' : '复审' }} · 我已{{
              r.decision === 'APPROVE' ? '通过' : '驳回'
            }}</strong
          >　{{ stamp(r.reviewedAt) }}
        </p>
        <div v-if="r.comment" class="detail">{{ r.comment }}</div>
      </div>
      <button class="text" @click="$emit('history', r.application)">审批记录</button>
    </article>
    <div class="row spread">
      <span class="hint">共 {{ result.total }} 条 · 第 {{ page }} 页</span>
      <div class="actions">
        <button class="outline" :disabled="page === 1" @click="load(page - 1)">上一页</button>
        <button class="outline" :disabled="page * size >= result.total" @click="load(page + 1)">
          下一页
        </button>
      </div>
    </div>
  </template>
</template>
<style scoped>
.filters {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 175px), 1fr));
  align-items: end;
  gap: 12px;
}
.filters label {
  min-width: 0;
}
strong {
  color: var(--blue);
}
.declined {
  color: #b33a32;
}
.detail {
  margin-top: 8px;
}
</style>
