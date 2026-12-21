<script setup lang="ts">
/**
 * 多智能体协调 · 任务详情
 * ------------------------------------------------------------------
 * 真实接口：详情 / 委派 / 评论 / 流转 / 验收 / 执行 / 事件快照 + SSE 增量。
 * 页面加载时先拉事件快照，再订阅 SSE，二者按 id 去重合并，避免漏事件或重复。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconArrowLeft, IconRefresh } from '@arco-design/web-vue/es/icon'
import { sseUrl } from '@/api/http'
import { dispatchApi } from '@/api'
import { ensureAutoBindings } from '@/utils/dispatchAutoBind'
import AgentAvatar from '@/components/avatar/AgentAvatar.vue'
import type {
  DispatchEventView, DispatchMemberView, DispatchProjectAgentView,
  DispatchRunView, DispatchSchedulePreviewView, DispatchTaskView
} from '@/types'

const route = useRoute()
const router = useRouter()
const projectId = computed(() => String(route.params.id || ''))
const taskId = computed(() => String(route.params.taskId || ''))

const task = ref<DispatchTaskView | null>(null)
const members = ref<DispatchMemberView[]>([])
const projectAgents = ref<DispatchProjectAgentView[]>([])
const events = ref<DispatchEventView[]>([])
const loading = ref(false)
const saving = ref(false)
const streamAlive = ref(false)
let eventSource: EventSource | null = null

/** 弹窗可见性 */
const acceptVisible = ref(false)
/** 委派表单 */
const delegateForm = reactive({ assigneeType: 'USER' as 'USER' | 'AGENT', assigneeId: '', content: '' })
/** 评论表单：mentions 仅展示，不会触发真实委派 */
const commentForm = reactive({ content: '', visibility: 'GROUP' as 'GROUP' | 'DIRECT', mentions: '' })
/** 流转表单 */
const transitionForm = reactive({ status: '', opinion: '' })
/** 验收表单 */
const acceptForm = reactive({ evidence: '', opinion: '' })

function errorText(reason: unknown): string {
  return reason instanceof Error ? reason.message : String(reason || '未知错误')
}

/** 后端定义的状态机：只展示当前状态允许流转到的目标 */
const nextStatuses = computed(() => {
  const allowed: Record<string, string[]> = {
    backlog: ['active', 'cancelled'],
    active: ['review', 'blocked', 'cancelled'],
    review: ['done', 'active', 'blocked'],
    blocked: ['active', 'cancelled'],
    done: ['active'],
    cancelled: ['active']
  }
  return allowed[task.value?.status || ''] || []
})

const assigneeOptions = computed(() => delegateForm.assigneeType === 'USER'
  ? members.value.map(m => ({ value: m.userId, label: m.userId }))
  : projectAgents.value.map(a => ({ value: a.agentId, label: `${a.agentName} · ${a.roleName}` }))
)

/** JSON 字符串美化展示，解析失败时原样返回 */
function prettyJson(raw: string | null): string {
  if (!raw) return '{}'
  try { return JSON.stringify(JSON.parse(raw), null, 2) } catch { return raw }
}

function eventSeed(actorId: string): number {
  let sum = 0
  for (let i = 0; i < actorId.length; i++) sum += actorId.charCodeAt(i)
  return sum
}
function eventAgent(actorId: string) {
  return projectAgents.value.find(a => a.agentId === actorId || a.id === actorId)
}
function eventLabel(type: string): string {
  const map: Record<string, string> = {
    COMMENT: '沟通', DELEGATE: '委派', STATE: '流转', ACCEPT: '验收', RUN: '执行', CREATE: '创建',
    DELEGATE_DONE: '委派完成', EXECUTION: '运行', STALL: '停滞', BLOCK: '阻塞', SETTLE: '汇总'
  }
  return map[type] || type
}

const runStatusLabels: Record<string, string> = {
  RUNNING: '运行中', SETTLING: '等待汇总', DONE: '已完成', STALLED: '已停滞', CANCELLED: '已取消'
}
function runStatusLabel(status: string): string {
  return runStatusLabels[status] || status
}
function runStatusColor(status: string): string {
  if (status === 'RUNNING') return 'arcoblue'
  if (status === 'SETTLING') return 'orange'
  if (status === 'DONE') return 'green'
  if (status === 'STALLED') return 'gold'
  return 'gray'
}
function delegationColor(status: string): string {
  if (status === 'DONE') return 'green'
  if (status === 'RUNNING') return 'arcoblue'
  if (status === 'FAILED') return 'red'
  return 'gray'
}
function statusColor(status: string): string {
  if (status === 'done') return 'green'
  if (status === 'active') return 'blue'
  if (status === 'review') return 'orange'
  if (status === 'blocked' || status === 'cancelled') return 'red'
  return 'gray'
}

