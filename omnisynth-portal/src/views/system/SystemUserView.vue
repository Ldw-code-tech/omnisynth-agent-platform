<template>
  <!--
    系统管理 · 用户管理
    仅超级管理员可访问：新建用户、分配角色与租户、启停账号、重置密码。
    生产口径：账号为唯一登录标识不可修改；停用与重置密码均需二次确认并留痕。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>用户管理</h1>
        <div class="desc">维护平台账号、所属租户与角色；系统管理权限仅超级管理员拥有。</div>
      </div>
      <div class="acts">
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>
          新建用户
        </a-button>
      </div>
    </div>

    <div class="stats">
      <div class="stat-card">
        <div class="k">用户总数</div>
        <div class="v">{{ users.length }}</div>
        <div class="d">覆盖 {{ tenantCount }} 个租户</div>
      </div>
      <div class="stat-card">
        <div class="k">启用账号</div>
        <div class="v">{{ countOf('启用') }}</div>
        <div class="d">可正常登录</div>
      </div>
      <div class="stat-card">
        <div class="k">停用账号</div>
        <div class="v">{{ countOf('禁用') }}</div>
        <div class="d">登录将被拦截</div>
      </div>
      <div class="stat-card">
        <div class="k">超级管理员</div>
        <div class="v">{{ adminCount }}</div>
        <div class="d">独占系统管理</div>
      </div>
    </div>

    <div class="panel mt16">
      <div class="panel-h">
        <b>用户列表</b>
        <div class="row gap8">
          <a-input v-model="keyword" placeholder="搜索姓名 / 账号 / 部门" allow-clear style="width: 220px">
            <template #prefix><icon-search /></template>
          </a-input>
          <a-select v-model="roleFilter" placeholder="全部角色" allow-clear style="width: 150px">
            <a-option v-for="r in roles" :key="r.key" :value="r.key">{{ r.name }}</a-option>
          </a-select>
          <a-select v-model="tenantFilter" placeholder="全部租户" allow-clear style="width: 160px">
            <a-option v-for="t in tenants" :key="t.id" :value="t.id">{{ t.name }}</a-option>
          </a-select>
          <a-select v-model="statusFilter" placeholder="全部状态" allow-clear style="width: 120px">
            <a-option value="启用">启用</a-option>
            <a-option value="禁用">禁用</a-option>
          </a-select>
        </div>
      </div>
      <div class="panel-b">
        <a-table :data="filtered" :loading="loading" row-key="id" :pagination="{ pageSize: 8 }">
          <template #columns>
            <a-table-column title="用户" :width="200">
              <template #cell="{ record }">
                <div class="user-cell">
                  <a-avatar :size="30" :style="{ background: avatarColor(record.role) }">
                    {{ record.name.slice(0, 1) }}
                  </a-avatar>
                  <div>
                    <b>{{ record.name }}</b>
                    <div class="small muted">{{ record.account }}</div>
                  </div>
                </div>
              </template>
            </a-table-column>
            <a-table-column title="部门" data-index="department" :width="140" />
            <a-table-column title="角色" :width="140">
              <template #cell="{ record }">
                <span class="chip" :class="record.role === 'admin' ? 'purple' : 'primary'">{{ roleName(record.role) }}</span>
              </template>
            </a-table-column>
            <a-table-column title="所属租户" :width="160">
              <template #cell="{ record }">{{ tenantName(record.tenantId) }}</template>
            </a-table-column>
            <a-table-column title="最近登录" data-index="lastLogin" :width="150" />
            <a-table-column title="状态" :width="100">
              <template #cell="{ record }">
                <span class="chip" :class="record.status === '启用' ? 'success' : 'danger'">{{ record.status }}</span>
              </template>
            </a-table-column>
            <a-table-column title="操作" :width="210" fixed="right">
              <template #cell="{ record }">
                <a-link @click="openEdit(record)">编辑</a-link>
                <a-divider direction="vertical" />
                <a-link @click="resetPassword(record)">重置密码</a-link>
                <a-divider direction="vertical" />
                <a-link
                  :status="record.status === '启用' ? 'danger' : 'success'"
                  :disabled="record.account === user.account"
                  @click="toggle(record)"
                >
                  {{ record.status === '启用' ? '停用' : '启用' }}
                </a-link>
              </template>
            </a-table-column>
          </template>
        </a-table>
      </div>
    </div>

    <a-modal
      v-model:visible="visible"
      :title="editing ? '编辑用户' : '新建用户'"
      :width="520"
      :on-before-ok="submit"
      ok-text="保存"
      cancel-text="取消"
    >
      <a-form :model="form" layout="vertical">
        <div class="form-grid">
          <a-form-item label="姓名" required>
            <a-input v-model="form.name" placeholder="请输入姓名" :max-length="20" />
          </a-form-item>
          <a-form-item label="账号" required>
            <a-input v-model="form.account" placeholder="登录账号，创建后不可修改" :disabled="!!editing" />
          </a-form-item>
        </div>
        <a-form-item label="部门" required>
          <a-input v-model="form.department" placeholder="请输入所属部门" :max-length="30" />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="角色" required>
            <a-select v-model="form.role" :disabled="isSelf">
              <a-option v-for="r in roles" :key="r.key" :value="r.key">{{ r.name }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="所属租户">
            <a-select v-model="form.tenantId">
              <a-option v-for="t in tenants" :key="t.id" :value="t.id">{{ t.name }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="状态">
          <a-radio-group v-model="form.status" :disabled="isSelf">
            <a-radio value="启用">启用</a-radio>
            <a-radio value="禁用">禁用</a-radio>
          </a-radio-group>
        </a-form-item>
        <div class="notice info">
          <icon-info-circle />
          新建用户后，初始凭证由统一身份系统通过企业邮箱发送；平台不保存明文密码。
        </div>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 用户管理
 * 场景：超级管理员为租户开通账号、调整角色、停用离职账号或重置密码。
 * 逻辑：用户/角色/租户三份数据来自 api，写操作统一由 api 记录审计日志；
 *      当前登录人禁止停用自己或修改自己的角色，避免误锁管理入口。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconInfoCircle, IconPlus, IconSearch
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { useUserStore } from '@/stores/user'
import type { Role, RoleKey, Tenant, User } from '@/types'

const user = useUserStore()

const users = ref<User[]>([])
const roles = ref<Role[]>([])
const tenants = ref<Tenant[]>([])
const loading = ref(false)
const keyword = ref('')
const roleFilter = ref('')
const tenantFilter = ref('')
const statusFilter = ref('')

const visible = ref(false)
const editing = ref<User | null>(null)
const form = reactive({
  name: '',
  account: '',
  department: '',
  role: 'user' as RoleKey,
  tenantId: '',
  status: '启用' as User['status']
})

const isSelf = computed(() => !!editing.value && editing.value.account === user.account)

const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return users.value.filter(u => {
    if (kw && !`${u.name}${u.account}${u.department}`.toLowerCase().includes(kw)) return false
    if (roleFilter.value && u.role !== roleFilter.value) return false
    if (tenantFilter.value && u.tenantId !== tenantFilter.value) return false
    if (statusFilter.value && u.status !== statusFilter.value) return false
    return true
  })
})

