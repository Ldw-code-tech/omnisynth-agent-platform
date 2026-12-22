<template>
  <div class="wf-list">
    <div class="page-head">
      <div>
        <h1>编排中心</h1>
        <p class="sub">两种编排模式共用同一套执行链路：拖拽画布精确控制每一步，或用一句话让智能体自主规划</p>
      </div>
      <div class="acts">
        <a-button @click="openDrafts">
          <template #icon><icon-file /></template>我的草稿
        </a-button>
        <a-button v-if="mode === 'flow'" type="primary" @click="createVisible = true">
          <template #icon><icon-plus /></template>新建工作流
        </a-button>
      </div>
    </div>

    <!-- 双模式切换（T-M2-14）：流程编排 = 手绘 DAG；自主规划 = 目标驱动，由 Planner 拆解步骤 -->
    <div class="mode-switch">
      <div
        v-for="m in MODES"
        :key="m.key"
        class="mode-card"
        :class="{ active: mode === m.key }"
        @click="switchMode(m.key)"
      >
        <span class="mode-icon"><component :is="m.icon" /></span>
        <div class="mode-body">
          <b>{{ m.title }}</b>
          <span class="mode-desc">{{ m.desc }}</span>
        </div>
        <span v-if="mode === m.key" class="chip primary">当前</span>
      </div>
    </div>

    <!-- ============ 自主规划模式（T-M2-14 / 复用 M2 任务运行时） ============ -->
    <template v-if="mode === 'plan'">
      <div class="panel plan-panel">
        <div class="panel-b">
          <div class="plan-head">
            <b>描述业务目标，自动生成可编辑的工作流</b>
            <span class="small muted">生成的是流程图资产：确认后保存到工作流列表，可继续拖拽调整并发布上线</span>
          </div>
          <a-textarea
            v-model="planGoal"
            placeholder="例如：每周一自动汇总各渠道销售数据，生成周报并推送给区域经理确认后归档"
            :auto-size="{ minRows: 3, maxRows: 6 }"
            class="mt12"
          />
          <div class="plan-acts">
            <a-input v-model="planName" placeholder="流程名称（留空自动提炼）" size="small" style="width: 200px" allow-clear />
            <a-input-number v-model="planMaxNodes" :min="3" :max="16" size="small" style="width: 130px">
              <template #prefix>节点上限</template>
            </a-input-number>
            <a-button type="primary" :loading="planning" @click="submitPlanGenerate">
              <template #icon><icon-thunderbolt /></template>生成流程
            </a-button>
          </div>
          <div class="small muted mt8">
            生成结果先以预览形式给出，不会直接入库；确认保存后可在编辑器中继续增删节点、配置属性并发布。
          </div>

          <!-- 生成结果预览：确认前可丢弃，避免垃圾流程进入流程库 -->
          <div v-if="generated" class="gen-box mt12">
            <div class="row between">
              <b>{{ generated.dsl.name }}</b>
              <span class="small muted">节点 {{ generated.nodeCount }} · 连线 {{ generated.edgeCount }} · 消耗 {{ generated.tokens }} token</span>
            </div>
            <div class="gen-flow mt8">
              <div v-for="id in generated.executionOrder" :key="id" class="gen-node">
                <span class="chip">{{ nodeTypeLabel(generated.dsl.nodes.find(n => n.id === id)?.type) }}</span>
                <span class="gen-label">{{ generated.dsl.nodes.find(n => n.id === id)?.label }}</span>
              </div>
            </div>
            <div v-if="generated.warnings?.length" class="small muted mt8">
              提示：{{ generated.warnings.join('；') }}
            </div>
            <div class="row gap8 mt12">
              <a-button type="primary" size="small" :loading="savingPlan" @click="saveGenerated">保存并编辑</a-button>
              <a-button size="small" @click="discardGenerated">丢弃</a-button>
            </div>
          </div>
        </div>
      </div>
    </template>

    <!-- 指标概览：流程总数、已上线、灰度中与平均成功率，用于判断流程资产运行健康度 -->
    <div v-if="mode === 'flow'" class="stats">
      <div class="stat-card">
        <div class="k"><span>流程总数</span><span class="stat-icon"><icon-branch /></span></div>
        <div class="v">{{ stats.total }}<small>个</small></div>
        <div class="d">覆盖 {{ domains.length }} 个业务域</div>
      </div>
      <div class="stat-card">
        <div class="k"><span>已上线</span><span class="stat-icon" style="background:var(--success-bg);color:#00b42a"><icon-check-circle /></span></div>
        <div class="v">{{ stats.online }}<small>个</small></div>
        <div class="d">可直接被智能体与用户调用</div>
      </div>
      <div class="stat-card">
        <div class="k"><span>灰度中</span><span class="stat-icon" style="background:var(--warning-bg);color:#ff7d00"><icon-clock-circle /></span></div>
        <div class="v">{{ stats.gray }}<small>个</small></div>
        <div class="d">按比例放量，观察运行指标</div>
      </div>
      <div class="stat-card">
        <div class="k"><span>平均成功率</span><span class="stat-icon" style="background:var(--purple-bg);color:#722ed1"><icon-bar-chart /></span></div>
        <div class="v">{{ stats.avg }}<small>%</small></div>
        <div class="d">按全部流程运行数据加权平均</div>
      </div>
    </div>

    <!-- 筛选区：关键词匹配名称/责任人/描述，并可按业务域与生命周期状态收窄 -->
    <div v-if="mode === 'flow'" class="panel filter-panel">
      <div class="panel-b filter-bar">
        <a-input v-model="filter.kw" placeholder="搜索流程名称 / 责任人 / 描述" allow-clear style="max-width: 280px">
          <template #prefix><icon-search /></template>
        </a-input>
        <a-select v-model="filter.domain" placeholder="全部业务域" allow-clear style="width: 190px">
          <a-option v-for="d in domains" :key="d" :value="d">{{ d }}</a-option>
        </a-select>
        <a-select v-model="filter.status" placeholder="全部状态" allow-clear style="width: 140px">
          <a-option v-for="s in STATUSES" :key="s" :value="s">{{ s }}</a-option>
        </a-select>
        <span class="small muted" style="margin-left: auto">共 {{ filtered.length }} 个流程</span>
      </div>
    </div>

    <div v-if="mode === 'flow' && !filtered.length" class="panel mt16 empty-box">
      <icon-search :size="26" />
      <div class="mt8">未找到匹配的工作流，请调整筛选条件</div>
    </div>

    <!-- 工作流卡片：状态、触发方式、节点数与 HITL 标记，底部展示运行指标与版本链操作 -->
    <div v-else-if="mode === 'flow'" class="wf-grid mt16">
      <div v-for="wf in filtered" :key="wf.id" class="wf-card panel">
        <div class="card-top">
          <span class="wf-ic"><icon-branch /></span>
          <div class="flex1">
            <div class="row between gap8">
              <b class="name">{{ wf.name }}</b>
              <span class="chip" :class="statusClass(wf.status)"><span class="dot"></span>{{ wf.status }}</span>
            </div>
            <div class="meta">{{ wf.domain }} · 责任人 {{ wf.owner }}</div>
          </div>
        </div>

        <p class="desc">{{ wf.description }}</p>

        <div class="tags">
          <span class="chip primary">{{ wf.version }}</span>
          <span class="chip">触发：{{ wf.trigger }}</span>
          <span class="chip">节点 {{ wf.nodeCount }}</span>
          <span v-if="wf.hitl" class="chip danger">人工确认</span>
          <span v-if="wf.priority === 'P0'" class="chip danger">P0</span>
        </div>

        <div class="wf-metrics">
          <div class="metric">
            <span>运行次数</span>
            <b class="mono">{{ wf.runs.toLocaleString() }}</b>
          </div>
          <div class="metric">
            <span>成功率</span>
            <b class="mono">{{ wf.successRate }}%</b>
          </div>
          <div class="metric">
            <span>更新时间</span>
            <b class="mono" style="font-size:12px">{{ wf.updatedAt }}</b>
          </div>
        </div>

        <div class="card-foot">
          <!-- 列表接口不返回版本链（versions），不再展示版本数，仅展示接口返回的平均耗时 -->
          <span class="small muted">平均耗时 {{ wf.avgCostMs }}ms</span>
          <div class="row gap6">
            <a-button size="mini" type="primary" @click="editWorkflow(wf)">编辑</a-button>
            <a-button size="mini" :loading="copyingId === wf.id" @click="copyWorkflow(wf)">复制</a-button>
            <a-button size="mini" @click="showRuns(wf)">执行记录</a-button>
          </div>
        </div>
      </div>
    </div>

    <!-- 新建工作流：创建后直接进入可视化编排 -->
    <a-modal
      v-model:visible="createVisible"
      title="新建工作流"
      :width="480"
      :ok-loading="creating"
      ok-text="创建工作流"
      @ok="submitCreate"
    >
      <a-form :model="{ name: createName }" layout="vertical">
        <a-form-item label="工作流名称" required>
          <a-input v-model="createName" placeholder="例如：合同会签与用印流程" allow-clear @press-enter="submitCreate" />
        </a-form-item>
        <div class="small muted">
          创建后自动生成「触发器 → 输出」初始骨架，可在编辑器中拖拽节点、连线并配置属性。
        </div>
      </a-form>
    </a-modal>

    <!-- 我的草稿（P2-G）：未发布配置统一收口，支持继续编辑与删除 -->
    <a-drawer v-model:visible="draftsVisible" title="我的草稿" :width="420" :footer="false">
      <div class="small muted draft-tip">
        草稿仅本人可见；完成后发布上线，即进入工作流广场可被检索与发起执行。
      </div>
      <a-spin v-if="draftLoading" style="width: 100%; margin-top: 24px" />
      <div v-else-if="!drafts.length" class="empty-box small muted">
        <icon-file :size="22" />
        <div class="mt8">暂无草稿，新建工作流后会自动出现在这里</div>
      </div>
      <div v-for="d in drafts" :key="d.id" class="draft-item">
        <div class="row between">
          <b>{{ d.name }}</b>
          <span class="chip">{{ d.version }}</span>
        </div>
        <div class="small muted mt8">{{ d.domain }} · 节点 {{ d.nodeCount }} · 更新 {{ d.updatedAt }}</div>
        <div class="row gap8 mt8">
          <a-button size="mini" type="primary" @click="continueDraft(d.id)">继续编辑</a-button>
          <a-popconfirm content="确认删除该草稿？删除后不可恢复" @ok="removeDraft(d.id)">
            <a-button size="mini" status="danger">删除</a-button>
          </a-popconfirm>
        </div>
      </div>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 创建中心 / 工作流列表（流程编排入口）
 * 页面职责：以「流程即智能体」的口径管理工作流，展示生命周期、触发方式、节点数、版本链与运行指标，
 *           并提供新建、编辑、复制与执行记录入口。
 * 用户场景：业务负责人把触发、智能体、模型、工具、分支、人工确认与输出串成可运行、可留痕的 DAG。
 * 数据来源：api.listWorkflows() 读取列表，api.createWorkflow() 新建/复制工作流
 *           （后续替换为 HTTP 适配层时页面无需修改）。
 * 关键交互：关键词/业务域/状态筛选、新建后进入可视化编辑器、复制为新流程、查看执行记录。
 * 一期边界：执行记录仅给出提示，节点级运行明细待二期运行引擎接入；复制通过新建流程实现，
 *           生成的是初始骨架而非完整节点深拷贝。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconBarChart, IconBranch, IconCheckCircle, IconClockCircle, IconFile, IconInfoCircle, IconPlus, IconSearch,
  IconThunderbolt
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { GeneratedWorkflow } from '@/api'
import { runtime, runtimeAvailable } from '@/api/runtime'
import type { LifecycleStatus, Workflow, WorkflowCard } from '@/types'

