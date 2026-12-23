<template>
  <div class="agent-list">
    <!-- 页面头部：指标概览 + 视图切换 + 新建入口 -->
    <div class="page-head">
      <div>
        <h1>智能体创建</h1>
      </div>
      <div class="acts">
        <a-radio-group v-model="viewMode" type="button" size="small">
          <a-radio value="card">卡片</a-radio>
          <a-radio value="table">表格</a-radio>
        </a-radio-group>
        <a-button type="primary" @click="openCreate">
          <template #icon><icon-plus /></template>新建智能体
        </a-button>
      </div>
    </div>

    <!-- 头部指标：总数 / 已上线 / 灰度中 / 草稿，用于判断创建中心的产出与上线节奏 -->
    <div class="stats">
      <div class="stat-card">
        <div class="k">智能体总数<div class="stat-icon"><icon-robot /></div></div>
        <div class="v">{{ stats.total }}<small>个</small></div>
      </div>
      <div class="stat-card">
        <div class="k">已上线<div class="stat-icon"><icon-check-circle /></div></div>
        <div class="v">{{ stats.online }}<small>个</small></div>
      </div>
      <div class="stat-card">
        <div class="k">灰度中<div class="stat-icon"><icon-experiment /></div></div>
        <div class="v">{{ stats.gray }}<small>个</small></div>
      </div>
      <div class="stat-card">
        <div class="k">草稿<div class="stat-icon"><icon-edit /></div></div>
        <div class="v">{{ stats.draft }}<small>个</small></div>
      </div>
    </div>

    <!-- 筛选区：关键词 / 业务域 / 形态 / 状态 -->
    <div class="panel">
      <div class="panel-b filter-bar">
        <a-input v-model="filter.kw" placeholder="搜索名称 / 简介 / 责任人" allow-clear style="max-width: 260px">
          <template #prefix><icon-search /></template>
        </a-input>
        <a-select v-model="filter.domain" placeholder="全部业务域" allow-clear style="width: 200px">
          <a-option v-for="d in domainOptions" :key="d" :value="d">{{ d }}</a-option>
        </a-select>
        <a-select v-model="filter.form" placeholder="全部形态" allow-clear style="width: 150px">
          <a-option v-for="f in FORMS" :key="f" :value="f">{{ f }}</a-option>
        </a-select>
        <a-select v-model="filter.type" placeholder="全部类型" allow-clear style="width: 150px">
          <a-option v-for="t in AGENT_TYPES" :key="t" :value="t">{{ t }}</a-option>
        </a-select>
        <a-select v-model="filter.status" placeholder="全部状态" allow-clear style="width: 130px">
          <a-option v-for="s in STATUSES" :key="s" :value="s">{{ s }}</a-option>
        </a-select>
        <span class="small muted" style="margin-left: auto">共 {{ filtered.length }} 个结果</span>
      </div>
    </div>

    <!-- 空状态 -->
    <div v-if="!loading && !filtered.length" class="panel mt16 empty-box">
      <icon-search :size="24" />
      <div class="mt8">未找到匹配的智能体，请调整筛选条件或新建一个</div>
    </div>

    <!-- 卡片视图 -->
    <div v-else-if="viewMode === 'card'" class="cards mt16">
      <div v-for="a in paged" :key="a.id" class="agent-card panel">
        <div class="card-title">
          <div class="agent-ic"><icon-robot :size="20" /></div>
          <b class="name">{{ a.name }}</b>
          <span class="chip" :class="statusClass(a.status)"><span class="dot"></span>{{ a.status }}</span>
        </div>
        <div class="tags">
          <span class="chip primary">{{ a.form }}</span>
          <span class="chip success">{{ a.agentType }}</span>
          <span v-if="a.hitl" class="chip danger">强制人工确认</span>
        </div>
        <div class="card-foot">
          <span>调用 <b class="mono">{{ a.calls.toLocaleString() }}</b></span>
          <span>更新 {{ a.updatedAt }}</span>
          <span class="foot-acts">
            <a-link @click="openWorkbench(a.id)">打开工作台</a-link>
            <a-link @click="viewDetail(a.id)">查看详情</a-link>
            <a-popconfirm
              v-if="canDelete(a)"
              content="确认删除该智能体？删除后不可恢复"
              @ok="removeAgent(a)"
            >
              <a-link status="danger">删除</a-link>
            </a-popconfirm>
          </span>
        </div>
      </div>
    </div>

    <!-- 表格视图 -->
    <div v-else class="panel mt16">
      <a-table :data="paged" :pagination="false" :loading="loading" row-key="id" :scroll="{ x: 1280 }">
        <template #columns>
          <a-table-column title="名称 / 简介" :width="280">
            <template #cell="{ record }">
              <div class="tbl-title">{{ record.name }}</div>
              <div class="tbl-sub">{{ record.description }}</div>
            </template>
          </a-table-column>
          <a-table-column title="业务域 / 场景组" :width="200">
            <template #cell="{ record }">
              <div>{{ record.domain }}</div>
              <div class="tbl-sub">{{ record.group }}</div>
            </template>
          </a-table-column>
          <a-table-column title="形态" :width="110">
            <template #cell="{ record }">
              <span class="chip primary">{{ record.form }}</span>
            </template>
          </a-table-column>
          <a-table-column title="类型" :width="110">
            <template #cell="{ record }">
              <span class="chip success">{{ record.agentType }}</span>
            </template>
          </a-table-column>
          <a-table-column title="优先级" :width="80">
            <template #cell="{ record }">
              <span class="chip" :class="record.priority === 'P0' ? 'danger' : ''">{{ record.priority }}</span>
            </template>
          </a-table-column>
          <a-table-column title="状态" :width="100">
            <template #cell="{ record }">
              <span class="chip" :class="statusClass(record.status)">{{ record.status }}</span>
            </template>
          </a-table-column>
          <a-table-column title="责任人" :width="90" data-index="owner" />
          <a-table-column title="调用量" :width="100">
            <template #cell="{ record }"><span class="mono">{{ record.calls.toLocaleString() }}</span></template>
          </a-table-column>
          <a-table-column title="更新时间" :width="110">
            <template #cell="{ record }"><span class="small muted">{{ record.updatedAt }}</span></template>
          </a-table-column>
          <a-table-column title="操作" :width="220" fixed="right">
            <template #cell="{ record }">
              <a-link @click="openWorkbench(record.id)">打开工作台</a-link>
              <a-link style="margin-left: 10px" @click="viewDetail(record.id)">查看详情</a-link>
              <a-popconfirm
                v-if="canDelete(record)"
                content="确认删除该智能体？删除后不可恢复"
                @ok="removeAgent(record)"
              >
                <a-link status="danger" style="margin-left: 10px">删除</a-link>
              </a-popconfirm>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </div>

    <!-- 分页：卡片与表格共用同一页数据，筛选变化会重置到第一页 -->
    <div class="pager">
      <a-pagination
        v-model:current="page"
        :total="filtered.length"
        :page-size="pageSize"
        size="small"
        show-total
      />
    </div>

    <!-- 新建智能体：默认走「描述创建」，只填名称与简述，提示词由模型自动生成 -->
    <a-modal
      v-model:visible="createVisible"
      title="新建智能体"
      :width="720"
      :ok-loading="submitting"
      :mask-closable="false"
      ok-text="创建"
      @ok="onModalOk"
    >
      <a-tabs v-model:active-key="mode" type="line" size="medium">
        <a-tab-pane key="dialog" title="描述创建（推荐）">
          <div class="dialog-create">
            <!-- 只需两项输入：名称 + 简述；模型选择收在生成按钮旁，避免与顶部重复 -->
            <div class="brief-form">
              <div class="field-h">
                <b>告诉模型你要做什么</b>
                <span class="small muted">一句话说清就行，模型会写好提示词，你也可以再改</span>
              </div>
              <a-form :model="form" layout="vertical">
                <a-form-item label="智能体名称" required>
                  <a-input v-model="form.name" placeholder="例如：会议通知与回执催办" :max-length="40" show-word-limit />
                </a-form-item>
                <a-form-item label="这个智能体要做什么" required>
                  <a-textarea
                    v-model="form.description"
                    :rows="3"
                    :max-length="300"
                    show-word-limit
                    placeholder="用一句话说清它帮谁解决什么问题，例如：帮行政把会议通知发给参会人，并催办未回复的人"
                  />
                </a-form-item>
              </a-form>
              <div class="gen-bar">
                <a-select
                  v-model="dialogueModel"
                  placeholder="选择生成用的模型"
                  :loading="modelsLoading"
                  size="small"
                  class="gen-model"
                >
                  <a-option v-for="m in chatModels" :key="m.id" :value="m.id">
                    {{ m.name }} · {{ m.provider }}
                  </a-option>
                </a-select>
                <a-button
                  type="primary"
                  :loading="generating"
                  :disabled="!form.name.trim() || !form.description.trim() || !dialogueModel"
                  @click="generatePrompt"
                >
                  <template #icon><icon-thunderbolt /></template>
                  {{ generated ? '重新生成' : '生成提示词' }}
                </a-button>
              </div>
            </div>

            <!-- 模型写好的提示词：可直接改，创建时一并保存 -->
            <div v-if="generated" class="prompt-result">
              <div class="field-h mb8">
                <b>写好的提示词</b>
                <span class="small muted">可以直接修改，改成你习惯的说法就行</span>
              </div>
              <a-textarea v-model="generatedPrompt" :rows="10" placeholder="模型生成的提示词会出现在这里" />
            </div>

            <a-spin v-else-if="generating" class="gen-loading" tip="模型正在写提示词，请稍候…" />
          </div>
        </a-tab-pane>

        <a-tab-pane key="form" title="表单填写">
          <a-form :model="form" layout="vertical">
            <a-form-item label="智能体名称" required>
              <a-input v-model="form.name" placeholder="例如：会议通知提醒与回执催办" />
            </a-form-item>
            <a-form-item label="智能体类型" required>
              <a-select v-model="form.agentType">
                <a-option v-for="t in AGENT_TYPES" :key="t" :value="t">{{ t }}</a-option>
              </a-select>
              <div class="small muted">职能类（合同管理 / 会议管理 / 财务管理 / 人力资源等）选「通用智能体」；细分行业领域选「专业智能体」</div>
            </a-form-item>
            <div class="grid2">
              <a-form-item label="业务域" required>
                <a-select v-model="form.domain">
                  <a-option v-for="d in domainOptions" :key="d" :value="d">{{ d }}</a-option>
                </a-select>
              </a-form-item>
              <a-form-item label="场景组" required>
                <a-input v-model="form.group" placeholder="例如：会议管理" />
              </a-form-item>
              <a-form-item label="形态" required>
                <a-select v-model="form.form">
                  <a-option v-for="f in FORMS" :key="f" :value="f">{{ f }}</a-option>
                </a-select>
              </a-form-item>
            </div>
            <a-form-item label="简介">
              <a-textarea v-model="form.description" :rows="3" placeholder="一句话说明智能体解决什么问题" />
            </a-form-item>
            <a-form-item label="高风险动作（人工确认）">
              <a-space direction="vertical" size="small">
                <a-switch v-model="form.hitl" />
                <span class="small muted">开启后，涉及用印 / 派单 / 发布 / 资金 / 合规初筛的动作必须人工确认</span>
              </a-space>
            </a-form-item>
          </a-form>
        </a-tab-pane>
      </a-tabs>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 智能体创建（列表页）
 * 页面职责：登记与检索智能体元数据（名称、业务域、形态、优先级、责任人、HITL 策略），
 *           并提供进入智能体工作台与详情页的入口。
 * 用户场景：开发者或业务负责人先在此确认智能体是否已存在，再新建草稿并进入工作台完成编排。
 * 数据来源：api.listAgents() 读取列表、api.createAgent() 新建草稿（后续切换为
 *           GET /api/v1/agents、POST /api/v1/agents，页面无需改动）。
 * 关键交互：卡片 / 表格双视图切换、多条件筛选、分页、新建后自动跳转 /create/workbench/:id。
 * 一期边界：本页只管理元数据，Prompt 编排、模型选择、工具挂载、知识库绑定均在工作台完成；
 *           头部指标为前端按状态聚合，暂未接入独立统计接口。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconCheckCircle, IconEdit, IconExperiment, IconPlus,
  IconRobot, IconSearch, IconSend, IconThunderbolt
} from '@arco-design/web-vue/es/icon'
import type { Agent, AgentForm, AgentType, LifecycleStatus, ModelItem, Priority } from '@/types'
import { api, type AgentDialogueDraft } from '@/api'
import { runtime } from '@/api/runtime'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const user = useUserStore()

