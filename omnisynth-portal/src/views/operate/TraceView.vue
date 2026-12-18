<!--
  全链路追踪（T-M10-03）
  ==================================================================
  用户场景：任务或工作流跑偏时，按「执行 → 步骤时间轴 → 单步输入输出」逐层下钻，
            定位是哪一次模型 / 工具 / 知识 / 交付调用出的问题，以及各步耗时与 Token。
  数据来源：observe.runs / observe.detail / observe.cost / observe.subscriptions，
            全部取自后端 os_execution + os_execution_node，不新建 trace 表、不伪造数据。
  关键交互：维度与状态过滤、选择执行、时间轴折叠展开单步输入输出、成本归因看板、告警订阅。
-->
<template>
  <div class="trace">
    <div class="page-head">
      <div>
        <h1>全链路追踪</h1>
        <p class="muted small">
          任务与工作流共用同一份执行记录：每一步的模型、工具、知识检索与交付调用都挂在同一条节点行上，
          展开即可看到该步的入参、出参与失败原因。
        </p>
      </div>
      <div class="acts">
        <a-button @click="reload">
          <template #icon><icon-refresh /></template>
          刷新
        </a-button>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab" type="line">
      <!-- 执行追踪 -->
      <a-tab-pane key="runs" title="执行追踪">
        <div class="filters">
          <a-radio-group v-model="kindFilter" type="button" size="small" @change="loadRuns">
            <a-radio value="">全部</a-radio>
            <a-radio value="task">任务</a-radio>
            <a-radio value="workflow">工作流</a-radio>
          </a-radio-group>
          <a-select
            v-model="statusFilter"
            size="small"
            style="width: 150px"
            allow-clear
            placeholder="全部状态"
            @change="loadRuns"
          >
            <a-option value="SUCCESS">成功</a-option>
            <a-option value="FAILED">失败</a-option>
            <a-option value="RUNNING">运行中</a-option>
            <a-option value="WAITING_HITL">待确认</a-option>
            <a-option value="CANCELLED">已取消</a-option>
          </a-select>
          <span class="small muted">共 {{ runs.length }} 条执行</span>
        </div>

        <div class="split">
          <!-- 左：执行列表 -->
          <div class="panel list">
            <div class="panel-h"><b>执行记录</b><span class="small muted">按开始时间倒序</span></div>
            <a-empty v-if="!loading && !runs.length" description="暂无执行记录" />
            <div
              v-for="run in runs"
              :key="run.id"
              :class="['run-item', { active: run.id === current?.id }]"
              @click="selectRun(run.id)"
            >
              <div class="run-top">
                <b class="ellipsis">{{ run.name || run.id }}</b>
                <a-tag :color="statusColor(run.status)" size="small">{{ statusText(run.status) }}</a-tag>
              </div>
              <div class="run-meta small muted">
                <span>{{ run.kind === 'task' ? '任务' : '工作流' }}</span>
                <span>·</span>
                <span>{{ run.startedAt || '未开始' }}</span>
                <span v-if="run.totalTokens">· {{ run.totalTokens }} tokens</span>
              </div>
            </div>
          </div>

          <!-- 右：步骤时间轴 -->
          <div class="panel detail">
            <a-empty v-if="!current" description="从左侧选择一条执行，查看它的调用树" />
            <template v-else>
              <div class="panel-h">
                <b>{{ current.name || current.id }}</b>
                <span class="small muted">
                  {{ current.durationMs }} ms · {{ current.totalTokens }} tokens ·
                  发起人 {{ current.userId || '—' }} · 租户 {{ current.tenantId || '—' }}
                </span>
              </div>
              <a-empty v-if="!current.steps.length" description="该执行没有步骤明细" />
              <a-timeline v-else>
                <a-timeline-item
                  v-for="step in current.steps"
                  :key="step.stepId"
                  :dot-color="dotColor(step.status)"
                >
                  <div class="step">
                    <div class="step-head" @click="toggle(step.stepId)">
                      <a-tag size="small" :color="typeColor(step.type)">{{ typeText(step.type) }}</a-tag>
                      <b>{{ step.label || step.stepId }}</b>
                      <span v-if="step.target" class="mono small muted">{{ step.target }}</span>
                      <span class="grow"></span>
                      <span class="mono small muted">{{ step.latencyMs }} ms</span>
                      <span v-if="step.promptTokens || step.completionTokens" class="mono small muted">
                        {{ step.promptTokens }} / {{ step.completionTokens }} tokens
                      </span>
                      <a-tag size="small" :color="statusColor(step.status)">{{ statusText(step.status) }}</a-tag>
                    </div>
                    <div v-if="expanded.has(step.stepId)" class="io">
                      <div v-if="step.traceId" class="io-row">
                        <label>调用链</label><span class="mono">{{ step.traceId }}</span>
                      </div>
                      <div class="io-row">
                        <label>输入</label>
                        <pre class="mono">{{ pretty(step.input) }}</pre>
                      </div>
                      <div class="io-row">
                        <label>输出</label>
                        <pre class="mono">{{ pretty(step.output) }}</pre>
                      </div>
                      <div v-if="step.error" class="io-row">
                        <label>错误</label>
                        <pre class="mono error">{{ step.error }}</pre>
                      </div>
                    </div>
                  </div>
                </a-timeline-item>
              </a-timeline>
            </template>
          </div>
        </div>
      </a-tab-pane>

      <!-- 成本归因 -->
      <a-tab-pane key="cost" title="成本归因">
        <div class="filters">
          <a-radio-group v-model="costDimension" type="button" size="small" @change="loadCost">
            <a-radio value="tenant">按租户</a-radio>
            <a-radio value="user">按用户</a-radio>
            <a-radio value="agent">按智能体</a-radio>
            <a-radio value="task">按任务</a-radio>
          </a-radio-group>
          <a-input v-model="costPeriod" size="small" style="width: 140px" placeholder="账期 yyyy-MM" @change="loadCost" />
          <span class="small muted">合计 {{ cost?.totalTokens ?? 0 }} tokens · {{ cost?.totalCalls ?? 0 }} 次调用</span>
        </div>
        <div class="panel">
          <div class="panel-h"><b>账期归因明细</b><span class="small muted">{{ cost?.period }}</span></div>
          <a-empty v-if="!cost?.rows.length" description="该账期暂无 Token 消耗" />
          <a-table v-else :data="cost.rows" :pagination="false" row-key="dimensionId">
            <template #columns>
              <a-table-column title="归因对象" data-index="dimensionId">
                <template #cell="{ record }"><span class="mono">{{ record.dimensionId }}</span></template>
              </a-table-column>
              <a-table-column title="调用次数" :width="140">
                <template #cell="{ record }"><span class="mono">{{ record.calls }}</span></template>
              </a-table-column>
              <a-table-column title="Token 消耗" :width="160">
                <template #cell="{ record }"><span class="mono">{{ record.tokens }}</span></template>
              </a-table-column>
              <a-table-column title="占比" :width="180">
                <template #cell="{ record }">
                  <a-progress
                    :percent="cost?.totalTokens ? record.tokens / cost.totalTokens : 0"
                    :show-text="false"
                    size="small"
                  />
                </template>
              </a-table-column>
            </template>
          </a-table>
          <p class="small muted tip">
            四个维度是同一批 Token 的不同切面，不是叠加计量：单个维度的合计就等于真实消耗。
          </p>
        </div>
      </a-tab-pane>

      <!-- 告警订阅 -->
      <a-tab-pane key="alerts" title="告警订阅">
        <div class="panel">
          <div class="panel-h"><b>可观测告警</b></div>
          <div v-for="item in subscriptions" :key="item.topic" class="sub-row">
            <div>
              <b>{{ item.description }}</b>
              <div class="small muted">主题：{{ item.topic }}</div>
            </div>
            <a-switch :model-value="item.subscribed" @change="toggleSubscription(item)" />
          </div>
          <p class="small muted tip">
            无人订阅时告警默认发全部管理员；订阅后只推给订阅人。告警走站内通知，可在右上角通知中心查看。
          </p>
        </div>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>

