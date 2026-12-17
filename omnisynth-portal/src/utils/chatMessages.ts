/**
 * 会话消息列表的编辑 / 撤销辅助函数
 * ------------------------------------------------------------------
 * 从 AgentChatPanel 的「编辑后重发」「撤销重发」里抽出的纯逻辑，
 * 便于单元测试覆盖截断规则。
 */
import type { ChatMessage } from '@/types'

/**
 * 截断：返回目标消息之前的所有消息（不含目标及其之后）。
 *
 * 编辑提交与撤销都要把「该提问及其后的回答」从列表移除——
 * 后端会话按消息顺序追加，必须先截断再重发，避免新旧答案并存。
 *
 * @param messages 当前消息列表
 * @param target 被编辑 / 撤销的目标提问
 * @returns 截断后的新数组（原数组不变）；目标不在列表中时返回 null
 */
export function truncateFrom(messages: ChatMessage[], target: ChatMessage): ChatMessage[] | null {
  const index = messages.indexOf(target)
  if (index < 0) return null
  return messages.slice(0, index)
}

/**
 * 消息的稳定标识：优先用后端 id；本地刚 push 的消息还没有 id 时，
 * 用「idx-下标」临时标识（与组件里编辑态的 key 规则一致）。
 */
export function messageKey(m: ChatMessage, index: number): string {
  return m.id || `idx-${index}`
}
