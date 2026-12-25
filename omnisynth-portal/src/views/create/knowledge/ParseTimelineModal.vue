<template>
  <!-- 解析详情弹窗（T-KB-15）：阶段时间线、失败原因、疑似卡住提示与停止 / 重试入口 -->
  <a-modal
    :visible="visible"
    :width="600"
    :footer="false"
    :body-style="{ maxHeight: '70vh', overflowY: 'auto' }"
    @cancel="close"
  >
    <template #title>
      <span>解析详情<span class="muted small"> · {{ job?.fileName || fileName || '' }}</span></span>
    </template>
    <a-spin :loading="loading" style="width: 100%">
      <div v-if="job" class="timeline-wrap">
        <!-- 概览：派生状态 + 总耗时 + 切片进度 -->
        <div class="row between">
          <span class="chip" :class="statusClass">{{ statusLabel }}</span>
          <span class="small muted">
            总耗时 {{ formatCost(job.costMs) }} · 进度 {{ job.progress }}%
            <template v-if="job.stageLog?.length"> · {{ job.stageLog.length }} 个阶段</template>
          </span>
        </div>

        <!-- 疑似卡住（处理中超过 20 分钟无阶段进展） -->
        <div v-if="job.stalled" class="alert-card danger mt8">
          <div>
            <b>疑似卡住</b>：文档处理中超过 20 分钟没有任何阶段进展。
            <div class="small muted mt4">可先停止解析，再点击重试重新提交。</div>
          </div>
          <a-button size="small" status="danger" :loading="acting" @click="stop">停止解析</a-button>
        </div>

        <!-- 失败原因：定位出错阶段与可读错误，支持直接重试 -->
        <div v-if="job.status === '失败'" class="alert-card danger mt8">
          <div>
            <b>解析失败</b>
            <div class="small mt4">{{ job.errorMessage || '未知错误' }}</div>
          </div>
          <a-button v-if="job.retryable" size="small" type="primary" :loading="acting" @click="retry">
            重试解析
          </a-button>
        </div>

        <!-- 进行中：提供停止入口（不破坏既有切片） -->
        <div v-if="running" class="alert-card mt8">
          <span class="small muted">
            {{ job.queued ? '任务排队中，等待 Worker 认领' : '解析进行中，可随时停止（不会删除已有切片）' }}
          </span>
          <a-button size="small" :loading="acting" @click="stop">停止解析</a-button>
        </div>

        <!-- 阶段时间线：受理 → 解析 → 切分 → 向量化 → 完成 -->
        <div class="timeline mt12">
          <div v-if="!entries.length" class="small muted">
            无阶段明细（历史文档或尚未开始解析）
          </div>
          <div v-for="(entry, idx) in entries" :key="`${entry.stage}-${idx}`" class="stage-row">
            <div class="stage-dot" :class="entry.status">
              <span v-if="entry.status === 'done'">✓</span>
              <span v-else-if="entry.status === 'failed'">✕</span>
              <span v-else class="pulse"></span>
            </div>
            <div class="stage-main">
              <div class="row between">
                <b>{{ entry.stage }}</b>
                <span class="small muted">
                  {{ entry.status === 'running' ? '进行中…' : formatCost(entry.costMs) }}
                </span>
              </div>
              <div class="small muted">
                {{ formatTime(entry.startedAt) }}
                <template v-if="entry.endedAt"> → {{ formatTime(entry.endedAt) }}</template>
              </div>
              <div v-if="entry.message" class="small stage-msg" :class="{ 'error-text': entry.status === 'failed' }">
                {{ entry.message }}
              </div>
            </div>
          </div>
        </div>

        <div class="row between mt12">
          <span class="small muted">文档状态：{{ job.status }} · 最近更新 {{ job.updatedAt || '—' }}</span>
          <div class="row gap8">
            <a-button size="small" @click="load()">刷新</a-button>
            <a-button size="small" type="primary" @click="close">关闭</a-button>
          </div>
        </div>
      </div>
      <div v-else-if="!loading" class="small muted">暂无解析详情</div>
    </a-spin>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 解析详情弹窗（T-KB-15）
 * - 打开时拉取单文档解析详情（任意状态均返回时间线）；
 * - 文档仍在排队 / 处理中时每 2 秒刷新一次，结束后自动停止轮询；
 * - 停止解析置失败可重试，重试后重新进入轮询。
 */
import { computed, onUnmounted, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { runtime } from '@/api/runtime'
import type { KnowledgeParseJob, KnowledgeStageEntry } from '@/types'
import { docStatusClass } from './shared'

const props = defineProps<{
  visible: boolean
  kbId: string
  docId: string
  fileName?: string
}>()

const emit = defineEmits<{ close: []; changed: [] }>()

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
.stage-msg {
  margin-top: 2px;
  color: var(--ink-2, #4e5969);
  word-break: break-all;
}
.error-text {
  color: #f53f3f;
}
</style>
