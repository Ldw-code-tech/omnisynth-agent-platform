<template>
  <!-- 解析详情弹窗（T-KB-15 / 原型视图①）：汇总卡 + 固定五步时间线 + 失败/卡住提示 + 停止/重试 -->
  <a-modal
    :visible="visible"
    :width="640"
    :footer="false"
    :body-style="{ maxHeight: '74vh', overflowY: 'auto' }"
    @cancel="close"
  >
    <template #title>
      <span>解析详情<span class="muted small"> · {{ job?.fileName || fileName || '' }}</span></span>
    </template>
    <a-spin :loading="loading" style="width: 100%">
      <div v-if="job" class="timeline-wrap">
        <!-- 概览：派生状态 + 摘要行 -->
        <div class="row between">
          <span class="chip" :class="statusClass">{{ statusLabel }}</span>
          <span class="small muted">
            耗时 {{ formatCost(job.costMs) }} · 尝试 {{ job.attempts ? `${job.attempts} 次` : '—' }} ·
            状态：{{ job.status }}
          </span>
        </div>

        <!-- 汇总卡：总耗时 / 尝试次数 / 当前阶段 / 状态 -->
        <div class="summary-grid mt10">
          <div class="summary-card">
            <div class="k">总耗时</div>
            <div class="v">{{ formatCost(job.costMs) }}</div>
          </div>
          <div class="summary-card">
            <div class="k">尝试次数</div>
            <div class="v">{{ attemptText }}</div>
          </div>
          <div class="summary-card">
            <div class="k">当前阶段</div>
            <div class="v stage-v">{{ currentStageText }}</div>
          </div>
          <div class="summary-card">
            <div class="k">状态</div>
            <div class="v">{{ statusLabel }}</div>
          </div>
        </div>

        <!-- 疑似卡住：处理中超过阈值分钟无阶段进展 -->
        <div v-if="job.stalled" class="alert-card warn mt10">
          <div>
            <b>疑似卡住</b>
            <div class="small mt4">
              文档处理中超过 20 分钟没有任何阶段进展，停在「{{ currentStageText }}」阶段。
            </div>
            <div class="small muted mt4">可先停止解析，再点击重试重新提交。</div>
          </div>
          <a-button size="small" status="danger" :loading="acting" @click="stop">停止解析</a-button>
        </div>

        <!-- 失败原因：标明出错阶段与可读错误，支持直接重试 -->
        <div v-if="job.status === '失败'" class="alert-card danger mt10">
          <div>
            <b>「{{ failStageLabel }}」阶段失败</b>
            <div class="small mt4">{{ job.errorMessage || '未知错误' }}</div>
          </div>
          <a-button v-if="job.retryable" size="small" type="primary" :loading="acting" @click="retry">
            重试解析
          </a-button>
        </div>

        <!-- 进行中（非卡住）：排队与停止说明 -->
        <div v-else-if="running" class="alert-card mt10">
          <div>
            <b>{{ job.queued ? '任务排队中' : '解析进行中' }}</b>
            <div class="small muted mt4">
              {{ job.queued ? '等待 Worker 认领，尚未开始解析。' : '可随时停止解析，不会删除已有切片。' }}
            </div>
          </div>
          <a-button v-if="!job.queued" size="small" status="danger" :loading="acting" @click="stop">
            停止解析
          </a-button>
        </div>

        <!-- 历史数据（无阶段明细）：已完成按最终状态展示，失败仅展示错误 -->
        <div v-if="!entries.length" class="alert-card mt10">
          <div class="small muted">
            {{
              job.status === '已完成'
                ? '该文档为历史数据，解析时未记录阶段明细，以下按最终状态展示。'
                : '该文档为历史数据，解析时未记录阶段明细，仅展示最终状态与错误信息。'
            }}
          </div>
        </div>

        <!-- 阶段时间线：受理上传 → 解析正文 → 切分切片 → 生成向量 → 完成入库（未执行阶段显示占位） -->
        <div v-if="steps.length" class="timeline mt12">
          <div v-for="(row, idx) in steps" :key="row.key" class="stage-row" :class="row.status">
            <div class="stage-dot" :class="row.status">
              <span v-if="row.status === 'done'">✓</span>
              <span v-else-if="row.status === 'failed'">✕</span>
              <span v-else-if="row.status === 'running'" class="pulse"></span>
              <span v-else class="stage-idx">{{ idx + 1 }}</span>
            </div>
            <div class="stage-main">
              <div class="row between">
                <div class="row gap8">
                  <b>{{ row.label }}</b>
                  <span class="chip" :class="stepChipClass(row.status)">{{ stepStatusLabel(row.status) }}</span>
                </div>
                <span class="small muted">
                  {{
                    row.status === 'pending'
                      ? '—'
                      : row.status === 'running'
                        ? '进行中…'
                        : row.costMs
                          ? formatCost(row.costMs)
                          : '—'
                  }}
                </span>
              </div>
              <div class="small muted">
                <template v-if="row.status === 'pending'">未开始</template>
                <template v-else>
                  {{ formatTime(row.startedAt) }}
                  <template v-if="row.endedAt"> → {{ formatTime(row.endedAt) }}</template>
                </template>
              </div>
              <div
                v-if="row.message"
                class="small stage-msg"
                :class="{ 'error-text': row.status === 'failed' }"
              >
                {{ row.message }}
              </div>
            </div>
          </div>
        </div>

        <!-- 底部说明与操作 -->
        <div class="timeline-foot mt12">
          <div class="small muted foot-tip">{{ footerTip }}</div>
          <div class="row gap8">
            <a-button size="small" :loading="loading" @click="load()">刷新</a-button>
            <a-button size="small" @click="close">关闭</a-button>
          </div>
        </div>
      </div>
      <div v-else-if="!loading" class="small muted">暂无解析详情</div>
    </a-spin>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 解析详情弹窗（T-KB-15 原型还原）
 * - 打开时拉取单文档解析详情（任意状态均返回时间线）；
 * - 固定展示「受理上传 / 解析正文 / 切分切片 / 生成向量 / 完成入库」五步，未执行阶段显示「未开始」占位；
 * - 文档仍在排队 / 处理中时每 2 秒刷新一次，结束后自动停止轮询；
 * - 停止解析置失败可重试，重试后重新进入轮询。
 */
