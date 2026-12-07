<template>
  <div class="component-center">
    <div class="page-head">
      <div>
        <h1>组件中心</h1>
        <div class="desc">RAG、工具适配、HITL、安全脱敏等通用能力以组件形式复用，避免重复建设</div>
      </div>
    </div>

    <!-- 指标卡：已上架 / 待上架数量、近 30 日调用总量与按调用量加权的平均成功率 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          已上架
          <div class="stat-icon"><icon-apps /></div>
        </div>
        <div class="v">{{ metrics.online }}<small>个</small></div>
        <div class="d">可直接被智能体 / 工作流引用</div>
      </div>
      <div class="stat-card">
        <div class="k">
          待上架
          <div class="stat-icon"><icon-clock-circle /></div>
        </div>
        <div class="v">{{ metrics.pending }}<small>个</small></div>
        <div class="d">等待评审与灰度验证</div>
      </div>
      <div class="stat-card">
        <div class="k">
          总调用
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.calls.toLocaleString() }}<small>次</small></div>
        <div class="d">近 30 日组件调用累计</div>
      </div>
      <div class="stat-card">
        <div class="k">
          平均成功率
          <div class="stat-icon"><icon-check-circle /></div>
        </div>
        <div class="v">{{ metrics.avgSuccess }}<small>%</small></div>
        <div class="d">按调用量加权计算</div>
      </div>
    </div>

    <!-- 分类筛选：按能力域缩小范围，计数随数据自动更新 -->
    <div class="panel mb16">
      <div class="panel-b filter-bar">
        <span class="small muted">分类筛选</span>
        <span
          v-for="c in CATEGORY_OPTIONS"
          :key="c"
          class="chip filter-chip"
          :class="{ primary: category === c }"
          @click="category = c"
        >
          {{ c }}<em v-if="c !== '全部'">({{ countOf(c) }})</em>
        </span>
        <span class="small muted" style="margin-left: auto">共 {{ filtered.length }} 个组件</span>
      </div>
    </div>

    <!-- 组件卡片区：分类/状态标签、版本、简介、依赖组件、运行指标与操作入口 -->
    <div v-if="!filtered.length" class="panel empty-box">该分类下暂无组件</div>
    <div v-else class="comp-grid">
      <div v-for="c in filtered" :key="c.id" class="panel comp-card">
        <div class="row between">
          <span class="chip" :class="categoryClass(c.category)">{{ c.category }}</span>
          <span class="chip" :class="statusClass(c.status)"
            ><span class="dot"></span>{{ c.status }}</span
          >
        </div>
        <div class="comp-name">
          {{ c.name }}
          <span class="mono small muted">{{ c.version }}</span>
        </div>
        <p class="comp-desc">{{ c.description }}</p>
        <div class="dep-row">
          <span class="small muted">依赖</span>
          <span v-for="d in c.dependencies" :key="d" class="chip">{{ d }}</span>
        </div>
        <div class="comp-foot">
          <span
            >调用 <b class="mono">{{ c.calls.toLocaleString() }}</b></span
          >
          <span
            >成功率 <b class="mono">{{ c.successRate }}%</b></span
          >
          <a-link @click="openDetail(c.id)">详情 →</a-link>
        </div>
        <div class="comp-acts">
          <a-button size="small" @click="openDetail(c.id)">查看详情</a-button>
          <a-button size="small" type="primary" @click="quote(c)">一键引用</a-button>
        </div>
      </div>
    </div>

    <!-- 组件详情抽屉：版本与状态、使用统计、依赖关系、引用配置预览及一键引用 -->
    <a-drawer v-model:visible="detailVisible" title="组件详情" :width="460" :footer="false">
      <div v-if="selected">
        <div class="row gap8 wrap mb8">
          <span class="chip" :class="categoryClass(selected.category)">{{
            selected.category
          }}</span>
          <span class="chip" :class="statusClass(selected.status)">{{ selected.status }}</span>
          <span class="chip">{{ selected.version }}</span>
        </div>
        <div class="detail-name">{{ selected.name }}</div>
        <p class="detail-desc">{{ selected.description }}</p>

        <div class="usage-grid">
          <div class="usage-item">
            <span>累计调用</span>
            <b class="mono">{{ selected.calls.toLocaleString() }}</b>
          </div>
          <div class="usage-item">
            <span>成功率</span>
            <b class="mono">{{ selected.successRate }}%</b>
          </div>
          <div class="usage-item">
            <span>最近更新</span>
            <b class="mono">{{ selected.updatedAt }}</b>
          </div>
        </div>

        <div class="mt16">
          <div class="small strong mb8">依赖组件</div>
          <div class="row gap6 wrap">
            <span v-for="d in selected.dependencies" :key="d" class="chip primary">{{ d }}</span>
          </div>
        </div>

        <div class="mt16">
          <div class="small strong mb8">引用配置</div>
          <pre class="code-block">{{ referenceConfig }}</pre>
        </div>

        <a-button class="mt16" type="primary" long @click="quote(selected)">
          <template #icon><icon-copy /></template>一键引用
        </a-button>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 组件中心
 * 页面职责：集中展示 RAG、工具适配、HITL、安全脱敏、多模态、留痕审计等通用组件，
 *           提供版本、依赖、调用量与成功率信息，并支持生成引用配置。
 * 用户场景：开发者在搭建智能体或工作流前检索可复用组件，避免重复实现通用能力。
 * 数据来源：api.listComponents() 读取组件清单；头部指标与分类计数均由前端聚合。
 * 关键交互：分类 chip 切换、卡片进入详情抽屉、一键引用（生成 JSON 并复制到剪贴板）。
 * 一期边界：引用只产出配置文本，不会自动写入工作流节点；组件上架与版本发布不在本页完成。
 */
