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

    <!-- 知识库列表：展示归属、文档/切片规模、检索方式、可见性与绑定智能体，支持检索测试与详情 -->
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
          <a-table-column title="操作" :width="230" fixed="right">
            <template #cell="{ record }">
              <a-link @click="openTest(record.id)">检索测试</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openDocs(record.id)">文档</a-link>
              <a-divider direction="vertical" />
              <a-link @click="openDetail(record.id)">详情</a-link>
              <a-divider direction="vertical" />
              <a-link status="danger" @click="removeKb(record.id)">删除</a-link>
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
            <p v-html="highlight(r.text)"></p>
            <span class="small muted">来源：{{ r.source }} · Chunk #{{ r.chunkNo }}</span>
          </div>
        </div>
      </div>
    </a-drawer>

    <!-- 文档管理：二期真实上传与切片；后端不可用时给出提示 -->
    <a-drawer v-model:visible="docVisible" :width="520" :footer="false">
      <template #title>
        <span>文档管理<span class="muted small"> · {{ docKb?.name || '' }}</span></span>
      </template>
      <div v-if="docKb" class="test-wrap">
        <div class="notice info">
          <icon-file />
          支持 UTF-8 文本 / Markdown，入库后自动切片，可在检索测试中验证召回效果。
        </div>
        <div class="row between mt12" style="gap: 8px">
          <a-input v-model="uploadForm.fileName" placeholder="文件名，例如：会议制度.txt" allow-clear style="flex: 1" />
          <a-button type="primary" :loading="uploading" @click="submitUpload">
            <template #icon><icon-plus /></template>上传并切分
          </a-button>
        </div>
        <a-textarea
          v-model="uploadForm.content"
          class="mt8"
          placeholder="粘贴文档正文内容（UTF-8 文本）"
          :rows="6"
        />
        <a-divider />
        <div class="row between mb8">
          <span class="small muted">已有文档 {{ docList.length }} 篇</span>
          <a-link v-if="serverMode" @click="refreshDocs">刷新状态</a-link>
        </div>
        <div v-if="!docList.length" class="empty-box">
          <icon-file :size="24" />
          <div class="mt8">
            {{ serverMode ? '暂无文档，先上传一篇试试' : '演示环境未接入文档管理，请连接后端服务' }}
          </div>
        </div>
        <div v-for="d in docList" :key="d.id" class="cite-item">
          <div class="row between">
            <b>{{ d.fileName }}</b>
            <span class="chip" :class="docStatusClass(d.status)">{{ d.status }}</span>
          </div>
          <span class="small muted"
            >类型 {{ d.fileType }} · 大小 {{ d.sizeBytes }} B · {{ d.chunks }} 段 ·
            {{ d.uploadedAt }}</span
          >
          <div v-if="d.errorMessage" class="small error-text">失败原因：{{ d.errorMessage }}</div>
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
 * 创建中心 / 知识库管理
 * 页面职责：统一管理企业知识库的文档/切片规模、检索方式、可见性与绑定智能体数量，
 *           并提供新建、详情查看与检索测试能力。
 * 用户场景：知识运营人员盘点知识资产与向量化健康度；开发者用检索测试验证召回片段与引用来源。
 * 数据来源：后端可用时走 runtime.listKnowledgeBases / createKnowledgeBase / retrieveKnowledge 等真实接口；
 *           后端不可用时自动回退 api.listKnowledge() 的本地 Mock 数据。
 * 关键交互：新建知识库、文档上传与切分、检索测试（真实召回 Top3 带引用片段）、删除知识库、详情查看。
 * 二期边界（P2-B）：文档以 UTF-8 文本 / Markdown 入库，按固定窗口切分并抽取关键词；
 *           向量检索能力已预留接口与配置，默认降级为关键词检索，保证无向量库环境可运行。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import {
  IconBook,
  IconFile,
  IconPlus,
  IconSearch,
  IconStorage,
  IconThunderbolt,
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { runtime, runtimeAvailable } from '@/api/runtime'
import type { KnowledgeBase, KnowledgeDocView } from '@/types'

interface RetrievalHit {
  id: string
  kbName: string
  similarity: number
  text: string
  source: string
  chunkNo: number
}

// 可见性决定数据分级：机密库仅授权角色可用，并在检索时强制记录审计
const VISIBILITIES: KnowledgeBase['visibility'][] = ['公开', '内部', '机密']

// 知识库全量列表：指标卡、表格与抽屉均复用该数据
const list = ref<KnowledgeBase[]>([])
// 表格加载标记，首次请求完成前展示骨架/占位
const loading = ref(true)
// 是否为后端真实模式：true 时新建/上传/检索均走后端，false 回退一期 Mock
const serverMode = ref(false)

/** 头部指标：知识库数、文档数、切片数与向量化完成率，用于评估知识资产健康度 */
const metrics = computed(() => {
  const total = list.value.length
  const docs = list.value.reduce((sum, k) => sum + k.docs, 0)
  const chunks = list.value.reduce((sum, k) => sum + k.chunks, 0)
  const vectorized = list.value.filter((k) => k.vectorized).length
  // 保留一位小数：完成率反映未完成向量化的知识库占比，便于运营安排补跑任务
  const vectorRate = total ? Math.round((vectorized / total) * 1000) / 10 : 0
  return { total, docs, chunks, vectorRate }
})

// 新建知识库弹窗可见性
const createVisible = ref(false)
// 新建表单：一期只采集名称与可见性，其余字段由后端按默认值补齐
const createForm = reactive({
  name: '',
  visibility: '内部',
})

/** 打开新建弹窗：重置为默认「内部」可见性，避免沿用上次选择 */
function openCreate() {
  createForm.name = ''
  createForm.visibility = '内部'
  createVisible.value = true
}

/** 新建知识库：名称必填，提交后由接口返回完整列表并交由表格渲染 */
async function submitCreate() {
  const name = createForm.name.trim()
  if (!name) {
    Message.warning('请填写知识库名称')
    return
  }
  if (serverMode.value) {
    await runtime.createKnowledgeBase({
      name,
      visibility: createForm.visibility as KnowledgeBase['visibility'],
    })
    list.value = await runtime.listKnowledgeBases()
    createVisible.value = false
    Message.success(`知识库「${name}」已创建，可在「文档」中上传内容并测试检索`)
    return
  }
  list.value = await api.addKnowledge(name, createForm.visibility as KnowledgeBase['visibility'])
  createVisible.value = false
  Message.success(`知识库「${name}」已创建，可在详情中上传文档并触发向量化`)
}

/** 删除知识库：后端模式下真实删除并刷新，Mock 模式仅提示 */
function removeKb(id: string) {
  const kb = list.value.find((k) => k.id === id)
  if (!kb) return
  if (!serverMode.value) {
    Message.warning('演示环境暂不支持删除，请连接后端服务后操作')
    return
  }
  Modal.confirm({
    title: '删除知识库',
    content: `确认删除「${kb.name}」？其文档与切片将一并清理，操作不可恢复。`,
    okText: '删除',
    cancelText: '取消',
    onOk: async () => {
      await runtime.deleteKnowledgeBase(id)
      list.value = await runtime.listKnowledgeBases()
      Message.success('知识库已删除')
    },
  })
}

/** 可见性配色：公开安全、机密高危、内部主色，和治理中心的数据分级口径保持一致 */
function visibilityClass(v: KnowledgeBase['visibility']): string {
  return v === '公开' ? 'success' : v === '机密' ? 'danger' : 'primary'
}

/** 文档状态配色：已完成绿色、失败红色、处理中橙色 */
function docStatusClass(status: string): string {
  return status === '已完成' ? 'success' : status === '失败' ? 'danger' : 'warning'
}

/** 转义 HTML：文档内容可能包含尖括号等字符，高亮前必须转义，避免 XSS */
function escapeHtml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/** 转义正则元字符：查询词可能包含 () [] 等符号 */
function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/**
 * 检索结果关键词高亮。
 * 先转义正文，再把查询词包装成 <mark>；查询词按空白与常见标点拆分，
 * 长度不足 2 的片段不参与高亮，避免单字造成满屏标记。
 */
function highlight(text: string): string {
  const safe = escapeHtml(text || '')
  const query = testQuery.value.trim()
  if (!query) {
    return safe
  }
  const terms = Array.from(new Set([query, ...query.split(/[\s，。？！、；：,.;:!?]+/)]))
    .filter((term) => term.length >= 2)
    .sort((a, b) => b.length - a.length)
    .map(escapeRegExp)
  if (!terms.length) {
    return safe
  }
  return safe.replace(new RegExp(`(${terms.join('|')})`, 'gi'), '<mark>$1</mark>')
}

/* ---------------- 检索测试 ---------------- */
// 检索测试抽屉可见性
const testVisible = ref(false)
// 当前测试的知识库；为 null 时抽屉只展示标题，不渲染表单
const testKb = ref<KnowledgeBase | null>(null)
// 检索问题文本，与输入框双向绑定
const testQuery = ref('')
// 检索中标记：控制按钮 loading
const searching = ref(false)
// 召回片段列表；为空时展示引导空态
const results = ref<RetrievalHit[]>([])
// 模拟检索耗时，展示在命中数量旁
const costMs = ref(0)

/** 打开检索测试：清空上一次问题、命中结果与耗时，避免跨知识库串数据 */
function openTest(id: string) {
  testKb.value = list.value.find((k) => k.id === id) ?? null
  testQuery.value = ''
  results.value = []
  costMs.value = 0
  testVisible.value = true
}

/** 执行检索测试：校验问题必填后，模拟混合检索召回 Top 3 片段并回填相似度与来源 */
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
  // 后端模式：调用真实知识库检索，返回带引用来源的命中片段
  if (serverMode.value) {
    try {
      const res = await runtime.retrieveKnowledge({ query, kbIds: [kb.id], topK: 3 })
      results.value = res.hits.map((h) => ({
        id: `${h.kbId}-${h.docId}-${h.chunkNo}`,
        kbName: h.kbName,
        similarity: h.similarity,
        text: h.text,
        source: h.docName,
        chunkNo: h.chunkNo,
      }))
      costMs.value = res.costMs
    } catch (e) {
      Message.error((e as Error).message || '检索失败')
    } finally {
      searching.value = false
    }
    return
  }
  // 模拟检索耗时，让加载态与真实网关行为一致
  await new Promise((resolve) => setTimeout(resolve, 700))
  // 模拟召回内容：分别覆盖制度条文、实施细则与历史案例三类典型命中，便于演示引用效果
  const snippets = [
    `根据《${kb.name}》相关规定：${query} 应按照「申请—归口审核—执行—留痕」四步完成，涉及高风险动作时须补充人工确认记录。`,
    `《${kb.name}》实施细则指出：同类事项由${kb.department}统一归口，跨部门协作需在流程中明确责任人与完成时限，并保留审批凭证。`,
    `历史执行案例：针对「${query}」，建议先查阅最新版本制度与权限矩阵，再按标准化模板提交材料，避免因版本过期导致驳回。`,
  ]
  // 固定相似度与切片号样例：相似度越高排序越靠前，用于直观展示召回质量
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
// 详情抽屉可见性
const detailVisible = ref(false)
// 详情抽屉展示的知识库快照
const detailKb = ref<KnowledgeBase | null>(null)

// 描述列表数据：把知识库字段整理成标签/值结构，避免模板里堆叠取值逻辑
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

/** 打开详情抽屉：从列表定位知识库，用于查看向量化进度与基础属性 */
function openDetail(id: string) {
  detailKb.value = list.value.find((k) => k.id === id) ?? null
  detailVisible.value = true
}

/* ---------------- 文档管理 ---------------- */
// 文档抽屉可见性
const docVisible = ref(false)
// 当前管理的知识库
const docKb = ref<KnowledgeBase | null>(null)
// 文档列表
const docList = ref<KnowledgeDocView[]>([])
// 上传表单：文件名与正文
const uploadForm = reactive({ fileName: '', content: '' })
// 上传中标记
const uploading = ref(false)

/** 打开文档抽屉：后端模式下拉取文档列表，Mock 模式仅展示提示 */
async function openDocs(id: string) {
  docKb.value = list.value.find((k) => k.id === id) ?? null
  docList.value = []
  uploadForm.fileName = `${docKb.value?.name || '知识文档'}.txt`
  uploadForm.content = ''
  docVisible.value = true
  if (serverMode.value) {
    try {
      docList.value = await runtime.listKnowledgeDocs(id)
    } catch (e) {
      Message.error((e as Error).message || '文档列表加载失败')
    }
  }
}

/** 刷新文档状态：异步入库完成后可看到切片数与最终状态 */
async function refreshDocs() {
  if (!docKb.value) return
  try {
    docList.value = await runtime.listKnowledgeDocs(docKb.value.id)
    list.value = await runtime.listKnowledgeBases()
  } catch (e) {
    Message.error((e as Error).message || '文档列表刷新失败')
  }
}

/** 上传文档：校验正文后提交，后台异步切分与向量化 */
async function submitUpload() {
  const kb = docKb.value
  if (!kb) return
  if (!serverMode.value) {
    Message.warning('演示环境未接入文档管理，请连接后端服务后操作')
    return
  }
  if (!uploadForm.content.trim()) {
    Message.warning('请粘贴文档正文内容')
    return
  }
  uploading.value = true
  try {
    const fileName = uploadForm.fileName.trim() || `${kb.name}.txt`
    await runtime.uploadKnowledgeDocument(kb.id, { fileName, content: uploadForm.content })
    docList.value = await runtime.listKnowledgeDocs(kb.id)
    list.value = await runtime.listKnowledgeBases()
    uploadForm.content = ''
    Message.success(`文档「${fileName}」已提交，后台正在切分与向量化`)
    // 异步入库通常在一秒内完成，稍后自动刷新一次让用户看到最终状态
    setTimeout(() => {
      refreshDocs()
    }, 1500)
  } catch (e) {
    Message.error((e as Error).message || '上传失败')
  } finally {
    uploading.value = false
  }
}

// 首次进入拉取知识库列表；后端可用时走真实接口，否则回退一期 Mock
onMounted(async () => {
  loading.value = true
  try {
    serverMode.value = await runtimeAvailable()
    list.value = serverMode.value ? await runtime.listKnowledgeBases() : await api.listKnowledge()
  } catch (e) {
    Message.error((e as Error).message || '知识库列表加载失败')
  } finally {
    loading.value = false
  }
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
.cite-item :deep(mark) {
  background: #fff3b0;
  color: inherit;
  padding: 0 1px;
  border-radius: 2px;
}
.error-text {
  color: #f53f3f;
  font-size: 11.5px;
  margin-top: 4px;
}
.detail-title {
  font-size: 15px;
  font-weight: 600;
  margin-bottom: 12px;
}
</style>
