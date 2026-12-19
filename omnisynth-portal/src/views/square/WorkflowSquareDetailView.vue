<template>
  <!--
    工作流广场详情（P2-G / P2-A）
    页面职责：展示流程 DSL、版本与运行指标，并支持「订阅」和「发起真实执行」。
    用户场景：业务用户从广场发现流程 → 查看节点与责任人 → 发起执行 → 在 HITL 节点人工确认 → 查看结果。
    数据来源：runtime.getWorkflowSquare / runWorkflow / resumeExecution / cancelExecution。
  -->
  <div v-if="loading" class="panel loading-wrap">
    <a-spin :size="26" />
    <span class="muted">正在加载工作流详情…</span>
  </div>

  <div v-else-if="!detail" class="panel empty-box mt16">
    <icon-exclamation-circle :size="26" />
    <div class="mt8">未找到该工作流，或二期后端服务尚未启动。</div>
    <a-button class="mt12" @click="router.push('/square')">返回广场</a-button>
  </div>

  <div v-else class="wf-detail">
    <div class="page-head">
      <div class="row gap8 wrap">
        <a-button size="small" @click="router.push('/square')">
          <template #icon><icon-left /></template>返回广场
        </a-button>
        <h1>{{ detail.card.name }}</h1>
        <span class="chip primary">{{ detail.card.version }}</span>
        <span class="chip" :class="statusClass(detail.card.status)">{{ detail.card.status }}</span>
        <span v-if="detail.card.hitl" class="chip danger">人工确认</span>
      </div>
      <div class="acts">
        <a-button v-if="detail.card.subscribed" @click="toggleSubscribe">
          <template #icon><icon-star-fill style="color:#ffb400" /></template>已订阅
        </a-button>
        <a-button v-else @click="toggleSubscribe">
          <template #icon><icon-star /></template>订阅
        </a-button>
        <a-button :loading="cloning" @click="cloneIt">
          <template #icon><icon-copy /></template>复制为草稿
        </a-button>
      </div>
    </div>

    <div class="detail-grid">
      <!-- 左侧：流程概览、节点清单与版本链 -->
      <div class="col">
        <div class="panel">
          <div class="panel-h"><b>流程概览</b></div>
          <div class="panel-b">
            <p class="desc">{{ detail.card.description }}</p>
            <div class="kv-grid">
              <div><span>业务域</span><b>{{ detail.card.domain }}</b></div>
              <div><span>责任人</span><b>{{ detail.card.owner }}</b></div>
              <div><span>触发方式</span><b>{{ detail.card.trigger }}</b></div>
              <div><span>节点 / 连线</span><b>{{ detail.card.nodeCount }} / {{ detail.card.edgeCount }}</b></div>
              <div><span>运行次数</span><b class="mono">{{ detail.card.runs.toLocaleString() }}</b></div>
              <div><span>成功率</span><b class="mono">{{ detail.card.successRate }}%</b></div>
              <div><span>平均耗时</span><b class="mono">{{ detail.card.avgCostMs }}ms</b></div>
              <div><span>更新时间</span><b>{{ detail.card.updatedAt }}</b></div>
            </div>
          </div>
        </div>

        <div class="panel mt16">
          <div class="panel-h">
            <b>节点清单</b>
            <span class="small muted">按拓扑顺序展示</span>
          </div>
          <div class="panel-b">
            <div v-for="(node, i) in detail.nodes" :key="node.id" class="node-row">
              <span class="node-seq">{{ i + 1 }}</span>
              <span class="node-type" :style="nodeStyle(node.type)">{{ kindLabel(node.type) }}</span>
              <span class="flex1">{{ node.label }}</span>
              <span class="small muted mono">{{ node.id }}</span>
            </div>
          </div>
        </div>

        <div class="panel mt16">
          <div class="panel-h"><b>版本历史</b></div>
          <div class="panel-b">
            <div v-if="!detail.versions.length" class="small muted">暂无版本记录</div>
            <div v-for="v in detail.versions" :key="v.version + v.savedAt" class="ver-row">
              <b>{{ v.version }}</b>
              <span class="small muted">{{ v.savedAt }} · {{ v.operator }}</span>
              <span class="small muted">{{ v.note }}</span>
            </div>
          </div>
        </div>

        <!-- 评价（T-M12-02）：工作流与智能体共用同一套评分评论能力 -->
        <div class="panel mt16">
          <div class="panel-b">
            <RatingCommentPanel
              subject-type="WORKFLOW"
              :subject-id="detail.card.id"
              :is-owner="detail.card.owner === user.name"
            />
          </div>
        </div>
      </div>

      <!-- 右侧：发起执行与实时进度 -->
      <div class="col">
        <div class="panel">
          <div class="panel-h">
            <b>发起执行</b>
            <span class="small muted">运行引擎 P2-A</span>
          </div>
          <div class="panel-b">
            <div class="small muted mb8">入参（JSON，可选）</div>
            <a-textarea v-model="inputText" :rows="4" class="mono" placeholder='{"meetingId":"M-2026-1207"}' />
            <a-button class="mt12" type="primary" long :loading="starting" @click="startRun">
              <template #icon><icon-play-arrow /></template>发起执行
            </a-button>
          </div>
        </div>

        <div v-if="execution" class="panel mt16">
          <div class="panel-h">
            <b>执行进度</b>
            <span class="chip" :class="execChipClass(execution.status)">{{ execution.statusText }}</span>
          </div>
          <div class="panel-b">
            <a-progress :percent="execution.progress / 100" :show-text="false" size="small" />
            <div class="small muted mt8">
              执行 ID <span class="mono">{{ execution.id }}</span> · 发起人 {{ execution.initiator }}
              · {{ execution.startedAt }}
            </div>
            <div v-if="execution.errorMessage" class="run-error small">{{ execution.errorMessage }}</div>

            <div class="run-nodes mt12">
              <div v-for="n in execution.nodes" :key="n.nodeId" class="run-node">
                <span class="st-dot" :class="dotClass(n.status)"></span>
                <span class="flex1">{{ n.label }}</span>
                <span class="small muted mono">{{ n.durationMs }}ms</span>
                <span class="small" :class="runTextClass(n.status)">{{ nodeStatusText(n.status) }}</span>
              </div>
            </div>

            <!-- HITL：待确认时必须人工处理，未确认不推进下游 -->
            <div v-if="execution.status === 'WAITING_HITL' && execution.hitl" class="hitl-box">
              <div class="row between">
                <b>{{ execution.hitl.title }}</b>
                <span class="chip danger">风险 {{ execution.hitl.risk }}</span>
              </div>
              <div class="small muted mt8">截止 {{ execution.hitl.deadline }}</div>
              <div class="payload mono small">{{ execution.hitl.payload }}</div>
              <a-textarea v-model="hitlOpinion" :rows="2" placeholder="确认意见（写入审计日志）" />
              <div class="row gap8 mt8" style="justify-content: flex-end">
                <a-button size="small" status="danger" :loading="deciding" @click="decide(false)">驳回并终止</a-button>
                <a-button size="small" type="primary" :loading="deciding" @click="decide(true)">确认通过并继续</a-button>
              </div>
            </div>

            <div class="row gap8 mt12">
              <a-button
                v-if="execution.status === 'RUNNING' || execution.status === 'WAITING_HITL'"
                size="small"
                status="danger"
                @click="cancelRun"
              >取消执行</a-button>
              <a-button size="small" @click="refreshExecution">刷新状态</a-button>
            </div>
          </div>
        </div>

        <div v-else class="panel mt16 empty-box small muted">
          <icon-thunderbolt :size="22" />
          <div class="mt8">发起执行后，这里会实时展示节点进度与人工确认入口</div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 工作流广场详情页。
 *
 * 关键设计：
 * - 加载失败不抛异常，而是展示「未找到/后端未启动」引导，避免白屏；
 * - 执行进度优先走 SSE，断线自动降级为 1.2 秒轮询；
 * - HITL 确认与取消都直接调用运行引擎，操作结果回写页面并落到审计日志。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconCopy, IconExclamationCircle, IconLeft, IconPlayArrow, IconStar, IconStarFill, IconThunderbolt
} from '@arco-design/web-vue/es/icon'
import type { ExecutionStatus, ExecutionView, FlowNodeKind, NodeRunStatus, WorkflowDetail } from '@/types'
import { openExecutionStream, runtime, runtimeAvailable } from '@/api/runtime'
import { useUserStore } from '@/stores/user'
import RatingCommentPanel from '@/components/square/RatingCommentPanel.vue'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

