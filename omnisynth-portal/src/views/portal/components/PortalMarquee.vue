<template>
  <!-- 生态伙伴跑马灯：文案重复两份，配合 translateX(-50%) 实现无缝循环 -->
  <section class="marquee" aria-label="生态伙伴">
    <div class="marquee-track">
      <span v-for="(b, i) in [...PARTNERS, ...PARTNERS]" :key="i">{{ b }}</span>
    </div>
  </section>
</template>

<script setup lang="ts">
/** 生态伙伴跑马灯：纯展示区块，无交互与数据请求 */
import { PARTNERS } from './constants'
</script>

<style scoped>
.marquee {
  border-top: 1px solid var(--p-line);
  border-bottom: 1px solid var(--p-line);
  background: var(--panel-bg);
  overflow: hidden;
  padding: 15px 0;
  mask-image: linear-gradient(90deg, transparent, #000 12%, #000 88%, transparent);
  -webkit-mask-image: linear-gradient(90deg, transparent, #000 12%, #000 88%, transparent);
}
.marquee-track {
  display: flex;
  gap: 52px;
  width: max-content;
  animation: marquee 28s linear infinite;
}
.marquee-track span {
  font-size: 13px;
  letter-spacing: 2px;
  color: #a9aeb8;
  white-space: nowrap;
}
</style>
