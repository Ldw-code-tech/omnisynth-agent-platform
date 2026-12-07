<template>
  <div class="agent-list">
    <!-- 页面头部：指标概览 + 视图切换 + 新建入口 -->
    <div class="page-head">
      <div>
        <h1>智能体创建</h1>
        <div class="desc">创建中心 · 智能体元数据统一管理，编排能力在「智能体工作台」完成</div>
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

    <!-- 一期边界说明：避免业务方误以为本页能完成编排 -->
    <div class="notice info">
      <icon-info-circle />
      一期窄边界：本页仅管理智能体元数据（名称、业务域、形态、优先级、责任人等），Prompt 编排、模型选择、工具挂载与知识库绑定统一在「智能体工作台」内完成。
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
          <span class="chip" :class="a.priority === 'P0' ? 'danger' : ''">{{ a.priority }}</span>
          <span v-if="a.hitl" class="chip danger">强制 HITL</span>
          <span class="chip">{{ a.version }}</span>
        </div>
        <div class="card-foot">
          <span>调用 <b class="mono">{{ a.calls.toLocaleString() }}</b></span>
          <span>更新 {{ a.updatedAt }}</span>
          <a-link @click="openWorkbench(a.id)">打开工作台</a-link>
          <a-link @click="viewDetail(a.id)">查看详情</a-link>
        </div>
      </div>
    </div>

    <!-- 表格视图 -->
    <div v-else class="panel mt16">
      <a-table :data="paged" :pagination="false" :loading="loading" row-key="id" :scroll="{ x: 1180 }">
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
          <a-table-column title="操作" :width="170" fixed="right">
            <template #cell="{ record }">
              <a-link @click="openWorkbench(record.id)">打开工作台</a-link>
              <a-link style="margin-left: 10px" @click="viewDetail(record.id)">查看详情</a-link>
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

    <!-- 新建智能体：仅采集元数据，提交后直接进入工作台编排 -->
    <a-modal
      v-model:visible="createVisible"
      title="新建智能体"
      :width="560"
      :ok-loading="submitting"
      :mask-closable="false"
      @ok="submitCreate"
    >
      <a-form :model="form" layout="vertical">
        <a-form-item label="智能体名称" required>
          <a-input v-model="form.name" placeholder="例如：会议通知提醒与回执催办" />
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
        <a-form-item label="高风险动作（HITL）">
          <a-space direction="vertical" size="small">
            <a-switch v-model="form.hitl" />
            <span class="small muted">开启后，涉及用印 / 派单 / 发布 / 资金 / 合规初筛的动作必须人工确认</span>
          </a-space>
        </a-form-item>
      </a-form>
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
  IconCheckCircle, IconEdit, IconExperiment, IconInfoCircle, IconPlus,
  IconRobot, IconSearch
} from '@arco-design/web-vue/es/icon'
import type { Agent, AgentForm, LifecycleStatus, Priority } from '@/types'
import { api } from '@/api'
import { SEED_AGENT_GROUPS } from '@/mock/seed'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const user = useUserStore()

// 形态与生命周期枚举与智能体工作台共用同一套口径，避免列表与详情出现状态名称不一致
const FORMS: AgentForm[] = ['监测预警型', '流程执行型', '内容生成型', '检索问答型', '审核校验型', '交互服务型']
const STATUSES: LifecycleStatus[] = ['草稿', '待审核', '灰度中', '已上线', '已下线']
// 业务域直接取自种子数据的分组键，保证筛选选项与后端返回的 domain 字段一致
const domainOptions = Object.keys(SEED_AGENT_GROUPS)

// 智能体全量列表：筛选、分页与指标卡均以这一份数据为唯一来源
const agents = ref<Agent[]>([])
// 首屏加载标记：只驱动表格 loading，卡片视图通过空态兜底
const loading = ref(false)
// 默认卡片视图便于业务方浏览简介，表格视图用于密集检索与快速操作
const viewMode = ref<'card' | 'table'>('card')
// 当前页码：与分页器双向绑定，筛选条件变化时重置
const page = ref(1)
// 卡片每页 8 条，两列布局下约四行，兼顾首屏信息量与滚动成本
const pageSize = 8

// 筛选条件集中管理，空字符串表示不限制该维度
const filter = reactive<{ kw: string; domain: string; form: AgentForm | ''; status: LifecycleStatus | '' }>({
  kw: '',
  domain: '',
  form: '',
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
    if (filter.status && a.status !== filter.status) return false
    if (kw && !`${a.name}${a.description}${a.owner}${a.group}`.includes(kw)) return false
    return true
  })
})
// 当前页切片：仅对已筛选结果分页，避免前端在未过滤数据上计算页码
const paged = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))

// 筛选条件变化回到第一页，避免停留在不存在的页码
watch(() => [filter.kw, filter.domain, filter.form, filter.status], () => { page.value = 1 })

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
  priority: Priority
  description: string
  hitl: boolean
}

/** 新建表单默认值：默认落在会议保障域与内容生成型，降低填写成本 */
const createDefault = (): CreateForm => ({
  name: '',
  domain: '会议全流程智能保障',
  group: '会议管理',
  form: '内容生成型',
  priority: 'P1',
  description: '',
  hitl: false
})
const form = reactive<CreateForm>(createDefault())

/** 打开新建弹窗：每次重置为默认值，避免上次填写内容残留 */
function openCreate() {
  Object.assign(form, createDefault())
  createVisible.value = true
}

/** 提交新建：仅校验必填项，成功后写入列表并跳转工作台继续编排 */
async function submitCreate() {
  if (!form.name.trim()) { Message.warning('请填写智能体名称'); return }
  if (!form.group.trim()) { Message.warning('请填写场景组'); return }
  submitting.value = true
  try {
    // 责任人取当前登录人；后端会补齐 id、版本号、初始状态等字段
    const created = await api.createAgent({ ...form, owner: user.name || '当前用户' })
    agents.value.unshift(created)
    createVisible.value = false
    Message.success('草稿已创建，进入工作台继续编排')
    // 新建后不留在列表，直接进入工作台完成 Prompt、模型、工具与知识库配置
    router.push(`/create/workbench/${created.id}`)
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
.agent-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09); border-color: #b9d3ff; }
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
@media (max-width: 1200px) { .cards { grid-template-columns: 1fr; } }
</style>
