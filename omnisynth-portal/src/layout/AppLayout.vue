<template>
  <a-layout class="app-shell">
    <!-- 侧边导航：按角色可见模块动态裁剪 -->
    <a-layout-sider
      :width="224"
      :collapsed-width="64"
      :collapsed="collapsed"
      class="app-sider"
      :hide-trigger="true"
    >
      <!-- 品牌区：折叠时只保留 Logo，点击统一返回门户，避免用户迷失在深层页面 -->
      <div class="brand" :class="{ mini: collapsed }" title="返回门户" @click="router.push('/portal')">
        <!-- 有自定义 LOGO 显示图片，否则回退平台名称首字 -->
        <img v-if="settings.data.logo" class="logo logo-img" :src="settings.data.logo" alt="平台 LOGO" />
        <div v-else class="logo">{{ settings.logoChar }}</div>
        <div v-if="!collapsed" class="brand-text">
          <b>{{ settings.data.platformName }}</b>
          <span>{{ settings.data.platformSubtitle }}</span>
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
              <component :is="iconOf(child.icon)" class="sub-ic" />
              <span>{{ child.title }}</span>
            </div>
          </div>
        </template>
      </div>
    </a-layout-sider>

    <a-layout>
      <!-- 顶栏：折叠、面包屑、全局搜索、通知与用户 -->
      <a-layout-header class="app-header">
        <div class="row gap12" style="flex: 1; min-width: 0">
          <a-button type="text" class="icon-btn" aria-label="折叠菜单" @click="collapsed = !collapsed">
            <component :is="collapsed ? IconMenuUnfold : IconMenuFold" :size="18" />
          </a-button>
          <!-- 面包屑：根节点固定为门户，后续由当前模块与路由标题组成 -->
          <a-breadcrumb>
            <a-breadcrumb-item>
              <span class="crumb-root" @click="router.push('/home')">{{ settings.data.platformName }}</span>
            </a-breadcrumb-item>
            <a-breadcrumb-item v-for="c in crumbs" :key="c">{{ c }}</a-breadcrumb-item>
          </a-breadcrumb>
        </div>

        <div class="header-actions">
          <!-- 全局搜索：输入关键词防抖调用后端全局搜索接口，下拉展示命中（类型/标题/副标题），
               点击命中直达对应详情页；回车保留原行为跳转智能体广场 -->
          <div class="global-search" @click.stop>
            <a-input
              v-model="keyword"
              :placeholder="t('search')"
              allow-clear
              @input="onSearchInput"
              @focus="onSearchFocus"
              @press-enter="doSearch"
            >
              <template #prefix><icon-search /></template>
            </a-input>
            <!-- 命中下拉：样式与顶栏一致（浅色面板），点击项跳转对应详情页 -->
            <div v-if="searchPopVisible" class="search-pop">
              <div v-if="searching" class="search-pop-item small muted">搜索中…</div>
              <template v-else-if="searchHits.length">
                <div
                  v-for="hit in searchHits"
                  :key="`${hit.type}-${hit.id}`"
                  class="search-pop-item"
                  @click="goSearchHit(hit)"
                >
                  <span class="search-pop-type">{{ hit.type }}</span>
                  <div class="search-pop-main">
                    <b>{{ hit.title }}</b>
                    <span v-if="hit.subtitle" class="small muted">{{ hit.subtitle }}</span>
                  </div>
                </div>
              </template>
              <div v-else class="search-pop-item small muted">未找到相关结果</div>
            </div>
          </div>

          <!-- 搜索与功能按钮之间的分隔线，让两块功能视觉分组 -->
          <span class="header-divider" aria-hidden="true"></span>

          <!-- 主题切换：浅色 / 深色 / 跟随系统，写入 Arco 的 arco-theme 属性 -->
          <a-dropdown trigger="click" position="br">
            <a-tooltip :content="t('theme')">
              <a-button type="text" class="icon-btn" aria-label="切换主题">
                <component :is="isDark ? IconSun : IconMoon" :size="17" />
              </a-button>
            </a-tooltip>
            <template #content>
              <a-doption @click="setThemeMode('light')">{{ t('themeLight') }}</a-doption>
              <a-doption @click="setThemeMode('dark')">{{ t('themeDark') }}</a-doption>
              <a-doption @click="setThemeMode('auto')">{{ t('themeAuto') }}</a-doption>
            </template>
          </a-dropdown>

          <!-- 通知入口：汇总待人工确认、待审批与平台公告，支持未读数与标记已读 -->
          <a-popover
            v-model:popup-visible="noticeVisible"
            trigger="click"
            position="br"
            :content-style="{ padding: 0 }"
          >
            <a-badge :count="unreadCount" :offset="[-4, 4]" :max-count="99">
              <a-button type="text" class="icon-btn" aria-label="消息通知">
                <icon-notification :size="17" />
              </a-button>
            </a-badge>
            <template #content>
              <div class="notice-panel">
                <div class="notice-head">
                  <b>{{ t('notifications') }}</b>
                  <span class="small muted">{{ unreadCount }} {{ t('unread') }}</span>
                  <a-button v-if="unreadCount" type="text" size="mini" @click="markAllRead">{{ t('markAllRead') }}</a-button>
                </div>
                <div class="notice-list">
                  <div v-if="noticeLoading" class="notice-empty">{{ t('noticeLoading') }}</div>
                  <div v-else-if="!notifications.length" class="notice-empty">{{ t('noticeEmpty') }}</div>
                  <div
                    v-for="n in notifications"
                    :key="n.id"
                    class="notice-item"
                    :class="{ unread: !n.read }"
                    @click="openNotice(n)"
                  >
                    <div class="notice-line">
                      <span class="chip" :class="noticeClass(n.category)">{{ n.category }}</span>
                      <span class="notice-time">{{ n.time }}</span>
                    </div>
                    <b class="notice-title">{{ n.title }}</b>
                    <p class="notice-content">{{ n.content }}</p>
                  </div>
                </div>
                <div class="notice-foot" @click="goWork">{{ t('viewTodo') }}</div>
              </div>
            </template>
          </a-popover>

          <!-- 刷新：重新加载当前路由，toolbar 线性图标风格与主题/通知按钮一致 -->
          <a-tooltip :content="t('refresh')">
            <a-button type="text" class="icon-btn" aria-label="刷新页面" @click="refreshPage">
              <icon-refresh :size="17" />
            </a-button>
          </a-tooltip>

          <!-- 全屏：进入/退出浏览器全屏，图标随状态切换 -->
          <a-tooltip :content="isFullscreen ? t('exitFullscreen') : t('fullscreen')">
            <a-button type="text" class="icon-btn" aria-label="全屏" @click="toggleFullscreen">
              <component :is="isFullscreen ? IconFullscreenExit : IconFullscreen" :size="17" />
            </a-button>
          </a-tooltip>

          <!-- 返回门户：一键回到门户首页 -->
          <a-tooltip :content="t('portal')">
            <a-button type="text" class="icon-btn" aria-label="返回门户" @click="router.push('/portal')">
              <icon-export :size="17" />
            </a-button>
          </a-tooltip>

          <!-- 用户菜单：顶栏只显示头像与登录状态（绿色在线点），姓名/账号/角色等归入下拉 -->
          <a-dropdown trigger="click" position="br">
            <div class="user-box">
              <span class="user-status-dot" :title="t('online')"></span>
              <a-avatar v-if="user.avatar" :size="30" class="user-avatar" :image-url="user.avatar" />
              <a-avatar v-else :size="30" class="user-avatar">{{ (user.name || '用').slice(0, 1) }}</a-avatar>
              <icon-down :size="12" class="muted" />
            </div>
            <template #content>
              <div class="user-dropdown-head">
                <a-avatar v-if="user.avatar" :size="44" :image-url="user.avatar" />
                <a-avatar v-else :size="44">{{ (user.name || '用').slice(0, 1) }}</a-avatar>
                <div class="user-dropdown-meta">
                  <b>{{ user.name || '未登录' }}</b>
                  <span class="small muted">{{ user.roleName }}</span>
                </div>
              </div>
              <a-doption @click="openProfile">{{ t('userInfo') }}</a-doption>
              <a-doption @click="router.push('/work')">{{ t('myWork') }}</a-doption>
              <a-doption divided @click="setLocale(locale === 'zh-CN' ? 'en-US' : 'zh-CN')">
                {{ t('language') }}：{{ locale === 'zh-CN' ? '中文' : 'English' }}
              </a-doption>
              <!-- 切换账号：清空当前会话并回到登录页，登录后经 redirect 仍回到控制台 -->
              <a-doption @click="switchAccount">{{ t('switchAccount') }}</a-doption>
              <a-doption divided @click="onLogout">{{ t('logout') }}</a-doption>
            </template>
          </a-dropdown>
        </div>
      </a-layout-header>

      <!-- 内容区：仅负责路由出口，页面级数据加载与业务逻辑下沉到各业务视图 -->
      <a-layout-content class="app-content">
        <router-view v-slot="{ Component }">
          <component :is="Component" :key="routeKey" />
        </router-view>
      </a-layout-content>
    </a-layout>
    <!-- 用户信息弹窗：头像上传 + 姓名/手机号自助维护，账号与角色只读 -->
    <a-modal
      v-model:visible="profileVisible"
      :title="t('userInfo')"
      :width="440"
      unmount-on-close
      :footer="false"
    >
      <div class="profile-body">
        <!-- 点击头像触发隐藏文件选择器，选择后前端压缩再提交 -->
        <div class="profile-avatar" @click="avatarInput?.click()">
          <a-avatar v-if="user.avatar" :size="64" class="user-avatar" :image-url="user.avatar" />
          <a-avatar v-else :size="64" class="user-avatar">{{ (user.name || '用').slice(0, 1) }}</a-avatar>
          <span>{{ t('changeAvatar') }}</span>
        </div>
        <a-form :model="profileForm" layout="vertical">
          <a-form-item label="姓名" required>
            <a-input v-model="profileForm.name" :max-length="40" placeholder="请输入姓名" allow-clear />
          </a-form-item>
          <a-form-item label="手机号">
            <a-input v-model="profileForm.phone" :max-length="11" placeholder="请输入 11 位手机号（选填）" allow-clear />
          </a-form-item>
          <a-form-item label="登录账号">
            <a-input :model-value="user.account" disabled />
          </a-form-item>
          <a-form-item label="角色 / 部门">
            <a-input :model-value="`${user.roleName}${user.department ? ' · ' + user.department : ''}`" disabled />
          </a-form-item>
        </a-form>
        <div class="profile-foot">
          <a-button @click="profileVisible = false">取消</a-button>
          <a-button type="primary" :loading="profileSaving" @click="saveProfile">保存</a-button>
        </div>
      </div>
    </a-modal>
    <!-- 隐藏的文件选择器：供用户信息弹窗「更换头像」使用 -->
    <input
      ref="avatarInput"
      type="file"
      accept="image/*"
      style="display: none"
      @change="onAvatarChange"
    />
  </a-layout>
