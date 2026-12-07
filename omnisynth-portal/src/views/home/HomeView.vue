<template>
  <!--
    首页（信息聚合）
    页面职责：登录后第一屏集中展示待办、平台指标、公告与高价值智能体。
    用户场景：员工登录后了解「我要办什么、平台运行如何、有什么新能力」。
    数据来源：src/api 的 api.metrics（同步指标）、api.listHitl、api.listApprovals、api.listAnnouncements、api.topAgents。
    权限与路由：路由 /home，meta.module = 'home'；创建类入口按 user.canAccess('create') 裁剪。
    一期边界：指标与公告为前端 Mock 数据；趋势图来自 metrics.dailyCalls，不接真实埋点。
  -->
  <div class="home">
    <!-- 欢迎区：角色化问候 + 高频动作 -->
    <div class="welcome panel">
      <div class="w-left">
        <div class="hello">{{ greeting }}，{{ user.name || '同事' }}</div>
        <div class="hello-sub">
          当前身份 <b>{{ user.roleName }}</b> · {{ user.department }}。
          一期已上线 {{ metrics.agentsOnline }} 个智能体、{{ metrics.workflowsOnline }} 条工作流。
        </div>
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
        <div class="w-metric"><b>{{ metrics.callsThisMonth.toLocaleString() }}</b><span>本月调用量</span></div>
        <div class="w-metric"><b>{{ metrics.successRate }}%</b><span>平均成功率</span></div>
        <div class="w-metric"><b>{{ metrics.activeUsers }}</b><span>活跃用户</span></div>
      </div>
    </div>

    <!-- 核心指标卡：智能体/工作流/MCP 上线进度与高风险人工确认率 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">已上线智能体<div class="stat-icon"><icon-robot /></div></div>
        <div class="v">{{ metrics.agentsOnline }}<small>/ {{ metrics.agentsTotal }}</small></div>
        <div class="d">▲ 一期目标 20 个已达成</div>
      </div>
      <div class="stat-card">
        <div class="k">已发布工作流<div class="stat-icon"><icon-branch /></div></div>
        <div class="v">{{ metrics.workflowsOnline }}<small>/ {{ metrics.workflowsTotal }}</small></div>
        <div class="d">流程即智能体 · 统一纳管</div>
      </div>
      <div class="stat-card">
        <div class="k">MCP 服务<div class="stat-icon"><icon-link /></div></div>
        <div class="v">{{ metrics.mcpOnline }}<small>/ {{ metrics.mcpTotal }}</small></div>
        <div class="d">企业微信 · 会议 · OA · 文档 · CRM</div>
      </div>
      <div class="stat-card">
        <div class="k">高风险人工确认率<div class="stat-icon"><icon-safe /></div></div>
        <div class="v">{{ metrics.hitlConfirmRate }}<small>%</small></div>
        <div class="d" style="color: var(--ink-3)">合规达标 · 全程留痕</div>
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
                <b>{{ item.title }}</b>
                <span>{{ item.category }} · 申请人 {{ item.applicant }} · {{ item.createdAt }}</span>
              </div>
              <span class="chip">待审批</span>
              <icon-right class="muted" />
            </div>
          </div>
        </div>

        <!-- 调用趋势：近 7 日面积折线图，数据来自 metrics.dailyCalls -->
        <div class="panel mt16">
          <div class="panel-h">
            <b>近 7 日调用趋势</b>
            <span class="small muted">数据来源：运行引擎 / OpenTelemetry</span>
          </div>
          <div class="panel-b">
            <BaseChart :option="trendOption" height="230px" />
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
 * 说明：指标与公告为一期 Mock 数据，组件只做聚合与展示，不承担统计计算。
 */
import { computed, onMounted, ref } from 'vue'
import type { EChartsOption } from 'echarts'
import { useRouter } from 'vue-router'
import {
  IconApps, IconBook, IconBranch, IconCheckCircle, IconCloud, IconLink,
  IconRight, IconRobot, IconSafe
} from '@arco-design/web-vue/es/icon'
import BaseChart from '@/components/BaseChart.vue'
import { api } from '@/api'
import { useUserStore } from '@/stores/user'
import type { Announcement, ApprovalTask, HitlTask } from '@/types'

const router = useRouter()
const user = useUserStore()
/** 平台聚合指标：api.metrics() 为同步 Mock 数据，页面直接绑定 */
const metrics = api.metrics()

/** HITL 待确认任务：仅用于首页待办聚合 */
const hitl = ref<HitlTask[]>([])
/** 审批任务：仅用于首页待办聚合 */
const approvals = ref<ApprovalTask[]>([])
/** 平台公告：异步加载后截取前 3 条 */
const announcements = ref<Announcement[]>([])
/** 高价值智能体：接口按调用量取前 5 个 */
const topAgents = ref(api.topAgents(5))

