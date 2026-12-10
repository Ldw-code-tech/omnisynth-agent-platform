<script setup lang="ts">
/**
 * 智能体调度中心 · DAG 节点绑定
 * ------------------------------------------------------------------
 * 复用平台现有工作流画布（Vue Flow）只读展示工作流，不重写工作流引擎。
 * URL 带 dispatchTaskId / projectId / workflowId 三个参数，便于从任务详情返回。
 */
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Message } from '@arco-design/web-vue'
import { IconArrowLeft, IconRefresh } from '@arco-design/web-vue/es/icon'
import { Handle, MarkerType, Position, VueFlow, useVueFlow } from '@vue-flow/core'
import type { NodeMouseEvent } from '@vue-flow/core'
import { Background } from '@vue-flow/background'
import { Controls } from '@vue-flow/controls'
import { MiniMap } from '@vue-flow/minimap'
import { api, dispatchApi } from '@/api'
import AgentAvatar from '@/components/avatar/AgentAvatar.vue'
import type { DispatchNodeBindingItem, DispatchProjectAgentView, DispatchTaskView, Workflow } from '@/types'

const route = useRoute()
const router = useRouter()
const projectId = computed(() => String(route.params.id || route.query.projectId || ''))
const workflowId = computed(() => String(route.params.workflowId || route.query.workflowId || ''))
const dispatchTaskId = computed(() => String(route.query.dispatchTaskId || ''))

/** 只读画布数据结构：避免深层泛型实例化，同时保留 Vue Flow 所需字段 */
type CanvasNode = { id: string; type: string; position: { x: number; y: number }; data: Record<string, unknown> }
type CanvasEdge = {
  id: string; source: string; target: string; type: string; label?: string
  markerEnd?: MarkerType; style?: Record<string, string>
}

const workflow = ref<Workflow | null>(null)
const projectAgents = ref<DispatchProjectAgentView[]>([])
const dispatchTask = ref<DispatchTaskView | null>(null)
const nodes = ref<CanvasNode[]>([])
const edges = ref<CanvasEdge[]>([])
const bindings = ref<DispatchNodeBindingItem[]>([])
const selectedNodeId = ref('')
const loading = ref(false)
const saving = ref(false)
const { fitView } = useVueFlow()

/** 当前节点的编辑表单 */
const form = ref({ agentId: '', roleCode: '', inputMap: '{}', outputMap: '{}' })

function errorText(reason: unknown): string {
  return reason instanceof Error ? reason.message : String(reason || '未知错误')
}

/** 当前选中节点对应的绑定项（不存在时返回 null） */
const selectedBinding = computed(() => bindings.value.find(b => b.nodeId === selectedNodeId.value) || null)
/** 节点下拉：直接使用工作流画布里的节点 */
const nodeOptions = computed(() => nodes.value.map(n => ({
  value: String(n.id),
  label: String((n.data as Record<string, unknown> | undefined)?.label || n.id)
})))
/** 首选执行智能体：优先调度任务负责人，其次项目池第一个 */
const preferredAgentId = computed(() => {
  const t = dispatchTask.value
  if (t?.assigneeType === 'AGENT' && t.assigneeId) return t.assigneeId
  return projectAgents.value[0]?.agentId || ''
})