</template>

<script setup lang="ts">
/**
 * 一期主框架（AppLayout）
 * 页面职责：提供全局导航骨架——左侧模块菜单、顶部面包屑/搜索/通知/用户入口、中间路由出口。
 * 数据来源：菜单与角色裁剪来自 @/router/menus 的 MENUS/filterMenus，用户与角色来自 Pinia 用户仓库，
 *           通知与公告来自后端 /api/v1。
 * 关键交互：菜单折叠、一级/二级导航切换、全局搜索（下拉命中直达详情页）/回车跳转智能体广场、用户菜单退出登录。
 * 一期边界：通知红点与页脚数据为静态展示；全局搜索命中类型到路由的映射覆盖智能体/工作流/知识库/MCP/用户/公告。
 */
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconApps, IconBarChart, IconBook, IconBookmark, IconBranch, IconCloud, IconCode, IconCommand,
  IconDown, IconExport, IconFile, IconFullscreen, IconFullscreenExit, IconHome, IconImport,
  IconDesktop,
  IconLink, IconMenu, IconMenuFold, IconMenuUnfold, IconMoon, IconNotification, IconRefresh,
  IconRobot, IconSafe, IconSearch, IconSettings, IconSun, IconTool, IconUserGroup
} from '@arco-design/web-vue/es/icon'
import { MENUS, filterMenus, applyMenuConfig, type MenuItem } from '@/router/menus'
import { useUserStore } from '@/stores/user'
import { useSettingsStore } from '@/stores/settings'
import type { Announcement, ApprovalTask, HitlTask } from '@/types'
import { api, type ApiSearchHit, type NotificationView } from '@/api'
import { locale, setLocale, t } from '@/i18n'
import { isDark, setThemeMode } from '@/composables/useTheme'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const settings = useSettingsStore()

