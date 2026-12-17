<template>
  <div class="task-list">
    <!-- 单智能体执行入口：一句话目标 → 自动拆解计划 → 确认后逐步执行 → 产物落库 -->
    <div class="page-head">
      <div>
        <h1>单智能体执行</h1>
        <p class="sub">用一句话描述目标，平台自动拆解为带依赖的步骤计划；确认计划后逐步执行，全程可见进度与结果。</p>
      </div>
      <div class="acts">
        <a-button :loading="loading" @click="load">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>新建任务
        </a-button>
      </div>
    </div>

    <!-- 概览指标：全部由任务列表实时计算，避免手写常量 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">任务总数<div class="stat-icon"><icon-command /></div></div>
        <div class="v">{{ tasks.length }}<small>个</small></div>
        <div class="d">仅统计我发起的任务</div>
      </div>
      <div class="stat-card">
        <div class="k">执行中<div class="stat-icon"><icon-thunderbolt /></div></div>
        <div class="v">{{ runningCount }}<small>个</small></div>
        <div class="d" style="color: var(--ink-3)">点击进入可查看步骤流</div>
      </div>
      <div class="stat-card">
        <div class="k">待确认<div class="stat-icon"><icon-clock-circle /></div></div>
        <div class="v">{{ waitingCount }}<small>个</small></div>
        <div class="d" :style="{ color: waitingCount ? 'var(--warning)' : 'var(--ink-3)' }">
          {{ waitingCount ? '计划待确认或高风险步骤待人工确认' : '暂无待确认任务' }}
        </div>
      </div>
      <div class="stat-card">
        <div class="k">已完成<div class="stat-icon"><icon-check-circle /></div></div>
        <div class="v">{{ successCount }}<small>个</small></div>
        <div class="d" style="color: var(--ink-3)">产物已落在任务工作空间</div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-head">
        <b>任务列表</b>
        <div class="head-tools">
          <a-switch v-model="onlyMine" size="small" @change="load">
            <template #checked>只看我的</template>
            <template #unchecked>全部</template>
          </a-switch>
          <a-button status="danger" :disabled="!selectedRunCount" @click="onBatchDelete">
            批量删除{{ selectedRunCount ? `（${selectedRunCount}）` : '' }}
          </a-button>
        </div>
      </div>
      <div v-if="!tasks.length && !loading" class="empty-box">
        还没有任务。点击右上角「新建任务」，输入你想完成的目标，平台会自动生成可干预的执行计划。
      </div>
      <a-table
        v-else
        :data="taskGroups"
        :pagination="{ pageSize: 10 }"
        row-key="key"
        :loading="loading"
        :expandable="expandable"
        :row-selection="rowSelection"
        @selection-change="onSelectionChange"
      >
        <template #expand-row="{ record }">
          <!-- 展开区：该任务目标的各次执行，每次执行再列出阶段执行情况 -->
          <div class="runs">
            <div v-for="run in record.runs" :key="run.id" class="run">
              <div class="run-head">
                <span class="run-no">第 {{ run.runNo }} 次</span>
                <span class="chip" :class="statusClass(run.status)">{{ run.statusText }}</span>
                <span class="chip" :class="planClass(run.planStatus)">{{ planText(run.planStatus) }}</span>
                <span class="run-meta">{{ run.finishedSteps }} / {{ run.totalSteps }} 步</span>
                <span class="run-meta">{{ run.usedTokens }} / {{ run.tokenBudget }} Token</span>
                <span class="run-meta">{{ run.startedAt || '—' }}</span>
                <a-link @click.stop="open(run.id)">进入详情</a-link>
                <a-link status="danger" @click.stop="confirmDeleteRuns([run], `第 ${run.runNo} 次执行`)">删除</a-link>
              </div>
              <div v-if="!run.steps?.length" class="run-empty">该次执行尚无步骤。</div>
              <div v-else class="phases">
                <div v-for="step in run.steps" :key="step.stepId" class="phase">
                  <span class="phase-no">{{ step.seq }}</span>
                  <span class="phase-title">{{ step.title }}</span>
                  <span class="chip" :class="stepChip(step.status)">{{ step.statusText }}</span>
                  <span v-if="step.durationMs" class="run-meta">{{ (step.durationMs / 1000).toFixed(1) }}s</span>
                  <span v-if="step.errorMessage" class="phase-err">{{ step.errorMessage }}</span>
                </div>
              </div>
            </div>
          </div>
        </template>
        <template #columns>
          <a-table-column title="任务目标" :width="340">
            <template #cell="{ record }">
              <b>{{ record.goal }}</b>
              <div class="tbl-sub">{{ record.summary || '（暂无计划摘要）' }}</div>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="120">
            <template #cell="{ record }">
              <span class="chip" :class="statusClass(record.status)">{{ record.statusText }}</span>
              <div v-if="record.runs.length > 1" class="tbl-sub">共 {{ record.runs.length }} 次执行</div>
            </template>
          </a-table-column>
          <a-table-column title="计划" :width="100">
            <template #cell="{ record }">
              <span class="chip" :class="planClass(record.planStatus)">{{ planText(record.planStatus) }}</span>
            </template>
          </a-table-column>
          <a-table-column title="进度" :width="180">
            <template #cell="{ record }">
              <a-progress
                :percent="record.progress / 100"
                :show-text="false"
                size="small"
                :status="record.status === 'FAILED' ? 'danger' : undefined"
              />
              <div class="tbl-sub">{{ record.finishedSteps }} / {{ record.totalSteps }} 步</div>
            </template>
          </a-table-column>
          <a-table-column title="Token" :width="130">
            <template #cell="{ record }">
              <span class="tbl-sub">{{ record.usedTokens }} / {{ record.tokenBudget }}</span>
            </template>
          </a-table-column>
          <a-table-column title="发起时间" :width="170">
            <template #cell="{ record }">
              <span class="tbl-sub">{{ record.startedAt || '—' }}</span>
            </template>
          </a-table-column>
          <a-table-column title="操作" :width="130">
            <template #cell="{ record }">
              <a-space :size="12">
                <a-link @click.stop="open(record.id)">查看</a-link>
                <a-link status="danger" @click.stop="confirmDeleteRuns(record.runs, record.goal)">删除</a-link>
              </a-space>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 新建任务弹窗：目标 + 产物格式；控制闸参数自动配置不展示，创建后直接跳详情页做计划确认 -->
    <a-modal
      v-model:visible="createVisible"
      title="新建任务"
      :ok-loading="creating"
      :ok-text="creating ? '生成中...' : '生成计划'"
      :cancel-button-props="{ disabled: creating }"
      :closable="!creating"
      :mask-closable="!creating"
      :on-before-ok="submitCreate"
    >
      <a-form v-if="!creating" :model="form" layout="vertical">
        <a-form-item label="任务目标" required>
          <a-textarea
            v-model="form.goal"
            placeholder="例如：调研 2025 年国产大模型推理成本，输出一份对比报告并存成 Markdown 文件"
            :auto-size="{ minRows: 4, maxRows: 8 }"
            show-word-limit
            :max-length="2000"
          />
        </a-form-item>
        <a-form-item label="关联智能体">
          <a-select
            v-model="form.agentId"
            placeholder="不关联（平台通用规划）"
            allow-clear
            allow-search
            :loading="agentsLoading"
            @change="onAgentChange"
          >
            <a-option v-for="a in bindableAgents" :key="a.id" :value="a.id">
              {{ a.name }}（{{ a.form }}）
            </a-option>
          </a-select>
          <div class="format-tip">
            <template v-if="recommending">正在根据任务目标自动匹配智能体...</template>
            <template v-else-if="recommendReason">{{ recommendReason }}</template>
            <template v-else>绑定后规划与执行会注入该智能体的角色定位、知识库与工具；留空则由平台通用规划执行</template>
          </div>
        </a-form-item>
        <a-form-item label="产物格式">
          <a-select
            v-model="form.outputFormat"
            placeholder="自动（默认 Markdown）"
            allow-clear
          >
            <a-option v-for="opt in outputFormatOptions" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-option>
          </a-select>
          <div class="format-tip">任务会产生文件产物时按所选格式输出；选择「自动」则由执行步骤决定</div>
        </a-form-item>
      </a-form>
      <!-- 计划生成中：避免空白等待期，给出明确的动画反馈 -->
      <div v-else class="creating-box">
        <a-spin :size="32" tip="正在生成执行计划..." />
        <div class="creating-hint">AI 正在根据任务目标拆解执行步骤，请稍候，通常需要十几秒</div>
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 单智能体执行列表页（T-M2-06）。
 *
 * 页面职责：展示我发起的任务及其进度；新建任务并自动规划后跳转详情页。
 * 执行态的实时刷新在详情页完成（SSE 步骤流），列表页用「刷新」按钮即可，
 * 避免列表页也挂长连接造成连接数膨胀。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import { IconRefresh, IconPlus, IconCommand, IconThunderbolt, IconClockCircle, IconCheckCircle } from '@arco-design/web-vue/es/icon'