const tenantCount = computed(() => new Set(users.value.map(u => u.tenantId)).size)
const adminCount = computed(() => users.value.filter(u => u.role === 'admin').length)

function countOf(status: User['status']) {
  return users.value.filter(u => u.status === status).length
}

function roleName(key: RoleKey) {
  return roles.value.find(r => r.key === key)?.name || key
}

function tenantName(id?: string) {
  return tenants.value.find(t => t.id === id)?.name || '平台级'
}

function avatarColor(key: RoleKey) {
  return ({
    admin: '#165DFF', developer: '#722ED1', user: '#00B42A', operator: '#FF7D00', auditor: '#86909C'
  } as Record<RoleKey, string>)[key]
}

async function load() {
  loading.value = true
  try {
    users.value = await api.listUsers()
    roles.value = api.roles()
    tenants.value = await api.listTenants()
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  Object.assign(form, {
    name: '', account: '', department: '', role: 'user' as RoleKey,
    tenantId: tenants.value[0]?.id || '', status: '启用' as User['status']
  })
  visible.value = true
}

function openEdit(u: User) {
  editing.value = u
  Object.assign(form, {
    name: u.name, account: u.account, department: u.department,
    role: u.role, tenantId: u.tenantId || '', status: u.status
  })
  visible.value = true
}

async function submit(): Promise<boolean> {
  if (!form.name.trim() || !form.account.trim() || !form.department.trim()) {
    Message.warning('请完整填写姓名、账号与部门')
    return false
  }
  if (!/^[a-zA-Z][a-zA-Z0-9_]{2,19}$/.test(form.account.trim())) {
    Message.warning('账号需以字母开头，3-20 位字母、数字或下划线')
    return false
  }
  try {
    if (editing.value) {
      users.value = await api.updateUser(editing.value.id, {
        name: form.name.trim(),
        department: form.department.trim(),
        role: form.role,
        tenantId: form.tenantId,
        status: form.status
      })
      Message.success('用户已更新')
    } else {
      users.value = await api.addUser({
        name: form.name.trim(),
        account: form.account.trim(),
        department: form.department.trim(),
        role: form.role,
        tenantId: form.tenantId,
        status: form.status
      })
      Message.success('用户已创建，初始凭证将通过企业邮箱发送')
    }
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
    return false
  }
}

function toggle(u: User) {
  if (u.account === user.account) {
    Message.warning('不能停用当前登录账号')
    return
  }
  const next = u.status === '启用' ? '停用' : '启用'
  Modal.confirm({
    title: `${next}账号`,
    content: `确认${next}「${u.name}（${u.account}）」？`,
    okText: next,
    cancelText: '取消',
    onOk: async () => {
      users.value = await api.toggleUser(u.id)
      Message.success(`已${next}`)
    }
  })
}

function resetPassword(u: User) {
  Modal.confirm({
    title: '重置密码',
    content: `将为「${u.name}」生成一次性临时凭证，并通过企业邮箱发送，确认继续？`,
    okText: '确认重置',
    cancelText: '取消',
    onOk: async () => {
      await api.resetUserPassword(u.id)
      Message.success('临时凭证已发送')
    }
  })
}

onMounted(load)
</script>

<style scoped>
.stats {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
}
.user-cell {
  display: flex;
  align-items: center;
  gap: 9px;
}
.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
@media (max-width: 1000px) {
  .stats {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
