<template>
  <!--
    智能体广场
    页面职责：统一门户与分类检索，支持卡片/列表两种视图浏览智能体，并可订阅或进入详情。
    用户场景：业务人员按业务域/形态/优先级查找可用智能体；开发者从广场进入创建流程。
    数据来源：src/api 的 api.listAgents、api.favorites（读），api.toggleFavorite、api.createAgent（写）。
    权限与路由：路由 /square，meta.module = 'square'；「创建智能体」按钮受 user.canAccess('create') 控制。
    一期边界：分类目录由后端智能体数据聚合；分页为前端切片，非服务端分页。
  -->
  <div class="square">
    <div class="page-head">
      <div>
        <h1>智能体广场</h1>
      </div>
      <!-- 视图切换 + 创建入口：创建按钮仅对有创建权限的角色展示 -->
      <div class="acts">
        <!-- 资产类型切换：智能体 / 工作流，对应 P2-G 工作流广场 -->
        <a-radio-group v-model="assetType" type="button" size="small" @change="onAssetChange">
          <a-radio value="agent">智能体</a-radio>
          <a-radio value="workflow">工作流</a-radio>
        </a-radio-group>
        <a-radio-group v-if="assetType === 'agent'" v-model="viewMode" type="button" size="small">
          <a-radio value="card">卡片</a-radio>
          <a-radio value="list">列表</a-radio>
        </a-radio-group>
        <a-button v-if="user.canAccess('create') && assetType === 'agent'" type="primary" @click="createVisible = true">
          <template #icon><icon-plus /></template>创建智能体
        </a-button>
        <a-button v-if="user.canAccess('create') && assetType === 'workflow'" type="primary" @click="router.push('/create/workflows')">
          <template #icon><icon-plus /></template>新建工作流
        </a-button>
      </div>
    </div>

    <div class="square-grid">
      <!-- 分类目录：业务域可展开场景组，点击写入 filter 联动右侧列表 -->
      <div class="panel cat-panel">
        <div class="panel-h">
          <b>分类目录</b>
          <a-link v-if="filter.domain" @click="filter.domain = ''">清除</a-link>
        </div>
        <div class="panel-b tight tree">
          <div class="tree-all" :class="{ active: !filter.domain }" @click="filter.domain = ''">
            <icon-apps /> 全部业务域
            <span class="count">{{ assetType === 'agent' ? agents.length : workflowCards.length }}</span>
          </div>
          <div v-for="d in domains" :key="d.name" class="tree-domain">
            <div class="tree-row" :class="{ active: filter.domain === d.name }" @click="filter.domain = d.name">
              <icon-down v-if="filter.domain === d.name" />
              <icon-right v-else />
              <span>{{ d.name }}</span>
              <span class="count">{{ d.count }}</span>
            </div>
            <div v-if="filter.domain === d.name" class="tree-groups">
              <div
                v-for="g in d.groups"
                :key="g"
                class="tree-group"
                :class="{ active: filter.group === g }"
                @click.stop="filter.group = filter.group === g ? '' : g"
              >
                {{ g }}
              </div>
            </div>
          </div>
        </div>

        <!-- 榜单（T-M12-03）：热度 / 新品 / 好评三榜切换，覆盖智能体、工作流与技能 -->
        <div class="rank-panel">
          <div class="rank-h">
            <b>广场榜单 TOP5</b>
            <a-radio-group v-model="rankType" type="button" size="mini" @change="loadRankings">
              <a-radio value="hot">热度</a-radio>
              <a-radio value="new">新品</a-radio>
              <a-radio value="rating">好评</a-radio>
            </a-radio-group>
          </div>
          <div v-if="!rankTop.length" class="small muted rank-empty">暂无排行数据</div>
          <div v-for="item in rankTop" :key="item.subjectType + item.subjectId" class="rank-row" @click="openRanking(item)">
            <span class="rank-no" :class="item.rank <= 3 ? 'hot' : ''">{{ item.rank }}</span>
            <span class="rank-name">{{ item.name }}</span>
            <span class="rank-val mono">{{ rankValue(item) }}</span>
          </div>
        </div>
      </div>

      <div>
        <!-- 筛选区：关键词/形态/优先级/订阅范围组合过滤，右侧显示命中数量 -->
        <div class="panel">
          <div class="panel-b filter-bar">
            <a-input v-model="filter.kw" placeholder="搜索名称 / 责任人 / 场景组" allow-clear style="max-width: 280px">
              <template #prefix><icon-search /></template>
            </a-input>
            <a-select v-if="assetType === 'agent'" v-model="filter.form" placeholder="全部形态" allow-clear style="width: 150px">
              <a-option v-for="f in FORMS" :key="f" :value="f">{{ f }}</a-option>
            </a-select>
            <a-select v-model="filter.priority" placeholder="全部优先级" allow-clear style="width: 130px">
              <a-option value="P0">P0 最高</a-option>
              <a-option value="P1">P1 高</a-option>
              <a-option value="P2">P2 中</a-option>
            </a-select>
            <a-radio-group v-model="filter.scope" type="button" size="small">
              <a-radio value="all">全部</a-radio>
              <a-radio value="fav">我的订阅</a-radio>
              <a-radio value="hitl">人工确认</a-radio>
            </a-radio-group>
            <span class="small muted" style="margin-left: auto">共 {{ currentTotal }} 个结果</span>
          </div>
        </div>

        <!-- 场景包专区（T-M12-04）：组合资产一键安装，不复制资产本体 -->
        <div v-if="scenes.length" class="panel mt16 scene-zone">
          <div class="panel-h">
            <b>场景包专区</b>
            <span class="small muted">智能体 + 工作流 + 技能组合，一键安装到工作台</span>
          </div>
          <div class="panel-b scene-grid">
            <div v-for="s in scenes" :key="s.id" class="scene-card" :style="{ '--scene-color': s.coverColor }">
              <div class="scene-top">
                <b>{{ s.name }}</b>
                <span class="chip" :class="s.status === '上架' ? 'success' : ''">{{ s.status }}</span>
              </div>
              <p class="desc">{{ s.description }}</p>
              <div class="tags">
                <span v-if="s.category" class="chip primary">{{ s.category }}</span>
                <span class="chip">{{ s.items.length }} 个资产</span>
                <span class="chip">已安装 {{ s.installs }}</span>
              </div>
              <div class="row between mt8">
                <span class="small muted">{{ s.items.map(i => i.name).join(' · ') }}</span>
                <a-button
                  size="mini"
                  type="primary"
                  :status="s.installed ? 'success' : 'normal'"
                  :disabled="s.installed || s.status !== '上架'"
                  :loading="installing === s.id"
                  @click="install(s.id)"
                >{{ s.installed ? '已安装' : '一键安装' }}</a-button>
              </div>
            </div>
          </div>
        </div>

        <!-- 空结果兜底：提示调整筛选条件 -->
        <div v-if="!currentTotal" class="panel mt16 empty-box">
          <icon-search :size="26" />
          <div class="mt8">未找到匹配的{{ assetType === 'agent' ? '智能体' : '工作流' }}，请调整筛选条件</div>
        </div>

        <!-- 卡片视图：突出状态、标签、订阅入口与调用/成功率/满意度 -->
        <div v-else-if="assetType === 'agent' && viewMode === 'card'" class="cards mt16">
          <div v-for="a in paged" :key="a.id" class="agent-card panel" @click="goDetail(a.id)">
            <div class="card-top">
              <div v-if="a.avatar" class="agent-ic agent-ic-img">
                <img :src="a.avatar" alt="" />
              </div>
              <div v-else class="agent-ic" :style="iconStyle(a.form)">
                <component :is="iconOf(a.form)" :size="20" />
              </div>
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
              <span v-if="a.hitl" class="chip danger">人工确认</span>
              <span class="chip" v-if="favorites.includes(a.id)" @click.stop="toggleFav(a.id)">
                <icon-star-fill style="color:#ffb400" />已订阅
              </span>
              <span class="chip" v-else @click.stop="toggleFav(a.id)"><icon-star />订阅</span>
            </div>
            <div class="card-foot">
              <span>调用 <b class="mono">{{ a.calls.toLocaleString() }}</b></span>
              <span>成功率 <b class="mono">{{ a.successRate }}%</b></span>
              <span v-if="ratingOf(a.id)" class="rating-mini">
                <icon-star-fill style="color:#ffb400" />
                <b class="mono">{{ ratingOf(a.id)!.average.toFixed(1) }}</b>
                <span class="muted">({{ ratingOf(a.id)!.count }})</span>
              </span>
              <span v-else>满意度 <b class="mono">{{ a.satisfaction }}%</b></span>
              <a-link @click.stop="cloneAgent(a.id)">复制</a-link>
              <a-popconfirm
                v-if="canDelete(a)"
                content="确认删除该智能体？删除后不可恢复"
                @ok="removeAgent(a)"
              >
                <a-link status="danger" @click.stop>删除</a-link>
              </a-popconfirm>
              <a-link>详情 →</a-link>
            </div>
          </div>
        </div>

        <!-- 列表视图：紧凑表格，行点击进入详情 -->
        <div v-else-if="assetType === 'agent'" class="panel mt16">
          <a-table :data="paged" :pagination="false" row-key="id" @row-click="(r: any) => goDetail(r.id)">
            <template #columns>
              <a-table-column title="智能体" data-index="name">
                <template #cell="{ record }">
                  <b>{{ record.name }}</b>
                  <div class="small muted">{{ record.domain }} · {{ record.group }}</div>
                </template>
              </a-table-column>
              <a-table-column title="形态" data-index="form" :width="110" />
              <a-table-column title="优先级" data-index="priority" :width="80" />
              <a-table-column title="责任人" data-index="owner" :width="90" />
              <a-table-column title="状态" :width="100">
                <template #cell="{ record }">
                  <span class="chip" :class="statusClass(record.status)">{{ record.status }}</span>
                </template>
              </a-table-column>
              <a-table-column title="调用量" :width="100">
                <template #cell="{ record }"><span class="mono">{{ record.calls.toLocaleString() }}</span></template>
              </a-table-column>
              <a-table-column title="成功率" :width="90">
                <template #cell="{ record }">{{ record.successRate }}%</template>
              </a-table-column>
            </template>
          </a-table>
        </div>

        <!-- 工作流卡片（P2-G）：流程即智能体，支持订阅与进入详情发起真实执行 -->
        <div v-else class="cards mt16">
          <div v-for="w in pagedWorkflows" :key="w.id" class="agent-card panel" @click="goWorkflow(w.id)">
            <div class="card-top">
              <div class="agent-ic" style="background:var(--brand-bg);color:var(--brand)"><icon-branch :size="20" /></div>
              <div class="flex1">
                <div class="row between">
                  <b class="name">{{ w.name }}</b>
                  <span class="chip" :class="statusClass(w.status)"><span class="dot"></span>{{ w.status }}</span>
                </div>
                <div class="meta">{{ w.domain }} · 责任人 {{ w.owner }}</div>
              </div>
            </div>
            <p class="desc">{{ w.description }}</p>
            <div class="tags">
              <span class="chip primary">{{ w.version }}</span>
              <span class="chip">触发：{{ w.trigger }}</span>
              <span class="chip">节点 {{ w.nodeCount }}</span>
              <span v-if="w.hitl" class="chip danger">人工确认</span>
              <span v-if="w.subscribed" class="chip" @click.stop="toggleWorkflowFav(w.id, true)">
                <icon-star-fill style="color:#ffb400" />已订阅
              </span>
              <span v-else class="chip" @click.stop="toggleWorkflowFav(w.id, false)"><icon-star />订阅</span>
            </div>
            <div class="card-foot">
              <span>运行 <b class="mono">{{ w.runs.toLocaleString() }}</b></span>
              <span>成功率 <b class="mono">{{ w.successRate }}%</b></span>
              <span>耗时 <b class="mono">{{ w.avgCostMs }}ms</b></span>
              <a-link @click.stop="cloneWorkflow(w.id)">复制</a-link>
              <a-link>发起 / 详情 →</a-link>
            </div>
          </div>
        </div>

        <!-- 前端分页：按 pageSize 切片，筛选条件变化时自动回到第一页 -->
        <div class="pager">
          <a-pagination
            v-model:current="page"
            :total="currentTotal"
            :page-size="pageSize"
            size="small"
            show-total
          />
        </div>
      </div>
    </div>

    <!-- 创建智能体：一期仅录入元数据并生成草稿，创建后跳转工作台继续编排 -->
    <a-modal v-model:visible="createVisible" title="创建智能体" :width="560" @ok="submitCreate">
      <a-form :model="form" layout="vertical">
        <a-form-item label="名称" required>
          <a-input v-model="form.name" placeholder="例如：会议通知提醒与回执催办" />
        </a-form-item>
        <a-form-item label="智能体类型" required>
          <a-select v-model="form.agentType">
            <a-option value="通用智能体">通用智能体（职能类 / 日常辅助）</a-option>
            <a-option value="专业智能体">专业智能体（细分行业领域）</a-option>
          </a-select>
          <div class="small muted">合同 / 会议 / 财务 / 人力资源等职能场景选通用；医疗、教育、制造等行业场景选专业</div>
        </a-form-item>
        <div class="grid2">
          <a-form-item label="业务域">
            <a-select v-model="form.domain">
              <a-option v-for="d in domains" :key="d.name" :value="d.name">{{ d.name }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="场景组">
            <a-input v-model="form.group" placeholder="例如：会议管理" />
          </a-form-item>
          <a-form-item label="形态标签">
            <a-select v-model="form.form">
              <a-option v-for="f in FORMS" :key="f" :value="f">{{ f }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="优先级">
            <a-select v-model="form.priority">
              <a-option value="P0">P0</a-option><a-option value="P1">P1</a-option><a-option value="P2">P2</a-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="简介">
          <a-textarea v-model="form.description" :rows="3" placeholder="一句话说明智能体解决什么问题" />
        </a-form-item>
        <a-checkbox v-model="form.hitl">包含高风险动作，强制插入人工确认节点</a-checkbox>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
/**
 * 智能体广场
 * 用户场景：业务人员按业务域/形态快速找到智能体，查看详情、订阅或试用；
 * 开发者可从广场进入创建流程。分类目录与筛选器共享同一份过滤状态。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconApps, IconBranch, IconDown, IconInfoCircle, IconPlus, IconRight, IconRobot,
  IconSearch, IconStar, IconStarFill
} from '@arco-design/web-vue/es/icon'
import type { Agent, AgentForm, RatingSummary, ScenePackageView, SquareRankItem, SquareRankType, WorkflowCard } from '@/types'
import { api } from '@/api'
import { runtime, runtimeAvailable } from '@/api/runtime'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

/** 智能体形态枚举：筛选下拉与创建表单共用，顺序即展示顺序 */
const FORMS: AgentForm[] = ['监测预警型', '流程执行型', '内容生成型', '检索问答型', '审核校验型', '交互服务型']
/** 智能体全量数据：列表、分类目录计数与筛选的数据源 */
const agents = ref<Agent[]>([])
/** 当前用户订阅的智能体 id 集合：驱动订阅按钮态与「我的订阅」筛选 */
const favorites = ref<string[]>([])
/** 视图模式：卡片或列表，仅影响展示不改数据 */
const viewMode = ref<'card' | 'list'>('card')
/** 资产类型：智能体 / 工作流（P2-G 工作流广场） */
const assetType = ref<'agent' | 'workflow'>('agent')
/** 工作流广场数据：来自后端 /api/v1/workflow-square */
const workflowCards = ref<WorkflowCard[]>([])
/** 广场榜单（T-M12-03）：热度 / 新品 / 好评，覆盖智能体、工作流与技能 */
const rankType = ref<SquareRankType>('hot')
const rankTop = ref<SquareRankItem[]>([])
/** 智能体评分汇总：按资产 id 索引，卡片直接展示星级 */
const ratingMap = ref<Record<string, RatingSummary>>({})
/** 场景包列表（T-M12-04） */
const scenes = ref<ScenePackageView[]>([])
/** 正在安装的场景包 id */
const installing = ref('')
/** 工作流广场是否已加载，避免切换 tab 时重复请求 */
const workflowLoaded = ref(false)
/** 创建智能体弹窗可见性 */
const createVisible = ref(false)

/** 筛选状态：分类目录与筛选区共享同一份；kw 支持从路由 query 带入 */
const filter = reactive({
  kw: (route.query.kw as string) || '',
  domain: '',
  group: '',
  form: '',
  priority: '',
  scope: 'all'
})
/** 当前页码：筛选条件变化时会重置为 1 */
const page = ref(1)
/** 每页条数：前端分页固定 8 条 */
const pageSize = 8

/** 创建表单的默认值工厂：每次重置都返回新对象，避免引用共享 */
const createDefault = () => ({
  name: '', domain: '会议全流程智能保障', group: '会议管理',
  form: '内容生成型' as AgentForm, agentType: '通用智能体' as Agent['agentType'],
  priority: 'P1' as Agent['priority'],
  description: '', hitl: false
})
/** 创建智能体表单草稿，提交成功后重置 */
const form = reactive(createDefault())

/** 监听路由关键词：从首页/搜索结果跳入时同步到筛选，并回到第一页 */
watch(() => route.query.kw, (v) => { filter.kw = (v as string) || ''; page.value = 1 })

/** 分类目录：智能体以 seed 场景组为底；工作流按业务域聚合 */
const domains = computed(() => {
  if (assetType.value === 'workflow') {
    const names = [...new Set(workflowCards.value.map(w => w.domain))]
    return names.map(name => ({
      name,
      groups: [] as string[],
      count: workflowCards.value.filter(w => w.domain === name).length
    }))
  }
  // 业务域与场景组直接由后端智能体数据聚合，避免维护第二份分类字典
  const names = [...new Set(agents.value.map(a => a.domain))]
  return names.map(name => ({
    name,
    groups: [...new Set(agents.value.filter(a => a.domain === name).map(a => a.group))],
    count: agents.value.filter(a => a.domain === name).length
  }))
})

/** 组合过滤：先按域/组，再按形态/优先级/订阅范围，最后做关键词模糊匹配 */
const filtered = computed(() => {
  const kw = filter.kw.trim()
  return agents.value.filter(a => {
    if (filter.domain && a.domain !== filter.domain) return false
    if (filter.group && a.group !== filter.group) return false
    if (filter.form && a.form !== filter.form) return false
    if (filter.priority && a.priority !== filter.priority) return false
    if (filter.scope === 'fav' && !favorites.value.includes(a.id)) return false
    if (filter.scope === 'hitl' && !a.hitl) return false
    // 关键词拼接名称/责任人/场景组/简介多字段后 includes，兼顾多种检索习惯
    if (kw && !(a.name + a.owner + a.group + a.description).includes(kw)) return false
    return true
  })
})
/** 当前页数据：基于过滤结果做前端切片 */
const paged = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))

