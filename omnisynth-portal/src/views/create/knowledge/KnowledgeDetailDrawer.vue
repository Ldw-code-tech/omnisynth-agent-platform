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

        <!-- 图片画廊（T-KB-13 / T-KB-17）：瀑布流 + 分页加载 + 来源文档筛选 + 详情弹窗校对 -->
        <a-tab-pane key="images" title="图片">
          <div class="row gap8 mb8 wrap">
            <a-input
              v-model="imageQuery"
              placeholder="按图片描述 / OCR / 文档名搜索"
              allow-clear
              size="small"
              style="width: 220px"
              @press-enter="searchImages"
            />
            <a-select
              v-model="selectedDocIds"
              multiple
              allow-clear
              :placeholder="selectedDocIds.length ? '来源文档（可多选）' : `来源文档：全部（${imageFacets.length}）`"
              size="small"
              style="min-width: 180px; max-width: 280px"
              @change="searchImages"
            >
              <a-option v-for="d in imageFacets" :key="d.docId" :value="d.docId">
                {{ d.docName }}（{{ d.count }}）
              </a-option>
            </a-select>
            <a-button size="small" :loading="imageLoading" @click="searchImages">搜索</a-button>
            <span class="small muted">共 {{ imageTotal }} 张</span>
          </div>
          <a-spin :loading="imageLoading" style="width: 100%">
            <div v-if="!images.length" class="small muted">
              {{ imageLoading ? '加载中…' : '暂无图片切片：上传含图 PDF / DOCX / PPTX 或直接上传图片后自动抽取' }}
            </div>
            <div v-else class="gallery">
              <div
                v-for="img in images"
                :key="img.chunkId"
                class="gallery-item"
                title="点击查看详情"
                @click="openImage(img)"
              >
                <div class="gallery-thumb">
                  <img :src="imageUrl(img)" :alt="img.imageDesc || img.docName" loading="lazy" />
                </div>
                <div class="gallery-desc" :title="img.imageDesc">{{ img.imageDesc || '暂无描述' }}</div>
                <div v-if="img.ocrText" class="gallery-ocr" :title="img.ocrText">OCR：{{ img.ocrText }}</div>
                <div class="small muted row between gallery-meta">
                  <span class="gallery-src">
                    {{ img.docName }}<template v-if="img.page"> · 第 {{ img.page }} 页</template>
                  </span>
                  <span class="gallery-edit" title="点击查看并编辑描述 / OCR">✎</span>
                </div>
              </div>
            </div>
            <div ref="imageSentinel" class="sentinel small muted">
              <template v-if="imageHasMore">
                ↓ 滚动到底自动加载下一页（已展示 {{ images.length }} / {{ imageTotal }}）
              </template>
              <template v-else-if="images.length">已加载全部 {{ imageTotal }} 张</template>
            </div>
          </a-spin>
          <ImageDetailModal
            :visible="imageDetailVisible"
            :kb-id="kb?.id || ''"
            :item="imageDetailItem"
            :editable="canEditImages"
            @close="imageDetailVisible = false"
            @saved="onImageSaved"
          />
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
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { runtime } from '@/api/runtime'
import type {
  KnowledgeActivity, KnowledgeBase, KnowledgeImageDocFacet, KnowledgeImageItem, KnowledgeStats
} from '@/types'
import { useUserStore } from '@/stores/user'
import { strategyLabel, visibilityClass } from './shared'
import ImageDetailModal from './ImageDetailModal.vue'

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
/** 图片画廊（T-KB-13 / T-KB-17）：分页加载 + 来源文档筛选 + 详情弹窗校对 */
const images = ref<KnowledgeImageItem[]>([])
const imageLoading = ref(false)
const imageQuery = ref('')
const imagePage = ref(1)
const imageSize = 12
const imageTotal = ref(0)
const imageFacets = ref<KnowledgeImageDocFacet[]>([])
const selectedDocIds = ref<string[]>([])
const imageSentinel = ref<HTMLElement | null>(null)
const imageDetailVisible = ref(false)
const imageDetailItem = ref<KnowledgeImageItem | null>(null)
const userStore = useUserStore()
let imageObserver: IntersectionObserver | null = null

