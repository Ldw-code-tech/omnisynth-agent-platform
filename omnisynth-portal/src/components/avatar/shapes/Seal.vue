<script setup lang="ts">
/** 极地小队 · 海豹：圆头 + 鳍肢 + 胡须，保持统一大眼睛 */
import type { AvatarPalette } from '../registry'
const p = defineProps<{ palette: AvatarPalette; state?: string }>()
</script>

<template>
  <svg viewBox="0 0 64 64" class="ip-shape" xmlns="http://www.w3.org/2000/svg">
    <g stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2">
      <!-- 两侧鳍肢 -->
      <ellipse cx="11" cy="43" rx="6" ry="11" :fill="p.palette.main" :stroke="p.palette.dark" transform="rotate(28 11 43)" />
      <ellipse cx="53" cy="43" rx="6" ry="11" :fill="p.palette.main" :stroke="p.palette.dark" transform="rotate(-28 53 43)" />
      <!-- 圆润头部 -->
      <ellipse cx="32" cy="35" rx="20" ry="21" :fill="p.palette.main" :stroke="p.palette.dark" />
      <ellipse cx="32" cy="43" rx="12" ry="10" :fill="p.palette.face" stroke="none" />
      <!-- 大眼睛 -->
      <ellipse cx="25" cy="31" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <ellipse cx="39" cy="31" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <circle cx="25.6" cy="32" r="2.4" :fill="p.palette.dark" />
      <circle cx="39.6" cy="32" r="2.4" :fill="p.palette.dark" />
      <!-- 鼻子、胡须与表情 -->
      <ellipse cx="32" cy="39" rx="3" ry="2.2" :fill="p.palette.dark" />
      <path d="M23 40 L16 38 M23 43 L16 44 M41 40 L48 38 M41 43 L48 44" fill="none" :stroke="p.palette.dark" stroke-width="1.4" />
      <path
        :d="state === 'error' ? 'M29 47 Q32 44 35 47' : state === 'success' ? 'M28 46 Q32 50 36 46' : 'M30 47 Q32 49 34 47'"
        fill="none" :stroke="p.palette.dark" stroke-width="1.6"
      />
    </g>
  </svg>
</template>

<style scoped>
.ip-shape { width: 100%; height: 100%; display: block; }
</style>
