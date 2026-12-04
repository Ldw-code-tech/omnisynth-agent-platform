<template>
  <a-layout class="app-shell">
    <!-- 侧边导航：按角色可见模块动态裁剪 -->
    <a-layout-sider
      :width="232"
      :collapsed-width="64"
      :collapsed="collapsed"
      class="app-sider"
      :hide-trigger="true"
    >
      <div class="brand" :class="{ mini: collapsed }" title="返回门户" @click="router.push('/portal')">
        <div class="logo">万</div>
        <div v-if="!collapsed" class="brand-text">
          <b>万象智合</b>
          <span>OmniSynth</span>
        </div>
      </div>

      <div class="nav-scroll">
        <template v-for="menu in visibleMenus" :key="menu.key">
          <div
            class="nav-item"
            :class="{ active: isActive(menu) }"
            @click="onMenuClick(menu)"
          >
            <component :is="iconOf(menu.icon)" class="nav-ic" />
            <span v-if="!collapsed" class="nav-t">{{ menu.title }}</span>
            <span v-if="!collapsed && menu.badge" class="nav-badge">{{ menu.badge }}</span>
          </div>
          <div v-if="!collapsed && menu.children && isGroupOpen(menu)" class="sub-list">
            <div
              v-for="child in menu.children"
              :key="child.key"
              class="sub-item"
              :class="{ active: route.path === child.path }"
              @click="router.push(child.path)"
            >
              {{ child.title }}
              <span v-if="child.badge" class="nav-badge">{{ child.badge }}</span>
            </div>
          </div>
        </template>
      </div>

      <div v-if="!collapsed" class="sider-foot">
        <div class="foot-line">一期 · 强基固本</div>
        <div class="foot-sub">20 智能体 · 10 工作流</div>
      </div>
    </a-layout-sider>

    <a-layout>
      <!-- 顶栏：折叠、面包屑、全局搜索、通知与用户 -->
      <a-layout-header class="app-header">
        <div class="row gap12" style="flex: 1; min-width: 0">
          <a-button type="text" size="small" @click="collapsed = !collapsed">
            <component :is="collapsed ? IconMenuUnfold : IconMenuFold" :size="18" />
          </a-button>
          <a-breadcrumb>
            <a-breadcrumb-item>
              <span class="crumb-root" @click="router.push('/home')">万象智合</span>
            </a-breadcrumb-item>
            <a-breadcrumb-item v-for="c in crumbs" :key="c">{{ c }}</a-breadcrumb-item>
          </a-breadcrumb>
        </div>

        <div class="header-actions">
          <a-input
            v-model="keyword"
            class="global-search"
            placeholder="全局搜索：智能体 / 工作流 / 知识库"
            allow-clear
            @press-enter="doSearch"
          >
            <template #prefix><icon-search /></template>
          </a-input>

          <a-badge :count="3" dot>
            <a-button type="text" class="icon-btn"><icon-notification :size="17" /></a-button>
          </a-badge>

          <a-dropdown trigger="click">
            <div class="user-box">
              <a-avatar :size="28" style="background: var(--brand)">{{ (user.name || '用').slice(0, 1) }}</a-avatar>
              <div class="user-meta">
                <b>{{ user.name || '未登录' }}</b>
                <span>{{ user.roleName }} · {{ user.department }}</span>
              </div>
              <icon-down :size="12" class="muted" />
            </div>
            <template #content>
              <a-doption disabled>{{ user.account }}（{{ user.roleName }}）</a-doption>
              <a-doption @click="router.push('/portal')">返回门户</a-doption>
              <a-doption @click="router.push('/work')">我的工作</a-doption>
              <a-doption @click="resetDemo">重置演示数据</a-doption>
              <a-doption divided @click="onLogout">退出登录</a-doption>
            </template>
          </a-dropdown>
        </div>
      </a-layout-header>

      <a-layout-content class="app-content">
        <router-view v-slot="{ Component }">
          <component :is="Component" />
        </router-view>
      </a-layout-content>
    </a-layout>
  </a-layout>
</template>

<script setup lang="ts">
/**
 * 一期主框架
 * - 左侧按「首页→广场→我的工作→创建中心→治理中心→运营中心」组织，角色裁剪；
 * - 顶栏提供面包屑、全局搜索、通知与用户操作；
 * - 内容区仅负责路由出口，页面级逻辑下沉到各业务视图。
 */
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconApps, IconBarChart, IconBook, IconBranch, IconCloud, IconCode, IconCommand,
  IconDown, IconFile, IconHome, IconLink, IconMenuFold, IconMenuUnfold, IconNotification,
  IconRobot, IconSafe, IconSearch, IconSettings, IconTool
} from '@arco-design/web-vue/es/icon'
import { MENUS, filterMenus, type MenuItem } from '@/router/menus'
import { useUserStore } from '@/stores/user'
import { api } from '@/api'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

const collapsed = ref(false)
const keyword = ref('')
const openGroups = ref<string[]>(['create'])

const visibleMenus = computed(() => filterMenus(MENUS, user.canAccess))

/** 图标名到 Arco 图标组件的映射，避免动态字符串组件解析失败 */
const ICON_MAP: Record<string, unknown> = {
  'icon-home': IconHome,
  'icon-apps': IconApps,
  'icon-file': IconFile,
  'icon-tool': IconTool,
  'icon-branch': IconBranch,
  'icon-book': IconBook,
  'icon-command': IconCommand,
  'icon-link': IconLink,
  'icon-cloud': IconCloud,
  'icon-safe': IconSafe,
  'icon-bar-chart': IconBarChart,
  'icon-code': IconCode,
  'icon-robot': IconRobot,
  'icon-settings': IconSettings
}
function iconOf(name: string) {
  return (ICON_MAP[name] || IconApps) as never
}

