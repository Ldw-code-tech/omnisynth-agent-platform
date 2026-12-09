<script setup lang="ts">
/**
 * 智能体调度中心 · 项目台
 * ------------------------------------------------------------------
 * 项目主导者在此维护目标阶段、项目组成员、智能体池、任务板与沟通事件。
 * 并发加载使用 Promise.allSettled，单项失败不影响其他区域展示。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconArrowLeft, IconRefresh, IconPlus, IconRight } from '@arco-design/web-vue/es/icon'
import { api, dispatchApi } from '@/api'
import AgentAvatar from '@/components/avatar/AgentAvatar.vue'
import type {
  DispatchAgentOption, DispatchEventView, DispatchGoalStage, DispatchMemberView,
  DispatchProjectAgentView, DispatchProjectView, DispatchTaskView, ModelItem, User, Workflow
} from '@/types'

const route = useRoute()
const router = useRouter()
const projectId = computed(() => String(route.params.id || ''))

const project = ref<DispatchProjectView | null>(null)
const members = ref<DispatchMemberView[]>([])
const projectAgents = ref<DispatchProjectAgentView[]>([])
const tasks = ref<DispatchTaskView[]>([])
const users = ref<User[]>([])
const workflows = ref<Workflow[]>([])
const models = ref<ModelItem[]>([])
const squareAgents = ref<DispatchAgentOption[]>([])
const recentEvents = ref<DispatchEventView[]>([])
const loading = ref(false)

/** 弹窗可见性 */
const memberVisible = ref(false)
const agentVisible = ref(false)
const taskVisible = ref(false)
const stageVisible = ref(false)
const saving = ref(false)

/** 邀请成员：保存时整体替换非 owner 成员，角色统一为所选值 */
const memberSelected = ref<string[]>([])
const memberRole = ref<'member' | 'observer'>('member')
/** 添加智能体表单 */
const agentPickId = ref('')
const agentForm = reactive({ roleName: '', responsibility: '' })
/** 目标阶段验收表单 */
const stageForm = reactive({ stage: '', evidence: '', opinion: '' })
/** 创建任务表单（taskDesc 为任务描述，点击确定后自动经大模型解析生成载荷） */
const taskForm = reactive({
  title: '', taskDesc: '', modelId: '', mode: 'ROLE' as 'ROLE' | 'DAG',
  assigneeType: 'USER' as 'USER' | 'AGENT', assigneeId: '', roleCode: '',
  dependsOn: [] as string[], workflowId: '', nodeId: ''
})

function errorText(reason: unknown): string {
  return reason instanceof Error ? reason.message : String(reason || '未知错误')
}

/** goalJson 在后端是字符串 JSON，容错解析避免脏数据让整页崩掉 */
function goalStages(): DispatchGoalStage[] {
  const raw = project.value?.goalJson
  if (!raw) return []
  try {
    const parsed = typeof raw === 'string' ? JSON.parse(raw) : raw
    return Array.isArray(parsed?.stages) ? parsed.stages as DispatchGoalStage[] : []
  } catch {
    return []
  }
}

/** 事件头像：按 actorId 匹配项目智能体，否则使用稳定 seed 的小动物 */
function eventSeed(actorId: string): number {
  let sum = 0
  for (let i = 0; i < actorId.length; i++) sum += actorId.charCodeAt(i)
  return sum
}
function eventAgent(actorId: string) {
  return projectAgents.value.find(a => a.agentId === actorId || a.id === actorId)
}
function eventLabel(type: string): string {
  const map: Record<string, string> = {
    COMMENT: '沟通', DELEGATE: '委派', STATE: '流转', ACCEPT: '验收', RUN: '执行', CREATE: '创建'
  }
  return map[type] || type
}
function statusColor(status: string): string {
  if (status === 'done') return 'green'
  if (status === 'active') return 'blue'
  if (status === 'review') return 'orange'
  if (status === 'blocked' || status === 'cancelled') return 'red'
  return 'gray'
}

