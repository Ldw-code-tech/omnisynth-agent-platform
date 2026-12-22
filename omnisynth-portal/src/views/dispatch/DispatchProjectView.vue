<script setup lang="ts">
/**
 * 多智能体协调 · 项目台
 * ------------------------------------------------------------------
 * 项目主导者在此维护目标阶段、项目组成员、智能体池、任务板与沟通事件。
 * 并发加载使用 Promise.allSettled，单项失败不影响其他区域展示。
 */
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconArrowLeft, IconRefresh, IconPlus, IconRight } from '@arco-design/web-vue/es/icon'
import { api, dispatchApi } from '@/api'
import { ensureAutoBindings } from '@/utils/dispatchAutoBind'
import AgentAvatar from '@/components/avatar/AgentAvatar.vue'
import TaskFlowCanvas from '@/components/dispatch/TaskFlowCanvas.vue'
import type { DispatchFlowLane } from '@/components/dispatch/TaskFlowCanvas.vue'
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

/** 流程动画视图：画布联动高亮、执行者任务抽屉 */
const highlightLaneId = ref<string | null>(null)
const highlightTaskId = ref<string | null>(null)
const drawerVisible = ref(false)
const drawerLane = ref<DispatchFlowLane | null>(null)
let pollTimer: ReturnType<typeof setInterval> | undefined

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
/** 创建任务表单（taskDesc 为任务描述，点击确定后自动经大模型解析生成载荷；
 *  autoRun 控制创建成功后立即派发执行，形成"派单即执行"的完整闭环） */
const taskForm = reactive({
  title: '', taskDesc: '', modelId: '', mode: 'ROLE' as 'ROLE' | 'DAG',
  assigneeType: 'USER' as 'USER' | 'AGENT', assigneeId: '', roleCode: '',
  dependsOn: [] as string[], workflowId: '', nodeId: '', autoRun: true,
  /** 多智能体运行：创建后直接以群聊/主控模式启动，根智能体默认取所选负责人 */
  runGroup: false,
  groupMode: 'GROUP' as 'GROUP' | 'SUPERVISOR',
  /** T-M7-09：不配置调度时为空，表示纯手动任务 */
  scheduleType: '' as '' | 'CRON' | 'INTERVAL' | 'ONCE',
  cronExpression: '0 0 9 * * ?',
  intervalSeconds: 3600,
  runAt: ''
})
/** 正在派发执行的任务 id（抽屉内执行按钮 loading） */
const runningTaskId = ref('')

/** 当前负责人智能体关联的工作流（对话问答型智能体为空） */
const agentWorkflowId = computed(() =>
  squareAgents.value.find(a => a.id === taskForm.assigneeId)?.workflowId || ''
)
/** 自动带出的工作流名称，用于弹窗内提示 */
const autoWorkflowName = computed(() => {
  const id = taskForm.workflowId || agentWorkflowId.value
  return workflows.value.find(w => w.id === id)?.name || id
})

/**
 * 负责人变化时自动带出执行模式：
 * - 智能体关联了工作流 → 自动切换 DAG 并选中该工作流；
 * - 智能体没有工作流（对话问答型）→ 自动切回 ROLE，不再要求选择工作流；
 * - 负责人是同事 → ROLE。
 */
function applyAutoMode() {
  if (taskForm.assigneeType !== 'AGENT') {
    taskForm.mode = 'ROLE'
    taskForm.workflowId = ''
    return
  }
  const wfId = agentWorkflowId.value
  if (wfId) {
    taskForm.mode = 'DAG'
    taskForm.workflowId = wfId
  } else {
    taskForm.mode = 'ROLE'
    taskForm.workflowId = ''
  }
}

watch([() => taskForm.assigneeType, () => taskForm.assigneeId], applyAutoMode)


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

/* ---------------- 项目组沟通留言（写入所选任务的事件账本） ---------------- */
const commentTaskId = ref('')
const commentContent = ref('')
const commentVisibility = ref<'GROUP' | 'DIRECT'>('GROUP')
const commentMentions = ref<string[]>([])
const commentSending = ref(false)

