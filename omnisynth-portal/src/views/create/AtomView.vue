<template>
  <div class="atoms">
    <div class="page-head">
      <div>
        <h1>原子组件库</h1>
        <div class="desc">
          最小可复用能力单元 · 按四类分组提供调用测试，帮助开发者快速验证输入输出
        </div>
      </div>
      <div class="acts">
        <span class="chip primary">共 {{ atoms.length }} 个原子组件</span>
      </div>
    </div>

    <div class="notice info">
      <icon-info-circle />
      原子组件只做单一职责：知识问答负责检索与引用，内容生成负责文本/多模态产出，审核检测负责风险识别，数据分析负责计算与报告。
    </div>

    <a-tabs v-model:active-key="activeCategory" type="rounded" size="large" class="cat-tabs">
      <a-tab-pane v-for="c in CATEGORIES" :key="c" :title="`${c} · ${atomsOf(c).length}`">
        <div v-if="!atomsOf(c).length" class="panel empty-box">该分类下暂无原子组件</div>
        <div v-else class="atom-grid">
          <div v-for="a in atomsOf(c)" :key="a.id" class="panel atom-card">
            <div class="row between">
              <span class="chip" :class="statusClass(a.status)"
                ><span class="dot"></span>{{ a.status }}</span
              >
              <span class="mono small muted">{{ a.version }}</span>
            </div>
            <div class="atom-name">{{ a.name }}</div>
            <div class="atom-engine">{{ a.engine }}</div>
            <p class="atom-desc">{{ a.description }}</p>
            <div class="atom-metrics">
              <div>
                <span>P95</span><b class="mono">{{ formatMs(a.p95) }}</b>
              </div>
              <div>
                <span>调用量</span><b class="mono">{{ a.calls.toLocaleString() }}</b>
              </div>
              <div>
                <span>成功率</span><b class="mono">{{ a.successRate }}%</b>
              </div>
            </div>
            <a-button type="primary" size="small" long @click="openTest(a.id)">
              <template #icon><icon-play-arrow /></template>调用测试
            </a-button>
          </div>
        </div>
      </a-tab-pane>
    </a-tabs>

    <!-- 调用测试：输入 JSON 入参，模拟引擎返回 JSON 结果与耗时 -->
    <a-modal
      v-model:visible="testVisible"
      :title="`调用测试 · ${testAtom?.name || ''}`"
      :width="640"
      :footer="false"
    >
      <div v-if="testAtom" class="test-body">
        <div class="notice info">
          <icon-info-circle />
          引擎 {{ testAtom.engine }} · 版本 {{ testAtom.version }} · P95
          {{ formatMs(testAtom.p95) }}。当前为演示环境，不产生真实调用。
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
 * 原子组件库
 * 用户场景：开发者在编排前先验证原子能力是否满足需求，用一组示例 JSON 入参测试返回结构；
 * 平台运营可按四类盘点能力覆盖度与稳定性（P95 / 成功率）。
 * 开发逻辑：数据来自 api.listAtoms；分类用 Tabs 切换并在前端分组；
 * 调用测试校验 JSON 后按组件类别生成模拟响应，耗时参考组件 P95。
 */
import { onMounted, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconInfoCircle, IconPlayArrow } from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { AtomComponent } from '@/types'

const CATEGORIES: AtomComponent['category'][] = ['知识问答', '内容生成', '审核检测', '数据分析']

const atoms = ref<AtomComponent[]>([])
const activeCategory = ref<string | number>('知识问答')

function atomsOf(category: AtomComponent['category']): AtomComponent[] {
  return atoms.value.filter((a) => a.category === category)
}

function statusClass(s: AtomComponent['status']): string {
  return s === '可用' ? 'success' : s === '灰度' ? 'warning' : ''
}

function formatMs(ms: number): string {
  return ms >= 1000 ? `${(ms / 1000).toFixed(1)} s` : `${ms} ms`
}

/* ---------------- 调用测试 ---------------- */
const testVisible = ref(false)
const testAtom = ref<AtomComponent | null>(null)
const testInput = ref('')
const testResult = ref('')
const testCost = ref(0)
const running = ref(false)

function sampleInput(category: AtomComponent['category']): string {
  const samples: Record<AtomComponent['category'], Record<string, unknown>> = {
    知识问答: { question: '外部会议接待的费用标准是多少？', topK: 5, rerank: true },
    内容生成: { prompt: '为一季度经营分析会撰写 200 字会议纪要', maxTokens: 512, temperature: 0.3 },
    审核检测: { content: '请审核这段对外宣传文案是否包含绝对化用语', modalities: ['text'] },
    数据分析: { dataset: 'sales_2026_q1.xlsx', question: '按区域统计销售额并找出异常增长点' },
  }
  return JSON.stringify(samples[category], null, 2)
}

function openTest(id: string) {
  const atom = atoms.value.find((a) => a.id === id) ?? null
  testAtom.value = atom
  testResult.value = ''
  testCost.value = 0
  testInput.value = atom ? sampleInput(atom.category) : ''
  testVisible.value = true
}

function resetInput() {
  if (testAtom.value) testInput.value = sampleInput(testAtom.value.category)
}

function buildResult(atom: AtomComponent, input: unknown): Record<string, unknown> {
  const data: Record<string, unknown> = {
    atom: atom.name,
    engine: atom.engine,
    category: atom.category,
    input,
  }
  switch (atom.category) {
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
  }
  return { code: 0, message: 'success', traceId: `trace-${Date.now()}`, data }
}

async function runTest() {
  const atom = testAtom.value
  if (!atom) return
  let parsed: unknown
  try {
    parsed = JSON.parse(testInput.value)
  } catch {
    Message.error('入参不是合法 JSON，请检查格式后重试')
    return
  }
  running.value = true
  testResult.value = ''
  // 以组件 P95 为基准模拟耗时，便于感知不同能力的性能差异
  await new Promise((resolve) => setTimeout(resolve, 600))
  testResult.value = JSON.stringify(buildResult(atom, parsed), null, 2)
  testCost.value = Math.round(atom.p95 * (0.55 + Math.random() * 0.4))
  running.value = false
  Message.success(`「${atom.name}」调用成功（模拟）`)
}

onMounted(async () => {
  atoms.value = await api.listAtoms()
})
</script>

<style scoped>
.cat-tabs :deep(.arco-tabs-header) {
  margin-bottom: 14px;
}
.atom-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.atom-card {
  padding: 15px 16px;
  display: flex;
  flex-direction: column;
  transition: 0.18s;
}
.atom-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09);
  border-color: #b9d3ff;
}
.atom-name {
  font-size: 15px;
  font-weight: 600;
  margin-top: 10px;
}
.atom-engine {
  font-size: 11px;
  color: var(--ink-3);
  margin-top: 3px;
}
.atom-desc {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.65;
  margin: 9px 0 12px;
  min-height: 39px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.atom-metrics {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  border-top: 1px solid var(--line-2);
  padding-top: 10px;
  margin-bottom: 12px;
}
.atom-metrics div {
  text-align: center;
}
.atom-metrics span {
  display: block;
  font-size: 10.5px;
  color: var(--ink-3);
}
.atom-metrics b {
  font-size: 12.5px;
  margin-top: 2px;
  display: block;
}
.test-body {
  padding-bottom: 4px;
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
  max-height: 300px;
  overflow: auto;
}
@media (max-width: 1200px) {
  .atom-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 760px) {
  .atom-grid {
    grid-template-columns: 1fr;
  }
}
</style>
