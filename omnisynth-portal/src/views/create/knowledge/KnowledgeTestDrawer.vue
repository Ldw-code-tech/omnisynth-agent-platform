<template>
  <!-- 检索测试台：关键词权重调节、重排前后对比与溯源信息展示 -->
  <a-modal
    :visible="visible"
    :width="760"
    :footer="false"
    :body-style="{ maxHeight: '70vh', overflowY: 'auto' }"
    @cancel="close"
  >
    <template #title>
      <span>检索测试<span class="muted small"> · {{ kb?.name || '未选择知识库' }}</span></span>
    </template>
    <div v-if="kb" class="test-wrap">
      <div class="notice info">
        <icon-search />
        按「{{ kb.retrieval }}」召回 Top {{ form.topK }} 片段；可调节关键词权重与重排开关，观察排序变化。
      </div>
      <a-textarea
        v-model="form.query"
        placeholder="输入业务问题，例如：外部会议接待的费用标准是多少？"
        :rows="3"
        allow-clear
      />
      <div class="test-ctrl">
        <div class="ctrl-item">
          <span class="small muted">关键词权重 {{ form.keywordWeight.toFixed(2) }}</span>
          <a-slider v-model="form.keywordWeight" :min="0" :max="1" :step="0.05" />
        </div>
        <div class="ctrl-item">
          <span class="small muted">召回条数</span>
          <a-input-number v-model="form.topK" :min="1" :max="20" />
        </div>
      </div>
      <div class="test-switch">
        <a-switch v-model="form.rerankEnabled" size="small" />
        <span class="small">启用重排</span>
        <a-switch v-model="form.compareRerank" size="small" class="ml16" />
        <span class="small">对比重排前后</span>
        <a-switch v-model="form.includeVector" size="small" class="ml16" />
        <span class="small">启用向量召回</span>
      </div>
      <div class="row between mt12">
        <span class="small muted">切片 {{ kb.chunks.toLocaleString() }} · 文档 {{ kb.docs }} 篇</span>
        <a-button type="primary" :loading="searching" @click="runSearch">
          <template #icon><icon-search /></template>开始检索
        </a-button>
      </div>

      <a-divider />

      <div v-if="meta" class="meta-row">
        <span class="chip">后端 {{ meta.backend || '未知' }}</span>
        <span v-if="meta.keywordMode" class="chip">关键词 {{ meta.keywordMode }}</span>
        <span v-if="meta.engines?.length" class="chip">引擎 {{ meta.engines.join('+') }}</span>
        <span class="chip" :class="meta.rerankApplied ? 'success' : ''">
          重排 {{ meta.rerankApplied ? '已启用' : '未启用' }}
        </span>
        <span class="chip">扫描 {{ meta.scannedChunks }} 段</span>
      </div>

      <div v-if="!results.length" class="empty-box">
        <icon-search :size="24" />
        <div class="mt8">输入问题后点击「开始检索」查看召回效果</div>
      </div>
      <div v-else>
        <div class="small muted mb8">命中 {{ results.length }} 条片段 · 耗时 {{ costMs }} ms</div>
        <div v-for="(r, i) in results" :key="r.id" class="cite-item">
          <div class="row between">
            <b>[{{ i + 1 }}] {{ r.kbName }}</b>
            <span class="chip" :class="r.similarity >= 0.9 ? 'success' : 'primary'">
              相似度 {{ r.similarity.toFixed(3) }}
            </span>
          </div>
          <p v-html="highlight(r.text, form.query)"></p>
          <!-- 图片切片（T-KB-13）：命中图片时展示缩略图 -->
          <div v-if="r.mediaUrl && r.kbId && r.chunkId" class="hit-image">
            <img :src="imageUrl(r)" :alt="r.source" loading="lazy" />
          </div>
          <!-- 父子块（T-KB-14）：命中子块时可展开父块完整上下文 -->
          <details v-if="r.parentContent" class="parent-box">
            <summary class="small">展开父块上下文（{{ r.parentContent.length }} 字）</summary>
            <p class="parent-text">{{ r.parentContent }}</p>
          </details>
          <div class="small muted">
            来源：{{ r.source }}
            <template v-if="r.sourceType"> · {{ sourceTypeLabel(r.sourceType) }}</template>
            <template v-if="r.pageFrom">
              · 第 {{ r.pageFrom }}<template v-if="r.pageTo && r.pageTo !== r.pageFrom">-{{ r.pageTo }}</template> 页
            </template>
            · Chunk #{{ r.chunkNo }}
          </div>
          <div v-if="r.headingPath" class="small muted">标题路径：{{ r.headingPath }}</div>
          <div v-if="r.sourceUri" class="small muted uri-text">{{ r.sourceUri }}</div>
        </div>
      </div>

      <!-- 重排前后对比：左侧为原始顺序，右侧为最终排序，便于判断重排收益 -->
      <div v-if="form.compareRerank && beforeRerank.length" class="rerank-box">
        <a-divider>重排前顺序</a-divider>
        <div v-for="(b, i) in beforeRerank" :key="`b-${i}`" class="small rerank-line">
          <span class="mono">{{ i + 1 }}.</span>
          [{{ b.similarity.toFixed(3) }}] {{ b.docName }} · Chunk #{{ b.chunkNo }}
        </div>
      </div>
    </div>
  </a-modal>