// 侧栏折叠状态：持久化到本地，刷新后保持用户上次的选择
const SIDER_COLLAPSED_KEY = 'omnisynth:sider-collapsed'
const collapsed = ref(localStorage.getItem(SIDER_COLLAPSED_KEY) === '1')
watch(collapsed, v => {
  try { localStorage.setItem(SIDER_COLLAPSED_KEY, v ? '1' : '0') } catch { /* 隐私模式静默失败 */ }
})
// 全局搜索关键词：输入时防抖调用后端全局搜索接口，回车仍跳转智能体广场
const keyword = ref('')
// 当前展开的一级分组：初始全部收起，只有当前路由所属分组由下方 watch 自动展开，
// 避免进入首页/控制台时凭空展开「创建中心」等与当前页面无关的分组
const openGroups = ref<string[]>([])

// 路由变化时自动展开所属分组，保证直接访问子页面时父菜单可见；
// 注意不与 isGroupOpen 的路由前缀判断叠加，否则用户手动收起后会被立即重新展开
watch(() => route.path, (path) => {
  const hit = MENUS.find(m => m.children?.length && (
    path === m.path || path.startsWith(`${m.path}/`) ||
    // 任务调度中心等无独立落地页的分组，子项路径不在分组前缀下，按子菜单路径归属匹配
    m.children.some(c => path.startsWith(c.path))
  ))
  if (hit && !openGroups.value.includes(hit.key)) openGroups.value.push(hit.key)
}, { immediate: true })

/* ============ 站内消息通知 ============ */
/** 通知条目：由待确认、待审批与公告实时汇总，避免维护独立通知表导致状态不一致 */
interface NoticeItem {
  id: string
  category: '待确认' | '待审批' | '公告' | '系统'
  title: string
  content: string
  time: string
  link: string
  read: boolean
}

const NOTICE_READ_KEY = 'omnisynth:notifications-read'
const noticeVisible = ref(false)
const noticeLoading = ref(false)
const noticeSource = reactive<{ hitl: HitlTask[]; approvals: ApprovalTask[]; announcements: Announcement[] }>({
  hitl: [],
  approvals: [],
  announcements: []
})
// 服务端站内通知：审批提交/通过/驳回、租户到期等事件由后端写入
const serverNotices = ref<NotificationView[]>([])
const readIds = ref<Set<string>>(loadReadIds())

/** 读取本地已读记录，存储异常时降级为空集合 */
function loadReadIds(): Set<string> {
  try {
    const raw = localStorage.getItem(NOTICE_READ_KEY)
    return new Set<string>(raw ? (JSON.parse(raw) as string[]) : [])
  } catch {
    return new Set<string>()
  }
}

function persistReadIds() {
  try {
    localStorage.setItem(NOTICE_READ_KEY, JSON.stringify([...readIds.value]))
  } catch {
    // 隐私模式或容量超限时静默失败，不影响页面使用
  }
}

