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
        <div class="d" style="color: var(--ink-3)">覆盖 {{ domainOptions.length }} 大业务域</div>
      </div>
      <div class="stat-card">
        <div class="k">已上线<div class="stat-icon"><icon-check-circle /></div></div>
        <div class="v">{{ stats.online }}<small>个</small></div>
        <div class="d">稳定运行 · 全量可用</div>
      </div>
      <div class="stat-card">
        <div class="k">灰度中<div class="stat-icon"><icon-experiment /></div></div>
        <div class="v">{{ stats.gray }}<small>个</small></div>
        <div class="d" style="color: var(--warning)">按比例放量观察</div>
      </div>
      <div class="stat-card">
        <div class="k">草稿<div class="stat-icon"><icon-edit /></div></div>
        <div class="v">{{ stats.draft }}<small>个</small></div>
        <div class="d" style="color: var(--ink-3)">待完成 Prompt / 工具编排</div>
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
        <div class="card-top">
          <div class="agent-ic"><icon-robot :size="19" /></div>
          <div class="flex1">
            <div class="row between">
              <b class="name">{{ a.name }}</b>
              <span class="chip" :class="statusClass(a.status)"><span class="dot"></span>{{ a.status }}</span>
            </div>
            <div class="meta">{{ a.domain }} · {{ a.group }} · 责任人 {{ a.owner }}</div>
          </div>
        </div>
        <p class="desc">{{ a.description }}</p>
        <div class="tags">
          <span class="chip primary">{{ a.form }}</span>
          <span class="chip success">{{ a.agentType }}</span>
          <span class="chip" :class="a.priority === 'P0' ? 'danger' : ''">{{ a.priority }}</span>
          <span v-if="a.hitl" class="chip danger">强制人工确认</span>
          <span class="chip">{{ a.version }}</span>
        </div>
        <div class="card-foot">
          <span>调用 <b class="mono">{{ a.calls.toLocaleString() }}</b></span>
          <span>更新 {{ a.updatedAt }}</span>
          <a-link @click="openWorkbench(a.id)">打开工作台</a-link>
          <a-link @click="viewDetail(a.id)">查看详情</a-link>
          <a-popconfirm
            v-if="canDelete(a)"
            content="确认删除该智能体？删除后不可恢复"
            @ok="removeAgent(a)"
          >
            <a-link status="danger">删除</a-link>
          </a-popconfirm>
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

    <!-- 新建智能体：支持表单填写与对话创建两种方式，对话创建使用平台已接入模型 -->
    <a-modal
      v-model:visible="createVisible"
      title="新建智能体"
      :width="720"
      :ok-loading="submitting"
      :mask-closable="false"
      :ok-text="mode === 'dialog' ? '创建草稿' : '创建'"
      @ok="onModalOk"
    >
      <a-tabs v-model:active-key="mode" type="rounded" size="small">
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
              <a-form-item label="优先级" required>
                <a-select v-model="form.priority">
                  <a-option value="P0">P0 最高</a-option>
                  <a-option value="P1">P1 高</a-option>
                  <a-option value="P2">P2 中</a-option>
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

        <a-tab-pane key="dialog" title="对话创建">
          <div class="dialog-create">
            <div class="dialog-model">
              <span class="dialog-model-label">需求理解模型</span>
              <a-select v-model="dialogueModel" placeholder="选择平台已接入的模型" :loading="modelsLoading" style="width: 280px">
                <a-option v-for="m in chatModels" :key="m.id" :value="m.id">
                  {{ m.name }} · {{ m.provider }}
                </a-option>
              </a-select>
              <span class="small muted">对话内容仅用于生成配置草稿，草稿需你确认后才会创建</span>
            </div>

            <!-- 对话创建：复用 AI 对话组件层，需求澄清与草稿生成走同一套交互 -->
            <div class="dialog-chat">
              <AgentChatPanel
                :agent="null"
                :history="chatMessages"
                :send-handler="handleCreateDialogue"
                :show-sessions="false"
                :show-head="true"
                :user-name="user.name"
                welcome-title="描述你要创建的智能体"
                welcome-desc="我会先澄清关键信息，再生成可直接落地的配置；生成草稿后可一键创建。"
              />
            </div>

            <div v-if="draft" class="draft-card">
              <div class="row gap8" style="margin-bottom: 10px">
                <b>模型生成的草稿</b>
                <span class="chip success">可创建</span>
                <span class="chip primary">{{ draft.form }}</span>
                <span class="chip">{{ draft.priority }}</span>
              </div>
              <div class="draft-grid">
                <div><span class="muted">名称</span><b>{{ draft.name }}</b></div>
                <div><span class="muted">业务域 / 场景组</span><b>{{ draft.domain }} · {{ draft.group }}</b></div>
                <div><span class="muted">人工确认</span><b>{{ draft.hitl ? '强制人工确认' : '无需强制' }}</b></div>
                <div><span class="muted">能力</span><b>{{ draft.capabilities.join('、') || '—' }}</b></div>
              </div>
              <p v-if="draft.description" class="draft-desc">{{ draft.description }}</p>
              <div class="row gap8">
                <a-button size="small" @click="applyDraft">应用到表单</a-button>
                <span class="small muted">应用后可调整名称、业务域与优先级，再点「创建」</span>
              </div>
            </div>
          </div>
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
  IconRobot, IconSearch, IconSend
} from '@arco-design/web-vue/es/icon'
import type { Agent, AgentForm, AgentType, ChatMessage, LifecycleStatus, ModelItem, Priority } from '@/types'
import { api, type AgentDialogueDraft } from '@/api'
import { runtime } from '@/api/runtime'
import { openStream } from '@/api/http'
import AgentChatPanel, { type ChatStreamEvent } from '@/components/ai-chat/AgentChatPanel.vue'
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
// 卡片每页 8 条，两列布局下约四行，兼顾首屏信息量与滚动成本
const pageSize = 8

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

