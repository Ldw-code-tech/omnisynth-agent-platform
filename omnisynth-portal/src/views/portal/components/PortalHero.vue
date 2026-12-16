<template>
  <!-- 首屏 Hero：左侧主文案 + 右侧实时运行卡片 -->
  <header id="top" class="hero">
    <div class="hero-bg" aria-hidden="true">
      <span class="orb orb-blue" />
      <span class="orb orb-purple" />
      <span class="dot-mask" />
    </div>

    <div class="wrap hero-grid">
      <div class="hero-left">
        <h1 class="reveal" style="--d: 80ms">
          将<em>专属</em>数字员工<br />
          装进一套<em>可管理</em>的智能体应用平台
        </h1>
        <p class="lead reveal" style="--d: 150ms">
          万象智合 OmniSynth 面向中小企业与各类组织，以智能体分类管理为核心、公共组件复用为支撑、MCP
          标准协议统一接入，让智能能力像水电一样即取即用。
        </p>
        <div class="cta reveal" style="--d: 220ms">
          <button class="pbtn primary lg" @click="emit('scroll-to', 'mall')">
            <icon-thunderbolt :size="16" />
            免费开通
          </button>
          <button class="pbtn outline lg" @click="emit('console')">
            进入控制台
            <icon-arrow-right :size="16" />
          </button>
        </div>
        <div class="hero-meta reveal" style="--d: 290ms">
          <span><b>9</b> 大业务域</span>
          <i />
          <span><b>4</b> 类原子组件</span>
          <i />
          <span><b>全量</b> 运行记录审计</span>
        </div>
      </div>

      <div class="hero-right reveal" style="--d: 180ms">
        <div class="live-card">
          <div class="live-head">
            <span class="live-flag"><span class="live-dot" />LIVE 实时运行中</span>
            <span class="live-caption">数据每 5 秒刷新</span>
          </div>

          <div class="live-title">
            <span class="live-ic"><icon-robot :size="22" /></span>
            <div>
              <b>企业级智能体底座</b>
              <span>研发 · 编排 · 治理 · 运营 一体化</span>
            </div>
          </div>

          <div class="live-bars" aria-hidden="true">
            <i v-for="(h, i) in BAR_HEIGHTS" :key="i" :style="{ height: h + '%', animationDelay: i * 120 + 'ms' }" />
          </div>

          <div class="live-metrics">
            <div class="lv-kv">
              <span>已上线智能体</span>
              <b>{{ stats.online.toFixed(0) }}</b>
            </div>
            <div class="lv-kv">
              <span>累计运行总量</span>
              <b>{{ stats.calls.toFixed(1) }}<i> 万次</i></b>
            </div>
            <div class="lv-kv">
              <span>平均成功率</span>
              <b>{{ stats.rate.toFixed(1) }}<i> %</i></b>
            </div>
            <div class="lv-kv">
              <span>待人工确认</span>
              <b>{{ stats.pendingHitl.toFixed(0) }}<i> 项</i></b>
            </div>
          </div>
        </div>
      </div>
    </div>
  </header>
</template>

<script setup lang="ts">
/**
 * 首屏区块
 * - 文案固定，指标全部由父级轮询接口后传入，组件本身不发请求；
 * - 「免费开通」滚动到智能体超市，「进入控制台」交由父级处理登录态跳转。
 */
import { IconArrowRight, IconRobot, IconThunderbolt } from '@arco-design/web-vue/es/icon'
import { BAR_HEIGHTS } from './constants'

defineProps<{
  stats: { online: number; calls: number; rate: number; pendingHitl: number }
}>()

const emit = defineEmits<{
  'scroll-to': [id: string]
  console: []
}>()
</script>

