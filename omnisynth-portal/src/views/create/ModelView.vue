<template>
  <div class="models">
    <div class="page-head">
      <div>
        <h1>模型管理</h1>
        <div class="desc">
          统一接入与治理外部大模型 · 按能力、合规、成本与延迟选择模型，异常时自动转移
        </div>
      </div>
      <div class="acts">
        <a-button :loading="pinging" @click="testConnection">
          <template #icon><icon-thunderbolt /></template>接入测试
        </a-button>
      </div>
    </div>

    <!-- 指标卡：模型可用性与今日运行成本 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          启用模型
          <div class="stat-icon"><icon-cloud /></div>
        </div>
        <div class="v">
          {{ metrics.enabled }}<small>/ {{ models.length }}</small>
        </div>
        <div class="d">禁用与维护中的模型不参与路由</div>
      </div>
      <div class="stat-card">
        <div class="k">
          今日调用
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.calls.toLocaleString() }}<small>次</small></div>
        <div class="d">含文本、Embedding 与 Rerank 调用</div>
      </div>
      <div class="stat-card">
        <div class="k">
          平均延迟
          <div class="stat-icon"><icon-clock-circle /></div>
        </div>
        <div class="v">{{ metrics.avgLatency }}<small>ms</small></div>
        <div class="d">按启用模型算术平均</div>
      </div>
      <div class="stat-card">
        <div class="k">
          今日成本估算
          <div class="stat-icon"><icon-fire /></div>
        </div>
        <div class="v">¥{{ metrics.cost }}<small>元</small></div>
        <div class="d">按 800 / 400 tokens 估算</div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-h">
        <b>模型清单</b>
        <span class="small muted">价格口径：元 / 千 tokens · 合规标签决定可承载的数据等级</span>
      </div>
      <a-table
        :data="models"
        :loading="loading"
        :pagination="false"
        row-key="id"
        :scroll="{ x: 1240 }"
      >
        <template #columns>
          <a-table-column title="厂商" data-index="provider" :width="100" />
          <a-table-column title="模型" :width="180">
            <template #cell="{ record }">
              <div class="tbl-title mono">{{ record.name }}</div>
              <div class="tbl-sub">{{ record.contextWindow }} 上下文</div>
            </template>
          </a-table-column>
          <a-table-column title="上下文" data-index="contextWindow" :width="80" />
          <a-table-column title="能力标签" :width="210">
            <template #cell="{ record }">
              <span v-for="cap in record.capabilities" :key="cap" class="chip primary cap-chip">{{
                cap
              }}</span>
            </template>
          </a-table-column>
          <a-table-column title="私有化" :width="80">
            <template #cell="{ record }">
              <span class="chip" :class="record.privateDeploy ? 'purple' : ''">{{
                record.privateDeploy ? '是' : '否'
              }}</span>
            </template>
          </a-table-column>
          <a-table-column title="合规标签" :width="120">
            <template #cell="{ record }">
              <span class="chip" :class="complianceClass(record.compliance)">{{
                record.compliance
              }}</span>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="90">
            <template #cell="{ record }">
              <span class="chip" :class="statusClass(record.status)"
                ><span class="dot"></span>{{ record.status }}</span
              >
            </template>
          </a-table-column>
          <a-table-column title="今日调用" :width="100">
            <template #cell="{ record }"
              ><span class="mono">{{ record.callsToday.toLocaleString() }}</span></template
            >
          </a-table-column>
          <a-table-column title="平均延迟" :width="100">
            <template #cell="{ record }"
              ><span class="mono">{{ record.avgLatency }} ms</span></template
            >
          </a-table-column>
          <a-table-column title="操作" :width="90" fixed="right">
            <template #cell="{ record }">
              <a-button
                size="mini"
                :status="record.status === '启用' ? 'danger' : 'success'"
                :disabled="record.status === '维护中' || record.status === '已下线'"
                @click="onToggle(record.id)"
              >
                {{ record.status === '启用' ? '禁用' : '启用' }}
              </a-button>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <div class="model-grid mt16">
      <div class="panel">
        <div class="panel-h">
          <b>各模型今日调用量</b>
          <span class="small muted">单位：次</span>
        </div>
        <div class="panel-b">
          <BaseChart :option="callsOption" height="260px" />
        </div>
      </div>

      <div class="panel">
        <div class="panel-h">
          <b>路由策略</b>
          <span class="chip primary">自动生效</span>
        </div>
        <div class="panel-b policy-list">
          <div v-for="p in policies" :key="p.title" class="policy-item">
            <div class="policy-ic"><component :is="p.icon" /></div>
            <div class="flex1">
              <b>{{ p.title }}</b>
              <p>{{ p.desc }}</p>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 模型管理
 * 用户场景：平台管理员查看模型能力、合规与成本，启用/禁用模型；
 * 通过路由策略说明理解平台如何自动择模、故障转移与限流。
 * 开发逻辑：数据来自 api.listModels；启用/禁用调用 api.toggleModel 并回写列表；
 * 调用量图表用 BaseChart 横向柱状图展示，接入测试为前端模拟 ping。
 */