/** 汇总通知：待处理事项优先，公告最多展示 3 条，按时间倒序 */
const notifications = computed<NoticeItem[]>(() => {
  const list: NoticeItem[] = []
  // 服务端通知优先展示，未读状态以服务端为准
  serverNotices.value.forEach(n => list.push({
    id: `server:${n.id}`,
    category: '系统',
    title: n.title,
    content: n.content,
    time: n.createdAt,
    link: n.linkType === 'APPROVAL' ? '/work' : '/operate',
    read: n.read || readIds.value.has(`server:${n.id}`)
  }))
  noticeSource.hitl
    .filter(h => h.status === '待确认')
    .forEach(h => list.push({
      id: `hitl:${h.id}`,
      category: '待确认',
      title: `待人工确认：${h.title}`,
      content: `${h.workflowName} · 申请人 ${h.applicant} · 截止 ${h.deadline}`,
      time: h.createdAt,
      link: '/work',
      read: readIds.value.has(`hitl:${h.id}`)
    }))
  noticeSource.approvals
    .filter(a => a.status === '待审批')
    .forEach(a => list.push({
      id: `approval:${a.id}`,
      category: '待审批',
      title: `待审批：${a.targetName}`,
      content: `${a.targetType === 'AGENT' ? '智能体' : '工作流'} · ${a.targetVersion || '—'} · 申请人 ${a.applicant}`,
      time: a.createdAt,
      link: '/work',
      read: readIds.value.has(`approval:${a.id}`)
    }))
  noticeSource.announcements.slice(0, 3).forEach(a => list.push({
    id: `announce:${a.id}`,
    category: '公告',
    title: a.title,
    content: a.content,
    time: a.publishedAt,
    link: '/operate',
    read: readIds.value.has(`announce:${a.id}`)
  }))
  return list.sort((a, b) => (a.time < b.time ? 1 : -1))
})

const unreadCount = computed(() => notifications.value.filter(n => !n.read).length)

/** 拉取通知数据；失败时保留上一次结果，不阻断导航 */
async function loadNotifications() {
  noticeLoading.value = true
  try {
    const [hitl, approvals, announcements, server] = await Promise.all([
      api.listHitl(),
      api.listApprovals(),
      api.listAnnouncements(),
      api.listNotifications().catch(() => [] as NotificationView[])
    ])
    noticeSource.hitl = hitl
    noticeSource.approvals = approvals
    noticeSource.announcements = announcements
    serverNotices.value = server
  } catch {
    // 静默降级：保留旧数据
  } finally {
    noticeLoading.value = false
  }
}

function markRead(id: string) {
  // 服务端通知同步已读，保证多端一致
  if (id.startsWith('server:')) {
    const serverId = id.slice(7)
    const target = serverNotices.value.find(n => n.id === serverId)
    if (target && !target.read) {
      target.read = true
      api.markNotificationRead(serverId).catch(() => undefined)
    }
    return
  }
  if (readIds.value.has(id)) return
  readIds.value = new Set([...readIds.value, id])
  persistReadIds()
}

function markAllRead() {
  const next = new Set(readIds.value)
  notifications.value.forEach(n => next.add(n.id))
  readIds.value = next
  persistReadIds()
  if (serverNotices.value.some(n => !n.read)) {
    serverNotices.value.forEach(n => { n.read = true })
    api.markAllNotificationsRead().catch(() => undefined)
  }
}

function noticeClass(category: NoticeItem['category']) {
  return category === '待确认' ? 'danger'
    : category === '待审批' ? 'warning'
      : category === '系统' ? 'cyan' : 'primary'
}

/** 点击通知：标记已读并跳转到对应处理页面 */
function openNotice(n: NoticeItem) {
  markRead(n.id)
  noticeVisible.value = false
  router.push(n.link)
}

function goWork() {
  noticeVisible.value = false
  router.push('/work')
}

/* ============ 顶栏工具：刷新与全屏 ============ */
// 刷新：递增 key 强制重建当前路由组件，触发其 onMounted 重新拉取数据（SPA 内完成，不整页重载）
const routeKey = ref(0)
function refreshPage() {
  routeKey.value += 1
}

// 全屏：基于浏览器 Fullscreen API，图标随全屏状态切换；监听 fullscreenchange 兼容 Esc 退出
const isFullscreen = ref(false)
function syncFullscreen() {
  isFullscreen.value = Boolean(document.fullscreenElement)
}
async function toggleFullscreen() {
  try {
    if (document.fullscreenElement) {
      await document.exitFullscreen()
    } else {
      await document.documentElement.requestFullscreen()
    }
  } catch {
    Message.warning('浏览器拒绝了全屏请求')
  }
}
onMounted(() => document.addEventListener('fullscreenchange', syncFullscreen))
onUnmounted(() => document.removeEventListener('fullscreenchange', syncFullscreen))

// 页面切换或打开通知面板时刷新，保证处理完待办后未读数及时更新
watch(() => route.path, loadNotifications)
watch(noticeVisible, visible => {
  if (visible) loadNotifications()
})
onMounted(() => {
  settings.load()
  loadNotifications()
  loadMenus()
  window.addEventListener('omnisynth:menus-changed', loadMenus)
})
onUnmounted(() => window.removeEventListener('omnisynth:menus-changed', loadMenus))

// 租户菜单配置：从后端读取覆盖项（排序/隐藏/删除/新增），与静态目录合并后再按权限裁剪
const menuConfigs = ref<Awaited<ReturnType<typeof api.listMenus>>>([])
async function loadMenus() {
  try {
    menuConfigs.value = await api.listMenus()
  } catch {
    // 菜单配置接口不可用时退回静态目录，保证导航始终可见
    menuConfigs.value = []
  }
}

