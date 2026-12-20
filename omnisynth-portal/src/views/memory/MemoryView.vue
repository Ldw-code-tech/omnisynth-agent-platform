<template>
  <div class="memory-page">
    <div class="page-head">
      <div>
        <h1>记忆系统</h1>
        <p class="sub">
          平台从对话中沉淀你的偏好、背景与长期要求，对话时按相关度注入提示词。
          记忆按「用户 + 租户」隔离，只对你自己生效。
        </p>
      </div>
      <div class="row gap8">
        <a-tag v-if="stats && !stats.enabled" color="red">记忆系统已关闭</a-tag>
        <a-tag v-else-if="stats" color="green">自动抽取{{ stats.autoCapture ? '已开启' : '已关闭' }}</a-tag>
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button type="primary" @click="openCreateItem">
          <template #icon><icon-plus /></template>手动添加
        </a-button>
      </div>
    </div>

    <div class="stats">
      <div class="stat-card">
        <div class="k">记忆总数</div>
        <div class="v">{{ stats?.total ?? 0 }}<small>条</small></div>
        <div class="d">上限 {{ stats?.maxItems ?? 0 }} 条 / 人</div>
      </div>
      <div class="stat-card">
        <div class="k">生效中</div>
        <div class="v">{{ stats?.active ?? 0 }}<small>条</small></div>
        <div class="d">参与提示词注入</div>
      </div>
      <div class="stat-card">
        <div class="k">待确认</div>
        <div class="v">{{ stats?.pending ?? 0 }}<small>条</small></div>
        <div class="d">{{ stats?.requireConfirm ? '自动抽取需你确认后生效' : '自动抽取直接生效' }}</div>
      </div>
      <div class="stat-card">
        <div class="k">可遗忘</div>
        <div class="v">{{ stats?.stale ?? 0 }}<small>条</small></div>
        <div class="d">超过 {{ stats?.decayDays ?? 0 }} 天未命中且价值低</div>
      </div>
    </div>

    <a-tabs v-model:active-key="tab" type="rounded" @change="onTabChange">
      <a-tab-pane key="all" title="全部记忆" />
      <a-tab-pane key="pending" :title="`待确认 (${stats?.pending ?? 0})`" />
      <a-tab-pane key="stale" :title="`可遗忘 (${stats?.stale ?? 0})`" />
      <a-tab-pane key="versions" title="记忆版本" />
    </a-tabs>

    <!-- ==================== 记忆列表 ==================== -->
    <div v-if="tab !== 'versions'" class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <a-select v-model="filterVersionId" style="width: 200px" allow-clear placeholder="全部版本"
            @change="loadItems">
            <a-option v-for="v in versions" :key="v.id" :value="v.id">
              {{ v.name }}{{ v.active ? '（生效中）' : '' }}
            </a-option>
          </a-select>
          <a-input v-model="keyword" placeholder="搜索记忆内容" allow-clear style="width: 240px"
            @press-enter="loadItems" @clear="loadItems" />
          <a-button @click="loadItems">搜索</a-button>
        </div>
        <div v-if="tab === 'pending'" class="row gap8">
          <a-button size="small" :disabled="!pendingIds.length" @click="batchPending(false)">批量忽略</a-button>
          <a-button size="small" type="primary" :disabled="!pendingIds.length" @click="batchPending(true)">
            批量采纳
          </a-button>
        </div>
        <div v-else-if="tab === 'stale'" class="row gap8">
          <a-button size="small" @click="scanStale">重新扫描</a-button>
          <a-button size="small" status="danger" @click="purgeStale">一键清理</a-button>
        </div>
      </div>

      <a-table
        :data="items"
        :pagination="false"
        row-key="id"
        :loading="itemsLoading"
        :row-selection="tab === 'pending' ? { type: 'checkbox', showCheckedAll: true } : undefined"
        v-model:selected-keys="pendingIds"
      >
        <template #columns>
          <a-table-column title="内容" :width="420">
            <template #cell="{ record }">
              <div class="content">{{ record.content }}</div>
              <div class="small muted">
                来源：{{ sourceLabel(record) }}
                <span v-if="record.sourceRef"> · {{ record.sourceRef }}</span>
              </div>
            </template>
          </a-table-column>
          <a-table-column title="类型" :width="110">
            <template #cell="{ record }">
              <a-tag :color="categoryColor(record.category)">{{ categoryText(record.category) }}</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="重要度" :width="130">
            <template #cell="{ record }">
              <a-progress :percent="record.importance" :show-text="false" size="small"
                :color="record.importance >= 0.8 ? '#00b42a' : record.importance >= 0.5 ? '#165dff' : '#c9cdd4'" />
              <span class="small muted">{{ (record.importance * 100).toFixed(0) }}%</span>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="110">
            <template #cell="{ record }">
              <a-tag v-if="record.stale" color="orange">可遗忘</a-tag>
              <a-tag v-else-if="record.status === 'pending'" color="arcoblue">待确认</a-tag>
              <a-tag v-else-if="!record.enabled" color="gray">已停用</a-tag>
              <a-tag v-else color="green">生效中</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="命中" :width="110">
            <template #cell="{ record }">
              <span class="small">{{ record.hitCount }} 次</span>
              <div class="small muted">{{ record.lastHitAt ? shortTime(record.lastHitAt) : '未命中' }}</div>
            </template>
          </a-table-column>
          <a-table-column title="操作" :width="200">
            <template #cell="{ record }">
              <a-space>
                <a-link v-if="record.status === 'pending'" @click="confirmOne(record)">采纳</a-link>
                <a-link @click="openEditItem(record)">编辑</a-link>
                <a-switch v-if="record.status === 'active'" size="small" :model-value="record.enabled"
                  @change="(value: string | number | boolean) => toggleItem(record, Boolean(value))" />
                <a-link status="danger" @click="removeItem(record)">删除</a-link>
              </a-space>
            </template>
          </a-table-column>
        </template>
        <template #empty>
          <a-empty :description="emptyText" />
        </template>
      </a-table>
    </div>

    <!-- ==================== 记忆版本 ==================== -->
    <div v-else class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <b>记忆版本</b>
          <span class="chip-hint">同一时刻只有一套版本生效；切换版本不影响历史会话</span>
        </div>
        <a-button type="primary" size="small" @click="openCreateVersion">
          <template #icon><icon-plus /></template>新建版本
        </a-button>
      </div>
      <a-table :data="versions" :pagination="false" row-key="id" :loading="loading">
        <template #columns>
          <a-table-column title="版本" :width="220">
            <template #cell="{ record }">
              <b>{{ record.name }}</b>
              <a-tag v-if="record.builtin" size="small" class="ml6">内置</a-tag>
              <div class="small muted mono">{{ record.id }}</div>
            </template>
          </a-table-column>
          <a-table-column title="说明" :width="300">
            <template #cell="{ record }">
              <span class="small">{{ record.description || '—' }}</span>
            </template>
          </a-table-column>
          <a-table-column title="条目" :width="100">
            <template #cell="{ record }">{{ record.itemCount }} 条</template>
          </a-table-column>
          <a-table-column title="状态" :width="110">
            <template #cell="{ record }">
              <a-tag v-if="record.active" color="green">生效中</a-tag>
              <a-tag v-else color="gray">未启用</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="操作" :width="200">
            <template #cell="{ record }">
              <a-space>
                <a-link v-if="!record.active" @click="activateVersion(record)">启用</a-link>
                <a-link @click="openEditVersion(record)">重命名</a-link>
                <a-link v-if="!record.builtin && !record.active" status="danger" @click="removeVersion(record)">
                  删除
                </a-link>
              </a-space>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 条目弹窗 -->
    <a-modal v-model:visible="itemVisible" :title="editingItemId ? '编辑记忆' : '新增记忆'" @before-ok="submitItem">
      <a-form :model="itemForm" layout="vertical">
        <a-form-item label="所属版本" v-if="!editingItemId">
          <a-select v-model="itemForm.versionId">
            <a-option v-for="v in versions" :key="v.id" :value="v.id">
              {{ v.name }}{{ v.active ? '（生效中）' : '' }}
            </a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="类型">
          <a-radio-group v-model="itemForm.category">
            <a-radio v-for="c in categories" :key="c" :value="c">{{ categoryText(c) }}</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="内容" required>
          <a-textarea v-model="itemForm.content" :max-length="1000" show-word-limit
            :auto-size="{ minRows: 3 }" placeholder="写成一句可独立理解的话，例如：回答一律使用中文，不要用英文术语" />
        </a-form-item>
        <a-form-item label="重要度">
          <a-slider v-model="itemForm.importance" :min="0" :max="1" :step="0.05" show-input />
          <div class="small muted">重要度参与召回打分；低于遗忘阈值的记忆长期不被命中会被标记为可遗忘</div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 版本弹窗 -->
    <a-modal v-model:visible="versionVisible" :title="editingVersionId ? '重命名版本' : '新建记忆版本'"
      @before-ok="submitVersion">
      <a-form :model="versionForm" layout="vertical">
        <a-form-item label="版本名称" required>
          <a-input v-model="versionForm.name" :max-length="60" show-word-limit placeholder="例如：工作场景偏好" />
        </a-form-item>
        <a-form-item label="说明">
          <a-textarea v-model="versionForm.description" :max-length="200" :auto-size="{ minRows: 2 }"
            placeholder="这套记忆适用于什么场景" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 记忆系统（M4）
 * - 三块能力在同一页：日常记忆维护（列表/编辑/开关/删除）、待确认与可遗忘两条队列、版本管理；
 * - 版本切换只改变「注入哪套记忆」，历史会话内容不变，所以切换不需要重建会话；
 * - 遗忘是两段式：扫描只标记 stale，清理才真删，清理前必须二次确认。
 */
