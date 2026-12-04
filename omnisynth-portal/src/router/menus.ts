/**
 * 全局菜单定义（与 PRD 4.3 控制台信息架构一致）
 * 菜单按用户使用旅程组织：首页 → 智能体广场 → 我的工作 → 创建中心 → 治理中心 → 运营中心。
 * module 字段用于 RBAC 裁剪；children 支持三级菜单。
 */
import type { Component } from 'vue'

export interface MenuItem {
  key: string
  title: string
  path: string
  icon: string
  module: string
  badge?: string
  children?: MenuItem[]
}

export const MENUS: MenuItem[] = [
  { key: 'home', title: '首页', path: '/home', icon: 'icon-home', module: 'home' },
  { key: 'square', title: '智能体广场', path: '/square', icon: 'icon-apps', module: 'square', badge: '20' },
  { key: 'work', title: '我的工作', path: '/work', icon: 'icon-file', module: 'work' },
  {
    key: 'create', title: '创建中心', path: '/create', icon: 'icon-tool', module: 'create',
    children: [
      { key: 'create-agents', title: '智能体创建', path: '/create/agents', icon: 'icon-robot', module: 'create' },
      { key: 'create-workflows', title: '工作流编排', path: '/create/workflows', icon: 'icon-branch', module: 'create', badge: '10' },
      { key: 'create-knowledge', title: '知识库管理', path: '/create/knowledge', icon: 'icon-book', module: 'create' },
      { key: 'create-components', title: '组件管理', path: '/create/components', icon: 'icon-apps', module: 'create' },
      { key: 'create-atoms', title: '原子组件库', path: '/create/atoms', icon: 'icon-command', module: 'create' },
      { key: 'create-mcp', title: 'MCP 服务', path: '/create/mcp', icon: 'icon-link', module: 'create' },
      { key: 'create-models', title: '模型管理', path: '/create/models', icon: 'icon-cloud', module: 'create' }
    ]
  },
  { key: 'govern', title: '治理中心', path: '/govern', icon: 'icon-safe', module: 'govern' },
  { key: 'operate', title: '运营中心', path: '/operate', icon: 'icon-bar-chart', module: 'operate' },
  { key: 'developer', title: '开发者中心', path: '/developer', icon: 'icon-code', module: 'developer', badge: '生态' },
  {
    // 系统管理：仅超级管理员可见，集中承载租户、用户、角色与权限
    key: 'system', title: '系统管理', path: '/system', icon: 'icon-settings', module: 'system',
    children: [
      { key: 'system-tenants', title: '租户管理', path: '/system/tenants', icon: 'icon-cloud', module: 'system' },
      { key: 'system-users', title: '用户管理', path: '/system/users', icon: 'icon-robot', module: 'system' },
      { key: 'system-roles', title: '角色管理', path: '/system/roles', icon: 'icon-safe', module: 'system' },
      { key: 'system-permissions', title: '权限管理', path: '/system/permissions', icon: 'icon-link', module: 'system' }
    ]
  }
]

/** 依据可见模块过滤菜单，用于侧边栏渲染 */
export function filterMenus(menus: MenuItem[], canAccess: (m: string) => boolean): MenuItem[] {
  return menus
    .filter(m => canAccess(m.module))
    .map(m => ({ ...m, children: m.children?.filter(c => canAccess(c.module)) }))
}

/** 便于类型推导的占位导出，避免 TS 未使用告警 */
export type MenuIcon = Component