/** 并发加载工作流详情、项目智能体池、已有绑定以及（可选）调度任务 */
async function loadAll() {
  if (!projectId.value || !workflowId.value) { Message.error('缺少项目 ID 或工作流 ID'); return }
  loading.value = true
  const requests: Promise<unknown>[] = [
    api.getWorkflow(workflowId.value).then(v => { workflow.value = v || null }),
    dispatchApi.listProjectAgents(projectId.value).then(v => { projectAgents.value = v || [] }),
    dispatchApi.getNodeBindings(projectId.value, workflowId.value).then(v => {
      bindings.value = (v || []).map(b => ({
        nodeId: b.nodeId, agentId: b.agentId, roleCode: b.roleCode || '',
        inputMap: b.inputMap || {}, outputMap: b.outputMap || {}
      }))
    })
  ]
  if (dispatchTaskId.value) {
    requests.push(dispatchApi.getTask(dispatchTaskId.value).then(v => { dispatchTask.value = v }))
  }
  const results = await Promise.allSettled(requests)
  results.forEach((r, i) => {
    if (r.status === 'rejected') Message.error(`第 ${i + 1} 项数据加载失败：${errorText(r.reason)}`)
  })

  const wf = workflow.value
  if (!wf) {
    Message.error('未找到该工作流，请确认工作流 ID')
    loading.value = false
    return
  }
  // 仅做只读画布展示：节点统一为 default 类型，原始类型放在 data 里展示
  nodes.value = (wf.nodes || []).map(n => ({
    id: n.id,
    type: 'default',
    position: { x: n.x ?? 0, y: n.y ?? 0 },
    data: { label: n.label || n.id, nodeType: n.type }
  }))
  edges.value = (wf.edges || []).map(e => ({
    id: e.id, source: e.source, target: e.target, type: 'smoothstep', label: e.label || '',
    markerEnd: MarkerType.ArrowClosed, style: { stroke: '#c9cdd4' }
  }))
  // 绑定为空时按节点自动带出首选智能体，省去逐个手工配置；用户确认后保存即可生效
  if (!bindings.value.length && nodes.value.length && preferredAgentId.value) {
    bindings.value = nodes.value.map(n => ({
      nodeId: String(n.id),
      agentId: preferredAgentId.value,
      roleCode: '',
      inputMap: {},
      outputMap: {}
    }))
    Message.info(`已自动为 ${nodes.value.length} 个节点带出执行智能体，确认后点击「保存节点绑定」`)
  }
  selectedNodeId.value = nodes.value[0]?.id ? String(nodes.value[0].id) : ''
  syncFormFromBinding()
  loading.value = false
  await nextTick()
  setTimeout(() => { void fitView({ padding: 0.2 }) }, 80)
}

/** 点击画布节点后回填该节点的绑定表单 */
function onNodeClick(event: NodeMouseEvent) {
  selectedNodeId.value = String(event.node.id)
  syncFormFromBinding()
}

function syncFormFromBinding() {
  const current = selectedBinding.value
  form.value = current
    ? {
      agentId: current.agentId,
      roleCode: current.roleCode,
      inputMap: JSON.stringify(current.inputMap || {}, null, 2),
      outputMap: JSON.stringify(current.outputMap || {}, null, 2)
    }
    : { agentId: preferredAgentId.value, roleCode: '', inputMap: '{}', outputMap: '{}' }
}

/** 编辑区内容写入本地 binding 列表（还未保存） */
function upsertBinding() {
  if (!selectedNodeId.value) { Message.warning('请先选择工作流节点'); return }
  if (!form.value.agentId) { Message.warning('请选择承担该节点的智能体'); return }
  let inputMap: Record<string, unknown>
  let outputMap: Record<string, unknown>
  try {
    inputMap = JSON.parse(form.value.inputMap || '{}') as Record<string, unknown>
    outputMap = JSON.parse(form.value.outputMap || '{}') as Record<string, unknown>
  } catch {
    Message.error('输入 / 输出映射必须是合法 JSON 对象')
    return
  }
  const item: DispatchNodeBindingItem = {
    nodeId: selectedNodeId.value,
    agentId: form.value.agentId,
    roleCode: form.value.roleCode.trim(),
    inputMap,
    outputMap
  }
  const index = bindings.value.findIndex(b => b.nodeId === item.nodeId)
  if (index >= 0) bindings.value.splice(index, 1, item)
  else bindings.value.push(item)
  Message.success('节点绑定已暂存，点击右上角保存生效')
}

/** 一键按节点匹配：给尚未配置的节点填入当前智能体，保存后生效 */
function autoMatchAll() {
  const agentId = form.value.agentId || preferredAgentId.value
  if (!agentId) { Message.warning('项目尚未选入智能体，无法自动匹配'); return }
  let filled = 0
  for (const n of nodes.value) {
    const nodeId = String(n.id)
    if (bindings.value.some(b => b.nodeId === nodeId)) continue
    bindings.value.push({ nodeId, agentId, roleCode: '', inputMap: {}, outputMap: {} })
    filled++
  }
  if (!filled) { Message.info('所有节点均已配置执行智能体'); return }
  syncFormFromBinding()
  Message.success(`已自动匹配 ${filled} 个节点，点击右上角保存生效`)
}

function removeBinding(nodeId: string) {
  bindings.value = bindings.value.filter(b => b.nodeId !== nodeId)
  if (selectedNodeId.value === nodeId) syncFormFromBinding()
}

/** 整体提交节点绑定：与后端 SaveNodeBindingsRequest 一致 */
async function saveBindings() {
  saving.value = true
  try {
    await dispatchApi.saveNodeBindings(projectId.value, workflowId.value, bindings.value)
    Message.success('节点绑定已保存')
  } catch (error) {
    Message.error(`保存失败：${errorText(error)}`)
  } finally { saving.value = false }
}

