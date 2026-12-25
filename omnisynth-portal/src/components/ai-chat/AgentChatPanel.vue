<script setup lang="ts">
/**
 * AI 对话面板
 * ------------------------------------------------------------------
 * 平台所有智能体对话入口共用本组件，保证交互与视觉一致：
 * 智能体工作台、智能体详情、门户助手、我的工作会话、创建中心「对话创建」。
 *
 * 两种运行模式：
 * 1. 平台会话模式（默认）：自行创建会话、走 POST /v1/chat/stream，消息落库；
 * 2. 外部托管模式（传 sendHandler）：消息由外部维护，外部按需调用 onEvent
 *    回推 thinking / delta 增量，本组件负责渲染思考过程与打字机正文。
 *
 * 布局参考 Trae：左侧会话列表，右侧为「顶部标题栏 + 中部滚动消息 + 底部输入区」，
 * 输入区为悬浮卡片，工具栏在卡片内左下角、发送按钮在右下角。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { message as antMessage, Modal } from 'ant-design-vue'
import { Bubble, Conversations, Prompts, Sender, Think, Welcome, Actions, Sources, Attachments } from 'ant-design-x-vue'
import {
  AudioOutlined, BulbOutlined, CopyOutlined, DeleteOutlined, DislikeOutlined, LikeOutlined,
  MenuFoldOutlined, MenuUnfoldOutlined, PaperClipOutlined, PictureOutlined,
  PlusOutlined, ReloadOutlined, RobotOutlined, StopOutlined, UserOutlined,
  ReadOutlined, FileTextOutlined, ArrowUpOutlined, EditOutlined, ShareAltOutlined,
  UndoOutlined, DownOutlined
} from '@ant-design/icons-vue'
import { api } from '@/api'
import { getDefaultWorkspace } from '@/api/workspace'
import { openStream } from '@/api/http'
import type {
  Agent, AgentPromptView, ChatContentPart, ChatMessage, ChatSession, ChatSource, ModelItem
} from '@/types'
import MarkdownRenderer from './MarkdownRenderer.vue'
import { writeClipboard } from './clipboard'
import { truncateFrom, messageKey } from '@/utils/chatMessages'

/** 外部托管模式下的流式回调：外部把推理增量回推给面板渲染 */
export interface ChatStreamEvent {
  type: 'thinking' | 'delta' | 'done' | 'warning' | 'error'
  text?: string
  message?: string
  tokens?: number
  latencyMs?: number
  sources?: ChatSource[]
  /** 一次性下发的完整正文（流式接口把答复放在 done 帧时使用） */
  reply?: string
}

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
  /** 历史消息（外部托管场景使用，由调用方维护） */
  history?: ChatMessage[]
  /**
   * 外部发送处理器。传入后不再调用平台会话接口，由外部自行完成推理；
   * 第二个参数可用于回推思考过程与正文增量。
   */
  sendHandler?: (text: string, onEvent?: (e: ChatStreamEvent) => void) => Promise<string>
  /** 空态欢迎语与推荐问题（不传则按智能体动态生成） */
  welcomeTitle?: string
  welcomeDesc?: string
  /** 是否只渲染历史会话列表（门户对话页左抽屉使用，隐藏右侧对话主体） */
  listOnly?: boolean
  /** 外部指定的选中会话：由页面左抽屉传入，主面板据此切换会话 */
  activeSession?: string
  /** 会话变更计数：外部新建/删除会话后递增，组件据此重新拉取列表 */
  sessionsVersion?: number
  /** 新建会话计数：外部置位后本实例清空对话、回到欢迎态 */
  newSessionToken?: number
}>(), {
  showSessions: true, sessionId: '', userName: '', showHead: true,
  history: undefined, sendHandler: undefined, welcomeTitle: '', welcomeDesc: '',
  listOnly: false, activeSession: '', sessionsVersion: 0, newSessionToken: 0
})

