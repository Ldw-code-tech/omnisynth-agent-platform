<script setup lang="ts">
/**
 * 智能体调度中心 · 任务详情
 * ------------------------------------------------------------------
 * 真实接口：详情 / 委派 / 评论 / 流转 / 验收 / 执行 / 事件快照 + SSE 增量。
 * 页面加载时先拉事件快照，再订阅 SSE，二者按 id 去重合并，避免漏事件或重复。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconArrowLeft, IconRefresh } from '@arco-design/web-vue/es/icon'
import { sseUrl } from '@/api/http'
import { dispatchApi } from '@/api'
import { ensureAutoBindings } from '@/utils/dispatchAutoBind'
import AgentAvatar from '@/components/avatar/AgentAvatar.vue'
import type {
  DispatchEventView, DispatchMemberView, DispatchProjectAgentView, DispatchTaskView
} from '@/types'

const route = useRoute()
const router = useRouter()
const projectId = computed(() => String(route.params.id || ''))
const taskId = computed(() => String(route.params.taskId || ''))

const task = ref<DispatchTaskView | null>(null)
const members = ref<DispatchMemberView[]>([])
const projectAgents = ref<DispatchProjectAgentView[]>([])
const events = ref<DispatchEventView[]>([])
const loading = ref(false)
const saving = ref(false)
const streamAlive = ref(false)
let eventSource: EventSource | null = null

/** 弹窗可见性 */
const acceptVisible = ref(false)
/** 委派表单 */
const delegateForm = reactive({ assigneeType: 'USER' as 'USER' | 'AGENT', assigneeId: '', content: '' })
/** 评论表单：mentions 仅展示，不会触发真实委派 */
const commentForm = reactive({ content: '', visibility: 'GROUP' as 'GROUP' | 'DIRECT', mentions: '' })
/** 流转表单 */
const transitionForm = reactive({ status: '', opinion: '' })
/** 验收表单 */
const acceptForm = reactive({ evidence: '', opinion: '' })

function errorText(reason: unknown): string {
  return reason instanceof Error ? reason.message : String(reason || '未知错误')
}

/** 后端定义的状态机：只展示当前状态允许流转到的目标 */
const nextStatuses = computed(() => {
  const allowed: Record<string, string[]> = {
    backlog: ['active', 'cancelled'],
    active: ['review', 'blocked', 'cancelled'],
    review: ['done', 'active', 'blocked'],
    blocked: ['active', 'cancelled'],
    done: ['active'],
    cancelled: ['active']
  }
  return allowed[task.value?.status || ''] || []
})

const assigneeOptions = computed(() => delegateForm.assigneeType === 'USER'
  ? members.value.map(m => ({ value: m.userId, label: m.userId }))
  : projectAgents.value.map(a => ({ value: a.agentId, label: `${a.agentName} · ${a.roleName}` }))
)

/** JSON 字符串美化展示，解析失败时原样返回 */
function prettyJson(raw: string | null): string {
  if (!raw) return '{}'
  try { return JSON.stringify(JSON.parse(raw), null, 2) } catch { return raw }
}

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

/** 事件按 id 去重并按时间升序，SSE 增量可直接合并 */
function mergeEvent(incoming: DispatchEventView) {
  if (!incoming?.id || events.value.some(e => e.id === incoming.id)) return
  events.value = [...events.value, incoming].sort((a, b) => String(a.createdAt).localeCompare(String(b.createdAt)))
}

/** 首屏：任务、成员、智能体池、事件快照四路并发 */
async function loadAll() {
  if (!taskId.value) return
  loading.value = true
  const [t, m, a, e] = await Promise.allSettled([
    dispatchApi.getTask(taskId.value),
    dispatchApi.listMembers(projectId.value),
    dispatchApi.listProjectAgents(projectId.value),
    dispatchApi.events(taskId.value)
  ])
  if (t.status === 'fulfilled') task.value = t.value
  else Message.error(`任务详情加载失败：${errorText(t.reason)}`)
  if (m.status === 'fulfilled') members.value = m.value || []
  if (a.status === 'fulfilled') projectAgents.value = a.value || []
  if (e.status === 'fulfilled') events.value = (e.value || []).slice().sort((x, y) => String(x.createdAt).localeCompare(String(y.createdAt)))
  else Message.error(`事件快照加载失败：${errorText(e.reason)}`)
  loading.value = false
  connectStream()
}

