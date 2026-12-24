/**
 * 应用连接器接口封装（M8）
 * ------------------------------------------------------------------
 * 连接器只负责「授权」，授权成功后工具注册进 MCP 网关，
 * 调用仍走 /v1/mcp/services/{id}/invoke，不存在第二套通道。
 */
import { request } from './http'

/** 目录卡片：授权状态按当前用户维度聚合 */
export interface ConnectorView {
  id: string
  code: string
  name: string
  category: string
  vendor: string
  description: string
  logoText: string
  /** oauth2 / apikey */
  authType: string
  builtin: boolean
  /** 已上架 / 调试中 / 已下架 */
  status: string
  serviceId: string
  toolCount: number
  scanResult: string
  scanDetail: string
  authorizeUrl: string
  /** 未授权 / 授权中 / 已授权 / 已失效 / 已撤销 */
  authStatus: string
  accountLabel: string
  authorizedAt: string
  expiresAt: string
  enabled: boolean
  mask: string
}

/** 授权发起结果：degraded=true 表示 IdP 未配置，需改用 API Key */
export interface ConnectorAuthorizeResult {
  connectorId: string
  mode: string
  authorizeUrl: string
  state: string
  degraded: boolean
  message: string
}

/** 授权结果：自动注册的 MCP 工具一并回传 */
export interface ConnectorAuthResult {
  connectorId: string
  status: string
  accountLabel: string
  mask: string
  registeredTools: number
  tools: string[]
  message: string
}

/** 安全扫描结果 */
export interface ConnectorScanResult {
  connectorId: string
  result: string
  detail: string
  scopesCount: number
}

/** 目录统计 */
export interface ConnectorStats {
  total: number
  online: number
  authorized: number
  builtin: number
  highRisk: number
}

/** 新建 / 编辑连接器的入参：只登记目录元数据与工具模板，不建立调用通道 */
export interface ConnectorSavePayload {
  code: string
  name: string
  category?: string
  vendor?: string
  description?: string
  logoText?: string
  /** oauth2 / apikey */
  authType: string
  authorizeUrl?: string
  tokenUrl?: string
  defaultScopes?: string
  /** 每行「工具名|说明|HTTP方法」 */
  toolTemplate?: string
}

/** 目录浏览 */
export function listConnectors(params: { category?: string; keyword?: string } = {}) {
  const query = new URLSearchParams()
  if (params.category) query.set('category', params.category)
  if (params.keyword) query.set('keyword', params.keyword)
  const suffix = query.toString()
  return request<ConnectorView[]>(`/v1/connectors${suffix ? `?${suffix}` : ''}`)
}

/** 新建第三方连接器 */
export function createConnector(payload: ConnectorSavePayload) {
  return request<ConnectorView>('/v1/connectors', { method: 'POST', body: payload })
}

/** 编辑连接器 */
export function updateConnector(id: string, payload: ConnectorSavePayload) {
  return request<ConnectorView>(`/v1/connectors/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
}

/** 删除连接器：内置与已授权连接器后端会拒绝 */
export function removeConnector(id: string) {
  return request<void>(`/v1/connectors/${encodeURIComponent(id)}`, { method: 'DELETE' })
}

/** 目录统计 */
export function getConnectorStats() {
  return request<ConnectorStats>('/v1/connectors/stats')
}

/** API Key 授权：明文只上行一次，后端加密落库 */
export function authorizeConnectorApiKey(
  id: string,
  payload: { apiKey: string; accountLabel?: string; scopeType?: string; scopeId?: string }
) {
  return request<ConnectorAuthResult>(`/v1/connectors/${encodeURIComponent(id)}/authorize/apikey`, {
    method: 'POST',
    body: payload
  })
}

/** 发起 OAuth2 授权 */
export function authorizeConnector(
  id: string,
  payload: { scopeType?: string; scopeId?: string; redirectUri?: string } = {}
) {
  return request<ConnectorAuthorizeResult>(`/v1/connectors/${encodeURIComponent(id)}/authorize`, {
    method: 'POST',
    body: payload
  })
}

/** OAuth2 回调换取 token 并注册工具 */
export function connectorCallback(payload: { state: string; code?: string; error?: string; errorDescription?: string }) {
  return request<ConnectorAuthResult>('/v1/connectors/authorize/callback', { method: 'POST', body: payload })
}

/** 启用开关 */
export function toggleConnector(id: string, enabled: boolean, scopeType = 'user') {
  return request<ConnectorView>(`/v1/connectors/${encodeURIComponent(id)}/toggle`, {
    method: 'POST',
    body: { enabled, scopeType }
  })
}

/** 安全扫描 */
export function scanConnector(id: string) {
  return request<ConnectorScanResult>(`/v1/connectors/${encodeURIComponent(id)}/scan`, { method: 'POST' })
}

/** 提交上架审核 */
export function submitConnector(id: string) {
  return request<ConnectorScanResult>(`/v1/connectors/${encodeURIComponent(id)}/submit`, { method: 'POST' })
}
