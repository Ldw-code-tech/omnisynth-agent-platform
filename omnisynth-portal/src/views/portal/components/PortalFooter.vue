<template>
  <!-- 页脚：品牌说明 + 产品服务 / 开发者 / 支持与合规三列链接 -->
  <footer class="pfooter">
    <div class="wrap">
      <div class="fcols">
        <div class="fbrand">
          <div class="brand">
            <img v-if="logo" class="mk mk-img" :src="logo" alt="平台 LOGO" />
            <span v-else class="mk">{{ logoChar }}</span>
            <b>{{ platformName }} {{ subtitle }}</b>
          </div>
          <p>面向企业与开发者的智能体研发应用管理平台，让智能能力像水电一样即取即用。</p>
        </div>
        <div>
          <h4>产品服务</h4>
          <ul>
            <li><a @click="emit('scroll-to', 'mall')">智能体超市</a></li>
            <li><a @click="emit('module', '/create/workflows')">工作流编排</a></li>
            <li><a @click="emit('module', '/developer/components')">组件中心</a></li>
            <li><a @click="emit('module', '/knowledge')">知识库中心</a></li>
          </ul>
        </div>
        <div>
          <h4>开发者</h4>
          <ul>
            <li><a @click="emit('module', '/docs/api')">API 接入文档</a></li>
            <li><a @click="emit('module', '/docs/toolchain')">镜像与工具链</a></li>
            <li><a @click="emit('module', '/developer/mcp')">MCP 服务网关</a></li>
            <li><a @click="emit('module', '/docs/sla')">服务等级协议</a></li>
          </ul>
        </div>
        <div>
          <h4>支持与合规</h4>
          <ul>
            <!-- 等保三级测评暂未开放线上入口，先保留文字占位 -->
            <li><span class="nolink">等保三级测评</span></li>
            <li><a @click="emit('module', '/docs/security')">数据安全承诺</a></li>
            <li><a @click="emit('module', '/docs/terms')">服务条款</a></li>
            <li><a @click="emit('module', '/docs/invoice')">发票与合同流程</a></li>
          </ul>
        </div>
      </div>
      <div class="fcopy">
        <span>{{ copyright }}</span>
        <span v-if="beianNo">{{ beianNo }}</span>
        <span>运行数据实时同步 · 全流程留痕</span>
      </div>
    </div>
  </footer>
</template>

<script setup lang="ts">
/**
 * 门户页脚
 * - 品牌与备案信息来自平台设置；
 * - 模块链接统一抛 module 事件，由父级判断登录态并携带 redirect。
 */
defineProps<{
  platformName: string
  subtitle: string
  logoChar: string
  logo: string
  copyright: string
  beianNo: string
}>()

const emit = defineEmits<{
  'scroll-to': [id: string]
  module: [path: string]
}>()
</script>

<style scoped>
.pfooter {
  padding: 48px 0 24px;
  background: #0b1020;
  color: var(--ink-3);
}
.fcols {
  display: grid;
  grid-template-columns: 1.5fr 1fr 1fr 1fr;
  gap: 32px;
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 13px;
}
.brand .mk {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  font-size: 14px;
  background: var(--p-grad);
  color: #fff;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
}
/* 自定义 LOGO 图片：占满品牌位并保持比例 */
.brand .mk-img {
  object-fit: contain;
}
.brand b {
  font-size: 15.5px;
  color: #fff;
}
.fbrand p {
  font-size: 13px;
  line-height: 1.7;
  margin: 0 0 8px;
  max-width: 320px;
}
/* 暂无线上入口的页脚项：保留文字但不表现可点击态 */
.fcols li .nolink {
  font-size: 12.5px;
  color: #5c6b82;
  cursor: default;
}
.fcols h4 {
  font-size: 13.5px;
  color: #fff;
  margin: 4px 0 13px;
}
.fcols ul {
  list-style: none;
  padding: 0;
  margin: 0;
}
.fcols li {
  margin-bottom: 8px;
}
.fcols li a {
  font-size: 12.5px;
  color: var(--ink-3);
  cursor: pointer;
  transition: 0.18s;
}
.fcols li a:hover {
  color: #fff;
}
.fcopy {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 32px;
  padding-top: 18px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  font-size: 11.5px;
  color: #5c6b82;
}

@media (max-width: 860px) {
  .fcols {
    grid-template-columns: 1fr 1fr;
  }
}
@media (max-width: 620px) {
  .fcols {
    grid-template-columns: 1fr;
  }
}
</style>