const emit = defineEmits<{
  /** 首次创建会话后回调，便于外部刷新列表 */
  (e: 'session-created', id: string): void
  /** 会话被新建或删除：外部据此同步其它列表实例 */
  (e: 'sessions-changed'): void
  /** 点「新建对话」时抛出，外部托管场景据此重置会话选中态 */
  (e: 'session-new'): void
  /** 选中某条历史会话：外部同步给负责对话的主体实例 */
  (e: 'session-select', id: string): void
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
/** 输入框实例：编辑 / 撤销后把焦点交回输入框，方便直接继续输入 */
const senderRef = ref<{ focus?: () => void } | null>(null)
const pendingFiles = ref<File[]>([])
let elapsedTimer: number | undefined
let controller: AbortController | null = null
/**
 * 本地发送中标记。
 *
 * <p>外部托管场景下父组件会把同一份消息数组也传给 history，
 * 若在发送过程中同步 history 会触发 watch 把内部正在流式填充的气泡整体覆盖掉
 * （历史上「发送后对话消失、没有思考过程」的根因），因此发送期间跳过同步。</p>
 */
let localSending = false

const agentName = computed(() => props.agent?.name || '智能体')

/**
 * 当前工作空间 ID（T-M1-11）：用于把输入里的 @路径 解析成文件正文。
 * 懒加载默认工作空间，取不到时保持空串——后端遇到空值不会解析 @，
 * 因此不会影响无需文件引用的普通对话。
 */
const workspaceId = ref('')
async function ensureWorkspace() {
  if (workspaceId.value) return
  try {
    const space = await getDefaultWorkspace()
    workspaceId.value = space?.id || ''
  } catch {
    // 工作空间不可用不影响对话主链路，静默降级为不解析 @ 引用
  }
}
const agentInitial = computed(() => agentName.value.slice(0, 1))
const userInitial = computed(() => (props.userName || '我').slice(0, 1))
const isEmpty = computed(() => messages.value.length === 0)
const canSend = computed(() => !!input.value.trim() || pendingFiles.value.length > 0)

/** 头部标题：外部托管场景取自定义欢迎标题，否则用智能体名称 */
const headTitle = computed(() => props.welcomeTitle || agentName.value)
const headDesc = computed(() => props.welcomeDesc || props.agent?.description || '对话问答')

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

/**
 * 历史消息同步（外部托管场景）。
 *
 * <p>只在「非本地发送中」且引用真正变化时整体替换，并且深度标记为非响应式：
 * 否则父组件 push 一条助手消息就会把正在流式输出的气泡换掉。</p>
 */
watch(() => props.history, (list) => {
  if (!list || localSending) return
  messages.value = list.slice()
}, { immediate: true })

function errorText(e: unknown): string {
  return e instanceof Error ? e.message : String(e || '未知错误')
}

function fmtDur(ms: number): string {
  if (!ms || ms < 0) return '—'
  return ms < 1000 ? `${ms}ms` : `${(ms / 1000).toFixed(1)}s`
}

/** 附件原文展开态（按消息 id 记录，默认收起） */
const attachOpenKeys = ref<Record<string, boolean>>({})
function attachOpen(m: ChatMessage): boolean {
  return !!m.id && !!attachOpenKeys.value[m.id]
}
function toggleAttachFold(m: ChatMessage) {
  if (!m.id) return
  attachOpenKeys.value = { ...attachOpenKeys.value, [m.id]: !attachOpenKeys.value[m.id] }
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

/**
 * 加载历史会话。
 *
 * <p>门户对话页的左抽屉与外层主面板是同一个组件的两个实例（抽屉只负责列表、主面板只负责对话），
 * 由页面通过会话变更计数触发重新拉取，保证「新会话 / 删除会话」后两边同时刷新。</p>
 */
async function refreshSessions() {
  try {
    const list = await api.listSessions()
    sessions.value = props.agent
      ? list.filter(s => !s.agentId || s.agentId === props.agent?.id)
      : list
  } catch (e) {
    antMessage.error(`会话列表加载失败：${errorText(e)}`)
  }
}

/** 会话发生新建或删除时通知外部，外部据此同步另一份会话列表 */
function notifySessionsChanged() {
  emit('sessions-changed')
}

onMounted(() => {
  if (props.showSessions) void refreshSessions()
  // 列表实例只负责会话列表，不需要模型下拉
  if (!props.listOnly) void loadModels()
})

// 外部要求同步：重新拉取列表，并保留当前选中的会话
watch(() => props.sessionsVersion, () => {
  void refreshSessions()
})

/** 左侧历史对话抽屉展开状态：默认展开，可抽拉收起让对话区铺满 */
const sideOpen = ref(props.showSessions)
function toggleSide() {
  sideOpen.value = !sideOpen.value
}

const conversationItems = computed(() => sessions.value.map(s => ({
  key: s.id,
  label: s.title || '未命名会话',
  group: s.status === '进行中' ? '进行中' : '已结束'
})))

function selectSession(key: string) {
  const session = sessions.value.find(s => s.id === key)
  if (!session) return
  activeSessionId.value = session.id
  messages.value = session.messages.slice()
  lastTokens.value = 0
  lastLatency.value = 0
  scrollToBottom()
  emit('session-select', session.id)
}

/**
 * 外部选中会话（门户左抽屉点击历史会话）：
 * 列表实例把 id 抛给页面，页面再回传给对话主体实例，这里按 id 载入消息。
 */
watch(() => props.activeSession, (id) => {
  if (!id || id === activeSessionId.value) return
  const session = sessions.value.find(s => s.id === id)
  if (session && session.messages.length) {
    selectSession(id)
    return
  }
  // 列表数据里只有概要时，单独拉一次会话详情（含历史消息）
  api.sessionDetail(id).then((detail) => {
    activeSessionId.value = detail.id
    messages.value = detail.messages.slice()
    scrollToBottom()
  }).catch((e) => antMessage.error(`会话加载失败：${errorText(e)}`))
})

/**
 * 外部托管场景点「新建对话」：清空当前会话上下文，回到欢迎态。
 *
 * 这里不再调用 newChat()：newChat 会 emit('session-new') 把计数推回页面，
 * 页面再递增 token 又触发本 watch，形成回环；且 refreshSessions 会把左侧
 * 列表里仍选中的会话重新载入，导致右侧看起来「点了没反应」。
 */
watch(() => props.newSessionToken, () => {
  if (props.listOnly) return
  resetToBlank()
})

/** 清空对话区回到欢迎态（不向外抛事件，避免与页面形成回环） */
function resetToBlank() {
  if (sending.value) stopGenerating()
  activeSessionId.value = ''
  messages.value = []
  input.value = ''
  pendingFiles.value = []
  lastTokens.value = 0
  lastLatency.value = 0
}

/** 新建对话：清空当前会话上下文，回到欢迎态 */
function newChat() {
  resetToBlank()
  // 外部托管场景需要让父组件的 history 一起清空，否则下次同步会把旧消息带回来
  if (props.history) props.history.splice(0, props.history.length)
  emit('session-new')
  notifySessionsChanged()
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
      notifySessionsChanged()
      antMessage.success('会话已删除')
    }
  })
}

/* ---------------- 推荐问题 ---------------- */
/** 推荐问题按智能体能力动态生成；只保留问题本身，不带描述文字 */
const promptItems = computed(() => {
  if (!props.agent) {
    return [
      { key: 'meet', label: '帮我做一个会议通知与回执催办的智能体' },
      { key: 'kb', label: '做一个知识库问答助手' },
      { key: 'report', label: '做一个周报汇总智能体' },
      { key: 'flow', label: '做一个多步骤审批流转的编排' }
    ]
  }
  return [
    { key: 'ability', label: `你能帮我做什么？` },
    { key: 'intro', label: '请介绍一下你的能力' },
    { key: 'example', label: '给我一个典型使用示例' },
    { key: 'scene', label: '结合我的业务场景给建议' }
  ]
})

function onPromptClick(info: { data: { label?: unknown } }) {
  const label = typeof info.data.label === 'string' ? info.data.label : ''
  if (!label || sending.value) return
  input.value = label
  void send()
}

/* ---------------- 附件 ---------------- */
/** 加号下拉菜单状态：打开时按钮高亮 */
const menuOpen = ref(false)

/* ---------------- 模型选择 ---------------- */
/** 可选模型列表：只取启用状态的模型，避免选到维护中的不可用模型 */
const modelList = ref<ModelItem[]>([])
/** 当前选中的模型 id：空串表示跟随智能体默认配置 */
const selectedModel = ref('')
const modelLoading = ref(false)

