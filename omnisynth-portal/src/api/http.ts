/**
 * 二期 HTTP 客户端
 * ------------------------------------------------------------------
 * 设计目标：
 * 1. 与一期 Mock 层并存：Mock 保证无后端时演示不中断，HTTP 用于真实运行引擎联调；
 * 2. 统一响应包解析（code=0 成功）、统一错误提示、统一 Token 注入；
 * 3. 所有请求带超时，避免后端未启动时页面长时间挂起。
 *
 * 切换方式：在 .env.local 中设置 VITE_RUNTIME_MODE=mock 可强制走 Mock；
 * 默认 auto：首次调用探测 /v1/auth/health，可用则走后端，否则自动回退。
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

/** SSE 地址：EventSource 不能自定义请求头，Token 通过查询参数传递 */
export function sseUrl(path: string): string {
  const token = getToken()
  return `${apiUrl(path)}${path.includes('?') ? '&' : '?'}token=${encodeURIComponent(token)}`
}

/**
 * 通用请求方法。
 *
 * @param path      以 /v1 开头的接口路径
 * @param init      fetch 配置，body 传对象时自动 JSON 序列化
 * @param timeoutMs 超时时间，默认 20 秒；健康探测使用更短超时
 */
export async function request<T>(path: string, init: Omit<RequestInit, 'body'> & { body?: unknown } = {}, timeoutMs = 20000): Promise<T> {
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  const headers: Record<string, string> = {
    Accept: 'application/json',
    ...(init.headers as Record<string, string> | undefined)
  }
  const token = getToken()
  if (token) headers.Authorization = `Bearer ${token}`
  const actor = actorHeader()
  // HTTP 头仅允许 ISO-8859-1，中文操作人需先做 URL 编码，后端再解码还原
  if (actor) headers['X-Actor'] = encodeURIComponent(actor)

  let body = init.body as BodyInit | undefined
  if (init.body !== undefined && typeof init.body !== 'string') {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(init.body)
  }

  try {
    const response = await fetch(apiUrl(path), { ...init, headers, body, signal: controller.signal })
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