const router = useRouter()

// 与智能体共用同一套生命周期状态，保证"流程即智能体"的治理口径一致
const STATUSES: LifecycleStatus[] = ['草稿', '待审核', '灰度中', '已上线', '已下线']

// 工作流全量列表：指标卡、业务域选项与卡片区都基于该数据
const workflows = ref<Workflow[]>([])
// 筛选条件：空字符串表示不限制对应维度
const filter = reactive({ kw: '', domain: '', status: '' as LifecycleStatus | '' })
// 新建工作流弹窗可见性
const createVisible = ref(false)
// 新建名称输入值，提交后清空
const createName = ref('')
// 创建中标记：防止重复点击产生多个流程
const creating = ref(false)
// 正在复制的工作流 id，用于只让当前卡片的复制按钮进入 loading
const copyingId = ref('')
// 我的草稿（P2-G）：抽屉可见性、数据与加载态
const draftsVisible = ref(false)
const draftLoading = ref(false)
const drafts = ref<WorkflowCard[]>([])

/* ============ 双模式入口（T-M2-14） ============ */

/** 编排模式：flow = 流程编排（手绘 DAG）；plan = 自主规划（目标驱动） */
const mode = ref<'flow' | 'plan'>('flow')

/** 模式卡片配置：图标、标题与一句话说明，让用户一眼分清两种编排方式的差异 */
const MODES = [
  {
    key: 'flow' as const,
    title: '流程编排',
    desc: '拖拽节点画出确定流程，每一步可控、可审计',
    icon: IconBranch
  },
  {
    key: 'plan' as const,
    title: '自主规划',
    desc: '描述目标，智能体自动拆解步骤并逐步执行',
    icon: IconThunderbolt
  }
]