import { api, taskApi } from '@/api'
import type { TaskView } from '@/api'
import type { Agent } from '@/types'

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const creating = ref(false)
const createVisible = ref(false)
const onlyMine = ref(true)
const tasks = ref<TaskView[]>([])

/** 新建任务表单：步数/预算/超时等控制闸参数对用户隐藏，自动使用默认值 */
const form = reactive({
  goal: '',
  maxSteps: 20,
  tokenBudget: 200000,
  timeoutSeconds: 1800,
  outputFormat: '',
  agentId: undefined as string | undefined
})

/* ============ 关联智能体（T-M3-01）：自动推荐 + 手动可改 ============ */

/** 可绑定的智能体（仅已上线/灰度中，与后端校验口径一致） */
const bindableAgents = ref<Agent[]>([])
const agentsLoading = ref(false)
const recommending = ref(false)
/** 自动推荐理由（展示在下拉下方提示行） */
const recommendReason = ref('')
/** 用户手动选定过智能体：后续自动推荐不再覆盖；主动清空后恢复自动推荐 */
let userPickedAgent = false
/** 当前值是自动推荐填入的：下次推荐无匹配时清掉，避免残留过期匹配 */
let autoFilledAgent = false
let recommendTimer: number | undefined
let recommendSeq = 0