const loading = ref(true)
const detail = ref<WorkflowDetail | null>(null)
const inputText = ref('{}')
const starting = ref(false)
const deciding = ref(false)
const hitlOpinion = ref('')
const execution = ref<ExecutionView | null>(null)

let closeStream: (() => void) | null = null
let pollTimer: number | null = null

/** 节点类型文案与配色，与编辑器保持一致 */
const NODE_LABEL: Record<FlowNodeKind, string> = {
  trigger: '触发器', agent: '智能体', model: '大模型', tool: '工具',
  knowledge: '知识检索', control: '控制', hitl: '人工确认', output: '输出'
}
const NODE_COLOR: Record<FlowNodeKind, string> = {
  trigger: '#4e5969', agent: '#165DFF', model: '#722ED1', tool: '#FF7D00',
  knowledge: '#7CB305', control: '#00B42A', hitl: '#F53F3F', output: '#13C2C2'
}

const statusClass = (status: string) =>
  status === '已上线' ? 'success' : status === '灰度中' ? 'warning' : status === '待审核' ? 'primary' : ''
const kindLabel = (type: FlowNodeKind) => NODE_LABEL[type] || type
const nodeStyle = (type: FlowNodeKind) => ({ color: NODE_COLOR[type] || '#4e5969', borderColor: NODE_COLOR[type] || '#c9cdd4' })
const execChipClass = (status: ExecutionStatus) =>
  status === 'SUCCESS' ? 'success' : status === 'WAITING_HITL' ? 'warning' : status === 'FAILED' ? 'danger' : 'primary'