function isGroupOpen(menu: MenuItem) {
  return openGroups.value.includes(menu.key) || route.path.startsWith(menu.path)
}

function isActive(menu: MenuItem) {
  if (menu.path === '/home') return route.path === '/home'
  if (menu.key === 'square') return route.path.startsWith('/square')
  if (menu.key === 'work') return route.path.startsWith('/work')
  if (menu.key === 'create') return route.path.startsWith('/create')
  return route.path.startsWith(menu.path)
}

function onMenuClick(menu: MenuItem) {
  if (menu.children?.length) {
    const idx = openGroups.value.indexOf(menu.key)
    if (idx >= 0) openGroups.value.splice(idx, 1)
    else openGroups.value.push(menu.key)
    if (!route.path.startsWith(menu.path)) router.push(menu.path)
    return
  }
  router.push(menu.path)
}

/** 面包屑：首页 / 当前模块 / 当前页面 */
const crumbs = computed(() => {
  const list: string[] = []
  const parent = visibleMenus.value.find(m => route.path.startsWith(m.path) && m.path !== '/home')
  if (parent && parent.key !== 'home') list.push(parent.title)
  const title = String(route.meta.title || '')
  if (title && title !== parent?.title) list.push(title)
  if (route.name === 'agent-detail') list[list.length - 1] = '智能体详情'
  return list.filter(Boolean)
})

function doSearch() {
  const kw = keyword.value.trim()
  if (!kw) return
  router.push({ path: '/square', query: { kw } })
}

function onLogout() {
  user.logout()
  router.push('/login')
}

function resetDemo() {
  Modal.confirm({
    title: '重置演示数据',
    content: '将清空本机所有操作记录并恢复种子数据，是否继续？',
    okText: '重置',
    onOk: () => {
      api.reset()
      Message.success('演示数据已重置，正在刷新页面…')
      setTimeout(() => window.location.reload(), 600)
    }
  })
}
</script>

<style scoped>
.app-shell { height: 100vh; }

.app-sider {
  background: #0d1b33;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.brand {
  height: 60px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 18px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  flex: 0 0 60px;
  cursor: pointer;
  transition: background 0.15s;
}
.brand:hover { background: rgba(255, 255, 255, 0.05); }
.brand.mini { justify-content: center; padding: 0; }
.logo {
  width: 30px; height: 30px; border-radius: 8px;
  background: linear-gradient(135deg, #165dff, #4d8dff);
  color: #fff; font-weight: 700; font-size: 15px;
  display: flex; align-items: center; justify-content: center;
  flex: 0 0 30px;
}
.brand-text { display: flex; flex-direction: column; line-height: 1.25; }
.brand-text b { color: #fff; font-size: 14px; letter-spacing: 0.5px; }
.brand-text span { color: #7a8ba8; font-size: 10px; letter-spacing: 1px; }

.nav-scroll { flex: 1; overflow-y: auto; padding: 10px 10px 16px; }
.nav-item {
  display: flex; align-items: center; gap: 10px;
  height: 40px; padding: 0 12px; margin-bottom: 3px;
  border-radius: 8px; color: #a9b6cc; cursor: pointer;
  font-size: 13.5px; transition: 0.15s;
  border-left: 2px solid transparent;
}
.nav-item:hover { background: rgba(255, 255, 255, 0.06); color: #fff; }
.nav-item.active {
  color: #fff;
  background: linear-gradient(90deg, rgba(22, 93, 255, 0.34), rgba(22, 93, 255, 0.06));
  border-left-color: #165dff;
}
.nav-ic { width: 16px; height: 16px; flex: 0 0 16px; opacity: 0.9; }
.nav-t { white-space: nowrap; }
.nav-badge {
  margin-left: auto; font-size: 10px; line-height: 16px;
  background: #165dff; color: #fff; border-radius: 999px; padding: 0 6px;
}
.sub-list { padding: 2px 0 6px 34px; }
.sub-item {
  font-size: 12.5px; color: #93a2ba; padding: 7px 10px;
  border-radius: 6px; cursor: pointer; display: flex; align-items: center;
}
.sub-item:hover { background: rgba(255, 255, 255, 0.05); color: #fff; }
.sub-item.active { color: #fff; background: rgba(22, 93, 255, 0.16); }

.sider-foot {
  padding: 12px 18px; border-top: 1px solid rgba(255, 255, 255, 0.06);
  flex: 0 0 auto;
}
.foot-line { color: #c9d4e6; font-size: 11.5px; }
.foot-sub { color: #6c7d99; font-size: 10.5px; margin-top: 2px; }

.app-header {
  height: 60px; background: #fff; border-bottom: 1px solid var(--line);
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 18px 0 10px; gap: 16px;
}
.crumb-root { cursor: pointer; color: var(--ink-3); }
.header-actions { display: flex; align-items: center; gap: 12px; }
.global-search { width: 260px; }
.global-search :deep(.arco-input-wrapper) { background: #f5f6f8; border-color: transparent; }
.icon-btn { color: var(--ink-2); }
.user-box { display: flex; align-items: center; gap: 8px; cursor: pointer; }
.user-meta { display: flex; flex-direction: column; line-height: 1.25; }
.user-meta b { font-size: 12.5px; }
.user-meta span { font-size: 10.5px; color: var(--ink-3); }

.app-content { padding: 18px 20px 28px; overflow-y: auto; height: calc(100vh - 60px); }

@media (max-width: 1280px) {
  .global-search { width: 190px; }
  .user-meta { display: none; }
}
</style>
