import { describe, expect, it } from 'vitest'
import { truncateFrom, messageKey } from '../chatMessages'
import type { ChatMessage } from '@/types'

/** 构造测试消息的快捷工厂 */
function msg(partial: Partial<ChatMessage> & { content: string }): ChatMessage {
  return { role: 'user', time: '2026-12-17T10:00:00', ...partial } as ChatMessage
}

describe('truncateFrom（编辑 / 撤销的消息截断）', () => {
  const q1 = msg({ id: 'm1', content: '第一问' })
  const a1 = msg({ id: 'm2', role: 'assistant', content: '第一答' })
  const q2 = msg({ id: 'm3', content: '第二问' })
  const a2 = msg({ id: 'm4', role: 'assistant', content: '第二答' })
  const list = [q1, a1, q2, a2]

  it('编辑中间提问：截掉该提问及其后的所有消息，保留之前的轮次', () => {
    const result = truncateFrom(list, q2)
    expect(result).toEqual([q1, a1])
  })

  it('撤销第一条提问：列表被清空', () => {
    expect(truncateFrom(list, q1)).toEqual([])
  })

  it('目标不在列表中（已被移除 / 引用失效）：返回 null，调用方不应改写列表', () => {
    const orphan = msg({ id: 'x', content: '不存在的消息' })
    expect(truncateFrom(list, orphan)).toBeNull()
  })

  it('返回新数组：截断不修改原列表（组件靠整体替换触发响应式）', () => {
    const snapshot = [...list]
    truncateFrom(list, q2)
    expect(list).toEqual(snapshot)
    expect(truncateFrom(list, q2)).not.toBe(list)
  })
})

describe('messageKey（编辑态的稳定标识）', () => {
  it('有后端 id 时优先使用 id', () => {
    expect(messageKey(msg({ id: 'm9', content: 'x' }), 3)).toBe('m9')
  })

  it('本地刚 push、还没有 id 的消息用 idx-下标兜底', () => {
    expect(messageKey(msg({ content: 'x' }), 3)).toBe('idx-3')
  })
})