/** 发送留言：必选任务与内容；私信时必选对象；成功后刷新最近事件 */
async function sendComment() {
  if (!commentTaskId.value) { Message.warning('请先选择要留言的任务'); return }
  if (!commentContent.value.trim()) { Message.warning('请输入留言内容'); return }
  if (commentVisibility.value === 'DIRECT' && !commentMentions.value.length) { Message.warning('私信请选择对象'); return }
  commentSending.value = true
  try {
    await dispatchApi.comment(commentTaskId.value, {
      content: commentContent.value.trim(),
      visibility: commentVisibility.value,
      mentions: commentVisibility.value === 'DIRECT' ? commentMentions.value : [],
    })
    Message.success('留言已发送')
    commentContent.value = ''
    commentMentions.value = []
    await loadRecentEvents()
  } catch (e) {
    Message.error(`留言发送失败：${errorText(e)}`)
  } finally {
    commentSending.value = false
  }
}

/** 任务所属泳道 key（与 TaskFlowCanvas 内部规则一致） */
function laneKeyOfTask(t: DispatchTaskView): string {
  return `${t.assigneeType}:${t.assigneeId}`
}

/** 按 agentId 查找项目智能体（用于看板/抽屉的 IP 形象） */
function agentById(id: string) {
  return projectAgents.value.find(a => a.agentId === id)
}

/**
 * 流程画布泳道：全部项目智能体各一条 + 实际承担了任务的成员各一条；
 * 智能体始终展示（体现"分工协作"），成员仅在有任务时进入画布。
 */
const lanes = computed<DispatchFlowLane[]>(() => {
  const out: DispatchFlowLane[] = projectAgents.value.map(a => ({
    key: `AGENT:${a.agentId}`, type: 'AGENT', id: a.agentId,
    name: a.agentName, roleName: a.roleName, seed: a.avatarSeed || 0,
    // 极地小队 IP 形象字段：画布内小动物头像与项目其他位置保持一致
    avatarSeries: a.avatarSeries, avatarShape: a.avatarShape, avatarPalette: a.avatarPalette
  }))
  const seen = new Set(out.map(l => l.id))
  for (const t of tasks.value) {
    // assigneeId 后端可空：负责人缺失的任务不进入成员泳道
    const assigneeId = t.assigneeId
    if (t.assigneeType === 'USER' && assigneeId && !seen.has(assigneeId)) {
      seen.add(assigneeId)
      let seed = 0
      for (let i = 0; i < assigneeId.length; i++) seed += assigneeId.charCodeAt(i)
      out.push({ key: `USER:${assigneeId}`, type: 'USER', id: assigneeId, name: t.assigneeName || assigneeId, roleName: '项目成员', seed })
    }
  }
  return out
})

/** 点击画布执行者节点/事件联动：高亮该执行者并打开其任务抽屉 */
function openLaneDrawer(lane: DispatchFlowLane) {
  highlightLaneId.value = lane.key
  highlightTaskId.value = null
  drawerLane.value = lane
  drawerVisible.value = true
}

/** 点击沟通事件：高亮画布中对应任务节点（再次点击取消） */
function focusEvent(ev: DispatchEventView) {
  if (highlightTaskId.value === ev.taskId) { clearHighlight(); return }
  const t = tasks.value.find(x => x.id === ev.taskId)
  highlightTaskId.value = t?.id || null
  highlightLaneId.value = t ? laneKeyOfTask(t) : null
}

function clearHighlight() {
  highlightLaneId.value = null
  highlightTaskId.value = null
}

