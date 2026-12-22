<script setup lang="ts">
/**
 * 多智能体协调 · 项目列表
 * ------------------------------------------------------------------
 * 真实工作流：先填项目目标 → 从已上架广场挑选 1~N 个智能体并分工 → 进入项目台。
 * 所有数据来自 dispatchApi，无本地 Mock；相互独立的请求用 Promise.allSettled 并发。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconRefresh, IconPlus, IconRight, IconDelete } from '@arco-design/web-vue/es/icon'
import { dispatchApi } from '@/api'
import { useUserStore } from '@/stores/user'
import AgentAvatar from '@/components/avatar/AgentAvatar.vue'
import type {
  DispatchAgentOption, DispatchGoalStage, DispatchProjectView
} from '@/types'

const router = useRouter()
const userStore = useUserStore()
const projects = ref<DispatchProjectView[]>([])
const squareAgents = ref<DispatchAgentOption[]>([])
const loading = ref(false)
const squareLoading = ref(false)
const submitting = ref(false)

/** 新建项目弹窗 */
const createVisible = ref(false)
/** 广场挑选弹窗：项目基础信息填完后打开 */
const squareVisible = ref(false)
const keyword = ref('')
const projectForm = reactive({ name: '', description: '', stages: [{ name: '需求澄清', detail: '' }] as DispatchGoalStage[] })
/** 勾选状态：key 为智能体 id */
const picked = reactive<Record<string, boolean>>({})
/** 每个被选智能体的项目内角色与职责 */
const roles = reactive<Record<string, { roleName: string; responsibility: string; series: string; shape: string; palette: string; seed: number }>>({})

/** 错误信息统一取字符串，避免弹窗里出现 [object Object] */
function errorText(reason: unknown): string {
  return reason instanceof Error ? reason.message : String(reason || '未知错误')
}

/** 已勾选的智能体（广场卡片按这个顺序分工） */
const pickedAgents = computed(() => squareAgents.value.filter(a => picked[a.id]))
/** 搜索过滤只做前端展示，数据源仍是后端广场接口 */
const filteredAgents = computed(() => {
  const key = keyword.value.trim().toLowerCase()
  if (!key) return squareAgents.value
  return squareAgents.value.filter(a =>
    [a.name, a.domain, a.groupName, a.description, ...(a.capabilities || [])]
      .some(v => String(v || '').toLowerCase().includes(key))
  )
})

/** 首次进入并发加载项目列表与广场目录 */
async function loadPage() {
  loading.value = true
  const [projectResult, agentResult] = await Promise.allSettled([
    dispatchApi.listProjects(),
    dispatchApi.agents()
  ])
  if (projectResult.status === 'fulfilled') projects.value = projectResult.value || []
  else Message.error(`项目列表加载失败：${errorText(projectResult.reason)}`)
  if (agentResult.status === 'fulfilled') squareAgents.value = agentResult.value || []
  else Message.error(`广场智能体加载失败：${errorText(agentResult.reason)}`)
  loading.value = false
}

/** 打开广场前刷新一次可调度智能体，保证「已上架」状态实时 */
async function openSquare() {
  if (!projectForm.name.trim()) {
    Message.warning('请先填写项目名称')
    return
  }
  squareVisible.value = true
  squareLoading.value = true
  const result = await dispatchApi.agents().catch(() => null)
  if (result) squareAgents.value = result
  else Message.error('广场智能体刷新失败，当前展示上次加载结果')
  squareLoading.value = false
}

/** 勾选/取消：初始化该智能体的角色与职责，形象沿用广场数据 */
function toggleAgent(agent: DispatchAgentOption, checked: unknown) {
  const on = Boolean(checked)
  picked[agent.id] = on
  if (on && !roles[agent.id]) {
    roles[agent.id] = {
      roleName: agent.domain || '协作智能体',
      responsibility: agent.description || '',
      series: agent.avatarSeries || '',
      shape: agent.avatarShape || '',
      palette: agent.avatarPalette || '',
      seed: agent.avatarSeed || 0
    }
  }
}

