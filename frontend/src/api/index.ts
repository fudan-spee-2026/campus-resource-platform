import { ref } from 'vue'
import { demo, http, identity, m1Only } from './http'
import type { Api } from './http'
import { m1Permissions } from '../model'
export { can, demo, identity, m1Only, login, logout } from './http'

export let api: Api = http
export let sandbox: typeof import('./sandbox') | undefined
export async function initialize() {
  if (demo) {
    sandbox = await import('./sandbox')
    api = sandbox.local
    sandbox.switchUser(sessionStorage.getItem('campus-profile') || '1')
  } else if (m1Only) {
    const id = import.meta.env.VITE_M1_USER_ID || 'dev-student'
    identity.value = {
      user: { id, displayName: '本地联调', username: id, roles: [], status: 'ACTIVE' },
      permissions: m1Permissions,
    }
  }
}
export const notice = ref('')
let timer: number
export function notify(text: string) {
  notice.value = text
  clearTimeout(timer)
  timer = window.setTimeout(() => (notice.value = ''), 3500)
}
export function useTask() {
  const busy = ref(false)
  const error = ref('')
  async function run(work: () => Promise<void>) {
    if (busy.value) return
    busy.value = true
    error.value = ''
    try {
      await work()
    } catch (e) {
      error.value = e instanceof Error ? e.message : '操作失败，请重试'
    } finally {
      busy.value = false
    }
  }
  return { busy, error, run }
}
