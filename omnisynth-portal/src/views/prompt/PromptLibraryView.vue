<template>
  <div class="prompt-page">
    <div class="page-head">
      <div>
        <h1>提示词模板</h1>
        <p class="sub">
          模板用 <code v-pre>{{变量}}</code> 占位，智能体提示词里写 <code>@模板名</code> 即按已发布版本引用。
          改正文或变量声明才升版本，已发布模板改动后退回草稿需重新审批。
        </p>
      </div>
      <div class="row gap8">
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>新建模板
        </a-button>
      </div>
    </div>

    <a-tabs v-model:active-key="tab" type="rounded">
      <a-tab-pane key="library" title="模板库" />
      <a-tab-pane key="debug" title="对比调试" />
      <a-tab-pane key="runs" title="历史对比" />
    </a-tabs>

    <!-- ==================== 模板库 ==================== -->
    <div v-if="tab === 'library'" class="panel">
      <div class="panel-h">
        <div class="row gap8">
          <a-select v-model="filterStatus" style="width: 160px" placeholder="全部状态" allow-clear
            @change="loadTemplates">
            <a-option v-for="s in STATUSES" :key="s" :value="s">{{ s }}</a-option>
          </a-select>
          <a-input v-model="keyword" placeholder="搜索名称 / 描述 / 分类" allow-clear style="width: 240px"
            @press-enter="loadTemplates" @clear="loadTemplates" />
          <a-button @click="loadTemplates">搜索</a-button>
        </div>
        <span class="chip-hint">共 {{ templates.length }} 个模板</span>
      </div>

      <a-table :data="templates" :pagination="false" row-key="id" :loading="loading">
        <template #columns>
          <a-table-column title="模板" :width="300">
            <template #cell="{ record }">
              <div class="name-line">
                <b>{{ record.name }}</b>
                <a-tag v-if="record.public" size="small" color="cyan">公开</a-tag>
              </div>
              <div class="small muted">{{ record.description || '暂无描述' }}</div>
            </template>
          </a-table-column>
          <a-table-column title="分类" :width="110">
            <template #cell="{ record }">
              <a-tag>{{ record.category }}</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="变量" :width="200">
            <template #cell="{ record }">
              <span v-if="!record.variables.length" class="small muted">无</span>
              <a-tag v-for="v in record.variables" :key="v" size="small" class="mr4">{{ v }}</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="版本" :width="110">
            <template #cell="{ record }">
              <span class="mono small">{{ record.version }}</span>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="100">
            <template #cell="{ record }">
              <a-tag :color="statusColor(record.status)">{{ record.status }}</a-tag>
            </template>
          </a-table-column>
          <a-table-column title="引用" :width="90">
            <template #cell="{ record }">{{ record.usageCount }} 次</template>
          </a-table-column>
          <a-table-column title="操作" :width="290">
            <template #cell="{ record }">
              <a-space>
                <a-link @click="openPreview(record)">预览</a-link>
                <a-link @click="openEdit(record)">编辑</a-link>
                <a-link @click="openVersions(record)">版本</a-link>
                <a-link v-if="record.status === '草稿'" @click="submitTemplate(record)">提交审批</a-link>
                <a-link v-if="record.status === '已发布' || record.status === '待审批'" @click="offlineTemplate(record)">
                  下架
                </a-link>
                <a-link v-if="record.status !== '已发布'" status="danger" @click="removeTemplate(record)">删除</a-link>
              </a-space>
            </template>
          </a-table-column>
        </template>
        <template #empty>
          <a-empty description="还没有提示词模板" />
        </template>
      </a-table>
    </div>

    <!-- ==================== 对比调试 ==================== -->
    <div v-else-if="tab === 'debug'" class="panel">
      <div class="debug-form">
        <div class="debug-row">
          <label>对比模板</label>
          <a-select v-model="debug.templateIds" multiple :max-tag-count="3" placeholder="选择 1-3 个模板"
            style="flex: 1">
            <a-option v-for="t in templates" :key="t.id" :value="t.id">
              {{ t.name }}（{{ t.version }}）
            </a-option>
          </a-select>
        </div>
        <div class="debug-row">
          <label>对比模型</label>
          <a-select v-model="debug.modelRefs" multiple allow-create :max-tag-count="3"
            placeholder="留空则用平台默认模型；也可直接输入模型名" style="flex: 1" />
        </div>
        <div class="debug-row">
          <label>测试输入</label>
          <a-textarea v-model="debug.input" :auto-size="{ minRows: 2, maxRows: 5 }"
            placeholder="同一段输入会并发喂给每个「模板 × 模型」组合，用来横向看效果差异" />
        </div>
        <div v-if="debugVariables.length" class="debug-row">
          <label>变量值</label>
          <div class="vars">
            <div v-for="v in debugVariables" :key="v" class="var-item">
              <span class="small muted">{{ v }}</span>
              <a-input v-model="debug.variables[v]" size="small" placeholder="留空会提示缺少变量" />
            </div>
          </div>
        </div>
        <div class="debug-actions">
          <span class="chip-hint">单次最多 9 组（模板数 × 模型数）</span>
          <a-button type="primary" :loading="comparing" @click="runCompare">开始对比</a-button>
        </div>
      </div>

      <div v-if="compareResult" class="cells">
        <div v-for="(cell, index) in compareResult.cells" :key="index" class="cell"
          :class="{ failed: !cell.ok }">
          <div class="cell-h">
            <b>{{ cell.templateName }}</b>
            <a-tag size="small">{{ cell.modelName || '默认模型' }}</a-tag>
            <a-tag v-if="cell.templateVersion" size="small" color="gray">{{ cell.templateVersion }}</a-tag>
            <span class="small muted ml-auto">{{ cell.costMs }}ms</span>
          </div>
          <div v-if="!cell.ok" class="cell-err">{{ cell.output }}</div>
          <pre v-else class="cell-body">{{ cell.output }}</pre>
        </div>
      </div>

      <div v-if="compareResult && compareResult.cells.some(c => c.ok)" class="save-bar">
        <a-input v-model="runTitle" placeholder="给这次对比起个名字" style="width: 260px" />
        <a-button @click="saveRun">保存对比结果</a-button>
      </div>
    </div>

    <!-- ==================== 历史对比 ==================== -->
    <div v-else class="panel">
      <div class="panel-h">
        <b>历史对比记录</b>
        <span class="chip-hint">保存的是当时的输出快照，模板后续改版不影响历史</span>
      </div>
      <a-table :data="runs" :pagination="false" row-key="id" :loading="runsLoading">
        <template #columns>
          <a-table-column title="标题" :width="240">
            <template #cell="{ record }">
              <b>{{ record.title }}</b>
              <div class="small muted">{{ shortTime(record.createdAt) }} · {{ record.owner }}</div>
            </template>
          </a-table-column>
          <a-table-column title="输入">
            <template #cell="{ record }">
              <span class="small">{{ record.input }}</span>
            </template>
          </a-table-column>
          <a-table-column title="操作" :width="120">
            <template #cell="{ record }">
              <a-link status="danger" @click="removeRun(record)">删除</a-link>
            </template>
          </a-table-column>
        </template>
        <template #empty>
          <a-empty description="还没有保存过对比" />
        </template>
      </a-table>
    </div>

    <!-- 新建 / 编辑弹窗 -->
    <a-modal v-model:visible="formVisible" :title="editingId ? '编辑模板' : '新建模板'" width="820px"
      :on-before-ok="submitForm" :ok-loading="saving">
      <a-form :model="form" layout="vertical">
        <div class="form-grid">
          <a-form-item label="模板名称" required>
            <a-input v-model="form.name" :max-length="120" placeholder="例如：周报生成" />
          </a-form-item>
          <a-form-item label="分类">
            <a-select v-model="form.category" allow-create placeholder="选择或输入分类">
              <a-option v-for="c in categories" :key="c" :value="c">{{ c }}</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="用途描述">
          <a-input v-model="form.description" :max-length="200" placeholder="一句话说明这个模板用来做什么" />
        </a-form-item>
        <a-form-item label="模板正文" required>
          <a-textarea v-model="form.content" :auto-size="{ minRows: 6, maxRows: 16 }"
            placeholder="例如：请把下面内容整理成周报格式：{{内容}}，重点突出 {{重点}}" />
          <div class="small muted">
            正文识别出的变量：{{ usedVariables.join('、') || '无' }}
          </div>
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="变量声明">
            <a-input v-model="form.variables" placeholder="逗号分隔，例如：内容,重点" />
            <div class="small muted">声明后，正文用到却未声明的变量会被拦下</div>
          </a-form-item>
          <a-form-item label="默认变量值">
            <a-input v-model="form.defaultValues" placeholder="key=value，逗号分隔，可留空" />
          </a-form-item>
        </div>
        <a-form-item label="系统提示词">
          <a-textarea v-model="form.systemHint" :auto-size="{ minRows: 2 }"
            placeholder="调用模型时作为 system 消息，例如：你是资深分析师" />
        </a-form-item>
        <a-form-item v-if="editingId" label="本次修改说明">
          <a-input v-model="form.note" placeholder="留空则记为「内容更新」，写入版本历史" />
        </a-form-item>
        <a-form-item label="可见性">
          <a-switch v-model="form.public" />
          <span class="small muted ml6">公开后同租户其他成员可在列表中看到</span>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 插值预览 -->
    <a-drawer v-model:visible="previewVisible" title="模板预览" width="620px">
      <div v-if="previewTemplate" class="preview">
        <div class="row gap8">
          <b>{{ previewTemplate.name }}</b>
          <a-tag size="small">{{ previewTemplate.version }}</a-tag>
          <a-tag size="small" :color="statusColor(previewTemplate.status)">{{ previewTemplate.status }}</a-tag>
        </div>
        <div v-if="previewTemplate.variables.length" class="vars">
          <div v-for="v in previewTemplate.variables" :key="v" class="var-item">
            <span class="small muted">{{ v }}</span>
            <a-input v-model="previewValues[v]" size="small" @change="refreshPreview" />
          </div>
        </div>
        <div v-if="renderResult?.missing.length" class="warn">
          缺少变量：{{ renderResult.missing.join('、') }}
        </div>
        <div v-if="renderResult?.undeclared.length" class="warn">
          未声明变量：{{ renderResult.undeclared.join('、') }}
        </div>
        <div class="preview-label">渲染结果</div>
        <pre class="cell-body">{{ renderResult?.text || previewTemplate.content }}</pre>
      </div>
    </a-drawer>

    <!-- 版本历史 -->
    <a-drawer v-model:visible="versionVisible" title="版本历史" width="620px">
      <a-spin :loading="versionLoading" style="width: 100%">
        <a-timeline>
          <a-timeline-item v-for="v in versionList" :key="v.id">
            <div class="row gap8">
              <b class="mono">{{ v.version }}</b>
              <a-tag v-if="v.version === currentVersion" size="small" color="green">当前</a-tag>
              <span class="small muted">{{ shortTime(v.createdAt) }} · {{ v.editor }}</span>
            </div>
            <div class="small">{{ v.note || '—' }}</div>
            <pre class="version-body">{{ v.content }}</pre>
            <a-link v-if="v.version !== currentVersion" @click="rollback(v)">回滚到此版本</a-link>
          </a-timeline-item>
        </a-timeline>
        <a-empty v-if="!versionLoading && !versionList.length" description="暂无历史版本" />
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 提示词模板库（M6 / T-M6-02 + T-M6-04）
 * - 模板库：列表、创建编辑、插值预览、版本历史与回滚、提交审批与下架；
 * - 对比调试：同一输入并发喂给「模板 × 模型」组合，单格失败只影响自身；
 * - 历史对比：保存当前输出快照，模板改版不影响历史结论。
 */
