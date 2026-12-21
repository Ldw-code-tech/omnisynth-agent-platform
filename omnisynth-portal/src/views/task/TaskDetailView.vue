<template>
  <div class="task-detail">
    <div class="page-head">
      <div class="head-left">
        <div>
          <h1>{{ task?.goal || '任务详情' }}</h1>
          <p class="sub">
            <span class="chip" :class="statusClass(task?.status)">
              {{ task?.statusText || '加载中' }}
            </span>
            <span class="chip" :class="planClass(task?.planStatus)">{{ planText(task?.planStatus) }}</span>
            <span v-if="streamState === 'open'" class="chip primary live">● 实时</span>
            <span v-else-if="streamState === 'closed'" class="chip">已结束</span>
            <span
              v-if="task?.agentId"
              class="chip agent-chip"
              title="查看关联智能体详情"
              @click="openAgent(task.agentId)"
            >
              关联智能体：{{ task.agentName || task.agentId }}
            </span>
            <span class="mono">{{ task?.id }}</span>
          </p>
        </div>
      </div>
      <div class="acts">
        <a-button @click="back">
          <template #icon><icon-arrow-left /></template>返回
        </a-button>
        <a-button :loading="loading" @click="reload()">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button v-if="canConfirm" type="primary" :loading="acting" @click="confirmPlan">确认计划</a-button>
        <a-button v-if="canStart" type="primary" :loading="acting" @click="startTask">开始执行</a-button>
        <a-button v-if="canRerun" :loading="acting" @click="openRerun">重跑阶段</a-button>
        <a-button v-if="canBranch" :loading="acting" @click="openBranch">派生分支</a-button>
        <a-button v-if="canCancel" status="danger" :loading="acting" @click="cancelTask">取消任务</a-button>
      </div>
    </div>

    <!-- 控制闸预算（T-M2-07）：执行中提前暴露步数 / Token / 超时三维占用，触顶前可介入 -->
    <div v-if="budget" class="budget-bar" :class="{ danger: budget.exhausted }">
      <span class="budget-label">执行预算</span>
      <span class="budget-item">
        步数 <b>{{ budget.usedSteps }} / {{ budget.maxSteps }}</b>
      </span>
      <span class="budget-item">
        Token <b>{{ budget.tokenBudget ? `${budget.usedTokens} / ${budget.tokenBudget}` : '未限' }}</b>
      </span>
      <span class="budget-item">
        耗时 <b>{{ budget.elapsedSeconds }}s / {{ budget.timeoutSeconds }}s</b>
      </span>
      <span v-if="budget.exhausted" class="budget-warn">已触顶：{{ budget.exhaustedReason || '超出执行预算' }}</span>
    </div>

    <!-- 人工确认卡片（T-M2-08）：高风险 / 外部发送动作必须人工放行 -->
    <div v-if="canDecideHitl" class="hitl-card">
      <div class="hitl-head">
        <span class="hitl-badge">需人工确认</span>
        <strong>{{ hitlStepTitle }}</strong>
      </div>
      <p class="hitl-reason">{{ hitlReason }}</p>
      <p class="hitl-tip">
        通过后该步骤记为已放行并从下一步继续；驳回则立即终止任务，下游步骤不再执行。
      </p>
      <a-input
        v-model="hitlOpinion"
        placeholder="填写确认意见（可选，驳回时建议说明原因）"
        allow-clear
      />
      <div class="hitl-acts">
        <a-button type="primary" :loading="acting" @click="decideHitl(true)">通过并继续</a-button>
        <a-button status="danger" :loading="acting" @click="decideHitl(false)">驳回并终止</a-button>
      </div>
    </div>

    <!-- 概览：进度 / 步骤 / 时间 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">执行进度</div>
        <div class="v">{{ task?.progress ?? 0 }}<small>%</small></div>
        <a-progress
          :percent="(task?.progress ?? 0) / 100"
          :show-text="false"
          size="small"
          :status="task?.status === 'FAILED' ? 'danger' : undefined"
        />
      </div>
      <div class="stat-card">
        <div class="k">步骤</div>
        <div class="v">{{ task?.finishedSteps ?? 0 }}<small>/ {{ task?.totalSteps ?? 0 }}</small></div>
        <div class="d" style="color: var(--ink-3)">{{ task?.currentNodeLabel || '尚未开始执行' }}</div>
      </div>
      <div class="stat-card">
        <div class="k">时间</div>
        <div class="v time">{{ task?.startedAt || '—' }}</div>
        <div class="d" style="color: var(--ink-3)">结束：{{ task?.finishedAt || '—' }}</div>
      </div>
    </div>

    <!-- 失败 / 停止原因：单独醒目展示，避免用户只看到红色状态却不知道原因 -->
    <a-alert v-if="task?.errorMessage || task?.stopReason" type="error" class="reason-alert">
      {{ task?.errorMessage || task?.stopReason }}
    </a-alert>

    <!-- 任务分支血缘（T-M2-12）：展示本任务派生出的子任务，点击可跳转查看 -->
    <div v-if="branches.length" class="panel branch-panel">
      <div class="panel-head">
        <b>派生分支（{{ branches.length }}）</b>
        <span class="tbl-sub">从本任务某一步分叉出的新任务，继承此前的计划与成果</span>
      </div>
      <div class="branch-list">
        <div v-for="b in branches" :key="b.taskId" class="branch-row" @click="openBranchTask(b.taskId)">
          <span class="chip" :class="statusClass(b.status)">{{ b.statusText }}</span>
          <span class="branch-title">{{ b.title || b.goal }}</span>
          <span class="branch-from">分叉点：第 {{ b.branchFromSeq }} 步</span>
          <span class="branch-time">{{ b.startedAt || '—' }}</span>
        </div>
      </div>
    </div>

    <!-- 阶段重跑（T-M2-11）：回滚目标阶段，任务回到已确认，再由用户手动启动 -->
    <a-modal v-model:visible="rerunVisible" title="重跑阶段" :ok-loading="acting" @ok="submitRerun">
      <p class="modal-tip">
        将所选阶段及其下游步骤回滚为待执行，任务回到「已确认」状态；
        点确定后需再点「开始执行」才真正重跑，产物同名文件会被覆盖。
      </p>
      <div class="modal-field">
        <span class="field-label">重跑起点</span>
        <a-select v-model="rerunStepId" placeholder="选择要重跑的步骤（默认第一个失败步骤）">
          <a-option v-for="step in task?.steps || []" :key="step.stepId" :value="step.stepId">
            {{ step.seq }}. {{ step.title }}<template v-if="step.phase"> · {{ step.phase }}</template>
          </a-option>
        </a-select>
      </div>
      <div class="modal-field">
        <span class="field-label">重跑原因</span>
        <a-input v-model="rerunReason" placeholder="填写重跑原因（写入审计，可选）" allow-clear />
      </div>
    </a-modal>

    <!-- 派生分支（T-M2-12）：从指定步骤分叉，新任务继承此前的步骤成果 -->
    <a-modal v-model:visible="branchVisible" title="派生分支" :ok-loading="acting" @ok="submitBranch">
      <p class="modal-tip">
        新任务会继承分叉点之前已成功的步骤成果与工作空间文件，
        之后的步骤可换一种思路继续推进，父任务不受影响。
      </p>
      <div class="modal-field">
        <span class="field-label">分叉点</span>
        <a-select v-model="branchFromSeq" placeholder="选择从第几步之后分叉（默认第一个未成功步骤）">
          <a-option v-for="step in branchOptions" :key="step.stepId" :value="step.seq">
            第 {{ step.seq }} 步 · {{ step.title }}
          </a-option>
        </a-select>
      </div>
      <div class="modal-field">
        <span class="field-label">分支标题</span>
        <a-input v-model="branchTitle" placeholder="填写分支标题（可选）" allow-clear />
      </div>
    </a-modal>

    <div class="layout">
      <!-- 左：步骤流 -->
      <div class="panel steps-panel">
        <div class="panel-head">
          <b>执行步骤</b>
          <span class="tbl-sub">{{ task?.summary || '暂无计划摘要' }}</span>
        </div>
        <div v-if="!task?.steps?.length" class="empty-box">尚无步骤，请先刷新或确认计划。</div>
        <div v-else class="steps">
          <div
            v-for="step in task.steps"
            :key="step.stepId"
            class="step"
            :class="stepClass(step.status)"
          >
            <div class="step-no">{{ step.seq }}</div>
            <div class="step-body">
              <div class="step-title">
                <b>{{ step.title }}</b>
                <span class="chip" :class="stepChip(step.status)">{{ step.statusText }}</span>
                <span class="chip">{{ typeText(step.stepType) }}</span>
                <span v-if="step.toolName" class="chip">{{ step.toolName }}</span>
                <span v-if="step.risky" class="chip danger">高风险</span>
                <span v-if="step.retryCount > 0" class="chip warning">重试 {{ step.retryCount }} 次</span>
                <span v-if="step.degraded" class="chip warning" :title="step.degradeReason || ''">
                  已降级{{ step.degradeSucceeded ? '成功' : '失败' }} · {{ typeText(step.degradeType) }}
                </span>
              </div>
              <div v-if="step.detail" class="step-detail">{{ step.detail }}</div>
              <div v-if="step.dependsOn?.length" class="step-deps">
                依赖：{{ step.dependsOn.join('、') }}
              </div>
              <div v-if="step.degraded" class="step-degrade">
                降级路径：{{ step.degradeReason }}
              </div>
              <div v-if="step.errorMessage" class="step-error">{{ step.errorMessage }}</div>
              <div v-if="step.artifacts?.length" class="step-artifacts">
                <div class="artifacts-label">产物（{{ step.artifacts.length }}）</div>
                <div v-for="file in step.artifacts" :key="file.path" class="artifact-row">
                  <icon-file class="artifact-icon" />
                  <span class="artifact-name">{{ file.fileName }}</span>
                  <span class="artifact-size">{{ formatSize(file.size) }}</span>
                  <a-link
                    v-if="canPreview(file.fileName)"
                    :href="taskApi.artifactContentUrl(taskId, file.path)"
                    target="_blank"
                  >预览</a-link>
                  <a-link :href="taskApi.artifactDownloadUrl(taskId, file.path)">下载</a-link>
                </div>
              </div>
              <div v-if="step.output" class="step-output">
                <a-collapse :bordered="false">
                  <a-collapse-item :header="`查看输出（${(step.output || '').length} 字）`">
                    <pre class="output-pre">{{ step.output }}</pre>
                  </a-collapse-item>
                </a-collapse>
              </div>
              <div class="step-meta">
                <span v-if="step.startedAt">开始 {{ step.startedAt }}</span>
                <span v-if="step.durationMs">耗时 {{ (step.durationMs / 1000).toFixed(1) }}s</span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <!-- 右：实时事件日志（SSE 推送的任务级说明） -->
      <div class="panel event-panel">
        <div class="panel-head">
          <b>事件流</b>
          <a-link @click="reconnect" v-if="streamState !== 'open'">重新连接</a-link>
        </div>
        <div v-if="!events.length" class="empty-box">暂无事件。开始执行后，这里会实时显示每一步的推进情况。</div>
        <div v-else class="event-list">
          <div v-for="(ev, i) in events" :key="i" class="event-row">
            <span class="ev-time">{{ ev.at }}</span>
            <span class="chip" :class="evClass(ev.type)">{{ ev.typeText }}</span>
            <span class="ev-text">{{ ev.reason }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 任务详情页（T-M2-06）。
 *
 * 三块能力：
 * 1. 计划预览与确认：DRAFT 状态必须先确认才能执行（后端也有 409 兜底）；
 * 2. 步骤流：SSE 订阅 /v1/tasks/{id}/events，snapshot 全量渲染，step 事件局部替换，
 *    task 事件更新任务级摘要，done 事件表示进入终态、不再重连；
 * 3. 操作：确认计划 / 开始执行 / 取消任务。
 *
 * 断线策略：只在前端主动关闭（切页）或收到 done 时停止重连；
 * 其它异常断开由 EventSource 自动重连，同时补一次 GET 详情兜底，避免漏事件。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconArrowLeft, IconFile, IconRefresh } from '@arco-design/web-vue/es/icon'