/** 创建项目 → 并发选入智能体 → 进入项目台 */
async function submitProject() {
  if (!projectForm.name.trim()) {
    Message.warning('请填写项目名称')
    return
  }
  const stages = projectForm.stages
    .map(s => ({ name: String(s.name || '').trim(), detail: String(s.detail || '').trim() }))
    .filter(s => s.name)
  submitting.value = true
  try {
    const project = await dispatchApi.createProject({
      name: projectForm.name.trim(),
      description: projectForm.description.trim(),
      goalJson: JSON.stringify({ stages })
    })
    const additions = pickedAgents.value.map(agent => dispatchApi.addProjectAgent(project.id, {
      agentId: agent.id,
      roleName: roles[agent.id]?.roleName || agent.name,
      responsibility: roles[agent.id]?.responsibility || '',
      avatarSeries: roles[agent.id]?.series || undefined,
      avatarShape: roles[agent.id]?.shape || undefined,
      avatarPalette: roles[agent.id]?.palette || undefined,
      avatarSeed: roles[agent.id]?.seed || 0
    }))
    const results = await Promise.allSettled(additions)
    const failures = results.filter(r => r.status === 'rejected')
    if (failures.length) {
      Message.warning(`项目已创建，但有 ${failures.length} 个智能体加入失败：${errorText((failures[0] as PromiseRejectedResult).reason)}`)
    } else {
      Message.success(`项目「${project.name}」已创建，已加入 ${additions.length} 个智能体`)
    }
    squareVisible.value = false
    createVisible.value = false
    await router.push(`/dispatch/${project.id}`)
  } catch (error) {
    Message.error(`创建项目失败：${errorText(error)}`)
  } finally {
    submitting.value = false
  }
}

/** 重置表单，避免上次草稿污染下一次创建 */
function resetDraft() {
  projectForm.name = ''
  projectForm.description = ''
  projectForm.stages = [{ name: '需求澄清', detail: '' }]
  Object.keys(picked).forEach(k => delete picked[k])
  Object.keys(roles).forEach(k => delete roles[k])
  keyword.value = ''
}

/** 是否为项目创建人：后端按 ownerId 与成员表 owner 角色双重判定，前端同步展示 */
function isOwner(p: DispatchProjectView): boolean {
  return Boolean(userStore.name) && p.ownerId === userStore.name
}

/** 删除确认弹窗状态 */
const deleteVisible = ref(false)
const deleteTarget = ref<DispatchProjectView | null>(null)
const deleting = ref(false)

/** 打开删除确认：点击卡片内的删除按钮不触发进入项目台 */
function openDelete(p: DispatchProjectView) {
  deleteTarget.value = p
  deleteVisible.value = true
}

/** 执行删除：成功后就地移除卡片，避免整页重载闪烁 */
async function confirmDelete() {
  const target = deleteTarget.value
  if (!target) return
  deleting.value = true
  try {
    await dispatchApi.deleteProject(target.id)
    projects.value = projects.value.filter(p => p.id !== target.id)
    Message.success(`项目「${target.name}」已删除`)
    deleteVisible.value = false
    deleteTarget.value = null
  } catch (error) {
    Message.error(`删除项目失败：${errorText(error)}`)
  } finally {
    deleting.value = false
  }
}

onMounted(loadPage)
</script>