// 形态与生命周期枚举与智能体工作台共用同一套口径，避免列表与详情出现状态名称不一致
const FORMS: AgentForm[] = ['监测预警型', '流程执行型', '内容生成型', '检索问答型', '审核校验型', '交互服务型']
// 业务分类口径：职能类（合同/会议/财务/人力等）为通用智能体，细分行业领域为专业智能体
const AGENT_TYPES: AgentType[] = ['通用智能体', '专业智能体']
const STATUSES: LifecycleStatus[] = ['草稿', '待审核', '灰度中', '已上线', '已下线']
// 智能体全量列表：筛选、分页与指标卡均以这一份数据为唯一来源
const agents = ref<Agent[]>([])
// 业务域选项由后端返回的智能体数据动态聚合，避免维护第二份分类字典
const domainOptions = computed(() => [...new Set(agents.value.map(a => a.domain))])
// 首屏加载标记：只驱动表格 loading，卡片视图通过空态兜底
const loading = ref(false)
// 默认卡片视图便于业务方浏览简介，表格视图用于密集检索与快速操作
const viewMode = ref<'card' | 'table'>('card')
// 当前页码：与分页器双向绑定，筛选条件变化时重置
const page = ref(1)
// 卡片每页 12 条，三列布局下为四行，避免单行过窄导致内容拥挤
const pageSize = 12

