<script lang="ts">
/**
 * 流程动画画布 · 对外导出的泳道模型
 * key 结构：AGENT:{agentId} / USER:{姓名}，与父组件的看板、事件高亮共用
 */
export interface DispatchFlowLane {
  key: string
  type: 'AGENT' | 'USER'
  id: string
  name: string
  roleName: string
  seed: number
  /** 智能体 IP 形象（极地小队小动物头像），USER 成员缺省时按 seed 回退 */
  avatarSeries?: string | null
  avatarShape?: string | null
  avatarPalette?: string | null
}
export default {}
</script>

<script setup lang="ts">
/**
 * 调度项目 · 协作流程动画画布（三段式：负责人 → 调度中枢 → 执行智能体）
 * ------------------------------------------------------------------
 * 布局逻辑（参考调度中枢扇形拓扑）：
 * - 左侧：项目负责人（发起人）节点，是任务的源头；
 * - 中间：调度中枢节点，负责任务流转与分配，向右侧扇形展开连线；
 * - 右侧：承接任务执行任务的智能体/成员，每个节点卡片内列出其任务；
 * - 连线语义：虚线 = 正在运行的任务（光点沿虚线端到端流动）；
 *            实线 = 已完成的任务；灰色虚线 = 待开始；红色虚线 = 受阻。
 * 扇形连线自中枢单点按右列顺序展开，天然无交叉。
 * 全部为纯 SVG + CSS 动画实现，不依赖第三方图形库；数据完全来自现有接口。
 */
import { computed } from 'vue'
import type { DispatchGoalStage, DispatchTaskView } from '@/types'
import AgentAvatar from '@/components/avatar/AgentAvatar.vue'

const props = defineProps<{
  /** 目标阶段（来自 goalJson，仅展示与点击验收） */
  stages: DispatchGoalStage[]
  /** 项目负责人姓名（ownerId） */
  ownerName: string
  /** 执行者（智能体 + 有任务的成员），由父组件组装 */
  lanes: DispatchFlowLane[]
  /** 项目全部任务 */
  tasks: DispatchTaskView[]
  /** 高亮的执行者 key（来自看板/事件点击联动） */
  highlightLaneId: string | null
  /** 高亮的任务 id（来自事件点击联动） */
  highlightTaskId: string | null
}>()

const emit = defineEmits<{
  (e: 'task-open', taskId: string): void
  (e: 'lane-select', lane: DispatchFlowLane): void
  (e: 'accept', stage: DispatchGoalStage): void
  (e: 'clear-highlight'): void
}>()

/* ---------------- 画布几何常量（viewBox 坐标，三列布局） ----------------
 * 中枢位置按"左线长 = 右线长"对称取中：owner 线 200→332（132），hub 右缘 516→agent 648（132），
 * 保证中枢两侧视觉空隙一致；主线缩短后节奏更紧凑。 */
const W = 960            // 画布宽度
const OWNER_CX = 160     // 发起人头像中心 x
const OWNER_RIGHT = 200  // 发起人连线起点 x
const HUB_X = 332        // 调度中枢 x（左移后与右列空隙对称）
const HUB_W = 184        // 调度中枢宽
const HUB_H = 92         // 调度中枢高（标题 + 分隔线 + 三项统计）
const AGENT_X = 648      // 执行者列起始 x（第三列，296 宽 + 16 边距）
const AGENT_W = 296      // 执行者节点卡宽
const ROW_TOP = 24       // 右列起始 y
const ROW_GAP = 14       // 执行者节点纵向间距
const TASK_ROW_H = 24    // 节点内单条任务行高
const AVATAR_SIZE = 46   // 执行者小动物头像尺寸

/** 发起人头像 seed：姓名稳定哈希，同一人头像稳定 */
function ownerSeed(name: string): number {
  let s = 0
  for (let i = 0; i < (name || '负').length; i++) s += (name || '负').charCodeAt(i) * (i + 3)
  return s
}

