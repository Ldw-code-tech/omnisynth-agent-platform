/**
 * 知识库管理 · 共享常量与格式化函数
 * 列表、表单、检索测试台与详情抽屉共用同一套口径，避免各子组件重复定义造成展示不一致。
 */
import type { ChunkStrategy, KnowledgeBase } from '@/types'

/** 可见性决定数据分级：机密库仅授权角色可用，并在检索时强制记录审计 */
export const VISIBILITIES: KnowledgeBase['visibility'][] = ['公开', '内部', '机密']

/** 检索方式：与后端 KnowledgeService 的三种检索引擎口径一致 */
export const RETRIEVALS: KnowledgeBase['retrieval'][] = ['混合检索', '向量检索', '关键词检索']

/** 切分策略：固定窗口 / 按标题 / 语义 / 表格 */
export const STRATEGIES: { value: ChunkStrategy; label: string }[] = [
  { value: 'fixed', label: '固定窗口' },
  { value: 'heading', label: '按标题分节' },
  { value: 'semantic', label: '语义段落' },
  { value: 'table', label: '表格切分' }
]

/** 切分策略中文名：列表与预览统一展示 */
export function strategyLabel(value?: string): string {
  return STRATEGIES.find(s => s.value === value)?.label ?? '固定窗口'
}

/** 来源类型中文名：区分本地上传、网页、工作空间与数据源 */
export function sourceTypeLabel(type?: string): string {
  switch (type) {
    case 'url':
      return '网页抓取'
    case 'workspace':
      return '工作空间'
    case 'datasource':
      return '数据源'
    case 'seed':
      return '内置示例'
    default:
      return '本地上传'
  }
}

/** 可见性配色：公开安全、机密高危、内部主色，和治理中心的数据分级口径保持一致 */
export function visibilityClass(v: KnowledgeBase['visibility']): string {
  return v === '公开' ? 'success' : v === '机密' ? 'danger' : 'primary'
}

/** 文档状态配色：已完成绿色、失败红色、处理中橙色 */
export function docStatusClass(status: string): string {
  return status === '已完成' ? 'success' : status === '失败' ? 'danger' : 'warning'
}

/** 字节转可读体积：文档行与上传任务面板统一展示口径 */
export function formatBytes(bytes?: number): string {
  const value = bytes ?? 0
  if (!value) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let size = value
  let unit = 0
  while (size >= 1024 && unit < units.length - 1) {
    size /= 1024
    unit += 1
  }
  return `${size.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`
}

/** 短时间文案：今天 10:12 / 昨天 18:03 / 12-20 09:30，用于文档行与卡片脚注 */
export function formatShortTime(value?: string): string {
  if (!value) return '—'
  const date = new Date(value.replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number) => String(n).padStart(2, '0')
  const hm = `${pad(date.getHours())}:${pad(date.getMinutes())}`
  const now = new Date()
  const sameDay = date.getFullYear() === now.getFullYear()
    && date.getMonth() === now.getMonth()
    && date.getDate() === now.getDate()
  if (sameDay) return `今天 ${hm}`
  const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1)
  if (date.getFullYear() === yesterday.getFullYear()
    && date.getMonth() === yesterday.getMonth()
    && date.getDate() === yesterday.getDate()) {
    return `昨天 ${hm}`
  }
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${hm}`
}

/** 解析阶段展示名：与原型时间线阶段文案保持一致 */
const STAGE_LABELS: Record<string, string> = {
  受理: '受理上传',
  解析: '解析正文',
  切分: '切分切片',
  向量化: '生成向量',
  完成: '完成入库',
  停止: '停止解析'
}

export function stageLabel(stage?: string): string {
  if (!stage) return '—'
  return STAGE_LABELS[stage] ?? stage
}

/** 转义 HTML：文档内容可能包含尖括号等字符，高亮前必须转义，避免 XSS */
function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/** 转义正则元字符：查询词可能包含 () [] 等符号 */
function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/**
 * 检索结果关键词高亮。
 * 先转义正文，再把查询词包装成 <mark>；查询词按空白与常见标点拆分，
 * 长度不足 2 的片段不参与高亮，避免单字造成满屏标记。
 */
export function highlight(text: string, query: string): string {
  const safe = escapeHtml(text || '')
  const q = query.trim()
  if (!q) {
    return safe
  }
  const terms = Array.from(new Set([q, ...q.split(/[\s，。？！、；：,.;:!?]+/)]))
    .filter(term => term.length >= 2)
    .sort((a, b) => b.length - a.length)
    .map(escapeRegExp)
  if (!terms.length) {
    return safe
  }
  return safe.replace(new RegExp(`(${terms.join('|')})`, 'gi'), '<mark>$1</mark>')
}
