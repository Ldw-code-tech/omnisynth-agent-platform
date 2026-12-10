<template>
  <!--
    系统管理 · 字典管理
    页面职责：集中维护平台各类业务枚举（字典类型 + 字典项），供各业务页面按编码取下拉选项。
    用户场景：超级管理员新增「通知渠道」等字典域、维护字典项文案与排序、停用废弃选项。
    数据来源：src/api 的 api.dictTypes / dictItems / createDictType / updateDictType / deleteDictType /
              createDictItem / updateDictItem / deleteDictItem，全部对接后端 /v1/system/dict。
    权限与路由：路由 /system/dict，meta.module = 'system'；仅超级管理员可访问。
    交互逻辑：左侧选中字典类型后右侧加载其字典项；删除类型时连同字典项级联删除，需二次确认。
  -->
  <div class="dict-page">
    <div class="page-head">
      <div>
        <h1>字典管理</h1>
        <p class="small muted">平台业务枚举集中维护，业务页面按字典编码取用下拉选项</p>
      </div>
      <div class="acts">
        <a-button type="primary" @click="openCreateType">
          <template #icon><icon-plus /></template>
          新建字典
        </a-button>
      </div>
    </div>

    <div class="dict-layout">
      <!-- 左侧：字典类型列表，点击选中后右侧展示字典项 -->
      <div class="type-panel">
        <div class="panel-title">
          <span>字典类型</span>
          <a-input v-model="typeKeyword" size="small" placeholder="搜索编码 / 名称" allow-clear style="width: 160px" />
        </div>
        <div class="type-list">
          <div
            v-for="t in filteredTypes"
            :key="t.id"
            class="type-item"
            :class="{ active: t.id === selectedId }"
            @click="selectType(t)"
          >
            <div class="ti-main">
              <b>{{ t.name }}</b>
              <div class="small muted">{{ t.code }}</div>
            </div>
            <div class="ti-side">
              <span class="chip" :class="t.status === '启用' ? 'primary' : ''">{{ t.status }}</span>
              <span class="small muted">{{ t.itemCount }} 项</span>
            </div>
          </div>
          <a-empty v-if="!filteredTypes.length" description="暂无字典类型" />
        </div>
      </div>

      <!-- 右侧：选中字典的详情与字典项维护 -->
      <div class="item-panel">
        <template v-if="selected">
          <div class="panel-title">
            <div>
              <b>{{ selected.name }}</b>
              <span class="chip" style="margin-left: 8px">{{ selected.code }}</span>
              <div class="small muted">{{ selected.description || '暂无备注' }}</div>
            </div>
            <div class="row gap6">
              <a-button size="small" @click="openEditType(selected)">
                <template #icon><icon-edit /></template>
                编辑字典
              </a-button>
              <a-button size="small" status="danger" @click="removeType(selected)">删除字典</a-button>
              <a-button size="small" type="primary" @click="openCreateItem">
                <template #icon><icon-plus /></template>
                新建字典项
              </a-button>
            </div>
          </div>

          <a-table
            :data="items"
            :pagination="false"
            row-key="id"
            size="small"
            :bordered="{ cell: true }"
          >
            <template #columns>
              <a-table-column title="展示文案" data-index="label" :width="160" />
              <a-table-column title="实际值" data-index="value" :width="160" />
              <a-table-column title="排序" data-index="sortOrder" :width="80" align="center" />
              <a-table-column title="状态" :width="90" align="center">
                <template #cell="{ record }">
                  <span class="chip" :class="record.status === '启用' ? 'primary' : ''">{{ record.status }}</span>
                </template>
              </a-table-column>
              <a-table-column title="备注" data-index="description" ellipsis tooltip />
              <a-table-column title="更新时间" data-index="updatedAt" :width="130" />
              <a-table-column title="操作" :width="150" align="center">
                <template #cell="{ record }">
                  <a-button size="mini" @click="openEditItem(record)">编辑</a-button>
                  <a-button size="mini" status="danger" @click="removeItem(record)">删除</a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </template>
        <a-empty v-else description="请在左侧选择字典类型" />
      </div>
    </div>

    <!-- 字典类型弹窗：新建与编辑共用，编辑时编码不可改 -->
    <a-modal
      v-model:visible="typeVisible"
      :title="typeEditingId ? '编辑字典' : '新建字典'"
      :width="520"
      :on-before-ok="submitType"
      ok-text="保存"
      cancel-text="取消"
    >
      <a-form :model="typeForm" layout="vertical">
        <a-form-item label="字典编码" required>
          <a-input
            v-model="typeForm.code"
            :disabled="!!typeEditingId"
            placeholder="小写字母开头，2-60 位，如 notify_channel"
            :max-length="60"
            show-word-limit
          />
          <div class="small muted">编码创建后不可修改，业务页面按编码取用选项</div>
        </a-form-item>
        <a-form-item label="字典名称" required>
          <a-input v-model="typeForm.name" :max-length="60" show-word-limit />
        </a-form-item>
        <a-form-item label="备注说明">
          <a-textarea v-model="typeForm.description" :auto-size="{ minRows: 2, maxRows: 4 }" :max-length="200" show-word-limit />
        </a-form-item>
        <a-form-item label="状态">
          <a-switch v-model="typeForm.enabled" checked-text="启用" unchecked-text="停用" type="line" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 字典项弹窗：新建与编辑共用 -->
    <a-modal
      v-model:visible="itemVisible"
      :title="itemEditingId ? '编辑字典项' : '新建字典项'"
      :width="520"
      :on-before-ok="submitItem"
      ok-text="保存"
      cancel-text="取消"
    >
      <a-form :model="itemForm" layout="vertical">
        <a-form-item label="展示文案" required>
          <a-input v-model="itemForm.label" placeholder="下拉框、标签中展示的文字" :max-length="60" show-word-limit />
        </a-form-item>
        <a-form-item label="实际值" required>
          <a-input v-model="itemForm.value" placeholder="落库与接口传输的值，同一字典内唯一" :max-length="60" show-word-limit />
        </a-form-item>
        <a-form-item label="排序值" required>
          <a-input-number v-model="itemForm.sortOrder" :min="0" :max="9999" style="width: 160px" />
          <span class="small muted" style="margin-left: 8px">数字越小越靠前</span>
        </a-form-item>
        <a-form-item label="备注说明">
          <a-textarea v-model="itemForm.description" :auto-size="{ minRows: 2, maxRows: 4 }" :max-length="200" show-word-limit />
        </a-form-item>
        <a-form-item label="状态">
          <a-switch v-model="itemForm.enabled" checked-text="启用" unchecked-text="停用" type="line" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 字典管理
 * 场景：超级管理员维护平台业务枚举字典；业务页面通过 api.dictOptions(code) 取用启用选项。
 * 逻辑：左侧字典类型列表来自 api.dictTypes()，选中后 api.dictItems(code) 加载字典项；
 *      字典编码创建后不可修改；删除字典级联删除字典项，操作前二次确认。
 * 边界：类型停用后选项接口不再返回其字典项；同一字典内实际值唯一，重复由后端拦截并提示。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconEdit, IconPlus } from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { DictEntryItem, DictTypeItem } from '@/types'