function nodeLabel(nodeId: string): string {
  return String((nodes.value.find(n => String(n.id) === nodeId)?.data as Record<string, unknown> | undefined)?.label || nodeId)
}
function agentOf(agentId: string) {
  return projectAgents.value.find(a => a.agentId === agentId)
}

onMounted(loadAll)
</script>

<template>
  <div class="dispatch-bind page">
    <header class="page-head">
      <div>
        <h1>工作流节点绑定</h1>
        <p class="muted small">
          项目 {{ projectId }} · 工作流 {{ workflowId }}<template v-if="dispatchTaskId"> · 调度任务 {{ dispatchTaskId }}</template>
        </p>
      </div>
      <div class="head-actions">
        <a-button
          size="small"
          @click="dispatchTaskId ? router.push(`/dispatch/${projectId}/task/${dispatchTaskId}`) : router.push(`/dispatch/${projectId}`)"
        >
          <template #icon><IconArrowLeft /></template>返回{{ dispatchTaskId ? '任务详情' : '项目台' }}
        </a-button>
        <a-button size="small" @click="loadAll"><template #icon><IconRefresh /></template>刷新</a-button>
        <a-button size="small" @click="router.push({ path: `/create/workflows/${workflowId}`, query: { dispatchTaskId, projectId, workflowId } })">
          打开完整编辑器
        </a-button>
        <a-button type="primary" size="small" :loading="saving" @click="saveBindings">保存节点绑定</a-button>
      </div>
    </header>

    <a-spin :loading="loading" style="width: 100%">
      <div v-if="dispatchTask" class="panel task-hint">
        <b>{{ dispatchTask.title }}</b>
        <a-tag size="small" color="blue">{{ dispatchTask.mode }}</a-tag>
        <span class="muted small">节点绑定将影响该任务的工作流执行分工</span>
      </div>

      <div class="bind-layout">
        <!-- 复用现有工作流画布：只读展示，不改写流程引擎 -->
        <section class="panel canvas-panel">
          <div class="section-h"><b>工作流画布</b><span class="muted small">{{ workflow?.name }} · {{ nodes.length }} 个节点</span></div>
          <div class="canvas-wrap">
            <VueFlow
              v-model:nodes="nodes" v-model:edges="edges" class="flow"
              :nodes-draggable="false" :nodes-connectable="false" :edges-updatable="false"
              :delete-key-code="null" :min-zoom="0.2" :max-zoom="2"
              @node-click="onNodeClick"
            >
              <template #node-default="p">
                <div class="wf-node" :class="{ selected: String(p.id) === selectedNodeId }">
                  <Handle type="target" :position="Position.Left" />
                  <div class="node-label">{{ (p.data as Record<string, unknown>).label }}</div>
                  <div class="node-type">{{ (p.data as Record<string, unknown>).nodeType || '节点' }}</div>
                  <Handle type="source" :position="Position.Right" />
                </div>
              </template>
              <Background :gap="18" :size="1" pattern-color="#e5e6eb" />
              <Controls />
              <MiniMap />
            </VueFlow>
          </div>
        </section>

        <div class="bind-right">
          <!-- 节点级绑定编辑 -->
          <section class="panel">
            <div class="section-h"><b>节点分工</b><span class="muted small">已自动预填智能体，点击节点可微调</span></div>
            <a-select v-model="selectedNodeId" placeholder="选择节点" style="width: 100%" @change="syncFormFromBinding">
              <a-option v-for="n in nodeOptions" :key="n.value" :value="n.value">{{ n.label }}</a-option>
            </a-select>
            <div class="form-gap">
              <span class="form-label">承担智能体</span>
              <a-select v-model="form.agentId" placeholder="选择项目智能体" style="width: 100%">
                <a-option v-for="a in projectAgents" :key="a.id" :value="a.agentId">{{ a.agentName }} · {{ a.roleName }}</a-option>
              </a-select>
            </div>
            <div class="form-gap">
              <span class="form-label">角色编码</span>
              <a-input v-model="form.roleCode" placeholder="如：summarizer" />
            </div>
            <div class="form-gap">
              <span class="form-label">输入映射 JSON</span>
              <a-textarea v-model="form.inputMap" :auto-size="{ minRows: 2, maxRows: 4 }" />
            </div>
            <div class="form-gap">
              <span class="form-label">输出映射 JSON</span>
              <a-textarea v-model="form.outputMap" :auto-size="{ minRows: 2, maxRows: 4 }" />
            </div>
            <a-button type="primary" size="small" style="margin-top: 12px" @click="upsertBinding">暂存该节点绑定</a-button>
            <a-button size="small" style="margin-top: 12px; margin-left: 8px" @click="autoMatchAll">按节点自动匹配</a-button>
          </section>

          <!-- 已绑定列表 -->
          <section class="panel">
            <div class="section-h"><b>已配置节点</b><span class="muted small">{{ bindings.length }} 个</span></div>
            <div v-if="bindings.length" class="binding-list">
              <div v-for="b in bindings" :key="b.nodeId" class="binding-row">
                <div class="binding-main">
                  <b>{{ nodeLabel(b.nodeId) }}</b>
                  <p class="muted small">{{ agentOf(b.agentId)?.agentName || b.agentId }} · {{ b.roleCode || '未设角色' }}</p>
                </div>
                <a-button size="small" type="text" @click="selectedNodeId = b.nodeId; syncFormFromBinding()">编辑</a-button>
                <a-button size="small" type="text" status="danger" @click="removeBinding(b.nodeId)">移除</a-button>
              </div>
            </div>
            <a-empty v-else description="尚未配置节点智能体" />
          </section>

          <!-- 项目智能体池：头像与项目台保持同一 IP 组件 -->
          <section class="panel">
            <div class="section-h"><b>可调度智能体</b><span class="muted small">来自项目智能体池</span></div>
            <div class="pool-row">
              <div v-for="a in projectAgents" :key="a.id" class="pool-item">
                <AgentAvatar
                  :series="a.avatarSeries" :shape="a.avatarShape" :palette="a.avatarPalette"
                  :seed="a.avatarSeed" :size="30" :label="a.agentName"
                />
                <span class="small">{{ a.agentName }}</span>
              </div>
            </div>
            <a-empty v-if="!projectAgents.length" description="项目尚未选入智能体" />
          </section>
        </div>
      </div>
    </a-spin>
  </div>
