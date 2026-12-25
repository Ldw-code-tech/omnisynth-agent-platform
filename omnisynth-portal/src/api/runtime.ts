/**
 * 二期后端接口封装（P2-A 运行引擎 + P2-G 广场补全）
 * ------------------------------------------------------------------
 * 运行引擎、广场、知识库、MCP 与模型等能力在本文件集中封装，统一访问后端 /api/v1。
 * 调用方通过 runtimeAvailable() 判断后端连通性，不可用时展示空态或操作提示，不伪造数据。
 */
import type {
  ChunkPreviewResult, CloneResult, CommentPage, CommentView, ExecutionReplayView, ExecutionView, FlowEdge,
  FlowNode, HitlView, KnowledgeActivity, KnowledgeBase, KnowledgeBatchReparseResponse, KnowledgeChunkVersionView,
  KnowledgeChunkView, KnowledgeDocView, KnowledgeFolderView, KnowledgeImageItem, KnowledgeImagePageView,
  KnowledgeMigrateResult, KnowledgeParseJob, KnowledgeQuota, KnowledgeRetrieveResult, KnowledgeSource,
  KnowledgeSourceItem, KnowledgeStats, KnowledgeTagView, KnowledgeTaskView, VectorBackendStatus,
  McpHealthResult, McpInvokeResult, McpService, McpStats, McpToolView,
  CustomModelPayload, ModelChatResult, ModelConnectionResult, ModelItem, ModelPingResult, ModelStats,
  RankingItem, RatingRequest, RatingSummary, RuntimeLoginResult, SceneInstallResult, ScenePackageRequest,
  ScenePackageView, SquareRankItem, SquareRankType, SquareSubjectType, TrialQuota, WorkflowCard, WorkflowDetail
} from '@/types'
import { ApiError, apiUrl, authHeaders, request, signedUrl, sseUrl } from './http'

/** 运行模式：mock 强制本地 / server 强制后端 / auto 自动探测 */
const MODE = (import.meta.env.VITE_RUNTIME_MODE as string) || 'auto'

let available: boolean | undefined

/**
 * 探测后端是否可用。
 * - mock：直接返回 false；
 * - server：不探测，直接调用（失败由调用方提示）；
 * - auto：探测 /v1/auth/health，带 3 秒超时。
 *
 * <p>只缓存「可用」结果：探测失败往往是页面刚打开时的瞬时抖动（首次建立连接、
 * 代理预热），若把 false 永久缓存，会让后续所有试运行都退回本地模拟。
 * 因此失败不落缓存，下次调用会重新探测。</p>
 */
export async function runtimeAvailable(force = false): Promise<boolean> {
  if (MODE === 'mock') return false
  if (MODE === 'server') return true
  if (!force && available === true) return true
  try {
    await request('/v1/auth/health', {}, 3000)
    available = true
  } catch {
    available = undefined
  }
  return available === true
}