// 筛选条件集中管理，空字符串表示不限制该维度
const filter = reactive<{ kw: string; domain: string; form: AgentForm | ''; type: AgentType | ''; status: LifecycleStatus | '' }>({
  kw: '',
  domain: '',
  form: '',
  type: '',
  status: ''
})

/** 头部指标：按状态统计，用于判断创建中心整体产出节奏 */
const stats = computed(() => ({
  total: agents.value.length,
  online: agents.value.filter(a => a.status === '已上线').length,
  gray: agents.value.filter(a => a.status === '灰度中').length,
  draft: agents.value.filter(a => a.status === '草稿').length
}))

/** 多条件组合过滤：业务域与场景组、形态、状态、关键词 */
const filtered = computed(() => {
  const kw = filter.kw.trim()
  return agents.value.filter(a => {
    if (filter.domain && a.domain !== filter.domain) return false
    if (filter.form && a.form !== filter.form) return false
    if (filter.type && a.agentType !== filter.type) return false
    if (filter.status && a.status !== filter.status) return false
    if (kw && !`${a.name}${a.description}${a.owner}${a.group}`.includes(kw)) return false
    return true
  })
})
// 当前页切片：仅对已筛选结果分页，避免前端在未过滤数据上计算页码
const paged = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))

// 筛选条件变化回到第一页，避免停留在不存在的页码
watch(() => [filter.kw, filter.domain, filter.form, filter.type, filter.status], () => { page.value = 1 })

