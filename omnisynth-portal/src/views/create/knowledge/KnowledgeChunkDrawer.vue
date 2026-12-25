<template>
  <!-- 分块编辑（T-KB-07）：切片内容编辑、历史版本查看与回滚 -->
  <a-modal
    :visible="visible"
    :width="900"
    :footer="false"
    :body-style="{ maxHeight: '70vh', overflowY: 'auto' }"
    @cancel="emit('close')"
  >
    <template #title>
      <span>分块编辑<span class="muted small"> · {{ doc?.fileName || '' }}</span></span>
    </template>
    <div class="notice info">
      编辑保存后会重建该切片的索引与向量，旧内容自动留存为历史版本；回滚同样生成新版本，历史不删除。
    </div>
    <a-spin :loading="loading" style="width: 100%">
      <div v-if="!chunks.length" class="empty-box">
        <div class="small muted">{{ loading ? '加载中…' : '暂无可编辑切片，请等待文档解析完成' }}</div>
      </div>
      <div v-for="c in chunks" :key="c.id" class="cite-item">
        <div class="row between">
          <b>
            #{{ c.seq }}
            <span class="chip">v{{ c.versionNo }}</span>
            <span v-if="c.chunkType === 'image'" class="chip primary">图片</span>
            <span v-if="c.parentId" class="chip">父子块</span>
            <span v-if="c.headingPath" class="small muted">{{ c.headingPath }}</span>
          </b>
          <span class="small muted">{{ c.content.length }} 字 · {{ c.charStart }}–{{ c.charEnd }}</span>
        </div>

        <template v-if="editingId !== c.id">
          <!-- 图片切片（T-KB-13）：展示原图缩略图，正文即「描述 + OCR」 -->
          <div v-if="c.chunkType === 'image' && c.mediaUrl" class="chunk-image">
            <img :src="imageUrl(c)" :alt="c.imageDesc || c.docName" loading="lazy" />
          </div>
          <p class="preview-text">{{ c.content }}</p>
          <div class="doc-acts">
            <a-link @click="openHistory(c)">历史版本</a-link>
            <a-link @click="startEdit(c)">编辑</a-link>
          </div>
        </template>
        <template v-else>
          <a-textarea v-model="draft" :rows="6" class="mt8" />
          <div class="row between mt8">
            <span class="small muted">保存后生成 v{{ c.versionNo + 1 }}，当前内容转为历史版本</span>
            <div class="row gap8">
              <a-button size="small" @click="editingId = ''">取消</a-button>
              <a-button size="small" type="primary" :loading="saving" @click="save(c)">保存</a-button>
            </div>
          </div>
        </template>

        <!-- 历史版本：新版本在前，可回滚 -->
        <div v-if="historyId === c.id" class="mt8">
          <div class="small muted mb8">历史版本（新版本在前）</div>
          <div v-for="v in versions" :key="v.versionNo" class="cite-item sub">
            <div class="row between">
              <b>v{{ v.versionNo }}</b>
              <span class="small muted">{{ v.editor }} · {{ v.createdAt }}</span>
            </div>
            <p class="preview-text">{{ v.content }}</p>
            <div class="doc-acts">
              <a-link v-if="v.versionNo !== c.versionNo" @click="rollback(c, v.versionNo)">
                回滚到此版本
              </a-link>
            </div>
          </div>
        </div>
      </div>
    </a-spin>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 分块编辑抽屉（T-KB-07）
 * - 按文档列出全部切片，支持单条编辑、历史版本查看与回滚；
 * - 编辑携带 expectedVersion，并发修改时后端返回 409，前端提示重新加载；
 * - 保存/回滚后后端重建索引与向量，前端仅刷新当前列表。
 */
import { ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { runtime } from '@/api/runtime'
import type { KnowledgeBase, KnowledgeChunkVersionView, KnowledgeChunkView, KnowledgeDocView } from '@/types'

const props = defineProps<{
  visible: boolean
  kb: KnowledgeBase | null
  doc: KnowledgeDocView | null
  serverMode: boolean
}>()

const emit = defineEmits<{ close: [] }>()

const chunks = ref<KnowledgeChunkView[]>([])
const loading = ref(false)
/** 正在编辑的切片 ID，空表示没有展开编辑 */
const editingId = ref('')
const draft = ref('')
const saving = ref(false)
/** 正在查看历史的切片 ID */
const historyId = ref('')
const versions = ref<KnowledgeChunkVersionView[]>([])

/** 打开时加载切片，并重置编辑与历史状态 */
watch(
  () => props.visible,
  async shown => {
    if (!shown) return
    chunks.value = []
    editingId.value = ''
    historyId.value = ''
    versions.value = []
    if (props.serverMode && props.kb && props.doc) {
      await loadChunks()
    }
  }
)

async function loadChunks() {
  if (!props.kb || !props.doc) return
  loading.value = true
  try {
    // 父块（T-KB-14）是派生上下文，不在分块编辑区展示，避免误改
    const list = await runtime.listKnowledgeChunks(props.kb.id, props.doc.id)
    chunks.value = list.filter(item => item.chunkType !== 'parent')
  } catch (e) {
    Message.error((e as Error).message || '切片加载失败')
  } finally {
    loading.value = false
  }
}

/** 图片切片原图地址：附带 token，img 标签可直接加载 */
function imageUrl(chunk: KnowledgeChunkView) {
  return props.kb ? runtime.knowledgeImageUrl(props.kb.id, chunk.id) : ''
}

function startEdit(chunk: KnowledgeChunkView) {
  editingId.value = chunk.id
  historyId.value = ''
  draft.value = chunk.content
}

/** 保存切片：版本冲突时提示重新加载，避免覆盖他人修改 */
async function save(chunk: KnowledgeChunkView) {
  if (!draft.value.trim()) {
    Message.warning('切片内容不能为空')
    return
  }
  saving.value = true
  try {
    const updated = await runtime.updateKnowledgeChunk(chunk.id, draft.value.trim(), chunk.versionNo)
    const index = chunks.value.findIndex(item => item.id === chunk.id)
    if (index >= 0) chunks.value[index] = updated
    editingId.value = ''
    Message.success(`切片 #${chunk.seq} 已保存为 v${updated.versionNo}`)
  } catch (e) {
    Message.error((e as Error).message || '保存失败，请刷新后重试')
    await loadChunks()
  } finally {
    saving.value = false
  }
}

/** 查看历史版本：回滚会生成新版本，因此这里始终拉取最新历史 */
async function openHistory(chunk: KnowledgeChunkView) {
  if (historyId.value === chunk.id) {
    historyId.value = ''
    return
  }
  historyId.value = chunk.id
  versions.value = []
  try {
    versions.value = await runtime.listKnowledgeChunkVersions(chunk.id)
  } catch (e) {
    Message.error((e as Error).message || '历史版本加载失败')
  }
}

/** 回滚到指定历史版本 */
async function rollback(chunk: KnowledgeChunkView, targetVersion: number) {
  try {
    const updated = await runtime.rollbackKnowledgeChunk(chunk.id, targetVersion, chunk.versionNo)
    const index = chunks.value.findIndex(item => item.id === chunk.id)
    if (index >= 0) chunks.value[index] = updated
    Message.success(`切片 #${chunk.seq} 已回滚到 v${targetVersion}，当前版本 v${updated.versionNo}`)
    versions.value = await runtime.listKnowledgeChunkVersions(chunk.id)
  } catch (e) {
    Message.error((e as Error).message || '回滚失败，请刷新后重试')
    await loadChunks()
  }
}
</script>

<style scoped>
.cite-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}
.cite-item.sub {
  background: var(--fill-2, var(--fill-1));
}
.cite-item b {
  font-size: 12.5px;
}
.preview-text {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.7;
  margin: 6px 0 0;
  white-space: pre-wrap;
}
.doc-acts {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 6px;
  font-size: 12px;
}
/* 图片切片缩略图（T-KB-13） */
.chunk-image {
  margin: 6px 0;
}
.chunk-image img {
  max-width: 260px;
  max-height: 180px;
  border-radius: 6px;
  border: 1px solid var(--line-2);
  object-fit: cover;
  display: block;
}
</style>