/* ============ P2-G 工作流广场 ============ */

/** 工作流筛选：与智能体共用关键词/业务域/优先级/订阅范围条件，形态条件不适用 */
const filteredWorkflows = computed(() => {
  const kw = filter.kw.trim()
  return workflowCards.value.filter(w => {
    if (filter.domain && w.domain !== filter.domain) return false
    if (filter.priority && w.priority !== filter.priority) return false
    if (filter.scope === 'fav' && !w.subscribed) return false
    if (filter.scope === 'hitl' && !w.hitl) return false
    if (kw && !(w.name + w.owner + w.domain + w.description).includes(kw)) return false
    return true
  })
})
/** 工作流当前页 */
const pagedWorkflows = computed(() =>
  filteredWorkflows.value.slice((page.value - 1) * pageSize, page.value * pageSize))
/** 当前资产类型的结果总数：空态与分页共用 */
const currentTotal = computed(() =>
  assetType.value === 'agent' ? filtered.value.length : filteredWorkflows.value.length)

/** 智能体评分：未加载到评分时不展示，避免出现 0 分误导 */
function ratingOf(id: string) {
  return ratingMap.value[id] || null
}

/** 榜单数值列：按当前榜单类型展示调用量 / 评分 / 安装量 */
function rankValue(item: SquareRankItem) {
  if (rankType.value === 'rating') return `${item.rating.toFixed(1)} 分`
  if (rankType.value === 'new') return (item.updatedAt || '').slice(0, 10)
  return item.calls.toLocaleString()
}

