<template>
  <!--
    系统管理 · 角色管理
    页面职责：展示五类内置角色的职责、成员数量与授权范围，并维护非管理员角色的可见菜单。
    用户场景：超级管理员核对角色边界、调整普通/开发/运营/审计角色可访问的菜单模块。
    数据来源：src/api 的 api.roles（角色字典）、api.listUsers（成员数统计）、api.saveRole（保存并写审计）。
    权限与路由：路由 /system/roles，meta.module = 'system'；仅超级管理员可访问。
    一期边界：角色为内置五类，不支持自定义新增；细粒度权限点统一在「权限管理」页维护。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>角色管理</h1>
      </div>
      <div class="acts">
        <a-radio-group v-model="viewMode" type="button" size="small">
          <a-radio value="card">卡片</a-radio>
          <a-radio value="list">列表</a-radio>
        </a-radio-group>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>
          新建角色
        </a-button>
        <a-button @click="router.push('/system/permissions')">
          <template #icon><icon-lock /></template>
          权限管理
        </a-button>
      </div>
    </div>

    <!-- 角色卡片：遍历五类内置角色，admin 卡片高亮且不提供编辑入口 -->
    <div v-if="viewMode === 'card'" class="role-grid">
      <div v-for="r in roles" :key="r.key" class="role-card" :class="{ admin: r.key === 'admin' }">
        <div class="rc-head">
          <div class="rc-title">
            <div class="rc-icon" :class="r.key">{{ r.name.slice(0, 1) }}</div>
            <div>
              <b>{{ r.name }}</b>
              <div class="small muted">{{ r.key }}</div>
            </div>
          </div>
          <span class="chip" :class="r.key === 'admin' ? 'purple' : 'primary'">
            {{ r.key === 'admin' ? '超级管理员' : `${userCount(r.key)} 人` }}
          </span>
        </div>

        <p class="rc-desc">{{ r.description }}</p>

        <!-- 可见菜单：role.modules 经字典映射为中文，空数组给出兜底文案 -->
        <div class="rc-block">
          <span class="rc-label">可见菜单</span>
          <div class="tag-wrap">
            <span v-for="m in r.modules" :key="m" class="chip">{{ moduleName(m) }}</span>
            <span v-if="!r.modules.length" class="small muted">未授权任何菜单</span>
          </div>
        </div>

        <!-- 管理权限：最多展示 5 个，超出部分用 +N 折叠，避免卡片过长 -->
        <div class="rc-block">
          <span class="rc-label">管理权限</span>
          <div class="tag-wrap">
            <span v-for="m in r.manage.slice(0, 5)" :key="m" class="chip warning">{{ m }}</span>
            <span v-if="r.manage.length > 5" class="chip">+{{ r.manage.length - 5 }}</span>
            <span v-if="!r.manage.length" class="small muted">纯使用角色</span>
          </div>
        </div>

        <!-- 底部：超级管理员展示独占标识，其余角色提供编辑入口 -->
        <div class="rc-foot">
          <span class="small muted">权限点 {{ r.permissions.length }} 个</span>
          <div class="row gap6">
            <a-button v-if="!isBuiltin(r.key)" size="small" status="danger" @click="removeRole(r)">删除</a-button>
            <a-button v-if="r.key !== 'admin'" size="small" @click="openEdit(r)">
              <template #icon><icon-edit /></template>
              编辑角色
            </a-button>
            <span v-else class="chip purple">系统管理独占 · 不可编辑</span>
          </div>
        </div>
      </div>
    </div>

    <!-- 列表视图：与卡片信息等价，菜单/权限以标签行展示，操作收在行尾 -->
    <div v-else class="panel role-table">
      <a-table :data="roles" :pagination="false" row-key="key">
        <template #columns>
          <a-table-column title="角色" :width="220">
            <template #cell="{ record }">
              <div class="rc-title">
                <div class="rc-icon" :class="record.key">{{ record.name.slice(0, 1) }}</div>
                <div>
                  <b>{{ record.name }}</b>
                  <div class="small muted">{{ record.key }}</div>
                </div>
              </div>
            </template>
          </a-table-column>
          <a-table-column title="描述" data-index="description" :width="230" />
          <a-table-column title="成员" :width="80">
            <template #cell="{ record }">
              {{ record.key === 'admin' ? '—' : `${userCount(record.key)} 人` }}
            </template>
          </a-table-column>
          <a-table-column title="可见菜单">
            <template #cell="{ record }">
              <div class="tag-wrap">
                <span v-for="m in record.modules" :key="m" class="chip">{{ moduleName(m) }}</span>
                <span v-if="!record.modules.length" class="small muted">未授权任何菜单</span>
              </div>
            </template>
          </a-table-column>
          <a-table-column title="权限点" :width="80">
            <template #cell="{ record }">{{ record.permissions.length }} 个</template>
          </a-table-column>
          <a-table-column title="操作" :width="180" align="right">
            <template #cell="{ record }">
              <div class="row gap6" style="justify-content: flex-end">
                <a-button v-if="!isBuiltin(record.key)" size="mini" status="danger" @click="removeRole(record)">
                  删除
                </a-button>
                <a-button v-if="record.key !== 'admin'" size="mini" @click="openEdit(record)">
                  <template #icon><icon-edit /></template>编辑
                </a-button>
                <span v-else class="chip purple">不可编辑</span>
              </div>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <a-modal
      v-model:visible="createVisible"
      title="新建角色"
      :width="520"
      :on-before-ok="submitCreate"
      ok-text="创建"
      cancel-text="取消"
    >
      <a-form :model="createForm" layout="vertical">
        <a-form-item label="角色标识" required>
          <a-input v-model="createForm.key" placeholder="小写字母开头，3-30 位，如 risk_owner" :max-length="30" show-word-limit />
        </a-form-item>
        <a-form-item label="角色名称" required>
          <a-input v-model="createForm.name" :max-length="20" show-word-limit />
        </a-form-item>
        <a-form-item label="角色描述">
          <a-textarea v-model="createForm.description" :auto-size="{ minRows: 2, maxRows: 4 }" :max-length="120" show-word-limit />
        </a-form-item>
        <a-form-item label="可见菜单" required>
          <a-checkbox-group v-model="createForm.modules">
            <a-checkbox v-for="m in MODULE_OPTIONS" :key="m.key" :value="m.key" :disabled="m.key === 'system'">
              {{ m.label }}
            </a-checkbox>
          </a-checkbox-group>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 编辑角色弹窗：仅可改名称/描述/可见菜单，system 模块固定禁用 -->
    <a-modal
      v-model:visible="visible"
      title="编辑角色"
      :width="520"
      :on-before-ok="submit"
      ok-text="保存"
      cancel-text="取消"
    >
      <a-form :model="form" layout="vertical">
        <a-form-item label="角色名称" required>
          <a-input v-model="form.name" :max-length="20" show-word-limit />
        </a-form-item>
        <a-form-item label="角色描述">
          <a-textarea v-model="form.description" :auto-size="{ minRows: 2, maxRows: 4 }" :max-length="120" show-word-limit />
        </a-form-item>
        <a-form-item label="可见菜单" required>
          <a-checkbox-group v-model="form.modules">
            <a-checkbox v-for="m in MODULE_OPTIONS" :key="m.key" :value="m.key" :disabled="m.key === 'system'">
              {{ m.label }}
            </a-checkbox>
          </a-checkbox-group>
        </a-form-item>
        <div class="notice info">
          <icon-info-circle />
          系统管理仅超级管理员可见；保存后将同步该角色的菜单权限点，用户需重新登录生效。
        </div>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 角色管理
 * 场景：超级管理员查看五类内置角色的职责边界与成员数量，调整非管理员角色的可见菜单。
 * 逻辑：角色来自 api.roles()，成员数由 api.listUsers() 聚合；
 *      保存时同步 menu:* 权限点，保证菜单裁剪与权限管理页一致。
 * 边界：admin 角色在页面与 api 层双重保护，均不可编辑。
 */
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import { IconEdit, IconInfoCircle, IconLock, IconPlus } from '@arco-design/web-vue/es/icon'
import { api, menuPermissionsForModules } from '@/api'
import type { Role, RoleKey, User } from '@/types'

