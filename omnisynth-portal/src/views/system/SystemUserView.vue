<template>
  <!--
    系统管理 · 用户管理
    页面职责：维护平台账号、所属租户与角色，支持启停账号与重置密码。
    用户场景：超级管理员为租户开通账号、调整角色、停用离职账号或重置登录凭证。
    数据来源：src/api 的 api.listUsers / api.roles / api.listTenants（读），api.addUser / api.updateUser / api.toggleUser / api.resetUserPassword（写）。
    权限与路由：路由 /system/users，meta.module = 'system'；仅超级管理员（admin）可访问。
    一期边界：用户数据来自后端账号接口，密码以哈希存储，平台不保存明文。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>用户管理</h1>
      </div>
      <div class="acts">
        <a-button @click="openDepartmentDrawer">
          <template #icon><icon-mind-mapping /></template>
          部门树
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>
          新建用户
        </a-button>
      </div>
    </div>

    <!-- 概览指标：总数、启用、停用与超级管理员数量，均基于当前用户列表实时统计 -->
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

    <!-- 筛选区：关键词覆盖姓名/账号/部门，角色、租户与状态为精确筛选 -->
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
      <!-- 列表区：头像取姓名首字，角色/租户均由字典方法转换为中文 -->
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
            <!-- 操作列：编辑、重置密码、启停；当前登录账号的启停按钮置灰，防止自锁 -->
            <a-table-column title="操作" :width="270" fixed="right">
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
                <a-divider direction="vertical" />
                <a-link
                  status="danger"
                  :disabled="record.account === user.account"
                  @click="remove(record)"
                >删除</a-link>
              </template>
            </a-table-column>
          </template>
        </a-table>
      </div>
    </div>

    <!-- 部门树：查看组织层级、快速新增与删除叶子部门 -->
    <a-drawer v-model:visible="deptVisible" title="部门树" :width="420" unmount-on-close>
      <div class="row gap8 mb12">
        <a-tree-select
          v-model="newDeptParent"
          :data="deptParentOptions"
          placeholder="上级部门（可不选）"
          allow-clear
          style="flex: 1"
        />
        <a-input v-model="newDeptName" placeholder="新部门名称" style="width: 130px" />
        <a-button type="primary" :loading="deptSaving" @click="addDepartment">新增</a-button>
      </div>
      <a-tree :data="deptTreeData" default-expand-all>
        <template #title="node">
          <div class="row between dept-node">
            <span>{{ node.name }}</span>
            <a-link status="danger" @click.stop="removeDepartment(node)">删除</a-link>
          </div>
        </template>
      </a-tree>
      <a-empty v-if="!deptTree.length" description="暂无部门，请先新增" />
    </a-drawer>

    <!-- 新建/编辑弹窗：账号创建后不可修改；编辑自己时角色与状态被锁定 -->
    <a-modal
      v-model:visible="visible"
      :title="editing ? '编辑用户' : '新建用户'"
      :width="520"
      :on-before-ok="submit"
      ok-text="保存"
      cancel-text="取消"
      unmount-on-close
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
          <a-tree-select
            v-model="form.department"
            :data="departmentOptions"
            placeholder="选择所属部门"
            allow-search
            :fallback-option="false"
          />
        </a-form-item>
        <a-form-item v-if="!editing" label="初始密码" required>
          <a-input-password v-model="form.password" placeholder="至少 6 位，创建后由用户自行修改" />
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

    <!-- 重置密码：后端要求提交新密码，重置后原密码立即失效 -->
    <a-modal
      v-model:visible="passwordVisible"
      title="重置密码"
      :width="460"
      :on-before-ok="submitPassword"
      ok-text="确认重置"
      cancel-text="取消"
      unmount-on-close
    >
      <a-form :model="passwordForm" layout="vertical">
        <a-form-item :label="`为「${passwordTarget?.name || ''}」设置新密码`" required>
          <a-input-password v-model="passwordForm.password" placeholder="至少 6 位" />
        </a-form-item>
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
 * 说明：组件只负责表单校验与展示，账号唯一性、审计留痕均在 api 层完成。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconInfoCircle, IconMindMapping, IconPlus, IconSearch
} from '@arco-design/web-vue/es/icon'
import { api, type DepartmentNode } from '@/api'
import { useUserStore } from '@/stores/user'
import type { Role, RoleKey, Tenant, User } from '@/types'

/** 当前登录用户：用于判断是否在编辑自己，以及禁用对应的启停/降权操作 */
const user = useUserStore()

