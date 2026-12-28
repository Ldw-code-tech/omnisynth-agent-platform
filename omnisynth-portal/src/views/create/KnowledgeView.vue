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

    <!-- 配额用量（T-KB-08）：存储 / 文档 / 今日检索拆成三块，各自用进度条展示，超限时后端直接拦截 -->
    <div v-if="quota" class="quota-grid">
      <div class="quota-card">
        <div class="quota-head">
          <span class="quota-label">存储空间</span>
          <span class="quota-pct" :class="quotaLevel(quota.storagePercent)">
            {{ quota.storageLimitBytes ? quota.storagePercent + '%' : '不限' }}
          </span>
        </div>
        <div class="quota-val">
          {{ formatBytes(quota.storageUsedBytes) }}
          <span class="muted">/ {{ quota.storageLimitBytes ? formatBytes(quota.storageLimitBytes) : '不限' }}</span>
        </div>
        <a-progress
          :percent="Math.min(100, quota.storagePercent) / 100"
          :show-text="false"
          size="small"
          :color="quotaColor(quota.storagePercent)"
        />
      </div>
      <div class="quota-card">
        <div class="quota-head">
          <span class="quota-label">文档数量</span>
          <span class="quota-pct" :class="quotaLevel(quota.docPercent)">
            {{ quota.docLimit ? quota.docPercent + '%' : '不限' }}
          </span>
        </div>
        <div class="quota-val">
          {{ quota.docUsed }}
          <span class="muted">/ {{ quota.docLimit || '不限' }} 篇</span>
        </div>
        <a-progress
          :percent="Math.min(100, quota.docPercent) / 100"
          :show-text="false"
          size="small"
          :color="quotaColor(quota.docPercent)"
        />
      </div>
      <div class="quota-card">
        <div class="quota-head">
          <span class="quota-label">今日检索</span>
          <span class="quota-pct" :class="quotaLevel(retrievePercent)">
            {{ quota.retrievePerDay ? retrievePercent + '%' : '不限' }}
          </span>
        </div>
        <div class="quota-val">
          {{ quota.retrieveUsedToday }}
          <span class="muted">/ {{ quota.retrievePerDay || '不限' }} 次</span>
        </div>
        <a-progress
          :percent="Math.min(100, retrievePercent) / 100"
          :show-text="false"
          size="small"
          :color="quotaColor(retrievePercent)"
        />
      </div>
    </div>

    <!-- 列表区域（T-KB-18 原型还原）：左侧空间筛选栏 + 右侧卡片视图 -->
    <div class="kb-layout">
      <aside class="kb-side">
        <div class="kb-side-title">空间</div>
        <div
          v-for="s in SCOPES"
          :key="s.value"
          class="kb-space"
          :class="{ active: scope === s.value }"
          @click="switchScope(s.value)"
        >
          <span>{{ s.label }}</span>
          <span class="kb-count">{{ scopeCounts[s.value] }}</span>
        </div>
      </aside>
      <div class="kb-main">
        <div class="row between kb-main-head">
          <div>
            <b>{{ currentScopeLabel }}</b>
            <span class="small muted"> 共 {{ list.length }} 个</span>
          </div>
          <div class="row gap8">
            <a-select v-model="sort" size="small" style="width: 150px" @change="reload">
              <a-option v-if="scope === 'recent'" value="visitedAt">排序：访问时间</a-option>
              <a-option value="updatedAt">排序：更新时间</a-option>
              <a-option value="createdAt">排序：创建时间</a-option>
              <a-option value="name">排序：名称</a-option>
            </a-select>
            <a-button size="small" @click="toggleOrder">
              {{ order === 'desc' ? '↓ 降序' : '↑ 升序' }}
            </a-button>
          </div>
        </div>
        <a-spin :loading="loading" style="width: 100%">
          <div v-if="list.length" class="kb-grid">
            <KnowledgeCard
              v-for="kb in list"
              :key="kb.id"
              :kb="kb"
              :visited-mode="scope === 'recent'"
              @test="openTest"
              @docs="openDocs"
              @detail="openDetail"
              @edit="openCreate"
              @remove="removeKb"
              @favorite="toggleFavorite"
            />
          </div>
          <div v-else-if="!loading" class="kb-empty">
            <icon-book :size="28" />
            <div class="mt8">当前筛选下暂无知识库</div>
            <div class="small muted mt4">切换左侧空间，或点击右上角「新建知识库」开始沉淀知识资产</div>
          </div>
        </a-spin>
      </div>
    </div>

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

    <!-- 上传任务面板（T-KB-16）：右下角常驻，多文件上传进度与解析状态 -->
    <UploadTaskPanel @open-docs="openDocs" />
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
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconBook, IconFile, IconPlus, IconStorage, IconThunderbolt, IconTool } from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import { runtime, runtimeAvailable } from '@/api/runtime'
import type { KnowledgeBase, KnowledgeQuota } from '@/types'
import KnowledgeCard from './knowledge/KnowledgeCard.vue'
import KnowledgeFormModal from './knowledge/KnowledgeFormModal.vue'
import KnowledgeTestDrawer from './knowledge/KnowledgeTestDrawer.vue'
import KnowledgeDocDrawer from './knowledge/KnowledgeDocDrawer.vue'
import KnowledgeDetailDrawer from './knowledge/KnowledgeDetailDrawer.vue'
import KnowledgeOpsDrawer from './knowledge/KnowledgeOpsDrawer.vue'
import UploadTaskPanel from './knowledge/UploadTaskPanel.vue'
import { useUploadTasks } from './knowledge/uploadTasks'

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
// 列表筛选与排序（T-KB-18）：左侧空间筛选栏 + 排序字段与方向
type KbScope = 'all' | 'mine' | 'favorite' | 'recent'
const SCOPES: { value: KbScope; label: string }[] = [
  { value: 'all', label: '全部知识库' },
  { value: 'mine', label: '我的' },
  { value: 'favorite', label: '★ 收藏' },
  { value: 'recent', label: '最近访问' }
]
const scope = ref<KbScope>('all')
const sort = ref<'updatedAt' | 'createdAt' | 'name' | 'visitedAt'>('updatedAt')
const order = ref<'desc' | 'asc'>('desc')
// 左侧空间数量徽标：与当前列表同口径统计
const scopeCounts = reactive<Record<KbScope, number>>({ all: 0, mine: 0, favorite: 0, recent: 0 })
const currentScopeLabel = computed(() => SCOPES.find(s => s.value === scope.value)?.label ?? '全部知识库')
// 上传任务队列（T-KB-16）：挂载时从后端恢复未完成任务
const { syncFromServer: syncUploadTasks } = useUploadTasks()