/** 事件按 id 去重并按时间升序，SSE 增量可直接合并 */
function mergeEvent(incoming: DispatchEventView) {
  if (!incoming?.id || events.value.some(e => e.id === incoming.id)) return
  events.value = [...events.value, incoming].sort((a, b) => String(a.createdAt).localeCompare(String(b.createdAt)))
}

/** 首屏：任务、成员、智能体池、事件快照四路并发 */
async function loadAll() {
  if (!taskId.value) return
  loading.value = true
  const [t, m, a, e] = await Promise.allSettled([
    dispatchApi.getTask(taskId.value),
    dispatchApi.listMembers(projectId.value),
    dispatchApi.listProjectAgents(projectId.value),
    dispatchApi.events(taskId.value)
  ])
  if (t.status === 'fulfilled') {
    task.value = t.value
    // 首屏拿到详情后回填调度表单，避免用户重新录入已有配置
    fillScheduleForm()
    if (t.value?.scheduleType) await previewSchedule()
  } else Message.error(`任务详情加载失败：${errorText(t.reason)}`)
  if (m.status === 'fulfilled') members.value = m.value || []
  if (a.status === 'fulfilled') projectAgents.value = a.value || []
  if (e.status === 'fulfilled') events.value = (e.value || []).slice().sort((x, y) => String(x.createdAt).localeCompare(String(y.createdAt)))
  else Message.error(`事件快照加载失败：${errorText(e.reason)}`)
  loading.value = false
  connectStream()
}

/** 订阅 SSE：先建立连接再以快照兜底，未命名/命名事件都处理 */
function connectStream() {
  disconnectStream()
  const url = sseUrl(`/v1/dispatch/tasks/${encodeURIComponent(taskId.value)}/events/stream`)
  const source = new EventSource(url)
  const onEvent = (raw: MessageEvent<string>) => {
    if (!raw.data) return
    try { mergeEvent(JSON.parse(raw.data) as DispatchEventView) } catch { /* 忽略非 JSON 心跳 */ }
  }
  source.onmessage = onEvent
  for (const type of ['CREATE', 'COMMENT', 'DELEGATE', 'STATE', 'ACCEPT', 'RUN', 'MESSAGE']) {
    source.addEventListener(type, onEvent as EventListener)
  }
  source.onopen = () => { streamAlive.value = true }
  source.onerror = () => {
    streamAlive.value = false
    source.close()
    if (eventSource === source) eventSource = null
    Message.warning('事件流连接中断，可点击刷新重新拉取快照')
  }
  eventSource = source
}

function disconnectStream() {
  if (eventSource) { eventSource.close(); eventSource = null }
  streamAlive.value = false
}

/** 操作后并发刷新任务详情和事件快照 */
async function refreshTask() {
  const [t, e] = await Promise.allSettled([
    dispatchApi.getTask(taskId.value),
    dispatchApi.events(taskId.value)
  ])
  if (t.status === 'fulfilled') task.value = t.value
  if (e.status === 'fulfilled') {
    events.value = (e.value || []).slice().sort((x, y) => String(x.createdAt).localeCompare(String(y.createdAt)))
  }
}