const dotClass = (status: NodeRunStatus) =>
  status === 'RUNNING' ? 'running' : status === 'SUCCESS' ? 'success' : status === 'WAITING' ? 'waiting'
    : status === 'FAILED' ? 'error' : ''
const runTextClass = (status: NodeRunStatus) =>
  status === 'SUCCESS' ? 'success-text' : status === 'FAILED' ? 'danger-text' : status === 'WAITING' ? 'warning-text' : ''
const nodeStatusText = (status: NodeRunStatus) => ({
  PENDING: '待运行', RUNNING: '运行中', SUCCESS: '成功', WAITING: '待确认', FAILED: '失败', SKIPPED: '已跳过'
} as Record<NodeRunStatus, string>)[status]

async function load() {
  loading.value = true
  try {
    if (!(await runtimeAvailable())) {
      detail.value = null
      return
    }
    detail.value = await runtime.getWorkflowSquare(String(route.params.id ?? ''))
  } catch {
    detail.value = null
  } finally {
    loading.value = false
  }
}

/** 订阅 / 取消订阅 */
async function toggleSubscribe() {
  if (!detail.value) return
  try {
    const result = await runtime.toggleWorkflowSubscription(detail.value.card.id, !detail.value.card.subscribed)
    detail.value.card = { ...detail.value.card, subscribed: result.subscribed }
    Message.success(result.subscribed ? '已订阅，动态将推送提醒' : '已取消订阅')
  } catch (error) {
    Message.error((error as Error).message || '订阅操作失败')
  }
}

/** 一键复制（T-M12-05）：复制为草稿并进入创建中心继续编排 */
const cloning = ref(false)
async function cloneIt() {
  if (!detail.value) return
  cloning.value = true
  try {
    const result = await runtime.cloneSubject('WORKFLOW', detail.value.card.id)
    Message.success(`已复制为草稿「${result.name}」，${result.credit}`)
    router.push(`/create/workflows/${result.id}`)
  } catch (error) {
    Message.error((error as Error).message || '复制失败')
  } finally {
    cloning.value = false
  }
}

/** 发起执行：解析 JSON 入参后提交运行引擎 */
async function startRun() {
  if (!detail.value) return
  let input: Record<string, unknown> = {}
  try {
    const parsed = inputText.value.trim() ? JSON.parse(inputText.value) : {}
    if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
      throw new Error('入参必须是 JSON 对象')
    }
    input = parsed as Record<string, unknown>
  } catch (error) {
    Message.warning(`入参解析失败：${(error as Error).message}`)
    return
  }

  starting.value = true
  try {
    const created = await runtime.runWorkflow(detail.value.card.id, input)
    applyExecution(created)
    watch(created.id)
    Message.success('已提交运行引擎')
  } catch (error) {
    Message.error((error as Error).message || '发起执行失败')
  } finally {
    starting.value = false
  }
}

/** 订阅 SSE 并启动轮询兜底 */
function watch(id: string) {
  closeStream?.()
  closeStream = openExecutionStream(id, {
    onSnapshot: ex => applyExecution(ex),
    onHitl: () => { void refreshExecution() },
    onDone: ex => applyExecution(ex)
  })
  if (pollTimer !== null) window.clearInterval(pollTimer)
  pollTimer = window.setInterval(async () => {
    try {
      const latest = await runtime.getExecution(id)
      applyExecution(latest)
      if (['SUCCESS', 'FAILED', 'CANCELLED'].includes(latest.status) && pollTimer !== null) {
        window.clearInterval(pollTimer)
        pollTimer = null
      }
    } catch {
      // 忽略单次失败
    }
  }, 1200)
}

