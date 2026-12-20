<script setup lang="ts">
import { ref } from 'vue'
import { can } from '../api'
import Spaces from '../components/Spaces.vue'
import Operations from '../components/Operations.vue'
import Accounts from '../components/Accounts.vue'
const tabs = [
  { name: '教室与座位', show: can('room:manage') || can('seat:manage'), view: Spaces },
  { name: '签到大屏', show: can('room:manage'), view: Operations },
  { name: '运营统计', show: can('reservation:read:all'), view: Operations },
  { name: '系统参数', show: can('config:manage'), view: Operations },
  { name: '用户管理', show: can('user:manage'), view: Accounts },
  { name: '角色权限', show: can('role:manage'), view: Accounts },
].filter((t) => t.show)
const index = ref(0)
</script>
<template>
  <h1 class="heading">管理中心</h1>
  <section class="panel card stack" v-if="tabs.length">
    <div class="tabs">
      <button v-for="(t, i) in tabs" :key="t.name" :class="{ active: i === index }" @click="index = i">
        {{ t.name }}
      </button>
    </div>
    <component :is="tabs[index].view" :key="index" :tab="tabs[index].name" />
  </section>
</template>