/** 字典类型列表 */
const types = ref<DictTypeItem[]>([])
/** 选中类型的字典项列表 */
const items = ref<DictEntryItem[]>([])
/** 当前选中的字典类型 id */
const selectedId = ref('')
/** 类型列表搜索关键字 */
const typeKeyword = ref('')

/** 当前选中的字典类型 */
const selected = computed(() => types.value.find(t => t.id === selectedId.value) || null)

/** 按编码 / 名称过滤字典类型 */
const filteredTypes = computed(() => {
  const kw = typeKeyword.value.trim().toLowerCase()
  if (!kw) return types.value
  return types.value.filter(t =>
    t.code.toLowerCase().includes(kw) || t.name.toLowerCase().includes(kw)
  )
})

/* ============================ 字典类型 ============================ */

const typeVisible = ref(false)
/** 非空表示编辑中的字典类型 id */
const typeEditingId = ref('')
const typeForm = reactive({ code: '', name: '', description: '', enabled: true })

function openCreateType() {
  typeEditingId.value = ''
  Object.assign(typeForm, { code: '', name: '', description: '', enabled: true })
  typeVisible.value = true
}

function openEditType(t: DictTypeItem) {
  typeEditingId.value = t.id
  Object.assign(typeForm, {
    code: t.code,
    name: t.name,
    description: t.description || '',
    enabled: t.status === '启用'
  })
  typeVisible.value = true
}

/** 保存字典类型：编码仅新建时必填且按小写校验 */
async function submitType(): Promise<boolean> {
  const name = typeForm.name.trim()
  if (!name) {
    Message.warning('请输入字典名称')
    return false
  }
  const status = typeForm.enabled ? '启用' : '停用'
  try {
    if (typeEditingId.value) {
      await api.updateDictType(typeEditingId.value, { name, description: typeForm.description.trim(), status })
      Message.success('字典已更新')
    } else {
      const code = typeForm.code.trim()
      if (!/^[a-z][a-z0-9_]{1,59}$/.test(code)) {
        Message.warning('字典编码需小写字母开头，2-60 位小写字母、数字或下划线')
        return false
      }
      await api.createDictType({ code, name, description: typeForm.description.trim(), status })
      Message.success('字典已创建')
    }
    await loadTypes(typeEditingId.value || undefined)
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
    return false
  }
}

