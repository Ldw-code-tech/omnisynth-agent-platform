import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ArcoVue from '@arco-design/web-vue'
import ArcoVueIcon from '@arco-design/web-vue/es/icon'
// 注意：ant-design-vue 不能 app.use() 全量注册——其组件前缀同为 a-，
// 注册在 Arco 之后会把 a-dropdown / a-popover / a-input 等全部覆盖成 antd 组件，
// 而 Arco 风格的 #content 插槽在 antd 组件上不存在，表现为「下拉菜单点了没反应」。
// antd 相关组件（含 Ant Design X）在 ai-chat 系列里均为显式 import，无需全局注册。
import '@arco-design/web-vue/dist/arco.css'
import 'ant-design-vue/dist/reset.css'
import '@vue-flow/core/dist/style.css'
import '@vue-flow/core/dist/theme-default.css'
import '@vue-flow/controls/dist/style.css'
import '@vue-flow/minimap/dist/style.css'

import App from './App.vue'
import router from './router'
import { installMonitor } from './utils/monitor'
import { initTheme } from './composables/useTheme'
import './styles/index.scss'
import './styles/ai-chat.scss'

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
