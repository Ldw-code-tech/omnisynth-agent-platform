<template>
  <!--
    系统管理 · 总览
    页面职责：系统管理分组的首页，聚合平台运行状态、关键指标与各管理入口。
    用户场景：超级管理员进入系统管理时先看整体是否健康，再决定去处理租户、用户或权限问题。
    数据来源：api.metrics / api.sla / api.listUsers / api.listTenants / api.listHitl / api.monitorEvents。
    权限与路由：路由 /system，meta.module = 'system'；仅超级管理员可访问。
  -->
  <div>
    <div class="page-head">
      <div>
        <h1>系统管理</h1>
        <div class="desc">平台运行状态总览与租户、账号、权限等管理入口</div>
      </div>
      <div class="acts">
        <span class="chip" :class="healthTone">
          <span class="dot" />{{ healthText }}
        </span>
        <a-button :loading="loading" @click="load">
          <template #icon><icon-refresh /></template>
          刷新
        </a-button>
      </div>
    </div>

    <!-- 运行状态卡：用真实接口的响应结果判定，避免「页面能开就代表健康」的误判 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          <span>服务健康</span>
          <span class="stat-icon"><icon-heart /></span>
        </div>
        <div class="v" :style="{ color: healthColor }">{{ healthText }}</div>
        <div class="d" :class="{ warn: health !== 'ok' }">
          {{ health === 'ok' ? `接口响应 ${latencyMs} ms` : healthDesc }}
        </div>
      </div>
      <div class="stat-card">
        <div class="k">
          <span>任务成功率</span>
          <span class="stat-icon"><icon-check-circle /></span>
        </div>
        <div class="v">{{ sla.successRate }}<small>%</small></div>
        <div class="d">共 {{ sla.totalRuns }} 次执行 · 失败 {{ sla.failedRuns }}</div>
      </div>
      <div class="stat-card">
        <div class="k">
          <span>待处理事项</span>
          <span class="stat-icon"><icon-exclamation-circle /></span>
        </div>
        <div class="v">{{ pendingTotal }}</div>
        <div class="d" :class="{ warn: pendingTotal > 0 }">
          人工确认 {{ metrics.pendingHitl }} · 风险 {{ metrics.openRisks }}
        </div>
      </div>
      <div class="stat-card">
        <div class="k">
          <span>在线用户</span>
          <span class="stat-icon"><icon-user-group /></span>
        </div>
        <div class="v">{{ metrics.activeUsers }}</div>
        <div class="d">账号总数 {{ userTotal }} · 租户 {{ tenantTotal }}</div>
      </div>
    </div>

    <div class="grid2">
      <!-- 资产运行状况 -->
      <div class="panel">
        <div class="panel-h">
          <b>资产运行状况</b>
          <span class="chip">实时</span>
        </div>
        <div class="panel-b">
          <div v-for="row in assets" :key="row.label" class="metric-row">
            <div class="mr-head">
              <span class="mr-label">{{ row.label }}</span>
              <span class="mr-val">{{ row.online }}<small> / {{ row.total }}</small></span>
            </div>
            <div class="bar">
              <i :style="{ width: ratio(row.online, row.total) + '%', background: row.color }" />
            </div>
            <div class="mr-foot">{{ row.tip }}</div>
          </div>

          <a-divider :margin="14" />
          <div class="kv">
            <span>平均执行时长</span>
            <b>{{ formatMs(sla.avgDurationMs) }}</b>
          </div>
          <div class="kv">
            <span>P95 执行时长</span>
            <b>{{ formatMs(sla.p95DurationMs) }}</b>
          </div>
          <div class="kv">
            <span>MCP 调用</span>
            <b>{{ sla.mcpCalls }} 次 · 成功率 {{ sla.mcpSuccessRate }}%</b>
          </div>
          <div class="kv">
            <span>运行中 / 排队</span>
            <b>{{ sla.runningRuns }} / {{ sla.waitingRuns }}</b>
          </div>
        </div>
      </div>

      <!-- 前端异常监控 -->
      <div class="panel">
        <div class="panel-h">
          <b>前端异常监控</b>
          <span class="chip" :class="events.length ? 'danger' : 'success'">
            {{ events.length ? `${events.length} 条` : '暂无异常' }}
          </span>
        </div>
        <div class="panel-b tight">
          <a-empty v-if="!events.length" description="最近没有采集到前端异常" />
          <div v-for="(ev, i) in events.slice(0, 6)" :key="i" class="event">
            <div class="ev-head">
              <span class="chip danger">{{ ev.type }}</span>
              <span class="ev-time">{{ ev.time }}</span>
            </div>
            <div class="ev-msg">{{ ev.message }}</div>
            <div class="ev-url">{{ ev.url }}</div>
          </div>
        </div>
      </div>
    </div>

    <!-- 管理入口 -->
    <div class="panel mt16">
      <div class="panel-h">
        <b>管理入口</b>
        <span class="chip">{{ entries.length }} 个模块</span>
      </div>
      <div class="panel-b">
        <div class="entries">
          <button v-for="e in entries" :key="e.path" class="entry" @click="router.push(e.path)">
            <span class="e-icon"><component :is="e.icon" /></span>
            <span class="e-body">
              <b>{{ e.title }}</b>
              <small>{{ e.desc }}</small>
            </span>
            <span class="e-badge" :class="e.tone">{{ e.badge }}</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, type PlatformMetrics, type SlaMetrics } from '@/api'