import { computed, onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconPlus, IconRefresh } from '@arco-design/web-vue/es/icon'
import {
  api, type PromptDebugCompareResult, type PromptDebugRun, type PromptRenderResult,
  type PromptTemplate, type PromptTemplateVersion
} from '@/api'

const STATUSES = ['草稿', '待审批', '已发布', '已下架']

const loading = ref(false)
const saving = ref(false)
const tab = ref('library')
const keyword = ref('')
const filterStatus = ref<string | undefined>(undefined)

const templates = ref<PromptTemplate[]>([])
const categories = ref<string[]>([])

const formVisible = ref(false)
const editingId = ref('')
const form = ref({
  name: '', category: '通用', description: '', content: '', variables: '',
  defaultValues: '', systemHint: '', public: false, note: ''
})

/** 正文里实际写到的占位符，随编辑实时提示，帮助作者发现拼写错误 */
const usedVariables = computed(() => {
  const matched = form.value.content.matchAll(/\{\{\s*([\p{L}\p{N}_-]{1,40})\s*\}\}/gu)
  const set = new Set<string>()
  for (const item of matched) set.add(item[1])
  return [...set]
})

const previewVisible = ref(false)
const previewTemplate = ref<PromptTemplate | null>(null)
const previewValues = ref<Record<string, string>>({})
const renderResult = ref<PromptRenderResult | null>(null)

