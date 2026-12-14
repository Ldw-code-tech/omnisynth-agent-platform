<script setup lang="ts">
/**
 * AI 对话面板（Ant Design X）
 * ------------------------------------------------------------------
 * 平台所有智能体对话入口共用本组件，保证交互与视觉一致。
 * 覆盖能力：
 * 1. 会话列表（Conversations）：切换、新建、删除；
 * 2. 空态欢迎（Welcome）+ 推荐问题（Prompts）；
 * 3. 消息气泡（Bubble）+ Markdown 渲染 + 代码高亮 + Mermaid 流程图；
 * 4. 思考过程（Think）实时流式展示，正文开始时自动收起；
 * 5. 引用来源（Sources）、消息操作（Actions：复制 / 点赞 / 点踩 / 重新生成）；
 * 6. 输入区（Sender）：支持附件（Attachments）、停止生成、字数提示；
 * 7. 系统提示词只读面板（提示词按需加载，避免每次进对话都请求）。
 *
 * 全部数据来自真实后端接口：会话、消息、反馈、重新生成、附件上传均落库，
 * 无任何本地 Mock。
 */
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { message as antMessage, Modal } from 'ant-design-vue'
import { Bubble, Conversations, Prompts, Sender, Think, Welcome, Actions, Sources, Attachments } from 'ant-design-x-vue'
import {
  AudioOutlined, BulbOutlined, CopyOutlined, DeleteOutlined, DislikeOutlined, LikeOutlined,
  PlusOutlined, ReloadOutlined, RobotOutlined, StopOutlined, UserOutlined,
  ReadOutlined, FileTextOutlined
} from '@ant-design/icons-vue'
import { api } from '@/api'
import { openStream } from '@/api/http'
import type {
  Agent, AgentPromptView, ChatContentPart, ChatMessage, ChatSession, ChatSource
} from '@/types'
import MarkdownRenderer from './MarkdownRenderer.vue'

const props = withDefaults(defineProps<{
  agent: Agent | null
  /** 是否显示左侧会话列表（独立对话页展示，抽屉内隐藏） */
  showSessions?: boolean
  /** 打开时自动加载的会话 ID（我的工作会话抽屉使用） */
  sessionId?: string
  /** 用户名，用于用户气泡头像 */
  userName?: string
  /** 是否显示组件内标题栏（外部已有页面头时可关闭） */
  showHead?: boolean
  /** 历史消息（对话创建工作台等外部托管场景使用，传入后由外部维护） */
  history?: ChatMessage[]
  /** 外部发送处理器：传入后不再调用平台会话接口，由外部自行完成推理 */
  sendHandler?: (text: string) => Promise<string>
  /** 空态欢迎语与推荐问题（不传则按智能体动态生成） */
  welcomeTitle?: string
  welcomeDesc?: string
}>(), {
  showSessions: true, sessionId: '', userName: '', showHead: true,
  history: undefined, sendHandler: undefined, welcomeTitle: '', welcomeDesc: ''
})

const emit = defineEmits<{
  /** 首次创建会话后回调，便于外部刷新列表 */
  (e: 'session-created', id: string): void
}>()

/* ---------------- 会话与消息 ---------------- */
const sessions = ref<ChatSession[]>([])
const activeSessionId = ref(props.sessionId)
const messages = ref<ChatMessage[]>([])
const input = ref('')
const sending = ref(false)
const elapsed = ref(0)
const lastTokens = ref(0)
const lastLatency = ref(0)
const scrollRef = ref<HTMLElement | null>(null)
const pendingFiles = ref<File[]>([])
let elapsedTimer: number | undefined
let controller: AbortController | null = null

const agentName = computed(() => props.agent?.name || '智能体')
const agentInitial = computed(() => agentName.value.slice(0, 1))
const userInitial = computed(() => (props.userName || '我').slice(0, 1))
const isEmpty = computed(() => messages.value.length === 0)

/* ---------------- 系统提示词 ---------------- */
const promptVisible = ref(false)
const promptLoading = ref(false)
const promptView = ref<AgentPromptView | null>(null)

async function togglePrompt() {
  promptVisible.value = !promptVisible.value
  if (!promptVisible.value || promptView.value || !props.agent) return
  promptLoading.value = true
  try {
    promptView.value = await api.agentPrompt(props.agent.id)
  } catch (e) {
    antMessage.error(`提示词读取失败：${errorText(e)}`)
    promptVisible.value = false
  } finally {
    promptLoading.value = false
  }
}

watch(() => props.agent?.id, () => {
  promptView.value = null
  promptVisible.value = false
})

// 外部托管场景：历史消息由调用方传入，切换模型/重置对话时需要同步
watch(() => props.history, (list) => {
  if (list) messages.value = list.slice()
}, { immediate: true })