<template>
  <div class="dispatch-list page">
    <header class="page-head">
      <div>
        <h1>多智能体协调</h1>
        <p class="muted">从广场挑选已上架智能体，按真实流程组建项目小队并分工协作</p>
      </div>
      <div class="head-actions">
        <a-button size="small" @click="loadPage"><template #icon><IconRefresh /></template>刷新</a-button>
        <a-button type="primary" @click="resetDraft(); createVisible = true">
          <template #icon><IconPlus /></template>新建调度项目
        </a-button>
      </div>
    </header>

    <div class="list-layout">
      <section class="panel project-panel">
        <div class="section-h"><b>我的调度项目</b><span class="muted small">共 {{ projects.length }} 个</span></div>
        <a-spin :loading="loading" style="width: 100%">
          <div v-if="projects.length" class="project-grid">
            <article v-for="p in projects" :key="p.id" class="project-card" @click="router.push(`/dispatch/${p.id}`)">
              <div class="pc-top">
                <b>{{ p.name }}</b>
                <div class="pc-tags">
                  <a-tag size="small" color="blue">{{ p.myRole || '成员' }}</a-tag>
                  <a-tooltip v-if="isOwner(p)" content="删除项目（仅创建人可操作）">
                    <a-button
                      size="mini" type="text" status="danger" class="pc-del"
                      @click.stop="openDelete(p)"
                    ><template #icon><IconDelete /></template></a-button>
                  </a-tooltip>
                </div>
              </div>
              <p class="pc-desc muted">{{ p.description || '暂无项目描述' }}</p>
              <div class="pc-stats">
                <span>成员 <b>{{ p.memberCount }}</b></span>
                <span>智能体 <b>{{ p.agentCount }}</b></span>
                <span>任务 <b>{{ p.taskCount }}</b></span>
              </div>
              <div class="pc-foot muted small">
                <span>目标 v{{ p.goalVersion }}</span>
                <span>{{ p.updatedAt }}</span>
                <IconRight />
              </div>
            </article>
          </div>
          <a-empty v-else description="暂无调度项目，点击右上角创建">
            <a-button type="primary" size="small" @click="resetDraft(); createVisible = true">创建项目</a-button>
          </a-empty>
        </a-spin>
      </section>

      <aside class="panel guide-panel">
        <div class="section-h"><b>标准工作流程</b></div>
        <ol class="flow-steps">
          <li><span>01</span><div><b>明确目标与阶段</b><p class="muted small">写下项目目标阶段，后续验收需提交证据</p></div></li>
          <li><span>02</span><div><b>广场挑选智能体</b><p class="muted small">选择 1~N 个已上架智能体，指定角色与职责</p></div></li>
          <li><span>03</span><div><b>邀请项目组同事</b><p class="muted small">同租户成员参与委派、评论与任务流转</p></div></li>
          <li><span>04</span><div><b>派发与验收任务</b><p class="muted small">ROLE 分工或 DAG 工作流，支持节点级绑定</p></div></li>
        </ol>
      </aside>
    </div>

    <!-- 第一步：项目基础信息与目标阶段 -->
    <a-modal v-model:visible="createVisible" title="新建调度项目" :width="560" ok-text="下一步：挑选智能体" cancel-text="取消" @ok="openSquare">
      <a-form layout="vertical" :model="projectForm">
        <a-form-item label="项目名称" required>
          <a-input v-model="projectForm.name" placeholder="例如：新产品上市内容生产" :max-length="120" allow-clear />
        </a-form-item>
        <a-form-item label="项目说明">
          <a-textarea v-model="projectForm.description" placeholder="描述项目背景与协作方式" :auto-size="{ minRows: 2, maxRows: 4 }" />
        </a-form-item>
        <a-form-item label="目标阶段">
          <div class="stage-rows">
            <div v-for="(stage, index) in projectForm.stages" :key="index" class="stage-row">
              <a-input v-model="stage.name" placeholder="阶段名称，如：需求澄清" style="width: 42%" />
              <a-input v-model="stage.detail" placeholder="阶段说明（可选）" style="flex: 1" />
              <a-button size="small" status="danger" @click="projectForm.stages.splice(index, 1)">移除</a-button>
            </div>
            <a-button size="small" type="text" @click="projectForm.stages.push({ name: '', detail: '' })">+ 添加阶段</a-button>
          </div>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 第二步：广场选人 + 项目内分工 -->
    <a-modal
      v-model:visible="squareVisible" title="从广场挑选智能体" :width="960"
      :confirm-loading="submitting" ok-text="创建项目并进入项目台" @ok="submitProject"
    >
      <div class="square-toolbar">
        <a-input v-model="keyword" placeholder="搜索名称 / 领域 / 能力" allow-clear style="width: 260px" />
        <span class="muted small">已选 {{ pickedAgents.length }} 个智能体 · 数据源：已上架广场</span>
      </div>
      <a-spin :loading="squareLoading" style="width: 100%">
        <div v-if="filteredAgents.length" class="agent-grid">
          <label v-for="agent in filteredAgents" :key="agent.id" class="agent-card" :class="{ checked: picked[agent.id] }">
            <a-checkbox :model-value="Boolean(picked[agent.id])" @change="(v: unknown) => toggleAgent(agent, v)">
              <span class="sr-only">选择 {{ agent.name }}</span>
            </a-checkbox>
            <AgentAvatar
              :series="agent.avatarSeries" :shape="agent.avatarShape" :palette="agent.avatarPalette"
              :seed="agent.avatarSeed" :size="42" :state="picked[agent.id] ? 'active' : 'idle'" :label="agent.name"
            />
            <div class="ac-body">
              <div class="ac-title"><b>{{ agent.name }}</b><span class="muted small">{{ agent.domain || '通用' }}</span></div>
              <p class="ac-desc">{{ agent.description || '暂无能力说明' }}</p>
              <div class="tags">
                <a-tag v-for="cap in (agent.capabilities || []).slice(0, 3)" :key="cap" size="small" color="arcoblue">{{ cap }}</a-tag>
              </div>
            </div>
          </label>
        </div>
        <a-empty v-else description="广场暂无可调度智能体，请先在创建中心上架" />
      </a-spin>
      <div v-if="pickedAgents.length" class="role-section">
        <div class="section-h"><b>项目内分工</b><span class="muted small">角色与职责会写入项目智能体池</span></div>
        <div v-for="agent in pickedAgents" :key="agent.id" class="role-row">
          <AgentAvatar
            :series="agent.avatarSeries" :shape="agent.avatarShape" :palette="agent.avatarPalette"
            :seed="agent.avatarSeed" :size="34" :label="agent.name"
          />
          <b class="role-name">{{ agent.name }}</b>
          <a-input v-model="roles[agent.id]!.roleName" placeholder="角色名称" style="width: 150px" />
          <a-input v-model="roles[agent.id]!.responsibility" placeholder="职责说明" style="flex: 1" />
        </div>
      </div>
    </a-modal>
    <!-- 删除项目确认：不可撤销，需明确告知连带清理范围 -->
    <a-modal
      v-model:visible="deleteVisible" title="删除调度项目" :width="460"
      :confirm-loading="deleting" ok-text="确认删除" cancel-text="取消" @ok="confirmDelete"
    >
      <a-alert type="warning" class="del-alert">
        删除后不可恢复：项目「{{ deleteTarget?.name }}」下的任务、沟通事件、智能体池、
        成员关系与多智能体运行记录将被一并清理。
      </a-alert>
      <p class="muted small">若项目下仍有运行中的多智能体运行，请先取消后再删除。</p>
    </a-modal>
  </div>