import { computed, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconPlus, IconRefresh } from '@arco-design/web-vue/es/icon'
import {
  api, type MemoryItem, type MemoryStats, type MemoryVersion
} from '@/api'

const loading = ref(false)
const itemsLoading = ref(false)
const tab = ref('all')
const keyword = ref('')
const filterVersionId = ref<string | undefined>(undefined)

const stats = ref<MemoryStats | null>(null)
const versions = ref<MemoryVersion[]>([])
const items = ref<MemoryItem[]>([])
const categories = ref<string[]>(['preference', 'background', 'conclusion', 'instruction'])
const pendingIds = ref<string[]>([])

const itemVisible = ref(false)
const editingItemId = ref('')
const itemForm = ref<{ versionId: string; category: string; content: string; importance: number }>({
  versionId: '', category: 'preference', content: '', importance: 0.6
})

const versionVisible = ref(false)
const editingVersionId = ref('')
const versionForm = ref<{ name: string; description: string }>({ name: '', description: '' })

const emptyText = computed(() => (tab.value === 'pending' ? '没有待确认的记忆' : tab.value === 'stale' ? '没有可遗忘的记忆' : '还没有记忆，先去对话吧'))

onMounted(loadAll)

async function loadAll() {
  loading.value = true
  try {
    const [stat, versionList, categoryList] = await Promise.all([
      api.memoryStats(),
      api.listMemoryVersions(),
      api.memoryCategories().catch(() => categories.value)
    ])
    stats.value = stat
    versions.value = versionList
    categories.value = categoryList
    await loadItems()
  } catch (e) {
    Message.error((e as Error).message || '加载记忆失败')
  } finally {
    loading.value = false
  }
}