/** 抽屉内的智能体完整信息（USER 泳道为 undefined） */
const drawerAgent = computed(() =>
  drawerLane.value?.type === 'AGENT' ? projectAgents.value.find(a => a.agentId === drawerLane.value?.id) : undefined
)
/** 抽屉内该执行者的任务列表 */
const drawerTasks = computed(() =>
  drawerLane.value ? tasks.value.filter(t => laneKeyOfTask(t) === drawerLane.value!.key) : []
)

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
function openTaskModal() {
  taskForm.title = ''
  taskForm.taskDesc = ''
  taskForm.modelId = ''
  taskForm.mode = 'ROLE'
  // 派单默认面向智能体：项目池中有智能体时优先分派给智能体，无人可派时回退同事
  const firstAgent = projectAgents.value[0]
  if (firstAgent) {
    taskForm.assigneeType = 'AGENT'
    taskForm.assigneeId = firstAgent.agentId
  } else {
    taskForm.assigneeType = 'USER'
    taskForm.assigneeId = ''
  }
  taskForm.roleCode = ''
  taskForm.dependsOn = []
  taskForm.workflowId = ''
  taskForm.nodeId = ''
  taskForm.autoRun = true
  // 项目池里有两个及以上智能体时，默认建议开启多智能体运行
  taskForm.runGroup = projectAgents.value.length >= 2
  taskForm.groupMode = 'GROUP'
  taskForm.scheduleType = ''
  taskForm.cronExpression = '0 0 9 * * ?'
  taskForm.intervalSeconds = 3600
  taskForm.runAt = ''
  // 打开弹窗即按负责人自动带出模式与工作流，避免用户手工选择
  applyAutoMode()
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
  // 定时任务：表达式/时间必须先校验，避免创建成功却调度失败
  if (taskForm.scheduleType === 'CRON' && !taskForm.cronExpression.trim()) {
    Message.warning('请填写 Cron 表达式'); return
  }
  if (taskForm.scheduleType === 'ONCE' && !taskForm.runAt) {
    Message.warning('请选择一次性执行时间'); return
  }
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
    const created = await dispatchApi.createTask(projectId.value, {
      title: taskForm.title.trim(),
      payloadJson,
      mode: taskForm.mode,
      assigneeType: taskForm.assigneeType,
      assigneeId: taskForm.assigneeId,
      roleCode: taskForm.roleCode.trim(),
      dependsOn: taskForm.dependsOn,
      workflowId: taskForm.mode === 'DAG' ? taskForm.workflowId : null,
      nodeId: taskForm.mode === 'DAG' ? taskForm.nodeId : null,
      scheduleType: taskForm.scheduleType || null,
      cronExpression: taskForm.scheduleType === 'CRON' ? taskForm.cronExpression.trim() : null,
      intervalSeconds: taskForm.scheduleType === 'INTERVAL' ? taskForm.intervalSeconds : null,
      runAt: taskForm.scheduleType === 'ONCE' ? taskForm.runAt : null,
      scheduleEnabled: taskForm.scheduleType ? true : null
    })
    taskVisible.value = false
    // DAG 任务节点绑定自动补齐：避免用户被“必须绑定节点”拦截后再进绑定页逐个配置
    if (taskForm.mode === 'DAG' && taskForm.workflowId && taskForm.assigneeType === 'AGENT') {
      try {
        const bound = await ensureAutoBindings(projectId.value, taskForm.workflowId, taskForm.assigneeId)
        if (bound.created) Message.info(`已自动为 ${bound.created} 个工作流节点匹配执行智能体`)
      } catch (error) {
        Message.warning(`节点自动绑定失败：${errorText(error)}`)
      }
    }
    if (taskForm.scheduleType) {
      Message.success(`任务「${created.title}」已创建并启用定时调度，下次执行：${created.nextFireAt || '待计算'}`)
      await reloadCore()
      return
    }
    // 多智能体运行：以所选负责人为根智能体启动一次运行，由其在项目智能体池内自主分工
    if (taskForm.runGroup) {
      try {
        // 根智能体必须是项目池成员：负责人为同事时回退到池内首个智能体
        const rootAgentId = taskForm.assigneeType === 'AGENT' && taskForm.assigneeId
          ? taskForm.assigneeId
          : projectAgents.value[0]?.agentId
        await dispatchApi.runGroup(created.id, { mode: taskForm.groupMode, rootAgentId })
        Message.success(`任务「${created.title}」已创建并启动多智能体运行，可在任务详情查看委派台账`)
      } catch (error) {
        Message.warning(`任务已创建，但多智能体运行启动失败：${errorText(error)}`)
      }
      await reloadCore()
      return
    }
    if (taskForm.autoRun) {
      // 派单即执行：创建成功后立即派发，结果由事件账本与画布状态推进呈现
      const run = await runTaskById(created.id)
      if (run) Message.success(`任务「${created.title}」已创建并派发执行`)
    } else {
      Message.success(`任务「${created.title}」已派发，可在流程画布任务行或执行者抽屉中发起执行`)
    }
    await reloadCore()
  } catch (error) {
    Message.error(`任务创建失败：${errorText(error)}`)
  } finally {
    saving.value = false
  }
}

