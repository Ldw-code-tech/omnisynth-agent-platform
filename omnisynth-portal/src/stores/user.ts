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
  avatar?: string | null
  phone?: string | null
}

export const useUserStore = defineStore('user', () => {
  const raw = localStorage.getItem(USER_KEY)
  const persisted: PersistedUser | null = raw ? JSON.parse(raw) : null

  const account = ref(persisted?.account || '')
  const name = ref(persisted?.name || '')
  const role = ref<RoleKey>(persisted?.role || 'user')
  const department = ref(persisted?.department || '')
  const avatar = ref<string | null>(persisted?.avatar || null)
  const phone = ref<string>(persisted?.phone || '')
  const roles = ref<Role[]>([])
  const rolesLoaded = ref(false)
  let loading: Promise<void> | null = null
  let profileRefreshed = false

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

  /** 从后端刷新当前资料，补全旧本地缓存缺失的字段（如新增的手机号） */
  async function refreshProfile(): Promise<void> {
    try {
      const fresh = await api.me()
      name.value = fresh.name
      phone.value = fresh.phone || ''
      avatar.value = fresh.avatar || null
      const raw = localStorage.getItem(USER_KEY)
      if (raw) {
        const cached = JSON.parse(raw) as PersistedUser
        localStorage.setItem(USER_KEY, JSON.stringify({ ...cached, name: fresh.name, phone: fresh.phone || null, avatar: fresh.avatar || null }))
      }
    } catch {
      // 后端不可用时保留本地缓存，不影响页面进入
    }
  }

  /** 路由守卫在鉴权前调用，确保菜单权限已就绪；同时刷新用户资料补全旧缓存 */
  async function ensureRoles(): Promise<void> {
    // 资料刷新独立跟踪：即使角色字典已缓存，也要在会话内至少补全一次用户资料
    if (!profileRefreshed) {
      profileRefreshed = true
      void refreshProfile()
    }
    if (rolesLoaded.value) return
    try {
      await loadRoles()
    } catch {
      // 后端不可用时保留已持久化的角色 key，避免整站无法进入
    }
  }

  /** 写入登录态：密码登录、自助注册与 SSO 回调共用 */
  async function adopt(user: User) {
    account.value = user.account
    name.value = user.name
    role.value = user.role
    department.value = user.department
    avatar.value = user.avatar || null
    phone.value = user.phone || ''
    await loadRoles(true)
    localStorage.setItem(USER_KEY, JSON.stringify({
      account: user.account, name: user.name, role: user.role, department: user.department,
      avatar: user.avatar || null, phone: user.phone || null
    }))
    return user
  }

  /** 更新资料（姓名、手机号）：调用后端成功后同步本地状态与持久化缓存 */
  async function updateProfile(payload: { name: string; phone?: string }) {
    const updated = await api.updateProfile(payload)
    name.value = updated.name
    phone.value = updated.phone || ''
    const raw = localStorage.getItem(USER_KEY)
    if (raw) {
      try {
        const cached = JSON.parse(raw) as PersistedUser
        localStorage.setItem(USER_KEY, JSON.stringify({ ...cached, name: name.value, phone: phone.value || null }))
      } catch { /* 缓存损坏时忽略，下次登录会重建 */ }
    }
    return updated
  }

  /** 更新头像：调用后端成功后同步本地状态与持久化缓存 */
  async function setAvatar(dataUri: string) {
    const updated = await api.updateAvatar(dataUri)
    avatar.value = updated.avatar || null
    const raw = localStorage.getItem(USER_KEY)
    if (raw) {
      try {
        const cached = JSON.parse(raw) as PersistedUser
        localStorage.setItem(USER_KEY, JSON.stringify({ ...cached, avatar: avatar.value }))
      } catch { /* 缓存损坏时忽略，下次登录会重建 */ }
    }
    return updated
  }

  async function login(acc: string, pwd: string) {
    return adopt(await api.login(acc, pwd))
  }

  /** 开发者自助注册后直接进入工作台 */
  async function register(payload: { name: string; account: string; password: string; department?: string }) {
    return adopt(await api.register(payload))
  }

  /** SSO 回调成功后写入登录态 */
  async function loginWithSso(code: string) {
    return adopt(await api.ssoCallback(code))
  }

  function logout() {
    void api.logout().catch(() => undefined)
    account.value = ''
    name.value = ''
    role.value = 'user'
    department.value = ''
    avatar.value = null
    phone.value = ''
    localStorage.removeItem(USER_KEY)
  }

  /** 判断一级模块是否可见；系统管理仅超级管理员（admin）可访问，文档中心面向所有登录用户 */
  function canAccess(module: string) {
    if (role.value === 'admin') return true
    if (module === 'system') return false
    // 文档中心与调度中心为公共工作入口，不纳入角色模块裁剪
    if (module === 'docs') return true
    if (module === 'dispatch') return true
    // 知识库面向全员开放：读取类能力不纳入角色模块裁剪，管理动作仍由权限点控制
    if (module === 'knowledge') return true
    // 菜单可见性以角色模块列表为准，模块由权限管理页的 menu:* 权限点同步生成
    return !!currentRole.value?.modules.includes(module)
  }

  /** 判断管理动作是否具备权限（仅用于按钮级展示控制） */
  function canManage(action: string) {
    if (role.value === 'admin') return true
    return !!currentRole.value?.manage.some(m => action.includes(m) || m.includes(action))
  }

  return {
    account, name, role, department, avatar, phone, roles, isLoggedIn, currentRole,
    modules, roleName, login, register, loginWithSso, logout, canAccess, canManage,
    setAvatar, updateProfile, refreshProfile, loadRoles, ensureRoles
  }
})