/** 列表口径随页签变化：全部 / 待确认 / 可遗忘 */
async function loadItems() {
  itemsLoading.value = true
  try {
    const status = tab.value === 'pending' ? 'pending' : undefined
    const rows = await api.listMemoryItems({
      versionId: filterVersionId.value,
      status,
      keyword: keyword.value.trim() || undefined
    })
    items.value = tab.value === 'stale' ? rows.filter(r => r.stale) : rows
    pendingIds.value = []
  } catch (e) {
    Message.error((e as Error).message || '加载记忆条目失败')
  } finally {
    itemsLoading.value = false
  }
}

function onTabChange() {
  loadItems()
}

function categoryText(category: string): string {
  const map: Record<string, string> = {
    preference: '偏好', background: '背景', conclusion: '常用结论', instruction: '硬性要求'
  }
  return map[category] || category
}

function categoryColor(category: string): string {
  const map: Record<string, string> = {
    preference: 'arcoblue', background: 'cyan', conclusion: 'purple', instruction: 'red'
  }
  return map[category] || 'gray'
}

function sourceLabel(item: MemoryItem): string {
  if (item.source === 'manual') return '手动添加'
  return item.sourceLabel ? `对话「${item.sourceLabel}」` : '对话自动抽取'
}

function shortTime(value: string): string {
  return value ? value.replace('T', ' ').slice(0, 16) : ''
}

function openCreateItem() {
  editingItemId.value = ''
  const active = versions.value.find(v => v.active) || versions.value[0]
  itemForm.value = { versionId: active?.id || '', category: 'preference', content: '', importance: 0.6 }
  itemVisible.value = true
}

function openEditItem(item: MemoryItem) {
  editingItemId.value = item.id
  itemForm.value = {
    versionId: item.versionId,
    category: item.category,
    content: item.content,
    importance: item.importance
  }
  itemVisible.value = true
}

async function submitItem(): Promise<boolean> {
  const form = itemForm.value
  const content = form.content.trim()
  if (!content) {
    Message.warning('请填写记忆内容')
    return false
  }
  try {
    if (editingItemId.value) {
      await api.updateMemoryItem(editingItemId.value, {
        category: form.category, content, importance: form.importance
      })
      Message.success('记忆已更新')
    } else {
      if (!form.versionId) {
        Message.warning('请选择记忆版本')
        return false
      }
      await api.createMemoryItem({
        versionId: form.versionId, category: form.category, content, importance: form.importance
      })
      Message.success('记忆已添加')
    }
    refreshAfterWrite()
    return true
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
    return false
  }
}

/** 开关即时生效：只提交 enabled */
async function toggleItem(item: MemoryItem, enabled: boolean) {
  try {
    await api.updateMemoryItem(item.id, { enabled })
    item.enabled = enabled
    Message.success(enabled ? '已启用' : '已停用')
  } catch (e) {
    Message.error((e as Error).message || '状态更新失败')
  }
}

