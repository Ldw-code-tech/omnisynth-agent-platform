<template>
  <!-- 上传任务面板（T-KB-16 / 原型视图②）：右下角常驻，展示多文件上传进度与解析状态，支持取消 / 重试 -->
  <div v-if="state.items.length" class="upload-panel">
    <div class="panel-head" @click="state.panelOpen = !state.panelOpen">
      <div class="head-main">
        <b>上传任务（{{ counts.done }}/{{ state.items.length }} 已完成）</b>
        <span class="small muted head-sub">
          可检索 {{ counts.done }} · 处理中 {{ counts.active }} · 失败 {{ counts.failed }} · 已取消 {{ counts.cancelled }}
        </span>
      </div>
      <span class="small muted">{{ state.panelOpen ? '▾' : '▸' }}</span>
    </div>
    <div v-if="state.panelOpen" class="panel-body">
      <div v-for="item in state.items" :key="item.localId" class="task-item">
        <div class="row between">
          <b class="task-name" :title="item.fileName">{{ item.fileName }}</b>
          <span class="chip" :class="phaseClass(item.phase)">{{ phaseLabel(item) }}</span>
        </div>
        <div class="row between small task-meta">
          <span class="task-desc" :class="{ 'error-text': item.phase === 'failed' }">
            {{ metaText(item) }}
          </span>
          <span v-if="item.fileSize" class="muted task-size">{{ formatBytes(item.fileSize) }}</span>
        </div>
        <div v-if="item.phase === 'done'" class="bar thin mt8 success">
          <i style="width: 100%"></i>
        </div>
        <div
          v-else-if="item.phase === 'uploading' || item.phase === 'waiting'"
          class="bar thin mt8"
        >
          <i :style="{ width: `${item.percent}%` }"></i>
        </div>
        <div v-else-if="item.phase === 'processing'" class="bar thin mt8">
          <i :style="{ width: `${Math.max(8, item.percent || 0)}%` }"></i>
        </div>
        <div class="task-acts">
          <a-link
            v-if="item.phase === 'waiting' || item.phase === 'uploading' || item.phase === 'processing'"
            class="small"
            @click="cancel(item)"
          >
            {{ item.phase === 'processing' ? '取消解析' : '取消' }}
          </a-link>
          <a-link
            v-if="item.phase === 'failed' || item.phase === 'cancelled'"
            class="small"
            @click="retry(item)"
          >
            重试
          </a-link>
          <a-link
            v-if="item.phase === 'done' && item.docId"
            class="small"
            @click="emit('openDocs', item.kbId)"
          >
            查看文档
          </a-link>
          <a-link
            v-if="item.phase === 'done' || item.phase === 'failed' || item.phase === 'cancelled'"
            class="small"
            @click="removeItem(item.localId)"
          >
            移除
          </a-link>
        </div>
      </div>
    </div>
    <div v-if="state.panelOpen" class="panel-foot">
      <a-link class="small" @click="clearFinished">清除已完成</a-link>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 上传任务面板（T-KB-16 原型还原）
 * 数据来自模块级上传队列（uploadTasks.ts）：抽屉入队后这里即时可见，
 * 刷新页面由页面挂载时 syncFromServer 从后端任务列表恢复未完成任务。
 * 头部展示「已完成 / 总数」与四类计数；任务项展示字节进度、文件大小与状态说明。
 */
import { computed } from 'vue'
import type { UploadTaskItem } from './uploadTasks'
import { useUploadTasks } from './uploadTasks'
import { formatBytes } from './shared'

const emit = defineEmits<{ openDocs: [kbId: string] }>()

const { state, cancel, retry, clearFinished, removeItem } = useUploadTasks()

/** 汇总计数：与面板标题口径一致，四类始终展示 */
const counts = computed(() => ({
  done: state.items.filter(item => item.phase === 'done').length,
  active: state.items.filter(item =>
    item.phase === 'waiting' || item.phase === 'uploading' || item.phase === 'processing').length,
  failed: state.items.filter(item => item.phase === 'failed').length,
  cancelled: state.items.filter(item => item.phase === 'cancelled').length
}))

/** 状态文案：上传中带百分比，解析中直接展示后端进度说明 */
function phaseLabel(item: UploadTaskItem): string {
  switch (item.phase) {
    case 'waiting':
      return '排队中'
    case 'uploading':
      return `上传中 ${item.percent}%`
    case 'processing':
      return item.message || '解析中'
    case 'done':
      return '可检索'
    case 'failed':
      return '失败'
    default:
      return '已取消'
  }
}

function phaseClass(phase: UploadTaskItem['phase']): string {
  if (phase === 'done') return 'success'
  if (phase === 'failed') return 'danger'
  if (phase === 'cancelled') return ''
  return 'warning'
}

/** 已上传字节：按百分比折算，展示「已传 / 总大小」 */
function uploadedBytes(item: UploadTaskItem): number {
  return Math.round(((item.fileSize || 0) * (item.percent || 0)) / 100)
}

/** 任务说明：与原型一致，区分等待上传、字节进度、排队解析、后台解析与失败原因 */
function metaText(item: UploadTaskItem): string {
  switch (item.phase) {
    case 'waiting':
      return '等待上传（并发上限 3 个）'
    case 'uploading':
      return `上传中 ${formatBytes(uploadedBytes(item))} / ${formatBytes(item.fileSize)}（${item.percent}%）`
    case 'processing':
      if (item.message === '排队中') return '等待解析队列空闲'
      return '上传完成 · 后台解析中（可关闭页面）'
    case 'done':
      return '上传完成 · 可检索'
    case 'failed':
      return `失败：${item.error || '解析失败，可重试'}`
    default:
      return item.message || '已取消'
  }
}
</script>

<style scoped>
.upload-panel {
  position: fixed;
  right: 20px;
  bottom: 20px;
  width: 360px;
  max-width: calc(100vw - 40px);
  background: var(--color-bg-2, #fff);
  border: 1px solid var(--line-2, #e5e6eb);
  border-radius: 10px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.12);
  z-index: 1200;
  overflow: hidden;
}
.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 12px;
  cursor: pointer;
  background: var(--fill-1, #f7f8fa);
  border-bottom: 1px solid var(--line-2, #e5e6eb);
  user-select: none;
}
.head-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.head-main b {
  font-size: 12.5px;
}
.head-sub {
  font-size: 11px;
}
.panel-body {
  max-height: 320px;
  overflow-y: auto;
  padding: 8px 12px;
}
.task-item {
  border-bottom: 1px dashed var(--line-2, #e5e6eb);
  padding: 8px 0;
}
.task-item:last-child {
  border-bottom: none;
}
.task-name {
  font-size: 12.5px;
  max-width: 210px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.task-meta {
  margin-top: 2px;
  gap: 8px;
  align-items: flex-start;
  font-size: 11.5px;
}
.task-desc {
  flex: 1;
  min-width: 0;
  color: var(--ink-3, var(--ink-2, #86909c));
  word-break: break-all;
}
.task-size {
  flex: none;
  white-space: nowrap;
}
.task-acts {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 4px;
}
.panel-foot {
  display: flex;
  justify-content: flex-end;
  padding: 6px 12px 10px;
  border-top: 1px solid var(--line-2, #e5e6eb);
}
.error-text {
  color: #f53f3f;
}
.muted {
  color: var(--ink-3, var(--ink-2, #86909c));
}
.bar.thin {
  height: 4px;
}
.bar.thin.success i {
  background: #00b42a;
}
</style>
