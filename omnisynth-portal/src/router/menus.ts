/**
 * 全局菜单定义（与 PRD 4.3 控制台信息架构一致）
 * 菜单按用户使用旅程组织：首页 → 智能体广场 → 我的工作 → 创建中心 → 治理中心 → 运营中心。
 * module 字段用于 RBAC 裁剪；children 支持三级菜单。
 */
import type { Component } from 'vue'
import type { MenuConfigItem } from '@/types'

export interface MenuItem {
  key: string
  title: string
  path: string
  icon: string
  module: string
  children?: MenuItem[]
}

export const MENUS: MenuItem[] = [
  { key: 'home', title: '首页', path: '/home', icon: 'icon-home', module: 'home' },
  { key: 'square', title: '智能体广场', path: '/square', icon: 'icon-apps', module: 'square' },
  // 我的工作：个人工作台为分组落地页，文件中心作为其子菜单统一归口到个人工作空间
  {
    key: 'work', title: '我的工作', path: '/work', icon: 'icon-file', module: 'work',
    children: [
      { key: 'work-home', title: '工作台', path: '/work', icon: 'icon-file', module: 'work' },
      { key: 'workspace-list', title: '工作空间', path: '/workspace/list', icon: 'icon-desktop', module: 'work' },
      { key: 'file-center', title: '文件中心', path: '/workspace/files', icon: 'icon-folder', module: 'work' },
      { key: 'memory', title: '记忆系统', path: '/memory', icon: 'icon-bookmark', module: 'work' }
    ]
  },
  // 知识库管理：独立一级入口，面向全员的知识资产沉淀与检索
  { key: 'knowledge', title: '知识库管理', path: '/knowledge', icon: 'icon-book', module: 'knowledge' },
  // 任务调度中心：单智能体执行（一句话目标→规划→执行→产物）与多智能体协调（跨智能体项目协作）
  // 一级菜单为分组容器，落地页 /task-center 汇总两类执行的实时指标
  {
    key: 'task-center', title: '任务调度中心', path: '/task-center', icon: 'icon-command', module: 'dispatch',
    children: [
      { key: 'tasks', title: '单智能体执行', path: '/tasks', icon: 'icon-command', module: 'dispatch' },
      { key: 'dispatch', title: '多智能体协调', path: '/dispatch', icon: 'icon-robot', module: 'dispatch' }
    ]
  },
  {
    key: 'create', title: '创建中心', path: '/create', icon: 'icon-tool', module: 'create',
    children: [
      { key: 'create-workflows', title: '编排中心', path: '/create/workflows', icon: 'icon-branch', module: 'create' },
      // M6 提示词模板：与创建中心同组，因为模板是智能体与专家的配置原料
      { key: 'prompt-library', title: '提示词模板', path: '/prompts', icon: 'icon-file', module: 'create' },
      { key: 'expert-square', title: '专家广场', path: '/experts', icon: 'icon-user-group', module: 'create' }
    ]
  },
  {
    // 开发者中心：控制台做接入盘点与导航，各能力页只保留一个入口，避免同一功能多页重复
    key: 'developer', title: '开发者中心', path: '/developer', icon: 'icon-code', module: 'developer',
    children: [
      { key: 'developer-console', title: '接入控制台', path: '/developer', icon: 'icon-apps', module: 'developer' },
      { key: 'developer-mcp', title: 'MCP 服务', path: '/developer/mcp', icon: 'icon-link', module: 'developer' },
      { key: 'developer-connectors', title: '应用连接器', path: '/developer/connectors', icon: 'icon-link', module: 'developer' },
      { key: 'developer-mcp-import', title: '工具导入', path: '/developer/mcp-import', icon: 'icon-import', module: 'developer' },
      { key: 'developer-mcp-builder', title: 'MCP Server 构建器', path: '/developer/mcp-builder', icon: 'icon-code', module: 'developer' },
      { key: 'developer-components', title: '组件管理', path: '/developer/components', icon: 'icon-apps', module: 'developer' },
      { key: 'developer-channels', title: '发布渠道', path: '/developer/channels', icon: 'icon-import', module: 'developer' },
      { key: 'developer-eval', title: '评测运营', path: '/developer/eval', icon: 'icon-check-circle', module: 'developer' }
    ]
  },
  { key: 'govern', title: '治理中心', path: '/govern', icon: 'icon-safe', module: 'govern' },
  {
    key: 'operate', title: '运营中心', path: '/operate', icon: 'icon-bar-chart', module: 'operate',
    children: [
      { key: 'operate-trace', title: '全链路追踪', path: '/operate/trace', icon: 'icon-branch', module: 'operate' },
      { key: 'operate-tuning', title: '模型调优闭环', path: '/operate/tuning', icon: 'icon-experiment', module: 'operate' }
    ]
  },
  { key: 'docs', title: '文档中心', path: '/docs', icon: 'icon-book', module: 'docs' },
  {
    // 系统管理：仅超级管理员可见，集中承载租户、用户、角色与权限
    key: 'system', title: '系统管理', path: '/system', icon: 'icon-settings', module: 'system',
    children: [
      { key: 'system-tenants', title: '租户管理', path: '/system/tenants', icon: 'icon-cloud', module: 'system' },
      { key: 'system-users', title: '用户管理', path: '/system/users', icon: 'icon-robot', module: 'system' },
      { key: 'system-roles', title: '角色管理', path: '/system/roles', icon: 'icon-safe', module: 'system' },
      { key: 'system-permissions', title: '权限管理', path: '/system/permissions', icon: 'icon-link', module: 'system' },
      { key: 'system-menus', title: '菜单管理', path: '/system/menus', icon: 'icon-menu', module: 'system' },
      { key: 'system-dict', title: '字典管理', path: '/system/dict', icon: 'icon-book', module: 'system' },
      { key: 'system-models', title: '模型管理', path: '/system/models', icon: 'icon-cloud', module: 'system' },
      { key: 'system-sandbox', title: '沙箱运行态', path: '/system/sandbox', icon: 'icon-desktop', module: 'system' },
      { key: 'system-settings', title: '系统设置', path: '/system/settings', icon: 'icon-command', module: 'system' }
    ]
  }
]

