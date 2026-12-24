/**
 * 路由表
 * 约定：
 * 1. 所有业务页挂在 AppLayout 下，meta.module 与菜单 module 对齐，用于 RBAC 守卫；
 * 2. 页面组件全部懒加载，降低首屏体积（PRD 首屏 ≤2s）；
 * 3. meta.title 用于顶栏面包屑与浏览器标题。
 */
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { useUserStore } from '@/stores/user'
import { useSettingsStore } from '@/stores/settings'

const routes: RouteRecordRaw[] = [
  {
    // 公共门户：无需登录即可访问，是平台对外统一入口
    path: '/portal',
    name: 'portal',
    component: () => import('@/views/portal/PortalView.vue'),
    meta: { title: '智能体应用门户', public: true }
  },
  {
    path: '/portal/agent/:id',
    name: 'portal-agent',
    component: () => import('@/views/portal/PortalAgentView.vue'),
    meta: { title: '智能体在线使用' }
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

      // 工作空间：运行目录列表，新建空间并为其分配沙箱（M1 多沙箱并行）
      { path: 'workspace/list', name: 'workspace-list', component: () => import('@/views/workspace/WorkspaceListView.vue'), meta: { title: '工作空间', module: 'work' } },
      // 文件中心：工作空间目录浏览、上传下载、预览（M1 二期），归属「我的工作」
      { path: 'workspace/files', name: 'file-center', component: () => import('@/views/workspace/FileCenterView.vue'), meta: { title: '文件中心', module: 'work' } },
      // 记忆系统（M4）：个人长期记忆的维护、待确认、遗忘与版本管理
      { path: 'memory', name: 'memory', component: () => import('@/views/memory/MemoryView.vue'), meta: { title: '记忆系统', module: 'work' } },

      // 任务调度中心 · 分组落地页：汇总单智能体执行与多智能体协调的真实指标
      { path: 'task-center', name: 'task-center', component: () => import('@/views/task/TaskCenterView.vue'), meta: { title: '任务调度中心', module: 'dispatch' } },
      // 任务调度中心 · 单智能体执行（M2）：目标 → 计划确认 → 步骤流执行 → 产物
      { path: 'tasks', name: 'task-list', component: () => import('@/views/task/TaskListView.vue'), meta: { title: '单智能体执行', module: 'dispatch' } },
      { path: 'tasks/:id', name: 'task-detail', component: () => import('@/views/task/TaskDetailView.vue'), meta: { title: '任务详情', module: 'dispatch' } },

      // 任务调度中心 · 多智能体协调：广场选人 → 项目协作 → 任务流转 → 工作流节点绑定
      { path: 'dispatch', name: 'dispatch', component: () => import('@/views/dispatch/DispatchListView.vue'), meta: { title: '多智能体协调', module: 'dispatch' } },
      { path: 'dispatch/:id', name: 'dispatch-project', component: () => import('@/views/dispatch/DispatchProjectView.vue'), meta: { title: '调度项目台', module: 'dispatch' } },
      { path: 'dispatch/:id/task/:taskId', name: 'dispatch-task', component: () => import('@/views/dispatch/DispatchTaskView.vue'), meta: { title: '调度任务详情', module: 'dispatch' } },
      { path: 'dispatch/:id/workflow/:workflowId', name: 'dispatch-workflow-bind', component: () => import('@/views/dispatch/DispatchWorkflowBindView.vue'), meta: { title: '工作流节点绑定', module: 'dispatch' } },

      // 智能体创建是创建中心的落地页，直接挂在 /create 上，不再单独占一个子菜单
      { path: 'create', name: 'create-agents', component: () => import('@/views/create/AgentListView.vue'), meta: { title: '创建中心', module: 'create' } },
      // 历史路径兼容：旧书签与外部链接仍可访问
      { path: 'create/agents', redirect: '/create' },
      { path: 'create/workbench/:id', name: 'workbench', component: () => import('@/views/create/WorkbenchView.vue'), meta: { title: '智能体工作台', module: 'create' } },
      { path: 'create/workflows', name: 'workflows', component: () => import('@/views/create/WorkflowListView.vue'), meta: { title: '工作流编排', module: 'create' } },
      { path: 'create/workflows/:id', name: 'workflow-editor', component: () => import('@/views/create/WorkflowEditorView.vue'), meta: { title: '流程编辑器', module: 'create' } },
      // 提示词模板与专家体系（M6）：模板库含变量插值预览与对比调试，专家广场含 @别名 与专家包导入导出
      { path: 'prompts', name: 'prompt-library', component: () => import('@/views/prompt/PromptLibraryView.vue'), meta: { title: '提示词模板', module: 'create' } },
      { path: 'experts', name: 'expert-square', component: () => import('@/views/expert/ExpertSquareView.vue'), meta: { title: '专家广场', module: 'create' } },
      // 知识库管理已提为一级菜单，旧路径重定向兼容历史书签与外部链接
      { path: 'knowledge', name: 'knowledge', component: () => import('@/views/create/KnowledgeView.vue'), meta: { title: '知识库管理', module: 'knowledge' } },
      { path: 'create/knowledge', redirect: '/knowledge' },

      { path: 'govern', name: 'govern', component: () => import('@/views/govern/GovernView.vue'), meta: { title: '治理中心', module: 'govern' } },
      { path: 'operate', name: 'operate', component: () => import('@/views/operate/OperationView.vue'), meta: { title: '运营中心', module: 'operate' } },
      // 全链路追踪：任务与工作流共用一份执行记录，逐步下钻调用明细（二期 M10）
      { path: 'operate/trace', name: 'operate-trace', component: () => import('@/views/operate/TraceView.vue'), meta: { title: '全链路追踪', module: 'operate' } },
      // 模型调优闭环（二期 M13）：回流样本 → 标注质检 → SFT 微调 → 闭环追踪
      { path: 'operate/tuning', name: 'operate-tuning', component: () => import('@/views/operate/TuningView.vue'), meta: { title: '模型调优闭环', module: 'operate' } },
      // 文档中心：统一归集接入文档、服务协议与合规材料，面向所有已登录用户
      { path: 'docs', redirect: '/docs/api' },
      { path: 'docs/:doc', name: 'docs', component: () => import('@/views/docs/DocsView.vue'), meta: { title: '文档中心', module: 'docs' } },
      // 开发者中心：MCP 服务清单即主页，连接器 / 工具导入 / Server 构建器从主页「添加服务」下拉进入
      { path: 'developer', name: 'developer', component: () => import('@/views/developer/McpView.vue'), meta: { title: 'MCP 服务', module: 'developer' } },
      // 旧路径重定向兼容历史链接与浏览器书签
      { path: 'create/components', redirect: '/developer/components' },
      { path: 'create/mcp', redirect: '/developer' },
      { path: 'create/mcp-builder', redirect: '/developer/mcp-builder' },
      // 组件管理不再占菜单：清单已并入开发者中心主页，此路由保留供主页「去组件管理」跳转
      { path: 'developer/components', name: 'components', component: () => import('@/views/developer/ComponentView.vue'), meta: { title: '组件管理', module: 'developer' } },
      { path: 'developer/mcp', redirect: '/developer' },
      // 应用连接器（T-M8-05）：目录浏览、授权、启停与上架审核
      { path: 'developer/connectors', name: 'connectors', component: () => import('@/views/developer/ConnectorView.vue'), meta: { title: '应用连接器', module: 'developer' } },
      { path: 'developer/mcp-import', name: 'mcp-import', component: () => import('@/views/developer/ToolImportView.vue'), meta: { title: '工具导入', module: 'developer' } },
      // 技能导入：从仓库批量导入 SKILL.md，入口在 MCP 服务页「添加服务」下拉
      { path: 'developer/skill-import', name: 'skill-import', component: () => import('@/views/developer/SkillImportView.vue'), meta: { title: '技能导入', module: 'developer' } },
      { path: 'developer/mcp-builder', name: 'mcp-builder', component: () => import('@/views/developer/McpServerBuilderView.vue'), meta: { title: 'MCP Server 构建器', module: 'developer' } },
      // 发布渠道（T-M11-05）：渠道配置、嵌入代码与调用量
      { path: 'developer/channels', name: 'channels', component: () => import('@/views/developer/ChannelView.vue'), meta: { title: '发布渠道', module: 'developer' } },
      // 评测运营（M9）：用例库、回归执行、指标看板、回归门禁、A/B 对比
      { path: 'developer/eval', name: 'eval', component: () => import('@/views/developer/EvalView.vue'), meta: { title: '评测运营', module: 'developer' } },

      // 系统管理：仅超级管理员（admin）可见，路由守卫按 meta.module 拦截
      // 系统管理分组首页：总览页，承载运行状态监控与管理入口，不再直接跳到租户管理
      { path: 'system', name: 'system-overview', component: () => import('@/views/system/SystemOverviewView.vue'), meta: { title: '系统管理', module: 'system' } },
      { path: 'system/tenants', name: 'system-tenants', component: () => import('@/views/system/SystemTenantView.vue'), meta: { title: '租户管理', module: 'system' } },
      { path: 'system/users', name: 'system-users', component: () => import('@/views/system/SystemUserView.vue'), meta: { title: '用户管理', module: 'system' } },
      { path: 'system/roles', name: 'system-roles', component: () => import('@/views/system/SystemRoleView.vue'), meta: { title: '角色管理', module: 'system' } },
      { path: 'system/permissions', name: 'system-permissions', component: () => import('@/views/system/SystemPermissionView.vue'), meta: { title: '权限管理', module: 'system' } },
      { path: 'system/menus', name: 'system-menus', component: () => import('@/views/system/SystemMenuView.vue'), meta: { title: '菜单管理', module: 'system' } },
  { path: 'system/dict', name: 'system-dict', component: () => import('@/views/system/SystemDictView.vue'), meta: { title: '字典管理', module: 'system' } },
      // 模型管理已从创建中心迁入系统管理，旧路径重定向兼容历史书签与外部链接
      { path: 'system/models', name: 'system-models', component: () => import('@/views/create/ModelView.vue'), meta: { title: '模型管理', module: 'system' } },
      { path: 'create/models', redirect: '/system/models' },
      { path: 'system/settings', name: 'system-settings', component: () => import('@/views/system/SystemSettingView.vue'), meta: { title: '系统设置', module: 'system' } },
      // 沙箱运行态（M1）：隔离执行环境的状态、配额与回收运维入口
      { path: 'system/sandbox', name: 'system-sandbox', component: () => import('@/views/system/SandboxView.vue'), meta: { title: '沙箱运行态', module: 'system' } }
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
  // 浏览器标题跟随系统设置中的平台名称与副标题（未加载完成时为内置默认值）
  const settings = useSettingsStore()
  const brand = settings.data.platformSubtitle
    ? `${settings.data.platformName} ${settings.data.platformSubtitle}`
    : settings.data.platformName
  document.title = `${to.meta.title || '智能体应用门户'} · ${brand}`
  // 全局兜底拉取品牌设置，保证各页面标题与品牌区都能取到自定义配置
  settings.load()

  if (to.meta.public) {
    if (to.name === 'login' && user.isLoggedIn) return { path: '/home' }
    return true
  }
  if (!user.isLoggedIn) return { path: '/login', query: { redirect: to.fullPath } }

  // 角色与菜单权限由后端下发，首次进入受限页面前先加载，避免误判无权限
  await user.ensureRoles()

  const module = to.meta.module as string | undefined
  if (module && !user.canAccess(module)) {
    // 无权限时给出明确提示：直接重定向回首页在用户本就位于首页时表现为「点了没反应」
    Message.warning('当前账号没有该模块的访问权限，请联系管理员开通')
    return { path: '/home' }
  }
  return true
})

export default router