const versionVisible = ref(false)
const versionLoading = ref(false)
const versionList = ref<PromptTemplateVersion[]>([])
const currentVersionId = ref('')
const currentVersion = ref('')

const debug = ref<{ templateIds: string[]; modelRefs: string[]; input: string; variables: Record<string, string> }>(
  { templateIds: [], modelRefs: [], input: '', variables: {} })
const comparing = ref(false)
const compareResult = ref<PromptDebugCompareResult | null>(null)
const runTitle = ref('')

const runs = ref<PromptDebugRun[]>([])
const runsLoading = ref(false)

/** 被选中的模板涉及的全部变量：任一模板需要就展示输入框 */
const debugVariables = computed(() => {
  const set = new Set<string>()
  templates.value
    .filter(t => debug.value.templateIds.includes(t.id))
    .forEach(t => t.variables.forEach(v => set.add(v)))
  return [...set]
})

onMounted(loadAll)

async function loadAll() {
  loading.value = true
  try {
    const [categoryList] = await Promise.all([
      api.promptCategories().catch(() => categories.value),
      loadTemplates()
    ])
    categories.value = categoryList
  } catch (e) {
    Message.error((e as Error).message || '加载模板失败')
  } finally {
    loading.value = false
  }
}

async function loadTemplates() {
  loading.value = true
  try {
    templates.value = await api.listPrompts({
      keyword: keyword.value.trim() || undefined,
      status: filterStatus.value
    })
  } catch (e) {
    Message.error((e as Error).message || '加载模板失败')
  } finally {
    loading.value = false
  }
}