import { taskApi } from '@/api'
import type { TaskBranchView, TaskStepView, TaskView } from '@/api'

const route = useRoute()
const router = useRouter()

const taskId = computed(() => String(route.params.id || ''))
const task = ref<TaskView | null>(null)
const loading = ref(false)
const acting = ref(false)

/** 执行预算快照（T-M2-07），null 表示后端未返回（老任务 / 加载失败） */
const budget = ref<{
  maxSteps: number
  usedSteps: number
  tokenBudget: number
  usedTokens: number
  timeoutSeconds: number
  elapsedSeconds: number
  exhausted: boolean
  exhaustedReason: string | null
} | null>(null)

/** 跳转关联智能体详情（T-M3-01）：任务绑定了智能体时头部 chip 可点击 */
function openAgent(agentId: string) {
  router.push({ name: 'agent-detail', params: { id: agentId } })
}

/** 产物大小格式化（T-M2-10）：B / KB / MB，便于用户判断产物体量 */
function formatSize(bytes?: number | null) {
  const size = Number(bytes ?? 0)
  if (size <= 0) return '-'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(2)} MB`
}

/** 是否支持浏览器内联预览：Office 二进制（docx/xlsx/pptx）仅提供下载 */
function canPreview(fileName?: string | null) {
  const name = (fileName || '').toLowerCase()
  return !/\.(docx?|xlsx?|pptx?)$/.test(name)
}

/** 确认意见草稿（T-M2-08） */
const hitlOpinion = ref('')

/** 是否处于待人工确认状态：仅当任务停在 WAITING_HITL 且记录了挂起步骤 */
const canDecideHitl = computed(
  () => task.value?.status === 'WAITING_HITL' && !!task.value?.hitlStepId
)

/** 挂起步骤的标题与拦截原因：从步骤列表里按 stepId 反查 */
const hitlStep = computed(() =>
  task.value?.steps?.find((s: TaskStepView) => s.stepId === task.value?.hitlStepId)
)
const hitlStepTitle = computed(() => hitlStep.value?.title || task.value?.hitlStepId || '高风险步骤')
const hitlReason = computed(
  () => hitlStep.value?.errorMessage || task.value?.currentNodeLabel || '该步骤属高风险或外部发送动作，需要人工确认后继续'
)

/** SSE 连接状态：open 已连上 / closed 已结束 / idle 未连接 */
const streamState = ref<'idle' | 'open' | 'closed'>('idle')
let source: EventSource | null = null

/** 事件流日志：只保留最近 80 条，避免长时间执行把内存吃满 */
interface EventRow { at: string; type: string; typeText: string; reason: string }
const events = ref<EventRow[]>([])

const canConfirm = computed(() => task.value?.planStatus === 'DRAFT')
/**
 * 可启动：计划已确认、任务未在终态，且「还没有任何步骤跑完」。
 *
 * <p>不能简单地用 status === RUNNING 判否：后端创建任务时执行状态就是 RUNNING
 * （表示「任务还活着」，真正的执行闸门是 planStatus），若以此判否，按钮永远不出现，
 * 任务会一直卡在 0%。改为看 planStatus 与已完成步骤数：确认计划后 planStatus 为 CONFIRMED、
 * 点「开始执行」才变 EXECUTING；重复点击由后端 activeTasks 守卫拦下。</p>
 */
const canStart = computed(() => {
  const t = task.value
  if (!t || t.planStatus !== 'CONFIRMED') return false
  if (['SUCCESS', 'FAILED', 'CANCELLED'].includes(t.status)) return false
  return !(t.steps || []).some(s => s.status === 'SUCCESS' || s.status === 'SKIPPED')
})
const canCancel = computed(() =>
  !!task.value && !['SUCCESS', 'FAILED', 'CANCELLED'].includes(task.value.status))
/** 是否真正在跑步骤：以 planStatus=EXECUTING 为准，status=RUNNING 只表示任务未终结 */
const isExecuting = computed(() => task.value?.planStatus === 'EXECUTING')
/** 阶段重跑（T-M2-11）：非执行中、且已有步骤执行过才允许（否则直接改计划更合适） */
const canRerun = computed(() =>
  !!task.value && !isExecuting.value && !!task.value.steps?.length)
/** 派生分支（T-M2-12）：执行中不允许分叉（成果还在变动，继承会出现不一致） */
const canBranch = computed(() =>
  !!task.value && !isExecuting.value && !!task.value.steps?.length)

/** -------- 阶段重跑（T-M2-11） -------- */
const rerunVisible = ref(false)
const rerunStepId = ref<string>('')
const rerunReason = ref('')

function openRerun() {
  // 默认定位到第一个失败步骤；没有失败则定位到最后一个步骤
  const steps = task.value?.steps || []
  const failed = steps.find(s => s.status === 'FAILED')
  rerunStepId.value = failed?.stepId || steps[steps.length - 1]?.stepId || ''
  rerunReason.value = ''
  rerunVisible.value = true
}

async function submitRerun() {
  if (!rerunStepId.value) {
    Message.warning('请选择要重跑的步骤')
    return
  }
  acting.value = true
  try {
    task.value = await taskApi.rerunStage(taskId.value, {
      stepId: rerunStepId.value,
      reason: rerunReason.value || null
    })
    rerunVisible.value = false
    Message.success('已回滚到所选阶段，请确认后点「开始执行」重新运行')
  } catch (e) {
    Message.error((e as Error).message || '重跑阶段失败')
  } finally {
    acting.value = false
  }
}

/** -------- 派生分支（T-M2-12） -------- */
const branchVisible = ref(false)
const branchFromSeq = ref<number>(1)
const branchTitle = ref('')
const branches = ref<TaskBranchView[]>([])

/** 可分叉的位点：每个步骤的序号，默认取第一个未成功步骤 */
const branchOptions = computed(() => task.value?.steps || [])

function openBranch() {
  const steps = task.value?.steps || []
  const pending = steps.find(s => s.status !== 'SUCCESS' && s.status !== 'SKIPPED')
  branchFromSeq.value = pending?.seq ?? 1
  branchTitle.value = ''
  branchVisible.value = true
}

async function submitBranch() {
  acting.value = true
  try {
    const child = await taskApi.branch(taskId.value, {
      fromSeq: branchFromSeq.value,
      title: branchTitle.value || null
    })
    branchVisible.value = false
    Message.success(`已派生分支任务：${child.goal}`)
    await reloadBranches()
  } catch (e) {
    Message.error((e as Error).message || '派生分支失败')
  } finally {
    acting.value = false
  }
}

/** 拉取分支血缘；失败静默，不打断主流程 */
async function reloadBranches() {
  if (!taskId.value) return
  try {
    branches.value = await taskApi.branches(taskId.value)
  } catch {
    branches.value = []
  }
}

/** 打开子任务详情 */
function openBranchTask(id: string) {
  router.push({ name: 'task-detail', params: { id } })
}

/** 拉取预算快照（T-M2-07）：失败静默，不阻断主详情渲染 */
async function reloadBudget() {
  if (!taskId.value) return
  try {
    budget.value = await taskApi.budget(taskId.value)
  } catch {
    budget.value = null
  }
}

/** 拉取详情（SSE 之外的兜底路径，也是首屏数据来源） */
async function reload(silent = false) {
  if (!taskId.value) return
  if (!silent) loading.value = true
  try {
    task.value = await taskApi.detail(taskId.value)
    if (isTerminal(task.value.status)) {
      streamState.value = 'closed'
    }
  } catch (e) {
    if (!silent) Message.error((e as Error).message || '加载任务详情失败')
  } finally {
    if (!silent) loading.value = false
  }
  // 详情与预算并行刷新：预算随步进变化，需与状态保持同步
  await reloadBudget()
}

/**
 * 建立 SSE 连接。
 *
 * EventSource 不能带自定义请求头，Token 由 taskApi.eventsUrl 拼进查询参数；
 * 事件按名称分别监听，避免只依赖 onmessage（命名事件不会触发 onmessage）。
 */
function connect() {
  disconnect()
  if (!taskId.value) return
  const es = new EventSource(taskApi.eventsUrl(taskId.value))
  source = es

  es.addEventListener('snapshot', (e: MessageEvent) => {
    streamState.value = 'open'
    applySnapshot(e.data)
  })
  es.addEventListener('task', (e: MessageEvent) => {
    applyTaskEvent(e.data)
  })
  es.addEventListener('step', (e: MessageEvent) => {
    applyStepEvent(e.data)
  })
  es.addEventListener('done', () => {
    streamState.value = 'closed'
    // 终态后补一次详情，确保 stopReason / errorMessage 等最终字段完整
    reload()
    disconnect()
  })
  es.onopen = () => {
    streamState.value = 'open'
  }
  es.onerror = () => {
    // 服务端已关闭或任务已终态时不再重连；其余情况交给浏览器自动重连
    if (streamState.value === 'closed') disconnect()
  }
}

/** 关闭连接并释放句柄 */
function disconnect() {
  if (source) {
    source.close()
    source = null
  }
}

function reconnect() {
  streamState.value = 'idle'
  connect()
}

/** snapshot：整包视图，直接替换本地状态 */
function applySnapshot(raw: string) {
  try {
    task.value = JSON.parse(raw) as TaskView
    pushEvent('snapshot', '快照', task.value.statusText || '已同步最新进度')
    if (isTerminal(task.value.status)) {
      streamState.value = 'closed'
    }
  } catch {
    // 解析失败时退回详情接口，保证页面不空白
    reload()
  }
}

/** task 事件：只更新任务级摘要字段，步骤明细保持不动 */
function applyTaskEvent(raw: string) {
  try {
    const payload = JSON.parse(raw) as Record<string, unknown>
    if (!task.value) {
      reload()
      return
    }
    task.value = {
      ...task.value,
      status: String(payload.status ?? task.value.status),
      statusText: String(payload.statusText ?? task.value.statusText),
      planStatus: String(payload.planStatus ?? task.value.planStatus),
      progress: Number(payload.progress ?? task.value.progress),
      currentNodeLabel: (payload.currentNodeLabel as string) ?? task.value.currentNodeLabel,
      hitlStepId: (payload.hitlStepId as string) ?? task.value.hitlStepId,
      usedTokens: Number(payload.usedTokens ?? task.value.usedTokens),
      stopReason: (payload.stopReason as string) ?? task.value.stopReason,
      errorMessage: (payload.errorMessage as string) ?? task.value.errorMessage
    }
    pushEvent('task', '任务', String(payload.reason ?? '状态更新'))
    // 任务状态切换到终态时兜底静默刷新一次，保证最终字段（耗时 / 原因 / 产物）完整
    const status = String(payload.status ?? '')
    if (isTerminal(status)) reload(true)
  } catch {
    // 单条事件解析失败不影响整体，下一条会继续
  }
}

/** step 事件：按 stepId 局部替换该步视图，并同步进度数字 */
function applyStepEvent(raw: string) {
  try {
    const payload = JSON.parse(raw) as {
      step?: TaskStepView
      progress?: number
      finishedSteps?: number
      totalSteps?: number
    }
    const step = payload.step
    if (!task.value || !step) return
    const prev = task.value.steps.find(s => s.stepId === step.stepId)
    const steps = task.value.steps.map(s => (s.stepId === step.stepId ? step : s))
    task.value = {
      ...task.value,
      steps,
      progress: Number(payload.progress ?? task.value.progress),
      finishedSteps: Number(payload.finishedSteps ?? task.value.finishedSteps),
      totalSteps: Number(payload.totalSteps ?? task.value.totalSteps)
    }
    pushEvent('step', '步骤', `「${step.title}」${step.statusText}`)
    // 步骤收尾（成功 / 跳过 / 失败）时提示用户并整页静默刷新，日志与产物随详情接口同步
    notifyStepFinished(step, prev?.status)
  } catch {
    // 解析失败忽略
  }
}

/** 已提示过收尾结果的步骤（stepId + status），避免重连补发重复弹提示 */
const notifiedSteps = new Set<string>()

/**
 * 步骤收尾提示 + 静默刷新：
 * 步骤从进行中变为 SUCCESS / SKIPPED / FAILED 时，向用户弹出结果提示，
 * 并静默拉取一次详情，让执行日志、产物面板与统计卡保持最新。
 */
function notifyStepFinished(step: TaskStepView, prevStatus?: string) {
  const terminal = ['SUCCESS', 'SKIPPED', 'FAILED']
  if (!terminal.includes(step.status) || prevStatus === step.status) return
  const key = `${step.stepId}:${step.status}`
  if (notifiedSteps.has(key)) return
  notifiedSteps.add(key)
  const label = `第 ${step.seq} 步「${step.title}」`
  if (step.status === 'FAILED') {
    Message.error(`${label}执行失败`)
  } else {
    Message.success(`${label}${step.status === 'SKIPPED' ? '已跳过' : '已完成'}，进入下一步`)
  }
  // 静默刷新：不触发刷新按钮 loading，避免连续步骤时按钮闪烁
  reload(true)
}

function pushEvent(type: string, typeText: string, reason: string) {
  const at = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  events.value = [{ at, type, typeText, reason }, ...events.value].slice(0, 80)
}

async function confirmPlan() {
  acting.value = true
  try {
    task.value = await taskApi.confirmPlan(taskId.value)
    Message.success('计划已确认，可以开始执行')
  } catch (e) {
    Message.error((e as Error).message || '确认计划失败')
  } finally {
    acting.value = false
  }
}

async function startTask() {
  acting.value = true
  try {
    task.value = await taskApi.start(taskId.value)
    Message.success('任务已启动，正在逐步执行')
    // 启动后重新建立连接，确保收到后续步骤事件
    reconnect()
  } catch (e) {
    Message.error((e as Error).message || '启动任务失败')
  } finally {
    acting.value = false
  }
}

async function cancelTask() {
  acting.value = true
  try {
    task.value = await taskApi.cancel(taskId.value)
    Message.success('已提交取消，执行线程会在当前步骤结束后停止')
  } catch (e) {
    Message.error((e as Error).message || '取消任务失败')
  } finally {
    acting.value = false
  }
}

/** 人工确认（T-M2-08）：通过则续跑，驳回则终止 */
async function decideHitl(approved: boolean) {
  acting.value = true
  try {
    task.value = await taskApi.decideHitl(taskId.value, approved, hitlOpinion.value)
    if (approved) {
      Message.success('已确认通过，任务从下一步继续执行')
      // 续跑后会重新产生步骤事件，重连以接收后续推送
      reconnect()
    } else {
      Message.success('已驳回，任务已终止')
    }
    hitlOpinion.value = ''
  } catch (e) {
    Message.error((e as Error).message || '提交确认结论失败')
  } finally {
    acting.value = false
  }
}

function back() {
  router.push({ name: 'task-list' })
}

function isTerminal(status?: string) {
  return !!status && ['SUCCESS', 'FAILED', 'CANCELLED'].includes(status)
}

/* -------- 展示映射 -------- */

function statusClass(status?: string) {
  if (status === 'SUCCESS') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'WAITING_HITL') return 'warning'
  if (status === 'RUNNING') return 'primary'
  return ''
}

function planClass(planStatus?: string) {
  if (planStatus === 'CONFIRMED') return 'success'
  if (planStatus === 'EXECUTING') return 'primary'
  return 'warning'
}

function planText(planStatus?: string) {
  if (!planStatus) return '—'
  if (planStatus === 'CONFIRMED') return '已确认'
  if (planStatus === 'EXECUTING') return '执行中'
  return '待确认'
}

function stepClass(status: string) {
  if (status === 'SUCCESS') return 'ok'
  if (status === 'RUNNING') return 'running'
  if (status === 'FAILED') return 'failed'
  if (status === 'WAITING') return 'waiting'
  if (status === 'SKIPPED') return 'skipped'
  return ''
}

function stepChip(status: string) {
  if (status === 'SUCCESS') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'WAITING') return 'warning'
  if (status === 'RUNNING') return 'primary'
  return ''
}

function typeText(type?: string | null) {
  switch (type) {
    case 'model': return '模型生成'
    case 'tool': return '工具调用'
    case 'knowledge': return '知识检索'
    case 'hitl': return '人工确认'
    case 'deliver': return '产物交付'
    default: return '步骤'
  }
}

function evClass(type: string) {
  if (type === 'step') return 'primary'
  if (type === 'snapshot') return 'success'
  return ''
}

onMounted(async () => {
  await reload()
  await reloadBranches()
  connect()
})

onBeforeUnmount(disconnect)
</script>

<style scoped>
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 16px; }
.head-left { display: flex; gap: 12px; align-items: flex-start; }
.page-head h1 { margin: 4px 0; font-size: 20px; }
.page-head .sub { margin: 0; display: flex; gap: 8px; align-items: center; flex-wrap: wrap; font-size: 12px; color: var(--ink-3); }
.acts { display: flex; gap: 8px; }
/* 执行预算条（T-M2-07） */
.budget-bar {
  display: flex; flex-wrap: wrap; align-items: center; gap: 16px;
  padding: 8px 14px; margin-bottom: 16px; border-radius: 8px;
  background: var(--fill-1, #f7f8fa); border: 1px solid var(--line-2, #e5e6eb);
  font-size: 12.5px;
}
.budget-label { color: var(--ink-3, #86909c); }
.budget-item b { font-variant-numeric: tabular-nums; }
.budget-bar.danger { border-color: rgb(var(--red-3, 251 191 191)); background: rgb(var(--red-1, 255 236 232)); }
.budget-warn { color: rgb(var(--red-6, 245 63 63)); }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }

/* 重跑 / 分支弹窗（T-M2-11 / T-M2-12） */
.modal-tip { margin: 0 0 14px; font-size: 13px; color: var(--ink-3); line-height: 1.7; }
.modal-field { display: flex; flex-direction: column; gap: 6px; margin-bottom: 12px; }
.field-label { font-size: 12px; color: var(--ink-3); }
/* 分支血缘面板 */
.branch-panel { margin-bottom: 16px; }
.branch-list { display: flex; flex-direction: column; gap: 8px; padding: 4px 0; }
.branch-row {
  display: flex; align-items: center; gap: 10px;
  padding: 8px 10px; border-radius: 8px; cursor: pointer;
  background: var(--fill-1, #f7f8fa);
}
.branch-row:hover { background: var(--fill-2, #f2f3f5); }
.branch-title { font-size: 13px; flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.branch-from, .branch-time { font-size: 12px; color: var(--ink-3); }

.stats { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin-bottom: 16px; }
/* 人工确认卡片（T-M2-08）：橙黄警示色，与普通信息卡明显区分，避免误点放行 */
.hitl-card {
  background: #fffbf0;
  border: 1px solid #ffd591;
  border-left: 4px solid #fa8c16;
  border-radius: 12px;
  padding: 16px 18px;
  margin-bottom: 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.hitl-head { display: flex; align-items: center; gap: 10px; }
.hitl-badge {
  background: #fa8c16;
  color: #fff;
  font-size: 12px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 4px;
}
.hitl-reason { margin: 0; color: #ad4e00; font-weight: 500; }
.hitl-tip { margin: 0; color: var(--ink-3); font-size: 12px; line-height: 1.7; }
.hitl-acts { display: flex; gap: 10px; }

.stat-card { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 14px 16px; box-shadow: 0 2px 10px rgba(31, 56, 88, .04); }
.stat-card .k { font-size: 13px; color: var(--ink-3); }
.stat-card .v { font-size: 24px; font-weight: 700; margin: 6px 0 4px; }
.stat-card .v small { font-size: 12px; font-weight: 400; color: var(--ink-3); margin-left: 4px; }
.stat-card .v.time { font-size: 14px; font-weight: 600; }
.stat-card .d { font-size: 12px; }

.reason-alert { margin-bottom: 16px; }

.layout { display: grid; grid-template-columns: minmax(0, 1fr) 340px; gap: 16px; align-items: start; }
.panel { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px rgba(31, 56, 88, .04); }
.panel-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; gap: 12px; }
.tbl-sub { font-size: 12px; color: var(--ink-3); }
.empty-box { padding: 32px 12px; text-align: center; color: var(--ink-3); font-size: 13px; }

.steps { display: flex; flex-direction: column; gap: 10px; }
.step { display: flex; gap: 12px; padding: 12px; border: 1px solid #eef1f6; border-radius: 10px; background: #fcfdff; }
.step.running { border-color: rgba(22, 93, 255, .35); background: rgba(22, 93, 255, .04); }
.step.ok { border-color: rgba(0, 180, 42, .28); }
.step.failed { border-color: rgba(245, 63, 63, .35); background: rgba(245, 63, 63, .03); }
.step.waiting { border-color: rgba(255, 125, 0, .35); background: rgba(255, 125, 0, .04); }
.step.skipped { opacity: .65; }
.step-no { width: 26px; height: 26px; flex: none; border-radius: 50%; background: #eef2f8; display: flex; align-items: center; justify-content: center; font-size: 12px; font-weight: 600; color: var(--ink-2); }
.step-body { flex: 1; min-width: 0; }
.step-title { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; font-size: 14px; }
.step-detail { margin-top: 4px; font-size: 12px; color: var(--ink-3); }
.step-deps { margin-top: 4px; font-size: 12px; color: var(--ink-3); }
.step-error { margin-top: 6px; font-size: 12px; color: #d93026; background: rgba(245, 63, 63, .06); padding: 6px 8px; border-radius: 6px; }
.step-degrade { margin-top: 6px; font-size: 12px; color: #d06600; background: rgba(255, 125, 0, .07); padding: 6px 8px; border-radius: 6px; word-break: break-word; }
.step-artifacts { margin-top: 8px; padding: 8px; border: 1px dashed #dfe5ef; border-radius: 8px; background: #fbfcfe; }
.artifacts-label { font-size: 12px; color: var(--ink-3); margin-bottom: 6px; }
.artifact-row { display: flex; gap: 8px; align-items: center; font-size: 12px; padding: 2px 0; }
.artifact-icon { color: #165dff; flex: none; }
.artifact-name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--ink-1); }
.artifact-size { color: var(--ink-3); flex: none; }
.step-output { margin-top: 6px; }
.step-meta { margin-top: 6px; display: flex; gap: 12px; font-size: 12px; color: var(--ink-3); }
.output-pre { margin: 0; max-height: 320px; overflow: auto; white-space: pre-wrap; word-break: break-word; font-size: 12px; background: #f7f9fc; padding: 8px; border-radius: 6px; }

.event-list { display: flex; flex-direction: column; gap: 6px; max-height: 560px; overflow: auto; }
.event-row { display: flex; gap: 8px; align-items: flex-start; font-size: 12px; }
.ev-time { color: var(--ink-3); font-family: ui-monospace, SFMono-Regular, Menlo, monospace; flex: none; }
.ev-text { color: var(--ink-2); word-break: break-all; }

.chip { display: inline-block; padding: 1px 8px; border-radius: 999px; font-size: 12px; background: #f2f4f8; color: var(--ink-2); flex: none; }
.chip.success { background: rgba(0, 180, 42, .12); color: #00a02c; }
.chip.danger { background: rgba(245, 63, 63, .12); color: #d93026; }
.chip.warning { background: rgba(255, 125, 0, .12); color: #d06600; }
.chip.primary { background: rgba(22, 93, 255, .12); color: #165dff; }
.chip.live { animation: pulse 1.6s infinite; }
.chip.agent-chip { cursor: pointer; background: rgba(22, 93, 255, .08); color: #165dff; }
.chip.agent-chip:hover { background: rgba(22, 93, 255, .16); }
@keyframes pulse { 0%, 100% { opacity: 1; } 50% { opacity: .45; } }

@media (max-width: 1200px) {
  .layout { grid-template-columns: minmax(0, 1fr); }
  .stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
