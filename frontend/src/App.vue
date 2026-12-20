<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import {
  Armchair,
  Landmark,
  Wrench,
  CalendarCheck2,
  Settings2,
  ChevronDown,
  LogOut,
  Check,
  UserRound,
  ArrowRight,
} from '@lucide/vue'
import { can, demo, m1Only, identity, notice, sandbox, login, logout, useTask } from './api'
import Campus from './components/Campus.vue'
import Modal from './components/Modal.vue'
const router = useRouter()
const route = useRoute()
const profile = ref(false)
const username = ref('')
const password = ref('')
const { busy, error, run } = useTask()
const links = computed(() =>
  [
    { to: '/', name: '座位预约', icon: Armchair },
    {
      to: '/applications',
      name: '教室申请',
      icon: Landmark,
      hide: m1Only || !identity.value?.permissions.some((p) => p.startsWith('classroom:')),
    },
    {
      to: '/repairs',
      name: '物业报修',
      icon: Wrench,
      hide: m1Only || !identity.value?.permissions.some((p) => p.startsWith('maintenance:')),
    },
    { to: '/bookings', name: '我的预约', icon: CalendarCheck2 },
    {
      to: '/manage',
      name: '管理中心',
      icon: Settings2,
      hide: ![
        'seat:manage',
        'room:manage',
        'reservation:read:all',
        'config:manage',
        'role:manage',
        'user:manage',
      ].some(can),
    },
  ].filter((l) => !l.hide),
)
watch(
  [identity, () => route.path],
  () => {
    if (identity.value && !links.value.some((l) => l.to === route.path)) router.replace('/')
    document.title =
      (links.value.find((l) => l.to === route.path)?.name || '校园资源平台') + ' · 复旦大学'
  },
  { immediate: true },
)
function select(id: string) {
  sandbox?.switchUser(id)
  profile.value = false
  notice.value = ''
}
function reset() {
  if (confirm('确定清空本浏览器的所有演示记录？')) sandbox?.reset()
}
function enter() {
  run(async () => {
    try {
      await login(username.value, password.value)
    } finally {
      password.value = ''
    }
  })
}
function signOut() {
  profile.value = false
  logout()
}
</script>
<template>
  <header>
    <div class="shell row">
      <RouterLink to="/" class="brand row">
        <img width="39" height="39" alt="" src="/mark.svg" />校园资源平台
      </RouterLink>
      <template v-if="identity">
        <nav>
          <RouterLink v-for="l in links" :key="l.to" :to="l.to"
            ><component :is="l.icon" />{{ l.name }}</RouterLink
          >
        </nav>
        <button class="profile row" @click="profile = true" aria-label="个人账户">
          <span v-if="demo || m1Only" class="mode">{{ demo ? '演示模式' : 'M1 联调' }}</span>
          <span class="avatar"><UserRound /></span><b>{{ identity.user.displayName }}</b
          ><ChevronDown class="down" />
        </button>
      </template>
    </div>
  </header>
  <main class="shell">
    <template v-if="identity">
      <RouterView :key="identity.user.id" />
      <Modal v-if="profile" title="个人账户" @close="profile = false">
        <div class="row">
          <span class="avatar"><UserRound /></span>
          <div>
            <h3>{{ identity.user.displayName }}</h3>
            <p>
              {{ identity.user.departmentCode }} {{ identity.user.roles.map((r) => r.name).join('、') }}
            </p>
          </div>
        </div>
        <template v-if="sandbox">
          <p>演示数据仅保存在此浏览器。切换身份可处理同一条申请或工单。</p>
          <button
            class="outline row spread"
            v-for="u in sandbox.db.users.filter((u) => u.status === 'ACTIVE')"
            :key="u.id"
            @click="select(u.id)"
          >
            {{ u.displayName }} · {{ u.roles.map((r) => r.name).join('、') || '无角色' }}
            <Check v-if="identity.user.id === u.id" />
          </button>
          <button class="text danger" @click="reset">重置演示数据</button>
        </template>
        <button v-else-if="!m1Only" class="outline" @click="signOut"><LogOut />退出登录</button>
        <p v-else>开发环境临时身份 · {{ identity.user.id }}</p>
      </Modal>
    </template>
    <section v-else class="login card">
      <Campus />
      <form @submit.prevent="enter" class="stack">
        <h1>登录校园资源平台</h1>
        <label
          >校园账号<input
            required
            v-model.trim="username"
            autocomplete="username"
            placeholder="请输入账号"
        /></label>
        <label
          >密码<input
            type="password"
            required
            v-model="password"
            autocomplete="current-password"
            placeholder="请输入密码"
        /></label>
        <p v-if="error" role="alert">{{ error }}</p>
        <button class="primary" :disabled="busy">登录 <ArrowRight /></button>
      </form>
    </section>
  </main>
  <div class="toast" v-if="notice" role="status"><Check />{{ notice }}</div>
</template>