/** 订阅 SSE：先建立连接再以快照兜底，未命名/命名事件都处理 */
function connectStream() {
  disconnectStream()
  const url = sseUrl(`/v1/dispatch/tasks/${encodeURIComponent(taskId.value)}/events/stream`)
  const source = new EventSource(url)
  const onEvent = (raw: MessageEvent<string>) => {
    if (!raw.data) return
    try { mergeEvent(JSON.parse(raw.data) as DispatchEventView) } catch { /* 忽略非 JSON 心跳 */ }
  }
  source.onmessage = onEvent
  for (const type of ['CREATE', 'COMMENT', 'DELEGATE', 'STATE', 'ACCEPT', 'RUN', 'MESSAGE']) {
    source.addEventListener(type, onEvent as EventListener)
  }
  source.onopen = () => { streamAlive.value = true }
  source.onerror = () => {
    streamAlive.value = false
    source.close()
    if (eventSource === source) eventSource = null
    Message.warning('事件流连接中断，可点击刷新重新拉取快照')
  }
  eventSource = source
}

function disconnectStream() {
  if (eventSource) { eventSource.close(); eventSource = null }
  streamAlive.value = false
}

/** 操作后并发刷新任务详情和事件快照 */
async function refreshTask() {
  const [t, e] = await Promise.allSettled([
    dispatchApi.getTask(taskId.value),
    dispatchApi.events(taskId.value)
  ])
  if (t.status === 'fulfilled') task.value = t.value
  if (e.status === 'fulfilled') {
    events.value = (e.value || []).slice().sort((x, y) => String(x.createdAt).localeCompare(String(y.createdAt)))
  }
}

