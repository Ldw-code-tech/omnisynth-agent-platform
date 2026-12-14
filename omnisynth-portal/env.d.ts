/// <reference types="vite/client" />

/**
 * x-markdown 的 plugins 子路径在运行时可用（packages exports 已声明），
 * 但其 dist 未提供可被 TS 直接解析的类型入口，这里按主包导出补齐声明。
 * 仅用于「按需异步加载 mermaid」，避免把图表运行时打进对话主 chunk。
 */
declare module '@ant-design-x-vue/x-markdown/plugins/Mermaid' {
  import type { DefineComponent } from 'vue'
  export const Mermaid: DefineComponent<Record<string, unknown>, Record<string, unknown>, unknown>
  const _default: typeof Mermaid
  export default _default
}