/** 自主规划模式的状态 */
const planGoal = ref('')
const planName = ref('')
const planMaxNodes = ref<number>(8)
/** 生成中的加载态 */
const planning = ref(false)
/** 生成结果：确认前只做预览，不落库 */
const generated = ref<GeneratedWorkflow | null>(null)
/** 是否已确认并保存，用于按钮文案 */
const savingPlan = ref(false)

/** 切换模式：离开自主规划时清掉上次的预览稿，避免误保存旧结果 */
function switchMode(next: 'flow' | 'plan') {
  mode.value = next
  if (next !== 'plan') {
    generated.value = null
  }
}

/**
 * 生成流程：调用生成接口拿到 DAG 预览稿。
 * 这里刻意不创建任务——目标是把一句需求变成可复用、可编辑的流程图资产，
 * 与单智能体的任务执行区分开。
 */
async function submitPlanGenerate() {
  const goal = planGoal.value.trim()
  if (!goal) {
    Message.warning('请先描述要自动化的业务流程')
    return
  }
  planning.value = true
  generated.value = null
  try {
    generated.value = await api.generateWorkflow(goal, planName.value.trim(), planMaxNodes.value)
    Message.success(`已生成 ${generated.value.nodeCount} 个节点的流程，确认后可保存到工作流列表`)
  } catch (e) {
    Message.error((e as Error).message || '生成流程失败')
  } finally {
    planning.value = false
  }
}

