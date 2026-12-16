<template>
  <!--
    首页（信息聚合）
    页面职责：登录后第一屏集中展示待办、平台指标、公告与高价值智能体。
    用户场景：员工登录后了解「我要办什么、平台运行如何、有什么新能力」。
    数据来源：src/api 的 api.metrics（同步指标）、api.listHitl、api.listApprovals、api.listAnnouncements、api.topAgents。
    权限与路由：路由 /home，meta.module = 'home'；创建类入口按 user.canAccess('create') 裁剪。
    数据口径：指标由智能体、工作流、MCP、SLA 与治理接口实时聚合；公告来自运营接口。
  -->
  <div class="home">
    <!-- 欢迎区：角色化问候 + 高频动作 -->
    <div class="welcome panel">
      <div class="w-left">
        <div class="hello">{{ greeting }}，{{ user.name || '同事' }}</div>
        <!-- 高频动作：编排工作流仅对有创建权限的角色展示 -->
        <div class="quick-actions">
          <a-button type="primary" @click="router.push('/square')">
            <template #icon><icon-apps /></template>逛智能体广场
          </a-button>
          <a-button @click="router.push('/work')">
            <template #icon><icon-check-circle /></template>处理我的待办
          </a-button>
          <a-button v-if="user.canAccess('create')" @click="router.push('/create/workflows')">
            <template #icon><icon-branch /></template>编排工作流
          </a-button>
        </div>
      </div>
      <!-- 右侧关键指标：本月调用量、平均成功率、活跃用户 -->
      <div class="w-right">
        <div class="w-metric"><b>{{ metrics.totalRuns.toLocaleString() }}</b><span>累计运行次数</span></div>
        <div class="w-metric"><b>{{ metrics.successRate }}%</b><span>运行成功率</span></div>
        <div class="w-metric"><b>{{ metrics.activeUsers }}</b><span>启用账号</span></div>
      </div>
    </div>

    <!-- 核心指标卡：智能体/工作流/MCP 上线进度与高风险人工确认率 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">已上线智能体<div class="stat-icon"><icon-robot /></div></div>
        <div class="v">{{ metrics.agentsOnline }}<small>/ {{ metrics.agentsTotal }}</small></div>
        <div class="d">来自智能体统计接口</div>
      </div>
      <div class="stat-card">
        <div class="k">已发布工作流<div class="stat-icon"><icon-branch /></div></div>
        <div class="v">{{ metrics.workflowsOnline }}<small>/ {{ metrics.workflowsTotal }}</small></div>
        <div class="d">流程即智能体 · 统一纳管</div>
      </div>
      <div class="stat-card">
        <div class="k">MCP 服务<div class="stat-icon"><icon-link /></div></div>
        <div class="v">{{ metrics.mcpOnline }}<small>/ {{ metrics.mcpTotal }}</small></div>
        <div class="d">已上架服务 / 全部注册服务</div>
      </div>
      <div class="stat-card">
        <div class="k">待我确认<div class="stat-icon"><icon-safe /></div></div>
        <div class="v">{{ metrics.pendingHitl }}<small>项</small></div>
        <div class="d" style="color: var(--ink-3)">高风险动作人工确认</div>
      </div>
    </div>

    <div class="home-grid">
      <div class="col-main">
        <!-- 待办聚合：HITL 取前 3 条、审批取前 2 条，统一跳转我的工作 -->
        <div class="panel">
          <div class="panel-h">
            <div class="row gap8">
              <b>我的待办</b>
              <span class="chip warning">{{ pendingHitl.length }} 项待确认</span>
              <span class="chip">{{ pendingApprovals.length }} 项待审批</span>
            </div>
            <a-link @click="router.push('/work')">全部待办 →</a-link>
          </div>
          <div class="panel-b tight">
            <div v-if="!pendingHitl.length && !pendingApprovals.length" class="empty-box">暂无待办，保持高效。</div>
            <div
              v-for="item in pendingHitl.slice(0, 3)"
              :key="item.id"
              class="todo-item"
              @click="router.push('/work')"
            >
              <span class="chip danger"><span class="dot"></span>HITL</span>
              <div class="todo-main">
                <b>{{ item.title }}</b>
                <span>{{ item.agentName }} · 申请人 {{ item.applicant }} · 截止 {{ item.deadline }}</span>
              </div>
              <span class="chip">{{ item.risk }}风险</span>
              <icon-right class="muted" />
            </div>
            <div
              v-for="item in pendingApprovals.slice(0, 2)"
              :key="item.id"
              class="todo-item"
              @click="router.push('/work')"
            >
              <span class="chip primary"><span class="dot"></span>审批</span>
              <div class="todo-main">
                <b>{{ item.targetName }}</b>
                <span>{{ approvalTypeText(item.targetType) }} · 申请人 {{ item.applicant }} · {{ item.createdAt }}</span>
              </div>
              <span class="chip">待审批</span>
              <icon-right class="muted" />
            </div>
          </div>
        </div>

      </div>

      <div class="col-side">
        <!-- 快捷入口：无创建中心权限时仅保留前两个入口 -->
        <div class="panel">
          <div class="panel-h"><b>快捷入口</b></div>
          <div class="panel-b quick-grid">
            <div v-for="q in quickLinks" :key="q.path" class="quick" @click="router.push(q.path)">
              <div class="q-ic" :style="{ background: q.bg, color: q.color }">
                <component :is="q.icon" />
              </div>
              <span>{{ q.label }}</span>
            </div>
          </div>
        </div>

        <!-- 平台公告：最多展示 3 条，更多跳转运营中心 -->
        <div class="panel mt16">
          <div class="panel-h">
            <b>平台公告</b>
            <a-link @click="router.push('/operate')">更多</a-link>
          </div>
          <div class="panel-b tight">
            <div v-for="a in announcements" :key="a.id" class="notice-item">
              <div class="row between">
                <b>{{ a.title }}</b>
                <span class="chip" :class="a.type === '版本更新' ? 'primary' : a.type === '培训通知' ? 'success' : ''">{{ a.type }}</span>
              </div>
              <p>{{ a.content }}</p>
              <span class="small muted">{{ a.publishedAt }} · {{ a.publisher }}</span>
            </div>
          </div>
        </div>

        <!-- 高价值智能体：按调用量排序，前三名序号高亮 -->
        <div class="panel mt16">
          <div class="panel-h"><b>高价值智能体</b></div>
          <div class="panel-b tight">
            <div v-for="(a, i) in topAgents" :key="a.id" class="rank-item" @click="router.push(`/square/${a.id}`)">
              <span class="rank-no" :class="{ hot: i < 3 }">{{ i + 1 }}</span>
              <div class="flex1">
                <b>{{ a.name }}</b>
                <span>{{ a.form }} · 成功率 {{ a.successRate }}%</span>
              </div>
              <span class="mono small muted">{{ (a.calls / 1000).toFixed(1) }}k</span>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 首页（信息聚合）
 * 用户场景：登录后第一屏掌握「我要办什么、平台运行如何、有什么新能力」。
 * 数据来源：api.metrics / listHitl / listApprovals / listAnnouncements / topAgents。
 * 说明：指标与公告来自后端接口，组件只做聚合与展示，不承担统计计算。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  IconApps, IconBook, IconBranch, IconCheckCircle, IconCloud, IconLink,
  IconRight, IconRobot, IconSafe
} from '@arco-design/web-vue/es/icon'
import { api, type PlatformMetrics } from '@/api'
import { useUserStore } from '@/stores/user'
import type { Announcement, Agent, ApprovalTask, HitlTask } from '@/types'

