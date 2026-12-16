<script setup lang="ts">
/**
 * AI 对话 · Markdown 渲染器
 * ------------------------------------------------------------------
 * 基于 @ant-design-x-vue/x-markdown 渲染模型回答：
 * 1. ```mermaid 代码块自动渲染为流程图；
 * 2. 其余代码块走 HighlightCode 高亮，右上角带语言标识与一键复制；
 * 3. 数学公式走 Latex 插件（行内 $...$ 与块级 $$...$$）；
 * 4. streaming 为真时启用增量渲染，未闭合语法在生成过程中不会闪烁。
 */
import { computed, defineAsyncComponent, defineComponent, h, onBeforeUnmount, ref, watch, type Component, type PropType } from 'vue'
import { Button, message } from 'ant-design-vue'
import { XMarkdown, HighlightCode, Latex } from '@ant-design-x-vue/x-markdown'

/**
 * mermaid 走运行时按需加载：自带图表运行时与语法解析器体积较大，
 * 仅当回答里出现 ```mermaid 代码块时才请求该模块，避免拖慢进入对话的首屏。
 */
const MermaidAsync = defineAsyncComponent(async () => {
  const origin = typeof window !== 'undefined' ? window.location.origin : ''
  // mermaid-runtime.js 是独立产物入口，执行后把组件挂到全局，避免重复打包图表运行时
  await import(/* @vite-ignore */ `${origin}/assets/mermaid-runtime.js`)
  return (window as unknown as { __omniMermaid: Component }).__omniMermaid
})

const props = withDefaults(defineProps<{
  content: string
  /** 是否仍在流式接收：开启增量渲染 */
  streaming?: boolean
}>(), { streaming: false })

/** 递归收集 VNode 的纯文本，用于代码复制（避免复制到高亮后的 DOM 噪音） */
function collectText(node: unknown): string {
  if (node === null || node === undefined || node === false) return ''
  if (typeof node === 'string' || typeof node === 'number') return String(node)
  if (Array.isArray(node)) return node.map(collectText).join('')
  const vnode = node as { children?: unknown }
  if (vnode && typeof vnode === 'object' && 'children' in vnode) {
    return collectText(vnode.children)
  }
  return ''
}

/** 代码块：语言标识 + 复制 + 语法高亮 */
const CodeBlock = defineComponent({
  name: 'OmniCodeBlock',
  props: {
    lang: { type: String, default: '' },
    code: { type: String, default: '' }
  },
  setup(inner) {
    async function copy() {
      try {
        await navigator.clipboard.writeText(inner.code)
        message.success('已复制')
      } catch {
        message.error('复制失败，请手动选择复制')
      }
    }
    return () => h('div', { class: 'omni-code' }, [
      h('div', { class: 'omni-code-bar' }, [
        h('span', { class: 'omni-code-lang' }, inner.lang || 'text'),
        h(Button, { type: 'text', size: 'small', class: 'omni-code-copy', onClick: copy },
          () => '复制')
      ]),
      h('div', { class: 'omni-code-body' }, [h(HighlightCode, null, () => inner.code)])
    ])
  }
})

/** mermaid 图渲染 */
const MermaidBlock = defineComponent({
  name: 'OmniMermaid',
  props: { code: { type: String, default: '' } },
  setup(inner) {
    return () => h('div', { class: 'omni-mermaid' }, [h(MermaidAsync, null, () => inner.code)])
  }
})

/** 统一的标签映射：XMarkdown 把解析出的标签交给这里的组件渲染 */
const components = computed(() => ({
  pre: defineComponent({
    name: 'OmniPre',
    props: {
      lang: { type: String, default: '' },
      'data-lang': { type: String, default: '' },
      children: { type: [Array, String, Object] as PropType<unknown>, default: '' }
    },
    setup(inner) {
      return () => {
        const code = collectText(inner.children)
        if (!code.trim()) return h('pre', null, inner.children as never)
        const lang = (inner.lang || inner['data-lang'] || '').toLowerCase()
        if (lang === 'mermaid') return h(MermaidBlock, { code })
        return h(CodeBlock, { lang, code })
      }
    }
  })
}))