/** 待确认的 HITL 任务：按状态过滤后驱动待办列表与计数 */
const pendingHitl = computed(() => hitl.value.filter(h => h.status === '待确认'))
/** 待审批任务：按状态过滤后驱动待办列表与计数 */
const pendingApprovals = computed(() => approvals.value.filter(a => a.status === '待审批'))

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
    { label: '知识库', path: '/create/knowledge', icon: IconBook, bg: '#fff7e8', color: '#ff7d00' },
    { label: '模型管理', path: '/create/models', icon: IconCloud, bg: '#f5e8ff', color: '#722ed1' },
    { label: 'MCP 服务', path: '/create/mcp', icon: IconLink, bg: '#e8fffb', color: '#13c2c2' },
    { label: '工作流', path: '/create/workflows', icon: IconBranch, bg: '#e8f3ff', color: '#165dff' }
  ]
  return user.canAccess('create') ? list : list.slice(0, 2)
})

/** 趋势图配置：面积折线，主色与平台一致；坐标轴与提示样式统一为浅灰 */
const trendOption = computed<EChartsOption>(() => ({
  grid: { top: 16, left: 8, right: 12, bottom: 4, containLabel: true },
  tooltip: { trigger: 'axis' },
  xAxis: {
    type: 'category',
    data: metrics.dailyCalls.map(d => d.date),
    axisLine: { lineStyle: { color: '#e5e6eb' } },
    axisLabel: { color: '#86909c', fontSize: 11 }
  },
  yAxis: {
    type: 'value',
    splitLine: { lineStyle: { color: '#f2f3f5' } },
    axisLabel: { color: '#86909c', fontSize: 11 }
  },
  series: [{
    type: 'line',
    smooth: true,
    symbol: 'circle',
    symbolSize: 6,
    data: metrics.dailyCalls.map(d => d.value),
    itemStyle: { color: '#165dff' },
    lineStyle: { width: 2.5 },
    areaStyle: {
      color: {
        type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
        colorStops: [{ offset: 0, color: 'rgba(22,93,255,.22)' }, { offset: 1, color: 'rgba(22,93,255,0)' }]
      }
    }
  }]
}))

/** 首屏加载：待办与公告异步拉取；公告只保留前 3 条，完整列表在运营中心 */
onMounted(async () => {
  hitl.value = await api.listHitl()
  approvals.value = await api.listApprovals()
  announcements.value = (await api.listAnnouncements()).slice(0, 3)
})
</script>

<style scoped>
.welcome {
  display: flex; justify-content: space-between; gap: 24px;
  padding: 22px 24px; margin-bottom: 16px;
  background: linear-gradient(120deg, #ffffff 0%, #f2f7ff 60%, #eaf2ff 100%);
  overflow: hidden;
}
.hello { font-size: 21px; font-weight: 600; }
.hello-sub { color: var(--ink-2); font-size: 12.5px; margin-top: 6px; line-height: 1.7; }
.quick-actions { display: flex; gap: 8px; margin-top: 16px; flex-wrap: wrap; }
.w-right { display: flex; gap: 26px; align-items: center; }
.w-metric { text-align: right; }
.w-metric b { font-size: 22px; display: block; color: var(--brand); }
.w-metric span { font-size: 11px; color: var(--ink-3); }
.home-grid { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: 16px; align-items: start; }
.todo-item {
  display: flex; align-items: center; gap: 10px; padding: 10px 8px;
  border-bottom: 1px solid var(--line-2); cursor: pointer; border-radius: 6px;
}
.todo-item:hover { background: #fafbfc; }
.todo-item:last-child { border-bottom: none; }
.todo-main { flex: 1; min-width: 0; }
.todo-main b { font-size: 13px; display: block; }
.todo-main span { font-size: 11px; color: var(--ink-3); }
.quick-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; }
.quick { display: flex; flex-direction: column; align-items: center; gap: 6px; padding: 8px 2px; border-radius: 8px; cursor: pointer; font-size: 11.5px; color: var(--ink-2); }
.quick:hover { background: #f7f8fa; }
.q-ic { width: 32px; height: 32px; border-radius: 9px; display: flex; align-items: center; justify-content: center; font-size: 16px; }
.notice-item { padding: 10px 8px; border-bottom: 1px solid var(--line-2); }
.notice-item:last-child { border-bottom: none; }
.notice-item b { font-size: 12.5px; }
.notice-item p { font-size: 11.5px; color: var(--ink-2); margin: 5px 0; line-height: 1.6; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.rank-item { display: flex; align-items: center; gap: 10px; padding: 9px 8px; cursor: pointer; border-radius: 6px; }
.rank-item:hover { background: #fafbfc; }
.rank-item b { font-size: 12.5px; display: block; }
.rank-item span { font-size: 10.5px; color: var(--ink-3); }
.rank-no { width: 18px; height: 18px; border-radius: 5px; background: var(--line-2); color: var(--ink-3); font-size: 10.5px; display: flex; align-items: center; justify-content: center; flex: 0 0 18px; }
.rank-no.hot { background: var(--brand); color: #fff; }
@media (max-width: 1200px) {
  .home-grid { grid-template-columns: 1fr; }
  .w-right { display: none; }
}
</style>
