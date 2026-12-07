/**
 * 用户与权限状态
 * 登录由后端 /api/v1/auth/login 下发 JWT；角色与菜单权限来自 /api/v1/system/roles，
 * 前端只做展示层裁剪，最终裁决仍在服务端。
 */
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import type { Role, RoleKey, User } from '@/types'
import { api } from '@/api'

const USER_KEY = 'omnisynth:current-user'

interface PersistedUser {
  account: string
  name: string
  role: RoleKey
  department: string
}

export const useUserStore = defineStore('user', () => {
  const raw = localStorage.getItem(USER_KEY)
  const persisted: PersistedUser | null = raw ? JSON.parse(raw) : null

  const account = ref(persisted?.account || '')
  const name = ref(persisted?.name || '')
  const role = ref<RoleKey>(persisted?.role || 'user')
  const department = ref(persisted?.department || '')
  const roles = ref<Role[]>([])
  const rolesLoaded = ref(false)
  let loading: Promise<void> | null = null

  const isLoggedIn = computed(() => !!account.value)
  const currentRole = computed(() => roles.value.find(r => r.key === role.value))
  /** 当前角色可见的一级模块，用于侧边栏裁剪 */
  const modules = computed(() => currentRole.value?.modules || [])
  const roleName = computed(() => currentRole.value?.name || '普通用户')

  /** 加载角色字典；并发调用复用同一个请求 */
  async function loadRoles(force = false): Promise<void> {
    if (rolesLoaded.value && !force) return
    if (loading) return loading
    loading = api.roles()
      .then(list => {
        roles.value = list
        rolesLoaded.value = true
      })
      .finally(() => { loading = null })
    return loading
  }

  /** 路由守卫在鉴权前调用，确保菜单权限已就绪 */
  async function ensureRoles(): Promise<void> {
    if (rolesLoaded.value) return
    try {
      await loadRoles()
    } catch {
      // 后端不可用时保留已持久化的角色 key，避免整站无法进入
    }
  }

  async function login(acc: string, pwd: string) {
    const user: User = await api.login(acc, pwd)
    account.value = user.account
    name.value = user.name
    role.value = user.role
    department.value = user.department
    await loadRoles(true)
    localStorage.setItem(USER_KEY, JSON.stringify({
      account: user.account, name: user.name, role: user.role, department: user.department
    }))
    return user
  }

  function logout() {
    void api.logout().catch(() => undefined)
    account.value = ''
    name.value = ''
    role.value = 'user'
    department.value = ''
    localStorage.removeItem(USER_KEY)
  }

  /** 判断一级模块是否可见；系统管理仅超级管理员（admin）可访问 */
  function canAccess(module: string) {
    if (role.value === 'admin') return true
    if (module === 'system') return false
    // 菜单可见性以角色模块列表为准，模块由权限管理页的 menu:* 权限点同步生成
    return !!currentRole.value?.modules.includes(module)
  }

  /** 判断管理动作是否具备权限（仅用于按钮级展示控制） */
  function canManage(action: string) {
    if (role.value === 'admin') return true
    return !!currentRole.value?.manage.some(m => action.includes(m) || m.includes(action))
  }

  return {
    account, name, role, department, roles, isLoggedIn, currentRole,
    modules, roleName, login, logout, canAccess, canManage,
    loadRoles, ensureRoles
  }
})
