/**
 * 上传任务队列（T-KB-16）。
 *
 * 模块级单例状态：文档管理抽屉负责入队，右下角上传任务面板负责展示与操作，
 * 页面刷新后通过后端任务列表恢复未完成任务，避免进度与失败原因丢失。
 *
 * 阶段：waiting 排队 → uploading 上传中（XHR 进度）→ processing 解析中（轮询后端任务）
 *       → done 可检索 / failed 失败 / cancelled 已取消。
 */
import { reactive } from 'vue'
import { runtime } from '@/api/runtime'
import type { KnowledgeBase, KnowledgeTaskView } from '@/types'

export interface UploadTaskItem {
  localId: string
  kbId: string
  kbName: string
  fileName: string
  fileSize: number
  percent: number
  phase: 'waiting' | 'uploading' | 'processing' | 'done' | 'failed' | 'cancelled'
  docId?: string
  taskId?: string
  error?: string
  message?: string
  /** 上传失败时保留本地文件，支持不重新选择直接重试（刷新页面后不可用） */
  file?: File
  strategy?: string
  controller?: AbortController
  createdAt: number
}

/** 模块级单例：抽屉、面板与页面共享同一份队列 */
const state = reactive({
  items: [] as UploadTaskItem[],
  /** 每完成 / 失败 / 取消一次自增，文档抽屉据此刷新列表 */
  revision: 0,
  /** 面板是否展开 */
  panelOpen: false
})

/** 并发上传上限：3 个文件同时传，其余排队，避免瞬时打满带宽与后端线程 */
const MAX_CONCURRENT = 3
let running = 0
let pollTimer: number | null = null
let seq = 0

function nextLocalId(): string {
  seq += 1
  return `up-${Date.now()}-${seq}`
}

/** 入队：把选中的多个文件加入上传队列并立即调度 */
function enqueue(kb: KnowledgeBase, files: File[], strategy?: string) {
  if (!files.length) return
  state.panelOpen = true
  for (const file of files) {
    state.items.unshift({
      localId: nextLocalId(),
      kbId: kb.id,
      kbName: kb.name,
      fileName: file.name,
      fileSize: file.size,
      percent: 0,
      phase: 'waiting',
      file,
      strategy,
      createdAt: Date.now()
    })
  }
  pump()
  ensurePolling()
}

/** 调度：按并发上限依次执行排队任务 */
function pump() {
  while (running < MAX_CONCURRENT) {
    const next = [...state.items].reverse().find(item => item.phase === 'waiting')
    if (!next) return
    void runUpload(next)
  }
}

async function runUpload(item: UploadTaskItem) {
  if (!item.file) {
    item.phase = 'failed'
    item.error = '本地文件已失效，请重新选择文件上传'
    state.revision += 1
    return
  }
  running += 1
  item.phase = 'uploading'
  item.percent = 0
  item.error = undefined
  item.message = '上传中'
  const controller = new AbortController()
  item.controller = controller
  try {
    const doc = await runtime.uploadKnowledgeFileWithProgress(
      item.kbId,
      item.file,
      { chunkStrategy: item.strategy },
      percent => {
        item.percent = percent
      },
      controller.signal
    )
    item.docId = doc.id
    item.percent = 100
    item.phase = 'processing'
    item.message = '解析中'
    ensurePolling()
    state.revision += 1
  } catch (e) {
    const err = e as { code?: number; message?: string }
    if (err.code === 499) {
      item.phase = 'cancelled'
      item.message = '已取消上传'
    } else {
      item.phase = 'failed'
      item.error = err.message || '上传失败'
    }
    state.revision += 1
  } finally {
    item.controller = undefined
    running -= 1
    pump()
    ensurePolling()
  }
}

/** 是否有进行中的任务：有则开启 2 秒轮询，全部收敛后自动停止 */
function hasActive(): boolean {
  return state.items.some(item =>
    item.phase === 'waiting' || item.phase === 'uploading' || item.phase === 'processing')
}

function ensurePolling() {
  if (!hasActive()) {
    stopPolling()
    return
  }
  if (pollTimer !== null) return
  pollTimer = window.setInterval(() => {
    void pollTasks()
  }, 2000)
  void pollTasks()
}