// 按当前用户权限裁剪菜单：无权限模块不渲染，避免点击后才发现被拒绝
const visibleMenus = computed(() => filterMenus(applyMenuConfig(MENUS, menuConfigs.value), user.canAccess))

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
  'icon-import': IconImport,
  'icon-robot': IconRobot,
  'icon-menu': IconMenu,
  'icon-settings': IconSettings,
  'icon-bookmark': IconBookmark,
  'icon-user-group': IconUserGroup,
  'icon-desktop': IconDesktop
}
/** 按菜单配置的图标名取组件，未知图标回退到应用图标，避免渲染空白 */
function iconOf(name: string) {
  return (ICON_MAP[name] || IconApps) as never
}

/** 分组是否展开：仅由 openGroups 决定，路由自动展开在 watch 中完成，保证可手动收起 */
function isGroupOpen(menu: MenuItem) {
  return openGroups.value.includes(menu.key)
}

/**
 * 一级菜单高亮：部分菜单的路径与子页面不在同一前缀下（文件中心在 /workspace、
 * 任务调度中心的子项在 /tasks 与 /dispatch），需按子项路径一并判断，否则切到子页面后高亮丢失。
 */
function isActive(menu: MenuItem) {
  if (menu.path === '/home') return route.path === '/home'
  if (menu.key === 'square') return route.path.startsWith('/square')
  if (menu.key === 'work') return route.path.startsWith('/work') || route.path.startsWith('/workspace')
  if (menu.key === 'create') return route.path.startsWith('/create')
  if (menu.key === 'task-center') return route.path.startsWith('/tasks') || route.path.startsWith('/dispatch')
  return route.path.startsWith(menu.path)
}

/** 分组首页本身就是业务页面（而非纯容器）的菜单项：点击一级菜单应直接进入该页面 */
const LANDING_GROUPS = new Set(['work', 'create', 'developer', 'system', 'task-center'])

/**
 * 子菜单一级路径映射：分组没有独立落地页（如任务调度中心的 /task-center）时，
 * 面包屑无法用 startsWith 匹配一级路径，需按子项路径反查其所属分组。
 */
function groupOfChildPath(path: string): MenuItem | undefined {
  return visibleMenus.value.find(m => (m.children || []).some(c => path.startsWith(c.path)))
}

/** 点击一级菜单：有子菜单时先切换展开状态并进入分组首页，否则直接路由跳转 */
function onMenuClick(menu: MenuItem) {
  if (menu.children?.length) {
    // 已在展开列表则收起，否则展开；不直接改 collapsed 状态，避免影响用户手动折叠的意图
    const idx = openGroups.value.indexOf(menu.key)
    if (idx >= 0) openGroups.value.splice(idx, 1)
    else openGroups.value.push(menu.key)
    // 落地型分组的首页是真实页面，点击一级菜单直接进入该页面；
    // 无独立落地页的分组（任务调度中心）跳转到第一个子菜单；
    // 其余分组首页只是容器，仅在当前不在该分组下时才跳转，避免打断用户
    if (LANDING_GROUPS.has(menu.key)) {
      if (route.path !== menu.path) router.push(menu.path)
    } else if (!isUnderGroup(menu) && menu.children?.[0]) {
      router.push(menu.children[0].path)
    }
    return
  }
  router.push(menu.path)
}

/** 当前路由是否已在某个分组下（含无独立落地页分组的子菜单路径） */
function isUnderGroup(menu: MenuItem) {
  return route.path.startsWith(menu.path) || (menu.children || []).some(c => route.path.startsWith(c.path))
}

/** 面包屑：首页 / 当前模块 / 当前页面 */
const crumbs = computed(() => {
  const list: string[] = []
  // 先找当前路由所属的一级模块，再补充路由 meta.title；两者相同时不重复展示
  // 一级分组无独立落地页时（任务调度中心），按子菜单路径归属反查分组，保证面包屑带上一级名称
  const parent = visibleMenus.value.find(m => route.path.startsWith(m.path) && m.path !== '/home')
    || groupOfChildPath(route.path)
  if (parent && parent.key !== 'home') list.push(parent.title)
  const title = String(route.meta.title || '')
  if (title && title !== parent?.title) list.push(title)
  // 智能体详情路由复用广场页组件，面包屑需要改写为更准确的业务名称
  if (route.name === 'agent-detail') list[list.length - 1] = '智能体详情'
  return list.filter(Boolean)
})

/** 全局搜索（回车）：空关键词不跳转，非空则携带 kw 进入智能体广场 */
function doSearch() {
  const kw = keyword.value.trim()
  if (!kw) return
  searchPopVisible.value = false
  router.push({ path: '/square', query: { kw } })
}

/* ===== 全局搜索命中下拉（接线后端 /api/v1/search） ===== */
const searchHits = ref<ApiSearchHit[]>([])
const searching = ref(false)
const searchPopVisible = ref(false)
// 输入防抖定时器：避免每个按键都打后端搜索接口
let searchTimer: ReturnType<typeof setTimeout> | undefined

