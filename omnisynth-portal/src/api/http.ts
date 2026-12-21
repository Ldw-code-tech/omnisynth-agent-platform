/**
 * HTTP 客户端
 * ------------------------------------------------------------------
 * 1. 全部业务数据统一走后端 /api/v1，不再回退本地 Mock；
 * 2. 统一响应包解析（code=0 成功）、统一错误提示、统一 Token 注入；
 * 3. 所有请求带超时，避免后端未启动时页面长时间挂起。
 */
import type { ApiResult } from '@/types'

/** 网关前缀：开发态由 vite proxy 转发到 http://127.0.0.1:8080 */
const API_BASE = (import.meta.env.VITE_API_BASE as string) || '/api'
const TOKEN_KEY = 'omnisynth:token'

/** 业务错误：携带后端业务码，便于调用方区分 401 / 409 等场景 */
export class ApiError extends Error {
  readonly code: number

  constructor(code: number, message: string) {
    super(message)
    this.code = code
    this.name = 'ApiError'
  }
}

/** 写入 / 读取 / 清除 Token（登录后持久化，刷新页面仍可恢复） */
export function setToken(token: string) {
  if (token) localStorage.setItem(TOKEN_KEY, token)
  else localStorage.removeItem(TOKEN_KEY)
}

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) || ''
}

/** 读取当前演示身份，作为后端开发态的 X-Actor 请求头 */
function actorHeader(): string {
  try {
    const raw = localStorage.getItem('omnisynth:current-user')
    if (raw) return (JSON.parse(raw) as { name?: string }).name || ''
  } catch {
    // 忽略本地数据损坏
  }
  return ''
}

/** 拼接完整接口地址（供 EventSource 等无法走封装的场景使用） */
export function apiUrl(path: string): string {
  return `${API_BASE}${path}`
}

/** 组装鉴权请求头（Token + X-Actor），供原生 fetch/XHR 场景复用 */
export function authHeaders(extra: Record<string, string> = {}): Record<string, string> {
  const headers: Record<string, string> = { ...extra }
  const token = getToken()
  if (token) headers.Authorization = `Bearer ${token}`
  const actor = actorHeader()
  if (actor) headers['X-Actor'] = encodeURIComponent(actor)
  return headers
}

/**
 * 带 Token 的直链地址。
 *
 * <p>用于 EventSource、window.open、a 标签下载等无法自定义请求头的场景：
 * 后端 JwtAuthenticationFilter 支持从查询参数 token 解析身份。</p>
 */
export function signedUrl(path: string): string {
  const token = getToken()
  if (!token) return apiUrl(path)
  return `${apiUrl(path)}${path.includes('?') ? '&' : '?'}token=${encodeURIComponent(token)}`
}

/** SSE 地址：EventSource 不能自定义请求头，Token 通过查询参数传递 */
export function sseUrl(path: string): string {
  return signedUrl(path)
}

/**
 * 通用请求方法。
 *
 * @param path      以 /v1 开头的接口路径
 * @param init      fetch 配置，body 传对象时自动 JSON 序列化；skipAuth=true 时不带登录态
 * @param timeoutMs 超时时间，默认 20 秒；健康探测使用更短超时
 */
export async function request<T>(
  path: string,
  init: Omit<RequestInit, 'body'> & { body?: unknown; skipAuth?: boolean } = {},
  timeoutMs = 20000
): Promise<T> {
  const { skipAuth = false, ...rest } = init
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  const headers: Record<string, string> = {
    Accept: 'application/json',
    ...(rest.headers as Record<string, string> | undefined)
  }
  // 公开接口（如渠道嵌入）不携带平台登录态，避免内部身份泄漏给外部站点
  if (!skipAuth) {
    const token = getToken()
    if (token) headers.Authorization = `Bearer ${token}`
    const actor = actorHeader()
    // HTTP 头仅允许 ISO-8859-1，中文操作人需先做 URL 编码，后端再解码还原
    if (actor) headers['X-Actor'] = encodeURIComponent(actor)
  }

  let body = rest.body as BodyInit | undefined
  // FormData / Blob 由浏览器自动生成带 boundary 的 Content-Type，不能手动指定
  const binaryBody = typeof FormData !== 'undefined' && rest.body instanceof FormData
  if (rest.body !== undefined && typeof rest.body !== 'string' && !binaryBody) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(rest.body)
  }

  try {
    const response = await fetch(apiUrl(path), { ...rest, headers, body, signal: controller.signal })
    const text = await response.text()
    const payload = text ? (JSON.parse(text) as ApiResult<T>) : ({ code: 0, message: '', data: undefined } as ApiResult<T>)
    if (!response.ok || payload.code !== 0) {
      throw new ApiError(payload.code || response.status, payload.message || `请求失败（${response.status}）`)
    }
    return payload.data
  } catch (error) {
    if (error instanceof ApiError) throw error
    if ((error as Error).name === 'AbortError') throw new ApiError(408, '请求超时，请确认后端服务已启动')
    throw new ApiError(0, (error as Error).message || '网络异常')
  } finally {
    clearTimeout(timer)
  }
}

