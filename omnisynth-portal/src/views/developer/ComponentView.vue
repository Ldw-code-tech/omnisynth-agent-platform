<template>
  <div class="component-center">
    <div class="page-head">
      <div>
        <h1>组件管理</h1>
        <p class="sub">统一管理通用组件与原子能力，提供检索、详情、引用与调用测试</p>
      </div>
    </div>

    <!-- 指标卡：合并两类组件后聚合，状态按语义归并（已上架≈可用、待上架≈灰度） -->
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

    <!-- 类型 + 分类两级筛选：按类型收窄后展示该类型的分类 chip，避免两级分类混排造成拥挤 -->
    <div class="panel mb16">
      <div class="filter-bar">
        <span class="small muted">类型</span>
        <a-radio-group v-model="kind" type="button" size="small">
          <a-radio value="全部">全部</a-radio>
          <a-radio value="通用组件">通用组件</a-radio>
          <a-radio value="原子能力">原子能力</a-radio>
        </a-radio-group>
        <span class="small muted" style="margin-left: auto">共 {{ filtered.length }} 个</span>
      </div>
      <div v-if="categories.length" class="filter-bar filter-bar-sub">
        <span class="small muted">分类筛选</span>
        <span
          v-for="c in categories"
          :key="c"
          class="chip filter-chip"
          :class="{ primary: category === c }"
          @click="category = c"
        >
          {{ c }}<em>({{ countOf(c) }})</em>
        </span>
      </div>
    </div>

    <!-- 统一卡片区：两类组件共用一套卡片，类型/分类/状态标签区分，原子能力额外展示引擎与 P95 -->
    <div v-if="!filtered.length" class="panel empty-box">该条件下暂无组件</div>
    <div v-else class="comp-grid">
      <div v-for="c in filtered" :key="c.key" class="panel comp-card">
        <div class="row between">
          <div class="row gap6 wrap">
            <span class="chip" :class="c.kind === '原子能力' ? 'purple' : categoryClass(c.category)">{{
              c.category
            }}</span>
            <span class="chip kind-chip" :class="c.kind === '原子能力' ? 'cyan' : ''">{{ c.kind }}</span>
          </div>
          <span class="chip" :class="statusClass(c.status)"><span class="dot"></span>{{ c.status }}</span>
        </div>
        <div class="comp-name">
          {{ c.name }}
          <span class="mono small muted">{{ c.version }}</span>
        </div>
        <p class="comp-desc">{{ c.description }}</p>
        <div v-if="c.kind === '原子能力'" class="engine-row">
          <span class="small muted">引擎</span><span class="mono small">{{ c.engine }}</span>
          <span class="small muted" style="margin-left: auto">P95</span
          ><span class="mono small">{{ formatMs(c.p95) }}</span>
        </div>
        <div v-else class="dep-row">
          <span class="small muted">依赖</span>
          <span v-if="!c.dependencies?.length" class="small muted">无</span>
          <span v-for="d in c.dependencies" :key="d" class="chip">{{ d }}</span>
        </div>
        <div class="comp-foot">
          <span>调用 <b class="mono">{{ c.calls.toLocaleString() }}</b></span>
          <span>成功率 <b class="mono">{{ c.successRate }}%</b></span>
          <a-link @click="openDetail(c)">详情 →</a-link>
        </div>
        <div class="comp-acts">
          <a-button size="small" @click="openDetail(c)">查看详情</a-button>
          <a-button v-if="c.kind === '原子能力'" size="small" @click="openTest(c)">
            <template #icon><icon-play-arrow /></template>调用测试
          </a-button>
          <a-button size="small" type="primary" @click="quote(c)">一键引用</a-button>
        </div>
      </div>
    </div>

    <!-- 详情抽屉：统一展示两类的差异字段（依赖 / 引擎·P95）与引用配置 -->
    <a-drawer v-model:visible="detailVisible" title="组件详情" :width="460" :footer="false">
      <div v-if="selected">
        <div class="row gap8 wrap mb8">
          <span class="chip" :class="selected.kind === '原子能力' ? 'purple' : categoryClass(selected.category)">{{
            selected.category
          }}</span>
          <span class="chip" :class="statusClass(selected.status)">{{ selected.status }}</span>
          <span class="chip">{{ selected.version }}</span>
          <span class="chip kind-chip" :class="selected.kind === '原子能力' ? 'cyan' : ''">{{
            selected.kind
          }}</span>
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
            <b class="mono">{{ selected.updatedAt || '—' }}</b>
          </div>
        </div>

        <div v-if="selected.kind === '原子能力'" class="mt16">
          <div class="small strong mb8">引擎与性能</div>
          <div class="row gap8 wrap">
            <span class="chip">引擎：{{ selected.engine }}</span>
            <span class="chip">P95：{{ formatMs(selected.p95) }}</span>
          </div>
        </div>

        <div v-if="selected.kind === '通用组件'" class="mt16">
          <div class="small strong mb8">依赖组件</div>
          <div class="row gap6 wrap">
            <span v-if="!selected.dependencies?.length" class="small muted">无依赖</span>
            <span v-for="d in selected.dependencies" :key="d" class="chip primary">{{ d }}</span>
          </div>
        </div>

        <div class="mt16">
          <div class="small strong mb8">引用配置</div>
          <pre class="code-block">{{ referenceConfig }}</pre>
        </div>

        <div class="row gap8 mt16">
          <a-button type="primary" style="flex: 1" @click="quote(selected)">
            <template #icon><icon-copy /></template>一键引用
          </a-button>
          <a-button v-if="selected.kind === '原子能力'" style="flex: 1" @click="openTest(selected)">
            <template #icon><icon-play-arrow /></template>调用测试
          </a-button>
        </div>
      </div>
    </a-drawer>

    <!-- 调用测试弹窗（由原子组件库迁入）：输入 JSON 入参 → 校验 → 模拟引擎返回与耗时 -->
    <a-modal
      v-model:visible="testVisible"
      :title="`调用测试 · ${testComponent?.name || ''}`"
      :width="640"
      :footer="false"
    >
      <div v-if="testComponent" class="test-body">
        <div class="notice info">
          <icon-info-circle />
          {{ testComponent.kind }} · {{ testComponent.category }} · 版本 {{ testComponent.version }}{{
            testComponent.engine ? ` · 引擎 ${testComponent.engine}` : ''
          }}{{ testComponent.p95 ? ` · P95 ${formatMs(testComponent.p95)}` : '' }}。当前为演示环境，不产生真实调用。
        </div>
        <div class="row between mb8">
          <b class="small">入参 JSON</b>
          <a-link @click="resetInput">恢复示例</a-link>
        </div>
        <a-textarea
          v-model="testInput"
          :rows="8"
          placeholder="请输入 JSON 入参"
          :style="{ fontFamily: 'JetBrains Mono, Consolas, monospace', fontSize: '12px' }"
        />
        <div class="row between mt12">
          <span class="small muted">请保持合法 JSON，字段名与组件契约一致</span>
          <a-button type="primary" :loading="running" @click="runTest">
            <template #icon><icon-play-arrow /></template>发送请求
          </a-button>
        </div>

        <template v-if="testResult">
          <a-divider />
          <div class="row between mb8">
            <b class="small">执行结果</b>
            <span class="chip success">耗时 {{ testCost }} ms</span>
          </div>
          <pre class="code-block">{{ testResult }}</pre>
        </template>
      </div>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 组件管理
 * 页面职责：统一承载通用组件与原子能力两类可复用单元，提供检索、详情、引用配置与调用测试。
 *           原「原子组件库」已并入本页，避免两个入口的功能重复。
 * 用户场景：开发者在搭建智能体或工作流前检索可复用能力，并用示例 JSON 验证输入契约与返回结构。
 * 数据来源：api.listComponents() 与 api.listAtoms() 并发读取，映射为统一的 UnifiedComponent 展示模型。
 * 关键交互：类型/分类两级筛选、卡片详情抽屉、一键引用、调用测试（校验 JSON → 模拟执行 → 展示耗时与结果）。
 * 一期边界：引用只产出配置文本、调用测试仅返回模拟响应，均不产生真实引擎调用或工作流写入。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import {
  IconApps,
  IconCheckCircle,
  IconClockCircle,
  IconCopy,
  IconInfoCircle,
  IconPlayArrow,
  IconThunderbolt,
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { ComponentItem, AtomComponent } from '@/types'

/** 统一展示模型：把两类组件的共有字段拉平，差异字段按需可选 */
interface UnifiedComponent {
  key: string
  id: string
  kind: '通用组件' | '原子能力'
  category: string
  version: string
  name: string
  description: string
  calls: number
  successRate: number
  status: string
  updatedAt?: string
  dependencies?: string[]
  engine?: string
  p95?: number
}

type KindFilter = '全部' | UnifiedComponent['kind']

const COMPONENT_CATEGORIES: ComponentItem['category'][] = [
  'RAG',
  '工具适配',
  'HITL',
  '安全脱敏',
  '多模态',
  '留痕审计',
]
const ATOM_CATEGORIES: AtomComponent['category'][] = ['知识问答', '内容生成', '审核检测', '数据分析']

// 两类组件合并后的全量清单；统计、筛选、详情均从该列表派生
const all = ref<UnifiedComponent[]>([])
const kind = ref<KindFilter>('全部')
const category = ref('全部')

/** 分类选项随类型切换；「全部」类型下不展示分类行，避免十一个分类挤在一起 */
const categories = computed(() => {
  if (kind.value === '通用组件') return COMPONENT_CATEGORIES
  if (kind.value === '原子能力') return ATOM_CATEGORIES
  return []
})

/** 先按类型收窄，再按分类过滤 */
const byKind = computed(() =>
  kind.value === '全部' ? all.value : all.value.filter((c) => c.kind === kind.value),
)
const filtered = computed(() =>
  category.value === '全部' ? byKind.value : byKind.value.filter((c) => c.category === category.value),
)

/** 切换类型时重置分类，防止沿用上一类型的分类导致结果为空 */
watch(kind, () => {
  category.value = '全部'
})

// 总调用量作为加权成功率的分母
const totalCalls = computed(() => all.value.reduce((sum, c) => sum + c.calls, 0))

/** 头部指标：状态按语义归并（已上架/可用、待上架/灰度），成功率按调用量加权 */
const metrics = computed(() => {
  const online = all.value.filter((c) => c.status === '已上架' || c.status === '可用').length
  const pending = all.value.filter((c) => c.status === '待上架' || c.status === '灰度').length
  const calls = totalCalls.value
  const avgSuccess = calls
    ? all.value.reduce((sum, c) => sum + c.calls * c.successRate, 0) / calls
    : 0
  return { online, pending, calls, avgSuccess: avgSuccess.toFixed(1) }
})

/** 当前类型下的分类计数 */
function countOf(c: string): number {
  return byKind.value.filter((item) => item.category === c).length
}

/** 分类配色：通用组件沿用能力域配色，原子能力四类用紫色系区分 */
function categoryClass(c: string): string {
  const map: Record<string, string> = {
    RAG: 'primary',
    工具适配: 'cyan',
    HITL: 'warning',
    安全脱敏: 'danger',
    多模态: 'purple',
    留痕审计: '',
  }
  return map[c] ?? ''
}

/** 状态配色：可用态成功色、评审/灰度态告警色、下线/维护态中性色 */
function statusClass(s: string): string {
  if (s === '已上架' || s === '可用') return 'success'
  if (s === '待上架' || s === '灰度') return 'warning'
  if (s === '已下架' || s === '维护中') return 'danger'
  return ''
}

/** 耗时格式化：超过 1 秒转成秒并保留一位小数 */
function formatMs(ms = 0): string {
  return ms >= 1000 ? `${(ms / 1000).toFixed(1)} s` : `${ms} ms`
}

/* ---------------- 详情与引用 ---------------- */
const detailVisible = ref(false)
const selected = ref<UnifiedComponent | null>(null)

const referenceConfig = computed(() => (selected.value ? buildReference(selected.value) : ''))

/** 生成引用配置：差异字段随类型加入，避免把运行指标带入节点配置 */
function buildReference(item: UnifiedComponent): string {
  const config: Record<string, unknown> = {
    componentId: item.id,
    name: item.name,
    version: item.version,
    kind: item.kind,
    category: item.category,
  }
  if (item.kind === '通用组件') config.dependencies = item.dependencies ?? []
  else {
    config.engine = item.engine
    config.p95 = item.p95
  }
  return JSON.stringify(config, null, 2)
}

function openDetail(item: UnifiedComponent) {
  selected.value = item
  detailVisible.value = true
}

/** 一键引用：复制 JSON 配置到剪贴板，供工作流节点或智能体配置粘贴使用 */
async function quote(item: UnifiedComponent) {
  const config = buildReference(item)
  try {
    await navigator.clipboard.writeText(config)
  } catch {
    // 非 HTTPS 或浏览器禁用剪贴板时静默降级，仍提示配置已生成
  }
  Message.success(`已复制「${item.name}」的引用配置，可粘贴到工作流节点中使用`)
}

/* ---------------- 调用测试 ---------------- */
const testVisible = ref(false)
const testComponent = ref<UnifiedComponent | null>(null)
const testInput = ref('')
const testResult = ref('')
const testCost = ref(0)
const running = ref(false)

/** 按分类内置合法示例入参；无专属示例的通用组件用兜底结构 */
function sampleInput(category: string): string {
  const samples: Record<string, unknown> = {
    知识问答: { question: '外部会议接待的费用标准是多少？', topK: 5, rerank: true },
    内容生成: { prompt: '为一季度经营分析会撰写 200 字会议纪要', maxTokens: 512, temperature: 0.3 },
    审核检测: { content: '请审核这段对外宣传文案是否包含绝对化用语', modalities: ['text'] },
    数据分析: { dataset: 'sales_2026_q1.xlsx', question: '按区域统计销售额并找出异常增长点' },
    RAG: { query: '请检索制度库中的接待标准', topK: 5 },
    工具适配: { tool: 'web_search', arguments: { query: '今日天气' } },
    HITL: { action: 'approve', operator: 'liudong', comment: '确认通过' },
    安全脱敏: { text: '联系人电话 13800138000', rules: ['phone'] },
    多模态: { image: 'demo.png', prompt: '描述图片内容' },
    留痕审计: { traceId: 'trace-demo', action: 'query' },
  }
  return JSON.stringify(samples[category] ?? { query: '示例输入', options: {} }, null, 2)
}

function openTest(item: UnifiedComponent) {
  testComponent.value = item
  testResult.value = ''
  testCost.value = 0
  testInput.value = sampleInput(item.category)
  testVisible.value = true
}

/** 恢复示例：仅重置入参，不清空已展示的执行结果，方便对比修改前后的返回 */
function resetInput() {
  if (testComponent.value) testInput.value = sampleInput(testComponent.value.category)
}

/** 构造演示响应：统一网关信封，再按分类返回贴近业务契约的 output */
function buildResult(item: UnifiedComponent, input: unknown): Record<string, unknown> {
  const data: Record<string, unknown> = {
    component: item.name,
    kind: item.kind,
    category: item.category,
    input,
  }
  if (item.engine) data.engine = item.engine
  switch (item.category) {
    case '知识问答':
      data.output = {
        answer: '根据《企业制度与流程库》第 3.2 节，外部会议接待需按标准执行并保留审批凭证。',
        citations: [
          { doc: '企业制度与流程库 / 第3.2节', score: 0.932 },
          { doc: '会议管理制度库 / 接待标准', score: 0.887 },
        ],
      }
      break
    case '内容生成':
      data.output = {
        content: '会议围绕一季度经营指标展开，明确了下阶段重点任务与责任人，并要求按月复盘。',
        tokens: 186,
        finishReason: 'stop',
      }
      break
    case '审核检测':
      data.output = {
        pass: true,
        riskLevel: '低',
        labels: [] as string[],
        suggestion: '未发现绝对化用语与敏感信息，可正常发布',
      }
      break
    case '数据分析':
      data.output = {
        summary: '共分析 128 行数据，华东区域同比增长 23.4%，为增长贡献最大的区域。',
        rows: 128,
        metrics: { total: 1286000, growth: 0.176 },
      }
      break
    default:
      data.output = { result: `「${item.name}」处理完成（模拟）`, items: [] }
  }
  return { code: 0, message: 'success', traceId: `trace-${Date.now()}`, data }
}

/** 发送测试：先做 JSON 语法校验，再模拟网关执行并回填结果与耗时 */
async function runTest() {
  const item = testComponent.value
  if (!item) return
  let parsed: unknown
  try {
    parsed = JSON.parse(testInput.value)
  } catch {
    Message.error('入参不是合法 JSON，请检查格式后重试')
    return
  }
  running.value = true
  testResult.value = ''
  // 固定等待 600ms 模拟网络往返，让加载态与真实网关行为接近
  await new Promise((resolve) => setTimeout(resolve, 600))
  testResult.value = JSON.stringify(buildResult(item, parsed), null, 2)
  // 以组件 P95 为基准上下浮动；通用组件无 P95 时用 300ms 兜底
  testCost.value = Math.round((item.p95 || 300) * (0.55 + Math.random() * 0.4))
  running.value = false
  Message.success(`「${item.name}」调用成功（模拟）`)
}

// 并发拉取两类组件并映射为统一模型；前缀避免两类 id 相同时 key 冲突
onMounted(async () => {
  const [components, atoms] = await Promise.all([api.listComponents(), api.listAtoms()])
  all.value = [
    ...components.map((c) => ({
      key: `c-${c.id}`,
      id: c.id,
      kind: '通用组件' as const,
      category: c.category,
      name: c.name,
      version: c.version,
      description: c.description,
      calls: c.calls,
      successRate: c.successRate,
      status: c.status,
      updatedAt: c.updatedAt,
      dependencies: c.dependencies,
    })),
    ...atoms.map((a) => ({
      key: `a-${a.id}`,
      id: a.id,
      kind: '原子能力' as const,
      category: a.category,
      name: a.name,
      version: a.version,
      description: a.description,
      calls: a.calls,
      successRate: a.successRate,
      status: a.status,
      engine: a.engine,
      p95: a.p95,
    })),
  ]
})
</script>

<style scoped>
.page-head .sub {
  font-size: 12px;
  color: var(--ink-3);
  margin: 4px 0 0;
}
.filter-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 12px 14px;
}
.filter-bar-sub {
  padding-top: 0;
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
.kind-chip {
  font-size: 10px;
  padding: 0 6px;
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
  border-color: var(--primary-3, #94bfff);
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
.engine-row {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-bottom: 10px;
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
  padding-left: 6px;
  padding-right: 6px;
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
  background: var(--fill-1);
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
.test-body {
  padding-bottom: 4px;
}
.code-block {
  margin: 0;
  padding: 12px 14px;
  border-radius: 8px;
  background: var(--fill-1);
  border: 1px solid var(--line-2);
  font-family: 'JetBrains Mono', Consolas, Monaco, monospace;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--ink-2);
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 300px;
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
