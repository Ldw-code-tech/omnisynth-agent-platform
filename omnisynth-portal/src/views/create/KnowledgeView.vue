<template>
  <div class="knowledge">
    <div class="page-head">
      <div>
        <h1>知识库管理</h1>
      </div>
      <div class="acts">
        <a-button class="mr8" @click="opsVisible = true">
          <template #icon><icon-tool /></template>运维与迁移
        </a-button>
        <a-button type="primary" @click="openCreate()">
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
      </div>
      <div class="stat-card">
        <div class="k">
          文档总数
          <div class="stat-icon"><icon-file /></div>
        </div>
        <div class="v">{{ metrics.docs.toLocaleString() }}<small>篇</small></div>
      </div>
      <div class="stat-card">
        <div class="k">
          切片总数
          <div class="stat-icon"><icon-storage /></div>
        </div>
        <div class="v">{{ metrics.chunks.toLocaleString() }}<small>段</small></div>
      </div>
      <div class="stat-card">
        <div class="k">
          向量化完成率
          <div class="stat-icon"><icon-thunderbolt /></div>
        </div>
        <div class="v">{{ metrics.vectorRate }}<small>%</small></div>
      </div>
    </div>

    <!-- 配额用量（T-KB-08）：存储 / 文档数 / 今日检索次数，超限时后端直接拦截 -->
    <div v-if="quota" class="quota-bar">
      <div class="row between">
        <span class="small">
          存储 {{ formatBytes(quota.storageUsedBytes) }} /
          {{ quota.storageLimitBytes ? formatBytes(quota.storageLimitBytes) : '不限' }}
          <span class="muted">（{{ quota.storagePercent }}%）</span>
        </span>
        <span class="small">
          文档 {{ quota.docUsed }} / {{ quota.docLimit || '不限' }} 篇
        </span>
        <span class="small">
          今日检索 {{ quota.retrieveUsedToday }} / {{ quota.retrievePerDay || '不限' }} 次
        </span>
      </div>
      <a-progress
        :percent="Math.min(100, quota.storagePercent) / 100"
        :show-text="false"
        size="small"
        class="mt8"
      />
    </div>

    <!-- 知识库列表：展示归属、文档/切片规模、检索方式、可见性与绑定智能体 -->
    <KnowledgeTable
      :list="list"
      :loading="loading"
      @test="openTest"
      @docs="openDocs"
      @edit="openCreate"
      @detail="openDetail"
      @remove="removeKb"
    />

    <!-- 新建 / 编辑知识库：切分策略、向量后端、数据分级与访问白名单 -->
    <KnowledgeFormModal
      :visible="createVisible"
      :model-value="editingKb"
      :server-mode="serverMode"
      @close="createVisible = false"
      @saved="reload"
      @mock-save="createMockKb"
    />

    <!-- 检索测试台：关键词权重、重排前后对比与溯源信息展示 -->
    <KnowledgeTestDrawer
      :visible="testVisible"
      :kb="testKb"
      :server-mode="serverMode"
      @close="testVisible = false"
    />

    <!-- 文档管理：四路入库与失败重试 -->
    <KnowledgeDocDrawer
      :visible="docVisible"
      :kb="docKb"
      :server-mode="serverMode"
      :file-types="fileTypes"
      @close="docVisible = false"
      @changed="reload"
    />

    <!-- 详情：治理口径与统计看板 -->
    <KnowledgeDetailDrawer
      :visible="detailVisible"
      :kb="detailKb"
      :server-mode="serverMode"
      @close="detailVisible = false"
    />

    <!-- 运维与迁移：向量后端状态与存量补齐 -->
    <KnowledgeOpsDrawer
      :visible="opsVisible"
      :server-mode="serverMode"
      @close="opsVisible = false"
      @migrated="reload"
    />
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 知识库管理（M17 全功能补齐）
 * 页面职责：统一管理企业知识库的配置（切分策略 / 向量后端 / 数据分级 / 访问白名单）、
 *           文档四路入库（本地上传 / 网页抓取 / 工作空间 / 第三方数据源）、切片与向量化健康度、
 *           检索测试台（关键词权重、重排前后对比、溯源定位）以及运维迁移入口。
 * 用户场景：知识运营人员盘点知识资产并调整切分与向量配置；开发者用检索测试台验证召回质量；
 *           运维人员观察向量后端健康状态并补偿存量向量。
 * 数据来源：后端可用时全部走 runtime.* 真实接口；不可用时回退 api.listKnowledge() 的本地 Mock 数据。
 * 关键交互：新建/编辑知识库、四路文档入库、切分预览、检索测试、失败重试、删除、重建索引、存量迁移。
 * 降级说明：向量后端不可用时后端自动回退内置内存实现，前端仅展示状态，不阻断检索。
 * 结构说明：页面拆分为 knowledge/ 下的表格、表单弹窗与四个抽屉组件，本文件只保留列表加载与开关状态。
 */