</template>

<style scoped>
.page { padding: 20px 26px; background: #f7f9fc; min-height: 100%; }
.page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 16px; }
.page-head h1 { margin: 4px 0; font-size: 22px; }
.page-head p { margin: 0; }
.head-actions { display: flex; gap: 8px; flex-wrap: wrap; justify-content: flex-end; }
.panel { background: #fff; border: 1px solid #e8edf4; border-radius: 12px; padding: 16px; box-shadow: 0 2px 10px rgba(31,56,88,.04); margin-bottom: 16px; }
.task-hint { display: flex; align-items: center; gap: 10px; }
.bind-layout { display: grid; grid-template-columns: minmax(0, 1.7fr) minmax(300px, 1fr); gap: 16px; align-items: start; }
.section-h { display: flex; justify-content: space-between; align-items: center; gap: 8px; margin-bottom: 12px; }
.canvas-wrap { height: 520px; border: 1px solid #eef1f6; border-radius: 10px; overflow: hidden; }
.flow { width: 100%; height: 100%; background: #fbfcfe; }
.wf-node { min-width: 130px; padding: 10px 12px; border: 1px solid #dce6f5; border-left: 4px solid #3370ff; border-radius: 9px; background: #fff; box-shadow: 0 2px 8px rgba(31,56,88,.06); }
.wf-node.selected { border-color: #3370ff; box-shadow: 0 0 0 2px rgba(51,112,255,.16); }
.node-label { font-size: 13px; font-weight: 600; }
.node-type { margin-top: 3px; font-size: 11px; color: #8a94a6; }
.form-gap { margin-top: 12px; }
.form-label { display: block; margin-bottom: 5px; font-size: 12px; color: #6b778c; }
.binding-row { display: flex; align-items: center; gap: 6px; padding: 8px 0; border-bottom: 1px dashed #eef1f6; }
.binding-row:last-child { border-bottom: none; }
.binding-main { flex: 1; min-width: 0; }
.binding-main p { margin: 3px 0 0; }
.pool-row { display: flex; flex-wrap: wrap; gap: 10px; }
.pool-item { display: flex; align-items: center; gap: 5px; padding: 4px 8px; border: 1px solid #eef1f6; border-radius: 18px; }
.muted { color: #7a869a; }
.small { font-size: 12px; }
@media (max-width: 1080px) { .bind-layout { grid-template-columns: 1fr; } }
</style>
