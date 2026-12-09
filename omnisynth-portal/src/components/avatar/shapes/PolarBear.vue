<script setup lang="ts">
/** 极地小队 · 北极熊：与其他成员共用同一视角、描边和大眼睛体系 */
import type { AvatarPalette } from '../registry'
const p = defineProps<{ palette: AvatarPalette; state?: string }>()
</script>

<template>
  <svg viewBox="0 0 64 64" class="ip-shape" xmlns="http://www.w3.org/2000/svg">
    <g stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2">
      <!-- 圆耳朵 -->
      <circle cx="19" cy="18" r="8" :fill="p.palette.main" :stroke="p.palette.dark" />
      <circle cx="45" cy="18" r="8" :fill="p.palette.main" :stroke="p.palette.dark" />
      <circle cx="19" cy="18" r="3.6" :fill="p.palette.light" stroke="none" />
      <circle cx="45" cy="18" r="3.6" :fill="p.palette.light" stroke="none" />
      <!-- 圆头与浅色口鼻区 -->
      <ellipse cx="32" cy="35" rx="21" ry="20" :fill="p.palette.main" :stroke="p.palette.dark" />
      <ellipse cx="32" cy="42" rx="11" ry="9" :fill="p.palette.face" stroke="none" />
      <!-- 大眼睛 -->
      <ellipse cx="25" cy="32" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <ellipse cx="39" cy="32" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <circle cx="25.6" cy="33" r="2.4" :fill="p.palette.dark" />
      <circle cx="39.6" cy="33" r="2.4" :fill="p.palette.dark" />
      <!-- 鼻子与表情 -->
      <ellipse cx="32" cy="39" rx="3.4" ry="2.4" :fill="p.palette.dark" />
      <path
        :d="state === 'error' ? 'M28 47 Q32 43 36 47' : state === 'success' ? 'M27 45 Q32 51 37 45' : 'M29 46 Q32 49 35 46'"
        fill="none" :stroke="p.palette.dark" stroke-width="1.6"
      />
    </g>
  </svg>
</template>

<style scoped>
.ip-shape { width: 100%; height: 100%; display: block; }
</style>