</template>

<script setup lang="ts">
/**
 * 检索测试抽屉
 * - 每次打开由父级传入知识库与是否走后端，本组件只维护测试参数与结果；
 * - 后端模式调用真实检索接口返回溯源信息，演示模式生成样例命中以便展示引用效果。
 */
import { reactive, ref, watch } from 'vue'
import { Message } from '@arco-design/web-vue'
import { IconSearch } from '@arco-design/web-vue/es/icon'
import { runtime } from '@/api/runtime'
import type { KnowledgeBase, KnowledgeHit, KnowledgeRetrieveResult } from '@/types'
import { highlight, sourceTypeLabel } from './shared'

interface RetrievalHit {
  id: string
  kbId?: string
  kbName: string
  similarity: number
  text: string
  source: string
  chunkNo: number
  chunkId?: string
  sourceType?: string
  sourceUri?: string
  pageFrom?: number
  pageTo?: number
  headingPath?: string
  /** 命中图片切片时的原图标记（T-KB-13） */
  mediaUrl?: string
  /** 命中子块时回填的父块正文（T-KB-14） */
  parentContent?: string
}

const props = defineProps<{
  visible: boolean
  kb: KnowledgeBase | null
  serverMode: boolean
}>()

const emit = defineEmits<{ close: [] }>()

const form = reactive({
  query: '',
  topK: 5,
  keywordWeight: 0.4,
  rerankEnabled: true,
  compareRerank: false,
  includeVector: true
})
const searching = ref(false)
const results = ref<RetrievalHit[]>([])
/** 重排前快照：用于对比重排收益 */
const beforeRerank = ref<KnowledgeHit[]>([])
const meta = ref<KnowledgeRetrieveResult | null>(null)
const costMs = ref(0)

/** 每次打开清空上一次问题、命中结果与耗时，避免跨知识库串数据 */
watch(
  () => props.visible,
  shown => {
    if (!shown) return
    form.query = ''
    form.topK = 5
    // 关键词权重默认取后端默认值 0.4
    form.keywordWeight = 0.4
    results.value = []
    beforeRerank.value = []
    meta.value = null
    costMs.value = 0
  }
)

function close() {
  emit('close')
}

/** 命中片段转视图：补齐溯源字段，供模板直接渲染 */
function toHitViews(hits: KnowledgeHit[]): RetrievalHit[] {
  return hits.map(h => ({
    id: `${h.kbId}-${h.docId}-${h.chunkNo}`,
    kbId: h.kbId,
    kbName: h.kbName,
    similarity: h.similarity,
    text: h.text,
    source: h.docName,
    chunkNo: h.chunkNo,
    chunkId: h.chunkId,
    sourceType: h.sourceType,
    sourceUri: h.sourceUri,
    pageFrom: h.pageFrom,
    pageTo: h.pageTo,
    headingPath: h.headingPath,
    mediaUrl: h.mediaUrl,
    parentContent: h.parentContent
  }))
}

/** 图片缩略图地址：附带 token，img 标签可直接加载 */
function imageUrl(hit: RetrievalHit) {
  return hit.kbId && hit.chunkId ? runtime.knowledgeImageUrl(hit.kbId, hit.chunkId) : ''
}