/**
 * 把租户菜单配置叠加到静态目录上：
 * - 静态项按 sortOrder 重排，hidden/deleted 项移除；
 * - 自定义项（custom，来自现有页面）作为一级菜单插入；
 * - 未配置的静态项保持默认顺序（默认序号取其在 MENUS 中的位置）。
 * options.includeHidden 供管理页使用：隐藏项原位保留并带 hidden 标记，便于恢复。
 */
export function applyMenuConfig(
  base: MenuItem[],
  configs: MenuConfigItem[],
  options?: { includeHidden?: boolean }
): MenuItem[] {
  const includeHidden = options?.includeHidden ?? false
  const active = configs.filter(c => !c.deleted && (includeHidden || !c.hidden))
  const byKey = new Map(active.map(c => [c.key, c]))
  const removedKeys = new Set(configs.filter(c => c.deleted || (!includeHidden && c.hidden)).map(c => c.key))

  const overlay = (item: MenuItem): MenuItem => {
    const cfg = byKey.get(item.key)
    return { ...item, title: cfg?.title || item.title, icon: cfg?.icon || item.icon }
  }

  // 一级：静态项 + 租户新增的自定义项，已移除项不出现在列表中；按 key 去重防脏数据重复
  const topLevel: MenuItem[] = base.filter(m => !removedKeys.has(m.key)).map(overlay)
  const topKeys = new Set(topLevel.map(m => m.key))
  active.filter(c => c.custom && !c.parentKey && !topKeys.has(c.key)).forEach(c => {
    topLevel.push({
      key: c.key, title: c.title, path: c.path, icon: c.icon || 'icon-apps',
      module: c.module
    })
    topKeys.add(c.key)
  })

  // 排序值：未配置的静态项用原始位置，自定义项用配置值
  const topOrders = new Map<string, number>()
  base.forEach((m, i) => topOrders.set(m.key, byKey.get(m.key)?.sortOrder ?? i))
  active.filter(c => c.custom && !c.parentKey).forEach(c => topOrders.set(c.key, c.sortOrder))

  return topLevel
    .sort((a, b) => (topOrders.get(a.key) ?? 99) - (topOrders.get(b.key) ?? 99))
    .map(m => {
      const staticChildren = (m.children || [])
        .map((c, i) => ({
          item: overlay(c),
          order: byKey.get(c.key)?.sortOrder ?? i
        }))
        .filter(p => !removedKeys.has(p.item.key))
      const childKeys = new Set(staticChildren.map(p => p.item.key))
      const customChildren = active
        .filter(c => c.custom && c.parentKey === m.key && !childKeys.has(c.key))
        .map(c => ({
          item: {
            key: c.key, title: c.title, path: c.path, icon: c.icon || 'icon-apps',
            module: c.module
          } as MenuItem,
          order: c.sortOrder
        }))
      const children = [...staticChildren, ...customChildren]
        .sort((a, b) => a.order - b.order)
        .map(p => p.item)
      return { ...m, children: children.length ? children : undefined }
    })
}

/**
 * 依据可见模块过滤菜单，用于侧边栏渲染。
 * 分组内的子项可能属于不同模块（如任务调度中心下两个子菜单分属 work 与 dispatch），
 * 因此一级项在其自身模块不可见、但仍有可见子项时保留，避免整组对部分角色消失。
 */
export function filterMenus(menus: MenuItem[], canAccess: (m: string) => boolean): MenuItem[] {
  const visible = menus.map(m => {
    const children = m.children?.filter(c => canAccess(c.module))
    const selfVisible = canAccess(m.module)
    return { ...m, children, keep: selfVisible || !!children?.length }
  })
  return visible
    .filter(m => m.keep)
    .map(({ keep: _keep, ...m }) => (m.children?.length ? m : { ...m, children: undefined }))
}

/** 便于类型推导的占位导出，避免 TS 未使用告警 */
export type MenuIcon = Component