/* ---------------- 状态语义 ---------------- */
type Kind = 'done' | 'run' | 'review' | 'blocked' | 'wait'
function kindOf(status: string): Kind {
  if (status === 'done') return 'done'
  if (status === 'active' || status === 'running' || status === 'progress') return 'run'
  if (status === 'review') return 'review'
  if (status === 'blocked' || status === 'cancelled') return 'blocked'
  return 'wait'
}
const KIND_TEXT: Record<Kind, string> = {
  done: '已完成', run: '执行中', review: '待评审', blocked: '受阻', wait: '待开始'
}

/** 执行者连线状态：取其任务集合中最"活跃"的状态 */
function laneState(ts: DispatchTaskView[]): Kind {
  if (!ts.length) return 'wait'
  const kinds = ts.map(t => kindOf(t.status))
  for (const k of ['blocked', 'run', 'review'] as Kind[]) {
    if (kinds.includes(k)) return k
  }
  return kinds.every(k => k === 'done') ? 'done' : 'wait'
}

/** 任务卡标题截断（SVG 文本无法自动省略，手动截断） */
function short(title: string): string {
  return title.length > 10 ? `${title.slice(0, 10)}…` : title
}

/** 任务所属执行者 key（与父组件一致） */
function laneKeyOfTask(t: DispatchTaskView): string {
  return `${t.assigneeType}:${t.assigneeId}`
}

/* ---------------- 右列布局：执行者节点（含任务行） ---------------- */
interface AgentNode {
  lane: DispatchFlowLane
  y: number
  h: number
  cy: number
  state: Kind
  tasks: DispatchTaskView[]
}

const layout = computed(() => {
  const nodes: AgentNode[] = []
  let y = ROW_TOP
  for (const lane of props.lanes) {
    const ts = props.tasks.filter(t => laneKeyOfTask(t) === lane.key)
    // 竖排节点：头像区 + 名称/角色区（约 100px）+ 任务行 × 24
    const h = ts.length ? 100 + ts.length * TASK_ROW_H + 6 : 104
    nodes.push({ lane, y, h, cy: y + h / 2, state: laneState(ts), tasks: ts })
    y += h + ROW_GAP
  }
  const H = Math.max(y + 10, 300)
  return { nodes, H }
})

const H = computed(() => layout.value.H)
const MID_Y = computed(() => H.value / 2)

/* ---------------- 连线路径（负责人 → 中枢 → 各执行者，扇形无交叉） ---------------- */
/** 发起人头像右缘 → 中枢左缘 的分配主线 */
const ownerLink = computed(() =>
  `M ${OWNER_RIGHT} ${MID_Y.value} L ${HUB_X} ${MID_Y.value}`
)

function hubLink(cy: number): string {
  const sx = HUB_X + HUB_W
  const ex = AGENT_X
  // 同一水平线走直线；上下偏移用三次贝塞尔展开成扇形
  if (Math.abs(cy - MID_Y.value) < 2) return `M ${sx} ${MID_Y.value} L ${ex} ${cy}`
  return `M ${sx} ${MID_Y.value} C ${sx + 52} ${MID_Y.value}, ${ex - 52} ${cy}, ${ex} ${cy}`
}

/** 中枢统计（三项等距排布：任务 / 执行中 / 完成） */
const hubStatItems = computed(() => {
  const total = props.tasks.length
  const run = props.tasks.filter(t => kindOf(t.status) === 'run').length
  const done = props.tasks.filter(t => kindOf(t.status) === 'done').length
  return [
    { label: '任务', value: total },
    { label: '执行中', value: run },
    { label: '完成', value: done }
  ]
})

/** 阶段轨道：第一个未验收阶段视为"进行中" */
const currentStageIndex = computed(() => props.stages.findIndex(s => s.status !== 'done'))

/** 是否允许连续动画（系统开启"减少动态效果"时，关闭流动光点等额外动效） */
const motionOK = !window.matchMedia('(prefers-reduced-motion: reduce)').matches
</script>

