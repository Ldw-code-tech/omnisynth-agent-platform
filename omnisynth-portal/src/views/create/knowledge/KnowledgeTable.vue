<template>
  <!-- 知识库列表：展示归属、文档/切片规模、检索方式、可见性与绑定智能体 -->
  <div class="panel">
    <div class="panel-h">
      <b>知识库列表</b>
      <span class="small muted">共 {{ list.length }} 个知识库</span>
    </div>
    <a-table :data="list" :loading="loading" :pagination="false" row-key="id" :scroll="{ x: 1240 }">
      <template #columns>
        <a-table-column title="名称" :width="200">
          <template #cell="{ record }">
            <div class="tbl-title">{{ record.name }}</div>
            <div class="tbl-sub">Owner {{ record.owner }}</div>
          </template>
        </a-table-column>
        <a-table-column title="归属部门" data-index="department" :width="110" />
        <a-table-column title="文档 / 切片" :width="130">
          <template #cell="{ record }">
            <span class="mono">{{ record.docs }}</span>
            <span class="muted"> / </span>
            <span class="mono">{{ record.chunks.toLocaleString() }}</span>
          </template>
        </a-table-column>
        <a-table-column title="检索方式" :width="105">
          <template #cell="{ record }">
            <span class="chip">{{ record.retrieval }}</span>
          </template>
        </a-table-column>
        <a-table-column title="切分策略" :width="100">
          <template #cell="{ record }">
            <span class="chip">{{ strategyLabel(record.chunkStrategy) }}</span>
          </template>
        </a-table-column>
        <a-table-column title="向量后端" :width="100">
          <template #cell="{ record }">
            <span class="chip" :class="record.vectorBackend === 'milvus' || record.vectorBackend === 'pgvector' ? 'primary' : ''">{{
              record.vectorBackend === 'milvus' ? 'Milvus' : record.vectorBackend === 'pgvector' ? 'pgvector' : '内置内存'
            }}</span>
          </template>
        </a-table-column>
        <a-table-column title="可见性" :width="85">
          <template #cell="{ record }">
            <span class="chip" :class="visibilityClass(record.visibility)">{{ record.visibility }}</span>
          </template>
        </a-table-column>
        <a-table-column title="绑定智能体" :width="95">
          <template #cell="{ record }">
            <span class="mono">{{ record.boundAgents }}</span><span class="small muted"> 个</span>
          </template>
        </a-table-column>
        <a-table-column title="更新时间" :width="110">
          <template #cell="{ record }"><span class="small muted">{{ record.updatedAt }}</span></template>
        </a-table-column>
        <a-table-column title="操作" :width="290" fixed="right">
          <template #cell="{ record }">
            <a-link @click="emit('test', record.id)">检索测试</a-link>
            <a-divider direction="vertical" />
            <a-link @click="emit('docs', record.id)">文档</a-link>
            <a-divider direction="vertical" />
            <a-link @click="emit('edit', record)">编辑</a-link>
            <a-divider direction="vertical" />
            <a-link @click="emit('detail', record.id)">详情</a-link>
            <a-divider direction="vertical" />
            <a-link status="danger" @click="emit('remove', record.id)">删除</a-link>
          </template>
        </a-table-column>
      </template>
    </a-table>
  </div>
</template>

<script setup lang="ts">
/** 知识库列表表格：只做展示与操作入口透传，行内动作统一由父级处理 */
import type { KnowledgeBase } from '@/types'
import { strategyLabel, visibilityClass } from './shared'

defineProps<{
  list: KnowledgeBase[]
  loading: boolean
}>()

const emit = defineEmits<{
  test: [id: string]
  docs: [id: string]
  edit: [kb: KnowledgeBase]
  detail: [id: string]
  remove: [id: string]
}>()
</script>
