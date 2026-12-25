<template>
  <!-- 上传任务面板（T-KB-16）：右下角常驻，展示多文件上传进度与解析状态，支持取消 / 重试 -->
  <div v-if="state.items.length" class="upload-panel">
    <div class="panel-head" @click="state.panelOpen = !state.panelOpen">
      <div class="row gap8">
        <b>上传任务</b>
        <span class="small muted">
          可检索 {{ counts.done }} · 处理中 {{ counts.active }} · 失败 {{ counts.failed }}
          <template v-if="counts.cancelled"> · 已取消 {{ counts.cancelled }}</template>
        </span>
      </div>
      <span class="small muted">{{ state.panelOpen ? '收起' : '展开' }}</span>
    </div>
    <div v-if="state.panelOpen" class="panel-body">
      <div v-for="item in state.items" :key="item.localId" class="task-item">
        <div class="row between">
          <b class="task-name" :title="item.fileName">{{ item.fileName }}</b>
          <span class="chip" :class="phaseClass(item.phase)">{{ phaseLabel(item) }}</span>
        </div>
        <div class="small muted">
          {{ item.kbName }}<template v-if="item.message"> · {{ item.message }}</template>
        </div>
        <div
          v-if="item.phase === 'uploading' || item.phase === 'waiting'"
          class="bar thin mt8"
        >
          <i :style="{ width: `${item.percent}%` }"></i>
        </div>
        <div v-if="item.phase === 'processing'" class="bar thin mt8">
          <i :style="{ width: `${Math.max(8, item.percent || 0)}%` }"></i>
        </div>
        <div v-if="item.error" class="small error-text">{{ item.error }}</div>
        <div class="task-acts">
          <a-link
            v-if="item.phase === 'waiting' || item.phase === 'uploading' || item.phase === 'processing'"
            class="small"
            @click="cancel(item)"
          >
            取消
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
            v-if="item.phase === 'done' || item.phase === 'cancelled'"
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
 * 上传任务面板（T-KB-16）
 * 数据来自模块级上传队列（uploadTasks.ts）：抽屉入队后这里即时可见，
 * 刷新页面由页面挂载时 syncFromServer 从后端任务列表恢复未完成任务。
 */
import { computed } from 'vue'
import type { UploadTaskItem } from './uploadTasks'
import { useUploadTasks } from './uploadTasks'

const emit = defineEmits<{ openDocs: [kbId: string] }>()

const { state, cancel, retry, clearFinished, removeItem } = useUploadTasks()

/** 汇总计数：与面板标题口径一致 */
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
  padding: 10px 12px;
  cursor: pointer;
  background: var(--fill-1, #f7f8fa);
  border-bottom: 1px solid var(--line-2, #e5e6eb);
  user-select: none;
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
  font-size: 11.5px;
  margin-top: 4px;
}
.bar.thin {
  height: 4px;
}
</style>
