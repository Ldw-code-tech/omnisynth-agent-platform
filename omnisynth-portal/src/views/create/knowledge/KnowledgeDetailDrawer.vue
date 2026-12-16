<template>
  <!-- 知识库详情：治理口径（密级 / 授权范围 / 向量后端）+ 统计看板 -->
  <a-drawer :visible="visible" :width="480" :footer="false" @cancel="emit('close')">
    <template #title>
      <span>知识库详情<span class="muted small"> · {{ kb?.name || '' }}</span></span>
    </template>
    <div v-if="kb" class="detail-title">{{ kb.name }}</div>
    <div v-if="kb">
      <div class="kv"><span class="small muted">描述</span><span>{{ kb.description || '—' }}</span></div>
      <div class="kv"><span class="small muted">归属部门</span><span>{{ kb.department }}</span></div>
      <div class="kv"><span class="small muted">负责人</span><span>{{ kb.owner }}</span></div>
      <div class="kv">
        <span class="small muted">可见性 / 密级</span>
        <span>
          <span class="chip" :class="visibilityClass(kb.visibility)">{{ kb.visibility }}</span>
          <span class="chip">{{ kb.secretLevel }}</span>
        </span>
      </div>
      <div class="kv">
        <span class="small muted">授权部门</span><span>{{ kb.allowedDepartments || '不限' }}</span>
      </div>
      <div class="kv"><span class="small muted">授权角色</span><span>{{ kb.allowedRoles || '不限' }}</span></div>
      <div class="kv"><span class="small muted">检索方式</span><span>{{ kb.retrieval }}</span></div>
      <div class="kv">
        <span class="small muted">切分策略</span>
        <span>{{ strategyLabel(kb.chunkStrategy) }} · {{ kb.chunkSize }} / {{ kb.chunkOverlap }} 字符</span>
      </div>
      <div class="kv">
        <span class="small muted">向量后端</span>
        <span class="chip" :class="kb.vectorBackend === 'milvus' ? 'primary' : ''">{{
          kb.vectorBackend === 'milvus' ? 'Milvus' : '内置内存'
        }}</span>
      </div>
      <div class="kv"><span class="small muted">文档 / 切片</span><span>{{ kb.docs }} / {{ kb.chunks.toLocaleString() }}</span></div>
      <div class="kv"><span class="small muted">绑定智能体</span><span>{{ kb.boundAgents }} 个</span></div>
      <div class="kv"><span class="small muted">更新时间</span><span>{{ kb.updatedAt }}</span></div>

      <!-- 统计看板：切片 / 覆盖率 / 未命中问题，用于判断知识是否够用 -->
      <a-divider>统计看板</a-divider>
      <a-spin :loading="statsLoading" style="width: 100%">
        <div v-if="stats" class="ops-grid">
          <div class="ops-card">
            <div class="k">切片总数</div>
            <div class="v">{{ stats.chunkCount.toLocaleString() }}</div>
          </div>
          <div class="ops-card">
            <div class="k">检索命中率</div>
            <div class="v">{{ (stats.hitRate * 100).toFixed(1) }}%</div>
          </div>
          <div class="ops-card">
            <div class="k">累计检索</div>
            <div class="v">{{ stats.retrieveCount.toLocaleString() }}</div>
          </div>
        </div>
        <div v-if="stats?.topKbs?.length" class="mt12">
          <div class="small muted mb8">检索热度 Top</div>
          <div v-for="k in stats.topKbs.slice(0, 5)" :key="k.kbId" class="small kv">
            <span>{{ k.name }}</span>
            <span class="mono muted">{{ k.retrieveCount }} 次 / 命中 {{ (k.hitRate * 100).toFixed(0) }}%</span>
          </div>
        </div>
      </a-spin>
    </div>
  </a-drawer>
</template>

<script setup lang="ts">
/**
 * 知识库详情抽屉
 * - 展示治理口径与统计看板，统计接口仅在打开时拉取一次；
 * - 机密库的授权部门 / 角色直接展示，便于审计核对。
 */
import { ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { runtime } from '@/api/runtime'
import type { KnowledgeBase, KnowledgeStats } from '@/types'
import { strategyLabel, visibilityClass } from './shared'

const props = defineProps<{
  visible: boolean
  kb: KnowledgeBase | null
  serverMode: boolean
}>()

const emit = defineEmits<{ close: [] }>()

const stats = ref<KnowledgeStats | null>(null)
const statsLoading = ref(false)

/** 打开详情：拉取统计看板，失败不影响基础信息展示 */
watch(
  () => props.visible,
  async shown => {
    if (!shown || !props.kb) return
    stats.value = null
    if (!props.serverMode) return
    statsLoading.value = true
    try {
      stats.value = await runtime.getKnowledgeStats()
    } catch (e) {
      Message.error((e as Error).message || '统计看板加载失败')
    } finally {
      statsLoading.value = false
    }
  }
)
</script>

<style scoped>
.detail-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 12px;
}
.kv {
  display: flex;
  justify-content: space-between;
  padding: 4px 0;
  border-bottom: 1px dashed var(--line-2);
}
.kv:last-child {
  border-bottom: none;
}
.ops-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.ops-card {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
}
.ops-card .k {
  font-size: 12px;
  color: var(--ink-2);
}
.ops-card .v {
  font-size: 18px;
  font-weight: 600;
  margin-top: 4px;
}
</style>
