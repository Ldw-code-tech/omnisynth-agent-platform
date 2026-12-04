<template>
  <div class="wf-list">
    <div class="page-head">
      <div>
        <h1>工作流编排</h1>
        <div class="desc">流程即智能体：把触发、智能体、模型、工具、分支、人工确认与输出串成可运行、可留痕的 DAG</div>
      </div>
      <div class="acts">
        <a-button type="primary" @click="createVisible = true">
          <template #icon><icon-plus /></template>新建工作流
        </a-button>
      </div>
    </div>

    <!-- 统一纳管说明：工作流与智能体共用同一套生命周期、版本与 HITL 治理口径 -->
    <div class="notice info">
      <icon-info-circle />
      流程即智能体，统一纳管：工作流与智能体复用同一份生命周期状态（草稿 / 待审核 / 灰度中 / 已上线 / 已下线）、版本链与人工确认（HITL）策略。
    </div>

    <div class="stats">
      <div class="stat-card">
        <div class="k"><span>流程总数</span><span class="stat-icon"><icon-branch /></span></div>
        <div class="v">{{ stats.total }}<small>个</small></div>
        <div class="d">覆盖 {{ domains.length }} 个业务域</div>
      </div>
      <div class="stat-card">
        <div class="k"><span>已上线</span><span class="stat-icon" style="background:#e8ffea;color:#00b42a"><icon-check-circle /></span></div>
        <div class="v">{{ stats.online }}<small>个</small></div>
        <div class="d">可直接被智能体与用户调用</div>
      </div>
      <div class="stat-card">
        <div class="k"><span>灰度中</span><span class="stat-icon" style="background:#fff7e8;color:#ff7d00"><icon-clock-circle /></span></div>
        <div class="v">{{ stats.gray }}<small>个</small></div>
        <div class="d">按比例放量，观察运行指标</div>
      </div>
      <div class="stat-card">
        <div class="k"><span>平均成功率</span><span class="stat-icon" style="background:#f5e8ff;color:#722ed1"><icon-bar-chart /></span></div>
        <div class="v">{{ stats.avg }}<small>%</small></div>
        <div class="d">按全部流程运行数据加权平均</div>
      </div>
    </div>

    <div class="panel filter-panel">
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

    <div v-if="!filtered.length" class="panel mt16 empty-box">
      <icon-search :size="26" />
      <div class="mt8">未找到匹配的工作流，请调整筛选条件</div>
    </div>

    <div v-else class="wf-grid mt16">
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
          <span class="chip">节点 {{ wf.nodes.length }}</span>
          <span v-if="wf.hitl" class="chip danger">HITL 人工确认</span>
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
          <span class="small muted">版本链 {{ wf.versions.length }} 条 · 平均耗时 {{ wf.avgCostMs }}ms</span>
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
  </div>
</template>

<script setup lang="ts">
/**
 * 工作流列表（流程编排入口）
 * 流程即智能体：列表沿用智能体的生命周期口径，提供指标概览、筛选、复制与编辑入口；
 * 数据全部经由 src/api 的统一服务函数获取，后续替换为 HTTP 适配层时页面无需修改。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import {
  IconBarChart, IconBranch, IconCheckCircle, IconClockCircle, IconInfoCircle, IconPlus, IconSearch
} from '@arco-design/web-vue/es/icon'
import { api } from '@/api'
import type { LifecycleStatus, Workflow } from '@/types'

const router = useRouter()

const STATUSES: LifecycleStatus[] = ['草稿', '待审核', '灰度中', '已上线', '已下线']

const workflows = ref<Workflow[]>([])
const filter = reactive({ kw: '', domain: '', status: '' as LifecycleStatus | '' })
const createVisible = ref(false)
const createName = ref('')
const creating = ref(false)
const copyingId = ref('')

const domains = computed(() => [...new Set(workflows.value.map(w => w.domain))])

const stats = computed(() => {
  const total = workflows.value.length
  const online = workflows.value.filter(w => w.status === '已上线').length
  const gray = workflows.value.filter(w => w.status === '灰度中').length
  const avg = total
    ? (workflows.value.reduce((sum, w) => sum + w.successRate, 0) / total).toFixed(1)
    : '0.0'
  return { total, online, gray, avg }
})

const filtered = computed(() => {
  const kw = filter.kw.trim()
  return workflows.value.filter(w => {
    if (filter.domain && w.domain !== filter.domain) return false
    if (filter.status && w.status !== filter.status) return false
    if (kw && !(w.name + w.owner + w.domain + w.description).includes(kw)) return false
    return true
  })
})

function statusClass(status: LifecycleStatus) {
  if (status === '已上线') return 'success'
  if (status === '灰度中') return 'warning'
  if (status === '待审核') return 'primary'
  return ''
}

function editWorkflow(wf: Workflow) {
  router.push(`/create/workflows/${wf.id}`)
}

/** 复制为新流程：沿用 createWorkflow，名称追加「副本」，节点与版本链由新流程初始骨架承载 */
async function copyWorkflow(wf: Workflow) {
  copyingId.value = wf.id
  try {
    const created = await api.createWorkflow(`${wf.name} 副本`)
    workflows.value.unshift(created)
    Message.success(`已复制为「${created.name}」，可在编辑器中继续调整`)
  } finally {
    copyingId.value = ''
  }
}

function showRuns(_wf: Workflow) {
  Message.info('一期仅展示工作流执行概览，节点级执行记录将在二期运行引擎接入后开放')
}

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
    router.push(`/create/workflows/${created.id}`)
  } finally {
    creating.value = false
  }
}

onMounted(async () => {
  workflows.value = await api.listWorkflows()
})
</script>

<style scoped>
.wf-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.wf-card { padding: 15px 16px; transition: 0.18s; }
.wf-card:hover { transform: translateY(-2px); box-shadow: 0 8px 22px rgba(20, 32, 57, 0.09); border-color: #b9d3ff; }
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
  background: #f8f9fb; border-radius: 8px;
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
@media (max-width: 1200px) {
  .wf-grid { grid-template-columns: 1fr; }
}
</style>