function statusColor(status: string): string {
  const map: Record<string, string> = {
    草稿: 'gray', 待审批: 'orange', 已发布: 'green', 已下架: 'red'
  }
  return map[status] || 'gray'
}

function shortTime(value: string): string {
  return value ? value.replace('T', ' ').slice(0, 16) : ''
}

function openCreate() {
  editingId.value = ''
  form.value = {
    name: '', category: categories.value[0] || '通用', description: '', content: '',
    variables: '', defaultValues: '', systemHint: '', public: false, note: ''
  }
  formVisible.value = true
}

function openEdit(template: PromptTemplate) {
  editingId.value = template.id
  form.value = {
    name: template.name,
    category: template.category,
    description: template.description,
    content: template.content,
    variables: template.variables.join(','),
    defaultValues: template.defaultValues,
    systemHint: template.systemHint,
    public: template.public,
    note: ''
  }
  formVisible.value = true
}

async function submitForm(): Promise<boolean> {
  const data = form.value
  if (!data.name.trim()) {
    Message.warning('请填写模板名称')
    return false
  }
  if (!data.content.trim()) {
    Message.warning('请填写模板正文')
    return false
  }
  saving.value = true
  try {
    if (editingId.value) {
      await api.updatePrompt(editingId.value, { ...data })
      Message.success('模板已更新')
    } else {
      await api.createPrompt({ ...data })
      Message.success('模板已创建为草稿')
    }
    await loadTemplates()
    return true
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
    return false
  } finally {
    saving.value = false
  }
}

function removeTemplate(template: PromptTemplate) {
  Modal.warning({
    title: '删除模板',
    content: `删除「${template.name}」会同时清空其版本历史，且无法恢复。已发布模板需先下架。`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.deletePrompt(template.id)
        Message.success('模板已删除')
        await loadTemplates()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

async function submitTemplate(template: PromptTemplate) {
  try {
    await api.submitPrompt(template.id)
    Message.success('已提交审批，通过后自动发布')
    await loadTemplates()
  } catch (e) {
    Message.error((e as Error).message || '提交失败')
  }
}

function offlineTemplate(template: PromptTemplate) {
  Modal.warning({
    title: '下架模板',
    content: `下架「${template.name}」后，智能体提示词里引用它的位置将不再替换。确定下架吗？`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.offlinePrompt(template.id)
        Message.success('模板已下架')
        await loadTemplates()
      } catch (e) {
        Message.error((e as Error).message || '下架失败')
      }
    }
  })
}

async function openPreview(template: PromptTemplate) {
  previewTemplate.value = template
  previewValues.value = {}
  renderResult.value = null
  previewVisible.value = true
  await refreshPreview()
}

async function refreshPreview() {
  const template = previewTemplate.value
  if (!template) return
  try {
    renderResult.value = await api.renderPrompt(template.id, previewValues.value)
  } catch (e) {
    // 预览失败回退到原文，不打断用户阅读
    renderResult.value = null
    Message.error((e as Error).message || '预览失败')
  }
}

async function openVersions(template: PromptTemplate) {
  currentVersionId.value = template.id
  currentVersion.value = template.version
  versionVisible.value = true
  versionLoading.value = true
  try {
    versionList.value = await api.promptVersions(template.id)
  } catch (e) {
    Message.error((e as Error).message || '加载版本失败')
  } finally {
    versionLoading.value = false
  }
}

function rollback(version: PromptTemplateVersion) {
  Modal.warning({
    title: '回滚版本',
    content: `回滚会以「${version.version}」的内容生成一个新版本，原历史版本仍保留。确定回滚吗？`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.rollbackPrompt(currentVersionId.value, version.id)
        Message.success('已回滚，模板回到草稿状态')
        versionVisible.value = false
        await loadTemplates()
      } catch (e) {
        Message.error((e as Error).message || '回滚失败')
      }
    }
  })
}

