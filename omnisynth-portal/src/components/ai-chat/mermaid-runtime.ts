import { defineAsyncComponent, type Component } from 'vue'

/**
 * mermaid 运行时入口（独立构建产物 mermaid-runtime.js，固定文件名）。
 * 入口本身保持极薄，真正依赖 mermaid 的图表组件通过动态 import 拆成独立分包：
 * 1. 固定文件名的入口不随图表库升级而失效缓存；
 * 2. 只有消息里出现 mermaid 代码块时才按需拉取图表分包。
 */
const MermaidAsync = defineAsyncComponent(() => import('./MermaidDiagram'))

// MarkdownRenderer 在运行时从该全局变量取组件
;(window as unknown as Record<string, unknown>).__omniMermaid = MermaidAsync as Component

export const mermaidComponent = MermaidAsync