<template>
  <div class="flow-canvas">
    <!-- 目标阶段轨道 -->
    <div v-if="stages.length" class="stage-track">
      <button
        v-for="(s, i) in stages" :key="i" type="button" class="stage-pill"
        :class="{ 'is-done': s.status === 'done', 'is-current': i === currentStageIndex && s.status !== 'done' }"
        :title="s.status === 'done' ? '已验收' : '点击发起阶段验收'"
        @click="s.status !== 'done' && emit('accept', s)"
      >
        <span class="stage-name">{{ i + 1 }}. {{ s.name }}</span>
        <span v-if="s.status === 'done'" class="stage-ok">✓</span>
      </button>
    </div>

    <div class="canvas-scroll">
      <svg
        :viewBox="`0 0 ${W} ${H}`" class="flow-svg" role="img" aria-label="项目协作流程动画"
        @click.self="emit('clear-highlight')"
      >
        <defs>
          <marker id="arr-brand" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="8" markerHeight="8" markerUnits="userSpaceOnUse" orient="auto"><path d="M1 1 L7 4 L1 7 Z" fill="var(--fc-brand)" /></marker>
          <marker id="arr-blue" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="8" markerHeight="8" markerUnits="userSpaceOnUse" orient="auto"><path d="M1 1 L7 4 L1 7 Z" fill="var(--fc-blue)" /></marker>
          <marker id="arr-warn" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="8" markerHeight="8" markerUnits="userSpaceOnUse" orient="auto"><path d="M1 1 L7 4 L1 7 Z" fill="var(--fc-warn)" /></marker>
          <marker id="arr-red" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="8" markerHeight="8" markerUnits="userSpaceOnUse" orient="auto"><path d="M1 1 L7 4 L1 7 Z" fill="var(--fc-red)" /></marker>
          <marker id="arr-muted" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="8" markerHeight="8" markerUnits="userSpaceOnUse" orient="auto"><path d="M1 1 L7 4 L1 7 Z" fill="var(--fc-muted)" /></marker>
          <!-- 中枢卡片渐变底色：品牌浅绿 → 白，提升精致感 -->
          <linearGradient id="hub-grad" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0" stop-color="var(--fc-brand-soft)" />
            <stop offset="1" stop-color="#ffffff" />
          </linearGradient>
        </defs>

        <!-- 分配主线：负责人 → 调度中枢（持续流动的虚线 + 端到端光点，代表任务进入中枢） -->
        <path :d="ownerLink" class="main-line" marker-end="url(#arr-brand)" />
        <circle v-if="motionOK" r="3.4" class="flow-dot fd-main">
          <animateMotion :path="ownerLink" dur="2.4s" repeatCount="indefinite" />
        </circle>

        <!-- 调度连线：中枢 → 各执行者（虚线=运行中/待开始，实线=已完成） -->
        <template v-for="(n, i) in layout.nodes" :key="`lnk${i}`">
          <path
            :d="hubLink(n.cy)" fill="none"
            :class="['link-line', `lk-${n.state}`, { 'lane-hl': n.lane.key === highlightLaneId }]"
            :marker-end="`url(#arr-${n.state === 'done' ? 'brand' : n.state === 'run' ? 'blue' : n.state === 'review' ? 'warn' : n.state === 'blocked' ? 'red' : 'muted'})`"
          />
          <!-- 运行中/待评审/受阻：光点沿虚线端到端运动 -->
          <circle v-if="motionOK && n.state !== 'done' && n.state !== 'wait'" r="3.4" :class="['flow-dot', `fd-${n.state}`]">
            <animateMotion :path="hubLink(n.cy)" :dur="n.state === 'run' ? '2.2s' : '3.2s'" repeatCount="indefinite" />
          </circle>
        </template>

        <!-- 项目负责人节点（左侧 · 发起人：小动物头像 + 下方名称） -->
        <g class="owner-node anim-in" @click.stop="emit('clear-highlight')">
          <circle class="owner-ring" :cx="OWNER_CX" :cy="MID_Y - 8" r="32" />
          <foreignObject :x="OWNER_CX - 27" :y="MID_Y - 35" width="54" height="54">
            <AgentAvatar :seed="ownerSeed(ownerName)" :size="52" :label="ownerName || '项目负责人'" />
          </foreignObject>
          <text :x="OWNER_CX" :y="MID_Y + 38" text-anchor="middle" class="node-name">{{ ownerName || '项目负责人' }}</text>
          <text :x="OWNER_CX" :y="MID_Y + 54" text-anchor="middle" class="node-sub">发起人 · 分配任务</text>
        </g>

        <!-- 调度中枢节点（中间 · 纯文字卡：标题 + 分隔线 + 三项统计，三列居中） -->
        <g class="hub-node anim-in">
          <rect :x="HUB_X" :y="MID_Y - HUB_H / 2" :width="HUB_W" :height="HUB_H" rx="16" class="hub-rect" />
          <text :x="HUB_X + HUB_W / 2" :y="MID_Y - 12" text-anchor="middle" class="hub-title">调度中枢</text>
          <line :x1="HUB_X + 30" :x2="HUB_X + HUB_W - 30" :y1="MID_Y - 1" :y2="MID_Y - 1" class="hub-divider" />
          <g
            v-for="(s, i) in hubStatItems" :key="`stat${i}`"
            :transform="`translate(${HUB_X + HUB_W / 2 + (i - 1) * 54}, ${MID_Y})`"
          >
            <text :y="17" text-anchor="middle" class="hub-num" :class="{ 'hub-num-run': i === 1 && s.value > 0 }">{{ s.value }}</text>
            <text :y="31" text-anchor="middle" class="hub-label">{{ s.label }}</text>
          </g>
        </g>

        <!-- 执行者节点（右侧 · 智能体/成员：小动物头像 + 下方花名/名称 + 任务列表） -->
        <g
          v-for="(n, i) in layout.nodes" :key="n.lane.key"
          class="agent-node anim-in" :style="{ animationDelay: `${i * 90}ms` }"
          @click.stop="emit('lane-select', n.lane)"
        >
          <rect
            :x="AGENT_X" :y="n.y" :width="AGENT_W" :height="n.h" rx="12"
            class="agent-rect" :class="{ 'agent-hl': n.lane.key === highlightLaneId }"
          />
          <foreignObject :x="AGENT_X + AGENT_W / 2 - 24" :y="n.y + 12" width="48" height="48">
            <AgentAvatar
              :series="n.lane.avatarSeries" :shape="n.lane.avatarShape" :palette="n.lane.avatarPalette"
              :seed="n.lane.seed" :size="46" :label="n.lane.name"
              :state="n.state === 'run' ? 'active' : n.state === 'blocked' ? 'error' : n.state === 'done' ? 'success' : 'idle'"
            />
          </foreignObject>
          <text :x="AGENT_X + AGENT_W / 2" :y="n.y + 76" text-anchor="middle" class="node-name">{{ n.lane.name }}</text>
          <text :x="AGENT_X + AGENT_W / 2" :y="n.y + 92" text-anchor="middle" class="node-sub">
            {{ n.tasks.length ? n.lane.roleName : '空闲 · 待分配' }}
          </text>
          <!-- 任务行：点击打开任务详情 -->
          <g
            v-for="(t, ti) in n.tasks" :key="t.id"
            class="task-row" :class="{ 'task-hl': t.id === highlightTaskId }"
            @click.stop="emit('task-open', t.id)"
          >
            <rect :x="AGENT_X + 12" :y="n.y + 100 + ti * TASK_ROW_H" :width="AGENT_W - 24" height="20" rx="6" class="task-row-rect" :class="`tr-${kindOf(t.status)}`" />
            <circle :cx="AGENT_X + 22" :cy="n.y + 110 + ti * TASK_ROW_H" r="3" :class="['task-dot', `td-${kindOf(t.status)}`]" />
            <text :x="AGENT_X + 30" :y="n.y + 114 + ti * TASK_ROW_H" class="task-title">{{ short(t.title) }}</text>
            <text :x="AGENT_X + AGENT_W - 20" :y="n.y + 114 + ti * TASK_ROW_H" text-anchor="end" class="task-status" :class="`st-${kindOf(t.status)}`">{{ KIND_TEXT[kindOf(t.status)] }}</text>
          </g>
        </g>
      </svg>
    </div>
  </div>