/** 用户全量数据：列表与统计的数据源，写操作后由接口返回最新列表覆盖 */
const users = ref<User[]>([])
/** 角色字典：用于筛选下拉与角色中文名展示 */
const roles = ref<Role[]>([])
/** 租户字典：用于筛选下拉、所属租户展示与新建时的默认租户 */
const tenants = ref<Tenant[]>([])
/** 表格加载态：首次加载与刷新时切换 */
const loading = ref(false)
/* ================= 部门树 ================= */
const deptVisible = ref(false)
const deptTree = ref<DepartmentNode[]>([])
const newDeptName = ref('')
const newDeptParent = ref('')
const deptSaving = ref(false)

/** 部门树 → TreeSelect 数据：以部门名称作为值，与用户 department 字段对齐（后端按名称存储/比对用户部门） */
const departmentOptions = computed(() => {
  const map = (nodes: DepartmentNode[]): Array<Record<string, any>> =>
    nodes.map(node => ({
      key: node.name,
      title: node.name,
      children: node.children.length ? map(node.children) : undefined
    }))
  return map(deptTree.value)
})

/**
 * 上级部门选择专用选项：value 必须是部门 ID（后端 DepartmentRequest.parentId 按 ID 查上级），
 * 不能用部门名称，否则新建部门会把名称当 parentId 提交导致查不到上级
 */
const deptParentOptions = computed(() => {
  const map = (nodes: DepartmentNode[]): Array<Record<string, any>> =>
    nodes.map(node => ({
      key: node.id,
      title: node.name,
      children: node.children.length ? map(node.children) : undefined
    }))
  return map(deptTree.value)
})

/** 部门树 → Tree 数据 */
const deptTreeData = computed(() => {
  const map = (nodes: DepartmentNode[]): Array<Record<string, any>> =>
    nodes.map(node => ({
      key: node.id,
      name: node.name,
      children: node.children.length ? map(node.children) : undefined
    }))
  return map(deptTree.value)
})

async function loadDepartments() {
  try {
    deptTree.value = await api.departmentTree()
  } catch {
    deptTree.value = []
  }
}

function openDepartmentDrawer() {
  deptVisible.value = true
  loadDepartments()
}

async function addDepartment() {
  const name = newDeptName.value.trim()
  if (!name) {
    Message.warning('请输入部门名称')
    return
  }
  deptSaving.value = true
  try {
    await api.createDepartment({ name, parentId: newDeptParent.value || undefined })
    newDeptName.value = ''
    await loadDepartments()
    Message.success('部门已新增')
  } catch (e) {
    Message.error((e as Error).message || '新增部门失败')
  } finally {
    deptSaving.value = false
  }
}