</template>

<style scoped>
.page { padding: 22px 26px; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 18px; }
.page-head h1 { margin: 0 0 6px; font-size: 22px; }
.page-head p { margin: 0; font-size: 13px; }
.head-actions { display: flex; gap: 8px; }
.list-layout { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: 16px; align-items: start; }
.panel { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px rgba(31, 56, 88, .04); }
.section-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 12px; }
.muted { color: #7a869a; }
.small { font-size: 12px; }
.project-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: 12px; }
.project-card { border: 1px solid #e8edf4; border-radius: 10px; padding: 14px; cursor: pointer; transition: border-color .2s, box-shadow .2s; }
.project-card:hover { border-color: #94b8ff; box-shadow: 0 4px 14px rgba(31, 56, 88, .08); }
.pc-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.pc-tags { display: flex; align-items: center; gap: 4px; flex: none; }
.pc-del { padding: 0 4px; }
.del-alert { margin-bottom: 10px; line-height: 1.7; }
.pc-desc { margin: 8px 0 12px; font-size: 12px; line-height: 1.6; min-height: 38px; }
.pc-stats { display: flex; gap: 12px; font-size: 12px; color: #4e5969; }
.pc-stats b { color: #1d2129; }
.pc-foot { display: flex; align-items: center; gap: 8px; margin-top: 12px; padding-top: 10px; border-top: 1px dashed #e8edf4; }
.pc-foot span:last-of-type { margin-left: auto; }
.flow-steps { list-style: none; margin: 0; padding: 0; }
.flow-steps li { display: flex; gap: 10px; padding: 10px 0; border-bottom: 1px dashed #eef1f6; }
.flow-steps li:last-child { border-bottom: none; }
.flow-steps li > span { width: 28px; height: 28px; flex: none; border-radius: 8px; background: #eef4ff; color: #3370ff; font-size: 12px; display: grid; place-items: center; }
.flow-steps p { margin: 4px 0 0; line-height: 1.5; }
.stage-rows { display: flex; flex-direction: column; gap: 8px; width: 100%; }
.stage-row { display: flex; gap: 8px; align-items: center; }
.square-toolbar { display: flex; justify-content: space-between; align-items: center; gap: 12px; margin-bottom: 12px; }
.agent-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; max-height: 320px; overflow: auto; padding: 2px; }
.agent-card { display: flex; align-items: flex-start; gap: 10px; padding: 12px; border: 1px solid #e8edf4; border-radius: 10px; cursor: pointer; }
.agent-card.checked { border-color: #3370ff; background: #f4f8ff; }
.ac-body { min-width: 0; flex: 1; }
.ac-title { display: flex; justify-content: space-between; gap: 8px; }
.ac-desc { margin: 5px 0; font-size: 12px; color: #6b778c; line-height: 1.5; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.tags { display: flex; flex-wrap: wrap; gap: 4px; }
.role-section { margin-top: 16px; padding-top: 14px; border-top: 1px solid #e8edf4; }
.role-row { display: flex; align-items: center; gap: 8px; padding: 6px 0; }
.role-name { width: 110px; font-size: 13px; }
.sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0, 0, 0, 0); }
@media (max-width: 1080px) { .list-layout { grid-template-columns: 1fr; } .agent-grid { grid-template-columns: 1fr; } }
</style>