<script setup lang="ts">
/**
 * 全链路追踪页（T-M10-03 / T-M10-04 / T-M10-05）。
 *
 * 数据契约：一次执行 = 一条 os_execution + N 条 os_execution_node；
 * 节点行上的 traceType/traceTarget/promptTokens/traceMetaJson 由执行器在每一步收口前写入，
 * 因此本页不需要额外的 trace 接口聚合，也不存在「追踪数据与实际执行不一致」的问题。
 */
import { onMounted, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconRefresh } from '@arco-design/web-vue/es/icon'
import {
  observe, type CostSummary, type SubscriptionView, type TraceRun
} from '@/api/observe'

const activeTab = ref('runs')
const loading = ref(false)
const runs = ref<TraceRun[]>([])
const current = ref<TraceRun | null>(null)
const kindFilter = ref('')
const statusFilter = ref('')
/** 已展开的步骤：默认折叠，避免长执行把页面撑爆 */
const expanded = ref(new Set<string>())

const cost = ref<CostSummary | null>(null)
const costDimension = ref('tenant')
const costPeriod = ref('')
const subscriptions = ref<SubscriptionView[]>([])

onMounted(async () => {
  await Promise.all([loadRuns(), loadCost(), loadSubscriptions()])
})

async function loadRuns() {
  loading.value = true
  try {
    runs.value = await observe.runs({ kind: kindFilter.value, status: statusFilter.value })
    if (!current.value && runs.value.length) await selectRun(runs.value[0]!.id)
  } catch (error) {
    Message.error((error as Error).message)
    runs.value = []
  } finally {
    loading.value = false
  }
}