/* ---------------- 对话创建 ---------------- */
// 创建方式：'form' 表单填写 / 'dialog' 对话创建
const mode = ref('form')
// 平台已接入模型：仅启用且支持文本生成的模型可用于需求理解
const models = ref<ModelItem[]>([])
const modelsLoading = ref(false)
const dialogueModel = ref('')
const chatModels = computed(() => models.value.filter(m =>
  m.status === '启用' && m.capabilities.some(c => ['文本生成', '推理', '代码'].includes(c))
))
const chatMessages = ref<ChatMessage[]>([])
const chatting = ref(false)
/** 本轮待送模型的附件材料（由对话组件抽取为文本后放入） */
const pendingAttachments: { name: string; text: string }[] = []
// 模型最新生成的草稿
const draft = ref<AgentDialogueDraft | null>(null)
// 已采用的草稿：创建时把 Prompt、能力与工具一并提交
const appliedDraft = ref<AgentDialogueDraft | null>(null)

/** 打开新建弹窗：重置两种创建方式的状态，并加载平台已接入模型 */
async function openCreate() {
  Object.assign(form, createDefault())
  mode.value = 'form'
  chatMessages.value.splice(0, chatMessages.value.length)
  pendingAttachments.length = 0
  draft.value = null
  appliedDraft.value = null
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
 * 一轮需求澄清（流式）：由选定模型理解意图，思考过程与正文增量实时回推给对话组件，
 * 达到条件时在 done 帧返回草稿；返回值作为本轮完整答复写入气泡。
 *
 * <p>附件已在前端抽取为文本，作为本轮参考材料随请求发送，
 * 模型据此理解用户上传的制度、表格或语音内容。</p>
 */
async function handleCreateDialogue(
  text: string,
  onEvent?: (e: ChatStreamEvent) => void
): Promise<string> {
  if (!dialogueModel.value) throw new Error('请先选择需求理解模型')
  chatting.value = true
  try {
    // 历史只取已完成的消息；attachments 由调用方在事件回调里合并
    const history = chatMessages.value
      .filter(m => m.role === 'user' || m.content)
      .map(m => ({ role: m.role, content: m.content }))
    history.push({ role: 'user', content: text })
    const attachments = pendingAttachments.splice(0, pendingAttachments.length)
    let reply = ''
    let failed = ''
    await openStream('/v1/agents/dialogue/stream', {
      modelId: dialogueModel.value,
      messages: history,
      attachments
    }, (event, data) => {
      if (event === 'thinking' && data.text) {
        onEvent?.({ type: 'thinking', text: String(data.text) })
      } else if (event === 'done') {
        reply = String(data.reply ?? '')
        onEvent?.({
          type: 'done',
          reply,
          tokens: Number(data.tokens ?? 0),
          latencyMs: Number(data.latencyMs ?? 0)
        })
        if (data.draft) {
          draft.value = data.draft as AgentDialogueDraft
          Message.success('已生成智能体草稿，可直接创建或应用到表单')
        }
      } else if (event === 'error') {
        failed = String(data.message ?? '回复失败')
        onEvent?.({ type: 'error', message: failed })
      }
    })
    if (failed) throw new Error(failed)
    if (!reply) throw new Error('模型未返回内容，请补充需求后重试')
    chatMessages.value.push({ role: 'assistant', content: reply, time: new Date().toISOString() })
    return reply
  } finally {
    chatting.value = false
  }
}

/** 把模型草稿写入表单；枚举做白名单兜底，避免脏值写进下拉框 */
function fillFromDraft(value: AgentDialogueDraft) {
  Object.assign(form, {
    name: value.name || form.name,
    domain: value.domain || form.domain,
    group: value.group || form.group,
    form: (FORMS.includes(value.form as AgentForm) ? value.form : form.form) as AgentForm,
    agentType: (AGENT_TYPES.includes(value.agentType as AgentType) ? value.agentType : form.agentType) as AgentType,
    priority: (['P0', 'P1', 'P2'].includes(value.priority) ? value.priority : form.priority) as Priority,
    description: value.description || form.description,
    hitl: Boolean(value.hitl)
  })
}

/** 采用草稿并回到表单，便于人工确认后创建 */
function applyDraft() {
  if (!draft.value) return
  fillFromDraft(draft.value)
  appliedDraft.value = draft.value
  mode.value = 'form'
  Message.success('已填入表单，请确认后创建')
}

/** 弹窗确认：对话模式下直接用最新草稿创建 */
function onModalOk() {
  if (mode.value === 'dialog') {
    if (!draft.value) {
      Message.warning('请先完成对话并等待模型生成草稿')
      return
    }
    fillFromDraft(draft.value)
    appliedDraft.value = draft.value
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
    // 对话草稿额外带入 Prompt、能力、工具与所选模型，表单创建时这些字段为空不传
    const created = await api.createAgent({
      ...form,
      owner: user.name || '当前用户',
      prompt: appliedDraft.value?.prompt || undefined,
      capabilities: appliedDraft.value?.capabilities?.length ? appliedDraft.value.capabilities : undefined,
      tools: appliedDraft.value?.tools?.length ? appliedDraft.value.tools : undefined,
      modelId: appliedDraft.value ? dialogueModel.value : undefined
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
.cards { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.agent-card { padding: 15px 16px; transition: 0.18s; }
.agent-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09); border-color: var(--primary-3, #94bfff); }
.card-top { display: flex; gap: 10px; align-items: center; }
.agent-ic {
  width: 40px; height: 40px; border-radius: 10px; flex: 0 0 40px;
  display: flex; align-items: center; justify-content: center;
  background: var(--brand-bg); color: var(--brand);
}
.name { font-size: 14.5px; }
.meta { font-size: 11px; color: var(--ink-3); margin-top: 3px; }
.desc {
  font-size: 12px; color: var(--ink-2); line-height: 1.65; margin: 10px 0; min-height: 39px;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.tags { display: flex; gap: 5px; flex-wrap: wrap; }
.card-foot {
  display: flex; align-items: center; gap: 14px; margin-top: 11px; padding-top: 10px;
  border-top: 1px solid var(--line-2); font-size: 11px; color: var(--ink-3);
}
.card-foot b { color: var(--ink-1); font-size: 11.5px; }
.pager { display: flex; justify-content: flex-end; margin-top: 14px; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 0 12px; }
/* 对话创建 */
.dialog-create { display: flex; flex-direction: column; gap: 10px; }
/* 模型选择行：与下方对话区左对齐，弱化表单感 */
.dialog-model {
  display: flex; align-items: center; gap: 10px; flex-wrap: wrap;
  padding: 8px 12px; background: var(--fill-1); border: 1px solid var(--line); border-radius: 10px;
}
.dialog-model-label { font-size: 12.5px; font-weight: 600; color: var(--ink-2); }
/* 对话区固定高度，内部滚动，避免弹窗被长对话撑开 */
.dialog-chat { display: flex; height: 460px; min-height: 0; }
.chat-box {
  height: 260px; overflow-y: auto; padding: 12px;
  background: var(--fill-1); border-radius: 10px;
  display: flex; flex-direction: column; gap: 10px;
}
.chat-row { display: flex; }
.chat-row.user { justify-content: flex-end; }
.bubble {
  max-width: 82%; padding: 9px 12px; border-radius: 10px;
  background: var(--panel-bg); border: 1px solid var(--line-2);
  font-size: 12.5px; line-height: 1.7; white-space: pre-wrap; word-break: break-word;
}
.chat-row.user .bubble { background: var(--brand-bg); border-color: var(--primary-3, #94bfff); }
.bubble.typing { color: var(--ink-3); }
.chat-input { display: flex; gap: 10px; align-items: flex-end; }
.chat-input .arco-textarea-wrapper { flex: 1; }
.draft-card { padding: 12px 14px; border: 1px solid var(--primary-3, #94bfff); background: var(--brand-bg); border-radius: 10px; }
.draft-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px 14px; }
.draft-grid > div { display: flex; flex-direction: column; gap: 2px; font-size: 12px; }
.draft-grid .muted { font-size: 11px; }
.draft-desc { margin: 8px 0 10px; font-size: 12px; color: var(--ink-2); line-height: 1.6; }
@media (max-width: 1200px) { .cards { grid-template-columns: 1fr; } }
</style>