/** 输入关键词防抖 300ms 调用全局搜索，下拉展示命中结果 */
function onSearchInput() {
  clearTimeout(searchTimer)
  const kw = keyword.value.trim()
  if (!kw) {
    searchHits.value = []
    searchPopVisible.value = false
    return
  }
  searchTimer = setTimeout(async () => {
    searching.value = true
    searchPopVisible.value = true
    try {
      // 接口返回 { keyword, total, hits }，下拉只消费命中列表
      searchHits.value = (await api.search(kw)).hits
    } catch {
      searchHits.value = []
    } finally {
      searching.value = false
    }
  }, 300)
}

/** 重新聚焦时若已有命中结果则再次展开下拉，便于继续选择 */
function onSearchFocus() {
  if (searchHits.value.length || searching.value) searchPopVisible.value = true
}

/** 命中类型 → 现有路由：智能体/工作流进详情页，知识库/MCP/用户/公告进对应管理页 */
function searchHitRoute(hit: ApiSearchHit) {
  switch (hit.type) {
    case '智能体':
      return { name: 'agent-detail', params: { id: hit.id } }
    case '工作流':
      return { name: 'workflow-detail', params: { id: hit.id } }
    case '知识库':
    case '知识片段':
      return { path: '/knowledge' }
    case 'MCP 服务':
      // 带上命中的服务 ID，落地直接打开该服务详情，而不是让用户回列表再找
      return { path: '/developer/mcp', query: { serviceId: hit.id } }
    case '用户':
      return { path: '/system/users' }
    case '公告':
      return { path: '/operate' }
    default:
      return { path: '/square', query: { kw: keyword.value.trim() } }
  }
}

/** 点击命中项：收起下拉并跳转对应详情页 */
function goSearchHit(hit: ApiSearchHit) {
  searchPopVisible.value = false
  router.push(searchHitRoute(hit))
}

// 点击搜索区域外部时收起命中下拉（搜索容器已 @click.stop 阻止冒泡）
function onDocClick() {
  searchPopVisible.value = false
}
onMounted(() => document.addEventListener('click', onDocClick))
onUnmounted(() => document.removeEventListener('click', onDocClick))

/** 退出登录：清空用户会话并回到登录页 */
function onLogout() {
  user.logout()
  router.push('/login')
}

/** 切换账号：清空会话后回到登录页，登录成功仍回到当前控制台 */
function switchAccount() {
  user.logout()
  router.push({ path: '/login', query: { redirect: '/home' } })
}

/* ============ 用户信息弹窗与头像 ============ */
// 隐藏文件选择器引用，由弹窗中的头像区域触发
const avatarInput = ref<HTMLInputElement>()

const profileVisible = ref(false)
const profileSaving = ref(false)
const profileForm = reactive({ name: '', phone: '' })

/** 打开弹窗时用当前值初始化表单，取消后不残留未保存内容 */
function openProfile() {
  profileForm.name = user.name
  profileForm.phone = user.phone || ''
  profileVisible.value = true
}

/** 保存资料：前端先做与后端一致的校验，减少一次无效往返 */
async function saveProfile() {
  const nameTrim = profileForm.name.trim()
  if (nameTrim.length < 2 || nameTrim.length > 40) {
    Message.warning('姓名需为 2-40 个字符')
    return
  }
  const phoneTrim = profileForm.phone.trim()
  if (phoneTrim && !/^1[3-9]\d{9}$/.test(phoneTrim)) {
    Message.warning('手机号格式不正确')
    return
  }
  profileSaving.value = true
  try {
    await user.updateProfile({ name: nameTrim, phone: phoneTrim })
    Message.success(t('profileSaved'))
    profileVisible.value = false
  } catch (err: unknown) {
    Message.error(err instanceof Error ? err.message : '保存失败')
  } finally {
    profileSaving.value = false
  }
}

/** 选择头像后压缩为 96px JPEG data URI（约几十 KB），再提交后端 */
function onAvatarChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!file.type.startsWith('image/')) {
    Message.warning('请选择图片文件')
    return
  }
  if (file.size > 8 * 1024 * 1024) {
    Message.warning('图片过大，请选择 8MB 以内的图片')
    return
  }
  const reader = new FileReader()
  reader.onload = () => {
    const img = new Image()
    img.onload = () => {
      // 等比缩放到最长边 96px，JPEG 质量降体积，便于直接存库
      const scale = Math.min(1, 96 / Math.max(img.width, img.height))
      const w = Math.max(1, Math.round(img.width * scale))
      const h = Math.max(1, Math.round(img.height * scale))
      const canvas = document.createElement('canvas')
      canvas.width = w
      canvas.height = h
      const ctx = canvas.getContext('2d')
      if (!ctx) { Message.error('图片处理失败'); return }
      ctx.drawImage(img, 0, 0, w, h)
      const dataUri = canvas.toDataURL('image/jpeg', 0.85)
      user.setAvatar(dataUri)
        .then(() => Message.success('头像已更新'))
        .catch((err: unknown) => Message.error(err instanceof Error ? err.message : '头像保存失败'))
    }
    img.onerror = () => Message.error('图片解析失败')
    img.src = String(reader.result)
  }
  reader.readAsDataURL(file)
}

</script>

<style scoped>
.app-shell { height: 100vh; }