/** 保存为工作流：先建空流程拿到 id，再把生成的 DSL 写进去，最后进入编辑器 */
async function saveGenerated() {
  const draft = generated.value
  if (!draft) return
  savingPlan.value = true
  try {
    const created = await api.createWorkflow(draft.dsl.name)
    await api.saveWorkflow({
      ...created,
      name: draft.dsl.name,
      nodes: draft.dsl.nodes.map(n => ({
        id: n.id, type: n.type as Workflow['nodes'][number]['type'], label: n.label,
        x: n.x, y: n.y, config: n.config
      })),
      edges: draft.dsl.edges.map(e => ({ id: e.id, source: e.source, target: e.target, label: e.label }))
    })
    Message.success('流程已保存，进入编辑器可继续调整')
    generated.value = null
    planGoal.value = ''
    planName.value = ''
    router.push({ name: 'workflow-editor', params: { id: created.id } })
  } catch (e) {
    Message.error((e as Error).message || '保存流程失败')
  } finally {
    savingPlan.value = false
  }
}

/** 丢弃预览稿 */
function discardGenerated() {
  generated.value = null
}

/** 节点类型中文名：预览里用可读文案，避免直接暴露 trigger/agent 这类内部标识 */
function nodeTypeLabel(type?: string) {
  const map: Record<string, string> = {
    trigger: '触发', agent: '智能体', model: '模型', tool: '工具',
    knowledge: '知识库', control: '分支', hitl: '人工确认', output: '输出'
  }
  return type ? (map[type] || type) : ''
}

// 业务域选项从现有流程中去重得到，避免出现无数据的空筛选项
const domains = computed(() => [...new Set(workflows.value.map(w => w.domain))])

/** 头部指标：流程总数、已上线/灰度数量与平均成功率（按全部流程简单平均） */
const stats = computed(() => {
  const total = workflows.value.length
  const online = workflows.value.filter(w => w.status === '已上线').length
  const gray = workflows.value.filter(w => w.status === '灰度中').length
  const avg = total
    ? (workflows.value.reduce((sum, w) => sum + w.successRate, 0) / total).toFixed(1)
    : '0.0'
  return { total, online, gray, avg }
})

/** 多条件过滤：业务域与状态精确匹配，关键词在名称/责任人/业务域/描述中做包含匹配 */
const filtered = computed(() => {
  const kw = filter.kw.trim()
  return workflows.value.filter(w => {
    if (filter.domain && w.domain !== filter.domain) return false
    if (filter.status && w.status !== filter.status) return false
    if (kw && !(w.name + w.owner + w.domain + w.description).includes(kw)) return false
    return true
  })
})

