<template>
  <!-- 知识库详情：治理口径（密级 / 授权范围 / 向量后端）+ 统计看板 -->
  <a-modal
    :visible="visible"
    :width="720"
    :footer="false"
    :body-style="{ maxHeight: '70vh', overflowY: 'auto' }"
    @cancel="emit('close')"
  >
    <template #title>
      <span>知识库详情<span class="muted small"> · {{ kb?.name || '' }}</span></span>
    </template>
    <div v-if="kb" class="detail-title">{{ kb.name }}</div>
    <div v-if="kb">
      <a-tabs v-model:active-key="activeTab" size="small">
        <a-tab-pane key="info" title="治理信息">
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
        <span class="chip" :class="kb.vectorBackend === 'milvus' || kb.vectorBackend === 'pgvector' ? 'primary' : ''">{{
          backendLabel(kb.vectorBackend)
        }}</span>
      </div>
      <div class="kv">
        <span class="small muted">父子块检索</span>
        <span>
          <span class="chip" :class="kb.parentChild ? 'success' : ''">{{ kb.parentChild ? '已开启' : '未开启' }}</span>
        </span>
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
        </a-tab-pane>

        <!-- 活动流（T-KB-10）：建库/改配置/上传/删除/重建索引/检索等事件按时间倒序 -->
        <a-tab-pane key="activity" title="活动">
          <a-spin :loading="activityLoading" style="width: 100%">
            <div v-if="!activities.length" class="small muted">暂无活动记录</div>
            <div v-for="a in activities" :key="a.id" class="activity-item">
              <div class="row between">
                <span class="small">{{ a.action }}</span>
                <span class="small muted">{{ a.time }}</span>
              </div>
              <div class="small muted">
                {{ a.actor }} · {{ a.result }}<span v-if="a.detail"> · {{ a.detail }}</span>
              </div>
            </div>
          </a-spin>
        </a-tab-pane>

        <!-- 图片画廊（T-KB-13）：抽图结果、图片描述与 OCR，支持按描述/OCR 搜索 -->
        <a-tab-pane key="images" title="图片">
          <div class="row gap8 mb8">
            <a-input
              v-model="imageQuery"
              placeholder="按图片描述 / OCR / 文档名搜索"
              allow-clear
              size="small"
              @press-enter="loadImages"
            />
            <a-button size="small" :loading="imageLoading" @click="loadImages">搜索</a-button>
          </div>
          <a-spin :loading="imageLoading" style="width: 100%">
            <div v-if="!images.length" class="small muted">
              {{ imageLoading ? '加载中…' : '暂无图片切片：上传含图 PDF / DOCX / PPTX 或直接上传图片后自动抽取' }}
            </div>
            <div v-else class="gallery">
              <div v-for="img in images" :key="img.chunkId" class="gallery-item">
                <a
                  class="gallery-thumb"
                  :href="imageUrl(img)"
                  target="_blank"
                  rel="noopener"
                  title="点击查看原图"
                >
                  <img :src="imageUrl(img)" :alt="img.imageDesc || img.docName" loading="lazy" />
                </a>
                <div class="gallery-desc" :title="img.imageDesc">{{ img.imageDesc || '暂无描述' }}</div>
                <div v-if="img.ocrText" class="gallery-ocr" :title="img.ocrText">OCR：{{ img.ocrText }}</div>
                <div class="small muted">
                  {{ img.docName }}<template v-if="img.page"> · 第 {{ img.page }} 页</template>
                </div>
              </div>
            </div>
          </a-spin>
        </a-tab-pane>
      </a-tabs>
    </div>
  </a-modal>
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
import type { KnowledgeActivity, KnowledgeBase, KnowledgeImageItem, KnowledgeStats } from '@/types'
import { strategyLabel, visibilityClass } from './shared'

const props = defineProps<{
  visible: boolean
  kb: KnowledgeBase | null
  serverMode: boolean
}>()

const emit = defineEmits<{ close: [] }>()

const stats = ref<KnowledgeStats | null>(null)
const statsLoading = ref(false)
/** 页签：治理信息 / 活动流 / 图片画廊 */
const activeTab = ref('info')
/** 活动流（T-KB-10）：该知识库的建库、改配置、入库、检索等事件 */
const activities = ref<KnowledgeActivity[]>([])
const activityLoading = ref(false)
/** 图片画廊（T-KB-13） */
const images = ref<KnowledgeImageItem[]>([])
const imageLoading = ref(false)
const imageQuery = ref('')

/** 向量后端展示文案：新增 pgvector（T-KB-14） */
function backendLabel(backend?: string) {
  if (backend === 'milvus') return 'Milvus'
  if (backend === 'pgvector') return 'pgvector'
  return '内置内存'
}

/** 图片原图地址：附带 token，img 标签可直接加载 */
function imageUrl(img: KnowledgeImageItem) {
  return props.kb ? runtime.knowledgeImageUrl(props.kb.id, img.chunkId) : ''
}

/** 加载图片画廊：后端模式按关键词过滤，失败保留空态 */
async function loadImages() {
  if (!props.kb || !props.serverMode) {
    images.value = []
    return
  }
  imageLoading.value = true
  try {
    images.value = await runtime.listKnowledgeImages(props.kb.id, imageQuery.value)
  } catch (e) {
    Message.error((e as Error).message || '图片加载失败')
    images.value = []
  } finally {
    imageLoading.value = false
  }
}

/** 切到图片页签时按需加载，避免每次打开详情都拉图片列表 */
watch(activeTab, tab => {
  if (tab === 'images' && props.kb) {
    imageQuery.value = ''
    loadImages()
  }
})

/** 打开详情：拉取统计看板与活动流，失败不影响基础信息展示 */
watch(
  () => props.visible,
  async shown => {
    if (!shown || !props.kb) return
    stats.value = null
    activities.value = []
    images.value = []
    imageQuery.value = ''
    activeTab.value = 'info'
    if (!props.serverMode) return
    statsLoading.value = true
    activityLoading.value = true
    try {
      stats.value = await runtime.getKnowledgeStats()
    } catch (e) {
      Message.error((e as Error).message || '统计看板加载失败')
    } finally {
      statsLoading.value = false
    }
    try {
      activities.value = await runtime.listKnowledgeActivities(props.kb.id, 30)
    } catch {
      activities.value = []
    } finally {
      activityLoading.value = false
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
.activity-item {
  border-bottom: 1px dashed var(--line-2);
  padding: 8px 0;
}
.activity-item:last-child {
  border-bottom: none;
}
/* 图片画廊（T-KB-13）：瀑布流两列，缩略图固定高度裁剪 */
.gallery {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.gallery-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 8px;
  overflow: hidden;
}
.gallery-thumb {
  display: block;
  height: 120px;
  border-radius: 6px;
  overflow: hidden;
  background: var(--fill-2, #f5f5f5);
}
.gallery-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.gallery-desc,
.gallery-ocr {
  font-size: 12px;
  color: var(--ink-2);
  margin-top: 6px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-all;
}
.gallery-ocr {
  color: var(--ink-3, var(--ink-2));
  opacity: 0.85;
}
</style>
