<script setup lang="ts">
/** 极地小队 · 企鹅队长：统一圆润轮廓 + 大眼睛，浅色明亮配色 */
import type { AvatarPalette } from '../registry'
const p = defineProps<{ palette: AvatarPalette; state?: string }>()
</script>

<template>
  <svg viewBox="0 0 64 64" class="ip-shape" xmlns="http://www.w3.org/2000/svg">
    <g stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2">
      <!-- 两侧鳍肢 -->
      <ellipse cx="10" cy="39" rx="5" ry="10" :fill="p.palette.dark" :stroke="p.palette.dark" transform="rotate(18 10 39)" />
      <ellipse cx="54" cy="39" rx="5" ry="10" :fill="p.palette.dark" :stroke="p.palette.dark" transform="rotate(-18 54 39)" />
      <!-- 圆润身体与白色肚皮 -->
      <ellipse cx="32" cy="35" rx="20" ry="22" :fill="p.palette.dark" :stroke="p.palette.dark" />
      <ellipse cx="32" cy="39" rx="14" ry="16" :fill="p.palette.face" stroke="none" />
      <!-- 队长围巾点缀 -->
      <path d="M19 49 Q32 57 45 49 L43 53 Q32 61 21 53 Z" :fill="p.palette.accent" :stroke="p.palette.dark" />
      <!-- 大眼睛 -->
      <ellipse cx="26" cy="31" rx="4.6" ry="5.4" fill="#fff" :stroke="p.palette.dark" />
      <ellipse cx="38" cy="31" rx="4.6" ry="5.4" fill="#fff" :stroke="p.palette.dark" />
      <circle cx="26.6" cy="32" r="2.3" :fill="p.palette.dark" />
      <circle cx="38.6" cy="32" r="2.3" :fill="p.palette.dark" />
      <!-- 橘色小嘴与表情 -->
      <path d="M28 39 L36 39 L32 43 Z" :fill="p.palette.accent" :stroke="p.palette.dark" />
      <path
        :d="state === 'error' ? 'M28 47 Q32 44 36 47' : state === 'success' ? 'M28 46 Q32 50 36 46' : 'M29 47 Q32 49 35 47'"
        fill="none" :stroke="p.palette.dark" stroke-width="1.6"
      />
    </g>
  </svg>
</template>

<style scoped>
.ip-shape { width: 100%; height: 100%; display: block; }
</style>
