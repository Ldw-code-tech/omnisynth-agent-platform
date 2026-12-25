<template>
  <!-- 知识库卡片（T-KB-18 / 原型视图④）：星标收藏、检索方式与归属标签、规模与时间脚注、操作区 -->
  <div class="kb-card">
    <span
      class="kb-star"
      :class="{ active: kb.favorite }"
      :title="kb.favorite ? '取消收藏' : '收藏'"
      @click.stop="emit('favorite', kb.id)"
    >
      {{ kb.favorite ? '★' : '☆' }}
    </span>
    <div class="kb-head">
      <div class="kb-icon">{{ kb.name.slice(0, 1) || '知' }}</div>
      <div class="kb-title">
        <h4 :title="kb.name">{{ kb.name }}</h4>
        <span class="chip primary">{{ kb.retrieval }}</span>
      </div>
    </div>
    <p class="kb-desc" :title="kb.description">{{ kb.description || '暂无描述' }}</p>
    <div class="kb-tags">
      <span class="chip primary">{{ backendLabel(kb.vectorBackend) }}</span>
      <span class="chip">{{ kb.department || '未分配部门' }}</span>
      <span class="chip">Owner {{ kb.owner }}</span>
      <span v-if="kb.visibility !== '公开'" class="chip" :class="visibilityClass(kb.visibility)">
        {{ kb.visibility }}
      </span>
    </div>
    <div class="kb-foot">
      <span>文档 {{ kb.docs }} · 切片 {{ kb.chunks.toLocaleString() }}</span>
      <span v-if="visitedMode && kb.visitedAt">访问于 {{ formatShortTime(kb.visitedAt) }}</span>
      <span v-else>更新于 {{ formatShortTime(kb.updatedAt) }}</span>
    </div>
    <div class="kb-acts">
      <a-link @click="emit('test', kb.id)">检索测试</a-link>
      <a-link @click="emit('docs', kb.id)">文档</a-link>
      <a-link @click="emit('detail', kb.id)">详情</a-link>
      <a-link @click="emit('edit', kb)">编辑</a-link>
      <a-link status="danger" @click="emit('remove', kb.id)">删除</a-link>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 知识库卡片（T-KB-18 原型还原）
 * - 卡片右上角星标切换收藏，操作区与原型一致：检索测试 / 文档 / 详情 / 编辑 / 删除；
 * - 脚注展示文档与切片规模，最近访问范围优先展示访问时间。
 */
import type { KnowledgeBase } from '@/types'
import { formatShortTime, visibilityClass } from './shared'

defineProps<{
  kb: KnowledgeBase
  /** 最近访问范围：脚注展示访问时间 */
  visitedMode?: boolean
}>()

const emit = defineEmits<{
  test: [id: string]
  docs: [id: string]
  detail: [id: string]
  edit: [kb: KnowledgeBase]
  remove: [id: string]
  favorite: [id: string]
}>()

function backendLabel(backend?: string): string {
  if (backend === 'milvus') return 'Milvus'
  if (backend === 'pgvector') return 'pgvector'
  return '内置内存'
}
</script>

<style scoped>
.kb-card {
  position: relative;
  border: 1px solid var(--line-2, #e5e6eb);
  background: var(--color-bg-2, #fff);
  border-radius: 10px;
  padding: 12px 14px 10px;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
  min-width: 0;
}
.kb-card:hover {
  border-color: var(--primary-6, #165dff);
  box-shadow: 0 4px 14px rgba(22, 93, 255, 0.08);
}
.kb-star {
  position: absolute;
  right: 10px;
  top: 8px;
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
  color: #c9cdd4;
  user-select: none;
  transition: color 0.15s ease, transform 0.15s ease;
}
.kb-star:hover {
  transform: scale(1.12);
  color: #ffb400;
}
.kb-star.active {
  color: #ffb400;
}
.kb-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-right: 22px;
}
.kb-icon {
  width: 34px;
  height: 34px;
  border-radius: 8px;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  font-weight: 600;
  color: var(--primary-6, #165dff);
  background: var(--primary-1, #e8f3ff);
}
.kb-title {
  min-width: 0;
  flex: 1;
}
.kb-title h4 {
  margin: 0 0 4px;
  font-size: 13.5px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kb-desc {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--ink-2, #4e5969);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  min-height: 38px;
  word-break: break-all;
}
.kb-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}
.kb-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--line-2, #e5e6eb);
  font-size: 11.5px;
  color: var(--ink-3, var(--ink-2, #86909c));
}
.kb-acts {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 8px;
  padding-top: 6px;
  border-top: 1px dashed var(--line-2, #e5e6eb);
}
.kb-acts :deep(.arco-link) {
  font-size: 12px;
}
</style>