export const runtime = {
  /* ============ P2-A 运行引擎 ============ */

  /** 发起已保存的工作流 */
  runWorkflow(workflowId: string, input: Record<string, unknown> = {}) {
    return request<ExecutionView>(`/v1/workflows/${encodeURIComponent(workflowId)}/run`, {
      method: 'POST',
      body: { input }
    })
  },

  /** 编辑器内联试运行：直接提交画布 DSL，无需先保存 */
  runInline(name: string, nodes: FlowNode[], edges: FlowEdge[], input: Record<string, unknown> = {}) {
    return request<ExecutionView>('/v1/workflows/run-inline', {
      method: 'POST',
      body: { name, dsl: { name, nodes, edges }, input }
    })
  },

  /** 执行详情（轮询兜底） */
  getExecution(id: string) {
    return request<ExecutionView>(`/v1/executions/${encodeURIComponent(id)}`)
  },

  /** 执行回放：按序节点轨迹与节点输出物，用于结果留存与复盘 */
  replayExecution(id: string) {
    return request<ExecutionReplayView>(`/v1/executions/${encodeURIComponent(id)}/replay`)
  },

  /** 执行列表 */
  listExecutions(params: { workflowId?: string; status?: string; mine?: boolean } = {}) {
    const search = new URLSearchParams()
    if (params.workflowId) search.set('workflowId', params.workflowId)
    if (params.status) search.set('status', params.status)
    if (params.mine) search.set('mine', 'true')
    const query = search.toString()
    return request<ExecutionView[]>(`/v1/executions${query ? `?${query}` : ''}`)
  },

  /** 人工确认：approved=true 继续，false 驳回 */
  resumeExecution(id: string, approved: boolean, opinion = '') {
    return request<ExecutionView>(`/v1/executions/${encodeURIComponent(id)}/resume`, {
      method: 'POST',
      body: { approved, opinion }
    })
  },

  /** 取消执行 */
  cancelExecution(id: string) {
    return request<ExecutionView>(`/v1/executions/${encodeURIComponent(id)}/cancel`, { method: 'POST' })
  },

  /** 处理待确认任务 */
  decideHitl(taskId: string, approved: boolean, opinion = '') {
    return request<ExecutionView>(`/v1/hitl/tasks/${encodeURIComponent(taskId)}/decide`, {
      method: 'POST',
      body: { approved, opinion }
    })
  },

  /** SSE 事件地址（供 EventSource 使用） */
  executionEventsUrl(id: string) {
    return sseUrl(`/v1/executions/${encodeURIComponent(id)}/events`)
  },

  /* ============ P2-G 广场补全 ============ */

  /** 工作流广场检索 */
  listWorkflowSquare(params: { kw?: string; domain?: string; status?: string; subscribed?: boolean } = {}) {
    const search = new URLSearchParams()
    if (params.kw) search.set('kw', params.kw)
    if (params.domain) search.set('domain', params.domain)
    if (params.status) search.set('status', params.status)
    if (params.subscribed) search.set('subscribed', 'true')
    const query = search.toString()
    return request<WorkflowCard[]>(`/v1/workflow-square${query ? `?${query}` : ''}`)
  },

  /** 工作流广场详情 */
  getWorkflowSquare(id: string) {
    return request<WorkflowDetail>(`/v1/workflow-square/${encodeURIComponent(id)}`)
  },

  /** 订阅 / 取消订阅 */
  toggleWorkflowSubscription(id: string, subscribe: boolean) {
    return request<{ subscribed: boolean }>(`/v1/workflow-square/${encodeURIComponent(id)}/subscribe`, {
      method: subscribe ? 'POST' : 'DELETE'
    })
  },

  /** 用量排行 */
  rankings(limit = 10) {
    return request<RankingItem[]>(`/v1/workflow-square/rankings?limit=${limit}`)
  },

  /* ============ M12 广场运营 ============ */

  /** 工作流用量排行（旧口径）：保留给既有调用方，新代码请用 squareRankings */
  rankings(limit = 10) {
    return request<RankingItem[]>(`/v1/workflow-square/rankings?limit=${limit}`)
  },

  /** 提交评分：同用户重复提交按更新处理，返回最新汇总 */
  rateSubject(body: RatingRequest) {
    return request<RatingSummary>('/v1/square/ratings', { method: 'POST', body })
  },

  /** 单个资产评分汇总 */
  getRating(subjectType: SquareSubjectType, subjectId: string) {
    return request<RatingSummary>(
      `/v1/square/ratings/${subjectType}/${encodeURIComponent(subjectId)}`)
  },

  /** 批量评分汇总：卡片列表一次取全，避免逐卡片请求 */
  ratingMap(subjectType: SquareSubjectType) {
    return request<Record<string, RatingSummary>>(`/v1/square/ratings?subjectType=${subjectType}`)
  },

  /** 评论列表（两级树） */
  listComments(subjectType: SquareSubjectType, subjectId: string) {
    return request<CommentPage>(
      `/v1/square/comments/${subjectType}/${encodeURIComponent(subjectId)}`)
  },

  /** 发表评论或回复 */
  addComment(body: { subjectType: SquareSubjectType; subjectId: string; parentId?: string; content: string }) {
    return request<CommentView>('/v1/square/comments', { method: 'POST', body })
  },

  /** 开发者官方回复 */
  replyComment(commentId: string, content: string) {
    return request<CommentView>(`/v1/square/comments/${encodeURIComponent(commentId)}/reply`, {
      method: 'POST', body: { content }
    })
  },

  /** 隐藏评论：仅资产开发者或管理员 */
  hideComment(commentId: string) {
    return request<void>(`/v1/square/comments/${encodeURIComponent(commentId)}`, { method: 'DELETE' })
  },

  /** 广场榜单：hot 热度 / new 新品 / rating 好评 */
  squareRankings(type: SquareRankType = 'hot', limit = 10) {
    return request<SquareRankItem[]>(`/v1/square/rankings?type=${type}&limit=${limit}`)
  },

  /** 场景包广场 */
  listScenes(params: { category?: string; includeOffline?: boolean } = {}) {
    const search = new URLSearchParams()
    if (params.category) search.set('category', params.category)
    if (params.includeOffline) search.set('includeOffline', 'true')
    const query = search.toString()
    return request<ScenePackageView[]>(`/v1/square/scenes${query ? `?${query}` : ''}`)
  },

  /** 一键安装场景包 */
  installScene(id: string) {
    return request<SceneInstallResult>(`/v1/square/scenes/${encodeURIComponent(id)}/install`, { method: 'POST' })
  },

  /** 一键复制为草稿 */
  cloneSubject(subjectType: SquareSubjectType, subjectId: string) {
    return request<CloneResult>(`/v1/square/clone/${subjectType}/${encodeURIComponent(subjectId)}`, {
      method: 'POST'
    })
  },

  /** 删除智能体：仅创建人本人，且仅草稿/已下线状态（后端二次校验） */
  deleteAgent(id: string) {
    return request<void>(`/v1/agents/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 查询试用额度 */
  trialQuota(subjectType: SquareSubjectType, subjectId: string, appId?: string) {    const query = appId ? `?appId=${encodeURIComponent(appId)}` : ''
    return request<TrialQuota>(`/v1/square/trials/${subjectType}/${encodeURIComponent(subjectId)}${query}`)
  },

  /** 我的草稿 */
  listDrafts() {
    return request<WorkflowCard[]>('/v1/drafts')
  },

  /** 删除草稿 */
  deleteDraft(id: string) {
    return request<void>(`/v1/drafts/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /* ============ P2-B 知识库 ============ */

  /**
   * 知识库列表（T-KB-18）：支持范围（all / mine / favorite / recent）、
   * 排序字段（updatedAt / createdAt / name）与方向（desc / asc）。
   */
  listKnowledgeBases(params?: {
    scope?: 'all' | 'mine' | 'favorite' | 'recent'
    sort?: 'updatedAt' | 'createdAt' | 'name' | 'visitedAt'
    order?: 'desc' | 'asc'
  }) {
    const query = new URLSearchParams()
    if (params?.scope && params.scope !== 'all') query.set('scope', params.scope)
    if (params?.sort) query.set('sort', params.sort)
    if (params?.order) query.set('order', params.order)
    const suffix = query.toString() ? `?${query.toString()}` : ''
    return request<KnowledgeBase[]>(`/v1/knowledge-bases${suffix}`)
  },

  /** 切换知识库收藏（T-KB-18）：仅影响当前用户 */
  toggleKnowledgeFavorite(id: string) {
    return request<{ kbId: string; favorite: boolean }>(
      `/v1/knowledge-bases/${encodeURIComponent(id)}/favorite`,
      { method: 'POST' }
    )
  },

  /** 记录知识库最近访问（T-KB-18）：打开文档管理 / 详情 / 检索测试时调用 */
  visitKnowledgeBase(id: string) {
    return request<void>(`/v1/knowledge-bases/${encodeURIComponent(id)}/visit`, { method: 'POST' })
  },

  /** 新建知识库 */
  createKnowledgeBase(payload: {
    name: string
    visibility?: KnowledgeBase['visibility']
    description?: string
    department?: string
    retrieval?: KnowledgeBase['retrieval']
  }) {
    return request<KnowledgeBase>('/v1/knowledge-bases', { method: 'POST', body: payload })
  },

  /** 删除知识库（级联文档与切片） */
  deleteKnowledgeBase(id: string) {
    return request<void>(`/v1/knowledge-bases/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  /** 文档列表：可按文件夹（folderId=root 表示根目录）或标签过滤 */
  listKnowledgeDocs(kbId: string, filter?: { folderId?: string; tagId?: string }) {
    const query = new URLSearchParams()
    if (filter?.folderId) query.set('folderId', filter.folderId)
    if (filter?.tagId) query.set('tagId', filter.tagId)
    const suffix = query.toString() ? `?${query.toString()}` : ''
    return request<KnowledgeDocView[]>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents${suffix}`)
  },

  /** 检索测试：返回带引用来源的命中片段 */
  retrieveKnowledge(payload: {
    query: string
    kbIds?: string[]
    topK?: number
    /** M17 测试台参数：关键词权重、是否重排、重排前后对比、是否启用向量 */
    keywordWeight?: number
    rerankEnabled?: boolean
    compareRerank?: boolean
    includeVector?: boolean
  }) {
    return request<KnowledgeRetrieveResult>('/v1/knowledge-bases/retrieve', { method: 'POST', body: payload })
  },

  /* ============ M17 知识库全功能补齐 ============ */

  /** 更新知识库配置（检索方式、切分参数、密级与访问白名单） */
  updateKnowledgeBase(id: string, payload: Record<string, unknown>) {
    return request<KnowledgeBase>(`/v1/knowledge-bases/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload
    })
  },

  /** 上传文件（multipart）：PDF / Office / HTML / 文本，服务端按扩展名路由解析器 */
  uploadKnowledgeFile(
    kbId: string,
    file: File,
    options?: { chunkStrategy?: string; chunkSize?: number; chunkOverlap?: number }
  ) {
    const form = new FormData()
    form.append('file', file)
    if (options?.chunkStrategy) form.append('chunkStrategy', options.chunkStrategy)
    // 切片长度与重叠允许为 0（表格切分），因此用 undefined 判断而非真假值
    if (options?.chunkSize !== undefined) form.append('chunkSize', String(options.chunkSize))
    if (options?.chunkOverlap !== undefined) form.append('chunkOverlap', String(options.chunkOverlap))
    return request<KnowledgeDocView>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/upload`, {
      method: 'POST',
      body: form
    })
  },

  /** 网页抓取入库 */
  uploadKnowledgeUrl(kbId: string, payload: { url: string; title?: string; maxChars?: number; chunkStrategy?: string }) {
    return request<KnowledgeDocView>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/url`, {
      method: 'POST',
      body: payload
    })
  },

  /** 工作空间文件接入 */
  uploadKnowledgeWorkspace(
    kbId: string,
    payload: { path: string; chunkStrategy?: string; chunkSize?: number; chunkOverlap?: number }
  ) {
    return request<KnowledgeDocView>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/workspace`, {
      method: 'POST',
      body: payload
    })
  },

  /** 第三方数据源接入：itemUri 为 listKnowledgeSourceItems 返回条目的 uri */
  uploadKnowledgeDatasource(
    kbId: string,
    payload: { sourceCode: string; itemUri?: string; params: Record<string, string>; chunkStrategy?: string }
  ) {
    return request<KnowledgeDocView>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/datasource`, {
      method: 'POST',
      body: payload
    })
  },

  /**
   * 知识库文档回写工作空间（反向链路）。
   * 不传 docIds 表示回写该库全部已完成文档；dirPath 默认 /知识库回写。
   */
  exportKnowledgeToWorkspace(
    kbId: string,
    payload: { workspaceId?: string; docIds?: string[]; dirPath?: string; overwrite?: boolean }
  ) {
    return request<{
      workspaceId: string
      dirPath: string
      exported: number
      skipped: number
      failed: number
      items: { docId: string; fileName: string; path: string; status: string; message?: string }[]
    }>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/export-workspace`, {
      method: 'POST',
      body: payload
    })
  },

  /** 删除文档（同步清理向量） */
  deleteKnowledgeDoc(kbId: string, docId: string) {
    return request<void>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/${encodeURIComponent(docId)}`,
      { method: 'DELETE' }
    )
  },

  /** 重试解析失败的文档 */
  retryKnowledgeDoc(kbId: string, docId: string) {
    return request<KnowledgeDocView>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/${encodeURIComponent(docId)}/retry`,
      { method: 'POST' }
    )
  },

  /* ---- T-KB-15 解析时间线 / 停止解析 ---- */

  /** 单文档解析详情：任意状态返回阶段时间线、排队中与疑似卡住状态 */
  getKnowledgeParseJob(kbId: string, docId: string) {
    return request<KnowledgeParseJob>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/${encodeURIComponent(docId)}/parse-job`
    )
  },

  /** 停止解析：终止任务并置文档为失败可重试，不破坏既有切片 */
  stopKnowledgeParse(kbId: string, docId: string) {
    return request<KnowledgeParseJob>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/${encodeURIComponent(docId)}/stop`,
      { method: 'POST' }
    )
  },

  /* ---- T-KB-16 上传任务面板 ---- */

  /** 任务列表：不传 kbId 时返回当前用户可见库的最近任务（最多 100 条） */
  listKnowledgeTasks(kbId?: string) {
    const suffix = kbId ? `?kbId=${encodeURIComponent(kbId)}` : ''
    return request<KnowledgeTaskView[]>(`/v1/knowledge-bases/tasks${suffix}`)
  },

  /** 取消任务：待执行直接取消，处理中由 Worker 在检查点收敛 */
  cancelKnowledgeTask(taskId: string) {
    return request<KnowledgeTaskView>(
      `/v1/knowledge-bases/tasks/${encodeURIComponent(taskId)}/cancel`,
      { method: 'POST' }
    )
  },

  /**
   * 带上传进度的文件上传（T-KB-16）：XMLHttpRequest 才能拿到 upload.onprogress。
   * 失败 / 取消分别抛出带 code 的 ApiError，调用方按 code 区分取消（499）。
   */
  uploadKnowledgeFileWithProgress(
    kbId: string,
    file: File,
    options: { chunkStrategy?: string; chunkSize?: number; chunkOverlap?: number } | undefined,
    onProgress: (percent: number) => void,
    abortSignal?: AbortSignal
  ): Promise<KnowledgeDocView> {
    return new Promise((resolve, reject) => {
      const xhr = new XMLHttpRequest()
      xhr.open('POST', apiUrl(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/upload`))
      const headers = authHeaders({ Accept: 'application/json' })
      Object.entries(headers).forEach(([key, value]) => xhr.setRequestHeader(key, value))
      xhr.upload.onprogress = (event) => {
        if (event.lengthComputable && event.total > 0) {
          onProgress(Math.min(100, Math.round((event.loaded / event.total) * 100)))
        }
      }
      xhr.onerror = () => reject(new ApiError(0, '网络异常，上传失败'))
      xhr.onabort = () => reject(new ApiError(499, '已取消上传'))
      xhr.onload = () => {
        try {
          const payload = JSON.parse(xhr.responseText || '{}') as {
            code?: number
            message?: string
            data?: KnowledgeDocView
          }
          if (xhr.status >= 200 && xhr.status < 300 && payload.code === 0 && payload.data) {
            resolve(payload.data)
          } else {
            reject(new ApiError(payload.code || xhr.status,
              payload.message || `上传失败（${xhr.status}）`))
          }
        } catch {
          reject(new ApiError(xhr.status, `上传失败（${xhr.status}）`))
        }
      }
      if (abortSignal) {
        if (abortSignal.aborted) {
          xhr.abort()
          return
        }
        abortSignal.addEventListener('abort', () => xhr.abort(), { once: true })
      }
      const form = new FormData()
      form.append('file', file)
      if (options?.chunkStrategy) form.append('chunkStrategy', options.chunkStrategy)
      if (options?.chunkSize !== undefined) form.append('chunkSize', String(options.chunkSize))
      if (options?.chunkOverlap !== undefined) form.append('chunkOverlap', String(options.chunkOverlap))
      xhr.send(form)
    })
  },

  /* ---- 第四批追加：批量重新解析 / 批量下载原始文件 ---- */

  /** 批量重新解析：docIds 为空表示整库；返回提交 / 跳过 / 失败计数 */
  batchReparseKnowledgeDocs(kbId: string, docIds?: string[]) {
    return request<KnowledgeBatchReparseResponse>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/batch-reparse`,
      { method: 'POST', body: { docIds: docIds ?? [] } }
    )
  },

  /** 批量下载原始文件（ZIP）：走 fetch 取 Blob 后触发浏览器下载，返回实际文件名 */
  async downloadKnowledgeDocsZip(kbId: string, docIds?: string[]) {
    const response = await fetch(
      apiUrl(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/batch-download`),
      {
        method: 'POST',
        headers: authHeaders({ 'Content-Type': 'application/json' }),
        body: JSON.stringify({ docIds: docIds ?? [] })
      }
    )
    if (!response.ok) {
      let message = `下载失败（${response.status}）`
      try {
        const payload = (await response.json()) as { message?: string }
        if (payload?.message) message = payload.message
      } catch {
        // 保留默认提示
      }
      throw new ApiError(response.status, message)
    }
    const blob = await response.blob()
    const disposition = response.headers.get('Content-Disposition') || ''
    let fileName = 'documents.zip'
    const utf8 = /filename\*=UTF-8''([^;]+)/i.exec(disposition)
    const encodedName = utf8?.[1]
    if (encodedName) {
      try {
        fileName = decodeURIComponent(encodedName)
      } catch {
        // 保留默认文件名
      }
    }
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = fileName
    document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
    return fileName
  },

  /* ---- T-KB-06 文件夹 / 标签 / 自定义元数据 ---- */

  /** 文件夹树：按 sortNo 升序，docCount 为直属文档数 */
  listKnowledgeFolders(kbId: string) {
    return request<KnowledgeFolderView[]>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/folders`)
  },

  /** 新建文件夹：parentId 为空表示根目录 */
  createKnowledgeFolder(kbId: string, payload: { name: string; parentId?: string; sortNo?: number }) {
    return request<KnowledgeFolderView>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/folders`, {
      method: 'POST',
      body: payload
    })
  },

  /** 重命名 / 移动文件夹：moveToRoot 为 true 时移到根目录 */
  updateKnowledgeFolder(
    kbId: string,
    folderId: string,
    payload: { name?: string; parentId?: string; sortNo?: number; moveToRoot?: boolean }
  ) {
    return request<KnowledgeFolderView>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/folders/${encodeURIComponent(folderId)}`,
      { method: 'PUT', body: payload }
    )
  },

  /** 删除文件夹：仅允许删除空文件夹 */
  deleteKnowledgeFolder(kbId: string, folderId: string) {
    return request<void>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/folders/${encodeURIComponent(folderId)}`,
      { method: 'DELETE' }
    )
  },

  /** 标签清单（租户级） */
  listKnowledgeTags() {
    return request<KnowledgeTagView[]>('/v1/knowledge-bases/tags')
  },

  /** 新建标签 */
  createKnowledgeTag(payload: { name: string; color?: string }) {
    return request<KnowledgeTagView>('/v1/knowledge-bases/tags', { method: 'POST', body: payload })
  },

  /** 更新标签 */
  updateKnowledgeTag(tagId: string, payload: { name?: string; color?: string }) {
    return request<KnowledgeTagView>(`/v1/knowledge-bases/tags/${encodeURIComponent(tagId)}`, {
      method: 'PUT',
      body: payload
    })
  },

  /** 删除标签：同时清理文档关联 */
  deleteKnowledgeTag(tagId: string) {
    return request<void>(`/v1/knowledge-bases/tags/${encodeURIComponent(tagId)}`, { method: 'DELETE' })
  },

  /** 批量移动文档到文件夹：folderId 为空表示移到根目录 */
  moveKnowledgeDocs(kbId: string, docIds: string[], folderId?: string) {
    return request<void>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/batch-move`, {
      method: 'POST',
      body: { docIds, folderId }
    })
  },

  /** 批量设置文档标签：以传入列表覆盖原标签，空列表表示清空 */
  tagKnowledgeDocs(kbId: string, docIds: string[], tagIds: string[]) {
    return request<void>(`/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/batch-tags`, {
      method: 'POST',
      body: { docIds, tagIds }
    })
  },

  /** 设置文档自定义元数据：整体覆盖，最多 20 项 */
  updateKnowledgeDocMetadata(kbId: string, docId: string, metadata: Record<string, string>) {
    return request<void>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/${encodeURIComponent(docId)}/metadata`,
      { method: 'PUT', body: { metadata } }
    )
  },

  /* ---- T-KB-07 分块编辑 / 版本 / 回滚 ---- */

  /** 文档切片列表 */
  listKnowledgeChunks(kbId: string, docId: string) {
    return request<KnowledgeChunkView[]>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/documents/${encodeURIComponent(docId)}/chunks`
    )
  },

  /** 编辑切片：expectedVersion 与当前版本不一致时后端返回 409 冲突 */
  updateKnowledgeChunk(chunkId: string, content: string, expectedVersion: number) {
    return request<KnowledgeChunkView>(`/v1/knowledge-bases/chunks/${encodeURIComponent(chunkId)}`, {
      method: 'PUT',
      body: { content, expectedVersion }
    })
  },

  /** 切片历史版本：新版本在前 */
  listKnowledgeChunkVersions(chunkId: string) {
    return request<KnowledgeChunkVersionView[]>(
      `/v1/knowledge-bases/chunks/${encodeURIComponent(chunkId)}/versions`
    )
  },

  /** 回滚切片到指定历史版本（生成新版本，历史保留） */
  rollbackKnowledgeChunk(chunkId: string, targetVersion: number, expectedVersion: number) {
    return request<KnowledgeChunkView>(
      `/v1/knowledge-bases/chunks/${encodeURIComponent(chunkId)}/rollback`,
      { method: 'POST', body: { targetVersion, expectedVersion } }
    )
  },

  /* ---- T-KB-13 图片画廊 ---- */

  /** 图片列表：支持按描述 / OCR / 文档名过滤 */
  listKnowledgeImages(kbId: string, q?: string) {
    const query = q && q.trim() ? `?q=${encodeURIComponent(q.trim())}` : ''
    return request<KnowledgeImageItem[]>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/images${query}`
    )
  },

  /** 图片画廊分页（T-KB-17）：返回 items + total + 来源文档聚合，docIds 空表示不限 */
  listKnowledgeImagesPage(kbId: string, params: {
    q?: string
    docIds?: string[]
    page?: number
    size?: number
  }) {
    const query = new URLSearchParams()
    if (params.q && params.q.trim()) query.set('q', params.q.trim())
    if (params.docIds && params.docIds.length) query.set('docIds', params.docIds.join(','))
    query.set('page', String(params.page ?? 1))
    query.set('size', String(params.size ?? 12))
    return request<KnowledgeImagePageView>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/images/page?${query.toString()}`
    )
  },

  /** 校对图片描述 / OCR 文本（T-KB-17）：带 expectedVersion 乐观锁，同步重算检索内容 */
  updateKnowledgeImageText(chunkId: string, payload: {
    imageDesc: string
    ocrText: string
    expectedVersion: number
  }) {
    return request<KnowledgeChunkView>(
      `/v1/knowledge-bases/chunks/${encodeURIComponent(chunkId)}/image-text`,
      { method: 'PUT', body: payload }
    )
  },

  /** 图片原图地址：img 标签无法带请求头，走 signedUrl 附带 token 查询参数 */
  knowledgeImageUrl(kbId: string, chunkId: string) {
    return signedUrl(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/images/${encodeURIComponent(chunkId)}/raw`
    )
  },

  /* ---- T-KB-08 配额 / T-KB-10 活动流 ---- */

  /** 当前租户知识库配额与用量 */
  getKnowledgeQuota() {
    return request<KnowledgeQuota>('/v1/knowledge-bases/quota')
  },

  /** 调整配额：仅管理员可改，0 表示不限量 */
  updateKnowledgeQuota(payload: { storageBytes?: number; docCount?: number; retrievePerDay?: number }) {
    return request<KnowledgeQuota>('/v1/knowledge-bases/quota', { method: 'PUT', body: payload })
  },

  /** 知识库活动流：建库/改配置/上传/删除/重建索引/检索等事件 */
  listKnowledgeActivities(kbId: string, limit = 50) {
    return request<KnowledgeActivity[]>(
      `/v1/knowledge-bases/${encodeURIComponent(kbId)}/activities?limit=${limit}`
    )
  },

  /** 切分预览：上传前先看切片效果 */
  previewKnowledgeChunks(payload: {
    content: string
    strategy?: string
    chunkSize?: number
    chunkOverlap?: number
    limit?: number
  }) {
    return request<ChunkPreviewResult>('/v1/knowledge-bases/chunk-preview', { method: 'POST', body: payload })
  },

  /** 数据源适配器清单 */
  listKnowledgeSources() {
    return request<KnowledgeSource[]>('/v1/knowledge-bases/sources')
  },

  /** 数据源条目列表 */
  listKnowledgeSourceItems(code: string, params?: Record<string, string>) {
    const query = params ? `?${new URLSearchParams(params).toString()}` : ''
    return request<KnowledgeSourceItem[]>(
      `/v1/knowledge-bases/sources/${encodeURIComponent(code)}/items${query}`
    )
  },

  /** 支持的文件类型 */
  listKnowledgeFileTypes() {
    return request<string[]>('/v1/knowledge-bases/file-types')
  },

  /** 存量向量迁移 */
  migrateKnowledgeVectors(payload?: { kbId?: string; batchSize?: number; dryRun?: boolean }) {
    return request<KnowledgeMigrateResult>('/v1/knowledge-bases/migrate', { method: 'POST', body: payload ?? {} })
  },

  /** 统计看板 */
  getKnowledgeStats() {
    return request<KnowledgeStats>('/v1/knowledge-bases/stats')
  },

  /** 向量后端状态 */
  getKnowledgeVectorStatus() {
    return request<VectorBackendStatus>('/v1/knowledge-bases/vector-status')
  },

  /* ============ P2-C MCP 网关 ============ */

  /** MCP 服务清单 */
  listMcpServices() {
    return request<McpService[]>('/v1/mcp/services')
  },

  /** 注册 MCP 服务 */
  registerMcpService(payload: {
    name: string
    system?: string
    transport?: McpService['transport']
    auth?: McpService['auth']
    endpoint?: string
    secretRef?: string
    description?: string
  }) {
    return request<McpService>('/v1/mcp/services', { method: 'POST', body: payload })
  },

  /** 启停服务 */
  updateMcpService(id: string, payload: {
    name?: string
    system?: string
    transport?: McpService['transport']
    auth?: McpService['auth']
    endpoint?: string
    secretRef?: string
    description?: string
  }) {
    return request<McpService>(`/v1/mcp/services/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: payload,
    })
  },

  deleteMcpService(id: string) {
    return request<McpService[]>(`/v1/mcp/services/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  addMcpTool(serviceId: string, payload: {
    name: string
    description?: string
    method?: string
    sample?: string
    inputSchema?: string
    enabled?: boolean
  }) {
    return request<McpToolView>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/tools`, {
      method: 'POST',
      body: payload,
    })
  },

  updateMcpTool(serviceId: string, toolId: string, payload: {
    name?: string
    description?: string
    method?: string
    sample?: string
    inputSchema?: string
    enabled?: boolean
  }) {
    return request<McpToolView>(
      `/v1/mcp/services/${encodeURIComponent(serviceId)}/tools/${encodeURIComponent(toolId)}`,
      { method: 'PUT', body: payload }
    )
  },

  deleteMcpTool(serviceId: string, toolId: string) {
    return request<McpToolView[]>(
      `/v1/mcp/services/${encodeURIComponent(serviceId)}/tools/${encodeURIComponent(toolId)}`,
      { method: 'DELETE' }
    )
  },

  syncMcpTools(serviceId: string) {
    return request<McpToolView[]>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/tools/sync`, {
      method: 'POST',
    })
  },

  updateMcpServiceStatus(id: string, status: McpService['status']) {
    return request<McpService>(`/v1/mcp/services/${encodeURIComponent(id)}/status`, {
      method: 'POST',
      body: { status }
    })
  },

  /** 工具清单 */
  listMcpTools(serviceId: string) {
    return request<McpToolView[]>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/tools`)
  },

  /** 调试台调用 */
  invokeMcpTool(serviceId: string, tool: string, params: Record<string, unknown> = {}) {
    return request<McpInvokeResult>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/invoke`, {
      method: 'POST',
      body: { tool, params }
    })
  },

  /** 手动体检：验证端点连通性并刷新健康状态 */
  checkMcpHealth(serviceId: string) {
    return request<McpHealthResult>(`/v1/mcp/services/${encodeURIComponent(serviceId)}/health`, {
      method: 'POST'
    })
  },

  /** 网关总览指标 */
  mcpStats() {
    return request<McpStats>('/v1/mcp/stats')
  },

  /* ============ P2-D 模型路由 ============ */

  /** 模型清单 */
  listModels() {
    return request<ModelItem[]>('/v1/models')
  },

  /** 启用 / 禁用模型 */
  toggleModel(id: string) {
    return request<ModelItem[]>(`/v1/models/${encodeURIComponent(id)}/toggle`, { method: 'POST' })
  },

  /** 自定义模型接入：地址 + 模型 ID + 密钥 */
  createModel(payload: CustomModelPayload) {
    return request<ModelItem>('/v1/models', { method: 'POST', body: payload })
  },
  /** 修改已接入模型配置：字段级增量更新，apiKey 留空沿用原密钥 */
  updateModel(id: string, payload: Partial<CustomModelPayload>) {
    return request<ModelItem>(`/v1/models/${encodeURIComponent(id)}`, { method: 'PUT', body: payload })
  },

  /** 删除自定义接入模型 */
  deleteModel(id: string) {
    return request<ModelItem[]>(`/v1/models/${encodeURIComponent(id)}`, { method: 'DELETE' })
  },

  batchDeleteModels(ids: string[]) {
    return request<ModelItem[]>('/v1/models/batch-delete', { method: 'POST', body: { ids } })
  },

  /** 接入前连通性测试（会消耗少量模型 Token） */
  testModelConnection(payload: { baseUrl: string; apiKey: string; modelId: string; apiFormat?: string }) {
    return request<ModelConnectionResult>('/v1/models/connection-test', { method: 'POST', body: payload })
  },

  /** 试跑：可携带知识库 ID 验证 RAG */
  testModel(payload: {
    model?: string
    prompt: string
    systemPrompt?: string
    temperature?: number
    knowledgeBaseIds?: string[]
    topK?: number
  }) {
    return request<ModelChatResult>('/v1/models/test', { method: 'POST', body: payload })
  },

  /** 接入测试：LiteLLM 连通性 */
  pingModels() {
    return request<ModelPingResult>('/v1/models/ping', { method: 'POST' })
  }
}

export interface ExecutionStreamHandlers {
  onSnapshot?: (execution: ExecutionView) => void
  onNode?: (node: unknown) => void
  onHitl?: (hitl: HitlView) => void
  onDone?: (execution: ExecutionView) => void
  onError?: () => void
}

/**
 * 订阅执行事件（SSE）。
 *
 * <p>返回关闭函数；连接异常时触发 onError，由调用方降级为轮询。</p>
 */
export function openExecutionStream(id: string, handlers: ExecutionStreamHandlers): () => void {
  const source = new EventSource(runtime.executionEventsUrl(id))
  const bind = <T>(name: string, callback?: (data: T) => void) => {
    if (!callback) return
    source.addEventListener(name, (event) => {
      try {
        callback(JSON.parse((event as MessageEvent).data) as T)
      } catch {
        // 单条事件解析失败不影响后续事件
      }
    })
  }
  bind<ExecutionView>('snapshot', handlers.onSnapshot)
  bind<unknown>('node', handlers.onNode)
  bind<HitlView>('hitl', handlers.onHitl)
  bind<ExecutionView>('done', (data) => {
    handlers.onDone?.(data)
    source.close()
  })
  source.onerror = () => {
    handlers.onError?.()
    source.close()
  }
  return () => source.close()
}
