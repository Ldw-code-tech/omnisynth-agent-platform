<template>
  <!-- 图表容器：高度由 props 控制，宽度始终撑满父容器，实例挂载在该节点上 -->
  <div ref="el" :style="{ height: height, width: '100%' }"></div>
</template>

<script setup lang="ts">
/**
 * 通用图表组件（BaseChart）
 * 页面职责：对 ECharts 做轻量封装，统一图表容器、尺寸自适应与实例销毁。
 * 用户场景：模型调用量、运营趋势、治理风险等页面复用同一图表能力，保持视觉与交互一致。
 * 数据来源：父组件通过 option 传入完整 EChartsOption，本组件不请求任何接口。
 * 关键交互：ResizeObserver 跟随容器宽度变化自动 resize；option 深度变化时整图重绘。
 * 一期边界：仅支持 option 与 height 两个属性，不封装图表导出与事件透传；主题随全局深浅色切换。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { ECharts, EChartsOption } from 'echarts'
import { isDark } from '@/composables/useTheme'

// 组件入参：option 为必填图表配置，height 默认 240px，页面可按版式覆盖
const props = withDefaults(defineProps<{
  option: EChartsOption
  height?: string
}>(), { height: '240px' })

// 图表挂载节点引用，ECharts 初始化与尺寸观察都依赖它
const el = ref<HTMLDivElement>()
// ECharts 运行时按需加载：只在图表真正挂载时才拉取 echarts 分包，避免拖慢路由首屏
type EChartsModule = typeof import('echarts')
let echarts: EChartsModule | null = null
// ECharts 实例延迟到挂载后创建；用普通变量而非 ref，避免把实例误做成响应式代理
let chart: ECharts | null = null
// 尺寸观察器：容器宽度变化时触发 chart.resize()，卸载时需断开
let observer: ResizeObserver | null = null
// 组件是否已卸载：异步加载 echarts 期间可能发生路由切换，需丢弃过期的渲染
let unmounted = false

/** 渲染图表：首次 init，之后用 notMerge=true 整体替换配置，防止旧系列残留；深色下使用 ECharts dark 主题 */
async function render() {
  if (!el.value) return
  if (!echarts) echarts = await import('echarts')
  if (unmounted || !el.value) return
  if (!chart) chart = echarts.init(el.value, isDark.value ? 'dark' : undefined)
  chart.setOption({ backgroundColor: 'transparent', ...props.option }, true)
}

// 主题切换后 ECharts 需要重新 init 才能应用 dark 主题配色
watch(isDark, () => {
  chart?.dispose()
  chart = null
  void render()
})

// 挂载后立即渲染，并监听容器尺寸变化：侧栏折叠、窗口缩放时图表需要重新计算布局
onMounted(() => {
  void render()
  if (el.value) {
    observer = new ResizeObserver(() => chart?.resize())
    observer.observe(el.value)
  }
})

// 父组件指标变化时深度监听 option，保证图表随筛选或数据刷新同步更新
watch(() => props.option, () => { void render() }, { deep: true })

// 卸载前断开观察并销毁实例，避免路由切换后 ResizeObserver 与 ECharts 实例泄漏
onBeforeUnmount(() => {
  unmounted = true
  observer?.disconnect()
  chart?.dispose()
  chart = null
})
</script>