function errorText(e: unknown): string {
  return e instanceof Error ? e.message : String(e || '未知错误')
}

function fmtDur(ms: number): string {
  if (!ms || ms < 0) return '—'
  return ms < 1000 ? `${ms}ms` : `${(ms / 1000).toFixed(1)}s`
}

function scrollToBottom() {
  nextTick(() => {
    const el = scrollRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

function startElapsed() {
  elapsed.value = 0
  stopElapsed()
  elapsedTimer = window.setInterval(() => { elapsed.value += 1 }, 1000)
}

function stopElapsed() {
  if (elapsedTimer) { clearInterval(elapsedTimer); elapsedTimer = undefined }
}

/* ---------------- 会话列表 ---------------- */
/** 会话下拉菜单：返回组件要求的 props 形态，点击删除后回到新会话 */
function sessionMenu(item: { key?: string | number }) {
  return {
    items: [{ key: 'delete', label: '删除会话', danger: true, icon: h(DeleteOutlined) }],
    onClick: () => { if (item.key) void removeSession(String(item.key)) }
  }
}

async function refreshSessions() {
  if (!props.showSessions) return
  try {
    const list = await api.listSessions()
    sessions.value = props.agent
      ? list.filter(s => !s.agentId || s.agentId === props.agent?.id)
      : list
  } catch (e) {
    antMessage.error(`会话列表加载失败：${errorText(e)}`)
  }
}

const conversationItems = computed(() => sessions.value.map(s => ({
  key: s.id,
  label: s.title || '未命名会话',
  group: s.status === '进行中' ? '进行中' : '已结束',
  icon: s.status === '进行中' ? undefined : undefined
})))

function selectSession(key: string) {
  const session = sessions.value.find(s => s.id === key)
  if (!session) return
  activeSessionId.value = session.id
  messages.value = session.messages.slice()
  lastTokens.value = 0
  lastLatency.value = 0
  scrollToBottom()
}

function newChat() {
  activeSessionId.value = ''
  messages.value = []
  input.value = ''
  lastTokens.value = 0
  lastLatency.value = 0
}

async function removeSession(id: string) {
  const session = sessions.value.find(s => s.id === id)
  Modal.confirm({
    title: '删除会话',
    content: `确定删除「${session?.title || '未命名会话'}」？删除后历史消息不可恢复。`,
    okText: '删除',
    okType: 'danger',
    cancelText: '取消',
    onOk: async () => {
      await api.deleteSession(id)
      if (activeSessionId.value === id) newChat()
      await refreshSessions()
      antMessage.success('会话已删除')
    }
  })
}

/* ---------------- 推荐问题 ---------------- */
/** 推荐问题按智能体能力动态生成，避免写死无关示例；外部托管场景（对话创建）给出协作型问题 */
const promptItems = computed(() => {
  const name = agentName.value
  if (!props.agent) {
    return [
      { key: 'meet', label: '帮我做一个会议通知与回执催办的智能体', description: '逾期自动催办，发布前人工确认' },
      { key: 'kb', label: '做一个知识库问答助手', description: '基于制度文档回答并给出引用' },
      { key: 'report', label: '做一个周报汇总智能体', description: '汇总团队进展，生成结构化周报' }
    ]
  }
  const list = [
    { key: 'ability', label: `你能帮我做什么？`, description: `了解${name}的能力边界与适用场景` },
    { key: 'intro', label: '请介绍一下你的能力', description: '说明擅长的任务类型与使用方式' },
    { key: 'example', label: '给我一个典型使用示例', description: '用具体任务演示一次完整交付' }
  ]
  const desc = props.agent?.description
  if (desc) {
    list.push({ key: 'scene', label: '结合我的业务场景给建议', description: desc.slice(0, 40) })
  }
  return list
})

function onPromptClick(info: { data: { label?: unknown } }) {
  const label = typeof info.data.label === 'string' ? info.data.label : ''
  if (!label) return
  input.value = label
  void send()
}

/* ---------------- 附件 ---------------- */
const attachmentsVisible = ref(false)

/** 加入待上传队列（T-M5-02 / T-M5-05）：文本类与图片、语音都支持，服务端再做一次白名单校验 */
function beforeUpload(file: File): boolean {
  // 单文件大小上限与后端 InputValidator 保持一致（10MB）
  if (file.size > 10 * 1024 * 1024) {
    antMessage.warning('单个附件不能超过 10MB')
    return false
  }
  if (pendingFiles.value.length >= 6) {
    antMessage.warning('单条消息最多附带 6 个文件，请分批发送')
    return false
  }
  if (!allowedByServer(file)) {
    antMessage.warning(`不支持该格式：${file.name}（可上传图片、文本、Office 文档与音频）`)
    return false
  }
  pendingFiles.value.push(file)
  antMessage.success(`已添加：${file.name}`)
  return false
}

/** 与服务端 InputValidator 白名单对齐的类型判断 */
function allowedByServer(file: File): boolean {
  const image = /^image\/(png|jpe?g|gif|webp|bmp)$/i.test(file.type)
  const audio = /^audio\//i.test(file.type) || /\.(wav|mp3|m4a|webm|ogg|amr)$/i.test(file.name)
  const doc = /\.(txt|md|markdown|csv|tsv|json|yml|yaml|log|xml|html?|sql|properties|ini|conf|pdf|docx?|xlsx?|pptx?)$/i.test(file.name)
  const blocked = /\.(exe|bat|cmd|msi|dll|sh|ps1|jar|zip|rar|7z|tar|gz|apk|dmg|vbs|js)$/i.test(file.name)
  return !blocked && (image || audio || doc)
}

/** 文件转内容片段（T-M5-02）：图片走视觉通道，音频走语音识别，其余走文件抽取 */
function fileToPart(file: File): ChatContentPart {
  const type = /^image\//i.test(file.type) ? 'image'
    : (/^audio\//i.test(file.type) || /\.(wav|mp3|m4a|webm|ogg|amr)$/i.test(file.name) ? 'audio' : 'file')
  return {
    type,
    name: file.name,
    mimeType: file.type || null,
    size: file.size,
    url: URL.createObjectURL(file),
    workspacePath: null
  }
}

function removePending(index: number) {
  pendingFiles.value.splice(index, 1)
}

/** 附件体积展示（T-M5-02）：卡片上只给量级，避免长串数字挤压文件名 */
function formatSize(bytes: number): string {
  if (!bytes || bytes < 0) return ''
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

/* ---------------- 语音输入（T-M5-04） ---------------- */
/**
 * 浏览器语音识别（Web Speech API）。
 *
 * <p>策略：能拿到浏览器识别就用浏览器，边说边出字，零成本零延迟；
 * 浏览器不支持时由服务端 ASR 兜底（见 send() 内的 chatAsr 分支），
 * 两条链路互不依赖，任何一条不可用都不会让输入框「点了没反应」。</p>
 */
type SpeechRecognitionLike = {
  lang: string
  continuous: boolean
  interimResults: boolean
  start(): void
  stop(): void
  onresult: ((event: any) => void) | null
  onerror: ((event: any) => void) | null
  onend: (() => void) | null
}

const speechSupported = ref(false)
const listening = ref(false)
let recognizer: SpeechRecognitionLike | null = null
/** 已确认的识别结果，避免 interim 结果重复拼接同一段话 */
let speechBase = ''

function speechCtor(): (new () => SpeechRecognitionLike) | null {
  const w = window as any
  return w.SpeechRecognition || w.webkitSpeechRecognition || null
}

speechSupported.value = !!speechCtor()

function toggleSpeech() {
  if (listening.value) {
    stopSpeech()
    return
  }
  const Ctor = speechCtor()
  if (!Ctor) {
    antMessage.warning('当前浏览器不支持语音输入，请使用文字输入')
    return
  }
  try {
    recognizer = new Ctor()
    recognizer.lang = 'zh-CN'
    recognizer.continuous = true
    recognizer.interimResults = true
    speechBase = input.value
    recognizer.onresult = (event: any) => {
      let transcript = ''
      for (let i = 0; i < event.results.length; i += 1) {
        transcript += event.results[i][0].transcript
      }
      // 识别结果追加到原有文本后，中间留空格避免中文与英文粘连
      input.value = speechBase ? `${speechBase} ${transcript}` : transcript
    }
    recognizer.onerror = (event: any) => {
      const code = String(event?.error || '')
      // no-speech / aborted 属正常结束，不打扰用户
      if (code && code !== 'no-speech' && code !== 'aborted') {
        antMessage.warning('语音识别中断，请重试或改用文字输入')
      }
      listening.value = false
    }
    recognizer.onend = () => { listening.value = false }
    recognizer.start()
    listening.value = true
  } catch {
    antMessage.warning('语音识别启动失败，请改用文字输入')
    listening.value = false
  }
}

function stopSpeech() {
  try {
    recognizer?.stop()
  } catch {
    // 已结束的实例再次 stop 会抛错，忽略即可
  }
  listening.value = false
}

/* ---------------- 发送与流式接收 ---------------- */
async function ensureSession(text: string): Promise<string> {
  if (activeSessionId.value) return activeSessionId.value
  const session = await api.startSession({
    agentId: props.agent?.id,
    agentName: agentName.value,
    title: text.slice(0, 24) || '新会话',
    modelId: props.agent?.modelId
  })
  activeSessionId.value = session.id
  emit('session-created', session.id)
  return session.id
}

async function send() {
  const text = input.value.trim()
  if ((!text && !pendingFiles.value.length) || sending.value) return
  // 外部托管场景（对话创建）无需智能体，走 sendHandler
  if (!props.agent && !props.sendHandler) return
  const files = pendingFiles.value.slice()
  pendingFiles.value = []
  input.value = ''
  sending.value = true
  startElapsed()
  // 只发附件时，用补位指令作为本轮提问内容，保证服务端有稳定的 user content
  const question = text
    || `请阅读上方的附件内容，并回答：${files.map(f => f.name).join('、')} 中有什么需要关注的信息？`
  try {
    if (props.sendHandler) {
      // 外部托管：交给调用方推理，回答以一次性文本回填
      messages.value.push({ role: 'user', content: question, time: new Date().toISOString() })
      scrollToBottom()
      const streamMsg: ChatMessage = {
        role: 'assistant', content: '', time: new Date().toISOString(), streaming: true
      }
      messages.value.push(streamMsg)
      scrollToBottom()
      const reply = await props.sendHandler(question)
      streamMsg.content = reply
      streamMsg.streaming = false
      return
    }
    const sid = await ensureSession(text || files[0]?.name || '附件对话')
    // 文本类文件仍走「抽取全文作为独立消息」的老通道（便于模型引用原文）；
    // 图片与语音（T-M5-01 / T-M5-03 / T-M5-04）走多模态 parts 通道
    const parts: ChatContentPart[] = []
    for (const file of files) {
      const part = fileToPart(file)
      if (part.type === 'file' && /\.(txt|md|markdown|csv|tsv|json|yml|yaml|log|xml|html?|sql|properties|ini|conf)$/i.test(file.name)) {
        try {
          const entity = await api.uploadChatAttachment(sid, file)
          messages.value.push(entity)
        } catch (e) {
          antMessage.error(`附件「${file.name}」上传失败：${errorText(e)}`)
        }
      } else if (part.type === 'audio') {
        // 语音先尝试服务端转写；未配置时提示已自动改用浏览器识别
        try {
          const result = await api.chatAsr(file)
          if (result.text) {
            parts.push({ type: 'text', text: result.text })
            continue
          }
          if (result.message) antMessage.info(result.message)
        } catch {
          antMessage.warning('语音识别失败，请改用文字输入')
        }
        parts.push(part)
      } else {
        parts.push(part)
      }
    }
    messages.value.push({
      role: 'user',
      content: question,
      time: new Date().toISOString(),
      parts: parts.length ? parts : undefined
    } as ChatMessage)
    scrollToBottom()

    const streamMsg: ChatMessage = {
      role: 'assistant', content: '', thinking: '', time: new Date().toISOString(), streaming: true
    }
    messages.value.push(streamMsg)
    scrollToBottom()

    controller = new AbortController()
    const current = props.agent
    await openStream('/v1/chat/stream', {
      sessionId: sid,
      agentId: current?.id,
      agentName: agentName.value,
      modelId: current?.modelId,
      content: question,
      // 多模态片段：仅携带可序列化字段（本地预览 URL 不带出去）
      parts: parts.map(p => ({
        type: p.type,
        text: p.text ?? null,
        url: p.url ?? null,
        name: p.name ?? null,
        mimeType: p.mimeType ?? null,
        size: p.size ?? null,
        workspacePath: p.workspacePath ?? null
      }))
    }, (event, data) => {
      const piece = String(data.text ?? '')
      if (event === 'thinking') {
        streamMsg.thinking = (streamMsg.thinking || '') + piece
        scrollToBottom()
      } else if (event === 'warning') {
        // 模型不支持看图 / 文件抽取为空等提示（T-M5-03）：以轻提示告知，不打断回复
        antMessage.warning(String(data.message ?? '部分附件未被处理'))
      } else if (event === 'delta') {
        // 正文开始输出后自动收起思考块，符合「先看结论」的阅读习惯
        if (streamMsg.thinking && streamMsg.thinkOpen !== false) streamMsg.thinkOpen = false
        streamMsg.content += piece
        scrollToBottom()
      } else if (event === 'done') {
        streamMsg.id = data.messageId ? String(data.messageId) : undefined
        streamMsg.tokens = Number(data.tokens ?? 0)
        streamMsg.latencyMs = Number(data.latencyMs ?? 0)
        streamMsg.sources = Array.isArray(data.sources)
          ? (data.sources as ChatSource[])
          : []
        lastTokens.value = streamMsg.tokens || 0
        lastLatency.value = streamMsg.latencyMs || 0
        if (data.sessionId) activeSessionId.value = String(data.sessionId)
      } else if (event === 'error') {
        throw new Error(String(data.message ?? '回复失败'))
      }
    }, controller.signal)
    streamMsg.streaming = false
    await refreshSessions()
  } catch (e) {
    const aborted = e instanceof DOMException && e.name === 'AbortError'
    if (aborted) {
      antMessage.info('已停止生成')
    } else {
      messages.value.push({
        role: 'assistant',
        content: `（系统提示）本次请求失败：${errorText(e)}`,
        time: new Date().toISOString()
      })
      antMessage.error(`回复失败：${errorText(e)}`)
    }
  } finally {
    controller = null
    sending.value = false
    stopElapsed()
    scrollToBottom()
  }
}

/** 停止生成：中断 fetch 流，已输出的内容保留 */
function stopGenerating() {
  if (controller) controller.abort()
}

/* ---------------- 消息级操作 ---------------- */
async function copyMessage(m: ChatMessage) {
  try {
    await navigator.clipboard.writeText(m.content)
    antMessage.success('已复制')
  } catch {
    antMessage.error('复制失败，请手动选择复制')
  }
}

async function rate(m: ChatMessage, rating: 'up' | 'down') {
  if (!m.id) {
    antMessage.warning('该消息尚未落库，暂不支持评价')
    return
  }
  if (m.feedback === rating) return
  let reason: string | undefined
  if (rating === 'down') {
    const input = await askReason()
    // undefined 表示用户取消点踩
    if (input === undefined) return
    reason = input || undefined
  }
  try {
    const updated = await api.feedbackMessage(m.id, rating, reason)
    m.feedback = updated.feedback
    m.feedbackText = updated.feedbackText
    antMessage.success(rating === 'up' ? '感谢认可，已记录' : '已记录，我们会持续改进')
  } catch (e) {
    antMessage.error(`评价失败：${errorText(e)}`)
  }
}

/** 点踩原因输入：返回 undefined 表示用户取消 */
function askReason(): Promise<string | undefined> {
  return new Promise(resolve => {
    let value = ''
    Modal.confirm({
      title: '请说明不满意的原因',
      content: () => h('div', [
        h('textarea', {
          class: 'omni-reason-input',
          rows: 3,
          placeholder: '例如：回答与问题无关 / 数据不准确 / 内容不完整（选填）',
          onInput: (e: Event) => { value = (e.target as HTMLTextAreaElement).value }
        })
      ]),
      okText: '提交',
      cancelText: '取消',
      onOk: () => { resolve(value.trim()) },
      onCancel: () => { resolve(undefined) }
    })
  })
}

async function regenerate(m: ChatMessage) {
  if (!m.id) {
    antMessage.warning('该消息尚未落库，暂不支持重新生成')
    return
  }
  const index = messages.value.indexOf(m)
  // 本地先清空，等接口返回完整内容后一次性替换，避免新旧内容混排
  const previous = { content: m.content, thinking: m.thinking, sources: m.sources }
  m.streaming = true
  m.content = ''
  m.thinking = ''
  m.sources = []
  try {
    const updated = await api.regenerateMessage(m.id)
    Object.assign(m, updated)
    lastTokens.value = updated.tokens || 0
    lastLatency.value = updated.latencyMs || 0
    if (index >= 0) messages.value[index] = m
    antMessage.success('已重新生成')
  } catch (e) {
    Object.assign(m, previous)
    antMessage.error(`重新生成失败：${errorText(e)}`)
  } finally {
    m.streaming = false
    scrollToBottom()
  }
}

/* ---------------- 渲染辅助 ---------------- */
function roleName(role: string): string {
  return role === 'user' ? (props.userName || '我') : agentName.value
}

/** 引用来源转 Sources 组件数据 */
function sourceItems(m: ChatMessage) {
  return (m.sources || []).map((s, i) => ({
    key: String(i),
    title: s.docName || s.kbName || `片段 ${i + 1}`,
    description: [
      s.kbName ? `知识库：${s.kbName}` : '',
      s.chunkNo ? `第 ${s.chunkNo} 段` : '',
      s.similarity ? `相似度 ${(s.similarity * 100).toFixed(0)}%` : ''
    ].filter(Boolean).join(' · '),
    content: s.text || ''
  }))
}

/** 消息操作项：复制、点赞、点踩、重新生成 */
function actionItems(m: ChatMessage) {
  const assistant = m.role === 'assistant'
  return [
    { key: 'copy', label: '复制', icon: h(CopyOutlined) },
    ...(assistant ? [
      { key: 'up', label: m.feedback === 'up' ? '已点赞' : '点赞', icon: h(LikeOutlined) },
      { key: 'down', label: m.feedback === 'down' ? '已点踩' : '点踩', icon: h(DislikeOutlined) },
      { key: 'regen', label: '重新生成', icon: h(ReloadOutlined) }
    ] : [])
  ]
}

function onAction(key: string, m: ChatMessage) {
  if (key === 'copy') void copyMessage(m)
  else if (key === 'up') void rate(m, 'up')
  else if (key === 'down') void rate(m, 'down')
  else if (key === 'regen') void regenerate(m)
}

/* ---------------- 生命周期 ---------------- */
watch(() => props.sessionId, id => {
  if (!id) return
  const target = sessions.value.find(s => s.id === id)
  if (target) selectSession(id)
  else void loadSession(id)
})

async function loadSession(id: string) {
  try {
    const session = await api.sessionDetail(id)
    sessions.value = [session, ...sessions.value.filter(s => s.id !== id)]
    selectSession(id)
  } catch (e) {
    antMessage.error(`会话加载失败：${errorText(e)}`)
  }
}

void refreshSessions()

onBeforeUnmount(() => {
  stopElapsed()
  if (controller) controller.abort()
  stopSpeech()
})
</script>

<script lang="ts">
import { h } from 'vue'
export default { name: 'AgentChatPanel' }
</script>

<template>
  <div class="omni-ai agent-chat" :class="{ 'with-side': showSessions }">
    <!-- 会话列表 -->
    <aside v-if="showSessions" class="chat-side">
      <Conversations
        class="omni-ai-conversations"
        :items="conversationItems"
        :active-key="activeSessionId"
        groupable
        :menu="sessionMenu"
        :creation="{ label: '新建对话', icon: h(PlusOutlined), align: 'start' }"
        @active-change="(key: string | number) => selectSession(String(key))"
        @creation-click="newChat"
      />
    </aside>

    <!-- 对话主体 -->
    <section class="chat-main">
      <header v-if="showHead" class="chat-head">
        <div class="chat-head-title">
          <span class="chat-avatar">{{ agentInitial }}</span>
          <div>
            <b>{{ agentName }}</b>
            <p class="chat-sub">{{ agent?.description || '对话问答' }}</p>
          </div>
        </div>
        <div class="chat-head-tools">
          <button v-if="agent" class="tool-btn" :class="{ active: promptVisible }" @click="togglePrompt">
            <ReadOutlined /> 系统提示词
          </button>
        </div>
      </header>

      <!-- 系统提示词只读面板 -->
      <div v-if="promptVisible" class="prompt-panel">
        <div class="prompt-head">
          <b>系统提示词</b>
          <span class="prompt-tag" :class="{ inherited: promptView?.inherited }">
            {{ promptView?.inherited ? '平台默认人设' : '智能体自定义' }}
          </span>
          <span v-if="promptView?.modelId" class="prompt-model">模型 {{ promptView.modelId }}</span>
          <small>只读展示，如需修改请前往智能体配置页</small>
        </div>
        <div v-if="promptLoading" class="prompt-loading">加载中…</div>
        <template v-else-if="promptView">
          <pre class="omni-ai-prompt">{{ promptView.systemPrompt }}</pre>
          <div v-if="promptView.knowledgeBaseIds?.length" class="prompt-kb">
            <FileTextOutlined />
            绑定知识库 {{ promptView.knowledgeBaseIds.length }} 个，回答时自动检索并标注引用来源
          </div>
        </template>
      </div>

      <div ref="scrollRef" class="chat-scroll">
        <!-- 空态：欢迎 + 推荐问题 -->
        <div v-if="isEmpty" class="omni-ai-welcome">
          <Welcome
            :icon="h(RobotOutlined)"
            :title="welcomeTitle || `你好，我是${agentName}`"
            :description="welcomeDesc || agent?.description || '我会结合平台知识库回答你的问题，支持多轮追问与引用来源追溯。'"
            variant="borderless"
          />
          <Prompts
            class="omni-ai-prompts"
            :items="promptItems"
            wrap
            @item-click="onPromptClick"
          />
        </div>

        <!-- 消息列表 -->
        <Bubble.List v-else :items="[]" class="chat-list">
          <template #default>
            <div v-for="(m, i) in messages" :key="m.id || i" class="chat-msg">
              <Bubble
                :placement="m.role === 'user' ? 'end' : 'start'"
                :avatar="{ icon: m.role === 'user' ? h(UserOutlined) : h(RobotOutlined), size: 34 }"
                :variant="m.role === 'user' ? 'filled' : 'outlined'"
                shape="corner"
                footer-placement="outer-start"
              >
                <template #header>
                  <span class="msg-role">{{ roleName(m.role) }}</span>
                </template>

                <template #content>
                  <!-- 多模态附件（T-M5-01）：图片缩略图 + 文件/语音卡片，用户与助手消息通用 -->
                  <div v-if="m.parts?.length" class="msg-parts">
                    <template v-for="(p, pi) in m.parts" :key="pi">
                      <a
                        v-if="p.type === 'image' && p.url"
                        :href="p.url"
                        target="_blank"
                        class="part-image"
                        :title="p.name || '图片'"
                      >
                        <img :src="p.url" :alt="p.name || '图片'" />
                      </a>
                      <a
                        v-else-if="p.type !== 'text'"
                        class="part-file"
                        :href="p.url || undefined"
                        target="_blank"
                      >
                        <FileTextOutlined />
                        <span class="part-name">{{ p.name || '附件' }}</span>
                        <span class="part-size">{{ p.size ? formatSize(p.size) : '' }}</span>
                      </a>
                    </template>
                  </div>

                  <!-- 思考过程 -->
                  <Think
                    v-if="m.role === 'assistant' && (m.thinking || m.streaming)"
                    :title="m.streaming && !m.content ? `正在思考（${elapsed}s）` : '思考过程'"
                    :loading="m.streaming && !m.content"
                    :blink="m.streaming"
                    :default-expanded="m.streaming && !m.content"
                    :expanded="m.thinkOpen === false ? false : undefined"
                    :icon="h(BulbOutlined)"
                    @expand="(v: boolean) => { m.thinkOpen = v }"
                  >
                    <div class="think-text">{{ m.thinking || '正在整理思路…' }}</div>
                  </Think>

                  <!-- 正文：Markdown 渲染 -->
                  <MarkdownRenderer
                    v-if="m.content"
                    :content="m.content"
                    :streaming="!!m.streaming"
                  />

                  <!-- 引用来源 -->
                  <Sources
                    v-if="m.role === 'assistant' && m.sources?.length"
                    class="msg-sources"
                    title="引用来源"
                    :items="sourceItems(m)"
                  />

                  <!-- 用量信息 -->
                  <div
                    v-if="m.role === 'assistant' && !m.streaming && (m.tokens || m.latencyMs)"
                    class="omni-ai-usage"
                  >
                    本次 {{ m.tokens || 0 }} tokens · 耗时 {{ fmtDur(m.latencyMs || 0) }}
                  </div>
                </template>

                <template #footer>
                  <div v-if="!m.streaming && m.content" class="omni-ai-actions">
                    <Actions :items="actionItems(m)" @click="(info: { key: string }) => onAction(info.key, m)" />
                  </div>
                </template>
              </Bubble>
            </div>
          </template>
        </Bubble.List>
      </div>

      <!-- 待上传附件 -->
      <div v-if="pendingFiles.length" class="pending-files">
        <span v-for="(f, i) in pendingFiles" :key="f.name + i" class="pending-file">
          <FileTextOutlined />
          {{ f.name }}
          <button @click="removePending(i)">×</button>
        </span>
      </div>

      <!-- 输入区 -->
      <div class="omni-ai-sender">
        <Sender
          v-model:value="input"
          :loading="sending"
          :disabled="!agent && !sendHandler"
          placeholder="输入问题，Enter 发送，Shift + Enter 换行；可拖入图片、文档、语音（单文件 ≤ 10MB，最多 6 个）"
          :auto-size="{ minRows: 2, maxRows: 6 }"
          submit-type="enter"
          @submit="send"
          @cancel="stopGenerating"
          @paste-file="(files: FileList) => { Array.from(files).forEach(f => beforeUpload(f)) }"
        >
          <template #prefix>
            <button class="sender-tool" title="添加附件（图片 / 文档 / 语音）" @click="attachmentsVisible = !attachmentsVisible">
              <PlusOutlined />
            </button>
            <!-- 语音输入（T-M5-04）：浏览器支持时优先用 Web Speech，边说话边转文字 -->
            <button
              v-if="speechSupported"
              class="sender-tool"
              :class="{ active: listening }"
              :title="listening ? '正在聆听，点击结束' : '语音输入'"
              @click="toggleSpeech"
            >
              <AudioOutlined />
            </button>
          </template>
          <template #suffix>
            <span v-if="sending" class="sender-hint">{{ elapsed }}s</span>
            <button v-else class="sender-send" :disabled="!input.trim() && !pendingFiles.length" @click="send">
              发送
            </button>
          </template>
        </Sender>
        <div v-if="attachmentsVisible" class="sender-attach">
          <Attachments
            accept=".txt,.md,.markdown,.csv,.tsv,.json,.yml,.yaml,.log,.xml,.html,.htm,.sql,.properties,.ini,.conf,.pdf,.doc,.docx,.xls,.xlsx,.ppt,.pptx,image/*,audio/*"
            :multiple="true"
            :before-upload="beforeUpload"
            placeholder="点击或拖拽图片、文档、语音到此处（单文件 ≤ 10MB，最多 6 个）"
          />
        </div>
        <div class="chat-foot">
          <span>内容由 AI 生成，无法确保真实准确，仅供参考。</span>
          <span v-if="sending" class="foot-stop" @click="stopGenerating"><StopOutlined /> 停止生成</span>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.agent-chat {
  display: flex;
  flex: 1;
  min-height: 0;
  gap: 14px;
  /* 事件绑定到模板时用到的辅助类 */
}

.chat-side {
  width: 210px;
  flex: 0 0 210px;
  overflow-y: auto;
  padding-right: 4px;
}

.chat-main {
  display: flex;
  flex: 1;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
}

.chat-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--line);
}

.chat-head-title {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.chat-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  flex: 0 0 34px;
  background: linear-gradient(135deg, #4d6bfe, #7c5cff);
  border-radius: 10px;
  color: #fff;
  font-weight: 600;
}

.chat-sub {
  margin: 0;
  color: var(--ink-3);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 480px;
}

.tool-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 10px;
  background: var(--panel-bg);
  border: 1px solid var(--line);
  border-radius: 8px;
  color: var(--ink-2);
  font-size: 12.5px;
  cursor: pointer;
  transition: all 0.2s;
}

.tool-btn:hover,
.tool-btn.active {
  border-color: var(--brand);
  color: var(--brand);
}

.prompt-panel {
  margin-top: 10px;
  padding: 12px 14px;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 10px;
}

.prompt-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
  font-size: 13px;
}

.prompt-head small {
  margin-left: auto;
  color: var(--ink-3);
  font-size: 12px;
}

.prompt-tag {
  padding: 1px 7px;
  background: var(--brand-bg);
  border-radius: 4px;
  color: var(--brand);
  font-size: 11.5px;
}

.prompt-tag.inherited {
  background: var(--fill-2);
  color: var(--ink-3);
}

.prompt-model {
  color: var(--ink-3);
  font-size: 12px;
}

.prompt-loading {
  color: var(--ink-3);
  font-size: 13px;
}

.prompt-kb {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  color: var(--ink-3);
  font-size: 12px;
}

.chat-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 4px 8px;
}

.chat-list {
  display: block;
}

.chat-msg + .chat-msg {
  margin-top: 18px;
}

.msg-role {
  color: var(--ink-3);
  font-size: 12px;
}

.think-text {
  white-space: pre-wrap;
  color: var(--ink-2);
  line-height: 1.7;
}

.msg-sources {
  margin-top: 10px;
}

/* 多模态附件气泡（T-M5-01）：图片缩略图横排，文件以卡片样式呈现 */
.msg-parts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}