async function loadBindableAgents() {
  agentsLoading.value = true
  try {
    const all = await api.listAgents()
    bindableAgents.value = all.filter(a => a.status === '已上线' || a.status === '灰度中')
  } catch {
    // 下拉加载失败不阻塞创建，仍可按平台通用规划执行
  } finally {
    agentsLoading.value = false
  }
}

/** 手动改选：记录用户意图并清掉推荐提示 */
function onAgentChange(val: unknown) {
  recommendReason.value = ''
  autoFilledAgent = false
  userPickedAgent = val !== undefined && val !== null && val !== ''
}

/** 根据任务目标防抖自动推荐智能体（用户手动选定后不再触发覆盖） */
function scheduleRecommend() {
  recommendReason.value = ''
  window.clearTimeout(recommendTimer)
  if (!createVisible.value) return
  const goal = form.goal.trim()
  if (!goal || userPickedAgent) return
  recommendTimer = window.setTimeout(() => { void autoRecommend(goal) }, 700)
}

async function autoRecommend(goal: string) {
  if (userPickedAgent) return
  const seq = ++recommendSeq
  recommending.value = true
  try {
    const rec = await taskApi.recommendAgent(goal)
    if (seq !== recommendSeq || userPickedAgent) return
    if (rec && bindableAgents.value.some(a => a.id === rec.agentId)) {
      form.agentId = rec.agentId
      autoFilledAgent = true
      recommendReason.value = rec.reason ? `已根据目标自动匹配：${rec.reason}` : '已根据目标自动匹配智能体'
    } else if (autoFilledAgent) {
      form.agentId = undefined
      autoFilledAgent = false
    }
  } catch {
    // 推荐失败不打扰用户，保持当前选择
  } finally {
    if (seq === recommendSeq) recommending.value = false
  }
}