import { computed, onUnmounted, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { runtime } from '@/api/runtime'
import type { KnowledgeParseJob, KnowledgeStageEntry } from '@/types'
import { docStatusClass, stageLabel } from './shared'

const props = defineProps<{
  visible: boolean
  kbId: string
  docId: string
  fileName?: string
}>()

const emit = defineEmits<{ close: []; changed: [] }>()

/** 固定五步：与后端 KnowledgeStageLog 的阶段名一一对应 */
const STEPS = ['受理', '解析', '切分', '向量化', '完成']

type StepStatus = 'done' | 'running' | 'failed' | 'pending'

interface StepRow {
  key: string
  stage: string
  label: string
  status: StepStatus
  costMs?: number
  startedAt?: string
  endedAt?: string
  message?: string
}

const job = ref<KnowledgeParseJob | null>(null)
const loading = ref(false)
const acting = ref(false)
let pollTimer: number | null = null

const entries = computed<KnowledgeStageEntry[]>(() => job.value?.stageLog ?? [])
const running = computed(() =>
  job.value?.status === '待处理' || job.value?.status === '处理中')

/** 派生状态文案：疑似卡住优先于原状态展示 */
const statusLabel = computed(() => {
  if (!job.value) return ''
  if (job.value.stalled) return '疑似卡住'
  if (job.value.queued) return '排队中'
  return job.value.status
})

const statusClass = computed(() => {
  if (!job.value) return ''
  if (job.value.stalled) return 'danger'
  if (job.value.queued) return 'warning'
  return docStatusClass(job.value.status)
})

/** 尝试次数：无任务记录时展示占位 */
const attemptText = computed(() => {
  const attempts = job.value?.attempts ?? 0
  const maxAttempts = job.value?.maxAttempts ?? 0
  if (!attempts && !maxAttempts) return '—'
  return maxAttempts ? `${attempts} / ${maxAttempts}` : `${attempts}`
})

/**
 * 阶段行：固定五步 + 额外阶段（如「停止」）；
 * 同阶段重复记录取最后一条，未执行阶段以「未开始」占位。
 */
const steps = computed<StepRow[]>(() => {
  // 历史文档无阶段明细：已完成按最终状态五步全「完成」展示，失败仅展示错误卡片
  if (!entries.value.length) {
    if (job.value?.status !== '已完成') return []
    return STEPS.map(stage => ({
      key: stage,
      stage,
      label: stageLabel(stage),
      status: 'done' as StepStatus
    }))
  }
  const map = new Map<string, KnowledgeStageEntry>()
  for (const entry of entries.value) map.set(entry.stage, entry)
  const rows: StepRow[] = STEPS.map(stage => {
    const entry = map.get(stage)
    if (!entry) {
      return {
        key: stage,
        stage,
        label: stageLabel(stage),
        status: 'pending',
        message: job.value?.queued ? '等待 Worker 认领' : undefined
      }
    }
    return {
      key: stage,
      stage,
      label: stageLabel(stage),
      status: entry.status as StepStatus,
      costMs: entry.costMs,
      startedAt: entry.startedAt,
      endedAt: entry.endedAt,
      message: entry.message
    }
  })
  for (const entry of entries.value) {
    if (STEPS.includes(entry.stage)) continue
    rows.push({
      key: `${entry.stage}-${entry.startedAt ?? ''}`,
      stage: entry.stage,
      label: stageLabel(entry.stage),
      status: entry.status as StepStatus,
      costMs: entry.costMs,
      startedAt: entry.startedAt,
      endedAt: entry.endedAt,
      message: entry.message
    })
  }
  return rows
})

/** 出错阶段：取最后一个失败阶段，缺失时回退状态推导 */
const failStageLabel = computed(() => {
  const failed = [...steps.value].reverse().find(row => row.status === 'failed')
  return failed?.label || '解析'
})

/** 当前阶段：失败取出错阶段、进行中取运行阶段、完成取最后一个已记录阶段 */
const currentStageText = computed(() => {
  const started = steps.value.filter(row => row.status !== 'pending')
  const failed = [...started].reverse().find(row => row.status === 'failed')
  if (failed) return failed.label
  const active = started.find(row => row.status === 'running')
  if (active) return active.label
  const last = started[started.length - 1]
  return last ? last.label : stageLabel(job.value?.stage)
})

/** 底部说明：按当前状态给出下一步指引 */
const footerTip = computed(() => {
  if (!job.value) return ''
  if (job.value.status === '失败') return '重试会重新解析原始文件，已入库切片不受影响。'
  if (job.value.stalled) return '可先停止解析，再点击重试重新提交；停止不会删除已有切片。'
  if (running.value) return '停止解析会终止任务并保留已有切片，稍后可重新提交重试。'
  if (job.value.status === '已完成') return '解析已完成，可对切片继续做分块编辑或重建索引。'
  return `文档状态：${job.value.status} · 最近更新 ${job.value.updatedAt || '—'}`
})

function stepStatusLabel(status: StepStatus): string {
  if (status === 'done') return '完成'
  if (status === 'running') return '进行中'
  if (status === 'failed') return '失败'
  return '未开始'
}

function stepChipClass(status: StepStatus): string {
  if (status === 'done') return 'success'
  if (status === 'running') return 'warning'
  if (status === 'failed') return 'danger'
  return ''
}

function formatCost(ms: number): string {
  if (!ms || ms < 0) return '0 ms'
  if (ms < 1000) return `${ms} ms`
  if (ms < 60000) return `${(ms / 1000).toFixed(1)} s`
  return `${Math.floor(ms / 60000)} 分 ${Math.round((ms % 60000) / 1000)} 秒`
}

function formatTime(value?: string): string {
  if (!value) return '—'
  return value.length >= 19 ? value.slice(11, 19) : value
}

function stopPolling() {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

function ensurePolling() {
  if (!running.value) {
    stopPolling()
    return
  }
  if (pollTimer !== null) return
  pollTimer = window.setInterval(() => {
    void load(true)
  }, 2000)
}

/** 拉取解析详情：silent=true 用于轮询，不显示加载骨架 */
async function load(silent = false) {
  if (!props.kbId || !props.docId) return
  if (!silent) loading.value = true
  try {
    job.value = await runtime.getKnowledgeParseJob(props.kbId, props.docId)
    ensurePolling()
  } catch (e) {
    if (!silent) {
      Message.error((e as Error).message || '解析详情加载失败')
      job.value = null
    }
  } finally {
    if (!silent) loading.value = false
  }
}

async function stop() {
  acting.value = true
  try {
    job.value = await runtime.stopKnowledgeParse(props.kbId, props.docId)
    Message.success('已停止解析，可重新提交重试')
    stopPolling()
    emit('changed')
  } catch (e) {
    Message.error((e as Error).message || '停止解析失败')
  } finally {
    acting.value = false
  }
}

async function retry() {
  acting.value = true
  try {
    await runtime.retryKnowledgeDoc(props.kbId, props.docId)
    Message.success('已重新提交解析')
    emit('changed')
    await load(true)
    ensurePolling()
  } catch (e) {
    Message.error((e as Error).message || '重试失败')
  } finally {
    acting.value = false
  }
}

function close() {
  stopPolling()
  emit('close')
}

watch(
  () => [props.visible, props.docId] as const,
  ([shown]) => {
    if (!shown) {
      stopPolling()
      return
    }
    job.value = null
    void load()
  },
  { immediate: true }
)

onUnmounted(stopPolling)
</script>

<style scoped>
.timeline-wrap {
  padding-bottom: 4px;
}
.summary-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
}
.summary-card {
  border: 1px solid var(--line-2, #e5e6eb);
  background: var(--fill-1, #f7f8fa);
  border-radius: 8px;
  padding: 8px 10px;
  min-width: 0;
}
.summary-card .k {
  font-size: 11.5px;
  color: var(--ink-3, var(--ink-2, #86909c));
}
.summary-card .v {
  font-size: 15px;
  font-weight: 600;
  margin-top: 2px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.summary-card .v.stage-v {
  font-size: 13px;
}
.alert-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  border: 1px solid var(--line-2, #e5e6eb);
  background: var(--fill-1, #f7f8fa);
  border-radius: 8px;
  padding: 10px 12px;
}
.alert-card.danger {
  border-color: #f53f3f55;
  background: #fff3f3;
}
.alert-card.warn {
  border-color: #ff7d0055;
  background: #fff7e8;
}
.timeline {
  border-left: 2px solid var(--line-2, #e5e6eb);
  margin-left: 8px;
  padding-left: 16px;
}
.stage-row {
  display: flex;
  gap: 10px;
  position: relative;
  padding: 8px 0;
}
.stage-dot {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  color: #fff;
  margin-left: -26px;
  flex: none;
  background: #c9cdd4;
}
.stage-dot.done {
  background: #00b42a;
}
.stage-dot.failed {
  background: #f53f3f;
}
.stage-dot.running {
  background: #ff7d00;
}
.stage-dot.pending {
  background: #e5e6eb;
  color: #86909c;
}
.stage-idx {
  font-size: 10px;
  font-weight: 600;
}
.pulse {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #fff;
  animation: pulse 1s infinite ease-in-out;
}
@keyframes pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.3;
  }
}
.stage-main {
  flex: 1;
  min-width: 0;
}
.stage-row.pending .stage-main b {
  color: var(--ink-3, #86909c);
  font-weight: 500;
}
.stage-msg {
  margin-top: 2px;
  color: var(--ink-2, #4e5969);
  word-break: break-all;
}
.error-text {
  color: #f53f3f;
}
.timeline-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  border-top: 1px dashed var(--line-2, #e5e6eb);
  padding-top: 10px;
}
.foot-tip {
  flex: 1;
  min-width: 0;
}
@media (max-width: 640px) {
  .summary-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}
</style>
