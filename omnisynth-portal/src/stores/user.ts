/**
 * 用户与权限状态
 * 一期实现「登录态 + 角色菜单裁剪」；真实环境由 Keycloak 返回 OIDC Token，
 * 权限点由后端 /api/v1/auth/me 下发，前端只做展示层裁剪，最终裁决仍在服务端。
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

  const isLoggedIn = computed(() => !!account.value)
  const currentRole = computed(() => roles.value.find(r => r.key === role.value))
  /** 当前角色可见的一级模块，用于侧边栏裁剪 */
  const modules = computed(() => currentRole.value?.modules || [])
  const roleName = computed(() => currentRole.value?.name || '普通用户')

  function loadRoles() {
    roles.value = api.roles()
  }

  async function login(acc: string, pwd: string) {
    const user: User = await api.login(acc, pwd)
    account.value = user.account
    name.value = user.name
    role.value = user.role
    department.value = user.department
    loadRoles()
    localStorage.setItem(USER_KEY, JSON.stringify({
      account: user.account, name: user.name, role: user.role, department: user.department
    }))
    return user
  }

  function logout() {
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
    const r = currentRole.value
    if (!r) return false
    // 优先使用细粒度权限点，未配置时回退到模块列表，兼容旧数据
    if (r.permissions?.length) return r.permissions.includes(`menu:${module}`)
    return r.modules.includes(module)
  }

  /** 判断管理动作是否具备权限（仅用于按钮级展示控制） */
  function canManage(action: string) {
    if (role.value === 'admin') return true
    return !!currentRole.value?.manage.some(m => action.includes(m) || m.includes(action))
  }

  loadRoles()

  return {
    account, name, role, department, roles, isLoggedIn, currentRole,
    modules, roleName, login, logout, canAccess, canManage
  }
})