watch(() => form.goal, scheduleRecommend)

/** 可选产物格式：与后端 DocumentExporter 支持的格式一致 */
const outputFormatOptions = [
  { value: 'docx', label: 'Word 文档（.docx）' },
  { value: 'xlsx', label: 'Excel 表格（.xlsx）' },
  { value: 'pptx', label: 'PPT 演示文稿（.pptx）' },
  { value: 'pdf', label: 'PDF 文档（.pdf）' },
  { value: 'md', label: 'Markdown（.md）' },
  { value: 'txt', label: '纯文本（.txt）' },
  { value: 'json', label: 'JSON（.json）' },
  { value: 'html', label: 'HTML（.html）' }
]

const runningCount = computed(() => tasks.value.filter(t => t.status === 'RUNNING').length)
const waitingCount = computed(() =>
  tasks.value.filter(t => t.status === 'WAITING_HITL' || t.planStatus === 'DRAFT').length)
const successCount = computed(() => tasks.value.filter(t => t.status === 'SUCCESS').length)

/** 同一任务目标的一次执行记录 */
interface TaskRun extends TaskView {
  /** 该目标下按时间正序的序号，用于展开区区分「第几次执行」 */
  runNo: number
}

/** 列表行：一个任务目标一行，内部聚合它的多次执行 */
interface TaskGroup {
  key: string
  goal: string
  summary: string
  /** 行上展示的是最近一次执行的状态与进度 */
  status: string
  statusText: string
  planStatus: string
  progress: number
  totalSteps: number
  finishedSteps: number
  usedTokens: number
  tokenBudget: number
  startedAt: string
  /** 最新一次执行的 id，用于「查看」直达 */
  id: string
  runs: TaskRun[]
}

/**
 * 按任务目标聚合执行记录。
 *
 * <p>同一目标可能被反复发起（重跑、修改后重试），后端每次都会返回一条独立记录；
 * 直接平铺会让列表看起来像「每个阶段一行」。这里按 goal 归组，行上保留最近一次执行，
 * 其余执行收进展开区，点开才看到各次执行与阶段明细。</p>
 */
const taskGroups = computed<TaskGroup[]>(() => {
  const map = new Map<string, TaskView[]>()
  tasks.value.forEach((t) => {
    const key = (t.goal || '').trim()
    const list = map.get(key)
    if (list) list.push(t)
    else map.set(key, [t])
  })
  const groups: TaskGroup[] = []
  map.forEach((list, goal) => {
    // 按发起时间正序编次，最新一条作为行上的代表
    const sorted = list.slice().sort((a, b) => (a.startedAt || '').localeCompare(b.startedAt || ''))
    const runs: TaskRun[] = sorted.map((t, i) => ({ ...t, runNo: i + 1 }))
    const latest = runs[runs.length - 1]
    groups.push({
      key: goal || latest.id,
      goal: latest.goal,
      summary: latest.summary || '',
      status: latest.status,
      statusText: latest.statusText,
      planStatus: latest.planStatus,
      progress: latest.progress,
      totalSteps: latest.totalSteps,
      finishedSteps: latest.finishedSteps,
      usedTokens: latest.usedTokens,
      tokenBudget: latest.tokenBudget,
      startedAt: latest.startedAt || '',
      id: latest.id,
      runs
    })
  })
  // 最近发起的目标排在前面
  return groups.sort((a, b) => (b.startedAt || '').localeCompare(a.startedAt || ''))
})

/** 表格展开配置：展开行即该目标的全部执行与阶段情况 */
const expandable = {
  title: '',
  width: 40
}

/* ============ 任务删除（单个 / 批量） ============ */

/** 行选择：按「目标组」勾选，批量删除会删掉勾选组的全部执行记录 */
const selectedKeys = ref<(string | number)[]>([])
const rowSelection = { type: 'checkbox' as const, showCheckedAll: true, onlyCurrent: false }

function onSelectionChange(keys: (string | number)[]) {
  selectedKeys.value = keys
}