/* ---------------- 新建智能体 ---------------- */
// 新建弹窗可见性
const createVisible = ref(false)
// 提交中标记：防止重复点击造成重复创建
const submitting = ref(false)

interface CreateForm {
  name: string
  domain: string
  group: string
  form: AgentForm
  agentType: AgentType
  priority: Priority
  description: string
  hitl: boolean
}

/** 新建表单默认值：默认落在会议保障域与内容生成型，分类默认通用（职能类最常见） */
const createDefault = (): CreateForm => ({
  name: '',
  domain: '会议全流程智能保障',
  group: '会议管理',
  form: '内容生成型',
  agentType: '通用智能体',
  priority: 'P1',
  description: '',
  hitl: false
})
const form = reactive<CreateForm>(createDefault())

/* ---------------- 描述创建：名称 + 简述 → 模型直接写出提示词 ---------------- */
// 创建方式：'dialog' 描述创建（默认）/ 'form' 表单填写
const mode = ref('dialog')
// 平台已接入模型：仅启用且支持文本生成的模型可用于写提示词
const models = ref<ModelItem[]>([])
const modelsLoading = ref(false)
const dialogueModel = ref('')
const chatModels = computed(() => models.value.filter(m =>
  m.status === '启用' && m.capabilities.some(c => ['文本生成', '推理', '代码'].includes(c))
))
// 生成中标记
const generating = ref(false)
// 是否已生成过：控制结果区展示与「重新生成」文案
const generated = ref(false)
// 模型写好的提示词，用户可自由修改，创建时随智能体一并保存
const generatedPrompt = ref('')
// 模型顺带给出的场景组等分类建议，只有用户未填时才采用
const draft = ref<AgentDialogueDraft | null>(null)