/** 首屏并发加载：项目、成员、智能体池、任务、租户用户、工作流、广场目录 */
async function loadAll() {
  if (!projectId.value) return
  loading.value = true
  const [p, m, a, t, u, w, s, md] = await Promise.allSettled([
    dispatchApi.getProject(projectId.value),
    dispatchApi.listMembers(projectId.value),
    dispatchApi.listProjectAgents(projectId.value),
    dispatchApi.listTasks(projectId.value),
    api.listUsers(),
    api.listWorkflows(),
    dispatchApi.agents(),
    api.listModels()
  ])
  if (p.status === 'fulfilled') project.value = p.value
  else Message.error(`项目详情加载失败：${errorText(p.reason)}`)
  if (m.status === 'fulfilled') members.value = m.value || []
  if (a.status === 'fulfilled') projectAgents.value = a.value || []
  if (t.status === 'fulfilled') tasks.value = t.value || []
  if (u.status === 'fulfilled') users.value = u.value || []
  if (w.status === 'fulfilled') workflows.value = w.value || []
  if (s.status === 'fulfilled') squareAgents.value = s.value || []
  else Message.error(`广场智能体加载失败：${errorText(s.reason)}`)
  // 模型列表加载失败不阻塞页面，仅影响 AI 解析时的可选模型（为空走后端默认模型）
  if (md.status === 'fulfilled') models.value = (md.value || []).filter(mo => mo.status === '启用')
  loading.value = false
  await loadRecentEvents()
}

/** 核心区域刷新（成员、智能体、任务、项目统计） */
async function reloadCore() {
  const [p, m, a, t] = await Promise.allSettled([
    dispatchApi.getProject(projectId.value),
    dispatchApi.listMembers(projectId.value),
    dispatchApi.listProjectAgents(projectId.value),
    dispatchApi.listTasks(projectId.value)
  ])
  if (p.status === 'fulfilled') project.value = p.value
  if (m.status === 'fulfilled') members.value = m.value || []
  if (a.status === 'fulfilled') projectAgents.value = a.value || []
  if (t.status === 'fulfilled') tasks.value = t.value || []
  await loadRecentEvents()
}

/** 最近事件：按任务并发拉快照，再按时间倒序取前 10 条 */
async function loadRecentEvents() {
  if (!tasks.value.length) { recentEvents.value = []; return }
  const results = await Promise.allSettled(tasks.value.slice(0, 12).map(t => dispatchApi.events(t.id)))
  const all = results.flatMap(r => r.status === 'fulfilled' ? (r.value || []) : [])
  recentEvents.value = all.sort((a, b) => String(b.createdAt).localeCompare(String(a.createdAt))).slice(0, 10)
}

/** 打开成员弹窗时回填当前成员，便于整体维护 */
function openMemberModal() {
  memberSelected.value = members.value.filter(m => m.role !== 'owner').map(m => m.userId)
  memberRole.value = 'member'
  memberVisible.value = true
}

/** 邀请同事：后端以用户姓名作为 userId，整体替换非 owner 成员 */
async function submitMembers() {
  saving.value = true
  try {
    await dispatchApi.saveMembers(projectId.value, { userIds: memberSelected.value, role: memberRole.value })
    Message.success('项目成员已更新')
    memberVisible.value = false
    await reloadCore()
  } catch (error) {
    Message.error(`成员保存失败：${errorText(error)}`)
  } finally {
    saving.value = false
  }
}

/** 可选智能体：排除已经在项目池中的成员 */
const availableAgents = computed(() => {
  const used = new Set(projectAgents.value.map(a => a.agentId))
  return squareAgents.value.filter(a => !used.has(a.id))
})

watch(agentPickId, id => {
  const picked = availableAgents.value.find(a => a.id === id)
  agentForm.roleName = picked?.domain || '协作智能体'
  agentForm.responsibility = picked?.description || ''
})

function openAgentModal() {
  agentPickId.value = ''
  agentForm.roleName = ''
  agentForm.responsibility = ''
  agentVisible.value = true
}