/** 任一筛选条件变化都回到第一页，避免停留在越界页码 */
watch(() => [filter.kw, filter.domain, filter.group, filter.form, filter.priority, filter.scope], () => { page.value = 1 })

/** 状态到标签样式映射：已上线/灰度中/待审核，其余为默认 */
function statusClass(s: string) {
  return s === '已上线' ? 'success' : s === '灰度中' ? 'warning' : s === '待审核' ? 'primary' : ''
}
/** 按形态返回图标底色，帮助用户快速区分智能体类型 */
function iconStyle(form: AgentForm) {
  const map: Record<string, string> = {
    '流程执行型': 'background:var(--brand-bg);color:var(--brand)',
    '检索问答型': 'background:var(--success-bg);color:#00b42a',
    '内容生成型': 'background:var(--warning-bg);color:#ff7d00',
    '审核校验型': 'background:var(--danger-bg);color:#f53f3f',
    '监测预警型': 'background:var(--purple-bg);color:#722ed1',
    '交互服务型': 'background:var(--cyan-bg);color:#13c2c2'
  }
  return map[form] || 'background:var(--fill-2);color:var(--ink-2)'
}
/** 形态图标：一期统一使用机器人图标，保留方法便于后续按形态差异化 */
function iconOf(_form: AgentForm) { return IconRobot }

