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
      <!-- 品牌区：折叠时只保留 Logo，点击统一返回门户，避免用户迷失在深层页面 -->
      <div class="brand" :class="{ mini: collapsed }" title="返回门户" @click="router.push('/portal')">
        <div class="logo">万</div>
        <div v-if="!collapsed" class="brand-text">
          <b>万象智合</b>
          <span>OmniSynth</span>
        </div>
      </div>

      <!-- 导航区：visibleMenus 已按当前角色权限裁剪，一级菜单可展开二级子菜单 -->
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
          <!-- 二级菜单：仅在侧栏展开且分组处于打开状态时显示，当前路由高亮 -->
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

      <!-- 侧栏页脚：一期范围与智能体/工作流数量提示，属静态运营口径 -->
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
          <!-- 面包屑：根节点固定为门户，后续由当前模块与路由标题组成 -->
          <a-breadcrumb>
            <a-breadcrumb-item>
              <span class="crumb-root" @click="router.push('/home')">万象智合</span>
            </a-breadcrumb-item>
            <a-breadcrumb-item v-for="c in crumbs" :key="c">{{ c }}</a-breadcrumb-item>
          </a-breadcrumb>
        </div>

        <div class="header-actions">
          <!-- 全局搜索：回车后带关键词跳转智能体广场，由广场页完成实际检索 -->
          <a-input
            v-model="keyword"
            class="global-search"
            placeholder="全局搜索：智能体 / 工作流 / 知识库"
            allow-clear
            @press-enter="doSearch"
          >
            <template #prefix><icon-search /></template>
          </a-input>

          <!-- 通知入口：一期红点为静态提示，通知中心尚未接入 -->
          <a-badge :count="3" dot>
            <a-button type="text" class="icon-btn"><icon-notification :size="17" /></a-button>
          </a-badge>

          <!-- 用户菜单：展示身份与部门，提供返回门户、我的工作、重置演示数据与退出登录 -->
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

      <!-- 内容区：仅负责路由出口，页面级数据加载与业务逻辑下沉到各业务视图 -->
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
 * 一期主框架（AppLayout）
 * 页面职责：提供全局导航骨架——左侧模块菜单、顶部面包屑/搜索/通知/用户入口、中间路由出口。
 * 数据来源：菜单与角色裁剪来自 @/router/menus 的 MENUS/filterMenus，用户信息来自 Pinia 用户仓库，
 *           重置演示数据调用 api.reset() 重写本地 Mock 库。
 * 关键交互：菜单折叠、一级/二级导航切换、全局搜索跳转智能体广场、用户菜单退出或重置数据。
 * 一期边界：通知红点与页脚数据为静态展示；全局搜索仅按关键词跳转 /square，不聚合其他资源。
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

// 侧栏折叠状态：只影响展示，不持久化，刷新后恢复展开
const collapsed = ref(false)
// 全局搜索关键词：仅回车时消费，不触发实时请求
const keyword = ref('')
// 当前展开的一级分组；默认展开创建中心，这是业务使用频率最高的模块
const openGroups = ref<string[]>(['create'])

// 按当前用户权限裁剪菜单：无权限模块不渲染，避免点击后才发现被拒绝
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
/** 按菜单配置的图标名取组件，未知图标回退到应用图标，避免渲染空白 */
function iconOf(name: string) {
  return (ICON_MAP[name] || IconApps) as never
}

/** 分组是否展开：用户手动展开过，或当前路由已落在该分组下，保证刷新后仍能定位 */
function isGroupOpen(menu: MenuItem) {
  return openGroups.value.includes(menu.key) || route.path.startsWith(menu.path)
}

/** 一级菜单高亮：广场/工作/创建中心使用前缀匹配，确保子页面仍高亮所属模块 */
function isActive(menu: MenuItem) {
  if (menu.path === '/home') return route.path === '/home'
  if (menu.key === 'square') return route.path.startsWith('/square')
  if (menu.key === 'work') return route.path.startsWith('/work')
  if (menu.key === 'create') return route.path.startsWith('/create')
  return route.path.startsWith(menu.path)
}

/** 点击一级菜单：有子菜单时先切换展开状态并进入分组首页，否则直接路由跳转 */
function onMenuClick(menu: MenuItem) {
  if (menu.children?.length) {
    // 已在展开列表则收起，否则展开；不直接改 collapsed 状态，避免影响用户手动折叠的意图
    const idx = openGroups.value.indexOf(menu.key)
    if (idx >= 0) openGroups.value.splice(idx, 1)
    else openGroups.value.push(menu.key)
    // 仅当当前路由不在该分组下时才跳转分组首页，避免重复点击造成页面刷新
    if (!route.path.startsWith(menu.path)) router.push(menu.path)
    return
  }
  router.push(menu.path)
}

/** 面包屑：首页 / 当前模块 / 当前页面 */
const crumbs = computed(() => {
  const list: string[] = []
  // 先找当前路由所属的一级模块，再补充路由 meta.title；两者相同时不重复展示
  const parent = visibleMenus.value.find(m => route.path.startsWith(m.path) && m.path !== '/home')
  if (parent && parent.key !== 'home') list.push(parent.title)
  const title = String(route.meta.title || '')
  if (title && title !== parent?.title) list.push(title)
  // 智能体详情路由复用广场页组件，面包屑需要改写为更准确的业务名称
  if (route.name === 'agent-detail') list[list.length - 1] = '智能体详情'
  return list.filter(Boolean)
})

/** 全局搜索：空关键词不跳转，非空则携带 kw 进入智能体广场 */
function doSearch() {
  const kw = keyword.value.trim()
  if (!kw) return
  router.push({ path: '/square', query: { kw } })
}

/** 退出登录：清空用户会话并回到登录页 */
function onLogout() {
  user.logout()
  router.push('/login')
}

/** 重置演示数据：二次确认后重写本地 Mock 库并刷新页面，使所有页面回到种子状态 */
function resetDemo() {
  Modal.confirm({
    title: '重置演示数据',
    content: '将清空本机所有操作记录并恢复种子数据，是否继续？',
    okText: '重置',
    onOk: () => {
      // 重置会覆盖 localStorage 中的业务数据，延迟刷新让成功提示可见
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