function removeDepartment(node: { key: string; name: string }) {
  Modal.confirm({
    title: '删除部门',
    content: `确认删除「${node.name}」？存在下级部门或成员时会被拦截。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.deleteDepartment(node.key)
        await loadDepartments()
        Message.success('部门已删除')
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

/** 筛选条件：关键词匹配姓名/账号/部门，其余为精确匹配 */
const keyword = ref('')
const roleFilter = ref('')
const tenantFilter = ref('')
const statusFilter = ref('')

/** 弹窗可见性；与 editing 配合区分新建与编辑 */
const visible = ref(false)
/** 当前编辑的用户；为 null 表示新建 */
const editing = ref<User | null>(null)
/** 表单草稿：新建时重置默认值，编辑时由 openEdit 回填 */
const form = reactive({
  name: '',
  account: '',
  department: '',
  password: '',
  role: 'user' as RoleKey,
  tenantId: '',
  status: '启用' as User['status']
})

/** 重置密码弹窗状态 */
const passwordVisible = ref(false)
const passwordTarget = ref<User | null>(null)
const passwordForm = reactive({ password: '' })

/** 是否正在编辑当前登录账号：此时锁定角色与状态，避免误改导致管理入口丢失 */
const isSelf = computed(() => !!editing.value && editing.value.account === user.account)

/** 组合筛选：关键词同时匹配姓名/账号/部门，其余条件精确匹配 */
const filtered = computed(() => {
  // 统一转小写，兼容用户大小写混输
  const kw = keyword.value.trim().toLowerCase()
  return users.value.filter(u => {
    if (kw && !`${u.name}${u.account}${u.department}`.toLowerCase().includes(kw)) return false
    if (roleFilter.value && u.role !== roleFilter.value) return false
    if (tenantFilter.value && u.tenantId !== tenantFilter.value) return false
    if (statusFilter.value && u.status !== statusFilter.value) return false
    return true
  })
})

/** 覆盖租户数：按 tenantId 去重，平台级账号（无 tenantId）也计为一个值 */
const tenantCount = computed(() => new Set(users.value.map(u => u.tenantId)).size)
/** 超级管理员数量：admin 角色独占系统管理 */
const adminCount = computed(() => users.value.filter(u => u.role === 'admin').length)

/** 统计指定状态的账号数量，供顶部指标卡使用 */
function countOf(status: User['status']) {
  return users.value.filter(u => u.status === status).length
}

/** 角色 key 转中文名；字典缺失时回退为 key，避免显示空白 */
function roleName(key: RoleKey) {
  return roles.value.find(r => r.key === key)?.name || key
}

/** 租户 id 转名称；无租户视为平台级账号 */
function tenantName(id?: string) {
  return tenants.value.find(t => t.id === id)?.name || '平台级'
}

/** 角色到头像底色的映射，用于列表中区分不同角色 */
function avatarColor(key: RoleKey) {
  return ({
    admin: '#165DFF', developer: '#722ED1', user: '#00B42A', operator: '#FF7D00', auditor: '#86909C'
  } as Record<RoleKey, string>)[key]
}

/** 首屏加载：并行拉取用户、角色与租户；roles 为同步字典，无需 await */
async function load() {
  loading.value = true
  try {
    // 角色字典为本地常量，租户用于下拉与名称展示
    const [userList, roleList, tenantList, departments] = await Promise.all([
      api.listUsers(),
      api.roles(),
      api.listTenants(),
      api.departmentTree().catch(() => [] as DepartmentNode[])
    ])
    users.value = userList
    roles.value = roleList
    tenants.value = tenantList
    deptTree.value = departments
  } finally {
    loading.value = false
  }
}

/** 打开新建弹窗：清空 editing，默认角色为普通用户并选中第一个租户 */
function openCreate() {
  editing.value = null
  Object.assign(form, {
    name: '', account: '', department: '', password: '', role: 'user' as RoleKey,
    tenantId: tenants.value[0]?.id || '', status: '启用' as User['status']
  })
  visible.value = true
}

/** 打开编辑弹窗：回填用户资料；账号字段在模板中禁用，保证登录标识不变 */
function openEdit(u: User) {
  editing.value = u
  Object.assign(form, {
    name: u.name, account: u.account, department: u.department, password: '',
    role: u.role, tenantId: u.tenantId || '', status: u.status
  })
  visible.value = true
}

/**
 * 保存：校验必填项与账号格式后，按 editing 分支新增/更新；
 * 接口会做账号唯一性校验并写审计日志，成功时返回最新用户列表。
 * @returns 是否保存成功，供 Modal 的 on-before-ok 判断是否关闭
 */
async function submit(): Promise<boolean> {
  if (!form.name.trim() || !form.account.trim() || !form.department.trim()) {
    Message.warning('请完整填写姓名、账号与部门')
    return false
  }
  // 账号规则与后端保持一致：字母开头，3-20 位字母/数字/下划线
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
      if (form.password.length < 6) {
        Message.warning('初始密码至少 6 位')
        return false
      }
      users.value = await api.addUser({
        name: form.name.trim(),
        account: form.account.trim(),
        department: form.department.trim(),
        role: form.role,
        tenantId: form.tenantId,
        status: form.status
      }, form.password)
      Message.success('用户已创建')
    }
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
    return false
  }
}

/** 启用/停用账号：禁止停用自己，二次确认后调用接口，操作写入审计日志 */
function toggle(u: User) {
  // 双保险：即使按钮已禁用也再次拦截，避免误锁自己的登录入口
  if (u.account === user.account) {
    Message.warning('不能停用当前登录账号')
    return
  }
  const next = u.status === '启用' ? '禁用' : '启用'
  // 停用后该账号登录会被拦截，因此需二次确认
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

/** 删除账号：禁止删除自己，二次确认后由后端级联清理 */
function remove(u: User) {
  if (u.account === user.account) {
    Message.warning('不能删除当前登录账号')
    return
  }
  Modal.confirm({
    title: '删除用户',
    content: `确认删除「${u.name}（${u.account}）」？删除后不可恢复。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      users.value = await api.deleteUser(u.id)
      Message.success('用户已删除')
    }
  })
}

/** 重置密码：打开弹窗由管理员设置新密码，后端立即更新凭证 */
function resetPassword(u: User) {
  passwordTarget.value = u
  passwordForm.password = ''
  passwordVisible.value = true
}

/** 提交新密码：长度与后端校验保持一致 */
async function submitPassword(): Promise<boolean> {
  const target = passwordTarget.value
  if (!target) return false
  if (passwordForm.password.length < 6) {
    Message.warning('新密码至少 6 位')
    return false
  }
  try {
    await api.resetUserPassword(target.id, passwordForm.password)
    Message.success('密码已重置')
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '重置失败')
    return false
  }
}

/** 进入页面即加载；路由守卫已保证仅超级管理员可见 */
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