const config = computed(() => ({
  gfm: true,
  extensions: Latex()
}))

/**
 * 打字机渲染的两个关键控制点，缺任一个都会让输出「整段跳出」：
 * 1. XMarkdown 的打字机在「本回答首次收到内容」时会把游标直接推到末尾（一次性全显），
 *    而本组件由 v-if 控制挂载，挂载瞬间已带着全部已到达文本，
 *    因此首次渲染必须传空串，让打字机从 0 开始逐字推进；
 * 2. 流式结束时若立即把 streaming 置 false，打字机会立刻跳到末尾、剩余内容一次性落下，
 *    所以关闭 streaming 要延后，等已到达的文本打完再收尾。
 */
/** 实际交给 XMarkdown 的内容：首次为空串，之后跟随上游文本 */
const renderContent = ref('')
/** 是否仍处于流式渲染：上游结束后短暂保持，让打字机把积压内容打完 */
const streamingNow = ref(true)
/**
 * 打字机配置：XMarkdown 默认速率 24~3000 字/秒自适应，供给快时会瞬间铺满整段，
 * 观感就是「整段整段输出」。这里把上限压到 60 字/秒并强制按字符推进，
 * 让输出稳定呈逐字逐行效果，同时保留增量解析避免未闭合语法闪烁。
 */
const typewriter = computed(() => ({
  hasNextChunk: streamingNow.value,
  incremental: true,
  typewriter: {
    unit: 'char' as const,
    minCps: 30,
    maxCps: 60
  }
}))
/** 收尾定时器：卸载时清理，避免组件销毁后仍在改状态 */
let settleTimer: number | undefined

function clearSettle() {
  if (settleTimer !== undefined) window.clearTimeout(settleTimer)
  settleTimer = undefined
}

/** 从空串起步，确保打字机游标从 0 开始，而不是一上来就整段铺满 */
function restartTypewriter() {
  clearSettle()
  renderContent.value = ''
  streamingNow.value = true
  // 等空串渲染完成后再送入真实内容，打字机才会逐字推进
  requestAnimationFrame(() => {
    renderContent.value = props.content
  })
}

watch(
  () => props.content,
  val => {
    // 收尾后不再回写，避免与上游结束态互相触发
    if (streamingNow.value) renderContent.value = val
  }
)

watch(
  () => props.streaming,
  streaming => {
    if (streaming) {
      restartTypewriter()
      return
    }
    // 上游结束：按打字机 60 字/秒的速率给积压内容留足追赶时间（上限 2s），再收尾
    const remain = Math.max(props.content.length - renderContent.value.length, 0)
    clearSettle()
    settleTimer = window.setTimeout(() => {
      streamingNow.value = false
      settleTimer = undefined
    }, Math.min(Math.ceil(remain / 60) * 1000, 2000))
  },
  { immediate: true }
)

onBeforeUnmount(clearSettle)

</script>

<template>
  <div class="omni-ai-md">
    <XMarkdown
      :content="renderContent"
      :streaming="typewriter"
      :components="components"
      :config="config"
      open-links-in-new-tab
    />
  </div>
</template>

<style scoped>
.omni-code {
  margin: 12px 0;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 8px;
  overflow: hidden;
}

.omni-code-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px 8px 4px 12px;
  background: var(--fill-1);
  border-bottom: 1px solid var(--line-2);
}

.omni-code-lang {
  color: var(--ink-3);
  font-family: Menlo, Consolas, monospace;
  font-size: 12px;
  text-transform: uppercase;
}

.omni-code-copy {
  color: var(--ink-3);
  font-size: 12px;
}

.omni-code-body {
  overflow-x: auto;
}

.omni-code-body :deep(pre) {
  margin: 0;
  padding: 12px 14px;
  background: transparent;
}

.omni-mermaid {
  margin: 12px 0;
  padding: 12px;
  background: var(--fill-1);
  border: 1px solid var(--line);
  border-radius: 8px;
  overflow-x: auto;
}
</style>