/** 后端允许发起执行的状态（review/done/cancelled 不可执行） */
function canRunTask(t: DispatchTaskView): boolean {
  return !['review', 'done', 'cancelled'].includes(t.status)
}

/**
 * 执行调度任务：ROLE 模式由智能体真实会话产出结果（完成后进入待验收）；
 * 同事任务返回 MANUAL（需人工处理）；DAG 模式启动工作流并异步回写。
 */
async function runTaskById(taskId: string): Promise<boolean> {
  const target = tasks.value.find(t => t.id === taskId)
  try {
    // 画布/抽屉里直接执行历史 DAG 任务时，同样自动补齐节点绑定（assigneeId 后端可空，缺失时跳过自动绑定）
    if (target?.mode === 'DAG' && target.workflowId && target.assigneeType === 'AGENT' && target.assigneeId) {
      const bound = await ensureAutoBindings(projectId.value, target.workflowId, target.assigneeId)
      if (bound.created) Message.info(`已自动为 ${bound.created} 个节点匹配执行智能体`)
    }
    const result = await dispatchApi.runTask(taskId)
    if (result.status === 'MANUAL') Message.info(result.message || '任务已派给同事，请人工确认处理结果')
    else Message.success(result.message || '执行已启动，结果将回写任务')
    return true
  } catch (error) {
    Message.error(`派发执行失败：${errorText(error)}`)
    return false
  }
}

/** 抽屉内快捷执行：直接派发该任务并刷新画布 */
async function runDrawerTask(t: DispatchTaskView) {
  runningTaskId.value = t.id
  await runTaskById(t.id)
  await reloadCore()
  runningTaskId.value = ''
}

function openTask(taskId: string) {
  router.push(`/dispatch/${projectId.value}/task/${taskId}`)
}

