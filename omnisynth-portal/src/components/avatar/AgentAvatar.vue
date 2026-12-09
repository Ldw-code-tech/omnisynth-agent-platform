<script setup lang="ts">
/**
 * 智能体 IP 头像（统一入口）
 * ------------------------------------------------------------------
 * 广场卡片、项目智能体池、任务负责人、事件头像全部复用本组件。
 * 所有造型均为内联 SVG，无外链图片；未知 shape/series 稳定回退小企鹅。
 */
import { computed } from 'vue'
import { resolvePalette, resolveShape, SHAPE_COMPONENTS } from './registry'

const props = withDefaults(defineProps<{
  /** 后端 avatarSeries / avatarShape / avatarPalette / avatarSeed */
  series?: string | null
  shape?: string | null
  palette?: string | null
  seed?: number
  /** 数字按 px 处理，字符串直接作为 CSS 尺寸 */
  size?: number | string
  /** idle / active / success / error / busy，影响表情与状态点 */
  state?: string
  /** 无障碍标签与悬浮提示 */
  label?: string
}>(), { seed: 0, size: 40, state: 'idle', label: '' })

/** 造型组件：优先 shape，回退 series，未知值回退企鹅队长 */
const shapeComponent = computed(() => SHAPE_COMPONENTS[resolveShape(props.shape, props.series, props.seed)])
/** 色板：未知色板按 seed 稳定选择 */
const avatarPalette = computed(() => resolvePalette(props.palette, props.seed))
/** 尺寸样式：数字补 px，字符串原样使用 */
const sizeStyle = computed(() => {
  const cssSize = typeof props.size === 'number' ? `${props.size}px` : props.size
  return { width: cssSize, height: cssSize, backgroundColor: avatarPalette.value.light }
})
/** 状态点颜色，浅色 UI 下保持清晰但不刺眼 */
const dotColor = computed(() => {
  if (props.state === 'success' || props.state === 'active') return '#52c41a'
  if (props.state === 'error') return '#ff4d4f'
  if (props.state === 'busy') return '#faad14'
  return '#c9d2dc'
})
</script>

<template>
  <span
    class="agent-avatar"
    :class="[`agent-avatar--${state}`]"
    :style="sizeStyle"
    :title="label"
    :aria-label="label || '智能体头像'"
    role="img"
  >
    <component :is="shapeComponent" :palette="avatarPalette" :state="state" />
    <i class="agent-avatar__dot" :style="{ backgroundColor: dotColor }" />
  </span>
</template>

<style scoped>
.agent-avatar {
  position: relative;
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  border: 1px solid #e8edf4;
  border-radius: 50%;
  padding: 2px;
  box-sizing: border-box;
  overflow: visible;
}
.agent-avatar__dot {
  position: absolute;
  right: 0;
  bottom: 1px;
  width: 8px;
  height: 8px;
  border: 2px solid #fff;
  border-radius: 50%;
  box-sizing: content-box;
}
</style>
