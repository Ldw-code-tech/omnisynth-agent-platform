/**
 * mermaid 运行时入口
 * ------------------------------------------------------------------
 * 由对话 Markdown 渲染器在首次遇到 ```mermaid 代码块时按需 import，
 * 避免图表运行时（约 1MB）拖慢对话首屏。
 */
import { Mermaid } from '@ant-design-x-vue/x-markdown/plugins/Mermaid'

// 显式挂到全局：该入口以纯“副作用”方式单独产出，供对话渲染器运行时动态加载
;(window as unknown as Record<string, unknown>).__omniMermaid = Mermaid

export const mermaidComponent = Mermaid
