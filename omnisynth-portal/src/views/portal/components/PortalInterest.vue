<template>
  <!-- 您可能感兴趣：三张引导卡，分别指向智能体广场与治理/运营能力 -->
  <section id="more" class="sec">
    <div class="wrap">
      <div class="sec-head reveal">
        <span class="eyebrow">YOU MAY ALSO LIKE</span>
        <h2>您可能感兴趣</h2>
        <p>进入控制台，探索智能体研发、编排、治理与运营的完整能力。</p>
      </div>
      <div class="interest-grid">
        <a class="interest reveal" @click="emit('scroll-to', 'mall')">
          <span class="in-ic blue"><icon-apps :size="22" /></span>
          <b>智能体广场</b>
          <p>统一门户与分类检索，57 个场景一键直达。</p>
          <span class="go">立即浏览 <icon-arrow-right :size="13" /></span>
        </a>
        <a class="interest reveal" style="--d: 90ms" @click="emit('console')">
          <span class="in-ic green"><icon-bar-chart :size="22" /></span>
          <b>运营数据大屏</b>
          <p>实时观测调用量、成功率与治理指标。</p>
          <span class="go">进入控制台 <icon-arrow-right :size="13" /></span>
        </a>
        <a class="interest reveal" style="--d: 180ms" @click="emit('console')">
          <span class="in-ic orange"><icon-safe :size="22" /></span>
          <b>治理与安全</b>
          <p>观测、权限、安全与运营后台一体化治理。</p>
          <span class="go">进入控制台 <icon-arrow-right :size="13" /></span>
        </a>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
/** 您可能感兴趣：静态引导卡，跳转意图交由父级统一处理登录态 */
import { IconApps, IconArrowRight, IconBarChart, IconSafe } from '@arco-design/web-vue/es/icon'

const emit = defineEmits<{
  'scroll-to': [id: string]
  console: []
}>()
</script>

<style scoped>
.interest-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 18px;
}
.interest {
  display: block;
  padding: 24px;
  border-radius: var(--p-radius);
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow);
  cursor: pointer;
  transition: 0.24s;
}
.interest:hover {
  transform: translateY(-4px);
  box-shadow: var(--p-shadow-lg);
  border-color: var(--p-blue-line);
}
.in-ic {
  width: 48px;
  height: 48px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 15px;
}
.in-ic.blue {
  color: #165dff;
  background: var(--p-blue-soft);
}
.in-ic.green {
  color: #00b42a;
  background: var(--success-bg);
}
.in-ic.orange {
  color: #ff7d00;
  background: var(--p-orange-soft);
}
.interest b {
  font-size: 16px;
}
.interest p {
  font-size: 12.5px;
  color: var(--p-dim);
  margin: 8px 0 13px;
  line-height: 1.6;
}
.interest .go {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--p-blue);
}

@media (max-width: 860px) {
  .interest-grid {
    grid-template-columns: 1fr;
  }
}
</style>