/** 进入详情页：统一由广场路由拼接 id */
function goDetail(id: string) { router.push(`/square/${id}`) }

/** 订阅/取消订阅：接口返回最新收藏列表，直接覆盖本地状态并给出反馈 */
async function toggleFav(id: string) {
  favorites.value = await api.toggleFavorite(id)
  Message.success(favorites.value.includes(id) ? '已订阅，动态将推送提醒' : '已取消订阅')
}

/** 创建智能体：名称必填，接口生成草稿后插入列表首行并跳转工作台编排 */
async function submitCreate() {
  if (!form.name.trim()) { Message.warning('请填写智能体名称'); return }
  const created = await api.createAgent({ ...form, owner: user.name })
  // 新草稿置顶，便于用户立即看到创建结果
  agents.value.unshift(created)
  createVisible.value = false
  Object.assign(form, createDefault())
  Message.success('已创建草稿，前往工作台继续编排')
  router.push(`/create/workbench/${created.id}`)
}

/** 切换资产类型：重置分页与场景组，首次切到工作流时按需加载 */
async function onAssetChange() {
  page.value = 1
  filter.group = ''
  if (assetType.value === 'workflow' && !workflowLoaded.value) {
    await loadWorkflows()
  }
}

/** 加载工作流广场；后端不可用时给出明确提示而不是白屏 */
async function loadWorkflows() {
  if (!(await runtimeAvailable())) {
    workflowLoaded.value = true
    Message.info('工作流广场依赖二期后端服务，启动 omnisynth-server 后可浏览真实工作流')
    return
  }
  try {
    workflowCards.value = await runtime.listWorkflowSquare({})
  } catch (error) {
    Message.warning((error as Error).message || '工作流广场加载失败')
  } finally {
    workflowLoaded.value = true
  }
}

