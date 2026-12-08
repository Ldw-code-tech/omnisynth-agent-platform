import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ArcoVue from '@arco-design/web-vue'
import ArcoVueIcon from '@arco-design/web-vue/es/icon'
import '@arco-design/web-vue/dist/arco.css'
import '@vue-flow/core/dist/style.css'
import '@vue-flow/core/dist/theme-default.css'
import '@vue-flow/controls/dist/style.css'
import '@vue-flow/minimap/dist/style.css'

import App from './App.vue'
import router from './router'
import { installMonitor } from './utils/monitor'
import { initTheme } from './composables/useTheme'
import './styles/index.scss'

// 应用入口（基于 create-vue 脚手架结构）
// 注册顺序：Pinia → Router → Arco 组件库/图标 → 挂载。
// 业务数据由 src/api 统一提供，全部经由 HTTP 适配层访问后端 /api/v1。
const app = createApp(App)

// 前端异常采集：在挂载前注册，确保首屏异常也能上报
installMonitor()
// 主题先于挂载应用，避免深色用户看到浅色闪烁
initTheme()

app.use(createPinia())
app.use(router)
app.use(ArcoVue)
app.use(ArcoVueIcon)

app.mount('#app')