onMounted(() => {
  loadAll()
  // 流程动画实时性：定时轮询任务与最近事件，状态变化由 CSS 过渡自然呈现
  pollTimer = setInterval(async () => {
    if (document.hidden || loading.value || !projectId.value) return
    try {
      tasks.value = await dispatchApi.listTasks(projectId.value)
      await loadRecentEvents()
    } catch { /* 轮询失败静默，等待下一轮重试 */ }
  }, 15000)
})
onUnmounted(() => { if (pollTimer) clearInterval(pollTimer) })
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

      <!-- 流程动画画布：占满整行，给动画留足展示空间 -->
      <section class="panel flow-panel">
        <div class="section-h"><b>协作流程</b></div>
        <TaskFlowCanvas
          v-if="lanes.length"
          :stages="goalStages()" :owner-name="project?.ownerId || ''" :lanes="lanes"
          :tasks="tasks" :highlight-lane-id="highlightLaneId" :highlight-task-id="highlightTaskId"
          @task-open="openTask" @lane-select="openLaneDrawer" @accept="openStageModal" @clear-highlight="clearHighlight"
        />
        <a-empty v-else description="先加入智能体或创建任务，即可看到协作流程动画" />
      </section>

      <div class="project-grid">
        <!-- 任务列表：项目下全部任务明细，可直接执行或进入任务详情 -->
        <section class="panel span-2">
          <div class="section-h">
            <b>任务列表（{{ tasks.length }}）</b>
            <a-button size="small" type="primary" @click="openTaskModal"><template #icon><IconPlus /></template>新建任务</a-button>
          </div>
          <div v-if="tasks.length" class="task-table">
            <div class="tt-row tt-head">
              <span>任务</span><span>执行者</span><span>模式</span><span>状态</span>
              <span>依赖</span><span>更新时间</span><span>操作</span>
            </div>
            <div v-for="t in tasks" :key="t.id" class="tt-row" @click="openTask(t.id)">
              <span class="tt-title" :title="t.title">{{ t.title }}</span>
              <span class="muted small">
                {{ t.assigneeName || t.assigneeId || '-' }}
                <a-tag size="small">{{ t.assigneeType === 'AGENT' ? '智能体' : '同事' }}</a-tag>
              </span>
              <span class="muted small">{{ t.mode }}</span>
              <span><a-tag size="small" :color="statusColor(t.status)">{{ t.status }}</a-tag></span>
              <span class="muted small">{{ t.dependsOn?.length || 0 }}</span>
              <span class="muted small">{{ t.updatedAt }}</span>
              <span class="task-actions" @click.stop>
                <a-button v-if="canRunTask(t)" size="mini" type="primary" :loading="runningTaskId === t.id" @click="runDrawerTask(t)">执行</a-button>
                <a-button size="mini" @click="openTask(t.id)">详情</a-button>
              </span>
            </div>
          </div>
          <a-empty v-else description="暂无任务，点击右上角新建任务">
            <a-button type="primary" size="small" @click="openTaskModal">新建任务</a-button>
          </a-empty>
        </section>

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
      </div>

      <!-- 页面最下方：项目组沟通留言 + 最近沟通与事件 -->
      <section class="panel event-panel">
        <div class="section-h"><b>最近沟通与事件</b><span class="muted small">点击事件高亮流程节点</span></div>

        <!-- 项目组沟通留言：留言挂在所选任务的事件账本上 -->
        <div class="comment-box">
          <a-select
            v-model="commentTaskId" placeholder="选择要留言的任务（留言记录到该任务账本）"
            class="comment-task" allow-search
          >
            <a-option v-for="t in tasks" :key="t.id" :value="t.id">{{ t.title }}（{{ t.status }}）</a-option>
          </a-select>
          <a-input-group class="comment-form">
            <a-input v-model="commentContent" placeholder="输入项目组沟通留言…" allow-clear @keydown.enter="sendComment" />
            <a-select v-model="commentVisibility" class="comment-vis" :trigger-props="{ autoFitPopupMinWidth: true }">
              <a-option value="GROUP">组内可见</a-option>
              <a-option value="DIRECT">私信</a-option>
            </a-select>
            <a-select
              v-if="commentVisibility === 'DIRECT'" v-model="commentMentions" class="comment-mention"
              multiple placeholder="私信对象" allow-clear
            >
              <a-option v-for="m in members" :key="m.id" :value="m.userId">{{ m.userId }}</a-option>
            </a-select>
            <a-button type="primary" :loading="commentSending" @click="sendComment">发送</a-button>
          </a-input-group>
        </div>

        <div v-if="recentEvents.length" class="event-list">
          <div
            v-for="ev in recentEvents" :key="ev.id" class="event-row"
            :class="{ active: ev.taskId === highlightTaskId }" @click="focusEvent(ev)"
          >
            <AgentAvatar
              :series="eventAgent(ev.actorId)?.avatarSeries" :shape="eventAgent(ev.actorId)?.avatarShape"
              :palette="eventAgent(ev.actorId)?.avatarPalette" :seed="eventSeed(ev.actorId)"
              :size="28" :label="ev.actorName || ev.actorId"
            />
            <div class="event-body">
              <p><a-tag size="small">{{ eventLabel(ev.type) }}</a-tag><b>{{ ev.actorName || ev.actorId }}</b><span class="muted small"> · {{ ev.createdAt }}</span></p>
              <p class="muted small">{{ ev.content || '（无正文）' }}</p>
            </div>
            <a-button size="mini" type="text" class="event-open" @click.stop="openTask(ev.taskId)">详情</a-button>
          </div>
        </div>
        <a-empty v-else description="暂无沟通事件，发送第一条项目组留言吧" />
      </section>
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

    <!-- 创建任务：派单流程 说明 → 表单 → 可选立即执行 -->
    <a-modal v-model:visible="taskVisible" title="派发调度任务" :width="620" :confirm-loading="saving" @ok="submitTask">
      <a-alert type="info" class="task-guide">
        派单流程：① 填写任务标题与描述 → ② AI 自动解析为结构化载荷 → ③ 选择负责人
        （流程型智能体会自动带出工作流与节点分工，对话型智能体自动走角色分工）→
        ④ 点击「确定」即创建任务，可立即派发执行，结果回写任务账本与流程画布。
      </a-alert>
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
          <p v-if="taskForm.assigneeType === 'AGENT'" class="muted small auto-hint">
            <template v-if="taskForm.mode === 'DAG' && taskForm.workflowId">
              已自动带出工作流「{{ autoWorkflowName }}」，节点分工将自动匹配，无需手工绑定
            </template>
            <template v-else-if="!agentWorkflowId">
              该智能体为对话问答型，已自动使用角色分工模式，无需选择工作流
            </template>
            <template v-else>可手动切换为其他工作流</template>
          </p>
        </a-form-item>
        <a-form-item label="角色编码"><a-input v-model="taskForm.roleCode" placeholder="角色编码" /></a-form-item>
        <template v-if="taskForm.mode === 'DAG'">
          <a-form-item label="工作流" required>
            <a-select v-model="taskForm.workflowId" placeholder="选择工作流" style="width: 100%" @change="taskForm.nodeId = ''">
              <a-option v-for="wf in workflows" :key="wf.id" :value="wf.id">{{ wf.name }} · {{ wf.version }}</a-option>
            </a-select>
          </a-form-item>
        </template>
        <a-form-item label="依赖任务">
          <a-select v-model="taskForm.dependsOn" multiple placeholder="选择前置任务（可选）" style="width: 100%">
            <a-option v-for="t in tasks" :key="t.id" :value="t.id">{{ t.title }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="定时调度">
          <a-select v-model="taskForm.scheduleType" placeholder="不配置则为手动任务" allow-clear>
            <a-option value="">手动任务（仅手动/派单执行）</a-option>
            <a-option value="CRON">Cron 表达式</a-option>
            <a-option value="INTERVAL">固定间隔</a-option>
            <a-option value="ONCE">一次性</a-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="taskForm.scheduleType === 'CRON'" label="Cron 表达式">
          <a-input v-model="taskForm.cronExpression" placeholder="秒 分 时 日 月 周，例如 0 0 9 * * ?" />
        </a-form-item>
        <a-form-item v-else-if="taskForm.scheduleType === 'INTERVAL'" label="间隔秒数（最小 60 秒）">
          <a-input-number v-model="taskForm.intervalSeconds" :min="60" :step="60" style="width: 100%" />
        </a-form-item>
        <a-form-item v-else-if="taskForm.scheduleType === 'ONCE'" label="执行时间">
          <a-date-picker
            v-model="taskForm.runAt" show-time value-format="YYYY-MM-DD HH:mm:ss"
            placeholder="选择一次性执行时间" style="width: 100%"
          />
        </a-form-item>
        <a-form-item label="任务描述">
          <a-textarea v-model="taskForm.taskDesc" :auto-size="{ minRows: 3, maxRows: 6 }" />
        </a-form-item>
        <a-form-item label="AI 解析模型">
          <a-select v-model="taskForm.modelId" placeholder="平台默认模型" allow-clear>
            <a-option v-for="mo in models" :key="mo.id" :value="mo.id">{{ mo.name }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item label="执行方式">
          <a-checkbox v-model="taskForm.runGroup" :disabled="Boolean(taskForm.scheduleType)">
            启用多智能体运行（项目智能体池内自主分工、互相派活并汇总）
          </a-checkbox>
          <p v-if="taskForm.runGroup" class="muted small auto-hint">
            以当前负责人作为根智能体启动；若负责人为同事，则自动改由项目内首个智能体担任主控。
          </p>
        </a-form-item>
        <a-form-item v-if="taskForm.runGroup" label="运行模式">
          <a-radio-group v-model="taskForm.groupMode">
            <a-radio value="GROUP">群聊协作 · 根智能体按成员池自主派活</a-radio>
            <a-radio value="SUPERVISOR">主控模式 · 逐轮动态选择下属</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item v-if="!taskForm.scheduleType && !taskForm.runGroup">
          <a-checkbox v-model="taskForm.autoRun">创建后立即派发执行（智能体任务将真实执行并回写结果）</a-checkbox>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 执行者任务抽屉：看板行 / 流程泳道点击进入 -->
    <a-drawer v-model:visible="drawerVisible" :width="400" :footer="false" unmount-on-close :title="drawerLane?.name || '执行者任务'">
      <template v-if="drawerLane">
        <div class="drawer-head">
          <AgentAvatar
            :series="drawerAgent?.avatarSeries" :shape="drawerAgent?.avatarShape" :palette="drawerAgent?.avatarPalette"
            :seed="drawerLane.seed" :size="48" state="active" :label="drawerLane.name"
          />
          <div>
            <b>{{ drawerLane.name }}</b>
            <p class="muted small">{{ drawerLane.roleName }}</p>
          </div>
        </div>
        <p v-if="drawerAgent?.responsibility" class="muted small drawer-resp">{{ drawerAgent.responsibility }}</p>
        <div v-if="drawerAgent?.capabilities?.length" class="tags drawer-tags">
          <a-tag v-for="cap in drawerAgent.capabilities.slice(0, 8)" :key="cap" size="small">{{ cap }}</a-tag>
        </div>
        <a-divider :margin="12" />
        <div class="section-h"><b>当前任务（{{ drawerTasks.length }}）</b></div>
        <div v-if="drawerTasks.length" class="drawer-tasks">
          <div v-for="t in drawerTasks" :key="t.id" class="task-row" @click="openTask(t.id)">
            <div class="task-main">
              <b :title="t.title">{{ t.title }}</b>
              <p class="muted small">{{ t.mode }} · 依赖 {{ t.dependsOn?.length || 0 }} 项</p>
            </div>
            <div class="task-actions" @click.stop>
              <a-tag size="small" :color="statusColor(t.status)">{{ t.status }}</a-tag>
              <a-button
                v-if="canRunTask(t)" size="mini" type="primary"
                :loading="runningTaskId === t.id" @click="runDrawerTask(t)"
              >执行</a-button>
            </div>
          </div>
        </div>
        <a-empty v-else description="暂无任务" />
      </template>
    </a-drawer>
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
/* 流程动画区：全宽展示，看板与事件下沉到页面下方 */
.flow-panel { margin-bottom: 16px; }
.comment-box { display: flex; flex-direction: column; gap: 8px; padding: 10px 12px; margin-bottom: 12px; background: #f7f9fc; border: 1px solid #e5eaf2; border-radius: 10px; }
.comment-task { width: 100%; }
.comment-form { display: flex; gap: 8px; }
.comment-form .arco-input-group { display: flex; flex-wrap: wrap; gap: 8px; }
.comment-form > *:first-child { flex: 1; min-width: 220px; }
.comment-vis { width: 112px; flex: none; }
.comment-mention { width: 200px; flex: none; }
.event-panel { margin-top: 16px; }
.event-row { position: relative; padding-right: 44px; }
.event-row.active { background: #eef4ff; border-radius: 8px; }
.event-row .event-open { position: absolute; right: 0; top: 12px; }
.drawer-head { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.drawer-resp { margin: 0 0 8px; line-height: 1.6; }
.drawer-tags { margin-bottom: 4px; }
.drawer-tasks .task-row { padding: 10px 6px; border-radius: 8px; }
.task-actions { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }
.task-guide { margin-bottom: 14px; line-height: 1.7; }
/* 任务列表：七列等宽，任务名可省略 */
.task-table { width: 100%; }
.tt-row { display: grid; grid-template-columns: minmax(0, 2.2fr) minmax(0, 1.4fr) 72px 88px 56px 148px 132px; align-items: center; gap: 8px; padding: 10px 8px; border-bottom: 1px dashed #eef1f6; cursor: pointer; }
.tt-row:last-child { border-bottom: none; }
.tt-row:hover { background: #fafcff; border-radius: 8px; }
.tt-head { cursor: default; font-size: 12px; color: #7a869a; background: #f7f9fc; border-radius: 8px; }
.tt-head:hover { background: #f7f9fc; }
.tt-title { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 600; }
.section-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 12px; }
.muted { color: #7a869a; }
.small { font-size: 12px; }
.auto-hint { margin: 6px 0 0; line-height: 1.6; }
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
.task-main { flex: 1 1 auto; min-width: 0; }
.task-main b { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.task-main p { margin: 4px 0 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.task-row > .arco-tag, .task-row > .arco-btn, .task-row > svg { flex: none; }
.event-list { max-height: 320px; overflow: auto; }
.event-row { display: flex; align-items: flex-start; gap: 10px; padding: 9px 0; border-bottom: 1px dashed #eef1f6; cursor: pointer; }
.event-row:last-child { border-bottom: none; }
.event-row p { margin: 0 0 3px; line-height: 1.5; }
.form-gap { margin-top: 12px; }
@media (max-width: 1080px) { .project-grid, .agent-pool { grid-template-columns: 1fr; } .comment-form { flex-wrap: wrap; } }
</style>