/** 进入工作流详情（发起执行 / 订阅） */
function goWorkflow(id: string) {
  router.push(`/square/workflows/${id}`)
}

/** 工作流订阅：后端持久化，成功后只更新当前卡片，避免整页重载 */
async function toggleWorkflowFav(id: string, subscribed: boolean) {
  try {
    const result = await runtime.toggleWorkflowSubscription(id, !subscribed)
    const card = workflowCards.value.find(w => w.id === id)
    if (card) card.subscribed = result.subscribed
    Message.success(result.subscribed ? '已订阅，动态将推送提醒' : '已取消订阅')
  } catch (error) {
    Message.error((error as Error).message || '订阅操作失败')
  }
}

/** 点击榜单条目跳转到对应资产：技能暂无详情页，仅提示 */
function openRanking(item: SquareRankItem) {
  if (item.subjectType === 'WORKFLOW') goWorkflow(item.subjectId)
  else if (item.subjectType === 'AGENT') goDetail(item.subjectId)
  else Message.info(`技能「${item.name}」请在技能广场查看`)
}

/** 复制智能体为草稿（T-M12-05）：成功后进入工作台继续编排 */
async function cloneAgent(id: string) {
  if (!(await runtimeAvailable())) {
    Message.info('一键复制依赖二期后端服务，启动 omnisynth-server 后可用')
    return
  }
  try {
    const result = await runtime.cloneSubject('AGENT', id)
    Message.success(`已复制为草稿「${result.name}」，${result.credit}`)
    router.push(`/create/workbench/${result.id}`)
  } catch (error) {
    Message.error((error as Error).message || '复制失败')
  }
}