async function submitDelegate() {
  if (!delegateForm.assigneeId) { Message.warning('请选择新负责人'); return }
  saving.value = true
  try {
    await dispatchApi.delegate(taskId.value, {
      assigneeType: delegateForm.assigneeType,
      assigneeId: delegateForm.assigneeId,
      content: delegateForm.content.trim()
    })
    Message.success('任务已委派')
    delegateForm.content = ''
    await refreshTask()
  } catch (error) {
    Message.error(`委派失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function submitComment() {
  if (!commentForm.content.trim()) { Message.warning('评论内容不能为空'); return }
  const mentions = commentForm.mentions.split(/[,，\s]+/).map(s => s.trim()).filter(Boolean)
  saving.value = true
  try {
    await dispatchApi.comment(taskId.value, {
      content: commentForm.content.trim(),
      visibility: commentForm.visibility,
      mentions
    })
    Message.success('评论已发送')
    commentForm.content = ''
    await refreshTask()
  } catch (error) {
    Message.error(`评论发送失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function submitTransition() {
  if (!transitionForm.status) { Message.warning('请选择目标状态'); return }
  saving.value = true
  try {
    await dispatchApi.transition(taskId.value, {
      status: transitionForm.status,
      opinion: transitionForm.opinion.trim()
    })
    Message.success('状态已流转')
    transitionForm.status = ''
    transitionForm.opinion = ''
    await refreshTask()
  } catch (error) {
    Message.error(`流转失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function submitAccept() {
  if (!acceptForm.evidence.trim()) { Message.warning('验收必须提交证据'); return }
  saving.value = true
  try {
    await dispatchApi.acceptTask(taskId.value, {
      evidence: acceptForm.evidence.trim(),
      opinion: acceptForm.opinion.trim()
    })
    Message.success('任务验收通过')
    acceptVisible.value = false
    await refreshTask()
  } catch (error) {
    Message.error(`验收失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function runTask() {
  saving.value = true
  try {
    // DAG 任务：绑定为空时按工作流节点自动匹配负责人智能体，避免执行被“必须绑定节点”拦住（assigneeId 后端可空，缺失时跳过自动绑定）
    const assigneeId = task.value?.assigneeId
    if (task.value?.mode === 'DAG' && task.value.workflowId && task.value.assigneeType === 'AGENT' && assigneeId) {
      const bound = await ensureAutoBindings(projectId.value, task.value.workflowId, assigneeId)
      if (bound.created) Message.info(`已自动为 ${bound.created} 个节点匹配执行智能体`)
    }
    const result = await dispatchApi.runTask(taskId.value)
    Message.success(`执行已启动：${result.status}${result.message ? ' · ' + result.message : ''}`)
    await refreshTask()
  } catch (error) {
    Message.error(`执行失败：${errorText(error)}`)
  } finally { saving.value = false }
}

function openBinding() {
  if (!task.value?.workflowId) { Message.warning('该任务未绑定工作流'); return }
  router.push({
    path: `/dispatch/${projectId.value}/workflow/${task.value.workflowId}`,
    query: { dispatchTaskId: taskId.value, projectId: projectId.value, workflowId: task.value.workflowId }
  })
}

/* ---------------- T-M14 多智能体自主委派 ---------------- */

const run = ref<DispatchRunView | null>(null)
const runBusy = ref(false)
const runForm = reactive({ mode: 'GROUP' as 'GROUP' | 'SUPERVISOR' })
let runTimer: ReturnType<typeof setInterval> | null = null

/** 运行未终态时 3 秒轮询一次，终态自动停表，避免空转 */
function syncRunPolling(status?: string) {
  const alive = Boolean(status) && ['RUNNING', 'SETTLING'].includes(status as string)
  if (alive && !runTimer) {
    runTimer = setInterval(() => { void refreshRun() }, 3000)
  } else if (!alive && runTimer) {
    clearInterval(runTimer)
    runTimer = null
  }
}

async function refreshRun() {
  const id = run.value?.id
  if (!id) return
  try {
    run.value = await dispatchApi.getRun(id)
    syncRunPolling(run.value?.status)
  } catch {
    // 短暂失败时保持上次快照，下一轮继续尝试
  }
}

/**
 * 页面进入时定位最近一次运行：从任务事件里找 runId（启动 / 委派 / 停滞事件都带），
 * 找到后拉详情并恢复轮询；没有运行记录时保持「未运行」，不额外增加后端查询接口。
 */
async function discoverRun() {
  if (run.value) return
  const latest = findRunIdInEvents()
  if (latest) await loadRunById(latest)
}

function findRunIdInEvents(): string | null {
  for (let i = events.value.length - 1; i >= 0; i--) {
    const evidence = events.value[i]?.evidenceJson
    const matched = evidence ? /"runId"\s*:\s*"([^"]+)"/.exec(evidence) : null
    if (matched?.[1]) return matched[1]
  }
  return null
}

async function loadRunById(id: string) {
  try {
    run.value = await dispatchApi.getRun(id)
    syncRunPolling(run.value?.status)
  } catch {
    // 运行已过期或被清理时按未运行处理
  }
}

async function startRun() {
  runBusy.value = true
  try {
    run.value = await dispatchApi.runGroup(taskId.value, { mode: runForm.mode })
    syncRunPolling(run.value?.status)
    Message.success(`多智能体运行已启动：${runStatusLabel(run.value.status)}`)
    await refreshTask()
  } catch (error) {
    Message.error(`启动失败：${errorText(error)}`)
  } finally { runBusy.value = false }
}

async function cancelRun() {
  if (!run.value) return
  runBusy.value = true
  try {
    run.value = await dispatchApi.cancelRun(run.value.id)
    syncRunPolling(run.value.status)
    Message.info('运行已取消')
  } catch (error) {
    Message.error(`取消失败：${errorText(error)}`)
  } finally { runBusy.value = false }
}

async function resumeRun() {
  if (!run.value) return
  runBusy.value = true
  try {
    run.value = await dispatchApi.resumeRun(run.value.id)
    syncRunPolling(run.value.status)
    Message.success('运行已恢复')
  } catch (error) {
    Message.error(`恢复失败：${errorText(error)}`)
  } finally { runBusy.value = false }
}

onBeforeUnmount(() => {
  if (runTimer) { clearInterval(runTimer); runTimer = null }
})

/* ---------------- T-M7-09 定时调度 ---------------- */

/** 调度配置表单：默认每天 9 点，切到间隔/一次性时按需隐藏无关字段 */
const scheduleForm = reactive({
  scheduleType: 'CRON' as 'CRON' | 'INTERVAL' | 'ONCE',
  cronExpression: '0 0 9 * * ?',
  intervalSeconds: 3600,
  runAt: '',
  scheduleZone: 'Asia/Shanghai',
  scheduleEnabled: true
})
const previewResult = ref<DispatchSchedulePreviewView | null>(null)
const previewing = ref(false)
const scheduleSaving = ref(false)

/** 任务是否已配置调度：scheduleType 非空即开启（null 表示手动任务） */
const hasSchedule = computed(() => Boolean(task.value?.scheduleType))
const scheduleRunning = computed(() => Boolean(task.value?.scheduleEnabled))

function scheduleTypeLabel(type?: string | null): string {
  if (type === 'CRON') return 'Cron 表达式'
  if (type === 'INTERVAL') return '固定间隔'
  if (type === 'ONCE') return '一次性'
  return '手动任务'
}

/** 把详情接口返回的调度配置回填到表单 */
function fillScheduleForm() {
  const t = task.value
  if (!t?.scheduleType) return
  scheduleForm.scheduleType = t.scheduleType
  scheduleForm.cronExpression = t.cronExpression || scheduleForm.cronExpression
  scheduleForm.intervalSeconds = t.intervalSeconds || scheduleForm.intervalSeconds
  scheduleForm.runAt = t.runAt || ''
  scheduleForm.scheduleZone = t.scheduleZone || 'Asia/Shanghai'
  scheduleForm.scheduleEnabled = Boolean(t.scheduleEnabled)
}

/** 执行时间预览：保存前先确认表达式是否符合预期 */
async function previewSchedule() {
  previewing.value = true
  try {
    previewResult.value = await dispatchApi.previewSchedule({
      scheduleType: scheduleForm.scheduleType,
      cronExpression: scheduleForm.scheduleType === 'CRON' ? scheduleForm.cronExpression.trim() : null,
      intervalSeconds: scheduleForm.scheduleType === 'INTERVAL' ? scheduleForm.intervalSeconds : null,
      runAt: scheduleForm.scheduleType === 'ONCE' ? scheduleForm.runAt || null : null,
      scheduleZone: scheduleForm.scheduleZone,
      count: 5
    })
  } catch (error) {
    previewResult.value = null
    Message.error(`预览失败：${errorText(error)}`)
  } finally { previewing.value = false }
}

async function saveSchedule() {
  if (scheduleForm.scheduleType === 'CRON' && !scheduleForm.cronExpression.trim()) {
    Message.warning('请填写 Cron 表达式'); return
  }
  if (scheduleForm.scheduleType === 'ONCE' && !scheduleForm.runAt) {
    Message.warning('请选择执行时间'); return
  }
  scheduleSaving.value = true
  try {
    const updated = await dispatchApi.saveSchedule(taskId.value, {
      scheduleType: scheduleForm.scheduleType,
      cronExpression: scheduleForm.scheduleType === 'CRON' ? scheduleForm.cronExpression.trim() : null,
      intervalSeconds: scheduleForm.scheduleType === 'INTERVAL' ? scheduleForm.intervalSeconds : null,
      runAt: scheduleForm.scheduleType === 'ONCE' ? scheduleForm.runAt : null,
      scheduleEnabled: scheduleForm.scheduleEnabled,
      scheduleZone: scheduleForm.scheduleZone
    })
    task.value = updated
    Message.success('定时配置已保存')
    await previewSchedule()
    await refreshTask()
  } catch (error) {
    Message.error(`保存失败：${errorText(error)}`)
  } finally { scheduleSaving.value = false }
}

/** 启停 / 暂停 / 恢复 / 立即触发 */
async function toggleSchedule(action: 'start' | 'stop' | 'pause' | 'resume' | 'fire') {
  scheduleSaving.value = true
  try {
    const updated = await dispatchApi.toggleSchedule(taskId.value, action)
    task.value = updated
    const label: Record<string, string> = {
      start: '调度已启动', stop: '调度已停止', pause: '调度已暂停', resume: '调度已恢复', fire: '已触发一次执行'
    }
    Message.success(label[action] || '操作成功')
    await refreshTask()
  } catch (error) {
    Message.error(`操作失败：${errorText(error)}`)
  } finally { scheduleSaving.value = false }
}

/** 产物入口：后端每次调度/执行都会回写 executionId，存在时直达单次执行详情 */
function openExecution() {
  const executionId = task.value?.executionId
  if (!executionId) { Message.warning('该任务暂无执行记录，可先点击「执行任务」或等待调度触发'); return }
  router.push({ name: 'task-detail', params: { id: executionId } })
}

onMounted(() => {
  void loadAll()
  // 进入页面即尝试恢复最近一次多智能体运行的展示，没有运行时静默保持「未运行」
  void discoverRun()
})
onBeforeUnmount(disconnectStream)
</script>

<template>
  <div class="dispatch-task page">
    <header class="page-head">
      <div>
        <h1>{{ task?.title || '任务详情' }}</h1>
        <p class="muted">
          <a-tag size="small" :color="statusColor(task?.status || '')">{{ task?.status || '-' }}</a-tag>
          <span class="small"> {{ task?.mode }} · {{ task?.assigneeType }} · {{ task?.assigneeName || task?.assigneeId }}</span>
        </p>
      </div>
      <div class="head-actions">
        <a-button size="small" @click="router.push(`/dispatch/${projectId}`)"><template #icon><IconArrowLeft /></template>返回项目台</a-button>
        <span class="stream-hint small" :class="{ alive: streamAlive }">{{ streamAlive ? '事件流已连接' : '事件流未连接' }}</span>
        <a-button size="small" @click="loadAll"><template #icon><IconRefresh /></template>刷新</a-button>
        <a-button v-if="task?.workflowId" size="small" @click="openBinding">节点绑定</a-button>
        <a-button type="primary" size="small" :loading="saving" @click="runTask">执行任务</a-button>
      </div>
    </header>

    <a-spin :loading="loading" style="width: 100%">
      <div class="task-layout">
        <div class="task-left">
          <section class="panel">
            <div class="section-h"><b>任务信息</b><span class="muted small">{{ task?.id }}</span></div>
            <div class="meta-grid">
              <div><span class="muted small">角色编码</span><b>{{ task?.roleCode || '-' }}</b></div>
              <div><span class="muted small">工作流</span><b>{{ task?.workflowId || '-' }}</b></div>
              <div><span class="muted small">节点</span><b>{{ task?.nodeId || '-' }}</b></div>
              <div><span class="muted small">执行 ID</span><b>{{ task?.executionId || '-' }}</b></div>
              <div><span class="muted small">创建人</span><b>{{ task?.createdBy || '-' }}</b></div>
              <div><span class="muted small">更新时间</span><b>{{ task?.updatedAt || '-' }}</b></div>
            </div>
            <div v-if="task?.dependsOn?.length" class="deps">
              <span class="muted small">前置任务：</span>
              <a-tag v-for="d in task.dependsOn" :key="d" size="small" color="blue">{{ d }}</a-tag>
            </div>
            <div v-if="task?.acceptJson" class="json-block"><span class="muted small">验收记录</span><pre>{{ prettyJson(task.acceptJson) }}</pre></div>
          </section>

          <section class="panel">
            <div class="section-h"><b>委派 / 流转</b></div>
            <div class="action-grid">
              <div class="action-card">
                <b>派发给同事或智能体</b>
                <a-radio-group v-model="delegateForm.assigneeType" size="small">
                  <a-radio value="USER">同事</a-radio>
                  <a-radio value="AGENT">智能体</a-radio>
                </a-radio-group>
                <a-select v-model="delegateForm.assigneeId" placeholder="选择新负责人" size="small">
                  <a-option v-for="opt in assigneeOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</a-option>
                </a-select>
                <a-input v-model="delegateForm.content" placeholder="委派说明（可选）" size="small" />
                <a-button type="primary" size="small" :loading="saving" @click="submitDelegate">确认委派</a-button>
              </div>
              <div class="action-card">
                <b>任务状态流转</b>
                <a-select v-model="transitionForm.status" placeholder="选择目标状态" size="small">
                  <a-option v-for="s in nextStatuses" :key="s" :value="s">{{ s }}</a-option>
                </a-select>
                <a-input v-model="transitionForm.opinion" placeholder="流转意见（可选）" size="small" />
                <a-button size="small" :loading="saving" @click="submitTransition">确认流转</a-button>
                <a-button v-if="task?.status === 'review'" size="small" type="primary" status="success" @click="acceptVisible = true">验收通过</a-button>
              </div>
            </div>
          </section>

          <section class="panel">
            <div class="section-h">
              <b>定时调度</b>
              <span class="small">
                <a-tag v-if="hasSchedule" size="small" :color="scheduleRunning ? 'green' : 'gray'">
                  {{ scheduleRunning ? '已启用' : '已停止' }}
                </a-tag>
                <a-tag v-else size="small">手动任务</a-tag>
              </span>
            </div>
            <div class="meta-grid">
              <div><span class="muted small">调度方式</span><b>{{ scheduleTypeLabel(task?.scheduleType) }}</b></div>
              <div><span class="muted small">下次执行</span><b>{{ task?.nextFireAt || '-' }}</b></div>
              <div><span class="muted small">上次执行</span><b>{{ task?.lastFireAt || '-' }}</b></div>
              <div><span class="muted small">连续重试</span><b>{{ task?.retryCount ?? 0 }} 次</b></div>
              <div><span class="muted small">时区</span><b>{{ task?.scheduleZone || 'Asia/Shanghai' }}</b></div>
              <div><span class="muted small">最近执行 ID</span><b>{{ task?.executionId || '-' }}</b></div>
            </div>

            <a-form layout="vertical" :model="scheduleForm" class="schedule-form">
              <a-form-item label="调度方式">
                <a-radio-group v-model="scheduleForm.scheduleType" size="small">
                  <a-radio value="CRON">Cron 表达式</a-radio>
                  <a-radio value="INTERVAL">固定间隔</a-radio>
                  <a-radio value="ONCE">一次性</a-radio>
                </a-radio-group>
              </a-form-item>
              <a-form-item v-if="scheduleForm.scheduleType === 'CRON'" label="Cron 表达式">
                <a-input v-model="scheduleForm.cronExpression" placeholder="秒 分 时 日 月 周，例如 0 0 9 * * ?" />
              </a-form-item>
              <a-form-item v-else-if="scheduleForm.scheduleType === 'INTERVAL'" label="间隔秒数（最小 60 秒）">
                <a-input-number v-model="scheduleForm.intervalSeconds" :min="60" :step="60" style="width: 100%" />
              </a-form-item>
              <a-form-item v-else label="执行时间">
                <a-date-picker
                  v-model="scheduleForm.runAt" show-time value-format="YYYY-MM-DD HH:mm:ss"
                  placeholder="选择一次性执行时间" style="width: 100%"
                />
              </a-form-item>
              <a-form-item label="时区">
                <a-input v-model="scheduleForm.scheduleZone" placeholder="Asia/Shanghai" />
              </a-form-item>
              <a-form-item>
                <a-checkbox v-model="scheduleForm.scheduleEnabled">保存后立即启用调度</a-checkbox>
              </a-form-item>
              <div class="schedule-bar">
                <a-button size="small" :loading="previewing" @click="previewSchedule">预览执行时间</a-button>
                <a-button type="primary" size="small" :loading="scheduleSaving" @click="saveSchedule">保存配置</a-button>
                <a-button v-if="hasSchedule && !scheduleRunning" size="small" status="success" @click="toggleSchedule('start')">启动</a-button>
                <a-button v-if="hasSchedule && scheduleRunning" size="small" @click="toggleSchedule('stop')">停止</a-button>
                <a-button v-if="hasSchedule && scheduleRunning" size="small" @click="toggleSchedule('pause')">暂停</a-button>
                <a-button v-if="hasSchedule" size="small" @click="toggleSchedule('resume')">恢复</a-button>
                <a-button v-if="hasSchedule" size="small" @click="toggleSchedule('fire')">立即触发</a-button>
                <a-button size="small" @click="openExecution">查看产物</a-button>
              </div>
            </a-form>
            <div v-if="previewResult?.fireTimes?.length" class="preview-block">
              <span class="muted small">后续 {{ previewResult.fireTimes.length }} 次执行（{{ previewResult.zone }}）</span>
              <a-tag v-for="(t, i) in previewResult.fireTimes" :key="i" size="small" color="arcoblue">{{ t }}</a-tag>
            </div>
          </section>

          <section class="panel">
            <div class="section-h">
              <b>多智能体运行</b>
              <span class="small">
                <a-tag v-if="run" size="small" :color="runStatusColor(run.status)">{{ runStatusLabel(run.status) }}</a-tag>
                <span v-else class="muted">未运行</span>
              </span>
            </div>
            <div class="run-bar">
              <a-radio-group v-model="runForm.mode" size="small" :disabled="runBusy">
                <a-radio value="GROUP">群内分工</a-radio>
                <a-radio value="SUPERVISOR">主控派活</a-radio>
              </a-radio-group>
              <a-button type="primary" size="small" :loading="runBusy" ghost @click="startRun">启动协作</a-button>
              <a-button v-if="run && ['RUNNING','SETTLING'].includes(run.status)" size="small" status="danger" @click="cancelRun">取消</a-button>
              <a-button v-if="run && run.status === 'STALLED'" size="small" status="success" @click="resumeRun">恢复</a-button>
            </div>
            <template v-if="run">
              <div class="meta-grid run-meta">
                <div><span class="muted small">根智能体</span><b>{{ run.rootAgentName }}</b></div>
                <div><span class="muted small">批次 / 上限</span><b>{{ run.batchSeq }} · 深度 {{ run.maxDepth }} · 人数 {{ run.maxAgents }}</b></div>
                <div><span class="muted small">连续停滞</span><b>{{ run.stallCount }} 轮</b></div>
              </div>
              <p v-if="run.summary" class="muted small run-summary">{{ run.summary }}</p>
              <div v-if="run.delegations.length" class="delegation-list">
                <div v-for="d in run.delegations" :key="d.id" class="delegation-item">
                  <div class="dl-head">
                    <a-tag size="small" color="arcoblue">批次 {{ d.batchNo }}</a-tag>
                    <b>{{ d.fromAgentName }}</b>
                    <span class="muted">→</span>
                    <b>{{ d.toAgentName }}</b>
                    <a-tag size="small" :color="delegationColor(d.status)">{{ d.status }}</a-tag>
                    <span class="muted small">深度 {{ d.depth }} · {{ d.tokens }} tokens</span>
                  </div>
                  <p v-if="d.resultText" class="dl-result">{{ d.resultText }}</p>
                  <p v-else-if="d.errorMessage" class="dl-error">{{ d.errorMessage }}</p>
                </div>
              </div>
              <p v-else class="muted small">本次运行还没有委派记录</p>
            </template>
          </section>

          <section class="panel">
            <div class="section-h"><b>沟通评论</b><span class="muted small">@ 仅作展示，不触发真实委派</span></div>
            <a-textarea v-model="commentForm.content" placeholder="写下沟通内容，支持 @同事姓名" :auto-size="{ minRows: 3, maxRows: 6 }" />
            <div class="comment-bar">
              <a-select v-model="commentForm.visibility" size="small" style="width: 140px">
                <a-option value="GROUP">项目组可见</a-option>
                <a-option value="DIRECT">定向可见</a-option>
              </a-select>
              <a-input v-model="commentForm.mentions" placeholder="提及人（逗号分隔，仅展示）" size="small" style="flex: 1" />
              <a-button type="primary" size="small" :loading="saving" @click="submitComment">发送</a-button>
            </div>
          </section>
        </div>

        <!-- 事件时间线：所有头像统一使用 AgentAvatar -->
        <section class="panel timeline-panel">
          <div class="section-h"><b>任务时间线</b><span class="muted small">{{ events.length }} 条 · SSE 实时增量</span></div>
          <div v-if="events.length" class="timeline">
            <div v-for="ev in events" :key="ev.id" class="timeline-item">
              <AgentAvatar
                :series="eventAgent(ev.actorId)?.avatarSeries" :shape="eventAgent(ev.actorId)?.avatarShape"
                :palette="eventAgent(ev.actorId)?.avatarPalette" :seed="eventSeed(ev.actorId)"
                :size="32" :label="ev.actorName || ev.actorId"
              />
              <div class="timeline-body">
                <p class="tl-head">
                  <a-tag size="small">{{ eventLabel(ev.type) }}</a-tag>
                  <b>{{ ev.actorName || ev.actorId }}</b>
                  <span class="muted small">{{ ev.createdAt }}</span>
                </p>
                <p class="tl-content">{{ ev.content || '（无正文）' }}</p>
                <p v-if="ev.visibility === 'DIRECT'" class="muted small">定向可见</p>
              </div>
            </div>
          </div>
          <a-empty v-else description="暂无事件" />
        </section>
      </div>
    </a-spin>

    <a-modal v-model:visible="acceptVisible" title="任务验收" :confirm-loading="saving" @ok="submitAccept">
      <a-form layout="vertical" :model="acceptForm">
        <a-form-item label="验收证据" required><a-textarea v-model="acceptForm.evidence" placeholder="填写可核验的证据" /></a-form-item>
        <a-form-item label="验收意见"><a-textarea v-model="acceptForm.opinion" :auto-size="{ minRows: 2, maxRows: 3 }" /></a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<style scoped>
.page { padding: 20px 26px; background: #f7f9fc; min-height: 100%; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 16px; }
.page-head h1 { margin: 4px 0; font-size: 22px; }
.page-head p { margin: 0; }
.head-actions { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; justify-content: flex-end; }
.stream-hint { color: #9aa4b2; }
.stream-hint.alive { color: #52a838; }
.panel { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px rgba(31,56,88,.04); margin-bottom: 16px; }
.section-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 12px; }
.task-layout { display: grid; grid-template-columns: minmax(0, 1.6fr) minmax(300px, 1fr); gap: 16px; align-items: start; }
.meta-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.meta-grid > div { display: flex; flex-direction: column; gap: 3px; min-width: 0; word-break: break-all; }
.deps { margin-top: 14px; }
.json-block { margin-top: 14px; }
.json-block pre { margin: 6px 0 0; padding: 10px; background: #f8fafc; border: 1px solid #eef1f6; border-radius: 8px; font-size: 12px; white-space: pre-wrap; word-break: break-all; }
.action-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.action-card { display: flex; flex-direction: column; gap: 8px; padding: 12px; border: 1px solid #eef1f6; border-radius: 10px; }
.action-card > b { font-size: 13px; }
.comment-bar { display: flex; gap: 8px; margin-top: 10px; }
.schedule-form { margin-top: 14px; }
.schedule-bar { display: flex; gap: 8px; flex-wrap: wrap; }
.preview-block { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; margin-top: 12px; }
.run-bar { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.run-meta { margin-top: 12px; }
.run-summary { margin: 10px 0 0; line-height: 1.6; }
.delegation-list { display: flex; flex-direction: column; gap: 8px; margin-top: 12px; }
.delegation-item { padding: 10px; border: 1px solid #eef1f6; border-radius: 10px; background: #fbfcfe; }
.dl-head { display: flex; gap: 6px; align-items: center; flex-wrap: wrap; font-size: 13px; }
.dl-result { margin: 6px 0 0; font-size: 12px; color: #4a5568; white-space: pre-wrap; max-height: 120px; overflow: auto; }
.dl-error { margin: 6px 0 0; font-size: 12px; color: #c0392b; }
.timeline-panel { position: sticky; top: 12px; max-height: calc(100vh - 40px); overflow: auto; }
.timeline { display: flex; flex-direction: column; }
.timeline-item { display: flex; gap: 10px; padding: 10px 0; border-bottom: 1px dashed #eef1f6; }
.timeline-item:last-child { border-bottom: none; }
.timeline-body { flex: 1; min-width: 0; }
.tl-head { display: flex; align-items: center; gap: 6px; margin: 0 0 5px; }
.tl-content { margin: 0; font-size: 13px; line-height: 1.6; white-space: pre-wrap; word-break: break-word; }
.muted { color: #7a869a; }
.small { font-size: 12px; }
@media (max-width: 1080px) { .task-layout, .action-grid, .meta-grid { grid-template-columns: 1fr; } }
</style>
