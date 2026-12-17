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
import { computed, defineAsyncComponent, defineComponent, h, onBeforeUnmount, onMounted, ref, type Component, type PropType } from 'vue'
import { Button, message } from 'ant-design-vue'
import { XMarkdown, HighlightCode, Latex } from '@ant-design-x-vue/x-markdown'
import { writeClipboard } from './clipboard'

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
      if (await writeClipboard(inner.code)) message.success('已复制')
      else message.error('复制失败，请手动选择复制')
    }
    return () => h('div', { class: 'omni-code' }, [
      h('div', { class: 'omni-code-bar' }, [
        h('span', { class: 'omni-code-lang' }, inner.lang || 'text'),
        h(Button, { type: 'text', size: 'small', class: 'omni-code-copy', onClick: copy },
          () => '复制')
      ]),
      // HighlightCode 通过 children / lang 属性接收源码，必须走 props（插槽不会生效）
      h('div', { class: 'omni-code-body' }, [h(HighlightCode, { lang: inner.lang, children: inner.code })])
    ])
  }
})

/** mermaid 图渲染 */
const MermaidBlock = defineComponent({
  name: 'OmniMermaid',
  props: { code: { type: String, default: '' } },
  setup(inner) {
    return () => h('div', { class: 'omni-mermaid' }, [h(MermaidAsync, { children: inner.code })])
  }
})

/** 统一的标签映射：XMarkdown 把解析出的标签交给这里的组件渲染 */
const components = computed(() => ({
  // 代码语言挂在 <code> 上（lang / block），因此代码渲染入口注册在 code 上
  code: defineComponent({
    name: 'OmniCode',
    props: {
      block: { type: Boolean, default: false },
      lang: { type: String, default: '' },
      children: { type: [Array, String, Object] as PropType<unknown>, default: '' }
    },
    setup(inner, { slots }) {
      return () => {
        const code = collectText(inner.children) || collectText(slots.default?.())
        if (!inner.block) {
          return h('code', { class: 'omni-inline-code' }, code)
        }
        if (!code.trim()) return null
        const lang = (inner.lang || '').toLowerCase()
        if (lang === 'mermaid') return h(MermaidBlock, { code })
        return h(CodeBlock, { lang, code })
      }
    }
  }),
  // <pre> 只作为容器，具体代码块由上面的 code 组件渲染，避免出现两层 pre
  pre: defineComponent({
    name: 'OmniPre',
    setup(_inner, { slots }) {
      return () => {
        const nodes = slots.default?.() ?? []
        return nodes.length ? h('div', { class: 'omni-code-wrap' }, nodes) : null
      }
    }
  })
}))

const config = computed(() => ({
  gfm: true,
  extensions: Latex()
}))

/**
 * 逐字输出的实现说明
 * ------------------------------------------------------------------
 * 不再依赖 XMarkdown 内置打字机：它的 hasNextChunk 由 true 切到 false 时会
 * 「flush 全部缓存并完成渲染」，把没吐完的内容一次性冲出来（整段跳出）；
 * 而默认速率上限 3000 字/秒、且随供给速度自适应，遇到后端一次返回十几到二十字的
 * delta 时观感几乎就是整段出现。
 * 这里改为由前端自己按 rAF 匀速推进「已显示长度」，把截断后的文本交给 XMarkdown，
 * 同时关闭它内置的逐字单元，只保留增量解析避免未闭合语法闪现。
 *
 * 两个必须遵守的时序细节（踩过的坑）：
 * 1. 上游流结束（props.streaming 由 true 变 false）后，本组件仍要把剩余文字逐字吐完，
 *    因此 shownLength 未追上正文长度前，传给 XMarkdown 的 hasNextChunk 必须保持 true；
 *    否则它会把尚未显示的缓存一次性 flush 出来，又变回「整段跳出」。
 * 2. 追平之后必须立刻切到 hasNextChunk: false，让 XMarkdown 结束流式状态，
 *    否则最后一段始终停留在流式解析态（代码块/表格无法定稿）。
 */
/** 每秒显示的字数：稳定可见的逐字节奏 */
const CPS = 45
/** 已显示到的字符位置，始终单调递增 */
const shownLength = ref(0)
/** 是否已经追上上游正文长度 */
const caughtUp = ref(false)
/** 交给 XMarkdown 的文本：上游已到达文本的前 shownLength 个字符 */
const renderContent = computed(() => props.content.slice(0, shownLength.value))
/**
 * XMarkdown 的流式配置：
 * - hasNextChunk 由「是否追平」决定，避免提前 flush、也避免尾部无法定稿；
 * - incremental 只重解析最后一个区块，长回答也不会因全文重解析而卡顿；
 * - typewriter 关闭，逐字节奏完全由 shownLength 控制，避免叠加成倍速。
 */
const streamingConfig = computed(() => ({
  hasNextChunk: !caughtUp.value,
  incremental: true,
  typewriter: false,
  incompleteMarkdown: 'complete' as const
}))

let rafId: number | undefined
let lastTs = 0
/** 小数位累积，保证低速率下也不丢字 */
let carry = 0

/** 匀速把 shownLength 推向正文总长度；上游仍在推送时目标会不断变长 */
function tick(ts: number) {
  const total = props.content.length
  if (lastTs === 0) lastTs = ts
  const dt = Math.min(ts - lastTs, 100)
  lastTs = ts
  if (shownLength.value < total) {
    carry += (dt / 1000) * CPS
    const step = Math.floor(carry)
    if (step > 0) {
      carry -= step
      shownLength.value = Math.min(shownLength.value + step, total)
    }
    caughtUp.value = false
  } else {
    caughtUp.value = true
    carry = 0
  }
  rafId = requestAnimationFrame(tick)
}

function stopTick() {
  if (rafId !== undefined) cancelAnimationFrame(rafId)
  rafId = undefined
}

onMounted(() => {
  shownLength.value = 0
  caughtUp.value = false
  lastTs = 0
  carry = 0
  rafId = requestAnimationFrame(tick)
})

onBeforeUnmount(stopTick)

// 上游追加内容时无需额外处理：目标长度自然变长，下一帧会把 caughtUp 置回 false 继续逐字推进

</script>

<template>
  <div class="omni-ai-md">
    <XMarkdown
      :content="renderContent"
      :streaming="streamingConfig"
      :components="components"
      :config="config"
      open-links-in-new-tab
    />
  </div>
</template>

<style scoped>
.omni-inline-code {
  padding: 1px 5px;
  background: var(--fill-1);
  border-radius: 4px;
  font-family: Menlo, Consolas, monospace;
  font-size: 0.92em;
}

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

.omni-mermaid :deep(.omni-mermaid-graph svg) {
  display: block;
  max-width: 100%;
  height: auto;
  margin: 0 auto;
}

.omni-mermaid :deep(.omni-mermaid-raw) {
  margin: 0;
  color: var(--ink-3);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-word;
}

.omni-mermaid :deep(.omni-mermaid-err) {
  margin-top: 6px;
  color: var(--danger);
  font-size: 12px;
}
</style>
