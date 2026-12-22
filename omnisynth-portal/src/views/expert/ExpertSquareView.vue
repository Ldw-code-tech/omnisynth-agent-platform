<template>
  <div class="expert-page">
    <div class="page-head">
      <div>
        <h1>专家广场</h1>
      </div>
      <div class="row gap8">
        <a-button :loading="loading" @click="loadAll">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
        <a-button @click="triggerImport">
          <template #icon><icon-upload /></template>导入专家包
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>创建专家
        </a-button>
        <input ref="fileInput" type="file" accept="application/json,.json" style="display: none" @change="onImportFile" />
      </div>
    </div>

    <div class="filters">
      <a-radio-group v-model="scope" type="button" @change="loadExperts">
        <a-radio value="square">专家广场</a-radio>
        <a-radio value="mine">我创建的</a-radio>
        <a-radio value="all">全部</a-radio>
      </a-radio-group>
      <a-select v-model="category" style="width: 150px" placeholder="全部分类" allow-clear @change="loadExperts">
        <a-option v-for="c in categories" :key="c" :value="c">{{ c }}</a-option>
      </a-select>
      <a-input v-model="keyword" placeholder="搜索名称 / 别名 / 描述" allow-clear style="width: 240px"
        @press-enter="loadExperts" @clear="loadExperts" />
      <a-button @click="loadExperts">搜索</a-button>
    </div>

    <a-spin :loading="loading" style="width: 100%">
      <div v-if="experts.length" class="cards">
        <div v-for="expert in experts" :key="expert.id" class="card">
          <div class="card-top">
            <div class="avatar">{{ avatarText(expert) }}</div>
            <div class="card-title">
              <div class="row gap6 title-row">
                <b class="name">{{ expert.name }}</b>
                <a-tag size="small" color="arcoblue">@{{ expert.alias }}</a-tag>
                <a-tag v-if="expert.builtin" size="small" color="purple">内置</a-tag>
              </div>
              <div class="small muted">{{ expert.category }} · {{ expert.status }}</div>
            </div>
          </div>
          <div class="tags">
            <a-tag v-for="s in expert.skills.slice(0, 3)" :key="s" size="small">{{ s }}</a-tag>
            <a-tag v-for="t in expert.tools.slice(0, 2)" :key="t" size="small" color="gray">{{ t }}</a-tag>
          </div>
          <div class="card-foot">
            <span class="small muted">被 @ {{ expert.usageCount }} 次</span>
            <a-space>
              <a-link @click="openDetail(expert)">详情</a-link>
              <a-link v-if="canEdit(expert)" @click="openEdit(expert)">编辑</a-link>
              <a-link v-if="canEdit(expert) && expert.status === '草稿'" @click="submitExpert(expert)">提交审批</a-link>
              <a-link v-if="canEdit(expert) && expert.status !== '草稿'" @click="offlineExpert(expert)">下架</a-link>
            </a-space>
          </div>
        </div>
      </div>
      <a-empty v-else description="还没有符合条件的专家" />
    </a-spin>

    <!-- 创建 / 编辑 -->
    <a-modal v-model:visible="formVisible" :title="editingId ? '编辑专家' : '创建专家'" width="860px"
      :on-before-ok="saveForm" :ok-loading="saving">
      <a-form :model="form" layout="vertical">
        <div class="form-grid">
          <a-form-item label="专家名称" required>
            <a-input v-model="form.name" :max-length="60" placeholder="例如：财务分析师" />
          </a-form-item>
          <a-form-item label="@ 别名">
            <a-input v-model="form.alias" :max-length="80" placeholder="对话里用 @别名 唤起，留空取名称" />
          </a-form-item>
        </div>
        <div class="form-grid">
          <a-form-item label="分类">
            <a-select v-model="form.category" allow-create placeholder="选择或输入分类">
              <a-option v-for="c in categories" :key="c" :value="c">{{ c }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="关联提示词模板">
            <a-select v-model="form.promptTemplateId" allow-clear placeholder="可选，引用模板库里的已发布模板">
              <a-option v-for="t in templates" :key="t.id" :value="t.id">
                {{ t.name }}（{{ t.version }} · {{ t.status }}）
              </a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="简介">
          <a-input v-model="form.description" :max-length="200" placeholder="一句话说明这位专家擅长什么" />
        </a-form-item>
        <a-form-item label="方法论" required>
          <a-textarea v-model="form.methodology" :auto-size="{ minRows: 4, maxRows: 10 }"
            placeholder="这位专家看问题的框架，例如：先看现金流再看利润，最后看风险敞口" />
          <div class="small muted">提交审批前必须填写方法论，这是专家人设的核心</div>
        </a-form-item>
        <a-form-item label="标准步骤（SOP）">
          <a-textarea v-model="form.sop" :auto-size="{ minRows: 4, maxRows: 10 }"
            placeholder="1. 明确口径&#10;2. 拉取数据&#10;3. 交叉验证&#10;4. 给出结论与风险提示" />
        </a-form-item>
        <div class="form-grid">
          <a-form-item label="可用技能">
            <a-input v-model="form.skills" placeholder="逗号分隔，例如：数据查询,图表生成" />
          </a-form-item>
          <a-form-item label="可用工具">
            <a-input v-model="form.tools" placeholder="逗号分隔，例如：SQL,浏览器" />
          </a-form-item>
        </div>
        <a-form-item label="开场白">
          <a-input v-model="form.greeting" placeholder="被 @ 时展示的第一句话，可留空" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 详情 -->
    <a-drawer v-model:visible="detailVisible" title="专家详情" width="600px">
      <a-spin :loading="detailLoading" style="width: 100%">
        <div v-if="detail" class="detail">
          <div class="row gap8">
            <div class="avatar">{{ avatarText(detail) }}</div>
            <div>
              <div class="row gap6">
                <b>{{ detail.name }}</b>
                <a-tag size="small">@{{ detail.alias }}</a-tag>
              </div>
              <div class="small muted">{{ detail.category }} · {{ detail.status }} · 被 @ {{ detail.usageCount }} 次</div>
            </div>
          </div>
          <section>
            <h4>方法论</h4>
            <pre class="block">{{ detail.methodology || '—' }}</pre>
          </section>
          <section>
            <h4>标准步骤</h4>
            <pre class="block">{{ detail.sop || '—' }}</pre>
          </section>
          <section v-if="detail.skills.length || detail.tools.length">
            <h4>技能与工具</h4>
            <div class="tags">
              <a-tag v-for="s in detail.skills" :key="s" size="small">{{ s }}</a-tag>
              <a-tag v-for="t in detail.tools" :key="t" size="small" color="gray">{{ t }}</a-tag>
            </div>
          </section>
          <div class="detail-actions">
            <a-button @click="copyMention(detail)">复制 @别名</a-button>
            <a-button @click="exportExpert(detail)">导出专家包</a-button>
          </div>
        </div>
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 专家广场（M6 / T-M6-05 + T-M6-07）
 * 展示「已发布」专家供全员使用，同时支持创建、上架审批、导出导入专家包。
 */
import { onMounted, ref } from 'vue'
import { Message, Modal } from '@arco-design/web-vue'
import { IconPlus, IconRefresh, IconUpload } from '@arco-design/web-vue/es/icon'
import { api, type Expert, type ExpertPayload, type PromptTemplate } from '@/api'
import { useUserStore } from '@/stores/user'

const user = useUserStore()

const loading = ref(false)
const saving = ref(false)
const experts = ref<Expert[]>([])
const categories = ref<string[]>([])
const templates = ref<PromptTemplate[]>([])
const scope = ref('square')
const keyword = ref('')
const category = ref<string | undefined>(undefined)

const formVisible = ref(false)
const editingId = ref('')
const form = ref<Required<Pick<ExpertPayload, 'name' | 'alias' | 'category' | 'description' | 'methodology'
  | 'sop' | 'tools' | 'skills' | 'promptTemplateId' | 'greeting'>>>({
  name: '', alias: '', category: '通用', description: '', methodology: '', sop: '',
  tools: '', skills: '', promptTemplateId: '', greeting: ''
})

const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<Expert | null>(null)

const fileInput = ref<HTMLInputElement | null>(null)

onMounted(loadAll)

async function loadAll() {
  await Promise.all([loadExperts(), loadCategories(), loadTemplates()])
}

async function loadExperts() {
  loading.value = true
  try {
    experts.value = await api.listExperts({
      scope: scope.value,
      keyword: keyword.value.trim() || undefined,
      category: category.value
    })
  } catch (e) {
    Message.error((e as Error).message || '加载专家失败')
  } finally {
    loading.value = false
  }
}

async function loadCategories() {
  try {
    categories.value = await api.expertCategories()
  } catch {
    categories.value = []
  }
}

async function loadTemplates() {
  try {
    templates.value = await api.listPrompts({ status: '已发布' })
  } catch {
    templates.value = []
  }
}

/** 只有创建者与管理员能改动专家配置 */
function canEdit(expert: Expert): boolean {
  return user.role === 'admin' || expert.owner === user.name
}

function avatarText(expert: Expert): string {
  return (expert.avatar || expert.name || '专').slice(0, 1)
}

function openCreate() {
  editingId.value = ''
  form.value = {
    name: '', alias: '', category: categories.value[0] || '通用', description: '',
    methodology: '', sop: '', tools: '', skills: '', promptTemplateId: '', greeting: ''
  }
  formVisible.value = true
}

function openEdit(expert: Expert) {
  editingId.value = expert.id
  form.value = {
    name: expert.name,
    alias: expert.alias,
    category: expert.category,
    description: expert.description,
    methodology: expert.methodology,
    sop: expert.sop,
    tools: expert.tools.join(','),
    skills: expert.skills.join(','),
    promptTemplateId: expert.promptTemplateId,
    greeting: expert.greeting
  }
  formVisible.value = true
}

async function saveForm(): Promise<boolean> {
  const data = form.value
  if (!data.name.trim()) {
    Message.warning('请填写专家名称')
    return false
  }
  if (!data.methodology.trim()) {
    Message.warning('请填写方法论，这是专家人设的核心')
    return false
  }
  saving.value = true
  try {
    if (editingId.value) {
      await api.updateExpert(editingId.value, { ...data })
      Message.success('专家已更新')
    } else {
      await api.createExpert({ ...data })
      Message.success('专家已创建为草稿，提交审批通过后可在广场使用')
    }
    await loadExperts()
    return true
  } catch (e) {
    Message.error((e as Error).message || '保存失败')
    return false
  } finally {
    saving.value = false
  }
}

async function openDetail(expert: Expert) {
  detailVisible.value = true
  detailLoading.value = true
  try {
    detail.value = await api.expertDetail(expert.id)
  } catch (e) {
    Message.error((e as Error).message || '加载详情失败')
  } finally {
    detailLoading.value = false
  }
}

async function submitExpert(expert: Expert) {
  try {
    await api.submitExpert(expert.id)
    Message.success('已提交审批，通过后自动上架')
    await loadExperts()
  } catch (e) {
    Message.error((e as Error).message || '提交失败')
  }
}

function offlineExpert(expert: Expert) {
  Modal.warning({
    title: '下架专家',
    content: `下架「${expert.name}」后，对话里 @${expert.alias} 将不再注入人设。确定下架吗？`,
    hideCancel: false,
    onOk: async () => {
      try {
        await api.offlineExpert(expert.id)
        Message.success('专家已下架')
        await loadExperts()
      } catch (e) {
        Message.error((e as Error).message || '下架失败')
      }
    }
  })
}

async function copyMention(expert: Expert) {
  try {
    await navigator.clipboard.writeText(`@${expert.alias} `)
    Message.success(`已复制 @${expert.alias}`)
  } catch {
    Message.warning(`请手动输入 @${expert.alias}`)
  }
}

async function exportExpert(expert: Expert) {
  try {
    const bundle = await api.exportExpert(expert.id)
    const blob = new Blob([JSON.stringify(bundle, null, 2)], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `${expert.name}-专家包.json`
    link.click()
    URL.revokeObjectURL(url)
  } catch (e) {
    Message.error((e as Error).message || '导出失败')
  }
}

function triggerImport() {
  fileInput.value?.click()
}

async function onImportFile(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  try {
    const text = await file.text()
    const parsed = JSON.parse(text) as Record<string, unknown>
    await api.importExpert(parsed)
    Message.success('导入成功，已创建为草稿')
    await loadExperts()
  } catch (e) {
    Message.error((e as Error).message || '导入失败，请确认文件为专家包 JSON')
  } finally {
    // 清空以便重复导入同一个文件时仍能触发 change
    input.value = ''
  }
}
</script>

<style scoped>
.expert-page { display: flex; flex-direction: column; gap: 16px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; }
.page-head h1 { font-size: 20px; margin: 0; }
.page-head .sub { margin: 4px 0 0; color: var(--color-text-3); font-size: 13px; max-width: 760px; }
.page-head code { background: var(--color-fill-2); padding: 1px 4px; border-radius: 3px; }
.row { display: flex; align-items: center; }
.gap6 { gap: 6px; }
.gap8 { gap: 8px; }
.small { font-size: 12px; }
.muted { color: var(--color-text-3); }
.filters { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 14px; }
.card { background: var(--color-bg-2); border: 1px solid var(--color-border-2); border-radius: 10px; padding: 14px 16px; display: flex; flex-direction: column; gap: 10px; }
.card-top { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; text-align: center; padding-bottom: 10px; border-bottom: 1px solid var(--color-border-1); }
.avatar { width: 46px; height: 46px; border-radius: 12px; background: var(--color-fill-2); display: flex; align-items: center; justify-content: center; font-size: 17px; font-weight: 700; flex: none; }
.card-title { display: flex; flex-direction: column; align-items: center; gap: 6px; min-width: 0; }
.card-title .name { font-size: 19px; font-weight: 700; letter-spacing: 0.3px; }
.title-row { justify-content: center; flex-wrap: wrap; }
.desc { margin: 0; font-size: 13px; color: var(--color-text-2); line-height: 1.6; min-height: 40px; }
.tags { display: flex; flex-wrap: wrap; gap: 6px; justify-content: center; }
.card-foot { display: flex; justify-content: center; align-items: center; gap: 12px; flex-wrap: wrap; border-top: 1px dashed var(--color-border-2); padding-top: 8px; }
.form-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.detail { display: flex; flex-direction: column; gap: 14px; }
.detail h4 { margin: 0 0 6px; font-size: 13px; color: var(--color-text-2); }
.block { margin: 0; white-space: pre-wrap; word-break: break-word; font-size: 12px; line-height: 1.7; background: var(--color-fill-2); padding: 10px; border-radius: 6px; max-height: 240px; overflow: auto; }
.detail-actions { display: flex; gap: 8px; }
</style>