const router = useRouter()

/** 菜单模块字典：key 与路由 meta.module 对齐，system 固定禁用（仅超级管理员） */
const MODULE_OPTIONS = [
  { key: 'home', label: '首页' },
  { key: 'square', label: '智能体广场' },
  { key: 'work', label: '我的工作' },
  { key: 'knowledge', label: '知识库管理' },
  { key: 'dispatch', label: '任务调度中心' },
  { key: 'create', label: '创建中心' },
  { key: 'govern', label: '治理中心' },
  { key: 'operate', label: '运营中心' },
  { key: 'developer', label: '开发者中心' },
  { key: 'system', label: '系统管理（仅超级管理员）' }
]

/** 角色列表：页面卡片与保存结果的数据源 */
const roles = ref<Role[]>([])
/** 视图模式：卡片（默认，展示职责与授权明细）/ 列表（紧凑对照） */
const viewMode = ref<'card' | 'list'>('card')
/** 用户列表：仅用于聚合各角色成员数 */
const users = ref<User[]>([])
/** 编辑弹窗可见性 */
const visible = ref(false)
/** 新建弹窗可见性 */
const createVisible = ref(false)
const createForm = reactive({
  key: '',
  name: '',
  description: '',
  modules: ['home'] as string[]
})

/** 内置角色不允许删除 */
const BUILTIN_ROLES = ['admin', 'developer', 'user', 'operator', 'auditor']
function isBuiltin(key: string) {
  return BUILTIN_ROLES.includes(key)
}