const router = useRouter()

const loading = ref(false)
const health = ref<'ok' | 'degraded' | 'down'>('ok')
const healthDesc = ref('')
const latencyMs = ref(0)

const emptySla: SlaMetrics = {
  totalRuns: 0, successRuns: 0, failedRuns: 0, runningRuns: 0, waitingRuns: 0,
  successRate: 0, avgDurationMs: 0, p95DurationMs: 0, mcpCalls: 0, mcpSuccessRate: 0, topWorkflows: []
}
const emptyMetrics: PlatformMetrics = {
  totalRuns: 0, successRate: 0, avgDurationMs: 0, p95DurationMs: 0, activeUsers: 0,
  agentsOnline: 0, agentsTotal: 0, workflowsOnline: 0, workflowsTotal: 0,
  mcpOnline: 0, mcpTotal: 0, pendingHitl: 0, openRisks: 0
}
const sla = ref<SlaMetrics>({ ...emptySla })
const metrics = ref<PlatformMetrics>({ ...emptyMetrics })
const userTotal = ref(0)
const tenantTotal = ref(0)
const events = ref<{ type: string; message: string; url: string; time: string }[]>([])

const healthText = computed(() =>
  health.value === 'ok' ? '正常' : health.value === 'degraded' ? '部分异常' : '不可用')
const healthTone = computed(() =>
  health.value === 'ok' ? 'success' : health.value === 'degraded' ? 'warning' : 'danger')
const healthColor = computed(() =>
  health.value === 'ok' ? 'var(--success)' : health.value === 'degraded' ? 'var(--warning)' : 'var(--danger)')
const pendingTotal = computed(() => metrics.value.pendingHitl + metrics.value.openRisks)

const assets = computed(() => [
  { label: '智能体', online: metrics.value.agentsOnline, total: metrics.value.agentsTotal, color: 'var(--brand)', tip: '已发布并可被调度的智能体' },
  { label: '工作流', online: metrics.value.workflowsOnline, total: metrics.value.workflowsTotal, color: 'var(--purple)', tip: '已上线可运行的编排流程' },
  { label: 'MCP 服务', online: metrics.value.mcpOnline, total: metrics.value.mcpTotal, color: 'var(--cyan)', tip: '已上架可被智能体调用的服务' }
])

const entries = computed(() => [
  { path: '/system/tenants', title: '租户管理', desc: '开通租户、配额与状态', icon: 'icon-apps', badge: `${tenantTotal.value} 个`, tone: 'primary' },
  { path: '/system/users', title: '用户管理', desc: '账号、部门与启停', icon: 'icon-user', badge: `${userTotal.value} 人`, tone: 'success' },
  { path: '/system/roles', title: '角色管理', desc: '角色定义与授权范围', icon: 'icon-safe', badge: '权限', tone: '' },
  { path: '/system/permissions', title: '权限管理', desc: '功能权限点与分配', icon: 'icon-lock', badge: '权限', tone: '' },
  { path: '/system/menus', title: '菜单管理', desc: '导航结构与可见性', icon: 'icon-menu', badge: '导航', tone: 'cyan' },
  { path: '/system/dict', title: '字典管理', desc: '枚举值与业务字典', icon: 'icon-book', badge: '配置', tone: '' },
  { path: '/system/models', title: '模型管理', desc: '大模型接入与参数配置', icon: 'icon-cloud', badge: '配置', tone: '' },
  { path: '/system/settings', title: '系统设置', desc: '平台参数与品牌', icon: 'icon-settings', badge: '配置', tone: 'warning' }
])