/** 打开新建弹窗：重置两种创建方式的状态，并加载平台已接入模型 */
async function openCreate() {
  Object.assign(form, createDefault())
  mode.value = 'dialog'
  draft.value = null
  generated.value = false
  generatedPrompt.value = ''
  createVisible.value = true
  if (!models.value.length) {
    modelsLoading.value = true
    try {
      models.value = await api.listModels()
    } catch (e) {
      Message.error((e as Error).message || '加载模型清单失败')
    } finally {
      modelsLoading.value = false
    }
  }
  if (!dialogueModel.value) {
    dialogueModel.value = chatModels.value[0]?.id || ''
  }
}

/**
 * 生成提示词：把名称与简述交给模型，直接产出可用的系统提示词。
 *
 * <p>只做一次调用、不做多轮追问，避免业务人员被专业术语和对话流程绕住；
 * 生成的文本落在可编辑文本框里，用户可自行修改后再创建。</p>
 */
async function generatePrompt() {
  if (!form.name.trim()) { Message.warning('请先填写智能体名称'); return }
  if (!form.description.trim()) { Message.warning('请先用一句话说明它要做什么'); return }
  if (!dialogueModel.value) { Message.warning('请先选择生成用的模型'); return }
  generating.value = true
  try {
    const result = await api.agentDialogue({
      modelId: dialogueModel.value,
      messages: [{
        role: 'user',
        content: `智能体名称：${form.name.trim()}\n简介：${form.description.trim()}\n请直接写出这个智能体的提示词。`
      }]
    })
    draft.value = result.draft
    const prompt = result.draft?.prompt?.trim()
    generatedPrompt.value = prompt || ''
    generated.value = true
    if (!prompt) {
      Message.warning('模型没有给出提示词，可以再点一次「重新生成」或自己补充')
    } else {
      Message.success('提示词已写好，可以直接用，也可以修改')
    }
  } catch (e) {
    Message.error((e as Error).message || '生成失败，请稍后重试')
  } finally {
    generating.value = false
  }
}

function onModalOk() {
  if (mode.value === 'dialog') {
    if (!generated.value || !generatedPrompt.value.trim()) {
      Message.warning('请先点「生成提示词」')
      return
    }
    // 名称与简述以用户填写为准，模型给的其他分类只补空缺，不覆盖用户输入
    if (draft.value) {
      const value = draft.value
      form.group = form.group.trim() || value.group || form.group
      if (value.domain && domainOptions.value.includes(value.domain)) form.domain = value.domain
      if (FORMS.includes(value.form as AgentForm)) form.form = value.form as AgentForm
      if (AGENT_TYPES.includes(value.agentType as AgentType)) form.agentType = value.agentType as AgentType
    }
  }
  submitCreate()
}