const router = useRouter()
const user = useUserStore()
/** 平台聚合指标：来自智能体统计、工作流、MCP、SLA 与治理总览 */
const metrics = ref<PlatformMetrics>({
  totalRuns: 0,
  successRate: 0,
  avgDurationMs: 0,
  p95DurationMs: 0,
  activeUsers: 0,
  agentsOnline: 0,
  agentsTotal: 0,
  workflowsOnline: 0,
  workflowsTotal: 0,
  mcpOnline: 0,
  mcpTotal: 0,
  pendingHitl: 0,
  openRisks: 0
})

/** HITL 待确认任务：仅用于首页待办聚合 */
const hitl = ref<HitlTask[]>([])
/** 审批任务：仅用于首页待办聚合 */
const approvals = ref<ApprovalTask[]>([])
/** 平台公告：异步加载后截取前 3 条 */
const announcements = ref<Announcement[]>([])
/** 高价值智能体：接口按调用量取前 5 个 */
const topAgents = ref<Agent[]>([])

/** 待确认的 HITL 任务：按状态过滤后驱动待办列表与计数 */
const pendingHitl = computed(() => hitl.value.filter(h => h.status === '待确认'))
/** 待审批任务：按状态过滤后驱动待办列表与计数 */
const pendingApprovals = computed(() => approvals.value.filter(a => a.status === '待审批'))

/** 审批对象类型文案 */
function approvalTypeText(type: ApprovalTask['targetType']) {
  return type === 'AGENT' ? '智能体' : '工作流'
}

/** 按当前小时生成问候语，提升首屏亲和力 */
const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '夜深了'
  if (h < 12) return '早上好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