function openCreate() {
  Object.assign(createForm, { key: '', name: '', description: '', modules: ['home'] })
  createVisible.value = true
}

/** 新建角色：校验标识与菜单，成功后刷新角色列表 */
async function submitCreate(): Promise<boolean> {
  if (!/^[a-z][a-z0-9_]{2,29}$/.test(createForm.key.trim())) {
    Message.warning('角色标识需以字母开头，3-30 位小写字母、数字或下划线')
    return false
  }
  if (!createForm.name.trim()) {
    Message.warning('请输入角色名称')
    return false
  }
  if (!createForm.modules.length) {
    Message.warning('请至少选择一个可见菜单')
    return false
  }
  try {
    roles.value = await api.createRole({
      key: createForm.key.trim(),
      name: createForm.name.trim(),
      description: createForm.description.trim(),
      modules: [...createForm.modules],
      // 菜单权限 key 必须按后端权限目录生成（如 create → menu:workbench/knowledge/mcp/models），
      // 不可直接拼 menu:${module}，否则会产生 menu:work/menu:create 等目录中不存在的 key
      permissions: menuPermissionsForModules(createForm.modules),
      usage: ['按授权使用'],
      manage: []
    })
    Message.success('角色已创建')
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '创建失败')
    return false
  }
}

/** 删除自定义角色：有成员时后端会拦截并返回原因 */
function removeRole(r: Role) {
  Modal.confirm({
    title: '删除角色',
    content: `确认删除自定义角色「${r.name}」？仍有成员时不允许删除。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        roles.value = await api.deleteRole(r.key)
        Message.success('角色已删除')
      } catch (e) {
        Message.error(e instanceof Error ? e.message : '删除失败')
      }
    }
  })
}
/** 当前编辑的角色 key；保存时据此定位目标角色 */
const editingKey = ref<RoleKey | null>(null)
/** 表单草稿：仅包含可编辑的名称、描述与可见菜单 */
const form = reactive({ name: '', description: '', modules: [] as string[] })

/** 统计某角色的成员数，供卡片右上角展示 */
function userCount(key: RoleKey) {
  return users.value.filter(u => u.role === key).length
}

/** 菜单 key 转中文名；字典缺失时回退为 key */
function moduleName(key: string) {
  return MODULE_OPTIONS.find(m => m.key === key)?.label || key
}

/** 首屏加载：角色与用户均来自后端，用户列表用于统计成员数 */
async function load() {
  roles.value = await api.roles()
  users.value = await api.listUsers()
}

/** 打开编辑弹窗：admin 在入口处直接拦截；其余角色复制一份 modules，避免直接改接口数据 */
function openEdit(r: Role) {
  if (r.key === 'admin') {
    Message.warning('超级管理员为平台内置角色，不可编辑')
    return
  }
  editingKey.value = r.key
  Object.assign(form, { name: r.name, description: r.description, modules: [...r.modules] })
  visible.value = true
}

/**
 * 保存角色：校验名称与菜单后，重建权限点再调用 api.saveRole。
 * 权限点重建规则：保留原非菜单权限，仅用当前可见菜单生成新的 menu:*。
 * @returns 是否保存成功，供 Modal 的 on-before-ok 判断是否关闭
 */
async function submit(): Promise<boolean> {
  if (!form.name.trim()) {
    Message.warning('请输入角色名称')
    return false
  }
  // 至少保留一个菜单，避免该角色登录后无任何入口
  if (!form.modules.length) {
    Message.warning('请至少保留一个可见菜单')
    return false
  }
  const target = roles.value.find(r => r.key === editingKey.value)
  if (!target) return false
  // 保留非菜单权限点，只用当前勾选的菜单重建 menu:*，防止菜单与权限点脱节；
  // 权限 key 经真实权限目录映射生成（如 create → menu:workbench/knowledge/mcp/models），
  // 不可直接拼 menu:${module}，否则会产生 menu:work/menu:create 等目录中不存在的 key
  const permissions = [
    ...target.permissions.filter(p => !p.startsWith('menu:')),
    ...menuPermissionsForModules(form.modules)
  ]
  try {
    roles.value = await api.saveRole({
      ...target,
      name: form.name.trim(),
      description: form.description.trim(),
      modules: [...form.modules],
      permissions
    })
    Message.success('角色已更新，相关用户重新登录后生效')
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
    return false
  }
}

/** 进入页面即加载角色与用户数据 */
onMounted(load)
</script>

<style scoped>
.role-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}
.role-card {
  background: var(--panel-bg);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  box-shadow: var(--shadow);
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.role-card.admin {
  border-color: var(--purple);
  background: linear-gradient(150deg, var(--purple-bg), var(--panel-bg) 60%);
}
.rc-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.rc-title {
  display: flex;
  align-items: center;
  gap: 10px;
}
.rc-title b {
  font-size: 15px;
}
.rc-icon {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  font-weight: 700;
  background: linear-gradient(135deg, #165dff, #7b61ff);
}
.rc-icon.admin {
  background: linear-gradient(135deg, #7b61ff, #f759ab);
}
.rc-desc {
  color: var(--ink-3);
  font-size: 12.5px;
  line-height: 1.7;
  margin: 0;
  min-height: 42px;
}
.rc-block {
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.rc-label {
  font-size: 11.5px;
  color: var(--ink-3);
  letter-spacing: 0.4px;
}
.tag-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.rc-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-top: 1px dashed var(--line);
  padding-top: 12px;
  margin-top: auto;
}
@media (max-width: 1000px) {
  .role-grid {
    grid-template-columns: 1fr;
  }
}
.role-table {
  padding: 4px 12px 12px;
}
.role-table .rc-icon {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  font-size: 13px;
}
.role-table .rc-title b {
  font-size: 13.5px;
}
</style>
