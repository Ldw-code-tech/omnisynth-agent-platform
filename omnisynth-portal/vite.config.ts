import { fileURLToPath, URL } from 'node:url'

import { defineConfig, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueDevTools from 'vite-plugin-vue-devtools'
import Components from 'unplugin-vue-components/vite'
import { ArcoResolver } from 'unplugin-vue-components/resolvers'

/**
 * 替换 x-markdown 根入口里静态引入的预打包 Mermaid（约 800kB）。
 *
 * x-markdown 的 dist/index.mjs 顶部直接 import 了一份自带的 mermaid 预打包文件，
 * 其中只有 marked（Marked）与 dompurify 是 Markdown 渲染真正用到的，
 * 其余都是它内置的 Mermaid 插件实现；而本项目的 Mermaid 已由独立组件按需渲染。
 * 这里把该预打包文件重定向为只导出 marked / dompurify 的精简模块，
 * 避免对话面板一加载就把整份图表库静态打进来。
 */
function xMarkdownLite(): Plugin {
  const virtualId = '\0omni:x-markdown-lite'
  const xMarkdownIndex = /[\\/]@ant-design-x-vue[\\/]x-markdown[\\/]dist[\\/]index\.mjs$/
  return {
    name: 'omni:x-markdown-lite',
    enforce: 'pre',
    async resolveId(source, importer) {
      if (!importer) return null
      if (xMarkdownIndex.test(importer) && /^\.\/Mermaid-[^/]+\.mjs$/.test(source)) {
        return virtualId
      }
      // x-markdown 的 latex 插件内联了一份自己的 katex 预打包，
      // 改为复用项目已安装的 katex，与 mermaid 共用同一个分包，避免重复打包
      if (/[\\/]x-markdown[\\/]dist[\\/]plugins[\\/]latex\.mjs$/.test(importer) && /^\.\.\/katex-[^/]+\.mjs$/.test(source)) {
        return this.resolve('katex', importer, { skipSelf: true })
      }
      return null
    },
    load(id) {
      if (id !== virtualId) return null
      return [
        "import { Marked } from 'marked'",
        "import DOMPurify from 'dompurify'",
        'export { Marked as be }',
        'export { DOMPurify as y }',
        // x-markdown 根入口还会导出它自带的 Mermaid 组件，这里用空占位（项目内未使用）
        "export const M = { name: 'OmniXMarkdownMermaidStub', render: () => null }",
      ].join('\n')
    },
  }
}

// 工程骨架由官方 create-vue 脚手架生成，此处仅补充业务所需配置：
// 1. @ 别名指向 src；2. /api 代理一期后端网关；3. 构建产物输出 dist。
export default defineConfig({
  plugins: [
    xMarkdownLite(),
    vue(),
    vueDevTools(),
    // Arco 组件与图标按需自动引入：模板里的 <a-*> / <icon-*> 在编译期转为显式 import，
    // 不再在入口全量注册整套组件库与图标，首屏只加载实际用到的部分。
    // 全局样式已由 main.ts 引入 arco.css，因此关闭 sideEffect 避免重复注入组件样式。
    Components({
      dts: false,
      resolvers: [ArcoResolver({ sideEffect: false, resolveIcons: true })],
    }),
  ],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    port: 5173,
    proxy: {
      // 一期后端：Spring Boot 治理服务 + Dify/MCP 适配层
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
        // 关闭代理侧缓冲与超时，保证对话 SSE 增量能即时透传
        configure: (proxy) => {
          proxy.on('proxyReq', (proxyReq) => {
            proxyReq.setHeader('Accept-Encoding', 'identity')
          })
        },
      },
    },
  },
  build: {
    outDir: 'dist',
    chunkSizeWarningLimit: 900,
    rollupOptions: {
      // mermaid 运行时单独产出固定文件名（mermaid-runtime.js），供对话渲染器运行时按需加载
      input: {
        main: fileURLToPath(new URL('./index.html', import.meta.url)),
        'mermaid-runtime': fileURLToPath(new URL('./src/components/ai-chat/mermaid-runtime.ts', import.meta.url)),
      },
      output: {
        entryFileNames: (chunk) =>
          chunk.name === 'mermaid-runtime' ? 'assets/mermaid-runtime.js' : 'assets/[name]-[hash].js',
        // 拆包策略：
        // 1. 框架运行时（vue / vue-router / pinia）独立成 vendor 包，业务代码变更不影响其长缓存；
        // 2. 其余依赖交给构建器按路由与动态 import 自动拆分：
        //    对话面板、图表（echarts）、mermaid 等仅在对应页面/代码块出现时按需加载，
        //    不会进入入口首屏的预加载列表。
        manualChunks(id) {
          if (!id.includes('node_modules')) return
          const path = id.replace(/\\/g, '/')
          if (/node_modules\/(@vue|vue|vue-router|pinia)\//.test(path)) return 'vue-vendor'
        },
      },
    },
  },
})
