/**
 * 沙箱服务接口（M1）
 * ------------------------------------------------------------------
 * 对应后端 SandboxController（/api/v1/sandboxes）。
 * 1. 分配 / 查询 / 回收 / 恢复沙箱；
 * 2. 心跳续期（沙箱内工具调用周期触发，防止空闲回收）；
 * 3. 状态事件流（SSE）：snapshot 建连快照 + status 状态流转。
 *
 * 后端未启用真实容器运行时时返回 degraded=true 与 degradedReason，
 * 页面据此展示「降级运行」提示，不伪造运行态。
 */
import { request, sseUrl } from './http'

/** 沙箱视图：与后端 SandboxDtos.SandboxView 一一对应 */
export interface SandboxView {
  id: string
  workspaceId: string | null
  executionId: string | null
  runtime: string
  degraded: boolean
  status: string
  image: string | null
  podName: string | null
  cpuMilli: number
  memoryMb: number
  diskMb: number
  maxMinutes: number
  usedSeconds: number
  statusMessage: string | null
  degradedReason: string | null
  createdAt: string | null
  lastActiveAt: string | null
}

/** 命令执行结果：与后端 SandboxDtos.ExecResult 一一对应 */
export interface ExecResult {
  sandboxId: string
  blocked: boolean
  reason: string | null
  exitCode: number
  stdout: string
  stderr: string
}

export const sandboxApi = {
  /** 分配（或复用）当前用户的沙箱；同一工作空间幂等复用，不同工作空间各自独立 */
  allocate(body: { workspaceId?: string; executionId?: string } = {}) {
    return request<SandboxView>('/v1/sandboxes/allocate', { method: 'POST', body })
  },

  /** 在沙箱内执行命令：危险命令由后端拦截并返回 blocked=true */
  exec(id: string, body: { command: string; timeoutSeconds?: number }) {
    return request<ExecResult>(`/v1/sandboxes/${encodeURIComponent(id)}/exec`, { method: 'POST', body })
  },

  /** 我的活跃沙箱列表 */
  listMine() {
    return request<SandboxView[]>('/v1/sandboxes')
  },

  /** 沙箱详情 */
  detail(id: string) {
    return request<SandboxView>(`/v1/sandboxes/${encodeURIComponent(id)}`)
  },

  /** 心跳续期，返回空体 */
  heartbeat(id: string) {
    return request<void>(`/v1/sandboxes/${encodeURIComponent(id)}/heartbeat`, { method: 'POST' })
  },

  /** 手动回收：任务结束后立即释放资源 */
  recycle(id: string) {
    return request<SandboxView>(`/v1/sandboxes/${encodeURIComponent(id)}/recycle`, { method: 'POST' })
  },

  /** 异常恢复：容器重建 + 数据卷保留 + 完整性校验，超限返回 409 */
  recover(id: string) {
    return request<SandboxView>(`/v1/sandboxes/${encodeURIComponent(id)}/recover`, { method: 'POST' })
  },

  /** 状态事件流地址（EventSource 使用，Token 走查询参数） */
  eventsUrl(id: string) {
    return sseUrl(`/v1/sandboxes/${encodeURIComponent(id)}/events`)
  }
}

/**
 * 订阅沙箱状态事件流。
 *
 * @returns 关闭函数；连接异常时触发 onError，由调用方降级为轮询 detail
 */
export function openSandboxStream(
  id: string,
  handlers: {
    onSnapshot?: (view: SandboxView) => void
    onStatus?: (view: SandboxView) => void
    onError?: () => void
  }
): () => void {
  const source = new EventSource(sandboxApi.eventsUrl(id))
  const bind = (name: string, callback?: (view: SandboxView) => void) => {
    if (!callback) return
    source.addEventListener(name, event => {
      try {
        callback(JSON.parse((event as MessageEvent).data) as SandboxView)
      } catch {
        // 单条帧解析失败不影响后续状态
      }
    })
  }
  bind('snapshot', handlers.onSnapshot)
  bind('status', handlers.onStatus)
  source.onerror = () => {
    handlers.onError?.()
    source.close()
  }
  return () => source.close()
}