/** 提交新建：仅校验必填项，成功后写入列表并跳转工作台继续编排 */
async function submitCreate() {
  if (!form.name.trim()) { Message.warning('请填写智能体名称'); return }
  if (!form.group.trim()) { Message.warning('请填写场景组'); return }
  submitting.value = true
  try {
    // 责任人取当前登录人；后端会补齐 id、版本号、初始状态等字段
    // 描述创建额外带入模型写好的提示词与所选模型，表单创建时这些字段为空不传
    const created = await api.createAgent({
      ...form,
      owner: user.name || '当前用户',
      prompt: mode.value === 'dialog' ? generatedPrompt.value.trim() || undefined : undefined,
      modelId: mode.value === 'dialog' ? dialogueModel.value : undefined
    })
    agents.value.unshift(created)
    createVisible.value = false
    Message.success('草稿已创建，进入工作台继续编排')
    // 新建后不留在列表，直接进入工作台完成 Prompt、模型、工具与知识库配置
    router.push(`/create/workbench/${created.id}`)
  } catch (e) {
    Message.error((e as Error).message || '创建失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

/* ---------------- 跳转与展示 ---------------- */
/** 打开工作台：进入编排画布，完成 Prompt、模型、工具与知识库配置 */
function openWorkbench(id: string) {
  router.push(`/create/workbench/${id}`)
}
/** 查看详情：复用智能体广场的详情页，展示运行指标、输入输出与使用范围 */
function viewDetail(id: string) {
  router.push(`/square/${id}`)
}
/** 状态到 Arco 标签配色的映射：上线成功、灰度告警、待审核主色，其余保持中性 */
function statusClass(s: LifecycleStatus) {
  return s === '已上线' ? 'success' : s === '灰度中' ? 'warning' : s === '待审核' ? 'primary' : ''
}

/**
 * 删除入口可见性：复用「复制自草稿」产生的责任人语义 —— 复制品的责任人即复制者，
 * 因此责任人就是创建人。仅创建人本人、且状态为草稿/已下线时展示删除，
 * 与后端 AgentService#delete 的两条校验口径一致，避免点了才报 409。
 */
function canDelete(a: Agent) {
  return !!user.name && a.owner === user.name && ['草稿', '已下线'].includes(a.status)
}

/** 删除智能体：后端二次校验责任人与状态；成功后直接移出本地列表，不重载整页 */
async function removeAgent(a: Agent) {
  try {
    await runtime.deleteAgent(a.id)
    agents.value = agents.value.filter(x => x.id !== a.id)
    Message.success(`已删除「${a.name}」`)
  } catch (error) {
    Message.error((error as Error).message || '删除失败')
  }
}

// 首屏加载列表：进入页面即拉取全部智能体，筛选与分页均在前端完成（一期数据量较小）
onMounted(async () => {
  loading.value = true
  try {
    agents.value = await api.listAgents()
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.filter-bar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding: 12px 14px; }
.cards { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.agent-card { padding: 14px; transition: 0.18s; display: flex; flex-direction: column; }
.agent-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09); border-color: var(--primary-3, #94bfff); }
/* 卡片标题：头像 + 名称 + 状态，左对齐 */
.card-title {
  display: flex; align-items: center; gap: 10px;
  text-align: left; padding-bottom: 10px; border-bottom: 1px solid var(--line-2); margin-bottom: 10px;
}
.agent-ic {
  width: 38px; height: 38px; border-radius: 10px; flex: 0 0 38px;
  display: flex; align-items: center; justify-content: center;
  background: var(--brand-bg, #f2f7ff); color: var(--brand, #165dff);
}
.card-title .name { font-size: 14px; font-weight: 700; letter-spacing: 0.2px; flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.card-title .chip { flex: none; }
.tags { display: flex; gap: 5px; flex-wrap: wrap; justify-content: flex-start; }
.card-foot {
  display: flex; align-items: center; justify-content: flex-start; gap: 10px; margin-top: auto; padding-top: 10px;
  border-top: 1px solid var(--line-2); font-size: 11px; color: var(--ink-3); flex-wrap: wrap;
}
.card-foot b { color: var(--ink-1); font-size: 11.5px; }
.card-foot .foot-acts { display: flex; align-items: center; gap: 10px; margin-left: auto; }
.pager { display: flex; justify-content: flex-end; margin-top: 14px; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 0 12px; }
/* 对话创建 */
.dialog-create { display: flex; flex-direction: column; gap: 12px; }
.brief-form {
  display: flex; flex-direction: column; gap: 2px;
  padding: 14px 16px 12px; border: 1px solid var(--line); border-radius: 10px;
}
.brief-form :deep(.arco-form-item) { margin-bottom: 12px; }
.brief-form :deep(.arco-form) { width: 100%; }
/* 生成操作条：模型选择与生成按钮同排右对齐，模型中用于限定只用一处选择 */
.gen-bar { display: flex; align-items: center; justify-content: flex-end; gap: 8px; }
.gen-model { width: 240px; }
.prompt-result :deep(.arco-textarea-wrapper) { border-radius: 10px; }
.gen-loading { display: flex; justify-content: center; padding: 28px 0; }
@media (max-width: 1500px) { .cards { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 1100px) { .cards { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 760px) { .cards { grid-template-columns: 1fr; } }
</style>
