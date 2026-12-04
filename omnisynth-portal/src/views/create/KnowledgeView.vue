<template>
  <div class="knowledge">
    <div class="page-head">
      <div>
        <h1>知识库管理</h1>
        <div class="desc">
          企业知识的统一入库与检索入口 · 文档入库后自动切片、向量化，供智能体带引用回答
        </div>
      </div>
      <div class="acts">
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>新建知识库
        </a-button>
      </div>
    </div>

    <!-- 指标卡：知识资产规模与向量化健康度 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">
          知识库数
          <div class="stat-icon"><icon-book /></div>
        </div>
        <div class="v">{{ metrics.total }}<small>个</small></div>
        <div class="d">覆盖制度、会议、合同、人事等场景</div>
      </div>
      <div class="stat-card">
        <div class="k">
          文档总数
          <div class="stat-icon"><icon-file /></div>
        </div>
        <div class="v">{{ metrics.docs.toLocaleString() }}<small>篇</small></div>
        <div class="d">支持 Word / PDF / 图片 / 网页</div>
      </div>
      <div class="stat-card">
        <div class="k">
          切片总数
          <div class="stat-icon"><icon-storage /></div>
        </div>
        <div class="v">{{ metrics.chunks.toLocaleString() }}<small>段</small></div>
        <div class="d">按语义与版式自动切分</div>
      </div>
      <div class="stat-card">
        <div class="k">
          向量化完成率
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.vectorRate }}<small>%</small></div>
        <div class="d">未完成的库需补跑向量化任务</div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-h">
        <b>知识库列表</b>
        <span class="small muted">共 {{ list.length }} 个知识库</span>
      </div>
      <a-table
        :data="list"
        :loading="loading"
        :pagination="false"
        row-key="id"
        :scroll="{ x: 1060 }"
      >
        <template #columns>
          <a-table-column title="名称" :width="210">
            <template #cell="{ record }">
              <div class="tbl-title">{{ record.name }}</div>
              <div class="tbl-sub">Owner {{ record.owner }}</div>
            </template>
          </a-table-column>
          <a-table-column title="归属部门" data-index="department" :width="120" />
          <a-table-column title="文档 / 切片" :width="140">
            <template #cell="{ record }">
              <span class="mono">{{ record.docs }}</span>
              <span class="muted"> / </span>
              <span class="mono">{{ record.chunks.toLocaleString() }}</span>
            </template>
          </a-table-column>
          <a-table-column title="检索方式" :width="110">
            <template #cell="{ record }">
              <span class="chip">{{ record.retrieval }}</span>
            </template>
          </a-table-column>
          <a-table-column title="可见性" :width="90">
            <template #cell="{ record }">
              <span class="chip" :class="visibilityClass(record.visibility)">{{
                record.visibility
              }}</span>
            </template>
          </a-table-column>
          <a-table-column title="绑定智能体" :width="100">
            <template #cell="{ record }">
              <span class="mono">{{ record.boundAgents }}</span
              ><span class="small muted"> 个</span>
            </template>
          </a-table-column>
          <a-table-column title="更新时间" :width="110">
            <template #cell="{ record }"
              ><span class="small muted">{{ record.updatedAt }}</span></template
            >
          </a-table-column>
          <a-table-column title="操作" :width="150" fixed="right">
            <template #cell="{ record }">
              <a-link @click="openTest(record.id)">检索测试</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openDetail(record.id)">详情</a-link>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 新建知识库：一期仅录入基础元数据，文档上传与向量化在详情中继续 -->
    <a-modal
      v-model:visible="createVisible"
      title="新建知识库"
      :width="520"
      ok-text="创建"
      @ok="submitCreate"
    >
      <a-form :model="createForm" layout="vertical">
        <a-form-item label="知识库名称" required>
          <a-input
            v-model="createForm.name"
            placeholder="例如：2026 年度制度与流程库"
            allow-clear
          />
        </a-form-item>
        <a-form-item label="可见性">
          <a-select v-model="createForm.visibility">
            <a-option v-for="v in VISIBILITIES" :key="v" :value="v">{{ v }}</a-option>
          </a-select>
          <template #extra>
            <span class="small muted">机密库仅对授权角色开放，命中后将强制记录检索审计。</span>
          </template>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 检索测试：模拟召回 3 条带引用片段，用于验证知识库效果 -->
    <a-drawer v-model:visible="testVisible" :width="480" :footer="false">
      <template #title>
        <span
          >检索测试<span class="muted small"> · {{ testKb?.name || '未选择知识库' }}</span></span
        >
      </template>
      <div v-if="testKb" class="test-wrap">
        <div class="notice info">
          <icon-search />
          将按「{{ testKb.retrieval }}」召回 Top 3 片段，并返回引用来源与相似度。
        </div>
        <a-textarea
          v-model="testQuery"
          placeholder="输入业务问题，例如：外部会议接待的费用标准是多少？"
          :rows="3"
          allow-clear
        />
        <div class="row between mt12">
          <span class="small muted"
            >切片 {{ testKb.chunks.toLocaleString() }} · 文档 {{ testKb.docs }} 篇</span
          >
          <a-button type="primary" :loading="searching" @click="runSearch">
            <template #icon><icon-search /></template>开始检索
          </a-button>
        </div>

        <a-divider />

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
            <p>{{ r.text }}</p>
            <span class="small muted">来源：{{ r.source }} · Chunk #{{ r.chunkNo }}</span>
          </div>
        </div>
      </div>
    </a-drawer>

    <!-- 知识库详情：生产环境可在此继续文档管理与向量化任务 -->
    <a-drawer v-model:visible="detailVisible" title="知识库详情" :width="440" :footer="false">
      <div v-if="detailKb">
        <div class="detail-title">{{ detailKb.name }}</div>
        <a-descriptions :data="detailRows" :column="1" bordered size="small" />
        <div class="mt16">
          <div class="row between small">
            <span>向量化进度</span>
            <span>{{ detailKb.vectorized ? '100%' : '0%' }}</span>
          </div>
          <div class="bar mt8">
            <i :style="{ width: detailKb.vectorized ? '100%' : '0%' }"></i>
          </div>
        </div>
        <a-button class="mt16" long type="primary" @click="openTest(detailKb.id)">
          <template #icon><icon-search /></template>打开检索测试
        </a-button>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 知识库管理
 * 用户场景：知识运营人员查看各业务知识库的文档/切片规模、检索方式与可见性，
 * 新建知识库；开发者用「检索测试」快速验证召回效果与引用是否准确。
 * 开发逻辑：列表来自 api.listKnowledge；新建调用 api.addKnowledge（写入本地 Mock 库）；
 * 检索测试为前端模拟，返回 3 条带知识库名、相似度与来源的引用片段。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message } from '@arco-design/web-vue'