function applyExecution(ex: ExecutionView) {
  execution.value = ex
  if (ex.status === 'SUCCESS') Message.success('执行完成')
  if (ex.status === 'FAILED') Message.error(ex.errorMessage || '执行失败')
}

async function refreshExecution() {
  if (!execution.value) return
  try {
    applyExecution(await runtime.getExecution(execution.value.id))
  } catch (error) {
    Message.error((error as Error).message || '刷新失败')
  }
}

/** 人工确认：通过继续，驳回终止 */
async function decide(approved: boolean) {
  if (!execution.value) return
  deciding.value = true
  try {
    applyExecution(await runtime.resumeExecution(execution.value.id, approved, hitlOpinion.value.trim()))
    hitlOpinion.value = ''
    Message.success(approved ? '已确认，流程继续执行' : '已驳回，流程终止')
  } catch (error) {
    Message.error((error as Error).message || '确认提交失败')
  } finally {
    deciding.value = false
  }
}

async function cancelRun() {
  if (!execution.value) return
  try {
    applyExecution(await runtime.cancelExecution(execution.value.id))
    Message.info('已取消执行')
  } catch (error) {
    Message.error((error as Error).message || '取消失败')
  }
}

function cleanup() {
  closeStream?.()
  closeStream = null
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

onMounted(load)
onBeforeUnmount(cleanup)
</script>

<style scoped>
.loading-wrap { height: 300px; display: flex; align-items: center; justify-content: center; gap: 10px; }
.page-head h1 { font-size: 20px; margin: 0; }
.detail-grid { display: grid; grid-template-columns: minmax(0, 1.35fr) minmax(320px, 1fr); gap: 16px; align-items: start; }
.col { display: flex; flex-direction: column; }
.desc { font-size: 12.5px; color: var(--ink-2); line-height: 1.7; margin: 0 0 10px; }
.kv-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px 14px; }
.kv-grid > div { display: flex; justify-content: space-between; font-size: 12px; padding: 6px 8px; background: var(--fill-1); border-radius: 6px; }
.kv-grid span { color: var(--ink-3); }
.kv-grid b { color: var(--ink-1); font-weight: 600; }
.node-row { display: flex; align-items: center; gap: 8px; padding: 7px 4px; border-bottom: 1px dashed var(--line-2); font-size: 12.5px; }
.node-row:last-child { border-bottom: none; }
.node-seq { width: 20px; height: 20px; flex: 0 0 20px; border-radius: 6px; background: var(--fill-2); color: var(--ink-3); font-size: 11px; display: flex; align-items: center; justify-content: center; }
.node-type { font-size: 11px; padding: 1px 7px; border: 1px solid; border-radius: 10px; }
.ver-row { display: flex; flex-direction: column; gap: 2px; padding: 8px 0; border-bottom: 1px dashed var(--line-2); font-size: 12.5px; }
.ver-row:last-child { border-bottom: none; }
.run-nodes { display: flex; flex-direction: column; gap: 6px; }
.run-node { display: flex; align-items: center; gap: 8px; padding: 6px 8px; background: var(--fill-1); border-radius: 7px; font-size: 12.5px; }
.st-dot { width: 8px; height: 8px; border-radius: 50%; background: var(--ink-3); flex: 0 0 8px; }
.st-dot.running { background: #165dff; animation: pulse 1s ease-in-out infinite; }
.st-dot.success { background: #00b42a; }
.st-dot.waiting { background: #ff7d00; }
.st-dot.error { background: #f53f3f; }
@keyframes pulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.35; } }
.hitl-box { margin-top: 12px; padding: 12px; border: 1px solid rgba(245, 63, 63, 0.3); background: var(--danger-bg); border-radius: 9px; }
.payload { margin: 10px 0; max-height: 130px; overflow: auto; white-space: pre-wrap; word-break: break-all; background: var(--panel-bg); border: 1px solid var(--line-2); border-radius: 6px; padding: 8px; }
.run-error { color: var(--danger); background: var(--danger-bg); border-radius: 6px; padding: 7px 9px; margin-top: 10px; }
.success-text { color: var(--success); }
.danger-text { color: var(--danger); }
.warning-text { color: var(--warning); }
@media (max-width: 1200px) { .detail-grid { grid-template-columns: 1fr; } }
</style>
