/**
 * MCP Server 构建器接口封装
 * ------------------------------------------------------------------
 * 把 mcp-builder 方法论产品化：定义工具 → 评审打分 → 生成脚手架代码
 * → 生成评估集 XML → 注册到 MCP 网关。统一访问后端 /api/v1/mcp/builder。
 */
import type {
  McpBuilderEvaluationResult,
  McpBuilderGenerateResult,
  McpBuilderProject,
  McpBuilderProjectRequest,
  McpBuilderRegisterResult,
  McpBuilderReviewResult
} from '@/types'
import { request } from './http'

/** 构建器项目清单 */
export function listBuilderProjects() {
  return request<McpBuilderProject[]>('/v1/mcp/builder/projects')
}

/** 创建构建器项目 */
export function createBuilderProject(payload: McpBuilderProjectRequest) {
  return request<McpBuilderProject>('/v1/mcp/builder/projects', { method: 'POST', body: payload })
}

/** 项目详情 */
export function getBuilderProject(id: string) {
  return request<McpBuilderProject>(`/v1/mcp/builder/projects/${encodeURIComponent(id)}`)
}

/** 更新项目（含工具定义） */
export function updateBuilderProject(id: string, payload: McpBuilderProjectRequest) {
  return request<McpBuilderProject>(`/v1/mcp/builder/projects/${encodeURIComponent(id)}`, {
    method: 'PUT',
    body: payload
  })
}

/** 删除项目，返回删除后的项目清单 */
export function deleteBuilderProject(id: string) {
  return request<McpBuilderProject[]>(`/v1/mcp/builder/projects/${encodeURIComponent(id)}`, {
    method: 'DELETE'
  })
}

/** 质量评审：返回评分与问题清单，评审逻辑全部以后端为准 */
export function reviewBuilderProject(id: string) {
  return request<McpBuilderReviewResult>(`/v1/mcp/builder/projects/${encodeURIComponent(id)}/review`, {
    method: 'POST'
  })
}

/** 生成 TS/Python 脚手架代码 */
export function generateBuilderProject(id: string) {
  return request<McpBuilderGenerateResult>(`/v1/mcp/builder/projects/${encodeURIComponent(id)}/generate`, {
    method: 'POST'
  })
}

/** 生成评估集（10 组 qa_pair + XML） */
export function generateBuilderEvaluation(id: string) {
  return request<McpBuilderEvaluationResult>(`/v1/mcp/builder/projects/${encodeURIComponent(id)}/evaluation`, {
    method: 'POST'
  })
}

/** 一键注册到现有 MCP 网关（端点必须 http/https，评审通过后才允许） */
export function registerBuilderProject(
  id: string,
  payload: { endpoint: string; auth?: 'OAuth2' | 'API Key' | 'mTLS'; secretRef?: string }
) {
  return request<McpBuilderRegisterResult>(`/v1/mcp/builder/projects/${encodeURIComponent(id)}/register`, {
    method: 'POST',
    body: payload
  })
}