/** 状态配色：上线成功、灰度告警、待审核主色，草稿与已下线保持中性 */
function statusClass(status: LifecycleStatus) {
  if (status === '已上线') return 'success'
  if (status === '灰度中') return 'warning'
  if (status === '待审核') return 'primary'
  return ''
}

/** 进入可视化编辑器：按工作流 id 路由到画布页，节点与连线在编辑器中维护 */
function editWorkflow(wf: Workflow) {
  router.push(`/create/workflows/${wf.id}`)
}

/** 复制为新流程：沿用 createWorkflow，名称追加「副本」，节点与版本链由新流程初始骨架承载 */
async function copyWorkflow(wf: Workflow) {
  copyingId.value = wf.id
  try {
    // 复制采用"新建同名副本"策略：由接口生成初始骨架，避免直接把运行指标与版本链克隆到新流程
    const created = await api.createWorkflow(`${wf.name} 副本`)
    workflows.value.unshift(created)
    Message.success(`已复制为「${created.name}」，可在编辑器中继续调整`)
  } finally {
    copyingId.value = ''
  }
}

/** 执行记录：一期仅提示，节点级运行明细与回放待二期运行引擎接入后开放 */
function showRuns(_wf: Workflow) {
  Message.info('一期仅展示工作流执行概览，节点级执行记录将在二期运行引擎接入后开放')
}

/** 新建工作流：名称必填，创建后直接进入可视化编辑器，减少一次手动跳转 */
async function submitCreate() {
  const name = createName.value.trim()
  if (!name) {
    Message.warning('请输入工作流名称')
    return
  }
  creating.value = true
  try {
    const created = await api.createWorkflow(name)
    createVisible.value = false
    createName.value = ''
    Message.success('已创建工作流，正在进入编辑器')
    // 新流程自带「触发器 → 输出」骨架，进入编辑器后可拖拽节点并连线
    router.push(`/create/workflows/${created.id}`)
  } finally {
    creating.value = false
  }
}

// 首次进入拉取工作流列表，指标、筛选与卡片均基于该结果计算；
// 筛选条件同步传给后端 listWorkflows（支持 status/domain/kw），本地 filtered 仍保留即时过滤体验
async function loadWorkflows() {
  workflows.value = await api.listWorkflows({
    kw: filter.kw.trim() || undefined,
    domain: filter.domain || undefined,
    status: filter.status || undefined
  })
}

onMounted(loadWorkflows)

// 筛选条件变化后防抖 300ms 重新查询，避免输入关键词过程中频繁请求
let filterTimer: ReturnType<typeof setTimeout> | undefined
watch(filter, () => {
  clearTimeout(filterTimer)
  filterTimer = setTimeout(loadWorkflows, 300)
})

/* ============ 我的草稿（P2-G） ============ */

/** 打开草稿抽屉：优先读后端，后端不可用时回退本地草稿状态 */
async function openDrafts() {
  draftsVisible.value = true
  draftLoading.value = true
  try {
    if (await runtimeAvailable()) {
      drafts.value = await runtime.listDrafts()
    } else {
      // 本地兜底：把状态为「草稿」的工作流映射为卡片结构
      drafts.value = workflows.value
        .filter(w => w.status === '草稿')
        .map(w => ({
          id: w.id,
          name: w.name,
          description: w.description,
          domain: w.domain,
          owner: w.owner,
          priority: w.priority,
          status: w.status,
          version: w.version,
          // 节点/连线数量直接取接口返回的 nodeCount/edgeCount（列表不下发节点明细）
          nodeCount: w.nodeCount,
          edgeCount: w.edgeCount,
          hitl: w.hitl,
          runs: w.runs,
          successRate: w.successRate,
          avgCostMs: w.avgCostMs,
          trigger: w.trigger,
          updatedAt: w.updatedAt,
          subscribed: false
        }))
    }
  } catch (error) {
    Message.warning((error as Error).message || '草稿加载失败')
    drafts.value = []
  } finally {
    draftLoading.value = false
  }
}

/** 继续编辑：关闭抽屉并进入可视化编辑器 */
function continueDraft(id: string) {
  draftsVisible.value = false
  router.push(`/create/workflows/${id}`)
}

/** 删除草稿：后端删除成功后同步移除本地列表与工作流卡片 */
async function removeDraft(id: string) {
  try {
    if (await runtimeAvailable()) {
      await runtime.deleteDraft(id)
    }
    drafts.value = drafts.value.filter(d => d.id !== id)
    workflows.value = workflows.value.filter(w => w.id !== id)
    Message.success('草稿已删除')
  } catch (error) {
    Message.error((error as Error).message || '删除草稿失败')
  }
}
</script>