/**
 * 广场卡片的删除入口：仅创建人本人 + 草稿/已下线可见。
 * 「复制自草稿」把责任人置为复制者，因此责任人即创建人，与后端校验口径一致。
 */
function canDelete(a: Agent) {
  return !!user.name && a.owner === user.name && ['草稿', '已下线'].includes(a.status)
}

/** 删除智能体：成功后仅移除当前卡片，避免整页重载丢失筛选条件 */
async function removeAgent(a: Agent) {
  try {
    await runtime.deleteAgent(a.id)
    agents.value = agents.value.filter(x => x.id !== a.id)
    Message.success(`已删除「${a.name}」`)
  } catch (error) {
    Message.error((error as Error).message || '删除失败')
  }
}

/** 复制工作流为草稿：复制后进入创建中心继续编排 */
async function cloneWorkflow(id: string) {
  if (!(await runtimeAvailable())) {
    Message.info('一键复制依赖二期后端服务，启动 omnisynth-server 后可用')
    return
  }
  try {
    const result = await runtime.cloneSubject('WORKFLOW', id)
    Message.success(`已复制为草稿「${result.name}」，${result.credit}`)
    router.push(`/create/workflows/${result.id}`)
  } catch (error) {
    Message.error((error as Error).message || '复制失败')
  }
}

