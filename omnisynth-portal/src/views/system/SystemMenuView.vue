<template>
  <div class="menu-admin">
    <div class="page-head">
      <div>
        <h1>菜单管理</h1>
        <p class="sub">调整当前租户的导航菜单：排序、新增、删除、隐藏，配置仅对本租户生效</p>
      </div>
      <div class="row gap8">
        <a-button @click="resetDefaults">
          <template #icon><icon-refresh /></template>恢复默认
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>新增菜单
        </a-button>
      </div>
    </div>

    <div class="notice info mb12">
      <icon-info-circle />
      隐藏的菜单仍保留配置，可随时恢复；删除静态菜单后可通过「恢复默认」还原。排序按同级从上到下生效。
    </div>

    <div class="panel">
      <a-table :columns="columns" :data="tableRows" :pagination="false" row-key="key" :expandable="{ expandedRowKeys }"
        @expanded-rows-change="onExpand">
        <template #title="{ record }">
          <div class="menu-title-cell">
            <component :is="iconOf(record.icon)" class="menu-title-ic" />
            <span>{{ record.title }}</span>
            <span v-if="record.custom" class="chip purple">自定义</span>
            <span v-if="record.hidden" class="chip warning">已隐藏</span>
          </div>
        </template>
        <template #kind="{ record }">
          <span class="chip">{{ record.parentKey ? '二级菜单' : '一级菜单' }}</span>
        </template>
        <template #sort="{ record }">
          <span class="mono">{{ record.sortOrder }}</span>
        </template>
        <template #actions="{ record }">
          <div class="row gap4">
            <a-tooltip content="上移">
              <a-button size="mini" :disabled="record.first" @click="move(record, -1)">
                <template #icon><icon-up /></template>
              </a-button>
            </a-tooltip>
            <a-tooltip content="下移">
              <a-button size="mini" :disabled="record.last" @click="move(record, 1)">
                <template #icon><icon-down /></template>
              </a-button>
            </a-tooltip>
            <a-tooltip :content="record.hidden ? '显示' : '隐藏'">
              <a-button size="mini" @click="toggleHidden(record)">
                <template #icon><icon-eye v-if="record.hidden" /><icon-eye-invisible v-else /></template>
              </a-button>
            </a-tooltip>
            <a-tooltip content="编辑">
              <a-button size="mini" @click="openEdit(record)">
                <template #icon><icon-edit /></template>
              </a-button>
            </a-tooltip>
            <a-popconfirm title="确认删除该菜单？" @ok="remove(record)">
              <a-button size="mini" status="danger">
                <template #icon><icon-delete /></template>
              </a-button>
            </a-popconfirm>
          </div>
        </template>
      </a-table>
    </div>

    <!-- 新增 / 编辑弹窗 -->
    <a-modal v-model:visible="formVisible" :title="editingKey ? '编辑菜单' : '新增菜单'" @ok="submitForm" @cancel="formVisible = false">
      <a-form :model="form" layout="vertical">
        <a-form-item v-if="!editingKey" label="选择页面" required>
          <a-select v-model="form.sourceKey" placeholder="从现有页面中选择" @change="onSourceChange">
            <a-option v-for="p in pagePool" :key="p.key" :value="p.key">{{ p.title }} · {{ p.path }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="归属层级">
          <a-select v-model="form.parentKey" placeholder="不选则为一级菜单" allow-clear>
            <a-option value="">一级菜单</a-option>
            <a-option v-for="m in topMenus" :key="m.key" :value="m.key">{{ m.title }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="菜单名称" required>
          <a-input v-model="form.title" max-length="40" placeholder="显示名称" />
        </a-form-item>
        <a-form-item label="图标">
          <a-select v-model="form.icon" placeholder="选择图标">
            <a-option v-for="(comp, name) in ICON_OPTIONS" :key="name" :value="name">
              <span class="row gap6"><component :is="comp" />{{ name }}</span>
            </a-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 系统管理 / 菜单管理
 * 页面职责：为当前租户定制导航菜单，支持同级排序、新增（从现有页面选择）、隐藏与删除。
 * 用户场景：管理员按本租户业务侧重裁剪菜单，例如隐藏不用的模块、把常用页面提升为一级入口。
 * 数据来源：api.listMenus() 读取租户覆盖配置，与静态 MENUS 合并为当前可见菜单树。
 * 关键交互：表格行上移/下移调整 sortOrder；隐藏/显示保留配置可恢复；删除静态项软删除、自定义项物理删除；恢复默认清空全部配置。
 * 一期边界：只改导航展示，不新增页面与路由；新增菜单只能指向已存在的页面，权限仍由 meta.module 的 RBAC 控制。
 */
import { computed, onMounted, ref, h } from 'vue'
import { Modal, Message } from '@arco-design/web-vue'
import {
  IconApps, IconBarChart, IconBook, IconBranch, IconCloud, IconCode, IconCommand,
  IconDelete, IconDown, IconEdit, IconEye, IconEyeInvisible, IconFile, IconHome,
  IconInfoCircle, IconLink, IconMenu, IconPlus, IconRefresh, IconRobot, IconSafe,
  IconSettings, IconTool, IconUp, IconBookmark, IconUserGroup, IconDesktop
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { MENUS, applyMenuConfig, type MenuItem } from '@/router/menus'
import type { MenuConfigItem } from '@/types'

const ICON_OPTIONS: Record<string, unknown> = {
  'icon-home': IconHome, 'icon-apps': IconApps, 'icon-file': IconFile, 'icon-tool': IconTool,
  'icon-branch': IconBranch, 'icon-book': IconBook, 'icon-command': IconCommand, 'icon-link': IconLink,
  'icon-cloud': IconCloud, 'icon-safe': IconSafe, 'icon-bar-chart': IconBarChart, 'icon-code': IconCode,
  'icon-robot': IconRobot, 'icon-menu': IconMenu, 'icon-settings': IconSettings,
  'icon-bookmark': IconBookmark, 'icon-user-group': IconUserGroup, 'icon-desktop': IconDesktop
}
function iconOf(name: string) {
  return (ICON_OPTIONS[name] || IconApps) as never
}

/** 可作为新增菜单的页面池：现有路由中有明确 module 的静态页面，排除详情/编辑器类动态页 */
const pagePool: { key: string; title: string; path: string; icon: string; module: string }[] = [
  { key: 'home', title: '首页', path: '/home', icon: 'icon-home', module: 'home' },
  { key: 'square', title: '智能体广场', path: '/square', icon: 'icon-apps', module: 'square' },
  { key: 'work', title: '我的工作', path: '/work', icon: 'icon-file', module: 'work' },
  { key: 'file-center', title: '文件中心', path: '/workspace/files', icon: 'icon-folder', module: 'work' },
  { key: 'memory', title: '记忆系统', path: '/memory', icon: 'icon-bookmark', module: 'work' },
  { key: 'knowledge', title: '知识库管理', path: '/knowledge', icon: 'icon-book', module: 'knowledge' },
  { key: 'dispatch', title: '多智能体协调', path: '/dispatch', icon: 'icon-robot', module: 'dispatch' },
  { key: 'tasks', title: '单智能体执行', path: '/tasks', icon: 'icon-command', module: 'dispatch' },
  { key: 'create-agents', title: '创建中心', path: '/create', icon: 'icon-robot', module: 'create' },
  { key: 'create-workflows', title: '工作流编排', path: '/create/workflows', icon: 'icon-branch', module: 'create' },
  { key: 'prompt-library', title: '提示词模板', path: '/prompts', icon: 'icon-file', module: 'create' },
  { key: 'expert-square', title: '专家广场', path: '/experts', icon: 'icon-user-group', module: 'create' },
  { key: 'developer-components', title: '组件管理', path: '/developer/components', icon: 'icon-apps', module: 'developer' },
  { key: 'developer-mcp', title: 'MCP 服务', path: '/developer/mcp', icon: 'icon-link', module: 'developer' },
  { key: 'developer-mcp-import', title: '工具导入', path: '/developer/mcp-import', icon: 'icon-import', module: 'developer' },
  { key: 'developer-mcp-builder', title: 'MCP Server 构建器', path: '/developer/mcp-builder', icon: 'icon-code', module: 'developer' },
  { key: 'govern', title: '治理中心', path: '/govern', icon: 'icon-safe', module: 'govern' },
  { key: 'operate', title: '运营中心', path: '/operate', icon: 'icon-bar-chart', module: 'operate' },
  { key: 'developer', title: '开发者中心', path: '/developer', icon: 'icon-code', module: 'developer' },
  { key: 'system-tenants', title: '租户管理', path: '/system/tenants', icon: 'icon-cloud', module: 'system' },
  { key: 'system-users', title: '用户管理', path: '/system/users', icon: 'icon-robot', module: 'system' },
  { key: 'system-roles', title: '角色管理', path: '/system/roles', icon: 'icon-safe', module: 'system' },
  { key: 'system-permissions', title: '权限管理', path: '/system/permissions', icon: 'icon-link', module: 'system' },
  { key: 'system-menus', title: '菜单管理', path: '/system/menus', icon: 'icon-menu', module: 'system' },
  { key: 'system-dict', title: '字典管理', path: '/system/dict', icon: 'icon-book', module: 'system' },
  { key: 'system-models', title: '模型管理', path: '/system/models', icon: 'icon-cloud', module: 'system' },
  { key: 'system-settings', title: '系统设置', path: '/system/settings', icon: 'icon-command', module: 'system' }
]

const configs = ref<MenuConfigItem[]>([])
/** 合并后的菜单树（含被隐藏项，便于管理页操作） */
const menuTree = ref<MenuItem[]>([])
const expandedRowKeys = ref<string[]>(['work', 'task-center', 'create', 'system'])

interface Row extends MenuItem {
  parentKey: string
  hidden: boolean
  custom: boolean
  sortOrder: number
  first: boolean
  last: boolean
  children?: Row[]
}

const columns = [
  { title: '菜单名称', dataIndex: 'title', slotName: 'title', width: 220 },
  { title: '类型', dataIndex: 'kind', slotName: 'kind', width: 100 },
  { title: '路径', dataIndex: 'path', width: 180 },
  { title: '排序', dataIndex: 'sort', slotName: 'sort', width: 70 },
  { title: '操作', dataIndex: 'actions', slotName: 'actions', width: 200 }
]

/** 把合并菜单树摊平成表格行，标记同级首末项以禁用上移/下移 */
function flatten(menus: MenuItem[]): Row[] {
  const rows: Row[] = []
  const walk = (list: MenuItem[], parentKey: string) => {
    list.forEach((m, i) => {
      const cfg = configs.value.find(c => c.key === m.key)
      rows.push({
        ...m,
        parentKey,
        hidden: cfg?.hidden || configs.value.some(c => c.key === m.key && c.deleted),
        custom: cfg?.custom || false,
        sortOrder: cfg?.sortOrder ?? i,
        first: i === 0,
        last: i === list.length - 1,
        children: undefined
      } as Row)
      if (m.children?.length) walk(m.children, m.key)
    })
  }
  walk(menus, '')
  return rows
}

/** 从后端配置 + 静态目录生成完整树（含隐藏项，供管理页显示状态） */
function buildTree(): MenuItem[] {
  // 管理页需要看到隐藏项（原位显示、带“已隐藏”标记），只需过滤已删除项
  return applyMenuConfig(MENUS, configs.value.filter(c => !c.deleted), { includeHidden: true })
}

const tableRows = computed(() => flatten(menuTree.value))
const topMenus = computed(() => menuTree.value.filter(m => !configs.value.find(c => c.key === m.key)?.parentKey))

async function load() {
  configs.value = await api.listMenus()
  menuTree.value = buildTree()
  notifyMenuChanged()
}

/** 通知布局层重新拉取菜单配置 */
function notifyMenuChanged() {
  window.dispatchEvent(new CustomEvent('omnisynth:menus-changed'))
}

function onExpand(keys: string[]) {
  expandedRowKeys.value = keys
}

/** 确保静态菜单有配置记录，便于后续隐藏/排序/编辑 */
async function ensure(key: string, sortOrder = 99) {
  const existing = configs.value.find(c => c.key === key)
  if (existing && !existing.deleted) return existing
  const staticSource = flatten(MENUS.map(m => ({ ...m }))).find(p => p.key === key)
  const poolSource = pagePool.find(p => p.key === key)
  const source = staticSource || poolSource
  if (!source) throw new Error('未找到菜单源信息：' + key)
  const cfg = await api.ensureMenu({
    key, parentKey: staticSource?.parentKey || undefined,
    title: source.title, path: source.path, icon: source.icon, module: source.module,
    sortOrder: existing?.sortOrder ?? sortOrder
  })
  configs.value = [...configs.value.filter(c => c.key !== key), cfg]
  return cfg
}

/** 同级上移/下移：交换两项 sortOrder 后批量提交 */
async function move(row: Row, delta: -1 | 1) {
  const siblings = tableRows.value.filter(r => r.parentKey === row.parentKey)
  const index = siblings.findIndex(r => r.key === row.key)
  const target = siblings[index + delta]
  if (!target) return
  await Promise.all([ensure(row.key, row.sortOrder), ensure(target.key, target.sortOrder)])
  const orderA = configs.value.find(c => c.key === row.key)!.sortOrder
  const orderB = configs.value.find(c => c.key === target.key)!.sortOrder
  const items = [
    { key: row.key, sortOrder: orderB },
    { key: target.key, sortOrder: orderA }
  ]
  configs.value = await api.reorderMenus(items)
  await load()
  Message.success('菜单顺序已更新')
}

async function toggleHidden(row: Row) {
  await ensure(row.key, row.sortOrder)
  const next = !row.hidden
  const cfg = await api.toggleMenuHidden(row.key, next)
  configs.value = [...configs.value.filter(c => c.key !== row.key), cfg]
  await load()
  Message.success(next ? '菜单已隐藏' : '菜单已显示')
}

async function remove(row: Row) {
  await ensure(row.key, row.sortOrder)
  await api.deleteMenu(row.key)
  await load()
  Message.success('菜单已删除')
}

async function resetDefaults() {
  Modal.confirm({
    title: '恢复默认菜单',
    content: '将清空本租户全部菜单配置，恢复到系统默认导航。确认继续？',
    onOk: async () => {
      await api.resetMenus()
      await load()
      Message.success('已恢复默认菜单')
    }
  })
}

/* ---------- 新增 / 编辑 ---------- */
const formVisible = ref(false)
const editingKey = ref('')
const form = ref({ sourceKey: '', parentKey: '', title: '', icon: 'icon-apps', path: '', module: 'create', sortOrder: 99 })

function openCreate() {
  editingKey.value = ''
  form.value = { sourceKey: '', parentKey: '', title: '', icon: 'icon-apps', path: '', module: 'create', sortOrder: 99 }
  formVisible.value = true
}

function openEdit(row: Row) {
  editingKey.value = row.key
  form.value = {
    sourceKey: row.key, parentKey: row.parentKey, title: row.title, icon: row.icon,
    path: row.path, module: row.module, sortOrder: row.sortOrder
  }
  formVisible.value = true
}

function onSourceChange(value: unknown) {
  const key = String(value)
  const p = pagePool.find(item => item.key === key)
  if (p) {
    form.value.title = p.title
    form.value.icon = p.icon
    form.value.path = p.path
    form.value.module = p.module
  }
}

async function submitForm() {
  if (!form.value.title.trim()) {
    Message.error('请填写菜单名称')
    return
  }
  if (editingKey.value) {
    await ensure(editingKey.value, form.value.sortOrder)
    await api.updateMenu(editingKey.value, { title: form.value.title.trim(), icon: form.value.icon })
  } else {
    if (!form.value.sourceKey) {
      Message.error('请选择要添加的页面')
      return
    }
    const siblings = tableRows.value.filter(r => r.parentKey === (form.value.parentKey || ''))
    const nextSortOrder = siblings.length ? Math.max(...siblings.map(r => r.sortOrder)) + 1 : 0
    // 新增项用带前缀的 key 避免与静态菜单冲突
    const key = `custom-${form.value.sourceKey}-${Date.now().toString(36)}`
    await api.createMenu({
      key,
      parentKey: form.value.parentKey || undefined,
      title: form.value.title.trim(),
      path: form.value.path,
      icon: form.value.icon,
      module: form.value.module,
      sortOrder: nextSortOrder
    })
  }
  formVisible.value = false
  await load()
  Message.success(editingKey.value ? '菜单已更新' : '菜单已新增')
}

onMounted(load)
</script>

<style scoped>
.page-head .sub { font-size: 12px; color: var(--ink-3); margin: 4px 0 0; }
.menu-title-cell { display: flex; align-items: center; gap: 6px; }
.menu-title-ic { width: 15px; height: 15px; color: var(--brand); }
.row.gap4 { gap: 2px; }
</style>
