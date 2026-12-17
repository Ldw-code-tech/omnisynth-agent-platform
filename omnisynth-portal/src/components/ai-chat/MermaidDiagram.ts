import { computed, defineComponent, h, ref, watch, type VNode } from 'vue'
import mermaid from 'mermaid'
import { isDark } from '@/composables/useTheme'

// mermaid 渲染序号：mermaid.render 需要全局唯一的临时节点 id，避免并发渲染冲突
let seq = 0

/** 提取默认插槽里的纯文本：MarkdownRenderer 通过插槽把代码块内容传给图表组件 */
function slotText(nodes: VNode[] | undefined): string {
  if (!nodes) return ''
  return nodes
    .map((n) => {
      const c = n.children
      if (typeof c === 'string') return c
      if (Array.isArray(c)) {
        return c.map((x) => (typeof x === 'string' ? x : '')).join('')
      }
      return ''
    })
    .join('')
}

/**
 * 对话消息中的 Mermaid 图表渲染组件。
 * 直接依赖 mermaid 官方包（而非 x-markdown 预打包版本），便于构建期把 mermaid 核心、
 * d3、dagre、roughjs 拆成独立分包按需并行加载；语法错误时降级展示源码与错误信息。
 */
export default defineComponent({
  name: 'OmniMermaid',
  props: {
    children: { type: String, default: '' },
  },
  setup(props, { slots }) {
    const svg = ref('')
    const error = ref('')
    // 渲染令牌：源码连续变化时丢弃过期的异步渲染结果
    let token = 0

    const source = computed(() => (props.children || slotText(slots.default?.())).trim())

    async function render() {
      const current = ++token
      const code = source.value
      if (!code) {
        svg.value = ''
        error.value = ''
        return
      }
      try {
        // 每次渲染前同步主题，保证明暗切换后图表配色一致
        mermaid.initialize({ startOnLoad: false, theme: isDark.value ? 'dark' : 'default' })
        const { svg: out } = await mermaid.render(`omni-mermaid-${++seq}`, code)
        if (current !== token) return
        svg.value = out
        error.value = ''
      } catch (e) {
        if (current !== token) return
        svg.value = ''
        error.value = e instanceof Error ? e.message : String(e)
      }
    }

    watch(source, () => void render(), { immediate: true })
    watch(isDark, () => void render())

    return () => {
      // 渲染失败时降级为源码块，避免整条消息因图表语法问题无法阅读
      if (error.value) {
        return h('div', { class: 'omni-mermaid-error' }, [
          h('pre', { class: 'omni-mermaid-raw' }, source.value),
          h('div', { class: 'omni-mermaid-err' }, error.value),
        ])
      }
      return h('div', { class: 'omni-mermaid-graph', innerHTML: svg.value })
    }
  },
})