function removeItem(item: MemoryItem) {
  Modal.warning({
    title: '删除记忆',
    content: `删除后这条记忆将不再参与对话注入，且无法恢复。确定删除「${item.content}」吗？`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.deleteMemoryItem(item.id)
        Message.success('记忆已删除')
        refreshAfterWrite()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

async function confirmOne(item: MemoryItem) {
  try {
    await api.batchConfirmMemory([item.id], true)
    Message.success('已采纳，立即参与注入')
    refreshAfterWrite()
  } catch (e) {
    Message.error((e as Error).message || '采纳失败')
  }
}

async function batchPending(accept: boolean) {
  if (!pendingIds.value.length) {
    Message.warning('请先选择记忆')
    return
  }
  try {
    const result = await api.batchConfirmMemory(pendingIds.value, accept)
    Message.success(`${accept ? '已采纳' : '已忽略'} ${result.changed} 条`)
    refreshAfterWrite()
  } catch (e) {
    Message.error((e as Error).message || '批量处理失败')
  }
}

async function scanStale() {
  try {
    const result = await api.scanMemoryStale()
    Message.success(`扫描完成，新增 ${result.marked} 条可遗忘记忆`)
    refreshAfterWrite()
  } catch (e) {
    Message.error((e as Error).message || '扫描失败')
  }
}

/** 清理是唯一真删记忆的入口，二次确认里明确写出条数 */
function purgeStale() {
  const count = items.value.length
  Modal.warning({
    title: '清理可遗忘记忆',
    content: `将永久删除全部已标记为可遗忘的记忆（当前可遗忘 ${count} 条），删除后无法恢复。`,
    hideCancel: false,
    onOk: async () => {
      try {
        const result = await api.purgeMemoryStale()
        Message.success(`已清理 ${result.removed} 条记忆`)
        refreshAfterWrite()
      } catch (e) {
        Message.error((e as Error).message || '清理失败')
      }
    }
  })
}

function openCreateVersion() {
  editingVersionId.value = ''
  versionForm.value = { name: '', description: '' }
  versionVisible.value = true
}

function openEditVersion(version: MemoryVersion) {
  editingVersionId.value = version.id
  versionForm.value = { name: version.name, description: version.description }
  versionVisible.value = true
}

async function submitVersion(): Promise<boolean> {
  const name = versionForm.value.name.trim()
  if (!name) {
    Message.warning('请填写版本名称')
    return false
  }
  try {
    if (editingVersionId.value) {
      await api.updateMemoryVersion(editingVersionId.value, { name, description: versionForm.value.description })
      Message.success('版本已更新')
    } else {
      await api.createMemoryVersion({ name, description: versionForm.value.description })
      Message.success('版本已创建')
    }
    await loadAll()
    return true
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
    return false
  }
}

async function activateVersion(version: MemoryVersion) {
  try {
    await api.activateMemoryVersion(version.id)
    Message.success(`已切换到「${version.name}」`)
    await loadAll()
  } catch (e) {
    Message.error((e as Error).message || '切换失败')
  }
}

function removeVersion(version: MemoryVersion) {
  Modal.warning({
    title: '删除记忆版本',
    content: `删除「${version.name}」会同时删除该版本下 ${version.itemCount} 条记忆，且无法恢复。`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.deleteMemoryVersion(version.id)
        Message.success('版本已删除')
        await loadAll()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

/** 写操作后同时刷新统计与列表，避免顶部数字与表格不一致 */
async function refreshAfterWrite() {
  try {
    const [stat, versionList] = await Promise.all([api.memoryStats(), api.listMemoryVersions()])
    stats.value = stat
    versions.value = versionList
  } catch {
    // 统计刷新失败不打断列表刷新
  }
  await loadItems()
}
</script>

<style scoped>
.memory-page { display: flex; flex-direction: column; gap: 16px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; }
.page-head h1 { font-size: 20px; margin: 0; }
.page-head .sub { margin: 4px 0 0; color: var(--color-text-3); font-size: 13px; max-width: 760px; }
.stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.stat-card { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.stat-card .k { color: var(--color-text-3); font-size: 13px; }
.stat-card .v { font-size: 24px; font-weight: 600; margin-top: 6px; }
.stat-card .v small { font-size: 12px; color: var(--color-text-3); margin-left: 4px; font-weight: 400; }
.stat-card .d { color: var(--color-text-3); font-size: 12px; margin-top: 4px; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.panel-h { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.row { display: flex; align-items: center; }
.gap8 { gap: 8px; }
.ml6 { margin-left: 6px; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.mono { font-family: ui-monospace, Menlo, Consolas, monospace; }
.content { line-height: 1.5; }
.chip-hint { font-size: 12px; color: var(--color-text-3); }
</style>
