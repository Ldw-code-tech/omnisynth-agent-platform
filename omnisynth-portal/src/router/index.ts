/**
 * 路由表
 * 约定：
 * 1. 所有业务页挂在 AppLayout 下，meta.module 与菜单 module 对齐，用于 RBAC 守卫；
 * 2. 页面组件全部懒加载，降低首屏体积（PRD 首屏 ≤2s）；
 * 3. meta.title 用于顶栏面包屑与浏览器标题。
 */
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useUserStore } from '@/stores/user'

const routes: RouteRecordRaw[] = [
  {
    // 公共门户：无需登录即可访问，是平台对外统一入口
    path: '/portal',
    name: 'portal',
    component: () => import('@/views/portal/PortalView.vue'),
    meta: { title: '智能体应用门户', public: true }
  },
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/login/LoginView.vue'),
    meta: { title: '登录', public: true }
  },
  {
    path: '/',
    component: () => import('@/layout/AppLayout.vue'),
    redirect: '/portal',
    children: [
      { path: 'home', name: 'home', component: () => import('@/views/home/HomeView.vue'), meta: { title: '首页', module: 'home' } },
      { path: 'square', name: 'square', component: () => import('@/views/square/SquareView.vue'), meta: { title: '智能体广场', module: 'square' } },
      { path: 'square/:id', name: 'agent-detail', component: () => import('@/views/square/AgentDetailView.vue'), meta: { title: '智能体详情', module: 'square' } },
      { path: 'square/workflows/:id', name: 'workflow-detail', component: () => import('@/views/square/WorkflowSquareDetailView.vue'), meta: { title: '工作流详情', module: 'square' } },
      { path: 'work', name: 'work', component: () => import('@/views/work/MyWorkView.vue'), meta: { title: '我的工作', module: 'work' } },

      { path: 'create', redirect: '/create/agents' },
      { path: 'create/agents', name: 'create-agents', component: () => import('@/views/create/AgentListView.vue'), meta: { title: '智能体创建', module: 'create' } },
      { path: 'create/workbench/:id', name: 'workbench', component: () => import('@/views/create/WorkbenchView.vue'), meta: { title: '智能体工作台', module: 'create' } },
      { path: 'create/workflows', name: 'workflows', component: () => import('@/views/create/WorkflowListView.vue'), meta: { title: '工作流编排', module: 'create' } },
      { path: 'create/workflows/:id', name: 'workflow-editor', component: () => import('@/views/create/WorkflowEditorView.vue'), meta: { title: '流程编辑器', module: 'create' } },
      { path: 'create/knowledge', name: 'knowledge', component: () => import('@/views/create/KnowledgeView.vue'), meta: { title: '知识库管理', module: 'create' } },
      { path: 'create/components', name: 'components', component: () => import('@/views/create/ComponentView.vue'), meta: { title: '组件管理', module: 'create' } },
      { path: 'create/atoms', name: 'atoms', component: () => import('@/views/create/AtomView.vue'), meta: { title: '原子组件库', module: 'create' } },
      { path: 'create/mcp', name: 'mcp', component: () => import('@/views/create/McpView.vue'), meta: { title: 'MCP 服务网关', module: 'create' } },
      { path: 'create/models', name: 'models', component: () => import('@/views/create/ModelView.vue'), meta: { title: '模型管理', module: 'create' } },

      { path: 'govern', name: 'govern', component: () => import('@/views/govern/GovernView.vue'), meta: { title: '治理中心', module: 'govern' } },
      { path: 'operate', name: 'operate', component: () => import('@/views/operate/OperationView.vue'), meta: { title: '运营中心', module: 'operate' } },
      { path: 'developer', name: 'developer', component: () => import('@/views/developer/DeveloperView.vue'), meta: { title: '开发者中心', module: 'developer' } },

      // 系统管理：仅超级管理员（admin）可见，路由守卫按 meta.module 拦截
      { path: 'system', redirect: '/system/tenants' },
      { path: 'system/tenants', name: 'system-tenants', component: () => import('@/views/system/SystemTenantView.vue'), meta: { title: '租户管理', module: 'system' } },
      { path: 'system/users', name: 'system-users', component: () => import('@/views/system/SystemUserView.vue'), meta: { title: '用户管理', module: 'system' } },
      { path: 'system/roles', name: 'system-roles', component: () => import('@/views/system/SystemRoleView.vue'), meta: { title: '角色管理', module: 'system' } },
      { path: 'system/permissions', name: 'system-permissions', component: () => import('@/views/system/SystemPermissionView.vue'), meta: { title: '权限管理', module: 'system' } }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/portal' }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  const user = useUserStore()
  document.title = `${to.meta.title || '智能体应用门户'} · 万象智合 OmniSynth`

  if (to.meta.public) {
    if (to.name === 'login' && user.isLoggedIn) return { path: '/home' }
    return true
  }
  if (!user.isLoggedIn) return { path: '/login', query: { redirect: to.fullPath } }

  // 角色与菜单权限由后端下发，首次进入受限页面前先加载，避免误判无权限
  await user.ensureRoles()

  const module = to.meta.module as string | undefined
  if (module && !user.canAccess(module)) {
    // 无权限直接回到首页，避免出现“能点开但不能用”的死角
    return { path: '/home' }
  }
  return true
})

export default router