/** 加载榜单：切换榜单类型时重新拉取 */
async function loadRankings() {
  if (!(await runtimeAvailable())) return
  try {
    rankTop.value = await runtime.squareRankings(rankType.value, 5)
  } catch {
    rankTop.value = []
  }
}

/** 加载场景包与智能体评分：失败时静默降级，不影响主列表 */
async function loadSquareExtras() {
  if (!(await runtimeAvailable())) return
  const [sceneResult, ratingResult] = await Promise.allSettled([
    runtime.listScenes(),
    runtime.ratingMap('AGENT')
  ])
  if (sceneResult.status === 'fulfilled') scenes.value = sceneResult.value
  if (ratingResult.status === 'fulfilled') ratingMap.value = ratingResult.value
}

/** 安装场景包：安装后刷新列表，展示已安装态 */
async function install(id: string) {
  installing.value = id
  try {
    const result = await runtime.installScene(id)
    Message.success(result.message)
    scenes.value = await runtime.listScenes()
  } catch (error) {
    Message.error((error as Error).message || '安装失败')
  } finally {
    installing.value = ''
  }
}

/** 首屏加载：并行拉取智能体、订阅、榜单、场景包与评分 */
onMounted(async () => {
  agents.value = await api.listAgents()
  favorites.value = await api.favorites()
  void loadRankings()
  void loadSquareExtras()
})
</script>