async function selectRun(id: string) {
  try {
    current.value = await observe.detail(id)
    expanded.value = new Set()
  } catch (error) {
    Message.error((error as Error).message)
  }
}

async function loadCost() {
  try {
    cost.value = await observe.cost(costPeriod.value || undefined, costDimension.value)
  } catch (error) {
    Message.error((error as Error).message)
  }
}

async function loadSubscriptions() {
  try {
    subscriptions.value = await observe.subscriptions()
  } catch {
    // 订阅是可选能力，拉取失败不影响追踪主流程
    subscriptions.value = []
  }
}

async function toggleSubscription(item: SubscriptionView) {
  try {
    const next = await observe.toggleSubscription(item.topic, !item.subscribed)
    item.subscribed = next.subscribed
    Message.success(next.subscribed ? '已订阅，配额告警会通知你' : '已退订')
  } catch (error) {
    Message.error((error as Error).message)
  }
}

function reload() {
  loadRuns()
  loadCost()
}

function toggle(stepId: string) {
  const next = new Set(expanded.value)
  if (next.has(stepId)) next.delete(stepId)
  else next.add(stepId)
  expanded.value = next
}

/** trace 明细是 JSON 文本，展开时格式化成可读缩进 */
function pretty(text: string | null): string {
  if (!text) return '—'
  try {
    return JSON.stringify(JSON.parse(text), null, 2)
  } catch {
    return text
  }
}

const STATUS_TEXT: Record<string, string> = {
  SUCCESS: '成功', FAILED: '失败', RUNNING: '运行中', WAITING_HITL: '待确认',
  CANCELLED: '已取消', SKIPPED: '已跳过', PENDING: '待执行', WAITING: '等待'
}

function statusText(status: string): string {
  return STATUS_TEXT[status] || status || '—'
}

function statusColor(status: string): string {
  if (status === 'SUCCESS') return 'green'
  if (status === 'FAILED') return 'red'
  if (status === 'RUNNING') return 'arcoblue'
  if (status === 'WAITING_HITL' || status === 'WAITING') return 'orange'
  return 'gray'
}

function dotColor(status: string): string {
  if (status === 'SUCCESS') return 'rgb(var(--green-6))'
  if (status === 'FAILED') return 'rgb(var(--red-6))'
  if (status === 'RUNNING') return 'rgb(var(--arcoblue-6))'
  return 'rgb(var(--gray-5))'
}

const TYPE_TEXT: Record<string, string> = {
  model: '模型', tool: '工具', skill: '技能', knowledge: '知识', deliver: '交付', control: '控制'
}

function typeText(type: string): string {
  return TYPE_TEXT[type] || type || '步骤'
}

function typeColor(type: string): string {
  if (type === 'model') return 'arcoblue'
  if (type === 'tool') return 'purple'
  if (type === 'knowledge') return 'cyan'
  if (type === 'deliver') return 'green'
  return 'gray'
}
</script>

<style scoped>
.trace { padding: 4px 0 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
.page-head h1 { font-size: 20px; margin: 0 0 6px; }
.page-head p { margin: 0; max-width: 760px; line-height: 1.6; }
.acts { display: flex; gap: 8px; }
.filters { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.panel-h { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.split { display: grid; grid-template-columns: 360px 1fr; gap: 12px; align-items: start; }
.list { max-height: 640px; overflow: auto; }
.run-item { padding: 10px 12px; border-radius: 6px; cursor: pointer; border: 1px solid transparent; }
.run-item + .run-item { margin-top: 6px; }
.run-item:hover { background: var(--color-fill-1); }
.run-item.active { background: var(--color-fill-2); border-color: rgb(var(--arcoblue-4)); }
.run-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.run-meta { display: flex; gap: 4px; margin-top: 4px; flex-wrap: wrap; }
.detail { min-height: 320px; }
.step-head { display: flex; align-items: center; gap: 8px; cursor: pointer; flex-wrap: wrap; }
.grow { flex: 1; }
.io { margin-top: 8px; display: flex; flex-direction: column; gap: 6px; }
.io-row { display: grid; grid-template-columns: 56px 1fr; gap: 8px; align-items: start; }
.io-row label { color: var(--color-text-3); font-size: 12px; line-height: 22px; }
.io-row pre { margin: 0; padding: 8px 10px; background: var(--color-fill-1); border-radius: 6px; max-height: 220px; overflow: auto; white-space: pre-wrap; word-break: break-all; font-size: 12px; }
.io-row pre.error { color: rgb(var(--red-6)); }
.sub-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 0; border-bottom: 1px solid var(--color-border-1); }
.tip { margin-top: 10px; }
.ellipsis { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.mono { font-family: var(--font-mono, ui-monospace, SFMono-Regular, Menlo, monospace); }
</style>
