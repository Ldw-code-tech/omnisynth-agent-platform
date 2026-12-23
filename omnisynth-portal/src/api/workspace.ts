/**
 * 工作空间 / 文件中心 API 层（M1 / T-M1-07 ~ T-M1-12）
 * ------------------------------------------------------------------
 * 对应后端 WorkspaceController（/api/v1/workspaces）。
 * 1. 空间管理：默认空间、空间列表、创建、删除；
 * 2. 目录与文件：目录浏览、多文件上传（XHR 支持进度）、新建目录、
 *    重命名、移动、删除、搜索；
 * 3. 文件内容：预览 / 下载地址（带 Token 查询参数，兼容鉴权拦截器）。
 */
import { apiUrl, request, getToken, signedUrl } from './http'

/* ================================================================
 * 后端 DTO 类型（与 WorkspaceDtos 一一对应）
 * ================================================================ */

/** 工作空间视图 */
export interface WorkspaceView {
  id: string
  scope: string
  ownerId: string
  name: string
  storageBackend: string
  degraded: boolean
  storageDescription: string
  quotaMb: number
  usedMb: number
  remainingMb: number
  fileCount: number
  isDefault: boolean
  createdAt: string
}

/** 文件 / 目录条目 */
export interface FileView {
  id: string
  name: string
  path: string
  parentPath: string
  entryType: 'FILE' | 'DIR' | string
  ext: string
  mimeType: string
  sizeBytes: number
  source: string
  sourceRef: string
  referenced: boolean
  previewKind: 'IMAGE' | 'PDF' | 'MARKDOWN' | 'TEXT' | 'OTHER' | string
  updatedAt: string
}

/** 目录内容（含面包屑） */
export interface DirectoryView {
  workspaceId: string
  path: string
  breadcrumbs: { name: string; path: string }[]
  entries: FileView[]
  total: number
}

/** 上传结果（逐文件回执，失败项带原因） */
export interface UploadResult {
  name: string
  path: string | null
  success: boolean
  message: string
}

/** 上传进度回调参数 */
export interface UploadProgress {
  name: string
  loaded: number
  total: number
  percent: number
}

/* ================================================================
 * 空间管理
 * ================================================================ */

/** 获取（不存在则自动创建）当前用户的默认工作空间 */
export function getDefaultWorkspace(): Promise<WorkspaceView> {
  return request('/v1/workspaces/default')
}

/** 我的全部工作空间（个人空间 + 自建空间 + 项目空间） */
export function listWorkspaces(): Promise<WorkspaceView[]> {
  return request('/v1/workspaces')
}

/** 工作空间详情 */
export function getWorkspace(id: string): Promise<WorkspaceView> {
  return request(`/v1/workspaces/${encodeURIComponent(id)}`)
}

/** 新建项目空间：ownerId 为归属对象（项目/任务集）ID */
export function createWorkspace(body: { scope: string; ownerId: string; name: string }): Promise<WorkspaceView> {
  return request('/v1/workspaces', { method: 'POST', body })
}

/** 新建「我的工作空间」：用户自建的运行目录，不带归属业务对象 */
export function createMySpace(body: { name: string }): Promise<WorkspaceView> {
  return request('/v1/workspaces/mine', { method: 'POST', body })
}

/** 删除工作空间（软删除，默认空间不可删） */
export function deleteWorkspace(id: string): Promise<void> {
  return request(`/v1/workspaces/${encodeURIComponent(id)}`, { method: 'DELETE' })
}

/* ================================================================
 * 目录与文件
 * ================================================================ */

/** 浏览目录：返回条目 + 面包屑 */
export function listFiles(workspaceId: string, path?: string): Promise<DirectoryView> {
  const query = path ? `?path=${encodeURIComponent(path)}` : ''
  return request(`/v1/workspaces/${workspaceId}/files${query}`)
}

/**
 * 多文件上传（XHR 实现，支持逐文件进度回调）。
 * request() 基于 fetch 无上传进度，这里单独用 XMLHttpRequest；
 * 单文件失败不中断整批，与后端逐条回执口径一致。
 */
export function uploadFiles(
  workspaceId: string,
  path: string,
  files: File[],
  onProgress?: (p: UploadProgress) => void
): Promise<UploadResult[]> {
  return new Promise((resolve, reject) => {
    const form = new FormData()
    files.forEach(f => form.append('files', f))
    const xhr = new XMLHttpRequest()
    xhr.open('POST', apiUrl(`/v1/workspaces/${workspaceId}/upload?path=${encodeURIComponent(path || '/')}`))
    const token = getToken()
    if (token) xhr.setRequestHeader('Authorization', `Bearer ${token}`)
    xhr.responseType = 'json'
    // 上传进度：xhr.upload 的 progress 事件按批次整体触发，按文件数均摊展示
    xhr.upload.onprogress = e => {
      if (!onProgress || !e.lengthComputable) return
      files.forEach(f => {
        onProgress({
          name: f.name,
          loaded: Math.round((f.size / (e.total || 1)) * e.loaded),
          total: f.size,
          percent: Math.round((e.loaded / (e.total || 1)) * 100)
        })
      })
    }
    xhr.onerror = () => reject(new Error('网络异常，上传失败'))
    xhr.onload = () => {
      const payload = xhr.response as { code?: number; message?: string; data?: UploadResult[] } | null
      if (!payload || payload.code !== 0) {
        reject(new Error(payload?.message || `上传失败（${xhr.status}）`))
        return
      }
      resolve(payload.data || [])
    }
    xhr.send(form)
  })
}

/** 新建目录 */
export function mkdir(workspaceId: string, parentPath: string, name: string): Promise<FileView> {
  return request(`/v1/workspaces/${workspaceId}/mkdir`, { method: 'POST', body: { parentPath, name } })
}

/** 重命名（文件或目录） */
export function rename(workspaceId: string, path: string, newName: string): Promise<FileView> {
  return request(
    `/v1/workspaces/${workspaceId}/rename?path=${encodeURIComponent(path)}`,
    { method: 'POST', body: { newName } }
  )
}

/** 移动文件 / 目录到目标目录 */
export function move(workspaceId: string, path: string, targetPath: string): Promise<FileView> {
  return request(
    `/v1/workspaces/${workspaceId}/move?path=${encodeURIComponent(path)}`,
    { method: 'POST', body: { targetPath } }
  )
}

/** 删除（软删除，目录递归） */
export function deleteFile(workspaceId: string, path: string): Promise<void> {
  return request(`/v1/workspaces/${workspaceId}/file?path=${encodeURIComponent(path)}`, { method: 'DELETE' })
}

/** 搜索（关键字 + 扩展名过滤） */
export function searchFiles(
  workspaceId: string,
  keyword?: string,
  ext?: string,
  limit = 50
): Promise<FileView[]> {
  const params = new URLSearchParams()
  if (keyword) params.set('keyword', keyword)
  if (ext) params.set('ext', ext)
  params.set('limit', String(limit))
  return request(`/v1/workspaces/${workspaceId}/search?${params.toString()}`)
}

/* ================================================================
 * 文件内容（预览 / 下载）
 * ================================================================ */

/**
 * 文件内容地址：预览与下载统一走该接口。
 * 鉴权开启时通过 token 查询参数通过拦截器（与 SSE 同口径）。
 */
export function contentUrl(workspaceId: string, path: string, download = false): string {
  const params = new URLSearchParams({ path, download: String(download) })
  return signedUrl(`/v1/workspaces/${encodeURIComponent(workspaceId)}/content?${params.toString()}`)
}
