<script setup lang="ts">
/**
 * 门户 · 智能体在线使用页
 * ------------------------------------------------------------------
 * 1. 入口：门户「立即使用」→ 登录校验 → 本页；
 * 2. 形态判定：无 workflowId 为对话问答型，直接与大模型多轮对话；
 *    有 workflowId 为流程执行型，在线发起工作流并展示执行反馈；
 * 3. 输出物留存：对话消息与工作流执行记录均写在后端，
 *    流程执行完成后可通过回放接口查看节点输出并导出 JSON；
 * 4. 全部数据来自真实后端接口，不使用本地 Mock。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconArrowLeft, IconCheckCircle, IconCloseCircle, IconDelete, IconDown, IconDownload,
  IconLoading, IconPlus, IconRefresh, IconRight, IconSend
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { openStream } from '@/api/http'
import { openExecutionStream, runtime } from '@/api/runtime'
import { useSettingsStore } from '@/stores/settings'
import { useUserStore } from '@/stores/user'
import type {
  Agent, ChatSession, ExecutionReplayView, ExecutionReplayNode, ExecutionView, HitlView
} from '@/types'

const route = useRoute()
const router = useRouter()
const user = useUserStore()
const settings = useSettingsStore()

const agentId = computed(() => String(route.params.id || ''))
const agent = ref<Agent | null>(null)
const loading = ref(true)
const pageError = ref('')

/** 流程型智能体：绑定工作流即走在线执行，否则走对话问答 */
const isWorkflowAgent = computed(() => !!agent.value?.workflowId)
const modeLabel = computed(() => isWorkflowAgent.value ? '流程编排' : '对话问答')
const workflowName = ref('')

function errorText(reason: unknown): string {
  return reason instanceof Error ? reason.message : String(reason || '未知错误')
}

