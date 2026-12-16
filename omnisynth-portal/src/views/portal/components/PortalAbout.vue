<template>
  <!-- 关于平台：左侧轨道动效配图 + 右侧品牌说明与关键数字 -->
  <section id="about" class="sec alt">
    <div class="wrap about">
      <div class="pic reveal">
        <div class="orbit">
          <span class="ring r1" />
          <span class="ring r2" />
          <span class="ring r3" />
          <span class="core"><icon-robot :size="30" /></span>
          <span class="node n1" /><span class="node n2" /><span class="node n3" /><span class="node n4" />
        </div>
      </div>
      <div class="about-txt">
        <span class="eyebrow reveal">ABOUT OMNISYNTH</span>
        <h2 class="reveal" style="--d: 60ms">一个平台，承载组织全部<br />智能体研发与运营</h2>
        <p class="reveal" style="--d: 120ms">
          万象智合 OmniSynth 以「智能体分类管理」为核心，将会议协同、知识问答、通知中枢、文档写作、合同用印、任务督办、客户服务、舆情与人事行政等 9
          大业务域场景，沉淀为可编排、可治理、可扩展的标准化产品。
        </p>
        <p class="reveal" style="--d: 170ms">
          依托 MCP 标准协议统一服务接入与原子组件复用，平台让每一个智能体都能被看见、被调用、被治理、被度量。
        </p>
        <div class="nums reveal" style="--d: 220ms">
          <div class="num"><b>57</b><span>标准化业务场景</span></div>
          <div class="num"><b>9</b><span>业务域全覆盖</span></div>
          <div class="num"><b>4</b><span>原子组件大类</span></div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
/** 关于平台：纯展示区块，轨道动效由 CSS 关键帧驱动 */
import { IconRobot } from '@arco-design/web-vue/es/icon'
</script>

<style scoped>
.about {
  display: grid;
  grid-template-columns: 0.95fr 1.05fr;
  gap: 52px;
  align-items: center;
}
.pic {
  position: relative;
  height: 340px;
  border-radius: 20px;
  background:
    radial-gradient(360px 200px at 20% 15%, #dce7ff, transparent 70%),
    radial-gradient(360px 220px at 82% 82%, #e7defb, transparent 70%),
    linear-gradient(135deg, #eef3ff, #f5f0ff);
  border: 1px solid var(--p-line);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}
/* 深色主题下配图底色单独覆盖 */
:root[data-theme='dark'] .pic {
  background:
    radial-gradient(360px 200px at 20% 15%, rgba(22, 93, 255, 0.16), transparent 70%),
    radial-gradient(360px 220px at 82% 82%, rgba(123, 97, 255, 0.14), transparent 70%),
    var(--color-bg-2);
  border-color: var(--color-border-2);
}
.orbit {
  position: relative;
  width: 250px;
  height: 250px;
}
.ring {
  position: absolute;
  border-radius: 50%;
  border: 1px dashed rgba(122, 140, 255, 0.45);
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
}
.r1 {
  width: 120px;
  height: 120px;
  animation: spin 18s linear infinite;
}
.r2 {
  width: 182px;
  height: 182px;
  animation: spin 30s linear infinite reverse;
}
.r3 {
  width: 244px;
  height: 244px;
  border-color: rgba(123, 97, 255, 0.3);
  animation: spin 44s linear infinite;
}
.core {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  width: 84px;
  height: 84px;
  border-radius: 22px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  background: var(--p-grad);
  box-shadow: 0 16px 38px rgba(90, 110, 255, 0.35);
  animation: floaty 6s ease-in-out infinite;
}
.node {
  position: absolute;
  width: 12px;
  height: 12px;
  border-radius: 50%;
}
.n1 {
  top: 2px;
  left: 50%;
  margin-left: -6px;
  background: #165dff;
  box-shadow: 0 0 14px rgba(22, 93, 255, 0.55);
}
.n2 {
  bottom: 26px;
  left: 12px;
  background: var(--success);
  box-shadow: 0 0 14px rgba(0, 180, 42, 0.5);
}
.n3 {
  right: 4px;
  bottom: 58px;
  background: #ff7d00;
  box-shadow: 0 0 14px rgba(255, 125, 0, 0.5);
}
.n4 {
  top: 52px;
  right: 22px;
  background: #7b61ff;
  box-shadow: 0 0 14px rgba(123, 97, 255, 0.5);
}
.about-txt p {
  color: var(--p-sub);
  font-size: 14px;
  line-height: 1.8;
  margin: 0 0 12px;
}
.nums {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
  margin-top: 24px;
}
.num {
  padding: 16px 12px;
  text-align: center;
  border-radius: 12px;
  background: var(--p-bg);
  border: 1px solid var(--p-line);
}
.num b {
  display: block;
  font-size: 26px;
  font-variant-numeric: tabular-nums;
  color: var(--p-blue);
}
.num span {
  display: block;
  font-size: 11.5px;
  color: var(--p-dim);
  margin-top: 4px;
}

@media (max-width: 1120px) {
  .about {
    grid-template-columns: 1fr;
    gap: 34px;
  }
}
@media (max-width: 620px) {
  .nums {
    grid-template-columns: 1fr;
  }
}
</style>
