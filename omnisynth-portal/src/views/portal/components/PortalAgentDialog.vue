<template>
  <!-- 智能体详情弹层：展示分类/业务域/成功率等关键信息，底部可直接发起使用 -->
  <div v-if="agent" class="p-mask" @click.self="emit('close')">
    <div class="p-dialog">
      <div class="dlg-head">
        <span class="av lg" :style="{ background: gradient }">{{ agent.name.slice(0, 1) }}</span>
        <div>
          <h3>{{ agent.name }}</h3>
          <span>{{ agent.group }} · {{ agent.form }}</span>
        </div>
        <button class="dlg-close" @click="emit('close')"><icon-close :size="16" /></button>
      </div>
      <p class="dlg-desc">{{ agent.description }}</p>
      <div class="dlist">
        <div class="kv"><span>分类</span><b>{{ isPro ? '专业智能体 · 按量开通' : '通用智能体 · 即点即用' }}</b></div>
        <div class="kv"><span>业务域</span><b>{{ agent.domain }}</b></div>
        <div class="kv"><span>成功率</span><b>{{ agent.successRate }}%</b></div>
        <div class="kv"><span>累计调用</span><b>{{ formatCalls(agent.calls) }} 次</b></div>
        <div class="kv"><span>责任人</span><b>{{ agent.owner }}</b></div>
        <div class="kv"><span>能力标签</span><b>{{ agent.capabilities.slice(0, 3).join(' / ') }}</b></div>
        <div class="kv"><span>人工确认</span><b>{{ agent.hitl ? '强制 HITL' : '无需人工确认' }}</b></div>
      </div>
      <div class="dlg-foot">
        <button class="pbtn ghost" @click="emit('close')">取消</button>
        <button class="pbtn primary" @click="emit('use', agent)">
          {{ isPro ? '按用量开通' : '立即使用' }}
          <icon-arrow-right :size="14" />
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/** 智能体详情弹层：只负责展示，关闭与使用由父级处理 */
import { computed } from 'vue'
import { IconArrowRight, IconClose } from '@arco-design/web-vue/es/icon'
import type { Agent } from '@/types'
import { formatCalls } from './constants'

const props = defineProps<{
  agent: Agent | null
  /** 头像渐变：由父级按列表下标计算，保证与卡片配色一致 */
  gradient: string
}>()

const emit = defineEmits<{
  close: []
  use: [agent: Agent]
}>()

/** 分类以落库的业务分类为准：职能类为通用，细分行业领域为专业 */
const isPro = computed(() => props.agent?.agentType === '专业智能体')
</script>

<style scoped>
.p-mask {
  position: fixed;
  inset: 0;
  z-index: 200;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(15, 20, 35, 0.5);
  backdrop-filter: blur(3px);
  animation: fadeIn 0.18s ease;
}
.p-dialog {
  width: min(540px, 100%);
  max-height: 88vh;
  overflow-y: auto;
  padding: 26px;
  border-radius: 16px;
  background: var(--panel-bg);
  box-shadow: var(--p-shadow-lg);
  animation: pop 0.22s ease;
}
.dlg-head {
  display: flex;
  align-items: center;
  gap: 14px;
  position: relative;
}
.av {
  width: 44px;
  height: 44px;
  flex: 0 0 44px;
  border-radius: 11px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  font-size: 16px;
  font-weight: 700;
}
.av.lg {
  width: 52px;
  height: 52px;
  flex: 0 0 52px;
  border-radius: 13px;
  font-size: 19px;
}
.dlg-head h3 {
  font-size: 18px;
  margin: 0 0 4px;
}
.dlg-head span {
  font-size: 12px;
  color: var(--p-dim);
}
.dlg-close {
  position: absolute;
  top: -4px;
  right: -4px;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  border: none;
  background: var(--p-line-soft);
  color: var(--p-sub);
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}
.dlg-close:hover {
  color: var(--p-ink);
  background: var(--p-line);
}
.dlg-desc {
  margin: 15px 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--p-sub);
}
.dlist {
  border-top: 1px solid var(--p-line-soft);
}
.dlist .kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 20px;
  padding: 11px 0;
  border-bottom: 1px dashed var(--p-line);
  font-size: 13px;
}
.dlist .kv span {
  color: var(--p-dim);
  flex: 0 0 auto;
}
.dlist .kv b {
  text-align: right;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.dlg-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 22px;
}
.dlg-foot .pbtn.ghost {
  border: 1px solid var(--p-line);
}
</style>