async function submitDelegate() {
  if (!delegateForm.assigneeId) { Message.warning('请选择新负责人'); return }
  saving.value = true
  try {
    await dispatchApi.delegate(taskId.value, {
      assigneeType: delegateForm.assigneeType,
      assigneeId: delegateForm.assigneeId,
      content: delegateForm.content.trim()
    })
    Message.success('任务已委派')
    delegateForm.content = ''
    await refreshTask()
  } catch (error) {
    Message.error(`委派失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function submitComment() {
  if (!commentForm.content.trim()) { Message.warning('评论内容不能为空'); return }
  const mentions = commentForm.mentions.split(/[,，\s]+/).map(s => s.trim()).filter(Boolean)
  saving.value = true
  try {
    await dispatchApi.comment(taskId.value, {
      content: commentForm.content.trim(),
      visibility: commentForm.visibility,
      mentions
    })
    Message.success('评论已发送')
    commentForm.content = ''
    await refreshTask()
  } catch (error) {
    Message.error(`评论发送失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function submitTransition() {
  if (!transitionForm.status) { Message.warning('请选择目标状态'); return }
  saving.value = true
  try {
    await dispatchApi.transition(taskId.value, {
      status: transitionForm.status,
      opinion: transitionForm.opinion.trim()
    })
    Message.success('状态已流转')
    transitionForm.status = ''
    transitionForm.opinion = ''
    await refreshTask()
  } catch (error) {
    Message.error(`流转失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function submitAccept() {
  if (!acceptForm.evidence.trim()) { Message.warning('验收必须提交证据'); return }
  saving.value = true
  try {
    await dispatchApi.acceptTask(taskId.value, {
      evidence: acceptForm.evidence.trim(),
      opinion: acceptForm.opinion.trim()
    })
    Message.success('任务验收通过')
    acceptVisible.value = false
    await refreshTask()
  } catch (error) {
    Message.error(`验收失败：${errorText(error)}`)
  } finally { saving.value = false }
}

async function runTask() {
  saving.value = true
  try {
    // DAG 任务：绑定为空时按工作流节点自动匹配负责人智能体，避免执行被“必须绑定节点”拦住（assigneeId 后端可空，缺失时跳过自动绑定）
    const assigneeId = task.value?.assigneeId
    if (task.value?.mode === 'DAG' && task.value.workflowId && task.value.assigneeType === 'AGENT' && assigneeId) {
      const bound = await ensureAutoBindings(projectId.value, task.value.workflowId, assigneeId)
      if (bound.created) Message.info(`已自动为 ${bound.created} 个节点匹配执行智能体`)
    }
    const result = await dispatchApi.runTask(taskId.value)
    Message.success(`执行已启动：${result.status}${result.message ? ' · ' + result.message : ''}`)
    await refreshTask()
  } catch (error) {
    Message.error(`执行失败：${errorText(error)}`)
  } finally { saving.value = false }
}

function openBinding() {
  if (!task.value?.workflowId) { Message.warning('该任务未绑定工作流'); return }
  router.push({
    path: `/dispatch/${projectId.value}/workflow/${task.value.workflowId}`,
    query: { dispatchTaskId: taskId.value, projectId: projectId.value, workflowId: task.value.workflowId }
  })
}

onMounted(loadAll)
onBeforeUnmount(disconnectStream)
</script>

<template>
  <div class="dispatch-task page">
    <header class="page-head">
      <div>
        <h1>{{ task?.title || '任务详情' }}</h1>
        <p class="muted">
          <a-tag size="small" :color="statusColor(task?.status || '')">{{ task?.status || '-' }}</a-tag>
          <span class="small"> {{ task?.mode }} · {{ task?.assigneeType }} · {{ task?.assigneeName || task?.assigneeId }}</span>
        </p>
      </div>
      <div class="head-actions">
        <a-button size="small" @click="router.push(`/dispatch/${projectId}`)"><template #icon><IconArrowLeft /></template>返回项目台</a-button>
        <span class="stream-hint small" :class="{ alive: streamAlive }">{{ streamAlive ? '事件流已连接' : '事件流未连接' }}</span>
        <a-button size="small" @click="loadAll"><template #icon><IconRefresh /></template>刷新</a-button>
        <a-button v-if="task?.workflowId" size="small" @click="openBinding">节点绑定</a-button>
        <a-button type="primary" size="small" :loading="saving" @click="runTask">执行任务</a-button>
      </div>
    </header>

    <a-spin :loading="loading" style="width: 100%">
      <div class="task-layout">
        <div class="task-left">
          <section class="panel">
            <div class="section-h"><b>任务信息</b><span class="muted small">{{ task?.id }}</span></div>
            <div class="meta-grid">
              <div><span class="muted small">角色编码</span><b>{{ task?.roleCode || '-' }}</b></div>
              <div><span class="muted small">工作流</span><b>{{ task?.workflowId || '-' }}</b></div>
              <div><span class="muted small">节点</span><b>{{ task?.nodeId || '-' }}</b></div>
              <div><span class="muted small">执行 ID</span><b>{{ task?.executionId || '-' }}</b></div>
              <div><span class="muted small">创建人</span><b>{{ task?.createdBy || '-' }}</b></div>
              <div><span class="muted small">更新时间</span><b>{{ task?.updatedAt || '-' }}</b></div>
            </div>
            <div v-if="task?.dependsOn?.length" class="deps">
              <span class="muted small">前置任务：</span>
              <a-tag v-for="d in task.dependsOn" :key="d" size="small" color="blue">{{ d }}</a-tag>
            </div>
            <div v-if="task?.acceptJson" class="json-block"><span class="muted small">验收记录</span><pre>{{ prettyJson(task.acceptJson) }}</pre></div>
          </section>

          <section class="panel">
            <div class="section-h"><b>委派 / 流转</b></div>
            <div class="action-grid">
              <div class="action-card">
                <b>派发给同事或智能体</b>
                <a-radio-group v-model="delegateForm.assigneeType" size="small">
                  <a-radio value="USER">同事</a-radio>
                  <a-radio value="AGENT">智能体</a-radio>
                </a-radio-group>
                <a-select v-model="delegateForm.assigneeId" placeholder="选择新负责人" size="small">
                  <a-option v-for="opt in assigneeOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</a-option>
                </a-select>
                <a-input v-model="delegateForm.content" placeholder="委派说明（可选）" size="small" />
                <a-button type="primary" size="small" :loading="saving" @click="submitDelegate">确认委派</a-button>
              </div>
              <div class="action-card">
                <b>任务状态流转</b>
                <a-select v-model="transitionForm.status" placeholder="选择目标状态" size="small">
                  <a-option v-for="s in nextStatuses" :key="s" :value="s">{{ s }}</a-option>
                </a-select>
                <a-input v-model="transitionForm.opinion" placeholder="流转意见（可选）" size="small" />
                <a-button size="small" :loading="saving" @click="submitTransition">确认流转</a-button>
                <a-button v-if="task?.status === 'review'" size="small" type="primary" status="success" @click="acceptVisible = true">验收通过</a-button>
              </div>
            </div>
          </section>

          <section class="panel">
            <div class="section-h"><b>沟通评论</b><span class="muted small">@ 仅作展示，不触发真实委派</span></div>
            <a-textarea v-model="commentForm.content" placeholder="写下沟通内容，支持 @同事姓名" :auto-size="{ minRows: 3, maxRows: 6 }" />
            <div class="comment-bar">
              <a-select v-model="commentForm.visibility" size="small" style="width: 140px">
                <a-option value="GROUP">项目组可见</a-option>
                <a-option value="DIRECT">定向可见</a-option>
              </a-select>
              <a-input v-model="commentForm.mentions" placeholder="提及人（逗号分隔，仅展示）" size="small" style="flex: 1" />
              <a-button type="primary" size="small" :loading="saving" @click="submitComment">发送</a-button>
            </div>
          </section>
        </div>

        <!-- 事件时间线：所有头像统一使用 AgentAvatar -->
        <section class="panel timeline-panel">
          <div class="section-h"><b>任务时间线</b><span class="muted small">{{ events.length }} 条 · SSE 实时增量</span></div>
          <div v-if="events.length" class="timeline">
            <div v-for="ev in events" :key="ev.id" class="timeline-item">
              <AgentAvatar
                :series="eventAgent(ev.actorId)?.avatarSeries" :shape="eventAgent(ev.actorId)?.avatarShape"
                :palette="eventAgent(ev.actorId)?.avatarPalette" :seed="eventSeed(ev.actorId)"
                :size="32" :label="ev.actorName || ev.actorId"
              />
              <div class="timeline-body">
                <p class="tl-head">
                  <a-tag size="small">{{ eventLabel(ev.type) }}</a-tag>
                  <b>{{ ev.actorName || ev.actorId }}</b>
                  <span class="muted small">{{ ev.createdAt }}</span>
                </p>
                <p class="tl-content">{{ ev.content || '（无正文）' }}</p>
                <p v-if="ev.visibility === 'DIRECT'" class="muted small">定向可见</p>
              </div>
            </div>
          </div>
          <a-empty v-else description="暂无事件" />
        </section>
      </div>
    </a-spin>

    <a-modal v-model:visible="acceptVisible" title="任务验收" :confirm-loading="saving" @ok="submitAccept">
      <a-form layout="vertical" :model="acceptForm">
        <a-form-item label="验收证据" required><a-textarea v-model="acceptForm.evidence" placeholder="填写可核验的证据" /></a-form-item>
        <a-form-item label="验收意见"><a-textarea v-model="acceptForm.opinion" :auto-size="{ minRows: 2, maxRows: 3 }" /></a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<style scoped>
.page { padding: 20px 26px; background: #f7f9fc; min-height: 100%; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 16px; }
.page-head h1 { margin: 4px 0; font-size: 22px; }
.page-head p { margin: 0; }
.head-actions { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; justify-content: flex-end; }
.stream-hint { color: #9aa4b2; }
.stream-hint.alive { color: #52a838; }
.panel { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px rgba(31,56,88,.04); margin-bottom: 16px; }
.section-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 12px; }
.task-layout { display: grid; grid-template-columns: minmax(0, 1.6fr) minmax(300px, 1fr); gap: 16px; align-items: start; }
.meta-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.meta-grid > div { display: flex; flex-direction: column; gap: 3px; min-width: 0; word-break: break-all; }
.deps { margin-top: 14px; }
.json-block { margin-top: 14px; }
.json-block pre { margin: 6px 0 0; padding: 10px; background: #f8fafc; border: 1px solid #eef1f6; border-radius: 8px; font-size: 12px; white-space: pre-wrap; word-break: break-all; }
.action-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.action-card { display: flex; flex-direction: column; gap: 8px; padding: 12px; border: 1px solid #eef1f6; border-radius: 10px; }
.action-card > b { font-size: 13px; }
.comment-bar { display: flex; gap: 8px; margin-top: 10px; }
.timeline-panel { position: sticky; top: 12px; max-height: calc(100vh - 40px); overflow: auto; }
.timeline { display: flex; flex-direction: column; }
.timeline-item { display: flex; gap: 10px; padding: 10px 0; border-bottom: 1px dashed #eef1f6; }
.timeline-item:last-child { border-bottom: none; }
.timeline-body { flex: 1; min-width: 0; }
.tl-head { display: flex; align-items: center; gap: 6px; margin: 0 0 5px; }
.tl-content { margin: 0; font-size: 13px; line-height: 1.6; white-space: pre-wrap; word-break: break-word; }
.muted { color: #7a869a; }
.small { font-size: 12px; }
@media (max-width: 1080px) { .task-layout, .action-grid, .meta-grid { grid-template-columns: 1fr; } }
</style>