/** 勾选组内的全部执行记录（含执行中，后端会跳过并回告） */
const selectedRuns = computed(() =>
  taskGroups.value
    .filter((g) => selectedKeys.value.map(String).includes(g.key))
    .flatMap((g) => g.runs)
)
const selectedRunCount = computed(() => selectedRuns.value.length)

/** 勾选行 / 展开区单次执行的删除入口：同一组执行记录合并为一次批量删除请求 */
function confirmDeleteRuns(runs: Array<TaskView & { runNo?: number }>, scopeLabel: string) {
  const ids = runs.map((r) => r.id)
  if (!ids.length) return
  const running = runs.filter((r) => r.status === 'RUNNING').length
  Modal.confirm({
    title: '删除任务',
    content: `将删除「${scopeLabel}」的 ${ids.length} 次执行记录`
      + (running ? `，其中 ${running} 次执行中的任务将自动跳过` : '')
      + '，删除后不可恢复，确定继续吗？',
    okText: '删除',
    cancelText: '取消',
    okButtonProps: { status: 'danger' },
    onOk: () => doDeleteRuns(ids)
  })
}

/** 顶部「批量删除」按钮：删除勾选组的全部执行记录 */
function onBatchDelete() {
  if (!selectedRuns.value.length) {
    Message.warning('请先勾选要删除的任务')
    return
  }
  const goals = new Set(selectedRuns.value.map((r) => (r.goal || '').trim()))
  confirmDeleteRuns(selectedRuns.value, `${goals.size} 个任务目标`)
}

async function doDeleteRuns(ids: string[]) {
  try {
    const res = await taskApi.batchRemove(ids)
    if (res.deletedCount) Message.success(`已删除 ${res.deletedCount} 条执行记录`)
    if (res.skippedIds.length) Message.warning(`${res.skippedIds.length} 条执行中的任务已跳过，请先取消后再删除`)
    if (!res.deletedCount && !res.skippedIds.length) Message.info('没有可删除的任务')
    selectedKeys.value = []
    await load()
  } catch (e) {
    Message.error((e as Error).message || '删除失败')
  }
}

/** 步骤状态 → 标签配色（与任务状态同一套色板） */
function stepChip(status: string) {
  if (status === 'SUCCESS') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'RUNNING') return 'primary'
  if (status === 'SKIPPED') return ''
  return 'warning'
}

/** 加载任务列表 */
async function load() {
  loading.value = true
  try {
    tasks.value = await taskApi.list(onlyMine.value)
  } catch (e) {
    Message.error((e as Error).message || '加载任务失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  createVisible.value = true
  if (!bindableAgents.value.length) void loadBindableAgents()
}

/**
 * 新建任务：后端会同步完成规划，成功后跳详情页让用户确认计划。
 *
 * 必须走 on-before-ok：普通 @ok 会立刻关闭弹窗，导致「正在生成执行计划」的
 * loading 动画根本来不及显示；返回 false 保持弹窗（出错可修改重试），
 * 返回 true 由弹窗自行关闭。
 */
async function submitCreate(): Promise<boolean> {
  if (!form.goal.trim()) {
    Message.warning('请填写任务目标')
    return false
  }
  creating.value = true
  try {
    const view = await taskApi.create({
      goal: form.goal.trim(),
      maxSteps: form.maxSteps,
      tokenBudget: form.tokenBudget,
      timeoutSeconds: form.timeoutSeconds,
      outputFormat: form.outputFormat || null,
      agentId: form.agentId || null
    })
    Message.success('计划已生成，请确认后执行')
    form.goal = ''
    form.agentId = undefined
    recommendReason.value = ''
    userPickedAgent = false
    autoFilledAgent = false
    router.push({ name: 'task-detail', params: { id: view.id } })
    return true
  } catch (e) {
    Message.error((e as Error).message || '创建任务失败')
    return false
  } finally {
    creating.value = false
  }
}

function open(id: string) {
  router.push({ name: 'task-detail', params: { id } })
}

/** 任务状态 → 标签配色 */
function statusClass(status: string) {
  if (status === 'SUCCESS') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'WAITING_HITL') return 'warning'
  if (status === 'RUNNING') return 'primary'
  return ''
}

/** 计划状态 → 标签配色 */
function planClass(planStatus: string) {
  if (planStatus === 'CONFIRMED') return 'success'
  if (planStatus === 'EXECUTING') return 'primary'
  return 'warning'
}

function planText(planStatus: string) {
  if (planStatus === 'CONFIRMED') return '已确认'
  if (planStatus === 'EXECUTING') return '执行中'
  return '待确认'
}

onMounted(async () => {
  load()
  await loadBindableAgents()
  // 从智能体详情页「以此智能体发起任务」带入：确认智能体可绑定后预填并直接打开新建弹窗
  const queryAgentId = typeof route.query.agentId === 'string' ? route.query.agentId : ''
  if (queryAgentId) {
    const target = bindableAgents.value.find(a => a.id === queryAgentId)
    if (target) {
      form.agentId = target.id
      userPickedAgent = true
      createVisible.value = true
    }
  }
})

onBeforeUnmount(() => window.clearTimeout(recommendTimer))
</script>

<style scoped>
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 16px; }
.page-head h1 { margin: 4px 0; font-size: 22px; }
.page-head .sub { margin: 0; color: var(--ink-3); font-size: 13px; max-width: 720px; }
.acts { display: flex; gap: 8px; }

.stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 16px; }
.stat-card { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 14px 16px; box-shadow: 0 2px 10px rgba(31, 56, 88, .04); }
.stat-card .k { display: flex; justify-content: space-between; align-items: center; font-size: 13px; color: var(--ink-3); }
.stat-card .v { font-size: 26px; font-weight: 700; margin: 6px 0 2px; }
.stat-card .v small { font-size: 12px; font-weight: 400; margin-left: 4px; color: var(--ink-3); }
.stat-card .d { font-size: 12px; }
.stat-icon { color: var(--ink-3); }

.panel { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px rgba(31, 56, 88, .04); }
.format-tip { margin-top: 4px; font-size: 12px; color: var(--ink-3); }
.creating-box { padding: 32px 16px 20px; text-align: center; }
.creating-hint { margin-top: 14px; font-size: 13px; color: var(--ink-3); }
.panel-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.head-tools { display: flex; align-items: center; gap: 12px; }
.tbl-sub { font-size: 12px; color: var(--ink-3); margin-top: 2px; word-break: break-all; }
.empty-box { padding: 40px 16px; text-align: center; color: var(--ink-3); font-size: 13px; }

.chip { display: inline-block; padding: 1px 8px; border-radius: 999px; font-size: 12px; background: #f2f4f8; color: var(--ink-2); }
.chip.success { background: rgba(0, 180, 42, .12); color: #00a02c; }
.chip.danger { background: rgba(245, 63, 63, .12); color: #d93026; }
.chip.warning { background: rgba(255, 125, 0, .12); color: #d06600; }
.chip.primary { background: rgba(22, 93, 255, .12); color: #165dff; }

/* 展开区：各次执行 → 阶段执行情况 */
.runs { display: flex; flex-direction: column; gap: 10px; padding: 4px 8px 8px 40px; }
.run { background: #f8fafc; border: 1px solid #e8edf4; border-radius: 8px; padding: 10px 12px; }
.run-head { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.run-no { font-weight: 600; font-size: 13px; }
.run-meta { font-size: 12px; color: var(--ink-3); }
.run-empty { margin-top: 6px; font-size: 12px; color: var(--ink-3); }
.phases { margin-top: 8px; display: flex; flex-direction: column; gap: 6px; }
.phase { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; font-size: 13px; }
.phase-no {
  width: 20px; height: 20px; line-height: 20px; text-align: center; border-radius: 50%;
  background: #e8edf4; color: var(--ink-2); font-size: 12px; flex: none;
}
.phase-title { color: var(--ink-2); }
.phase-err { color: #d93026; font-size: 12px; }

@media (max-width: 1100px) {
  .stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