<style scoped>
.hero {
  position: relative;
  padding: 136px 0 88px;
  overflow: hidden;
  background:
    radial-gradient(900px 420px at 6% -10%, #dce7ff 0%, rgba(220, 231, 255, 0) 60%),
    radial-gradient(760px 420px at 96% 0%, #ece2ff 0%, rgba(236, 226, 255, 0) 55%),
    linear-gradient(180deg, #f3f6ff 0%, #f5f7fb 100%);
}
/* 深色主题下 Hero 底色单独覆盖，避免亮色渐变刺眼 */
:root[data-theme='dark'] .hero {
  background:
    radial-gradient(900px 420px at 6% -10%, rgba(22, 93, 255, 0.16) 0%, transparent 60%),
    radial-gradient(760px 420px at 96% 0%, rgba(123, 97, 255, 0.14) 0%, transparent 55%),
    linear-gradient(180deg, #191b22 0%, var(--color-bg-1) 100%);
}
.hero-bg {
  position: absolute;
  inset: 0;
  pointer-events: none;
}
.orb {
  position: absolute;
  border-radius: 50%;
  filter: blur(70px);
  opacity: 0.5;
  animation: drift 18s ease-in-out infinite alternate;
}
.orb-blue {
  width: 480px;
  height: 480px;
  top: -200px;
  left: -120px;
  background: radial-gradient(circle, rgba(120, 160, 255, 0.5), transparent 68%);
}
.orb-purple {
  width: 460px;
  height: 460px;
  top: -160px;
  right: -120px;
  background: radial-gradient(circle, rgba(168, 130, 255, 0.42), transparent 70%);
  animation-delay: -6s;
}
.dot-mask {
  position: absolute;
  inset: 0;
  background-image: radial-gradient(rgba(22, 93, 255, 0.12) 1px, transparent 1px);
  background-size: 22px 22px;
  mask-image: radial-gradient(ellipse 72% 62% at 50% 28%, #000 18%, transparent 78%);
  -webkit-mask-image: radial-gradient(ellipse 72% 62% at 50% 28%, #000 18%, transparent 78%);
  opacity: 0.6;
}
.hero-grid {
  position: relative;
  z-index: 2;
  display: grid;
  grid-template-columns: 1.12fr 0.88fr;
  gap: 52px;
  align-items: center;
}
.live-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--danger);
  box-shadow: 0 0 0 0 rgba(245, 63, 63, 0.45);
  animation: ping 1.8s ease-out infinite;
}
.hero h1 {
  font-size: clamp(34px, 3.5vw, 50px);
  line-height: 1.2;
  font-weight: 800;
  letter-spacing: -0.8px;
  margin: 0 0 16px;
}
.hero h1 em {
  font-style: normal;
  background: var(--p-grad);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}
.hero .lead {
  font-size: 16px;
  line-height: 1.75;
  color: var(--p-sub);
  max-width: 560px;
}
.cta {
  display: flex;
  gap: 12px;
  margin-top: 28px;
  flex-wrap: wrap;
}
.hero-meta {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 32px;
  color: var(--p-dim);
  font-size: 12.5px;
}
.hero-meta b {
  color: var(--p-ink);
  font-size: 15px;
  font-variant-numeric: tabular-nums;
}
.hero-meta i {
  width: 1px;
  height: 14px;
  background: var(--p-line);
}

/* Hero 右侧实时卡片 */
.hero-right {
  position: relative;
}
.live-card {
  position: relative;
  border-radius: 20px;
  padding: 24px;
  background: var(--panel-bg);
  border: 1px solid var(--p-line);
  box-shadow: var(--p-shadow-lg);
  animation: floaty 7s ease-in-out infinite;
}
.live-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 18px;
}
.live-flag {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.6px;
  color: #00a05a;
  background: var(--success-bg);
  border: 1px solid rgba(0, 180, 42, 0.35);
  padding: 5px 11px;
  border-radius: 999px;
}
.live-flag .live-dot {
  background: var(--success);
  box-shadow: 0 0 0 0 rgba(0, 180, 42, 0.45);
}
.live-caption {
  font-size: 11px;
  color: var(--p-dim);
}
.live-title {
  display: flex;
  align-items: center;
  gap: 13px;
  margin-bottom: 16px;
}
.live-ic {
  width: 46px;
  height: 46px;
  flex: 0 0 46px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--p-blue);
  background: linear-gradient(135deg, var(--p-blue-soft), var(--p-purple-soft));
}
/* 机器人图标轻微浮动，避免首屏图标过于静态 */
.live-ic :deep(svg) {
  animation: botFloat 3.2s ease-in-out infinite;
}
.live-title b {
  display: block;
  font-size: 16px;
}
/* 只作用于标题文案区，避免命中同级的 .live-ic 图标容器 */
.live-title > div > span {
  display: block;
  font-size: 11.5px;
  color: var(--p-dim);
  margin-top: 3px;
}
.live-bars {
  display: flex;
  align-items: flex-end;
  gap: 7px;
  height: 64px;
  padding: 10px 12px;
  border-radius: 11px;
  background: var(--p-blue-soft);
  border: 1px solid var(--p-blue-line);
  margin-bottom: 16px;
}
.live-bars i {
  flex: 1;
  border-radius: 4px 4px 2px 2px;
  background: linear-gradient(180deg, #5b8cff, #c9d9ff);
  transform-origin: bottom;
  animation: barPulse 3.2s ease-in-out infinite;
}
.live-metrics {
  display: flex;
  flex-direction: column;
}
.lv-kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 10px 0;
  border-bottom: 1px dashed var(--p-line);
}
.lv-kv:last-child {
  border-bottom: none;
}
.lv-kv > span {
  font-size: 12.5px;
  color: var(--p-sub);
}
.lv-kv b {
  font-size: 19px;
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.2px;
}
.lv-kv b i {
  font-style: normal;
  font-size: 11px;
  color: #00b42a;
  margin-left: 4px;
}

@media (max-width: 1120px) {
  .hero-grid {
    grid-template-columns: 1fr;
    gap: 42px;
  }
}
@media (max-width: 860px) {
  .hero {
    padding: 116px 0 68px;
  }
}
@media (max-width: 620px) {
  .hero-meta {
    flex-wrap: wrap;
    gap: 10px;
  }
  .hero-meta i {
    display: none;
  }
}
</style>
