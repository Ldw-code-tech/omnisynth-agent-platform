<template>
  <div class="task-center">
    <!-- 任务调度中心总览：单智能体执行与多智能体协调两个入口，指标均取自各自真实接口 -->
    <div class="page-head">
      <div>
        <h1>任务调度中心</h1>
        <p class="sub">两类执行方式统一纳管：单人任务由单个智能体规划执行，复杂目标由多个智能体组建小队分工协作。</p>
      </div>
      <div class="acts">
        <a-button :loading="loading" @click="load">
          <template #icon><icon-refresh /></template>刷新
        </a-button>
      </div>
    </div>

    <div class="entry-grid">
      <!-- 单智能体执行：一句话目标 → 计划确认 → 步骤流执行 → 产物 -->
      <section class="panel entry-card">
        <div class="entry-head">
          <div class="entry-icon single"><icon-command /></div>
          <div>
            <b>单智能体执行</b>
            <div class="muted small">一句话描述目标，自动拆解为带依赖的步骤计划，确认后逐步执行</div>
          </div>
        </div>
        <div class="entry-stats">
          <div><span class="num">{{ taskTotal }}</span><span class="muted small">个任务</span></div>
          <div><span class="num">{{ runningTasks }}</span><span class="muted small">执行中</span></div>
          <div><span class="num warning">{{ waitingTasks }}</span><span class="muted small">待确认</span></div>
        </div>
        <a-button type="primary" long @click="router.push('/tasks')">进入单智能体执行</a-button>
      </section>

      <!-- 多智能体协调：广场选人 → 项目协作 → 任务流转 → 工作流节点绑定 -->
      <section class="panel entry-card">
        <div class="entry-head">
          <div class="entry-icon multi"><icon-robot /></div>
          <div>
            <b>多智能体协调</b>
            <div class="muted small">从广场挑选已上架智能体组建项目小队，按真实流程分工协作</div>
          </div>
        </div>
        <div class="entry-stats">
          <div><span class="num">{{ projects.length }}</span><span class="muted small">个调度项目</span></div>
          <div><span class="num">{{ taskInDispatch }}</span><span class="muted small">流转中任务</span></div>
        </div>
        <a-button type="primary" long @click="router.push('/dispatch')">进入多智能体协调</a-button>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 任务调度中心 · 总览页
 * ------------------------------------------------------------------
 * 该一级菜单自身没有独立业务页面，本页作为分组落地页，聚合两个子菜单的真实指标，
 * 数据分别来自任务智能体列表接口与调度项目接口，不使用任何本地模拟数据。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { IconCommand, IconRefresh, IconRobot } from '@arco-design/web-vue/es/icon'
import { dispatchApi, taskApi } from '@/api'
import type { TaskView } from '@/api'
import type { DispatchProjectView } from '@/types'

const router = useRouter()
const loading = ref(false)
/** 任务列表：TaskView 定义在 api 模块，与任务列表接口返回结构一致 */
const tasks = ref<TaskView[]>([])
const projects = ref<DispatchProjectView[]>([])

const taskTotal = computed(() => tasks.value.length)
/** 执行中：计划已确认、步骤正在跑的任务 */
const runningTasks = computed(() => tasks.value.filter(t => t.planStatus === 'EXECUTING').length)
/** 待确认：计划待人工确认或高风险步骤待确认 */
const waitingTasks = computed(() => tasks.value.filter(t => t.planStatus === 'DRAFT' || t.planStatus === 'CONFIRMED').length)
/** 多智能体协调中的流转任务量：按项目任务计数聚合 */
const taskInDispatch = computed(() => projects.value.reduce((sum, p) => sum + (p.taskCount || 0), 0))

/** 两个入口的数据相互独立，用 allSettled 并发，单个接口异常不影响另一入口展示 */
async function load() {
  loading.value = true
  const [taskResult, projectResult] = await Promise.allSettled([
    taskApi.list(true, 100),
    dispatchApi.listProjects()
  ])
  tasks.value = taskResult.status === 'fulfilled' ? taskResult.value || [] : []
  projects.value = projectResult.status === 'fulfilled' ? projectResult.value || [] : []
  loading.value = false
}

onMounted(load)
</script>

<style scoped>
.entry-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: 16px; }
.entry-card { display: flex; flex-direction: column; gap: 16px; padding: 18px; }
.entry-head { display: flex; gap: 12px; align-items: flex-start; }
.entry-head b { font-size: 15px; }
.entry-head .small { margin-top: 4px; line-height: 1.6; }
.entry-icon {
  width: 38px; height: 38px; border-radius: 10px; flex: none;
  display: flex; align-items: center; justify-content: center; font-size: 19px;
}
.entry-icon.single { background: #e8f3ff; color: #165dff; }
.entry-icon.multi { background: #f5e8ff; color: #722ed1; }
.entry-stats { display: flex; gap: 24px; flex-wrap: wrap; }
.entry-stats .num { font-size: 22px; font-weight: 700; margin-right: 4px; font-variant-numeric: tabular-nums; }
.entry-stats .warning { color: var(--warning); }
.small { font-size: 12px; }
</style>
