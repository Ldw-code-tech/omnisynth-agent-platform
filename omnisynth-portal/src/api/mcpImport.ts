/**
 * MCP 工具导入接口封装
 * ------------------------------------------------------------------
 * 粘贴 GitHub / Gitee / GitLab 等第三方仓库链接，后端抓取仓库关键文件，
 * 大模型解析出候选 MCP 工具清单；用户确认后走真实链路注册到 MCP 网关。
 * 统一访问后端 /api/v1/mcp/import。
 */
import { request } from './http'

/** 候选工具：解析结果，用户可编辑后确认入库 */
export interface McpImportCandidateTool {
  name: string
  description: string
  method: 'GET' | 'POST'
  /** 示例参数（JSON 字符串），入库时缺失 Schema 会按示例自动推断 */
  sample: string
  inputSchema: string
  selected: boolean
  /** 来源：大模型解析 / README 源码启发式解析 */
  source: string
}

/** 解析结果：任务信息 + 候选工具清单 */
export interface McpImportParseResult {
  jobId: string
  repoUrl: string
  repoType: string
  owner: string
  repo: string
  branch: string
  repoDescription: string
  /** 解析方式：大模型 / 启发式 */
  parseMode: string
  summary: string
  filesAnalyzed: number
  suggestedServiceName: string
  suggestedEndpoint: string | null
  tools: McpImportCandidateTool[]
}

/** 确认导入结果 */
export interface McpImportConfirmResult {
  jobId: string
  serviceId: string
  serviceName: string
  toolCount: number
  status: string
}

/** 导入任务历史记录 */
export interface McpImportJobView {
  id: string
  repoUrl: string
  repoType: string
  repo: string
  branch: string
  status: string
  parseMode: string
  summary: string
  filesAnalyzed: number
  toolCount: number
  importedServiceId: string
  ownerActor: string
  error: string
  updatedAt: string
}

/** 解析仓库：返回导入任务与候选工具清单 */
export function parseMcpRepo(repoUrl: string) {
  return request<McpImportParseResult>('/v1/mcp/import/parse', {
    method: 'POST',
    body: { repoUrl }
  })
}

/** 确认导入：注册 MCP 服务并登记工具 */
export function confirmMcpImport(payload: {
  jobId: string
  serviceName: string
  system: string
  transport: string
  auth: string
  endpoint: string
  secretRef?: string
  description?: string
  tools: McpImportCandidateTool[]
}) {
  return request<McpImportConfirmResult>('/v1/mcp/import/confirm', {
    method: 'POST',
    body: payload
  })
}

/** 导入任务历史 */
export function listMcpImportJobs() {
  return request<McpImportJobView[]>('/v1/mcp/import/jobs')
}

/** 导入任务详情：刷新单个任务的解析结果与候选工具清单 */
export function getMcpImportJob(id: string) {
  return request<McpImportParseResult>(`/v1/mcp/import/jobs/${encodeURIComponent(id)}`)
}

/** 仓库中的 SKILL.md：路径 + 原文 */
export interface RepoSkillFile {
  path: string
  content: string
}

/** 仓库技能扫描结果 */
export interface RepoSkillsResult {
  repoUrl: string
  repoType: string
  owner: string
  repo: string
  branch: string
  scannedFiles: number
  skills: RepoSkillFile[]
}

/**
 * 扫描仓库中的 SKILL.md：技能导入用。
 * 不做大模型推断，直接返回原文，由 importRepoSkills 批量入库。
 */
export function scanRepoSkills(repoUrl: string) {
  return request<RepoSkillsResult>('/v1/mcp/import/skills/scan', {
    method: 'POST',
    body: { repoUrl }
  })
}

/** 单个技能的导入结果 */
export interface RepoSkillImportItem {
  path: string
  ok: boolean
  alias: string
  message: string
}

/** 批量导入结果 */
export interface RepoSkillImportResult {
  okCount: number
  items: RepoSkillImportItem[]
}

/**
 * 批量导入仓库技能：后端统一补齐 alias / runtime 后入库。
 * 第三方技能仓库（Claude / Agent Skills）只有 name + description，
 * 与平台技能格式不一致，适配逻辑放在后端以免多处维护。
 */
export function importRepoSkills(repoUrl: string, skills: RepoSkillFile[]) {
  return request<RepoSkillImportResult>('/v1/mcp/import/skills/import', {
    method: 'POST',
    body: { repoUrl, skills }
  })
}