/** 执行检索测试：按测试台参数调用真实检索接口，回填命中、重排快照与元信息 */
async function runSearch() {
  const kb = props.kb
  const query = form.query.trim()
  if (!kb) return
  if (!query) {
    Message.warning('请输入需要检索的问题')
    return
  }
  searching.value = true
  results.value = []
  beforeRerank.value = []
  meta.value = null
  // 后端模式：调用真实知识库检索，返回带引用来源与溯源信息的命中片段
  if (props.serverMode) {
    try {
      const res = await runtime.retrieveKnowledge({
        query,
        kbIds: [kb.id],
        topK: form.topK,
        keywordWeight: form.keywordWeight,
        rerankEnabled: form.rerankEnabled,
        compareRerank: form.compareRerank,
        includeVector: form.includeVector
      })
      meta.value = res
      results.value = toHitViews(res.hits)
      beforeRerank.value = res.beforeRerank ?? []
      costMs.value = res.costMs
    } catch (e) {
      Message.error((e as Error).message || '检索失败')
    } finally {
      searching.value = false
    }
    return
  }
  // 模拟检索耗时，让加载态与真实网关行为一致
  await new Promise(resolve => setTimeout(resolve, 700))
  // 模拟召回内容：分别覆盖制度条文、实施细则与历史案例三类典型命中，便于演示引用效果
  const snippets = [
    `根据《${kb.name}》相关规定：${query} 应按照「申请—归口审核—执行—留痕」四步完成，涉及高风险动作时须补充人工确认记录。`,
    `《${kb.name}》实施细则指出：同类事项由${kb.department}统一归口，跨部门协作需在流程中明确责任人与完成时限，并保留审批凭证。`,
    `历史执行案例：针对「${query}」，建议先查阅最新版本制度与权限矩阵，再按标准化模板提交材料，避免因版本过期导致驳回。`
  ]
  // 固定相似度与切片号样例：相似度越高排序越靠前，用于直观展示召回质量
  const similarities = [0.932, 0.887, 0.824]
  const chunkNos = [128, 346, 512]
  results.value = snippets.map((text, i) => ({
    id: `${kb.id}-hit-${i}`,
    kbName: kb.name,
    similarity: similarities[i]!,
    text,
    source: `${kb.department}-${kb.name}-${i + 1}.pdf`,
    chunkNo: chunkNos[i]!,
    pageFrom: i + 1,
    pageTo: i + 2,
    headingPath: `第${i + 1}章 / 总则`
  }))
  costMs.value = 640 + Math.floor(Math.random() * 180)
  searching.value = false
}
</script>

<style scoped>
.test-wrap {
  padding-bottom: 8px;
}
.cite-item {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
}
.cite-item b {
  font-size: 12.5px;
}
.cite-item p {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.7;
  margin: 6px 0;
}
.cite-item :deep(mark) {
  background: var(--warning-bg);
  color: inherit;
  padding: 0 1px;
  border-radius: 2px;
}
.test-ctrl {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 12px;
}
.ctrl-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.test-switch {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 8px;
  flex-wrap: wrap;
}
.meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}
.uri-text {
  word-break: break-all;
  opacity: 0.8;
}
.rerank-box {
  margin-top: 12px;
}
.rerank-line {
  padding: 2px 0;
}
.ml16 {
  margin-left: 16px;
}
/* 图片切片缩略图（T-KB-13） */
.hit-image {
  margin: 6px 0;
}
.hit-image img {
  max-width: 220px;
  max-height: 150px;
  border-radius: 6px;
  border: 1px solid var(--line-2);
  object-fit: cover;
  display: block;
}
/* 父块上下文（T-KB-14） */
.parent-box {
  margin: 6px 0;
  border: 1px dashed var(--line-2);
  border-radius: 6px;
  padding: 6px 8px;
  background: var(--fill-1);
}
.parent-box summary {
  cursor: pointer;
  color: var(--primary, #165dff);
}
.parent-text {
  font-size: 12px;
  color: var(--ink-2);
  line-height: 1.7;
  margin: 6px 0 0;
  white-space: pre-wrap;
}
</style>
