import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { apiUrl, authHeaders, request, setToken, signedUrl } from '../http'

/**
 * 测试环境为 node，无 localStorage：注入一个内存实现供 Token / 操作人读写。
 */
beforeAll(() => {
  const store = new Map<string, string>()
  vi.stubGlobal('localStorage', {
    getItem: (key: string) => store.get(key) ?? null,
    setItem: (key: string, value: string) => void store.set(key, value),
    removeItem: (key: string) => void store.delete(key),
    clear: () => store.clear()
  })
})

/**
 * HTTP 客户端关键约束回归：
 * 1. signedUrl 必须带 token（产物下载 / 预览、EventSource 直链依赖它）；
 * 2. authHeaders 供原生 fetch / XHR 复用，需同时带 Token 与 X-Actor；
 * 3. request 的 skipAuth 用于渠道嵌入等公开接口，不得泄漏平台登录态。
 */
describe('signedUrl（直链场景 Token 透传）', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('已登录时附加 token 查询参数', () => {
    setToken('tk-123')
    const url = signedUrl('/v1/tasks/t1/artifacts/download?path=a.md')
    expect(url).toBe(`${apiUrl('/v1/tasks/t1/artifacts/download?path=a.md')}&token=tk-123`)
  })

  it('未登录时不追加多余参数', () => {
    const url = signedUrl('/v1/sandboxes/s1/events')
    expect(url).toBe(apiUrl('/v1/sandboxes/s1/events'))
  })
})

describe('authHeaders（原生请求头组装）', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('携带 Bearer Token 与 URL 编码后的操作人', () => {
    setToken('tk-9')
    localStorage.setItem('omnisynth:current-user', JSON.stringify({ name: '张三' }))
    const headers = authHeaders({ Accept: 'application/json' })
    expect(headers.Authorization).toBe('Bearer tk-9')
    expect(headers['X-Actor']).toBe(encodeURIComponent('张三'))
    expect(headers.Accept).toBe('application/json')
  })

  it('未登录时不写鉴权头', () => {
    const headers = authHeaders()
    expect(headers.Authorization).toBeUndefined()
    expect(headers['X-Actor']).toBeUndefined()
  })
})

describe('request（公开接口不携带登录态）', () => {
  beforeEach(() => {
    localStorage.clear()
    setToken('tk-secret')
  })

  it('skipAuth 为 true 时请求不携带 Authorization', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: new Headers({ 'content-type': 'application/json' }),
      text: async () => JSON.stringify({ code: 0, message: 'ok', data: { answer: 'hi' } }),
      json: async () => ({ code: 0, message: 'ok', data: { answer: 'hi' } })
    })
    vi.stubGlobal('fetch', fetchMock)

    const data = await request<{ answer: string }>('/v1/public/channel/c1/ask', {
      method: 'POST',
      body: { appKey: 'k' },
      skipAuth: true
    })

    const [, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    const headers = init.headers as Record<string, string>
    expect(headers.Authorization).toBeUndefined()
    expect(headers['X-Actor']).toBeUndefined()
    expect(data.answer).toBe('hi')
    vi.unstubAllGlobals()
  })
})