/**
 * SSE 流式请求（POST + fetch 流式读取）。
 * ------------------------------------------------------------------
 * EventSource 不支持 POST 与自定义请求头，这里用 fetch 手动读取响应流，
 * 按标准 SSE 帧格式（event:/data: 行）逐帧解析后回调，适用于对话打字机输出。
 *
 * @param signal 外部中断信号，用于「停止生成」；中断时抛 AbortError，由调用方静默处理
 */
export async function openStream(
  path: string,
  body: unknown,
  onEvent: (event: string, data: Record<string, unknown>) => void,
  signal?: AbortSignal
): Promise<void> {
  const headers: Record<string, string> = {
    Accept: 'text/event-stream',
    'Content-Type': 'application/json'
  }
  const token = getToken()
  if (token) headers.Authorization = `Bearer ${token}`
  const actor = actorHeader()
  if (actor) headers['X-Actor'] = encodeURIComponent(actor)

  const response = await fetch(apiUrl(path), { method: 'POST', headers, body: JSON.stringify(body), signal })
  if (!response.ok || !response.body) {
    let message = `请求失败（${response.status}）`
    try {
      const text = await response.text()
      const payload = text ? (JSON.parse(text) as { message?: string }) : null
      if (payload?.message) message = payload.message
    } catch {
      // 保留默认错误信息
    }
    throw new ApiError(response.status, message)
  }

  // 追踪是否已收到终态帧：服务端先推 done 再关闭连接时，部分网关会直接掐断
  // chunked 结尾，浏览器读到的是 network error；这种情况数据其实已经完整送达，不应算失败
  const state = { finished: false }
  try {
    await readFrames(response.body, (event, data) => {
      if (event === 'done' || event === 'error') state.finished = true
      onEvent(event, data)
    })
  } catch (error) {
    if ((error as Error).name === 'AbortError') throw error
    if (state.finished) return
    // 其余错误统一包装，避免页面只看到浏览器原始的 network error
    throw new ApiError(0, `流式连接中断：${(error as Error).message || '网络异常'}`)
  }
}

/** 按 SSE 帧格式逐行解析响应流，空行作为一帧结束 */
async function readFrames(
  stream: ReadableStream<Uint8Array>,
  onEvent: (event: string, data: Record<string, unknown>) => void
): Promise<void> {
  const reader = stream.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let eventName = ''
  let dataLines: string[] = []
  const flush = () => {
    if (!eventName && !dataLines.length) return false
    const raw = dataLines.join('\n')
    let data: Record<string, unknown>
    try {
      data = raw ? (JSON.parse(raw) as Record<string, unknown>) : {}
    } catch {
      data = { text: raw }
    }
    const name = eventName || 'message'
    onEvent(name, data)
    eventName = ''
    dataLines = []
    // done / error 是终态帧：拿到即视为本次流已成功收完，不再等剩余字节，
    // 避免服务端关闭连接时网关掐断 chunked 尾部导致误判为网络失败
    return name === 'done' || name === 'error'
  }
  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      let idx: number
      while ((idx = buffer.indexOf('\n')) >= 0) {
        const line = buffer.slice(0, idx).replace(/\r$/, '')
        buffer = buffer.slice(idx + 1)
        if (line === '') {
          if (flush()) return
          continue
        }
        if (line.startsWith('event:')) eventName = line.slice(6).trim()
        else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
      }
    }
    flush()
  } finally {
    reader.cancel().catch(() => { /* 流已关闭 */ })
  }
}