/** 当前用户是否可校对图片文本：负责人或管理员（最终以服务端校验为准） */
const canEditImages = computed(() => {
  if (!props.kb) return false
  return userStore.role === 'admin' || userStore.name === props.kb.owner
})

/** 是否还有下一页 */
const imageHasMore = computed(() => images.value.length < imageTotal.value)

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

/**
 * 加载图片画廊（T-KB-17）：
 * reset=true 重新从第 1 页拉取并替换；reset=false 追加下一页。
 */
async function loadImages(reset = true) {
  if (!props.kb || !props.serverMode) {
    images.value = []
    imageTotal.value = 0
    imageFacets.value = []
    return
  }
  if (reset) {
    imagePage.value = 1
  } else if (!imageHasMore.value) {
    return
  }
  imageLoading.value = true
  try {
    const data = await runtime.listKnowledgeImagesPage(props.kb.id, {
      q: imageQuery.value,
      docIds: selectedDocIds.value,
      page: imagePage.value,
      size: imageSize
    })
    images.value = reset ? data.items : [...images.value, ...data.items]
    imageTotal.value = data.total
    imageFacets.value = data.docs
    imagePage.value += 1
  } catch (e) {
    Message.error((e as Error).message || '图片加载失败')
    if (reset) {
      images.value = []
      imageTotal.value = 0
      imageFacets.value = []
    }
  } finally {
    imageLoading.value = false
  }
}

/** 搜索 / 切换来源文档：回到第一页重新查询 */
function searchImages() {
  void loadImages(true)
}

/** 滚动到列表底部时加载下一页 */
function loadMoreImages() {
  if (activeTab.value !== 'images' || imageLoading.value || !imageHasMore.value) return
  void loadImages(false)
}

/** 打开图片详情弹窗 */
function openImage(img: KnowledgeImageItem) {
  imageDetailItem.value = img
  imageDetailVisible.value = true
}

/** 保存校对后刷新画廊（拿到最新版本号） */
function onImageSaved() {
  void loadImages(true)
}

/** 切到图片页签时按需加载，避免每次打开详情都拉图片列表 */
watch(activeTab, tab => {
  if (tab === 'images' && props.kb) {
    imageQuery.value = ''
    selectedDocIds.value = []
    void loadImages(true)
  }
})

onMounted(() => {
  if (typeof IntersectionObserver === 'undefined') return
  imageObserver = new IntersectionObserver(entries => {
    if (entries.some(entry => entry.isIntersecting)) {
      loadMoreImages()
    }
  }, { rootMargin: '120px' })
  // 哨兵元素位于弹窗内容内，首次打开图片页签后才挂载，这里用 watch 补挂
  watch(imageSentinel, el => {
    if (!imageObserver) return
    if (el) imageObserver.observe(el)
  }, { immediate: true })
})

onBeforeUnmount(() => {
  imageObserver?.disconnect()
  imageObserver = null
})

/** 打开详情：拉取统计看板与活动流，失败不影响基础信息展示 */
watch(
  () => props.visible,
  async shown => {
    if (!shown || !props.kb) return
    stats.value = null
    activities.value = []
    images.value = []
    imageTotal.value = 0
    imageFacets.value = []
    selectedDocIds.value = []
    imageDetailVisible.value = false
    imageDetailItem.value = null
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
/* 图片画廊（T-KB-13 / T-KB-17）：CSS 多列瀑布流，卡片高度随内容自适应 */
.gallery {
  column-count: 2;
  column-gap: 10px;
}
.gallery-item {
  break-inside: avoid;
  margin-bottom: 10px;
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 8px;
  overflow: hidden;
  cursor: pointer;
  transition: box-shadow 0.15s ease;
}
.gallery-item:hover {
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.1);
}
.gallery-meta {
  align-items: center;
  gap: 8px;
  margin-top: 4px;
}
.gallery-src {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.gallery-edit {
  flex: none;
  font-size: 12px;
  color: var(--ink-3, #86909c);
}
.gallery-item:hover .gallery-edit {
  color: var(--primary-6, #165dff);
}
.wrap {
  flex-wrap: wrap;
}
.sentinel {
  text-align: center;
  padding: 8px 0 2px;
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
