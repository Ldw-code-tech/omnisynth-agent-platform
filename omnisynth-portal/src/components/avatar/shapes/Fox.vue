<script setup lang="ts">
/** 极地小队 · 狐狸：尖耳与白色口鼻，仍保持同一描边与大眼睛 */
import type { AvatarPalette } from '../registry'
const p = defineProps<{ palette: AvatarPalette; state?: string }>()
</script>

<template>
  <svg viewBox="0 0 64 64" class="ip-shape" xmlns="http://www.w3.org/2000/svg">
    <g stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2">
      <!-- 圆润的尖耳 -->
      <path d="M15 26 L14 10 Q14 8 16 10 L28 19 Z" :fill="p.palette.main" :stroke="p.palette.dark" />
      <path d="M49 26 L50 10 Q50 8 48 10 L36 19 Z" :fill="p.palette.main" :stroke="p.palette.dark" />
      <path d="M18 20 L17 14 L23 18 Z" :fill="p.palette.accent" stroke="none" />
      <path d="M46 20 L47 14 L41 18 Z" :fill="p.palette.accent" stroke="none" />
      <!-- 头部与白色面罩 -->
      <ellipse cx="32" cy="36" rx="20" ry="20" :fill="p.palette.main" :stroke="p.palette.dark" />
      <path d="M15 38 Q18 51 32 54 Q46 51 49 38 Q42 43 32 42 Q22 43 15 38 Z" :fill="p.palette.face" stroke="none" />
      <!-- 大眼睛 -->
      <ellipse cx="25" cy="32" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <ellipse cx="39" cy="32" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <circle cx="25.6" cy="33" r="2.4" :fill="p.palette.dark" />
      <circle cx="39.6" cy="33" r="2.4" :fill="p.palette.dark" />
      <!-- 鼻子与表情 -->
      <path d="M29 40 L35 40 L32 43 Z" :fill="p.palette.dark" />
      <path
        :d="state === 'error' ? 'M28 47 Q32 44 36 47' : state === 'success' ? 'M27 46 Q32 51 37 46' : 'M29 47 Q32 49 35 47'"
        fill="none" :stroke="p.palette.dark" stroke-width="1.6"
      />
    </g>
  </svg>
</template>

<style scoped>
.ip-shape { width: 100%; height: 100%; display: block; }
</style>