/* 侧栏：跟随主题取色（浅色=白，深色=Arco 深色 Token），与顶栏保持一体观感 */
.app-sider {
  background: var(--panel-bg);
  border-right: 1px solid var(--line-2);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
/* 品牌区高度与顶栏对齐，视觉上连成一条水平线 */
.brand {
  height: 50px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  border-bottom: 1px solid var(--line-2);
  flex: 0 0 50px;
  cursor: pointer;
  transition: background 0.18s ease;
}
.brand:hover { background: var(--fill-1); }
.brand.mini { justify-content: center; padding: 0; }
.logo {
  width: 28px; height: 28px; border-radius: 8px;
  background: linear-gradient(135deg, #165dff, #4d8dff);
  color: #fff; font-weight: 700; font-size: 14px;
  display: flex; align-items: center; justify-content: center;
  flex: 0 0 28px;
}
/* 自定义 LOGO 图片：占满品牌位并保持比例 */
.logo-img {
  object-fit: contain;
}
.brand-text { display: flex; flex-direction: column; line-height: 1.25; }
.brand-text b { color: var(--ink-1); font-size: 14px; letter-spacing: 0.5px; }
.brand-text span { color: var(--ink-3); font-size: 10px; letter-spacing: 1px; }

.nav-scroll { flex: 1; overflow-y: auto; padding: 10px 10px 18px; }
.nav-scroll::-webkit-scrollbar { width: 4px; }
.nav-scroll::-webkit-scrollbar-thumb { background: var(--color-fill-4, #d9dce2); border-radius: 2px; }
.nav-item {
  display: flex; align-items: center; gap: 10px;
  height: 40px; padding: 0 12px; margin-bottom: 4px;
  border-radius: 8px; color: var(--ink-2); cursor: pointer;
  font-size: 14px; outline: none;
  border-left: 2px solid transparent;
  transition: background 0.18s ease, color 0.18s ease, border-color 0.18s ease, transform 0.12s ease;
}
.nav-item:hover { background: var(--fill-1); color: var(--ink-1); }
/* 按压反馈：轻微下压再回弹，与参考站手感一致 */
.nav-item:active { transform: scale(0.985); }
.nav-item:focus-visible { box-shadow: 0 0 0 2px var(--brand-bg-hover); }
.nav-item.active {
  color: var(--brand);
  background: var(--brand-bg);
  border-left-color: var(--brand);
  font-weight: 500;
}
/* 菜单图标：hover 父项时放大并提亮，用 transform 不影响布局，过渡与参考站节奏一致 */
.nav-ic {
  width: 16px; height: 16px; flex: 0 0 16px; opacity: 0.9;
  transition: transform 0.18s ease, opacity 0.18s ease, color 0.18s ease;
}
.nav-item:hover .nav-ic { transform: scale(1.22); opacity: 1; }
.nav-item:active .nav-ic { transform: scale(1.1); }
.nav-item.active .nav-ic { opacity: 1; }
.nav-t { white-space: nowrap; }
/* 二级菜单：展开时淡入下滑，收起由 v-if 直接卸载，避免高度抖动 */
.sub-list {
  display: flex; flex-direction: column; gap: 2px;
  padding: 0 0 8px 20px; margin-top: -2px;
  animation: sub-expand 0.18s ease-out;
}
@keyframes sub-expand {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: translateY(0); }
}
.sub-item {
  position: relative; display: flex; align-items: center; gap: 8px;
  height: 32px; padding: 0 10px;
  font-size: 13px; color: var(--ink-3);
  border-radius: 6px; cursor: pointer; outline: none;
  transition: background 0.18s ease, color 0.18s ease, transform 0.12s ease;
}
/* 二级菜单图标：与一级一致，hover 放大 */
.sub-ic {
  width: 14px; height: 14px; flex: 0 0 14px; opacity: 0.85;
  transition: transform 0.18s ease, opacity 0.18s ease;
}
.sub-item:hover .sub-ic { transform: scale(1.25); opacity: 1; }
.sub-item:active .sub-ic { transform: scale(1.1); }
.sub-item.active .sub-ic { opacity: 1; }
.sub-item::before {
  content: ''; position: absolute; left: -14px; top: 50%;
  width: 6px; height: 1px; background: var(--line);
}
.sub-item:hover { background: var(--fill-1); color: var(--ink-1); }
.sub-item:active { transform: scale(0.985); }
.sub-item.active { color: var(--brand); background: var(--brand-bg); }
.sub-item.active::before { background: var(--brand); }

/* 顶栏：50px 高（对齐参考站），与侧栏同为面板色，底部 1px 分割线 */
.app-header {
  height: 50px; background: var(--panel-bg); border-bottom: 1px solid var(--line);
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 16px 0 10px; gap: 16px;
}
.crumb-root { cursor: pointer; color: var(--ink-3); transition: color 0.18s ease; }
.crumb-root:hover { color: var(--brand); }
.header-actions { display: flex; align-items: center; gap: 8px; }
/* 搜索与功能图标之间的细分隔线，形成左右两组功能区 */
.header-divider { width: 1px; height: 20px; background: var(--line); margin: 0 6px; flex: 0 0 1px; }
/* 统一图标按钮：32px 方形、圆角、hover 提亮 + 按压缩放，保证搜索框/图标/用户区高度对齐 */
.icon-btn {
  width: 32px; height: 32px; padding: 0;
  display: inline-flex; align-items: center; justify-content: center;
  color: var(--ink-2); border-radius: 8px; outline: none;
  transition: background 0.18s ease, color 0.18s ease, transform 0.12s ease;
}
.icon-btn:hover { background: var(--fill-1); color: var(--ink-1); }
.icon-btn:active { transform: scale(0.9); }
.icon-btn:focus-visible { box-shadow: 0 0 0 2px var(--brand-bg-hover); }
.global-search { position: relative; width: 260px; }
.global-search :deep(.arco-input-wrapper) {
  background: var(--fill-1); border-color: transparent; border-radius: 8px; height: 32px;
  transition: background 0.18s ease;
}
.global-search :deep(.arco-input-wrapper:hover) { background: var(--fill-2); }

/* 全局搜索命中下拉：与顶栏一致的浅色面板 */
.search-pop {
  position: absolute; top: calc(100% + 6px); left: 0; z-index: 60;
  width: 320px; max-height: 360px; overflow-y: auto;
  background: var(--panel-bg); border: 1px solid var(--line); border-radius: 10px;
  box-shadow: var(--shadow); padding: 6px;
}
.search-pop-item {
  display: flex; align-items: center; gap: 10px;
  padding: 8px 10px; border-radius: 8px; cursor: pointer;
}
.search-pop-item:hover { background: var(--fill-1); }
.search-pop-main { display: flex; flex-direction: column; min-width: 0; }
.search-pop-main b,
.search-pop-main .small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.search-pop-type {
  flex: none; font-size: 11px; padding: 1px 6px; border-radius: 6px;
  background: var(--fill-2); color: var(--ink-2);
}

/* 消息通知面板 */
.notice-panel { width: 360px; display: flex; flex-direction: column; }
.notice-head {
  display: flex; align-items: center; gap: 8px;
  padding: 10px 14px; border-bottom: 1px solid var(--line-2);
}
.notice-head b { font-size: 13px; }
.notice-head .small { flex: 1; }
.notice-list { max-height: 340px; overflow-y: auto; }
.notice-empty { padding: 32px 0; text-align: center; color: var(--ink-3); font-size: 12.5px; }
.notice-item {
  padding: 10px 14px; border-bottom: 1px solid var(--line-2);
  cursor: pointer; transition: background 0.15s;
}
.notice-item:hover { background: var(--fill-1); }
.notice-item.unread { background: var(--brand-bg); }
.notice-item.unread:hover { background: var(--brand-bg-hover); }
.notice-line { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.notice-time { font-size: 10.5px; color: var(--ink-3); }
.notice-title { display: block; font-size: 12.5px; margin: 6px 0 3px; }
.notice-content {
  font-size: 11.5px; line-height: 1.6; color: var(--ink-3);
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.notice-foot {
  padding: 9px 14px; text-align: center; font-size: 12px;
  color: var(--brand); cursor: pointer; border-top: 1px solid var(--line-2);
}
.notice-foot:hover { background: var(--fill-1); }

/* 用户区：只显示头像 + 在线绿点 + 下拉箭头，姓名/账号/角色等移入下拉面板 */
.user-box {
  position: relative; display: flex; align-items: center; gap: 4px; cursor: pointer;
  padding: 4px 8px 4px 4px; border-radius: 999px;
  border: 1px solid transparent; transition: background 0.18s ease, transform 0.12s ease;
  margin-left: 4px;
}
.user-box:hover { background: var(--fill-1); }
.user-box:active { background: var(--fill-2); transform: scale(0.96); }
.user-avatar { background: var(--brand); color: #fff; font-weight: 600; flex: 0 0 30px; }
/* 在线状态：头像右下角绿色圆点，放大到 12px 并加白色描边，更醒目 */
.user-status-dot {
  /* 头像 30px、胶囊左内边距 4px；绿点中心落在头像右下角边缘 */
  position: absolute; left: 26px; bottom: 2px;
  width: 12px; height: 12px; border-radius: 50%;
  background: #00b42a; border: 2px solid var(--panel-bg);
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.18);
}
/* 下拉面板头部：头像 + 用户名/角色名两行，紧凑居中 */
.user-dropdown-head {
  display: flex; align-items: center; gap: 12px;
  padding: 14px 16px; border-bottom: 1px solid var(--line-2); margin-bottom: 4px;
}
.user-dropdown-head .arco-avatar { background: var(--brand); color: #fff; font-weight: 600; flex: 0 0 44px; }
.user-dropdown-meta { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.user-dropdown-meta b { font-size: 15px; font-weight: 600; color: var(--ink-1); line-height: 1.25; }
.user-dropdown-meta .small { font-size: 12px; color: var(--ink-3); line-height: 1.25; }

.app-content { padding: 20px 24px 32px; overflow-y: auto; height: calc(100vh - 50px); }

/* 用户信息弹窗 */
.profile-body { padding: 4px 4px 0; }
.profile-avatar {
  display: flex; flex-direction: column; align-items: center; gap: 8px;
  margin-bottom: 18px; cursor: pointer;
}
.profile-avatar span { font-size: 12px; color: var(--brand); transition: opacity 0.18s ease; }
.profile-avatar:hover span { opacity: 0.7; }
/* 复用顶栏头像底色样式，但解除 30px 固定宽，避免拉伸 64px 大头像 */
.profile-avatar :deep(.user-avatar) { flex: none; }
.profile-foot { display: flex; justify-content: flex-end; gap: 8px; margin-top: 4px; }

@media (max-width: 1280px) {
  .global-search { width: 190px; }
  .header-divider { margin: 0 2px; }
}
</style>
