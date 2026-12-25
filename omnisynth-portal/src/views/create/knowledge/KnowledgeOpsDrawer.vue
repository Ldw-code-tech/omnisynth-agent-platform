<template>
  <!-- 运维与迁移：向量后端状态 + 存量向量补齐演练 -->
  <a-modal
    :visible="visible"
    :width="720"
    :footer="false"
    :body-style="{ maxHeight: '70vh', overflowY: 'auto' }"
    @cancel="emit('close')"
  >
    <template #title>运维与迁移</template>
    <div class="notice info">
      <icon-settings />
      向量迁移默认以演练模式执行，只统计缺口不写入；确认无误后关闭演练再执行正式迁移。
    </div>

    <div class="row between mb8">
      <span class="small muted">向量后端状态</span>
      <a-link @click="loadVectorStatus">刷新</a-link>
    </div>
    <a-spin :loading="vectorLoading" style="width: 100%">
      <div v-if="vector" class="ops-card mb8">
        <div class="kv"><span class="small muted">后端</span><span class="mono">{{ vector.backend }}</span></div>
        <div class="kv"><span class="small muted">配置方式</span><span class="mono">{{ vector.configured }}</span></div>
        <div class="kv"><span class="small muted">集合前缀</span><span class="mono">{{ vector.collectionPrefix }}</span></div>
        <div class="kv"><span class="small muted">维度</span><span class="mono">{{ vector.dimension }}</span></div>
        <div class="kv"><span class="small muted">嵌入模型</span><span class="mono">{{ vector.embeddingModel }}</span></div>
        <div class="kv">
          <span class="small muted">Milvus 可用性</span>
          <span class="chip" :class="vector.milvusAvailable ? 'success' : 'danger'">{{
            vector.milvusAvailable ? '正常' : '不可用'
          }}</span>
        </div>
        <div class="kv">
          <span class="small muted">pgvector 可用性</span>
          <span class="chip" :class="vector.pgvectorAvailable ? 'success' : 'danger'">{{
            vector.pgvectorAvailable ? '正常' : '不可用'
          }}</span>
        </div>
        <div class="kv"><span class="small muted">待补向量</span><span class="mono">{{ vector.pendingSync.toLocaleString() }}</span></div>
      </div>
    </a-spin>

    <a-divider>存量向量迁移</a-divider>
    <div class="migrate-box">
      <div class="row between">
        <span class="small">演练模式（不写库）</span>
        <a-switch :model-value="dryRun" size="small" @change="onDryRunChange" />
      </div>
      <div class="small muted mt8">
        迁移会扫描全部知识库切片，为缺失向量的切片重新生成并写入 {{ vector?.backend || '当前' }} 后端。
      </div>
      <div class="row between mt12">
        <span class="small muted">上次执行：{{ result ? result.message : '未执行' }}</span>
        <a-button type="primary" size="small" :loading="migrating" @click="runMigrate">
          {{ dryRun ? '开始演练' : '执行迁移' }}
        </a-button>
      </div>
    </div>

    <div v-if="result" class="ops-grid mt12">
      <div class="ops-card">
        <div class="k">处理切片</div>
        <div class="v">{{ result.total.toLocaleString() }}</div>
      </div>
      <div class="ops-card">
        <div class="k">已迁移</div>
        <div class="v">{{ result.migrated.toLocaleString() }}</div>
      </div>
      <div class="ops-card">
        <div class="k">跳过 / 失败</div>
        <div class="v">{{ result.skipped }} / {{ result.failed }}</div>
      </div>
    </div>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 运维与迁移抽屉
 * - 打开时并行拉取向量后端状态；
 * - 迁移默认演练模式，正式执行前需手动关闭，避免误写生产向量库。
 */
import { ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconSettings } from '@arco-design/web-vue/es/icon'
import { runtime } from '@/api/runtime'
import type { KnowledgeMigrateResult, VectorBackendStatus } from '@/types'

const props = defineProps<{
  visible: boolean
  serverMode: boolean
}>()

const emit = defineEmits<{
  close: []
  /** 迁移完成后通知父级重新拉取知识库列表 */
  migrated: []
}>()

const vector = ref<VectorBackendStatus | null>(null)
const vectorLoading = ref(false)
/** 演练开关：默认开启，避免误写生产向量库 */
const dryRun = ref(true)
const migrating = ref(false)
const result = ref<KnowledgeMigrateResult | null>(null)

/** 打开抽屉：重置上次结果并拉取后端状态 */
watch(
  () => props.visible,
  shown => {
    if (!shown) return
    result.value = null
    dryRun.value = true
    loadVectorStatus()
  }
)

/** 加载向量后端状态 */
async function loadVectorStatus() {
  if (!props.serverMode) return
  vectorLoading.value = true
  try {
    vector.value = await runtime.getKnowledgeVectorStatus()
  } catch (e) {
    Message.error((e as Error).message || '向量后端状态加载失败')
  } finally {
    vectorLoading.value = false
  }
}

/** 迁移演练开关 */
function onDryRunChange(v: unknown) {
  dryRun.value = !!v
}

/** 执行存量向量迁移：批量补齐缺失向量并写入向量库 */
async function runMigrate() {
  migrating.value = true
  try {
    result.value = await runtime.migrateKnowledgeVectors({ dryRun: dryRun.value })
    Message.success(result.value.message || '迁移完成')
    // 正式迁移会改变向量数量，需同步刷新状态与知识库列表
    if (!dryRun.value) {
      await loadVectorStatus()
      emit('migrated')
    }
  } catch (e) {
    Message.error((e as Error).message || '迁移失败')
  } finally {
    migrating.value = false
  }
}
</script>

<style scoped>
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
.kv {
  display: flex;
  justify-content: space-between;
  padding: 4px 0;
  border-bottom: 1px dashed var(--line-2);
}
.kv:last-child {
  border-bottom: none;
}
.migrate-box {
  border: 1px solid var(--line-2);
  border-radius: 8px;
  padding: 8px 10px;
  background: var(--fill-1);
}
.ops-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
</style>