import { computed, onMounted, ref } from 'vue'
import type { EChartsOption } from 'echarts'
import { Message } from '@arco-design/web-vue'
import {
  IconCloud,
  IconClockCircle,
  IconFire,
  IconRefresh,
  IconSafe,
  IconSwap,
  IconThunderbolt,
} from '@arco-design/web-vue/es/icon'
import BaseChart from '@/components/BaseChart.vue'
import { api } from '@/api'
import type { ModelItem } from '@/types'

const models = ref<ModelItem[]>([])
const loading = ref(true)
const pinging = ref(false)

const metrics = computed(() => {
  const enabledModels = models.value.filter((m) => m.status === '启用')
  const calls = models.value.reduce((sum, m) => sum + m.callsToday, 0)
  const latencyBase = enabledModels.filter((m) => m.avgLatency > 0)
  const avgLatency = latencyBase.length
    ? Math.round(latencyBase.reduce((sum, m) => sum + m.avgLatency, 0) / latencyBase.length)
    : 0
  // 成本估算：单次调用按 800 输入 / 400 输出 tokens 折算，价格单位为元/千 tokens
  const cost = models.value.reduce((sum, m) => {
    return sum + m.callsToday * ((m.priceIn * 0.8 + m.priceOut * 0.4) / 1000)
  }, 0)
  return { enabled: enabledModels.length, calls, avgLatency, cost: cost.toFixed(2) }
})

const policies = [
  {
    title: '智能路由',
    icon: IconSwap,
    desc: '按任务类型、上下文长度、成本预算与模型能力自动择模，命中规则时优先走指定模型。',
  },
  {
    title: '故障转移',
    icon: IconRefresh,
    desc: '主模型超时或返回 5xx 时自动切换备用模型，最多重试 2 次，并写入降级审计日志。',
  },
  {
    title: '限流保护',
    icon: IconSafe,
    desc: '按租户 / 密钥设置 QPS 与并发上限，超出后排队或降级到小模型，避免拖垮网关。',
  },
]

function statusClass(s: ModelItem['status']): string {
  return s === '启用' ? 'success' : s === '维护中' ? 'warning' : s === '已下线' ? 'danger' : ''
}

function complianceClass(c: ModelItem['compliance']): string {
  return c === '境内' ? 'success' : c === '需评估' ? 'warning' : 'danger'
}

/** 图表：横向柱状图，按调用量升序排列，使最高值显示在顶部 */
const callsOption = computed<EChartsOption>(() => {
  const ranking = models.value
    .filter((m) => m.callsToday > 0)
    .sort((a, b) => a.callsToday - b.callsToday)
  return {
    grid: { top: 10, left: 8, right: 30, bottom: 6, containLabel: true },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    xAxis: {
      type: 'value',
      splitLine: { lineStyle: { color: '#f2f3f5' } },
      axisLabel: { color: '#86909c', fontSize: 11 },
    },
    yAxis: {
      type: 'category',
      data: ranking.map((m) => m.name),
      axisLine: { lineStyle: { color: '#e5e6eb' } },
      axisTick: { show: false },
      axisLabel: { color: '#4e5969', fontSize: 11 },
    },
    series: [
      {
        type: 'bar',
        data: ranking.map((m) => m.callsToday),
        barWidth: 12,
        itemStyle: { color: '#165dff', borderRadius: [0, 6, 6, 0] },
        emphasis: { itemStyle: { color: '#4080ff' } },
      },
    ],
  }
})

async function onToggle(id: string) {
  models.value = await api.toggleModel(id)
  const item = models.value.find((m) => m.id === id)
  if (item) {
    Message.success(`「${item.name}」已${item.status === '启用' ? '启用' : '禁用'}`)
  }
}

/** 接入测试：对所有启用模型模拟 ping，验证网关到模型的连通性 */
async function testConnection() {
  const enabled = models.value.filter((m) => m.status === '启用')
  if (!enabled.length) {
    Message.warning('暂无启用模型，无法执行接入测试')
    return
  }
  pinging.value = true
  await new Promise((resolve) => setTimeout(resolve, 900))
  pinging.value = false
  Message.success(`接入测试通过：${enabled.length} 个启用模型均返回 pong（模拟）`)
}

onMounted(async () => {
  models.value = await api.listModels()
  loading.value = false
})
</script>

<style scoped>
.cap-chip {
  margin-right: 4px;
  margin-bottom: 3px;
}
.model-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.policy-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.policy-item {
  display: flex;
  gap: 10px;
  align-items: flex-start;
  padding: 11px 12px;
  border: 1px solid var(--line-2);
  border-radius: 8px;
  background: #fafbfc;
}
.policy-ic {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  flex: 0 0 30px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--brand-bg);
  color: var(--brand);
  font-size: 15px;
}
.policy-item b {
  font-size: 12.5px;
}
.policy-item p {
  font-size: 11.5px;
  color: var(--ink-2);
  line-height: 1.65;
  margin-top: 4px;
}
@media (max-width: 1100px) {
  .model-grid {
    grid-template-columns: 1fr;
  }
}
</style>
