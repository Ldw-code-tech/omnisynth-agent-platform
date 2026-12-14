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
import { computed, defineAsyncComponent, defineComponent, h, type Component, type PropType } from 'vue'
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
</script>

<template>
  <div class="omni-ai-md">
    <XMarkdown
      :content="props.content"
      :streaming="props.streaming"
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