/** 删除字典类型：级联删除字典项，需二次确认 */
function removeType(t: DictTypeItem) {
  Modal.confirm({
    title: '删除字典',
    content: `确认删除字典「${t.name}」？其下 ${t.itemCount} 条字典项将一并删除。`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.deleteDictType(t.id)
        Message.success('字典已删除')
        selectedId.value = ''
        items.value = []
        await loadTypes()
      } catch (e) {
        Message.error(e instanceof Error ? e.message : '删除失败')
      }
    }
  })
}

/* ============================ 字典项 ============================ */

const itemVisible = ref(false)
const itemEditingId = ref('')
const itemForm = reactive({ label: '', value: '', sortOrder: 0, description: '', enabled: true })

/** 选中字典类型并加载其字典项 */
async function selectType(t: DictTypeItem) {
  selectedId.value = t.id
  items.value = await api.dictItems(t.code)
}

function openCreateItem() {
  itemEditingId.value = ''
  // 默认排序值接在现有字典项之后
  const nextSort = items.value.length ? Math.max(...items.value.map(i => i.sortOrder)) + 1 : 0
  Object.assign(itemForm, { label: '', value: '', sortOrder: nextSort, description: '', enabled: true })
  itemVisible.value = true
}

function openEditItem(row: DictEntryItem) {
  itemEditingId.value = row.id
  Object.assign(itemForm, {
    label: row.label,
    value: row.value,
    sortOrder: row.sortOrder,
    description: row.description || '',
    enabled: row.status === '启用'
  })
  itemVisible.value = true
}

/** 保存字典项：校验必填后提交，成功刷新当前字典的字典项 */
async function submitItem(): Promise<boolean> {
  const target = selected.value
  if (!target) return false
  const label = itemForm.label.trim()
  const value = itemForm.value.trim()
  if (!label) {
    Message.warning('请输入展示文案')
    return false
  }
  if (!value) {
    Message.warning('请输入实际值')
    return false
  }
  const status = itemForm.enabled ? '启用' : '停用'
  const payload = {
    label,
    value,
    sortOrder: itemForm.sortOrder,
    status,
    description: itemForm.description.trim()
  }
  try {
    if (itemEditingId.value) {
      await api.updateDictItem(itemEditingId.value, payload)
      Message.success('字典项已更新')
    } else {
      await api.createDictItem({ typeCode: target.code, ...payload })
      Message.success('字典项已创建')
    }
    await refreshItems()
    return true
  } catch (e) {
    Message.error(e instanceof Error ? e.message : '保存失败')
    return false
  }
}

/** 删除字典项 */
function removeItem(row: DictEntryItem) {
  Modal.confirm({
    title: '删除字典项',
    content: `确认删除字典项「${row.label}」？`,
    okText: '删除',
    okButtonProps: { status: 'danger' },
    cancelText: '取消',
    onOk: async () => {
      try {
        await api.deleteDictItem(row.id)
        Message.success('字典项已删除')
        await refreshItems()
      } catch (e) {
        Message.error(e instanceof Error ? e.message : '删除失败')
      }
    }
  })
}

/* ============================ 数据加载 ============================ */

/** 刷新右侧字典项与左侧计数 */
async function refreshItems() {
  const target = selected.value
  if (!target) return
  items.value = await api.dictItems(target.code)
  target.itemCount = items.value.length
}

/** 加载字典类型列表；传入 keepId 时保持该类型的选中态 */
async function loadTypes(keepId?: string) {
  types.value = await api.dictTypes()
  const id = keepId || selectedId.value
  const target = types.value.find(t => t.id === id)
  if (target) {
    await selectType(target)
  } else {
    // noUncheckedIndexedAccess 下索引访问可能为 undefined，取出后判空再选中
    const first = types.value[0]
    if (first) {
      await selectType(first)
    } else {
      selectedId.value = ''
      items.value = []
    }
  }
}

onMounted(() => loadTypes())
</script>

<style scoped>
.dict-layout {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}
.type-panel,
.item-panel {
  background: var(--panel-bg);
  border: 1px solid var(--line);
  border-radius: var(--radius);
  box-shadow: var(--shadow);
  padding: 14px;
}
.panel-title {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}
.type-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 640px;
  overflow-y: auto;
}
.type-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: 8px;
  cursor: pointer;
  transition: border-color 0.15s, background 0.15s;
}
.type-item:hover {
  border-color: var(--primary, #165dff);
}
.type-item.active {
  border-color: var(--primary, #165dff);
  background: var(--primary-bg, #e8f3ff);
}
.ti-side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
}
@media (max-width: 1000px) {
  .dict-layout {
    grid-template-columns: 1fr;
  }
}
</style>