</template>

<style scoped>
.flow-canvas {
  /* 画布专用设计变量（与页面 Arco 色板保持一致） */
  --fc-font: 'PingFang SC', 'Microsoft YaHei', system-ui, sans-serif;
  --fc-surface: #ffffff;
  --fc-surface-muted: #f1f4f8;
  --fc-border: #dfe5ee;
  --fc-text: #232a33;
  --fc-muted: #6b7686;
  --fc-brand: #00b42a;
  --fc-brand-soft: #e8f7ec;
  --fc-blue: #165dff;
  --fc-blue-soft: #e8f3ff;
  --fc-warn: #ff7d00;
  --fc-warn-soft: #fff3e8;
  --fc-red: #f53f3f;
  --fc-red-soft: #ffece8;
}
.flow-svg { display: block; width: 100%; height: auto; font-family: var(--fc-font); cursor: default; }
.canvas-scroll { overflow-x: auto; }

/* 目标阶段轨道 */
.stage-track { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 8px; }
.stage-pill {
  display: inline-flex; align-items: center; gap: 4px; padding: 4px 12px;
  border: 1px solid var(--fc-border); border-radius: 999px; background: var(--fc-surface-muted);
  color: var(--fc-muted); font-size: 12px; cursor: pointer; transition: all .2s;
}
.stage-pill.is-done { background: var(--fc-brand-soft); border-color: transparent; color: var(--fc-brand); font-weight: 600; cursor: default; }
.stage-pill.is-current { background: var(--fc-blue-soft); border-color: transparent; color: var(--fc-blue); font-weight: 600; }
.stage-pill:not(.is-done):not(.is-current):hover { border-color: var(--fc-brand); color: var(--fc-brand); }
.stage-ok { font-weight: 700; }