import { computed, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconBook, IconFile, IconPlus, IconStorage, IconThunderbolt, IconTool } from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { runtime, runtimeAvailable } from '@/api/runtime'
import type { KnowledgeBase, KnowledgeQuota } from '@/types'
import KnowledgeTable from './knowledge/KnowledgeTable.vue'
import KnowledgeFormModal from './knowledge/KnowledgeFormModal.vue'
import KnowledgeTestDrawer from './knowledge/KnowledgeTestDrawer.vue'
import KnowledgeDocDrawer from './knowledge/KnowledgeDocDrawer.vue'
import KnowledgeDetailDrawer from './knowledge/KnowledgeDetailDrawer.vue'
import KnowledgeOpsDrawer from './knowledge/KnowledgeOpsDrawer.vue'

// 知识库全量列表：指标卡、表格与抽屉均复用该数据
const list = ref<KnowledgeBase[]>([])
// 表格加载标记，首次请求完成前展示骨架/占位
const loading = ref(true)
// 是否为后端真实模式：true 时新建/上传/检索均走后端，false 回退一期 Mock
const serverMode = ref(false)
// 支持的文件类型：由后端解析器注册表返回，用于上传提示
const fileTypes = ref<string[]>([])

// 新建/编辑弹窗
const createVisible = ref(false)
// 编辑中的知识库快照：为空表示新建
const editingKb = ref<KnowledgeBase | null>(null)
// 检索测试抽屉
const testVisible = ref(false)
const testKb = ref<KnowledgeBase | null>(null)
// 文档管理抽屉
const docVisible = ref(false)
const docKb = ref<KnowledgeBase | null>(null)
// 详情抽屉
const detailVisible = ref(false)
const detailKb = ref<KnowledgeBase | null>(null)
// 运维与迁移抽屉
const opsVisible = ref(false)
// 知识库配额用量（T-KB-08）：存储 / 文档数 / 今日检索次数
const quota = ref<KnowledgeQuota | null>(null)

/** 配额用量拉取：失败不阻断页面，仅隐藏配额条 */
async function loadQuota() {
  if (!serverMode.value) return
  try {
    quota.value = await runtime.getKnowledgeQuota()
  } catch {
    quota.value = null
  }
}

/** 字节转可读体积：配额条展示用 */
function formatBytes(bytes: number): string {
  if (!bytes) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024
    unit += 1
  }
  return `${value.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`
}

/** 头部指标：知识库数、文档数、切片数与向量化完成率，用于评估知识资产健康度 */
const metrics = computed(() => {
  const total = list.value.length
  const docs = list.value.reduce((sum, k) => sum + k.docs, 0)
  const chunks = list.value.reduce((sum, k) => sum + k.chunks, 0)
  const vectorized = list.value.filter(k => k.vectorized).length
  // 保留一位小数：完成率反映未完成向量化的知识库占比，便于运营安排补跑任务
  const vectorRate = total ? Math.round((vectorized / total) * 1000) / 10 : 0
  return { total, docs, chunks, vectorRate }
})

/** 重新拉取知识库列表：文档增删、迁移与编辑后统一调用 */
async function reload() {
  try {
    list.value = serverMode.value ? await runtime.listKnowledgeBases() : await api.listKnowledge()
  } catch (e) {
    Message.error((e as Error).message || '知识库列表刷新失败')
  }
  await loadQuota()
}

/** 打开新建/编辑弹窗：传入已存在知识库即为编辑，字段由弹窗内部回填 */
function openCreate(kb?: KnowledgeBase) {
  editingKb.value = kb ?? null
  createVisible.value = true
}

/** 演示模式新建：一期 Mock 接口仅支持名称与可见性 */
async function createMockKb(name: string, visibility: KnowledgeBase['visibility']) {
  try {
    list.value = await api.addKnowledge(name, visibility)
    Message.success(`知识库「${name}」已创建（演示模式）`)
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
  }
}

/** 删除知识库：后端模式下真实删除并刷新，Mock 模式仅提示 */
function removeKb(id: string) {
  const kb = list.value.find(k => k.id === id)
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
      await reload()
      Message.success('知识库已删除')
    }
  })
}

/** 打开检索测试：定位知识库并交给测试台抽屉 */
function openTest(id: string) {
  testKb.value = list.value.find(k => k.id === id) ?? null
  testVisible.value = true
}

/** 打开文档管理抽屉 */
function openDocs(id: string) {
  docKb.value = list.value.find(k => k.id === id) ?? null
  docVisible.value = true
}

/** 打开详情抽屉 */
function openDetail(id: string) {
  detailKb.value = list.value.find(k => k.id === id) ?? null
  detailVisible.value = true
}

// 首次进入拉取知识库列表；后端可用时走真实接口，否则回退一期 Mock
onMounted(async () => {
  loading.value = true
  try {
    serverMode.value = await runtimeAvailable()
    if (serverMode.value) {
      list.value = await runtime.listKnowledgeBases()
      // 文件类型清单用于上传提示，失败不影响主流程
      fileTypes.value = await runtime.listKnowledgeFileTypes().catch(() => [])
      await loadQuota()
    } else {
      list.value = await api.listKnowledge()
    }
  } catch (e) {
    Message.error((e as Error).message || '知识库列表加载失败')
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.quota-bar {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 14px;
  margin-bottom: 12px;
}
</style>