async function runCompare() {
  if (!debug.value.templateIds.length) {
    Message.warning('请至少选择一个模板')
    return
  }
  if (!debug.value.input.trim()) {
    Message.warning('请填写测试输入')
    return
  }
  comparing.value = true
  try {
    compareResult.value = await api.comparePrompts({
      templateIds: debug.value.templateIds,
      modelRefs: debug.value.modelRefs,
      input: debug.value.input,
      variables: debug.value.variables
    })
    runTitle.value = runTitle.value || `对比 ${shortTime(new Date().toISOString())}`
  } catch (e) {
    Message.error((e as Error).message || '对比失败')
  } finally {
    comparing.value = false
  }
}

async function saveRun() {
  const result = compareResult.value
  if (!result) return
  try {
    await api.savePromptRun({
      title: runTitle.value.trim() || '未命名对比',
      input: result.input,
      variables: JSON.stringify(debug.value.variables),
      results: JSON.stringify(result.cells),
      templateIds: debug.value.templateIds,
      modelRefs: debug.value.modelRefs
    })
    Message.success('已保存对比结果')
    await loadRuns()
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
  }
}

async function loadRuns() {
  runsLoading.value = true
  try {
    runs.value = await api.listPromptRuns()
  } catch (e) {
    Message.error((e as Error).message || '加载对比记录失败')
  } finally {
    runsLoading.value = false
  }
}

function removeRun(run: PromptDebugRun) {
  Modal.warning({
    title: '删除对比记录',
    content: `删除「${run.title}」后无法恢复。`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.deletePromptRun(run.id)
        Message.success('已删除')
        await loadRuns()
      } catch (e) {
        Message.error((e as Error).message || '删除失败')
      }
    }
  })
}

// 切到历史对比页签时按需拉取，避免首屏多余请求
import { watch } from 'vue'
watch(tab, value => {
  if (value === 'runs') loadRuns()
})
</script>

<style scoped>
.prompt-page { display: flex; flex-direction: column; gap: 16px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; }
.page-head h1 { font-size: 20px; margin: 0; }
.page-head .sub { margin: 4px 0 0; color: var(--color-text-3); font-size: 13px; max-width: 780px; }
.page-head code { background: var(--color-fill-2); padding: 1px 4px; border-radius: 3px; }
.panel { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 8px; padding: 14px 16px; }
.panel-h { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.row { display: flex; align-items: center; }
.gap8 { gap: 8px; }
.ml6 { margin-left: 6px; }
.ml-auto { margin-left: auto; }
.mr4 { margin-right: 4px; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.mono { font-family: ui-monospace, Menlo, Consolas, monospace; }
.name-line { display: flex; align-items: center; gap: 6px; }
.chip-hint { font-size: 12px; color: var(--color-text-3); }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.debug-form { display: flex; flex-direction: column; gap: 12px; }
.debug-row { display: flex; align-items: flex-start; gap: 12px; }
.debug-row > label { width: 76px; flex: none; font-size: 13px; color: var(--color-text-2); padding-top: 6px; }
.debug-actions { display: flex; justify-content: space-between; align-items: center; }
.vars { display: flex; flex-wrap: wrap; gap: 8px; }
.var-item { display: flex; flex-direction: column; gap: 2px; width: 180px; }
.cells { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 12px; margin-top: 16px; }
.cell { border: 1px solid var(--color-border-2); border-radius: 8px; padding: 10px 12px; }
.cell.failed { border-color: rgb(var(--danger-6)); background: rgba(var(--danger-1), 0.5); }
.cell-h { display: flex; align-items: center; gap: 6px; margin-bottom: 8px; }
.cell-body { margin: 0; white-space: pre-wrap; word-break: break-word; font-size: 12px; line-height: 1.6; max-height: 320px; overflow: auto; }
.cell-err { color: rgb(var(--danger-6)); font-size: 12px; }
.save-bar { display: flex; gap: 8px; justify-content: flex-end; margin-top: 16px; }
.preview { display: flex; flex-direction: column; gap: 12px; }
.preview-label { font-size: 12px; color: var(--color-text-3); }
.warn { color: rgb(var(--warning-6)); font-size: 12px; }
.version-body { margin: 4px 0; white-space: pre-wrap; word-break: break-word; font-size: 12px; background: var(--color-fill-2); padding: 8px; border-radius: 4px; max-height: 160px; overflow: auto; }
</style>