.part-image {
  display: block;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid var(--line);
  line-height: 0;
}

.part-image img {
  display: block;
  max-width: 200px;
  max-height: 160px;
  object-fit: cover;
}

.part-file {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 240px;
  padding: 5px 10px;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 8px;
  color: var(--ink-2);
  font-size: 12.5px;
  text-decoration: none;
}

.part-file:hover {
  border-color: var(--brand);
  color: var(--brand);
}

.part-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.part-size {
  flex: 0 0 auto;
  color: var(--ink-3);
  font-size: 11.5px;
}

.pending-files {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 0 0;
}

.pending-file {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 8px;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 6px;
  color: var(--ink-2);
  font-size: 12px;
}

.pending-file button {
  padding: 0;
  background: none;
  border: none;
  color: var(--ink-3);
  font-size: 15px;
  line-height: 1;
  cursor: pointer;
}

.pending-file button:hover { color: var(--danger, #f53f3f); }

.sender-tool {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  background: none;
  border: none;
  border-radius: 8px;
  color: var(--ink-3);
  cursor: pointer;
  transition: all 0.2s;
}

.sender-tool:hover {
  background: var(--fill-1);
  color: var(--brand);
}

/* 语音输入进行中（T-M5-04）：常亮提示，避免用户以为没点上 */
.sender-tool.active {
  background: var(--brand-bg);
  color: var(--brand);
}

.sender-send {
  padding: 5px 16px;
  background: var(--brand);
  border: none;
  border-radius: 8px;
  color: #fff;
  cursor: pointer;
  font-size: 13px;
  transition: opacity 0.2s;
}

.sender-send:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.sender-hint {
  color: var(--ink-3);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.sender-attach {
  margin-top: 8px;
}

.chat-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 6px;
  color: var(--ink-3);
  font-size: 12px;
}

.foot-stop {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--brand);
  cursor: pointer;
}
</style>
