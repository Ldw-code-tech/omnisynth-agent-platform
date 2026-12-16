<template>
  <!-- 核心能力：四张能力卡，点击后按 to 字段滚动到超市或进入控制台 -->
  <section id="cap" class="sec">
    <div class="wrap">
      <div class="sec-head reveal">
        <span class="eyebrow">CORE CAPABILITIES</span>
        <h2>核心产品能力</h2>
        <p>从智能体研发到运营治理，四大核心能力支撑组织智能化落地全链路。</p>
      </div>
      <div class="cap-grid">
        <div
          v-for="(c, i) in CAPABILITIES"
          :key="c.title"
          class="cap reveal"
          :style="{ '--d': i * 90 + 'ms' }"
          @click="c.to === 'mall' ? emit('scroll-to', 'mall') : emit('console')"
        >
          <span class="cap-ic" :style="{ background: c.bg, color: c.color }">
            <component :is="c.icon" :size="22" />
          </span>
          <b>{{ c.title }}</b>
          <span class="cap-desc">{{ c.desc }}</span>
          <span class="cap-go">{{ c.go }}<icon-arrow-right :size="13" /></span>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
/** 核心产品能力：静态卡片，跳转意图交由父级处理登录态 */
import { IconArrowRight } from '@arco-design/web-vue/es/icon'
import { CAPABILITIES } from './constants'

const emit = defineEmits<{
  'scroll-to': [id: string]
  console: []
}>()
</script>

<style scoped>
.cap-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 18px;
}
.cap {
  position: relative;
  padding: 24px 22px;
  border-radius: var(--p-radius);
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow);
  cursor: pointer;
  overflow: hidden;
  transition: transform 0.25s, border-color 0.25s, box-shadow 0.25s;
}
.cap::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: var(--p-grad);
  opacity: 0;
  transition: 0.25s;
}
.cap:hover {
  transform: translateY(-5px);
  border-color: var(--p-blue-line);
  box-shadow: var(--p-shadow-lg);
}
.cap:hover::before {
  opacity: 1;
}
.cap-ic {
  width: 46px;
  height: 46px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 16px;
}
.cap b {
  display: block;
  font-size: 16px;
  margin-bottom: 7px;
}
.cap-desc {
  display: block;
  font-size: 13px;
  line-height: 1.65;
  color: var(--p-dim);
  min-height: 42px;
}
.cap-go {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-top: 16px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--p-blue);
}

@media (max-width: 1120px) {
  .cap-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
@media (max-width: 620px) {
  .cap-grid {
    grid-template-columns: 1fr;
  }
}
</style>