function ratio(online: number, total: number) {
  if (!total) return 0
  return Math.round((online / total) * 100)
}

function formatMs(ms: number) {
  if (!ms) return '0 ms'
  return ms >= 1000 ? `${(ms / 1000).toFixed(1)} s` : `${Math.round(ms)} ms`
}

/**
 * 加载总览数据。
 *
 * 健康判定以「关键接口是否真的返回」为准：全部成功为正常，指标接口失败但
 * 基础接口可用判为部分异常，全部失败判为不可用——避免只显示一个绿色徽章掩盖故障。
 */
async function load() {
  loading.value = true
  const started = performance.now()
  const results = await Promise.allSettled([
    api.metrics(),
    api.sla(),
    api.listUsers(),
    api.listTenants(),
    api.monitorEvents()
  ])
  latencyMs.value = Math.round(performance.now() - started)

  const [m, s, users, tenants, evts] = results
  if (m.status === 'fulfilled') metrics.value = m.value
  if (s.status === 'fulfilled') sla.value = s.value
  if (users.status === 'fulfilled') userTotal.value = users.value.length
  if (tenants.status === 'fulfilled') tenantTotal.value = tenants.value.length
  if (evts.status === 'fulfilled') events.value = evts.value ?? []

  const failed = results.filter(r => r.status === 'rejected').length
  if (failed === 0) {
    health.value = 'ok'
    healthDesc.value = ''
  } else if (failed < results.length) {
    health.value = 'degraded'
    healthDesc.value = `${failed} 个接口调用失败，部分指标可能不准确`
  } else {
    health.value = 'down'
    healthDesc.value = '后端服务不可达，请检查服务状态'
  }
  loading.value = false
}

let timer: number | undefined
onMounted(() => {
  load()
  // 运行状态类页面保持轻量自动刷新，离开页面立即停止，避免后台持续打接口
  timer = window.setInterval(load, 30_000)
})
onUnmounted(() => window.clearInterval(timer))
</script>

<style scoped>
.grid2 {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: 16px;
}
@media (max-width: 1180px) {
  .grid2 { grid-template-columns: minmax(0, 1fr); }
  .stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}

.metric-row { margin-bottom: 14px; }
.metric-row:last-of-type { margin-bottom: 0; }
.mr-head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 6px; }
.mr-label { font-size: 13px; color: var(--ink-2); }
.mr-val { font-size: 15px; font-weight: 600; font-variant-numeric: tabular-nums; }
.mr-val small { font-size: 12px; font-weight: 400; color: var(--ink-3); }
.bar { height: 6px; border-radius: 6px; background: var(--line-2); overflow: hidden; }
.bar i { display: block; height: 100%; border-radius: 6px; transition: width .4s ease; }
.mr-foot { margin-top: 5px; font-size: 11.5px; color: var(--ink-3); }

.kv {
  display: flex; align-items: center; justify-content: space-between;
  padding: 7px 0; font-size: 12.5px; color: var(--ink-3);
}
.kv b { color: var(--ink-1); font-weight: 600; }

.event { padding: 9px 4px; border-bottom: 1px dashed var(--line-2); }
.event:last-child { border-bottom: none; }
.ev-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.ev-time { font-size: 11.5px; color: var(--ink-3); }
.ev-msg { margin-top: 5px; font-size: 12.5px; color: var(--ink-1); word-break: break-all; }
.ev-url { margin-top: 3px; font-size: 11.5px; color: var(--ink-3); word-break: break-all; }

.entries {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(232px, 1fr));
  gap: 10px;
}
.entry {
  display: flex; align-items: center; gap: 11px;
  padding: 12px 13px; text-align: left; cursor: pointer;
  background: var(--panel-bg); border: 1px solid var(--line);
  border-radius: var(--radius); transition: border-color .15s, transform .15s;
}
.entry:hover { border-color: var(--brand); transform: translateY(-1px); }
.e-icon {
  width: 32px; height: 32px; flex: none; border-radius: 9px;
  display: flex; align-items: center; justify-content: center;
  background: var(--brand-bg); color: var(--brand); font-size: 16px;
}
.e-body { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.e-body b { font-size: 13px; }
.e-body small { font-size: 11.5px; color: var(--ink-3); }
.e-badge { flex: none; font-size: 11.5px; color: var(--ink-3); }
.e-badge.primary { color: var(--brand); }
.e-badge.success { color: var(--success); }
.e-badge.warning { color: var(--warning); }
.e-badge.cyan { color: var(--cyan); }
.stat-card .d.warn { color: var(--warning); }
</style>