const modelOptions = computed(() => modelList.value
  .filter(m => m.status === '启用')
  .map(m => ({ key: m.id, label: m.name })))

/** 模型名展示：未选择时显示「默认模型」 */
const modelLabel = computed(() => {
  if (!selectedModel.value) return '默认模型'
  const hit = modelList.value.find(m => m.id === selectedModel.value)
  return hit?.name || selectedModel.value
})

/**
 * 加载可用模型：失败时静默降级为「默认模型」，
 * 不能因为模型列表拉取失败而阻断对话输入。
 */
async function loadModels() {
  if (modelLoading.value || modelList.value.length) return
  modelLoading.value = true
  try {
    modelList.value = await api.listModels()
  } catch {
    modelList.value = []
  } finally {
    modelLoading.value = false
  }
}

/** 「跟随智能体默认」的哨兵 key：Arco Menu 不允许空 key，选中后回退为空串 */
const MODEL_DEFAULT_KEY = '__default'
/** 模型下拉展开状态：选中后手动收起 */
const modelMenuOpen = ref(false)

function onModelSelect(key: string) {
  selectedModel.value = key === MODEL_DEFAULT_KEY ? '' : key
  modelMenuOpen.value = false
}

/** 隐藏的原生文件选择器：分别承接「上传文件」与「上传图片」 */
const fileInputRef = ref<HTMLInputElement | null>(null)
const imageInputRef = ref<HTMLInputElement | null>(null)

/** 可直接上传的文档类扩展名（与后端白名单一致） */
const FILE_ACCEPT = '.txt,.md,.markdown,.csv,.tsv,.json,.yml,.yaml,.log,.xml,.html,.htm,.sql,.properties,.ini,.conf,.pdf,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.mp3,.wav,.m4a,.webm,.ogg,.amr'
const IMAGE_ACCEPT = 'image/png,image/jpeg,image/gif,image/webp,image/bmp,.png,.jpg,.jpeg,.gif,.webp,.bmp'

/** 菜单点击分流：先发起系统选择框，选完文件再走统一校验入队 */
function onAttachMenu(key: string) {
  menuOpen.value = false
  const input = key === 'image' ? imageInputRef.value : fileInputRef.value
  if (!input) return
  input.value = ''
  input.click()
}

/** 原生 file input 变更：批量加入待上传队列 */
function onPickFiles(e: Event) {
  const el = e.target as HTMLInputElement
  Array.from(el.files || []).forEach(f => beforeUpload(f))
  el.value = ''
}

/** 加入待上传队列：文本类与图片、语音都支持，服务端再做一次白名单校验 */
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

/** 可直接抽取正文的文件：文本类前端读取，Office / PDF 由服务端解析 */
function isPlainText(file: File): boolean {
  return /\.(txt|md|markdown|csv|tsv|json|yml|yaml|log|xml|html?|sql|properties|ini|conf)$/i.test(file.name)
}

/** 服务端可解析正文的文档（pdf / doc / docx / xlsx / pptx），与文本类走同一抽取通道 */
function isExtractableDoc(file: File): boolean {
  return isPlainText(file) || /\.(pdf|docx?|xlsx|pptx)$/i.test(file.name)
}

/** 文件转内容片段：图片走视觉通道，音频走语音识别，其余走文件抽取 */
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

/**
 * 附件正文消息识别。
 *
 * <p>文档附件走「抽取全文并入本轮提问」的通道，落库正文形如：</p>
 * <pre>
 * 用户问题
 *
 * 【附件原文】
 * 文件：xxx.docx
 * …正文…
 * </pre>
 * <p>另有单附件上传接口落库的历史消息，形如 {@code 【附件】文件名\n正文}。
 * 两种情况都把正文拆出来交给折叠区，气泡正文只显示用户自己输入的那句话。</p>
 */
const ATTACH_MARK = '\n\n【附件原文】\n'
const ATTACH_HEAD = /^【附件】([^\n]*)\n?/
function attachmentOf(m: ChatMessage): { ask: string, body: string } | null {
  if (m.role !== 'user' || !m.content) return null
  const cut = m.content.indexOf(ATTACH_MARK)
  if (cut >= 0) {
    return { ask: m.content.slice(0, cut), body: m.content.slice(cut + ATTACH_MARK.length) }
  }
  const hit = ATTACH_HEAD.exec(m.content)
  if (hit) {
    return { ask: `已上传附件「${hit[1].trim()}」`, body: m.content.slice(hit[0].length) }
  }
  return null
}