/** 快捷入口：无创建中心权限时仅保留广场与会话，避免点开被路由守卫拦截 */
const quickLinks = computed(() => {
  const list = [
    { label: '智能体广场', path: '/square', icon: IconApps, bg: '#e8f3ff', color: '#165dff' },
    { label: '我的会话', path: '/work', icon: IconCheckCircle, bg: '#e8ffea', color: '#00b42a' },
    { label: '知识库', path: '/knowledge', icon: IconBook, bg: '#fff7e8', color: '#ff7d00' },
    { label: '模型管理', path: '/create/models', icon: IconCloud, bg: '#f5e8ff', color: '#722ed1' },
    { label: 'MCP 服务', path: '/developer/mcp', icon: IconLink, bg: '#e8fffb', color: '#13c2c2' },
    { label: '工作流', path: '/create/workflows', icon: IconBranch, bg: '#e8f3ff', color: '#165dff' }
  ]
  return user.canAccess('create') ? list : list.slice(0, 2)
})

/** 统计轮询句柄：与门户共用 /v1/agents/stats，保证上线数量同步 */
let metricsTimer: number | undefined

/** 首屏加载：指标、待办、公告与高价值智能体并行拉取 */
onMounted(async () => {
  const [aggregate, pendingHitl, pendingApprovals, notices, top] = await Promise.all([
    api.metrics(),
    api.listHitl(),
    api.listApprovals(),
    api.listAnnouncements(),
    api.topAgents(5)
  ])
  metrics.value = aggregate
  hitl.value = pendingHitl
  approvals.value = pendingApprovals
  announcements.value = notices.slice(0, 3)
  topAgents.value = top
  // 控制台发布/下线智能体后，每 30 秒与门户同步一次统计数字
  metricsTimer = window.setInterval(async () => {
    try {
      metrics.value = await api.metrics()
    } catch {
      // 轮询失败保留上一帧数据
    }
  }, 30_000)
})

onBeforeUnmount(() => {
  if (metricsTimer !== undefined) window.clearInterval(metricsTimer)
})
</script>

<style scoped>
.welcome {
  display: flex; justify-content: space-between; gap: 24px;
  padding: 22px 24px; margin-bottom: 16px;
  background: linear-gradient(120deg, #ffffff 0%, #f2f7ff 60%, #eaf2ff 100%);
  overflow: hidden;
}
html[data-theme='dark'] .welcome {
  background: linear-gradient(120deg, var(--color-bg-2) 0%, rgba(22, 93, 255, 0.12) 60%, rgba(123, 97, 255, 0.1) 100%);
}
.hello { font-size: 21px; font-weight: 600; }
.hello-sub { color: var(--ink-2); font-size: 12.5px; margin-top: 6px; line-height: 1.7; }
.quick-actions { display: flex; gap: 8px; margin-top: 16px; flex-wrap: wrap; }
.w-right { display: flex; gap: 26px; align-items: center; }
/* 数字与标签上下居中对齐：右对齐时两者起点不同，看起来是错开的 */
.w-metric { text-align: center; }
.w-metric b { font-size: 22px; display: block; color: var(--brand); line-height: 1.2; }
.w-metric span { font-size: 11px; color: var(--ink-3); line-height: 1.4; display: block; }
.home-grid { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: 16px; align-items: start; }
.todo-item {
  display: flex; align-items: center; gap: 10px; padding: 10px 8px;
  border-bottom: 1px solid var(--line-2); cursor: pointer; border-radius: 6px;
}
.todo-item:hover { background: var(--fill-1); }
.todo-item:last-child { border-bottom: none; }
.todo-main { flex: 1; min-width: 0; }
.todo-main b { font-size: 13px; display: block; }
.todo-main span { font-size: 11px; color: var(--ink-3); }
.quick-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; }
.quick { display: flex; flex-direction: column; align-items: center; gap: 6px; padding: 8px 2px; border-radius: 8px; cursor: pointer; font-size: 11.5px; color: var(--ink-2); }
.quick:hover { background: var(--fill-1); }
.q-ic { width: 32px; height: 32px; border-radius: 9px; display: flex; align-items: center; justify-content: center; font-size: 16px; }
.notice-item { padding: 10px 8px; border-bottom: 1px solid var(--line-2); }
.notice-item:last-child { border-bottom: none; }
.notice-item b { font-size: 12.5px; }
.notice-item p { font-size: 11.5px; color: var(--ink-2); margin: 5px 0; line-height: 1.6; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.rank-item { display: flex; align-items: center; gap: 10px; padding: 9px 8px; cursor: pointer; border-radius: 6px; }
.rank-item:hover { background: var(--fill-1); }
.rank-item b { font-size: 12.5px; display: block; }
.rank-item span { font-size: 10.5px; color: var(--ink-3); }
.rank-no { width: 18px; height: 18px; border-radius: 5px; background: var(--line-2); color: var(--ink-3); font-size: 10.5px; display: flex; align-items: center; justify-content: center; flex: 0 0 18px; }
.rank-no.hot { background: var(--brand); color: #fff; }
@media (max-width: 1200px) {
  .home-grid { grid-template-columns: 1fr; }
  .w-right { display: none; }
}
</style>
