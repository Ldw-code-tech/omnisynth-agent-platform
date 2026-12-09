<script setup lang="ts">
/** 极地小队 · 兔子：长耳与圆脸，和其他成员使用同一套面部比例 */
import type { AvatarPalette } from '../registry'
const p = defineProps<{ palette: AvatarPalette; state?: string }>()
</script>

<template>
  <svg viewBox="0 0 64 64" class="ip-shape" xmlns="http://www.w3.org/2000/svg">
    <g stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2">
      <!-- 长耳朵 -->
      <ellipse cx="22" cy="15" rx="6" ry="14" :fill="p.palette.main" :stroke="p.palette.dark" transform="rotate(-9 22 15)" />
      <ellipse cx="42" cy="15" rx="6" ry="14" :fill="p.palette.main" :stroke="p.palette.dark" transform="rotate(9 42 15)" />
      <ellipse cx="22" cy="15" rx="2.8" ry="9" :fill="p.palette.accent" stroke="none" transform="rotate(-9 22 15)" />
      <ellipse cx="42" cy="15" rx="2.8" ry="9" :fill="p.palette.accent" stroke="none" transform="rotate(9 42 15)" />
      <!-- 圆脸 -->
      <ellipse cx="32" cy="38" rx="20" ry="19" :fill="p.palette.main" :stroke="p.palette.dark" />
      <ellipse cx="32" cy="44" rx="10" ry="8" :fill="p.palette.face" stroke="none" />
      <!-- 大眼睛 -->
      <ellipse cx="25" cy="35" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <ellipse cx="39" cy="35" rx="4.8" ry="5.6" fill="#fff" :stroke="p.palette.dark" />
      <circle cx="25.6" cy="36" r="2.4" :fill="p.palette.dark" />
      <circle cx="39.6" cy="36" r="2.4" :fill="p.palette.dark" />
      <!-- 鼻子与表情 -->
      <path d="M30 42 L34 42 L32 45 Z" :fill="p.palette.accent" :stroke="p.palette.dark" />
      <path
        :d="state === 'error' ? 'M29 49 Q32 46 35 49' : state === 'success' ? 'M27 48 Q32 53 37 48' : 'M29 48 Q32 50 35 48'"
        fill="none" :stroke="p.palette.dark" stroke-width="1.6"
      />
    </g>
  </svg>
</template>

<style scoped>
.ip-shape { width: 100%; height: 100%; display: block; }
</style>