import {
  IconBook,
  IconFile,
  IconPlus,
  IconSearch,
  IconStorage,
  IconThunderbolt,
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { KnowledgeBase } from '@/types'

interface RetrievalHit {
  id: string
  kbName: string
  similarity: number
  text: string
  source: string
  chunkNo: number
}

const VISIBILITIES: KnowledgeBase['visibility'][] = ['公开', '内部', '机密']

const list = ref<KnowledgeBase[]>([])
const loading = ref(true)

const metrics = computed(() => {
  const total = list.value.length
  const docs = list.value.reduce((sum, k) => sum + k.docs, 0)
  const chunks = list.value.reduce((sum, k) => sum + k.chunks, 0)
  const vectorized = list.value.filter((k) => k.vectorized).length
  const vectorRate = total ? Math.round((vectorized / total) * 1000) / 10 : 0
  return { total, docs, chunks, vectorRate }
})

const createVisible = ref(false)
const createForm = reactive({
  name: '',
  visibility: '内部',
})

function openCreate() {
  createForm.name = ''
  createForm.visibility = '内部'
  createVisible.value = true
}

async function submitCreate() {
  const name = createForm.name.trim()
  if (!name) {
    Message.warning('请填写知识库名称')
    return
  }
  list.value = await api.addKnowledge(name, createForm.visibility as KnowledgeBase['visibility'])
  createVisible.value = false
  Message.success(`知识库「${name}」已创建，可在详情中上传文档并触发向量化`)
}

function visibilityClass(v: KnowledgeBase['visibility']): string {
  return v === '公开' ? 'success' : v === '机密' ? 'danger' : 'primary'
}

/* ---------------- 检索测试 ---------------- */
const testVisible = ref(false)
const testKb = ref<KnowledgeBase | null>(null)
const testQuery = ref('')
const searching = ref(false)
const results = ref<RetrievalHit[]>([])
const costMs = ref(0)

function openTest(id: string) {
  testKb.value = list.value.find((k) => k.id === id) ?? null
  testQuery.value = ''
  results.value = []
  costMs.value = 0
  testVisible.value = true
}

async function runSearch() {
  const kb = testKb.value
  const query = testQuery.value.trim()
  if (!kb) return
  if (!query) {
    Message.warning('请输入需要检索的问题')
    return
  }
  searching.value = true
  results.value = []
  // 模拟检索耗时，让加载态与真实网关行为一致
  await new Promise((resolve) => setTimeout(resolve, 700))
  const snippets = [
    `根据《${kb.name}》相关规定：${query} 应按照「申请—归口审核—执行—留痕」四步完成，涉及高风险动作时须补充人工确认记录。`,
    `《${kb.name}》实施细则指出：同类事项由${kb.department}统一归口，跨部门协作需在流程中明确责任人与完成时限，并保留审批凭证。`,
    `历史执行案例：针对「${query}」，建议先查阅最新版本制度与权限矩阵，再按标准化模板提交材料，避免因版本过期导致驳回。`,
  ]
  const similarities = [0.932, 0.887, 0.824]
  const chunkNos = [128, 346, 512]
  results.value = snippets.map((text, i) => ({
    id: `${kb.id}-hit-${i}`,
    kbName: kb.name,
    similarity: similarities[i] ?? 0.8,
    text,
    source: `${kb.department}-${kb.name}-${i + 1}.pdf`,
    chunkNo: chunkNos[i] ?? 0,
  }))
  costMs.value = 640 + Math.floor(Math.random() * 180)
  searching.value = false
}

/* ---------------- 详情 ---------------- */
const detailVisible = ref(false)
const detailKb = ref<KnowledgeBase | null>(null)

const detailRows = computed(() => {
  const kb = detailKb.value
  if (!kb) return []
  return [
    { label: '归属部门', value: kb.department },
    { label: '负责人', value: kb.owner },
    { label: '文档 / 切片', value: `${kb.docs} 篇 / ${kb.chunks.toLocaleString()} 段` },
    { label: '检索方式', value: kb.retrieval },
    { label: '可见性', value: kb.visibility },
    { label: '绑定智能体', value: `${kb.boundAgents} 个` },
    { label: '更新时间', value: kb.updatedAt },
  ]
})

function openDetail(id: string) {
  detailKb.value = list.value.find((k) => k.id === id) ?? null
  detailVisible.value = true
}

onMounted(async () => {
  list.value = await api.listKnowledge()
  loading.value = false
})
</script>

<style scoped>
.test-wrap {
  padding-bottom: 8px;
}
.cite-item {
  border: 1px solid var(--line-2);
  background: #fafbfc;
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
.detail-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 12px;
}
</style>