function stopPolling() {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

/** 轮询后端任务：按 docId 映射到本地条目，更新解析进展与终态 */
async function pollTasks() {
  const processing = state.items.filter(item => item.phase === 'processing' && item.docId)
  if (!processing.length) {
    if (!hasActive()) stopPolling()
    return
  }
  let tasks: KnowledgeTaskView[]
  try {
    tasks = await runtime.listKnowledgeTasks()
  } catch {
    return
  }
  // 任务列表按创建时间倒序：同一文档取最新一条
  for (const item of processing) {
    const task = tasks.find(t => t.docId === item.docId)
    if (!task) continue
    item.taskId = task.id
    if (task.status === '已完成' || task.docStatus === '已完成') {
      item.phase = 'done'
      item.percent = 100
      item.message = '可检索'
      item.error = undefined
      state.revision += 1
    } else if (task.status === '失败') {
      item.phase = 'failed'
      item.error = task.lastError || '解析失败，可重试'
      state.revision += 1
    } else if (task.status === '已取消') {
      item.phase = 'cancelled'
      item.message = '已取消'
      state.revision += 1
    } else if (task.status === '待执行') {
      item.message = '排队中'
    } else if (task.status === '处理中') {
      item.message = `解析中 ${task.docProgress ?? 0}%`
    }
  }
  if (!hasActive()) stopPolling()
}

/**
 * 页面刷新后从后端恢复任务（T-KB-16）：
 * 只恢复未完成（待执行 / 处理中）与最近 24 小时内的失败 / 已取消任务，
 * 已完成的旧任务不再回填，避免面板越积越多。
 */
async function syncFromServer() {
  let tasks: KnowledgeTaskView[]
  try {
    tasks = await runtime.listKnowledgeTasks()
  } catch {
    return
  }
  const dayAgo = Date.now() - 24 * 3600 * 1000
  let restored = 0
  for (const task of [...tasks].reverse()) {
    const active = task.status === '待执行' || task.status === '处理中'
    const recentFailed = task.status === '失败' || task.status === '已取消'
    if (!active && !recentFailed) continue
    const created = new Date((task.createdAt || '').replace(' ', 'T')).getTime()
    if (!active && !Number.isNaN(created) && created < dayAgo) continue
    const exists = state.items.some(item =>
      (item.taskId && item.taskId === task.id) || (item.docId && item.docId === task.docId))
    if (exists) continue
    const phase: UploadTaskItem['phase'] = active
      ? (task.status === '待执行' ? 'processing' : 'processing')
      : (task.status === '失败' ? 'failed' : 'cancelled')
    state.items.unshift({
      localId: `srv-${task.id}`,
      kbId: task.kbId,
      kbName: task.kbName,
      fileName: task.docName || '未命名文档',
      fileSize: 0,
      percent: task.docProgress ?? 0,
      phase,
      docId: task.docId,
      taskId: task.id,
      error: phase === 'failed' ? (task.lastError || '解析失败，可重试') : undefined,
      message: phase === 'processing'
        ? (task.status === '待执行' ? '排队中' : `解析中 ${task.docProgress ?? 0}%`)
        : (phase === 'cancelled' ? '已取消' : undefined),
      createdAt: created || Date.now()
    })
    restored += 1
  }
  if (restored > 0) {
    state.panelOpen = true
    ensurePolling()
  }
}

/** 取消任务：排队直接移除；上传中中断请求；解析中调用后端取消任务 */
async function cancel(item: UploadTaskItem) {
  if (item.phase === 'waiting') {
    item.phase = 'cancelled'
    item.message = '已取消上传'
    state.revision += 1
    return
  }
  if (item.phase === 'uploading') {
    item.controller?.abort()
    return
  }
  if (item.phase !== 'processing') return
  try {
    if (!item.taskId && item.docId) {
      // 恢复的任务或刚上传完尚未轮询到 taskId：先查一次
      const tasks = await runtime.listKnowledgeTasks(item.kbId)
      const task = tasks.find(t => t.docId === item.docId)
      if (task) item.taskId = task.id
    }
    if (item.taskId) {
      await runtime.cancelKnowledgeTask(item.taskId)
    } else if (item.docId) {
      await runtime.stopKnowledgeParse(item.kbId, item.docId)
    }
    item.phase = 'cancelled'
    item.message = '已取消'
    state.revision += 1
  } catch (e) {
    item.error = (e as Error).message || '取消失败'
  }
}

/** 重试：有 docId 走文档重试解析；仅上传失败的用本地文件重新入队 */
async function retry(item: UploadTaskItem) {
  item.error = undefined
  if (item.docId) {
    try {
      await runtime.retryKnowledgeDoc(item.kbId, item.docId)
      item.phase = 'processing'
      item.message = '已重新提交解析'
      ensurePolling()
      state.revision += 1
    } catch (e) {
      item.phase = 'failed'
      item.error = (e as Error).message || '重试失败'
    }
    return
  }
  if (item.file) {
    item.phase = 'waiting'
    item.percent = 0
    item.message = '排队中'
    pump()
    ensurePolling()
    return
  }
  item.error = '本地文件已失效，请重新选择文件上传'
}

/** 清除已结束（完成 / 已取消）的条目，失败项保留以便重试 */
function clearFinished() {
  state.items = state.items.filter(item => item.phase !== 'done' && item.phase !== 'cancelled')
  if (!state.items.length) state.panelOpen = false
}

/** 移除单条（仅已结束条目可移除） */
function removeItem(localId: string) {
  state.items = state.items.filter(item => item.localId !== localId)
  if (!state.items.length) state.panelOpen = false
}

export function useUploadTasks() {
  return {
    state,
    enqueue,
    cancel,
    retry,
    clearFinished,
    removeItem,
    syncFromServer,
    ensurePolling
  }
}