<style scoped>
.square-grid { display: grid; grid-template-columns: 236px minmax(0, 1fr); gap: 16px; align-items: start; }
.cat-panel { position: sticky; top: 0; }
.tree { padding: 8px; }
.tree-all, .tree-row {
  display: flex; align-items: center; gap: 6px; padding: 7px 8px;
  border-radius: 6px; cursor: pointer; font-size: 12.5px; color: var(--ink-2);
}
.tree-all:hover, .tree-row:hover { background: var(--fill-1); }
.tree-all.active, .tree-row.active { background: var(--brand-bg); color: var(--brand); font-weight: 600; }
.tree-all { margin-bottom: 4px; }
.tree-row svg { width: 12px; height: 12px; flex: 0 0 12px; color: var(--ink-3); }
.count { margin-left: auto; font-size: 10.5px; color: var(--ink-3); }
.tree-groups { padding-left: 24px; }
.tree-group { font-size: 11.5px; color: var(--ink-3); padding: 5px 8px; border-radius: 5px; cursor: pointer; }
.tree-group:hover { background: var(--fill-1); }
.tree-group.active { color: var(--brand); background: var(--brand-bg); }
.filter-bar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding: 12px 14px; }
.cards { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.agent-card { padding: 15px 16px; cursor: pointer; transition: 0.18s; }
.agent-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(20,32,57,.09); border-color: var(--primary-3, #94bfff); }
.card-top { display: flex; gap: 10px; align-items: center; }
.agent-ic { width: 40px; height: 40px; border-radius: 10px; display: flex; align-items: center; justify-content: center; flex: 0 0 40px; }
/* 系统设置中上传的智能体头像 */
.agent-ic-img { overflow: hidden; }
.agent-ic-img img { width: 100%; height: 100%; object-fit: cover; }
.name { font-size: 14.5px; }
.meta { font-size: 11px; color: var(--ink-3); margin-top: 3px; }
.desc { font-size: 12px; color: var(--ink-2); line-height: 1.65; margin: 10px 0; min-height: 39px; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.tags { display: flex; gap: 5px; flex-wrap: wrap; }
.card-foot { display: flex; align-items: center; gap: 14px; margin-top: 11px; padding-top: 10px; border-top: 1px solid var(--line-2); font-size: 11px; color: var(--ink-3); }
.card-foot b { color: var(--ink-1); font-size: 11.5px; }
.card-foot a { margin-left: auto; font-size: 11.5px; }
.pager { display: flex; justify-content: flex-end; margin-top: 14px; }
.grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 0 12px; }

/* 用量排行：左侧目录底部的轻量榜单 */
.rank-panel { border-top: 1px solid var(--line-2); padding: 10px 10px 4px; }
.rank-h { display: flex; align-items: center; justify-content: space-between; font-size: 12px; margin-bottom: 6px; }
.rank-empty { padding: 6px 2px; }
.rank-row {
  display: flex; align-items: center; gap: 8px;
  padding: 6px 4px; border-radius: 6px; cursor: pointer; font-size: 12px;
}
.rank-row:hover { background: var(--fill-1); }
.rank-no {
  width: 18px; height: 18px; flex: 0 0 18px; border-radius: 5px;
  display: flex; align-items: center; justify-content: center;
  font-size: 10.5px; color: var(--ink-3); background: var(--fill-2);
}
.rank-no.hot { background: var(--brand-bg); color: var(--brand); font-weight: 600; }
.rank-name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.rank-val { color: var(--ink-3); font-size: 11px; white-space: nowrap; }

/* 场景包专区（T-M12-04）：卡片左侧色条区分场景，网格自适应 */
.scene-zone { overflow: hidden; }
.scene-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.scene-card {
  border: 1px solid var(--line-2); border-left: 3px solid var(--scene-color, var(--brand));
  border-radius: 9px; padding: 12px 14px; background: var(--panel-bg);
}
.scene-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.scene-card .desc { min-height: 0; margin: 8px 0; }

/* 卡片评分（T-M12-03）：用星级替满意度时保持同字号基线 */
.rating-mini { display: inline-flex; align-items: center; gap: 3px; }
.rating-mini :deep(svg) { width: 12px; height: 12px; }

@media (max-width: 1200px) { .cards { grid-template-columns: 1fr; } .scene-grid { grid-template-columns: 1fr; } }
</style>
