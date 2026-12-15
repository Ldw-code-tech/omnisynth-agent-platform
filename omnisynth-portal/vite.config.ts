import { fileURLToPath, URL } from 'node:url'

import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueDevTools from 'vite-plugin-vue-devtools'
// 工程骨架由官方 create-vue 脚手架生成，此处仅补充业务所需配置：
// 1. @ 别名指向 src；2. /api 代理一期后端网关；3. 构建产物输出 dist。
export default defineConfig({
  plugins: [vue(), vueDevTools()],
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
    chunkSizeWarningLimit: 1600,
    rollupOptions: {
      // mermaid 运行时单独产出固定文件名（mermaid-runtime.js），供对话渲染器运行时按需加载
      input: {
        main: fileURLToPath(new URL('./index.html', import.meta.url)),
        'mermaid-runtime': fileURLToPath(new URL('./src/components/ai-chat/mermaid-runtime.ts', import.meta.url)),
      },
      output: {
        entryFileNames: (chunk) =>
          chunk.name === 'mermaid-runtime' ? 'assets/mermaid-runtime.js' : 'assets/[name]-[hash].js',
      },
    },
  },
})