/** 附件体积展示：卡片上只给量级，避免长串数字挤压文件名 */
function formatSize(bytes: number): string {
  if (!bytes || bytes < 0) return ''
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

/* ---------------- 语音输入 ---------------- */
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
      input.value = speechBase ? `${speechBase} ${transcript}` : transcript
    }
    recognizer.onerror = (event: any) => {
      const code = String(event?.error || '')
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

/* ---------------- 附件转文本（外部托管模式使用） ---------------- */
/** 把待发送附件转成「名称 + 文本」，供对话创建等外部托管场景直接送模型 */
async function collectAttachmentTexts(files: File[]): Promise<{ name: string; text: string }[]> {
  const result: { name: string; text: string }[] = []
  for (const file of files) {
    try {
      if (isPlainText(file)) {
        const text = await file.text()
        result.push({ name: file.name, text: text.slice(0, 20000) })
        continue
      }
      if (/^audio\//i.test(file.type) || /\.(wav|mp3|m4a|webm|ogg|amr)$/i.test(file.name)) {
        const asr = await api.chatAsr(file)
        if (asr.text) result.push({ name: file.name, text: asr.text })
        else if (asr.message) antMessage.info(asr.message)
        continue
      }
      // 图片与 Office / PDF 走服务端抽取，抽不到文本时至少把文件名带过去
      const uploaded = await api.uploadChatFile(file)
      result.push({ name: uploaded.name, text: uploaded.text })
    } catch (e) {
      antMessage.warning(`附件「${file.name}」解析失败：${errorText(e)}`)
      result.push({ name: file.name, text: '' })
    }
  }
  return result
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
  notifySessionsChanged()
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
  localSending = true
  startElapsed()
  // 只发附件时，用补位指令作为本轮提问内容，保证模型有稳定的用户意图
  const question = text
    || `请阅读我上传的附件，并回答：${files.map(f => f.name).join('、')} 中有什么需要关注的信息？`
  // 正文气泡由具体分支自行追加，这里持有引用以便异常时兜底收尾
  let assistantMsg: ChatMessage | null = null
  try {
    if (props.sendHandler) {
      assistantMsg = await sendExternal(question, files)
    } else {
      assistantMsg = await sendToSession(question, text, files)
    }
  } catch (e) {
    const aborted = e instanceof DOMException && e.name === 'AbortError'
    if (aborted) {
      antMessage.info('已停止生成')
    } else {
      const brief = errorText(e)
      if (assistantMsg && !assistantMsg.content) {
        // 已输出部分内容就保留，只在完全没内容时给出明确失败提示
        assistantMsg.content = `（系统提示）本次请求失败：${brief}`
      } else if (!assistantMsg) {
        messages.value.push({
          role: 'assistant',
          content: `（系统提示）本次请求失败：${brief}`,
          time: new Date().toISOString()
        })
      }
      antMessage.error(`回复失败：${brief}`)
    }
  } finally {
    if (assistantMsg) assistantMsg.streaming = false
    controller = null
    sending.value = false
    localSending = false
    stopElapsed()
    scrollToBottom()
  }
}

/** 外部托管模式：先落用户气泡，再由外部按增量回推思考过程与正文 */
async function sendExternal(question: string, files: File[]) {
  const parts = files.length ? files.map(fileToPart) : undefined
  messages.value.push({
    role: 'user', content: question, time: new Date().toISOString(), parts
  })
  scrollToBottom()
  const streamMsg: ChatMessage = {
    role: 'assistant', content: '', thinking: '', time: new Date().toISOString(), streaming: true
  }
  messages.value.push(streamMsg)
  scrollToBottom()

  const onEvent = (e: ChatStreamEvent) => {
    if (e.type === 'thinking') {
      streamMsg.thinking = (streamMsg.thinking || '') + (e.text || '')
      scrollToBottom()
    } else if (e.type === 'delta') {
      // 正文开始输出后自动收起思考块，符合「先看结论」的阅读习惯
      if (streamMsg.thinking && streamMsg.thinkOpen !== false) streamMsg.thinkOpen = false
      streamMsg.content += (e.text || '')
      scrollToBottom()
    } else if (e.type === 'warning') {
      antMessage.warning(e.message || '部分附件未被处理')
    } else if (e.type === 'done') {
      streamMsg.tokens = Number(e.tokens ?? 0)
      streamMsg.latencyMs = Number(e.latencyMs ?? 0)
      streamMsg.sources = e.sources || []
      // 部分场景（对话创建）正文只在 done 帧一次性下发，先落地保证一定能显示
      if (e.reply && !streamMsg.content) streamMsg.content = e.reply
      scrollToBottom()
    } else if (e.type === 'error') {
      antMessage.error(e.message || '回复失败')
    }
  }

  try {
    const reply = await props.sendHandler!(question, onEvent)
    // 外部返回的完整答复为准，避免增量拼接与实际回答不一致
    streamMsg.content = reply
  } finally {
    streamMsg.streaming = false
    scrollToBottom()
  }
  return streamMsg
}

/** 平台会话模式：附件先入上下文，再走 SSE 流式对话 */
async function sendToSession(question: string, rawText: string, files: File[]) {
  // 输入里出现 @ 时才需要工作空间（避免每轮都多一次接口调用）
  if (question.includes('@')) await ensureWorkspace()
  const sid = await ensureSession(rawText || files[0]?.name || '附件对话')
  // 文本类与 pdf/docx/xlsx/pptx 走「抽取全文作为独立消息」的通道（便于模型引用原文）；
  // 图片与语音走多模态 parts 通道
  const parts: ChatContentPart[] = []
  // 附件抽取通道落库的消息正文：后端流式链路只把「本轮 question」送进模型，
  // 附件若不是本轮提问的一部分，模型就看不到原文（历史表现：答「我目前没有收到内容」）
  const attachBodies: string[] = []
  for (const file of files) {
    const part = fileToPart(file)
    if (part.type === 'file' && isExtractableDoc(file)) {
      try {
        const entity = await api.uploadChatAttachment(sid, file)
        messages.value.push(entity)
        if (entity.content && entity.content.trim()) {
          attachBodies.push({ name: file.name, text: entity.content.trim() })
        }
      } catch (e) {
        antMessage.error(`附件「${file.name}」上传失败：${errorText(e)}`)
      }
    } else if (part.type === 'audio') {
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
  // 附件正文并入本轮提问：模型按「用户问题 + 附件原文」作答，
  // 气泡里仍只显示用户自己输入的那句话
  const ask = attachBodies.length
    ? `${question}\n\n【附件原文】\n${attachBodies.map(a => `文件：${a.name}\n${a.text}`).join('\n\n')}`
    : question
  messages.value.push({
    role: 'user',
    content: ask,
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
  /** 业务事件统一走这里处理，异常先记录再抛出，避免外层拿不到真正原因 */
  function applyEvent(event: string, data: Record<string, any>) {
    const piece = String(data.text ?? '')
    if (event === 'thinking') {
      streamMsg.thinking = (streamMsg.thinking || '') + piece
      scrollToBottom()
    } else if (event === 'warning') {
      antMessage.warning(String(data.message ?? '部分附件未被处理'))
    } else if (event === 'fileref') {
      // @文件 引用注入回执（T-M1-11）：提示用户本轮已带上哪些工作空间文件
      antMessage.success(`已引用 ${Number(data.count ?? 0)} 个工作空间文件`)
    } else if (event === 'delta') {
      if (streamMsg.thinking && streamMsg.thinkOpen !== false) streamMsg.thinkOpen = false
      streamMsg.content += piece
      scrollToBottom()
    } else if (event === 'done') {
      streamMsg.id = data.messageId ? String(data.messageId) : undefined
      streamMsg.tokens = Number(data.tokens ?? 0)
      streamMsg.latencyMs = Number(data.latencyMs ?? 0)
      streamMsg.sources = Array.isArray(data.sources) ? (data.sources as ChatSource[]) : []
      lastTokens.value = streamMsg.tokens || 0
      lastLatency.value = streamMsg.latencyMs || 0
      if (data.sessionId) activeSessionId.value = String(data.sessionId)
    }
  }

  try {
    await openStream('/v1/chat/stream', {
      sessionId: sid,
      agentId: current?.id,
      agentName: agentName.value,
      // 用户在输入框选定的模型优先，未选则跟随智能体默认配置
      modelId: selectedModel.value || current?.modelId,
      // 本轮提问：纯文字时就是输入内容；带文档附件时已并入附件原文
      content: ask,
      // 多模态片段：仅携带可序列化字段（本地预览 URL 不带出去）
      parts: parts.map(p => ({
        type: p.type,
        text: p.text ?? null,
        url: p.url ?? null,
        name: p.name ?? null,
        mimeType: p.mimeType ?? null,
        size: p.size ?? null,
        workspacePath: p.workspacePath ?? null
      })),
      // @文件 引用解析范围（T-M1-11）：带上工作空间 ID，后端才能把 @路径 解析成文件正文
      workspaceId: workspaceId.value || undefined
    }, applyEvent, controller.signal)
  } finally {
    // 无论是正常结束、用户停止还是网络异常，都要结束这条气泡的流式态，
    // 否则会一直显示「正在思考…」，看起来像没有输出
    streamMsg.streaming = false
  }
  await refreshSessions()
  return streamMsg
}

/** 停止生成：中断 fetch 流，已输出的内容保留 */
function stopGenerating() {
  if (controller) controller.abort()
}

/* ---------------- 消息级操作 ---------------- */
/**
 * 消息时间的展示格式：今天只显示时分，跨天补月日。
 * 后端返回 ISO 字符串，历史会话里也可能是已格式化的文本，解析失败则原样返回。
 */
function fmtTime(time?: string): string {
  if (!time) return ''
  const d = new Date(time)
  if (Number.isNaN(d.getTime())) return time
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  const today = new Date()
  const sameDay = d.getFullYear() === today.getFullYear()
    && d.getMonth() === today.getMonth() && d.getDate() === today.getDate()
  return sameDay ? `${hh}:${mm}` : `${d.getMonth() + 1}月${d.getDate()}日 ${hh}:${mm}`
}

/* 用户消息的行内操作：编辑和重新发送都是先把内容写回输入框，再复用整条发送链路 */
const editingId = ref<string>('')
const editingText = ref('')

/** 进入编辑态：把该条提问填进输入框，Enter 提交时截断其后消息重新提问 */
function startEdit(m: ChatMessage, index: number) {
  if (sending.value) return
  editingId.value = messageKey(m, index)
  editingText.value = m.content
  input.value = m.content
  nextTick(() => senderRef.value?.focus?.())
}

function cancelEdit() {
  editingId.value = ''
  editingText.value = ''
}

/** 输入框提交入口：编辑态走「截断后重发」，否则正常发送 */
function onSubmit() {
  if (editingId.value) {
    const target = messages.value.find(m => messageKey(m, messages.value.indexOf(m)) === editingId.value)
    if (target) void submitEdit(target)
    else { cancelEdit(); void send() }
    return
  }
  void send()
}

/**
 * 编辑提交：删除该提问及其之后的所有消息，再用新内容重新走一次提问。
 * 后端会话按消息顺序追加，因此必须先把后续轮次从本地列表移除，避免新旧答案并存。
 */
async function submitEdit(m: ChatMessage) {
  const text = input.value.trim()
  if (!text || sending.value) return
  const truncated = truncateFrom(messages.value, m)
  if (truncated) messages.value = truncated
  cancelEdit()
  await send()
}

/** 撤销本轮：把该提问移出对话，内容回填输入框，便于调整后重新发送 */
function undoQuestion(m: ChatMessage) {
  if (sending.value) return
  const truncated = truncateFrom(messages.value, m)
  if (truncated) messages.value = truncated
  input.value = m.content
  nextTick(() => senderRef.value?.focus?.())
}

/** 分享：把这条提问与智能体的对话链接复制到剪贴板 */
async function shareMessage(m: ChatMessage) {
  const sid = activeSessionId.value
  const link = sid
    ? `${window.location.origin}/work?session=${sid}`
    : window.location.href
  if (await writeClipboard(link)) antMessage.success('会话链接已复制，可分享给同事')
  else antMessage.error('链接复制失败')
}

/** 用户消息的操作项：时间 + 复制 + 编辑 + 分享 + 撤销 */
function userActionItems(m: ChatMessage) {
  return [
    { key: 'copy', label: '复制', icon: h(CopyOutlined) },
    { key: 'edit', label: '编辑', icon: h(EditOutlined) },
    { key: 'share', label: '分享', icon: h(ShareAltOutlined) },
    { key: 'undo', label: '撤销重发', icon: h(UndoOutlined) }
  ]
}

/** 用户消息操作分发：模板里直接绑定四个按钮 */
function onUserAction(key: string, m: ChatMessage) {
  if (key === 'copy') void copyMessage(m)
  else if (key === 'edit') startEdit(m, messages.value.indexOf(m))
  else if (key === 'share') void shareMessage(m)
  else if (key === 'undo') undoQuestion(m)
}

async function copyMessage(m: ChatMessage) {
  if (await writeClipboard(m.content)) antMessage.success('已复制')
  else antMessage.error('复制失败，请手动选择复制')
}

async function rate(m: ChatMessage, rating: 'up' | 'down') {
  if (!m.id) {
    antMessage.warning('该消息尚未落库，暂不支持评价')
    return
  }
  if (m.feedback === rating) return
  let reason: string | undefined
  if (rating === 'down') {
    const value = await askReason()
    // undefined 表示用户取消点踩
    if (value === undefined) return
    reason = value || undefined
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
  <div
    class="omni-ai agent-chat"
    :class="{ 'with-side': sideOpen, 'list-only': listOnly }"
  >
    <!-- 左侧抽屉：历史对话，可抽拉收起 -->
    <aside
      v-if="showSessions"
      class="chat-side"
      :class="{ collapsed: !sideOpen, 'list-collapsed': listOnly && !sideOpen }"
    >
      <div v-if="sideOpen || listOnly" class="side-head">
        <span class="side-title">对话</span>
        <div class="side-acts">
          <button class="side-new" title="新建对话" @click="newChat">
            <PlusOutlined />
          </button>
          <!-- listOnly（在线试用等独立会话栏）不需要折叠，仅保留新建 -->
          <button
            v-if="!listOnly"
            class="side-new"
            :title="sideOpen ? '收起历史对话' : '展开历史对话'"
            @click="toggleSide"
          >
            <MenuFoldOutlined v-if="sideOpen" />
            <MenuUnfoldOutlined v-else />
          </button>
        </div>
      </div>
      <Conversations
        v-show="sideOpen"
        class="omni-ai-conversations"
        :items="conversationItems"
        :active-key="activeSessionId"
        groupable
        :menu="sessionMenu"
        @active-change="(key: string | number) => selectSession(String(key))"
      />
      <button v-if="!sideOpen" class="side-expand" title="展开历史对话" @click="toggleSide">
        <MenuUnfoldOutlined />
      </button>
    </aside>

    <!-- 右侧对话主体：上方对话展示区 + 下方输入区；listOnly 时只保留左侧历史会话 -->
    <section v-if="!listOnly" class="chat-main">
      <header v-if="showHead || showSessions" class="chat-head">
        <button v-if="showSessions && !sideOpen" class="head-toggle" title="展开历史对话" @click="toggleSide">
          <MenuUnfoldOutlined />
        </button>
        <div v-if="showHead" class="chat-head-title">
          <span class="chat-avatar">{{ agentInitial }}</span>
          <div>
            <b>{{ headTitle }}</b>
            <p class="chat-sub">{{ headDesc }}</p>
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
        <div v-else class="chat-list">
          <div v-for="(m, i) in messages" :key="m.id || i" class="chat-msg">
            <Bubble
              :placement="m.role === 'user' ? 'end' : 'start'"
              :avatar="{ icon: m.role === 'user' ? h(UserOutlined) : h(RobotOutlined), size: 32 }"
              :variant="m.role === 'user' ? 'filled' : 'outlined'"
              shape="corner"
              footer-placement="outer-start"
            >
              <template #header>
                <span class="msg-role">{{ roleName(m.role) }}</span>
              </template>

              <template #content>
                <!-- 多模态附件：图片缩略图 + 文件/语音卡片 -->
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

                <!-- 正文：Markdown 渲染
                     文档附件走「抽取全文并入本轮提问」的通道（后端需要原文参与推理），
                     气泡里只展示用户自己输入的那句话，附件原文默认折叠，避免整篇铺屏 -->
                <MarkdownRenderer
                  v-if="m.role === 'user' && attachmentOf(m)"
                  :content="attachmentOf(m)!.ask"
                />
                <MarkdownRenderer
                  v-else-if="m.content || m.streaming"
                  :content="m.content"
                  :streaming="!!m.streaming"
                />
                <div v-else-if="m.streaming" class="typing-dots"><i /><i /><i /></div>

                <!-- 附件正文折叠：默认收起，需要核对原文时可展开 -->
                <div
                  v-if="m.role === 'user' && attachmentOf(m)?.body"
                  class="msg-attach-fold"
                >
                  <button class="attach-fold-btn" @click="toggleAttachFold(m)">
                    {{ attachOpen(m) ? '收起附件原文' : '查看附件原文' }}
                  </button>
                  <pre v-if="attachOpen(m)" class="attach-fold-body">{{ attachmentOf(m)!.body }}</pre>
                </div>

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
                <!-- 用户消息：时间 + 复制 / 编辑 / 分享 / 撤销重发 -->
                <div v-if="m.role === 'user'" class="omni-ai-actions user-actions">
                  <span class="msg-time">{{ fmtTime(m.time) }}</span>
                  <button class="msg-act" title="复制" @click="onUserAction('copy', m)"><CopyOutlined /></button>
                  <button class="msg-act" title="编辑" @click="onUserAction('edit', m)"><EditOutlined /></button>
                  <button class="msg-act" title="分享" @click="onUserAction('share', m)"><ShareAltOutlined /></button>
                  <button class="msg-act" title="撤销重发" @click="onUserAction('undo', m)"><UndoOutlined /></button>
                </div>
                <!-- 助手消息：复制 / 点赞 / 点踩 / 重新生成 -->
                <div v-else-if="!m.streaming && m.content" class="omni-ai-actions">
                  <Actions :items="actionItems(m)" @click="(info: { key: string }) => onAction(info.key, m)" />
                </div>
              </template>
            </Bubble>
          </div>
        </div>
      </div>

      <!-- 输入区：悬浮卡片，工具栏在左下、发送按钮在右下 -->
      <div class="omni-ai-sender">
        <div class="sender-card">
          <!-- 待上传附件 -->
          <div v-if="pendingFiles.length" class="pending-files">
            <span v-for="(f, i) in pendingFiles" :key="f.name + i" class="pending-file">
              <FileTextOutlined />
              <span class="pending-name">{{ f.name }}</span>
              <span class="pending-size">{{ formatSize(f.size) }}</span>
              <button @click="removePending(i)">×</button>
            </span>
          </div>

          <!-- 关闭 Sender 自带的右侧动作按钮组（语音/发送），动作统一放到下方工具行 -->
          <Sender
            ref="senderRef"
            v-model:value="input"
            :loading="sending"
            :disabled="!agent && !sendHandler"
            :placeholder="editingId ? '修改后 Enter 提交，将重新生成后续答复' : '输入问题，Enter 发送，Shift + Enter 换行'"
            :auto-size="{ minRows: 2, maxRows: 8 }"
            submit-type="enter"
            :class="{ 'sender-plain': true }"
            :actions="[]"
            @submit="onSubmit"
            @cancel="stopGenerating"
            @paste-file="(files: FileList) => { Array.from(files).forEach(f => beforeUpload(f)) }"
          />

          <!-- 底部工具行：左侧加号（及后续插件入口），右侧模型、语音与发送，整行对齐 -->
          <div class="sender-bar">
            <div class="sender-bar-left">
              <!-- 加号：下拉选择上传文件 / 上传图片 -->
              <a-dropdown trigger="click" placement="topLeft" :hide-on-select="true">
                <button
                  class="sender-tool"
                  :class="{ active: menuOpen }"
                  title="添加附件（上传文件 / 上传图片）"
                >
                  <PlusOutlined />
                </button>
                <template #content>
                  <a-menu class="attach-menu" @menu-item-click="(key: string) => onAttachMenu(key)">
                    <a-menu-item key="file">
                      <PaperClipOutlined /> 上传文件
                    </a-menu-item>
                    <a-menu-item key="image">
                      <PictureOutlined /> 上传图片
                    </a-menu-item>
                  </a-menu>
                </template>
              </a-dropdown>
            </div>
            <div class="sender-bar-right">
              <!-- 模型选择：未选时跟随智能体默认模型。
                   不加 hide-on-select，选中后由下拉自身收起 -->
              <a-dropdown v-model:popup-visible="modelMenuOpen" placement="topRight" trigger="click">
                <button class="model-pick" :title="`当前模型：${modelLabel}`">
                  <span class="model-pick-name">{{ modelLabel }}</span>
                  <DownOutlined class="model-pick-caret" />
                </button>
                <template #content>
                  <!-- Arco Menu 的选中事件为 menu-item-click，首参即菜单项 key -->
                  <a-menu class="model-menu" @menu-item-click="(key: string) => onModelSelect(key)">
                    <!-- Arco Menu 不允许空 key，空串会被内部改成 __arco_menuN 并当成 label，
                         「跟随智能体默认」用哨兵值 __default 表示 -->
                    <a-menu-item :key="MODEL_DEFAULT_KEY">
                      <span class="model-opt">默认模型</span>
                      <span v-if="!selectedModel" class="model-opt-cur">✓</span>
                    </a-menu-item>
                    <a-divider :margin="4" />
                    <a-menu-item v-for="m in modelOptions" :key="m.key">
                      <span class="model-opt">{{ m.label }}</span>
                      <span v-if="selectedModel === m.key" class="model-opt-cur">✓</span>
                    </a-menu-item>
                    <a-menu-item v-if="!modelOptions.length" key="__empty" disabled>
                      暂无可选模型
                    </a-menu-item>
                  </a-menu>
                </template>
              </a-dropdown>
              <button
                v-if="speechSupported"
                class="sender-tool"
                :class="{ active: listening }"
                :title="listening ? '正在聆听，点击结束' : '语音输入'"
                @click="toggleSpeech"
              >
                <AudioOutlined />
              </button>
              <span v-if="sending" class="sender-elapsed">{{ elapsed }}s</span>
              <button
                v-if="sending"
                class="sender-stop"
                title="停止生成"
                @click="stopGenerating"
              >
                <StopOutlined />
              </button>
              <button
                v-else
                class="sender-send"
                :disabled="!canSend"
                title="发送"
                @click="send"
              >
                <ArrowUpOutlined />
              </button>
            </div>
            <!-- 隐藏的文件选择器：由加号下拉菜单触发 -->
            <input ref="fileInputRef" type="file" multiple hidden :accept="FILE_ACCEPT" @change="onPickFiles" />
            <input ref="imageInputRef" type="file" multiple hidden :accept="IMAGE_ACCEPT" @change="onPickFiles" />
          </div>

          <!-- 附件区：点击「+」下拉选择上传文件/图片后，所选文件以标签形式展示在输入框下方 -->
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
  gap: 12px;
}

/*
 * listOnly：门户对话页左抽屉里的独立历史会话实例。
 * 抽屉本身已有外边框与内边距，这里去掉重复的卡片外观并铺满整条抽屉高度，
 * 否则列表会被压在抽屉底部、只剩一小条可见。
 */
.agent-chat.list-only {
  display: block;
  height: 100%;
}

.agent-chat.list-only .chat-side {
  width: 100%;
  height: 100%;
  flex: none;
  padding: 0;
  background: transparent;
  border: none;
  border-radius: 0;
}

/* list-only（侧边抽屉里的独立会话栏）：收起时保留标题行与两个按钮，只隐藏列表 */
.agent-chat.list-only .chat-side.list-collapsed {
  width: 100%;
  flex: none;
  padding: 0;
  align-items: stretch;
}

/* 左侧会话栏 */
.chat-side {
  display: flex;
  width: 216px;
  flex: 0 0 216px;
  min-height: 0;
  flex-direction: column;
  gap: 6px;
  padding: 12px 10px;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 12px;
  overflow: hidden;
}

.side-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 4px 6px;
}

.side-acts {
  display: flex;
  gap: 4px;
}

/* 收起态：仅保留一根窄条与展开按钮 */
.chat-side.collapsed {
  width: 34px;
  flex: 0 0 34px;
  align-items: center;
  padding: 8px 4px;
}

.side-expand,
.head-toggle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  flex: none;
  background: var(--panel-bg);
  border: 1px solid var(--line);
  border-radius: 7px;
  color: var(--ink-2);
  cursor: pointer;
  transition: all 0.2s;
}

.side-expand:hover,
.head-toggle:hover {
  border-color: var(--brand);
  color: var(--brand);
}

.side-title {
  color: var(--ink-3);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.04em;
  /* 中文标题在窄栏里会被行高挤压裁切，这里放开高度与行高 */
  line-height: 20px;
  white-space: nowrap;
  flex: none;
}

.side-new {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  background: var(--panel-bg);
  border: 1px solid var(--line);
  border-radius: 7px;
  color: var(--ink-2);
  cursor: pointer;
  transition: all 0.2s;
}

.side-new:hover {
  border-color: var(--brand);
  color: var(--brand);
}

.chat-side :deep(.omni-ai-conversations) {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
}

/* ---------------- 右侧主体 ---------------- */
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
  flex: none;
  padding: 0 2px 12px;
  border-bottom: 1px solid var(--line);
}

.chat-head-title {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex: 1;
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

.chat-head-title b {
  display: block;
  font-size: 15px;
  line-height: 1.3;
}

.chat-sub {
  margin: 0;
  color: var(--ink-3);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 520px;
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

/* ---------------- 消息区 ---------------- */
.chat-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 18px 6px 12px;
  scroll-behavior: smooth;
}

.chat-list {
  display: flex;
  flex-direction: column;
  gap: 20px;
  max-width: 900px;
  margin: 0 auto;
  width: 100%;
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

/* 正文流式但还无内容时的等待动画 */
.typing-dots {
  display: inline-flex;
  gap: 4px;
  padding: 4px 0;
}

.typing-dots i {
  width: 6px;
  height: 6px;
  background: var(--brand);
  border-radius: 50%;
  opacity: 0.35;
  animation: omni-blink 1.2s infinite;
}

.typing-dots i:nth-child(2) { animation-delay: 0.2s; }
.typing-dots i:nth-child(3) { animation-delay: 0.4s; }

@keyframes omni-blink {
  0%, 80%, 100% { opacity: 0.2; }
  40% { opacity: 1; }
}

/* 多模态附件气泡：图片缩略图横排，文件以卡片样式呈现 */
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

/* 附件原文折叠：默认只留一行开关，展开后限高滚动，避免长文档把对话顶飞 */
.msg-attach-fold {
  margin-top: 8px;
}

.attach-fold-btn {
  padding: 0;
  border: none;
  background: none;
  color: var(--brand);
  font-size: 12.5px;
  cursor: pointer;
}

.attach-fold-btn:hover {
  text-decoration: underline;
}

.attach-fold-body {
  max-height: 320px;
  margin: 8px 0 0;
  padding: 10px 12px;
  overflow: auto;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 8px;
  color: var(--ink-2);
  font-size: 12.5px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

/* ---------------- 输入区 ---------------- */
.omni-ai-sender {
  padding-top: 4px;
}

/*
 * 输入卡片：参考 Trae 的悬浮输入框
 * 输入区在上、工具栏在下，整体用柔和阴影代替重边框，
 * 聚焦时仅加深一点边框与阴影，避免抢视线。
 */
.sender-card {
  padding: 10px 12px 8px;
  background: var(--panel-bg);
  border: 1px solid var(--line-2);
  border-radius: 16px;
  box-shadow: 0 4px 16px rgb(15 23 42 / 6%), 0 1px 3px rgb(15 23 42 / 4%);
  transition: border-color 0.2s, box-shadow 0.2s;
}

.sender-card:focus-within {
  border-color: var(--line);
  box-shadow: 0 6px 20px rgb(15 23 42 / 9%), 0 1px 3px rgb(15 23 42 / 5%);
}

/* 输入框本体：去掉 Sender 自带边框，让整张卡片成为输入框 */
.sender-plain :deep(textarea) {
  font-size: 14px;
  line-height: 1.65;
}

.sender-plain :deep(.ant-sender-input),
.sender-plain :deep(.ant-sender-content) {
  background: transparent;
}

/* Sender 自身内边距清零，统一交给外层卡片控制，避免嵌套两套留白 */
.sender-card :deep(.ant-sender) {
  padding: 0;
}

/* 底部工具行：左「加号/插件」，右「模型 · 语音 · 发送」，两端对齐且整行等高 */
.sender-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
}

.sender-bar-left,
.sender-bar-right {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}

/* 模型选择：胶囊按钮，hover 加深，与发送按钮同高 */
.model-pick {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 30px;
  max-width: 168px;
  padding: 0 8px 0 10px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--ink-2);
  font-size: 12.5px;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}

.model-pick:hover {
  background: var(--fill-1);
  color: var(--ink);
}

.model-pick-name {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.model-pick-caret {
  flex: none;
  font-size: 10px;
  color: var(--ink-3);
}

/* 模型下拉：选项右侧显示当前勾选 */
.model-menu {
  min-width: 200px;
  max-height: 320px;
  overflow-y: auto;
  padding: 4px;
  border-radius: 10px;
}

.model-menu :deep(.arco-menu-item) {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 34px;
  font-size: 13px;
  border-radius: 7px;
}

.model-opt {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.model-opt-cur {
  flex: none;
  margin-left: 12px;
  color: var(--brand);
  font-weight: 600;
}

.attach-menu {
  min-width: 148px;
  padding: 4px;
  border-radius: 10px;
}

.attach-menu :deep(.arco-menu-item) {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  font-size: 13px;
  border-radius: 7px;
}

/* ---------------- 窄视口适配 ---------------- */
/* 抽屉、弹窗里可用宽度有限，会话栏按 216px 固定宽会把对话区挤到不可读 */
@media (max-width: 960px) {
  .chat-side {
    display: none;
  }
}

@media (max-width: 640px) {
  .chat-head {
    padding: 8px 10px;
  }

  .chat-scroll {
    padding: 10px 4px 4px;
  }

  .sender-card {
    padding: 8px 10px;
  }

  .sender-bar {
    gap: 8px;
  }
}

.sender-tool {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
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

.sender-tool.active {
  background: var(--brand-bg);
  color: var(--brand);
}

.sender-elapsed {
  color: var(--ink-3);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.sender-send,
.sender-stop {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border: none;
  border-radius: 50%;
  color: #fff;
  cursor: pointer;
  transition: opacity 0.2s, background 0.2s;
}

.sender-send {
  background: var(--brand);
}

.sender-send:disabled {
  background: var(--fill-2);
  color: var(--ink-3);
  cursor: not-allowed;
}

.sender-stop {
  background: var(--ink-2);
}

.pending-files {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 2px 2px 8px;
}

.pending-file {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 260px;
  padding: 4px 9px;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 8px;
  color: var(--ink-2);
  font-size: 12px;
}

.pending-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pending-size {
  flex: 0 0 auto;
  color: var(--ink-3);
  font-size: 11.5px;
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

/* 让 Sender 内部容器铺满卡片，工具栏与发送按钮靠下对齐 */
:deep(.omni-ai-sender .ant-sender),
:deep(.sender-card .ant-sender) {
  background: transparent;
  border: none;
  box-shadow: none;
  padding: 0;
}

:deep(.sender-card .ant-sender-content) {
  align-items: flex-end;
}
</style>