/** 选入单个智能体并写入项目内角色、职责、IP 形象 */
async function submitAgent() {
  const picked = availableAgents.value.find(a => a.id === agentPickId.value)
  if (!picked) { Message.warning('请选择要加入的智能体'); return }
  if (!agentForm.roleName.trim()) { Message.warning('请填写角色名称'); return }
  saving.value = true
  try {
    await dispatchApi.addProjectAgent(projectId.value, {
      agentId: picked.id,
      roleName: agentForm.roleName.trim(),
      responsibility: agentForm.responsibility.trim(),
      avatarSeries: picked.avatarSeries || undefined,
      avatarShape: picked.avatarShape || undefined,
      avatarPalette: picked.avatarPalette || undefined,
      avatarSeed: picked.avatarSeed || 0
    })
    Message.success(`「${picked.name}」已加入项目`)
    agentVisible.value = false
    await reloadCore()
  } catch (error) {
    Message.error(`智能体加入失败：${errorText(error)}`)
  } finally {
    saving.value = false
  }
}

async function removeAgent(row: DispatchProjectAgentView) {
  try {
    await dispatchApi.removeProjectAgent(projectId.value, row.agentId)
    Message.success('已从项目移除该智能体')
    await reloadCore()
  } catch (error) {
    Message.error(`移除失败：${errorText(error)}`)
  }
}

/** 目标阶段验收：evidence 必填，由后端写入 goalJson 并升版本 */
function openStageModal(stage: DispatchGoalStage) {
  stageForm.stage = stage.name
  stageForm.evidence = ''
  stageForm.opinion = ''
  stageVisible.value = true
}

async function submitStage() {
  if (!stageForm.evidence.trim()) { Message.warning('验收必须提交证据'); return }
  saving.value = true
  try {
    await dispatchApi.acceptStage(projectId.value, {
      stage: stageForm.stage,
      evidence: stageForm.evidence.trim(),
      opinion: stageForm.opinion.trim()
    })
    Message.success('阶段验收通过')
    stageVisible.value = false
    await reloadCore()
  } catch (error) {
    Message.error(`阶段验收失败：${errorText(error)}`)
  } finally {
    saving.value = false
  }
}

/** 任务负责人下拉：随指派类型变化 */
const assigneeOptions = computed(() => taskForm.assigneeType === 'USER'
  ? members.value.map(m => ({ value: m.userId, label: m.userId }))
  : projectAgents.value.map(a => ({ value: a.agentId, label: `${a.agentName} · ${a.roleName}` }))
)
/** 工作流节点下拉：DAG 模式下可选 */
const nodeOptions = computed(() => {
  const wf = workflows.value.find(w => w.id === taskForm.workflowId)
  return (wf?.nodes || []).map(n => ({ value: n.id, label: n.label || n.id }))
})
function openTaskModal() {
  taskForm.title = ''
  taskForm.taskDesc = ''
  taskForm.modelId = ''
  taskForm.mode = 'ROLE'
  taskForm.assigneeType = 'USER'
  taskForm.assigneeId = ''
  taskForm.roleCode = ''
  taskForm.dependsOn = []
  taskForm.workflowId = ''
  taskForm.nodeId = ''
  taskVisible.value = true
}

/**
 * 创建 ROLE / DAG 任务：点击确定后自动调用大模型解析任务描述生成结构化载荷
 * （前端不展示、不手动编辑载荷）；解析失败中止创建并提示原因；
 * 描述留空时以空载荷创建。
 */
async function submitTask() {
  if (!taskForm.title.trim()) { Message.warning('请填写任务标题'); return }
  if (!taskForm.assigneeId) { Message.warning('请选择任务负责人'); return }
  if (taskForm.mode === 'DAG' && !taskForm.workflowId) { Message.warning('DAG 任务必须选择工作流'); return }
  saving.value = true
  // 自动解析：任务描述 → 已接入模型 → 结构化载荷
  let payloadJson = '{}'
  if (taskForm.taskDesc.trim()) {
    try {
      const parsed = await dispatchApi.parseTaskPayload({
        text: taskForm.taskDesc.trim(),
        title: taskForm.title.trim(),
        modelId: taskForm.modelId || undefined
      })
      payloadJson = parsed.payloadJson
    } catch (error) {
      Message.error(`任务解析失败：${errorText(error)}`)
      saving.value = false
      return
    }
  }
  try {
    await dispatchApi.createTask(projectId.value, {
      title: taskForm.title.trim(),
      payloadJson,
      mode: taskForm.mode,
      assigneeType: taskForm.assigneeType,
      assigneeId: taskForm.assigneeId,
      roleCode: taskForm.roleCode.trim(),
      dependsOn: taskForm.dependsOn,
      workflowId: taskForm.mode === 'DAG' ? taskForm.workflowId : null,
      nodeId: taskForm.mode === 'DAG' ? taskForm.nodeId : null
    })
    Message.success('任务已创建')
    taskVisible.value = false
    await reloadCore()
  } catch (error) {
    Message.error(`任务创建失败：${errorText(error)}`)
  } finally {
    saving.value = false
  }
}