/* 负责人节点（头像 + 下方名称，竖排） */
.owner-ring { fill: none; stroke: var(--fc-brand); stroke-width: 1.5; opacity: .25; }
.node-name { font: 600 13px var(--fc-font); fill: var(--fc-text); }
.node-sub { font: 400 11px var(--fc-font); fill: var(--fc-muted); }

/* 调度中枢节点（标题 + 三项统计的纯文字卡） */
.hub-rect { fill: url(#hub-grad); stroke: var(--fc-brand); stroke-width: 1.4; filter: drop-shadow(0 3px 8px rgba(34, 139, 87, .12)); }
.hub-title { font: 600 14px var(--fc-font); fill: var(--fc-text); letter-spacing: 1px; }
.hub-divider { stroke: var(--fc-brand); stroke-width: 1; opacity: .18; }
.hub-num { font: 700 16px var(--fc-font); fill: var(--fc-text); }
.hub-num-run { fill: var(--fc-blue); }
.hub-label { font: 400 10.5px var(--fc-font); fill: var(--fc-muted); }

/* 分配主线（负责人 → 中枢）：绿色流动虚线 */
.main-line { fill: none; stroke: var(--fc-brand); stroke-width: 1.8; opacity: .6; stroke-dasharray: 5 7; }

/* 调度连线（中枢 → 执行者）：虚线=运行中，实线=已完成 */
.link-line { fill: none; stroke-width: 1.6; transition: stroke .3s; }
.lk-run { stroke: var(--fc-blue); stroke-dasharray: 6 6; }
.lk-review { stroke: var(--fc-warn); stroke-dasharray: 6 6; }
.lk-blocked { stroke: var(--fc-red); stroke-dasharray: 6 6; }
.lk-wait { stroke: var(--fc-muted); stroke-dasharray: 3 6; opacity: .55; }
.lk-done { stroke: var(--fc-brand); opacity: .8; }
.lane-hl { stroke-width: 2.4; }

/* 连线上的流动光点（SMIL 动画，端到端运动） */
.flow-dot { pointer-events: none; }
.flow-dot.fd-main { fill: var(--fc-brand); }
.flow-dot.fd-run { fill: var(--fc-blue); }
.flow-dot.fd-review { fill: var(--fc-warn); }
.flow-dot.fd-blocked { fill: var(--fc-red); }

/* 执行者节点 */
.agent-node { cursor: pointer; }
.agent-rect { fill: var(--fc-surface); stroke: var(--fc-border); transition: stroke .3s; }
.agent-rect:hover { stroke: var(--fc-brand); }
.agent-hl { stroke: var(--fc-brand); stroke-width: 2; }

/* 节点内任务行 */
.task-row { cursor: pointer; }
.task-row-rect { fill: var(--fc-surface-muted); transition: fill .2s; }
.task-row:hover .task-row-rect { fill: var(--fc-blue-soft); }
.task-row.task-hl .task-row-rect { fill: var(--fc-blue-soft); stroke: var(--fc-blue); }
.task-row-rect.tr-done { fill: var(--fc-brand-soft); }
.task-row-rect.tr-run { fill: var(--fc-blue-soft); }
.task-row-rect.tr-review { fill: var(--fc-warn-soft); }
.task-row-rect.tr-blocked { fill: var(--fc-red-soft); }
.task-dot.td-done { fill: var(--fc-brand); }
.task-dot.td-run { fill: var(--fc-blue); }
.task-dot.td-review { fill: var(--fc-warn); }
.task-dot.td-blocked { fill: var(--fc-red); }
.task-dot.td-wait { fill: var(--fc-muted); }
.task-title { font: 500 12px var(--fc-font); fill: var(--fc-text); }
.task-status { font: 600 11px var(--fc-font); }
.task-status.st-done { fill: var(--fc-brand); }
.task-status.st-run { fill: var(--fc-blue); }
.task-status.st-review { fill: var(--fc-warn); }
.task-status.st-blocked { fill: var(--fc-red); }
.task-status.st-wait { fill: var(--fc-muted); }

/* 入场与流动动画（尊重系统减少动态偏好） */
@media (prefers-reduced-motion: no-preference) {
  @keyframes fc-in { from { opacity: 0; transform: translate(-10px, 8px); } to { opacity: 1; transform: none; } }
  .anim-in { animation: fc-in .5s ease-out both; }
  /* 分配主线持续流动 */
  @keyframes fc-march { to { stroke-dashoffset: -24; } }
  .main-line { animation: fc-march 2s linear infinite; }
  /* 运行中连线流动（虚线滚动 + 光点端到端） */
  @keyframes fc-dash { to { stroke-dashoffset: -24; } }
  .lk-run { animation: fc-dash 1.4s linear infinite; }
  .lk-review { animation: fc-dash 2.2s linear infinite; }
  .lk-blocked { animation: fc-dash 2.8s linear infinite; }
  /* 中枢呼吸光环，提示"调度中枢"持续运转 */
  @keyframes fc-breathe { 0%, 100% { opacity: .15; } 50% { opacity: .6; } }
  @keyframes fc-title-breathe { 0%, 100% { opacity: .55; } 50% { opacity: 1; } }
  .hub-title { animation: fc-title-breathe 2.6s ease-in-out infinite; }
  .owner-ring { animation: fc-breathe 2.6s ease-in-out infinite .3s; }
}
</style>