/* ---------------- 展示格式化 ---------------- */
function fmtNum(n: number): string {
  return n >= 10000 ? `${(n / 10000).toFixed(1)}万` : String(n ?? 0)
}
function fmtDate(v?: string): string {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return v
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
function fmtTime(v?: string): string {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return v
  return `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}
function fmtDur(ms: number): string {
  if (!ms || ms < 0) return '—'
  if (ms < 1000) return `${ms}ms`
  if (ms < 60000) return `${(ms / 1000).toFixed(1)}s`
  return `${Math.floor(ms / 60000)}m${Math.round((ms % 60000) / 1000)}s`
}

/* ---------------- 对话问答 ---------------- */
const sessions = ref<ChatSession[]>([])
const activeSessionId = ref('')
const messages = ref<ChatSession['messages']>([])
const input = ref('')
const sending = ref(false)
const elapsed = ref(0)
const lastTokens = ref(0)
const lastLatency = ref(0)
const scrollRef = ref<HTMLElement | null>(null)
let elapsedTimer: number | undefined

function startElapsed() {
  elapsed.value = 0
  stopElapsed()
  elapsedTimer = window.setInterval(() => { elapsed.value += 1 }, 1000)
}
function stopElapsed() {
  if (elapsedTimer) { clearInterval(elapsedTimer); elapsedTimer = undefined }
}

/** 刷新当前智能体的历史会话（后端按登录人隔离） */
async function refreshSessions() {
  const list = await api.listSessions()
  sessions.value = list
    .filter(s => s.agentId === agentId.value)
    .sort((a, b) => String(b.updatedAt).localeCompare(String(a.updatedAt)))
}

function newChat() {
  activeSessionId.value = ''
  messages.value = []
  input.value = ''
  lastTokens.value = 0
  lastLatency.value = 0
  scrollToBottom()
}

function selectSession(s: ChatSession) {
  activeSessionId.value = s.id
  messages.value = s.messages.slice()
  lastTokens.value = 0
  lastLatency.value = 0
  scrollToBottom()
}

function removeSession(s: ChatSession) {
  Modal.confirm({
    title: '删除会话',
    content: `确定删除「${s.title || '未命名会话'}」？删除后历史消息不可恢复。`,
    okText: '删除',
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.deleteSession(s.id)
        if (activeSessionId.value === s.id) newChat()
        await refreshSessions()
        Message.success('会话已删除')
      } catch (e) {
        Message.error(`删除失败：${errorText(e)}`)
      }
    }
  })
}

function scrollToBottom() {
  nextTick(() => {
    const el = scrollRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

/** 发送消息：首次自动创建会话，SSE 流式接收思考过程与正文（打字机效果） */
async function send() {
  const text = input.value.trim()
  if (!text || sending.value) return
  if (!agent.value) return
  input.value = ''
  messages.value.push({ role: 'user', content: text, time: new Date().toISOString() })
  sending.value = true
  startElapsed()
  scrollToBottom()
  try {
    let sid = activeSessionId.value
    if (!sid) {
      const session = await api.startSession({
        agentId: agent.value.id,
        agentName: agent.value.name,
        title: text.slice(0, 24),
        modelId: agent.value.modelId
      })
      sid = session.id
      activeSessionId.value = sid
    }
    // 本地流式助手消息：思考过程与正文随 SSE 分片逐步填充
    const streamMsg: ChatSession['messages'][number] = {
      role: 'assistant', content: '', thinking: '', time: new Date().toISOString(), streaming: true
    }
    messages.value.push(streamMsg)
    scrollToBottom()
    await openStream('/v1/chat/stream', { sessionId: sid, content: text }, (event, data) => {
      const piece = String(data.text ?? '')
      if (event === 'thinking') {
        streamMsg.thinking = (streamMsg.thinking || '') + piece
        scrollToBottom()
      } else if (event === 'delta') {
        // 正文开始输出后自动收起思考过程
        if (streamMsg.thinking && streamMsg.thinkOpen !== false) streamMsg.thinkOpen = false
        streamMsg.content += piece
        scrollToBottom()
      } else if (event === 'done') {
        lastTokens.value = Number(data.tokens ?? 0)
        lastLatency.value = Number(data.latencyMs ?? 0)
        if (data.sessionId) activeSessionId.value = String(data.sessionId)
      } else if (event === 'error') {
        throw new Error(String(data.message ?? '回复失败'))
      }
    })
    streamMsg.streaming = false
    await refreshSessions()
  } catch (e) {
    messages.value.push({
      role: 'assistant',
      content: `（系统提示）本次请求失败：${errorText(e)}`,
      time: new Date().toISOString()
    })
    Message.error(`回复失败：${errorText(e)}`)
  } finally {
    sending.value = false
    stopElapsed()
    scrollToBottom()
  }
}

/** 空态推荐问题：点击直接发送 */
function askPreset(q: string) {
  input.value = q
  void send()
}

/* ---------------- 流程执行 ---------------- */
const taskInput = ref('')
const execution = ref<ExecutionView | null>(null)
const replay = ref<ExecutionReplayView | null>(null)
const replayLoading = ref(false)
const executing = ref(false)
const runElapsed = ref(0)
const recentExecutions = ref<ExecutionView[]>([])
const hitlOpinion = ref('')
let stopStream: (() => void) | null = null
let pollTimer: number | undefined
let runTimer: number | undefined

const isTerminal = computed(() => {
  const s = execution.value?.status
  return s === 'SUCCESS' || s === 'FAILED' || s === 'CANCELLED'
})
const outputNodes = computed<ExecutionReplayNode[]>(() =>
  replay.value ? replay.value.nodes.filter(n => n.output !== null && n.output !== undefined) : []
)
const statusLabel = computed(() => {
  const map: Record<string, string> = {
    RUNNING: '执行中', WAITING_HITL: '待人工确认', SUCCESS: '执行成功', FAILED: '执行失败', CANCELLED: '已取消'
  }
  return map[execution.value?.status || ''] || execution.value?.statusText || '待发起'
})
/** 流程入参提示：来自智能体配置的输入参数定义 */
const inputHint = computed(() => {
  const list = agent.value?.inputs || []
  if (!list.length) return '可直接输入任务内容；如需结构化入参，可输入 JSON 对象。'
  return `可输入任务内容；若需结构化入参，请按 JSON 传入：${list.map(i => i.name).join(' / ')}`
})

function startRunTimer() {
  runElapsed.value = 0
  stopRunTimer()
  runTimer = window.setInterval(() => { runElapsed.value += 1 }, 1000)
}
function stopRunTimer() {
  if (runTimer) { clearInterval(runTimer); runTimer = undefined }
}
function stopPolling() {
  if (pollTimer) { clearInterval(pollTimer); pollTimer = undefined }
}
function stopStreaming() {
  if (stopStream) { stopStream(); stopStream = null }
}

/** 发起执行：纯文本自动包装为 input/query，JSON 则按结构化入参提交 */
async function runNow() {
  if (!agent.value?.workflowId || executing.value) return
  const raw = taskInput.value.trim()
  if (!raw) { Message.warning('请输入任务内容后再执行'); return }
  let payload: Record<string, unknown>
  if (raw.startsWith('{')) {
    try {
      payload = JSON.parse(raw) as Record<string, unknown>
    } catch {
      Message.error('入参 JSON 格式不正确，请检查后重试')
      return
    }
  } else {
    payload = { input: raw, query: raw, content: raw }
  }
  executing.value = true
  execution.value = null
  replay.value = null
  startRunTimer()
  try {
    const created = await runtime.runWorkflow(agent.value.workflowId, payload)
    applyExecution(created)
    watchExecution(created.id)
    await loadRecentExecutions()
  } catch (e) {
    executing.value = false
    stopRunTimer()
    Message.error(`执行发起失败：${errorText(e)}`)
  }
}

/** 订阅 SSE，异常时降级为轮询，保证最终能拿到执行结果 */
function watchExecution(id: string) {
  stopStreaming()
  stopPolling()
  stopStream = openExecutionStream(id, {
    onSnapshot: applyExecution,
    onDone: (e) => { applyExecution(e); stopStreaming() },
    onHitl: (_hitl: HitlView) => { void refreshExecution(id) },
    onError: () => { startPolling(id) }
  })
  // SSE 只覆盖执行过程，兜底轮询用于弱网或长执行场景
  startPolling(id)
}

function startPolling(id: string) {
  stopPolling()
  pollTimer = window.setInterval(() => {
    void refreshExecution(id)
  }, 3000)
}

async function refreshExecution(id: string) {
  try {
    const fresh = await runtime.getExecution(id)
    applyExecution(fresh)
  } catch {
    stopPolling()
  }
}

/** 执行快照落地：终态时停止计时、拉取回放输出并刷新历史执行 */
function applyExecution(e: ExecutionView) {
  if (!e?.id) return
  execution.value = e
  if (e.status === 'SUCCESS' || e.status === 'FAILED' || e.status === 'CANCELLED') {
    executing.value = false
    stopRunTimer()
    stopStreaming()
    stopPolling()
    void loadReplay(e.id)
    void loadRecentExecutions()
    if (e.status === 'SUCCESS') Message.success('执行完成，结果与输出物已留存')
    else if (e.status === 'FAILED') Message.error(`执行失败：${e.errorMessage || '请查看节点明细'}`)
  } else if (e.status === 'WAITING_HITL') {
    executing.value = false
    stopRunTimer()
  }
}

/** 回放：读取节点输出物（后端按执行编号持久化） */
async function loadReplay(id: string) {
  if (replay.value?.executionId === id) return
  replayLoading.value = true
  try {
    replay.value = await runtime.replayExecution(id)
  } catch (e) {
    Message.error(`输出物读取失败：${errorText(e)}`)
  } finally {
    replayLoading.value = false
  }
}

/** 最近执行记录：入口左栏展示，点击可回看输出物 */
async function loadRecentExecutions() {
  if (!agent.value?.workflowId) return
  try {
    const list = await runtime.listExecutions({ workflowId: agent.value.workflowId, mine: true })
    recentExecutions.value = list.slice(0, 12)
  } catch {
    // 执行历史加载失败不阻塞主流程
  }
}

/** 查看历史执行：运行中继续订阅，已结束直接回放 */
async function viewExecution(e: ExecutionView) {
  execution.value = e
  replay.value = null
  taskInput.value = ''
  runElapsed.value = 0
  if (e.status === 'RUNNING' || e.status === 'WAITING_HITL') {
    executing.value = true
    startRunTimer()
    watchExecution(e.id)
  } else {
    executing.value = false
    await loadReplay(e.id)
  }
}

function resetRun() {
  stopStreaming()
  stopPolling()
  stopRunTimer()
  execution.value = null
  replay.value = null
  taskInput.value = ''
  executing.value = false
  runElapsed.value = 0
  hitlOpinion.value = ''
}

/** 人工确认：同意后工作流继续，驳回则终止 */
async function decideHitl(approved: boolean) {
  if (!execution.value) return
  executing.value = true
  startRunTimer()
  try {
    const fresh = await runtime.resumeExecution(execution.value.id, approved, hitlOpinion.value.trim())
    applyExecution(fresh)
    watchExecution(fresh.id)
    Message.success(approved ? '已确认，继续执行' : '已驳回本次执行')
  } catch (e) {
    executing.value = false
    Message.error(`处理失败：${errorText(e)}`)
  }
}

async function cancelRun() {
  if (!execution.value) return
  try {
    const fresh = await runtime.cancelExecution(execution.value.id)
    applyExecution(fresh)
    Message.info('执行已取消')
  } catch (e) {
    Message.error(`取消失败：${errorText(e)}`)
  }
}

/* ---------------- 输出物留存 ---------------- */
function pretty(value: unknown): string {
  if (typeof value === 'string') return value
  try { return JSON.stringify(value, null, 2) } catch { return String(value) }
}

/** 导出执行结果：执行信息 + 各节点输出，落地为本地 JSON 文件 */
function downloadResult() {
  if (!execution.value) return
  // 优先使用回放数据（含节点输出物），回放未就绪时退回执行快照的节点轨迹
  const nodes = replay.value
    ? replay.value.nodes.map(n => ({
      节点: n.label,
      类型: n.nodeType,
      状态: n.status,
      耗时毫秒: n.durationMs,
      输出物: n.output
    }))
    : execution.value.nodes.map(n => ({
      节点: n.label,
      类型: n.nodeType,
      状态: n.status,
      耗时毫秒: n.durationMs
    }))
  const payload = {
    执行编号: execution.value.id,
    工作流: execution.value.workflowName || workflowName.value,
    状态: statusLabel.value,
    开始时间: execution.value.startedAt,
    结束时间: execution.value.finishedAt,
    耗时毫秒: execution.value.durationMs,
    发起人: execution.value.initiator,
    节点: nodes
  }
  const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `执行结果-${(execution.value.workflowName || 'workflow')}-${execution.value.id}.json`
  a.click()
  URL.revokeObjectURL(url)
  Message.success('执行结果已导出')
}

/* ---------------- 首屏加载 ---------------- */
async function loadPage() {
  if (!agentId.value) { pageError.value = '缺少智能体编号'; loading.value = false; return }
  loading.value = true
  try {
    const [a, s] = await Promise.allSettled([api.getAgent(agentId.value), api.listSessions()])
    if (a.status === 'fulfilled') agent.value = a.value || null
    else pageError.value = `智能体加载失败：${errorText(a.reason)}`
    if (!agent.value) {
      pageError.value = pageError.value || '未找到该智能体'
      loading.value = false
      return
    }
    if (s.status === 'fulfilled' && !isWorkflowAgent.value) {
      sessions.value = s.value
        .filter(item => item.agentId === agentId.value)
        .sort((x, y) => String(y.updatedAt).localeCompare(String(x.updatedAt)))
    }
    if (isWorkflowAgent.value) {
      try {
        const wf = await api.getWorkflow(agent.value.workflowId as string)
        workflowName.value = wf?.name || ''
      } catch {
        workflowName.value = ''
      }
      await loadRecentExecutions()
    }
  } finally {
    loading.value = false
  }
}

watch(messages, () => scrollToBottom(), { deep: true })

onMounted(() => {
  // 路由守卫已做登录拦截，这里再兜底一次，避免直接访问时出现空页面
  if (!user.isLoggedIn) {
    router.replace({ path: '/login', query: { redirect: route.fullPath } })
    return
  }
  void loadPage()
})

onBeforeUnmount(() => {
  stopElapsed()
  stopRunTimer()
  stopPolling()
  stopStreaming()
})
</script>

<template>
  <div class="pa">
    <!-- 顶部栏：平台品牌 + 返回门户 -->
    <header class="pa-top">
      <div class="brand" @click="router.push('/portal')">
        <img v-if="settings.data.logo" class="brand-logo" :src="settings.data.logo" alt="平台 LOGO" />
        <span v-else class="brand-mark">{{ settings.logoChar }}</span>
        <div class="brand-txt">
          <b>{{ settings.data.platformName }}</b>
          <small>智能体在线使用</small>
        </div>
      </div>
      <div class="top-actions">
        <span class="user-name">{{ user.name }}</span>
        <button class="top-btn" @click="router.push('/portal')">
          <IconArrowLeft /> 返回门户
        </button>
      </div>
    </header>

    <div v-if="loading" class="page-state">
      <IconLoading class="spin" :size="26" />
      <span>正在加载智能体…</span>
    </div>

    <div v-else-if="!agent || pageError" class="page-state error">
      <IconCloseCircle :size="30" />
      <span>{{ pageError || '未找到该智能体' }}</span>
      <button class="top-btn" @click="router.push('/portal')">返回门户</button>
    </div>

    <div v-else-if="agent.status !== '已上线'" class="page-state error">
      <IconCloseCircle :size="30" />
      <span>该智能体当前状态为「{{ agent.status }}」，暂不可在线使用。</span>
      <button class="top-btn" @click="router.push('/portal')">返回门户</button>
    </div>

    <div v-else class="pa-body">
      <!-- 左栏：对话历史 / 执行记录 -->
      <aside class="side">
        <button class="new-btn" @click="isWorkflowAgent ? resetRun() : newChat()">
          <IconPlus /> {{ isWorkflowAgent ? '新建执行' : '新建对话' }}
        </button>
        <div class="side-title">{{ isWorkflowAgent ? '执行记录' : '历史对话' }}</div>
        <div class="side-list">
          <template v-if="!isWorkflowAgent">
            <div
              v-for="s in sessions" :key="s.id" class="side-item"
              :class="{ active: s.id === activeSessionId }" @click="selectSession(s)"
            >
              <div class="si-t">{{ s.title || '未命名会话' }}</div>
              <div class="si-m">{{ fmtTime(s.updatedAt) }} · {{ s.messages.length }} 条消息</div>
              <button class="si-del" title="删除会话" @click.stop="removeSession(s)"><IconDelete /></button>
            </div>
            <div v-if="!sessions.length" class="side-empty">暂无历史对话，发送第一条消息即可创建</div>
          </template>
          <template v-else>
            <div
              v-for="e in recentExecutions" :key="e.id" class="side-item"
              :class="{ active: e.id === execution?.id }" @click="viewExecution(e)"
            >
              <div class="si-t">{{ e.workflowName || workflowName || '流程执行' }}</div>
              <div class="si-m">
                <span class="dot" :class="e.status.toLowerCase()"></span>
                {{ e.statusText }} · {{ fmtTime(e.startedAt) }}
              </div>
            </div>
            <div v-if="!recentExecutions.length" class="side-empty">暂无执行记录，发起一次执行后自动留存</div>
          </template>
        </div>
      </aside>

      <!-- 主区 -->
      <main class="main">
        <header class="main-head">
          <span class="head-avatar">{{ agent.name.slice(0, 1) }}</span>
          <div class="head-txt">
            <div class="head-name-row">
              <b>{{ agent.name }}</b>
              <span class="head-badge">{{ modeLabel }}</span>
              <span class="head-form">{{ agent.form }}</span>
            </div>
            <p class="head-desc">{{ agent.description }}</p>
          </div>
        </header>

        <!-- 对话问答 -->
        <template v-if="!isWorkflowAgent">
          <div ref="scrollRef" class="chat-scroll">
            <div v-if="!messages.length" class="chat-empty">
              <span class="empty-avatar">{{ agent.name.slice(0, 1) }}</span>
              <h3>你好，我是{{ agent.name }}</h3>
              <p>{{ agent.description }}</p>
              <div class="presets">
                <button v-for="q in ['你能帮我做什么？', '请介绍一下你的能力', '给我一个典型使用示例']"
                        :key="q" class="preset" @click="askPreset(q)">{{ q }}</button>
              </div>
            </div>

            <div v-for="(m, i) in messages" :key="i" class="msg" :class="m.role">
              <span class="msg-avatar">{{ m.role === 'user' ? (user.name.slice(0, 1) || '我') : agent.name.slice(0, 1) }}</span>
              <div class="msg-bubble">
                <div class="msg-role">{{ m.role === 'user' ? (user.name || '我') : agent.name }}</div>
                <!-- 思考过程：流式阶段自动展示，正文开始后自动收起，可手动展开回看 -->
                <div v-if="m.role === 'assistant' && m.thinking" class="msg-think">
                  <button type="button" class="think-toggle" @click="m.thinkOpen = m.thinkOpen === false">
                    <IconRight v-if="m.thinkOpen === false" :size="12" />
                    <IconDown v-else :size="12" />
                    <span>思考过程</span>
                  </button>
                  <div v-show="m.thinkOpen !== false" class="think-body">{{ m.thinking }}</div>
                </div>
                <div class="msg-content">
                  {{ m.content }}<span v-if="m.streaming && m.content" class="type-caret"></span>
                </div>
                <!-- 等待首片数据：思考与正文都还没到，展示打点动画 -->
                <div v-if="m.role === 'assistant' && m.streaming && !m.content && !m.thinking" class="thinking">
                  正在思考<span class="dots"><i></i><i></i><i></i></span> {{ elapsed }}s
                </div>
              </div>
            </div>
          </div>

          <div class="composer">
            <div class="composer-box">
              <textarea
                v-model="input" class="composer-input" rows="2"
                placeholder="输入问题，Enter 发送，Shift + Enter 换行"
                :disabled="sending"
                @keydown.enter.exact.prevent="send"
              ></textarea>
              <button class="send-btn" :disabled="sending || !input.trim()" title="发送" @click="send">
                <IconLoading v-if="sending" class="spin" />
                <IconSend v-else />
              </button>
            </div>
            <div class="composer-foot">
              <span>内容由 AI 生成，无法确保真实准确，仅供参考。</span>
              <span v-if="lastTokens" class="token-meta">本次 {{ lastTokens }} tokens · {{ fmtDur(lastLatency) }}</span>
            </div>
          </div>
        </template>

        <!-- 流程执行 -->
        <template v-else>
          <div class="run-scroll">
            <!-- 发起区 -->
            <section v-if="!execution" class="panel run-start">
              <h3>发起流程执行</h3>
              <p class="muted">
                该智能体以工作流方式运行{{ workflowName ? `（${workflowName}）` : '' }}，执行结果与节点输出会自动留存。
              </p>
              <textarea
                v-model="taskInput" class="run-input" rows="5"
                placeholder="请输入本次任务内容，例如：请汇总本周项目进展并生成周报"
              ></textarea>
              <div class="run-tip">{{ inputHint }}</div>
              <div class="run-actions">
                <button class="run-btn" :disabled="executing" @click="runNow">
                  <IconLoading v-if="executing" class="spin" /> 开始执行
                </button>
              </div>
            </section>

            <!-- 执行过程 -->
            <template v-else>
              <section class="panel exec-head">
                <div class="exec-left">
                  <span class="exec-state" :class="execution.status.toLowerCase()">
                    <IconLoading v-if="!isTerminal && execution.status !== 'WAITING_HITL'" class="spin" />
                    <IconCheckCircle v-else-if="execution.status === 'SUCCESS'" />
                    <IconCloseCircle v-else />
                    {{ statusLabel }}
                  </span>
                  <div class="exec-meta">
                    <b>{{ execution.workflowName || workflowName || '工作流执行' }}</b>
                    <span class="muted small">执行编号 {{ execution.id }} · 发起人 {{ execution.initiator || user.name }}</span>
                  </div>
                </div>
                <div class="exec-right">
                  <span class="muted small">{{ fmtDur(execution.durationMs || runElapsed * 1000) }}</span>
                  <button v-if="!isTerminal && execution.status !== 'WAITING_HITL'" class="top-btn" @click="cancelRun">取消执行</button>
                  <button class="top-btn" @click="resetRun"><IconRefresh /> 新建执行</button>
                </div>
              </section>

              <!-- 进度 -->
              <section v-if="!isTerminal" class="panel">
                <div class="progress-row">
                  <div class="progress-bar"><i :style="{ width: `${execution.progress || 0}%` }"></i></div>
                  <span class="muted small">
                    {{ execution.finishedNodes }}/{{ execution.totalNodes }} 节点
                    <template v-if="execution.currentNodeLabel"> · 当前：{{ execution.currentNodeLabel }}</template>
                  </span>
                </div>
                <!-- 人工确认 -->
                <div v-if="execution.status === 'WAITING_HITL' && execution.hitl" class="hitl">
                  <div class="hitl-title">
                    <b>需要人工确认：{{ execution.hitl.title }}</b>
                    <span class="muted small">风险等级 {{ execution.hitl.risk }} · 截止 {{ fmtTime(execution.hitl.deadline) }}</span>
                  </div>
                  <p v-if="execution.hitl.payload" class="hitl-payload">{{ execution.hitl.payload }}</p>
                  <textarea v-model="hitlOpinion" class="run-input" rows="2" placeholder="确认意见（可选）"></textarea>
                  <div class="run-actions">
                    <button class="run-btn" :disabled="executing" @click="decideHitl(true)">确认通过</button>
                    <button class="ghost-btn" :disabled="executing" @click="decideHitl(false)">驳回</button>
                  </div>
                </div>
              </section>

              <!-- 执行反馈 -->
              <section class="panel feedback" :class="execution.status.toLowerCase()">
                <div class="fb-title">
                  <IconCheckCircle v-if="execution.status === 'SUCCESS'" />
                  <IconCloseCircle v-else-if="execution.status === 'FAILED' || execution.status === 'CANCELLED'" />
                  <IconLoading v-else class="spin" />
                  <b>{{ statusLabel }}</b>
                </div>
                <p v-if="execution.status === 'SUCCESS'">
                  共 {{ execution.totalNodes }} 个节点全部执行完成，耗时 {{ fmtDur(execution.durationMs) }}。
                  执行记录与节点输出物已自动留存，可在左栏「执行记录」随时回看。
                </p>
                <p v-else-if="execution.status === 'FAILED'">{{ execution.errorMessage || '执行过程中出现异常，请查看节点明细后重试。' }}</p>
                <p v-else-if="execution.status === 'CANCELLED'">本次执行已取消，已产生的节点结果仍会保留在执行记录中。</p>
                <p v-else-if="execution.status === 'WAITING_HITL'">流程已暂停，等待人工确认后继续执行。</p>
                <p v-else>正在运行，预计 1-2 分钟完成，请稍候…</p>
              </section>

              <!-- 节点轨迹 -->
              <section class="panel">
                <div class="panel-h"><b>节点轨迹</b><span class="muted small">{{ execution.nodes.length }} 个节点</span></div>
                <div class="node-list">
                  <div v-for="n in execution.nodes" :key="n.nodeId" class="node-item">
                    <span class="node-dot" :class="n.status.toLowerCase()"></span>
                    <div class="node-info">
                      <b>{{ n.label }}</b>
                      <span class="muted small">{{ n.nodeType }} · {{ n.status }} · {{ fmtDur(n.durationMs) }}</span>
                    </div>
                  </div>
                  <div v-if="!execution.nodes.length" class="muted small">节点将在执行开始后实时展示。</div>
                </div>
              </section>

              <!-- 输出物留存 -->
              <section v-if="isTerminal" class="panel outputs">
                <div class="panel-h">
                  <div>
                    <b>输出物留存</b>
                    <span class="muted small"> {{ outputNodes.length ? `${outputNodes.length} 个节点产出，已随执行记录保存` : '本次执行未产生节点输出物' }}</span>
                  </div>
                  <button class="run-btn sm" @click="downloadResult"><IconDownload /> 导出执行结果</button>
                </div>
                <div v-if="replayLoading" class="muted small">正在读取输出物…</div>
                <div v-for="n in outputNodes" :key="n.nodeId" class="out-item">
                  <div class="out-h"><b>{{ n.label }}</b><span class="muted small">{{ n.nodeType }} · {{ fmtDur(n.durationMs) }}</span></div>
                  <pre class="out-body">{{ pretty(n.output) }}</pre>
                </div>
              </section>
            </template>
          </div>
        </template>
      </main>

      <!-- 右栏：智能体信息 -->
      <aside class="info">
        <span class="info-avatar">{{ agent.name.slice(0, 1) }}</span>
        <h2>{{ agent.name }}</h2>
        <div class="info-tags">
          <span class="chip">{{ modeLabel }}</span>
          <span class="chip soft">{{ agent.form }}</span>
        </div>
        <div class="info-owner">{{ agent.group }}</div>
        <div class="info-stats">
          <div><b>{{ fmtNum(agent.calls) }}</b><span>使用量</span></div>
          <div><b>{{ agent.version }}</b><span>版本</span></div>
          <div><b>{{ fmtDate(agent.updatedAt) }}</b><span>发布日期</span></div>
        </div>
        <div class="info-sec">
          <h4>应用简介</h4>
          <p>{{ agent.description }}</p>
        </div>
        <div v-if="agent.capabilities?.length" class="info-sec">
          <h4>能力清单</h4>
          <ul>
            <li v-for="c in agent.capabilities" :key="c">{{ c }}</li>
          </ul>
        </div>
        <div v-if="agent.hitl" class="info-note">该智能体含高风险动作，执行过程中需人工确认。</div>
      </aside>
    </div>
  </div>
</template>

<style scoped>
/* ============ 页面骨架 ============ */
.pa { min-height: 100vh; background: #f5f7fb; display: flex; flex-direction: column; color: #1d2129; }
.pa-top {
  height: 60px; padding: 0 24px; background: #fff; display: flex; align-items: center;
  justify-content: space-between; border-bottom: 1px solid #eef0f4; flex: none;
}
.brand { display: flex; align-items: center; gap: 10px; cursor: pointer; }
.brand-logo { width: 32px; height: 32px; border-radius: 8px; object-fit: cover; }
.brand-mark {
  width: 32px; height: 32px; border-radius: 8px; display: grid; place-items: center;
  color: #fff; font-weight: 700; background: linear-gradient(135deg, #4d6bfe, #7c5cff);
}
.brand-txt { display: flex; flex-direction: column; line-height: 1.2; }
.brand-txt b { font-size: 15px; }
.brand-txt small { font-size: 11px; color: #86909c; letter-spacing: .5px; }
.top-actions { display: flex; align-items: center; gap: 14px; }
.user-name { font-size: 13px; color: #4e5969; }
.top-btn {
  display: inline-flex; align-items: center; gap: 6px; height: 32px; padding: 0 14px;
  border: 1px solid #e5e6eb; border-radius: 8px; background: #fff; color: #4e5969;
  font-size: 13px; cursor: pointer; transition: all .15s;
}
.top-btn:hover { border-color: #4d6bfe; color: #4d6bfe; }

.page-state {
  flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center;
  gap: 12px; color: #86909c; font-size: 14px;
}
.page-state.error { color: #f53f3f; }

/* ============ 三栏布局 ============ */
.pa-body {
  flex: 1; min-height: 0; display: grid; grid-template-columns: 240px minmax(0, 1fr) 300px;
  gap: 16px; padding: 16px; max-width: 1560px; width: 100%; margin: 0 auto;
}
.side, .info, .main { background: #fff; border-radius: 14px; box-shadow: 0 2px 12px rgba(29,33,41,.04); }

/* 左栏 */
.side { padding: 14px; display: flex; flex-direction: column; min-height: 0; }
.new-btn {
  width: 100%; height: 38px; display: inline-flex; align-items: center; justify-content: center; gap: 6px;
  border: 1px solid #4d6bfe; color: #4d6bfe; background: #f2f5ff; border-radius: 9px;
  font-size: 14px; font-weight: 600; cursor: pointer; transition: all .15s;
}
.new-btn:hover { background: #4d6bfe; color: #fff; }
.side-title { margin: 16px 4px 8px; font-size: 12px; color: #86909c; }
.side-list { flex: 1; overflow-y: auto; min-height: 0; }
.side-item {
  position: relative; padding: 10px 30px 10px 10px; border-radius: 9px; cursor: pointer;
  margin-bottom: 4px; transition: background .15s;
}
.side-item:hover { background: #f7f8fa; }
.side-item.active { background: #eef2ff; }
.si-t {
  font-size: 13px; font-weight: 600; color: #1d2129; overflow: hidden;
  text-overflow: ellipsis; white-space: nowrap;
}
.si-m { margin-top: 3px; font-size: 11px; color: #86909c; display: flex; align-items: center; gap: 4px; }
.si-del {
  position: absolute; right: 6px; top: 50%; transform: translateY(-50%);
  border: none; background: transparent; color: #c9cdd4; cursor: pointer; opacity: 0;
  padding: 4px; border-radius: 6px;
}
.side-item:hover .si-del { opacity: 1; }
.si-del:hover { color: #f53f3f; background: #fff1f0; }
.side-empty { padding: 18px 8px; font-size: 12px; color: #a9aeb8; text-align: center; line-height: 1.6; }
.dot { width: 6px; height: 6px; border-radius: 50%; background: #c9cdd4; }
.dot.success { background: #00b42a; }
.dot.failed { background: #f53f3f; }
.dot.running { background: #4d6bfe; }
.dot.waiting_hitl { background: #ff7d00; }
.dot.cancelled { background: #86909c; }

/* 主区 */
.main { display: flex; flex-direction: column; min-height: 0; overflow: hidden; }
.main-head { display: flex; align-items: center; gap: 12px; padding: 16px 22px; border-bottom: 1px solid #f2f3f5; flex: none; }
.head-avatar, .empty-avatar, .info-avatar {
  display: grid; place-items: center; color: #fff; font-weight: 700;
  background: linear-gradient(135deg, #4d6bfe, #7c5cff);
}
.head-avatar { width: 42px; height: 42px; border-radius: 12px; font-size: 18px; flex: none; }
.head-txt { min-width: 0; }
.head-name-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.head-name-row b { font-size: 16px; }
.head-badge { font-size: 11px; color: #4d6bfe; background: #eef2ff; padding: 2px 8px; border-radius: 999px; }
.head-form { font-size: 11px; color: #86909c; }
.head-desc {
  margin: 4px 0 0; font-size: 12px; color: #86909c; overflow: hidden;
  text-overflow: ellipsis; white-space: nowrap;
}

/* 对话区 */
.chat-scroll { flex: 1; overflow-y: auto; padding: 24px 22px; min-height: 0; }
.chat-empty { max-width: 620px; margin: 48px auto; text-align: center; }
.empty-avatar { width: 64px; height: 64px; border-radius: 18px; font-size: 26px; margin: 0 auto 16px; }
.chat-empty h3 { margin: 0 0 8px; font-size: 20px; }
.chat-empty p { margin: 0; color: #86909c; font-size: 13px; line-height: 1.7; }
.presets { display: flex; flex-wrap: wrap; gap: 10px; justify-content: center; margin-top: 22px; }
.preset {
  padding: 8px 14px; border-radius: 999px; border: 1px solid #e5e6eb; background: #fff;
  color: #4e5969; font-size: 13px; cursor: pointer; transition: all .15s;
}
.preset:hover { border-color: #4d6bfe; color: #4d6bfe; background: #f7f9ff; }
.msg { display: flex; gap: 10px; margin-bottom: 22px; }
.msg.user { flex-direction: row-reverse; }
.msg-avatar {
  width: 34px; height: 34px; border-radius: 10px; display: grid; place-items: center;
  font-size: 13px; font-weight: 700; color: #fff; background: linear-gradient(135deg, #4d6bfe, #7c5cff); flex: none;
}
.msg.user .msg-avatar { background: linear-gradient(135deg, #00b42a, #23c343); }
.msg-bubble { max-width: min(680px, 78%); }
.msg.user .msg-bubble { text-align: right; }
.msg-role { font-size: 12px; color: #86909c; margin-bottom: 5px; }
.msg-content {
  display: inline-block; text-align: left; padding: 12px 14px; border-radius: 12px;
  background: #f7f8fa; font-size: 14px; line-height: 1.75; white-space: pre-wrap; word-break: break-word;
}
.msg.user .msg-content { background: #4d6bfe; color: #fff; }
/* 思考过程：可折叠块（灰底斜体小字），与正文气泡区分 */
.msg-think { margin-bottom: 8px; }
.think-toggle {
  display: inline-flex; align-items: center; gap: 4px; padding: 2px 8px;
  border: none; border-radius: 999px; cursor: pointer;
  background: #f2f3f5; color: #86909c; font-size: 12px;
}
.think-toggle:hover { background: #e8f3ff; color: #4d6bfe; }
.think-body {
  margin-top: 6px; padding: 10px 12px; border-radius: 10px;
  background: #f7f8fa; border-left: 3px solid #c9cdd4;
  color: #86909c; font-size: 12.5px; font-style: italic; line-height: 1.7;
  white-space: pre-wrap; word-break: break-word; text-align: left;
}
/* 打字机光标：流式输出时跟随正文闪烁 */
.type-caret {
  display: inline-block; width: 2px; height: 1em; margin-left: 2px;
  vertical-align: -0.15em; background: #4d6bfe; animation: caret-blink 0.9s steps(1) infinite;
}
@keyframes caret-blink { 50% { opacity: 0; } }
@media (prefers-reduced-motion: reduce) { .type-caret { animation: none; } }
.thinking { font-size: 13px; color: #86909c; display: flex; align-items: center; gap: 4px; padding: 8px 0; }
.dots { display: inline-flex; gap: 3px; }
.dots i {
  width: 5px; height: 5px; border-radius: 50%; background: #4d6bfe;
  animation: blink 1.2s infinite;
}
.dots i:nth-child(2) { animation-delay: .2s; }
.dots i:nth-child(3) { animation-delay: .4s; }
@keyframes blink { 0%, 80%, 100% { opacity: .25 } 40% { opacity: 1 } }

/* 输入区 */
.composer { padding: 12px 22px 16px; border-top: 1px solid #f2f3f5; flex: none; }
.composer-box {
  display: flex; align-items: flex-end; gap: 10px; padding: 10px 12px;
  border: 1px solid #e5e6eb; border-radius: 12px; background: #fbfcfe; transition: border-color .15s;
}
.composer-box:focus-within { border-color: #4d6bfe; background: #fff; }
.composer-input {
  flex: 1; border: none; outline: none; resize: none; background: transparent;
  font-size: 14px; line-height: 1.6; color: #1d2129; max-height: 140px; font-family: inherit;
}
.send-btn {
  width: 38px; height: 38px; border-radius: 10px; border: none; flex: none;
  display: grid; place-items: center; color: #fff; font-size: 18px;
  background: linear-gradient(135deg, #4d6bfe, #7c5cff); cursor: pointer; transition: opacity .15s;
}
.send-btn:disabled { opacity: .45; cursor: not-allowed; }
.composer-foot {
  display: flex; justify-content: space-between; gap: 12px; margin-top: 8px;
  font-size: 11px; color: #a9aeb8;
}
.token-meta { color: #86909c; }

/* 流程执行 */
.run-scroll { flex: 1; overflow-y: auto; padding: 20px 22px 28px; min-height: 0; }
.panel {
  background: #fff; border: 1px solid #f0f1f4; border-radius: 12px;
  padding: 16px 18px; margin-bottom: 14px;
}
.panel-h { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.run-start h3 { margin: 0 0 6px; font-size: 16px; }
.run-start .muted, .muted { color: #86909c; }
.small { font-size: 12px; }
.run-input {
  width: 100%; box-sizing: border-box; margin-top: 12px; padding: 12px;
  border: 1px solid #e5e6eb; border-radius: 10px; font-size: 14px; line-height: 1.6;
  resize: vertical; outline: none; font-family: inherit;
}
.run-input:focus { border-color: #4d6bfe; }
.run-tip { margin-top: 8px; font-size: 12px; color: #a9aeb8; }
.run-actions { display: flex; gap: 10px; margin-top: 14px; }
.run-btn {
  display: inline-flex; align-items: center; gap: 6px; height: 36px; padding: 0 18px;
  border: none; border-radius: 9px; background: linear-gradient(135deg, #4d6bfe, #7c5cff);
  color: #fff; font-size: 14px; font-weight: 600; cursor: pointer;
}
.run-btn.sm { height: 30px; padding: 0 12px; font-size: 12px; }
.run-btn:disabled { opacity: .5; cursor: not-allowed; }
.ghost-btn {
  height: 36px; padding: 0 16px; border-radius: 9px; border: 1px solid #e5e6eb;
  background: #fff; color: #4e5969; font-size: 14px; cursor: pointer;
}
.exec-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.exec-left { display: flex; align-items: center; gap: 12px; min-width: 0; }
.exec-state {
  display: inline-flex; align-items: center; gap: 6px; padding: 5px 12px; border-radius: 999px;
  font-size: 13px; font-weight: 600; background: #eef2ff; color: #4d6bfe; flex: none;
}
.exec-state.success { background: #e8ffea; color: #00b42a; }
.exec-state.failed, .exec-state.cancelled { background: #fff1f0; color: #f53f3f; }
.exec-state.waiting_hitl { background: #fff7e8; color: #ff7d00; }
.exec-meta { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.exec-meta b { font-size: 14px; }
.exec-right { display: flex; align-items: center; gap: 10px; flex: none; }
.progress-row { display: flex; align-items: center; gap: 12px; }
.progress-bar { flex: 1; height: 6px; border-radius: 999px; background: #f2f3f5; overflow: hidden; }
.progress-bar i { display: block; height: 100%; border-radius: 999px; background: linear-gradient(90deg, #4d6bfe, #7c5cff); transition: width .3s; }
.hitl { margin-top: 14px; padding: 14px; border-radius: 10px; background: #fffbf2; border: 1px solid #ffe4ba; }
.hitl-title { display: flex; flex-direction: column; gap: 3px; }
.hitl-payload { font-size: 12px; color: #4e5969; white-space: pre-wrap; margin: 8px 0; }
.feedback { border-left: 3px solid #4d6bfe; }
.feedback.success { border-left-color: #00b42a; background: #f6fff7; }
.feedback.failed, .feedback.cancelled { border-left-color: #f53f3f; background: #fff8f8; }
.feedback.waiting_hitl { border-left-color: #ff7d00; background: #fffbf2; }
.fb-title { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; font-size: 15px; }
.feedback p { margin: 0; font-size: 13px; color: #4e5969; line-height: 1.7; }
.node-list { display: flex; flex-direction: column; gap: 10px; }
.node-item { display: flex; align-items: flex-start; gap: 10px; }
.node-dot { width: 10px; height: 10px; border-radius: 50%; margin-top: 4px; background: #c9cdd4; flex: none; }
.node-dot.success { background: #00b42a; }
.node-dot.running { background: #4d6bfe; box-shadow: 0 0 0 4px #eef2ff; }
.node-dot.failed { background: #f53f3f; }
.node-dot.waiting { background: #ff7d00; }
.node-dot.skipped { background: #c9cdd4; }
.node-info { display: flex; flex-direction: column; gap: 2px; }
.node-info b { font-size: 13px; }
.out-item { margin-top: 12px; }
.out-h { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 6px; }
.out-h b { font-size: 13px; }
.out-body {
  margin: 0; padding: 12px; border-radius: 9px; background: #f7f8fa; color: #4e5969;
  font-size: 12px; line-height: 1.7; white-space: pre-wrap; word-break: break-word;
  max-height: 320px; overflow: auto;
}

/* 右栏 */
.info { padding: 22px 20px; overflow-y: auto; text-align: center; }
.info-avatar { width: 76px; height: 76px; border-radius: 22px; font-size: 30px; margin: 0 auto 12px; }
.info h2 { margin: 0 0 10px; font-size: 18px; }
.info-tags { display: flex; justify-content: center; gap: 8px; flex-wrap: wrap; }
.chip { font-size: 12px; color: #4d6bfe; background: #eef2ff; padding: 3px 10px; border-radius: 999px; }
.chip.soft { color: #4e5969; background: #f2f3f5; }
.info-owner { margin: 10px 0 16px; font-size: 12px; color: #86909c; }
.info-stats {
  display: grid; grid-template-columns: repeat(3, 1fr); gap: 4px;
  padding: 14px 0; border-top: 1px solid #f2f3f5; border-bottom: 1px solid #f2f3f5;
}
.info-stats div { display: flex; flex-direction: column; gap: 3px; }
.info-stats b { font-size: 14px; }
.info-stats span { font-size: 11px; color: #86909c; }
.info-sec { text-align: left; margin-top: 18px; }
.info-sec h4 { margin: 0 0 6px; font-size: 13px; color: #1d2129; }
.info-sec p { margin: 0; font-size: 12px; color: #86909c; line-height: 1.75; }
.info-sec ul { margin: 0; padding-left: 16px; font-size: 12px; color: #86909c; line-height: 1.8; }
.info-note {
  margin-top: 18px; padding: 10px 12px; border-radius: 9px; background: #fff7e8;
  color: #ff7d00; font-size: 12px; text-align: left; line-height: 1.6;
}

.spin { animation: rotate 1s linear infinite; }
@keyframes rotate { to { transform: rotate(360deg); } }

@media (max-width: 1200px) {
  .pa-body { grid-template-columns: 220px minmax(0, 1fr); }
  .info { display: none; }
}
@media (max-width: 860px) {
  .pa-body { grid-template-columns: minmax(0, 1fr); padding: 10px; }
  .side { display: none; }
}
</style>