function openTask(taskId: string) {
  router.push(`/dispatch/${projectId.value}/task/${taskId}`)
}
function openBinding(workflowId: string, taskId?: string) {
  router.push({
    path: `/dispatch/${projectId.value}/workflow/${workflowId}`,
    query: taskId ? { dispatchTaskId: taskId, projectId: projectId.value, workflowId } : { projectId: projectId.value, workflowId }
  })
}

onMounted(loadAll)
</script>

<template>
  <div class="dispatch-project page">
    <header class="page-head">
      <div class="head-left">
        <h1>{{ project?.name || '项目台' }}</h1>
        <p class="muted">{{ project?.description || '暂无项目描述' }}</p>
      </div>
      <div class="head-actions">
        <a-button size="small" @click="router.push('/dispatch')"><template #icon><IconArrowLeft /></template>返回列表</a-button>
        <a-button size="small" @click="loadAll"><template #icon><IconRefresh /></template>刷新</a-button>
        <a-button size="small" @click="openMemberModal">邀请同事</a-button>
        <a-button size="small" @click="openAgentModal"><template #icon><IconPlus /></template>加入智能体</a-button>
        <a-button type="primary" size="small" @click="openTaskModal"><template #icon><IconPlus /></template>新建任务</a-button>
      </div>
    </header>

    <a-spin :loading="loading" style="width: 100%">
      <div class="summary-panel panel">
        <div><span class="muted small">我的角色</span><b>{{ project?.myRole || '-' }}</b></div>
        <div><span class="muted small">项目状态</span><a-tag size="small" color="blue">{{ project?.status || '-' }}</a-tag></div>
        <div><span class="muted small">目标版本</span><b>v{{ project?.goalVersion || 0 }}</b></div>
        <div><span class="muted small">项目成员</span><b>{{ project?.memberCount || 0 }}</b></div>
        <div><span class="muted small">智能体</span><b>{{ project?.agentCount || 0 }}</b></div>
        <div><span class="muted small">任务</span><b>{{ project?.taskCount || 0 }}</b></div>
      </div>

      <div class="project-grid">
        <!-- 目标阶段：验收必须提交证据 -->
        <section class="panel">
          <div class="section-h"><b>目标阶段</b><span class="muted small">验收后自动升级目标版本</span></div>
          <div v-if="goalStages().length" class="stage-list">
            <div v-for="(stage, i) in goalStages()" :key="i" class="stage-item">
              <span class="stage-index">{{ i + 1 }}</span>
              <div class="stage-body">
                <div class="stage-title"><b>{{ stage.name }}</b>
                  <a-tag v-if="stage.status === 'done'" size="small" color="green">已验收</a-tag>
                </div>
                <p class="muted small">{{ stage.detail || '暂无阶段说明' }}</p>
                <p v-if="stage.accept?.evidence" class="muted small">证据：{{ stage.accept.evidence }}</p>
              </div>
              <a-button v-if="stage.status !== 'done'" size="small" @click="openStageModal(stage)">验收</a-button>
            </div>
          </div>
          <a-empty v-else description="尚未设置目标阶段" />
        </section>

        <!-- 项目组同事：后端用姓名作为 userId -->
        <section class="panel">
          <div class="section-h"><b>项目组成员</b><span class="muted small">同租户同事可参与任务流转</span></div>
          <div class="member-list">
            <div v-for="m in members" :key="m.id" class="member-row">
              <span class="member-dot">{{ m.userId.slice(0, 1) }}</span>
              <div><b>{{ m.userId }}</b><p class="muted small">{{ m.role }} · {{ m.createdAt }}</p></div>
            </div>
          </div>
          <a-empty v-if="!members.length" description="暂无成员" />
        </section>

        <!-- 智能体池：统一 IP 形象 + 能力标签 + 角色职责 -->
        <section class="panel span-2">
          <div class="section-h"><b>项目智能体池</b><span class="muted small">1~N 个智能体分工协作</span></div>
          <div v-if="projectAgents.length" class="agent-pool">
            <article v-for="agent in projectAgents" :key="agent.id" class="agent-card">
              <AgentAvatar
                :series="agent.avatarSeries" :shape="agent.avatarShape" :palette="agent.avatarPalette"
                :seed="agent.avatarSeed" :size="48" state="active" :label="agent.agentName"
              />
              <div class="agent-info">
                <div class="agent-title"><b>{{ agent.agentName }}</b><a-tag size="small" color="purple">{{ agent.roleName }}</a-tag></div>
                <p class="muted small">{{ agent.responsibility || agent.description || '暂无职责说明' }}</p>
                <div class="tags">
                  <a-tag v-for="cap in (agent.capabilities || []).slice(0, 4)" :key="cap" size="small">{{ cap }}</a-tag>
                </div>
              </div>
              <a-button size="small" type="text" status="danger" @click="removeAgent(agent)">移除</a-button>
            </article>
          </div>
          <a-empty v-else description="尚未选入智能体，去广场挑选吧" />
        </section>

        <!-- 任务板：ROLE / DAG 两种模式 -->
        <section class="panel span-2">
          <div class="section-h"><b>任务板</b><span class="muted small">共 {{ tasks.length }} 个任务</span></div>
          <div v-if="tasks.length" class="task-table">
            <div v-for="t in tasks" :key="t.id" class="task-row" @click="openTask(t.id)">
              <span class="task-id" :title="t.id">{{ t.id }}</span>
              <div class="task-main">
                <b :title="t.title">{{ t.title }}</b>
                <p class="muted small" :title="`${t.mode} · ${t.assigneeType} · ${t.assigneeName || t.assigneeId} · ${t.roleCode || '未设角色'}`">{{ t.mode }} · {{ t.assigneeType }} · {{ t.assigneeName || t.assigneeId }} · {{ t.roleCode || '未设角色' }}</p>
              </div>
              <div class="task-deps">
                <span v-if="t.dependsOn?.length" class="muted small">依赖 {{ t.dependsOn.length }}</span>
              </div>
              <a-tag size="small" :color="statusColor(t.status)">{{ t.status }}</a-tag>
              <a-button v-if="t.mode === 'DAG' && t.workflowId" size="small" type="text" @click.stop="openBinding(t.workflowId!, t.id)">
                节点绑定
              </a-button>
              <IconRight class="muted" />
            </div>
          </div>
          <a-empty v-else description="暂无任务，点击右上角新建">
            <a-button type="primary" size="small" @click="openTaskModal">新建任务</a-button>
          </a-empty>
        </section>

        <!-- 沟通 / 事件入口：事件头像同样使用 AgentAvatar -->
        <section class="panel span-2">
          <div class="section-h"><b>最近沟通与事件</b><span class="muted small">完整时间线请进入任务详情</span></div>
          <div v-if="recentEvents.length" class="event-list">
            <div v-for="ev in recentEvents" :key="ev.id" class="event-row" @click="openTask(ev.taskId)">
              <AgentAvatar
                :series="eventAgent(ev.actorId)?.avatarSeries" :shape="eventAgent(ev.actorId)?.avatarShape"
                :palette="eventAgent(ev.actorId)?.avatarPalette" :seed="eventSeed(ev.actorId)"
                :size="28" :label="ev.actorName || ev.actorId"
              />
              <div>
                <p><a-tag size="small">{{ eventLabel(ev.type) }}</a-tag><b>{{ ev.actorName || ev.actorId }}</b><span class="muted small"> · {{ ev.createdAt }}</span></p>
                <p class="muted small">{{ ev.content || '（无正文）' }}</p>
              </div>
            </div>
          </div>
          <a-empty v-else description="暂无沟通事件" />
        </section>
      </div>
    </a-spin>

    <!-- 邀请同事 -->
    <a-modal v-model:visible="memberVisible" title="邀请项目组同事" :confirm-loading="saving" @ok="submitMembers">
      <p class="muted small">保存将按所选角色整体替换非 owner 成员；userId 使用同事姓名。</p>
      <a-select v-model="memberSelected" multiple placeholder="选择同租户同事" style="width: 100%">
        <a-option v-for="u in users.filter(u => u.status === '启用' && u.name !== project?.ownerId)" :key="u.id" :value="u.name">{{ u.name }} · {{ u.department }}</a-option>
      </a-select>
      <div class="form-gap">
        <a-radio-group v-model="memberRole">
          <a-radio value="member">成员（可协作）</a-radio>
          <a-radio value="observer">观察员（只读）</a-radio>
        </a-radio-group>
      </div>
    </a-modal>

    <!-- 加入智能体 -->
    <a-modal v-model:visible="agentVisible" title="从广场加入智能体" :confirm-loading="saving" @ok="submitAgent">
      <a-form layout="vertical" :model="agentForm">
        <a-form-item label="选择智能体（仅已上架）" required>
          <a-select v-model="agentPickId" placeholder="选择广场智能体" style="width: 100%">
            <a-option v-for="a in availableAgents" :key="a.id" :value="a.id">{{ a.name }} · {{ a.domain || '通用' }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="项目内角色" required><a-input v-model="agentForm.roleName" placeholder="如：资料检索员" /></a-form-item>
        <a-form-item label="职责说明"><a-textarea v-model="agentForm.responsibility" :auto-size="{ minRows: 2, maxRows: 4 }" /></a-form-item>
      </a-form>
    </a-modal>

    <!-- 目标阶段验收 -->
    <a-modal v-model:visible="stageVisible" title="阶段验收" :confirm-loading="saving" @ok="submitStage">
      <a-form layout="vertical" :model="stageForm">
        <a-form-item label="阶段"><a-input v-model="stageForm.stage" disabled /></a-form-item>
        <a-form-item label="验收证据" required><a-textarea v-model="stageForm.evidence" placeholder="填写可核验的证据链接或结论" /></a-form-item>
        <a-form-item label="验收意见"><a-textarea v-model="stageForm.opinion" :auto-size="{ minRows: 2, maxRows: 3 }" /></a-form-item>
      </a-form>
    </a-modal>

    <!-- 创建任务 -->
    <a-modal v-model:visible="taskVisible" title="创建调度任务" :width="620" :confirm-loading="saving" @ok="submitTask">
      <a-form layout="vertical" :model="taskForm">
        <a-form-item label="任务标题" required><a-input v-model="taskForm.title" placeholder="任务标题" /></a-form-item>
        <a-form-item label="任务模式">
          <a-radio-group v-model="taskForm.mode">
            <a-radio value="ROLE">ROLE · 角色分工</a-radio>
            <a-radio value="DAG">DAG · 工作流调度</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="负责人类型">
          <a-radio-group v-model="taskForm.assigneeType">
            <a-radio value="USER">项目组同事</a-radio>
            <a-radio value="AGENT">项目智能体</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="负责人" required>
          <a-select v-model="taskForm.assigneeId" placeholder="选择负责人" style="width: 100%">
            <a-option v-for="opt in assigneeOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="角色编码"><a-input v-model="taskForm.roleCode" placeholder="角色编码" /></a-form-item>
        <template v-if="taskForm.mode === 'DAG'">
          <a-form-item label="工作流" required>
            <a-select v-model="taskForm.workflowId" placeholder="选择工作流" style="width: 100%" @change="taskForm.nodeId = ''">
              <a-option v-for="wf in workflows" :key="wf.id" :value="wf.id">{{ wf.name }} · {{ wf.version }}</a-option>
            </a-select>
          </a-form-item>
          <a-form-item label="起始节点">
            <a-select v-model="taskForm.nodeId" placeholder="可选，留空由工作流触发器开始" style="width: 100%">
              <a-option v-for="n in nodeOptions" :key="n.value" :value="n.value">{{ n.label }}</a-option>
            </a-select>
          </a-form-item>
        </template>
        <a-form-item label="依赖任务">
          <a-select v-model="taskForm.dependsOn" multiple placeholder="选择前置任务（可选）" style="width: 100%">
            <a-option v-for="t in tasks" :key="t.id" :value="t.id">{{ t.title }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="任务描述">
          <a-textarea v-model="taskForm.taskDesc" :auto-size="{ minRows: 3, maxRows: 6 }" />
        </a-form-item>
        <a-form-item label="AI 解析模型">
          <a-select v-model="taskForm.modelId" placeholder="平台默认模型" allow-clear>
            <a-option v-for="mo in models" :key="mo.id" :value="mo.id">{{ mo.name }}</a-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<style scoped>
.page { padding: 20px 26px; background: #f7f9fc; min-height: 100%; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 16px; }
.head-left h1 { margin: 4px 0 4px; font-size: 22px; }
.head-left p { margin: 0; font-size: 13px; }
.head-actions { display: flex; gap: 8px; flex-wrap: wrap; justify-content: flex-end; }
.panel { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px rgba(31,56,88,.04); }
.summary-panel { display: flex; flex-wrap: wrap; gap: 28px; margin-bottom: 16px; }
.summary-panel > div { display: flex; flex-direction: column; gap: 4px; }
.project-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.span-2 { grid-column: 1 / -1; }
.section-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 12px; }
.muted { color: #7a869a; }
.small { font-size: 12px; }
.stage-item { display: flex; align-items: flex-start; gap: 10px; padding: 10px 0; border-bottom: 1px dashed #eef1f6; }
.stage-item:last-child { border-bottom: none; }
.stage-index { width: 24px; height: 24px; flex: none; display: grid; place-items: center; border-radius: 50%; background: #eef4ff; color: #3370ff; font-size: 12px; }
.stage-body { flex: 1; min-width: 0; }
.stage-body p { margin: 4px 0; }
.stage-title { display: flex; align-items: center; gap: 8px; }
.member-row { display: flex; align-items: center; gap: 10px; padding: 8px 0; border-bottom: 1px dashed #eef1f6; }
.member-row p { margin: 3px 0 0; }
.member-dot { width: 30px; height: 30px; display: grid; place-items: center; border-radius: 50%; background: #eaf3ff; color: #3370ff; }
.agent-pool { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.agent-card { display: flex; align-items: flex-start; gap: 10px; padding: 12px; border: 1px solid #e8edf4; border-radius: 10px; }
.agent-info { flex: 1; min-width: 0; }
.agent-title { display: flex; align-items: center; gap: 8px; }
.agent-info p { margin: 5px 0; line-height: 1.5; }
.tags { display: flex; flex-wrap: wrap; gap: 4px; }
.task-row { display: flex; align-items: center; gap: 12px; padding: 11px 8px; border-bottom: 1px dashed #eef1f6; cursor: pointer; }
.task-row:hover { background: #fafcff; }
.task-row:last-child { border-bottom: none; }
.task-id { flex: 0 0 136px; max-width: 136px; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 11px; color: #96a0b0; font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }
.task-main { flex: 1 1 auto; min-width: 0; }
.task-main b { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.task-main p { margin: 4px 0 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.task-deps { flex: none; }
.task-row > .arco-tag, .task-row > .arco-btn, .task-row > svg { flex: none; }
.event-list { max-height: 320px; overflow: auto; }
.event-row { display: flex; align-items: flex-start; gap: 10px; padding: 9px 0; border-bottom: 1px dashed #eef1f6; cursor: pointer; }
.event-row:last-child { border-bottom: none; }
.event-row p { margin: 0 0 3px; line-height: 1.5; }
.form-gap { margin-top: 12px; }
@media (max-width: 1080px) { .project-grid, .agent-pool { grid-template-columns: 1fr; } }
</style>