import { computed, onMounted, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import {
  IconApps,
  IconCheckCircle,
  IconClockCircle,
  IconCopy,
  IconThunderbolt,
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { ComponentItem } from '@/types'

// 「全部」是前端虚拟分类，其余与组件实体的 category 字段保持一致
type CategoryOption = '全部' | ComponentItem['category']

const CATEGORY_OPTIONS: CategoryOption[] = [
  '全部',
  'RAG',
  '工具适配',
  'HITL',
  '安全脱敏',
  '多模态',
  '留痕审计',
]

// 组件全量清单：分类筛选、指标卡与详情抽屉均从该列表定位
const components = ref<ComponentItem[]>([])
// 当前分类筛选；默认「全部」保证首屏能看到完整能力盘点
const category = ref<CategoryOption>('全部')

/** 分类过滤：数据量较小，直接在前端筛选，避免分类切换触发额外请求 */
const filtered = computed(() => {
  if (category.value === '全部') return components.value
  return components.value.filter((c) => c.category === category.value)
})

// 总调用量：作为加权成功率计算的分母，供指标卡复用
const totalCalls = computed(() => components.value.reduce((sum, c) => sum + c.calls, 0))

/** 头部指标：上架/待上架数量、总调用量，以及按调用量加权的平均成功率 */
const metrics = computed(() => {
  const online = components.value.filter((c) => c.status === '已上架').length
  const pending = components.value.filter((c) => c.status === '待上架').length
  const calls = totalCalls.value
  // 加权成功率：调用量大的组件对整体成功率影响更大，避免小样本拉偏均值
  const avgSuccess = calls
    ? components.value.reduce((sum, c) => sum + c.calls * c.successRate, 0) / calls
    : 0
  return { online, pending, calls, avgSuccess: avgSuccess.toFixed(1) }
})

/** 分类计数：展示在筛选 chip 上，帮助运营快速判断各能力域的组件覆盖度 */
function countOf(c: CategoryOption): number {
  if (c === '全部') return components.value.length
  return components.value.filter((item) => item.category === c).length
}

/** 组件分类配色：不同能力域用不同颜色区分，便于在卡片与详情中快速识别类型 */
function categoryClass(c: ComponentItem['category']): string {
  const map: Record<ComponentItem['category'], string> = {
    RAG: 'primary',
    工具适配: 'cyan',
    HITL: 'warning',
    安全脱敏: 'danger',
    多模态: 'purple',
    留痕审计: '',
  }
  return map[c]
}

/** 上架状态配色：已上架可直接引用，待上架提示仍在评审/灰度阶段 */
function statusClass(s: ComponentItem['status']): string {
  return s === '已上架' ? 'success' : s === '待上架' ? 'warning' : ''
}

/* ---------------- 详情与引用 ---------------- */
// 详情抽屉可见性
const detailVisible = ref(false)
// 抽屉中展示的组件快照；为 null 时不渲染详情内容
const selected = ref<ComponentItem | null>(null)

// 详情抽屉中的引用配置预览，随选中组件变化自动重算
const referenceConfig = computed(() => {
  if (!selected.value) return ''
  return buildReference(selected.value)
})

/** 生成引用配置：只保留编排所需的标识、版本、分类与依赖，避免把运行指标带入节点配置 */
function buildReference(item: ComponentItem): string {
  return JSON.stringify(
    {
      componentId: item.id,
      name: item.name,
      version: item.version,
      category: item.category,
      dependencies: item.dependencies,
    },
    null,
    2,
  )
}

/** 打开详情抽屉：从当前列表定位组件，未命中时保持 null 由模板兜底 */
function openDetail(id: string) {
  selected.value = components.value.find((c) => c.id === id) ?? null
  detailVisible.value = true
}

/** 一键引用：复制 JSON 配置到剪贴板，供工作流节点或智能体配置粘贴使用 */
async function quote(item: ComponentItem) {
  const config = buildReference(item)
  try {
    await navigator.clipboard.writeText(config)
  } catch {
    // 非 HTTPS 或浏览器禁用剪贴板时静默降级，仍提示配置已生成
  }
  Message.success(`已复制「${item.name}」的引用配置，可粘贴到工作流节点中使用`)
}

// 首次进入拉取组件清单，分类计数与指标卡均基于该结果计算
onMounted(async () => {
  components.value = await api.listComponents()
})
</script>

<style scoped>
.filter-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 12px 14px;
}
.filter-chip {
  cursor: pointer;
  user-select: none;
}
.filter-chip em {
  font-style: normal;
  opacity: 0.7;
  margin-left: 2px;
}
.comp-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.comp-card {
  padding: 15px 16px;
  display: flex;
  flex-direction: column;
  transition: 0.18s;
}
.comp-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09);
  border-color: #b9d3ff;
}
.comp-name {
  font-size: 15px;
  font-weight: 600;
  margin-top: 10px;
}
.comp-name .mono {
  font-weight: 400;
  margin-left: 4px;
}
.comp-desc {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.65;
  margin: 8px 0 10px;
  min-height: 39px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.dep-row {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.comp-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--line-2);
  font-size: 11px;
  color: var(--ink-3);
}
.comp-foot b {
  color: var(--ink-1);
  font-size: 11.5px;
}
.comp-foot a {
  margin-left: auto;
  font-size: 11.5px;
}
.comp-acts {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}
.comp-acts .arco-btn {
  flex: 1;
}
.detail-name {
  font-size: 17px;
  font-weight: 600;
}
.detail-desc {
  font-size: 12.5px;
  color: var(--ink-2);
  line-height: 1.75;
  margin: 8px 0 14px;
}
.usage-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 8px;
}
.usage-item {
  background: #f7f8fa;
  border-radius: 8px;
  padding: 10px;
  text-align: center;
}
.usage-item span {
  display: block;
  font-size: 11px;
  color: var(--ink-3);
}
.usage-item b {
  font-size: 14px;
  margin-top: 4px;
  display: block;
}
.code-block {
  margin: 0;
  padding: 12px 14px;
  border-radius: 8px;
  background: #f7f8fa;
  border: 1px solid var(--line-2);
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 220px;
  overflow: auto;
}
@media (max-width: 1200px) {
  .comp-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 760px) {
  .comp-grid {
    grid-template-columns: 1fr;
  }
}
</style>