<style scoped>
/* 页头副标题（T-M2-14）：说明双模式定位 */
.page-head .sub { margin: 4px 0 0; font-size: 12px; color: var(--ink-3); }
/* 双模式切换卡片：选中态用主色描边 + 浅底，未选中保持中性，视觉上强调「二选一」 */
.mode-switch { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; margin-bottom: 16px; }
.mode-card {
  display: flex; align-items: center; gap: 12px; cursor: pointer;
  padding: 14px 16px; border-radius: 12px; border: 1px solid var(--line-1, #e5e6eb);
  background: #fff; transition: 0.18s;
}
.mode-card:hover { border-color: var(--primary-3, #94bfff); }
.mode-card.active { border-color: var(--brand, #165dff); background: var(--brand-bg, #f2f7ff); }
.mode-icon {
  width: 38px; height: 38px; border-radius: 10px; flex: 0 0 38px;
  display: flex; align-items: center; justify-content: center;
  background: var(--fill-1, #f7f8fa); font-size: 18px; color: var(--ink-2);
}
.mode-card.active .mode-icon { background: #fff; color: var(--brand, #165dff); }
.mode-body { display: flex; flex-direction: column; gap: 3px; flex: 1; }
.mode-body b { font-size: 14px; }
.mode-desc { font-size: 12px; color: var(--ink-3); }
/* 自主规划面板 */
.plan-panel { padding: 0; }
.plan-head { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; }
.plan-acts { display: flex; align-items: center; gap: 10px; margin-top: 12px; flex-wrap: wrap; }
/* 最近任务列表：整行可点，进入任务详情 */
.task-list { display: flex; flex-direction: column; gap: 6px; }
.task-row {  display: flex; align-items: center; gap: 10px; cursor: pointer;
  padding: 9px 12px; border-radius: 8px; background: var(--fill-1, #f7f8fa);
}
.task-row:hover { background: var(--fill-2, #f2f3f5); }
.task-goal { flex: 1; font-size: 13px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.task-progress, .task-time { font-size: 12px; color: var(--ink-3); }
/* 生成结果预览：横向节点流，让用户一眼看清自动生成的流程骨架 */
.gen-box { padding: 12px 14px; border: 1px solid var(--primary-3, #94bfff); border-radius: 10px; background: var(--brand-bg, #f2f7ff); }
.gen-flow { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.gen-node { display: flex; align-items: center; gap: 6px; padding: 5px 10px; border-radius: 8px; background: #fff; border: 1px solid var(--line, #e5e6eb); }
.gen-node:not(:last-child)::after { content: '→'; margin-left: 6px; color: var(--ink-3); }
.gen-label { font-size: 12.5px; }
.wf-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.wf-card { padding: 15px 16px; transition: 0.18s; }
.wf-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09); border-color: var(--primary-3, #94bfff); }
.card-top { display: flex; align-items: center; gap: 10px; }
.wf-ic {
  width: 40px; height: 40px; border-radius: 10px; flex: 0 0 40px;
  display: flex; align-items: center; justify-content: center;
  background: var(--brand-bg); color: var(--brand); font-size: 18px;
}
.name { font-size: 14.5px; }
.meta { font-size: 11px; color: var(--ink-3); margin-top: 3px; }
.desc {
  font-size: 12px; color: var(--ink-2); line-height: 1.65; margin: 10px 0;
  min-height: 39px; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.tags { display: flex; gap: 5px; flex-wrap: wrap; }
.wf-metrics {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px; margin-top: 12px; padding: 10px 12px;
  background: var(--fill-1); border-radius: 8px;
}
.metric { display: flex; flex-direction: column; gap: 3px; }
.metric span { font-size: 11px; color: var(--ink-3); }
.metric b { font-size: 14px; color: var(--ink-1); }
.card-foot {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  margin-top: 11px; padding-top: 10px; border-top: 1px solid var(--line-2);
}
.filter-panel { margin-top: 16px; }
.filter-bar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding: 12px 14px; }
.draft-tip { line-height: 1.6; padding-bottom: 10px; border-bottom: 1px solid var(--line-2); }
.draft-item { padding: 12px 0; border-bottom: 1px dashed var(--line-2); }
@media (max-width: 1200px) {
  .wf-grid { grid-template-columns: 1fr; }
}
</style>
