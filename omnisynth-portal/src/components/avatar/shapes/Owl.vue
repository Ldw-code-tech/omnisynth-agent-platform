<script setup lang="ts">
/** 极地小队 · 猫头鹰：大眼圈是它的标志，仍沿用统一配色和轮廓 */
import type { AvatarPalette } from '../registry'
const p = defineProps<{ palette: AvatarPalette; state?: string }>()
</script>

<template>
  <svg viewBox="0 0 64 64" class="ip-shape" xmlns="http://www.w3.org/2000/svg">
    <g stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2">
      <!-- 小耳羽 -->
      <path d="M15 24 L13 13 Q13 11 15 13 L25 19 Z" :fill="p.palette.dark" :stroke="p.palette.dark" />
      <path d="M49 24 L51 13 Q51 11 49 13 L39 19 Z" :fill="p.palette.dark" :stroke="p.palette.dark" />
      <!-- 圆头 -->
      <ellipse cx="32" cy="36" rx="21" ry="20" :fill="p.palette.main" :stroke="p.palette.dark" />
      <!-- 大眼圈 -->
      <circle cx="24" cy="33" r="10" :fill="p.palette.light" :stroke="p.palette.dark" />
      <circle cx="40" cy="33" r="10" :fill="p.palette.light" :stroke="p.palette.dark" />
      <circle cx="24" cy="33" r="5.2" fill="#fff" :stroke="p.palette.dark" />
      <circle cx="40" cy="33" r="5.2" fill="#fff" :stroke="p.palette.dark" />
      <circle cx="24.4" cy="34" r="2.6" :fill="p.palette.dark" />
      <circle cx="40.4" cy="34" r="2.6" :fill="p.palette.dark" />
      <!-- 三角喙与表情 -->
      <path d="M29 42 L35 42 L32 47 Z" :fill="p.palette.accent" :stroke="p.palette.dark" />
      <path
        :d="state === 'error' ? 'M27 51 Q32 48 37 51' : state === 'success' ? 'M27 51 Q32 55 37 51' : 'M29 51 Q32 53 35 51'"
        fill="none" :stroke="p.palette.dark" stroke-width="1.6"
      />
    </g>
  </svg>
</template>

<style scoped>
.ip-shape { width: 100%; height: 100%; display: block; }
</style>
