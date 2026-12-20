<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Plus } from '@lucide/vue'
import { api, can, demo, identity, notify, useTask } from '../api'
import type { User, Role } from '../model'
import Modal from './Modal.vue'
const props = defineProps<{ tab: string }>()
const users = ref<User[]>([])
const roles = ref<Role[]>([])
const codes = ref<string[]>([])
const selected = ref<string[]>([])
const dialog = ref('')
const blank = (): User => ({ id: '', displayName: '', username: '', roles: [], status: 'ACTIVE' })
const user = ref<User>(blank())
const password = ref('')
const name = ref(''),
  code = ref('')
const role = ref<Role>()
const { busy, error, run } = useTask()
async function load() {
  if (props.tab === '用户管理') users.value = await api.users()
  if (can('role:manage')) roles.value = await api.roles()
  if (props.tab === '角色权限') codes.value = await api.permissions()
}
onMounted(() => run(load))
function open(title: string, u?: User, r?: Role) {
  user.value = u ? { ...u } : blank()
  role.value = r
  error.value = ''
  password.value = ''
  name.value = ''
  code.value = ''
  selected.value = r ? [...r.permissions] : user.value.roles.map((x) => x.id)
  dialog.value = title
}
function save() {
  run(async () => {
    const u = user.value
    switch (dialog.value) {
      case '分配角色':
        await api.assignRoles(u.id, selected.value)
        break
      case '配置权限':
        await api.grant(role.value!.id, selected.value)
        break
      case '新增角色':
        await api.addRole(name.value, code.value)
        break
      case '停用用户':
      case '启用用户':
        await api.setStatus(u.id, u.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE')
        break
      default:
        await api.saveUser(u, password.value)
    }
    password.value = ''
    dialog.value = ''
    notify('已保存')
    await load()
  })
}
function closeDialog() {
  dialog.value = ''
  error.value = ''
  password.value = ''
}
</script>
<template>
  <p role="alert" v-if="error && !dialog">{{ error }}</p>
  <template v-if="tab === '用户管理'">
    <div class="row spread">
      <h2>用户列表</h2>
      <button class="primary" @click="open('新增用户')"><Plus />新增用户</button>
    </div>
    <article v-for="u in users" :key="u.id" class="record">
      <div class="grow">
        <h3>
          {{ u.displayName }} · {{ u.username }}
          <small>{{ u.status === 'ACTIVE' ? '已启用' : '已停用' }}</small>
        </h3>
        <p>{{ u.departmentCode }}　{{ u.roles.map((r) => r.name).join('、') || '未分配角色' }}</p>
      </div>
      <div class="actions">
        <button class="text" @click="open('编辑用户', u)">编辑</button>
        <template v-if="u.id !== identity?.user.id">
          <button v-if="can('role:manage')" class="outline" @click="open('分配角色', u)">
            分配角色
          </button>
          <button class="text danger" @click="open(u.status === 'ACTIVE' ? '停用用户' : '启用用户', u)">
            {{ u.status === 'ACTIVE' ? '停用' : '启用' }}
          </button>
        </template>
      </div>
    </article>
  </template>
  <template v-else>
    <div class="row spread">
      <h2>角色列表</h2>
      <button class="primary" @click="open('新增角色')"><Plus />新增角色</button>
    </div>
    <article v-for="r in roles" :key="r.id" class="record">
      <div class="grow">
        <h3>{{ r.name }} · {{ r.code }}</h3>
        <p>{{ r.permissions.join('、') || '暂无权限' }}</p>
      </div>
      <button
        v-if="!identity?.user.roles.some((x) => x.id === r.id)"
        class="outline"
        @click="open('配置权限', undefined, r)"
      >
        配置权限
      </button>
    </article>
  </template>
  <Modal v-if="dialog" :title="dialog" :error="error" :busy="busy" @close="closeDialog">
    <form class="stack" @submit.prevent="save">
      <template v-if="dialog === '新增用户' || dialog === '编辑用户'">
        <label
          >账号<input
            required
            minlength="3"
            maxlength="64"
            v-model.trim="user.username"
            :disabled="!!user.id"
        /></label>
        <label>姓名<input required maxlength="100" v-model.trim="user.displayName" /></label>
        <label>院系代码<input maxlength="64" v-model.trim="user.departmentCode" /></label>
        <label>邮箱<input type="email" v-model.trim="user.email" /></label>
        <label v-if="!user.id && !demo"
          >初始密码<input
            required
            type="password"
            autocomplete="new-password"
            minlength="12"
            maxlength="72"
            v-model="password"
        /></label>
      </template>
      <template v-else-if="dialog === '新增角色'">
        <label>角色名<input required v-model.trim="name" /></label>
        <label
          >角色编码<input
            required
            v-model.trim="code"
            pattern="[A-Z][A-Z0-9_]*"
            placeholder="大写字母、数字及下划线"
        /></label>
      </template>
      <template v-else-if="dialog === '分配角色'">
        <b>{{ user.displayName }}</b>
        <label v-for="r in roles" :key="r.id" class="row"
          ><input type="checkbox" v-model="selected" :value="r.id" />{{ r.name }}</label
        >
      </template>
      <template v-else-if="dialog === '配置权限'">
        <b>{{ role?.name }}</b>
        <label v-for="p in codes" :key="p" class="row"
          ><input type="checkbox" v-model="selected" :value="p" />{{ p }}</label
        >
      </template>
      <p v-else>{{ dialog }}「{{ user.displayName }}」？</p>
      <button class="primary" :disabled="busy">确认保存</button>
    </form>
  </Modal>
</template>