/** 配额用量拉取：失败不阻断页面，仅隐藏配额条 */
async function loadQuota() {
  if (!serverMode.value) return
  try {
    quota.value = await runtime.getKnowledgeQuota()
  } catch {
    quota.value = null
  }
}

/** 今日检索配额占用百分比：与后端存储/文档口径一致（向下取整、上限 100），不限量时为 0 */
const retrievePercent = computed(() => {
  const q = quota.value
  if (!q || !q.retrievePerDay) return 0
  return Math.min(100, Math.floor((q.retrieveUsedToday * 100) / q.retrievePerDay))
})

/** 配额进度条颜色：已用尽红色、接近上限橙色、其余主题蓝 */
function quotaColor(percent: number): string {
  if (percent >= 100) return '#f53f3f'
  if (percent >= 80) return '#ff7d00'
  return '#165dff'
}

/** 配额百分比文字状态：与进度条颜色阈值保持一致 */
function quotaLevel(percent: number): string {
  if (percent >= 100) return 'danger'
  if (percent >= 80) return 'warn'
  return ''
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

/** 重新拉取知识库列表：文档增删、迁移与编辑后统一调用（T-KB-18 带范围与排序参数） */
async function reload() {
  try {
    if (serverMode.value) {
      // 「最近访问」按访问时间倒序；其余按所选字段与方向
      const effectiveSort = scope.value === 'recent' ? 'visitedAt' : sort.value
      list.value = await runtime.listKnowledgeBases({
        scope: scope.value,
        sort: effectiveSort,
        order: order.value
      })
    } else {
      list.value = await mockFilteredList()
    }
    await refreshScopeCounts()
  } catch (e) {
    Message.error((e as Error).message || '知识库列表刷新失败')
  }
  await loadQuota()
}

/** 切换空间：最近访问默认按访问时间，其余回到更新时间 */
function switchScope(next: KbScope) {
  if (scope.value === next) return
  scope.value = next
  if (next === 'recent') sort.value = 'visitedAt'
  else if (sort.value === 'visitedAt') sort.value = 'updatedAt'
  void reload()
}

/** 刷新左侧空间数量徽标：当前空间复用列表长度，其余空间并行计数 */
async function refreshScopeCounts() {
  if (!serverMode.value) {
    try {
      const raw = await api.listKnowledge()
      scopeCounts.all = raw.length
      scopeCounts.mine = raw.filter(k => k.owner === '王主任').length
      scopeCounts.favorite = raw.filter(k => k.favorite).length
      scopeCounts.recent = raw.filter(k => k.visitedAt).length
    } catch {
      // 计数失败不影响列表展示
    }
    return
  }
  const baseSort = sort.value === 'visitedAt' ? 'updatedAt' : sort.value
  const results = await Promise.all(SCOPES.map(async s => {
    if (s.value === scope.value) return { sc: s.value, count: list.value.length }
    try {
      const rows = await runtime.listKnowledgeBases({
        scope: s.value,
        sort: s.value === 'recent' ? 'visitedAt' : baseSort,
        order: order.value
      })
      return { sc: s.value, count: rows.length }
    } catch {
      return { sc: s.value, count: 0 }
    }
  }))
  for (const r of results) scopeCounts[r.sc] = r.count
}

/** 演示模式下的筛选与排序：仅做本地过滤，保持与后端一致的口径 */
async function mockFilteredList(): Promise<KnowledgeBase[]> {
  let raw = await api.listKnowledge()
  if (scope.value === 'mine') raw = raw.filter(k => k.owner === '王主任')
  if (scope.value === 'favorite') raw = raw.filter(k => k.favorite)
  if (scope.value === 'recent') raw = raw.filter(k => k.visitedAt)
  const dir = order.value === 'asc' ? 1 : -1
  const key = scope.value === 'recent' ? 'visitedAt' : sort.value
  return [...raw].sort((a, b) => {
    const left = String((a as unknown as Record<string, unknown>)[key] ?? '')
    const right = String((b as unknown as Record<string, unknown>)[key] ?? '')
    return left.localeCompare(right, 'zh-CN') * dir
  })
}

/** 切换排序方向并刷新 */
function toggleOrder() {
  order.value = order.value === 'desc' ? 'asc' : 'desc'
  reload()
}

/** 切换收藏（T-KB-18）：后端模式调用接口，演示模式本地切换 */
async function toggleFavorite(id: string) {
  if (serverMode.value) {
    try {
      const res = await runtime.toggleKnowledgeFavorite(id)
      Message.success(res.favorite ? '已收藏' : '已取消收藏')
      await reload()
    } catch (e) {
      Message.error((e as Error).message || '收藏操作失败')
    }
    return
  }
  const kb = list.value.find(item => item.id === id)
  if (kb) kb.favorite = !kb.favorite
}

/** 记录最近访问（T-KB-18）：打开文档管理 / 详情 / 检索测试时调用 */
function recordVisit(id: string) {
  if (!serverMode.value) return
  void runtime.visitKnowledgeBase(id)
    .then(() => {
      if (scope.value === 'recent') reload()
    })
    .catch(() => {
      // 访问记录失败不阻断主流程
    })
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
  recordVisit(id)
  testKb.value = list.value.find(k => k.id === id) ?? null
  testVisible.value = true
}

/** 打开文档管理抽屉 */
function openDocs(id: string) {
  recordVisit(id)
  docKb.value = list.value.find(k => k.id === id) ?? null
  docVisible.value = true
}

/** 打开详情抽屉 */
function openDetail(id: string) {
  recordVisit(id)
  detailKb.value = list.value.find(k => k.id === id) ?? null
  detailVisible.value = true
}

// 首次进入拉取知识库列表；后端可用时走真实接口，否则回退一期 Mock
onMounted(async () => {
  loading.value = true
  try {
    serverMode.value = await runtimeAvailable()
    if (serverMode.value) {
      list.value = await runtime.listKnowledgeBases({
        scope: scope.value,
        sort: sort.value,
        order: order.value
      })
      await refreshScopeCounts()
      // 文件类型清单用于上传提示，失败不影响主流程
      fileTypes.value = await runtime.listKnowledgeFileTypes().catch(() => [])
      await loadQuota()
      // T-KB-16：恢复未完成的上传 / 解析任务到右下角任务面板
      void syncUploadTasks()
    } else {
      list.value = await api.listKnowledge()
      await refreshScopeCounts()
    }
  } catch (e) {
    Message.error((e as Error).message || '知识库列表加载失败')
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.quota-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 12px;
}
.quota-card {
  border: 1px solid var(--line-2);
  background: var(--fill-1);
  border-radius: 8px;
  padding: 10px 14px 12px;
}
.quota-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 2px;
}
.quota-label {
  font-size: 12px;
  color: var(--ink-2, #4e5969);
}
.quota-pct {
  font-size: 12px;
  font-weight: 600;
  color: var(--ink-1, #1d2129);
}
.quota-pct.warn {
  color: #ff7d00;
}
.quota-pct.danger {
  color: #f53f3f;
}
.quota-val {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink-1, #1d2129);
  line-height: 22px;
  margin-bottom: 6px;
}
.quota-val .muted {
  font-size: 12px;
  font-weight: 400;
}
/* 列表区域（T-KB-18 原型还原）：左侧空间筛选栏 + 右侧卡片网格 */
.kb-layout {
  display: flex;
  gap: 14px;
  align-items: flex-start;
}
.kb-side {
  width: 168px;
  flex: none;
  border: 1px solid var(--line-2, #e5e6eb);
  background: var(--fill-1, #f7f8fa);
  border-radius: 10px;
  padding: 10px 8px;
}
.kb-side-title {
  font-size: 11.5px;
  color: var(--ink-3, var(--ink-2, #86909c));
  padding: 2px 8px 6px;
}
.kb-space {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 7px 8px;
  border-radius: 6px;
  font-size: 12.5px;
  color: var(--ink-2, #4e5969);
  cursor: pointer;
  user-select: none;
}
.kb-space:hover {
  background: var(--fill-2, #f2f3f5);
}
.kb-space.active {
  background: var(--primary-1, #e8f3ff);
  color: var(--primary-6, #165dff);
  font-weight: 600;
}
.kb-count {
  min-width: 20px;
  text-align: center;
  font-size: 11px;
  line-height: 16px;
  border-radius: 9px;
  padding: 0 6px;
  background: var(--fill-2, #f2f3f5);
  color: var(--ink-2, #4e5969);
}
.kb-space.active .kb-count {
  background: var(--primary-6, #165dff);
  color: #fff;
}
.kb-main {
  flex: 1;
  min-width: 0;
}
.kb-main-head {
  margin-bottom: 10px;
}
.kb-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 12px;
}
.kb-empty {
  border: 1px dashed var(--line-2, #e5e6eb);
  border-radius: 10px;
  padding: 36px 16px;
  text-align: center;
  color: var(--ink-2, #4e5969);
}
@media (max-width: 900px) {
  .quota-grid {
    grid-template-columns: 1fr;
  }
  .kb-layout {
    flex-direction: column;
  }
  .kb-side {
    width: 100%;
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
  }
  .kb-side-title {
    display: none;
  }
}
</style>
